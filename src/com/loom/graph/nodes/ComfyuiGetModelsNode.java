package com.loom.graph.nodes;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Gets a list of model types or model filenames from the standard ComfyUI API.
 *
 * <ul>
 *   <li>With <b>folder</b> empty: calls GET /models and returns model folder type names
 *       (e.g. checkpoints, loras, vae, embeddings).</li>
 *   <li>With <b>folder</b> set: calls GET /models/&lt;folder&gt; and returns the list of
 *       model filenames in that folder.</li>
 * </ul>
 */
public class ComfyuiGetModelsNode extends Node {
    {
        nodeDescription = "Queries ComfyUI for model folders or files in a selected folder/subdirectory and returns normalized model/list/file data, raw server response, and success status.";
    }


    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    public ComfyuiGetModelsNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_COMFYUI;

        // The server URL comes from LoomComfyUI.COMFY_URL.
        addAttribute(new Attribute(this, String.class, "folder", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "dir", IOState.INPUT, false));

        // Output attributes
        addAttribute(new Attribute(this, JSONObject.class, "models", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "list", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "files", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "rawResponse", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            setAttribute("error", null);
            setAttribute("success", false);
            setAttribute("models", null);
            setAttribute("list", new JSONArray());
            setAttribute("files", new JSONArray());

            String folder = getAttributeValueAs("folder", String.class);
            if (folder == null || folder.trim().isEmpty()) {
                folder = getAttributeValueAs("dir", String.class);
            }
            ModelPathRequest modelPath = parseModelPath(folder);
            String comfyUrl = LoomComfyUI.COMFY_URL == null ? LoomComfyUI.DEFAULT_COMFY_URL : LoomComfyUI.COMFY_URL;
            comfyUrl = comfyUrl.replaceAll("/+$", "");

            String url;
            if (modelPath.folder != null && !modelPath.folder.isEmpty()) {
                url = comfyUrl + "/models/" + encodeModelPath(modelPath.folder);
            } else {
                url = comfyUrl + "/models";
            }

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(java.time.Duration.ofSeconds(10))
                    .GET()
                    .build();

            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String body = response.body();
            setAttribute("rawResponse", body);

            if (response.statusCode() != 200) {
                setAttribute("error", "HTTP " + response.statusCode() + ": " + body);
                setAttribute("success", false);
                return;
            }

            JSONObject models = new JSONObject();
            JSONArray list = new JSONArray();
            JSONArray files = new JSONArray();
            String trimmedBody = body == null ? "" : body.trim();
            if (trimmedBody.startsWith("[")) {
                JSONArray nativeList = new JSONArray(trimmedBody);
                if (modelPath.folder != null && !modelPath.folder.isEmpty()) {
                    files = filterModelsBySubPath(nativeList, modelPath.subPath);
                    list = files;
                    models.put(modelPath.folder, new JSONArray(files.toString()));
                } else {
                    list = nativeList;
                    models.put("folders", new JSONArray(nativeList.toString()));
                }
            } else {
                models = new JSONObject(trimmedBody);
                if (models.has("error")) {
                    setAttribute("error", models.optString("message", models.optString("error", models.toString())));
                    return;
                }
                if (modelPath.folder != null && !modelPath.folder.isEmpty()) {
                    files = models.optJSONArray(modelPath.folder);
                    if (files == null && models.length() == 1) {
                        files = models.optJSONArray(models.keys().next());
                    }
                    files = filterModelsBySubPath(files, modelPath.subPath);
                    list = files;
                } else {
                    for (String modelFolder : models.keySet()) {
                        list.put(modelFolder);
                    }
                }
            }

            setAttribute("models", models);
            setAttribute("list", list);
            setAttribute("files", files);
            setAttribute("success", true);

        } catch (Exception e) {
            setAttribute("error", "Failed to get models: " + e.getMessage());
            setAttribute("success", false);
            e.printStackTrace();
        }
    }

    private static ModelPathRequest parseModelPath(String rawPath) {
        if (rawPath == null || rawPath.trim().isEmpty()) {
            return new ModelPathRequest(null, null);
        }
        String normalized = rawPath.trim().replace('\\', '/');
        int slashIndex = normalized.indexOf('/');
        String folderPart = slashIndex >= 0 ? normalized.substring(0, slashIndex) : normalized;
        String subPath = slashIndex >= 0 ? normalized.substring(slashIndex + 1) : null;
        if (subPath != null && subPath.isEmpty()) {
            subPath = null;
        }
        return new ModelPathRequest(canonicalModelFolder(folderPart), subPath);
    }

    private static String canonicalModelFolder(String folder) {
        String normalized = folder.trim().replace('\\', '/');
        if ("checkpoint".equals(normalized) || "ckpt".equals(normalized)) {
            return "checkpoints";
        }
        if ("lora".equals(normalized)) {
            return "loras";
        }
        if ("control_net".equals(normalized) || "controlnets".equals(normalized)) {
            return "controlnet";
        }
        return normalized;
    }

    private static String encodeModelPath(String modelPath) {
        String normalized = modelPath.replace('\\', '/');
        String[] parts = normalized.split("/");
        StringBuilder encoded = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (encoded.length() > 0) {
                encoded.append('/');
            }
            encoded.append(URLEncoder.encode(part, StandardCharsets.UTF_8));
        }
        return encoded.toString();
    }

    private static JSONArray filterModelsBySubPath(JSONArray files, String subPath) {
        if (files == null) {
            return new JSONArray();
        }
        if (subPath == null || subPath.trim().isEmpty()) {
            return files;
        }
        String prefix = subPath.trim().replace('\\', '/');
        JSONArray filtered = new JSONArray();
        for (int i = 0; i < files.length(); i++) {
            String filePath = files.optString(i, "").replace('\\', '/');
            if (filePath.equals(prefix) || filePath.startsWith(prefix + "/")) {
                filtered.put(filePath);
            }
        }
        return filtered;
    }

    private static class ModelPathRequest {
        final String folder;
        final String subPath;

        ModelPathRequest(String folder, String subPath) {
            this.folder = folder;
            this.subPath = subPath;
        }
    }
}
