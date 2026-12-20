package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;

import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.jinteractive.media.Video;
import com.loom.ModelStorage;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.marigold.MarigoldSupport.DepthImageList;

/** Optional bridge checks use the Python executable supplied via -Dmarigold.python. */
public final class MarigoldNodesTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        Path root = Files.createTempDirectory("marigold-java-test-");
        System.setProperty("app.dir", root.toString());
        AppDirs.init("Neu");
        validationAndNodeContracts();
        lazyFramesPreserve16BitDepth(root);
        String python = System.getProperty("marigold.python", "");
        if (!python.isBlank()) bridgeStreamsBatch(root, python);
        weightsFollowModelStorage(root);
        System.out.println("Marigold node tests passed");
    }

    private static void validationAndNodeContracts() {
        for (Node node : List.of(new MarigoldDepthV11Node(new Graph()), new MarigoldDepthV2Node(new Graph()))) {
            check(node.getAttribute("media") != null, "Both nodes must expose media");
            for (String old : List.of("image", "images", "video", "input-path")) {
                check(node.getAttribute(old) == null, "Remove separate source terminal: " + old);
            }
            node.setAttribute("depth-images", List.of(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)));
            node.execute();
            check(node.getAttribute("error").getValue().toString().contains("media must be"), "Missing input must fail before setup");
            check(node.getAttribute("depth-images").getValue() == null, "Failures must clear stale outputs");
        }
        Node node = new MarigoldDepthV11Node(new Graph());
        node.setAttribute("media", new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB));
        node.setAttribute("ram-fraction", Double.NaN);
        node.execute();
        check(node.getAttribute("error").getValue().toString().contains("ram-fraction"), "Reject invalid RAM budget");
        node.setAttribute("ram-fraction", .25);
        node.setAttribute("processing-resolution", 769);
        node.execute();
        check(node.getAttribute("error").getValue().toString().contains("multiple of 8"), "Reject unsupported 1.1 resolution");
        check(new MarigoldDepthV2Node(new Graph()).getAttribute("temporal-consistency") == null,
                "V2 must not advertise a temporal algorithm it does not have");
    }

    private static void lazyFramesPreserve16BitDepth(Path root) throws Exception {
        Path frames = Files.createDirectory(root.resolve("lazy"));
        BufferedImage gray = new BufferedImage(2, 1, BufferedImage.TYPE_USHORT_GRAY);
        gray.getRaster().setSample(0, 0, 0, 12345);
        gray.getRaster().setSample(1, 0, 0, 54321);
        ImageIO.write(gray, "PNG", frames.resolve("00000000.png").toFile());
        DepthImageList list = new DepthImageList(frames, 1000000);
        check(list.size() == 1000000, "Size must not decode any frames");
        check(list.toString().length() < 300, "UI text must not traverse the list");
        check(list.get(0).getRaster().getSample(0, 0, 0) == 12345, "Preserve raw 16-bit values");
        check(list.get(0) != list.get(0), "Do not cache decoded frames");
    }

    private static void bridgeStreamsBatch(Path root, String python) throws Exception {
        // Use the real packaged worker and media path, replacing only the neural model.
        Path runner = root.resolve("test-python");
        Files.writeString(runner, "#!" + python + "\n" + """
                import json, sys
                from pathlib import Path
                sys.path.insert(0, str(Path(sys.argv[2]).parent))
                from worker import process
                class Model:
                    def __init__(self, job): pass
                    def predict(self, frame, index):
                        return frame[:,:,0].astype('float32') / 255
                process(json.loads(Path(sys.argv[3]).read_text()), Model)
                """);
        Files.setPosixFilePermissions(runner, Set.of(PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        Node node = new MarigoldDepthV11Node(new Graph());
        BufferedImage first = new BufferedImage(29, 17, BufferedImage.TYPE_INT_RGB);
        first.setRGB(2, 3, 0x7F0000);
        node.setAttribute("media", List.of(first, first, first));
        node.setAttribute("python-command", runner.toString());
        node.setAttribute("output-dir", root.resolve("results").toString());
        node.setAttribute("max-chunk-frames", 1);
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Bridge failed: " + node.getAttribute("error").getValue());
        List<?> images = (List<?>) node.getAttribute("depth-images").getValue();
        check(images instanceof DepthImageList && images.size() == 3, "Batch output must stay disk-backed");
        BufferedImage depth = (BufferedImage) images.get(0);
        check(depth.getRaster().getSample(2, 3, 0) == 32896, "Default output must make near pixels white");
        Video video = (Video) node.getAttribute("depth-video").getValue();
        check(video != null && video.getFrameCount() == 3 && video.getSourcePath() != null,
                "Depth video must be file-backed and complete");
        check(video.getWidth() == 29 && video.getHeight() == 17, "Preserve odd dimensions");
        check(video.getFrameRate() == 24, "Preserve batch FPS");
        node.setAttribute("media", first);
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Detect a single image");
        check(node.getAttribute("depth-image").getValue() instanceof BufferedImage, "Produce single-image depth");
        node.setAttribute("media", video);
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Detect a Video: " + node.getAttribute("error").getValue());
        Video detected = (Video) node.getAttribute("depth-video").getValue();
        check(detected != null && detected.getFrameCount() == 3, "Process detected video frames");
        detected.dispose();
        for (Object path : List.of(video.getSourcePath(), Path.of(video.getSourcePath()), new java.io.File(video.getSourcePath()))) {
            node.setAttribute("media", path);
            node.execute();
            check(node.getAttribute("error").getValue() == null, "Detect media file paths");
            ((Video) node.getAttribute("depth-video").getValue()).dispose();
        }
        video.dispose();
        node.setAttribute("media", 123);
        node.execute();
        check(node.getAttribute("error").getValue().toString().contains("media must be"), "Reject unsupported media");
        node.setAttribute("media", null);
        node.execute();
        check(node.getAttribute("depth-video").getValue() == null, "A later failure must clear the output");
    }

    private static void weightsFollowModelStorage(Path root) throws Exception {
        // The real bootstrap, stopped where it would start the worker.
        Path drive = root.resolve("model-drive");
        ModelStorage.relocate(drive, false);
        Path seen = root.resolve("worker-env.json");
        Path runner = root.resolve("storage-python");
        Files.writeString(runner, "#!/usr/bin/env python3\n" + """
                import json, os, sys
                from pathlib import Path
                sys.path.insert(0, str(Path(sys.argv[2]).parent))
                import bootstrap
                bootstrap.ensure_environment = lambda *args: sys.executable
                def worker(command, **kwargs):
                    Path(%s).write_text(json.dumps({k: os.environ.get(k) for k in ("HF_HOME", "TORCH_HOME")}))
                    sys.exit(1)
                bootstrap.run = worker
                sys.argv = sys.argv[2:]
                bootstrap.main()
                """.formatted(JSONObject.quote(seen.toString())));
        Files.setPosixFilePermissions(runner, Set.of(PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        Node node = new MarigoldDepthV11Node(new Graph());
        node.setAttribute("media", new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB));
        node.setAttribute("python-command", runner.toString());
        node.setAttribute("output-dir", root.resolve("results").toString());
        node.execute();
        check(Files.exists(seen), "Bootstrap never reached the worker: " + node.getAttribute("error").getValue());
        JSONObject env = new JSONObject(Files.readString(seen));
        check(env.optString("HF_HOME").equals(drive.resolve("marigold/huggingface").toString()),
                "Weights must download to Model Storage: " + env);
        check(env.optString("TORCH_HOME").equals(drive.resolve("torch").toString()),
                "Torch's cache must follow Model Storage: " + env);
        ModelStorage.relocate(null, false);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
