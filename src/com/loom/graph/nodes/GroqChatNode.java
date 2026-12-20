package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.Env;
import com.loom.NumberConverter;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class GroqChatNode extends Node {
    {
        nodeDescription = "Calls Groq chat completions with message/history, optional tools and structured response settings, and sampling controls. Supports streaming and returns text, tool-call requests, updated history, usage, and finish reason.";
    }

    private static final String GROQ_API_BASE_URL = "https://api.groq.com/openai/v1";
    private String apiKey;

    public GroqChatNode(Graph graph) {
        super(graph);
        
        // Required input attributes
        addAttribute(new Attribute(this, String.class, "apiKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
        
        // Optional input attributes
        addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "stop", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "responseFormat", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "tools", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "toolChoice", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "seed", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "user", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "streamOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "finalOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "usage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "finishReason", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "toolCalls", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "hasToolCalls", IOState.OUTPUT, false));
        
        // Configuration attributes with defaults
        Attribute temperature = new Attribute(this, Double.class, "temperature", IOState.INPUT, false);
        temperature.setValue(1.0);
        addAttribute(temperature);
        
        Attribute maxTokens = new Attribute(this, Integer.class, "maxTokens", IOState.INPUT, false);
        maxTokens.setValue(1024);
        addAttribute(maxTokens);
        
        Attribute topP = new Attribute(this, Double.class, "topP", IOState.INPUT, false);
        topP.setValue(1.0);
        addAttribute(topP);
        
        Attribute frequencyPenalty = new Attribute(this, Double.class, "frequencyPenalty", IOState.INPUT, false);
        frequencyPenalty.setValue(0.0);
        addAttribute(frequencyPenalty);
        
        Attribute presencePenalty = new Attribute(this, Double.class, "presencePenalty", IOState.INPUT, false);
        presencePenalty.setValue(0.0);
        addAttribute(presencePenalty);
        
        Attribute stream = new Attribute(this, Boolean.class, "stream", IOState.INPUT, false);
        stream.setValue(false);
        addAttribute(stream);
        
        Attribute parallelToolCalls = new Attribute(this, Boolean.class, "parallelToolCalls", IOState.INPUT, false);
        parallelToolCalls.setValue(true);
        addAttribute(parallelToolCalls);
        
        Attribute n = new Attribute(this, Integer.class, "n", IOState.INPUT, false);
        n.setValue(1);
        addAttribute(n);
    }

    /**
     * Performs streaming chat completion with Groq API
     * 
     * @param node The node instance for updating attributes
     * @param apiKey The Groq API key
     * @param messages The conversation messages
     * @param model The model name
     * @param options The generation options
     * @param currentChatlog The current chatlog to update during streaming
     * @return ChatCompletionResult containing the response and metadata
     * @throws Exception if the request fails
     */
    public static ChatCompletionResult performStreamingChat(GroqChatNode node, String apiKey, 
            JSONArray messages, String model, JSONObject options, JSONArray currentChatlog) throws Exception {
        
        // Prepare the request payload
        JSONObject payload = new JSONObject();
        payload.put("model", model);
        payload.put("messages", messages);
        payload.put("stream", true);
        
        // Add all options to the payload
        for (String key : options.keySet()) {
            payload.put(key, options.get(key));
        }
        
        System.out.println("Groq streaming request payload: " + payload.toString(2));
        
        // Make the HTTP request
        URL url = new URL(GROQ_API_BASE_URL + "/chat/completions");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Authorization", "Bearer " + apiKey);
        connection.setRequestProperty("Accept", "application/json");
        connection.setDoOutput(true);
        connection.setDoInput(true);
        
        // Set timeouts
        connection.setConnectTimeout(30000); // 30 seconds
        connection.setReadTimeout(300000); // 5 minutes for streaming
        connection.setInstanceFollowRedirects(false);
        
        // Send the request
        try (OutputStream os = connection.getOutputStream()) {
            byte[] input = payload.toString().getBytes("utf-8");
            os.write(input, 0, input.length);
            os.flush();
        }
        
        // Check response code
        int responseCode = connection.getResponseCode();
        if (responseCode != 200) {
            String errorResponse = "";
            try (BufferedReader errorReader = new BufferedReader(
                    new InputStreamReader(connection.getErrorStream(), "utf-8"))) {
                String line;
                StringBuilder errorBuilder = new StringBuilder();
                while ((line = errorReader.readLine()) != null) {
                    errorBuilder.append(line).append("\n");
                }
                errorResponse = errorBuilder.toString();
            } catch (Exception e) {
                // Ignore error reading error stream
            }
            throw new IOException("HTTP " + responseCode + ": " + connection.getResponseMessage()
                    + (errorResponse.isEmpty() ? "" : "\nError details: " + errorResponse));
        }
        
        // Read the streaming response
        StringBuilder fullContent = new StringBuilder();
        JSONArray toolCalls = new JSONArray();
        JSONObject finalResponse = null;
        String finishReason = null;
        JSONObject usage = null;
        boolean hasToolCalls = false;
        
        // Find the assistant message index in the chatlog to update
        int assistantMessageIndex = findAssistantMessageIndex(currentChatlog);
        
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                
                // Handle server-sent events format
                if (line.startsWith("data: ")) {
                    String data = line.substring(6);
                    
                    if ("[DONE]".equals(data)) {
                        System.out.println("\nGroq streaming completed.");
                        break;
                    }
                    
                    try {
                        JSONObject chunk = new JSONObject(data);
                        
                        if (chunk.has("choices")) {
                            JSONArray choices = chunk.getJSONArray("choices");
                            if (choices.length() > 0) {
                                JSONObject choice = choices.getJSONObject(0);
                                
                                if (choice.has("delta")) {
                                    JSONObject delta = choice.getJSONObject("delta");
                                    
                                    // Handle regular content
                                    if (delta.has("content") && !delta.isNull("content")) {
                                        String content = delta.getString("content");
                                        fullContent.append(content);
                                        
                                        // Update stream output
                                        if (node != null && node.hasAttribute("streamOutput")) {
                                            node.setAttribute("streamOutput", fullContent.toString());
                                        }
                                        
                                        // Update the assistant message in the chatlog during streaming
                                        if (node != null && assistantMessageIndex >= 0) {
                                            JSONObject assistantMsg = currentChatlog.getJSONObject(assistantMessageIndex);
                                            assistantMsg.put("content", fullContent.toString());
                                            currentChatlog.put(assistantMessageIndex, assistantMsg);
                                            node.setAttribute("newChatlog", currentChatlog);
                                        }
                                    }
                                    
                                    // Handle tool calls
                                    if (delta.has("tool_calls")) {
                                        hasToolCalls = true;
                                        JSONArray deltaToolCalls = delta.getJSONArray("tool_calls");
                                        
                                        for (int i = 0; i < deltaToolCalls.length(); i++) {
                                            JSONObject deltaToolCall = deltaToolCalls.getJSONObject(i);
                                            int index = deltaToolCall.getInt("index");
                                            
                                            // Ensure toolCalls array is large enough
                                            while (toolCalls.length() <= index) {
                                                toolCalls.put(new JSONObject());
                                            }
                                            
                                            JSONObject toolCall = toolCalls.getJSONObject(index);
                                            
                                            // Merge the delta into the existing tool call
                                            if (deltaToolCall.has("id")) {
                                                toolCall.put("id", deltaToolCall.getString("id"));
                                            }
                                            if (deltaToolCall.has("type")) {
                                                toolCall.put("type", deltaToolCall.getString("type"));
                                            }
                                            if (deltaToolCall.has("function")) {
                                                JSONObject deltaFunction = deltaToolCall.getJSONObject("function");
                                                JSONObject function = toolCall.optJSONObject("function");
                                                if (function == null) {
                                                    function = new JSONObject();
                                                    toolCall.put("function", function);
                                                }
                                                
                                                if (deltaFunction.has("name")) {
                                                    function.put("name", deltaFunction.getString("name"));
                                                }
                                                if (deltaFunction.has("arguments")) {
                                                    String existingArgs = function.optString("arguments", "");
                                                    function.put("arguments", existingArgs + deltaFunction.getString("arguments"));
                                                }
                                            }
                                            
                                            toolCalls.put(index, toolCall);
                                        }
                                        
                                        // Update tool calls in real-time
                                        if (node != null) {
                                            node.setAttribute("toolCalls", toolCalls);
                                            node.setAttribute("hasToolCalls", true);
                                            
                                            // Update chatlog with tool calls
                                            if (assistantMessageIndex >= 0) {
                                                JSONObject assistantMsg = currentChatlog.getJSONObject(assistantMessageIndex);
                                                assistantMsg.put("tool_calls", toolCalls);
                                                currentChatlog.put(assistantMessageIndex, assistantMsg);
                                                node.setAttribute("newChatlog", currentChatlog);
                                            }
                                        }
                                    }
                                }
                                
                                if (choice.has("finish_reason") && !choice.isNull("finish_reason")) {
                                    finishReason = choice.getString("finish_reason");
                                }
                            }
                        }
                        
                        if (chunk.has("usage")) {
                            usage = chunk.getJSONObject("usage");
                        }
                        
                        finalResponse = chunk;
                        
                    } catch (Exception e) {
                        System.err.println("Error parsing Groq streaming chunk: " + e.getMessage());
                        System.err.println("Problematic line: " + data);
                        // Continue reading other chunks
                    }
                }
            }
        } finally {
            connection.disconnect();
        }
        
        // Create result object
        ChatCompletionResult result = new ChatCompletionResult();
        result.content = fullContent.toString();
        result.finishReason = finishReason;
        result.usage = usage;
        result.finalResponse = finalResponse;
        result.toolCalls = toolCalls;
        result.hasToolCalls = hasToolCalls;
        
        return result;
    }
    
    /**
     * Performs non-streaming chat completion with Groq API
     */
    public static ChatCompletionResult performNonStreamingChat(String apiKey, JSONArray messages, 
            String model, JSONObject options) throws Exception {
        
        // Prepare the request payload
        JSONObject payload = new JSONObject();
        payload.put("model", model);
        payload.put("messages", messages);
        payload.put("stream", false);
        
        // Add all options to the payload
        for (String key : options.keySet()) {
            payload.put(key, options.get(key));
        }
        
        
        // Make the HTTP request
        URL url = new URL(GROQ_API_BASE_URL + "/chat/completions");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Authorization", "Bearer " + apiKey);
        connection.setRequestProperty("Accept", "application/json");
        connection.setDoOutput(true);
        connection.setDoInput(true);
        
        // Set timeouts
        connection.setConnectTimeout(30000);
        connection.setReadTimeout(120000); // 2 minutes for non-streaming
        
        // Send the request
        try (OutputStream os = connection.getOutputStream()) {
            byte[] input = payload.toString().getBytes("utf-8");
            os.write(input, 0, input.length);
            os.flush();
        }
        
        // Check response code
        int responseCode = connection.getResponseCode();
        if (responseCode != 200) {
            String errorResponse = "";
            try (BufferedReader errorReader = new BufferedReader(
                    new InputStreamReader(connection.getErrorStream(), "utf-8"))) {
                String line;
                StringBuilder errorBuilder = new StringBuilder();
                while ((line = errorReader.readLine()) != null) {
                    errorBuilder.append(line).append("\n");
                }
                errorResponse = errorBuilder.toString();
            } catch (Exception e) {
                // Ignore error reading error stream
            }
            throw new IOException("HTTP " + responseCode + ": " + connection.getResponseMessage()
                    + (errorResponse.isEmpty() ? "" : "\nError details: " + errorResponse));
        }
        
        // Read the response
        StringBuilder responseBuilder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                responseBuilder.append(line);
            }
        } finally {
            connection.disconnect();
        }
        
        JSONObject response = new JSONObject(responseBuilder.toString());
        
        // Extract content from response
        String content = "";
        String finishReason = null;
        JSONObject usage = null;
        JSONArray toolCalls = new JSONArray();
        boolean hasToolCalls = false;
        
        if (response.has("choices")) {
            JSONArray choices = response.getJSONArray("choices");
            if (choices.length() > 0) {
                JSONObject choice = choices.getJSONObject(0);
                if (choice.has("message")) {
                    JSONObject message = choice.getJSONObject("message");
                    if (message.has("content") && !message.isNull("content")) {
                        content = message.getString("content");
                    }
                    if (message.has("tool_calls")) {
                        toolCalls = message.getJSONArray("tool_calls");
                        hasToolCalls = true;
                    }
                }
                if (choice.has("finish_reason")) {
                    finishReason = choice.getString("finish_reason");
                }
            }
        }
        
        if (response.has("usage")) {
            usage = response.getJSONObject("usage");
        }
        
        // Create result object
        ChatCompletionResult result = new ChatCompletionResult();
        result.content = content;
        result.finishReason = finishReason;
        result.usage = usage;
        result.finalResponse = response;
        result.toolCalls = toolCalls;
        result.hasToolCalls = hasToolCalls;
        
        return result;
    }
    
    /**
     * Helper method to find the index of the last assistant message in the chatlog
     */
    private static int findAssistantMessageIndex(JSONArray chatlog) {
        for (int i = chatlog.length() - 1; i >= 0; i--) {
            JSONObject msg = chatlog.getJSONObject(i);
            if ("assistant".equals(msg.optString("role"))) {
                return i;
            }
        }
        return -1; // No assistant message found
    }

    @Override
    public void execute() {
        String apiKey = getAttributeValueAs("apiKey", String.class);
        if(apiKey == null || apiKey.isBlank()) {
			apiKey = Env.get("GROQ_API_KEY");
		}
        String model = (String) getAttribute("model").getValue();
        String message = (String) getAttribute("message").getValue();
        String system = (String) getAttribute("system").getValue();
        String user = (String) getAttribute("user").getValue();
        
        // Get configuration values
        Double temperature = NumberConverter.toDouble((Number) getAttribute("temperature").getValue());
        Integer maxTokens = NumberConverter.toInteger((Number) getAttribute("maxTokens").getValue());
        Double topP = NumberConverter.toDouble((Number) getAttribute("topP").getValue());
        Double frequencyPenalty = NumberConverter.toDouble((Number) getAttribute("frequencyPenalty").getValue());
        Double presencePenalty = NumberConverter.toDouble((Number) getAttribute("presencePenalty").getValue());
        Integer seed = getAttribute("seed").getValue() != null ? 
            NumberConverter.toInteger((Number) getAttribute("seed").getValue()) : null;
        Integer n = NumberConverter.toInteger((Number) getAttribute("n").getValue());
        Boolean parallelToolCalls = getAttributeValueAs("parallelToolCalls", Boolean.class);
        Boolean useStreaming = getAttributeValueAs("stream", Boolean.class);
        
        if (useStreaming == null) {
            useStreaming = false; // Default to non-streaming
        }
        
        // Get complex objects
        Object stopObj = getAttribute("stop").getValue();
        Object responseFormatObj = getAttribute("responseFormat").getValue();
        Object toolsObj = getAttribute("tools").getValue();
        Object toolChoiceObj = getAttribute("toolChoice").getValue();
        
        // Build options object
        JSONObject options = new JSONObject();
        if (temperature != null) options.put("temperature", temperature);
        if (maxTokens != null) options.put("max_completion_tokens", maxTokens);
        if (topP != null) options.put("top_p", topP);
        if (frequencyPenalty != null) options.put("frequency_penalty", frequencyPenalty);
        if (presencePenalty != null) options.put("presence_penalty", presencePenalty);
        if (seed != null) options.put("seed", seed);
        if (n != null) options.put("n", n);
        if (parallelToolCalls != null) options.put("parallel_tool_calls", parallelToolCalls);
        if (user != null && !user.isEmpty()) options.put("user", user);
        
        // Handle stop sequences
        if (stopObj != null) {
            if (stopObj instanceof JSONArray) {
                options.put("stop", stopObj);
            } else if (stopObj instanceof String && !((String) stopObj).isEmpty()) {
                try {
                    JSONArray stopArray = new JSONArray((String) stopObj);
                    options.put("stop", stopArray);
                } catch (Exception e) {
                    // Try as comma-separated string
                    String[] stops = ((String) stopObj).split(",");
                    JSONArray stopArray = new JSONArray();
                    for (String stop : stops) {
                        stopArray.put(stop.trim());
                    }
                    options.put("stop", stopArray);
                }
            }
        }
        
        // Handle response format
        if (responseFormatObj != null) {
            if (responseFormatObj instanceof JSONObject) {
                options.put("response_format", responseFormatObj);
            } else if (responseFormatObj instanceof String && !((String) responseFormatObj).isEmpty()) {
                try {
                    JSONObject responseFormat = new JSONObject((String) responseFormatObj);
                    options.put("response_format", responseFormat);
                } catch (Exception e) {
                    System.err.println("Error parsing response format: " + e.getMessage());
                }
            }
        }
        
        // Handle tools
        if (toolsObj != null) {
            if (toolsObj instanceof JSONArray) {
                options.put("tools", toolsObj);
            } else if (toolsObj instanceof String && !((String) toolsObj).isEmpty()) {
                try {
                    JSONArray tools = new JSONArray((String) toolsObj);
                    options.put("tools", tools);
                } catch (Exception e) {
                    System.err.println("Error parsing tools: " + e.getMessage());
                }
            }
        }
        
        // Handle tool choice
        if (toolChoiceObj != null) {
            if (toolChoiceObj instanceof JSONObject) {
                options.put("tool_choice", toolChoiceObj);
            } else if (toolChoiceObj instanceof String && !((String) toolChoiceObj).isEmpty()) {
                try {
                    // Try as JSON object first
                    JSONObject toolChoice = new JSONObject((String) toolChoiceObj);
                    options.put("tool_choice", toolChoice);
                } catch (Exception e) {
                    // Use as string value (like "auto", "none", "required")
                    options.put("tool_choice", toolChoiceObj);
                }
            }
        }
        
        // Parse chatlog
        JSONArray chatlog = new JSONArray();
        Object chatlogInput = getAttribute("chatlog").getValue();
        if (chatlogInput instanceof JSONArray) {
            chatlog = (JSONArray) chatlogInput;
        } else if (chatlogInput instanceof String && !((String) chatlogInput).isEmpty()) {
            try {
                chatlog = new JSONArray(chatlogInput.toString());
            } catch (Exception e) {
                System.err.println("Error parsing chatlog string to JSONArray: " + e.getMessage());
            }
        }
        
        // Build messages array
        JSONArray messages = new JSONArray();
        
        // Add system message if provided
        if (system != null && !system.isEmpty()) {
            messages.put(new JSONObject().put("role", "system").put("content", system));
        }
        
        // Add previous chat messages
        for (int i = 0; i < chatlog.length(); i++) {
            messages.put(chatlog.getJSONObject(i));
        }
        
        // Initialize the new chatlog with existing messages
        JSONArray newChatlog = new JSONArray(chatlog.toString());
        
        // Add the current user message
        if (message != null && !message.isEmpty()) {
            JSONObject userMessage = new JSONObject().put("role", "user").put("content", message);
            messages.put(userMessage);
            newChatlog.put(userMessage);
            
            // Add an initial empty assistant message to the chatlog for streaming updates
            JSONObject assistantMessage = new JSONObject().put("role", "assistant").put("content", "");
            newChatlog.put(assistantMessage);
            
            // Update the newChatlog attribute
            setAttribute("newChatlog", newChatlog);
        }
        
        try {
            String aiMessage;
            String finishReason = null;
            JSONObject usage = null;
            JSONArray toolCalls = new JSONArray();
            boolean hasToolCalls = false;
            
            if (useStreaming) {
                // Use streaming chat completion
                ChatCompletionResult result = performStreamingChat(this, apiKey, messages, model, options, newChatlog);
                aiMessage = result.content;
                finishReason = result.finishReason;
                usage = result.usage;
                toolCalls = result.toolCalls;
                hasToolCalls = result.hasToolCalls;
            } else {
                // Use non-streaming chat completion
                ChatCompletionResult result = performNonStreamingChat(apiKey, messages, model, options);
                aiMessage = result.content;
                finishReason = result.finishReason;
                usage = result.usage;
                toolCalls = result.toolCalls;
                hasToolCalls = result.hasToolCalls;
                
                // Update the assistant message with final content and tool calls
                if (newChatlog.length() > 0) {
                    JSONObject assistantMsg = newChatlog.getJSONObject(newChatlog.length() - 1);
                    assistantMsg.put("content", aiMessage);
                    if (hasToolCalls) {
                        assistantMsg.put("tool_calls", toolCalls);
                    }
                    newChatlog.put(newChatlog.length() - 1, assistantMsg);
                    setAttribute("newChatlog", newChatlog);
                }
            }
            
            // Set output attributes
            setAttribute("streamOutput", aiMessage);
            setAttribute("finalOutput", aiMessage);
            setAttribute("toolCalls", toolCalls);
            setAttribute("hasToolCalls", hasToolCalls);
            if (finishReason != null) {
                setAttribute("finishReason", finishReason);
            }
            if (usage != null) {
                setAttribute("usage", usage);
            }
            
        } catch (Exception e) {
            String errorMessage = "Error: " + e.getMessage();
            setAttribute("streamOutput", errorMessage);
            setAttribute("finalOutput", errorMessage);
            setAttribute("toolCalls", new JSONArray());
            setAttribute("hasToolCalls", false);
            setAttribute("newChatlog", new JSONArray());
            e.printStackTrace();
        }
    }
    
    /**
     * Result class for chat completion operations
     */
    public static class ChatCompletionResult {
        public String content;
        public String finishReason;
        public JSONObject usage;
        public JSONObject finalResponse;
        public JSONArray toolCalls;
        public boolean hasToolCalls;
    }
}