package com.neoloom.gui.gif;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Writes an animated GIF one frame at a time.
 * <p>
 * Every frame after the first is cut down to the rectangle that changed since
 * the one before it, and the pixels inside that rectangle that did not change
 * are written transparent so the previous frame shows through. Each frame gets
 * its own palette built from only the pixels it draws: a frame with 255 colours
 * or fewer keeps them exactly - the usual case for UI - and anything richer is
 * reduced with a median cut. Screen recordings are mostly still, so this keeps
 * files small without the colour shimmer of one palette shared by every frame.
 * <p>
 * Pixels are {@code 0xRRGGBB} ints at the encoder's size. A frame that changes
 * nothing just lengthens the frame before it.
 */
public final class GifEncoder {

	public enum Dither {
		NONE("Off"), ORDERED("Ordered"), DIFFUSION("Diffuse");

		public final String label;

		Dither(String label) {
			this.label = label;
		}
	}

	/** Browsers stretch shorter delays to a tenth of a second, so no frame is written shorter than this. */
	public static final int MIN_DELAY_MS = 20;

	private static final int TRANSPARENT = -1;

	private final OutputStream out;
	private final int width;
	private final int height;
	private final int maxColors;
	private final Dither dither;
	private final int tolerance;
	private final Quantizer quantizer = new Quantizer();

	/** What a viewer shows after the frames written so far, as source colours. */
	private int[] canvas;
	private int[] regionPixels = new int[0];
	private byte[] regionIndices = new byte[0];

	/** The newest frame is held back until the next one shows how long it stays up. */
	private byte[] pendingImage;
	private int pendingTransparent = TRANSPARENT;
	private double elapsedMs;
	private long writtenCentiseconds;
	private int frameCount;
	private boolean finished;

	/**
	 * @param loop      true to loop forever, false to play once
	 * @param maxColors palette size per frame, 2 to 256
	 * @param tolerance how far each channel may drift before a pixel counts as
	 *                  changed; 0 is lossless, higher trades accuracy for size
	 */
	public GifEncoder(OutputStream out, int width, int height, boolean loop, int maxColors, Dither dither,
			int tolerance) throws IOException {
		if (width < 1 || height < 1 || width > 0xFFFF || height > 0xFFFF) {
			throw new IllegalArgumentException("GIF size out of range: " + width + "x" + height);
		}
		this.out = out;
		this.width = width;
		this.height = height;
		this.maxColors = Math.max(2, Math.min(256, maxColors));
		this.dither = dither == null ? Dither.NONE : dither;
		this.tolerance = Math.max(0, Math.min(255, tolerance));
		writeHeader(loop);
	}

	/** Number of distinct frames written; repeats that only extended a frame are not counted. */
	public int frameCount() {
		return frameCount;
	}

	/** Adds a frame shown for {@code durationMs}. {@code rgb} is read, never kept. */
	public void addFrame(int[] rgb, double durationMs) throws IOException {
		if (finished) {
			throw new IllegalStateException("GIF already finished");
		}
		if (rgb.length < width * height) {
			throw new IllegalArgumentException("Frame has " + rgb.length + " pixels, expected " + width * height);
		}
		if (canvas == null) {
			canvas = new int[width * height];
			for (int i = 0; i < canvas.length; i++) {
				canvas[i] = rgb[i] & 0xFFFFFF;
			}
			pendingImage = encodeRegion(rgb, 0, 0, width, height, true);
		} else {
			int[] box = changedBounds(rgb);
			if (box == null) {
				repeat(durationMs);
				return;
			}
			flushPending();
			pendingImage = encodeRegion(rgb, box[0], box[1], box[2] - box[0] + 1, box[3] - box[1] + 1, false);
		}
		frameCount++;
		elapsedMs += durationMs;
	}

	/** Keeps the current frame up for another {@code durationMs}. */
	public void repeat(double durationMs) {
		if (canvas == null) {
			throw new IllegalStateException("No frame to repeat");
		}
		elapsedMs += durationMs;
	}

