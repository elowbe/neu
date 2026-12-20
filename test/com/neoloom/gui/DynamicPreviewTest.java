package com.neoloom.gui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;
import org.json.JSONArray;
import org.json.JSONObject;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.media.Video;
import com.loom.graph.render.Model3dLoader;

public final class DynamicPreviewTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        Path directory = Files.createTempDirectory("dynamic-preview-test-");
        try {
            BufferedImage large = new BufferedImage(3000, 1000, BufferedImage.TYPE_INT_RGB);
            large.setRGB(0, 0, 0xffff0000);
            Path png = directory.resolve("wide.PNG");
            ImageIO.write(large, "png", png.toFile());
            for (Object input : List.of(png, png.toFile(), png.toString(), large)) {
                BufferedImage thumbnail = DynamicPreview.thumbnail(input, 256, 0);
                check(thumbnail != large && thumbnail.getWidth() <= 256 && thumbnail.getHeight() <= 256, "owned, bounded image");
                check(thumbnail.getWidth() >= thumbnail.getHeight() * 2.9, "preserve aspect ratio");
            }
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            ImageIO.write(large, "png", encoded);
            String base64 = Base64.getEncoder().encodeToString(encoded.toByteArray());
            check(DynamicPreview.load(base64, 0).images().size() == 1, "base64 image");
            check(DynamicPreview.load("data:image/png;base64," + base64, 0).images().size() == 1, "data URI image");
            String cube = "v -1 -1 1\nv 1 -1 1\nv 1 1 1\nv -1 1 1\nv -1 -1 -1\nv 1 -1 -1\nv 1 1 -1\nv -1 1 -1\nf 1 2 3 4\nf 6 5 8 7\nf 5 1 4 8\nf 2 6 7 3\nf 4 3 7 8\nf 5 6 2 1\n";
            Path obj = directory.resolve("cube.obj");
            Files.writeString(obj, cube);
            BufferedImage model = DynamicPreview.thumbnail(obj, 256, 0);
            check(model.getWidth() == 256 && model.getHeight() == 256, "3D thumbnail dimensions");
            check(model.getRGB(128, 128) != model.getRGB(0, 0), "3D model has visible rendered geometry");
            Files.writeString(directory.resolve("paint.mtl"), "newmtl paint\nmap_Kd wide.PNG\n");
            var textured = Model3dLoader.loadThumbnail(("mtllib paint.mtl\nusemtl paint\n" + cube).getBytes(), "obj", directory);
            check(textured.materials.get(0).texture.getWidth() <= 256, "subsample model textures during decoding");
            // Full viewer behavior is unaffected by thumbnail limits.
            check(Model3dLoader.load(("mtllib paint.mtl\nusemtl paint\n" + cube).getBytes(), "obj", directory)
                    .materials.get(0).texture.getWidth() == 3000, "normal loader retains texture resolution");
            Path huge = directory.resolve("huge.obj");
            try (var file = new java.io.RandomAccessFile(huge.toFile(), "rw")) { file.setLength(DynamicPreview.MAX_FILE_BYTES + 1); }
            check(DynamicPreview.load(huge, 0).text().contains("16 MiB"), "oversized model uses readable fallback");
            Path bad = directory.resolve("broken.glb"); Files.writeString(bad, "broken");
            check(DynamicPreview.load(bad, 0).images().isEmpty(), "corrupt model fallback");
            check(DynamicPreview.load("plain text", 0).text().equals("plain text"), "text fallback");
            JSONArray json = new JSONArray().put(12).put("hello")
                    .put(new org.json.JSONObject().put("enabled", true).put("missing", JSONObject.NULL))
                    .put(new JSONArray().put(1).put(2));
            String jsonText = DynamicPreview.load(json, 0).text();
            check(jsonText.startsWith("[\n  12,\n  \"hello\"") && jsonText.contains("\"enabled\": true")
                    && jsonText.contains("\"missing\": null") && jsonText.contains("[\n    1,\n    2\n  ]"),
                    "JSON arrays render as indented JSON");
            JSONArray empty = new JSONArray();
            check("[]".equals(DynamicPreview.load(empty, 0).text()), "empty JSON array remains visible");
            JSONArray longArray = new JSONArray();
            for (int i = 0; i < 100; i++) longArray.put(i);
            String truncatedJson = DynamicPreview.load(longArray, 0).text();
            check(truncatedJson.length() <= 2000 && truncatedJson.contains("84 more items"),
                    "JSON array preview is bounded and reports omitted entries");
            var doubles = DynamicPreview.load(new double[] { 0.1, 0.25, -3, 42 }, 0);
            check(doubles.text().equals("[0.1, 0.25, -3, 42]") && doubles.summary().contains("min -3"), "primitive arrays render inline with stats");
            java.util.Map<String, Object> map = new java.util.LinkedHashMap<>(); map.put("steps", 30); map.put("seed", null);
            var mapPreview = DynamicPreview.load(map, 0);
            check(mapPreview.json() && mapPreview.text().contains("\"steps\": 30") && mapPreview.text().contains("\"seed\": null"), "maps render as JSON");
            record Point(double x, String name) { }
            check(DynamicPreview.load(new Point(1.5, "origin"), 0).text().contains("\"name\": \"origin\""), "records list their components");
            check(DynamicPreview.load("{\"a\": [1, 2]}", 0).text().startsWith("{\n  \"a\": ["), "JSON strings are pretty printed");
            var color = DynamicPreview.load(new java.awt.Color(255, 0, 0), 0);
            check(color.images().size() == 1 && color.text().startsWith("#FF0000"), "colors render a swatch");
            check(DynamicPreview.load(java.util.Optional.of(large), 0).images().size() == 1, "optionals are unwrapped");
            check(DynamicPreview.load(directory, 0).text().contains("wide.PNG"), "folders list their entries");
            List<Object> many = new ArrayList<>(); for (int i = 0; i < 100; i++) many.add(png);
            var grid = DynamicPreview.load(many, 0);
            check(grid.images().size() == 16 && grid.text().contains("100 total"), "bounded collection preview");
            check(DynamicPreview.load(List.of(obj.toFile(), png.toString()), 0).images().size() == 2, "mixed model/image file grid");
            Video video = new Video(List.of(large), null, 30, null, 3000, 1000, 1);
            check(DynamicPreview.load(video, 0).images().get(0).getWidth() <= DynamicPreview.SINGLE_SIZE && !video.isDisposed(), "borrowed video stays usable");
            lifecycle(png, large, video);
            Path clip = directory.resolve("clip.mp4");
            Process encoder = new ProcessBuilder(com.jinteractive.media.FFmpegUtil.getFFmpegPath(), "-nostdin", "-v", "error",
                    "-f", "lavfi", "-i", "color=c=red:s=640x360:d=0.3", "-y", clip.toString())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try { check(encoder.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) && encoder.exitValue() == 0, "video fixture encoder"); }
            finally { if (encoder.isAlive()) encoder.destroyForcibly(); }
            BufferedImage clipFrame = DynamicPreview.thumbnail(clip, 256, 0);
            check(clipFrame.getWidth() <= 256 && clipFrame.getHeight() <= 256, "file video decoded at thumbnail resolution");
            System.out.println("DynamicPreviewTest passed");
        } finally {
            try (var files = Files.walk(directory)) {
                for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
    private static void lifecycle(Path png, BufferedImage source, Video video) throws Exception {
        GraphicsPanel panel = new GraphicsPanel(60) {
            public void init() {} public void drawGui(Graphics2D g) {} public void draw(Graphics2D g) {}
            public void update(float delta) {} public void onMouseDrag(ButtonType button) {}
        };
        DynamicDisplay display = new DynamicDisplay(panel, new Camera(panel, 0, 0));
        var previewField = DynamicDisplay.class.getDeclaredField("preview"); previewField.setAccessible(true);
        var valueField = DynamicDisplay.class.getDeclaredField("value"); valueField.setAccessible(true);
        var timerField = DynamicDisplay.class.getDeclaredField("videoPreviewTimer"); timerField.setAccessible(true);
        try {
            display.setValue(png);
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (((DynamicPreview.Result) previewField.get(display)).images().isEmpty() && System.nanoTime() < deadline) Thread.sleep(10);
            Object cached = previewField.get(display);
            check(!((DynamicPreview.Result) cached).images().isEmpty(), "async preview completes");
            display.setValue(png);
            check(previewField.get(display) == cached, "repeated hover reuses thumbnail");
            display.setValue(video);
            check(((javax.swing.Timer) timerField.get(display)).isRunning(), "video timer starts only for video");
            display.setValue(source);
            display.setValue(null);
            Thread.sleep(50);
            check(valueField.get(display) == null && ((DynamicPreview.Result) previewField.get(display)).images().isEmpty(), "stale requests cannot publish after hover clears");
            check(!((javax.swing.Timer) timerField.get(display)).isRunning(), "timer stops when video leaves");
        } finally { display.destroy(); }
        check(valueField.get(display) == null, "destroy releases source");
        check(source.getRGB(0, 0) == 0xffff0000 && !video.isDisposed(), "caller media ownership preserved");
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
