package com.neoloom.benchmark;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.mcp.McpAgent;

/**
 * What the agent thought, said and did during one benchmark prompt, in order.
 * Entries are {@code {type: text|thinking|tool_call|tool_result|status, ...}};
 * consecutive text or thinking deltas are merged into one entry.
 * <p>
 * Every event is also forwarded to an optional live listener, so a viewer can
 * show the run as it happens.
 */
public final class BenchmarkTranscript implements McpAgent.Listener {
	private final McpAgent.Listener live;
	private final JSONArray entries = new JSONArray();
	private final StringBuilder text = new StringBuilder();
	private final StringBuilder thinking = new StringBuilder();
	private int toolCalls;
	private int toolErrors;

	/** @param live receives every event as well, may be null */
	public BenchmarkTranscript(McpAgent.Listener live) {
		this.live = live;
	}

	@Override
	public void onText(String delta) {
		if (delta == null || delta.isEmpty()) return;
		synchronized (this) {
			text.append(delta);
			appendDelta("text", delta);
		}
		if (live != null) live.onText(delta);
	}

	@Override
	public void onThinking(String delta) {
		if (delta == null || delta.isEmpty()) return;
		synchronized (this) {
			thinking.append(delta);
			appendDelta("thinking", delta);
		}
		if (live != null) live.onThinking(delta);
	}

	@Override
	public void onToolCall(String tool, String arguments) {
		synchronized (this) {
			toolCalls++;
			entries.put(new JSONObject().put("type", "tool_call").put("tool", tool).put("arguments",
					arguments == null ? "" : arguments));
		}
		if (live != null) live.onToolCall(tool, arguments);
	}

	@Override
	public void onToolResult(String tool, boolean isError, String result) {
		synchronized (this) {
			if (isError) toolErrors++;
			entries.put(new JSONObject().put("type", "tool_result").put("tool", tool).put("error", isError)
					.put("result", result == null ? "" : result));
		}
		if (live != null) live.onToolResult(tool, isError, result);
	}

	@Override
	public void onStatus(String status) {
		if (status == null || status.isBlank()) return;
		synchronized (this) {
			entries.put(new JSONObject().put("type", "status").put("text", status));
		}
		if (live != null) live.onStatus(status);
	}

	/** Nobody answers during a benchmark; the per-prompt timeout bounds a silent model instead. */
	@Override
	public java.util.concurrent.CompletableFuture<Boolean> keepWaiting(String message) {
		return java.util.concurrent.CompletableFuture.completedFuture(Boolean.TRUE);
	}

	private void appendDelta(String type, String delta) {
		int last = entries.length() - 1;
		JSONObject previous = last < 0 ? null : entries.getJSONObject(last);
		if (previous != null && type.equals(previous.optString("type"))) {
			previous.put("text", previous.optString("text") + delta);
		} else {
			entries.put(new JSONObject().put("type", type).put("text", delta));
		}
	}

	/** Visible assistant text plus thinking: what the model generated, for token estimates. */
	public synchronized String generatedText() {
		return text + (thinking.length() == 0 ? "" : "\n" + thinking);
	}

	public synchronized String text() {
		return text.toString();
	}

	public synchronized JSONArray entries() {
		return new JSONArray(entries.toString());
	}

	public synchronized int toolCalls() {
		return toolCalls;
	}

	public synchronized int toolErrors() {
		return toolErrors;
	}
}
