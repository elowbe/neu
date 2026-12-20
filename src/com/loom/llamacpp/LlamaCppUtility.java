package com.loom.llamacpp;

import com.loom.comfyui.CurlUtil;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Utility for talking to llama.cpp llama-server (OpenAI-compatible API).
 * Start the server with: llama-server -m /path/to/model.gguf --port 8080
 * See https://github.com/ggml-org/llama.cpp
 */
public class LlamaCppUtility {

	/** Default base URL when llama-server runs locally (default port 8080). */
	public static String DEFAULT_HOST_URL = "http://localhost:8080";

	/**
	 * Non-streaming chat completion via /v1/chat/completions.
	 *
	 * @param baseUrl  Server base URL (e.g. http://localhost:8080), no trailing slash
	 * @param model    Model name/path (identifier sent in request; server is started with -m model)
	 * @param messages Messages in OpenAI format (role + content)
	 * @param options  Optional generation options (temperature, n_predict, num_ctx, top_p, top_k, repeat_penalty, stop, seed, etc.)
	 * @return Full JSON response from the API
	 */
	public static JSONObject generateChatCompletion(String baseUrl, String model, JSONArray messages,
			JSONObject options) throws Exception {
		String url = baseUrl.replaceAll("/$", "") + "/v1/chat/completions";
		JSONObject requestBody = new JSONObject();
		requestBody.put("model", model != null && !model.isEmpty() ? model : "default");
		requestBody.put("messages", messages);
		requestBody.put("stream", false);
		if (options != null && options.length() > 0) {
			for (String key : options.keySet()) {
				requestBody.put(key, options.get(key));
			}
		}
		Map<String, String> headers = new HashMap<>();
		headers.put("Content-Type", "application/json");
		CurlUtil.Response response = CurlUtil.post(url, headers, requestBody);
		if (response.getStatusCode() != 200) {
			throw new RuntimeException("llama-server returned " + response.getStatusCode() + ": " + response.getRawBody());
		}
		return response.getJsonObject();
	}
}
