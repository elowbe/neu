package com.loom.systemone;

import com.loom.NeuDistribution;
import com.loom.ModelStorage;
import com.loom.graph.Attribute;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.localmodels.HeldModel;
import com.loom.localmodels.LocalModelManager;
import org.json.JSONObject;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.imageio.ImageIO;

/** File-based Python bridge shared by the System One model nodes. */
public final class SystemOneSupport {
    private final Node node;
    private final String backend;
    /** A d1 model fixed by the node, or null when the node offers a choice. */
    private final String fixedModel;
    private volatile boolean cancelled;
    private volatile Process process;
    /** Persistent worker holding the model in memory while "keep-loaded" is on. */
    private volatile Server server;
    private volatile boolean busy;

    private volatile String heldRepo = "";

    /** This worker's model as the Settings page and memory manager see it. */
    private final HeldModel held = new HeldModel() {
        @Override public String repo() { return heldRepo; }
        @Override public boolean busy() { return busy; }
        @Override public ProcessHandle process() {
            Server s = server;
            return s == null ? null : s.process.toHandle();
        }
        @Override public boolean unload() {
            if (busy) return false;
            synchronized (SystemOneSupport.this) { // never unload in the middle of an execution
                SystemOneSupport.this.unload();
            }
            node.setAttribute("status", "Model unloaded");
            return true;
        }
    };

