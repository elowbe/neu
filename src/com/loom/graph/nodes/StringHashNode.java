package com.loom.graph.nodes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * SHA-256 hash of UTF-8 text, then Base64 and the same short alphanumeric form as
 * {@link ImageHashNode} (first 25 characters after sanitizing).
 */
public class StringHashNode extends Node {
    {
        nodeDescription = "Hashes UTF-8 text with SHA-256, Base64-encodes and truncates it to 25 characters, and substitutes alphanumeric characters for symbols to make a compact filename-safe identifier.";
    }


	public StringHashNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_TEXT;
		addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "hash", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String text = getAttributeValueAs("text", String.class);

		if (text == null) {
			setError("Input text is required");
			return;
		}

		try {
			byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hashBytes = digest.digest(utf8);
			String base64Hash = Base64.getEncoder().encodeToString(hashBytes);
			String finalHash = sanitizeHash(base64Hash.substring(0, Math.min(25, base64Hash.length())));

			setAttributeValue("hash", finalHash);
			setAttributeValue("error", null);
		} catch (NoSuchAlgorithmException e) {
			setError("SHA-256 algorithm not available: " + e.getMessage());
		} catch (Exception e) {
			setError("Unexpected error: " + e.getMessage());
		}
	}

	private static String sanitizeHash(String hash) {
		StringBuilder sanitized = new StringBuilder();
		for (char c : hash.toCharArray()) {
			if (Character.isLetterOrDigit(c)) {
				sanitized.append(c);
			} else {
				switch (c) {
				case '+':
					sanitized.append('A');
					break;
				case '/':
					sanitized.append('B');
					break;
				case '=':
					sanitized.append('C');
					break;
				default:
					sanitized.append('X');
					break;
				}
			}
		}
		return sanitized.toString();
	}

	private void setError(String message) {
		setAttributeValue("hash", null);
		setAttributeValue("error", message);
	}
}
