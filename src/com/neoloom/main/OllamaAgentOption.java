package com.neoloom.main;

import java.math.BigDecimal;

import org.json.JSONObject;

/** Numeric Ollama options shared by the settings form and Neu's AI agent. */
public enum OllamaAgentOption {
	CONTEXT("num_ctx", "Context length", "More tokens retain history and use more memory.", null, 2048, Integer.MAX_VALUE),
	MAX_TOKENS("num_predict", "Maximum tokens", "Output per step, capped by context length.", null, 1, Integer.MAX_VALUE),
	TEMPERATURE("temperature", "Temperature", "Lower values make tool calls more predictable.", 0.2, 0.0, 2.0),
	REPEAT_PENALTY("repeat_penalty", "Repeat penalty", "Above 1 discourages repeated text.", 1.05, 0.1, 2.0),
	TOP_K("top_k", "Top K", "Keep the K most likely tokens. 0 disables.", 40, 0, Integer.MAX_VALUE),
	TOP_P("top_p", "Top P", "Probability mass to keep. 1 allows all.", 0.9, 0.0, 1.0);

	public static final String SETTINGS_KEY = "ollama_agent_options";

	public final String key;
	public final String label;
	public final String help;
	public final Number defaultValue;
	private final Number min;
	private final Number max;

	OllamaAgentOption(String key, String label, String help, Number defaultValue, Number min, Number max) {
		this.key = key;
		this.label = label;
		this.help = help;
		this.defaultValue = defaultValue;
		this.min = min;
		this.max = max;
	}

	/** A blank field uses its default. Token limits are resolved against the model at run time. */
	public Number parse(String text) {
		if (text.isBlank()) return defaultValue;
		try {
			Number value;
			if (min instanceof Integer) value = Integer.valueOf(text.trim());
			else value = new BigDecimal(text.trim()).doubleValue();
			if (value.doubleValue() >= min.doubleValue() && value.doubleValue() <= max.doubleValue())
				return value;
		} catch (NumberFormatException ignored) {
			// Report the same range for malformed and out-of-range values.
		}
		return null;
	}

	public String error(String text) {
		if (text.isBlank() || parse(text) != null) return null;
		return label + " must be " + (min instanceof Integer ? "a whole number" : "a number")
				+ " from " + min + " to " + max + ".";
	}

	/** Ignore unknown keys and fall back per option if settings were edited by hand. */
	public static JSONObject load() {
		JSONObject saved = Neu.readSettings().optJSONObject(SETTINGS_KEY);
		JSONObject options = new JSONObject();
		for (OllamaAgentOption option : values()) {
			Number value = option.parse(saved == null ? "" : saved.optString(option.key));
			options.put(option.key, value == null ? option.defaultValue : value);
		}
		return options;
	}
}
