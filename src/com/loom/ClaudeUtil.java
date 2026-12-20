package com.loom;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

public class ClaudeUtil {
    private static final String API_URL = "https://api.anthropic.com/v1/messages";
    private static final String DEFAULT_MODEL = "claude-4-sonnet-20241022";
    private static final int DEFAULT_MAX_TOKENS = 1024;
    private static final float DEFAULT_TEMPERATURE = 1.0f;
    
    private final String apiKey;
    private final JSONArray chatHistory;
    private String systemMessage;
    private final HttpClient httpClient;
    private String model;
    private int maxTokens;
    private float temperature;
    private Float topP;
    private Integer topK;
    private List<String> stopSequences;
    private JSONObject metadata;
    private boolean nsfwFilter = true;
    
    public ClaudeUtil(String apiKey) {
        this(apiKey, DEFAULT_MODEL);
    }
    
    public ClaudeUtil(String apiKey, String model) {
        this.apiKey = apiKey;
        this.model = model;
        this.chatHistory = new JSONArray();
        this.systemMessage = null;
        this.maxTokens = DEFAULT_MAX_TOKENS;
        this.temperature = DEFAULT_TEMPERATURE;
        this.topP = null;
        this.topK = null;
        this.stopSequences = new ArrayList<>();
        this.metadata = null;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .build();
        this.nsfwFilter = true;
    }
    
    /**
     * Sends a message to Claude and returns the response
     * 
     * @param message The message to send
     * @return Claude's response
     */
    public String sendMessage(String message) {
        try {
            // NSFW filter check before sending to Anthropic
            if (nsfwFilter) {
                if (isNsfw(message)) {
                    throw new ClaudeApiException("Blocked by NSFW filter: message not sent to Anthropic.");
                }
            }
            // Add user message to history
            addMessageToHistory("user", message);
            
            // Create request body
            JSONObject requestBody = buildRequestBody(false);
            
            // Build HTTP request
            HttpRequest request = buildHttpRequest(requestBody);
                
            // Send request and get response
            HttpResponse<String> response = httpClient.send(request, 
                HttpResponse.BodyHandlers.ofString());
                
            // Handle response
            return handleResponse(response);
            
        } catch (Exception e) {
            throw new ClaudeApiException("Error communicating with Claude API: " + 
                e.getMessage(), e);
        }
    }
    
    /**
     * Sends a message to Claude with streaming response
     * 
     * @param message The message to send
     * @param streamHandler Consumer to handle streaming chunks
     * @return CompletableFuture that completes when streaming is done
     */
    public CompletableFuture<String> sendMessageStreaming(String message, 
                                                         Consumer<String> streamHandler) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                // NSFW filter check before sending to Anthropic
                if (nsfwFilter) {
                    if (isNsfw(message)) {
                        throw new ClaudeApiException("Blocked by NSFW filter: message not sent to Anthropic.");
                    }
                }
                // Add user message to history
                addMessageToHistory("user", message);
                
                // Create request body
                JSONObject requestBody = buildRequestBody(true);
                
                // Build HTTP request
                HttpRequest request = buildHttpRequest(requestBody);
                
                // Send streaming request
                StringBuilder fullResponse = new StringBuilder();
                
                httpClient.send(request, HttpResponse.BodyHandlers.ofLines())
                    .body()
                    .forEach(line -> {
                        if (line.startsWith("data: ")) {
                            String data = line.substring(6);
                            if (!data.equals("[DONE]")) {
                                try {
                                    JSONObject event = new JSONObject(data);
                                    String eventType = event.getString("type");
                                    
                                    if ("content_block_delta".equals(eventType)) {
                                        JSONObject delta = event.getJSONObject("delta");
                                        if (delta.has("text")) {
                                            String text = delta.getString("text");
                                            fullResponse.append(text);
                                            streamHandler.accept(text);
                                        }
                                    }
                                } catch (Exception e) {
                                    // Ignore parsing errors for incomplete chunks
                                }
                            }
                        }
                    });
                
