package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.stream.IntStream;

/**
 * Shared depth application for image and video nodes, ported from Veu's
 * StereoProcessor.warpMeshFull (the two-axis form of its default Mesh Shift).
 * Connected pixel triangles stretch disocclusions, interpolate color, and use
 * a depth buffer so nearer surfaces win. Frame borders stay anchored.
 *
 * <p>Rasterization is exact integer arithmetic: vertices snap to 1/256 pixel,
 * depth is 16-bit, and barycentric weights are 64-bit edge functions. That lets
 * {@link DepthApplicationVulkan} render the same pixels on the GPU, so video
 * frames match the image node regardless of which device drew them.
 */
final class DepthApplicationSupport {
    /** Vertex positions are fixed point with this many fractional bits. */
    static final int SUBPIXEL_BITS = 8;
    /** Depth samples are quantized to 0..DEPTH_MAX. */
    static final int DEPTH_MAX = 65535;
    // Keep Loom's existing tilt units: about ten pixels at either depth extreme,
    // with 8-bit depth 128 (16-bit 128 * 257) stationary.
    private static final int CONVERGENCE = 128 * 257;
    private static final double INTENSITY = 10.0 * 255.0 / 128.0;
    // Bounds the mesh's fixed-point extents so 64-bit edge products cannot
    // overflow; one tilt unit already shifts about ten pixels.
    private static final double MAX_TILT = 1000;

    private DepthApplicationSupport() {
    }

    /** A displaced pixel mesh ready to rasterize, at least 2x2 vertices. */
    record Mesh(int width, int height, int[] color, int[] depth, int[] vx, int[] vy) {
    }

    static BufferedImage apply(BufferedImage color, BufferedImage depthImage, double tiltX, double tiltY) {
        return apply(color, depthImage, tiltX, tiltY, null);
    }

    /**
     * Renders with {@code gpu} when given, falling back to the CPU rasterizer if
     * the GPU fails. Both produce identical pixels.
     */
    static BufferedImage apply(BufferedImage color, BufferedImage depthImage, double tiltX, double tiltY,
            DepthApplicationVulkan gpu) {
        int[] rgb = applyPixels(color, depthImage, tiltX, tiltY, gpu);
        BufferedImage result = new BufferedImage(color.getWidth(), color.getHeight(), BufferedImage.TYPE_INT_RGB);
        result.getRaster().setDataElements(0, 0, color.getWidth(), color.getHeight(), rgb);
        return result;
    }

    /**
     * {@link #apply} as packed 0xRRGGBB pixels at the color image's size, for
     * callers (such as video encoding) that never need a BufferedImage.
     */
    static int[] applyPixels(BufferedImage color, BufferedImage depthImage, double tiltX, double tiltY,
            DepthApplicationVulkan gpu) {
        if (color == null || depthImage == null) {
            throw new IllegalArgumentException("Both color and depth images must be provided");
        }
        if (!Double.isFinite(tiltX) || !Double.isFinite(tiltY)) {
            throw new IllegalArgumentException("Tilt values must be finite");
        }
        if (Math.abs(tiltX) > MAX_TILT || Math.abs(tiltY) > MAX_TILT) {
            throw new IllegalArgumentException("Tilt values must be between -" + (int) MAX_TILT + " and "
                    + (int) MAX_TILT);
        }
        int width = color.getWidth(), height = color.getHeight();
        if ((tiltX == 0 && tiltY == 0) || (width == 1 && height == 1)) {
            int[] source = pixels(color);
            for (int i = 0; i < source.length; i++) {
                source[i] &= 0xFFFFFF;
            }
            return source;
        }
        Mesh mesh = mesh(color, depthImage, tiltX, tiltY);
        int[] out = new int[mesh.width() * mesh.height()];
        boolean rendered = false;
        if (gpu != null) {
            try {
                gpu.rasterize(mesh, out);
                rendered = true;
            } catch (RuntimeException e) {
                // DepthApplicationVulkan reports the failure and disables itself.
                java.util.Arrays.fill(out, 0);
            }
        }
        if (!rendered) {
            rasterize(mesh, out);
        }
        fillHoles(out, mesh.width(), mesh.height());
        return crop(out, mesh.width(), width, height);
    }

