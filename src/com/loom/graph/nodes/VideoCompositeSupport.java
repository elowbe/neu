package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;

import com.jinteractive.media.Video;
import com.loom.gpu.VulkanCompute;

/**
 * Streaming frame compositor for video nodes such as {@link VideoSideStitchNode},
 * {@link VideoLetterboxNode} and the video resize nodes. Each output frame
 * places up to two resampled source frames, side by side or stacked, on a
 * black canvas. Frames are composed on the GPU (video_composite.spv) or the
 * CPU, which share integer tap tables and arithmetic so their bytes match, and
 * streamed through {@link VideoStreaming.Encoder} into a file-backed
 * {@link Video}. Heap use is a few frames regardless of video length.
 */
final class VideoCompositeSupport {
    private static final String SHADER = "video_composite.spv";
    private static final int LOCAL_SIZE = 256;
    private static final int MAX_GROUPS_X = 65535;

    private VideoCompositeSupport() {
    }

    /** How a source is resampled, per axis. */
    enum Filter {
        /** The source pixel nearest each output pixel's center: blocky, no blending. */
        NEAREST,
        /** Linear blend of the two nearest source pixels on each axis. */
        BILINEAR,
        /**
         * Bilinear when enlarging; when shrinking, the coverage-weighted average
         * of every source pixel under the output pixel (area averaging), so
         * large reductions stay smooth instead of aliasing.
         */
        SMOOTH;

        /** Parses a node's interpolation option, case-insensitively. */
        static Filter parse(String value, Filter fallback) {
            if (value == null || value.isBlank()) {
                return fallback;
            }
            try {
                return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("interpolation must be smooth, bilinear or nearest, not " + value);
            }
        }
    }

    /** A {@code sourceWidth x sourceHeight} source resampled into the canvas rectangle at (x, y). */
    record Placement(int x, int y, int width, int height, int sourceWidth, int sourceHeight, Filter filter) {
        Placement {
            if (width <= 0 || height <= 0 || sourceWidth <= 0 || sourceHeight <= 0) {
                throw new IllegalArgumentException("Video dimensions must be positive");
            }
        }

        Placement(int x, int y, int width, int height, int sourceWidth, int sourceHeight) {
            this(x, y, width, height, sourceWidth, sourceHeight, Filter.SMOOTH);
        }
    }

    /**
     * A canvas with a left placement and an optional right one, split into two
     * sides along one axis: columns before {@link #split()} sample the left
     * source and the rest the right, or rows when {@code vertical} (the "left"
     * placement is then the top one). Anything outside a placement is black.
     */
    record Layout(int width, int height, Placement left, Placement right, boolean vertical) {
        Layout {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Canvas dimensions must be positive");
            }
            if ((long) width * height * 3 > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Frame of " + width + "x" + height + " is too large");
            }
            if (right != null && (vertical ? right.y() < left.y() + left.height()
                    : right.x() < left.x() + left.width())) {
                throw new IllegalArgumentException("The second placement must start after the first one");
            }
        }

        /** Both sources scaled to a shared (even) height, side by side, keeping aspect ratios. */
        static Layout sideBySide(int leftW, int leftH, int rightW, int rightH) {
            requirePositive(leftW, leftH, rightW, rightH);
            int height = Math.max(leftH, rightH);
            height += height & 1;
            int leftOut = scaledWidth(leftW, leftH, height);
            int rightOut = scaledWidth(rightW, rightH, height);
            rightOut += (leftOut + rightOut) & 1;
            return new Layout(leftOut + rightOut, height, new Placement(0, 0, leftOut, height, leftW, leftH),
                    new Placement(leftOut, 0, rightOut, height, rightW, rightH), false);
        }

        /** Both sources scaled to a shared (even) width, one on top of the other, keeping aspect ratios. */
        static Layout stacked(int topW, int topH, int bottomW, int bottomH) {
            requirePositive(topW, topH, bottomW, bottomH);
            int width = Math.max(topW, bottomW);
            width += width & 1;
            int topOut = scaledWidth(topH, topW, width);
            int bottomOut = scaledWidth(bottomH, bottomW, width);
            bottomOut += (topOut + bottomOut) & 1;
            return new Layout(width, topOut + bottomOut, new Placement(0, 0, width, topOut, topW, topH),
                    new Placement(0, topOut, width, bottomOut, bottomW, bottomH), true);
        }