                String response = fullResponse.toString();
                addMessageToHistory("assistant", response);
                return response;
                
            } catch (Exception e) {
                throw new ClaudeApiException("Error in streaming communication with Claude API: " + 
                    e.getMessage(), e);
            }
        });
    }
    
    /**
     * Builds the request body for the API call
     */
    private JSONObject buildRequestBody(boolean streaming) {
        JSONObject requestBody = new JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("messages", chatHistory);
        
        // Add system message if present
        if (systemMessage != null && !systemMessage.isEmpty()) {
            requestBody.put("system", systemMessage);
        }
        
        // Add optional parameters
        if (temperature != DEFAULT_TEMPERATURE) {
            requestBody.put("temperature", temperature);
        }
        
        if (topP != null) {
           // requestBody.put("top_p", topP);
        }
        
        if (topK != null) {
           // requestBody.put("top_k", topK);
        }
        
        if (!stopSequences.isEmpty()) {
            requestBody.put("stop_sequences", new JSONArray(stopSequences));
        }
        
        if (metadata != null) {
            requestBody.put("metadata", metadata);
        }
        
        if (streaming) {
            requestBody.put("stream", true);
        }
        
        return requestBody;
    }
    
    /**
     * Builds the HTTP request
     */
    private HttpRequest buildHttpRequest(JSONObject requestBody) {
        return HttpRequest.newBuilder()
            .uri(URI.create(API_URL))
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody.toString()))
            .build();
    }
    
    /**
     * Handles the API response
     */
    private String handleResponse(HttpResponse<String> response) throws Exception {
        if (response.statusCode() != 200) {
            handleErrorResponse(response);
        }
        
        // Parse response
        JSONObject responseJson = new JSONObject(response.body());
        
        // Check for error in response body
        if (responseJson.has("type") && "error".equals(responseJson.getString("type"))) {
            handleErrorResponse(responseJson);
        }
        
        // Extract content from the new response format
        JSONArray content = responseJson.getJSONArray("content");
        StringBuilder responseText = new StringBuilder();
        
        for (int i = 0; i < content.length(); i++) {
            JSONObject contentBlock = content.getJSONObject(i);
            if ("text".equals(contentBlock.getString("type"))) {
                responseText.append(contentBlock.getString("text"));
            }
        }
        
        String response2 = responseText.toString();
        addMessageToHistory("assistant", response2);
        return response2;
    }
    
    /**
     * Handles error responses
     */
    private void handleErrorResponse(HttpResponse<String> response) throws Exception {
        String errorBody = response.body();
        try {
            JSONObject errorJson = new JSONObject(errorBody);
            if (errorJson.has("error")) {
                JSONObject error = errorJson.getJSONObject("error");
                String errorType = error.getString("type");
                String errorMessage = error.getString("message");
                throw new ClaudeApiException("API Error (" + errorType + "): " + errorMessage);
            }
        } catch (Exception e) {
            // If we can't parse the error JSON, throw with status code
            throw new ClaudeApiException("API returned status code " + 
                response.statusCode() + ": " + errorBody);
        }
    }
    
    /**
     * Handles error responses from response body
     */
    private void handleErrorResponse(JSONObject responseJson) throws Exception {
        JSONObject error = responseJson.getJSONObject("error");
        String errorType = error.getString("type");
        String errorMessage = error.getString("message");
        throw new ClaudeApiException("API Error (" + errorType + "): " + errorMessage);
    }
    
    // Configuration methods
    
    public void setModel(String model) {
        this.model = model;
    }
    
    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }
    
    public void setTemperature(float temperature) {
        if (temperature < 0.0f || temperature > 1.0f) {
            throw new IllegalArgumentException("Temperature must be between 0.0 and 1.0");
        }
        this.temperature = temperature;
    }
    
    public void setTopP(float topP) {
        if (topP <= 0.0f || topP > 1.0f) {
            throw new IllegalArgumentException("top_p must be between 0.0 and 1.0");
        }
        this.topP = topP;
    }
    
    public void setTopK(int topK) {
        if (topK <= 0) {
            throw new IllegalArgumentException("top_k must be positive");
        }
        this.topK = topK;
    }
    
    public void addStopSequence(String stopSequence) {
        this.stopSequences.add(stopSequence);
    }
    
    public void clearStopSequences() {
        this.stopSequences.clear();
    }
    
    public void setMetadata(JSONObject metadata) {
        this.metadata = metadata;
    }
    
    /**
     * Sets the system message for the conversation
     * 
     * @param system The system message
     */
    public void setSystemMessage(String system) {
        this.systemMessage = system;
    }
    
    /**
     * Adds a message to the chat history
     * 
     * @param role    Either "user" or "assistant"
     * @param content The message content
     */
    public void addMessageToHistory(String role, String content) {
        if (!role.equals("user") && !role.equals("assistant")) {
            throw new IllegalArgumentException(
                "Role must be either 'user' or 'assistant'");
        }
        JSONObject message = new JSONObject()
            .put("role", role)
            .put("content", content);
        chatHistory.put(message);
    }
    
    /**
     * Get the full chat history
     * 
     * @return List of messages with roles and content
     */
    public List<Message> getChatHistory() {
        List<Message> history = new ArrayList<>();
        for (int i = 0; i < chatHistory.length(); i++) {
            JSONObject msg = chatHistory.getJSONObject(i);
            history.add(new Message(msg.getString("role"), 
                msg.getString("content")));
        }
        return history;
    }
    
    /**
     * Clear the chat history
     */
    public void clearHistory() {
        chatHistory.clear();
    }
    
    public String getApiKey() {
        return apiKey;
    }
    
    public String getModel() {
        return model;
    }
    
    public int getMaxTokens() {
        return maxTokens;
    }
    
    public float getTemperature() {
        return temperature;
    }
    
    /**
     * Enable or disable NSFW filtering (default: true)
     */
    public void setNsfwFilter(boolean nsfwFilter) {
        this.nsfwFilter = nsfwFilter;
    }
    
    /**
     * Uses Ollama llama3.2 to check if the message is NSFW. Returns true if NSFW, false otherwise.
     */
    private boolean isNsfw(String message) {
        try {
            // Use a strict system prompt for NSFW detection
            String nsfwPrompt = "You are an NSFW content detector. If the following is not safe for work, reply 'NSFW'. Otherwise, reply 'OK'.\n\nCONTENT:\n" + message;
            org.json.JSONObject options = new org.json.JSONObject();
            String result = com.loom.ollama.OllamaUtility.generateCompletion("llama3.2", nsfwPrompt, options);
            return result.trim().toLowerCase().contains("nsfw");
        } catch (Exception e) {
        	e.printStackTrace();
            // If the filter fails, be safe and block
            return true;
        }
    }
    
    /**
     * Custom exception for Claude API errors
     */
    public static class ClaudeApiException extends RuntimeException {
        public ClaudeApiException(String message) {
            super(message);
        }
        
        public ClaudeApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }
    
    /**
     * Class to represent a message
     */
    public static class Message {
        private final String role;
        private final String content;
        
        public Message(String role, String content) {
            this.role = role;
            this.content = content;
        }
        
        public String getRole() {
            return role;
        }
        
        public String getContent() {
            return content;
        }
        
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            Message message = (Message) o;
            return Objects.equals(role, message.role) && 
                   Objects.equals(content, message.content);
        }
        
        @Override
        public int hashCode() {
            return Objects.hash(role, content);
        }
        
        @Override
        public String toString() {
            return "Message{" +
                   "role='" + role + '\'' +
                   ", content='" + content + '\'' +
                   '}';
        }
    }
 // Add these methods to your existing ClaudeUtil class

    /**
     * Send a message with tools support (non-streaming)
     */
    public String sendMessageWithTools(String message, JSONArray tools) {
        try {
            // NSFW filter check before sending to Anthropic
            if (nsfwFilter) {
                if (isNsfw(message)) {
                    throw new ClaudeApiException("Blocked by NSFW filter: message not sent to Anthropic.");
                }
            }
            
            // Add user message to history
            addMessageToHistory("user", message);
            
            // Create request body with tools
            JSONObject requestBody = buildRequestBodyWithTools(false, tools);
            
            // Build HTTP request
            HttpRequest request = buildHttpRequest(requestBody);
                
            // Send request and get response
            HttpResponse<String> response = httpClient.send(request, 
                HttpResponse.BodyHandlers.ofString());
                
            // Handle response (including tool calls)
            return handleToolResponse(response);
            
        } catch (Exception e) {
            throw new ClaudeApiException("Error communicating with Claude API: " + 
                e.getMessage(), e);
        }
    }

    /**
     * Send a message with tools support (streaming)
     */
    public CompletableFuture<String> sendMessageStreamingWithTools(String message, JSONArray tools, 
                                                                 Consumer<String> streamHandler) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                // NSFW filter check before sending to Anthropic
                if (nsfwFilter) {
                    if (isNsfw(message)) {
                        throw new ClaudeApiException("Blocked by NSFW filter: message not sent to Anthropic.");
                    }
                }
                
                // Add user message to history
                addMessageToHistory("user", message);
                
                // Create request body with tools
                JSONObject requestBody = buildRequestBodyWithTools(true, tools);
                
                // Build HTTP request
                HttpRequest request = buildHttpRequest(requestBody);
                
                // Send streaming request
                StringBuilder fullResponse = new StringBuilder();
                JSONArray toolCalls = new JSONArray();
                
                httpClient.send(request, HttpResponse.BodyHandlers.ofLines())
                    .body()
                    .forEach(line -> {
                        if (line.startsWith("data: ")) {
                            String data = line.substring(6);
                            if (!data.equals("[DONE]")) {
                                try {
                                    JSONObject event = new JSONObject(data);
                                    String eventType = event.getString("type");
                                    
                                    if ("content_block_delta".equals(eventType)) {
                                        JSONObject delta = event.getJSONObject("delta");
                                        if (delta.has("text")) {
                                            String text = delta.getString("text");
                                            fullResponse.append(text);
                                            streamHandler.accept(text);
                                        }
                                    } else if ("content_block_start".equals(eventType)) {
                                        JSONObject contentBlock = event.getJSONObject("content_block");
                                        if ("tool_use".equals(contentBlock.optString("type"))) {
                                            // Handle tool use block
                                            JSONObject toolCall = new JSONObject();
                                            toolCall.put("id", contentBlock.optString("id"));
                                            toolCall.put("name", contentBlock.optString("name"));
                                            toolCall.put("input", contentBlock.optJSONObject("input"));
                                            toolCalls.put(toolCall);
                                        }
                                    }
                                } catch (Exception e) {
                                    // Ignore parsing errors for incomplete chunks
                                }
                            }
                        }
                    });
                
                // Create a response that includes both text and tool calls
                String textResponse = fullResponse.toString();
                JSONObject completeResponse = new JSONObject();
                
                JSONArray content = new JSONArray();
                if (!textResponse.isEmpty()) {
                    content.put(new JSONObject()
                        .put("type", "text")
                        .put("text", textResponse));
                }
                
                // Add tool calls to content
                for (int i = 0; i < toolCalls.length(); i++) {
                    JSONObject toolCall = toolCalls.getJSONObject(i);
                    content.put(new JSONObject()
                        .put("type", "tool_use")
                        .put("id", toolCall.getString("id"))
                        .put("name", toolCall.getString("name"))
                        .put("input", toolCall.getJSONObject("input")));
                }
                
                completeResponse.put("content", content);
                
                // Add assistant message to history with full response
                addMessageToHistory("assistant", completeResponse.toString());
                return completeResponse.toString();
                
            } catch (Exception e) {
                throw new ClaudeApiException("Error in streaming communication with Claude API: " + 
                    e.getMessage(), e);
            }
        });
    }

    /**
     * Builds the request body for tool-enabled API calls
     */
    private JSONObject buildRequestBodyWithTools(boolean streaming, JSONArray tools) {
        JSONObject requestBody = new JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("messages", chatHistory);
        
        // Add system message if present
        if (systemMessage != null && !systemMessage.isEmpty()) {
            requestBody.put("system", systemMessage);
        }
        
        // Add tools if provided
        if (tools != null && tools.length() > 0) {
            requestBody.put("tools", tools);
        }
        
        // Add optional parameters
        if (temperature != DEFAULT_TEMPERATURE) {
            requestBody.put("temperature", temperature);
        }
        
        if (topP != null) {
           // requestBody.put("top_p", topP); // Commented out like in original
        }
        
        if (topK != null) {
           // requestBody.put("top_k", topK); // Commented out like in original
        }
        
        if (!stopSequences.isEmpty()) {
            requestBody.put("stop_sequences", new JSONArray(stopSequences));
        }
        
        if (metadata != null) {
            requestBody.put("metadata", metadata);
        }
        
        if (streaming) {
            requestBody.put("stream", true);
        }
        
        return requestBody;
    }

    /**
     * Handles the API response for tool-enabled requests
     */
    private String handleToolResponse(HttpResponse<String> response) throws Exception {
        if (response.statusCode() != 200) {
            handleErrorResponse(response);
        }
        
        // Parse response
        JSONObject responseJson = new JSONObject(response.body());
        
        // Check for error in response body
        if (responseJson.has("type") && "error".equals(responseJson.getString("type"))) {
            handleErrorResponse(responseJson);
        }
        
        // Extract content from the response format (including tool calls)
        JSONArray content = responseJson.getJSONArray("content");
        StringBuilder responseText = new StringBuilder();
        JSONArray toolCalls = new JSONArray();
        
        for (int i = 0; i < content.length(); i++) {
            JSONObject contentBlock = content.getJSONObject(i);
            String blockType = contentBlock.getString("type");
            
            if ("text".equals(blockType)) {
                responseText.append(contentBlock.getString("text"));
            } else if ("tool_use".equals(blockType)) {
                // Extract tool call information
                JSONObject toolCall = new JSONObject();
                toolCall.put("id", contentBlock.getString("id"));
                toolCall.put("name", contentBlock.getString("name"));
                toolCall.put("input", contentBlock.getJSONObject("input"));
                toolCalls.put(toolCall);
            }
        }
        
        // Create complete response including both text and tool calls
        JSONObject completeResponse = new JSONObject();
        completeResponse.put("content", content);
        completeResponse.put("text", responseText.toString());
        completeResponse.put("tool_calls", toolCalls);
        
        String fullResponseString = completeResponse.toString();
        addMessageToHistory("assistant", fullResponseString);
        return fullResponseString;
    }

    /**
     * Get the list of stop sequences
     */
    public List<String> getStopSequences() {
        return new ArrayList<>(stopSequences);
    }

    /**
     * Get the metadata
     */
    public JSONObject getMetadata() {
        return metadata;
    }

    /**
     * Get the system message
     */
    public String getSystemMessage() {
        return systemMessage;
    }

    /**
     * Get chat history as a list of Message objects (for compatibility)
     */
    public List<Message> getHistory() {
        return getChatHistory();
    }
}