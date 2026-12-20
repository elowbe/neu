package com.jinteractive.gui.neo.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One conversation tab: identity, title and chatlog, plus the unsent draft. Runtime UI
 * state (scroll, pending responses) is owned by the display.
 */
public final class ChatSession {
	public static final String DEFAULT_TITLE = "New chat";

	public final String id;
	private String title = DEFAULT_TITLE;
	private boolean titleLocked;
	private final long createdAt;
	private long updatedAt;
	private volatile JSONArray chatlog = new JSONArray();
	/** Free-form per-session data owned by the host (saved with the history). */
	private JSONObject metadata = new JSONObject();

	private String draftText = "";

	public ChatSession() {
		this(UUID.randomUUID().toString(), System.currentTimeMillis());
	}

	private ChatSession(String id, long createdAt) {
		this.id = id;
		this.createdAt = createdAt;
		this.updatedAt = createdAt;
	}

	public String getTitle() {
		return title;
	}

	public boolean isTitleLocked() {
		return titleLocked;
	}

	public void setTitle(String title, boolean locked) {
		String cleaned = title == null ? "" : title.replaceAll("\\s+", " ").trim();
		this.title = cleaned.isEmpty() ? DEFAULT_TITLE : cleaned;
		this.titleLocked = locked && !cleaned.isEmpty();
	}

	public long getCreatedAt() {
		return createdAt;
	}

	public long getUpdatedAt() {
		return updatedAt;
	}

	public void touch() {
		updatedAt = System.currentTimeMillis();
	}

	public JSONArray getChatlog() {
		return chatlog;
	}

	public void setChatlog(JSONArray chatlog) {
		this.chatlog = chatlog != null ? chatlog : new JSONArray();
	}

	/** The live metadata object; hosts may read and modify it in place. */
	public JSONObject getMetadata() {
		return metadata;
	}

	public String getDraftText() {
		return draftText;
	}

	public void setDraftText(String draftText) {
		this.draftText = draftText == null ? "" : draftText;
	}

	public int messageCount() {
		try {
			return chatlog.length();
		} catch (Exception e) {
			return 0;
		}
	}

	/** Derives a title from the first user message unless the user renamed the tab. */
	public boolean autoTitle() {
		return autoTitle(null);
	}

	/** As {@link #autoTitle()}, falling back to a not-yet-committed message text. */
	public boolean autoTitle(String pendingText) {
		if (titleLocked) {
			return false;
		}
		JSONArray log = chatlog;
		String candidate = null;
		for (int i = 0; i < log.length() && candidate == null; i++) {
			JSONObject message = log.optJSONObject(i);
			if (message != null && "user".equalsIgnoreCase(message.optString("role"))) {
				String text = ChatMessageContent.textOf(message);
				if (!text.isEmpty()) {
					candidate = text;
				}
			}
		}
		if (candidate == null && pendingText != null && !pendingText.isBlank()) {
			candidate = pendingText;
		}
		String next = candidate == null ? DEFAULT_TITLE : makeTitle(candidate);
		if (!next.equals(title)) {
			title = next;
			return true;
		}
		return false;
	}

	public static String makeTitle(String text) {
		String firstLine = text.strip();
		int newline = firstLine.indexOf('\n');
		if (newline >= 0) {
			firstLine = firstLine.substring(0, newline);
		}
		firstLine = ChatComposer.stripTokens(firstLine)
				.replaceAll("(?<=^|\\s)(?:file://)?(?:~|[A-Za-z]:)?(?:[/\\\\][^/\\\\\\s]+)*[/\\\\]([^/\\\\\\s]+)", "$1");
		firstLine = firstLine.replaceAll("<((?:image|video|audio|file|folder)\\d+)>", "$1");
		firstLine = firstLine.replaceAll("[#*_`>\\[\\]]", "").replaceAll("\\s+", " ").trim();
		if (firstLine.isEmpty()) {
			return DEFAULT_TITLE;
		}
		return firstLine.length() > 42 ? firstLine.substring(0, 41).trim() + "…" : firstLine;
	}

	public JSONObject toJson(boolean includeChatlog) {
		JSONObject json = new JSONObject();
		json.put("id", id);
		json.put("title", title);
		json.put("titleLocked", titleLocked);
		json.put("createdAt", createdAt);
		json.put("updatedAt", updatedAt);
		json.put("messageCount", messageCount());
		if (!metadata.isEmpty()) {
			json.put("metadata", metadata);
		}
		if (includeChatlog) {
			json.put("chatlog", chatlog);
			if (!draftText.isEmpty()) {
				json.put("draft", draftText);
			}
		}
		return json;
	}

	public static ChatSession fromJson(JSONObject json) {
		String id = json.optString("id", "");
		ChatSession session = new ChatSession(id.isEmpty() ? UUID.randomUUID().toString() : id,
				json.optLong("createdAt", System.currentTimeMillis()));
		session.updatedAt = json.optLong("updatedAt", session.createdAt);
		session.setTitle(json.optString("title", DEFAULT_TITLE), json.optBoolean("titleLocked", false));
		Object log = json.opt("chatlog");
		if (log instanceof JSONArray) {
			session.chatlog = (JSONArray) log;
		} else if (log instanceof String) {
			try {
				session.chatlog = new JSONArray((String) log);
			} catch (Exception ignored) {
			}
		}
		session.draftText = json.optString("draft", "");
		JSONObject metadata = json.optJSONObject("metadata");
		if (metadata != null) {
			session.metadata = metadata;
		}
		if (!session.titleLocked) {
			session.autoTitle();
		}
		return session;
	}

	public ChatSession duplicate() {
		ChatSession copy = new ChatSession();
		copy.chatlog = new JSONArray(chatlog.toString());
		copy.metadata = new JSONObject(metadata.toString());
		copy.setTitle(title + " (copy)", true);
		return copy;
	}
}