	/** Writes the last frame and the trailer. Does not close the stream. */
	public void finish() throws IOException {
		if (finished) {
			return;
		}
		finished = true;
		flushPending();
		out.write(0x3B);
		out.flush();
	}

	/**
	 * The frame as it would look through a single frame of this encoder: same
	 * palette size and dithering, no frame differencing. Used for previews.
	 */
	public static int[] quantizeStill(int[] rgb, int width, int height, int maxColors, Dither dither) {
		int n = width * height;
		int[] pixels = new int[n];
		for (int i = 0; i < n; i++) {
			pixels[i] = rgb[i] & 0xFFFFFF;
		}
		Quantizer quantizer = new Quantizer();
		int limit = Math.max(2, Math.min(256, maxColors));
		if (quantizer.exactPalette(pixels, n, limit) != null) {
			return pixels;
		}
		int[] palette = quantizer.medianCut(pixels, n, limit);
		byte[] indices = new byte[n];
		quantizer.mapNearest(pixels, n, width, 0, 0, dither == null ? Dither.NONE : dither, indices);
		for (int i = 0; i < n; i++) {
			pixels[i] = palette[indices[i] & 0xFF];
		}
		return pixels;
	}

	private void writeHeader(boolean loop) throws IOException {
		out.write("GIF89a".getBytes(StandardCharsets.US_ASCII));
		writeShort(out, width);
		writeShort(out, height);
		// No global colour table (every frame brings its own), 8 bits of colour resolution.
		out.write(0x70);
		out.write(0); // background colour index
		out.write(0); // pixel aspect ratio: unspecified
		if (loop) {
			out.write(0x21);
			out.write(0xFF);
			out.write(11);
			out.write("NETSCAPE2.0".getBytes(StandardCharsets.US_ASCII));
			out.write(3);
			out.write(1);
			writeShort(out, 0); // 0 = loop forever
			out.write(0);
		}
	}

	private void flushPending() throws IOException {
		if (pendingImage == null) {
			return;
		}
		// Delays are whole centiseconds; rounding the running total rather than each
		// frame keeps the clip's overall timing true.
		long endCentiseconds = Math.round(elapsedMs / 10.0);
		long delay = Math.max(MIN_DELAY_MS / 10, endCentiseconds - writtenCentiseconds);
		delay = Math.min(delay, 0xFFFF);
		writtenCentiseconds += delay;

		out.write(0x21);
		out.write(0xF9);
		out.write(4);
		// Disposal 1 (leave the frame in place) so the next frame draws over it.
		out.write((1 << 2) | (pendingTransparent >= 0 ? 1 : 0));
		writeShort(out, (int) delay);
		out.write(Math.max(0, pendingTransparent));
		out.write(0);
		out.write(pendingImage);
		pendingImage = null;
	}

	private boolean changed(int a, int b) {
		if (a == b) {
			return false;
		}
		if (tolerance == 0) {
			return true;
		}
		return Math.abs((a >> 16 & 0xFF) - (b >> 16 & 0xFF)) > tolerance
				|| Math.abs((a >> 8 & 0xFF) - (b >> 8 & 0xFF)) > tolerance
				|| Math.abs((a & 0xFF) - (b & 0xFF)) > tolerance;
	}

	/** {minX, minY, maxX, maxY} of the pixels that differ from the canvas, or null if none do. */
	private int[] changedBounds(int[] rgb) {
		int minX = width;
		int maxX = -1;
		int minY = -1;
		int maxY = -1;
		for (int y = 0; y < height; y++) {
			int row = y * width;
			int first = -1;
			for (int x = 0; x < width; x++) {
				if (changed(rgb[row + x] & 0xFFFFFF, canvas[row + x])) {
					first = x;
					break;
				}
			}
			if (first < 0) {
				continue;
			}
			int last = first;
			for (int x = width - 1; x > first; x--) {
				if (changed(rgb[row + x] & 0xFFFFFF, canvas[row + x])) {
					last = x;
					break;
				}
			}
			if (minY < 0) {
				minY = y;
			}
			maxY = y;
			minX = Math.min(minX, first);
			maxX = Math.max(maxX, last);
		}
		return minY < 0 ? null : new int[] { minX, minY, maxX, maxY };
	}

