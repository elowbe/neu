package clovis;

import java.awt.Insets;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.NeuNode;

import clovis.GuidedTutorialDisplay.Step;
import clovis.GuidedTutorialDisplay.Target;
import clovis.TutorialManager.Complexity;
import clovis.TutorialManager.Subcategory;
import clovis.TutorialManager.TutorialInfo;

/** A sequence of real node additions and closer looks at individual terminals. */
record GraphLesson(String id, String title, String goal, Complexity level, Subcategory category,
		String duration, List<Stage> stages, String exercise, boolean runOnFinish) {

	record Link(String source, String output) {}

	record Stage(String key, Function<Graph, Node> factory, int x, int y, Map<String, Object> inputs,
			String terminal, String title, String explanation) {}

	static Stage focus(String key, String terminal, String title, String explanation) {
		return new Stage(key, null, 0, 0, Map.of(), terminal, title, explanation);
	}

	static Link from(String key, String output) {
		return new Link(key, output);
	}

	TutorialInfo info() {
		return new TutorialInfo(id, title, goal, level, category, duration, stages.size() + 2);
	}

	/** Build once, in order. Going back changes the spotlight, keeping subsequent work intact. */
	final class Build {
		private final Graph graph;
		private final Map<String, Node> nodes = new HashMap<>();
		private int built;

		Build(Graph graph) {
			this.graph = graph;
		}

		Node advance(int index) {
			while (built <= index) {
				Stage stage = stages.get(built++);
				if (stage.factory == null) continue;
				Node node = stage.factory.apply(graph);
				node.properties.put("x", stage.x).put("y", stage.y).put("quick_enabled", true);
				stage.inputs.forEach((name, value) -> {
					Attribute input = node.getAttribute(name);
					if (input == null || !input.isInput()) throw new IllegalArgumentException("Unknown input " + name);
					if (value instanceof Link link) {
						Attribute source = nodes.get(link.source).getAttribute(link.output);
						if (source == null || !source.isOutput()) throw new IllegalArgumentException("Unknown output " + link);
						input.connect(source);
					} else {
						node.properties.put("quick_" + name, value);
						input.setValue(value);
					}
				});
				nodes.put(stage.key, node);
			}
			return nodes.get(stages.get(index).key);
		}
	}

	Graph example() {
		Graph graph = new Graph();
		new Build(graph).advance(stages.size() - 1);
		return graph;
	}

	List<Step> steps(Neu neu, NeuGraph workspace) {
		Build build = new Build(workspace.graph);
		List<Step> steps = new ArrayList<>();
		steps.add(new Step(title, goal + " I’ll add the nodes as we go. The finished graph is yours to edit.",
				null, .55f, null));
		for (int i = 0; i < stages.size(); i++) {
			int index = i;
			Stage stage = stages.get(i);
			steps.add(new Step(stage.title, stage.explanation, () -> {
				Node node = build.nodes.get(stage.key);
				if (node == null) return null;
				NeuNode card = workspace.displayOf(node);
				if (card == null) return null;
				Box box = card.bounds;
				if (stage.terminal != null) {
					Field field = card.getInput(stage.terminal);
					if (field == null) field = card.getOutput(stage.terminal);
					if (field != null && !field.bounds.isEmpty()) box = field.bounds;
				}
				// Leave room for Clovis beside the field, even on tall workflow nodes.
				Insets insets = neu.getWorkspaceInsets();
				Vector2D center = box.getCenter().clone();
				float zoom = neu.getCamera().zoom;
				center.x += (neu.getWidth() * .20f - insets.left / 2f) / zoom;
				center.y -= insets.top / (2f * zoom);
				neu.getCamera().goTo(center);
				return new Target(card.getCamera(), box, stage.terminal == null ? stage.title : stage.terminal);
			}, stage.terminal == null ? .68f : .9f, () -> {
				if (build.built == 0) workspace.createHistoricRecord(true);
				Node model = build.advance(index);
				if (workspace.displayOf(model) == null) workspace.createDisplay(neu, model);
			}));
		}
		steps.add(new Step(runOnFinish ? "Run and experiment" : "Try it yourself", exercise,
				neu::getRunControlTarget, null, () -> frameGraph(neu, workspace)));
		return steps;
	}

	private static void frameGraph(Neu neu, NeuGraph workspace) {
		if (Neu.mainNodeGraph != workspace || workspace.nodes.isEmpty()) return;
		Rectangle2D bounds = workspace.nodes.getFirst().bounds.getRectangle();
		for (var card : workspace.nodes) bounds.add(card.bounds.getRectangle());
		Insets insets = neu.getWorkspaceInsets();
		float width = neu.getWidth() - insets.left - insets.right - 64;
		float height = neu.getHeight() - insets.top - insets.bottom - 64;
		float zoom = (float) Math.min(width / bounds.getWidth(), height / bounds.getHeight());
		zoom = Math.max(neu.getCamera().minZoom, Math.min(.75f, zoom));
		Vector2D center = new Vector2D((float) bounds.getCenterX(), (float) bounds.getCenterY());
		center.x += (insets.right - insets.left) / (2f * zoom);
		center.y += (insets.bottom - insets.top) / (2f * zoom);
		neu.requestCameraView(center, zoom);
	}
}
