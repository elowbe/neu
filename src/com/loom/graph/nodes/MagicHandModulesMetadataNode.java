package com.loom.graph.nodes;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.neoloom.main.MagicHandRecorder;

/**
 * Builds the same {@code modules} {@link JSONArray} as Magic Hand dataset export:
 * parses {@code createmodule} paths from a script, merges {@code ModuleNode} origins
 * from an optional graph JSON snapshot, resolves {@code .neu} files on disk, and
 * reads inputs/outputs from headless {@link com.loom.graph.nodes.ModuleNode} instances.
 */
public class MagicHandModulesMetadataNode extends Node {

	public MagicHandModulesMetadataNode(Graph graph) {
		super(graph);
		nodeDescription = "Parses createmodule references from MagicHand code and ModuleNode origins from an optional graph snapshot, resolves .neu files, and returns module input/output metadata for dataset export with status.";
		this.category = "Magic Hand";

		addAttribute(new Attribute(this, String.class, "magicHandCode", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "originalGraph", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "modules", IOState.OUTPUT, true));
		addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object codeObj = getAttribute("magicHandCode").getValue();
		String code = codeObj == null ? "" : codeObj.toString();
		JSONObject graphState = coerceOriginalGraph(getAttribute("originalGraph").getValue());
		try {
			JSONArray modules = MagicHandRecorder.buildModulesExportList(code, graphState);
			getAttribute("modules").setValue(modules);
			getAttribute("status").setValue("ok (" + modules.length() + " modules)");
		} catch (Throwable t) {
			getAttribute("modules").setValue(new JSONArray());
			getAttribute("status").setValue("Error: " + t.getMessage());
		}
	}

	private static JSONObject coerceOriginalGraph(Object v) {
		if (v == null) {
			return null;
		}
		if (v instanceof JSONObject) {
			JSONObject o = (JSONObject) v;
			return o.has("nodes") ? o : null;
		}
		if (v instanceof String) {
			String s = ((String) v).trim();
			if (s.isEmpty()) {
				return null;
			}
			try {
				JSONObject o = new JSONObject(s);
				return o.has("nodes") ? o : null;
			} catch (Exception e) {
				return null;
			}
		}
		return null;
	}
}