	/** Image descriptor, colour table and LZW data for one rectangle of the frame; updates the canvas. */
	private byte[] encodeRegion(int[] rgb, int x0, int y0, int w, int h, boolean whole) throws IOException {
		int n = w * h;
		if (regionPixels.length < n) {
			regionPixels = new int[n];
			regionIndices = new byte[n];
		}
		int[] pixels = regionPixels;
		boolean transparent = false;
		for (int y = 0; y < h; y++) {
			int source = (y0 + y) * width + x0;
			int target = y * w;
			for (int x = 0; x < w; x++) {
				int c = rgb[source + x] & 0xFFFFFF;
				if (whole || changed(c, canvas[source + x])) {
					canvas[source + x] = c;
					pixels[target + x] = c;
				} else {
					pixels[target + x] = TRANSPARENT;
					transparent = true;
				}
			}
		}

		int limit = Math.max(1, maxColors - (transparent ? 1 : 0));
		byte[] indices = regionIndices;
		int[] palette = quantizer.exactPalette(pixels, n, limit);
		if (palette != null) {
			quantizer.mapExact(pixels, n, indices);
		} else {
			palette = quantizer.medianCut(pixels, n, limit);
			quantizer.mapNearest(pixels, n, w, x0, y0, dither, indices);
		}
		int entries = palette.length;
		int transparentIndex = TRANSPARENT;
		if (transparent) {
			transparentIndex = entries++;
			for (int i = 0; i < n; i++) {
				if (pixels[i] == TRANSPARENT) {
					indices[i] = (byte) transparentIndex;
				}
			}
		}
		int bits = 1;
		while ((1 << bits) < entries) {
			bits++;
		}

		ByteArrayOutputStream block = new ByteArrayOutputStream(Math.max(1024, n / 3));
		block.write(0x2C);
		writeShort(block, x0);
		writeShort(block, y0);
		writeShort(block, w);
		writeShort(block, h);
		block.write(0x80 | (bits - 1)); // local colour table of 2^bits entries
		for (int i = 0; i < (1 << bits); i++) {
			int c = i < palette.length ? palette[i] : 0;
			block.write(c >> 16 & 0xFF);
			block.write(c >> 8 & 0xFF);
			block.write(c & 0xFF);
		}
		int minCodeSize = Math.max(2, bits);
		block.write(minCodeSize);
		lzw(indices, n, minCodeSize, block);
		pendingTransparent = transparentIndex;
		return block.toByteArray();
	}

	private static void writeShort(OutputStream out, int value) throws IOException {
		out.write(value & 0xFF);
		out.write(value >> 8 & 0xFF);
	}

	// ---------------------------------------------------------------- LZW

	private static final int HASH_SIZE = 5003; // prime, ~80% occupancy at 4096 codes
	private static final int MAX_CODE = 4096;

	/** GIF-flavoured LZW (variable width, LSB-first, 255-byte sub-blocks), as in Unix compress. */
	static void lzw(byte[] pixels, int count, int minCodeSize, ByteArrayOutputStream out) {
		BitPacker packer = new BitPacker(out);
		int clear = 1 << minCodeSize;
		int end = clear + 1;
		int codeSize = minCodeSize + 1;
		int next = end + 1;
		int[] keys = new int[HASH_SIZE];
		int[] codes = new int[HASH_SIZE];
		Arrays.fill(keys, -1);

		packer.write(clear, codeSize);
		int prefix = pixels[0] & 0xFF;
		for (int i = 1; i < count; i++) {
			int c = pixels[i] & 0xFF;
			int key = (c << 12) | prefix;
			int h = (c << 4) ^ prefix;
			if (keys[h] == key) {
				prefix = codes[h];
				continue;
			}
			if (keys[h] >= 0) {
				int step = h == 0 ? 1 : HASH_SIZE - h;
				boolean found = false;
				do {
					h -= step;
					if (h < 0) {
						h += HASH_SIZE;
					}
					if (keys[h] == key) {
						found = true;
						break;
					}
				} while (keys[h] >= 0);
				if (found) {
					prefix = codes[h];
					continue;
				}
			}
			packer.write(prefix, codeSize);
			// The decoder widens once the table it is about to grow reaches 2^width.
			if (codeSize < 12 && next > (1 << codeSize) - 1) {
				codeSize++;
			}
			prefix = c;
			if (next < MAX_CODE) {
				codes[h] = next++;
				keys[h] = key;
			} else {
				Arrays.fill(keys, -1);
				packer.write(clear, codeSize);
				codeSize = minCodeSize + 1;
				next = end + 1;
			}
		}
		packer.write(prefix, codeSize);
		if (codeSize < 12 && next > (1 << codeSize) - 1) {
			codeSize++;
		}
		packer.write(end, codeSize);
		packer.finish();
	}

