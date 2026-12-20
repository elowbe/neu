package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Chat node for Unsloth Studio's local OpenAI-compatible API.
 */
public class UnslothChatNode extends Node {
    {
        nodeDescription = "Calls an Unsloth chat server using optional authentication, history, streaming, structured response settings, and sampling controls, returning answer/reasoning separately and updated chat history.";
    }

	public static final String DEFAULT_SERVER_URL = "http://localhost:8888";

	public UnslothChatNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_UNSLOTH;

		Attribute serverUrl = new Attribute(this, String.class, "serverUrl", IOState.INPUT, false);
		serverUrl.setValue(DEFAULT_SERVER_URL);
		addAttribute(serverUrl);

		addAttribute(new Attribute(this, String.class, "authToken", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));

		addAttribute(new Attribute(this, String.class, "streamOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finalOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "reasoningOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finalReasoning", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));

		addAttribute(new Attribute(this, JSONArray.class, "stop", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "responseFormat", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "extraParams", IOState.INPUT, false));

		Attribute stream = new Attribute(this, Boolean.class, "stream", IOState.INPUT, false);
		stream.setValue(false);
		addAttribute(stream);

		Attribute temperature = new Attribute(this, Double.class, "temperature", IOState.INPUT, false);
		temperature.setValue(0.8);
		addAttribute(temperature);

		Attribute maxTokens = new Attribute(this, Integer.class, "maxTokens", IOState.INPUT, false);
		maxTokens.setValue(256);
		addAttribute(maxTokens);

		Attribute topP = new Attribute(this, Double.class, "topP", IOState.INPUT, false);
		topP.setValue(0.9);
		addAttribute(topP);

		Attribute topK = new Attribute(this, Integer.class, "topK", IOState.INPUT, false);
		topK.setValue(40);
		addAttribute(topK);

		Attribute seed = new Attribute(this, Integer.class, "seed", IOState.INPUT, false);
		addAttribute(seed);
	}

	public static ChatCompletionResult performStreamingChat(UnslothChatNode node, String serverUrl, String authToken,
			JSONArray messages, JSONObject payload, JSONArray currentChatlog) throws Exception {
		payload.put("messages", messages);
		payload.put("stream", true);

		HttpURLConnection connection = openConnection(serverUrl, "/v1/chat/completions", "POST", authToken,
				"text/event-stream");
		connection.setDoOutput(true);

		try (OutputStream os = connection.getOutputStream()) {
			byte[] input = payload.toString().getBytes("utf-8");
			os.write(input, 0, input.length);
			os.flush();
		}

		int responseCode = connection.getResponseCode();
		if (responseCode != 200) {
			throw new IOException(readHttpError(connection, responseCode));
		}

		StringBuilder fullContent = new StringBuilder();
		StringBuilder reasoningContent = new StringBuilder();
		int assistantMessageIndex = findAssistantMessageIndex(currentChatlog);
		JSONObject finalResponse = null;

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
			String line;
			while ((line = reader.readLine()) != null) {
				line = line.trim();
				if (line.isEmpty()) {
					continue;
				}

				String data = line.startsWith("data: ") ? line.substring(6).trim() : line;
				if ("[DONE]".equals(data)) {
					break;
				}

				try {
					JSONObject chunk = new JSONObject(data);
					finalResponse = chunk;
					JSONArray choices = chunk.optJSONArray("choices");
					if (choices == null || choices.length() == 0) {
						continue;
					}
					JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
					if (delta == null) {
						continue;
					}

					appendReasoning(node, reasoningContent, delta);
					if (delta.has("content") && !delta.isNull("content")) {
						fullContent.append(delta.getString("content"));
						updateStreamingOutputs(node, currentChatlog, assistantMessageIndex, fullContent.toString());
					}
				} catch (Exception e) {
					System.err.println("Error parsing Unsloth streaming chunk: " + e.getMessage());
				}
			}
		} finally {
			connection.disconnect();
		}

		ChatCompletionResult result = new ChatCompletionResult();
		result.content = fullContent.toString();
		result.finalResponse = finalResponse;
		if (node != null && node.hasAttribute("finalReasoning")) {
			node.setAttribute("finalReasoning", reasoningContent.toString());
		}
		return result;
	}

