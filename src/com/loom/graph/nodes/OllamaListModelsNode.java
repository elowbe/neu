package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.LoomSettings;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.ollama.OllamaUtility;

public class OllamaListModelsNode extends Node {
    {
        nodeDescription = "Queries the configured Ollama server for available models and returns model metadata plus a comma-separated list of model names.";
    }


	public OllamaListModelsNode(Graph graph) {
		super(graph);
		
		// Output attributes
		addAttribute(new Attribute(this, JSONArray.class, "modelsArray", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "modelsList", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	/**
	 * Fetches the list of available models from Ollama API
	 * 
	 * @return JSONObject containing the response from /api/tags endpoint
	 * @throws Exception if the request fails
	 */
	public static JSONObject fetchAvailableModels() throws Exception {
		return fetchAvailableModels(LoomSettings.applyConfiguredOllamaUrl());
	}

	/**
	 * Fetches the list of available models from a specific Ollama server.
	 *
	 * @param ollamaUrl Ollama base URL, with or without a trailing slash
	 */
	public static JSONObject fetchAvailableModels(String ollamaUrl) throws Exception {
		// Make the HTTP GET request to /api/tags
		URL url = new URL(normalizeBaseUrl(ollamaUrl) + "/api/tags");
		HttpURLConnection connection = (HttpURLConnection) url.openConnection();
		connection.setRequestMethod("GET");
		connection.setRequestProperty("Accept", "application/json");
		connection.setDoInput(true);

		// Set timeouts
		connection.setConnectTimeout(10000); // 10 seconds
		connection.setReadTimeout(30000);    // 30 seconds

		// Check response code
		int responseCode = connection.getResponseCode();
		if (responseCode != 200) {
			// Try to read error response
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
				// Ignore error reading error stream
			}
			throw new IOException("HTTP " + responseCode + ": " + connection.getResponseMessage()
					+ (errorResponse.isEmpty() ? "" : "\nError details: " + errorResponse));
		}

		// Read the response
		StringBuilder response = new StringBuilder();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
			String line;
			while ((line = reader.readLine()) != null) {
				response.append(line);
			}
		} finally {
			connection.disconnect();
		}

		// Parse and return the JSON response
		return new JSONObject(response.toString());
	}

	private static String normalizeBaseUrl(String ollamaUrl) {
		String baseUrl = ollamaUrl == null ? "" : ollamaUrl.trim();
		if (baseUrl.isEmpty()) {
			baseUrl = OllamaUtility.HOST_URL;
		}
		return baseUrl.replaceAll("/+$", "");
	}

	/**
	 * Extracts model names from the models array
	 * 
	 * @param modelsArray JSONArray containing model objects
	 * @return List of model names as strings
	 */
	public static List<String> extractModelNames(JSONArray modelsArray) {
		List<String> modelNames = new ArrayList<>();
		
		for (int i = 0; i < modelsArray.length(); i++) {
			JSONObject model = modelsArray.getJSONObject(i);
			if (model.has("name")) {
				modelNames.add(model.getString("name"));
			}
		}
		
		return modelNames;
	}

	/**
	 * Converts a list of strings to a comma-delimited string
	 * 
	 * @param list List of strings
	 * @return Comma-delimited string
	 */
	public static String listToCommaSeparated(List<String> list) {
		return String.join(", ", list);
	}

	@Override
	public void execute() {
		try {
			String ollamaUrl = LoomSettings.applyConfiguredOllamaUrl();
			System.out.println("Fetching available models from: " + ollamaUrl + "/api/tags");
			
			// Fetch the models from Ollama API
			JSONObject response = fetchAvailableModels(ollamaUrl);
			
			// Extract the models array
			JSONArray modelsArray = response.optJSONArray("models");
			if (modelsArray == null) {
				modelsArray = new JSONArray();
			}
			
			// Extract model names
			List<String> modelNames = extractModelNames(modelsArray);
			
			// Create comma-delimited list
			String commaSeparatedList = listToCommaSeparated(modelNames);
			
			// Set output attributes
			setAttribute("modelsArray", modelsArray);
			setAttribute("modelsList", commaSeparatedList);
			
			System.out.println("Found " + modelsArray.length() + " models: " + commaSeparatedList);
			
		} catch (Exception e) {
			String errorMessage = "Error fetching models: " + e.getMessage();
			setAttribute("error", errorMessage);
			setAttribute("modelsArray", new JSONArray());
			setAttribute("modelsList", "");
			
			System.err.println(errorMessage);
			e.printStackTrace();
		}
	}
}
