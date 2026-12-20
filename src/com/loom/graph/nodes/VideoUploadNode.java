package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
@Deprecated
public class VideoUploadNode extends Node {
    {
        nodeDescription = "Logs into a compatible video server with email/password and uploads a local video with description and hashtags, returning the video ID, server response, and status.";
    }

	public VideoUploadNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, String.class, "serverUrl", IOState.INPUT, true)); // e.g., "http://localhost:8080"
		addAttribute(new Attribute(this, Integer.class, "port", IOState.INPUT, true)); // e.g., 8080
		addAttribute(new Attribute(this, String.class, "videoPath", IOState.INPUT, true)); // Path to video file
		addAttribute(new Attribute(this, String.class, "description", IOState.INPUT, false)); // Video description
		addAttribute(new Attribute(this, String.class, "hashtags", IOState.INPUT, false)); // Comma-separated hashtags
		addAttribute(new Attribute(this, String.class, "email", IOState.INPUT, false)); // Admin email
		addAttribute(new Attribute(this, String.class, "password", IOState.INPUT, false)); // Admin password

		// Output attributes
		addAttribute(new Attribute(this, String.class, "videoId", IOState.OUTPUT, false)); // ID of uploaded video
		addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false)); // Upload success status
		addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false)); // Response message or error
		addAttribute(new Attribute(this, String.class, "rawResponse", IOState.OUTPUT, false)); // Raw server response

		// Set defaults
		setAttributeValue("email", "");
		setAttributeValue("password", "");
		setAttributeValue("description", "");
		setAttributeValue("hashtags", "");

		// Set this node to run asynchronously
		async = true;
	}

	@Override
	public void execute() {
		String serverUrl = getAttributeValueAs("serverUrl", String.class);
		Integer port = getAttributeValueAs("port", Integer.class);
		String videoPath = getAttributeValueAs("videoPath", String.class);
		String description = getAttributeValueAs("description", String.class);
		String hashtags = getAttributeValueAs("hashtags", String.class);
		String email = getAttributeValueAs("email", String.class);
		String password = getAttributeValueAs("password", String.class);

		// Validate inputs
		if (serverUrl == null || port == null || videoPath == null) {
			setErrorResult(false, "Server URL, port, and video path are required", null);
			return;
		}

		if (email == null || email.isBlank() || password == null || password.isEmpty()) {
			setErrorResult(false, "Email and password are required for the video server", null);
			return;
		}

		// Check if video file exists
		File videoFile = new File(videoPath);
		if (!videoFile.exists() || !videoFile.isFile()) {
			setErrorResult(false, "Video file not found at: " + videoPath, null);
			return;
		}

		// Format server URL with port
		String baseUrl = serverUrl;
		if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
			baseUrl = "http://" + baseUrl;
		}
		// Only append port if it's not already in the URL
		if (!baseUrl.contains(":")) {
			baseUrl = baseUrl + ":" + port;
		}

		final String finalBaseUrl = baseUrl;

		// Execute upload asynchronously
		try {
			// Step 1: Login to get authentication token
			String authToken = login(finalBaseUrl, email, password);
			if (authToken == null) {
				setErrorResult(false, "Authentication failed. Check credentials and server availability.", null);
				return;
			}

			// Step 2: Upload video using admin API
			uploadVideo(finalBaseUrl, authToken, videoPath, description, hashtags);

		} catch (Exception e) {
			setErrorResult(false, "Error during video upload: " + e.getMessage(), e.toString());
		}
	}

	private String login(String baseUrl, String email, String password) {
		try {
			// Create connection
			URL url = new URL(baseUrl + "/api/login");
			System.out.println(url.toString());
			HttpURLConnection conn = (HttpURLConnection) url.openConnection();
			conn.setRequestMethod("POST");
			conn.setRequestProperty("Content-Type", "application/json");
			conn.setDoOutput(true);

			// Create JSON request body
			JSONObject loginData = new JSONObject();
			loginData.put("email", email);
			loginData.put("password", password);

			// Send request
			try (OutputStream os = conn.getOutputStream()) {
				byte[] input = loginData.toString().getBytes(StandardCharsets.UTF_8);
				os.write(input, 0, input.length);
			}

			// Get response
			int responseCode = conn.getResponseCode();
			StringBuilder response = new StringBuilder();

			// Read response body
			try (BufferedReader br = new BufferedReader(new InputStreamReader(
					responseCode >= 400 ? conn.getErrorStream() : conn.getInputStream(), StandardCharsets.UTF_8))) {
				String responseLine;
				while ((responseLine = br.readLine()) != null) {
					response.append(responseLine.trim());
				}
			}

			// Process response
			if (responseCode == 200) {
				// Parse JSON response
				JSONObject jsonResponse = new JSONObject(response.toString());
				return jsonResponse.getString("token");
			} else {
				setErrorResult(false, "Login failed with status code: " + responseCode, response.toString());
				return null;
			}
		} catch (Exception e) {
			setErrorResult(false, "Error during login: " + e.getMessage(), e.toString());
			e.printStackTrace();
			return null;
		}
	}

	private void uploadVideo(String baseUrl, String authToken, String videoPath, String description, String hashtags) {
		try {
			// Create connection
			URL url = new URL(baseUrl + "/api/admin/upload");
			HttpURLConnection conn = (HttpURLConnection) url.openConnection();
			conn.setRequestMethod("POST");
			conn.setRequestProperty("Content-Type", "application/json");
			conn.setRequestProperty("Authorization", "Bearer " + authToken);
			conn.setDoOutput(true);

			// Create JSON request body
			JSONObject videoData = new JSONObject();
			videoData.put("videoPath", videoPath);
			videoData.put("description", description != null ? description : "");
			videoData.put("hashtags", hashtags != null ? hashtags : "");

			// Send request
			try (OutputStream os = conn.getOutputStream()) {
				byte[] input = videoData.toString().getBytes(StandardCharsets.UTF_8);
				os.write(input, 0, input.length);
			}

			// Get response
			int responseCode = conn.getResponseCode();
			StringBuilder response = new StringBuilder();

			// Read response body
			try (BufferedReader br = new BufferedReader(new InputStreamReader(
					responseCode >= 400 ? conn.getErrorStream() : conn.getInputStream(), StandardCharsets.UTF_8))) {
				String responseLine;
				while ((responseLine = br.readLine()) != null) {
					response.append(responseLine.trim());
				}
			}

			// Process response
			if (responseCode == 200) {
				// Parse JSON response
				JSONObject jsonResponse = new JSONObject(response.toString());
				String videoId = jsonResponse.getString("id");
				setSuccessResult(true, "Video uploaded successfully with ID: " + videoId, response.toString(), videoId);
			} else {
				setErrorResult(false, "Video upload failed with status code: " + responseCode, response.toString());
			}
		} catch (Exception e) {
			setErrorResult(false, "Error during video upload: " + e.getMessage(), e.toString());
		}
	}

	private void setSuccessResult(boolean success, String message, String rawResponse, String videoId) {
		setAttributeValue("success", success);
		setAttributeValue("message", message);
		setAttributeValue("rawResponse", rawResponse);
		setAttributeValue("videoId", videoId);
	}

	private void setErrorResult(boolean success, String message, String rawResponse) {
		setAttributeValue("success", success);
		setAttributeValue("message", message);
		setAttributeValue("rawResponse", rawResponse);
		setAttributeValue("videoId", null);
	}
}