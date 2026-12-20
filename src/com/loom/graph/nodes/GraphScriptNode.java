package com.loom.graph.nodes;

import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.neoloom.main.GraphScript;
import com.neoloom.main.MagicHand;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;

/**
 * Loom node that runs a {@link GraphScript} program against a live
 * {@link NeuGraph} or {@link NodeGraph}, mirroring {@link MagicHandNode}
 * but taking JavaScript-flavoured source instead of newline-separated
 * MagicHand commands.
 *
 * <p>Inputs: {@code nodeGraph}, {@code script}. Outputs: {@code result}
 * (return value of the script), {@code printedOutput} (from
 * {@link GraphScript#getOutput()}), {@code status}, {@code success}.</p>
 */
public class GraphScriptNode extends Node {

	public GraphScriptNode(Graph graph) {
		super(graph);
		nodeDescription = "Executes a JavaScript-flavoured GraphScript program against a supplied live NeuGraph or NodeGraph, allowing graph edits and execution. Returns the script value, captured printed text, success flag, and status.";
		addAttribute(new Attribute(this, Object.class, "nodeGraph", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "script", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "result", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "printedOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object nodeGraphObj = getAttribute("nodeGraph").getValue();
		Object scriptObj = getAttribute("script").getValue();
		String script = scriptObj == null ? "" : scriptObj.toString();

		if (nodeGraphObj == null || script.trim().isEmpty()) {
			setAttribute("status", "Error: Missing nodeGraph or script");
			setAttribute("result", null);
			setAttribute("printedOutput", "");
			setAttribute("success", false);
			return;
		}

		MagicHand magicHand = null;
		try {
			String graphType;
			if (nodeGraphObj instanceof NeuGraph) {
				NeuGraph neuGraph = (NeuGraph) nodeGraphObj;
				GraphicsPanel panel = neuGraph.getPanel();
				Camera camera = new Camera(panel);
				magicHand = new MagicHand(neuGraph, camera);
				graphType = "NeuGraph";
			} else if (nodeGraphObj instanceof NodeGraph) {
				NodeGraph nodeGraph = (NodeGraph) nodeGraphObj;
				GraphicsPanel panel = nodeGraph.getPanel();
				Camera camera = new Camera(panel);
				magicHand = new MagicHand(nodeGraph, camera);
				graphType = "NodeGraph";
			} else {
				setAttribute("status",
						"Error: Input must be a NeuGraph or NodeGraph, got: "
								+ nodeGraphObj.getClass().getSimpleName());
				setAttribute("result", null);
				setAttribute("printedOutput", "");
				setAttribute("success", false);
				return;
			}

			if (Neu.neu != null) {
				Neu.neu.magicHands.add(magicHand);
			}

			GraphScript gs = new GraphScript(magicHand);
			Object result = gs.run(script);
			String printed = gs.getOutput();

			boolean ok = !(result instanceof String
					&& ((String) result).startsWith("GraphScript error:"));

			setAttribute("result", result);
			setAttribute("printedOutput", printed);
			setAttribute("success", ok);

			StringBuilder status = new StringBuilder();
			if (ok) {
				status.append("Success: GraphScript finished on ").append(graphType);
			} else {
				status.append("Failure: ").append(result);
			}
			if (!printed.isEmpty()) {
				status.append("\nPrinted output:\n").append(printed);
			}
			setAttribute("status", status.toString());

		} catch (Exception e) {
			setAttribute("status", "Error: " + e.getMessage() + "\nAt: " + e.getStackTrace()[0]);
			setAttribute("result", null);
			setAttribute("printedOutput", "");
			setAttribute("success", false);
		} finally {
			if (magicHand != null) {
				magicHand.destroy();
			}
		}
	}
}
