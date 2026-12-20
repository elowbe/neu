package com.neoloom.mcp;

import org.json.JSONObject;

import com.loom.graph.Graph;

/** Lets tests outside the package reach NeuMcpTools' package-private helpers. */
public final class NeuMcpToolsAccess {
	private NeuMcpToolsAccess() {
	}

	public static boolean expectedCheck(StringBuilder out, Graph graph, JSONObject expected) {
		return NeuMcpTools.appendExpectedCheck(out, graph, expected);
	}
}
