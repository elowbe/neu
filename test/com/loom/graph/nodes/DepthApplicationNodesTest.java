package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import javax.sound.sampled.AudioFormat;

import com.jinteractive.media.Video;
import com.loom.graph.Graph;

/** Regression checks. */
public final class DepthApplicationNodesTest {
    @Test
    void regression() throws Exception {
        zeroTiltPreservesColor();
        meshStretchesDisocclusions();
        nearerSurfaceWinsInBothDirections();
        bordersStayCovered();
        depthFormatsAndSizesAgree();
        croppedImagesRespectRasterOffsets();
        singletonDimensionsStillRender();
        videoMatchesImagesAndPreservesMetadata();
        fileBackedInputsStreamThroughTheLastFrame();
        gpuRasterMatchesCpuExactly();
        failuresClearOutputAndCanRecover();
        System.out.println("Depth application node tests passed");
    }

    private static void zeroTiltPreservesColor() {
        BufferedImage color = gradient(24, 16);
        BufferedImage result = render(color, gray(3, 2, BufferedImage.TYPE_BYTE_GRAY, 255), 0, 0);
        samePixels(color, result, "Zero tilt must preserve the source pixels");
        check(result != color, "The result must be independently owned");
        samePixels(color, render(color, gray(24, 16, BufferedImage.TYPE_BYTE_GRAY, 128), 2, -1),
                "Depth 128 must remain stationary with Loom's existing tilt units");
    }

