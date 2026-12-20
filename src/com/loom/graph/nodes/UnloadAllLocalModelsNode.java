package com.loom.graph.nodes;

import org.json.JSONArray;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.localmodels.LocalModelManager;

/**
 * Unloads every loaded local model, across every server.
 */
public class UnloadAllLocalModelsNode extends Node {
    {
        nodeDescription = "Unloads every loaded local model from Ollama, LM Studio, llama.cpp, and nodes keeping a model loaded, and waits until the memory is released. Returns what was unloaded, status, and a done signal.";
    }

    public UnloadAllLocalModelsNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_LOCAL_MODELS;

        addAttribute(new Attribute(this, Object.class, "trigger", IOState.INPUT, false));

        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "unloadedModels", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Object.class, "done", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        LocalModelNodeResults.run(this, () -> LocalModelManager.get().unloadAll());
    }
}
