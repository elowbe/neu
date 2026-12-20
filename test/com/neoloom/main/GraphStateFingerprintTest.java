package com.neoloom.main;

import org.junit.jupiter.api.Test;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Graph;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;

/** Lightweight regression test. */
public final class GraphStateFingerprintTest {
	@Test
	void regression() {
		Graph graph = new Graph();
		JSONObject definition = new JSONObject().put("nodes", new JSONArray());
		ModuleNode module = new ModuleNode(graph, definition);
		module.properties.put("x", 10);
		module.properties.put("y", 20);

		long baseline = GraphStateFingerprint.compute(graph);
		check(!module.isModuleGraphLoaded(), "fingerprinting must not hydrate module graphs");
		module.toJSON();
		check(baseline == GraphStateFingerprint.compute(graph),
				"serialization representation changes must not look like editor changes");

		module.properties.put("x", 11);
		check(baseline != GraphStateFingerprint.compute(graph), "node movement must change the fingerprint");
		module.properties.put("x", 10);
		check(baseline == GraphStateFingerprint.compute(graph), "restoring a property must restore the fingerprint");

		ModuleInputNode source = new ModuleInputNode(graph, "source", String.class);
		ModuleInputNode target = new ModuleInputNode(graph, "target", String.class);
		long disconnected = GraphStateFingerprint.compute(graph);
		target.getAttribute("value").connect(source.getAttribute("output"));
		check(disconnected != GraphStateFingerprint.compute(graph),
				"connection edits must change the fingerprint without serializing the graph");

		Graph replacement = new Graph();
		new ModuleInputNode(replacement, "new-input", String.class);
		long beforeReplacement = GraphStateFingerprint.compute(graph);
		module.setModuleGraph(replacement);
		check(beforeReplacement != GraphStateFingerprint.compute(graph),
				"reloading a module definition must mark the parent graph as changed");

		System.out.println("Graph state fingerprint tests passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