    private static void meshStretchesDisocclusions() {
        BufferedImage color = solid(20, 8, 0x0000FF);
        BufferedImage depth = gray(20, 8, BufferedImage.TYPE_BYTE_GRAY, 0);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                color.setRGB(x, y, 0xFF0000);
                depth.getRaster().setSample(x, y, 0, 255);
            }
        }
        int pixel = render(color, depth, -0.4, 0).getRGB(8, 4);
        int red = (pixel >> 16) & 255, blue = pixel & 255;
        check(red > 60 && blue > 60 && red + blue >= 254,
                "Connected triangles must interpolate red and blue across the exposed gap");

        BufferedImage shifted = render(gradient(24, 16), gray(24, 16, BufferedImage.TYPE_BYTE_GRAY, 0),
                -0.2, -0.2);
        check(shifted.getRGB(8, 8) == gradient(24, 16).getRGB(6, 6),
                "Tilt -0.2 at far depth must move an interior pixel two pixels on both axes");
    }

    private static void nearerSurfaceWinsInBothDirections() {
        for (boolean nearOnLeft : new boolean[] {true, false}) {
            BufferedImage color = solid(40, 8, 0x0000FF);
            BufferedImage depth = gray(40, 8, BufferedImage.TYPE_BYTE_GRAY, 0);
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 40; x++) {
                    if ((x < 20) == nearOnLeft) {
                        color.setRGB(x, y, 0xFF0000);
                        depth.getRaster().setSample(x, y, 0, 255);
                    }
                }
            }
            BufferedImage result = render(color, depth, nearOnLeft ? 1 : -1, 0);
            check((result.getRGB(nearOnLeft ? 25 : 15, 4) & 0xFFFFFF) == 0xFF0000,
                    "Near red geometry must hide far blue geometry regardless of traversal order");
        }
    }

    private static void bordersStayCovered() {
        BufferedImage color = solid(32, 24, 0xFFFFFF);
        BufferedImage depth = gray(32, 24, BufferedImage.TYPE_BYTE_GRAY, 0);
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < 32; x++) {
                depth.getRaster().setSample(x, y, 0, (x * 31 + y * 17) % 256);
            }
        }
        for (double tx : new double[] {-1.2, 0, 1.2}) {
            for (double ty : new double[] {-0.7, 0, 0.7}) {
                samePixels(color, render(color, depth, tx, ty),
                        "Mesh and border filling must not leave black or transparent holes");
            }
        }
    }

    private static void depthFormatsAndSizesAgree() {
        BufferedImage color = gradient(24, 16);
        BufferedImage byteDepth = gray(3, 2, BufferedImage.TYPE_BYTE_GRAY, 0);
        BufferedImage shortDepth = gray(3, 2, BufferedImage.TYPE_USHORT_GRAY, 0);
        BufferedImage rgbDepth = solid(3, 2, 0);
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 3; x++) {
                int value = 32 + x * 70 + y * 23;
                byteDepth.getRaster().setSample(x, y, 0, value);
                shortDepth.getRaster().setSample(x, y, 0, value * 257);
                rgbDepth.setRGB(x, y, value * 0x010101);
            }
        }
        BufferedImage expected = render(color, byteDepth, 0.6, -0.35);
        samePixels(expected, render(color, shortDepth, 0.6, -0.35),
                "Resizing 16-bit gray must preserve linear depth");
        samePixels(expected, render(color, rgbDepth, 0.6, -0.35),
                "RGB and raw gray representations of the same depth must agree");
        samePixels(render(color, gray(24, 16, BufferedImage.TYPE_BYTE_GRAY, 64), 0.6, -0.35),
                render(color, gray(48, 32, BufferedImage.TYPE_USHORT_GRAY, 64 * 257), 0.6, -0.35),
                "A larger depth image must fit the color image without enlarging the output");
    }

    private static void croppedImagesRespectRasterOffsets() {
        BufferedImage color = gradient(30, 22).getSubimage(3, 4, 24, 16);
        BufferedImage depth = gray(30, 22, BufferedImage.TYPE_USHORT_GRAY, 65535);
        BufferedImage croppedDepth = depth.getSubimage(3, 4, 24, 16);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 24; x++) {
                croppedDepth.getRaster().setSample(x, y, 0, 64 * 257);
            }
        }
        BufferedImage colorCopy = solid(24, 16, 0);
        colorCopy.setRGB(0, 0, 24, 16, pixels(color), 0, 24);
        samePixels(render(colorCopy, gray(24, 16, BufferedImage.TYPE_USHORT_GRAY, 64 * 257), 0.5, 0.3),
                render(color, croppedDepth, 0.5, 0.3), "Cropped color and depth rasters must use their own pixels");
    }

    private static void singletonDimensionsStillRender() {
        for (int[] size : new int[][] {{1, 1}, {1, 16}, {24, 1}}) {
            BufferedImage color = solid(size[0], size[1], 0xDA7248);
            samePixels(color, render(color, gray(2, 2, BufferedImage.TYPE_BYTE_GRAY, 255), 0.6, -0.4),
                    "Singleton image dimensions must not produce an empty mesh");
        }
    }

    private static void videoMatchesImagesAndPreservesMetadata() {
        List<BufferedImage> colors = List.of(gradient(24, 16), solid(24, 16, 0xDDAA44),
                solid(24, 16, 0x55AACC), gradient(24, 16));
        List<BufferedImage> depths = List.of(gray(48, 32, BufferedImage.TYPE_BYTE_GRAY, 64),
                gray(3, 2, BufferedImage.TYPE_USHORT_GRAY, 190 * 257),
                gray(24, 16, BufferedImage.TYPE_BYTE_GRAY, 255),
                gray(3, 2, BufferedImage.TYPE_BYTE_GRAY, 32));
        byte[] audio = {1, 2, 3, 4};
        AudioFormat format = new AudioFormat(48000, 16, 1, true, false);
        Video color = new Video(colors, audio, 24, format, 24, 16, 4.0 / 24);
        Video depth = new Video(depths, null, 24, null, 48, 32, 4.0 / 24);
        DepthApplicationVideoNode node = videoNode(color, depth);
        List<Video> outputs = new ArrayList<>();
        try {
            for (int run = 0; run < 3; run++) {
                node.execute();
                Video output = (Video) node.getAttribute("output-video").getValue();
                check(output != null, "Video execution failed: " + node.getAttribute("error").getValue());
                outputs.add(output);
                check(output.getFrameCount() == colors.size(), "Video frame count must be retained");
                check(output.getWidth() == 24 && output.getHeight() == 16, "Video dimensions must match color");
                check(output.getFrameRate() == 24 && output.getDuration() == color.getDuration(),
                        "Video timing must be retained");
                check(Arrays.equals(audio, output.getAudioData()) && output.getAudioFormat().matches(format),
                        "Color video audio and its format must be retained");
                for (int i = 0; i < colors.size(); i++) {
                    samePixels(render(colors.get(i), depths.get(i), 0.7, -0.4), output.getFrames().get(i),
                            "Parallel video frames must match image-node output in source order on every run");
                }
            }
        } finally {
            outputs.forEach(Video::dispose);
            color.dispose();
            depth.dispose();
        }
    }

    /**
     * The Vulkan rasterizer must reproduce the CPU raster bit for bit, holes
     * included, across frame shapes, depth formats and steep tilts. Skipped
     * when no usable Vulkan device exists (or -Dloom.depth.gpu=false).
     */
    private static void gpuRasterMatchesCpuExactly() {
        DepthApplicationVulkan gpu = DepthApplicationVulkan.shared();
        if (gpu == null) {
            System.out.println("Skipping GPU raster parity: Vulkan unavailable");
            return;
        }
        Random random = new Random(7);
        int[][] sizes = {{2, 2}, {1, 9}, {13, 1}, {37, 23}, {64, 48}, {131, 77}};
        try {
            for (int[] size : sizes) {
                for (int trial = 0; trial < 6; trial++) {
                    int w = size[0], h = size[1];
                    BufferedImage color = solid(w, h, 0);
                    BufferedImage depth = gray(w + trial, h + trial % 2,
                            trial % 2 == 0 ? BufferedImage.TYPE_USHORT_GRAY : BufferedImage.TYPE_BYTE_GRAY, 0);
                    for (int y = 0; y < h; y++) {
                        for (int x = 0; x < w; x++) {
                            color.setRGB(x, y, random.nextInt(0x1000000));
                        }
                    }
                    int max = depth.getType() == BufferedImage.TYPE_BYTE_GRAY ? 255 : 65535;
                    for (int y = 0; y < depth.getHeight(); y++) {
                        for (int x = 0; x < depth.getWidth(); x++) {
                            // Noise plus a hard step, so folds, ties and disocclusions all occur.
                            int step = x > depth.getWidth() / 2 ? max / 2 : 0;
                            depth.getRaster().setSample(x, y, 0, Math.min(max, step + random.nextInt(max / 2 + 1)));
                        }
                    }
                    double scale = trial < 3 ? 1 : 25;
                    double tx = (random.nextDouble() * 2 - 1) * scale, ty = (random.nextDouble() * 2 - 1) * scale;
                    DepthApplicationSupport.Mesh mesh = DepthApplicationSupport.mesh(color, depth, tx, ty);
                    int[] cpu = new int[mesh.width() * mesh.height()];
                    int[] gpuOut = new int[cpu.length];
                    DepthApplicationSupport.rasterize(mesh, cpu);
                    gpu.rasterize(mesh, gpuOut);
                    check(Arrays.equals(cpu, gpuOut), "GPU raster must equal the CPU raster for " + w + "x" + h
                            + " at tilt " + tx + ", " + ty);
                }
            }
        } finally {
            gpu.trim();
        }
    }

    /**
     * File-backed inputs (as ReadFileNode produces) must be streamed in order:
     * per-frame seeking used to miss the final frame ("Failed to decode frame N").
     */
    private static void fileBackedInputsStreamThroughTheLastFrame() throws Exception {
        List<BufferedImage> colors = new ArrayList<>(), depths = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            BufferedImage color = gradient(32, 24);
            color.setRGB(i % 32, i % 24, 0xFFFFFF);
            colors.add(color);
            depths.add(gray(32, 24, BufferedImage.TYPE_BYTE_GRAY, 40 + i * 6));
        }
        java.nio.file.Path colorFile = java.nio.file.Files.createTempFile("depth_color_", ".mp4");
        java.nio.file.Path depthFile = java.nio.file.Files.createTempFile("depth_depth_", ".mp4");
        Video color = null, depth = null, output = null;
        try {
            new Video(colors, null, 30, null, 32, 24, 1.0).saveToFile(colorFile.toString());
            new Video(depths, null, 30, null, 32, 24, 1.0).saveToFile(depthFile.toString());
            color = Video.loadFromFile(colorFile.toString());
            depth = Video.loadFromFile(depthFile.toString());
            DepthApplicationVideoNode node = videoNode(color, depth);
            node.execute();
            output = (Video) node.getAttribute("output-video").getValue();
            check(output != null, "File-backed video failed: " + node.getAttribute("error").getValue());
            check(output.getFrameCount() == 30, "Every frame must be processed, got " + output.getFrameCount());
            java.util.Iterator<BufferedImage> in = color.getFrames().iterator(), d = depth.getFrames().iterator(),
                    out = output.getFrames().iterator();
            int frames = 0;
            while (out.hasNext()) {
                samePixels(render(in.next(), d.next(), 0.7, -0.4), out.next(),
                        "Streamed frame " + frames + " must match the image node on the decoded inputs");
                frames++;
            }
            check(frames == 30, "The encoded output must decode to every frame, got " + frames);
            check(output.getFrames().get(29) != null, "The last frame must also be reachable by index");
        } finally {
            for (Video v : new Video[] {color, depth, output}) {
                if (v != null) {
                    v.dispose();
                }
            }
            java.nio.file.Files.deleteIfExists(colorFile);
            java.nio.file.Files.deleteIfExists(depthFile);
        }
    }

    private static void failuresClearOutputAndCanRecover() {
        BufferedImage color = gradient(24, 16);
        BufferedImage depth = gray(3, 2, BufferedImage.TYPE_BYTE_GRAY, 255);
        DepthApplicationNode node = new DepthApplicationNode(new Graph());
        node.setAttribute("color-image", color);
        node.setAttribute("depth-image", depth);
        node.setAttribute("tilt-x", 0);
        node.setAttribute("tilt-y", 0);
        node.execute();
        for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY}) {
            node.setAttribute("tilt-x", invalid);
            node.execute();
            check(node.getAttribute("output-image").getValue() == null, "Invalid tilt must clear stale output");
            check(node.getAttribute("error").getValue() != null, "Invalid tilt must report an error");
        }
        node.setAttribute("tilt-x", 0);
        node.setAttribute("depth-image", null);
        node.execute();
        check(node.getAttribute("output-image").getValue() == null, "Missing depth must fail");
        node.setAttribute("depth-image", depth);
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Successful execution must clear the previous error");

        Video colorVideo = new Video(List.of(color), null, 24, null, 24, 16, 1.0 / 24);
        Video emptyDepth = new Video(List.of(), null, 24, null, 3, 2, 0);
        Video depthVideo = new Video(List.of(depth), null, 24, null, 3, 2, 1.0 / 24);
        DepthApplicationVideoNode video = videoNode(colorVideo, emptyDepth);
        try {
            video.execute();
            check(video.getAttribute("output-video").getValue() == null, "Mismatched frame counts must fail");
            check(video.getAttribute("error").getValue().toString().contains("same number of frames"),
                    "Mismatched frame counts must explain the failure");
            video.setAttribute("depth-video", depthVideo);
            video.execute();
            check(video.getAttribute("error").getValue() == null, "Video success must clear the previous error");
        } finally {
            video.onGraphReset();
            emptyDepth.dispose();
        }
    }

    private static DepthApplicationVideoNode videoNode(Video color, Video depth) {
        DepthApplicationVideoNode node = new DepthApplicationVideoNode(new Graph());
        node.setAttribute("color-video", color);
        node.setAttribute("depth-video", depth);
        node.setAttribute("tilt-x", 0.7);
        node.setAttribute("tilt-y", -0.4);
        return node;
    }

    private static BufferedImage render(BufferedImage color, BufferedImage depth, double tx, double ty) {
        DepthApplicationNode node = new DepthApplicationNode(new Graph());
        node.setAttribute("color-image", color);
        node.setAttribute("depth-image", depth);
        node.setAttribute("tilt-x", tx);
        node.setAttribute("tilt-y", ty);
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Image execution failed: " + node.getAttribute("error").getValue());
        return (BufferedImage) node.getAttribute("output-image").getValue();
    }

    private static BufferedImage gradient(int w, int h) {
        BufferedImage image = solid(w, h, 0);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                image.setRGB(x, y, ((20 + x * 7) << 16) | ((20 + y * 9) << 8) | 60);
            }
        }
        return image;
    }

    private static BufferedImage solid(int w, int h, int rgb) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] pixels = new int[w * h];
        Arrays.fill(pixels, rgb);
        image.setRGB(0, 0, w, h, pixels, 0, w);
        return image;
    }

    private static BufferedImage gray(int w, int h, int type, int value) {
        BufferedImage image = new BufferedImage(w, h, type);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                image.getRaster().setSample(x, y, 0, value);
            }
        }
        return image;
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static void samePixels(BufferedImage expected, BufferedImage actual, String message) {
        check(actual != null && expected.getWidth() == actual.getWidth() && expected.getHeight() == actual.getHeight(),
                message + " (dimensions)");
        check(Arrays.equals(pixels(expected), pixels(actual)), message + " (pixels)");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
