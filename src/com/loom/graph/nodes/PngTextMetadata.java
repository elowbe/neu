package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Node;

/**
 * Reads and writes PNG text chunks (tEXt / zTXt / iTXt) the way ComfyUI, A1111
 * and CivitAI use them. Existing PNG files keep their pixel data and other chunks byte-for-byte;
 * only text chunks with the same keywords are replaced.
 */
final class PngTextMetadata {
	private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' };

	/** The result of {@link #write}. */
	static final class Result {
		final Path path;
		final byte[] bytes;
		final BufferedImage image;

		Result(Path path, byte[] bytes, BufferedImage image) {
			this.path = path;
			this.bytes = bytes;
			this.image = image;
		}
	}

	private PngTextMetadata() {
	}

	/**
	 * Converts a JSON object (or JSON text) into PNG text entries. String values are
	 * written verbatim; objects, arrays and other values are serialized as JSON.
	 */
	static Map<String, String> entriesFromJson(Object metadata) {
		JSONObject json = toJsonObject(metadata);
		Map<String, String> entries = new LinkedHashMap<>();
		if (json == null) {
			return entries;
		}
		for (String key : json.keySet()) {
			Object value = json.get(key);
			if (value == null || value == JSONObject.NULL) {
				continue;
			}
			entries.put(key, value instanceof String ? (String) value : value.toString());
		}
		return entries;
	}

	static JSONObject toJsonObject(Object value) {
		if (value == null) {
			return null;
		}
		if (value instanceof JSONObject) {
			return (JSONObject) value;
		}
		if (value instanceof Map) {
			return new JSONObject((Map<?, ?>) value);
		}
		String text = value.toString().trim();
		return text.isEmpty() ? null : new JSONObject(text);
	}

	/** Parses JSON text into a JSONObject or JSONArray; returns non-JSON values unchanged. */
	static Object toJson(Object value) {
		if (!(value instanceof String)) {
			return value;
		}
		String text = ((String) value).trim();
		if (text.startsWith("{")) {
			return new JSONObject(text);
		}
		if (text.startsWith("[")) {
			return new JSONArray(text);
		}
		return text.isEmpty() ? null : text;
	}

	/** A decoded image plus the PNG bytes metadata will be added to. */
	static final class Source {
		final Path path;
		final byte[] png;
		final BufferedImage image;

		private Source(Path path, byte[] png, BufferedImage image) {
			this.path = path;
			this.png = png;
			this.image = image;
		}
	}

	/**
	 * Loads a BufferedImage, or a path/File pointing at an existing image. PNG files
	 * keep their original bytes; anything else is re-encoded as PNG.
	 */
	static Source load(Object image) throws IOException {
		if (image == null) {
			throw new IllegalArgumentException("image is required");
		}
		if (image instanceof BufferedImage) {
			BufferedImage buffered = (BufferedImage) image;
			return new Source(null, encodePng(buffered), buffered);
		}
		Path path = image instanceof File ? ((File) image).toPath() : WriteFileNode.resolvePath(image.toString().trim());
		if (!Files.isRegularFile(path)) {
			throw new IOException("Image file not found: " + path);
		}
		byte[] original = Files.readAllBytes(path);
		BufferedImage buffered = ImageIO.read(path.toFile());
		if (buffered == null) {
			throw new IOException("Unsupported image format: " + path);
		}
		return new Source(path, isPng(original) ? original : encodePng(buffered), buffered);
	}

	static Result write(Object image, Map<String, String> entries, String outputPath) throws IOException {
		return write(load(image), entries, outputPath);
	}

	/**
	 * Writes {@code source} as a PNG carrying {@code entries}.
	 *
	 * @param outputPath destination; blank writes next to a source file (suffix
	 *                   {@code _metadata}) or to a temp file for in-memory images
	 */
	static Result write(Source source, Map<String, String> entries, String outputPath) throws IOException {
		byte[] bytes = withTextChunks(source.png, entries);
		Path target = resolveOutput(outputPath, source.path);
		if (target.getParent() != null) {
			Files.createDirectories(target.getParent());
		}
		Files.write(target, bytes);
		return new Result(target, bytes, source.image);
	}

