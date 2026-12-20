package com.loom.localmodels;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.localmodels.LocalModel.State;

/**
 * llama.cpp's llama-server. Started with no model it is a router that can load
 * and unload any model it knows; started with one model it holds that model until
 * the process exits, so nothing can be managed from here.
 */
final class LlamaServerBackend implements LocalModelBackend {
	static final String ID = "llamacpp";

	private static final long LOAD_POLL_MILLIS = 250;
	private static final long LOAD_TIMEOUT_MILLIS = LocalModelHttp.LOAD.toMillis();

	private final LocalModelHttp http;

	LlamaServerBackend(String url, String apiKey) {
		http = new LocalModelHttp(url, apiKey);
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String label() {
		return "llama.cpp";
	}

	@Override
	public String url() {
		return http.base();
	}

	@Override
	public List<LocalModel> list() throws IOException, InterruptedException {
		JSONObject props = props();
		return "router".equals(props.optString("role")) ? listRouter() : listSingle(props);
	}

	/** Other software often sits on llama-server's default port, so the reply is checked. */
	private JSONObject props() throws IOException, InterruptedException {
		try {
			JSONObject props = http.get("/props");
			if (props.has("role") || props.has("model_path")) {
				return props;
			}
		} catch (LocalModelHttp.Failure notLlamaServer) {
			// Reported below as nothing running.
		}
		throw new IOException("No llama-server at " + http.base());
	}

	private List<LocalModel> listRouter() throws IOException, InterruptedException {
		List<LocalModel> models = new ArrayList<>();
		JSONArray listed = http.get("/models").optJSONArray("data");
		for (int i = 0; listed != null && i < listed.length(); i++) {
			JSONObject model = listed.optJSONObject(i);
			if (model == null || model.optString("id", "").isBlank()) {
				continue;
			}
			String id = model.getString("id");
			State state = routerState(status(model));
			models.add(new LocalModel(ID, id, id, "", fileSize(model), -1, state, -1, null,
					state == State.NOT_LOADED, state != State.NOT_LOADED));
		}
		return models;
	}

	private List<LocalModel> listSingle(JSONObject props) throws IOException, InterruptedException {
		List<LocalModel> models = new ArrayList<>();
		JSONArray listed = http.get("/v1/models").optJSONArray("data");
		JSONObject model = listed == null ? null : listed.optJSONObject(0);
		if (model != null) {
			String id = model.optString("id", props.optString("model_path"));
			JSONObject meta = model.optJSONObject("meta");
			State state = props.optBoolean("is_sleeping", false) ? State.NOT_LOADED : State.LOADED;
			models.add(new LocalModel(ID, id, id, "Fixed model", meta == null ? -1 : meta.optLong("size", -1), -1, state,
					-1, null, false, false));
		}
		return models;
	}

	/** The router's load call returns at once; it is the status that reports how it went. */
	@Override
	public void load(String id, int keepMinutes) throws IOException, InterruptedException {
		http.post("/models/load", new JSONObject().put("model", id), LocalModelHttp.QUICK);
		long deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MILLIS;
		while (System.currentTimeMillis() < deadline) {
			Thread.sleep(LOAD_POLL_MILLIS);
			JSONObject status = findStatus(id);
			if (status != null && routerState(status) == State.LOADED) {
				return;
			}
			if (status == null || status.optBoolean("failed", false)) {
				throw new IOException("llama-server could not load " + id + ".");
			}
		}
		throw new IOException("llama-server is still loading " + id + ".");
	}

	@Override
	public void unload(String id) throws IOException, InterruptedException {
		http.post("/models/unload", new JSONObject().put("model", id), LocalModelHttp.LOAD);
	}

	private JSONObject findStatus(String id) throws IOException, InterruptedException {
		JSONArray listed = http.get("/models").optJSONArray("data");
		for (int i = 0; listed != null && i < listed.length(); i++) {
			JSONObject model = listed.optJSONObject(i);
			if (model != null && id.equals(model.optString("id"))) {
				return status(model);
			}
		}
		return null;
	}

	private static JSONObject status(JSONObject model) {
		Object status = model.opt("status");
		if (status instanceof JSONObject json) {
			return json;
		}
		return new JSONObject().put("value", status == null ? "" : status.toString());
	}

	/** A sleeping model has already given its memory back. */
	private static State routerState(JSONObject status) {
		return switch (status.optString("value").toLowerCase(Locale.ROOT)) {
		case "loaded" -> State.LOADED;
		case "loading" -> State.LOADING;
		default -> State.NOT_LOADED;
		};
	}

	/** The router reports no sizes, but its launch arguments name the file. */
	private static long fileSize(JSONObject model) {
		String path = model.optString("path", "");
		JSONArray args = status(model).optJSONArray("args");
		for (int i = 0; path.isEmpty() && args != null && i + 1 < args.length(); i++) {
			String arg = args.optString(i);
			if (arg.equals("--model") || arg.equals("-m")) {
				path = args.optString(i + 1);
			}
		}
		try {
			Path file = Path.of(path);
			return !path.isEmpty() && Files.isRegularFile(file) ? Files.size(file) : -1;
		} catch (InvalidPathException | IOException e) {
			return -1;
		}
	}
}
