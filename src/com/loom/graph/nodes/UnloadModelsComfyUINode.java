package com.loom.graph.nodes;

import org.json.JSONObject;

import com.loom.Constants;
import com.loom.comfyui.CurlUtil;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Uses ComfyUI's native memory-management endpoint to unload models and clear
 * cached memory.
 */
public class UnloadModelsComfyUINode extends Node {
    {
        nodeDescription = "Requests ComfyUI's /free endpoint to unload models and free memory, returning HTTP response/status and success; passes trigger through done on success.";
    }


    public UnloadModelsComfyUINode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_COMFYUI;

        addAttribute(new Attribute(this, Object.class, "trigger", IOState.INPUT, false));

        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "statusCode", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "rawResponse", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Object.class, "done", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        setAttribute("success", false);
        setAttribute("statusCode", null);
        setAttribute("rawResponse", null);
        setAttribute("error", null);
        setAttribute("done", null);

        String comfyUrl = LoomComfyUI.COMFY_URL == null ? LoomComfyUI.DEFAULT_COMFY_URL : LoomComfyUI.COMFY_URL;
        comfyUrl = comfyUrl.replaceAll("/+$", "");

        try {
            JSONObject request = new JSONObject().put("unload_models", true).put("free_memory", true);
            CurlUtil.Response response = CurlUtil.post(comfyUrl + "/free", null, request);
            String body = response.getRawBody();
            setAttribute("statusCode", response.getStatusCode());
            setAttribute("rawResponse", body);

            if (response.getStatusCode() < 200 || response.getStatusCode() >= 300) {
                setAttribute("error", "HTTP " + response.getStatusCode() + ": " + body);
                return;
            }

            JSONObject responseJson = response.getJsonObject();
            if (responseJson != null && responseJson.has("success") && !responseJson.optBoolean("success")) {
                setAttribute("error", responseJson.optString("message", responseJson.optString("error", body)));
                return;
            }

            setAttribute("success", true);
            Object triggerValue = getAttribute("trigger").getValue();
            setAttribute("done", triggerValue != null ? triggerValue : Boolean.TRUE);
        } catch (Exception e) {
            setAttribute("error", "Failed to unload ComfyUI models: " + e.getMessage());
            setAttribute("success", false);
            e.printStackTrace();
        }
    }
}
