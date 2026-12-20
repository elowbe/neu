package com.neoloom.gui.gif;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.ImageInputStream;

import org.w3c.dom.Node;

public final class GifEncoderTest {
	@Test
	void regression() throws Exception {
		exactColoursSurviveFrameDifferencing();
		identicalFramesStretchTheDelay();
		manyColoursAreQuantizedClosely();
		lzwHandlesFullCodeTables();
		ditherModesProduceValidFrames();
		toleranceSkipsSmallChanges();
		frameStoreRoundTripsDiffsAndKeyframes();
		planCoversTheTrimmedRange();
		System.out.println("GifEncoderTest passed");
	}

	private static void exactColoursSurviveFrameDifferencing() throws Exception {
		int w = 80;
		int h = 50;
		List<int[]> frames = new ArrayList<>();
		int[] base = new int[w * h];
		for (int i = 0; i < base.length; i++) {
			base[i] = (i % w) < 40 ? 0x1A1A1A : 0xFF3277;
		}
		frames.add(base);
		for (int f = 1; f < 6; f++) {
			int[] next = frames.get(f - 1).clone();
			// A small moving box, like a cursor or a dragged node.
			for (int y = 10; y < 20; y++) {
				for (int x = f * 8; x < f * 8 + 10; x++) {
					next[y * w + x] = 0x00B4D8 + f;
				}
			}
			frames.add(next);
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		GifEncoder encoder = new GifEncoder(out, w, h, true, 256, GifEncoder.Dither.NONE, 0);
		for (int[] frame : frames) {
			encoder.addFrame(frame, 100);
		}
		encoder.finish();
		Decoded decoded = decode(out.toByteArray());
		check(decoded.frames.size() == frames.size(), "one GIF frame per changed frame");
		for (int f = 0; f < frames.size(); f++) {
			check(java.util.Arrays.equals(decoded.frames.get(f), frames.get(f)), "frame " + f + " decodes exactly");
		}
		check(decoded.subImageArea.get(1) < w * h / 4, "later frames only cover the changed area");
		check(out.toByteArray().length < 2000, "small file for a mostly still clip: " + out.size());
	}

	private static void identicalFramesStretchTheDelay() throws Exception {
		int w = 16;
		int h = 16;
		int[] a = filled(w * h, 0x112233);
		int[] b = filled(w * h, 0x445566);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		GifEncoder encoder = new GifEncoder(out, w, h, false, 64, GifEncoder.Dither.NONE, 0);
		encoder.addFrame(a, 100);
		encoder.addFrame(a, 100);
		encoder.addFrame(a, 100);
		encoder.addFrame(b, 250);
		encoder.repeat(250);
		encoder.finish();
		Decoded decoded = decode(out.toByteArray());
		check(encoder.frameCount() == 2, "repeats are merged");
		check(decoded.delays.equals(List.of(30, 50)), "delays add up: " + decoded.delays);
	}

	private static void manyColoursAreQuantizedClosely() throws Exception {
		int w = 128;
		int h = 64;
		int[] gradient = new int[w * h];
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				gradient[y * w + x] = (x * 2) << 16 | (y * 4) << 8 | ((x + y) & 0xFF);
			}
		}
		for (GifEncoder.Dither dither : GifEncoder.Dither.values()) {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			GifEncoder encoder = new GifEncoder(out, w, h, true, 256, dither, 0);
			encoder.addFrame(gradient, 100);
			encoder.finish();
			int[] decoded = decode(out.toByteArray()).frames.get(0);
			double error = 0;
			for (int i = 0; i < decoded.length; i++) {
				error += Math.abs((decoded[i] >> 16 & 0xFF) - (gradient[i] >> 16 & 0xFF))
						+ Math.abs((decoded[i] >> 8 & 0xFF) - (gradient[i] >> 8 & 0xFF))
						+ Math.abs((decoded[i] & 0xFF) - (gradient[i] & 0xFF));
			}
			error /= decoded.length * 3.0;
			check(error < (dither == GifEncoder.Dither.NONE ? 6 : 12), dither + " mean error " + error);
		}
	}

	private static void lzwHandlesFullCodeTables() throws Exception {
		int w = 300;
		int h = 300;
		Random random = new Random(7);
		int[] palette = new int[256];
		for (int i = 0; i < palette.length; i++) {
			palette[i] = random.nextInt(0x1000000);
		}
		int[] noise = new int[w * h];
		for (int i = 0; i < noise.length; i++) {
			noise[i] = palette[random.nextInt(palette.length)];
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		GifEncoder encoder = new GifEncoder(out, w, h, true, 256, GifEncoder.Dither.NONE, 0);
		encoder.addFrame(noise, 100);
		encoder.finish();
		check(java.util.Arrays.equals(decode(out.toByteArray()).frames.get(0), noise),
				"noise survives table resets");

		// Two colours exercise the smallest code size.
		int[] stripes = new int[w * h];
		for (int i = 0; i < stripes.length; i++) {
			stripes[i] = (i / 7) % 2 == 0 ? 0 : 0xFFFFFF;
		}
		out.reset();
		encoder = new GifEncoder(out, w, h, true, 2, GifEncoder.Dither.NONE, 0);
		encoder.addFrame(stripes, 100);
		encoder.finish();
		check(java.util.Arrays.equals(decode(out.toByteArray()).frames.get(0), stripes), "two colour image");
	}

	private static void ditherModesProduceValidFrames() throws Exception {
		int w = 64;
		int h = 64;
		Random random = new Random(3);
		int[] first = new int[w * h];
		for (int i = 0; i < first.length; i++) {
			first[i] = random.nextInt(0x1000000);
		}
		int[] second = first.clone();
		for (int y = 20; y < 40; y++) {
			for (int x = 20; x < 40; x++) {
				second[y * w + x] = random.nextInt(0x1000000);
			}
		}
		for (GifEncoder.Dither dither : GifEncoder.Dither.values()) {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			GifEncoder encoder = new GifEncoder(out, w, h, true, 32, dither, 0);
			encoder.addFrame(first, 100);
			encoder.addFrame(second, 100);
			encoder.finish();
			Decoded decoded = decode(out.toByteArray());
			check(decoded.frames.size() == 2, dither + " writes both frames");
			int[] a = decoded.frames.get(0);
			int[] b = decoded.frames.get(1);
			for (int y = 0; y < h; y++) {
				for (int x = 0; x < w; x++) {
					if (x < 20 || x >= 40 || y < 20 || y >= 40) {
						check(a[y * w + x] == b[y * w + x], dither + " keeps untouched pixels");
					}
				}
			}
			int[] still = GifEncoder.quantizeStill(first, w, h, 32, dither);
			long colours = java.util.Arrays.stream(still).distinct().count();
			check(colours <= 32, dither + " still preview respects the palette: " + colours);
		}
	}

	private static void toleranceSkipsSmallChanges() throws Exception {
		int w = 20;
		int h = 20;
		int[] a = filled(w * h, 0x808080);
		int[] b = filled(w * h, 0x838383);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		GifEncoder encoder = new GifEncoder(out, w, h, true, 256, GifEncoder.Dither.NONE, 4);
		encoder.addFrame(a, 100);
		encoder.addFrame(b, 100);
		encoder.finish();
		check(encoder.frameCount() == 1, "drift under the tolerance is not a new frame");
	}

	private static void frameStoreRoundTripsDiffsAndKeyframes() throws Exception {
		int w = 90;
		int h = 60;
		Random random = new Random(11);
		GifFrameStore store = new GifFrameStore(w, h);
		List<int[]> images = new ArrayList<>();
		List<Integer> indices = new ArrayList<>();
		int[] current = new int[w * h];
		for (int i = 0; i < current.length; i++) {
			current[i] = random.nextInt(0x1000000);
		}
		for (int f = 0; f < 140; f++) {
			int[] next = current.clone();
			if (f % 9 != 4) { // some frames repeat exactly
				int bw = f % 30 == 0 ? w : 1 + random.nextInt(20);
				int bh = f % 30 == 0 ? h : 1 + random.nextInt(20);
				int bx = random.nextInt(w - bw + 1);
				int by = random.nextInt(h - bh + 1);
				for (int y = by; y < by + bh; y++) {
					for (int x = bx; x < bx + bw; x++) {
						next[y * w + x] = random.nextInt(0x1000000);
					}
				}
			}
			int index = store.add(next.clone());
			if (index == images.size()) {
				images.add(next);
			} else {
				check(java.util.Arrays.equals(next, images.get(index)), "repeat maps to the matching image");
			}
			indices.add(index);
			current = next;
		}
		store.finish();
		check(store.size() == images.size(), "one stored image per distinct frame");
		GifFrameStore.Decoder decoder = store.decoder();
		for (int i = 0; i < images.size(); i++) {
			decoder.seek(i);
			check(java.util.Arrays.equals(decoder.pixels(), images.get(i)), "sequential seek " + i);
		}
		for (int k = 0; k < 200; k++) {
			int i = random.nextInt(images.size());
			decoder.seek(i);
			check(java.util.Arrays.equals(decoder.pixels(), images.get(i)), "random seek " + i);
		}
	}

	private static void planCoversTheTrimmedRange() throws Exception {
		GifFrameStore store = new GifFrameStore(4, 4);
		store.add(filled(16, 0));
		store.add(filled(16, 0xFFFFFF));
		store.finish();
		List<GifRecording.Sample> samples = List.of(new GifRecording.Sample(0, 0, 0, 0, false, 0),
				new GifRecording.Sample(1000, 1, 0, 0, false, 0));
		GifRecording recording = new GifRecording(store, samples, 2000, 1);
		GifRecording.Settings settings = new GifRecording.Settings(500, 1500, 4, 4, 10, 1, 256,
				GifEncoder.Dither.NONE, 0, true, false, false);
		List<GifRecording.PlannedFrame> plan = recording.plan(settings);
		double total = plan.stream().mapToDouble(GifRecording.PlannedFrame::durationMs).sum();
		check(Math.abs(total - 1000) < 1, "plan lasts as long as the trimmed range: " + total);
		check(plan.get(0).sample() == 0 && plan.get(plan.size() - 1).sample() == 1, "plan crosses the cut");
		GifRecording.Settings fast = new GifRecording.Settings(0, 2000, 4, 4, 20, 2, 256, GifEncoder.Dither.NONE,
				0, true, false, false);
		double fastTotal = recording.plan(fast).stream().mapToDouble(GifRecording.PlannedFrame::durationMs).sum();
		check(Math.abs(fastTotal - 1000) < 1, "double speed halves playback: " + fastTotal);

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		int frames = recording.encode(settings, out, p -> {
		}, () -> false);
		Decoded decoded = decode(out.toByteArray());
		check(frames == 2 && decoded.frames.size() == 2, "encode writes the two looks");
		check(decoded.delays.equals(List.of(50, 50)), "encode timing " + decoded.delays);
		check(recording.encode(settings, new ByteArrayOutputStream(), p -> {
		}, () -> true) == -1, "cancellation stops the encode");
	}

	// ------------------------------------------------------------ decoding

	private record Decoded(List<int[]> frames, List<Integer> delays, List<Integer> subImageArea) {
	}

	/** Composites every frame the way a browser does (disposal 1, transparency). */
	private static Decoded decode(byte[] gif) throws Exception {
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(gif))) {
			Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
			ImageReader reader = readers.next();
			reader.setInput(input);
			int count = reader.getNumImages(true);
			int width = reader.getWidth(0);
			int height = reader.getHeight(0);
			IIOMetadata stream = reader.getStreamMetadata();
			Node screen = child(stream.getAsTree("javax_imageio_gif_stream_1.0"), "LogicalScreenDescriptor");
			if (screen != null) {
				width = Integer.parseInt(attr(screen, "logicalScreenWidth"));
				height = Integer.parseInt(attr(screen, "logicalScreenHeight"));
			}
			int[] canvas = new int[width * height];
			List<int[]> frames = new ArrayList<>();
			List<Integer> delays = new ArrayList<>();
			List<Integer> areas = new ArrayList<>();
			for (int i = 0; i < count; i++) {
				BufferedImage image = reader.read(i);
				Node tree = reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0");
				Node descriptor = child(tree, "ImageDescriptor");
				Node control = child(tree, "GraphicControlExtension");
				int left = Integer.parseInt(attr(descriptor, "imageLeftPosition"));
				int top = Integer.parseInt(attr(descriptor, "imageTopPosition"));
				delays.add(control == null ? 0 : Integer.parseInt(attr(control, "delayTime")));
				areas.add(image.getWidth() * image.getHeight());
				for (int y = 0; y < image.getHeight(); y++) {
					for (int x = 0; x < image.getWidth(); x++) {
						int argb = image.getRGB(x, y);
						if ((argb >>> 24) != 0) {
							canvas[(top + y) * width + left + x] = argb & 0xFFFFFF;
						}
					}
				}
				frames.add(canvas.clone());
			}
			return new Decoded(frames, delays, areas);
		}
	}

	private static Node child(Node node, String name) {
		for (Node c = node.getFirstChild(); c != null; c = c.getNextSibling()) {
			if (c.getNodeName().equals(name)) {
				return c;
			}
		}
		return null;
	}

	private static String attr(Node node, String name) {
		return node.getAttributes().getNamedItem(name).getNodeValue();
	}

	private static int[] filled(int n, int colour) {
		int[] pixels = new int[n];
		java.util.Arrays.fill(pixels, colour);
		return pixels;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
