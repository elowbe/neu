package com.loom.graph.nodes;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * @deprecated Not needed: UI nodes resolve their camera automatically. Kept only
 *             for {@link #GRAPHICS_PANEL}, which other code still reads.
 */
@Deprecated
public class UiCameraNode extends Node {
    {
        nodeDescription = "Returns the indexed UI Camera from the shared GraphicsPanel; this refers to a UI viewport camera, not a physical webcam.";
    }

	public static GraphicsPanel GRAPHICS_PANEL = null;

	public UiCameraNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "index", IOState.INPUT, true));
		addAttribute(new Attribute(this, Camera.class, "camera", IOState.OUTPUT, true));
	}

	public void execute() {
		if (GRAPHICS_PANEL != null) {
			int i = ((Number) getAttribute("index").getValue()).intValue();
			getAttribute("camera").setValue(GRAPHICS_PANEL.getCamera(i));
		}else {
			getAttribute("camera").setValue("Graphics Panel is null.");
		}
	}

}
