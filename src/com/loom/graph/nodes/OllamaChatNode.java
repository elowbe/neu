package com.loom.graph.nodes;

import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Base64;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.LoomSettings;
import com.loom.NumberConverter;
import com.loom.graph.Attribute;
import com.loom.graph.BaseOpenAICompatibleChatNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.localmodels.LocalModelManager;
import com.loom.ollama.OllamaUtility;

public class OllamaChatNode extends Node {
    {
        nodeDescription = "Calls the configured Ollama chat server with history, images, structured format, sampling, and context settings. Supports streaming and model thinking controls, publishes answer/reasoning separately, and can limit thinking tokens.";
    }

	public static final String MODEL_OPTION_SOURCE = "@{models}";

	public OllamaChatNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true)
				.setOptions(MODEL_OPTION_SOURCE).setOptionSource(MODEL_OPTION_SOURCE));
		addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "image(s)", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "streamOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finalOutput", IOState.OUTPUT, false));

		addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "stop", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "format", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "keep alive", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "seed", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "stream", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "think", IOState.INPUT, false));

		Attribute maxThinkTokens = new Attribute(this, Integer.class, "maxThinkTokens", IOState.INPUT, false);
		maxThinkTokens.setValue(0);
		addAttribute(maxThinkTokens);

		addAttribute(new Attribute(this, String.class, "reasoningOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finalReasoning", IOState.OUTPUT, false));

		getAttribute("keep alive").setValue(true);
		getAttribute("stream").setValue(false);

		Attribute temperature = new Attribute(this, Double.class, "temperature", IOState.INPUT, false);
		temperature.setValue(0.8);
		addAttribute(temperature);

		Attribute maxTokens = new Attribute(this, Integer.class, "maxTokens", IOState.INPUT, false);
		maxTokens.setValue(100);

		Attribute ctx = new Attribute(this, Integer.class, "context", IOState.INPUT, false);
		ctx.setValue(4096);
		addAttribute(ctx);
		addAttribute(maxTokens);
	}

	public static BufferedImage resizeImage(BufferedImage originalImage, int targetWidth, int targetHeight) {
		int originalWidth = originalImage.getWidth();
		int originalHeight = originalImage.getHeight();

		// Calculate the scaling factor to fit within target dimensions
		double widthRatio = (double) targetWidth / originalWidth;
		double heightRatio = (double) targetHeight / originalHeight;
		double scaleFactor = Math.min(widthRatio, heightRatio);

		// Calculate new dimensions
		int scaledWidth = (int) (originalWidth * scaleFactor);
		int scaledHeight = (int) (originalHeight * scaleFactor);

		// Create a new BufferedImage with the calculated dimensions
		Image scaledImage = originalImage.getScaledInstance(scaledWidth, scaledHeight, Image.SCALE_SMOOTH);
		BufferedImage resizedImage = new BufferedImage(scaledWidth, scaledHeight, BufferedImage.TYPE_INT_ARGB);

		// Draw the scaled image onto the new BufferedImage
		resizedImage.getGraphics().drawImage(scaledImage, 0, 0, null);

		return resizedImage;
	}

	/**
	 * Performs streaming chat completion with Ollama API
	 * 
	 * @param model          The model name to use
	 * @param messages       The conversation messages
	 * @param options        The generation options
	 * @param format         The response format (optional)
	 * @param keepAlive      Whether to keep the model alive
	 * @param currentChatlog The current chatlog to update during streaming
	 * @return ChatCompletionResult containing the response and metadata
	 * @throws Exception if the request fails
	 */
	public static ChatCompletionResult performStreamingChat(OllamaChatNode node, String model, JSONArray messages,
			JSONObject options, JSONObject format, boolean keepAlive, JSONArray currentChatlog, Object thinkInput)
			throws Exception {
		return performStreamingChat(node, model, messages, options, format, keepAlive, currentChatlog, thinkInput, 0);
	}

	private static OllamaStreamResult performStreamingChat(OllamaChatNode node, String model, JSONArray messages,
			JSONObject options, JSONObject format, boolean keepAlive, JSONArray currentChatlog, Object thinkInput,
			int thinkBudget) throws Exception {
		String ollamaUrl = LoomSettings.applyConfiguredOllamaUrl();

		// Prepare the request payload
		JSONObject payload = new JSONObject();
		payload.put("model", model);
		payload.put("messages", messages);
		payload.put("stream", true);

		// Top-level think parameter (boolean or level string)
		if (thinkInput != null) {
			if (thinkInput instanceof Boolean) {
				payload.put("think", ((Boolean) thinkInput).booleanValue());
			} else {
				String thinkStr = thinkInput.toString().toLowerCase().trim();
				
				if (thinkStr.isEmpty() == false) {
					if (thinkStr.equals("off") || thinkStr.equals("false")) {
						payload.put("think", false);
					} else if (thinkStr.equals("on")) {
						
					}else {
						payload.put("think", thinkStr);
					}
				}
			}
		}
		if (!keepAlive) {
			payload.put("keep_alive", 0);
		}

		if (options != null) {
			payload.put("options", options);
		}

		if (format != null) {
			payload.put("format", format);
		}

		// System.out.println("Streaming request payload: " + payload.toString(2));

		try (LocalModelManager.Lease lease = LocalModelManager.get().acquireOllama(ollamaUrl, payload,
				() -> node != null && !node.getGraph().isRunning)) {
			return sendStreamingChat(node, ollamaUrl, payload, currentChatlog, thinkBudget);
		}
	}

	private static OllamaStreamResult sendStreamingChat(OllamaChatNode node, String ollamaUrl, JSONObject payload,
			JSONArray currentChatlog, int thinkBudget) throws Exception {
		// Make the HTTP request
		URL url = new URL(ollamaUrl + "/api/chat");
		System.out.println("URL: " + url);
		HttpURLConnection connection = (HttpURLConnection) url.openConnection();
		connection.setRequestMethod("POST");
		connection.setRequestProperty("Content-Type", "application/json");
		connection.setRequestProperty("Accept", "application/json");
		connection.setDoOutput(true);
		connection.setDoInput(true);

		// Set timeouts to keep connection alive
		connection.setConnectTimeout(30000); // 30 seconds
		connection.setReadTimeout(300000); // 5 minutes for streaming

		// Disable automatic redirect handling
		connection.setInstanceFollowRedirects(false);

		// Send the request
		try (OutputStream os = connection.getOutputStream()) {
			byte[] input = payload.toString().getBytes("utf-8");
			os.write(input, 0, input.length);
			os.flush();
		}

		// Check response code first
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

		// Read the streaming response
		StringBuilder fullContent = new StringBuilder();
		StringBuilder reasoningContent = new StringBuilder();
		JSONObject finalResponse = null;
		boolean thinkBudgetExceeded = false;

		// Find the assistant message index in the chatlog to update
		int assistantMessageIndex = -1;
		for (int i = currentChatlog.length() - 1; i >= 0; i--) {
			JSONObject msg = currentChatlog.getJSONObject(i);
			if ("assistant".equals(msg.optString("role"))) {
				assistantMessageIndex = i;
				break;
			}
		}

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
			String line;
			while ((line = reader.readLine()) != null) {
				line = line.trim();
				if (line.isEmpty()) {
					continue;
				}

				// System.out.println("Received chunk: " + line);

				try {
					JSONObject chunk = new JSONObject(line);

					// Extract content from the message
					if (chunk.has("message")) {
						JSONObject message = chunk.getJSONObject("message");

						// Accumulate reasoning stream if present
						if (message.has("thinking")) {
							String thinking = message.optString("thinking", "");
							if (thinking != null && thinking.isEmpty() == false) {
								reasoningContent.append(thinking);
								if (node != null && node.hasAttribute("reasoningOutput")) {
									node.setAttribute("reasoningOutput", reasoningContent.toString());
								}
								if (thinkBudget > 0 && estimateTokens(reasoningContent.length()) >= thinkBudget) {
									System.out.println("Reasoning budget of " + thinkBudget
											+ " token(s) reached, cutting thinking short");
									thinkBudgetExceeded = true;
									break;
								}
							}
						}
						if (message.has("content")) {
							String content = message.getString("content");
							fullContent.append(content);

							// Update stream output
							if (node != null && node.hasAttribute("streamOutput")) {
								node.setAttribute("streamOutput", fullContent.toString());
							}

							// Update the assistant message in the chatlog during streaming
							if (node != null && assistantMessageIndex >= 0) {
								JSONObject assistantMsg = currentChatlog.getJSONObject(assistantMessageIndex);
								assistantMsg.put("content", fullContent.toString());
								currentChatlog.put(assistantMessageIndex, assistantMsg);
								node.setAttribute("newChatlog", currentChatlog);
							}

							// System.out.print(content); // Real-time output
						}
					}

					// Check if this is the final chunk
					if (chunk.optBoolean("done", false)) {
						finalResponse = chunk;
						System.out.println("\nStreaming completed.");
						break;
					}

				} catch (Exception e) {
					System.err.println("Error parsing streaming chunk: " + e.getMessage());
					System.err.println("Problematic line: " + line);
					// Continue reading other chunks
				}
			}
		} finally {
			connection.disconnect();
		}

		// Create result object
		OllamaStreamResult result = new OllamaStreamResult();
		result.content = fullContent.toString();
		result.reasoning = reasoningContent.toString();
		result.finalResponse = finalResponse;
		boolean serverTokenLimitReached = finalResponse != null
				&& "length".equalsIgnoreCase(finalResponse.optString("done_reason"));
		boolean reasoningEndedWithoutAnswer = !result.reasoning.isBlank() && result.content.isBlank();
		result.thinkBudgetExceeded = thinkBudgetExceeded || (thinkBudget > 0 && !result.reasoning.isBlank()
				&& (serverTokenLimitReached || reasoningEndedWithoutAnswer));
		if (result.thinkBudgetExceeded && !thinkBudgetExceeded) {
			System.out.println("Reasoning ended before a final answer; continuing with thinking disabled");
		}

		// Set final reasoning if accumulated
		if (node != null && node.hasAttribute("finalReasoning")) {
			node.setAttribute("finalReasoning", reasoningContent.toString());
		}

		return result;
	}

	private int resolveThinkBudget() {
		Integer maxThinkTokens = getAttributeValueAs("maxThinkTokens", Integer.class);
		return maxThinkTokens == null || maxThinkTokens <= 0 ? 0 : maxThinkTokens;
	}

	/**
	 * Ollama has no server-side reasoning cap, so stop the thinking stream when the
	 * local budget is reached and make a second request with thinking disabled. The
	 * capped reasoning is included so the model can immediately produce its answer.
	 */
	private OllamaStreamResult finishAfterThinkBudget(String model, JSONArray messages, JSONObject options,
			JSONObject format, boolean keepAlive, JSONArray currentChatlog, OllamaStreamResult truncated)
			throws Exception {
		JSONArray followUpMessages = new JSONArray(messages.toString());
		followUpMessages.put(new JSONObject().put("role", "user")
				.put("content", "You already reasoned as follows, but hit your reasoning limit:\n\n"
						+ truncated.reasoning
						+ "\n\nDo not think any further. Give the final answer to the previous request now."));

		OllamaStreamResult result = performStreamingChat(this, model, followUpMessages, options, format, keepAlive,
				currentChatlog, false, 0);
		result.reasoning = truncated.reasoning;
		setAttribute("reasoningOutput", result.reasoning);
		setAttribute("finalReasoning", result.reasoning);
		return result;
	}

	/** Ollama streams text rather than token counts, so use the same estimate as OmniChatNode. */
	private static int estimateTokens(int characters) {
		return (characters + 3) / 4;
	}

	private static class OllamaStreamResult extends ChatCompletionResult {
		String reasoning = "";
		boolean thinkBudgetExceeded;
	}

	@Override
	public void execute() {
		// A node may be invoked directly, without Graph.execute() applying settings.
		LoomSettings.applyConfiguredOllamaUrl();
		String model = (String) getAttribute("model").getValue().toString();
		String message = (String) getAttribute("message").getValue().toString();

		String system = (String) getAttribute("system").getValue().toString();
		Double temperature = getAttributeValueAs("temperature", Double.class);

		Integer maxTokens = getAttributeValueAs("maxTokens", Integer.class);
		Integer context = getAttributeValueAs("context", Integer.class);

		Object stop = getAttribute("stop").getValue();

		Object format = getAttributeValueAs("format", Object.class);
		Integer seed = getAttribute("seed") != null ? getAttributeValueAs("seed", Integer.class) : -1;
		Boolean useStreaming = getAttributeValueAs("stream", Boolean.class);
		Object thinkInput = getAttribute("think") != null ? getAttribute("think").getValue() : null;
		if (useStreaming == null) {
			useStreaming = true; // Default to streaming
		}
		int thinkBudget = resolveThinkBudget();
		boolean streamRequest = useStreaming || thinkBudget > 0;
		boolean keepAlive = Boolean.TRUE.equals(getAttributeValueAs("keep alive", Boolean.class));

		JSONObject formatObj = null;
		if (format != null && format.toString().isBlank() == false) {

			formatObj = new JSONObject(format.toString());
		}

		JSONObject options = new JSONObject();
		options.put("temperature", temperature);
		options.put("num_predict", maxTokens);
		if (context != null) {
			options.put("num_ctx", context);
		}
		System.out.println("context:"+ context);
		if (seed > 0) {
			options.put("seed", seed);
		}
		if (stop != null) {
			System.out.println("Stop -> "  + stop);
			if (stop instanceof String && stop.toString().isEmpty() == false) {
				String[] stops = stop.toString().replace("\\n", "\n").split(",");
				JSONArray arr = new JSONArray(stops);
				System.out.println("stops: " + arr.toString());
				options.put("stop", new JSONArray(stops));
			} else if (stop instanceof JSONArray) {
				options.put("stop", stop);
			} else if (stop instanceof ArrayList) {
				options.put("stop", new JSONArray(stop));
			}
		}
		// options.put("num_ctx", 128000 / 2);

		JSONArray chatlog = new JSONArray();
		Object chatlogInput = getAttribute("chatlog").getValue();
		if (chatlogInput instanceof JSONArray) {
			chatlog = (JSONArray) chatlogInput;
		} else if (chatlogInput instanceof String) {
			try {
				chatlog = new JSONArray((String) chatlogInput.toString());
			} catch (Exception e) {
				System.err.println("Error parsing chatlog string to JSONArray: " + e.getMessage());
			}
		}

		Object imagesInput = getAttribute("image(s)").getValue();

		// Accepts a single image, lists/arrays/JSONArrays (nested too), and base64,
		// data-URL, file path or byte[] elements.
		ArrayList<BufferedImage> images = new ArrayList<>();
		BaseOpenAICompatibleChatNode.collectImages(imagesInput, images, 0);
		if (images.isEmpty() && imagesInput != null) {
			System.err.println("image(s) input of type " + imagesInput.getClass().getName()
					+ " produced no usable images; nothing will be sent to the model");
		}

		JSONArray messages = new JSONArray();

		// Add system message if provided
		if (system != null && !system.isEmpty()) {
			messages.put(new JSONObject().put("role", "system").put("content", system));
		}

		// Add previous chat messages if provided
		for (int i = 0; i < chatlog.length(); i++) {
			messages.put(chatlog.getJSONObject(i));
		}

		// Initialize the new chatlog with existing messages
		JSONArray newChatlog = new JSONArray(chatlog.toString());

		JSONObject userMessage = null;
		if (message.isBlank() == false) {
			// Create the new user message
			userMessage = new JSONObject().put("role", "user").put("content", message);

			// Add images to the user message if provided
			if (!images.isEmpty()) {
				JSONArray imageArray = new JSONArray();
				for (BufferedImage image : images) {
					try {
						image = resizeImage(image, 1120, 1120);
						ByteArrayOutputStream baos = new ByteArrayOutputStream();
						ImageIO.write(image, "png", baos);
						byte[] imageBytes = baos.toByteArray();
						String base64Image = Base64.getEncoder().encodeToString(imageBytes);
						imageArray.put(base64Image);
					} catch (Exception e) {
						System.err.println("Error encoding image: " + e.getMessage());
					}
				}
				userMessage.put("images", imageArray);
			}

			// Add the user message to both the messages array and newChatlog
			messages.put(userMessage);
			newChatlog.put(userMessage);

			// Add an initial empty assistant message to the chatlog for streaming updates
			JSONObject assistantMessage = new JSONObject().put("role", "assistant").put("content", "");
			newChatlog.put(assistantMessage);

			// Update the newChatlog attribute with user message and empty assistant message
			setAttribute("newChatlog", newChatlog);
		}

		try {
			String aiMessage;

			if (streamRequest) {
				// Use streaming chat completion with chatlog updates
				OllamaStreamResult result = performStreamingChat(this, model, messages, options, formatObj, keepAlive,
						newChatlog, thinkInput, thinkBudget);
				if (result.thinkBudgetExceeded) {
					result = finishAfterThinkBudget(model, messages, options, formatObj, keepAlive, newChatlog, result);
				}
				aiMessage = result.content;
			} else {
				// Fall back to non-streaming for backward compatibility
				JSONObject response = OllamaUtility.generateChatCompletion(model, messages, null, options, formatObj,
						keepAlive, thinkInput);
				aiMessage = response.getJSONObject("message").getString("content");
				// Capture non-streaming reasoning if present
				if (response.has("message")) {
					JSONObject msg = response.getJSONObject("message");
					String thinking = msg.optString("thinking", "");
					if (thinking != null && thinking.isEmpty() == false) {
						setAttribute("reasoningOutput", thinking);
						setAttribute("finalReasoning", thinking);
					}
				}

				// Update chatlog for non-streaming case
				if (userMessage != null) {
					// User message already added above
				}
				// Update the assistant message with final content
				JSONObject assistantMsg = newChatlog.getJSONObject(newChatlog.length() - 1);
				assistantMsg.put("content", aiMessage);
				newChatlog.put(newChatlog.length() - 1, assistantMsg);
				setAttribute("newChatlog", newChatlog);
			}

			setAttribute("streamOutput", aiMessage);
			setAttribute("finalOutput", aiMessage);

		} catch (Exception e) {
			setAttribute("error", "Error: " + e.getMessage());
			setAttribute("newChatlog", new JSONArray());
			e.printStackTrace();
		}
	}
}
