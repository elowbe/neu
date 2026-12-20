package com.loom.graph.nodes;

import com.loom.graph.Graph;

/** Retains the original class and port names for saved OpenCL graphs. */
public class GpuDepthApplicationVideoNode extends DepthApplicationVideoNode {
	public GpuDepthApplicationVideoNode(Graph graph) {
		super(graph);
		nodeDescription = "Uses depth and tilt to displace video frames with Vulkan acceleration and a CPU fallback.";
	}
}
