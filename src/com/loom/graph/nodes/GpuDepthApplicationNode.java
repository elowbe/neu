package com.loom.graph.nodes;

import com.loom.graph.Graph;

/** Retains the original class and port names for saved OpenCL graphs. */
public class GpuDepthApplicationNode extends DepthApplicationNode {
	public GpuDepthApplicationNode(Graph graph) {
		super(graph);
		nodeDescription = "Uses depth and tilt to displace an image with Vulkan acceleration and a CPU fallback.";
	}

	@Override
	DepthApplicationVulkan renderer() {
		return DepthApplicationVulkan.shared();
	}
}