	private static final class BitPacker {
		private final ByteArrayOutputStream out;
		private final byte[] block = new byte[255];
		private int blockLength;
		private int bits;
		private int bitCount;

		BitPacker(ByteArrayOutputStream out) {
			this.out = out;
		}

		void write(int code, int size) {
			bits |= code << bitCount;
			bitCount += size;
			while (bitCount >= 8) {
				put(bits & 0xFF);
				bits >>>= 8;
				bitCount -= 8;
			}
		}

		private void put(int value) {
			block[blockLength++] = (byte) value;
			if (blockLength == block.length) {
				flushBlock();
			}
		}

		private void flushBlock() {
			if (blockLength > 0) {
				out.write(blockLength);
				out.write(block, 0, blockLength);
				blockLength = 0;
			}
		}

		void finish() {
			if (bitCount > 0) {
				put(bits & 0xFF);
				bits = 0;
				bitCount = 0;
			}
			flushBlock();
			out.write(0); // block terminator
		}
	}

	// ---------------------------------------------------------------- palettes

	/**
	 * Builds and applies per-frame palettes. Buffers are reused frame to frame,
	 * so one instance belongs to one encoder.
	 */
	private static final class Quantizer {
		private static final int BINS = 1 << 18; // 6 bits per channel
		private static final int HASH = 1024; // open addressing for up to 256 exact colours
		private static final int[][] BAYER = bayer8();

		private final int[] count = new int[BINS];
		private final long[] sumR = new long[BINS];
		private final long[] sumG = new long[BINS];
		private final long[] sumB = new long[BINS];
		private final int[] hashKeys = new int[HASH];
		private final int[] hashValues = new int[HASH];
		private final int[] nearestCache = new int[BINS];
		private final int[] nearestStamp = new int[BINS];
		private int stamp;
		private int[] touched = new int[4096];
		private int[] palette = new int[0];

		/** The frame's colours if there are at most {@code limit}, indexed by the hash; otherwise null. */
		int[] exactPalette(int[] pixels, int n, int limit) {
			Arrays.fill(hashKeys, -1);
			int[] colors = new int[limit];
			int size = 0;
			int last = TRANSPARENT;
			for (int i = 0; i < n; i++) {
				int c = pixels[i];
				if (c == TRANSPARENT || c == last) {
					continue;
				}
				last = c;
				int slot = hash(c);
				while (true) {
					int key = hashKeys[slot];
					if (key == c) {
						break;
					}
					if (key == -1) {
						if (size == limit) {
							return null;
						}
						hashKeys[slot] = c;
						hashValues[slot] = size;
						colors[size++] = c;
						break;
					}
					slot = (slot + 1) & (HASH - 1);
				}
			}
			if (size == 0) {
				colors[size++] = 0;
			}
			palette = Arrays.copyOf(colors, size);
			return palette;
		}

		/** Indexes pixels against the palette from the last successful {@link #exactPalette}. */
		void mapExact(int[] pixels, int n, byte[] out) {
			int last = TRANSPARENT;
			byte lastIndex = 0;
			for (int i = 0; i < n; i++) {
				int c = pixels[i];
				if (c == TRANSPARENT) {
					continue;
				}
				if (c != last) {
					int slot = hash(c);
					while (hashKeys[slot] != c) {
						slot = (slot + 1) & (HASH - 1);
					}
					last = c;
					lastIndex = (byte) hashValues[slot];
				}
				out[i] = lastIndex;
			}
		}