        /**
         * The source unscaled and centered on a {@code width x height} canvas,
         * each rounded up to even. Requires a canvas at least as large as the source.
         */
        static Layout centered(int sourceW, int sourceH, int width, int height) {
            width += width & 1;
            height += height & 1;
            if (sourceW > width || sourceH > height) {
                throw new IllegalArgumentException("The canvas must be at least as large as the video");
            }
            return new Layout(width, height,
                    new Placement((width - sourceW) / 2, (height - sourceH) / 2, sourceW, sourceH, sourceW, sourceH),
                    null, false);
        }

        /** The whole source resampled to exactly {@code width x height}. */
        static Layout scaled(int sourceW, int sourceH, int width, int height, Filter filter) {
            requirePositive(sourceW, sourceH, width, height);
            return new Layout(width, height, new Placement(0, 0, width, height, sourceW, sourceH, filter), null,
                    false);
        }

        private static void requirePositive(int... sizes) {
            for (int size : sizes) {
                if (size <= 0) {
                    throw new IllegalArgumentException("Video dimensions must be positive");
                }
            }
        }

        /** {@code w} scaled by {@code height / h}; also scales heights when called transposed. */
        private static int scaledWidth(int w, int h, int height) {
            return (int) Math.max(1, Math.round((double) w * height / h));
        }

        int frameBytes() {
            return width * height * 3;
        }

        /** First column (or row, when vertical) that samples the right source. */
        int split() {
            if (right == null) {
                return vertical ? height : width;
            }
            return vertical ? right.y() : right.x();
        }

        int leftSourceWidth() {
            return left.sourceWidth();
        }

        int rightSourceWidth() {
            return right == null ? 1 : right.sourceWidth();
        }

        /**
         * Tap headers, 3 ints each, for left columns, right columns, left rows
         * and right rows, followed by every header's weights; see
         * video_composite.comp. A header is (first source index or -1 for
         * black, tap count, weights offset), and each list of weights sums to 256.
         */
        int[] tables() {
            int headers = 2 * width + 2 * height;
            Taps taps = new Taps(3 * headers);
            for (int i = 0; i < headers; i++) {
                taps.header(i, -1, 0, 0);
            }
            axis(taps, 0, left.x(), left.width(), left.sourceWidth(), left.filter());
            axis(taps, 2 * width, left.y(), left.height(), left.sourceHeight(), left.filter());
            if (right != null) {
                axis(taps, width, right.x(), right.width(), right.sourceWidth(), right.filter());
                axis(taps, 2 * width + height, right.y(), right.height(), right.sourceHeight(), right.filter());
            }
            return taps.toArray();
        }

        /**
         * Taps for a span of {@code count} canvas pixels from {@code start},
         * resampling {@code source} pixels. Positions are pixel-center aligned
         * and clamped to the source edges.
         */
        private static void axis(Taps taps, int section, int start, int count, int source, Filter filter) {
            boolean shrinking = count < source;
            for (int i = 0; i < count; i++) {
                int header = section + start + i;
                if (filter == Filter.NEAREST) {
                    int index = (int) Math.min(source - 1, (2L * i + 1) * source / (2L * count));
                    taps.add(header, index, 256);
                } else if (filter == Filter.SMOOTH && shrinking) {
                    area(taps, header, i, count, source);
                } else {
                    long max = (long) (source - 1) << 8;
                    long position = Math.max(0, Math.min(max, (2L * i + 1) * source * 256 / (2L * count) - 128));
                    int index = (int) (position >> 8), fraction = (int) (position & 255);
                    if (fraction == 0) {
                        taps.add(header, index, 256);
                    } else {
                        taps.add(header, index, 256 - fraction, fraction);
                    }
                }
            }
        }

