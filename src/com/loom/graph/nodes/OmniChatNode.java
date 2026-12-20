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
import com.loom.graph.BaseOpenAICompatibleChatNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.llamacpp.LlamaCppUtility;
import com.loom.localmodels.LocalModelManager;
import com.loom.ollama.OllamaUtility;

/**
 * Provider-selecting chat node for local chat completion servers.
 */
public class OmniChatNode extends BaseOpenAICompatibleChatNode {
    {
        nodeDescription = "Routes chat to Ollama, LM Studio, or llama.cpp according to provider. Unifies history/images, streaming, reasoning and structured output, with Ollama thinking/context and llama.cpp repeat-penalty settings.";
    }

	private static final String PROVIDER_OLLAMA = "ollama";
	private static final String PROVIDER_LMSTUDIO = "lmstudio";
	private static final String PROVIDER_LLAMACPP = "llamacpp";
	private static final int BASE_IMAGE_CONTEXT = 4096;
	private static final int TOKENS_PER_IMAGE = 2048;
	private static final int MAX_IMAGE_CONTEXT = 32768;

	public OmniChatNode(Graph graph) {
		super(graph, OllamaUtility.HOST_URL);
		category = Constants.CATAGORY_OMNI;

		Attribute provider = new Attribute(this, String.class, "provider", IOState.INPUT, false);
		provider.setValue(PROVIDER_OLLAMA);
		addAttribute(provider);

		addAttribute(new Attribute(this, Object.class, "think", IOState.INPUT, false));

		Attribute maxThinkTokens = new Attribute(this, Integer.class, "maxThinkTokens", IOState.INPUT, false);
		maxThinkTokens.setValue(0);
		addAttribute(maxThinkTokens);

		Attribute keepAlive = new Attribute(this, Boolean.class, "keep alive", IOState.INPUT, false);
		keepAlive.setValue(true);
		addAttribute(keepAlive);

		Attribute context = new Attribute(this, Integer.class, "context", IOState.INPUT, false);
		context.setValue(4096);
		addAttribute(context);

		Attribute repeatPenalty = new Attribute(this, Double.class, "repeatPenalty", IOState.INPUT, false);
		repeatPenalty.setValue(1.1);
		addAttribute(repeatPenalty);
	}

	@Override
	public void execute() {
		String provider = normalizeProvider(getAttributeValueAs("provider", String.class));
		if (PROVIDER_OLLAMA.equals(provider)) {
			executeOllama();
			return;
		}

		Object serverUrl = getAttribute("serverUrl").getValue();
		if (serverUrl == null || serverUrl.toString().isBlank() || isKnownDefaultServerUrl(serverUrl.toString())) {
			setAttribute("serverUrl", defaultServerUrlFor(provider));
		}
		super.execute();
	}

	@Override
	protected String localModelBackend() {
		return normalizeProvider(getAttributeValueAs("provider", String.class));
	}

	@Override
	protected String getMaxTokensPayloadKey() {
		return PROVIDER_LLAMACPP.equals(normalizeProvider(getAttributeValueAs("provider", String.class))) ? "n_predict"
				: "max_tokens";
	}

	@Override
	protected void addProviderPayloadOptions(JSONObject payload) {
		if (!PROVIDER_LLAMACPP.equals(normalizeProvider(getAttributeValueAs("provider", String.class)))) {
			return;
		}

		Integer context = getAttributeValueAs("context", Integer.class);
		Double repeatPenalty = getAttributeValueAs("repeatPenalty", Double.class);
		if (context != null) {
			payload.put("num_ctx", context);
		}
		if (repeatPenalty != null) {
			payload.put("repeat_penalty", repeatPenalty);
		}
	}

