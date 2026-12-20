package com.neoloom.benchmark;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Loads and validates Neu's bundled, self-contained agent benchmarks: either the
 * v2 document ({@code {"format": "neu-agent-benchmark", "version": 2,
 * "benchmarks": [...]}}, each entry with a {@code task}) or the original array
 * of script-only prompts, whose task is recovered from the prompt text.
 */
public final class BenchmarkSuite {
	private static volatile BenchmarkSuite bundled;

	private final List<JSONObject> benchmarks;

	private BenchmarkSuite(List<JSONObject> benchmarks) {
		this.benchmarks = List.copyOf(benchmarks);
	}

	public static BenchmarkSuite bundled() {
		BenchmarkSuite result = bundled;
		if (result != null) return result;
		synchronized (BenchmarkSuite.class) {
			if (bundled == null) bundled = loadBundled();
			return bundled;
		}
	}

	private static BenchmarkSuite loadBundled() {
		try {
			String text;
			// Prefer the working copy so edits show up when running from the IDE,
			// which does not copy this root-level file onto the classpath.
			File developmentFile = new File(System.getProperty("user.dir"), "benchmarks.json");
			if (developmentFile.isFile()) {
				text = Files.readString(developmentFile.toPath(), StandardCharsets.UTF_8);
			} else {
				try (InputStream stream = BenchmarkSuite.class.getClassLoader().getResourceAsStream("benchmarks.json")) {
					if (stream == null) throw new IllegalStateException("Bundled benchmarks.json is missing");
					text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
				}
			}
			String trimmed = text.stripLeading();
			JSONArray array = trimmed.startsWith("[") ? new JSONArray(trimmed)
					: new JSONObject(trimmed).getJSONArray("benchmarks");
			List<JSONObject> entries = new ArrayList<>(array.length());
			for (int i = 0; i < array.length(); i++) {
				JSONObject entry = array.getJSONObject(i);
				upgrade(entry);
				validate(entry, i);
				entries.add(entry);
			}
			if (entries.isEmpty()) throw new IllegalStateException("Benchmark suite is empty");
			return new BenchmarkSuite(entries);
		} catch (Exception error) {
			throw new IllegalStateException("Could not load benchmarks.json: " + error.getMessage(), error);
		}
	}

	private static void validate(JSONObject entry, int index) {
		for (String key : new String[] { "id", "name", "description", "task", "initial_graph", "interface",
				"verification", "scoring" }) {
			if (!entry.has(key)) throw new IllegalArgumentException("Entry " + index + " is missing " + key);
		}
		JSONObject verification = entry.getJSONObject("verification");
		if (verification.getJSONArray("cases").isEmpty()) {
			throw new IllegalArgumentException("Entry " + index + " has no verification cases");
		}
	}

	/** Gives an entry from the original script-only suite the v2 {@code task} field. */
	static void upgrade(JSONObject entry) {
		if (entry.has("task") || !entry.has("benchmark")) return;
		String text = entry.getString("benchmark");
		int start = text.indexOf(" Task: ");
		int end = text.indexOf(" Verification cases");
		entry.put("task", start >= 0 && end > start ? text.substring(start + 7, end).trim() : text);
	}

	public int size() {
		return benchmarks.size();
	}

	public List<JSONObject> all() {
		return Collections.unmodifiableList(benchmarks);
	}

	public JSONObject findById(String id) {
		if (id == null) return null;
		for (JSONObject benchmark : benchmarks) {
			if (id.equals(benchmark.optString("id"))) return benchmark;
		}
		return null;
	}

	public List<JSONObject> select(int count, boolean shuffle, long seed) {
		List<JSONObject> selected = new ArrayList<>(benchmarks);
		if (shuffle) Collections.shuffle(selected, new java.util.Random(seed));
		return new ArrayList<>(selected.subList(0, Math.max(1, Math.min(count, selected.size()))));
	}
}
