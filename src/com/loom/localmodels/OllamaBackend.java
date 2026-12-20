package com.loom.localmodels;

import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.localmodels.LocalModel.State;

final class OllamaBackend implements LocalModelBackend {
	static final String ID = "ollama";

	private final LocalModelHttp http;

	OllamaBackend(String url) {
		http = new LocalModelHttp(url, null);
	}

	/** Ollama calls a name without a tag "latest", and lists it that way. */
	static String canonicalName(String model) {
		String name = model.trim();
		if (name.regionMatches(true, 0, ID + ":", 0, ID.length() + 1)) {
			name = name.substring(ID.length() + 1).trim();
		}
		return name.contains(":") ? name : name + ":latest";
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String label() {
		return "Ollama";
	}

	@Override
	public String url() {
		return http.base();
	}

	@Override
	public List<LocalModel> list() throws IOException, InterruptedException {
		JSONArray installed = http.get("/api/tags").optJSONArray("models");
		if (installed == null) {
			throw new LocalModelHttp.Failure(200, "This server does not look like Ollama.");
		}
		Map<String, JSONObject> running = new HashMap<>();
		JSONArray loaded = http.get("/api/ps").optJSONArray("models");
		for (int i = 0; loaded != null && i < loaded.length(); i++) {
			JSONObject model = loaded.optJSONObject(i);
			if (model != null) {
				running.put(modelName(model), model);
			}
		}
		List<LocalModel> models = new ArrayList<>();
		for (int i = 0; i < installed.length(); i++) {
			JSONObject model = installed.optJSONObject(i);
			if (model != null && !modelName(model).isEmpty() && !isCloud(model)) {
				models.add(toModel(model, running.get(modelName(model))));
			}
		}
		return models;
	}

	@Override
	public void load(String id, int keepMinutes) throws IOException, InterruptedException {
		JSONObject body = new JSONObject().put("model", id).put("keep_alive", keepMinutes + "m");
		try {
			http.post("/api/generate", body, LocalModelHttp.LOAD);
		} catch (LocalModelHttp.Failure e) {
			if (!e.getMessage().contains("does not support generate")) {
				throw e;
			}
			// Embedding models refuse generate and only load by embedding something.
			http.post("/api/embed", body.put("input", "load"), LocalModelHttp.LOAD);
		}
	}

	@Override
	public void unload(String id) throws IOException, InterruptedException {
		http.post("/api/generate", new JSONObject().put("model", id).put("keep_alive", 0), LocalModelHttp.LOAD);
	}

	private static String modelName(JSONObject model) {
		return model.optString("model", model.optString("name", "")).trim();
	}

	/** Cloud models are small stubs on disk that run on someone else's computer. */
	private static boolean isCloud(JSONObject model) {
		return !model.optString("remote_host", "").isBlank() || isCloudName(modelName(model));
	}

	static boolean isCloudName(String model) {
		String name = model.toLowerCase(Locale.ROOT);
		return name.endsWith(":cloud") || name.endsWith("-cloud");
	}

	private static LocalModel toModel(JSONObject model, JSONObject running) {
		long memory = running == null ? -1 : running.optLong("size", -1);
		int gpuPercent = -1;
		if (running != null && memory > 0 && running.has("size_vram")) {
			gpuPercent = (int) Math.round(100.0 * running.optLong("size_vram") / memory);
		}
		State state = running == null ? State.NOT_LOADED : State.LOADED;
		return new LocalModel(ID, modelName(model), modelName(model), details(model), model.optLong("size", -1), memory,
				state, gpuPercent, running == null ? null : expiry(running.optString("expires_at")), true,
				running != null);
	}

	private static String details(JSONObject model) {
		StringJoiner details = new StringJoiner(" · ");
		JSONObject facts = model.optJSONObject("details");
		if (facts != null) {
			for (String key : List.of("parameter_size", "quantization_level")) {
				if (!facts.optString(key, "").isBlank()) {
					details.add(facts.optString(key));
				}
			}
		}
		JSONArray capabilities = model.optJSONArray("capabilities");
		if (capabilities != null && capabilities.toList().contains("embedding")
				&& !capabilities.toList().contains("completion")) {
			details.add("embedding");
		}
		return details.toString();
	}

	/** A model kept forever reports an expiry centuries away, which is not worth showing. */
	private static Instant expiry(String text) {
		try {
			Instant expiry = OffsetDateTime.parse(text).toInstant();
			return expiry.isAfter(Instant.now().plus(365, ChronoUnit.DAYS)) ? null : expiry;
		} catch (DateTimeParseException e) {
			return null;
		}
	}
}