        /**
         * Output pixel {@code i} covers source span [i, i + 1) * source / count;
         * each source pixel weighs its overlap with it. Weights are rounded to
         * sum to exactly 256 (largest remainders get the leftover units).
         */
        private static void area(Taps taps, int header, int i, int count, int source) {
            // Work in units of 1 / count source pixels, so every boundary is an integer.
            long from = (long) i * source, to = from + source;
            int first = (int) (from / count), last = (int) ((to - 1) / count);
            int n = last - first + 1;
            int[] weights = new int[n];
            long[] remainders = new long[n];
            int assigned = 0;
            for (int k = 0; k < n; k++) {
                long lo = Math.max(from, (long) (first + k) * count), hi = Math.min(to, (long) (first + k + 1) * count);
                long scaled = (hi - lo) * 256;
                weights[k] = (int) (scaled / source);
                remainders[k] = scaled % source;
                assigned += weights[k];
            }
            for (int spare = 256 - assigned; spare > 0; spare--) {
                int best = 0;
                for (int k = 1; k < n; k++) {
                    if (remainders[k] > remainders[best]) {
                        best = k;
                    }
                }
                weights[best]++;
                remainders[best] = -1;
            }
            taps.add(header, first, weights);
        }
    }

    /** Builds a tap table: fixed-size headers, then weights appended as headers are filled. */
    private static final class Taps {
        private int[] data;
        private int size;

        Taps(int headerInts) {
            data = new int[Math.max(16, headerInts * 2)];
            size = headerInts;
        }

        void header(int header, int first, int count, int offset) {
            data[3 * header] = first;
            data[3 * header + 1] = count;
            data[3 * header + 2] = offset;
        }

        void add(int header, int first, int... weights) {
            if (size + weights.length > data.length) {
                data = java.util.Arrays.copyOf(data, Math.max(data.length * 2, size + weights.length));
            }
            header(header, first, weights.length, size);
            System.arraycopy(weights, 0, data, size, weights.length);
            size += weights.length;
        }

        int[] toArray() {
            return java.util.Arrays.copyOf(data, size);
        }
    }

    /** Which source frame each output frame shows, e.g. repeated or looped. */
    record Track(Video video, IntUnaryOperator frameIndex) {
    }

    /**
     * Composes {@code frameCount} frames at {@code fps} and encodes them, with
     * the audio of {@code audioSource} if it has any, into a file-backed video
     * that deletes its temp file when disposed. Frames are read in order and
     * only a few exist at once.
     */
    static Video render(Layout layout, float fps, int frameCount, Track leftTrack, Track rightTrack,
            Video audioSource) throws IOException, InterruptedException {
        if (frameCount <= 0) {
            throw new IllegalArgumentException("Videos must have frames");
        }
        if ((rightTrack == null) != (layout.right() == null)) {
            throw new IllegalArgumentException("Tracks must match the layout's placements");
        }
        long sourcePixels = (long) layout.left().sourceWidth() * layout.left().sourceHeight();
        if (layout.right() != null) {
            sourcePixels += (long) layout.right().sourceWidth() * layout.right().sourceHeight();
        }
        // Packed sources plus a decoded frame per source, and the encoder's buffers.
        VideoStreaming.requireHeap(sourcePixels * (Integer.BYTES + 3 + 3)
                + VideoStreaming.Encoder.heapBytes(layout.width(), layout.height()),
                "a " + layout.width() + "x" + layout.height() + " frame");
        int[] tables = layout.tables();
        GpuComposer gpu = GpuComposer.create(layout, tables);
        try (VideoStreaming.Encoder encoder = new VideoStreaming.Encoder(layout.width(), layout.height(), fps,
                audioSource, VideoStreaming.Profile.DELIVERY);
                VideoStreaming.FrameCursor left = new VideoStreaming.FrameCursor(leftTrack.video());
                VideoStreaming.FrameCursor right = rightTrack == null ? null
                        : new VideoStreaming.FrameCursor(rightTrack.video())) {
            Placement lp = layout.left(), rp = layout.right();
            int[] leftPixels = null;
            int[] rightPixels = rightTrack == null ? new int[1] : null;
            if (gpu != null && rightTrack == null) {
                gpu.setRight(rightPixels);
            }
            for (int i = 0; i < frameCount; i++) {
                // Pack (and upload) a side only when its source frame changes.
                BufferedImage leftFrame = left.advanceTo(leftTrack.frameIndex().applyAsInt(i));
                if (leftFrame != null) {
                    leftPixels = pack(leftFrame, lp.sourceWidth(), lp.sourceHeight());
                    if (gpu != null) {
                        gpu.setLeft(leftPixels);
                    }
                }
                if (right != null) {
                    BufferedImage rightFrame = right.advanceTo(rightTrack.frameIndex().applyAsInt(i));
                    if (rightFrame != null) {
                        rightPixels = pack(rightFrame, rp.sourceWidth(), rp.sourceHeight());
                        if (gpu != null) {
                            gpu.setRight(rightPixels);
                        }
                    }
                }
                byte[] frame = encoder.buffer();
                if (gpu != null) {
                    try {
                        gpu.compose(frame);
                    } catch (RuntimeException e) {
                        // Both paths produce the same bytes, so finish on the CPU.
                        System.err.println("[Loom] Vulkan video compositing failed, using CPU: " + e.getMessage());
                        gpu.close();
                        gpu = null;
                    }
                }
                if (gpu == null) {
                    composeCpu(layout, tables, leftPixels, rightPixels, frame);
                }
                encoder.write(frame);
            }
            return encoder.finish();
        } finally {
            if (gpu != null) {
                gpu.close();
            }
        }
    }

    /** Interpolation choices offered by the video resize nodes. */
    static final String[] FILTER_OPTIONS = {"smooth", "bilinear", "nearest"};

    /**
     * {@code input} resampled to exactly {@code width x height} with its audio
     * and timing, or {@code input} itself when the size would not change.
     */
    static Video resize(Video input, int width, int height, Filter filter) throws IOException, InterruptedException {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Width and height must be positive");
        }
        if (input.getFrameCount() == 0) {
            throw new IllegalArgumentException("Input video has no frames");
        }
        if (width == input.getWidth() && height == input.getHeight()) {
            return input;
        }
        Layout layout = Layout.scaled(input.getWidth(), input.getHeight(), width, height, filter);
        return render(layout, input.getFrameRate(), input.getFrameCount(), new Track(input, i -> i), null, input);
    }

    /**
     * A frame as packed 0xRRGGBB at {@code w x h}. Translucent pixels are
     * composited over black, as they would be when encoded; frames of another
     * size are rescaled first.
     */
    static int[] pack(BufferedImage image, int w, int h) {
        if (image.getWidth() != w || image.getHeight() != h) {
            BufferedImage scaled = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = scaled.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, 0, 0, w, h, null);
            g.dispose();
            image = scaled;
        }
        int type = image.getType();
        Raster raster = image.getRaster();
        if (type == BufferedImage.TYPE_INT_RGB) {
            int[] pixels = (int[]) raster.getDataElements(0, 0, w, h, null);
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] &= 0xFFFFFF;
            }
            return pixels;
        }
        int[] pixels = new int[w * h];
        if (type == BufferedImage.TYPE_3BYTE_BGR) {
            // Decoded video frames: read R,G,B samples a row at a time.
            int[] row = new int[w * 3];
            for (int y = 0; y < h; y++) {
                raster.getPixels(0, y, w, 1, row);
                for (int x = 0, i = y * w; x < w; x++, i++) {
                    pixels[i] = (row[3 * x] << 16) | (row[3 * x + 1] << 8) | row[3 * x + 2];
                }
            }
            return pixels;
        }
        for (int y = 0; y < h; y++) {
            image.getRGB(0, y, w, 1, pixels, y * w, w);
        }
        for (int i = 0; i < pixels.length; i++) {
            int argb = pixels[i], a = argb >>> 24;
            pixels[i] = a == 255 ? argb & 0xFFFFFF
                    : (over(argb >> 16, a) << 16) | (over(argb >> 8, a) << 8) | over(argb, a);
        }
        return pixels;
    }

    private static int over(int channel, int alpha) {
        return ((channel & 0xFF) * alpha + 127) / 255;
    }

    /** Composes on the CPU into {@code out} (bgr24, {@link Layout#frameBytes()} long). */
    static void composeCpu(Layout layout, int[] tables, int[] left, int[] right, byte[] out) {
        int width = layout.width(), height = layout.height(), split = layout.split();
        boolean vertical = layout.vertical();
        int leftSourceWidth = layout.leftSourceWidth(), rightSourceWidth = layout.rightSourceWidth();
        IntStream.range(0, height).parallel().forEach(y -> {
            for (int x = 0, b = y * width * 3; x < width; x++, b += 3) {
                boolean useRight = (vertical ? y : x) >= split;
                int col = 3 * ((useRight ? width : 0) + x);
                int row = 3 * (2 * width + (useRight ? height : 0) + y);
                int color = tables[col] < 0 || tables[row] < 0 ? 0
                        : sample(tables, col, row, useRight ? right : left,
                                useRight ? rightSourceWidth : leftSourceWidth);
                out[b] = (byte) color;
                out[b + 1] = (byte) (color >> 8);
                out[b + 2] = (byte) (color >> 16);
            }
        });
    }

    /** Separable weighted sum over the column and row taps, as in video_composite.comp. */
    private static int sample(int[] tables, int col, int row, int[] source, int sourceWidth) {
        int firstX = tables[col], countX = tables[col + 1], weightsX = tables[col + 2];
        int firstY = tables[row], countY = tables[row + 1], weightsY = tables[row + 2];
        int r = 0, g = 0, b = 0;
        for (int ty = 0; ty < countY; ty++) {
            int wy = tables[weightsY + ty];
            int base = (firstY + ty) * sourceWidth + firstX;
            for (int tx = 0; tx < countX; tx++) {
                int w = wy * tables[weightsX + tx];
                int c = source[base + tx];
                r += ((c >> 16) & 255) * w;
                g += ((c >> 8) & 255) * w;
                b += (c & 255) * w;
            }
        }
        return (((r + 32768) >> 16) << 16) | (((g + 32768) >> 16) << 8) | ((b + 32768) >> 16);
    }

    private static VulkanCompute.Kernel kernel;
    private static boolean kernelFailed;

    /** The compositing kernel, or null when the GPU is disabled or unusable. */
    private static synchronized VulkanCompute.Kernel kernel(VulkanCompute gpu) {
        if (kernel == null && !kernelFailed) {
            try {
                kernel = gpu.kernel(VideoCompositeSupport.class, SHADER, 4, 6);
            } catch (Throwable t) {
                kernelFailed = true;
                System.err.println("[Loom] Vulkan video compositing unavailable, using CPU: " + t);
            }
        }
        return kernel;
    }

    /**
     * GPU compositor for one render; its buffers are sized for the layout and
     * freed by {@link #close()}. One thread at a time.
     */
    static final class GpuComposer implements AutoCloseable {
        private final Layout layout;
        private final VulkanCompute.Buffer left, right, tables, output;
        private final VulkanCompute.Job job;

        /** A composer for {@code layout}, or null when the GPU is unavailable or the frame too large. */
        static GpuComposer create(Layout layout, int[] tables) {
            VulkanCompute gpu = VulkanCompute.shared();
            VulkanCompute.Kernel kernel = gpu == null ? null : kernel(gpu);
            if (kernel == null) {
                return null;
            }
            try {
                return new GpuComposer(gpu, kernel, layout, tables);
            } catch (RuntimeException e) {
                System.err.println("[Loom] Vulkan video compositing failed to start, using CPU: " + e.getMessage());
                return null;
            }
        }

        private GpuComposer(VulkanCompute gpu, VulkanCompute.Kernel kernel, Layout layout, int[] tableData) {
            this.layout = layout;
            Placement rp = layout.right();
            long rightPixels = rp == null ? 1 : (long) rp.sourceWidth() * rp.sourceHeight();
            VulkanCompute.Buffer l = null, r = null, t = null, o = null;
            try {
                l = gpu.buffer((long) layout.left().sourceWidth() * layout.left().sourceHeight() * Integer.BYTES);
                r = gpu.buffer(rightPixels * Integer.BYTES);
                t = gpu.buffer((long) tableData.length * Integer.BYTES);
                o = gpu.buffer((layout.frameBytes() + 3L) & ~3L); // whole words for odd sizes
                t.ints().put(tableData);
                job = kernel.job(l, r, t, o);
            } catch (RuntimeException | Error e) {
                for (VulkanCompute.Buffer b : new VulkanCompute.Buffer[] {l, r, t, o}) {
                    if (b != null) {
                        b.close();
                    }
                }
                throw e;
            }
            left = l;
            right = r;
            tables = t;
            output = o;
        }

        void setLeft(int[] pixels) {
            left.ints().put(pixels);
        }

        void setRight(int[] pixels) {
            right.ints().put(pixels);
        }

        /** Composes the current left and right frames into {@code out}. */
        void compose(byte[] out) {
            long words = (layout.frameBytes() + 3L) / 4;
            int groups = VulkanCompute.groups(words, LOCAL_SIZE);
            int groupsX = Math.min(groups, MAX_GROUPS_X);
            int groupsY = VulkanCompute.groups(groups, groupsX);
            job.run(r -> r.push(layout.width(), layout.height(), layout.split(), layout.vertical() ? 1 : 0,
                    layout.leftSourceWidth(), layout.rightSourceWidth()).dispatch(groupsX, groupsY, 1));
            output.bytes().get(out, 0, layout.frameBytes());
        }

        @Override
        public void close() {
            job.close();
            left.close();
            right.close();
            tables.close();
            output.close();
        }
    }
}
