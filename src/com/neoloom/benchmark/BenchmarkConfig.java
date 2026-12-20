package com.neoloom.benchmark;

import org.json.JSONObject;

/** Immutable settings for one comparable benchmark run. */
public record BenchmarkConfig(int promptCount, int timeoutSeconds, String model, String reasoningEffort,
		boolean shuffle, long seed, boolean stopOnFailure, boolean saveResponses) {
	public BenchmarkConfig {
		if (promptCount < 1) throw new IllegalArgumentException("Prompt count must be at least 1");
		if (timeoutSeconds < 1) throw new IllegalArgumentException("Timeout must be at least 1 second");
		if (model == null || model.isBlank()) throw new IllegalArgumentException("A model is required");
		reasoningEffort = reasoningEffort == null ? "medium" : reasoningEffort;
	}

	public JSONObject toJSON() {
		return new JSONObject().put("prompt_count", promptCount).put("timeout_seconds", timeoutSeconds)
				.put("model", model).put("reasoning_effort", reasoningEffort).put("shuffle", shuffle)
				.put("seed", seed).put("stop_on_failure", stopOnFailure).put("save_responses", saveResponses);
	}

	public static BenchmarkConfig fromJSON(JSONObject value) {
		if (value == null) throw new IllegalArgumentException("Benchmark settings are required");
		return new BenchmarkConfig(value.optInt("prompt_count", 10), value.optInt("timeout_seconds", 180),
				value.optString("model", "openai:gpt-5.6-sol"), value.optString("reasoning_effort", "medium"),
				value.optBoolean("shuffle", true), value.optLong("seed", 1L),
				value.optBoolean("stop_on_failure", false), value.optBoolean("save_responses", true));
	}
}