	private void executeOllama() {
		String serverUrl = getAttributeValueAs("serverUrl", String.class);
		if (serverUrl == null || serverUrl.isBlank()) {
			serverUrl = OllamaUtility.HOST_URL;
		}

		String model = getAttributeValueAs("model", String.class);
		String message = getAttributeValueAs("message", String.class);
		String system = getAttributeValueAs("system", String.class);
		Boolean useStreaming = getAttributeValueAs("stream", Boolean.class);
		if (useStreaming == null) {
			useStreaming = false;
		}

		JSONArray messages = buildOllamaMessages(system, message);
		JSONArray newChatlog = buildOllamaNewChatlog(messages, message);
		JSONObject payload = buildOllamaPayload(model, messages);

		// The thinking cap is enforced by cutting the stream short, so a capped
		// request has to be streamed even when the node is set to non-streaming.
		int thinkBudget = resolveThinkBudget();
		boolean streamRequest = useStreaming || thinkBudget > 0;

		try (LocalModelManager.Lease lease = LocalModelManager.get().acquireOllama(serverUrl, payload,
				() -> !getGraph().isRunning)) {
			LocalChatCompletionResult result;
			if (streamRequest) {
				OllamaStreamResult streamed = performOllamaStreamingChat(this, serverUrl, payload, newChatlog,
						thinkBudget);
				if (streamed.thinkBudgetExceeded) {
					streamed = finishAfterThinkBudget(serverUrl, model, messages, newChatlog, streamed);
				}
				result = streamed;
			} else {
				payload.put("stream", false);
				JSONObject response = postJson(serverUrl, "/api/chat", payload, "application/json");
				result = parseOllamaResponse(response);
				updateAssistantMessage(newChatlog, result.content);
			}

			setAttribute("streamOutput", result.content);
			setAttribute("finalOutput", result.content);
			setAttribute("reasoningOutput", result.reasoning);
			setAttribute("finalReasoning", result.reasoning);
			setAttribute("newChatlog", newChatlog);
			setAttribute("error", null);
		} catch (Exception e) {
			String errorMessage = "Error: " + e.getMessage();
			setAttribute("streamOutput", errorMessage);
			setAttribute("finalOutput", errorMessage);
			setAttribute("error", errorMessage);
			setAttribute("newChatlog", new JSONArray());
			e.printStackTrace();
		}
	}

	private JSONObject buildOllamaPayload(String model, JSONArray messages) {
		JSONObject payload = new JSONObject();
		payload.put("model", model);
		payload.put("messages", messages);

		JSONObject options = new JSONObject();
		Double temperature = getAttributeValueAs("temperature", Double.class);
		Integer maxTokens = getAttributeValueAs("maxTokens", Integer.class);
		Integer context = getAttributeValueAs("context", Integer.class);
		Double topP = getAttributeValueAs("topP", Double.class);
		Integer topK = getAttributeValueAs("topK", Integer.class);
		Double repeatPenalty = getAttributeValueAs("repeatPenalty", Double.class);
		Integer seed = getAttributeValueAs("seed", Integer.class);

		if (temperature != null) {
			options.put("temperature", temperature);
		}
		if (maxTokens != null) {
			options.put("num_predict", maxTokens);
		}
		int imageCount = countImages(messages);
		if (context != null) {
			int effectiveContext = context;
			if (imageCount > 0) {
				effectiveContext = Math.max(context, contextFloorForImages(imageCount));
				if (effectiveContext != context) {
					System.out.println("Raising num_ctx from " + context + " to " + effectiveContext + " for "
							+ imageCount + " image(s)");
				}
			}
			options.put("num_ctx", effectiveContext);
		}
		if (topP != null) {
			options.put("top_p", topP);
		}
		if (topK != null) {
			options.put("top_k", topK);
		}
		if (repeatPenalty != null) {
			options.put("repeat_penalty", repeatPenalty);
		}
		if (seed != null && seed > 0) {
			options.put("seed", seed);
		}
		copyOllamaStop(options);
		payload.put("options", options);

		JSONObject format = resolveOllamaFormat();
		if (format != null) {
			payload.put("format", format);
		}

		Boolean keepAlive = getAttributeValueAs("keep alive", Boolean.class);
		if (Boolean.FALSE.equals(keepAlive)) {
			payload.put("keep_alive", 0);
		}
		copyThink(payload);
		copyJsonAttribute("extraParams", payload, null);
		return payload;
	}

	private JSONArray buildOllamaMessages(String system, String message) {
		JSONArray messages = new JSONArray();
		if (system != null && !system.isEmpty()) {
			messages.put(new JSONObject().put("role", "system").put("content", system));
		}

		Object chatlogInput = getAttribute("chatlog").getValue();
		if (chatlogInput instanceof JSONArray) {
			appendMessages(messages, (JSONArray) chatlogInput);
		} else if (chatlogInput != null && !chatlogInput.toString().isBlank()) {
			try {
				appendMessages(messages, new JSONArray(chatlogInput.toString()));
			} catch (Exception e) {
				System.err.println("Error parsing chatlog: " + e.getMessage());
			}
		}

		if (message != null && !message.isBlank()) {
			appendOllamaUserMessages(messages, message, encodeOllamaImages());
		}
		return messages;
	}

	/**
	 * Ollama's chat templates expose a single vision slot per message, so several
	 * images stacked into one "images" array are merged into one perceived picture
	 * (the model reports fewer images than were sent). Give each image its own
	 * message and keep the prompt on a final message of its own.
	 */
	private void appendOllamaUserMessages(JSONArray messages, String message, JSONArray images) {
		if (images.length() <= 1) {
			JSONObject userMessage = new JSONObject().put("role", "user").put("content", message);
			if (images.length() == 1) {
				userMessage.put("images", images);
			}
			messages.put(userMessage);
			return;
		}

		for (int i = 0; i < images.length(); i++) {
			messages.put(new JSONObject().put("role", "user")
					.put("content", "Image " + (i + 1) + " of " + images.length() + ":")
					.put("images", new JSONArray().put(images.getString(i))));
		}
		messages.put(new JSONObject().put("role", "user").put("content", message));
	}

