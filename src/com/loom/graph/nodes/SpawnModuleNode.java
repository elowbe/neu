package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;

import com.jinteractive.gui.Display;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;

/**
 * A module used like a prefab: every run starts a new, independent copy of the
 * module graph instead of re-running one shared copy. Earlier copies keep
 * running, and the UI they built stays up, until the parent graph stops.
 *
 * <p>A plain {@link ModuleNode} that a button re-triggers is reset first, which
 * destroys the UI of its previous run, so it can only ever show one copy. This
 * node is for the cases that need many: a button that adds a row each time it
 * is clicked, or the same calculation run once per item.</p>
 */
public class SpawnModuleNode extends ModuleNode {
	{
		nodeDescription = "Runs a fresh, independent copy of a nested module graph every time it executes, like spawning a prefab. Earlier copies keep running and keep the UI they built until the parent graph stops, so a button wired to it adds another copy (for example another row) on each click. Outputs report the newest copy.";
	}

	public SpawnModuleNode(Graph graph) {
		super(graph);
	}

	public SpawnModuleNode(Graph graph, JSONObject moduleDefinition) {
		super(graph, moduleDefinition);
	}

	public SpawnModuleNode(Graph graph, JSONObject moduleDefinition, String serializedModuleDefinition) {
		super(graph, moduleDefinition, serializedModuleDefinition);
	}

	public SpawnModuleNode(Graph graph, String serializedModuleDefinition) {
		super(graph, serializedModuleDefinition);
	}

	/** Spawned copies outlive a reset; they end with the parent graph's run. */
	@Override
	protected void resetModuleGraph() {
	}

	@Override
	public void execute() {
		// Hydrating the shared copy binds the public terminals; it is never run.
		getModuleGraph();
		Graph parent = getGraph();
		Graph instance = newModuleGraphInstance();
		List<ModuleOutputNode> outputs = new ArrayList<>();
		for (Node node : instance.getNodeList()) {
			if (node instanceof ModuleInputNode input) {
				Attribute outer = getAttribute(input.label);
				if (outer != null && outer.isInput()) {
					input.properties.put("quick_value", outer.getValue());
				}
			} else if (node instanceof ModuleOutputNode output) {
				outputs.add(output);
			}
		}
		instance.inheritRunContext(parent);

		Thread runner = new Thread(() -> {
			try {
				instance.execute();
			} finally {
				adoptDisplays(parent, instance);
			}
		}, "SpawnModule-" + getID());
		runner.setDaemon(true);
		runner.start();
		Thread watcher = new Thread(() -> stopWithParent(parent, instance, runner), "SpawnModuleWatch-" + getID());
		watcher.setDaemon(true);
		watcher.start();

		// Return once every output has a value so the trigger (a button) finishes,
		// while the copy keeps running for any UI it built.
		while (parent.isRunning && runner.isAlive() && !outputsComplete(outputs)) {
			copyOutputs(outputs, true);
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		copyOutputs(outputs, false);
	}

	/** Stops the copy when the parent run ends, so its UI goes away with the parent's. */
	private static void stopWithParent(Graph parent, Graph instance, Thread runner) {
		while (parent.isRunning && runner.isAlive()) {
			adoptDisplays(parent, instance);
			try {
				Thread.sleep(20);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		if (!parent.isRunning) {
			instance.stop();
		}
	}

	/** Lets the parent destroy the copy's UI when it stops or resets. */
	private static void adoptDisplays(Graph parent, Graph instance) {
		// A snapshot, since the copy's nodes may be adding displays meanwhile.
		for (Display display : instance.createdDisplays.toArray(new Display[0])) {
			if (display != null && !parent.createdDisplays.contains(display)) {
				parent.createdDisplays.add(display);
			}
		}
	}

	private static boolean outputsComplete(List<ModuleOutputNode> outputs) {
		for (ModuleOutputNode output : outputs) {
			if (output.isEnabled() && !output.complete) {
				return false;
			}
		}
		return true;
	}

	private void copyOutputs(List<ModuleOutputNode> outputs, boolean completedOnly) {
		for (ModuleOutputNode output : outputs) {
			if (completedOnly && !(output.complete && output.isEnabled())) {
				continue;
			}
			Attribute outer = getAttribute(output.label);
			if (outer != null && outer.isOutput()) {
				outer.setValue(output.getAttribute("value").getValue());
			}
		}
	}
}
