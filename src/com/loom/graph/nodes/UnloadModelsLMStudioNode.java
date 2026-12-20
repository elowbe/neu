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

/**
 * Unloads loaded LM Studio model instances via the native REST API.
 */
public class UnloadModelsLMStudioNode extends Node {
    {
        nodeDescription = "Lists loaded LM Studio model instances and requests unloading each, returning unloaded model data, raw responses, status, and a done signal.";
    }


    public UnloadModelsLMStudioNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_LMSTUDIO;

        addAttribute(new Attribute(this, Object.class, "trigger", IOState.INPUT, false));

        Attribute serverUrl = new Attribute(this, String.class, "serverUrl", IOState.INPUT, false);
        serverUrl.setValue(LMStudioChatNode.DEFAULT_SERVER_URL);
        addAttribute(serverUrl);
        addAttribute(new Attribute(this, String.class, "apiKey", IOState.INPUT, false));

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
            CurlUtil.Response listResponse = CurlUtil.get(serverUrl + "/api/v1/models", headers);
            if (listResponse.getStatusCode() < 200 || listResponse.getStatusCode() >= 300) {
                setAttribute("error", "Failed to get LM Studio models. HTTP " + listResponse.getStatusCode() + ": "
                        + listResponse.getRawBody());
                setAttribute("rawResponse", listResponse.getRawBody());
                return;
            }

            JSONArray instances = loadedInstances(listResponse.getJsonObject());
            if (instances.length() == 0) {
                setAttribute("success", true);
                setAttribute("status", "No loaded LM Studio model instances found.");
                setAttribute("rawResponse", listResponse.getRawBody());
                setAttribute("done", doneValue());
                return;
            }

            JSONArray unloadedModels = new JSONArray();
            StringBuilder rawResponses = new StringBuilder(listResponse.getRawBody());
            for (int i = 0; i < instances.length(); i++) {
                JSONObject instance = instances.getJSONObject(i);
                String instanceId = instance.optString("instance_id", instance.optString("id", "")).trim();
                String modelName = instance.optString("model", instance.optString("key", instanceId)).trim();
                if (instanceId.isEmpty()) {
                    continue;
                }

                JSONObject body = new JSONObject().put("instance_id", instanceId);
                CurlUtil.Response unloadResponse = CurlUtil.post(serverUrl + "/api/v1/models/unload", headers, body);
                appendRaw(rawResponses, unloadResponse.getRawBody());

                if (unloadResponse.getStatusCode() < 200 || unloadResponse.getStatusCode() >= 300) {
                    setAttribute("error", "Failed to unload LM Studio model instance '" + instanceId + "'. HTTP "
                            + unloadResponse.getStatusCode() + ": " + unloadResponse.getRawBody());
                    setAttribute("rawResponse", rawResponses.toString());
                    setAttribute("unloadedModels", unloadedModels);
                    return;
                }

                String label = modelName.isEmpty() ? instanceId : modelName;
                unloadedModels.put(label);
                if (unloadedModels.length() == 1) {
                    setAttribute("model", label);
                }
            }

            setAttribute("unloadedModels", unloadedModels);
            setAttribute("rawResponse", rawResponses.toString());
            setAttribute("status", "Unloaded " + unloadedModels.length() + " LM Studio model instance(s).");
            setAttribute("success", true);
            setAttribute("done", doneValue());
        } catch (Exception e) {
            setAttribute("error", "Failed to unload LM Studio models: " + e.getMessage());
            setAttribute("success", false);
            e.printStackTrace();
        }
    }

    private JSONArray loadedInstances(JSONObject response) {
        JSONArray instances = new JSONArray();
        JSONArray models = modelsArray(response);
        if (models == null) {
            return instances;
        }

        for (int i = 0; i < models.length(); i++) {
            JSONObject model = models.optJSONObject(i);
            if (model == null) {
                continue;
            }
            JSONArray loadedInstances = model.optJSONArray("loaded_instances");
            if (loadedInstances != null) {
                for (int j = 0; j < loadedInstances.length(); j++) {
                    JSONObject instance = loadedInstances.optJSONObject(j);
                    if (instance != null) {
                        instance.put("model", model.optString("display_name", model.optString("key", model.optString("id", ""))));
                        instances.put(instance);
                    }
                }
            } else if ("loaded".equalsIgnoreCase(model.optString("state"))
                    && !model.optString("id", model.optString("key", "")).isEmpty()) {
                instances.put(new JSONObject()
                        .put("id", model.optString("id", model.optString("key")))
                        .put("model", model.optString("display_name", model.optString("id", model.optString("key")))));
            }
        }
        return instances;
    }

    /** v1 uses {@code models}; legacy v0 used {@code data}. */
    private JSONArray modelsArray(JSONObject response) {
        if (response == null) {
            return null;
        }
        JSONArray models = response.optJSONArray("models");
        if (models != null) {
            return models;
        }
        return response.optJSONArray("data");
    }

    private Map<String, String> jsonHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json");
        String apiKey = getAttributeValueAs("apiKey", String.class);
        if (apiKey != null && !apiKey.isBlank()) {
            headers.put("Authorization", "Bearer " + apiKey.trim());
        }
        return headers;
    }

    private String normalizedServerUrl() {
        String serverUrl = getAttributeValueAs("serverUrl", String.class);
        if (serverUrl == null || serverUrl.isBlank()) {
            serverUrl = LMStudioChatNode.DEFAULT_SERVER_URL;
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