	private JSONArray buildOllamaNewChatlog(JSONArray messages, String message) {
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

	private JSONArray encodeOllamaImages() {
		JSONArray imageArray = new JSONArray();
		for (java.awt.image.BufferedImage image : readImages()) {
			try {
				imageArray.put(encodeImageToBase64Png(image));
			} catch (Exception e) {
				System.err.println("Error encoding image: " + e.getMessage());
			}
		}
		return imageArray;
	}

	private static int countImages(JSONArray messages) {
		int count = 0;
		for (int i = 0; i < messages.length(); i++) {
			JSONArray images = messages.getJSONObject(i).optJSONArray("images");
			if (images != null) {
				count += images.length();
			}
		}
		return count;
	}

	/**
	 * Ollama truncates prompts that overflow num_ctx, and each image costs roughly a
	 * thousand tokens, so a multi-image request silently loses its images at the
	 * default 4096 window. Raise the floor when images are attached.
	 */
	private static int contextFloorForImages(int imageCount) {
		return Math.min(MAX_IMAGE_CONTEXT, BASE_IMAGE_CONTEXT + imageCount * TOKENS_PER_IMAGE);
	}

	private JSONObject resolveOllamaFormat() {
		JSONObject format = readJsonAttribute("format");
		if (format != null) {
			return unwrapOpenAIJsonSchema(format);
		}

		JSONObject responseFormat = readJsonAttribute("responseFormat");
		if (responseFormat != null) {
			return unwrapOpenAIJsonSchema(responseFormat);
		}

		JSONObject jsonSchema = readJsonAttribute("jsonSchema");
		if (jsonSchema != null) {
			return jsonSchema.has("schema") ? jsonSchema.getJSONObject("schema") : jsonSchema;
		}
		return null;
	}

	private JSONObject unwrapOpenAIJsonSchema(JSONObject format) {
		if ("json_schema".equals(format.optString("type")) && format.has("json_schema")) {
			JSONObject jsonSchema = format.getJSONObject("json_schema");
			if (jsonSchema.has("schema")) {
				return jsonSchema.getJSONObject("schema");
			}
		}
		return format;
	}

	private void copyOllamaStop(JSONObject options) {
		Object stop = getAttribute("stop").getValue();
		if (stop instanceof JSONArray) {
			options.put("stop", stop);
		} else if (stop instanceof ArrayList) {
			options.put("stop", new JSONArray(stop));
		} else if (stop != null && !stop.toString().trim().isEmpty()) {
			JSONArray stopArray = new JSONArray();
			for (String value : stop.toString().replace("\\n", "\n").split(",")) {
				if (!value.isEmpty()) {
					stopArray.put(value.trim());
				}
			}
			options.put("stop", stopArray);
		}
	}

	private void copyThink(JSONObject payload) {
		Object think = getAttribute("think").getValue();
		if (think instanceof Boolean) {
			payload.put("think", ((Boolean) think).booleanValue());
		} else if (think != null && !think.toString().trim().isEmpty()) {
			String value = think.toString().trim();
			if ("off".equalsIgnoreCase(value)) {
				payload.put("think", false);
			} else if (!"on".equalsIgnoreCase(value)) {
				payload.put("think", value);
			}
		}
	}

	private int resolveThinkBudget() {
		Integer maxThinkTokens = getAttributeValueAs("maxThinkTokens", Integer.class);
		return maxThinkTokens == null || maxThinkTokens <= 0 ? 0 : maxThinkTokens;
	}

	/**
	 * Ollama has no server-side reasoning cap: num_predict covers thinking and the
	 * answer together, so a long chain of thought eats the whole output budget. Once
	 * the cap trips we drop the request and re-ask with thinking disabled, handing
	 * the truncated reasoning back so the model can answer from where it stopped.
	 */
	private OllamaStreamResult finishAfterThinkBudget(String serverUrl, String model, JSONArray messages,
			JSONArray newChatlog, OllamaStreamResult truncated) throws Exception {
		JSONArray followUpMessages = new JSONArray();
		appendMessages(followUpMessages, messages);
		followUpMessages.put(new JSONObject().put("role", "user")
				.put("content", "You already reasoned as follows, but hit your reasoning limit:\n\n"
						+ truncated.reasoning
						+ "\n\nDo not think any further. Give the final answer to the previous request now."));

		JSONObject payload = buildOllamaPayload(model, followUpMessages);
		payload.put("think", false);

		OllamaStreamResult result = performOllamaStreamingChat(this, serverUrl, payload, newChatlog, 0);
		result.reasoning = truncated.reasoning;
		setAttribute("reasoningOutput", result.reasoning);
		return result;
	}

	/**
	 * Ollama streams thinking as text, not tokens, so the cap is applied to a
	 * ~4-characters-per-token estimate of the thinking seen so far.
	 */
	private static int estimateTokens(int characters) {
		return (characters + 3) / 4;
	}

	private static OllamaStreamResult performOllamaStreamingChat(OmniChatNode node, String serverUrl,
			JSONObject payload, JSONArray currentChatlog, int thinkBudget) throws Exception {
		payload.put("stream", true);
		HttpURLConnection connection = openOllamaConnection(serverUrl, "/api/chat", "application/json");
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
		boolean thinkBudgetExceeded = false;

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
			String line;
			while ((line = reader.readLine()) != null) {
				line = line.trim();
				if (line.isEmpty()) {
					continue;
				}
				JSONObject chunk = new JSONObject(line);
				finalResponse = chunk;
				JSONObject message = chunk.optJSONObject("message");
				if (message != null) {
					String thinking = firstNonEmpty(message, "thinking", "reasoning_content", "reasoning");
					if (!thinking.isEmpty()) {
						reasoningContent.append(thinking);
						node.setAttribute("reasoningOutput", reasoningContent.toString());
						if (thinkBudget > 0 && estimateTokens(reasoningContent.length()) >= thinkBudget) {
							System.out.println("Reasoning budget of " + thinkBudget
									+ " token(s) reached, cutting thinking short");
							thinkBudgetExceeded = true;
							break;
						}
					}
					if (message.has("content") && !message.isNull("content")) {
						fullContent.append(message.getString("content"));
						updateStreamingOutputs(node, currentChatlog, assistantMessageIndex, fullContent.toString());
					}
				}
				if (chunk.optBoolean("done", false)) {
					break;
				}
			}
		} finally {
			connection.disconnect();
		}

		OllamaStreamResult result = new OllamaStreamResult();
		result.content = fullContent.toString();
		result.reasoning = reasoningContent.toString();
		result.finalResponse = finalResponse;
		result.thinkBudgetExceeded = thinkBudgetExceeded;
		return result;
	}

