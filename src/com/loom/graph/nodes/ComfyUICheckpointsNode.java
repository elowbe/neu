package com.loom.graph.nodes;

import com.loom.comfyui.LoomComfyUI;
import com.loom.comfyui.CurlUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import org.json.JSONArray;

public class ComfyUICheckpointsNode extends Node {
    {
        nodeDescription = "Fetches the configured ComfyUI server's checkpoints model list and returns a JSONArray; returns an error object if the request fails.";
    }

    public ComfyUICheckpointsNode(Graph graph) {
        super(graph);
       
        addAttribute(new Attribute(this, Object.class, "checkpoints", IOState.OUTPUT, true));
    }

	@Override
	public void execute() {
		try {
			CurlUtil.Response response = CurlUtil.get(LoomComfyUI.COMFY_URL + "/models/checkpoints", null);
			if (response.getStatusCode() < 200 || response.getStatusCode() >= 300 || !response.isJsonArray()) {
				throw new IllegalStateException("ComfyUI /models/checkpoints failed (HTTP "
						+ response.getStatusCode() + "): " + response.getRawBody());
			}
			getAttribute("checkpoints").setValue(new JSONArray(response.getJsonArray().toString()));
		} catch (Exception e) {
			getAttribute("checkpoints").setValue(
					new org.json.JSONObject().put("error", "Failed to load ComfyUI checkpoints: " + e.getMessage()));
		}

    }
}
