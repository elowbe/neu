package com.jinteractive.gui.neo.chat;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Normalised view of one chatlog entry. Understands plain string content, OpenAI and
 * Anthropic style content-part arrays, {@code attachments}, reasoning fields and
 * {@code <think>} blocks, tool calls and tool results.
 */
public final class ChatMessageContent {
	public String role = "assistant";
	public String name;
	public String text = "";
	public String reasoning = "";
	/** True while a {@code <think>} block is still open (reasoning is streaming). */
	public boolean reasoningOpen;
	public final List<ChatAttachment> media = new ArrayList<>();
	public final List<String> toolCalls = new ArrayList<>();
	/** The whole message is a single media path/URL; the text body is hidden. */
	public boolean mediaOnly;
	public String model;

	private static final Pattern LOCAL_MEDIA_PATH = Pattern.compile(
			"(?<![\\w(\\[<\"'`])((?:file://)?(?:/|~/|[A-Za-z]:\\\\)[^\\s\"'`<>|*?]+?\\.(?i:png|jpe?g|gif|webp|bmp|mp4|mov|webm|mkv|m4v|avi|mp3|wav|m4a|flac|ogg))(?=$|[\\s.,;:!?)\\]\"'`])");
	private static final Pattern REMOTE_MEDIA_URL = Pattern.compile(
			"(?<![\\w(\\[<\"'`=])(https?://[^\\s\"'`<>)\\]]+?\\.(?i:png|jpe?g|gif|webp|mp4|mov|webm))(?=$|[\\s.,;:!?)\\]\"'`?#])");

	private ChatMessageContent() {
	}

	public static ChatMessageContent parse(JSONObject message) {
		ChatMessageContent content = new ChatMessageContent();
		if (message == null) {
			return content;
		}
		content.role = message.optString("role", "assistant").toLowerCase(Locale.ROOT);
		if (content.role.isBlank()) {
			content.role = "assistant";
		}
		content.name = message.optString("name", null);
		content.model = message.optString("model", null);

		StringBuilder text = new StringBuilder();
		Object raw = message.opt("content");
		if (raw instanceof String) {
			text.append((String) raw);
		} else if (raw instanceof JSONArray) {
			content.parseParts((JSONArray) raw, text);
		} else if (raw instanceof JSONObject) {
			content.parsePart((JSONObject) raw, text);
		} else if (raw != null && raw != JSONObject.NULL) {
			text.append(raw.toString());
		}

		String reasoning = firstString(message, "reasoning", "reasoning_content", "thinking");
		if (reasoning != null) {
			content.reasoning = reasoning;
		}
		content.text = content.extractThinking(text.toString());

		Object attachments = message.opt("attachments");
		if (attachments instanceof JSONArray) {
			JSONArray array = (JSONArray) attachments;
			for (int i = 0; i < array.length(); i++) {
				content.addMedia(ChatAttachment.fromJson(array.opt(i)));
			}
		}
		for (String key : new String[] { "images", "image", "video", "videos", "files" }) {
			Object value = message.opt(key);
			if (value instanceof JSONArray) {
				JSONArray array = (JSONArray) value;
				for (int i = 0; i < array.length(); i++) {
					content.addMedia(ChatAttachment.fromJson(array.opt(i)));
				}
			} else if (value instanceof String || value instanceof JSONObject) {
				content.addMedia(ChatAttachment.fromJson(value));
			}
		}

		JSONArray toolCalls = message.optJSONArray("tool_calls");
		if (toolCalls != null) {
			for (int i = 0; i < toolCalls.length(); i++) {
				JSONObject call = toolCalls.optJSONObject(i);
				if (call == null) {
					continue;
				}
				JSONObject function = call.optJSONObject("function");
				String callName = function != null ? function.optString("name", "tool") : call.optString("name", "tool");
				Object args = function != null ? function.opt("arguments") : call.opt("arguments");
				content.toolCalls.add(describeCall(callName, args));
			}
		}
		JSONObject functionCall = message.optJSONObject("function_call");
		if (functionCall != null) {
			content.toolCalls.add(describeCall(functionCall.optString("name", "function"), functionCall.opt("arguments")));
		}

		String trimmed = content.text.trim();
		if (!trimmed.isEmpty() && trimmed.indexOf('\n') < 0 && trimmed.indexOf(' ') < 0 || isSingleExistingPath(trimmed)) {
			ChatMedia.Kind kind = ChatMedia.kindOf(trimmed);
			if (kind != ChatMedia.Kind.FILE && kind != ChatMedia.Kind.FOLDER && (ChatMedia.isUrl(trimmed)
					|| ChatMedia.isDataUrl(trimmed) || existsLocally(trimmed))) {
				content.addMedia(ChatAttachment.fromSource(trimmed));
				content.mediaOnly = true;
			}
		}
		if (!content.mediaOnly) {
			content.detectInlineMedia();
		}
		return content;
	}