		private static int hash(int c) {
			return hash(c, HASH - 1);
		}

		private static int hash(int c, int mask) {
			int h = c * 0x9E3779B1;
			return (h ^ (h >>> 15)) & mask;
		}

		/** Distinct colours counted exactly up to this many; past it, 6-bit buckets are used. */
		private static final int MAX_EXACT_COLORS = 1 << 16;

		/** Colours (or buckets of them) with how many pixels each covers. */
		private record Bins(int size, int[] r, int[] g, int[] b, int[] n, long[] sumR, long[] sumG, long[] sumB) {
		}

		private final ColorTable histogram = new ColorTable();
		private final ColorTable exactNearest = new ColorTable();

		/**
		 * Weighted median cut: repeatedly split the box with the most colour error
		 * along its widest channel at the pixel median. Runs on exact colours when
		 * the frame has a manageable number of them, which covers any UI, and on
		 * 6-bit buckets otherwise.
		 * <p>
		 * A box mostly made of one flat colour keeps that colour exactly. Otherwise a
		 * redrawn patch of, say, the background comes out a shade off from the
		 * untouched background around it and leaves a visible seam.
		 */
		int[] medianCut(int[] pixels, int n, int limit) {
			Bins bins = exactBins(pixels, n);
			if (bins == null) {
				bins = bucketBins(pixels, n);
			}
			int binCount = bins.size();
			int[] order = new int[binCount];
			for (int j = 0; j < binCount; j++) {
				order[j] = j;
			}

			int[] boxStart = new int[limit];
			int[] boxEnd = new int[limit];
			double[] boxScore = new double[limit];
			int[] boxChannel = new int[limit];
			int boxes = 1;
			boxEnd[0] = binCount;
			score(0, boxStart, boxEnd, boxScore, boxChannel, order, bins);
			int[] sortKeys = new int[binCount];
			while (boxes < limit) {
				int pick = -1;
				for (int b = 0; b < boxes; b++) {
					if (boxEnd[b] - boxStart[b] >= 2 && boxScore[b] > 0 && (pick < 0 || boxScore[b] > boxScore[pick])) {
						pick = b;
					}
				}
				if (pick < 0) {
					break;
				}
				int start = boxStart[pick];
				int end = boxEnd[pick];
				int[] channel = boxChannel[pick] == 0 ? bins.r() : boxChannel[pick] == 1 ? bins.g() : bins.b();
				for (int k = start; k < end; k++) {
					sortKeys[k] = channel[order[k]] << 18 | order[k];
				}
				Arrays.sort(sortKeys, start, end);
				long total = 0;
				for (int k = start; k < end; k++) {
					order[k] = sortKeys[k] & (BINS - 1);
					total += bins.n()[order[k]];
				}
				int split = start + 1;
				long running = 0;
				for (int k = start; k < end - 1; k++) {
					running += bins.n()[order[k]];
					if (running * 2 >= total) {
						split = k + 1;
						break;
					}
				}
				boxStart[boxes] = split;
				boxEnd[boxes] = end;
				boxEnd[pick] = split;
				score(pick, boxStart, boxEnd, boxScore, boxChannel, order, bins);
				score(boxes, boxStart, boxEnd, boxScore, boxChannel, order, bins);
				boxes++;
			}

			int[] result = new int[Math.max(1, boxes)];
			for (int b = 0; b < boxes; b++) {
				long r = 0;
				long g = 0;
				long bl = 0;
				long k = 0;
				int heaviest = -1;
				for (int i = boxStart[b]; i < boxEnd[b]; i++) {
					int j = order[i];
					r += bins.sumR()[j];
					g += bins.sumG()[j];
					bl += bins.sumB()[j];
					k += bins.n()[j];
					if (heaviest < 0 || bins.n()[j] > bins.n()[heaviest]) {
						heaviest = j;
					}
				}
				if (k == 0) {
					continue;
				}
				if (bins.n()[heaviest] * 5L >= k * 2) {
					r = bins.sumR()[heaviest];
					g = bins.sumG()[heaviest];
					bl = bins.sumB()[heaviest];
					k = bins.n()[heaviest];
				}
				result[b] = (int) ((r + k / 2) / k) << 16 | (int) ((g + k / 2) / k) << 8 | (int) ((bl + k / 2) / k);
			}
			palette = result;
			stamp++;
			return result;
		}

