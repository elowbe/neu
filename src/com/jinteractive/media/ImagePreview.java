package com.jinteractive.media;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Java2DFrameConverter;

/** First frame at preview resolution, with the original dimensions for captions. */
public record ImagePreview(int width, int height, BufferedImage image) {
	public static ImagePreview read(File file, int maxSide) throws IOException {
		try (ImageInputStream input = ImageIO.createImageInputStream(file)) {
			return read(input, file, maxSide);
		}
	}

	public static ImagePreview read(byte[] data, int maxSide) throws IOException {
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
			return read(input, null, maxSide);
		}
	}

	private static ImagePreview read(ImageInputStream input, File file, int maxSide) throws IOException {
		if (input == null) throw new IOException("Cannot open image");
		var readers = ImageIO.getImageReaders(input);
		if (!readers.hasNext()) throw new IOException("No image decoder for this format");
		ImageReader reader = readers.next();
		try {
			reader.setInput(input, true, true);
			int width = reader.getWidth(0), height = reader.getHeight(0);
			int longest = Math.max(width, height);
			double scale = Math.min(1, (double) maxSide / longest);
			int w = Math.max(1, (int) Math.round(width * scale));
			int h = Math.max(1, (int) Math.round(height * scale));

			// The Java VP8 reader retains blocks for the full frame even with subsampling.
			if (file != null && (long) width * height > 4_000_000 && "webp".equalsIgnoreCase(reader.getFormatName())) {
				try {
					return new ImagePreview(width, height, webpFrame(file, w, h));
				} catch (IOException | RuntimeException | LinkageError unavailable) {
					// Animated WebP and platforms without native libraries still have ImageIO.
				}
			}

			// Decode at most twice the target size per axis, then finish at the exact aspect ratio.
			var params = reader.getDefaultReadParam();
			int sample = Math.max(1, longest / maxSide);
			params.setSourceSubsampling(sample, sample, 0, 0);
			BufferedImage decoded = reader.read(0, params);
			BufferedImage thumb = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = thumb.createGraphics();
			try {
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				g.drawImage(decoded, 0, 0, w, h, null);
			} finally {
				g.dispose();
				decoded.flush();
			}
			return new ImagePreview(width, height, thumb);
		} finally {
			reader.dispose();
		}
	}

	private static BufferedImage webpFrame(File file, int width, int height) throws IOException {
		try (var grabber = new FFmpegFrameGrabber(file); var converter = new Java2DFrameConverter()) {
			grabber.setFormat("webp_pipe");
			grabber.setPixelFormat(avutil.AV_PIX_FMT_ABGR);
			grabber.setImageWidth(width);
			grabber.setImageHeight(height);
			grabber.start();
			BufferedImage image = converter.convert(grabber.grabImage());
			if (image == null) throw new IOException("Could not decode WebP frame");
			return image;
		}
	}
}
