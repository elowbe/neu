package com.jinteractive.gui.neo.chat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A message the user sent from the composer. {@link #history} is the session chatlog as
 * it was before this message (the live array, so in-place updates still reach the
 * display); {@link #userMessage} is the message shown optimistically until the graph
 * returns a chatlog that contains it.
 */
public final class ChatSubmission {
	public final String sessionId;
	public final String text;
	public final List<ChatAttachment> attachments;
	public final JSONArray history;
	public final int historyLength;
	public final JSONObject userMessage;
	/** Index of the message being edited or regenerated, or -1 for a new message. */
	public final int replacedIndex;
	public final boolean regenerate;
	public final long createdAt = System.currentTimeMillis();

	private volatile boolean started;
	private volatile boolean completed;

	public ChatSubmission(String sessionId, String text, List<ChatAttachment> attachments, JSONArray history,
			int replacedIndex, boolean regenerate) {
		this.sessionId = sessionId;
		this.text = text == null ? "" : text;
		this.attachments = Collections.unmodifiableList(new ArrayList<>(attachments));
		this.history = history;
		this.historyLength = history.length();
		this.replacedIndex = replacedIndex;
		this.regenerate = regenerate;
		JSONObject message = new JSONObject();
		message.put("role", "user");
		message.put("content", this.text);
		if (!this.attachments.isEmpty()) {
			message.put("attachments", attachmentsJson());
		}
		this.userMessage = message;
	}

	public JSONArray attachmentsJson() {
		JSONArray array = new JSONArray();
		for (ChatAttachment attachment : attachments) {
			array.put(attachment.toJson());
		}
		return array;
	}

	/** Sources of image attachments: paths, URLs or data URLs (accepted by image inputs). */
	public JSONArray imageSources() {
		JSONArray array = new JSONArray();
		for (ChatAttachment attachment : attachments) {
			if (attachment.isImage()) {
				array.put(attachment.source);
			}
		}
		return array;
	}

	public boolean isCompleted() {
		return completed;
	}

	public boolean isStarted() {
		return started;
	}

	public void markStarted() {
		started = true;
	}

	public void markCompleted() {
		completed = true;
	}
}
