package com.loom.marigold;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.json.JSONObject;

import com.loom.NeuDistribution;
import com.jinteractive.media.Video;
import com.loom.ModelStorage;
import com.loom.graph.Attribute;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.localmodels.LocalModelManager;

/** File-based bridge; neither input nor output clips are collected in the heap. */
public final class MarigoldSupport {
    private final Node node;
    private final String version;
    private volatile Process process;
    private volatile boolean cancelled;

    public MarigoldSupport(Node node, String version) {
        this.node = node;
        this.version = version;
    }

    public void addAttributes() {
        input(Object.class, "media", null);
        input(String.class, "output-dir", "");
        input(Number.class, "processing-resolution", version.equals("1.1") ? 768 : 1024);
        input(Number.class, "seed", 2025);
        input(Number.class, "fps", 24);
        input(Number.class, "ram-fraction", 0.25);
        input(Number.class, "max-chunk-frames", 32);
        input(Boolean.class, "invert-depth", true);
        input(String.class, "python-command", System.getProperty("os.name", "").startsWith("Windows")
                ? "python" : "python3");
        if (version.equals("1.1")) {
            input(Number.class, "denoising-steps", 1);
            input(Number.class, "ensemble-size", 1);
            input(Boolean.class, "temporal-consistency", true);
            input(Number.class, "temporal-reuse-weight", 0.1);
            node.addAttribute(new Attribute(node, String.class, "device", IOState.INPUT, false, "auto")
                    .setOptions("auto", "cuda", "mps", "cpu"));
        }
        output(BufferedImage.class, "depth-image");
        output(List.class, "depth-images");
        output(Video.class, "depth-video");
        output(String.class, "depth-directory");
        output(String.class, "depth-video-path");
        output(Number.class, "processed-frames");
        output(String.class, "status");
    }

    private void input(Class<?> type, String name, Object value) {
        node.addAttribute(new Attribute(node, type, name, IOState.INPUT, false, value));
    }

    private void output(Class<?> type, String name) {
        node.addAttribute(new Attribute(node, type, name, IOState.OUTPUT, false));
    }

    private Object value(String name) { return node.getAttribute(name).getValue(); }
    private String string(String name) { return Objects.toString(value(name), "").trim(); }

    private double number(String name, double min, double max, boolean integral) {
        Object raw = value(name);
        double n = raw instanceof Number ? ((Number) raw).doubleValue() : Double.parseDouble(raw.toString());
        if (!Double.isFinite(n) || n < min || n > max || (integral && n != Math.rint(n))) {
            throw new IllegalArgumentException(name + " must be " + (integral ? "an integer " : "")
                    + "between " + min + " and " + max);
        }
        return n;
    }