	/** Returns a copy of {@code png} with {@code entries} inserted before IEND. */
	static byte[] withTextChunks(byte[] png, Map<String, String> entries) {
		if (!isPng(png)) {
			throw new IllegalArgumentException("Not a PNG file");
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream(png.length + 1024);
		out.write(png, 0, PNG_SIGNATURE.length);

		int pos = PNG_SIGNATURE.length;
		while (pos + 12 <= png.length) {
			int length = readInt(png, pos);
			String type = new String(png, pos + 4, 4, StandardCharsets.ISO_8859_1);
			int chunkSize = 12 + length;
			if (length < 0 || pos + chunkSize > png.length) {
				throw new IllegalArgumentException("Corrupt PNG chunk " + type);
			}

			if ("IEND".equals(type)) {
				for (Map.Entry<String, String> entry : entries.entrySet()) {
					writeTextChunk(out, entry.getKey(), entry.getValue());
				}
			}
			boolean replaced = isTextChunk(type) && entries.containsKey(readKeyword(png, pos + 8, length));
			if (!replaced) {
				out.write(png, pos, chunkSize);
			}
			if ("IEND".equals(type)) {
				break;
			}
			pos += chunkSize;
		}
		return out.toByteArray();
	}

	/** Reads every tEXt, zTXt and iTXt entry in a PNG, decompressing where needed. */
	static Map<String, String> readTextChunks(byte[] png) {
		if (!isPng(png)) {
			throw new IllegalArgumentException("Not a PNG file");
		}
		Map<String, String> entries = new LinkedHashMap<>();
		int pos = PNG_SIGNATURE.length;
		while (pos + 12 <= png.length) {
			int length = readInt(png, pos);
			if (length < 0 || pos + 12 + length > png.length) {
				break;
			}
			String type = new String(png, pos + 4, 4, StandardCharsets.ISO_8859_1);
			int data = pos + 8;
			int end = data + length;
			if (isTextChunk(type)) {
				String keyword = readKeyword(png, data, length);
				int p = data + keyword.length() + 1;
				try {
					if ("tEXt".equals(type)) {
						entries.put(keyword, new String(png, p, end - p, StandardCharsets.ISO_8859_1));
					} else if ("zTXt".equals(type)) {
						entries.put(keyword, new String(inflate(png, p + 1, end), StandardCharsets.ISO_8859_1));
					} else {
						boolean compressed = p < end && png[p] != 0;
						p += 2; // compression flag, compression method
						p = indexOfNull(png, p, end) + 1; // language tag
						p = indexOfNull(png, p, end) + 1; // translated keyword
						byte[] text = compressed ? inflate(png, p, end) : Arrays.copyOfRange(png, Math.min(p, end), end);
						entries.put(keyword, new String(text, StandardCharsets.UTF_8));
					}
				} catch (DataFormatException e) {
					// Skip a corrupt compressed chunk rather than failing the whole read.
				}
			}
			if ("IEND".equals(type)) {
				break;
			}
			pos = end + 4;
		}
		return entries;
	}

	static boolean isPng(byte[] bytes) {
		if (bytes.length < PNG_SIGNATURE.length) {
			return false;
		}
		for (int i = 0; i < PNG_SIGNATURE.length; i++) {
			if (bytes[i] != PNG_SIGNATURE[i]) {
				return false;
			}
		}
		return true;
	}

	private static byte[] inflate(byte[] bytes, int start, int end) throws DataFormatException {
		Inflater inflater = new Inflater();
		try {
			inflater.setInput(bytes, start, Math.max(0, end - start));
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			while (!inflater.finished()) {
				int n = inflater.inflate(buffer);
				if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
					break;
				}
				out.write(buffer, 0, n);
			}
			return out.toByteArray();
		} finally {
			inflater.end();
		}
	}

	static String formatNumber(Node node, String attribute) {
		Object value = node.getAttribute(attribute).getValue();
		if (value instanceof Double || value instanceof Float) {
			double d = ((Number) value).doubleValue();
			if (d == Math.rint(d) && !Double.isInfinite(d)) {
				return Long.toString((long) d);
			}
		}
		return node.getAttributeValueAs(attribute, String.class).trim();
	}

	private static Path resolveOutput(String outputPath, Path source) throws IOException {
		if (outputPath != null && !outputPath.isBlank()) {
			return WriteFileNode.resolvePath(outputPath.trim());
		}
		if (source != null) {
			String name = source.getFileName().toString();
			int dot = name.lastIndexOf('.');
			String base = dot > 0 ? name.substring(0, dot) : name;
			return source.resolveSibling(base + "_metadata.png");
		}
		return Files.createTempFile("loom-metadata-", ".png");
	}

	private static byte[] encodePng(BufferedImage image) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		if (!ImageIO.write(image, "png", out)) {
			throw new IOException("No PNG writer available for this image type");
		}
		return out.toByteArray();
	}

	private static void writeTextChunk(ByteArrayOutputStream out, String keyword, String value) {
		if (keyword.isEmpty() || keyword.length() > 79 || !isLatin1(keyword)) {
			throw new IllegalArgumentException("PNG metadata keys must be 1-79 Latin-1 characters: " + keyword);
		}
		ByteArrayOutputStream data = new ByteArrayOutputStream();
		data.writeBytes(keyword.getBytes(StandardCharsets.ISO_8859_1));
		data.write(0);
		String type;
		if (isLatin1(value)) {
			type = "tEXt";
			data.writeBytes(value.getBytes(StandardCharsets.ISO_8859_1));
		} else {
			// iTXt: compression flag 0, method 0, empty language tag and translated keyword.
			type = "iTXt";
			data.write(0);
			data.write(0);
			data.write(0);
			data.write(0);
			data.writeBytes(value.getBytes(StandardCharsets.UTF_8));
		}

		byte[] typeBytes = type.getBytes(StandardCharsets.ISO_8859_1);
		byte[] payload = data.toByteArray();
		CRC32 crc = new CRC32();
		crc.update(typeBytes);
		crc.update(payload);

		writeInt(out, payload.length);
		out.writeBytes(typeBytes);
		out.writeBytes(payload);
		writeInt(out, (int) crc.getValue());
	}

	private static boolean isTextChunk(String type) {
		return "tEXt".equals(type) || "iTXt".equals(type) || "zTXt".equals(type);
	}

	private static String readKeyword(byte[] png, int start, int length) {
		int end = indexOfNull(png, start, start + length);
		return new String(png, start, end - start, StandardCharsets.ISO_8859_1);
	}

	private static int indexOfNull(byte[] bytes, int start, int end) {
		for (int i = start; i < end; i++) {
			if (bytes[i] == 0) {
				return i;
			}
		}
		return end;
	}

	private static boolean isLatin1(String text) {
		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) > 0xFF) {
				return false;
			}
		}
		return true;
	}

	private static int readInt(byte[] b, int pos) {
		return ((b[pos] & 0xff) << 24) | ((b[pos + 1] & 0xff) << 16) | ((b[pos + 2] & 0xff) << 8) | (b[pos + 3] & 0xff);
	}

	private static void writeInt(ByteArrayOutputStream out, int value) {
		out.write(value >>> 24);
		out.write(value >>> 16);
		out.write(value >>> 8);
		out.write(value);
	}
}
