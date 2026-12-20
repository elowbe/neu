package clovis;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.Env;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.AlertNode;
import com.loom.graph.nodes.ComfyuiWorkflowNode;
import com.loom.graph.nodes.HttpReturnNode;
import com.loom.graph.nodes.HttpServerNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.loom.graph.nodes.ShaderApplyNode;
import com.loom.graph.nodes.ShaderInputsNode;

import clovis.TutorialManager.Subcategory;

/** Check the same stage definitions used by Clovis, including their serialized graph forms. */
public final class GraphLessonsTest {
	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", Files.createTempDirectory("neu-graph-lessons").toString());
		AppDirs.init("GraphLessonsTest");
		var catalog = new TutorialManager(null).tutorials();
		Set<String> ids = new HashSet<>();
		for (var info : catalog) check(ids.add(info.id()), "Duplicate lesson " + info.id());
		for (var topic : Subcategory.values()) {
			check(catalog.stream().filter(t -> t.subcategory() == topic).count() >= 2, "Progression for " + topic);
		}
		for (var lesson : GraphLessons.all()) {
			check(catalog.contains(lesson.info()), "Missing catalog entry for " + lesson.id());
			var graph = new Graph();
			var build = lesson.new Build(graph);
			for (int i = 0; i < lesson.stages().size(); i++) {
				var stage = lesson.stages().get(i);
				Node node = build.advance(i);
				check(node != null && (stage.terminal() == null || node.hasAttribute(stage.terminal())),
						"Missing focus for " + lesson.id() + " / " + stage.title());
				int size = graph.getNodeList().size();
				if (i > 0) build.advance(i - 1);
				check(node == build.advance(i) && graph.getNodeList().size() == size, "Replay changed " + lesson.id());
			}
			Graph saved = Graph.fromJSON(new JSONObject(graph.toJSON().toString()));
			// A full graph reset runs shader cleanup, which asks for an OpenGL context.
			// These structural checks only need the serialized inputs and connections.
			for (Node node : saved.getNodeList()) {
				node.reset();
				node.setInputs();
			}
			check(saved.validate(), lesson.id() + " has invalid inputs " + saved.findInvalidAttributes());
			check(saved.getNodeList().size() == graph.getNodeList().size(), "Missing saved node in " + lesson.id());
			switch (lesson.category()) {
			case GETTING_STARTED -> checkEnvironment(saved);
			case MATH, LOGIC, SUBMODULES -> checkCalculation(lesson, saved);
			case WEB_SERVERS -> checkServer(lesson, saved);
			case COMFYUI -> checkWorkflow(lesson, saved);
			case SHADERS -> checkShader(saved);
			default -> throw new AssertionError("Untested category " + lesson.category());
			}
		}
		System.out.println("Graph lessons passed");
	}

	private static void checkEnvironment(Graph graph) throws Exception {
		var variable = graph.getNodeList().getFirst();
		var alert = graph.getNodeList().getLast();
		check("DEMO_API_KEY".equals(variable.getAttribute("variableName").getValue()), "Look up the example name");
		check(alert.getAttribute("message").getConnected() == variable.getAttribute("exists"),
				"Only the presence flag goes to Alert");
		Files.writeString(AppDirs.path("env").toPath(), "DEMO_API_KEY=private-test-value\n");
		Env.reload();
		var messages = new java.util.ArrayList<String>();
		AlertNode.setAlertCallback(messages::add);
		try {
			run(graph);
			check(messages.equals(List.of("true")), "The configured key should be found");
			check(!graph.toJSON().toString().contains("private-test-value"), "The graph must not save the API key");
			variable.properties.put("quick_variableName", "NEU_TEST_MISSING_" + System.nanoTime());
			run(graph);
			check(messages.equals(List.of("true", "false")), "Missing key should return false");
		} finally {
			AlertNode.setAlertCallback(null);
		}
	}

	private static void checkCalculation(GraphLesson lesson, Graph graph) throws InterruptedException {
		var result = new AtomicReference<String>();
		AlertNode.setAlertCallback(result::set);
		try {
			run(graph);
			if (lesson.id().equals("create-submodule")) {
				var output = (ModuleOutputNode) graph.getNodeList().getLast();
				check(output.label.equals("doubled") && output.getAttribute("value").getValue().equals(14d),
						"Module output");
				return;
			}
			String expected = switch (lesson.id()) {
			case "math-percent" -> "16.0";
			case "math-average" -> "18.0";
			case "logic-if" -> "Start";
			case "logic-and" -> "Hold";
			case "reuse-submodule" -> "12.0";
			default -> throw new AssertionError(lesson.id());
			};
			check(expected.equals(result.get()), lesson.id() + " returned " + result.get());
			var nodes = graph.getNodeList();
			String changed = switch (lesson.id()) {
			case "math-percent" -> { nodes.getFirst().properties.put("quick_a", 25d); yield "20.0"; }
			case "math-average" -> { nodes.get(1).properties.put("quick_b", 30d); yield "20.0"; }
			case "logic-if" -> { nodes.getFirst().properties.put("quick_value1", "Ready"); yield "Wait"; }
			case "logic-and" -> { nodes.get(1).properties.put("quick_value", true); yield "Ship"; }
			case "reuse-submodule" -> { nodes.getFirst().properties.put("quick_amount", 5d); yield "20.0"; }
			default -> throw new AssertionError(lesson.id());
			};
			run(graph);
			check(changed.equals(result.get()), "Exercise " + lesson.id() + " returned " + result.get());
		} finally {
			AlertNode.setAlertCallback(null);
		}
	}

	private static void run(Graph graph) throws InterruptedException {
		graph.reset();
		Thread run = Thread.startVirtualThread(graph::execute);
		run.join(5000);
		if (run.isAlive()) {
			graph.stop();
			throw new AssertionError("Stalled graph");
		}
	}

	private static void checkServer(GraphLesson lesson, Graph graph) {
		check(!lesson.runOnFinish(), "No automatic network listeners");
		var server = (HttpServerNode) graph.getNodeList().getFirst();
		var responses = graph.getNodeList().stream().filter(HttpReturnNode.class::isInstance)
				.map(HttpReturnNode.class::cast).toList();
		check(server.getAttribute("port").getValue().equals(8765), "Port must match instructions");
		for (var reply : responses) {
			check(reply.getAttribute("httpExchange").getConnected() == server.getAttribute("GET"), "GET exchange");
		}
		if (lesson.id().equals("web-hello")) {
			check(responses.getFirst().getConfiguredPath().equals("/hello"), "Hello route");
		} else {
			check(responses.stream().map(HttpReturnNode::getConfiguredPath).toList().equals(List.of("/", "/status", "")),
					"Routes and fallback");
			check(responses.getLast().getAttribute("statusCode").getValue().equals(404), "Missing resource");
			check(new JSONObject(responses.get(1).getAttribute("data").getValue().toString()).getBoolean("ready"),
					"JSON response");
		}
	}

	private static void checkWorkflow(GraphLesson lesson, Graph graph) {
		check(!lesson.runOnFinish(), "No automatic requests");
		var nodes = graph.getNodeList();
		nodes.getFirst().setInputs();
		if (nodes.get(1) instanceof ComfyuiWorkflowNode workflow) {
			nodes.getFirst().execute();
			JSONObject prompt = new JSONObject(workflow.getAttribute("workflow").getValue().toString());
			check(prompt.getJSONObject("1").getJSONObject("inputs").getInt("width") == 256, "Original width");
			check(workflow.getAttribute("inputOverrides").getValue().equals("1.width=512"), "Width override");
			check(nodes.getLast().getAttribute("message").getConnected() == workflow.getAttribute("image0"), "Image preview");
		} else {
			check(nodes.getFirst().getAttribute("folder").getValue().equals("checkpoints"), "Model folder");
			check(nodes.getLast().getAttribute("message").getConnected() == nodes.getFirst().getAttribute("list"), "Model list");
			check(nodes.getLast().getAttribute("sync").getConnected() == nodes.getFirst().getAttribute("_sync"),
					"Wait until the server returns the list");
		}
	}

	private static void checkShader(Graph graph) {
		for (Node node : graph.getNodeList()) {
			if (node instanceof ShaderInputsNode inputs) {
				inputs.execute();
				check(inputs.getAttribute("parameters").getValue().toString().contains("radius"), "Uniform name");
			}
			if (node instanceof ShaderApplyNode apply) {
				check(apply.getAttribute("shaderProgram").getConnected().label.equals("program"), "Compiled program");
				check(apply.getAttribute("inputImage").getConnected().label.equals("outputImage"), "Image dimensions");
			}
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