	private static class OllamaStreamResult extends LocalChatCompletionResult {
		boolean thinkBudgetExceeded;
	}

	private static LocalChatCompletionResult parseOllamaResponse(JSONObject response) {
		LocalChatCompletionResult result = new LocalChatCompletionResult();
		result.finalResponse = response;
		JSONObject message = response.optJSONObject("message");
		if (message == null) {
			return result;
		}
		result.content = message.has("content") && !message.isNull("content") ? message.getString("content") : "";
		result.reasoning = firstNonEmpty(message, "thinking", "reasoning_content", "reasoning");
		return result;
	}

	private static JSONObject postJson(String serverUrl, String endpoint, JSONObject payload, String accept)
			throws Exception {
		HttpURLConnection connection = openOllamaConnection(serverUrl, endpoint, accept);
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

	private static HttpURLConnection openOllamaConnection(String serverUrl, String endpoint, String accept)
			throws IOException {
		String url = serverUrl.replaceAll("/$", "") + endpoint;
		HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
		connection.setRequestMethod("POST");
		connection.setRequestProperty("Content-Type", "application/json");
		connection.setRequestProperty("Accept", accept);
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

	private static String normalizeProvider(String provider) {
		if (provider == null || provider.isBlank()) {
			return PROVIDER_OLLAMA;
		}
		String normalized = provider.trim().toLowerCase().replace("_", "").replace("-", "").replace(".", "");
		if ("lmstudio".equals(normalized) || "lm".equals(normalized)) {
			return PROVIDER_LMSTUDIO;
		}
		if ("llamacpp".equals(normalized) || "llamac".equals(normalized) || "llama".equals(normalized)) {
			return PROVIDER_LLAMACPP;
		}
		return PROVIDER_OLLAMA;
	}

	private static String defaultServerUrlFor(String provider) {
		if (PROVIDER_LMSTUDIO.equals(provider)) {
			return LMStudioChatNode.DEFAULT_SERVER_URL;
		}
		if (PROVIDER_LLAMACPP.equals(provider)) {
			return LlamaCppUtility.DEFAULT_HOST_URL;
		}
		return OllamaUtility.HOST_URL;
	}

	private static boolean isKnownDefaultServerUrl(String serverUrl) {
		String normalized = serverUrl.replaceAll("/$", "");
		return normalized.equals(OllamaUtility.HOST_URL.replaceAll("/$", ""))
				|| normalized.equals(LMStudioChatNode.DEFAULT_SERVER_URL.replaceAll("/$", ""))
				|| normalized.equals(LlamaCppUtility.DEFAULT_HOST_URL.replaceAll("/$", ""));
	}
}
