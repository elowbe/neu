package com.loom.agent;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import com.jinteractive.gui.neo.chat.ChatMedia;
import com.jinteractive.media.Video;
import com.loom.Audio;

/**
 * What a tool returned, normalized into parts. Tool responses are JSON objects such as
 *
 * <pre>
 * {"type": "text",  "text": "..."}
 * {"type": "image", "source": "/path.png" | "https://..." | "data:image/png;base64,..."}
 * {"type": "image", "data": "&lt;base64&gt;", "mimeType": "image/png"}
 * {"type": "video" | "audio" | "file", "source": "...", "name": "..."}
 * {"type": "link",  "url": "https://...", "title": "..."}
 * {"type": "json",  "data": {...}}
 * {"type": "error", "text": "..."}
 * {"content": [part, part, ...], "isError": false}
 * </pre>
 *
 * Any other JSON object is passed to the model as structured data. Plain strings,
 * images, videos and files are accepted too and converted to the matching part.
 */
public final class AgentToolResult {

	public enum Kind {
		TEXT, IMAGE, VIDEO, AUDIO, FILE, LINK, JSON
	}

	/** One piece of a result. {@code source} is a path, URL or data URL for media and links. */
	public record Part(Kind kind, String text, String source, String title, Object data) {
		JSONObject toJson() {
			JSONObject json = new JSONObject().put("type", kind.name().toLowerCase(Locale.ROOT));
			if (text != null && !text.isEmpty()) {
				json.put(kind == Kind.LINK ? "title" : "text", text);
			}
			if (source != null) {
				json.put(kind == Kind.LINK ? "url" : "source", source);
			}
			if (title != null && kind != Kind.LINK) {
				json.put("name", title);
			}
			if (data != null) {
				json.put("data", data);
			}
			return json;
		}
	}

	private final List<Part> parts;
	private final boolean error;

	private AgentToolResult(List<Part> parts, boolean error) {
		this.parts = List.copyOf(parts);
		this.error = error;
	}

	public static AgentToolResult text(String text) {
		return new AgentToolResult(List.of(new Part(Kind.TEXT, text == null ? "" : text, null, null, null)), false);
	}

	public static AgentToolResult error(String message) {
		return new AgentToolResult(List.of(new Part(Kind.TEXT, message == null ? "Tool failed" : message, null, null,
				null)), true);
	}

	public List<Part> parts() {
		return parts;
	}

	public boolean isError() {
		return error;
	}

	// ------------------------------------------------------------------
	// Parsing
	// ------------------------------------------------------------------

	/** Normalizes any value an AgentToolResponse node may receive. */
	public static AgentToolResult from(Object value) {
		if (value instanceof AgentToolResult result) {
			return result;
		}
		List<Part> parts = new ArrayList<>();
		boolean[] error = { false };
		collect(value, parts, error);
		if (parts.isEmpty()) {
			parts.add(new Part(Kind.TEXT, "(no output)", null, null, null));
		}
		return new AgentToolResult(parts, error[0]);
	}

	private static void collect(Object value, List<Part> parts, boolean[] error) {
		if (value == null || value == JSONObject.NULL) {
			return;
		}
		if (value instanceof JSONObject json) {
			collectObject(json, parts, error);
		} else if (value instanceof JSONArray array) {
			if (isPartList(array)) {
				for (int i = 0; i < array.length(); i++) {
					collect(array.opt(i), parts, error);
				}
			} else {
				parts.add(new Part(Kind.JSON, null, null, null, array));
			}
		} else if (value instanceof Collection<?> collection) {
			collect(new JSONArray(collection), parts, error);
		} else if (value instanceof String text) {
			collectString(text, parts, error);
		} else if (value instanceof BufferedImage image) {
			try {
				parts.add(new Part(Kind.IMAGE, null, AgentMedia.save(image), null, null));
			} catch (Exception e) {
				parts.add(new Part(Kind.TEXT, "Could not save the image: " + e.getMessage(), null, null, null));
				error[0] = true;
			}
		} else if (value instanceof File file) {
			parts.add(mediaPart(kindOf(file.getAbsolutePath()), file.getAbsolutePath(), file.getName(), null));
		} else if (value instanceof Video video) {
			collectVideo(video, parts, error);
		} else if (value instanceof Audio audio) {
			try {
				File file = audio.getFile();
				parts.add(mediaPart(Kind.AUDIO, file.getAbsolutePath(), file.getName(), null));
			} catch (java.io.IOException e) {
				error[0] = true;
				parts.add(new Part(Kind.TEXT, "Could not attach audio: " + e.getMessage(), null, null, null));
			}
		} else if (value instanceof Number || value instanceof Boolean) {
			parts.add(new Part(Kind.TEXT, value.toString(), null, null, null));
		} else {
			parts.add(new Part(Kind.TEXT, value.toString(), null, null, null));
		}
	}

