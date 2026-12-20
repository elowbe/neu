package com.jinteractive.gui.nodes;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class NodeGraphLoadTest {
	@Test
	void malformedConnectionReportsAnErrorWithoutTerminatingTheEditor() {
		NodeGraph graph = new NodeGraph();
		var error = assertThrows(IllegalArgumentException.class,
				() -> graph.load(null, null, new String[] { "connections:malformed" }, false));
		assertFalse(graph.loading);
		assertFalse(error.getMessage().contains("malformed"));
		graph.load(null, null, new String[] { "connections:" }, false);
		assertFalse(graph.loading);
	}
}
