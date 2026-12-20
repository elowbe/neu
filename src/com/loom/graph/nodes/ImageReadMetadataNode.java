package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.Tag;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageReadMetadataNode extends Node {
	{
		nodeDescription = "Reads metadata from an image file path or bytes. PNG text chunks (tEXt/zTXt/iTXt) come back as a JSON object with JSON values parsed; JPEG/WebP and other formats return EXIF/XMP tags grouped by directory. Also extracts the ComfyUI workflow and API prompt, the A1111/CivitAI 'parameters' text, and parses it into prompt, negative prompt, and settings such as Steps, Seed and Civitai resources. A BufferedImage has no metadata, so pass the file path.";
		category = "Image";
	}

	public ImageReadMetadataNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "image", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "metadata", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "workflow", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "apiPrompt", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "parameters", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "generationParameters", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "prompt", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "negativePrompt", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			byte[] bytes = readBytes(getAttribute("image").getValue());
			JSONObject metadata = new JSONObject();
			String workflow = null;
			String apiPrompt = null;
			String parameters = null;

			if (PngTextMetadata.isPng(bytes)) {
				Map<String, String> entries = PngTextMetadata.readTextChunks(bytes);
				for (Map.Entry<String, String> entry : entries.entrySet()) {
					metadata.put(entry.getKey(), parseJsonOrText(entry.getValue()));
				}
				workflow = entries.get("workflow");
				apiPrompt = entries.get("prompt");
				parameters = entries.get("parameters");
			} else {
				Metadata exif = ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes));
				for (Directory directory : exif.getDirectories()) {
					JSONObject tags = new JSONObject();
					for (Tag tag : directory.getTags()) {
						String value = directory.getString(tag.getTagType());
						// ComfyUI's WebP/animated savers store "workflow:{...}" and "prompt:{...}" in EXIF strings.
						if (value != null && value.startsWith("workflow:")) {
							workflow = value.substring("workflow:".length());
						} else if (value != null && value.startsWith("prompt:")) {
							apiPrompt = value.substring("prompt:".length());
						}
						tags.put(tag.getTagName(), tag.getDescription());
					}
					if (directory instanceof ExifSubIFDDirectory
							&& directory.containsTag(ExifSubIFDDirectory.TAG_USER_COMMENT)) {
						// A1111 and CivitAI store generation parameters in the EXIF UserComment.
						parameters = decodeUserComment(directory.getByteArray(ExifSubIFDDirectory.TAG_USER_COMMENT));
						tags.put("User Comment", parameters);
					}
					if (!tags.isEmpty()) {
						metadata.put(directory.getName(), tags);
					}
				}
			}

			JSONObject generation = parameters == null || parameters.isBlank() ? null : parseParameters(parameters);
			setAttributeValue("metadata", metadata);
			setAttributeValue("workflow", toJsonObject(workflow));
			setAttributeValue("apiPrompt", toJsonObject(apiPrompt));
			setAttributeValue("parameters", parameters);
			setAttributeValue("generationParameters", generation);
			setAttributeValue("prompt", generation == null ? null : generation.optString("prompt", null));
			setAttributeValue("negativePrompt", generation == null ? null : generation.optString("negativePrompt", null));
			setAttributeValue("outputImage", ImageIO.read(new ByteArrayInputStream(bytes)));
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Error reading image metadata: " + e.getMessage());
		}
	}

	/**
	 * Parses A1111-style generation parameters: prompt lines, an optional
	 * "Negative prompt:" section, and a final "Key: value, Key: value" settings line.
	 * Numbers become numbers, quoted values are unquoted, and JSON values (such as
	 * Civitai resources or Hashes) are parsed.
	 */
	static JSONObject parseParameters(String text) {
		String[] lines = text.strip().split("\r?\n");
		JSONObject settings = parseSettings(lines[lines.length - 1]);
		boolean hasSettings = settings.length() >= 3;
		int promptLineCount = hasSettings ? lines.length - 1 : lines.length;

		StringBuilder prompt = new StringBuilder();
		StringBuilder negative = null;
		for (int i = 0; i < promptLineCount; i++) {
			String line = lines[i];
			if (negative == null && line.startsWith("Negative prompt:")) {
				negative = new StringBuilder(line.substring("Negative prompt:".length()).strip());
			} else {
				StringBuilder target = negative == null ? prompt : negative;
				if (target.length() > 0) {
					target.append('\n');
				}
				target.append(line);
			}
		}

		JSONObject result = new JSONObject();
		result.put("prompt", prompt.toString().strip());
		result.put("negativePrompt", negative == null ? "" : negative.toString().strip());
		if (hasSettings) {
			for (String key : settings.keySet()) {
				result.put(key, settings.get(key));
			}
		}
		return result;
	}

	private static JSONObject parseSettings(String line) {
		JSONObject settings = new JSONObject();
		int i = 0;
		int n = line.length();
		while (i < n) {
			while (i < n && (line.charAt(i) == ',' || Character.isWhitespace(line.charAt(i)))) {
				i++;
			}
			int colon = line.indexOf(':', i);
			if (colon < 0) {
				break;
			}
			String key = line.substring(i, colon).strip();
			if (key.isEmpty() || key.indexOf(',') >= 0 || key.indexOf('"') >= 0) {
				return new JSONObject(); // Not a settings line.
			}
			i = colon + 1;
			while (i < n && line.charAt(i) == ' ') {
				i++;
			}

			int start = i;
			Object value;
			char c = i < n ? line.charAt(i) : 0;
			if (c == '"') {
				i = skipString(line, i);
				String quoted = line.substring(start, i);
				value = parseJsonOrText(quoted);
			} else if (c == '[' || c == '{') {
				i = skipBalanced(line, i);
				value = parseJsonOrText(line.substring(start, i));
			} else {
				while (i < n && line.charAt(i) != ',') {
					i++;
				}
				value = toScalar(line.substring(start, i).strip());
			}
			settings.put(key, value);
		}
		return settings;
	}

	/** Returns the index just past the JSON string starting at {@code i}. */
	private static int skipString(String s, int i) {
		for (i = i + 1; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '\\') {
				i++;
			} else if (c == '"') {
				return i + 1;
			}
		}
		return s.length();
	}

	/** Returns the index just past the bracketed JSON value starting at {@code i}. */
	private static int skipBalanced(String s, int i) {
		int depth = 0;
		while (i < s.length()) {
			char c = s.charAt(i);
			if (c == '"') {
				i = skipString(s, i);
				continue;
			}
			if (c == '[' || c == '{') {
				depth++;
			} else if ((c == ']' || c == '}') && --depth == 0) {
				return i + 1;
			}
			i++;
		}
		return s.length();
	}

	private static Object toScalar(String value) {
		if (value.matches("-?\\d{1,18}")) {
			return Long.parseLong(value);
		}
		if (value.matches("-?\\d*\\.\\d+")) {
			return Double.parseDouble(value);
		}
		return value;
	}

	/** Parses JSON objects, arrays and strings; anything else is returned as text. */
	private static Object parseJsonOrText(String value) {
		String text = value.strip();
		try {
			if (text.startsWith("{")) {
				return new JSONObject(text);
			}
			if (text.startsWith("[")) {
				return new JSONArray(text);
			}
			if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
				return new JSONArray("[" + text + "]").getString(0);
			}
		} catch (Exception e) {
			// Not valid JSON; keep the raw text.
		}
		return value;
	}

	private static JSONObject toJsonObject(String value) {
		Object parsed = value == null ? null : parseJsonOrText(value);
		return parsed instanceof JSONObject ? (JSONObject) parsed : null;
	}

	/** Decodes an EXIF UserComment, honouring its 8-byte character code header. */
	static String decodeUserComment(byte[] bytes) {
		if (bytes == null) {
			return null;
		}
		if (bytes.length < 8) {
			return new String(bytes, StandardCharsets.UTF_8).strip();
		}
		String header = new String(bytes, 0, 8, StandardCharsets.US_ASCII);
		byte[] body = Arrays.copyOfRange(bytes, 8, bytes.length);
		Charset charset;
		if (header.startsWith("UNICODE")) {
			// piexif (used by A1111) writes big-endian; some tools write little-endian.
			boolean littleEndian = body.length >= 2 && body[0] != 0 && body[1] == 0;
			charset = littleEndian ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE;
		} else if (header.startsWith("ASCII") || header.charAt(0) == 0) {
			charset = StandardCharsets.UTF_8;
		} else {
			// No recognised header: the whole field is text.
			body = bytes;
			charset = StandardCharsets.UTF_8;
		}
		return new String(body, charset).replace("\u0000", "").strip();
	}

	private static byte[] readBytes(Object image) throws Exception {
		if (image == null) {
			throw new IllegalArgumentException("image is required");
		}
		if (image instanceof byte[]) {
			return (byte[]) image;
		}
		if (image instanceof BufferedImage) {
			throw new IllegalArgumentException("a BufferedImage carries no metadata; connect the image file path instead");
		}
		Path path = image instanceof File ? ((File) image).toPath() : WriteFileNode.resolvePath(image.toString().trim());
		if (!Files.isRegularFile(path)) {
			throw new IllegalArgumentException("Image file not found: " + path);
		}
		return Files.readAllBytes(path);
	}

	private void setError(String message) {
		setAttributeValue("metadata", null);
		setAttributeValue("workflow", null);
		setAttributeValue("apiPrompt", null);
		setAttributeValue("parameters", null);
		setAttributeValue("generationParameters", null);
		setAttributeValue("prompt", null);
		setAttributeValue("negativePrompt", null);
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}
