package com.loom.graph.nodes;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class SaveRawDataNode extends Node {
    {
        nodeDescription = "Decodes Base64 or a Base64 data URL and writes the decoded bytes to filePath, creating parent directories when needed; reports write status and byte count in message.";
    }


	public SaveRawDataNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "rawData", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
		category = Constants.CATAGORY_GROOVY;
	}

	@Override
	public void execute() {
		try {
			String rawData = getAttributeValueAs("rawData", String.class);
			String filePath = getAttributeValueAs("filePath", String.class);

			if (rawData == null || rawData.isEmpty()) {
				setAttributeValue("success", false);
				setAttributeValue("message", "Error: rawData is null or empty");
				return;
			}

			if (filePath == null || filePath.isEmpty()) {
				setAttributeValue("success", false);
				setAttributeValue("message", "Error: filePath is null or empty");
				return;
			}

			// Clean up file path
			filePath = filePath.replace("\"", "").replace("'", "");
			filePath = filePath.replace("\\", "/");

			// Decode base64 data
			byte[] decodedBytes;
			try {
				// Remove data URL prefix if present (e.g., "data:image/png;base64,")
				String cleanData = stripDataUrlPrefix(rawData);
				// Normalize base64 (handle URL-safe base64 and padding)
				cleanData = normalizeBase64(cleanData);
				decodedBytes = Base64.getDecoder().decode(cleanData);
			} catch (IllegalArgumentException e) {
				setAttributeValue("success", false);
				setAttributeValue("message", "Error: Invalid base64 data - " + e.getMessage());
				return;
			}

			// Write bytes to file
			Path path = Paths.get(filePath);
			File parentDir = path.getParent().toFile();
			if (parentDir != null && !parentDir.exists()) {
				parentDir.mkdirs();
			}

			try (FileOutputStream fos = new FileOutputStream(path.toFile())) {
				fos.write(decodedBytes);
			}

			setAttributeValue("success", true);
			setAttributeValue("message", "File successfully saved: " + filePath + " (" + decodedBytes.length + " bytes)");

		} catch (IOException e) {
			setAttributeValue("success", false);
			setAttributeValue("message", "Error writing file: " + e.getMessage());
		} catch (Exception e) {
			setAttributeValue("success", false);
			setAttributeValue("message", "Error: " + e.getMessage());
		}
	}

	@Override
	public void onGraphReset() {
		// No cleanup needed
	}

	/**
	 * Removes data URL prefix if present (e.g., "data:image/png;base64,")
	 */
	private String stripDataUrlPrefix(String s) {
		if (s == null) return null;
		int comma = s.indexOf(',');
		if (s.startsWith("data:") && comma >= 0) {
			return s.substring(comma + 1);
		}
		return s;
	}

	/**
	 * Normalizes base64 string by removing whitespace, converting URL-safe to standard,
	 * and adding padding if necessary.
	 */
	private String normalizeBase64(String s) {
		if (s == null) return null;
		String t = s.replaceAll("\\s", "");
		// Convert URL-safe base64 to standard base64
		t = t.replace('-', '+').replace('_', '/');
		int pad = t.length() % 4;
		if (pad > 0) {
			for (int i = 0; i < 4 - pad; i++) {
				t += "=";
			}
		}
		return t;
	}
}

