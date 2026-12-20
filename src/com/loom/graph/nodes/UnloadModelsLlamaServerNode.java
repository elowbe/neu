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
import com.loom.llamacpp.LlamaCppUtility;

/**
 * Unloads loaded llama.cpp llama-server router models.
 */
public class UnloadModelsLlamaServerNode extends Node {
    {
        nodeDescription = "Lists and unloads loaded models through llama-server router model-management APIs, returning results and a done signal. Single-model servers without router management may require restart instead.";
    }


    public UnloadModelsLlamaServerNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_LLAMACPP;

        addAttribute(new Attribute(this, Object.class, "trigger", IOState.INPUT, false));

        Attribute serverUrl = new Attribute(this, String.class, "serverUrl", IOState.INPUT, false);
        serverUrl.setValue(LlamaCppUtility.DEFAULT_HOST_URL);
        addAttribute(serverUrl);

        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "unloadedModels", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "model", IOState.OUTPUT, false));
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
        setAttribute("rawResponse", null);
        setAttribute("status", null);
        setAttribute("error", null);
        setAttribute("done", null);

        String serverUrl = normalizedServerUrl();
        Map<String, String> headers = jsonHeaders();

        try {
            CurlUtil.Response listResponse = CurlUtil.get(serverUrl + "/models", headers);
            if (listResponse.getStatusCode() < 200 || listResponse.getStatusCode() >= 300) {
                setAttribute("error", "Failed to get llama-server router models. HTTP "
                        + listResponse.getStatusCode() + ": " + listResponse.getRawBody()
                        + ". Single-model llama-server builds may require restarting the server or launching with router model management enabled.");
                setAttribute("rawResponse", listResponse.getRawBody());
                return;
            }

            JSONArray loadedModels = loadedModels(listResponse.getJsonObject());
            if (loadedModels.length() == 0) {
                setAttribute("success", true);
                setAttribute("status", "No loaded llama-server router models found.");
                setAttribute("rawResponse", listResponse.getRawBody());
                setAttribute("done", doneValue());
                return;
            }

            JSONArray unloadedModels = new JSONArray();
            StringBuilder rawResponses = new StringBuilder(listResponse.getRawBody());
            for (int i = 0; i < loadedModels.length(); i++) {
                JSONObject model = loadedModels.getJSONObject(i);
                String modelId = model.optString("id", model.optString("name", model.optString("model", ""))).trim();
                if (modelId.isEmpty()) {
                    continue;
                }

                JSONObject body = new JSONObject().put("model", modelId);
                CurlUtil.Response unloadResponse = CurlUtil.post(serverUrl + "/models/unload", headers, body);
                appendRaw(rawResponses, unloadResponse.getRawBody());

                if (unloadResponse.getStatusCode() < 200 || unloadResponse.getStatusCode() >= 300) {
                    setAttribute("error", "Failed to unload llama-server model '" + modelId + "'. HTTP "
                            + unloadResponse.getStatusCode() + ": " + unloadResponse.getRawBody());
                    setAttribute("rawResponse", rawResponses.toString());
                    setAttribute("unloadedModels", unloadedModels);
                    return;
                }

                unloadedModels.put(modelId);
                if (unloadedModels.length() == 1) {
                    setAttribute("model", modelId);
                }
            }

            setAttribute("unloadedModels", unloadedModels);
            setAttribute("rawResponse", rawResponses.toString());
            setAttribute("status", "Unloaded " + unloadedModels.length() + " llama-server model(s).");
            setAttribute("success", true);
            setAttribute("done", doneValue());
        } catch (Exception e) {
            setAttribute("error", "Failed to unload llama-server models: " + e.getMessage());
            setAttribute("success", false);
            e.printStackTrace();
        }
    }

    private JSONArray loadedModels(JSONObject response) {
        JSONArray loadedModels = new JSONArray();
        JSONArray models = response == null ? null : response.optJSONArray("data");
        if (models == null) {
            models = response == null ? null : response.optJSONArray("models");
        }
        if (models == null) {
            return loadedModels;
        }

        for (int i = 0; i < models.length(); i++) {
            JSONObject model = models.optJSONObject(i);
            if (model == null) {
                continue;
            }
            if (isLoaded(model)) {
                loadedModels.put(model);
            }
        }
        return loadedModels;
    }

    private boolean isLoaded(JSONObject model) {
        Object status = model.opt("status");
        if (status instanceof JSONObject) {
            return "loaded".equalsIgnoreCase(((JSONObject) status).optString("value"));
        }
        if (status != null) {
            return "loaded".equalsIgnoreCase(status.toString());
        }
        return "loaded".equalsIgnoreCase(model.optString("state"));
    }

    private Map<String, String> jsonHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json");
        return headers;
    }

    private String normalizedServerUrl() {
        String serverUrl = getAttributeValueAs("serverUrl", String.class);
        if (serverUrl == null || serverUrl.isBlank()) {
            serverUrl = LlamaCppUtility.DEFAULT_HOST_URL;
        }
        return serverUrl.replaceAll("/+$", "");
    }

    private void appendRaw(StringBuilder rawResponses, String rawResponse) {
        if (rawResponses.length() > 0) {
            rawResponses.append("\n");
        }
        rawResponses.append(rawResponse == null ? "" : rawResponse);
    }

    private Object doneValue() {
        Object triggerValue = getAttribute("trigger").getValue();
        return triggerValue != null ? triggerValue : Boolean.TRUE;
    }
}