    public synchronized void execute() {
        cancelled = false;
        clearOutputs();
        node.setAttribute("error", null);
        Path staging = null;
        try {
            // Validate everything before creating environments or downloading weights.
            Object media = value("media");
            Path mediaPath = mediaPath(media);
            if (!(media instanceof BufferedImage) && !(media instanceof Video)
                    && !(media instanceof List<?>) && mediaPath == null) {
                throw new IllegalArgumentException("media must be an image, video, image batch or local file path");
            }
            if (mediaPath != null && !Files.exists(mediaPath)) {
                throw new IllegalArgumentException("media path does not exist");
            }
            if (media instanceof List<?> images && images.isEmpty()) {
                throw new IllegalArgumentException("media image batch must not be empty");
            }
            JSONObject job = new JSONObject().put("version", version)
                    .put("resolution", (int) number("processing-resolution", 0, 8192, true))
                    .put("seed", (long) number("seed", 0, 4294967295L, true))
                    .put("fps", number("fps", 0.001, 1000, false))
                    .put("ram_fraction", number("ram-fraction", 0.01, 0.8, false))
                    .put("max_chunk_frames", (int) number("max-chunk-frames", 1, 1024, true))
                    .put("invert", Boolean.TRUE.equals(value("invert-depth")));
            if (version.equals("1.1")) {
                if (job.getInt("resolution") % 8 != 0) {
                    throw new IllegalArgumentException("processing-resolution must be 0 or a multiple of 8 for Marigold 1.1");
                }
                String device = string("device");
                if (!List.of("auto", "cuda", "mps", "cpu").contains(device)) {
                    throw new IllegalArgumentException("device must be auto, cuda, mps or cpu");
                }
                job.put("device", device).put("steps", (int) number("denoising-steps", 1, 1000, true))
                        .put("ensemble", (int) number("ensemble-size", 1, 32, true))
                        .put("temporal", Boolean.TRUE.equals(value("temporal-consistency")))
                        .put("reuse_weight", number("temporal-reuse-weight", 0, 1, false));
            } else if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) {
                throw new IllegalArgumentException("Official Marigold V2 requires Linux and an NVIDIA CUDA GPU; run this node on a Linux CUDA host");
            }
            if (string("python-command").isEmpty()) throw new IllegalArgumentException("python-command is required");

            Path runtime = NeuDistribution.dataDirectory("models/marigold").toAbsolutePath();
            staging = Files.createTempDirectory("neu-marigold-");
            copyResource("bootstrap.py", staging);
            copyResource("worker.py", staging);
            Path outputRoot = string("output-dir").isEmpty() ? NeuDistribution.dataDirectory("data/marigold")
                    : Path.of(string("output-dir"));
            Files.createDirectories(outputRoot);
            Path output = Files.createTempDirectory(outputRoot.toAbsolutePath(), "depth-" + version + "-");
            job.put("runtime", runtime.toString()).put("output", output.toString());
            stageInput(job, staging, media);
            Path jobFile = staging.resolve("job.json");
            Files.writeString(jobFile, job.toString(), StandardCharsets.UTF_8);
            node.setAttribute("status", "Preparing Marigold " + version + " (first run installs dependencies and downloads models)");
            try (LocalModelManager.Lease lease = LocalModelManager.get().acquireWorker(
                    version.equals("1.1") ? "prs-eth/marigold-depth-v1-1" : "huawei-bayerlab/marigold-v2-0",
                    this::workerProcess, () -> cancelled)) {
                run(List.of(string("python-command"), "-u", staging.resolve("bootstrap.py").toString(),
                        jobFile.toString()), output.resolve("run.log"));
            }
            checkCancelled();
            JSONObject result = new JSONObject(Files.readString(output.resolve("result.json")));
            int count = result.getInt("frames");
            if (count < 1) throw new IOException("Marigold returned no frames");
            List<BufferedImage> images = new DepthImageList(output.resolve("depth"), count);
            Video video = result.has("video") ? Video.loadFromFile(result.getString("video")) : null;
            node.setAttribute("depth-images", images);
            if (count == 1) node.setAttribute("depth-image", images.get(0));
            node.setAttribute("depth-video", video);
            node.setAttribute("depth-video-path", result.optString("video", ""));
            node.setAttribute("depth-directory", output.toString());
            node.setAttribute("processed-frames", count);
            node.setAttribute("status", "Completed " + count + " depth frames");
        } catch (Exception e) {
            clearOutputs();
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            node.setAttribute("error", "Marigold " + version + ": " + e.getMessage());
            node.setAttribute("status", cancelled ? "Cancelled" : "Failed");
        } finally {
            process = null;
            if (staging != null) deleteTree(staging);
        }
    }

    private static Path mediaPath(Object media) {
        if (media instanceof Path path) return path;
        if (media instanceof java.io.File file) return file.toPath();
        if (media instanceof String path && !path.isBlank()) return Path.of(path.trim());
        return null;
    }

    private void stageInput(JSONObject job, Path staging, Object media) throws IOException, InterruptedException {
        Path path = mediaPath(media);
        if (path != null) {
            job.put("input", path.toAbsolutePath().toString());
        } else {
            Path frames = Files.createDirectory(staging.resolve("input"));
            Iterable<?> input;
            if (media instanceof Video video) {
                if (video.getFrameCount() < 1) throw new IllegalArgumentException("video has no frames");
                // The lazy iterator streams edited frames without a lossy intermediate encode.
                input = video.getFrames();
                job.put("fps", video.getFrameRate()).put("video_input", true);
            } else {
                input = media instanceof BufferedImage ? List.of(media) : (List<?>) media;
            }
            int index = 0;
            for (Object item : input) {
                checkCancelled();
                if (!(item instanceof BufferedImage image)) throw new IllegalArgumentException("media image batch must contain BufferedImage values");
                if (!ImageIO.write(image, "PNG", frames.resolve(String.format(Locale.ROOT, "%08d.png", index++)).toFile())) {
                    throw new IOException("Could not encode input image as PNG");
                }
            }
            job.put("input", frames.toString());
        }
    }

    private ProcessHandle workerProcess() {
        Process child = process;
        return child == null ? null : child.toHandle();
    }

    private void run(List<String> command, Path log) throws IOException, InterruptedException {
        checkCancelled();
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().put("PYTHONUNBUFFERED", "1");
        // Torch's cache follows Model Storage too; bootstrap.py swaps HF_HOME for Marigold's own cache.
        ModelStorage.configure(builder);
        builder.environment().put("NEU_HF_HOME", ModelStorage.dir("marigold", "huggingface").toString());
        process = builder.start();
        Process child = process;
        child.getOutputStream().close();
        StringBuilder tail = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
                    var writer = Files.newBufferedWriter(log, StandardCharsets.UTF_8)) {
                String line;
                while ((line = lines.readLine()) != null) {
                    writer.write(line); writer.newLine(); writer.flush();
                    synchronized (tail) {
                        tail.append(line).append('\n');
                        if (tail.length() > 12000) tail.delete(0, tail.length() - 12000);
                    }
                    if (line.startsWith("NEU_PROGRESS ")) node.setAttribute("status", line.substring(13));
                }
            } catch (IOException ignored) { /* Exit code / missing result reports worker failures. */ }
        }, "marigold-log");
        reader.setDaemon(true);
        reader.start();
        try {
            while (!child.waitFor(250, TimeUnit.MILLISECONDS)) checkCancelled();
            reader.join(5000);
            checkCancelled();
            if (child.exitValue() != 0) {
                synchronized (tail) { throw new IOException("Worker failed; log: " + log + "\n" + tail); }
            }
        } finally {
            stop(child);
        }
    }

    public void cancel() {
        cancelled = true;
        Process child = process;
        if (child != null) stop(child);
    }

    private static void stop(Process child) {
        if (child.isAlive()) {
            child.descendants().forEach(handle -> handle.destroyForcibly());
            child.destroyForcibly();
        }
    }

    private void checkCancelled() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException("Processing cancelled");
    }

    private void clearOutputs() {
        for (String name : List.of("depth-image", "depth-images", "depth-video", "depth-directory", "depth-video-path", "processed-frames")) {
            node.setAttribute(name, null);
        }
    }

    private static void copyResource(String name, Path target) throws IOException {
        try (var input = MarigoldSupport.class.getResourceAsStream(name)) {
            if (input == null) throw new IOException("Missing packaged Marigold resource " + name);
            Files.copy(input, target.resolve(name));
        }
    }

    private static void deleteTree(Path directory) {
        try (var paths = Files.walk(directory)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }

    /** Immutable, uncached output list: only the frame requested by a consumer is decoded. */
    public static final class DepthImageList extends AbstractList<BufferedImage> {
        private final Path directory;
        private final int count;
        public DepthImageList(Path directory, int count) { this.directory = directory; this.count = count; }
        @Override public int size() { return count; }
        @Override public String toString() { return "Marigold depth frames (" + count + ", " + directory + ")"; }
        @Override public BufferedImage get(int index) {
            Objects.checkIndex(index, count);
            try {
                BufferedImage image = ImageIO.read(directory.resolve(String.format(Locale.ROOT, "%08d.png", index)).toFile());
                if (image == null) throw new IOException("Invalid depth image " + index);
                return image;
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
    }
}