    /** The displaced mesh for validated inputs; {@link #rasterize} draws it. */
    static Mesh mesh(BufferedImage color, BufferedImage depthImage, double tiltX, double tiltY) {
        int width = color.getWidth(), height = color.getHeight();
        int[] source = pixels(color);
        return buildMesh(source, depthFromImage(depthImage, width, height), width, height, tiltX, tiltY);
    }

    /**
     * Veu's linear grayscale / RGB-luminance depth convention, sampled at the
     * color image's resolution and quantized to 16 bits. Resize normalized
     * samples rather than converting gray images through sRGB, which would
     * distort 8-bit and 16-bit depth. Raster access also respects cropped
     * images' offsets and scanline strides.
     */
    private static int[] depthFromImage(BufferedImage image, int w, int h) {
        int dw = image.getWidth(), dh = image.getHeight();
        float[] samples = new float[dw * dh];
        int type = image.getType();
        if (type == BufferedImage.TYPE_BYTE_GRAY || type == BufferedImage.TYPE_USHORT_GRAY) {
            int[] raw = image.getRaster().getSamples(0, 0, dw, dh, 0, (int[]) null);
            float max = type == BufferedImage.TYPE_BYTE_GRAY ? 255f : 65535f;
            for (int i = 0; i < raw.length; i++) {
                samples[i] = raw[i] / max;
            }
        } else {
            int[] pixels = pixels(image);
            for (int i = 0; i < pixels.length; i++) {
                int p = pixels[i];
                samples[i] = (0.299f * ((p >> 16) & 0xFF)
                        + 0.587f * ((p >> 8) & 0xFF) + 0.114f * (p & 0xFF)) / 255f;
            }
        }
        int[] depth = new int[w * h];
        if (dw == w && dh == h) {
            for (int i = 0; i < depth.length; i++) {
                depth[i] = quantize(samples[i]);
            }
            return depth;
        }
        for (int y = 0; y < h; y++) {
            double sy = Math.max(0, Math.min(dh - 1, (y + 0.5) * dh / h - 0.5));
            int y0 = (int) sy, y1 = Math.min(y0 + 1, dh - 1);
            float fy = (float) (sy - y0);
            for (int x = 0; x < w; x++) {
                double sx = Math.max(0, Math.min(dw - 1, (x + 0.5) * dw / w - 0.5));
                int x0 = (int) sx, x1 = Math.min(x0 + 1, dw - 1);
                float fx = (float) (sx - x0);
                float top = samples[y0 * dw + x0] * (1 - fx) + samples[y0 * dw + x1] * fx;
                float bottom = samples[y1 * dw + x0] * (1 - fx) + samples[y1 * dw + x1] * fx;
                depth[y * w + x] = quantize(top * (1 - fy) + bottom * fy);
            }
        }
        return depth;
    }

    /**
     * Packed RGB pixels (alpha bits are ignored downstream). Integer RGB rasters
     * are copied directly, which matches getRGB without per-pixel color model
     * conversion; raster access respects cropped images' offsets and strides.
     */
    private static int[] pixels(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        int type = image.getType();
        if (type == BufferedImage.TYPE_INT_RGB || type == BufferedImage.TYPE_INT_ARGB) {
            return (int[]) image.getRaster().getDataElements(0, 0, w, h, null);
        }
        if (type == BufferedImage.TYPE_3BYTE_BGR) {
            // Decoded video frames: read R,G,B samples a row at a time.
            int[] pixels = new int[w * h];
            int[] row = new int[w * 3];
            for (int y = 0; y < h; y++) {
                image.getRaster().getPixels(0, y, w, 1, row);
                for (int x = 0, i = y * w; x < w; x++, i++) {
                    pixels[i] = (row[3 * x] << 16) | (row[3 * x + 1] << 8) | row[3 * x + 2];
                }
            }
            return pixels;
        }
        return image.getRGB(0, 0, w, h, null, 0, w);
    }

    /** The top-left {@code w x h} of rows with stride {@code stride}. */
    private static int[] crop(int[] rgb, int stride, int w, int h) {
        if (stride == w && rgb.length == w * h) {
            return rgb;
        }
        int[] cropped = new int[w * h];
        for (int y = 0; y < h; y++) {
            System.arraycopy(rgb, y * stride, cropped, y * w, w);
        }
        return cropped;
    }