	private static boolean isSingleExistingPath(String text) {
		return text.indexOf('\n') < 0 && (text.startsWith("/") || text.matches("^[A-Za-z]:\\\\.*")) && existsLocally(text);
	}

	private static boolean existsLocally(String source) {
		File file = ChatMedia.toLocalFile(source);
		return file != null && file.isFile();
	}

	private static String describeCall(String name, Object args) {
		String argsText = args == null || args == JSONObject.NULL ? "" : args.toString();
		if (argsText.length() > 160) {
			argsText = argsText.substring(0, 157) + "...";
		}
		return argsText.isEmpty() ? name : name + " " + argsText;
	}

	private void parseParts(JSONArray parts, StringBuilder text) {
		for (int i = 0; i < parts.length(); i++) {
			Object part = parts.opt(i);
			if (part instanceof JSONObject) {
				parsePart((JSONObject) part, text);
			} else if (part instanceof String) {
				appendText(text, (String) part);
			}
		}
	}

	private void parsePart(JSONObject part, StringBuilder text) {
		String type = part.optString("type", "text").toLowerCase(Locale.ROOT);
		switch (type) {
		case "text":
		case "input_text":
		case "output_text":
			appendText(text, part.optString("text", ""));
			return;
		case "thinking":
		case "reasoning":
			String thought = part.optString("thinking", part.optString("text", ""));
			reasoning = reasoning.isEmpty() ? thought : reasoning + "\n\n" + thought;
			return;
		case "image_url":
		case "input_image": {
			Object url = part.opt("image_url");
			String source = url instanceof JSONObject ? ((JSONObject) url).optString("url", null)
					: url instanceof String ? (String) url : part.optString("url", null);
			if (source != null) {
				addMedia(new ChatAttachment(source, null, ChatMedia.Kind.IMAGE, null, -1));
			}
			return;
		}
		case "image":
		case "video":
		case "audio":
		case "document":
		case "file":
		case "input_audio":
		case "video_url": {
			JSONObject sourceObject = part.optJSONObject("source");
			String source = null;
			if (sourceObject != null) {
				String data = sourceObject.optString("data", null);
				String mediaType = sourceObject.optString("media_type", null);
				if (data != null && mediaType != null) {
					source = "data:" + mediaType + ";base64," + data;
				} else {
					source = sourceObject.optString("url", sourceObject.optString("path", null));
				}
			}
			JSONObject audio = part.optJSONObject("input_audio");
			if (source == null && audio != null) {
				source = "data:audio/" + audio.optString("format", "wav") + ";base64," + audio.optString("data", "");
			}
			Object videoUrl = part.opt("video_url");
			if (source == null && videoUrl != null) {
				source = videoUrl instanceof JSONObject ? ((JSONObject) videoUrl).optString("url", null) : videoUrl.toString();
			}
			JSONObject file = part.optJSONObject("file");
			if (source == null && file != null) {
				source = file.optString("file_data", file.optString("path", null));
			}
			if (source == null) {
				source = firstString(part, "url", "path", "image", "data");
			}
			if (source != null) {
				ChatMedia.Kind kind = type.equals("image") ? ChatMedia.Kind.IMAGE
						: type.startsWith("video") ? ChatMedia.Kind.VIDEO
								: type.contains("audio") ? ChatMedia.Kind.AUDIO : null;
				String fileName = file != null ? file.optString("filename", null) : part.optString("name", null);
				addMedia(new ChatAttachment(source, fileName, kind, null, -1));
			}
			return;
		}
		case "tool_use":
			toolCalls.add(describeCall(part.optString("name", "tool"), part.opt("input")));
			return;
		case "tool_result": {
			Object result = part.opt("content");
			if (result instanceof JSONArray) {
				parseParts((JSONArray) result, text);
			} else if (result != null) {
				appendText(text, result.toString());
			}
			return;
		}
		default:
			if (part.has("text")) {
				appendText(text, part.optString("text", ""));
			}
		}
	}

