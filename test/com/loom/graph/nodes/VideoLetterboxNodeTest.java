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
import com.loom.graph.nodes.VideoCompositeSupport.GpuComposer;
import com.loom.graph.nodes.VideoCompositeSupport.Layout;

/** Regression checks requiring FFmpeg on the path. */
public final class VideoLetterboxNodeTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        centeredLayoutIsEven();
        barsAreBlackAndVideoIsCopied();
        gpuLetterboxMatchesCpuExactly();
        portraitVideoIsLetterboxedIntoFileBackedVideo();
        landscapePassesThroughUntouched();
        failuresReportErrors();
        System.out.println("Video letterbox node tests passed");
    }

    private static void centeredLayoutIsEven() {
        Layout layout = Layout.centered(1080, 1920, 2560, 1920);
        check(layout.width() == 2560 && layout.height() == 1920, "Canvas keeps the requested size");
        check(layout.left().x() == 740 && layout.left().y() == 0, "Video is centered horizontally");
        Layout odd = Layout.centered(7, 13, 17, 13);
        check(odd.width() == 18 && odd.height() == 14, "Odd canvas sizes round up to even");
    }

    private static void barsAreBlackAndVideoIsCopied() {
        int[] source = randomPixels(new Random(5), 4 * 6);
        Layout layout = Layout.centered(4, 6, 8, 6);
        byte[] out = new byte[layout.frameBytes()];
        VideoCompositeSupport.composeCpu(layout, layout.tables(), source, new int[1], out);
        for (int y = 0; y < 6; y++) {
            for (int x = 0; x < 8; x++) {
                int b = (y * 8 + x) * 3;
                int actual = ((out[b + 2] & 255) << 16) | ((out[b + 1] & 255) << 8) | (out[b] & 255);
                int expected = x < 2 || x >= 6 ? 0 : source[y * 4 + x - 2];
                check(actual == expected, "Bars must be black and the video copied unscaled at (" + x + "," + y + ")");
            }
        }
    }

    private static void gpuLetterboxMatchesCpuExactly() {
        Random random = new Random(9);
        int[][] sizes = {{4, 6, 8, 6}, {7, 13, 17, 13}, {54, 96, 128, 96}, {9, 16, 21, 16}};
        for (int[] s : sizes) {
            Layout layout = Layout.centered(s[0], s[1], s[2], s[3]);
            int[] tables = layout.tables();
            try (GpuComposer gpu = GpuComposer.create(layout, tables)) {
                if (gpu == null) {
                    System.out.println("Skipping GPU letterbox parity: Vulkan unavailable");
                    return;
                }
                gpu.setRight(new int[1]);
                for (int trial = 0; trial < 3; trial++) {
                    int[] source = randomPixels(random, s[0] * s[1]);
                    byte[] cpu = new byte[layout.frameBytes()], gpuOut = new byte[layout.frameBytes()];
                    Arrays.fill(gpuOut, (byte) 7); // the GPU must write every byte, bars included
                    VideoCompositeSupport.composeCpu(layout, tables, source, new int[1], cpu);
                    gpu.setLeft(source);
                    gpu.compose(gpuOut);
                    check(Arrays.equals(cpu, gpuOut), "GPU letterbox must equal CPU letterbox for "
                            + Arrays.toString(s));
                }
            }
        }
    }

    private static void portraitVideoIsLetterboxedIntoFileBackedVideo() {
        List<BufferedImage> frames = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            frames.add(solid(18, 32, 0x28C828));
        }
        AudioFormat format = new AudioFormat(8000, 16, 1, true, false);
        Video input = new Video(frames, new byte[16000 * 8 / 24], 24, format, 18, 32, 8 / 24.0);
        VideoLetterboxNode node = new VideoLetterboxNode(new Graph());
        node.setAttributeValue("inputVideo", input);
        node.execute();
        Video output = (Video) node.getAttribute("outputVideo").getValue();
        check(output != null, "Letterbox failed: " + node.getAttribute("error").getValue());
        try {
            check(output.getSourcePath() != null, "Output must be file-backed, not held in memory");
            check(output.getWidth() == 44 && output.getHeight() == 32,
                    "Output is 4:3 at the input height: " + output.getWidth() + "x" + output.getHeight());
            check(output.getFrameCount() == 8, "Frame count is kept, got " + output.getFrameCount());
            check(Math.abs(output.getFrameRate() - 24) < 0.01, "Frame rate is kept");
            check(output.getAudioFormat() != null, "Audio must be kept");
            BufferedImage first = output.getFrames().iterator().next();
            check(brightness(first.getRGB(3, 16)) < 30 && brightness(first.getRGB(40, 16)) < 30,
                    "Side bars must be black");
            int center = first.getRGB(22, 16);
            check(((center >> 8) & 255) > 150 && ((center >> 16) & 255) < 90, "The video stays in the center");
            Path path = Path.of(output.getSourcePath());
            node.onGraphReset();
            check(!Files.exists(path), "Resetting the graph must delete the output's temp file");
        } finally {
            output.dispose();
            input.dispose();
        }
    }

    private static void landscapePassesThroughUntouched() {
        Video input = new Video(List.of(solid(32, 18, 0x123456)), null, 24, null, 32, 18, 1 / 24.0);
        VideoLetterboxNode node = new VideoLetterboxNode(new Graph());
        node.setAttributeValue("inputVideo", input);
        node.execute();
        check(node.getAttribute("outputVideo").getValue() == input, "Landscape input passes through");
        node.onGraphReset();
        check(!input.isDisposed(), "Reset must not dispose a passed-through input");
        input.dispose();
    }

    private static void failuresReportErrors() {
        VideoLetterboxNode node = new VideoLetterboxNode(new Graph());
        node.execute();
        check(node.getAttribute("outputVideo").getValue() == null, "Missing input must clear output");
        check(node.getAttribute("error").getValue() != null, "Missing input must report an error");
    }

    private static int brightness(int rgb) {
        return Math.max((rgb >> 16) & 255, Math.max((rgb >> 8) & 255, rgb & 255));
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
