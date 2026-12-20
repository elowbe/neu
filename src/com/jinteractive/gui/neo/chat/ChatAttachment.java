package com.jinteractive.gui.neo.chat;

import java.io.File;
import java.util.Objects;

import org.json.JSONObject;

/** A file, URL or data URL attached to (or embedded in) a chat message. */
public final class ChatAttachment {
	public final String source;
	public final String name;
	public final ChatMedia.Kind kind;
	public final String mime;
	public final long size;
	/** Reference tag used in message text, e.g. {@code image1} for {@code <image1>}; may be null. */
	public final String ref;

	public ChatAttachment(String source, String name, ChatMedia.Kind kind, String mime, long size) {
		this(source, name, kind, mime, size, null);
	}

	public ChatAttachment(String source, String name, ChatMedia.Kind kind, String mime, long size, String ref) {
		this.ref = ref == null || ref.isBlank() ? null : ref;
		this.source = Objects.requireNonNull(source);
		this.name = name == null || name.isBlank() ? ChatMedia.displayName(source) : name;
		this.kind = kind == null ? ChatMedia.kindOf(source) : kind;
		this.mime = mime == null ? ChatMedia.mimeOf(source) : mime;
		this.size = size;
	}

	public static ChatAttachment fromFile(File file) {
		File absolute = file.getAbsoluteFile();
		String path = absolute.getPath();
		return new ChatAttachment(path, absolute.getName(), ChatMedia.kindOf(path), ChatMedia.mimeOf(path),
				absolute.isFile() ? absolute.length() : -1);
	}

	public static ChatAttachment fromSource(String source) {
		File local = ChatMedia.toLocalFile(source);
		if (local != null && local.exists()) {
			return fromFile(local);
		}
		long size = ChatMedia.isDataUrl(source) ? (long) (source.length() * 0.75) : -1;
		return new ChatAttachment(source, null, null, null, size);
	}

	/** Parses either a bare string source or an attachment object. */
	public static ChatAttachment fromJson(Object value) {
		if (value instanceof String) {
			String text = ((String) value).trim();
			return text.isEmpty() ? null : fromSource(text);
		}
		if (!(value instanceof JSONObject)) {
			return null;
		}
		JSONObject json = (JSONObject) value;
		String source = firstString(json, "path", "url", "source", "file", "data");
		if (source == null) {
			return null;
		}
		ChatMedia.Kind kind = null;
		String type = json.optString("type", "").toLowerCase();
		switch (type) {
		case "image":
			kind = ChatMedia.Kind.IMAGE;
			break;
		case "video":
			kind = ChatMedia.Kind.VIDEO;
			break;
		case "audio":
			kind = ChatMedia.Kind.AUDIO;
			break;
		case "folder":
			kind = ChatMedia.Kind.FOLDER;
			break;
		case "file":
			kind = ChatMedia.kindOf(source);
			break;
		default:
			break;
		}
		return new ChatAttachment(source, json.optString("name", null), kind, json.optString("mime", null),
				json.optLong("size", -1), json.optString("ref", null));
	}

	private static String firstString(JSONObject json, String... keys) {
		for (String key : keys) {
			String value = json.optString(key, "").trim();
			if (!value.isEmpty()) {
				return value;
			}
		}
		return null;
	}

	public JSONObject toJson() {
		JSONObject json = new JSONObject();
		json.put("type", kind.name().toLowerCase());
		if (ChatMedia.isUrl(source) || ChatMedia.isDataUrl(source)) {
			json.put("url", source);
		} else {
			json.put("path", source);
		}
		json.put("name", name);
		if (ref != null) {
			json.put("ref", ref);
		}
		json.put("mime", mime);
		if (size >= 0) {
			json.put("size", size);
		}
		return json;
	}

	/** Copy of this attachment carrying a reference tag. */
	public ChatAttachment withRef(String tag) {
		return new ChatAttachment(source, name, kind, mime, size, tag);
	}

	/** Tag prefix for a kind: image, video, audio or file. */
	public String refPrefix() {
		switch (kind) {
		case IMAGE:
			return "image";
		case VIDEO:
			return "video";
		case AUDIO:
			return "audio";
		case FOLDER:
			return "folder";
		default:
			return "file";
		}
	}

	public boolean isImage() {
		return kind == ChatMedia.Kind.IMAGE;
	}

	public boolean isVideo() {
		return kind == ChatMedia.Kind.VIDEO;
	}

	public boolean isAudio() {
		return kind == ChatMedia.Kind.AUDIO;
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof ChatAttachment && ((ChatAttachment) other).source.equals(source);
	}

	@Override
	public int hashCode() {
		return source.hashCode();
	}

	@Override
	public String toString() {
		return name;
	}
}