	private static void appendText(StringBuilder text, String value) {
		if (value == null || value.isEmpty()) {
			return;
		}
		if (text.length() > 0 && text.charAt(text.length() - 1) != '\n') {
			text.append("\n\n");
		}
		text.append(value);
	}

	/** Removes {@code <think>} blocks (including a still-open one) into {@link #reasoning}. */
	private String extractThinking(String value) {
		if (value.indexOf("<think") < 0 && value.indexOf("<thinking") < 0) {
			return value;
		}
		StringBuilder visible = new StringBuilder();
		StringBuilder thoughts = new StringBuilder(reasoning);
		int i = 0;
		while (i < value.length()) {
			int open = indexOfTag(value, i, true);
			if (open < 0) {
				visible.append(value, i, value.length());
				break;
			}
			visible.append(value, i, open);
			int openEnd = value.indexOf('>', open);
			if (openEnd < 0) {
				// A tag still arriving mid-stream ("<thi"): hide it until it completes.
				break;
			}
			String tagName = value.substring(open + 1, openEnd).trim();
			int close = value.indexOf("</" + tagName + ">", openEnd + 1);
			if (thoughts.length() > 0) {
				thoughts.append("\n\n");
			}
			if (close < 0) {
				thoughts.append(value.substring(openEnd + 1).trim());
				reasoningOpen = true;
				break;
			}
			thoughts.append(value, openEnd + 1, close);
			i = close + tagName.length() + 3;
		}
		reasoning = thoughts.toString().trim();
		return visible.toString().replaceFirst("^\\s+", "");
	}

	private static int indexOfTag(String value, int from, boolean opening) {
		int think = value.indexOf("<think>", from);
		int thinking = value.indexOf("<thinking>", from);
		int partial = -1;
		if (think < 0 && thinking < 0) {
			int lt = value.lastIndexOf('<');
			if (lt >= from && "<thinking>".startsWith(value.substring(lt)) && value.length() - lt >= 2) {
				partial = lt;
			}
			return partial;
		}
		if (think < 0) {
			return thinking;
		}
		if (thinking < 0) {
			return think;
		}
		return Math.min(think, thinking);
	}

	private void detectInlineMedia() {
		if (text.isEmpty() || text.length() > 200_000) {
			return;
		}
		String scanned = stripCode(text);
		Set<String> seen = new LinkedHashSet<>();
		Matcher local = LOCAL_MEDIA_PATH.matcher(scanned);
		while (local.find() && seen.size() < 12) {
			String candidate = local.group(1);
			if (existsLocally(candidate) && seen.add(candidate)) {
				addMedia(ChatAttachment.fromSource(candidate));
			}
		}
		Matcher remote = REMOTE_MEDIA_URL.matcher(scanned);
		while (remote.find() && seen.size() < 12) {
			String candidate = remote.group(1);
			if (seen.add(candidate)) {
				addMedia(ChatAttachment.fromSource(candidate));
			}
		}
	}

	/** Blanks out fenced code and code spans so paths inside code are not previewed. */
	private static String stripCode(String value) {
		StringBuilder out = new StringBuilder(value.length());
		boolean fenced = false;
		for (String line : value.split("\n", -1)) {
			String trimmed = line.trim();
			if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
				fenced = !fenced;
				out.append('\n');
				continue;
			}
			out.append(fenced ? "" : line.replaceAll("`[^`]*`", " ")).append('\n');
		}
		return out.toString();
	}

	private void addMedia(ChatAttachment attachment) {
		if (attachment != null && !media.contains(attachment)) {
			media.add(attachment);
		}
	}

	private static String firstString(JSONObject json, String... keys) {
		for (String key : keys) {
			Object value = json.opt(key);
			if (value instanceof String && !((String) value).isEmpty()) {
				return (String) value;
			}
		}
		return null;
	}

	/** Plain text used for titles, copy and echo matching. */
	public String summaryText() {
		return text.trim();
	}

	/** Extracts the user-visible text of a raw chatlog message. */
	public static String textOf(JSONObject message) {
		return parse(message).text.trim();
	}
}
