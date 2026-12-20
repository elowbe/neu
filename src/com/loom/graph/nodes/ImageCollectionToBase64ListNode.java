package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;

import org.json.JSONArray;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.util.Base64;

public class ImageCollectionToBase64ListNode extends Node {
    {
        nodeDescription = "Encodes a single image or images in a List/array as PNG Base64 strings and returns them in a JSONArray in input order.";
    }

	public ImageCollectionToBase64ListNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "images", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONArray.class, "base64List", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object input = getAttribute("images").getValue();
		if (input == null) {
			setError("Input 'images' is required");
			return;
		}

		try {
			List<BufferedImage> images = normalizeToImageList(input);
			JSONArray result = new JSONArray();
			for (BufferedImage image : images) {
				String b64 = encodeImageToBase64Png(image);
				result.put(b64);
			}
			getAttribute("base64List").setValue(result);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Failed to convert images to base64: " + e.getMessage());
		}
	}

	private List<BufferedImage> normalizeToImageList(Object input) {
		List<BufferedImage> images = new ArrayList<>();
		if (input instanceof List<?>) {
			for (Object o : (List<?>) input) {
				if (o instanceof BufferedImage) {
					images.add((BufferedImage) o);
				} else if (o != null) {
					throw new IllegalArgumentException("Unsupported element type in list: " + o.getClass().getName());
				}
			}
		} else if (input.getClass().isArray()) {
			int len = java.lang.reflect.Array.getLength(input);
			for (int i = 0; i < len; i++) {
				Object o = java.lang.reflect.Array.get(input, i);
				if (o instanceof BufferedImage) {
					images.add((BufferedImage) o);
				} else if (o != null) {
					throw new IllegalArgumentException("Unsupported element type in array: " + o.getClass().getName());
				}
			}
		} else if (input instanceof BufferedImage) {
			images.add((BufferedImage) input);
		} else {
			throw new IllegalArgumentException("Unsupported input type: " + input.getClass().getName());
		}
		return images.stream().filter(Objects::nonNull).collect(Collectors.toList());
	}

	private String encodeImageToBase64Png(BufferedImage image) throws Exception {
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		try {
			ImageIO.write(image, "png", baos);
			baos.flush();
			byte[] bytes = baos.toByteArray();
			return Base64.getEncoder().encodeToString(bytes);
		} finally {
			try { baos.close(); } catch (Exception ignore) {}
		}
	}

	private void setError(String message) {
		getAttribute("base64List").setValue(null);
		getAttribute("error").setValue(message);
	}
}