		/** One bin per distinct colour, or null if the frame has too many. */
		private Bins exactBins(int[] pixels, int n) {
			ColorTable table = histogram;
			table.clear();
			int last = TRANSPARENT;
			int run = 0;
			for (int i = 0; i <= n; i++) {
				int c = i < n ? pixels[i] : TRANSPARENT; // the sentinel flushes the last run
				if (c == last) {
					run++;
					continue;
				}
				if (last != TRANSPARENT) {
					int slot = table.slot(last);
					if (table.has(slot)) {
						table.values[slot] += run;
					} else if (table.size == MAX_EXACT_COLORS) {
						return null;
					} else {
						table.put(slot, last, run);
					}
				}
				last = c;
				run = 1;
			}
			int size = table.size;
			int[] r = new int[size];
			int[] g = new int[size];
			int[] b = new int[size];
			int[] counts = new int[size];
			long[] sumR = new long[size];
			long[] sumG = new long[size];
			long[] sumB = new long[size];
			int j = 0;
			for (int s = 0; s < table.keys.length; s++) {
				if (!table.has(s)) {
					continue;
				}
				int c = table.keys[s];
				int k = table.values[s];
				r[j] = c >> 16 & 0xFF;
				g[j] = c >> 8 & 0xFF;
				b[j] = c & 0xFF;
				counts[j] = k;
				sumR[j] = (long) r[j] * k;
				sumG[j] = (long) g[j] * k;
				sumB[j] = (long) b[j] * k;
				j++;
			}
			return new Bins(size, r, g, b, counts, sumR, sumG, sumB);
		}

		/** One bin per 6-bit-per-channel bucket, for frames too colourful to count exactly. */
		private Bins bucketBins(int[] pixels, int n) {
			int binCount = 0;
			for (int i = 0; i < n; i++) {
				int c = pixels[i];
				if (c == TRANSPARENT) {
					continue;
				}
				int r = c >> 16 & 0xFF;
				int g = c >> 8 & 0xFF;
				int b = c & 0xFF;
				int key = (r >> 2) << 12 | (g >> 2) << 6 | (b >> 2);
				if (count[key]++ == 0) {
					if (binCount == touched.length) {
						touched = Arrays.copyOf(touched, touched.length * 2);
					}
					touched[binCount++] = key;
				}
				sumR[key] += r;
				sumG[key] += g;
				sumB[key] += b;
			}
			int[] r = new int[binCount];
			int[] g = new int[binCount];
			int[] b = new int[binCount];
			int[] counts = new int[binCount];
			long[] sr = new long[binCount];
			long[] sg = new long[binCount];
			long[] sb = new long[binCount];
			for (int j = 0; j < binCount; j++) {
				int key = touched[j];
				int k = count[key];
				counts[j] = k;
				sr[j] = sumR[key];
				sg[j] = sumG[key];
				sb[j] = sumB[key];
				r[j] = (int) ((sr[j] + k / 2) / k);
				g[j] = (int) ((sg[j] + k / 2) / k);
				b[j] = (int) ((sb[j] + k / 2) / k);
				count[key] = 0;
				sumR[key] = 0;
				sumG[key] = 0;
				sumB[key] = 0;
			}
			return new Bins(binCount, r, g, b, counts, sr, sg, sb);
		}

