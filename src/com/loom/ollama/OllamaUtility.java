package com.loom.ollama;

import com.loom.comfyui.CurlUtil;
import com.loom.localmodels.LocalModelManager;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

public class OllamaUtility {
	public static String HOST_URL = "http://localhost:11434";

	public static String generateCompletion(String model, String prompt, JSONObject options) throws Exception {
		JSONObject requestBody = new JSONObject();
		requestBody.put("model", model);
		requestBody.put("prompt", prompt);
		requestBody.put("stream", false);
		requestBody.put("options", options);

		CurlUtil.Response response = sendPostRequest("/generate", requestBody);
		JSONObject jsonResponse = response.getJsonObject();
		return jsonResponse.getString("response");
	}

	public static JSONObject generateChatCompletion(String model, JSONArray messages, JSONArray tools,
			JSONObject options, JSONObject format, boolean keepAlive) throws Exception {
		return generateChatCompletion(model, messages, tools, options, format, keepAlive, null);
	}

	public static JSONObject generateChatCompletion(String model, JSONArray messages, JSONArray tools,
			JSONObject options, JSONObject format, boolean keepAlive, Object think) throws Exception {
		JSONObject requestBody = new JSONObject();
		requestBody.put("model", model);
		requestBody.put("messages", messages);
		if (format != null) {
			requestBody.put("format", format);
		}
		requestBody.put("stream", false);
		requestBody.put("options", options);
		if (tools != null && !tools.isEmpty()) {
			requestBody.put("tools", tools);
		}
		if (!keepAlive) {
			requestBody.put("keep_alive", 0);
		}
		// Top-level think parameter for thinking-capable models
		if (think != null) {
			if (think instanceof Boolean) {
				requestBody.put("think", ((Boolean) think).booleanValue());
			} else {
				String thinkStr = think.toString().trim();
				if (thinkStr.isEmpty() == false) {
					requestBody.put("think", thinkStr);
				}
			}
		}
		CurlUtil.Response response = sendPostRequest("/chat", requestBody);
		return response.getJsonObject();
	}

	public static JSONArray generateEmbeddings(String model, String input, JSONObject options) throws Exception {
		if (options == null) {
			options = new JSONObject();
		}

		JSONObject requestBody = new JSONObject();
		requestBody.put("model", model);
		requestBody.put("input", input);
		requestBody.put("options", options);

		// Prefer explicit keep_alive in options if present, otherwise keep the
		// embedding model loaded for a while to improve speed on repeated calls.
		if (options.has("keep_alive")) {
			requestBody.put("keep_alive", options.get("keep_alive"));
		} else {
			requestBody.put("keep_alive", "30m");
		}

		CurlUtil.Response response = sendPostRequest("/embed", requestBody);
		JSONObject jsonResponse = response.getJsonObject();
		return jsonResponse.getJSONArray("embeddings");
	}

	/**
	 * Generate a tool call response using Ollama API
	 * 
	 * @param model The model name to use
	 * @param messages The conversation messages
	 * @param tools The available tools to call
	 * @param options The generation options (temperature, max tokens, etc.)
	 * @param keepAlive Whether to keep the model alive
	 * @return JSONObject containing the response with tool calls
	 * @throws Exception if the request fails
	 */
	public static JSONObject generateToolCall(String model, JSONArray messages, JSONArray tools, 
			JSONObject options, boolean keepAlive) throws Exception {
		JSONObject requestBody = new JSONObject();
		requestBody.put("model", model);
		requestBody.put("messages", messages);
		requestBody.put("tools", tools);
		requestBody.put("stream", false);
		requestBody.put("options", options);
		if (!keepAlive) {
			requestBody.put("keep_alive", 0);
		}
		
		CurlUtil.Response response = sendPostRequest("/chat", requestBody);
		return response.getJsonObject();
	}

	/**
	 * Generate a tool call response with streaming support
	 * 
	 * @param model The model name to use
	 * @param messages The conversation messages
	 * @param tools The available tools to call
	 * @param options The generation options
	 * @param keepAlive Whether to keep the model alive
	 * @param callback Callback to handle streaming chunks
	 * @return JSONObject containing the final response
	 * @throws Exception if the request fails
	 */
	public static JSONObject generateToolCallStreaming(String model, JSONArray messages, JSONArray tools,
			JSONObject options, boolean keepAlive, ToolCallStreamCallback callback) throws Exception {
		JSONObject requestBody = new JSONObject();
		requestBody.put("model", model);
		requestBody.put("messages", messages);
		requestBody.put("tools", tools);
		requestBody.put("stream", true);
		requestBody.put("options", options);
		if (!keepAlive) {
			requestBody.put("keep_alive", 0);
		}
		
		// Use the existing sendPostRequest method but handle streaming
		Map<String, String> headers = new HashMap<>();
		headers.put("Content-Type", "application/json");
		headers.put("Accept", "application/json");
		
		// For streaming, we need to handle the response differently
		// This would require modifying CurlUtil to support streaming or implementing custom HTTP handling
		// For now, we'll use the non-streaming version and suggest implementing streaming separately
		throw new UnsupportedOperationException("Streaming tool calls not yet implemented. Use generateToolCall instead.");
	}

	/**
	 * Callback interface for streaming tool calls
	 */
	public interface ToolCallStreamCallback {
		void onChunk(JSONObject chunk);
		void onComplete(JSONObject finalResponse);
		void onError(Exception e);
	}

	private static CurlUtil.Response sendPostRequest(String endpoint, JSONObject requestBody) throws Exception {
		Map<String, String> headers = new HashMap<>();
		headers.put("Content-Type", "application/json");

		try (LocalModelManager.Lease lease = LocalModelManager.get().acquireOllama(HOST_URL, requestBody)) {
			return CurlUtil.post(HOST_URL + "/api" + endpoint, headers, requestBody);
		}
	}
}