    private static int quantize(float depth) {
        return Math.round(Math.max(0f, Math.min(1f, depth)) * DEPTH_MAX);
    }

    /**
     * Displaces every pixel vertex by its depth, in fixed point. A mesh needs at
     * least one quad, so a singleton row or column is duplicated with its
     * inactive axis left still; callers crop the result back to the color frame.
     */
    private static Mesh buildMesh(int[] source, int[] depth, int width, int height, double tiltX, double tiltY) {
        int w = Math.max(2, width), h = Math.max(2, height);
        if (w != width || h != height) {
            int[] expandedSource = new int[w * h];
            int[] expandedDepth = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int i = Math.min(y, height - 1) * width + Math.min(x, width - 1);
                    expandedSource[y * w + x] = source[i];
                    expandedDepth[y * w + x] = depth[i];
                }
            }
            source = expandedSource;
            depth = expandedDepth;
            if (width == 1) {
                tiltX = 0;
            }
            if (height == 1) {
                tiltY = 0;
            }
        }
        // Pixel offset per 16-bit depth step, scaled to fixed point.
        double scaleX = tiltX * INTENSITY * (1 << SUBPIXEL_BITS) / DEPTH_MAX;
        double scaleY = tiltY * INTENSITY * (1 << SUBPIXEL_BITS) / DEPTH_MAX;
        int maxX = (w - 1) << SUBPIXEL_BITS, maxY = (h - 1) << SUBPIXEL_BITS;
        int[] vx = new int[w * h];
        int[] vy = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int d = depth[i] - CONVERGENCE;
                int px = (x << SUBPIXEL_BITS) + (int) Math.round(scaleX * d);
                int py = (y << SUBPIXEL_BITS) + (int) Math.round(scaleY * d);
                // Anchor the border vertices so the mesh never pulls inward off
                // the frame edge (the border pixels stretch instead): the row
                // fill pass below can only patch horizontal gaps, so a vertical
                // gap along the top/bottom edge would stay black.
                if (x == 0) {
                    px = Math.min(px, 0);
                } else if (x == w - 1) {
                    px = Math.max(px, maxX);
                }
                if (y == 0) {
                    py = Math.min(py, 0);
                } else if (y == h - 1) {
                    py = Math.max(py, maxY);
                }
                vx[i] = px;
                vy[i] = py;
            }
        }
        return new Mesh(w, h, source, depth, vx, vy);
    }

    // Mesh rasterization and row-wise edge filling below follow Veu. A frame's
    // triangle pass is sequential because its z-buffer spans rows; videos can
    // render independent frames in parallel without sharing raster state.
    // depth_application.comp mirrors this arithmetic exactly: keep them in step.

    /**
     * Draws both triangles of every quad in order. Writes {@code 0xFF000000 | rgb}
     * where covered and leaves holes 0. A pixel ends with the last triangle, in
     * quad order, that reaches its greatest depth.
     */
    static void rasterize(Mesh mesh, int[] out) {
        int w = mesh.width(), h = mesh.height();
        int[] zbuf = new int[w * h]; // depth + 1; 0 = unwritten
        for (int y = 0; y < h - 1; y++) {
            for (int x = 0; x < w - 1; x++) {
                int i00 = y * w + x, i10 = i00 + 1, i01 = i00 + w, i11 = i01 + 1;
                rasterTriangle(mesh, i00, i10, i11, zbuf, out);
                rasterTriangle(mesh, i00, i11, i01, zbuf, out);
            }
        }
    }

    /** Signed doubled area of triangle (a,b,p) in fixed point — the standard edge function. */
    private static long edge(int ax, int ay, int bx, int by, int px, int py) {
        return (long) (bx - ax) * (py - ay) - (long) (by - ay) * (px - ax);
    }

    /**
     * Rasterizes one displaced mesh triangle (vertex indices {@code a,b,c}) with
     * barycentric color and depth interpolation against the shared z-buffer.
     * Pixel centers sit on integer coordinates and edges are inclusive.
     */
    private static void rasterTriangle(Mesh mesh, int a, int b, int c, int[] zbuf, int[] out) {
        int[] vx = mesh.vx(), vy = mesh.vy(), depth = mesh.depth(), src = mesh.color();
        int w = mesh.width(), h = mesh.height();
        int ax = vx[a], ay = vy[a], bx = vx[b], by = vy[b], cx = vx[c], cy = vy[c];
        long area = edge(ax, ay, bx, by, cx, cy);
        if (area <= 0) {
            return; // folded (back-facing) triangle: neighbours occlude it
        }
        int round = (1 << SUBPIXEL_BITS) - 1;
        int x0 = Math.max(0, (Math.min(ax, Math.min(bx, cx)) + round) >> SUBPIXEL_BITS);
        int x1 = Math.min(w - 1, Math.max(ax, Math.max(bx, cx)) >> SUBPIXEL_BITS);
        int y0 = Math.max(0, (Math.min(ay, Math.min(by, cy)) + round) >> SUBPIXEL_BITS);
        int y1 = Math.min(h - 1, Math.max(ay, Math.max(by, cy)) >> SUBPIXEL_BITS);
        int ca = src[a], cb = src[b], cc = src[c];
        long da = depth[a], db = depth[b], dc = depth[c], half = area / 2;
        for (int py = y0; py <= y1; py++) {
            int fy = py << SUBPIXEL_BITS;
            for (int px = x0; px <= x1; px++) {
                int fx = px << SUBPIXEL_BITS;
                long w0 = edge(bx, by, cx, cy, fx, fy);
                long w1 = edge(cx, cy, ax, ay, fx, fy);
                long w2 = edge(ax, ay, bx, by, fx, fy);
                if (w0 < 0 || w1 < 0 || w2 < 0) {
                    continue;
                }
                int z = (int) ((da * w0 + db * w1 + dc * w2) / area) + 1;
                int idx = py * w + px;
                if (z < zbuf[idx]) {
                    continue;
                }
                zbuf[idx] = z;
                int r = (int) ((((ca >> 16) & 0xFF) * w0 + ((cb >> 16) & 0xFF) * w1
                        + ((cc >> 16) & 0xFF) * w2 + half) / area);
                int g = (int) ((((ca >> 8) & 0xFF) * w0 + ((cb >> 8) & 0xFF) * w1
                        + ((cc >> 8) & 0xFF) * w2 + half) / area);
                int bl = (int) (((ca & 0xFF) * w0 + (cb & 0xFF) * w1 + (cc & 0xFF) * w2 + half) / area);
                out[idx] = 0xFF000000 | (r << 16) | (g << 8) | bl; // mark opaque
            }
        }
    }

    /**
     * Fills disocclusion holes (pixels never written by the warp, alpha == 0) by
     * interpolating horizontally between the nearest written pixels in the same
     * row. This is Veu's remaining-gap / edge fill; anchored mesh borders also
     * cover vertical shifts. Each row is independent and deterministic.
     * Also strips the alpha marker so the buffer is plain packed RGB.
     */
    private static void fillHoles(int[] px, int w, int h) {
        IntStream.range(0, h).parallel().forEach(y -> {
            int base = y * w;
            int x = 0;
            while (x < w) {
                if ((px[base + x] >>> 24) != 0) {
                    px[base + x] &= 0xFFFFFF;
                    x++;
                    continue;
                }
                int runStart = x;
                while (x < w && (px[base + x] >>> 24) == 0) {
                    x++;
                }
                // left/right known colors (already alpha-stripped on the left side)
                int leftC = runStart > 0 ? px[base + runStart - 1] : -1;
                int rightC = x < w ? (px[base + x] & 0xFFFFFF) : -1;
                if (leftC < 0 && rightC < 0) {
                    continue; // whole row empty -> stays black
                }
                if (leftC < 0) {
                    leftC = rightC;
                }
                if (rightC < 0) {
                    rightC = leftC;
                }
                int run = x - runStart;
                for (int i = 0; i < run; i++) {
                    float f = (i + 1) / (float) (run + 1);
                    int r = (int) (((leftC >> 16) & 0xFF) * (1 - f) + ((rightC >> 16) & 0xFF) * f);
                    int g = (int) (((leftC >> 8) & 0xFF) * (1 - f) + ((rightC >> 8) & 0xFF) * f);
                    int b = (int) ((leftC & 0xFF) * (1 - f) + (rightC & 0xFF) * f);
                    px[base + runStart + i] = (r << 16) | (g << 8) | b;
                }
            }
        });
    }

}
