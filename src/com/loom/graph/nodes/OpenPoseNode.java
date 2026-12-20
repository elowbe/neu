package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.vision.OpenPoseUtil;
import com.loom.vision.OpenPoseUtil.PoseResult;

public class OpenPoseNode extends Node {
    {
        nodeDescription = "Detects every person's body pose in an image and returns the rendered ControlNet-style skeleton image and OpenPose-style keypoint JSON. Set accurate for small or distant people, at several times the cost.";
    }

	public OpenPoseNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "accurate", IOState.INPUT, false, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "poseJson", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage input = getAttributeValueAs("inputImage", BufferedImage.class);
		if (input == null) {
			setError("Input image is required");
			return;
		}
		try {
			Boolean accurate = getAttributeValueAs("accurate", Boolean.class);
			PoseResult result = OpenPoseUtil.detectPose(input, Boolean.TRUE.equals(accurate));
			JSONObject json = OpenPoseUtil.toJson(result, input.getWidth(), input.getHeight());
			setAttributeValue("outputImage", result.poseImage);
			setAttributeValue("poseJson", json);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setError("OpenPose failed: " + e.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("outputImage", null);
		setAttributeValue("poseJson", null);
		setAttributeValue("error", message);
	}
}


