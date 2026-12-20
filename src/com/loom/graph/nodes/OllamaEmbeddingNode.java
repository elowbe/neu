package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.ollama.OllamaUtility;
import org.json.JSONArray;
import org.json.JSONObject;

public class OllamaEmbeddingNode extends Node {
    {
        nodeDescription = "Requests text embeddings from Ollama using the chosen model and truncation option and returns the embeddings JSONArray.";
    }

    public OllamaEmbeddingNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        
        Attribute truncate = new Attribute(this, Boolean.class, "truncate", IOState.INPUT, false);
        truncate.setValue(true);
        addAttribute(truncate);
        
        addAttribute(new Attribute(this, JSONArray.class, "embeddings", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String model = (String) getAttribute("model").getValue();
        String input = (String) getAttribute("input").getValue();
        Boolean truncate = (Boolean) getAttribute("truncate").getValue();
        
        JSONObject options = new JSONObject();
        options.put("truncate", truncate);

        try {
            JSONArray embeddings = OllamaUtility.generateEmbeddings(model, input, options);
            setAttribute("embeddings", embeddings);
        } catch (Exception e) {
            setAttribute("error", new JSONArray().put(new JSONObject().put("error", e.getMessage())));
        }
    }
}