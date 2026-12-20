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

import com.loom.NumberConverter;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.localmodels.LocalModelManager;
import com.loom.ollama.OllamaUtility;

@Deprecated
public class OllamaChatCompletionNode extends Node {
    {
        nodeDescription = "Calls Ollama chat with a message, history, optional images, formatting and sampling settings; publishes assistant text and updated history with optional streaming.";
    }


	public OllamaChatCompletionNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "image(s)", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "aiMessage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "finalOutput", IOState.OUTPUT, false));

		addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "stop", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "format", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "keep alive", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "seed", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "stream", IOState.INPUT, false));

		getAttribute("keep alive").setValue(true);
		getAttribute("stream").setValue(false);

		Attribute temperature = new Attribute(this, Double.class, "temperature", IOState.INPUT, false);
		temperature.setValue(0.8);
		addAttribute(temperature);

		Attribute maxTokens = new Attribute(this, Integer.class, "maxTokens", IOState.INPUT, false);
		maxTokens.setValue(100);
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
	 * @param model The model name to use
	 * @param messages The conversation messages
	 * @param options The generation options
	 * @param format The response format (optional)
	 * @param keepAlive Whether to keep the model alive
	 * @return ChatCompletionResult containing the response and metadata
	 * @throws Exception if the request fails
	 */
	public static ChatCompletionResult performStreamingChat(OllamaChatCompletionNode node, String model, JSONArray messages, 
			JSONObject options, JSONObject format, boolean keepAlive) throws Exception {
		
		// Prepare the request payload
		JSONObject payload = new JSONObject();
		payload.put("model", model);
		payload.put("messages", messages);
		payload.put("stream", true);
		
		if (keepAlive) {
			//payload.put("keep_alive", keepAlive);
		}
		
		if (options != null) {
			payload.put("options", options);
		}
		
		if (format != null) {
			payload.put("format", format);
		}

		System.out.println("Streaming request payload: " + payload.toString(2));

		try (LocalModelManager.Lease lease = LocalModelManager.get().acquireOllama(OllamaUtility.HOST_URL, payload,
				() -> !node.getGraph().isRunning)) {
			return sendStreamingChat(node, payload);
		}
	}

	private static ChatCompletionResult sendStreamingChat(OllamaChatCompletionNode node, JSONObject payload)
			throws Exception {
		// Make the HTTP request
		System.out.println(OllamaUtility.HOST_URL + "/api/chat");
		URL url = new URL(OllamaUtility.HOST_URL + "/api/chat");
		HttpURLConnection connection = (HttpURLConnection) url.openConnection();
		connection.setRequestMethod("POST");
		connection.setRequestProperty("Content-Type", "application/json");
		connection.setRequestProperty("Accept", "application/json");
		connection.setDoOutput(true);
		connection.setDoInput(true);
		
		// Set timeouts to keep connection alive
		connection.setConnectTimeout(30000); // 30 seconds
		connection.setReadTimeout(300000);   // 5 minutes for streaming
		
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
			try (BufferedReader errorReader = new BufferedReader(new InputStreamReader(connection.getErrorStream(), "utf-8"))) {
				String line;
				StringBuilder errorBuilder = new StringBuilder();
				while ((line = errorReader.readLine()) != null) {
					errorBuilder.append(line).append("\n");
				}
				errorResponse = errorBuilder.toString();
			} catch (Exception e) {
				// Ignore error reading error stream
			}
			throw new IOException("HTTP " + responseCode + ": " + connection.getResponseMessage() + 
								  (errorResponse.isEmpty() ? "" : "\nError details: " + errorResponse));
		}

		// Read the streaming response
		StringBuilder fullContent = new StringBuilder();
		JSONObject finalResponse = null;
		
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
			String line;
			while ((line = reader.readLine()) != null) {
				if(node.getGraph().isRunning == false) {
					reader.close();
					break;
				}
				line = line.trim();
				if (line.isEmpty()) {
					continue;
				}
				
				//System.out.println("Received chunk: " + line);
				
				try {
					JSONObject chunk = new JSONObject(line);
					
					// Extract content from the message
					if (chunk.has("message")) {
						JSONObject message = chunk.getJSONObject("message");
						if (message.has("content")) {
							String content = message.getString("content");
							fullContent.append(content);
							node.setAttribute("aiMessage", fullContent);
							//System.out.print(content); // Real-time output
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
		ChatCompletionResult result = new ChatCompletionResult();
		result.content = fullContent.toString();
		result.finalResponse = finalResponse;
		
		return result;
	}

	/**
	 * Helper class to hold chat completion results
	 */
	public static class ChatCompletionResult {
		public String content;
		public JSONObject finalResponse;
	}

	@Override
	public void execute() {
		String model = (String) getAttribute("model").getValue().toString();
		String message = (String) getAttribute("message").getValue().toString();

		String system = (String) getAttribute("system").getValue().toString();
		Double temperature = NumberConverter.toDouble((Number) getAttribute("temperature").getValue());

		Integer maxTokens = NumberConverter.toInteger((Number) getAttribute("maxTokens").getValue());

		Object stop = getAttribute("stop").getValue();

		Object format = getAttributeValueAs("format", Object.class);
		Integer seed = getAttribute("seed") != null ? getAttributeValueAs("seed", Integer.class) : -1;
		Boolean useStreaming = getAttributeValueAs("stream", Boolean.class);
		if (useStreaming == null) {
			useStreaming = true; // Default to streaming
		}
		
		JSONObject formatObj = null;
		if (format != null) {
			formatObj = new JSONObject(format.toString());
		}

		JSONObject options = new JSONObject();
		options.put("temperature", temperature);
		options.put("num_predict", maxTokens);

		if (seed > 0) {
			options.put("seed", seed);
		}
		
		if (stop != null) {
			
			if (stop instanceof String && stop.toString().trim().isEmpty() == false) {
				String[] stops = stop.toString().replace("\\n", "\n").split(",");
				JSONArray arr = new JSONArray(stops);
				System.out.println("stops: " + arr.toString());
				options.put("stop", arr);
			} else if (stop instanceof JSONArray) {
				options.put("stop", stop);
			} else if (stop instanceof ArrayList) {
				options.put("stop", new JSONArray(stop));
			}
		}
		options.put("num_ctx", 128000);
		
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

		ArrayList<BufferedImage> images = new ArrayList<>();
		if (imagesInput instanceof BufferedImage) {
			images.add((BufferedImage) imagesInput);
		} else if (imagesInput instanceof ArrayList) {
			images = (ArrayList<BufferedImage>) imagesInput;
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

			// Add the user message to the messages array
			messages.put(userMessage);
		}

		try {
			String aiMessage;
			
			if (useStreaming) {
				// Use streaming chat completion
				ChatCompletionResult result = performStreamingChat(this, model, messages, options, formatObj,
						getAttributeValueAs("keep alive", Boolean.class));
				aiMessage = result.content;
			} else {
				// Fall back to non-streaming for backward compatibility
				JSONObject response = OllamaUtility.generateChatCompletion(model, messages, null, options, formatObj,
						getAttributeValueAs("keep alive", Boolean.class));
				aiMessage = response.getJSONObject("message").getString("content");
			}

			// Update chatlog with the new messages
			JSONArray newChatlog = new JSONArray(chatlog.toString());
			if (userMessage != null) {
				newChatlog.put(userMessage);
			}
			newChatlog.put(new JSONObject().put("role", "assistant").put("content", aiMessage));

			setAttribute("aiMessage", aiMessage);
			setAttribute("finalOutput", aiMessage);
			setAttribute("newChatlog", newChatlog);
		} catch (Exception e) {
			setAttribute("error", "Error: " + e.getMessage());
			setAttribute("newChatlog", new JSONArray());
			e.printStackTrace();
		}
	}
}