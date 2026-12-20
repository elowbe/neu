package com.neoloom.benchmark;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.main.NeuFiles;

/** Durable local benchmark history, settings, queue, and model visibility preferences. */
public final class BenchmarkResultsStore {
	private static final int MAX_RUNS = 500;

	private BenchmarkResultsStore() { }

	public static synchronized JSONObject load() {
		File file = file();
		try {
			if (file.isFile()) return new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8));
		} catch (Exception error) {
			error.printStackTrace();
		}
		return empty();
	}

	public static synchronized void append(JSONObject run) {
		JSONObject root = load();
		JSONArray runs = root.optJSONArray("runs");
		if (runs == null) {
			runs = new JSONArray();
			root.put("runs", runs);
		}
		runs.put(run);
		while (runs.length() > MAX_RUNS) runs.remove(0);
		write(root);
	}

	public static synchronized void setSeriesVisible(String series, boolean visible) {
		JSONObject root = load();
		JSONArray hidden = root.optJSONArray("hidden_series");
		if (hidden == null) hidden = new JSONArray();
		List<String> values = new ArrayList<>();
		for (int i = 0; i < hidden.length(); i++) {
			String value = hidden.optString(i);
			if (!value.equals(series) && !value.isBlank()) values.add(value);
		}
		if (!visible) values.add(series);
		root.put("hidden_series", new JSONArray(values));
		write(root);
	}

	/** Saves the configuration editor and durable, not-yet-consumed queue together. */
	public static synchronized void saveWorkspace(BenchmarkConfig editor, List<BenchmarkConfig> queue) {
		JSONObject root = load();
		root.put("version", 3);
		if (editor != null) root.put("last_settings", editor.toJSON());
		JSONArray queued = new JSONArray();
		if (queue != null) for (BenchmarkConfig config : queue) if (config != null) queued.put(config.toJSON());
		root.put("config_queue", queued);
		write(root);
	}

	public static BenchmarkConfig lastConfig(JSONObject store, BenchmarkConfig fallback) {
		JSONObject value = store == null ? null : store.optJSONObject("last_settings");
		if (value == null) return fallback;
		try {
			return BenchmarkConfig.fromJSON(value);
		} catch (RuntimeException invalid) {
			return fallback;
		}
	}

	public static List<BenchmarkConfig> queuedConfigs(JSONObject store) {
		List<BenchmarkConfig> configs = new ArrayList<>();
		JSONArray queued = store == null ? null : store.optJSONArray("config_queue");
		if (queued == null) return configs;
		for (int i = 0; i < queued.length(); i++) {
			try {
				JSONObject value = queued.optJSONObject(i);
				if (value != null) configs.add(BenchmarkConfig.fromJSON(value));
			} catch (RuntimeException invalid) {
				// Preserve the rest of a queue when one old/corrupt entry is invalid.
			}
		}
		return configs;
	}

	public static boolean isSeriesVisible(JSONObject store, String series) {
		JSONArray hidden = store.optJSONArray("hidden_series");
		if (hidden == null) return true;
		for (int i = 0; i < hidden.length(); i++) if (series.equals(hidden.optString(i))) return false;
		return true;
	}

	/** Returns the most recent strict pass rate for each model/reasoning pair. */
	public static Map<String, Double> latestPassRates(JSONObject store) {
		Map<String, Double> passRates = new LinkedHashMap<>();
		JSONArray runs = store.optJSONArray("runs");
		if (runs == null) return passRates;
		for (int i = 0; i < runs.length(); i++) {
			JSONObject run = runs.optJSONObject(i);
			if (run == null || run.optInt("prompt_count") <= 0) continue;
			passRates.put(seriesLabel(run), strictPassRate(run));
		}
		return passRates;
	}

	public static int strictPassCount(JSONObject run) {
		JSONArray results = run == null ? null : run.optJSONArray("results");
		if (results == null) return run == null ? 0 : run.optInt("pass_count");
		int passes = 0;
		for (int i = 0; i < results.length(); i++) {
			if (BenchmarkScorer.isStrictPass(results.optJSONObject(i))) passes++;
		}
		return passes;
	}

	public static int strictPromptCount(JSONObject run) {
		JSONArray results = run == null ? null : run.optJSONArray("results");
		return results == null ? (run == null ? 0 : run.optInt("prompt_count")) : results.length();
	}

	public static double strictPassRate(JSONObject run) {
		int total = strictPromptCount(run);
		if (total > 0) return Math.round(strictPassCount(run) * 100000d / total) / 1000d;
		return run == null ? 0 : run.optDouble("pass_rate");
	}

	public static boolean strictRunPassed(JSONObject run) {
		if (run == null) return false;
		if (run.has("passed")) return run.optBoolean("passed");
		int attempted = strictPromptCount(run);
		int requested = run.optInt("requested_prompt_count", attempted);
		return attempted > 0 && attempted == requested && strictPassCount(run) == attempted;
	}

	public static String seriesLabel(JSONObject run) {
		String model = run.optString("model", "Unknown");
		String effort = run.optString("reasoning_effort");
		if (effort.isBlank()) {
			JSONObject settings = run.optJSONObject("settings");
			if (settings != null) effort = settings.optString("effective_reasoning_effort",
					settings.optString("reasoning_effort", "unspecified"));
		}
		if (effort.isBlank()) effort = "unspecified";
		// Script-only runs from before the MCP agent are not comparable with agent runs.
		return model + " · " + effort + (isAgentRun(run) ? "" : " · script");
	}

	/** True for runs made through the MCP agent rather than the old script-only generator. */
	public static boolean isAgentRun(JSONObject run) {
		return run != null && BenchmarkRunner.VERIFICATION_MODE.equals(run.optString("verification_mode"));
	}

	public static File file() {
		return NeuFiles.file("benchmark-results.json");
	}

	private static JSONObject empty() {
		return new JSONObject().put("version", 3).put("runs", new JSONArray()).put("hidden_models", new JSONArray())
				.put("hidden_series", new JSONArray()).put("config_queue", new JSONArray());
	}

	private static void write(JSONObject root) {
		try {
			File target = file();
			File parent = target.getAbsoluteFile().getParentFile();
			Files.createDirectories(parent.toPath());
			File temporary = new File(parent, target.getName() + ".tmp");
			Files.writeString(temporary.toPath(), root.toString(2), StandardCharsets.UTF_8);
			try {
				Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.ATOMIC_MOVE);
			} catch (Exception unsupported) {
				Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (Exception error) {
			throw new IllegalStateException("Could not save benchmark results: " + error.getMessage(), error);
		}
	}
}
