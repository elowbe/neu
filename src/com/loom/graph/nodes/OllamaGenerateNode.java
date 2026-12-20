package com.loom.graph.nodes;

import java.util.ArrayList;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.ollama.OllamaUtility;

public class OllamaGenerateNode extends Node {
    {
        nodeDescription = "Requests a non-chat text completion from Ollama, optionally prefixing system instructions to the prompt and applying stop sequences, temperature, and token limits.";
    }

    public OllamaGenerateNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "prompt", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "system", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "stop", IOState.INPUT, false));
        Attribute temperature = new Attribute(this, Double.class, "temperature", IOState.INPUT, false);
        temperature.setValue(0.8);
        addAttribute(temperature);
        
        Attribute maxTokens = new Attribute(this, Integer.class, "maxTokens", IOState.INPUT, false);
        maxTokens.setValue(100);
        addAttribute(maxTokens);
        
        addAttribute(new Attribute(this, String.class, "response", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String model = (String) getAttribute("model").getValue();
        String prompt = (String) getAttribute("prompt").getValue();
        String system = (String) getAttribute("system").getValue();
        Double temperature = (Double) getAttribute("temperature").getValue();
        Integer maxTokens = (Integer) getAttribute("maxTokens").getValue();
        Object stop = getAttribute("stop").getValue();
        JSONObject options = new JSONObject();
        options.put("temperature", temperature);
        options.put("num_predict", maxTokens);
        
        
        if(stop != null) {
        	if(stop instanceof String && stop.toString().trim().isEmpty() == false) {
        		String[] stops = stop.toString().split(",");
        		options.put("stop", new JSONArray(stops));
        	} else if(stop instanceof JSONArray) {
        		options.put("stop", stop);
        	} else if(stop instanceof ArrayList) {
        		options.put("stop", new JSONArray(stop));
        	}
        	
        }
        try {
            String fullPrompt = prompt;
            if (system != null && !system.isEmpty()) {
                fullPrompt = system + "\n\n" + prompt;
            }

            String response = OllamaUtility.generateCompletion(model, fullPrompt, options);
            setAttribute("response", response);
        } catch (Exception e) {
            setAttribute("error", "Error: " + e.getMessage());
        }
    }
}