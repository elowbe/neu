package com.neoloom.gui.gif;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * A recording's frames, compressed in memory. Each frame is kept either whole
 * (a keyframe) or as just the rectangle that changed since the frame before
 * it, so the long still stretches of a screen recording cost next to nothing.
 * Compression runs on a small pool so capture never waits on it.
 */
final class GifFrameStore {
	/** Diffs allowed between keyframes; bounds how much a random seek replays. */
	private static final int KEYFRAME_INTERVAL = 48;

	private record Chunk(int x, int y, int width, int height, int keyframe, Future<byte[]> data) {
	}

	final int width;
	final int height;

	private final List<Chunk> chunks = new ArrayList<>();
	private final ExecutorService compressor;
	private final AtomicLong queuedBytes = new AtomicLong();
	private final AtomicLong storedBytes = new AtomicLong();
	private volatile int size;
	private int[] last;
	private int sinceKeyframe;

	GifFrameStore(int width, int height) {
		this.width = width;
		this.height = height;
		int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
		AtomicInteger count = new AtomicInteger();
		compressor = Executors.newFixedThreadPool(threads, runnable -> {
			Thread thread = new Thread(runnable, "gif-compress-" + count.incrementAndGet());
			thread.setDaemon(true);
			thread.setPriority(Thread.NORM_PRIORITY - 1);
			return thread;
		});
	}

	/** Number of distinct images stored. */
	int size() {
		return size;
	}

	/** Raw bytes waiting to be compressed; capture backs off while this is high. */
	long queuedBytes() {
		return queuedBytes.get();
	}

	/** Compressed bytes held. */
	long storedBytes() {
		return storedBytes.get();
	}

	/**
	 * Stores a frame and returns its image index. A frame identical to the one
	 * before returns that frame's index instead. {@code rgb} is only read, so
	 * the caller can reuse it. Call from one thread only.
	 */
	int add(int[] rgb) {
		if (last == null) {
			last = rgb.clone();
			return store(rgb.clone(), 0, 0, width, height, true);
		}
		int minX = width;
		int maxX = -1;
		int minY = -1;
		int maxY = -1;
		for (int y = 0; y < height; y++) {
			int row = y * width;
			int first = -1;
			for (int x = 0; x < width; x++) {
				if (rgb[row + x] != last[row + x]) {
					first = x;
					break;
				}
			}
			if (first < 0) {
				continue;
			}
			int lastX = first;
			for (int x = width - 1; x > first; x--) {
				if (rgb[row + x] != last[row + x]) {
					lastX = x;
					break;
				}
			}
			if (minY < 0) {
				minY = y;
			}
			maxY = y;
			minX = Math.min(minX, first);
			maxX = Math.max(maxX, lastX);
		}
		if (minY < 0) {
			return size - 1;
		}
		int w = maxX - minX + 1;
		int h = maxY - minY + 1;
		// A big change costs about the same either way; a keyframe also shortens seeks.
		if (sinceKeyframe >= KEYFRAME_INTERVAL || (long) w * h * 2 >= (long) width * height) {
			System.arraycopy(rgb, 0, last, 0, rgb.length);
			return store(rgb.clone(), 0, 0, width, height, true);
		}
		int[] patch = new int[w * h];
		for (int y = 0; y < h; y++) {
			int source = (minY + y) * width + minX;
			System.arraycopy(rgb, source, patch, y * w, w);
			System.arraycopy(rgb, source, last, source, w);
		}
		return store(patch, minX, minY, w, h, false);
	}

	private int store(int[] pixels, int x, int y, int w, int h, boolean keyframe) {
		int index = chunks.size();
		long raw = (long) pixels.length * 4;
		queuedBytes.addAndGet(raw);
		Future<byte[]> data = compressor.submit(() -> {
			try {
				byte[] compressed = compress(pixels);
				storedBytes.addAndGet(compressed.length);
				return compressed;
			} finally {
				queuedBytes.addAndGet(-raw);
			}
		});
		int keyIndex = keyframe ? index : chunks.get(index - 1).keyframe();
		sinceKeyframe = keyframe ? 0 : sinceKeyframe + 1;
		chunks.add(new Chunk(x, y, w, h, keyIndex, data));
		size = chunks.size();
		return index;
	}

	/** Waits for compression to finish. After this the store is read-only. */
	void finish() throws InterruptedException {
		compressor.shutdown();
		compressor.awaitTermination(5, TimeUnit.MINUTES);
		last = null;
	}

	/** Drops everything; the store is unusable afterwards. */
	void discard() {
		compressor.shutdownNow();
		chunks.clear();
		size = 0;
		last = null;
	}

	/** A cursor over the stored frames. Each decoder owns its own image; use one per thread. */
	Decoder decoder() {
		return new Decoder();
	}

	final class Decoder {
		private final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		private final int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		private byte[] raw = new byte[0];
		private int current = -1;

		/** The frame at {@code index}. The image is reused by the next seek. */
		BufferedImage seek(int index) {
			Chunk target = chunks.get(index);
			int from = current >= target.keyframe() && current <= index ? current + 1 : target.keyframe();
			for (int i = from; i <= index; i++) {
				apply(chunks.get(i));
			}
			current = index;
			return image;
		}

		int[] pixels() {
			return pixels;
		}

		private void apply(Chunk chunk) {
			int count = chunk.width() * chunk.height();
			if (raw.length < count * 3) {
				raw = new byte[count * 3];
			}
			inflate(data(chunk), raw, count * 3);
			for (int y = 0; y < chunk.height(); y++) {
				int target = (chunk.y() + y) * width + chunk.x();
				int source = y * chunk.width() * 3;
				for (int x = 0; x < chunk.width(); x++, source += 3) {
					pixels[target + x] = (raw[source] & 0xFF) << 16 | (raw[source + 1] & 0xFF) << 8
							| (raw[source + 2] & 0xFF);
				}
			}
		}
	}

	private static byte[] data(Chunk chunk) {
		try {
			return chunk.data().get();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while reading a GIF frame", e);
		} catch (ExecutionException e) {
			throw new IllegalStateException("Could not compress a GIF frame", e.getCause());
		}
	}

	private static byte[] compress(int[] pixels) {
		byte[] raw = new byte[pixels.length * 3];
		for (int i = 0, j = 0; i < pixels.length; i++, j += 3) {
			int c = pixels[i];
			raw[j] = (byte) (c >> 16);
			raw[j + 1] = (byte) (c >> 8);
			raw[j + 2] = (byte) c;
		}
		Deflater deflater = new Deflater(Deflater.BEST_SPEED);
		try {
			deflater.setInput(raw);
			deflater.finish();
			ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(256, raw.length / 16));
			byte[] buffer = new byte[64 * 1024];
			while (!deflater.finished()) {
				out.write(buffer, 0, deflater.deflate(buffer));
			}
			return out.toByteArray();
		} finally {
			deflater.end();
		}
	}

	private static void inflate(byte[] data, byte[] target, int length) {
		Inflater inflater = new Inflater();
		try {
			inflater.setInput(data);
			int offset = 0;
			while (offset < length) {
				int read = inflater.inflate(target, offset, length - offset);
				if (read == 0 && (inflater.finished() || inflater.needsInput())) {
					break;
				}
				offset += read;
			}
			if (offset < length) {
				throw new IllegalStateException("GIF frame data is truncated");
			}
		} catch (DataFormatException e) {
			throw new IllegalStateException("GIF frame data is corrupt", e);
		} finally {
			inflater.end();
		}
	}
}
