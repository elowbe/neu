package com.loom.graph;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;

import javax.imageio.ImageIO;
import javax.swing.ImageIcon;

import org.json.JSONArray;
import org.json.JSONObject;
import com.loom.localmodels.LocalModelManager;

/**
 * Shared implementation for OpenAI-compatible chat completion servers.
 */
public abstract class BaseOpenAICompatibleChatNode extends Node {
    {
        nodeDescription = "Base client for OpenAI-compatible chat-completions servers. Sends messages, history, optional images, sampling settings, and structured-output constraints; supports streaming and exposes answer, reasoning, updated history, usage, and finish reason.";
    }

	private final String defaultServerUrl;

	protected BaseOpenAICompatibleChatNode(Graph graph, String defaultServerUrl) {
		super(graph);
		this.defaultServerUrl = defaultServerUrl;

		Attribute serverUrl = new Attribute(this, String.class, "serverUrl", IOState.INPUT, false);
		serverUrl.setValue(defaultServerUrl);
		addAttribute(serverUrl);

		addAttribute(new Attribute(this, String.class, "apiKey", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "image(s)", IOState.INPUT, false));

		addAttribute(new Attribute(this, String.class, "streamOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finalOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "reasoningOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finalReasoning", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "usage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finishReason", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));

		addAttribute(new Attribute(this, JSONArray.class, "stop", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "responseFormat", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "format", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "jsonSchema", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "extraParams", IOState.INPUT, false));

		Attribute jsonSchemaName = new Attribute(this, String.class, "jsonSchemaName", IOState.INPUT, false);
		jsonSchemaName.setValue("structured_response");
		addAttribute(jsonSchemaName);

		Attribute strictJsonSchema = new Attribute(this, Boolean.class, "strictJsonSchema", IOState.INPUT, false);
		strictJsonSchema.setValue(true);
		addAttribute(strictJsonSchema);

		Attribute extractThinkTags = new Attribute(this, Boolean.class, "extractThinkTags", IOState.INPUT, false);
		extractThinkTags.setValue(true);
		addAttribute(extractThinkTags);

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

		addAttribute(new Attribute(this, Integer.class, "seed", IOState.INPUT, false));
	}

	@Override
	public void execute() {
		String serverUrl = getAttributeValueAs("serverUrl", String.class);
		if (serverUrl == null || serverUrl.isBlank()) {
			serverUrl = defaultServerUrl;
		}

		String apiKey = getAttributeValueAs("apiKey", String.class);
		String model = getAttributeValueAs("model", String.class);
		String message = getAttributeValueAs("message", String.class);
		String system = getAttributeValueAs("system", String.class);
		Boolean useStreaming = getAttributeValueAs("stream", Boolean.class);
		if (useStreaming == null) {
			useStreaming = false;
		}

		JSONObject payload = buildPayload(model);
		JSONArray messages = buildMessages(system, message);
		JSONArray newChatlog = buildNewChatlog(messages, message);

		String backend = localModelBackend();
		try (LocalModelManager.Lease lease = backend == null ? null
				: LocalModelManager.get().acquire(backend, serverUrl, apiKey, model, () -> !getGraph().isRunning)) {
			LocalChatCompletionResult result = complete(serverUrl, apiKey, messages, payload, newChatlog, useStreaming);

			setAttribute("streamOutput", result.content);
			setAttribute("finalOutput", result.content);
			setAttribute("finalReasoning", result.reasoning);
			setAttribute("reasoningOutput", result.reasoning);
			if (result.finishReason != null) {
				setAttribute("finishReason", result.finishReason);
			}
			if (result.usage != null) {
				setAttribute("usage", result.usage);
			}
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

	protected LocalChatCompletionResult complete(String serverUrl, String apiKey, JSONArray messages,
			JSONObject payload, JSONArray newChatlog, boolean stream) throws Exception {
		if (stream) return performStreamingChat(this, serverUrl, apiKey, messages, payload, newChatlog);
		payload.put("messages", messages);
		LocalChatCompletionResult result = parseNonStreamingResponseForNode(generateChatCompletion(serverUrl, apiKey, payload));
		updateAssistantMessage(newChatlog, result.content);
		return result;
	}

	/** The local server this node talks to, or null when it isn't one Neu manages. */
	protected String localModelBackend() {
		return null;
	}

	public static LocalChatCompletionResult performStreamingChat(BaseOpenAICompatibleChatNode node, String serverUrl,
			String apiKey, JSONArray messages, JSONObject payload, JSONArray currentChatlog) throws Exception {
		payload.put("messages", messages);
		payload.put("stream", true);

		HttpURLConnection connection = openConnection(serverUrl, "/v1/chat/completions", "POST", apiKey,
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
		String finishReason = null;
		JSONObject usage = null;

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
					if (chunk.has("usage") && !chunk.isNull("usage")) {
						usage = chunk.getJSONObject("usage");
					}

					JSONArray choices = chunk.optJSONArray("choices");
					if (choices == null || choices.length() == 0) {
						continue;
					}
					JSONObject choice = choices.getJSONObject(0);
					if (choice.has("finish_reason") && !choice.isNull("finish_reason")) {
						finishReason = choice.getString("finish_reason");
					}
					JSONObject delta = choice.optJSONObject("delta");
					if (delta == null) {
						continue;
					}

					appendReasoning(node, reasoningContent, delta);
					if (delta.has("content") && !delta.isNull("content")) {
						fullContent.append(delta.getString("content"));
						updateStreamingOutputs(node, currentChatlog, assistantMessageIndex, fullContent.toString());
					}
				} catch (Exception e) {
					System.err.println("Error parsing OpenAI-compatible streaming chunk: " + e.getMessage());
				}
			}
		} finally {
			connection.disconnect();
		}

		ThinkExtraction extraction = node != null && node.shouldExtractThinkTags() ? extractThinkBlocks(fullContent.toString())
				: new ThinkExtraction(fullContent.toString(), "");
		String content = extraction.content;
		if (reasoningContent.length() == 0 && !extraction.reasoning.isEmpty()) {
			reasoningContent.append(extraction.reasoning);
		}
		updateStreamingOutputs(node, currentChatlog, assistantMessageIndex, content);

		LocalChatCompletionResult result = new LocalChatCompletionResult();
		result.content = content;
		result.reasoning = reasoningContent.toString();
		result.finishReason = finishReason;
		result.usage = usage;
		result.finalResponse = finalResponse;
		return result;
	}

	public static JSONObject generateChatCompletion(String serverUrl, String apiKey, JSONObject payload)
			throws Exception {
		payload.put("stream", false);

		HttpURLConnection connection = openConnection(serverUrl, "/v1/chat/completions", "POST", apiKey,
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

	protected JSONObject buildPayload(String model) {
		JSONObject payload = new JSONObject();
		payload.put("model", model != null && !model.isBlank() ? model : "local-model");

		Double temperature = getAttributeValueAs("temperature", Double.class);
		Integer maxTokens = getAttributeValueAs("maxTokens", Integer.class);
		Double topP = getAttributeValueAs("topP", Double.class);
		Integer topK = getAttributeValueAs("topK", Integer.class);
		Integer seed = getAttributeValueAs("seed", Integer.class);

		if (temperature != null) {
			payload.put("temperature", temperature);
		}
		if (maxTokens != null) {
			payload.put(getMaxTokensPayloadKey(), maxTokens);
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

		copyStop(payload);
		JSONObject responseFormat = resolveResponseFormat();
		if (responseFormat != null) {
			payload.put("response_format", responseFormat);
		}
		addProviderPayloadOptions(payload);
		copyJsonAttribute("extraParams", payload, null);
		return payload;
	}

	protected String getMaxTokensPayloadKey() {
		return "max_tokens";
	}

	protected void addProviderPayloadOptions(JSONObject payload) {
	}

	protected JSONArray buildMessages(String system, String message) {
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
			messages.put(buildUserMessage(message));
		}
		return messages;
	}

	protected JSONObject buildUserMessage(String message) {
		ArrayList<BufferedImage> images = readImages();
		if (images.isEmpty()) {
			return new JSONObject().put("role", "user").put("content", message);
		}

		JSONArray content = new JSONArray();
		content.put(new JSONObject().put("type", "text").put("text", message));
		for (BufferedImage image : images) {
			try {
				content.put(new JSONObject().put("type", "image_url").put("image_url",
						new JSONObject().put("url", "data:image/png;base64," + encodeImageToBase64Png(image))));
			} catch (Exception e) {
				System.err.println("Error encoding image: " + e.getMessage());
			}
		}
		return new JSONObject().put("role", "user").put("content", content);
	}

	/**
	 * Collects every image reachable from the "image(s)" input. Accepts a single
	 * image, any collection or array (including nested ones and JSONArrays), and
	 * elements given as images, raw bytes, files or base64/data-URL strings.
	 */
	protected ArrayList<BufferedImage> readImages() {
		ArrayList<BufferedImage> images = new ArrayList<>();
		Object imagesInput = getAttribute("image(s)").getValue();
		collectImages(imagesInput, images, 0);
		if (images.isEmpty() && imagesInput != null) {
			System.err.println("image(s) input of type " + imagesInput.getClass().getName()
					+ " produced no usable images; nothing will be sent to the model");
		}
		return images;
	}

	public static void collectImages(Object input, ArrayList<BufferedImage> images, int depth) {
		if (input == null || JSONObject.NULL.equals(input) || depth > 4) {
			return;
		}
		if (input instanceof BufferedImage) {
			images.add((BufferedImage) input);
		} else if (input instanceof Image) {
			BufferedImage buffered = toBufferedImage((Image) input);
			if (buffered != null) {
				images.add(buffered);
			}
		} else if (input instanceof byte[]) {
			decodeImageBytes((byte[]) input, images);
		} else if (input instanceof JSONArray) {
			JSONArray array = (JSONArray) input;
			for (int i = 0; i < array.length(); i++) {
				collectImages(array.opt(i), images, depth + 1);
			}
		} else if (input instanceof Iterable) {
			for (Object item : (Iterable<?>) input) {
				collectImages(item, images, depth + 1);
			}
		} else if (input.getClass().isArray()) {
			int length = java.lang.reflect.Array.getLength(input);
			for (int i = 0; i < length; i++) {
				collectImages(java.lang.reflect.Array.get(input, i), images, depth + 1);
			}
		} else if (input instanceof File) {
			decodeImageFile((File) input, images);
		} else if (input instanceof Path) {
			decodeImageFile(((Path) input).toFile(), images);
		} else if (input instanceof CharSequence) {
			decodeImageString(input.toString(), images);
		} else {
			System.err.println("Unsupported image input type: " + input.getClass().getName());
		}
	}

	private static void decodeImageString(String value, ArrayList<BufferedImage> images) {
		String data = value.trim();
		if (data.isEmpty()) {
			return;
		}
		if (data.startsWith("data:")) {
			int comma = data.indexOf(',');
			if (comma < 0) {
				System.err.println("Error decoding image: malformed data URL");
				return;
			}
			data = data.substring(comma + 1);
		} else {
			File file = new File(data);
			if (file.isFile()) {
				decodeImageFile(file, images);
				return;
			}
		}
		try {
			decodeImageBytes(Base64.getDecoder().decode(data.replaceAll("\\s", "")), images);
		} catch (IllegalArgumentException e) {
			System.err.println("Error decoding image: string is neither a readable file path nor base64 data");
		}
	}

	private static void decodeImageFile(File file, ArrayList<BufferedImage> images) {
		try {
			BufferedImage image = ImageIO.read(file);
			if (image == null) {
				System.err.println("Error decoding image file (unsupported format): " + file.getAbsolutePath());
			} else {
				images.add(image);
			}
		} catch (Exception e) {
			System.err.println("Error reading image file " + file.getAbsolutePath() + ": " + e.getMessage());
		}
	}

	private static void decodeImageBytes(byte[] data, ArrayList<BufferedImage> images) {
		if (data == null || data.length == 0) {
			return;
		}
		try {
			BufferedImage image = ImageIO.read(new ByteArrayInputStream(data));
			if (image == null) {
				System.err.println("Error decoding image bytes: unsupported format");
			} else {
				images.add(image);
			}
		} catch (Exception e) {
			System.err.println("Error decoding image bytes: " + e.getMessage());
		}
	}

	protected static BufferedImage toBufferedImage(Image image) {
		if (image instanceof BufferedImage) {
			return (BufferedImage) image;
		}
		Image loaded = new ImageIcon(image).getImage();
		int width = loaded.getWidth(null);
		int height = loaded.getHeight(null);
		if (width <= 0 || height <= 0) {
			System.err.println("Error converting image: unknown dimensions");
			return null;
		}
		BufferedImage buffered = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = buffered.createGraphics();
		graphics.setColor(Color.WHITE);
		graphics.fillRect(0, 0, width, height);
		graphics.drawImage(loaded, 0, 0, null);
		graphics.dispose();
		return buffered;
	}

	/**
	 * Resizes and PNG-encodes an image for transport. Throws instead of returning
	 * empty data so a broken image is reported rather than silently sent as an
	 * unreadable payload.
	 */
	protected static String encodeImageToBase64Png(BufferedImage image) throws IOException {
		BufferedImage resized = resizeImage(image, 1120, 1120);
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		if (!ImageIO.write(resized, "png", baos)) {
			throw new IOException("no PNG writer available for image type " + resized.getType());
		}
		byte[] bytes = baos.toByteArray();
		if (bytes.length == 0) {
			throw new IOException("PNG encoding produced no data");
		}
		return Base64.getEncoder().encodeToString(bytes);
	}

	protected JSONArray buildNewChatlog(JSONArray messages, String message) {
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

	protected void copyStop(JSONObject payload) {
		Object stop = getAttribute("stop").getValue();
		if (stop instanceof JSONArray) {
			payload.put("stop", stop);
		} else if (stop instanceof ArrayList) {
			payload.put("stop", new JSONArray(stop));
		} else if (stop != null && !stop.toString().trim().isEmpty()) {
			JSONArray stopArray = new JSONArray();
			for (String value : stop.toString().replace("\\n", "\n").split(",")) {
				if (!value.isEmpty()) {
					stopArray.put(value.trim());
				}
			}
			payload.put("stop", stopArray);
		}
	}

	protected JSONObject resolveResponseFormat() {
		JSONObject explicitResponseFormat = readJsonAttribute("responseFormat");
		if (explicitResponseFormat != null) {
			return explicitResponseFormat;
		}

		JSONObject format = readJsonAttribute("format");
		if (format != null) {
			return normalizeSchemaFormat(format);
		}

		JSONObject jsonSchema = readJsonAttribute("jsonSchema");
		if (jsonSchema != null) {
			return wrapJsonSchema(jsonSchema);
		}
		return null;
	}

	protected JSONObject normalizeSchemaFormat(JSONObject format) {
		if (format.has("type")) {
			return format;
		}
		if (format.has("schema")) {
			return wrapJsonSchema(format);
		}
		return wrapJsonSchema(format);
	}

	protected JSONObject wrapJsonSchema(JSONObject schemaOrWrapper) {
		JSONObject jsonSchema = new JSONObject();
		String schemaName = getAttributeValueAs("jsonSchemaName", String.class);
		if (schemaName == null || schemaName.isBlank()) {
			schemaName = "structured_response";
		}
		jsonSchema.put("name", schemaName);

		Boolean strict = getAttributeValueAs("strictJsonSchema", Boolean.class);
		if (strict != null) {
			jsonSchema.put("strict", strict);
		}

		if (schemaOrWrapper.has("schema")) {
			for (String key : schemaOrWrapper.keySet()) {
				jsonSchema.put(key, schemaOrWrapper.get(key));
			}
			if (!jsonSchema.has("name")) {
				jsonSchema.put("name", schemaName);
			}
		} else {
			jsonSchema.put("schema", schemaOrWrapper);
		}

		return new JSONObject().put("type", "json_schema").put("json_schema", jsonSchema);
	}

	protected void copyJsonAttribute(String attributeName, JSONObject payload, String payloadKey) {
		JSONObject json = readJsonAttribute(attributeName);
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

	protected JSONObject readJsonAttribute(String attributeName) {
		Object value = getAttribute(attributeName).getValue();
		if (value instanceof JSONObject) {
			return (JSONObject) value;
		}
		if (value != null && !value.toString().isBlank()) {
			try {
				return new JSONObject(value.toString());
			} catch (Exception e) {
				System.err.println("Error parsing " + attributeName + ": " + e.getMessage());
			}
		}
		return null;
	}

	protected boolean shouldExtractThinkTags() {
		Boolean extractThinkTags = getAttributeValueAs("extractThinkTags", Boolean.class);
		return extractThinkTags == null || extractThinkTags.booleanValue();
	}

	protected static LocalChatCompletionResult parseNonStreamingResponse(JSONObject response) {
		LocalChatCompletionResult result = new LocalChatCompletionResult();
		result.finalResponse = response;
		if (response.has("usage") && !response.isNull("usage")) {
			result.usage = response.getJSONObject("usage");
		}

		JSONArray choices = response.optJSONArray("choices");
		if (choices == null || choices.length() == 0) {
			return result;
		}

		JSONObject choice = choices.getJSONObject(0);
		if (choice.has("finish_reason") && !choice.isNull("finish_reason")) {
			result.finishReason = choice.getString("finish_reason");
		}

		JSONObject message = choice.optJSONObject("message");
		if (message == null) {
			return result;
		}

		result.content = message.has("content") && !message.isNull("content") ? message.getString("content") : "";
		result.reasoning = firstNonEmpty(message, "reasoning_content", "reasoning", "thinking");
		return result;
	}

	protected LocalChatCompletionResult parseNonStreamingResponseForNode(JSONObject response) {
		LocalChatCompletionResult result = parseNonStreamingResponse(response);
		if (shouldExtractThinkTags()) {
			ThinkExtraction extraction = extractThinkBlocks(result.content);
			result.content = extraction.content;
			if (result.reasoning.isEmpty()) {
				result.reasoning = extraction.reasoning;
			}
		}
		return result;
	}

	protected void updateAssistantMessage(JSONArray newChatlog, String content) {
		if (newChatlog.length() == 0) {
			return;
		}
		JSONObject assistantMsg = newChatlog.getJSONObject(newChatlog.length() - 1);
		if ("assistant".equals(assistantMsg.optString("role"))) {
			assistantMsg.put("content", content);
			newChatlog.put(newChatlog.length() - 1, assistantMsg);
			setAttribute("newChatlog", newChatlog);
		}
	}

	protected static void appendMessages(JSONArray destination, JSONArray source) {
		for (int i = 0; i < source.length(); i++) {
			destination.put(source.getJSONObject(i));
		}
	}

	protected static void updateStreamingOutputs(BaseOpenAICompatibleChatNode node, JSONArray currentChatlog,
			int assistantMessageIndex, String content) {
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

	private static void appendReasoning(BaseOpenAICompatibleChatNode node, StringBuilder reasoningContent,
			JSONObject delta) {
		String reasoning = firstNonEmpty(delta, "reasoning_content", "reasoning", "thinking");
		if (!reasoning.isEmpty()) {
			reasoningContent.append(reasoning);
			if (node != null && node.hasAttribute("reasoningOutput")) {
				node.setAttribute("reasoningOutput", reasoningContent.toString());
			}
		}
	}

	protected static String firstNonEmpty(JSONObject object, String... keys) {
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

	protected static ThinkExtraction extractThinkBlocks(String content) {
		ThinkExtraction extraction = new ThinkExtraction();
		if (content == null || content.isEmpty()) {
			return extraction;
		}

		int start = content.indexOf("<think>");
		int end = content.indexOf("</think>");
		if (start >= 0 && end > start) {
			int reasoningStart = start + "<think>".length();
			extraction.reasoning = content.substring(reasoningStart, end).trim();
			extraction.content = (content.substring(0, start) + content.substring(end + "</think>".length())).trim();
		} else {
			extraction.content = content;
		}
		return extraction;
	}

	protected static int findAssistantMessageIndex(JSONArray chatlog) {
		for (int i = chatlog.length() - 1; i >= 0; i--) {
			if ("assistant".equals(chatlog.getJSONObject(i).optString("role"))) {
				return i;
			}
		}
		return -1;
	}

	private static HttpURLConnection openConnection(String serverUrl, String endpoint, String method, String apiKey,
			String accept) throws IOException {
		String url = serverUrl.replaceAll("/$", "") + endpoint;
		HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
		connection.setRequestMethod(method);
		connection.setRequestProperty("Content-Type", "application/json");
		connection.setRequestProperty("Accept", accept);
		if (apiKey != null && !apiKey.isBlank()) {
			connection.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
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

	/**
	 * Scales an image to fit the target box. The result is opaque RGB composited on
	 * white: vision models receive flattened pixels rather than an alpha channel
	 * that image preprocessors resolve inconsistently.
	 */
	protected static BufferedImage resizeImage(BufferedImage originalImage, int targetWidth, int targetHeight) {
		int originalWidth = originalImage.getWidth();
		int originalHeight = originalImage.getHeight();
		double widthRatio = (double) targetWidth / originalWidth;
		double heightRatio = (double) targetHeight / originalHeight;
		double scaleFactor = Math.min(widthRatio, heightRatio);
		int scaledWidth = Math.max(1, (int) Math.round(originalWidth * scaleFactor));
		int scaledHeight = Math.max(1, (int) Math.round(originalHeight * scaleFactor));

		BufferedImage resizedImage = new BufferedImage(scaledWidth, scaledHeight, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = resizedImage.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
					RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			graphics.setColor(Color.WHITE);
			graphics.fillRect(0, 0, scaledWidth, scaledHeight);
			graphics.drawImage(originalImage, 0, 0, scaledWidth, scaledHeight, null);
		} finally {
			graphics.dispose();
		}
		return resizedImage;
	}

	public static class LocalChatCompletionResult {
		public String content = "";
		public String reasoning = "";
		public String finishReason;
		public JSONObject usage;
		public JSONObject finalResponse;
	}

	protected static class ThinkExtraction {
		public String content = "";
		public String reasoning = "";

		public ThinkExtraction() {
		}

		public ThinkExtraction(String content, String reasoning) {
			this.content = content;
			this.reasoning = reasoning;
		}
	}
}
