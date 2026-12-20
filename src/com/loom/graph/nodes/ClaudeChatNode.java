package com.loom.graph.nodes;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.CliChatUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Chats with Claude through the locally installed Claude Code CLI. Auth comes
 * from that CLI's logged-in session, so this node neither needs nor accepts an
 * API key.
 */
public class ClaudeChatNode extends Node {
    {
        nodeDescription = "Chats with Claude through the authenticated Claude CLI, using optional system instructions, history, model, and reasoning effort. Publishes streaming and final text plus updated history; optionally blocks messages through an NSFW filter.";
    }


    public ClaudeChatNode(Graph graph) {
        super(graph);

        // Input attributes
        addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, false));
        Attribute reasoningEffort = new Attribute(this, String.class, "reasoningEffort", IOState.INPUT, false);
        reasoningEffort.setValue("medium");
        addAttribute(reasoningEffort);

        // Output attributes
        addAttribute(new Attribute(this, String.class, "streamOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "finalOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));

        // NSFW filter attribute (default: true)
        Attribute nsfwFilter = new Attribute(this, Boolean.class, "nsfwFilter", IOState.INPUT, false);
        nsfwFilter.setValue(true);
        addAttribute(nsfwFilter);
    }

    /**
     * Graphs saved before the CLI switch still carry an {@code apiKey} input wired
     * to an environment variable node. It is dead weight now, but a required input
     * with no value would stop this node from ever running, so it is detached on
     * the way in.
     */
    @Override
    public void setInputs() {
        Attribute legacyApiKey = getAttribute("apiKey");
        if (legacyApiKey != null) {
            legacyApiKey.required = false;
            if (legacyApiKey.getConnected() != null) {
                legacyApiKey.disconnect();
            }
        }
        super.setInputs();
    }

    @Override
    public void execute() {
        String message = (String) getAttribute("message").getValue();
        String system = (String) getAttribute("system").getValue();
        String model = (String) getAttribute("model").getValue();
        String reasoningEffort = resolveReasoningEffort();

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

        try {
            Boolean nsfwFilter = getAttributeValueAs("nsfwFilter", Boolean.class);
            if (nsfwFilter != null && nsfwFilter && isNsfw(message)) {
                throw new IllegalStateException("Blocked by NSFW filter: message not sent to Claude.");
            }

            // Initialize the new chatlog with existing messages
            JSONArray newChatlog = new JSONArray(chatlog.toString());

            // Add user message to chatlog
            JSONObject userMessage = new JSONObject()
                .put("role", "user")
                .put("content", message);
            newChatlog.put(userMessage);

            // Add an initial empty assistant message to the chatlog for streaming updates
            JSONObject assistantMessage = new JSONObject()
                .put("role", "assistant")
                .put("content", "");
            newChatlog.put(assistantMessage);

            // Update the newChatlog attribute with user message and empty assistant message
            setAttribute("newChatlog", newChatlog);

            final int assistantMessageIndex = newChatlog.length() - 1;
            StringBuilder fullContent = new StringBuilder();

            Object configDir = getGraph().runContext.get(CliChatUtil.CLAUDE_CONFIG_DIR_CONTEXT);
            String aiMessage = CliChatUtil.send(CliChatUtil.Provider.CLAUDE, model, system, chatlog, message,
                reasoningEffort, configDir == null ? null : configDir.toString(),
                chunk -> {
                    fullContent.append(chunk);
                    setAttribute("streamOutput", fullContent.toString());

                    JSONObject partial = newChatlog.getJSONObject(assistantMessageIndex);
                    partial.put("content", fullContent.toString());
                    newChatlog.put(assistantMessageIndex, partial);
                    setAttribute("newChatlog", newChatlog);
                });

            // Update the assistant message with final content
            JSONObject assistantMsg = newChatlog.getJSONObject(assistantMessageIndex);
            assistantMsg.put("content", aiMessage);
            newChatlog.put(assistantMessageIndex, assistantMsg);
            setAttribute("newChatlog", newChatlog);

            // Set output attributes
            setAttribute("streamOutput", aiMessage);
            setAttribute("finalOutput", aiMessage);

        } catch (Exception e) {
            setAttribute("streamOutput", "Error: " + e.getMessage());
            setAttribute("finalOutput", "Error: " + e.getMessage());
            setAttribute("newChatlog", new JSONArray());
            e.printStackTrace();
        }
    }

    /**
     * Older saved chat modules expose reasoningEffort as a module input but do not
     * have it wired directly to their Claude node. Prefer that live module value
     * when present so the application dropdown controls those graphs too.
     */
    private String resolveReasoningEffort() {
        for (Node node : getGraph().getNodeList()) {
            if (node instanceof ModuleInputNode) {
                ModuleInputNode input = (ModuleInputNode) node;
                if ("reasoningEffort".equals(input.label) || "reasoning-effort".equals(input.label)) {
                    Object value = input.getAttribute("output").getValue();
                    if (value == null) {
                        value = input.getAttribute("value").getValue();
                    }
                    if (value == null) {
                        value = input.properties.opt("quick_value");
                    }
                    if (value != null && !value.toString().isBlank()) {
                        return value.toString();
                    }
                }
            }
        }
        return getAttributeValueAs("reasoningEffort", String.class);
    }

    /**
     * Uses a local Ollama llama3.2 to check if the message is NSFW. Returns true if
     * NSFW, false otherwise. Fails closed when the check itself cannot run.
     */
    private boolean isNsfw(String message) {
        try {
            String nsfwPrompt = "You are an NSFW content detector. If the following is not safe for work, reply 'NSFW'. Otherwise, reply 'OK'.\n\nCONTENT:\n"
                + message;
            String result = com.loom.ollama.OllamaUtility.generateCompletion("llama3.2", nsfwPrompt, new JSONObject());
            return result.trim().toLowerCase().contains("nsfw");
        } catch (Exception e) {
            e.printStackTrace();
            // If the filter fails, be safe and block
            return true;
        }
    }
}
