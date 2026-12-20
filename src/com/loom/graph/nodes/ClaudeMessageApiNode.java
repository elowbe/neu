package com.loom.graph.nodes;

import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.ClaudeApiUtility;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
@Deprecated
public class ClaudeMessageApiNode extends Node {
    {
        nodeDescription = "Calls Anthropic's Messages API with an API key, message, optional images and history, and generation settings. Returns assistant text, updated ArrayList chat history, and usage metadata.";
    }


	public ClaudeMessageApiNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "apikey", IOState.INPUT, true));

		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
		addAttribute(new Attribute(this, ArrayList.class, "chatlog", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "image(s)", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "max_tokens", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "temperature", IOState.INPUT, false));
		addAttribute(new Attribute(this, ArrayList.class, "stop_sequences", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "aiMessage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, ArrayList.class, "newChatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "usage", IOState.OUTPUT, false));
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

	@Override
	public void execute() {
		String model = (String) getAttribute("model").getValue();
		String message = (String) getAttribute("message").getValue();
		String system = (String) getAttribute("system").getValue();
		ArrayList<JSONObject> chatlog = getAttribute("chatlog").getValue() instanceof ArrayList
				? (ArrayList<JSONObject>) getAttribute("chatlog").getValue()
				: new ArrayList<>();
		Object imagesInput = getAttribute("image(s)").getValue();
		Integer maxTokens = (Integer) getAttribute("max_tokens").getValue();
		Double temperature = (Double) getAttribute("temperature").getValue();
		Object stopSequencesInput = getAttribute("stop_sequences").getValue();

		ArrayList<BufferedImage> images = new ArrayList<>();
		if (imagesInput instanceof BufferedImage) {
			images.add((BufferedImage) imagesInput);
		} else if (imagesInput instanceof ArrayList) {
			images = (ArrayList<BufferedImage>) imagesInput;
		}

		JSONArray messages = new JSONArray();

		// Add previous chat messages if provided
		for (JSONObject chatMessage : chatlog) {
			messages.put(chatMessage);
		}

		// Create the new user message
		JSONObject userMessage = new JSONObject().put("role", "user");
		JSONArray content = new JSONArray();

		// Add text content
		if (message != null && !message.isEmpty()) {
			content.put(new JSONObject().put("type", "text").put("text", message));
		}

		// Add images to the user message if provided
		for (BufferedImage image : images) {
			try {
				image = resizeImage(image, 1120, 1120);
				ByteArrayOutputStream baos = new ByteArrayOutputStream();
				ImageIO.write(image, "png", baos);
				byte[] imageBytes = baos.toByteArray();
				String base64Image = Base64.getEncoder().encodeToString(imageBytes);
				content.put(new JSONObject().put("type", "image").put("source", new JSONObject().put("type", "base64")
						.put("media_type", "image/png").put("data", base64Image)));
			} catch (Exception e) {
				System.err.println("Error encoding image: " + e.getMessage());
			}
		}

		userMessage.put("content", content);

		// Add the user message to the messages array
		messages.put(userMessage);

		// Prepare the request body
		JSONObject requestBody = new JSONObject().put("model", model).put("messages", messages);

		// Add max_tokens only if it's a positive integer
		if (maxTokens != null && maxTokens > 0) {
			requestBody.put("max_tokens", maxTokens);
		}

		// Add system message only if it's not null or empty
		if (system != null && !system.isEmpty()) {
			requestBody.put("system", system);
		}

		// Add temperature only if it's a valid value (between 0 and 1, inclusive)
		if (temperature != null && temperature >= 0 && temperature <= 1) {
			requestBody.put("temperature", temperature);
		}

		// Add stop_sequences only if it's a valid ArrayList of Strings
		if (stopSequencesInput instanceof ArrayList) {
			ArrayList<?> stopSequences = (ArrayList<?>) stopSequencesInput;
			if (!stopSequences.isEmpty() && stopSequences.get(0) instanceof String) {
				requestBody.put("stop_sequences", new JSONArray(stopSequences));
			}
		}

		JSONObject response = null;
		try {
			response = ClaudeApiUtility.generateChatCompletion(requestBody,
					getAttribute("apikey").getValue().toString());

			String aiMessage = response.getJSONArray("content").getJSONObject(0).getString("text");

			// Update chatlog with the new messages
			ArrayList<JSONObject> newChatlog = new ArrayList<>(chatlog);
			newChatlog.add(userMessage);
			newChatlog.add(new JSONObject().put("role", "assistant").put("content",
					new JSONArray().put(new JSONObject().put("type", "text").put("text", aiMessage))));

			setAttribute("aiMessage", aiMessage);
			setAttribute("newChatlog", newChatlog);
			setAttribute("usage", response.getJSONObject("usage"));
		} catch (Exception e) {
			setAttribute("aiMessage",
					"Error: " + e.getMessage() + (response != null ? "\n\nResponse: " + response.toString(4) : ""));
			setAttribute("newChatlog", new ArrayList<JSONObject>());
			setAttribute("usage", new JSONObject());
			e.printStackTrace();
		}
	}
}