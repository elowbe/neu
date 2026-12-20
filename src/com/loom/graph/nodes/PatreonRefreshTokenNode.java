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
 * Refreshes an expired Patreon access token using a refresh token.
 * 
 * Access tokens expire after a period of time. Use this node to obtain
 * a new access token using the refresh token that was provided during
 * the initial token exchange.
 */
public class PatreonRefreshTokenNode extends Node {
    {
        nodeDescription = "Exchanges a Patreon refresh token and client credentials for a new access token, rotated refresh token, expiry, token type, scopes, and raw response.";
    }


	private static final String TOKEN_URL = "https://www.patreon.com/api/oauth2/token";

	public PatreonRefreshTokenNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, String.class, "clientId", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "clientSecret", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "refreshToken", IOState.INPUT, true));

		// Output attributes
		addAttribute(new Attribute(this, String.class, "accessToken", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "newRefreshToken", IOState.OUTPUT, false));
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
			String refreshToken = getAttributeValueAs("refreshToken", String.class);

			if (clientId == null || clientId.isBlank()) {
				getAttribute("error").setValue("clientId is required");
				return;
			}
			if (clientSecret == null || clientSecret.isBlank()) {
				getAttribute("error").setValue("clientSecret is required");
				return;
			}
			if (refreshToken == null || refreshToken.isBlank()) {
				getAttribute("error").setValue("refreshToken is required");
				return;
			}

			// Build the form data
			StringBuilder formData = new StringBuilder();
			formData.append("grant_type=refresh_token");
			formData.append("&refresh_token=").append(URLEncoder.encode(refreshToken, StandardCharsets.UTF_8));
			formData.append("&client_id=").append(URLEncoder.encode(clientId, StandardCharsets.UTF_8));
			formData.append("&client_secret=").append(URLEncoder.encode(clientSecret, StandardCharsets.UTF_8));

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
					getAttribute("newRefreshToken").setValue(jsonResponse.getString("refresh_token"));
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
				try (BufferedReader reader = new BufferedReader(
						new InputStreamReader(connection.getErrorStream(), StandardCharsets.UTF_8))) {
					String line;
					while ((line = reader.readLine()) != null) {
						response.append(line);
					}
				}
				getAttribute("error").setValue("Token refresh failed (HTTP " + responseCode + "): " + response.toString());
			}

		} catch (Exception e) {
			getAttribute("error").setValue("Failed to refresh token: " + e.getMessage());
			e.printStackTrace();
		}
	}
}

