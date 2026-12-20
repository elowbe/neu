package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;
import javax.imageio.ImageIO;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.main.Env;
import com.loom.comfyui.CurlUtil;

/**
 * GeminiImageNode
 *
 * Supports both text-to-image generation and image editing using
 * Google Gemini 2.5 Flash Image Preview and Gemini 3 Pro Image generateContent endpoint.
 *
 * Endpoint: https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent
 * Header: x-goog-api-key
 * Body format mirrors official preview examples with parts: text and optional inline_data.
 */
public class GeminiImageNode extends Node {
    {
        nodeDescription = "Calls Gemini's generateContent API to generate or edit an image from a text prompt and up to two input images. Uses the supplied API key or GEMINI_API_KEY and returns the generated BufferedImage.";
    }


	public GeminiImageNode(Graph graph) {
		super(graph);

		// Inputs
		addAttribute(new Attribute(this, String.class, "apiKey", IOState.INPUT, true));
		Attribute model = new Attribute(this, String.class, "model", IOState.INPUT, false);
		model.setValue("gemini-3-pro-image-preview");
		addAttribute(model);
		addAttribute(new Attribute(this, String.class, "prompt", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage2", IOState.INPUT, false));

		// Output: single image
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String apiKey = getAttributeValueAs("apiKey", String.class);
		if (apiKey == null || apiKey.isBlank()) {
			String envKey = Env.get("GEMINI_API_KEY");
			if (envKey != null && !envKey.isBlank()) apiKey = envKey;
		}
		String model = getAttributeValueAs("model", String.class);
		String prompt = getAttributeValueAs("prompt", String.class);
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		BufferedImage inputImage2 = getAttributeValueAs("inputImage2", BufferedImage.class);

		if (apiKey == null || apiKey.isBlank()) {
			setAttribute("outputImage", null);
			return;
		}
		if (prompt == null) prompt = "";

		try {
			// If editing, encode provided image(s) to PNG base64
			String imageB64 = null;
			if (inputImage != null) {
				imageB64 = encodeImageToPngBase64(inputImage);
			}
			String imageB64_2 = null;
			if (inputImage2 != null) {
				imageB64_2 = encodeImageToPngBase64(inputImage2);
			}
			String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";
			Map<String, String> headers = new HashMap<String, String>();
			headers.put("x-goog-api-key", apiKey);
			headers.put("Content-Type", "application/json");

			JSONObject body = new JSONObject();
			JSONArray contents = new JSONArray();
			JSONObject content = new JSONObject();
			JSONArray parts = new JSONArray();

			if (prompt != null && !prompt.isEmpty()) {
				parts.put(new JSONObject().put("text", prompt));
			}
			if (imageB64 != null && !imageB64.isEmpty()) {
				JSONObject inline = new JSONObject();
				inline.put("mime_type", "image/png");
				inline.put("data", imageB64);
				parts.put(new JSONObject().put("inline_data", inline));
			}
			if (imageB64_2 != null && !imageB64_2.isEmpty()) {
				JSONObject inline2 = new JSONObject();
				inline2.put("mime_type", "image/png");
				inline2.put("data", imageB64_2);
				parts.put(new JSONObject().put("inline_data", inline2));
			}

			content.put("parts", parts);
			contents.put(content);
			body.put("contents", contents);
			
			// Force image output only (no text responses)
			JSONObject generationConfig = new JSONObject();
			JSONArray responseModalities = new JSONArray();
			responseModalities.put("IMAGE");
			generationConfig.put("responseModalities", responseModalities);
			body.put("generationConfig", generationConfig);
			
			CurlUtil.Response resp = CurlUtil.post(url, headers, body);
            
			int status = resp.getStatusCode();
			String raw = resp.getRawBody();
			
			// Print entire response for debugging
			System.out.println("=== Gemini API Response ===");
			System.out.println("Status Code: " + status);
			System.out.println("Response Body: " + raw);
			System.out.println("==========================");
			
			// Check for errors
			if (status != 200) {
				String errorMsg = "API returned status " + status;
				if (raw != null && !raw.isEmpty()) {
					try {
						JSONObject errorObj = new JSONObject(raw);
						if (errorObj.has("error")) {
							JSONObject error = errorObj.getJSONObject("error");
							errorMsg = error.optString("message", errorMsg);
						}
					} catch (Exception e) {
						errorMsg += ": " + raw;
					}
				}
				setAttribute("error", errorMsg);
				setAttribute("outputImage", null);
				return;
			}
			
			// Parse images from response
			List<InlineImage> images = extractInlineImages(resp);
			String firstB64 = null;
			String firstMime = null;
			for (InlineImage im : images) {
				if (firstB64 == null) {
					firstB64 = im.base64Data;
					firstMime = im.mimeType;
				}
			}
			BufferedImage outImg = null;
			if (firstB64 != null) {
				outImg = decodeBase64ToImage(firstB64);
			} else {
				// If no image found, set error with response info for debugging
				String errorMsg = "No image found in response. Status: " + status;
				if (raw != null && raw.length() > 0) {
					// Truncate if too long, but include full response in console
					String truncated = raw.length() > 500 ? raw.substring(0, 500) + "..." : raw;
					errorMsg += "\nResponse: " + truncated;
				}
				setAttribute("error", errorMsg);
			}
			setAttribute("outputImage", outImg);
		} catch (Exception e) {
            e.printStackTrace();
            setAttribute("error", e.getMessage());
			setAttribute("outputImage", null);
		}
	}

	private static class InlineImage {
		final String base64Data;
		final String mimeType;
		InlineImage(String base64Data, String mimeType) {
			this.base64Data = base64Data;
			this.mimeType = mimeType;
		}
	}

	private List<InlineImage> extractInlineImages(CurlUtil.Response resp) {
		List<InlineImage> out = new ArrayList<InlineImage>();
		try {
			JSONObject obj = resp.isJsonObject() ? resp.getJsonObject() : null;
			if (obj != null) {
				// Try standard Gemini API response structure: candidates[].content.parts[].inlineData
				if (obj.has("candidates")) {
					JSONArray candidates = obj.getJSONArray("candidates");
					for (int i = 0; i < candidates.length(); i++) {
						JSONObject candidate = candidates.getJSONObject(i);
						if (candidate.has("content")) {
							JSONObject content = candidate.getJSONObject("content");
							if (content.has("parts")) {
								JSONArray parts = content.getJSONArray("parts");
								for (int j = 0; j < parts.length(); j++) {
									JSONObject part = parts.getJSONObject(j);
									if (part.has("inlineData")) {
										JSONObject inlineData = part.getJSONObject("inlineData");
										String b64 = inlineData.optString("data", null);
										String mime = inlineData.optString("mimeType", null);
										if (b64 != null && !b64.isEmpty()) {
											out.add(new InlineImage(b64, mime));
										}
									}
									if (part.has("inline_data")) {
										JSONObject inlineData = part.getJSONObject("inline_data");
										String b64 = inlineData.optString("data", null);
										String mime = inlineData.optString("mime_type", null);
										if (b64 != null && !b64.isEmpty()) {
											out.add(new InlineImage(b64, mime));
										}
									}
								}
							}
						}
					}
				}
				// Also do recursive search as fallback
				collectInlineDataRecursive(obj, out);
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		return out;
	}

	@SuppressWarnings("unchecked")
	private void collectInlineDataRecursive(Object node, List<InlineImage> out) {
		if (node == null) return;
		if (node instanceof JSONObject) {
			JSONObject jo = (JSONObject) node;
			// Try both snake_case and camelCase keys
			if (jo.has("inline_data") && jo.get("inline_data") instanceof JSONObject) {
				JSONObject data = jo.getJSONObject("inline_data");
				String b64 = data.optString("data", null);
				String mime = data.optString("mime_type", null);
				if (b64 != null && !b64.isEmpty()) out.add(new InlineImage(b64, mime));
			}
			if (jo.has("inlineData") && jo.get("inlineData") instanceof JSONObject) {
				JSONObject data = jo.getJSONObject("inlineData");
				String b64 = data.optString("data", null);
				String mime = data.optString("mimeType", null);
				if (b64 != null && !b64.isEmpty()) out.add(new InlineImage(b64, mime));
			}
			for (String key : jo.keySet()) {
				Object child = jo.get(key);
				collectInlineDataRecursive(child, out);
			}
		} else if (node instanceof JSONArray) {
			JSONArray arr = (JSONArray) node;
			for (int i = 0; i < arr.length(); i++) {
				collectInlineDataRecursive(arr.get(i), out);
			}
		}
	}


	private static BufferedImage decodeBase64ToImage(String base64) throws Exception {
		byte[] bytes = Base64.getDecoder().decode(base64);
		try (ByteArrayInputStream bais = new ByteArrayInputStream(bytes)) {
			return ImageIO.read(bais);
		}
	}

	private static String encodeImageToPngBase64(BufferedImage img) throws Exception {
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		ImageIO.write(img, "png", baos);
		return Base64.getEncoder().encodeToString(baos.toByteArray());
	}
}


