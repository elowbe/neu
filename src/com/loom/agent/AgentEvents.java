package com.loom.agent;

import org.json.JSONObject;

/** What a provider reports while it runs a turn, and how it reaches the graph's tools. */
public interface AgentEvents {

	/** Streamed answer text. */
	void onText(String delta);

	/** Streamed reasoning ("thinking") text. */
	void onReasoning(String delta);

	/**
	 * Runs a tool the model asked for and blocks until the graph answers. May be called
	 * from several threads at once when a model uses tools in parallel.
	 */
	AgentToolResult callTool(String name, JSONObject arguments);

	boolean isCancelled();
}