    /** Workers still holding a model; killed when Neu exits. */
    private static final Set<SystemOneSupport> LOADED = ConcurrentHashMap.newKeySet();
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> LOADED.forEach(SystemOneSupport::unload), "system-one-unload"));
    }

    private static final List<String> LFM3_D1_MODELS = List.of("d1-2B", "d1-Omni-2B");

    public SystemOneSupport(Node node, String backend) { this(node, backend, null); }

    public SystemOneSupport(Node node, String backend, String fixedModel) {
        this.node = node;
        this.backend = backend;
        this.fixedModel = fixedModel;
    }

    public void addAttributes() {
        input(Object.class, "state", null);
        input(Object.class, "questions", null);
        input(String.class, "python-command", System.getProperty("os.name", "").startsWith("Windows") ? "python" : "python3");
        input(Number.class, "timeout-seconds", 7200);
        node.addAttribute(new Attribute(node, String.class, "device", IOState.INPUT, false, "auto")
                .setOptions("auto", "cpu", "cuda", "mps"));
        if (backend.equals("laya")) {
            node.addAttribute(new Attribute(node, String.class, "checkpoint", IOState.INPUT, false, "english")
                    .setOptions("english", "multilingual", "typed-decisions"));
        } else if (backend.equals("d1")) {
            input(BufferedImage.class, "image(s)", null);
            if (fixedModel == null) {
                node.addAttribute(new Attribute(node, String.class, "model", IOState.INPUT, false, "d1-3B")
                        .setOptions("d1-3B", "d1-omni-600M"));
            }
            if ("d1-Omni-2B".equals(fixedModel)) input(Object.class, "audio", null);
        } else {
            input(Number.class, "max-tokens", 2048);
            input(Number.class, "batch-size", 1);
        }
        for (String name : List.of("result", "answers"))
            node.addAttribute(new Attribute(node, JSONObject.class, name, IOState.OUTPUT, false));
        node.addAttribute(new Attribute(node, String.class, "status", IOState.OUTPUT, false));
    }

    private void input(Class<?> type, String name, Object value) {
        node.addAttribute(new Attribute(node, type, name, IOState.INPUT, false, value));
    }
    private Object value(String name) { return node.getAttribute(name).getValue(); }
    private String string(String name) { return Objects.toString(value(name), "").trim(); }
    private int integer(String name, int min, int max) {
        double n = Double.parseDouble(string(name));
        if (!Double.isFinite(n) || n != Math.rint(n) || n < min || n > max)
            throw new IllegalArgumentException(name + " must be an integer between " + min + " and " + max);
        return (int) n;
    }

    /** d1's optional image inputs: one image or a list of them. */
    private List<BufferedImage> images() {
        return imageList(backend.equals("d1") ? value("image(s)") : null);
    }

    /** One image or a list of them, as a list. */
    public static List<BufferedImage> imageList(Object raw) {
        List<BufferedImage> images = new ArrayList<>();
        // A local variable, because javac 21 crashes on this expression written inside the for header.
        Iterable<?> items = raw instanceof Iterable<?> many ? many : raw == null ? List.of() : List.of(raw);
        for (Object item : items) {
            if (!(item instanceof BufferedImage image)) throw new IllegalArgumentException("image(s) must be an image or a list of images");
            images.add(image);
        }
        return images;
    }

    /** Clears a previous cancellation; call before preparing a job for {@link #submit}. */
    public void begin() { cancelled = false; }

    public synchronized void execute() {
        begin();
        node.setAttribute("error", null);
        node.setAttribute("result", null);
        node.setAttribute("answers", null);
        Path staging = null;
        try {
            Object state = value("state");
            List<BufferedImage> images = images();
            Path audio = node.hasAttribute("audio") ? localFile("audio", value("audio")) : null;
            if (state == null || state == JSONObject.NULL || (state instanceof String s && s.isBlank())) {
                // d1 accepts its media as the whole state.
                if (images.isEmpty() && audio == null) throw new IllegalArgumentException(backend.equals("d1")
                        ? "state must contain text or JSON unless media is connected" : "state must contain text or JSON");
                state = JSONObject.NULL;
            }
            Object raw = value("questions");
            JSONObject questions = raw instanceof JSONObject j ? j : raw instanceof Map<?, ?> m ? new JSONObject(m)
                    : new JSONObject(Objects.toString(raw, "{}"));
            if (questions.isEmpty()) throw new IllegalArgumentException("questions must be a nonempty JSON object");
            for (String key : questions.keySet()) {
                JSONObject q = questions.getJSONObject(key);
                String type = q.optString("type");
                List<String> types = fixedModel != null && LFM3_D1_MODELS.contains(fixedModel)
                        ? List.of("choice", "score", "noul", "text", "number", "date", "box", "boxes")
                        : List.of("choice", "score", "noul");
                if (!types.contains(type))
                    throw new IllegalArgumentException("Question " + key + ": type must be " + String.join(", ", types));
                if (q.optString("instructions").isBlank()) throw new IllegalArgumentException("Question " + key + " needs instructions");
                if (type.equals("choice") && (q.optJSONObject("criteria") == null || q.getJSONObject("criteria").length() < 2))
                    throw new IllegalArgumentException("Question " + key + ": choice needs at least two criteria");
                if (type.equals("score") && (q.optJSONArray("criteria") == null || q.getJSONArray("criteria").length() < 2))
                    throw new IllegalArgumentException("Question " + key + ": score needs at least two ordered criteria");
            }
            String device = string("device");
            if (!List.of("auto", "cpu", "cuda", "mps").contains(device)) throw new IllegalArgumentException("Unsupported device: " + device);
            int timeout = integer("timeout-seconds", 1, 86400);
            JSONObject job = new JSONObject().put("backend", backend).put("state", state).put("questions", questions).put("device", device);
            if (backend.equals("laya")) {
                String checkpoint = string("checkpoint");
                if (!List.of("english", "multilingual", "typed-decisions").contains(checkpoint)) throw new IllegalArgumentException("Unknown Laya checkpoint");
                job.put("checkpoint", checkpoint);
            } else if (backend.equals("d1")) {
                String model = fixedModel != null ? fixedModel : string("model");
                if (fixedModel == null && !List.of("d1-3B", "d1-omni-600M").contains(model)) throw new IllegalArgumentException("Unknown d1 model");
                job.put("model", model);
                if (audio != null) job.append("audio", audio.toString());
            } else {
                job.put("max_tokens", integer("max-tokens", 1, 32768)).put("batch_size", integer("batch-size", 1, 32));
            }
            staging = Files.createTempDirectory("neu-system-one-");
            for (int i = 0; i < images.size(); i++) {
                job.append("images", stageImage(images.get(i), staging, i).toString());
            }
            JSONObject response = submit(job, staging, timeout);
            JSONObject answers = response.getJSONObject("answers");
            node.setAttribute("result", response);
            node.setAttribute("answers", answers);
            node.setAttribute("status", keepLoaded() ? "Complete; model kept loaded" : "Complete");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            node.setAttribute("error", "System One processing cancelled");
            node.setAttribute("status", "Cancelled");
        } catch (Exception e) {
            node.setAttribute("error", backend + ": " + e.getMessage());
            node.setAttribute("status", "Failed");
        } finally {
            if (staging != null) delete(staging);
        }
    }

    /** A nonblank path, File, Path, or Audio value as an existing file; null when nothing is connected. */
    public static Path localFile(String name, Object value) {
        if (value instanceof com.loom.Audio audio) {
            // The models read WAV; MIDI and compressed audio are decoded first.
            try { return audio.getWavFile().toPath().toAbsolutePath(); }
            catch (IOException e) { throw new IllegalArgumentException(name + " could not be decoded: " + e.getMessage()); }
        }
        if (value == null || value.toString().isBlank()) return null;
        Path path = Path.of(value.toString().replace("\"", "").trim()).toAbsolutePath();
        if (!Files.isRegularFile(path)) throw new IllegalArgumentException(name + " file does not exist: " + path);
        return path;
    }

    /** Encodes an input image into the job's staging directory. */
    public static Path stageImage(BufferedImage image, Path staging, int index) throws IOException {
        Path path = staging.resolve("image-" + index + ".png");
        if (!ImageIO.write(image, "png", path.toFile())) throw new IOException("Could not encode image " + index);
        return path;
    }

    /**
     * Runs one job on this backend's private Python environment and returns its
     * response. Files named by the job must stay in place until this returns.
     */
    public synchronized JSONObject submit(JSONObject job, Path staging, int timeout) throws Exception {
        heldRepo = repoFor(job);
        try (LocalModelManager.Lease lease = LocalModelManager.get().acquireWorker(heldRepo, this::workerProcess,
                () -> cancelled)) {
            return run(job, staging, timeout);
        }
    }

    /** Where each kind of job's weights live; worker.py and lfm3.py name the same repos. */
    private static String repoFor(JSONObject job) {
        return switch (job.getString("backend")) {
            case "laya" -> "convaiinnovations/laya";
            case "clm" -> "Contrastive-LM/CLM-v0.1-8B";
            case "reverb" -> "software-mansion/Reverb-TTS";
            // Training peaks far above inference; its own key keeps it out of the model's inference footprint.
            default -> "LiquidAI/" + job.getString("model") + ("finetune".equals(job.optString("task")) ? " (fine-tuning)" : "");
        };
    }

    private ProcessHandle workerProcess() {
        Server s = server;
        Process child = process;
        return s != null ? s.process.toHandle() : child != null ? child.toHandle() : null;
    }

    private JSONObject run(JSONObject job, Path staging, int timeout) throws Exception {
        Path root = NeuDistribution.dataDirectory("models/system-one").toAbsolutePath();
        boolean keep = keepLoaded();
        if (!keep) unload();
        Path request = staging.resolve("request.json"), result = staging.resolve("result.json");
        Files.writeString(request, job.toString(), StandardCharsets.UTF_8);
        if (keep) {
            runLoaded(string("python-command"), root, request, result, timeout);
        } else {
            copyScripts(staging);
            node.setAttribute("status", "Preparing " + backend + "; first run downloads dependencies and models");
            run(List.of(string("python-command"), staging.resolve("bootstrap.py").toString(), root.toString(),
                    request.toString(), result.toString()), timeout);
        }
        checkCancelled();
        return new JSONObject(Files.readString(result));
    }

    private static void copyScripts(Path dir) throws IOException {
        for (String resource : List.of("bootstrap.py", "worker.py", "lfm3.py", "lfm3_mlx.py", "lfm3_finetune.py", "reverb.py")) {
            try (var in = SystemOneSupport.class.getResourceAsStream(resource)) {
                if (in == null) throw new IOException("Missing packaged resource " + resource);
                Files.copy(in, dir.resolve(resource));
            }
        }
    }

    private static void delete(Path dir) {
        try (var paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
        } catch (IOException ignored) {}
    }

    private boolean keepLoaded() {
        return node.hasAttribute("keep-loaded") && Boolean.parseBoolean(string("keep-loaded"));
    }

    /** A null value is a temporary reset while the editor reapplies the inputs. */
    private boolean unloadRequested() {
        Object keep = node.hasAttribute("keep-loaded") ? value("keep-loaded") : Boolean.FALSE;
        return keep != null && !Boolean.parseBoolean(keep.toString());
    }

    /** Runs one job on the persistent worker, starting it (and loading the model) if needed. */
    private void runLoaded(String python, Path root, Path request, Path result, int timeout) throws Exception {
        Server s = server;
        if (s == null || !s.process.isAlive() || !s.python.equals(python) || !s.weights.equals(weights())) {
            unload();
            node.setAttribute("status", "Preparing " + backend + "; first run downloads dependencies and models");
            s = startServer(python, root);
        }
        s.replies.clear();
        busy = true;
        try {
            s.send(new JSONObject().put("request", request.toString()).put("output", result.toString()).toString());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
            while (true) {
                checkCancelled();
                String reply = s.replies.poll(200, TimeUnit.MILLISECONDS);
                if (reply == null && !s.process.isAlive()) {
                    s.reader.join(3000);
                    reply = s.replies.poll();
                    checkCancelled();
                    if (reply == null) throw new IOException("Python worker failed: " + s.tail());
                }
                if (reply != null) {
                    if (reply.equals("NEU_DONE")) return;
                    throw new IOException(new org.json.JSONTokener(reply.substring(11)).nextValue().toString());
                }
                if (System.nanoTime() > deadline) {
                    unload();
                    throw new IOException("Timed out after " + timeout + " seconds; increase timeout-seconds for first-run downloads");
                }
            }
        } catch (IOException e) {
            // A broken pipe means the worker died; restart it on the next run.
            if (!s.process.isAlive()) unload();
            throw e;
        } finally {
            busy = false;
        }
    }

    private Server startServer(String python, Path root) throws IOException {
        Path dir = Files.createTempDirectory("neu-system-one-loaded-");
        try {
            copyScripts(dir);
            Server s = new Server(python, weights(), dir, launch(List.of(python, dir.resolve("bootstrap.py").toString(), "--serve",
                    root.toString(), backend)));
            server = s;
            LOADED.add(this);
            LocalModelManager.get().register(held);
            Thread watcher = new Thread(() -> {
                while (server == s && s.process.isAlive()) {
                    synchronized (this) { // never unload in the middle of an execution
                        if (server == s && unloadRequested()) {
                            unload();
                            node.setAttribute("status", "Model unloaded");
                        }
                    }
                    try { Thread.sleep(500); } catch (InterruptedException e) { return; }
                }
            }, "system-one-unload-watch");
            watcher.setDaemon(true);
            watcher.start();
            return s;
        } catch (IOException | RuntimeException e) {
            delete(dir);
            throw e;
        }
    }

    /** Stops the persistent worker, releasing its model memory. Safe to call at any time. */
    public void unload() {
        Server s = server;
        server = null;
        LOADED.remove(this);
        if (s != null) {
            LocalModelManager.get().unregister(held);
            stop(s.process);
            delete(s.dir);
        }
    }

    private static Path weights() throws IOException { return ModelStorage.dir("system-one", "huggingface"); }

    private Process launch(List<String> command) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().put("PYTHONUNBUFFERED", "1");
        builder.environment().put("USE_TF", "0");
        builder.environment().put("NEU_HF_HOME", weights().toString());
        return builder.start();
    }

    /** Streams worker output: progress lines update status, others go to {@code line}. */
    private Thread startReader(Process child, StringBuilder tail, Consumer<String> line) {
        Thread reader = new Thread(() -> {
            try (var lines = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
                String text;
                while ((text = lines.readLine()) != null) {
                    if (text.startsWith("NEU_PROGRESS ")) node.setAttribute("status", text.substring(13));
                    else if (line != null) line.accept(text);
                    if (text.startsWith("NEU_DONE") || text.startsWith("NEU_FAILED ")) continue;
                    synchronized (tail) {
                        tail.append(text).append('\n');
                        if (tail.length() > 8000) tail.delete(0, tail.length() - 8000);
                    }
                }
            } catch (IOException ignored) {}
        }, "system-one-output");
        reader.setDaemon(true);
        reader.start();
        return reader;
    }

    private final class Server {
        final String python;
        final Path weights;
        final Path dir;
        final Process process;
        final Writer stdin;
        final StringBuilder output = new StringBuilder();
        final BlockingQueue<String> replies = new LinkedBlockingQueue<>();
        final Thread reader;

        Server(String python, Path weights, Path dir, Process process) {
            this.python = python;
            this.weights = weights;
            this.dir = dir;
            this.process = process;
            stdin = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
            reader = startReader(process, output, text -> {
                if (text.equals("NEU_DONE") || text.startsWith("NEU_FAILED ")) replies.add(text);
            });
        }

        void send(String line) throws IOException {
            stdin.write(line);
            stdin.write('\n');
            stdin.flush();
        }

        String tail() { synchronized (output) { return output.toString(); } }
    }

    private void run(List<String> command, int timeout) throws Exception {
        checkCancelled();
        Process child = launch(command);
        process = child;
        child.getOutputStream().close();
        StringBuilder tail = new StringBuilder();
        Thread reader = startReader(child, tail, null);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
        try {
            while (!child.waitFor(200, TimeUnit.MILLISECONDS)) {
                checkCancelled();
                if (System.nanoTime() > deadline) throw new IOException("Timed out after " + timeout + " seconds; increase timeout-seconds for first-run downloads");
            }
            reader.join(3000);
            checkCancelled();
            if (child.exitValue() != 0) { synchronized (tail) { throw new IOException("Python worker failed: " + tail); } }
        } finally { stop(child); process = null; }
    }
    private void checkCancelled() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException();
    }
    private static void stop(Process child) {
        if (!child.isAlive()) return;
        try {
            child.descendants().forEach(p -> p.destroyForcibly());
        } catch (RuntimeException ignored) {
            // Sandboxed hosts may deny process enumeration. Still stop our child.
        } finally {
            child.destroyForcibly();
        }
    }
    /** Cancels a running job. An idle kept-loaded model stays loaded; one mid-job is stopped. */
    public void cancel() {
        cancelled = true;
        Process child = process;
        if (child != null) stop(child);
        if (busy) unload();
    }
}
