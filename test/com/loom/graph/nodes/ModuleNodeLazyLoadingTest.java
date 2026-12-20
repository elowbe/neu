package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;

/** Lightweight regression test. */
public final class ModuleNodeLazyLoadingTest {
	@Test
	void regression() {
		Graph definitionGraph = new Graph();
		ModuleInputNode input = new ModuleInputNode(definitionGraph, "prompt", String.class);
		checkAllInputsOptional(input);
		input.properties.put("quick_value", "hello");
		input.getAttribute("value").options = "hello\nworld";
		new ModuleInputNode(definitionGraph, "optional", String.class);
		new ModuleOutputNode(definitionGraph, "result", String.class);
		new ModuleNode(definitionGraph, "{\"nodes\":[]}");

		Graph parent = new Graph();
		ModuleNode directlyImported = new ModuleNode(parent, definitionGraph.toJSON());
		directlyImported.properties.put("quick_enabled", true);
		check(!directlyImported.isModuleGraphLoaded(),
				"constructing a module must not materialize its implementation graph");
		check(!directlyImported.getAttribute("prompt").required
				&& !directlyImported.getAttribute("optional").required,
				"all public module inputs must be optional");
		check(directlyImported.isValid() && directlyImported.isReady(),
				"an unconnected module input without a default must not block its module");
		JSONObject serializedNode = directlyImported.toJSON();
		setSerializedRequired(serializedNode, "optional", true);
		String embeddedDefinition = serializedNode.getJSONObject("properties").getString("graph");
		check(!directlyImported.isModuleGraphLoaded(), "serializing a module must not hydrate it");

		JSONObject parentJson = new JSONObject().put("nodes", new JSONArray().put(serializedNode));
		Graph restoredParent = Graph.fromJSON(parentJson);
		ModuleNode restored = (ModuleNode) restoredParent.getNodeList().get(0);
		check(!restored.isModuleGraphLoaded(),
				"loading a parent graph must leave its embedded module definition unparsed");
		check(!restored.properties.has("graph"),
				"the nested graph String must be owned once, not duplicated in properties");
		check(restored.getAttribute("prompt") != null && restored.getAttribute("result") != null,
				"saved public module attributes must remain available without hydration");
		restored.setInputs();
		check(!restored.getAttribute("optional").required && restored.isValid() && restored.isReady(),
				"legacy required module inputs must become optional without hydrating the module");
		check("hello\nworld".equals(restored.getAttribute("prompt").options),
				"module input choices must survive lazy restoration");

		restored.reset();
		restored.getDefinitionFingerprint();
		restored.toJSON();
		check(!restored.isModuleGraphLoaded(),
				"reset, fingerprinting, and serialization must all preserve laziness");
		check(new JSONObject(embeddedDefinition).similar(
				new JSONObject(restored.toJSON().getJSONObject("properties").getString("graph"))),
				"lazy serialization must preserve the embedded graph definition");

		Graph implementation = restored.getModuleGraph();
		check(restored.isModuleGraphLoaded(), "getModuleGraph must hydrate on explicit use");
		check(restored.inputNodes.size() == 2 && restored.outputNodes.size() == 1,
				"hydration must bind the public interface to its implementation nodes");
		ModuleNode nested = null;
		for (com.loom.graph.Node node : implementation.getNodeList()) {
			if (node instanceof ModuleNode module) {
				nested = module;
			}
		}
		check(nested != null && !nested.isModuleGraphLoaded(),
				"hydrating one level must not recursively hydrate nested modules");

		System.out.println("ModuleNode lazy loading tests passed");
	}

	private static void checkAllInputsOptional(ModuleInputNode input) {
		for (Attribute attribute : input.getAttributes()) {
			check(!attribute.isInput() || !attribute.required,
					"ModuleInputNode input must be optional: " + attribute.label);
		}
	}

	private static void setSerializedRequired(JSONObject node, String label, boolean required) {
		JSONArray attributes = node.getJSONArray("attributes");
		for (int i = 0; i < attributes.length(); i++) {
			JSONObject attribute = attributes.getJSONObject(i);
			if (label.equals(attribute.optString("label"))) {
				attribute.put("required", required);
				return;
			}
		}
		throw new AssertionError("Missing serialized attribute: " + label);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
