package com.loom.localmodels;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.localmodels.LocalModel.State;

/** LM Studio's native REST API, which arrived in version 0.4.0. */
final class LMStudioBackend implements LocalModelBackend {
	static final String ID = "lmstudio";

	private final LocalModelHttp http;

	LMStudioBackend(String url, String apiKey) {
		http = new LocalModelHttp(url, apiKey);
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String label() {
		return "LM Studio";
	}

	@Override
	public String url() {
		return http.base();
	}

	@Override
	public List<LocalModel> list() throws IOException, InterruptedException {
		List<LocalModel> models = new ArrayList<>();
		JSONArray listed = listModels().optJSONArray("models");
		if (listed == null) {
			throw new LocalModelHttp.Failure(200, "This server does not look like LM Studio.");
		}
		for (int i = 0; i < listed.length(); i++) {
			JSONObject model = listed.optJSONObject(i);
			if (model != null && !model.optString("key", "").isBlank()) {
				models.add(toModel(model));
			}
		}
		return models;
	}

	private JSONObject listModels() throws IOException, InterruptedException {
		try {
			return http.get("/api/v1/models");
		} catch (LocalModelHttp.Failure e) {
			if (e.status == 401 || e.status == 403) {
				throw new LocalModelHttp.Failure(e.status,
						"LM Studio asks for an API token, so Neu can't see its models. Turn authentication off in "
								+ "its server settings to manage them here.");
			}
			if (e.status != 404 || !http.get("/v1/models").has("data")) {
				throw new IOException("No LM Studio at " + http.base());
			}
			throw new LocalModelHttp.Failure(e.status, "Update LM Studio to 0.4 or newer to manage its models here.");
		}
	}

	@Override
	public void load(String id, int keepMinutes) throws IOException, InterruptedException {
		http.post("/api/v1/models/load", new JSONObject().put("model", id), LocalModelHttp.LOAD);
	}

	/** One model can be loaded several times, and each instance holds its own memory. */
	@Override
	public void unload(String id) throws IOException, InterruptedException {
		JSONArray listed = listModels().optJSONArray("models");
		for (int i = 0; listed != null && i < listed.length(); i++) {
			JSONObject model = listed.optJSONObject(i);
			if (model == null || !id.equals(model.optString("key"))) {
				continue;
			}
			JSONArray instances = model.optJSONArray("loaded_instances");
			for (int j = 0; instances != null && j < instances.length(); j++) {
				String instance = instances.getJSONObject(j).optString("id", "");
				http.post("/api/v1/models/unload", new JSONObject().put("instance_id", instance),
						LocalModelHttp.LOAD);
			}
		}
	}

	private static LocalModel toModel(JSONObject model) {
		JSONArray instances = model.optJSONArray("loaded_instances");
		boolean loaded = instances != null && !instances.isEmpty();
		String key = model.getString("key");
		return new LocalModel(ID, key, model.optString("display_name", key), details(model),
				model.optLong("size_bytes", -1), -1, loaded ? State.LOADED : State.NOT_LOADED, -1, null, true, loaded);
	}

	private static String details(JSONObject model) {
		StringJoiner details = new StringJoiner(" · ");
		if (!model.optString("params_string", "").isBlank() && !model.isNull("params_string")) {
			details.add(model.optString("params_string"));
		}
		JSONObject quantization = model.optJSONObject("quantization");
		if (quantization != null && !quantization.optString("name", "").isBlank()) {
			details.add(quantization.optString("name"));
		}
		if ("embedding".equals(model.optString("type"))) {
			details.add("embedding");
		}
		return details.toString();
	}
}
