package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Exchanges a Patreon authorization code for access and refresh tokens.
 * 
 * After the user completes the OAuth flow and is redirected back to your application
 * with an authorization code, use this node to exchange that code for tokens.
 * 
 * The access token can then be used to make API calls to fetch user data and pledge information.
 */
public class PatreonTokenExchangeNode extends Node {
    {
        nodeDescription = "Exchanges a Patreon OAuth authorization code, redirect URI, and client credentials for access/refresh tokens and token metadata.";
    }


	private static final String TOKEN_URL = "https://www.patreon.com/api/oauth2/token";

	public PatreonTokenExchangeNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, String.class, "clientId", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "clientSecret", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "authorizationCode", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "redirectUri", IOState.INPUT, true));

		// Output attributes
		addAttribute(new Attribute(this, String.class, "accessToken", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "refreshToken", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "expiresIn", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "tokenType", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "scope", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "rawResponse", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			String clientId = getAttributeValueAs("clientId", String.class);
			String clientSecret = getAttributeValueAs("clientSecret", String.class);
			String authorizationCode = getAttributeValueAs("authorizationCode", String.class);
			String redirectUri = getAttributeValueAs("redirectUri", String.class);

			if (clientId == null || clientId.isBlank()) {
				getAttribute("error").setValue("clientId is required");
				return;
			}
			if (clientSecret == null || clientSecret.isBlank()) {
				getAttribute("error").setValue("clientSecret is required");
				return;
			}
			if (authorizationCode == null || authorizationCode.isBlank()) {
				getAttribute("error").setValue("authorizationCode is required");
				return;
			}
			if (redirectUri == null || redirectUri.isBlank()) {
				getAttribute("error").setValue("redirectUri is required");
				return;
			}

			// Clean up the authorization code
			authorizationCode = cleanAuthorizationCode(authorizationCode);
			
			// Clean up redirect URI (trim whitespace)
			redirectUri = redirectUri.trim();

			// Build the form data
			StringBuilder formData = new StringBuilder();
			formData.append("code=").append(URLEncoder.encode(authorizationCode, StandardCharsets.UTF_8));
			formData.append("&grant_type=authorization_code");
			formData.append("&client_id=").append(URLEncoder.encode(clientId, StandardCharsets.UTF_8));
			formData.append("&client_secret=").append(URLEncoder.encode(clientSecret, StandardCharsets.UTF_8));
			formData.append("&redirect_uri=").append(URLEncoder.encode(redirectUri, StandardCharsets.UTF_8));

			URL url = new URL(TOKEN_URL);
			HttpURLConnection connection = (HttpURLConnection) url.openConnection();
			connection.setRequestMethod("POST");
			connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
			connection.setDoOutput(true);

			try (OutputStream os = connection.getOutputStream()) {
				os.write(formData.toString().getBytes(StandardCharsets.UTF_8));
			}

			int responseCode = connection.getResponseCode();
			StringBuilder response = new StringBuilder();

			if (responseCode >= 200 && responseCode < 300) {
				try (BufferedReader reader = new BufferedReader(
						new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
					String line;
					while ((line = reader.readLine()) != null) {
						response.append(line);
					}
				}

				JSONObject jsonResponse = new JSONObject(response.toString());
				getAttribute("rawResponse").setValue(jsonResponse);

				if (jsonResponse.has("access_token")) {
					getAttribute("accessToken").setValue(jsonResponse.getString("access_token"));
				}
				if (jsonResponse.has("refresh_token")) {
					getAttribute("refreshToken").setValue(jsonResponse.getString("refresh_token"));
				}
				if (jsonResponse.has("expires_in")) {
					getAttribute("expiresIn").setValue(jsonResponse.getInt("expires_in"));
				}
				if (jsonResponse.has("token_type")) {
					getAttribute("tokenType").setValue(jsonResponse.getString("token_type"));
				}
				if (jsonResponse.has("scope")) {
					getAttribute("scope").setValue(jsonResponse.getString("scope"));
				}

			} else {
				// Read error response
				try (BufferedReader reader = new BufferedReader(
						new InputStreamReader(connection.getErrorStream(), StandardCharsets.UTF_8))) {
					String line;
					while ((line = reader.readLine()) != null) {
						response.append(line);
					}
				}
				getAttribute("error").setValue("Token exchange failed (HTTP " + responseCode + "): " + response.toString());
			}

		} catch (Exception e) {
			getAttribute("error").setValue("Failed to exchange token: " + e.getMessage());
			e.printStackTrace();
		}
	}

	/**
	 * Cleans up the authorization code, handling common input mistakes:
	 * - Trims whitespace and newlines
	 * - Extracts code from full URL if accidentally passed
	 * - Extracts code from "code=VALUE" format
	 * - Removes any trailing fragments or extra parameters
	 */
	private String cleanAuthorizationCode(String code) {
		if (code == null) {
			return null;
		}
		
		// Trim whitespace and newlines
		code = code.trim().replaceAll("[\\r\\n]", "");
		
		// If it looks like a full URL, extract the code parameter
		if (code.contains("?") || code.contains("&")) {
			// Try to extract code= parameter
			String[] parts = code.split("[?&]");
			for (String part : parts) {
				if (part.startsWith("code=")) {
					code = part.substring(5);
					break;
				}
			}
		}
		
		// If it's in "code=VALUE" format, extract just the value
		if (code.startsWith("code=")) {
			code = code.substring(5);
		}
		
		// Remove any trailing parameters that might have been included
		if (code.contains("&")) {
			code = code.split("&")[0];
		}
		
		// Final trim
		return code.trim();
	}
}

