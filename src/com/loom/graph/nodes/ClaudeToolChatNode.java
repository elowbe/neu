package com.loom.graph.nodes;

import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.Env;
import com.loom.ClaudeUtil;
import com.loom.NumberConverter;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@Deprecated
public class ClaudeToolChatNode extends Node {
    {
        nodeDescription = "Calls Anthropic's Messages API with optional images and tool definitions, returning answer text, tool-call requests, and updated history. Supports streaming and sampling settings; requested tools must be executed elsewhere.";
    }

    private ClaudeUtil claudeUtil;

    public ClaudeToolChatNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "apiKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
        addAttribute(new Attribute(this, BufferedImage.class, "image(s)", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "tools", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "streamOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "finalOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "toolCalls", IOState.OUTPUT, false));
        
        // Configuration attributes
        Attribute maxTokens = new Attribute(this, Integer.class, "maxTokens", IOState.INPUT, false);
        maxTokens.setValue(1024);
        addAttribute(maxTokens);
        
        Attribute temperature = new Attribute(this, Double.class, "temperature", IOState.INPUT, false);
        temperature.setValue(1.0);
        addAttribute(temperature);
        
        Attribute stopSequences = new Attribute(this, JSONArray.class, "stopSequences", IOState.INPUT, false);
        addAttribute(stopSequences);
        
        Attribute metadata = new Attribute(this, JSONObject.class, "metadata", IOState.INPUT, false);
        addAttribute(metadata);
        
        Attribute stream = new Attribute(this, Boolean.class, "stream", IOState.INPUT, false);
        stream.setValue(false);
        addAttribute(stream);
        
