package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.NumberConverter;

import de.kherud.llama.LlamaModel;
import de.kherud.llama.ModelParameters;
import de.kherud.llama.InferenceParameters;
import de.kherud.llama.LlamaOutput;

import org.json.JSONArray;
import org.json.JSONObject;

import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import javax.imageio.ImageIO;
import java.util.ArrayList;
import java.util.StringJoiner;
@Deprecated
public class LlamaChatCpuNode extends Node {
    {
        nodeDescription = "Loads a local model through Java llama.cpp bindings and generates a CPU chat response from message, system text, and history. Returns answer and updated history; the declared image input is not used by execution.";
    }

    private LlamaModel model;
    private String currentModelPath;

    public LlamaChatCpuNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "modelPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
        addAttribute(new Attribute(this, BufferedImage.class, "image(s)", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "aiMessage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
        
        // Parameters
        Attribute temperature = new Attribute(this, Double.class, "temperature", IOState.INPUT, false);
        temperature.setValue(0.8);
        addAttribute(temperature);

        Attribute maxTokens = new Attribute(this, Integer.class, "maxTokens", IOState.INPUT, false);
        maxTokens.setValue(100);
        addAttribute(maxTokens);
    }

    private String formatChatHistory(JSONArray messages) {
        StringJoiner conversation = new StringJoiner("\n");
        
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.getJSONObject(i);
            String role = message.getString("role");
            String content = message.getString("content");
            
            switch (role) {
                case "system":
                    conversation.add("System: " + content);
                    break;
                case "user":
                    conversation.add("User: " + content);
                    break;
                case "assistant":
                    conversation.add("Assistant: " + content);
                    break;
            }
        }
        
        return conversation.toString();
    }

    private void initializeModel(String modelPath) {
        if (model != null && modelPath.equals(currentModelPath)) {
            return; // Model already initialized with the same path
        }
        
        closeModel();

        try {
            ModelParameters modelParams = new ModelParameters()
                .setModelFilePath(modelPath)
                .setNThreads(Runtime.getRuntime().availableProcessors());
            
            model = new LlamaModel(modelParams);
            currentModelPath = modelPath;
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize model: " + e.getMessage());
        }
    }

    @Override
    public synchronized void execute() {
        try {
            String modelPath = (String) getAttribute("modelPath").getValue();
            String message = (String) getAttribute("message").getValue();
            String system = (String) getAttribute("system").getValue();
            Double temperature = NumberConverter.toDouble((Number) getAttribute("temperature").getValue());
            Integer maxTokens = NumberConverter.toInteger((Number) getAttribute("maxTokens").getValue());
            
            // Initialize or update model
            initializeModel(modelPath);
            
            // Prepare messages array
            JSONArray messages = new JSONArray();
            if (system != null && !system.isEmpty()) {
                messages.put(new JSONObject()
                    .put("role", "system")
                    .put("content", system));
            }
            
            // Add previous chat messages
            Object chatlogInput = getAttribute("chatlog").getValue();
            if (chatlogInput instanceof JSONArray) {
                JSONArray chatlog = (JSONArray) chatlogInput;
                for (int i = 0; i < chatlog.length(); i++) {
                    messages.put(chatlog.getJSONObject(i));
                }
            }
            
            // Add current message
            messages.put(new JSONObject()
                .put("role", "user")
                .put("content", message));
            
            // Format conversation history
            String prompt = formatChatHistory(messages);
            
            // Set up inference parameters
            InferenceParameters inferParams = new InferenceParameters(prompt)
                .setTemperature(temperature.floatValue())
                .setNPredict(maxTokens)
                .setStopStrings("\nUser:");  // Stop generation at next user message
            
            // Generate response
            StringBuilder response = new StringBuilder();
            for (LlamaOutput output : model.generate(inferParams)) {
                response.append(output.toString());
            }
            
            String aiMessage = response.toString().trim();
            
            // Update chatlog with the new messages
            JSONArray newChatlog = new JSONArray(messages.toString());
            newChatlog.put(new JSONObject()
                .put("role", "assistant")
                .put("content", aiMessage));
            
            // Set output attributes
            setAttribute("aiMessage", aiMessage);
            setAttribute("newChatlog", newChatlog);
            
        } catch (Exception e) {
            setAttribute("aiMessage", "Error: " + e.getMessage());
            setAttribute("newChatlog", new JSONArray());
            e.printStackTrace();
        }
    }

    @Override
    public synchronized void onRemoved() {
        closeModel();
    }

    private void closeModel() {
        if (model != null) {
            try {
                model.close();
            } catch (Exception e) {
                System.err.println("Error closing model: " + e.getMessage());
            }
        }
        model = null;
        currentModelPath = null;
    }
}