	public static JSONObject generateChatCompletion(String serverUrl, String authToken, JSONObject payload)
			throws Exception {
		payload.put("stream", false);

		HttpURLConnection connection = openConnection(serverUrl, "/v1/chat/completions", "POST", authToken,
				"application/json");
		connection.setDoOutput(true);

		try (OutputStream os = connection.getOutputStream()) {
			byte[] input = payload.toString().getBytes("utf-8");
			os.write(input, 0, input.length);
			os.flush();
		}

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

	@Override
	public void execute() {
		String serverUrl = getAttributeValueAs("serverUrl", String.class);
		if (serverUrl == null || serverUrl.isBlank()) {
			serverUrl = DEFAULT_SERVER_URL;
		}
		String authToken = getAttributeValueAs("authToken", String.class);
		String model = getAttributeValueAs("model", String.class);
		String message = getAttributeValueAs("message", String.class);
		String system = getAttributeValueAs("system", String.class);
		Boolean useStreaming = getAttributeValueAs("stream", Boolean.class);
		if (useStreaming == null) {
			useStreaming = false;
		}

		JSONObject payload = buildPayload(model);
		JSONArray messages = buildMessages(system, message);
		JSONArray newChatlog = appendChatlog(messages, message);

		try {
			String aiMessage;
			if (useStreaming) {
				ChatCompletionResult result = performStreamingChat(this, serverUrl, authToken, messages, payload,
						newChatlog);
				aiMessage = result.content;
			} else {
				payload.put("messages", messages);
				JSONObject response = generateChatCompletion(serverUrl, authToken, payload);
				aiMessage = extractMessageContent(response);
				String reasoning = extractReasoningContent(response);
				if (!reasoning.isEmpty()) {
					setAttribute("reasoningOutput", reasoning);
					setAttribute("finalReasoning", reasoning);
				}
				if (newChatlog.length() > 0) {
					JSONObject assistantMsg = newChatlog.getJSONObject(newChatlog.length() - 1);
					assistantMsg.put("content", aiMessage);
					newChatlog.put(newChatlog.length() - 1, assistantMsg);
					setAttribute("newChatlog", newChatlog);
				}
			}

			setAttribute("streamOutput", aiMessage);
			setAttribute("finalOutput", aiMessage);
			setAttribute("error", null);
		} catch (Exception e) {
			setAttribute("error", "Error: " + e.getMessage());
			setAttribute("newChatlog", new JSONArray());
			e.printStackTrace();
		}
	}

	private JSONObject buildPayload(String model) {
		JSONObject payload = new JSONObject();
		payload.put("model", model);

		Double temperature = getAttributeValueAs("temperature", Double.class);
		Integer maxTokens = getAttributeValueAs("maxTokens", Integer.class);
		Double topP = getAttributeValueAs("topP", Double.class);
		Integer topK = getAttributeValueAs("topK", Integer.class);
		Integer seed = getAttributeValueAs("seed", Integer.class);

		if (temperature != null) {
			payload.put("temperature", temperature);
		}
		if (maxTokens != null) {
			payload.put("max_tokens", maxTokens);
		}
		if (topP != null) {
			payload.put("top_p", topP);
		}
		if (topK != null) {
			payload.put("top_k", topK);
		}
		if (seed != null && seed > 0) {
			payload.put("seed", seed);
		}

		Object stop = getAttribute("stop").getValue();
		if (stop instanceof JSONArray) {
			payload.put("stop", stop);
		} else if (stop instanceof ArrayList) {
			payload.put("stop", new JSONArray(stop));
		} else if (stop != null && !stop.toString().trim().isEmpty()) {
			payload.put("stop", new JSONArray(stop.toString().split(",")));
		}

		copyJsonAttribute("responseFormat", payload, "response_format");
		copyJsonAttribute("extraParams", payload, null);
		return payload;
	}

	private JSONArray buildMessages(String system, String message) {
		JSONArray messages = new JSONArray();
		if (system != null && !system.isEmpty()) {
			messages.put(new JSONObject().put("role", "system").put("content", system));
		}

		Object chatlogInput = getAttribute("chatlog").getValue();
		if (chatlogInput instanceof JSONArray) {
			JSONArray chatlog = (JSONArray) chatlogInput;
			for (int i = 0; i < chatlog.length(); i++) {
				messages.put(chatlog.getJSONObject(i));
			}
		} else if (chatlogInput != null && !chatlogInput.toString().isBlank()) {
			try {
				JSONArray chatlog = new JSONArray(chatlogInput.toString());
				for (int i = 0; i < chatlog.length(); i++) {
					messages.put(chatlog.getJSONObject(i));
				}
			} catch (Exception e) {
				System.err.println("Error parsing chatlog: " + e.getMessage());
			}
		}

		if (message != null && !message.isBlank()) {
			messages.put(new JSONObject().put("role", "user").put("content", message));
		}
		return messages;
	}

	private JSONArray appendChatlog(JSONArray messages, String message) {
		JSONArray newChatlog = new JSONArray();
		for (int i = 0; i < messages.length(); i++) {
			JSONObject msg = messages.getJSONObject(i);
			if (!"system".equals(msg.optString("role"))) {
				newChatlog.put(new JSONObject(msg.toString()));
			}
		}
		if (message != null && !message.isBlank()) {
			newChatlog.put(new JSONObject().put("role", "assistant").put("content", ""));
			setAttribute("newChatlog", newChatlog);
		}
		return newChatlog;
	}

	private void copyJsonAttribute(String attributeName, JSONObject payload, String payloadKey) {
		Object value = getAttribute(attributeName).getValue();
		JSONObject json = null;
		if (value instanceof JSONObject) {
			json = (JSONObject) value;
		} else if (value != null && !value.toString().isBlank()) {
			try {
				json = new JSONObject(value.toString());
			} catch (Exception e) {
				System.err.println("Error parsing " + attributeName + ": " + e.getMessage());
			}
		}

		if (json == null) {
			return;
		}
		if (payloadKey == null) {
			for (String key : json.keySet()) {
				payload.put(key, json.get(key));
			}
		} else {
			payload.put(payloadKey, json);
		}
	}

	private static HttpURLConnection openConnection(String serverUrl, String endpoint, String method, String authToken,
			String accept) throws IOException {
		String url = serverUrl.replaceAll("/$", "") + endpoint;
		HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
		connection.setRequestMethod(method);
		connection.setRequestProperty("Content-Type", "application/json");
		connection.setRequestProperty("Accept", accept);
		if (authToken != null && !authToken.isBlank()) {
			connection.setRequestProperty("Authorization", "Bearer " + authToken.trim());
		}
		connection.setDoInput(true);
		connection.setConnectTimeout(30000);
		connection.setReadTimeout(300000);
		connection.setInstanceFollowRedirects(false);
		return connection;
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

	private static void updateStreamingOutputs(UnslothChatNode node, JSONArray currentChatlog, int assistantMessageIndex,
			String content) {
		if (node != null && node.hasAttribute("streamOutput")) {
			node.setAttribute("streamOutput", content);
		}
		if (node != null && assistantMessageIndex >= 0) {
			JSONObject assistantMsg = currentChatlog.getJSONObject(assistantMessageIndex);
			assistantMsg.put("content", content);
			currentChatlog.put(assistantMessageIndex, assistantMsg);
			node.setAttribute("newChatlog", currentChatlog);
		}
	}

	private static void appendReasoning(UnslothChatNode node, StringBuilder reasoningContent, JSONObject delta) {
		String reasoning = firstNonEmpty(delta, "reasoning_content", "reasoning", "thinking");
		if (!reasoning.isEmpty()) {
			reasoningContent.append(reasoning);
			if (node != null && node.hasAttribute("reasoningOutput")) {
				node.setAttribute("reasoningOutput", reasoningContent.toString());
			}
		}
	}

	private static String extractMessageContent(JSONObject response) {
		JSONArray choices = response.optJSONArray("choices");
		if (choices == null || choices.length() == 0) {
			return "";
		}
		JSONObject message = choices.getJSONObject(0).optJSONObject("message");
		if (message == null || !message.has("content") || message.isNull("content")) {
			return "";
		}
		return message.getString("content");
	}

	private static String extractReasoningContent(JSONObject response) {
		JSONArray choices = response.optJSONArray("choices");
		if (choices == null || choices.length() == 0) {
			return "";
		}
		JSONObject message = choices.getJSONObject(0).optJSONObject("message");
		if (message == null) {
			return "";
		}
		return firstNonEmpty(message, "reasoning_content", "reasoning", "thinking");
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

	private static int findAssistantMessageIndex(JSONArray chatlog) {
		for (int i = chatlog.length() - 1; i >= 0; i--) {
			if ("assistant".equals(chatlog.getJSONObject(i).optString("role"))) {
				return i;
			}
		}
		return -1;
	}
}
