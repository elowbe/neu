package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.awt.image.RenderedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Array;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.jinteractive.media.Video;
import com.loom.Audio;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ToByteArrayNode extends Node {
    {
        nodeDescription = "Serializes supported runtime values to bytes: reads File/Path data, encodes images and Videos, returns Audio in its own format, emits UTF-8 JSON/text, or passes through byte arrays; reports unsupported conversions.";
    }


	public ToByteArrayNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_TEXT;
		addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
		addAttribute(new Attribute(this, byte[].class, "bytes", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object input = getAttribute("input").getValue();

		try {
			byte[] result = toByteArray(input);
			setAttributeValue("bytes", result);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setAttributeValue("bytes", null);
			setAttributeValue("error", e.getMessage());
		}
	}

	private byte[] toByteArray(Object input) throws IOException {
		if (input == null) {
			throw new IllegalArgumentException("Input is null");
		}

		if (input instanceof byte[]) {
			return (byte[]) input;
		}

		if (input instanceof Byte[]) {
			Byte[] wrapperBytes = (Byte[]) input;
			byte[] bytes = new byte[wrapperBytes.length];
			for (int i = 0; i < wrapperBytes.length; i++) {
				bytes[i] = wrapperBytes[i] == null ? 0 : wrapperBytes[i];
			}
			return bytes;
		}

		if (input instanceof File) {
			return Files.readAllBytes(((File) input).toPath());
		}

		if (input instanceof Path) {
			return Files.readAllBytes((Path) input);
		}

		if (input instanceof Video) {
			return videoToBytes((Video) input);
		}

		if (input instanceof Audio audio) {
			return audio.getBytes();
		}

		if (input instanceof BufferedImage) {
			return imageToBytes((BufferedImage) input);
		}

		if (input instanceof RenderedImage) {
			return imageToBytes((RenderedImage) input);
		}

		if (input instanceof JSONObject || input instanceof JSONArray) {
			return input.toString().getBytes(StandardCharsets.UTF_8);
		}

		if (input instanceof CharSequence || input instanceof Number || input instanceof Boolean
				|| input instanceof Character || input instanceof Enum<?>) {
			return String.valueOf(input).getBytes(StandardCharsets.UTF_8);
		}

		if (input instanceof Map<?, ?>) {
			return new JSONObject((Map<?, ?>) input).toString().getBytes(StandardCharsets.UTF_8);
		}

		if (input instanceof Collection<?>) {
			return new JSONArray((Collection<?>) input).toString().getBytes(StandardCharsets.UTF_8);
		}

		Class<?> inputClass = input.getClass();
		if (inputClass.isArray()) {
			if (input instanceof char[]) {
				return new String((char[]) input).getBytes(StandardCharsets.UTF_8);
			}
			return arrayToJsonBytes(input);
		}

		return input.toString().getBytes(StandardCharsets.UTF_8);
	}

	private byte[] videoToBytes(Video video) throws IOException {
		String sourcePath = video.getSourcePath();
		if (sourcePath != null && !sourcePath.trim().isEmpty()) {
			return Files.readAllBytes(Path.of(sourcePath));
		}

		String base64 = video.toBase64();
		return java.util.Base64.getDecoder().decode(base64);
	}

	private byte[] imageToBytes(RenderedImage image) throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		ImageIO.write(image, "png", output);
		return output.toByteArray();
	}

	private byte[] arrayToJsonBytes(Object array) {
		JSONArray jsonArray = new JSONArray();
		int length = Array.getLength(array);
		for (int i = 0; i < length; i++) {
			jsonArray.put(Array.get(array, i));
		}
		return jsonArray.toString().getBytes(StandardCharsets.UTF_8);
	}
}
