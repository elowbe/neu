package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Lists models exposed by Unsloth Studio plus model files/folders in an export directory.
 */
public class UnslothListModelsNode extends Node {
    {
        nodeDescription = "Lists models available from the Unsloth server and optionally scans a local export folder, merges the results, and returns separate API/export arrays plus model names and errors.";
    }

	public static final String DEFAULT_SERVER_URL = "http://localhost:8888";

	public UnslothListModelsNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_UNSLOTH;

		Attribute serverUrl = new Attribute(this, String.class, "serverUrl", IOState.INPUT, false);
		serverUrl.setValue(DEFAULT_SERVER_URL);
		addAttribute(serverUrl);

		addAttribute(new Attribute(this, String.class, "authToken", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "exportFolder", IOState.INPUT, false));

		Attribute includeSubdirectories = new Attribute(this, Boolean.class, "includeSubdirectories", IOState.INPUT,
				false);
		includeSubdirectories.setValue(true);
		addAttribute(includeSubdirectories);

		addAttribute(new Attribute(this, JSONArray.class, "modelsArray", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "apiModelsArray", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "exportModelsArray", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "modelsList", IOState.OUTPUT, false));
	}

	public static JSONArray fetchAvailableModels(String serverUrl, String authToken) throws Exception {
		Exception firstError = null;
		for (String endpoint : new String[] { "/v1/models", "/api/models/" }) {
			try {
				JSONObject response = fetchJson(serverUrl, endpoint, authToken);
				JSONArray models = extractModelsArray(response);
				if (models != null) {
					return normalizeApiModels(models);
				}
			} catch (Exception e) {
				if (firstError == null) {
					firstError = e;
				}
			}
		}
		if (firstError != null) {
			throw firstError;
		}
		return new JSONArray();
	}

	public static JSONArray scanExportModels(String exportFolder, boolean includeSubdirectories) throws IOException {
		JSONArray models = new JSONArray();
		if (exportFolder == null || exportFolder.isBlank()) {
			return models;
		}

		Path root = Paths.get(exportFolder.trim());
		if (!Files.exists(root) || !Files.isDirectory(root)) {
			throw new IOException("Export folder does not exist or is not a directory: " + exportFolder);
		}

		try (Stream<Path> paths = includeSubdirectories ? Files.walk(root) : Files.list(root)) {
			paths.filter(path -> !path.equals(root)).filter(UnslothListModelsNode::looksLikeModelPath).forEach(path -> {
				JSONObject model = new JSONObject();
				model.put("id", modelIdForPath(root, path));
				model.put("name", path.getFileName().toString());
				model.put("path", path.toAbsolutePath().toString());
				model.put("source", "exportFolder");
				model.put("type", Files.isDirectory(path) ? "folder" : fileExtension(path));
				models.put(model);
			});
		}
		return models;
	}

	@Override
	public void execute() {
		String serverUrl = getAttributeValueAs("serverUrl", String.class);
		if (serverUrl == null || serverUrl.isBlank()) {
			serverUrl = DEFAULT_SERVER_URL;
		}
		String authToken = getAttributeValueAs("authToken", String.class);
		String exportFolder = getAttributeValueAs("exportFolder", String.class);
		Boolean includeSubdirectoriesValue = getAttributeValueAs("includeSubdirectories", Boolean.class);
		boolean includeSubdirectories = includeSubdirectoriesValue == null || includeSubdirectoriesValue.booleanValue();

		JSONArray apiModels = new JSONArray();
		JSONArray exportModels = new JSONArray();
		List<String> errors = new ArrayList<>();

		try {
			apiModels = fetchAvailableModels(serverUrl, authToken);
		} catch (Exception e) {
			errors.add("API models: " + e.getMessage());
		}

		try {
			exportModels = scanExportModels(exportFolder, includeSubdirectories);
		} catch (Exception e) {
			errors.add("Export folder: " + e.getMessage());
		}

		JSONArray merged = mergeModels(apiModels, exportModels);
		setAttribute("apiModelsArray", apiModels);
		setAttribute("exportModelsArray", exportModels);
		setAttribute("modelsArray", merged);
		setAttribute("modelsList", modelsToCommaSeparated(merged));
		setAttribute("error", errors.isEmpty() ? null : String.join("\n", errors));
	}

	private static JSONObject fetchJson(String serverUrl, String endpoint, String authToken) throws IOException {
		String url = serverUrl.replaceAll("/$", "") + endpoint;
		HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
		connection.setRequestMethod("GET");
		connection.setRequestProperty("Accept", "application/json");
		if (authToken != null && !authToken.isBlank()) {
			connection.setRequestProperty("Authorization", "Bearer " + authToken.trim());
		}
		connection.setDoInput(true);
		connection.setConnectTimeout(10000);
		connection.setReadTimeout(30000);

		int responseCode = connection.getResponseCode();
		if (responseCode != 200) {
			throw new IOException(readHttpError(connection, responseCode));
		}

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
			StringBuilder response = new StringBuilder();
			String line;
			while ((line = reader.readLine()) != null) {
				response.append(line);
			}
			return new JSONObject(response.toString());
		} finally {
			connection.disconnect();
		}
	}

	private static JSONArray extractModelsArray(JSONObject response) {
		if (response.has("data")) {
			return response.optJSONArray("data");
		}
		if (response.has("models")) {
			return response.optJSONArray("models");
		}
		if (response.has("available_models")) {
			return response.optJSONArray("available_models");
		}
		return null;
	}

	private static JSONArray normalizeApiModels(JSONArray models) {
		JSONArray normalized = new JSONArray();
		for (int i = 0; i < models.length(); i++) {
			Object raw = models.get(i);
			JSONObject model = raw instanceof JSONObject ? new JSONObject(((JSONObject) raw).toString())
					: new JSONObject().put("id", raw.toString()).put("name", raw.toString());
			String id = firstNonEmpty(model, "id", "name", "model", "path");
			if (id.isEmpty()) {
				id = model.toString();
			}
			model.put("id", id);
			if (!model.has("name")) {
				model.put("name", id);
			}
			model.put("source", "unslothStudio");
			normalized.put(model);
		}
		return normalized;
	}

	private static JSONArray mergeModels(JSONArray apiModels, JSONArray exportModels) {
		Map<String, JSONObject> byId = new LinkedHashMap<>();
		addModels(byId, apiModels);
		addModels(byId, exportModels);

		JSONArray merged = new JSONArray();
		for (JSONObject model : byId.values()) {
			merged.put(model);
		}
		return merged;
	}

	private static void addModels(Map<String, JSONObject> byId, JSONArray models) {
		for (int i = 0; i < models.length(); i++) {
			JSONObject model = models.getJSONObject(i);
			String id = firstNonEmpty(model, "id", "name", "path");
			if (!id.isEmpty()) {
				byId.put(id, model);
			}
		}
	}

	private static String modelsToCommaSeparated(JSONArray models) {
		List<String> names = new ArrayList<>();
		for (int i = 0; i < models.length(); i++) {
			JSONObject model = models.getJSONObject(i);
			String name = firstNonEmpty(model, "id", "name", "path");
			if (!name.isEmpty()) {
				names.add(name);
			}
		}
		return String.join(", ", names);
	}

	private static boolean looksLikeModelPath(Path path) {
		if (Files.isRegularFile(path)) {
			String name = path.getFileName().toString().toLowerCase();
			return name.endsWith(".gguf") || name.endsWith(".safetensors") || name.endsWith(".bin")
					|| name.equals("adapter_model.safetensors") || name.equals("pytorch_model.bin");
		}
		if (Files.isDirectory(path)) {
			return Files.exists(path.resolve("config.json")) || Files.exists(path.resolve("adapter_config.json"))
					|| Files.exists(path.resolve("tokenizer_config.json"));
		}
		return false;
	}

	private static String modelIdForPath(Path root, Path path) {
		try {
			return root.relativize(path).toString();
		} catch (Exception e) {
			return path.getFileName().toString();
		}
	}

	private static String fileExtension(Path path) {
		String name = path.getFileName().toString();
		int index = name.lastIndexOf('.');
		return index >= 0 ? name.substring(index) : "file";
	}

	private static String firstNonEmpty(JSONObject object, String... keys) {
		for (String key : keys) {
			if (object.has(key) && !object.isNull(key)) {
				String value = object.optString(key, "");
				if (!value.isEmpty()) {
					return value;
				}
			}
		}
		return "";
	}

	private static String readHttpError(HttpURLConnection connection, int responseCode) throws IOException {
		String errorResponse = "";
		try (BufferedReader errorReader = new BufferedReader(
				new InputStreamReader(connection.getErrorStream(), "utf-8"))) {
			String line;
			StringBuilder errorBuilder = new StringBuilder();
			while ((line = errorReader.readLine()) != null) {
				errorBuilder.append(line).append("\n");
			}
			errorResponse = errorBuilder.toString();
		} catch (Exception e) {
			// Ignore error reading error stream.
		}
		return "HTTP " + responseCode + ": " + connection.getResponseMessage()
				+ (errorResponse.isEmpty() ? "" : "\nError details: " + errorResponse);
	}
}
