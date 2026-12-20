package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.wanai.WanAI;

@Deprecated
public class WanAiText2VideoNode extends Node {
    {
        nodeDescription = "Legacy wrapper around WanAI.text2video that generates a Video from a prompt, model type, and width/height resolution using the configured WanAI backend.";
    }


	public WanAiText2VideoNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "modelType", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "prompt", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, true));
		addAttribute(new Attribute(this, Video.class, "output", IOState.OUTPUT, true));

		getAttribute("modelType").setValue("t2v-1.3B");
		getAttribute("width").setValue(480);
		getAttribute("height").setValue(832);
	}

	@Override
	public void execute() {
		setAttribute("output", null);
		setAttribute("error", null);
		String modelType = getAttributeValueAs("modelType", String.class);
		String prompt = getAttributeValueAs("prompt", String.class);
		int width = getAttributeValueAs("width", Integer.class);
		int height = getAttributeValueAs("height", Integer.class);
		try {
			setAttribute("output", WanAI.text2video(modelType, prompt, width + "*" + height));
		} catch (java.io.IOException | IllegalArgumentException e) {
			setAttribute("error", e.getMessage());
		}
	}

}
