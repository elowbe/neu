package com.loom.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.neo.chat.ChatAttachment;
import com.jinteractive.gui.neo.chat.ChatMessageContent;

/**
 * Turns the chat display's messages into what providers consume. Messages the agent
 * chat added for the user only (errors, notices) carry {@code "agentLocal": true}
 * and are never sent to a model.
 */
public final class AgentTranscript {

	public static final String LOCAL_FLAG = "agentLocal";

	private AgentTranscript() {
	}

	/** Messages a model should see, in order. */
	public static List<JSONObject> modelMessages(JSONArray log) {
		List<JSONObject> messages = new ArrayList<>();
		for (int i = 0; log != null && i < log.length(); i++) {
			JSONObject message = log.optJSONObject(i);
			if (message != null && !message.optBoolean(LOCAL_FLAG, false)) {
				messages.add(message);
			}
		}
		return messages;
	}

	public static String role(JSONObject message) {
		return message.optString("role", "assistant").toLowerCase(Locale.ROOT);
	}

	/** Attachments on a message, numbered like the composer's references. */
	public static List<ChatAttachment> attachments(JSONObject message) {
		List<ChatAttachment> list = new ArrayList<>();
		JSONArray array = message.optJSONArray("attachments");
		for (int i = 0; array != null && i < array.length(); i++) {
			ChatAttachment attachment = ChatAttachment.fromJson(array.opt(i));
			if (attachment != null) {
				list.add(attachment);
			}
		}
		return list;
	}

	/** Image attachments the model can be shown directly. */
	public static List<String> imageSources(JSONObject message) {
		List<String> sources = new ArrayList<>();
		for (ChatAttachment attachment : attachments(message)) {
			if (attachment.isImage()) {
				sources.add(attachment.source);
			}
		}
		return sources;
	}

	/**
	 * A user message's text with a legend for its attachments, so references such as
	 * {@code <image1>} stay meaningful and tools can be given the files' paths.
	 */
	public static String userText(JSONObject message) {
		String text = ChatMessageContent.textOf(message);
		List<ChatAttachment> attachments = attachments(message);
		if (attachments.isEmpty()) {
			return text;
		}
		StringBuilder out = new StringBuilder(text);
		out.append(text.isEmpty() ? "" : "\n\n").append("Attached files:");
		int index = 0;
		for (ChatAttachment attachment : attachments) {
			index++;
			String ref = attachment.ref != null ? attachment.ref : attachment.refPrefix() + index;
			out.append("\n<").append(ref).append("> ").append(attachment.kind.name().toLowerCase(Locale.ROOT))
					.append(": ").append(attachment.source.startsWith("data:") ? attachment.name : attachment.source);
		}
		return out.toString();
	}

	/** Tool calls on an assistant message as (id, name, arguments). */
	public static List<JSONObject> toolCalls(JSONObject message) {
		List<JSONObject> calls = new ArrayList<>();
		JSONArray array = message.optJSONArray("tool_calls");
		for (int i = 0; array != null && i < array.length(); i++) {
			JSONObject call = array.optJSONObject(i);
			if (call == null) {
				continue;
			}
			JSONObject function = call.optJSONObject("function");
			String name = function != null ? function.optString("name") : call.optString("name");
			Object rawArgs = function != null ? function.opt("arguments") : call.opt("arguments");
			JSONObject args;
			if (rawArgs instanceof JSONObject object) {
				args = object;
			} else {
				try {
					args = rawArgs == null ? new JSONObject() : new JSONObject(rawArgs.toString());
				} catch (RuntimeException e) {
					args = new JSONObject();
				}
			}
			calls.add(new JSONObject().put("id", call.optString("id", "call_" + i)).put("name", name)
					.put("arguments", args));
		}
		return calls;
	}

	/** Text the model wrote in an assistant message (reasoning excluded). */
	public static String assistantText(JSONObject message) {
		return ChatMessageContent.textOf(message);
	}

	/** What the model read for a tool result. */
	public static String toolText(JSONObject message) {
		String forModel = message.optString("modelContent", null);
		return forModel != null ? forModel : ChatMessageContent.textOf(message);
	}

	/**
	 * Renders a conversation as plain text for CLIs that take a single prompt. The
	 * new message is not included.
	 */
	public static String render(JSONArray history) {
		List<JSONObject> messages = modelMessages(history);
		if (messages.isEmpty()) {
			return "";
		}
		StringBuilder out = new StringBuilder("=== Conversation so far ===\n");
		for (JSONObject message : messages) {
			String role = role(message);
			switch (role) {
			case "user" -> out.append("[user]\n").append(userText(message)).append("\n\n");
			case "tool", "function" -> out.append("[tool result: ").append(message.optString("name", "tool"))
					.append("]\n").append(toolText(message)).append("\n\n");
			case "system", "developer" -> out.append("[system]\n").append(ChatMessageContent.textOf(message))
					.append("\n\n");
			default -> {
				String text = assistantText(message);
				List<JSONObject> calls = toolCalls(message);
				if (text.isBlank() && calls.isEmpty()) {
					continue;
				}
				out.append("[assistant]\n");
				if (!text.isBlank()) {
					out.append(text).append('\n');
				}
				for (JSONObject call : calls) {
					out.append("(called tool ").append(call.optString("name")).append(' ')
							.append(call.optJSONObject("arguments")).append(")\n");
				}
				out.append('\n');
			}
			}
		}
		out.append("=== End of conversation ===\n\n");
		return out.toString();
	}
}
