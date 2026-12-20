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
import com.loom.graph.nodes.VideoStreaming.FrameCursor;
import com.loom.graph.nodes.VideoCompositeSupport.GpuComposer;
import com.loom.graph.nodes.VideoCompositeSupport.Layout;

/** Regression checks requiring FFmpeg on the path. */
public final class VideoSideStitchNodeTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        layoutIsEvenAndKeepsAspect();
        unscaledSidesCopyExactly();
        stackedLayoutIsEvenAndKeepsAspect();
        unscaledStackCopiesExactly();
        gpuComposeMatchesCpuExactly();
        cursorLoopsInMemoryAndFileBackedFrames();
        stitchesIntoFileBackedVideoWithAudio();
        stacksTopAndBottom();
        autoFollowsOrientation();
        failuresReportErrors();
        System.out.println("Video side stitch node tests passed");
    }

    private static void layoutIsEvenAndKeepsAspect() {
        Layout layout = Layout.sideBySide(640, 360, 101, 51);
        check(layout.height() == 360, "Height is the taller input's");
        check(layout.left().width() == 640, "The taller side keeps its width");
        check(layout.width() % 2 == 0 && layout.height() % 2 == 0, "Dimensions must be even for yuv420p");
        Layout odd = Layout.sideBySide(33, 17, 20, 9);
        check(odd.height() == 18 && odd.width() % 2 == 0, "Odd sizes round up to even");
    }

    private static void unscaledSidesCopyExactly() {
        Random random = new Random(3);
        int[] left = randomPixels(random, 6 * 4), right = randomPixels(random, 2 * 4);
        Layout layout = Layout.sideBySide(6, 4, 2, 4);
        byte[] out = new byte[layout.frameBytes()];
        VideoCompositeSupport.composeCpu(layout, layout.tables(), left, right, out);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 8; x++) {
                int expected = x < 6 ? left[y * 6 + x] : right[y * 2 + x - 6];
                int b = (y * 8 + x) * 3;
                int actual = ((out[b + 2] & 255) << 16) | ((out[b + 1] & 255) << 8) | (out[b] & 255);
                check(actual == expected, "Unscaled pixels must be copied as bgr24");
            }
        }
    }

    private static void stackedLayoutIsEvenAndKeepsAspect() {
        Layout layout = Layout.stacked(640, 360, 51, 101);
        check(layout.width() == 640, "Width is the wider input's");
        check(layout.left().height() == 360 && layout.right().y() == 360, "The top keeps its height");
        check(layout.width() % 2 == 0 && layout.height() % 2 == 0, "Dimensions must be even for yuv420p");
        check(Math.abs(layout.right().height() - 101 * 640 / 51.0) <= 1, "The bottom keeps its aspect ratio");
    }

    private static void unscaledStackCopiesExactly() {
        Random random = new Random(4);
        int[] top = randomPixels(random, 4 * 2), bottom = randomPixels(random, 4 * 6);
        Layout layout = Layout.stacked(4, 2, 4, 6);
        check(layout.width() == 4 && layout.height() == 8, "Equal widths stack without scaling");
        byte[] out = new byte[layout.frameBytes()];
        VideoCompositeSupport.composeCpu(layout, layout.tables(), top, bottom, out);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 4; x++) {
                int expected = y < 2 ? top[y * 4 + x] : bottom[(y - 2) * 4 + x];
                int b = (y * 4 + x) * 3;
                int actual = ((out[b + 2] & 255) << 16) | ((out[b + 1] & 255) << 8) | (out[b] & 255);
                check(actual == expected, "Stacked pixels must be copied as bgr24 at (" + x + "," + y + ")");
            }
        }
    }

    private static void gpuComposeMatchesCpuExactly() {
        Random random = new Random(11);
        int[][] sizes = {{6, 4, 2, 4}, {33, 17, 20, 9}, {64, 48, 37, 23}, {320, 180, 97, 61}, {16, 9, 9, 16}};
        for (int k = 0; k < sizes.length * 2; k++) {
            int[] s = sizes[k % sizes.length];
            boolean stacked = k >= sizes.length;
            Layout layout = stacked ? Layout.stacked(s[0], s[1], s[2], s[3])
                    : Layout.sideBySide(s[0], s[1], s[2], s[3]);
            int[] tables = layout.tables();
            try (GpuComposer gpu = GpuComposer.create(layout, tables)) {
                if (gpu == null) {
                    System.out.println("Skipping GPU stitch parity: Vulkan unavailable");
                    return;
                }
                for (int trial = 0; trial < 3; trial++) {
                    int[] left = randomPixels(random, s[0] * s[1]), right = randomPixels(random, s[2] * s[3]);
                    byte[] cpu = new byte[layout.frameBytes()], gpuOut = new byte[layout.frameBytes()];
                    VideoCompositeSupport.composeCpu(layout, tables, left, right, cpu);
                    gpu.setLeft(left);
                    gpu.setRight(right);
                    gpu.compose(gpuOut);
                    check(Arrays.equals(cpu, gpuOut), "GPU stitch must equal CPU stitch for " + Arrays.toString(s)
                            + (stacked ? " stacked" : " side by side"));
                }
            }
        }
    }

    private static void cursorLoopsInMemoryAndFileBackedFrames() throws Exception {
        List<BufferedImage> frames = List.of(solid(4, 4, 0x110000), solid(4, 4, 0x220000), solid(4, 4, 0x330000));
        Video memory = new Video(frames, null, 10, null, 4, 4, 0.3);
        Path file = Files.createTempFile("stitch_cursor_", ".mp4");
        try {
            memory.saveToFile(file.toString());
            Video backed = Video.loadFromFile(file.toString());
            for (Video video : List.of(memory, backed)) {
                try (FrameCursor cursor = new FrameCursor(video)) {
                    int[] order = {0, 0, 1, 2, 0, 1, 1, 2};
                    int[] reds = new int[order.length];
                    BufferedImage current = null;
                    for (int i = 0; i < order.length; i++) {
                        BufferedImage next = cursor.advanceTo(order[i]);
                        check((next == null) == (i > 0 && order[i] == order[i - 1]),
                                "Cursor returns a frame exactly when the index changes");
                        current = next == null ? current : next;
                        reds[i] = (current.getRGB(1, 1) >> 16) & 255;
                    }
                    for (int i = 0; i < order.length; i++) {
                        int expected = 0x11 * (order[i] + 1);
                        check(Math.abs(reds[i] - expected) <= 6,
                                "Cursor must loop back to the first frame (" + video + ")");
                    }
                }
            }
            backed.dispose();
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void stitchesIntoFileBackedVideoWithAudio() {
        // Left: 6 frames at 12 fps with audio; right: 5 taller frames at 24 fps.
        List<BufferedImage> leftFrames = new ArrayList<>(), rightFrames = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            leftFrames.add(solid(32, 18, 0xC81E1E));
        }
        for (int i = 0; i < 5; i++) {
            rightFrames.add(solid(20, 36, 0x1E1EC8));
        }
        AudioFormat format = new AudioFormat(8000, 16, 1, true, false);
        byte[] audio = new byte[8000]; // 0.5 s of silence
        Video left = new Video(leftFrames, audio, 12, format, 32, 18, 0.5);
        Video right = new Video(rightFrames, null, 24, null, 20, 36, 5 / 24.0);
        VideoSideStitchNode node = new VideoSideStitchNode(new Graph());
        node.setAttributeValue("leftVideo", left);
        node.setAttributeValue("rightVideo", right);
        node.execute();
        Video output = (Video) node.getAttribute("outputVideo").getValue();
        check(output != null, "Stitch failed: " + node.getAttribute("error").getValue());
        try {
            check(output.getSourcePath() != null, "Output must be file-backed, not held in memory");
            check(output.getWidth() == 64 + 20 && output.getHeight() == 36,
                    "Output is both sides at the taller height: " + output.getWidth() + "x" + output.getHeight());
            check(Math.abs(output.getFrameRate() - 24) < 0.01, "Output uses the higher frame rate");
            check(output.getFrameCount() == 12, "Slower left frames repeat to fill 12 frames, got "
                    + output.getFrameCount());
            check(output.getAudioFormat() != null, "Left audio must be kept");
            check("SBS".equals(node.getAttribute("arrangementUsed").getValue()),
                    "The default side-by-side arrangement reports SBS");
            BufferedImage first = output.getFrames().iterator().next();
            int l = first.getRGB(16, 18), r = first.getRGB(74, 18);
            check(((l >> 16) & 255) > 150 && (l & 255) < 80, "Left side shows the left video");
            check((r & 255) > 150 && ((r >> 16) & 255) < 80, "Right side shows the right video");
            Path path = Path.of(output.getSourcePath());
            node.onGraphReset();
            check(!Files.exists(path), "Resetting the graph must delete the output's temp file");
        } finally {
            output.dispose();
        }
    }

    private static void stacksTopAndBottom() {
        Video top = new Video(List.of(solid(32, 18, 0xC81E1E), solid(32, 18, 0xC81E1E)), null, 24, null, 32, 18,
                2 / 24.0);
        Video bottom = new Video(List.of(solid(20, 36, 0x1E1EC8), solid(20, 36, 0x1E1EC8)), null, 24, null, 20,
                36, 2 / 24.0);
        VideoSideStitchNode node = new VideoSideStitchNode(new Graph());
        node.setAttributeValue("leftVideo", top);
        node.setAttributeValue("rightVideo", bottom);
        node.setAttributeValue("arrangement", "top-bottom");
        node.execute();
        Video output = (Video) node.getAttribute("outputVideo").getValue();
        check(output != null, "Stacking failed: " + node.getAttribute("error").getValue());
        try {
            // Width 32; the top keeps 18 rows, the bottom scales 36 * 32 / 20 = 57.6 -> 58.
            check(output.getWidth() == 32 && output.getHeight() == 18 + 58,
                    "Output is both videos at the wider width: " + output.getWidth() + "x" + output.getHeight());
            BufferedImage first = output.getFrames().iterator().next();
            int t = first.getRGB(16, 8), b = first.getRGB(16, 50);
            check(((t >> 16) & 255) > 150 && (t & 255) < 80, "The left video goes on top");
            check((b & 255) > 150 && ((b >> 16) & 255) < 80, "The right video goes on the bottom");
            check("TB".equals(node.getAttribute("arrangementUsed").getValue()), "top-bottom reports TB");
        } finally {
            node.onGraphReset();
        }

        node.setAttributeValue("arrangement", "diagonal");
        node.execute();
        check(node.getAttribute("outputVideo").getValue() == null
                && String.valueOf(node.getAttribute("error").getValue()).contains("arrangement"),
                "An unknown arrangement must be reported");
        check(node.getAttribute("arrangementUsed").getValue() == null, "A failure clears arrangementUsed");
    }

    /** auto: landscape (and square) sit side by side, portrait stacks; arrangementUsed says which. */
    private static void autoFollowsOrientation() {
        Object[][] cases = {
                // left w, h, right w, h, expected arrangementUsed, expected width, height
                {32, 18, 32, 18, "SBS", 64, 18}, // landscape
                {18, 32, 18, 32, "TB", 18, 64}, // portrait
                {20, 20, 20, 20, "SBS", 40, 20}, // square
                // Decided by leftVideo. Both scale to the wider width, 32: the top
                // to 32x57, the bottom stays 32x18 plus a row to make the height even.
                {18, 32, 32, 18, "TB", 32, 76},
        };
        for (Object[] c : cases) {
            int lw = (int) c[0], lh = (int) c[1], rw = (int) c[2], rh = (int) c[3];
            Video left = new Video(List.of(solid(lw, lh, 0x808080)), null, 24, null, lw, lh, 1 / 24.0);
            Video right = new Video(List.of(solid(rw, rh, 0x808080)), null, 24, null, rw, rh, 1 / 24.0);
            VideoSideStitchNode node = new VideoSideStitchNode(new Graph());
            node.setAttributeValue("leftVideo", left);
            node.setAttributeValue("rightVideo", right);
            node.setAttributeValue("arrangement", "auto");
            node.execute();
            Video output = (Video) node.getAttribute("outputVideo").getValue();
            String label = lw + "x" + lh + " + " + rw + "x" + rh;
            check(output != null, "auto failed for " + label + ": " + node.getAttribute("error").getValue());
            check(c[4].equals(node.getAttribute("arrangementUsed").getValue()),
                    "auto must choose " + c[4] + " for " + label + ", got "
                            + node.getAttribute("arrangementUsed").getValue());
            check(output.getWidth() == (int) c[5] && output.getHeight() == (int) c[6], "auto output size for "
                    + label + " was " + output.getWidth() + "x" + output.getHeight());
            node.onGraphReset();
            check(node.getAttribute("arrangementUsed").getValue() == null, "Reset clears arrangementUsed");
        }
    }

    private static void failuresReportErrors() {
        VideoSideStitchNode node = new VideoSideStitchNode(new Graph());
        node.setAttributeValue("leftVideo", new Video(List.of(solid(4, 4, 0)), null, 10, null, 4, 4, 0.1));
        node.execute();
        check(node.getAttribute("outputVideo").getValue() == null, "Missing input must clear output");
        check(String.valueOf(node.getAttribute("error").getValue()).contains("required"),
                "Missing input must explain the failure");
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
