package com.loom.agent;

import java.util.List;
import java.util.Locale;

import com.loom.CliChatUtil;
import com.loom.openrouter.OpenRouterClient;

/** The model backends the agent chat can talk to. */
public enum AgentProviderType {
	/** A local or remote Ollama server, with native tool calling. */
	OLLAMA("Ollama", "ollama"),
	/** The Claude Code CLI, logged in per CLAUDE_CONFIG_DIR profile; tools over MCP. */
	CLAUDE("Claude", "claude"),
	/** The Codex CLI with its ChatGPT/OpenAI login; tools over MCP. */
	OPENAI("OpenAI", "openai"),
	OPENROUTER("OpenRouter", "openrouter");

	public final String label;
	public final String id;

	AgentProviderType(String label, String id) {
		this.label = label;
		this.id = id;
	}

	/** Accepts ids, labels and common aliases; unknown or blank values give {@code fallback}. */
	public static AgentProviderType parse(String value, AgentProviderType fallback) {
		if (value == null || value.isBlank()) {
			return fallback;
		}
		String v = value.trim().toLowerCase(Locale.ROOT);
		if (v.startsWith("openrouter") || v.equals("open router")) return OPENROUTER;
		if (v.contains("claude") || v.contains("anthropic")) {
			return CLAUDE;
		}
		if (v.contains("openai") || v.contains("codex") || v.contains("gpt") || v.contains("chatgpt")) {
			return OPENAI;
		}
		if (v.contains("ollama") || v.contains("local")) {
			return OLLAMA;
		}
		return fallback;
	}

	/** Model used when none is chosen; Ollama picks the first installed model at run time. */
	public String defaultModel() {
		return switch (this) {
		case CLAUDE -> "sonnet";
		case OPENAI -> CliChatUtil.normalizeCodexModel(null);
		case OPENROUTER -> OpenRouterClient.DEFAULT_MODEL;
		case OLLAMA -> "";
		};
	}

	/** Suggested models for the picker. Ollama's list comes from the server instead. */
	public List<String> suggestedModels() {
		return switch (this) {
		case CLAUDE -> List.of("fable", "opus", "sonnet", "haiku");
		case OPENAI -> List.of("gpt-6-astra", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna");
		case OPENROUTER -> List.of(defaultModel(), "openrouter/free");
		case OLLAMA -> List.of();
		};
	}

	/**
	 * Thinking effort levels the backend understands, lowest first. A blank effort
	 * leaves the choice to the backend.
	 */
	public List<String> effortLevels() {
		return switch (this) {
		case OPENROUTER -> List.of("off", "minimal", "low", "medium", "high", "xhigh");
		case OLLAMA -> List.of("off", "low", "medium", "high");
		case CLAUDE -> List.of("low", "medium", "high", "xhigh", "max");
		case OPENAI -> List.of("minimal", "low", "medium", "high", "xhigh");
		};
	}

	/** {@code effort} if this backend supports it, otherwise null (the backend's default). */
	public String normalizeEffort(String effort) {
		if (effort == null || effort.isBlank()) {
			return null;
		}
		String v = effort.trim().toLowerCase(Locale.ROOT);
		if ((this == OLLAMA || this == OPENROUTER) && (v.equals("none") || v.equals("false") || v.equals("disabled"))) {
			v = "off";
		}
		return effortLevels().contains(v) ? v : null;
	}

	public AgentProvider create() {
		return switch (this) {
		case OPENROUTER -> new OpenRouterAgentProvider();
		case OLLAMA -> new OllamaAgentProvider();
		case CLAUDE -> new ClaudeCodeAgentProvider();
		case OPENAI -> new CodexAgentProvider();
		};
	}
}