	private static void collectVideo(Video video, List<Part> parts, boolean[] error) {
		String path = video.getSourcePath();
		if (path == null || !new File(path).isFile()) {
			try {
				path = AgentMedia.directory().resolve("tool-" + java.util.UUID.randomUUID() + ".mp4").toString();
				video.saveToFile(path);
			} catch (Exception e) {
				parts.add(new Part(Kind.TEXT, "Could not save the video: " + e.getMessage(), null, null, null));
				error[0] = true;
				return;
			}
		}
		parts.add(new Part(Kind.VIDEO, null, path, new File(path).getName(), null));
	}

	private static void collectString(String text, List<Part> parts, boolean[] error) {
		String trimmed = text.trim();
		if ((trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
			try {
				collect(new JSONTokener(trimmed).nextValue(), parts, error);
				return;
			} catch (RuntimeException notJson) {
				// Plain text that happens to look like JSON.
			}
		}
		if (!trimmed.isEmpty() && trimmed.indexOf('\n') < 0) {
			Kind kind = kindOf(trimmed);
			File local = ChatMedia.toLocalFile(trimmed);
			boolean existing = local != null && local.exists();
			if (existing || ChatMedia.isDataUrl(trimmed)) {
				parts.add(mediaPart(kind, trimmed, null, null));
				return;
			}
			if (ChatMedia.isUrl(trimmed) && trimmed.indexOf(' ') < 0) {
				parts.add(kind == Kind.FILE ? new Part(Kind.LINK, null, trimmed, null, null)
						: mediaPart(kind, trimmed, null, null));
				return;
			}
		}
		parts.add(new Part(Kind.TEXT, text, null, null, null));
	}

	private static void collectObject(JSONObject json, List<Part> parts, boolean[] error) {
		if (json.optBoolean("isError", json.optBoolean("is_error", false))) {
			error[0] = true;
		}
		Object content = json.opt("content");
		if (content instanceof JSONArray array && !json.has("type")) {
			collect(array, parts, error);
			return;
		}
		String type = json.optString("type", "").toLowerCase(Locale.ROOT).trim();
		switch (type) {
		case "text" -> parts.add(new Part(Kind.TEXT, firstString(json, "text", "content", "value"), null, null, null));
		case "error" -> {
			error[0] = true;
			parts.add(new Part(Kind.TEXT, firstString(json, "text", "message", "error", "content"), null, null, null));
		}
		case "image", "video", "audio", "file", "document" -> {
			Kind kind = switch (type) {
			case "image" -> Kind.IMAGE;
			case "video" -> Kind.VIDEO;
			case "audio" -> Kind.AUDIO;
			default -> Kind.FILE;
			};
			String source = mediaSource(json, error);
			if (source == null) {
				parts.add(new Part(Kind.TEXT, "A " + type + " response needs a \"source\", \"path\", \"url\" or "
						+ "\"data\" field.", null, null, null));
				error[0] = true;
				return;
			}
			if (kind == Kind.FILE) {
				kind = kindOf(source);
			}
			parts.add(mediaPart(kind, source, firstString(json, "name", "title", "filename"),
					firstString(json, "caption", "text", "description")));
		}
		case "link", "url" -> {
			String url = firstString(json, "url", "href", "source", "link");
			if (url == null) {
				parts.add(new Part(Kind.TEXT, "A link response needs a \"url\" field.", null, null, null));
				error[0] = true;
				return;
			}
			String title = firstString(json, "title", "text", "name");
			String description = firstString(json, "description", "caption");
			parts.add(new Part(Kind.LINK, title, url, description, null));
		}
		case "json", "data", "object" -> {
			Object data = json.has("data") ? json.opt("data") : json.has("json") ? json.opt("json") : json.opt("value");
			parts.add(new Part(Kind.JSON, null, null, null, data == null ? JSONObject.NULL : data));
		}
		default -> {
			if (type.isEmpty() && json.length() == 1 && json.has("text")) {
				parts.add(new Part(Kind.TEXT, json.optString("text"), null, null, null));
			} else if (type.isEmpty() && json.length() == 1 && json.has("error")) {
				error[0] = true;
				parts.add(new Part(Kind.TEXT, String.valueOf(json.opt("error")), null, null, null));
			} else {
				parts.add(new Part(Kind.JSON, null, null, null, json));
			}
		}
		}
	}

	private static boolean isPartList(JSONArray array) {
		if (array.isEmpty()) {
			return false;
		}
		for (int i = 0; i < array.length(); i++) {
			Object item = array.opt(i);
			if (item instanceof JSONObject json) {
				if (!json.has("type") && !json.has("content")) {
					return false;
				}
			} else if (!(item instanceof String || item instanceof BufferedImage || item instanceof File
					|| item instanceof Video || item instanceof Audio)) {
				return false;
			}
		}
		return true;
	}

	/** Source of a media part; base64 payloads are written to a file the chat can show. */
	private static String mediaSource(JSONObject json, boolean[] error) {
		Object source = json.opt("source");
		if (source instanceof JSONObject nested) {
			String data = nested.optString("data", null);
			if (data != null) {
				return saved(data, nested.optString("media_type", nested.optString("mimeType", null)), error);
			}
			return firstString(nested, "url", "path");
		}
		String direct = firstString(json, "source", "path", "url", "src", "file");
		if (direct != null) {
			return direct;
		}
		String data = firstString(json, "data", "base64");
		if (data != null) {
			if (data.startsWith("data:")) {
				return data;
			}
			return saved(data, firstString(json, "mimeType", "mime", "media_type"), error);
		}
		return null;
	}

	private static String saved(String data, String mime, boolean[] error) {
		try {
			return AgentMedia.saveBase64(data, mime);
		} catch (Exception e) {
			error[0] = true;
			return null;
		}
	}

	private static Part mediaPart(Kind kind, String source, String name, String caption) {
		return new Part(kind, caption, source, name, null);
	}

	private static Kind kindOf(String source) {
		return switch (ChatMedia.kindOf(source)) {
		case IMAGE -> Kind.IMAGE;
		case VIDEO -> Kind.VIDEO;
		case AUDIO -> Kind.AUDIO;
		default -> Kind.FILE;
		};
	}

	private static String firstString(JSONObject json, String... keys) {
		for (String key : keys) {
			Object value = json.opt(key);
			if (value instanceof String text && !text.isBlank()) {
				return text;
			}
		}
		return null;
	}

	// ------------------------------------------------------------------
	// Output
	// ------------------------------------------------------------------

	/** What the model reads. Media are described by kind and location. */
	public String modelText() {
		StringBuilder out = new StringBuilder();
		for (Part part : parts) {
			if (out.length() > 0) {
				out.append("\n\n");
			}
			switch (part.kind()) {
			case TEXT -> out.append(part.text());
			case JSON -> out.append(part.data() instanceof JSONObject object ? object.toString(2)
					: part.data() instanceof JSONArray array ? array.toString(2) : String.valueOf(part.data()));
			case LINK -> {
				out.append("Link: ");
				if (part.text() != null) {
					out.append(part.text()).append(" — ");
				}
				out.append(part.source());
				if (part.title() != null) {
					out.append("\n").append(part.title());
				}
			}
			default -> {
				String kind = part.kind().name().toLowerCase(Locale.ROOT);
				out.append("[").append(kind).append(": ")
						.append(ChatMedia.isDataUrl(part.source()) ? "inline data" : part.source()).append("]");
				out.append(" (shown to the user in the chat)");
				if (part.text() != null) {
					out.append("\n").append(part.text());
				}
			}
			}
		}
		return out.toString().trim();
	}

	/** Text shown in the chat's tool card: everything except the media themselves. */
	public String displayText() {
		StringBuilder out = new StringBuilder();
		for (Part part : parts) {
			String piece = switch (part.kind()) {
			case TEXT -> part.text();
			case JSON -> part.data() instanceof JSONObject object ? object.toString(2)
					: part.data() instanceof JSONArray array ? array.toString(2) : String.valueOf(part.data());
			case LINK -> (part.text() != null ? part.text() + "\n" : "") + part.source()
					+ (part.title() != null ? "\n" + part.title() : "");
			default -> part.text();
			};
			if (piece != null && !piece.isBlank()) {
				if (out.length() > 0) {
					out.append("\n\n");
				}
				out.append(piece);
			}
		}
		return out.toString();
	}

	/** Image sources the model can be shown (local files and data URLs). */
	public List<String> imageSources() {
		List<String> sources = new ArrayList<>();
		for (Part part : parts) {
			if (part.kind() == Kind.IMAGE && !ChatMedia.isUrl(part.source())) {
				sources.add(part.source());
			}
		}
		return sources;
	}

	/** Media, files and links in the chat's attachment format. */
	public JSONArray attachmentsJson() {
		JSONArray attachments = new JSONArray();
		for (Part part : parts) {
			if (part.source() == null) {
				continue;
			}
			JSONObject attachment = new JSONObject();
			attachment.put("type", switch (part.kind()) {
			case IMAGE -> "image";
			case VIDEO -> "video";
			case AUDIO -> "audio";
			default -> "file";
			});
			attachment.put(ChatMedia.isUrl(part.source()) || ChatMedia.isDataUrl(part.source()) ? "url" : "path",
					part.source());
			String name = part.kind() == Kind.LINK ? part.text() : part.title();
			if (name != null) {
				attachment.put("name", name);
			}
			attachments.put(attachment);
		}
		return attachments;
	}

	/** Canonical JSON form: {@code {"isError": ..., "content": [parts]}}. */
	public JSONObject toJson() {
		JSONArray content = new JSONArray();
		for (Part part : parts) {
			content.put(part.toJson());
		}
		return new JSONObject().put("isError", error).put("content", content);
	}

	@Override
	public String toString() {
		return toJson().toString();
	}
}
