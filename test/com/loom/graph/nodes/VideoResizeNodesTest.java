package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import javax.sound.sampled.AudioFormat;

import com.jinteractive.media.Video;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.VideoCompositeSupport.Filter;
import com.loom.graph.nodes.VideoCompositeSupport.GpuComposer;
import com.loom.graph.nodes.VideoCompositeSupport.Layout;

/**
 * Regression checks for ResizeVideoNode, ScaleVideoNode and
 * ResizeVideoKeepAspectRatioNode. Requires
 * FFmpeg on the path.
 */
public final class VideoResizeNodesTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        tapWeightsAlwaysSumTo256();
        nearestCopiesSourcePixels();
        smoothAveragesWhenShrinking();
        smoothMatchesBilinearWhenEnlarging();
        gpuResampleMatchesCpuExactly();
        resizeHonorsExactOddSizes();
        scaleUsesFactorAndNearestByDefault();
        keepAspectFitsRoundsToEvenAndKeepsAudio();
        unchangedSizesPassThrough();
        failuresReportErrors();
        System.out.println("Video resize node tests passed");
    }

    private static void tapWeightsAlwaysSumTo256() {
        int[] sizes = {1, 2, 3, 7, 16, 33, 100, 257, 1000};
        for (Filter filter : Filter.values()) {
            for (int source : sizes) {
                for (int out : sizes) {
                    int[] t = Layout.scaled(source, 1, out, 1, filter).tables();
                    for (int x = 0; x < out; x++) {
                        int first = t[3 * x], count = t[3 * x + 1], offset = t[3 * x + 2], sum = 0;
                        check(first >= 0 && count >= 1 && first + count <= source,
                                filter + " taps for " + source + "->" + out + " stay inside the source");
                        for (int k = 0; k < count; k++) {
                            check(t[offset + k] >= 0, "Tap weights are never negative");
                            sum += t[offset + k];
                        }
                        check(sum == 256, filter + " weights for " + source + "->" + out + " sum to " + sum);
                    }
                }
            }
        }
    }

    private static void nearestCopiesSourcePixels() {
        int[] source = randomPixels(new Random(1), 3 * 2);
        int[] up = compose(Layout.scaled(3, 2, 6, 4, Filter.NEAREST), source);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 6; x++) {
                check(up[y * 6 + x] == source[(y / 2) * 3 + x / 2], "Nearest 2x enlargement duplicates pixels");
            }
        }
        int[] big = randomPixels(new Random(2), 8 * 8);
        int[] down = compose(Layout.scaled(8, 8, 2, 2, Filter.NEAREST), big);
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 2; x++) {
                // Output center (x + 0.5) * 4 falls in source pixel 4x + 2.
                check(down[y * 2 + x] == big[(4 * y + 2) * 8 + 4 * x + 2], "Nearest reduction picks one pixel");
            }
        }
    }

    private static void smoothAveragesWhenShrinking() {
        int[] source = randomPixels(new Random(3), 4 * 4);
        int[] out = compose(Layout.scaled(4, 4, 2, 2, Filter.SMOOTH), source);
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 2; x++) {
                int expected = 0;
                for (int shift = 16; shift >= 0; shift -= 8) {
                    int sum = 0;
                    for (int dy = 0; dy < 2; dy++) {
                        for (int dx = 0; dx < 2; dx++) {
                            sum += (source[(2 * y + dy) * 4 + 2 * x + dx] >> shift) & 255;
                        }
                    }
                    expected |= ((sum * 2 + 4) / 8) << shift; // the mean, rounded half up
                }
                check(out[y * 2 + x] == expected, "Smooth 2x reduction is the mean of each 2x2 block");
            }
        }
        // A fine checkerboard averages to flat gray instead of aliasing.
        int[] checker = new int[64 * 64];
        for (int i = 0; i < checker.length; i++) {
            checker[i] = ((i / 64 + i % 64) & 1) == 0 ? 0xFFFFFF : 0;
        }
        for (int pixel : compose(Layout.scaled(64, 64, 8, 8, Filter.SMOOTH), checker)) {
            check(Math.abs((pixel & 255) - 128) <= 1, "Smooth reduction averages a checkerboard to gray");
        }
    }

    private static void smoothMatchesBilinearWhenEnlarging() {
        int[] source = randomPixels(new Random(4), 5 * 3);
        check(Arrays.equals(compose(Layout.scaled(5, 3, 13, 7, Filter.SMOOTH), source),
                compose(Layout.scaled(5, 3, 13, 7, Filter.BILINEAR), source)), "Smooth enlarges bilinearly");
    }

    private static void gpuResampleMatchesCpuExactly() {
        Random random = new Random(5);
        int[][] sizes = {{64, 48, 33, 17}, {37, 23, 101, 3}, {300, 7, 9, 5}, {16, 9, 16, 9}, {5, 5, 1, 1},
                {1920, 1080, 427, 240}};
        for (Filter filter : Filter.values()) {
            for (int[] s : sizes) {
                Layout layout = Layout.scaled(s[0], s[1], s[2], s[3], filter);
                int[] tables = layout.tables();
                try (GpuComposer gpu = GpuComposer.create(layout, tables)) {
                    if (gpu == null) {
                        System.out.println("Skipping GPU resize parity: Vulkan unavailable");
                        return;
                    }
                    gpu.setRight(new int[1]);
                    int[] source = randomPixels(random, s[0] * s[1]);
                    byte[] cpu = new byte[layout.frameBytes()], gpuOut = new byte[layout.frameBytes()];
                    Arrays.fill(gpuOut, (byte) 7); // the GPU must write every byte
                    VideoCompositeSupport.composeCpu(layout, tables, source, new int[1], cpu);
                    gpu.setLeft(source);
                    gpu.compose(gpuOut);
                    check(Arrays.equals(cpu, gpuOut), "GPU " + filter + " resize must equal CPU for "
                            + Arrays.toString(s));
                }
            }
        }
    }

    private static void resizeHonorsExactOddSizes() {
        Video input = video(64, 48, 6, 0x3C78B4, true);
        ResizeVideoNode node = new ResizeVideoNode(new Graph());
        node.setAttributeValue("inputVideo", input);
        node.setAttributeValue("width", 33);
        node.setAttributeValue("height", 17);
        Video output = run(node);
        try {
            check(output.getSourcePath() != null, "Output must be file-backed, not held in memory");
            check(output.getWidth() == 33 && output.getHeight() == 17, "Odd sizes are kept exactly: "
                    + output.getWidth() + "x" + output.getHeight());
            check(output.getFrameCount() == 6 && Math.abs(output.getFrameRate() - 24) < 0.01,
                    "Frame count and rate are kept");
            check(output.getAudioFormat() != null, "Audio is kept");
            List<BufferedImage> frames = new ArrayList<>();
            output.getFrames().iterator().forEachRemaining(frames::add);
            check(frames.size() == 6, "Every frame decodes, got " + frames.size());
            int c = frames.get(5).getRGB(16, 8);
            check(near(c, 0x3C78B4, 12), "Colors survive resizing, got " + Integer.toHexString(c));
            Path path = Path.of(output.getSourcePath());
            node.onGraphReset();
            check(!Files.exists(path), "Resetting the graph must delete the output's temp file");
        } finally {
            output.dispose();
            input.dispose();
        }
    }

    private static void scaleUsesFactorAndNearestByDefault() {
        // 1-pixel white/black stripes. Nearest 0.5x samples every odd (black)
        // column; smooth would average them to gray. Brightness is compared
        // because H.264 keeps it at full resolution.
        BufferedImage stripes = solid(40, 20, 0);
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 40; x += 2) {
                stripes.setRGB(x, y, 0xFFFFFF);
            }
        }
        Video input = new Video(List.of(stripes, stripes), null, 24, null, 40, 20, 2 / 24.0);
        for (String interpolation : new String[] {null, "smooth"}) {
            ScaleVideoNode node = new ScaleVideoNode(new Graph());
            node.setAttributeValue("inputVideo", input);
            node.setAttributeValue("scaleFactor", 0.5);
            if (interpolation != null) {
                node.setAttributeValue("interpolation", interpolation);
            }
            Video output = run(node);
            try {
                check(output.getWidth() == 20 && output.getHeight() == 10, "0.5x of 40x20 is 20x10");
                BufferedImage first = output.getFrames().iterator().next();
                int total = 0;
                for (int x = 2; x < 18; x++) {
                    total += first.getRGB(x, 5) & 255;
                }
                int mean = total / 16;
                if (interpolation == null) {
                    check(mean < 40, "Nearest (the default) keeps unblended stripes, mean " + mean);
                } else {
                    check(Math.abs(mean - 128) < 25, "Smooth averages the stripes to gray, mean " + mean);
                }
            } finally {
                node.onGraphReset();
            }
        }
        input.dispose();
    }

    private static void keepAspectFitsRoundsToEvenAndKeepsAudio() {
        Video input = video(64, 36, 4, 0x808080, true);
        ResizeVideoKeepAspectRatioNode node = new ResizeVideoKeepAspectRatioNode(new Graph());
        node.setAttributeValue("inputVideo", input);
        node.setAttributeValue("maxWidth", 40);
        node.setAttributeValue("maxHeight", 40);
        Video output = run(node);
        try {
            // scale = min(40 / 64, 40 / 36) = 0.625: 40 x 22.5 -> 40 x 23 -> even 40 x 24.
            check(output.getWidth() == 40 && output.getHeight() == 24, "Fits the box, rounded up to even: "
                    + output.getWidth() + "x" + output.getHeight());
            check(output.getAudioFormat() != null && output.getFrameCount() == 4, "Audio and frames are kept");
        } finally {
            node.onGraphReset();
            input.dispose();
        }
        Video small = video(20, 10, 2, 0x808080, false);
        node.setAttributeValue("inputVideo", small);
        node.setAttributeValue("maxWidth", 100);
        node.setAttributeValue("maxHeight", 100);
        Video enlarged = run(node);
        check(enlarged.getWidth() == 100 && enlarged.getHeight() == 50, "Small videos are enlarged to fit");
        node.onGraphReset();
        small.dispose();
    }

    private static void unchangedSizesPassThrough() {
        Video input = video(32, 18, 2, 0x123456, false);
        ResizeVideoNode resize = new ResizeVideoNode(new Graph());
        resize.setAttributeValue("inputVideo", input);
        resize.setAttributeValue("width", 32);
        resize.setAttributeValue("height", 18);
        check(run(resize) == input, "Resizing to the same size passes the input through");
        ScaleVideoNode scale = new ScaleVideoNode(new Graph());
        scale.setAttributeValue("inputVideo", input);
        scale.setAttributeValue("scaleFactor", 1.0);
        check(run(scale) == input, "Scale factor 1 passes the input through");
        resize.onGraphReset();
        scale.onGraphReset();
        check(!input.isDisposed(), "Reset must not dispose a passed-through input");
        input.dispose();
    }

    private static void failuresReportErrors() {
        Video input = video(8, 8, 1, 0, false);
        ScaleVideoNode scale = new ScaleVideoNode(new Graph());
        scale.setAttributeValue("inputVideo", input);
        for (double bad : new double[] {0, -1, 0.01}) {
            scale.setAttributeValue("scaleFactor", bad);
            scale.execute();
            check(scale.getAttribute("outputVideo").getValue() == null
                    && scale.getAttribute("error").getValue() != null, "Scale factor " + bad + " must fail");
        }
        ResizeVideoNode resize = new ResizeVideoNode(new Graph());
        resize.setAttributeValue("inputVideo", input);
        resize.setAttributeValue("width", 4);
        resize.setAttributeValue("height", 4);
        resize.setAttributeValue("interpolation", "cubic");
        resize.execute();
        check(String.valueOf(resize.getAttribute("error").getValue()).contains("interpolation"),
                "An unknown interpolation must be reported");
        resize.setAttributeValue("height", 0);
        resize.execute();
        check(resize.getAttribute("outputVideo").getValue() == null, "A zero height must fail");
        ResizeVideoKeepAspectRatioNode fit = new ResizeVideoKeepAspectRatioNode(new Graph());
        fit.execute();
        check(fit.getAttribute("error").getValue() != null, "Missing inputs must be reported");
        input.dispose();
    }

    private static Video run(Node node) {
        node.execute();
        Video output = (Video) node.getAttribute("outputVideo").getValue();
        check(output != null, node.getClass().getSimpleName() + " failed: " + node.getAttribute("error").getValue());
        return output;
    }

    /** Packed RGB of composing {@code source} through {@code layout} on the CPU. */
    private static int[] compose(Layout layout, int[] source) {
        byte[] out = new byte[layout.frameBytes()];
        VideoCompositeSupport.composeCpu(layout, layout.tables(), source, new int[1], out);
        int[] rgb = new int[layout.width() * layout.height()];
        for (int i = 0; i < rgb.length; i++) {
            rgb[i] = ((out[3 * i + 2] & 255) << 16) | ((out[3 * i + 1] & 255) << 8) | (out[3 * i] & 255);
        }
        return rgb;
    }

    private static Video video(int w, int h, int frames, int rgb, boolean audio) {
        List<BufferedImage> list = new ArrayList<>();
        for (int i = 0; i < frames; i++) {
            list.add(solid(w, h, rgb));
        }
        AudioFormat format = audio ? new AudioFormat(8000, 16, 1, true, false) : null;
        return new Video(list, audio ? new byte[2 * 8000 * frames / 24] : null, 24, format, w, h, frames / 24.0);
    }

    private static boolean near(int rgb, int expected, int tolerance) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs(((rgb >> shift) & 255) - ((expected >> shift) & 255)) > tolerance) {
                return false;
            }
        }
        return true;
    }

    private static int[] randomPixels(Random random, int count) {
        int[] pixels = new int[count];
        for (int i = 0; i < count; i++) {
            pixels[i] = random.nextInt(0x1000000);
        }
        return pixels;
    }

    private static BufferedImage solid(int w, int h, int rgb) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] pixels = new int[w * h];
        Arrays.fill(pixels, rgb);
        image.setRGB(0, 0, w, h, pixels, 0, w);
        return image;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
