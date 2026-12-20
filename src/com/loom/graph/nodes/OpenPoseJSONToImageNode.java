package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.vision.OpenPoseUtil;

public class OpenPoseJSONToImageNode extends Node {
    {
        nodeDescription = "Renders ControlNet-style pose skeletons from OpenPose-style JSON: everyone in people, or the single person in keypoints when people is absent.";
    }

	public OpenPoseJSONToImageNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONObject.class, "poseJson", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		JSONObject json = getAttributeValueAs("poseJson", JSONObject.class);
		if (json == null) {
			setError("poseJson is required");
			return;
		}
		try {
			BufferedImage out = OpenPoseUtil.renderFromJson(json);
			setAttributeValue("outputImage", out);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("Render failed: " + e.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}
}