		/** Error of a box (perceptually weighted variance) and the channel it is widest in. */
		private static void score(int box, int[] start, int[] end, double[] score, int[] channel, int[] order,
				Bins bins) {
			double n = 0;
			double r = 0;
			double g = 0;
			double b = 0;
			double r2 = 0;
			double g2 = 0;
			double b2 = 0;
			for (int k = start[box]; k < end[box]; k++) {
				int j = order[k];
				double w = bins.n()[j];
				int br = bins.r()[j];
				int bg = bins.g()[j];
				int bb = bins.b()[j];
				n += w;
				r += w * br;
				g += w * bg;
				b += w * bb;
				r2 += w * br * br;
				g2 += w * bg * bg;
				b2 += w * bb * bb;
			}
			if (n == 0) {
				score[box] = 0;
				return;
			}
			double vr = 2 * (r2 - r * r / n);
			double vg = 4 * (g2 - g * g / n);
			double vb = 3 * (b2 - b * b / n);
			score[box] = vr + vg + vb;
			channel[box] = vr >= vg && vr >= vb ? 0 : vg >= vb ? 1 : 2;
		}

		/** Indexes pixels against the palette from the last {@link #medianCut}. */
		void mapNearest(int[] pixels, int n, int w, int x0, int y0, Dither dither, byte[] out) {
			switch (dither) {
			case ORDERED -> mapOrdered(pixels, n, w, x0, y0, out);
			case DIFFUSION -> mapDiffused(pixels, n, w, out);
			default -> {
				// Undithered pixels are matched by their exact colour, so a colour the palette
				// holds exactly always maps to itself.
				exactNearest.clear();
				int last = TRANSPARENT;
				byte lastIndex = 0;
				for (int i = 0; i < n; i++) {
					int c = pixels[i];
					if (c == TRANSPARENT) {
						continue;
					}
					if (c != last) {
						last = c;
						lastIndex = (byte) nearestExact(c);
					}
					out[i] = lastIndex;
				}
			}
			}
		}

		private int nearestExact(int c) {
			int slot = exactNearest.slot(c);
			if (exactNearest.has(slot)) {
				return exactNearest.values[slot];
			}
			int index = search(c >> 16 & 0xFF, c >> 8 & 0xFF, c & 0xFF);
			exactNearest.put(slot, c, index);
			return index;
		}

		/** Open-addressing map from colour to int that empties in O(1) by bumping a stamp. */
		private static final class ColorTable {
			int[] keys = new int[1024];
			int[] values = new int[1024];
			int[] stamps = new int[1024];
			int stamp = 1;
			int size;

			void clear() {
				stamp++;
				size = 0;
			}

			/** The slot holding {@code key}, or the empty slot it would go in. */
			int slot(int key) {
				int mask = keys.length - 1;
				int s = hash(key, mask);
				while (stamps[s] == stamp && keys[s] != key) {
					s = (s + 1) & mask;
				}
				return s;
			}

			boolean has(int slot) {
				return stamps[slot] == stamp;
			}

			void put(int slot, int key, int value) {
				keys[slot] = key;
				values[slot] = value;
				stamps[slot] = stamp;
				if (++size * 2 > keys.length) {
					grow();
				}
			}

			private void grow() {
				int[] oldKeys = keys;
				int[] oldValues = values;
				int[] oldStamps = stamps;
				keys = new int[oldKeys.length * 2];
				values = new int[oldKeys.length * 2];
				stamps = new int[oldKeys.length * 2];
				for (int i = 0; i < oldKeys.length; i++) {
					if (oldStamps[i] == stamp) {
						int s = slot(oldKeys[i]);
						keys[s] = oldKeys[i];
						values[s] = oldValues[i];
						stamps[s] = stamp;
					}
				}
			}
		}

		/** Bayer dithering: tied to absolute frame position, so still pixels never shimmer between frames. */
		private void mapOrdered(int[] pixels, int n, int w, int x0, int y0, byte[] out) {
			int spread = (int) Math.round(160 / Math.cbrt(Math.max(2, palette.length)));
			int h = n / w;
			for (int y = 0; y < h; y++) {
				int[] row = BAYER[(y0 + y) & 7];
				for (int x = 0; x < w; x++) {
					int i = y * w + x;
					int c = pixels[i];
					if (c == TRANSPARENT) {
						continue;
					}
					int offset = (row[(x0 + x) & 7] * 2 - 63) * spread / 128;
					out[i] = (byte) nearest(clamp((c >> 16 & 0xFF) + offset), clamp((c >> 8 & 0xFF) + offset),
							clamp((c & 0xFF) + offset));
				}
			}
		}

