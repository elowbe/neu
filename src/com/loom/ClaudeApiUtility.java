package com.loom;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import org.json.JSONObject;

public class ClaudeApiUtility {

    private static final String API_URL = "https://api.anthropic.com/v1/messages";
    private static final String ANTHROPIC_VERSION = "2023-06-01"; // Update this as needed

    public static JSONObject generateChatCompletion(JSONObject requestBody, String apiKey) throws Exception {
        URL url = new URL(API_URL);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();

        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("X-API-Key", apiKey);
        connection.setRequestProperty("anthropic-version", ANTHROPIC_VERSION);
        connection.setDoOutput(true);

        try (OutputStream os = connection.getOutputStream()) {
            byte[] input = requestBody.toString().getBytes(StandardCharsets.UTF_8);
            os.write(input, 0, input.length);
        }

        int responseCode = connection.getResponseCode();
        if (responseCode == HttpURLConnection.HTTP_OK) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder response = new StringBuilder();
                String responseLine;
                while ((responseLine = br.readLine()) != null) {
                    response.append(responseLine.trim());
                }
                return new JSONObject(response.toString());
            }
        } else {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(connection.getErrorStream(), StandardCharsets.UTF_8))) {
                StringBuilder response = new StringBuilder();
                String responseLine;
                while ((responseLine = br.readLine()) != null) {
                    response.append(responseLine.trim());
                }
                throw new Exception("HTTP error code: " + responseCode + "\nResponse: " + response.toString());
            }
        }
    }

    // You might want to add more utility methods here, such as:
    // - A method to validate the API key
    // - Methods to handle rate limiting and retries
    // - Methods to parse specific parts of the response

    // Example method to extract the generated text from the API response
    public static String extractGeneratedText(JSONObject apiResponse) {
        return apiResponse.getJSONArray("content")
                .getJSONObject(0)
                .getString("text");
    }

    // Example method to extract usage information from the API response
    public static JSONObject extractUsage(JSONObject apiResponse) {
        return apiResponse.getJSONObject("usage");
    }
}