        // NSFW filter attribute (default: true)
        Attribute nsfwFilter = new Attribute(this, Boolean.class, "nsfwFilter", IOState.INPUT, false);
        nsfwFilter.setValue(true);
        addAttribute(nsfwFilter);
    }

    public static BufferedImage resizeImage(BufferedImage originalImage, int targetWidth, int targetHeight) {
        int originalWidth = originalImage.getWidth();
        int originalHeight = originalImage.getHeight();

        // Calculate the scaling factor to fit within target dimensions
        double widthRatio = (double) targetWidth / originalWidth;
        double heightRatio = (double) targetHeight / originalHeight;
        double scaleFactor = Math.min(widthRatio, heightRatio);

        // Calculate new dimensions
        int scaledWidth = (int) (originalWidth * scaleFactor);
        int scaledHeight = (int) (originalHeight * scaleFactor);

        // Create a new BufferedImage with the calculated dimensions
        Image scaledImage = originalImage.getScaledInstance(scaledWidth, scaledHeight, Image.SCALE_SMOOTH);
        BufferedImage resizedImage = new BufferedImage(scaledWidth, scaledHeight, BufferedImage.TYPE_INT_ARGB);

        // Draw the scaled image onto the new BufferedImage
        resizedImage.getGraphics().drawImage(scaledImage, 0, 0, null);

        return resizedImage;
    }

    /**
     * Convert Ollama tool format to Claude tool format
     * 
     * Ollama format:
     * {
     *   "type": "function",
     *   "function": {
     *     "name": "tool_name",
     *     "description": "Tool description",
     *     "parameters": { ... }
     *   }
     * }
     * 
     * Claude format:
     * {
     *   "name": "tool_name",
     *   "description": "Tool description", 
     *   "input_schema": { ... }
     * }
     */
    public static JSONArray convertOllamaToolsToClaudeTools(JSONArray ollamaTools) {
        if (ollamaTools == null) {
            return null;
        }
        
        JSONArray claudeTools = new JSONArray();
        
        for (int i = 0; i < ollamaTools.length(); i++) {
            JSONObject ollamaTool = ollamaTools.getJSONObject(i);
            JSONObject claudeTool = new JSONObject();
            
            if (ollamaTool.has("function")) {
                JSONObject function = ollamaTool.getJSONObject("function");
                claudeTool.put("name", function.getString("name"));
                claudeTool.put("description", function.getString("description"));
                
                if (function.has("parameters")) {
                    claudeTool.put("input_schema", function.getJSONObject("parameters"));
                }
            } else {
                // Direct format - assume it's already in Claude format or close to it
                claudeTool = new JSONObject(ollamaTool.toString());
            }
            
            claudeTools.put(claudeTool);
        }
        
        return claudeTools;
    }

    /**
     * Convert Claude tool calls to Ollama format for compatibility
     */
    public static JSONArray convertClaudeToolCallsToOllamaFormat(JSONArray claudeToolCalls) {
        if (claudeToolCalls == null) {
            return new JSONArray();
        }
        
        JSONArray ollamaToolCalls = new JSONArray();
        
        for (int i = 0; i < claudeToolCalls.length(); i++) {
            JSONObject claudeCall = claudeToolCalls.getJSONObject(i);
            JSONObject ollamaCall = new JSONObject();
            
            ollamaCall.put("id", claudeCall.optString("id", ""));
            ollamaCall.put("type", "function");
            
            JSONObject function = new JSONObject();
            function.put("name", claudeCall.optString("name", ""));
            function.put("arguments", claudeCall.optJSONObject("input"));
            
            ollamaCall.put("function", function);
            ollamaToolCalls.put(ollamaCall);
        }
        
        return ollamaToolCalls;
    }

    /**
     * Extract tool calls from Claude's response content
     */
    public static JSONArray extractToolCallsFromContent(JSONArray content) {
        JSONArray toolCalls = new JSONArray();
        
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.getJSONObject(i);
            if ("tool_use".equals(block.optString("type"))) {
                JSONObject toolCall = new JSONObject();
                toolCall.put("id", block.optString("id"));
                toolCall.put("name", block.optString("name"));
                toolCall.put("input", block.optJSONObject("input"));
                toolCalls.put(toolCall);
            }
        }
        
        return toolCalls;
    }

    /**
     * Result class for tool-enabled chat completion
     */
    public static class ToolChatCompletionResult {
        public String content;
        public JSONArray toolCalls;
        public boolean isCompleted;
        public JSONArray fullResponse; // Store full Claude response for debugging
    }

 
    static StringBuilder fullContent;
    /**
     * Performs streaming tool chat completion with Claude API
     */
    public static ToolChatCompletionResult performStreamingToolChat(ClaudeToolChatNode node, ClaudeUtil claudeUtil,
            String message, JSONArray tools, JSONArray currentChatlog) throws Exception {
        
       
        JSONArray toolCalls = new JSONArray();
        AtomicBoolean isCompleted = new AtomicBoolean(false);
        
        // Find the assistant message index in the chatlog to update
        final int assistantMessageIndex = findAssistantMessageIndex(currentChatlog);
        
        // Convert tools to Claude format
        JSONArray claudeTools = convertOllamaToolsToClaudeTools(tools);
        
        fullContent = new StringBuilder();
        // Perform streaming request with tools
        CompletableFuture<String> future = claudeUtil.sendMessageStreamingWithTools(message, claudeTools, chunk -> {
            fullContent.append(chunk);
            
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
        });
        
        // Wait for completion and get full response
        String finalResponse = future.get();
        isCompleted.set(true);
        
        // Parse the final response to extract tool calls and text
        try {
            JSONObject response = new JSONObject(finalResponse);
            
            if (response.has("content")) {
                JSONArray content = response.getJSONArray("content");
                toolCalls = extractToolCallsFromContent(content);
                
                // Extract text content
                StringBuilder textContent = new StringBuilder();
                for (int i = 0; i < content.length(); i++) {
                    JSONObject block = content.getJSONObject(i);
                    if ("text".equals(block.optString("type"))) {
                        textContent.append(block.optString("text"));
                    }
                }
                fullContent = new StringBuilder(textContent.toString());
            } else if (response.has("text")) {
                // Handle simplified response format
                fullContent = new StringBuilder(response.getString("text"));
                if (response.has("tool_calls")) {
                    toolCalls = response.getJSONArray("tool_calls");
                }
            }
        } catch (Exception e) {
            System.err.println("Error parsing tool response: " + e.getMessage());
            // Try to extract from response if it's just text
            if (finalResponse != null && !finalResponse.trim().startsWith("{")) {
                fullContent = new StringBuilder(finalResponse);
            }
        }
        
        // Create result object
        ToolChatCompletionResult result = new ToolChatCompletionResult();
        result.content = fullContent.toString();
        result.toolCalls = toolCalls;
        result.isCompleted = isCompleted.get();
        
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
        String apiKey = (String) getAttribute("apiKey").getValue();
        if(apiKey == null || apiKey.isBlank()) {
			apiKey = Env.get("CLAUDE_API_KEY");
		}
        if(apiKey == null || apiKey.isBlank()) {
			apiKey = Env.get("ANTHROPHIC_API_KEY");
		}
        String message = (String) getAttribute("message").getValue();
        String system = (String) getAttribute("system").getValue();
        String model = (String) getAttribute("model").getValue();
        
        // Get configuration values
        Integer maxTokens = NumberConverter.toInteger((Number) getAttribute("maxTokens").getValue());
        Double temperature = NumberConverter.toDouble((Number) getAttribute("temperature").getValue());
       
        Boolean useStreaming = getAttributeValueAs("stream", Boolean.class);
        if (useStreaming == null) {
            useStreaming = false; // Default to non-streaming for Claude
        }
        
        // Get stop sequences and metadata
        Object stopSequencesObj = getAttribute("stopSequences").getValue();
        JSONArray stopSequences = null;
        if (stopSequencesObj instanceof JSONArray) {
            stopSequences = (JSONArray) stopSequencesObj;
        } else if (stopSequencesObj instanceof String && !((String) stopSequencesObj).isEmpty()) {
            try {
                stopSequences = new JSONArray((String) stopSequencesObj);
            } catch (Exception e) {
                System.err.println("Error parsing stop sequences: " + e.getMessage());
            }
        }
        
        Object metadataObj = getAttribute("metadata").getValue();
        JSONObject metadata = null;
        if (metadataObj instanceof JSONObject) {
            metadata = (JSONObject) metadataObj;
        } else if (metadataObj instanceof String && !((String) metadataObj).isEmpty()) {
            try {
                metadata = new JSONObject((String) metadataObj);
            } catch (Exception e) {
                System.err.println("Error parsing metadata: " + e.getMessage());
            }
        }

        // Get tools
        Object toolsInput = getAttribute("tools").getValue();
        JSONArray tools = null;
        if (toolsInput instanceof JSONArray) {
            tools = (JSONArray) toolsInput;
        } else if (toolsInput instanceof String && !toolsInput.toString().trim().isEmpty()) {
            try {
                tools = new JSONArray(toolsInput.toString());
            } catch (Exception e) {
                System.err.println("Error parsing tools string to JSONArray: " + e.getMessage());
            }
        }
        
        // Initialize ClaudeUtil if not already initialized or if API key/model changed
        if (claudeUtil == null || 
            !apiKey.equals(claudeUtil.getApiKey()) || 
            (model != null && !model.equals(claudeUtil.getModel()))) {
            
            if (model != null && !model.isEmpty()) {
                claudeUtil = new ClaudeUtil(apiKey, model);
            } else {
                claudeUtil = new ClaudeUtil(apiKey);
            }
        }
        
        // Set NSFW filter flag
        Boolean nsfwFilter = getAttributeValueAs("nsfwFilter", Boolean.class);
        if (nsfwFilter == null) nsfwFilter = true;
        claudeUtil.setNsfwFilter(nsfwFilter);
        
        // Configure ClaudeUtil with parameters
        if (maxTokens != null) {
            claudeUtil.setMaxTokens(maxTokens);
        }
        if (temperature != null) {
            claudeUtil.setTemperature(temperature.floatValue());
        }
        if (stopSequences != null) {
            claudeUtil.clearStopSequences();
            for (int i = 0; i < stopSequences.length(); i++) {
                claudeUtil.addStopSequence(stopSequences.getString(i));
            }
        }
        if (metadata != null) {
            claudeUtil.setMetadata(metadata);
        }
        
        JSONArray chatlog = new JSONArray();
        Object chatlogInput = getAttribute("chatlog").getValue();
        
        // Parse chatlog input
        if (chatlogInput instanceof JSONArray) {
            chatlog = (JSONArray) chatlogInput;
        } else if (chatlogInput instanceof String && !((String) chatlogInput).isEmpty()) {
            try {
                chatlog = new JSONArray(chatlogInput.toString());
            } catch (Exception e) {
                System.err.println("Error parsing chatlog string to JSONArray: " + e.getMessage());
            }
        }

        // Handle images
        Object imagesInput = getAttribute("image(s)").getValue();
        ArrayList<BufferedImage> images = new ArrayList<>();
        if (imagesInput instanceof BufferedImage) {
            images.add((BufferedImage) imagesInput);
        } else if (imagesInput instanceof ArrayList) {
            images = (ArrayList<BufferedImage>) imagesInput;
        }

        try {
            // Clear existing history and rebuild it from chatlog
            claudeUtil.clearHistory();
            
            // Add system message if provided
            if (system != null && !system.isEmpty()) {
                claudeUtil.setSystemMessage(system);
            }
            
            // Add previous chat messages
            for (int i = 0; i < chatlog.length(); i++) {
                JSONObject msg = chatlog.getJSONObject(i);
                String role = msg.getString("role");
                String content = msg.getString("content");
                
                // Handle images if present in the message
                if (msg.has("images") && "user".equals(role)) {
                    JSONArray imageArray = msg.getJSONArray("images");
                    // Note: You'd need to extend ClaudeUtil to handle images
                    claudeUtil.addMessageToHistory(role, content);
                } else {
                    claudeUtil.addMessageToHistory(role, content);
                }
            }
            
            // Initialize the new chatlog with existing messages
            JSONArray newChatlog = new JSONArray(chatlog.toString());
            
            // Create user message with images if provided
            JSONObject userMessage = new JSONObject()
                .put("role", "user")
                .put("content", message);
            
            // Add images to the user message if provided
            if (!images.isEmpty()) {
                JSONArray imageArray = new JSONArray();
                for (BufferedImage image : images) {
                    try {
                        image = resizeImage(image, 1120, 1120);
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        ImageIO.write(image, "png", baos);
                        byte[] imageBytes = baos.toByteArray();
                        String base64Image = Base64.getEncoder().encodeToString(imageBytes);
                        imageArray.put(base64Image);
                    } catch (Exception e) {
                        System.err.println("Error encoding image: " + e.getMessage());
                    }
                }
                userMessage.put("images", imageArray);
            }
            
            // Add user message to chatlog
            newChatlog.put(userMessage);
            
            // Add an initial empty assistant message to the chatlog for streaming updates
            JSONObject assistantMessage = new JSONObject()
                .put("role", "assistant")
                .put("content", "");
            newChatlog.put(assistantMessage);
            
            // Update the newChatlog attribute with user message and empty assistant message
            setAttribute("newChatlog", newChatlog);
            
            String aiMessage;
            JSONArray toolCalls = new JSONArray();
            
            // Check if tools are provided
            if (tools != null && tools.length() > 0) {
                if (useStreaming) {
                    // Use streaming chat completion with tools
                    ToolChatCompletionResult result = performStreamingToolChat(this, claudeUtil, message, tools, newChatlog);
                    aiMessage = result.content;
                    toolCalls = result.toolCalls;
                } else {
                    // Use non-streaming chat completion with tools
                    JSONArray claudeTools = convertOllamaToolsToClaudeTools(tools);
                    
                    // Send message with tools
                    String response = claudeUtil.sendMessageWithTools(message, claudeTools);
                    
                    // Parse response to extract text and tool calls
                    try {
                        JSONObject responseObj = new JSONObject(response);
                        
                        if (responseObj.has("content")) {
                            JSONArray content = responseObj.getJSONArray("content");
                            toolCalls = extractToolCallsFromContent(content);
                            
                            // Extract text content
                            StringBuilder textContent = new StringBuilder();
                            for (int i = 0; i < content.length(); i++) {
                                JSONObject block = content.getJSONObject(i);
                                if ("text".equals(block.optString("type"))) {
                                    textContent.append(block.optString("text"));
                                }
                            }
                            aiMessage = textContent.toString();
                        } else if (responseObj.has("text")) {
                            // Handle simplified response format
                            aiMessage = responseObj.getString("text");
                            if (responseObj.has("tool_calls")) {
                                toolCalls = responseObj.getJSONArray("tool_calls");
                            }
                        } else {
                            aiMessage = response; // Fallback
                        }
                    } catch (Exception e) {
                        System.err.println("Error parsing non-streaming response: " + e.getMessage());
                        aiMessage = response; // Fallback to treating entire response as text
                    }
                    
                    // Update the assistant message with final content and tool calls
                    JSONObject assistantMsg = newChatlog.getJSONObject(newChatlog.length() - 1);
                    assistantMsg.put("content", aiMessage);
                    if (toolCalls.length() > 0) {
                        assistantMsg.put("tool_calls", convertClaudeToolCallsToOllamaFormat(toolCalls));
                    }
                    newChatlog.put(newChatlog.length() - 1, assistantMsg);
                    setAttribute("newChatlog", newChatlog);
                }
            } else {
                // No tools provided - use regular Claude chat
                if (useStreaming) {
                    // Stream the completion, keeping only the assembled text
                    StringBuilder fullContent = new StringBuilder();
                    CompletableFuture<String> future = claudeUtil.sendMessageStreaming(message,
                        chunk -> fullContent.append(chunk));
                    aiMessage = future.get();
                } else {
                    // Use regular non-streaming completion
                    aiMessage = claudeUtil.sendMessage(message);
                    
                    // Update the assistant message with final content
                    JSONObject assistantMsg = newChatlog.getJSONObject(newChatlog.length() - 1);
                    assistantMsg.put("content", aiMessage);
                    newChatlog.put(newChatlog.length() - 1, assistantMsg);
                    setAttribute("newChatlog", newChatlog);
                }
            }
            
            // Set output attributes
            setAttribute("streamOutput", aiMessage);
            setAttribute("finalOutput", aiMessage);
            setAttribute("toolCalls", convertClaudeToolCallsToOllamaFormat(toolCalls));
            
        } catch (Exception e) {
            setAttribute("streamOutput", "Error: " + e.getMessage());
            setAttribute("finalOutput", "Error: " + e.getMessage());
            setAttribute("newChatlog", new JSONArray());
            setAttribute("toolCalls", new JSONArray());
            e.printStackTrace();
        }
    }
}