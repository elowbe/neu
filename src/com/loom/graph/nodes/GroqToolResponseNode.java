package com.loom.graph.nodes;

import org.json.JSONArray;
import org.json.JSONObject;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Utility node for handling tool call responses in Groq conversations.
 * This node helps format tool execution results to send back to the AI.
 */
@Deprecated
public class GroqToolResponseNode extends Node {
    {
        nodeDescription = "Legacy helper that appends tool-result messages matched by tool-call ID to a copied chat history. Requires equal toolCalls/toolResults lengths and returns updated history, count, and status; does not execute tools.";
    }


    public GroqToolResponseNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, JSONArray.class, "toolCalls", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONArray.class, "toolResults", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONArray.class, "currentChatlog", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, JSONArray.class, "updatedChatlog", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "toolCallCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            JSONArray toolCalls = (JSONArray) getAttribute("toolCalls").getValue();
            JSONArray toolResults = (JSONArray) getAttribute("toolResults").getValue();
            JSONArray currentChatlog = (JSONArray) getAttribute("currentChatlog").getValue();
            
            if (toolCalls == null || toolResults == null || currentChatlog == null) {
                setAttribute("status", "Error: Missing required inputs");
                setAttribute("updatedChatlog", new JSONArray());
                setAttribute("toolCallCount", 0);
                return;
            }
            
            // Create a copy of the current chatlog
            JSONArray updatedChatlog = new JSONArray(currentChatlog.toString());
            
            // Validate that we have matching tool calls and results
            if (toolCalls.length() != toolResults.length()) {
                setAttribute("status", "Error: Tool calls count (" + toolCalls.length() + 
                           ") doesn't match results count (" + toolResults.length() + ")");
                setAttribute("updatedChatlog", currentChatlog);
                setAttribute("toolCallCount", toolCalls.length());
                return;
            }
            
            // Add tool response messages to the chatlog
            for (int i = 0; i < toolCalls.length(); i++) {
                JSONObject toolCall = toolCalls.getJSONObject(i);
                Object toolResult = toolResults.get(i);
                
                // Create tool response message
                JSONObject toolMessage = new JSONObject();
                toolMessage.put("role", "tool");
                toolMessage.put("tool_call_id", toolCall.getString("id"));
                
                // Handle different result types
                if (toolResult instanceof String) {
                    toolMessage.put("content", (String) toolResult);
                } else if (toolResult instanceof JSONObject) {
                    toolMessage.put("content", ((JSONObject) toolResult).toString());
                } else if (toolResult instanceof JSONArray) {
                    toolMessage.put("content", ((JSONArray) toolResult).toString());
                } else {
                    toolMessage.put("content", toolResult.toString());
                }
                
                // Add to chatlog
                updatedChatlog.put(toolMessage);
            }
            
            // Set output attributes
            setAttribute("updatedChatlog", updatedChatlog);
            setAttribute("toolCallCount", toolCalls.length());
            setAttribute("status", "Success: Added " + toolCalls.length() + " tool responses to chatlog");
            
        } catch (Exception e) {
            setAttribute("status", "Error: " + e.getMessage());
            setAttribute("updatedChatlog", new JSONArray());
            setAttribute("toolCallCount", 0);
            e.printStackTrace();
        }
    }
    
    /**
     * Utility method to create a tool response message
     * @param toolCallId The ID of the tool call this is responding to
     * @param content The result content from executing the tool
     * @return JSONObject representing the tool response message
     */
    public static JSONObject createToolResponseMessage(String toolCallId, String content) {
        JSONObject toolMessage = new JSONObject();
        toolMessage.put("role", "tool");
        toolMessage.put("tool_call_id", toolCallId);
        toolMessage.put("content", content);
        return toolMessage;
    }
    
    /**
     * Utility method to extract tool call information for easier processing
     * @param toolCalls JSONArray of tool calls from the assistant
     * @return Array of ToolCallInfo objects
     */
    public static ToolCallInfo[] extractToolCallInfo(JSONArray toolCalls) {
        ToolCallInfo[] infos = new ToolCallInfo[toolCalls.length()];
        
        for (int i = 0; i < toolCalls.length(); i++) {
            JSONObject toolCall = toolCalls.getJSONObject(i);
            ToolCallInfo info = new ToolCallInfo();
            info.id = toolCall.getString("id");
            info.type = toolCall.getString("type");
            
            if (toolCall.has("function")) {
                JSONObject function = toolCall.getJSONObject("function");
                info.functionName = function.getString("name");
                info.functionArguments = function.getString("arguments");
                
                // Parse arguments as JSON if possible
                try {
                    info.parsedArguments = new JSONObject(info.functionArguments);
                } catch (Exception e) {
                    // Arguments might not be valid JSON, keep as string
                    info.parsedArguments = null;
                }
            }
            
            infos[i] = info;
        }
        
        return infos;
    }
    
    /**
     * Helper class to hold tool call information
     */
    public static class ToolCallInfo {
        public String id;
        public String type;
        public String functionName;
        public String functionArguments;
        public JSONObject parsedArguments;
        
        @Override
        public String toString() {
            return "ToolCall{id='" + id + "', type='" + type + "', function='" + functionName + "'}";
        }
    }
}