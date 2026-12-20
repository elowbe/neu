package com.loom.graph.nodes;

import java.io.BufferedReader;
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
public class YouTokCreateAccountNode extends Node {
    {
        nodeDescription = "Legacy client that posts username, email, and password to a compatible YouTok server's signup endpoint and returns user ID, authentication token, raw response, and creation status.";
    }

    public YouTokCreateAccountNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "serverUrl", IOState.INPUT, true)); // e.g., "http://localhost:8080"
        addAttribute(new Attribute(this, Integer.class, "port", IOState.INPUT, true)); // e.g., 8080
        addAttribute(new Attribute(this, String.class, "username", IOState.INPUT, true)); // Username for the new account
        addAttribute(new Attribute(this, String.class, "email", IOState.INPUT, true)); // Email for the new account
        addAttribute(new Attribute(this, String.class, "password", IOState.INPUT, true)); // Password for the new account
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "userId", IOState.OUTPUT, false)); // ID of created user
        addAttribute(new Attribute(this, String.class, "token", IOState.OUTPUT, false)); // Authentication token
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false)); // Creation success status
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false)); // Response message or error
        addAttribute(new Attribute(this, String.class, "rawResponse", IOState.OUTPUT, false)); // Raw server response
        
        // Set this node to run asynchronously
        async = true;
    }

    @Override
    public void execute() {
        String serverUrl = (String) getAttribute("serverUrl").getValue();
        Integer port = (Integer) getAttribute("port").getValue();
        String username = (String) getAttribute("username").getValue();
        String email = (String) getAttribute("email").getValue();
        String password = (String) getAttribute("password").getValue();
        
        // Validate inputs
        if (serverUrl == null || port == null || username == null || email == null || password == null) {
            setErrorResult(false, "Server URL, port, username, email, and password are required", null);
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
        
        // Execute account creation asynchronously
        CompletableFuture.runAsync(() -> {
            try {
                createAccount(finalBaseUrl, username, email, password);
            } catch (Exception e) {
                setErrorResult(false, "Error during account creation: " + e.getMessage(), e.toString());
            }
        });
    }
    
    private void createAccount(String baseUrl, String username, String email, String password) {
        try {
            // Create connection
            URL url = new URL(baseUrl + "/api/signup");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setDoOutput(true);

            // Create JSON request body
            JSONObject signupData = new JSONObject();
            signupData.put("username", username);
            signupData.put("email", email);
            signupData.put("password", password);

            // Send request
            try (OutputStream os = conn.getOutputStream()) {
                byte[] input = signupData.toString().getBytes(StandardCharsets.UTF_8);
                os.write(input, 0, input.length);
            }

            // Get response
            int responseCode = conn.getResponseCode();
            StringBuilder response = new StringBuilder();
            
            // Read response body
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(
                            responseCode >= 400 ? conn.getErrorStream() : conn.getInputStream(),
                            StandardCharsets.UTF_8))) {
                String responseLine;
                while ((responseLine = br.readLine()) != null) {
                    response.append(responseLine.trim());
                }
            }
            
            // Process response
            if (responseCode == 200) {
                // Parse JSON response
                JSONObject jsonResponse = new JSONObject(response.toString());
                String userId = jsonResponse.getString("id");
                String token = jsonResponse.getString("token");
                setSuccessResult(true, "Account created successfully with ID: " + userId, response.toString(), userId, token);
            } else {
                // Handle specific error cases
                String errorMessage = "Account creation failed with status code: " + responseCode;
                if (responseCode == 400 && response.toString().contains("Email already exists")) {
                    errorMessage = "Account creation failed: Email already exists";
                }
                setErrorResult(false, errorMessage, response.toString());
            }
        } catch (Exception e) {
            setErrorResult(false, "Error during account creation: " + e.getMessage(), e.toString());
            e.printStackTrace();
        }
    }
    
    private void setSuccessResult(boolean success, String message, String rawResponse, String userId, String token) {
        setAttribute("success", success);
        setAttribute("message", message);
        setAttribute("rawResponse", rawResponse);
        setAttribute("userId", userId);
        setAttribute("token", token);
    }
    
    private void setErrorResult(boolean success, String message, String rawResponse) {
        setAttribute("success", success);
        setAttribute("message", message);
        setAttribute("rawResponse", rawResponse);
        setAttribute("userId", null);
        setAttribute("token", null);
    }
}