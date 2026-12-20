package com.loom.agent;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.jinteractive.gui.neo.chat.ChatMedia;
import com.loom.LoomSettings;

/**
 * Files the agent chat keeps: images and other media that tools return as raw
 * data are written to a folder next to the app's settings, so the chat (and its
 * saved history) can keep showing them after the graph run's temp files are gone.
 */
public final class AgentMedia {

	/** Longest image side sent to a model; larger images are scaled down. */
	private static final int MAX_MODEL_IMAGE_SIDE = 1568;
	private static final long MAX_MODEL_IMAGE_BYTES = 3_500_000;

	/** An image ready to embed in a model request. */
	public record EncodedImage(String mimeType, String base64) {
	}

	private AgentMedia() {
	}

	public static Path directory() throws IOException {
		Path dir = LoomSettings.userDirectoryPath().resolve("agent-chat-media");
		Files.createDirectories(dir);
		return dir;
	}

	public static String save(BufferedImage image) throws IOException {
		Path file = directory().resolve("tool-" + UUID.randomUUID() + ".png");
		ImageIO.write(image, "png", file.toFile());
		return file.toString();
	}

	/** Writes base64 data (or a data URL) to a file and returns its path. */
	public static String saveBase64(String data, String mimeType) throws IOException {
		String payload = data;
		String mime = mimeType;
		if (payload.startsWith("data:")) {
			int comma = payload.indexOf(',');
			if (mime == null || mime.isBlank()) {
				mime = payload.substring(5, Math.max(5, payload.indexOf(';'))).trim();
			}
			payload = comma < 0 ? "" : payload.substring(comma + 1);
		}
		byte[] bytes = Base64.getMimeDecoder().decode(payload);
		Path file = directory().resolve("tool-" + UUID.randomUUID() + "." + extensionFor(mime));
		Files.write(file, bytes);
		return file.toString();
	}

	/**
	 * Reads a local image or data URL for a model request, scaling it down when it is
	 * larger than providers accept. Returns null for remote URLs and unreadable files.
	 */
	public static EncodedImage encodeForModel(String source) {
		try {
			byte[] bytes;
			String mime;
			if (ChatMedia.isDataUrl(source)) {
				int comma = source.indexOf(',');
				mime = source.substring(5, Math.max(5, source.indexOf(';'))).trim();
				bytes = Base64.getMimeDecoder().decode(source.substring(comma + 1));
			} else {
				File file = ChatMedia.toLocalFile(source);
				if (file == null || !file.isFile()) {
					return null;
				}
				bytes = Files.readAllBytes(file.toPath());
				mime = ChatMedia.mimeOf(file.getPath());
			}
			boolean supported = mime != null && (mime.equals("image/png") || mime.equals("image/jpeg")
					|| mime.equals("image/gif") || mime.equals("image/webp"));
			boolean tooBig = bytes.length > MAX_MODEL_IMAGE_BYTES;
			// GIF and WebP pass through untouched when small, so animation survives (and
			// ImageIO cannot decode WebP anyway).
			boolean passThrough = supported && !tooBig && ("image/gif".equals(mime) || "image/webp".equals(mime));
			BufferedImage image = passThrough ? null : ImageIO.read(new java.io.ByteArrayInputStream(bytes));
			if (image != null && (!supported || tooBig
					|| Math.max(image.getWidth(), image.getHeight()) > MAX_MODEL_IMAGE_SIDE)) {
				return reencode(image);
			}
			if (!supported || tooBig) {
				return null;
			}
			return new EncodedImage(mime, Base64.getEncoder().encodeToString(bytes));
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	private static EncodedImage reencode(BufferedImage image) throws IOException {
		int width = image.getWidth();
		int height = image.getHeight();
		double scale = Math.min(1.0, (double) MAX_MODEL_IMAGE_SIDE / Math.max(width, height));
		int w = Math.max(1, (int) Math.round(width * scale));
		int h = Math.max(1, (int) Math.round(height * scale));
		BufferedImage scaled = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = scaled.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setColor(java.awt.Color.WHITE);
		g.fillRect(0, 0, w, h);
		g.drawImage(image, 0, 0, w, h, null);
		g.dispose();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(scaled, "jpg", out);
		return new EncodedImage("image/jpeg", Base64.getEncoder().encodeToString(out.toByteArray()));
	}

	private static String extensionFor(String mime) {
		if (mime == null) {
			return "bin";
		}
		String m = mime.toLowerCase(Locale.ROOT).trim();
		return switch (m) {
		case "image/png" -> "png";
		case "image/jpeg", "image/jpg" -> "jpg";
		case "image/gif" -> "gif";
		case "image/webp" -> "webp";
		case "video/mp4" -> "mp4";
		case "video/webm" -> "webm";
		case "video/quicktime" -> "mov";
		case "audio/mpeg", "audio/mp3" -> "mp3";
		case "audio/wav", "audio/x-wav", "audio/wave" -> "wav";
		case "audio/ogg" -> "ogg";
		case "audio/flac" -> "flac";
		case "application/pdf" -> "pdf";
		case "application/json" -> "json";
		case "text/plain" -> "txt";
		default -> {
			int slash = m.indexOf('/');
			String sub = slash < 0 ? "" : m.substring(slash + 1).replaceAll("[^a-z0-9]", "");
			yield sub.isEmpty() || sub.length() > 5 ? "bin" : sub;
		}
		};
	}
}
