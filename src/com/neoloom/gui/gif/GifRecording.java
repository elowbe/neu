package com.neoloom.gui.gif;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;

import com.neoloom.main.Neu;

/**
 * A finished recording: the compressed frames, when each was on screen and
 * where the pointer was. Also renders output frames and encodes the GIF.
 */
final class GifRecording {

	/**
	 * One capture tick. Cursor coordinates are in capture pixels; {@code click}
	 * is 1 while a button is held and fades to 0 just after release.
	 */
	record Sample(long timeMs, int image, float cursorX, float cursorY, boolean cursorInside, float click) {
		Sample withImage(int index) {
			return new Sample(timeMs, index, cursorX, cursorY, cursorInside, click);
		}
	}

	/** Everything the editor chooses. Times are recording milliseconds; size is output pixels. */
	record Settings(long startMs, long endMs, int width, int height, int fps, double speed, int colors,
			GifEncoder.Dither dither, int tolerance, boolean loop, boolean cursor, boolean clicks) {
	}

	/** One output frame: which sample to show and for how long (playback milliseconds). */
	record PlannedFrame(int sample, double durationMs) {
	}

	final GifFrameStore frames;
	final List<Sample> samples;
	final long durationMs;
	/** Capture pixels per window point. */
	final double scale;

	GifRecording(GifFrameStore frames, List<Sample> samples, long durationMs, double scale) {
		this.frames = frames;
		this.samples = List.copyOf(samples);
		this.durationMs = Math.max(1, durationMs);
		this.scale = scale;
	}

	int width() {
		return frames.width;
	}

	int height() {
		return frames.height;
	}

	/** The sample on screen at {@code timeMs}. */
	int sampleAt(double timeMs) {
		int low = 0;
		int high = samples.size() - 1;
		while (low < high) {
			int mid = (low + high + 1) >>> 1;
			if (samples.get(mid).timeMs() <= timeMs) {
				low = mid;
			} else {
				high = mid - 1;
			}
		}
		return low;
	}

	void dispose() {
		frames.discard();
	}

	/** The frames a GIF with these settings is made of. */
	List<PlannedFrame> plan(Settings settings) {
		double interval = Math.max(1000.0 / settings.fps(), GifEncoder.MIN_DELAY_MS);
		double step = interval * settings.speed();
		List<PlannedFrame> plan = new ArrayList<>();
		for (int k = 0;; k++) {
			double t = settings.startMs() + k * step;
			if (t >= settings.endMs() - 0.5 && k > 0) {
				break;
			}
			double remaining = (settings.endMs() - t) / settings.speed();
			plan.add(new PlannedFrame(sampleAt(t), Math.max(GifEncoder.MIN_DELAY_MS, Math.min(interval, remaining))));
		}
		return plan;
	}

	/**
	 * Encodes a GIF into {@code out}. Returns the number of distinct frames, or
	 * -1 if {@code cancelled} fired first.
	 */
	int encode(Settings settings, OutputStream out, DoubleConsumer progress, BooleanSupplier cancelled)
			throws IOException {
		List<PlannedFrame> plan = plan(settings);
		Composer composer = new Composer(this, settings.width(), settings.height(), settings.cursor(),
				settings.clicks());
		GifEncoder encoder = new GifEncoder(out, settings.width(), settings.height(), settings.loop(),
				settings.colors(), settings.dither(), settings.tolerance());
		for (int i = 0; i < plan.size(); i++) {
			if (cancelled.getAsBoolean()) {
				return -1;
			}
			PlannedFrame frame = plan.get(i);
			if (composer.compose(frame.sample())) {
				encoder.addFrame(composer.pixels(), frame.durationMs());
			} else {
				encoder.repeat(frame.durationMs());
			}
			progress.accept((i + 1) / (double) plan.size());
		}
		encoder.finish();
		return encoder.frameCount();
	}

	/**
	 * Renders samples at an output size with the cursor drawn in. Keeps decode
	 * and scaling buffers, so each thread needs its own.
	 */
	static final class Composer {
		private final GifRecording recording;
		private final GifFrameStore.Decoder decoder;
		private final int width;
		private final int height;
		private final boolean cursor;
		private final boolean clicks;
		private final BufferedImage output;
		private final int[] outputPixels;
		private final List<BufferedImage> halves = new ArrayList<>();
		private Sample lastSample;

		Composer(GifRecording recording, int width, int height, boolean cursor, boolean clicks) {
			this.recording = recording;
			this.decoder = recording.frames.decoder();
			this.width = width;
			this.height = height;
			this.cursor = cursor;
			this.clicks = clicks;
			this.output = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
			this.outputPixels = ((DataBufferInt) output.getRaster().getDataBuffer()).getData();
		}

