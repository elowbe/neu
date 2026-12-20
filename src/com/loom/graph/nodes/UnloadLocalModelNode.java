package com.loom.graph.nodes;

import org.json.JSONArray;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.localmodels.LocalModelManager;

/**
 * Unloads one local model from whichever server holds it.
 */
public class UnloadLocalModelNode extends Node {
    {
        nodeDescription = "Unloads the selected local model from Ollama, LM Studio, or llama.cpp and waits until its memory is released. A model that is not loaded counts as success. Returns what was unloaded, status, and a done signal.";
    }

    public UnloadLocalModelNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_LOCAL_MODELS;

        addAttribute(new Attribute(this, Object.class, "trigger", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true)
                .setOptions(LocalModelManager.MODEL_OPTION_SOURCE).setOptionSource(LocalModelManager.MODEL_OPTION_SOURCE));

        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "unloadedModels", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Object.class, "done", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String model = getAttributeValueAs("model", String.class);
        if (model == null || model.isBlank()) {
            setAttribute("success", false);
            setAttribute("unloadedModels", new JSONArray());
            setAttribute("error", "Choose a model to unload.");
            return;
        }
        LocalModelNodeResults.run(this, () -> LocalModelManager.get().unload(model.trim()));
    }
}