		/** Floyd-Steinberg; error is not carried across transparent (unchanged) pixels. */
		private void mapDiffused(int[] pixels, int n, int w, byte[] out) {
			int h = n / w;
			int[] errR = new int[w + 2];
			int[] errG = new int[w + 2];
			int[] errB = new int[w + 2];
			int[] nextR = new int[w + 2];
			int[] nextG = new int[w + 2];
			int[] nextB = new int[w + 2];
			for (int y = 0; y < h; y++) {
				for (int x = 0; x < w; x++) {
					int i = y * w + x;
					int c = pixels[i];
					if (c == TRANSPARENT) {
						continue;
					}
					int r = clamp((c >> 16 & 0xFF) + errR[x + 1] / 16);
					int g = clamp((c >> 8 & 0xFF) + errG[x + 1] / 16);
					int b = clamp((c & 0xFF) + errB[x + 1] / 16);
					int index = nearest(r, g, b);
					out[i] = (byte) index;
					int p = palette[index];
					int er = r - (p >> 16 & 0xFF);
					int eg = g - (p >> 8 & 0xFF);
					int eb = b - (p & 0xFF);
					errR[x + 2] += er * 7;
					errG[x + 2] += eg * 7;
					errB[x + 2] += eb * 7;
					nextR[x] += er * 3;
					nextG[x] += eg * 3;
					nextB[x] += eb * 3;
					nextR[x + 1] += er * 5;
					nextG[x + 1] += eg * 5;
					nextB[x + 1] += eb * 5;
					nextR[x + 2] += er;
					nextG[x + 2] += eg;
					nextB[x + 2] += eb;
				}
				int[] swap = errR;
				errR = nextR;
				nextR = swap;
				swap = errG;
				errG = nextG;
				nextG = swap;
				swap = errB;
				errB = nextB;
				nextB = swap;
				Arrays.fill(nextR, 0);
				Arrays.fill(nextG, 0);
				Arrays.fill(nextB, 0);
			}
		}

		/** Nearest entry for a dithered colour, cached per 6-bit bucket. */
		private int nearest(int r, int g, int b) {
			int key = (r >> 2) << 12 | (g >> 2) << 6 | (b >> 2);
			if (nearestStamp[key] == stamp) {
				return nearestCache[key];
			}
			int best = search((r & 0xFC) | 2, (g & 0xFC) | 2, (b & 0xFC) | 2);
			nearestCache[key] = best;
			nearestStamp[key] = stamp;
			return best;
		}

		private int search(int r, int g, int b) {
			int best = 0;
			int bestDistance = Integer.MAX_VALUE;
			for (int i = 0; i < palette.length; i++) {
				int p = palette[i];
				int dr = (p >> 16 & 0xFF) - r;
				int dg = (p >> 8 & 0xFF) - g;
				int db = (p & 0xFF) - b;
				int distance = 2 * dr * dr + 4 * dg * dg + 3 * db * db;
				if (distance < bestDistance) {
					bestDistance = distance;
					best = i;
					if (distance == 0) {
						break;
					}
				}
			}
			return best;
		}

		private static int clamp(int value) {
			return value < 0 ? 0 : value > 255 ? 255 : value;
		}

		private static int[][] bayer8() {
			int[][] m = { { 0 } };
			for (int size = 1; size < 8; size *= 2) {
				int[][] next = new int[size * 2][size * 2];
				for (int y = 0; y < size; y++) {
					for (int x = 0; x < size; x++) {
						int v = m[y][x] * 4;
						next[y][x] = v;
						next[y][x + size] = v + 2;
						next[y + size][x] = v + 3;
						next[y + size][x + size] = v + 1;
					}
				}
				m = next;
			}
			return m;
		}
	}
}