		BufferedImage image() {
			return output;
		}

		int[] pixels() {
			return outputPixels;
		}

		/** Renders a sample; false if it would look exactly like the last one rendered. */
		boolean compose(int sampleIndex) {
			Sample sample = recording.samples.get(sampleIndex);
			if (lastSample != null && sameLook(lastSample, sample)) {
				return false;
			}
			lastSample = sample;
			BufferedImage source = decoder.seek(sample.image());
			int sw = source.getWidth();
			int sh = source.getHeight();
			if (sw == width && sh == height) {
				System.arraycopy(decoder.pixels(), 0, outputPixels, 0, outputPixels.length);
			} else {
				// Halve first so a big reduction still averages every source pixel.
				BufferedImage current = source;
				int level = 0;
				while (current.getWidth() / 2 >= width && current.getHeight() / 2 >= height) {
					BufferedImage half = half(level++, current.getWidth() / 2, current.getHeight() / 2);
					drawScaled(current, half);
					current = half;
				}
				drawScaled(current, output);
			}
			if (cursor && sample.cursorInside()) {
				Graphics2D g = output.createGraphics();
				try {
					double sx = width / (double) sw;
					drawPointer(g, sample.cursorX() * sx, sample.cursorY() * (height / (double) sh),
							recording.scale * sx, clicks ? sample.click() : 0);
				} finally {
					g.dispose();
				}
			}
			return true;
		}

		private boolean sameLook(Sample a, Sample b) {
			if (a.image() != b.image()) {
				return false;
			}
			if (!cursor) {
				return true;
			}
			if (a.cursorInside() != b.cursorInside()) {
				return false;
			}
			if (!a.cursorInside()) {
				return true;
			}
			return a.cursorX() == b.cursorX() && a.cursorY() == b.cursorY() && (!clicks || a.click() == b.click());
		}

		private BufferedImage half(int level, int w, int h) {
			while (halves.size() <= level) {
				halves.add(null);
			}
			BufferedImage image = halves.get(level);
			if (image == null || image.getWidth() != w || image.getHeight() != h) {
				image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
				halves.set(level, image);
			}
			return image;
		}
	}

	static void drawScaled(BufferedImage source, BufferedImage target) {
		Graphics2D g = target.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			g.drawImage(source, 0, 0, target.getWidth(), target.getHeight(), null);
		} finally {
			g.dispose();
		}
	}

	private static final Path2D.Float POINTER = pointerShape();

	/** Loaded on first click so encoding without click highlights never touches {@link Neu}. */
	private static final class ClickColors {
		static final Color FILL = withAlpha(Neu.neuColor, 80 / 255f);
		static final Color RING = withAlpha(Neu.neuColor, 220 / 255f);
	}

	/**
	 * Draws an arrow pointer with its tip at (x, y). {@code pointSize} is pixels
	 * per window point, so the arrow keeps its on-screen size at any scale.
	 */
	static void drawPointer(Graphics2D g, double x, double y, double pointSize, float click) {
		Object antialias = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		AffineTransform transform = g.getTransform();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.translate(x, y);
			g.scale(pointSize, pointSize);
			if (click > 0.01f) {
				float radius = 9 + 7 * click;
				Ellipse2D ring = new Ellipse2D.Float(-radius, -radius, radius * 2, radius * 2);
				g.setColor(withAlpha(ClickColors.FILL, click));
				g.fill(ring);
				g.setColor(withAlpha(ClickColors.RING, click));
				g.setStroke(new BasicStroke(1.6f));
				g.draw(ring);
			}
			g.setColor(Color.WHITE);
			g.fill(POINTER);
			g.setColor(Color.BLACK);
			g.setStroke(new BasicStroke(1.1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.draw(POINTER);
		} finally {
			g.setTransform(transform);
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, antialias);
		}
	}

	private static Color withAlpha(Color color, float amount) {
		return new Color(color.getRed(), color.getGreen(), color.getBlue(),
				Math.round(color.getAlpha() * Math.max(0, Math.min(1, amount))));
	}

	private static Path2D.Float pointerShape() {
		Path2D.Float path = new Path2D.Float();
		path.moveTo(0, 0);
		path.lineTo(0, 16.5f);
		path.lineTo(4.1f, 12.7f);
		path.lineTo(6.9f, 19.2f);
		path.lineTo(9.6f, 18.1f);
		path.lineTo(6.9f, 11.7f);
		path.lineTo(12.3f, 11.7f);
		path.closePath();
		return path;
	}
}
