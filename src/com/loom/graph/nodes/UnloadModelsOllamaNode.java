package com.loom.graph.nodes;

import java.util.HashMap;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.comfyui.CurlUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.ollama.OllamaUtility;

/**
 * Unloads the models currently loaded by Ollama by setting keep_alive to 0.
 */
public class UnloadModelsOllamaNode extends Node {
    {
        nodeDescription = "Lists models currently loaded by Ollama and requests unloading each with zero keep-alive, returning unloaded names, responses, status, and a done signal.";
    }


    public UnloadModelsOllamaNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_OLLAMA;

        addAttribute(new Attribute(this, Object.class, "trigger", IOState.INPUT, false));
        Attribute serverUrl = new Attribute(this, String.class, "serverUrl", IOState.INPUT, false);
        serverUrl.setValue("http://localhost:11434");
        addAttribute(serverUrl);

        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "unloadedModels", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "model", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "ollamaUrl", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "rawResponse", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Object.class, "done", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        setAttribute("success", false);
        setAttribute("unloadedModels", new JSONArray());
        setAttribute("model", null);
        setAttribute("ollamaUrl", null);
        setAttribute("rawResponse", null);
        setAttribute("status", null);
        setAttribute("error", null);
        setAttribute("done", null);

        String ollamaUrl = getAttributeValueAs("serverUrl", String.class);
        if (ollamaUrl == null || ollamaUrl.isBlank()) {
            ollamaUrl = OllamaUtility.HOST_URL == null ? "http://localhost:11434" : OllamaUtility.HOST_URL;
        }
        ollamaUrl = ollamaUrl.replaceAll("/+$", "");
        setAttribute("ollamaUrl", ollamaUrl);

        try {
            CurlUtil.Response psResponse = CurlUtil.get(ollamaUrl + "/api/ps", null);
            if (psResponse.getStatusCode() < 200 || psResponse.getStatusCode() >= 300) {
                setAttribute("error", "Failed to get loaded Ollama models. HTTP " + psResponse.getStatusCode() + ": "
                        + psResponse.getRawBody());
                setAttribute("rawResponse", psResponse.getRawBody());
                return;
            }

            JSONObject psJson = psResponse.getJsonObject();
            JSONArray loadedModels = psJson == null ? new JSONArray() : psJson.optJSONArray("models");
            if (loadedModels == null || loadedModels.length() == 0) {
                setAttribute("success", true);
                setAttribute("status", "No loaded Ollama models found.");
                setAttribute("rawResponse", psResponse.getRawBody());
                setAttribute("done", doneValue());
                return;
            }

            Map<String, String> headers = new HashMap<>();
            headers.put("Content-Type", "application/json");

            JSONArray unloadedModels = new JSONArray();
            StringBuilder rawResponses = new StringBuilder(psResponse.getRawBody());

            for (int i = 0; i < loadedModels.length(); i++) {
                JSONObject loadedModel = loadedModels.optJSONObject(i);
                if (loadedModel == null) {
                    continue;
                }

                String modelName = loadedModel.optString("model", loadedModel.optString("name", "")).trim();
                if (modelName.isEmpty()) {
                    continue;
                }

                JSONObject body = new JSONObject();
                body.put("model", modelName);
                body.put("keep_alive", 0);
                body.put("stream", false);

                CurlUtil.Response unloadResponse = CurlUtil.post(ollamaUrl + "/api/generate", headers, body);
                if (rawResponses.length() > 0) {
                    rawResponses.append("\n");
                }
                rawResponses.append(unloadResponse.getRawBody());

                if (unloadResponse.getStatusCode() < 200 || unloadResponse.getStatusCode() >= 300) {
                    setAttribute("error", "Failed to unload Ollama model '" + modelName + "'. HTTP "
                            + unloadResponse.getStatusCode() + ": " + unloadResponse.getRawBody());
                    setAttribute("rawResponse", rawResponses.toString());
                    setAttribute("unloadedModels", unloadedModels);
                    return;
                }

                unloadedModels.put(modelName);
                if (unloadedModels.length() == 1) {
                    setAttribute("model", modelName);
                }
            }

            setAttribute("unloadedModels", unloadedModels);
            setAttribute("rawResponse", rawResponses.toString());
            setAttribute("status", "Unloaded " + unloadedModels.length() + " Ollama model(s).");
            setAttribute("success", true);
            setAttribute("done", doneValue());
        } catch (Exception e) {
            setAttribute("error", "Failed to unload Ollama models: " + e.getMessage());
            setAttribute("success", false);
            e.printStackTrace();
        }
    }

    private Object doneValue() {
        Object triggerValue = getAttribute("trigger").getValue();
        return triggerValue != null ? triggerValue : Boolean.TRUE;
    }
}
