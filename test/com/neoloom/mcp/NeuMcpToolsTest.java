package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.imageio.ImageIO;

import org.json.JSONObject;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Graph;
import com.loom.graph.nodes.UiCanvasNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpClient.CallResult;

/** Drives the Neu MCP tools end to end over HTTP against a headless graph. */
public final class NeuMcpToolsTest {

	@Test
	void compilingCanvasIsNotReadyForPlaytesting() throws InterruptedException {
		Graph graph = new Graph();
		UiCanvasNode canvas = new UiCanvasNode(graph);
		graph.isRunning = true;
		canvas.calculating = true;
		check(!NeuMcpTools.waitForQuiet(graph, 0, 0, () -> false), "Still compiling the canvas");
		canvas.calculating = false;
		canvas.complete = true;
		check(NeuMcpTools.waitForQuiet(graph, 0, 0, () -> false), "Finished nodes must not block readiness");
	}

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", Files.createTempDirectory("neu-mcp-test-data-").toString());
		AppDirs.init("NeuMcpToolsTest");
		GraphicsPanel panel = createPanel();
		NeuGraph graph = new NeuGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());
		graph.update(panel, 0f);

		Path projects = Files.createTempDirectory("neu-projects-");
		Files.createDirectories(projects.resolve("util"));
		Files.writeString(projects.resolve("util/join-words.neu"), MODULE_JSON);
		Files.writeString(projects.resolve("plain-graph.neu"), "{\"nodes\": []}");
		Files.writeString(projects.resolve("broken.neu"), "not json");

		Set<String> cancelled = ConcurrentHashMap.newKeySet();
		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		new NeuMcpTools(new NeuMcpTools.GraphHost() {
			@Override
			public NeuGraph graph(String token) {
				return graph;
			}

			@Override
			public MagicHand openMagicHand(NeuGraph g) {
				return new MagicHand(g, panel.getCamera(), true);
			}

			@Override
			public void closeMagicHand(MagicHand hand) {
				hand.destroy();
			}
		}, cancelled::contains, () -> projects).registerAll(server);
		server.start(0);
		String token = server.issueToken();
		McpClient client = new McpClient(server.endpoint(), token);
		Duration timeout = Duration.ofSeconds(60);
		try {
			List<String> names = client.listTools().stream().map(McpClient.ToolInfo::name).toList();
			check(names.equals(List.of("get_graph", "list_node_types", "describe_node_type", "list_modules",
					"describe_module", "magichand_reference", "run_magichand", "run_graph", "get_terminal_value", "stop_graph",
					"wait", "undo_last_change")),
					"tool list " + names);

			long waitStart = System.currentTimeMillis();
			CallResult waited = client.callTool("wait", new JSONObject().put("seconds", 0.3), timeout);
			check(!waited.isError() && waited.text().startsWith("Waited")
					&& System.currentTimeMillis() - waitStart >= 300, "wait: " + waited.text());
			check(client.callTool("wait", new JSONObject(), timeout).isError(), "wait without seconds is an error");

			CallResult modules = client.callTool("list_modules", new JSONObject(), timeout);
			check(!modules.isError() && modules.text().contains("1 modules")
					&& modules.text().contains("util/join-words : (first Text, mode Select) ; (joined Text)")
					&& !modules.text().contains("plain-graph"), "modules: " + modules.text());

			CallResult moduleSearch = client.callTool("list_modules", new JSONObject().put("query", "join"),
					timeout);
			check(moduleSearch.text().startsWith("util/join-words"), "module search: " + moduleSearch.text());

			CallResult module = client.callTool("describe_module", new JSONObject().put("path", "util/join-words"),
					timeout);
			check(!module.isError() && module.text().contains("createmodule \"util/join-words\"")
					&& module.text().contains("first: Text (default: hi)")
					&& module.text().contains("options: a | b") && module.text().contains("joined: Text"),
					"describe module: " + module.text());

			CallResult noModule = client.callTool("describe_module", new JSONObject().put("path", "join"), timeout);
			check(noModule.isError() && noModule.text().contains("util/join-words"), "unknown module suggests");

			CallResult empty = client.callTool("get_graph", new JSONObject(), timeout);
			check(!empty.isError() && empty.text().contains("empty"), "empty graph: " + empty.text());

			CallResult types = client.callTool("list_node_types", new JSONObject().put("query", "text"), timeout);
			check(!types.isError() && types.text().contains("Text :"), "node search: " + types.text());
			check(types.text().contains("(description)"), "catalog exposes node descriptions");
			CallResult purposeSearch = client.callTool("list_node_types",
					new JSONObject().put("query", "UTF-16"), timeout);
			check(!purposeSearch.isError() && purposeSearch.text().contains("StringLength :"),
					"search matches description text: " + purposeSearch.text());

			CallResult described = client.callTool("describe_node_type", new JSONObject().put("type", "Text"),
					timeout);
			check(!described.isError() && described.text().contains("input"), "describe: " + described.text());
			check(described.text().contains("Description: ") && !described.text().contains("Performs the "),
					"type details use the explicit node description: " + described.text());

			String pipeline = "gpu.pipelinedReadback = true";
			check(NeuMcpAgentService.SERVER_INSTRUCTIONS.contains(pipeline), "MCP canvas pipeline default");
			for (boolean project : List.of(false, true)) {
				String prompt = NeuMcpAgentService.systemPrompt(project, false, "localhost");
				check(prompt.contains(pipeline) && prompt.contains("readbackDelayed"), "Canvas pipeline and overlay timing");
				check(prompt.contains("gpu.pbr()") && prompt.contains("prefer tessellated displacement over parallax")
						&& prompt.contains("heightTexture: heightMap, tessellation:"), "Agent prefers PBR displacement");
				check(prompt.contains("input.pressed(") && prompt.contains("input.activeDevice")
						&& prompt.contains("WheelFeedback.engage") && prompt.contains("feedbackEnabled && driving")
						&& prompt.contains("canTrueForce()")
						&& prompt.contains("WheelInput") && prompt.contains("InputAction") && prompt.contains("\"controllers\""),
						"Missing game input and playtest instructions");
			}
			CallResult canvas = client.callTool("describe_node_type", new JSONObject().put("type", "UiCanvas"), timeout);
			check(canvas.text().contains(pipeline) && canvas.text().contains("readbackDelayed")
					&& !canvas.text().contains("synchronous drawing"), "Canvas pipeline guidance");
			check(!canvas.isError() && canvas.text().contains("gpu.art(") && canvas.text().contains("gpu.sprites(")
					&& canvas.text().contains("gpu.lit(") && canvas.text().contains("gpu.pbr()")
					&& canvas.text().contains("pbr.render {") && canvas.text().contains("Prefer tessellation"), "Canvas drawing helpers are visible to agents");
			for (String[] lookup : new String[][] { { "controller input nodes", "create InputAction" },
					{ "TRUEFORCE", "input.wheelFeedback(" }, { "force feedback", "create WheelFeedback" },
					{ "logitech pedals", "input.axis(" }, { "gpu illustrated sprites", "gpu.sprites(" },
					{ "gpu lit studio", "gpu.lit(" }, { "gpu pbr", "gpu.pbr()" } }) {
				CallResult example = client.callTool("magichand_reference", new JSONObject().put("query", lookup[0]), timeout);
				check(!example.isError() && example.text().contains(lookup[1]), "Canvas reference lookup for " + lookup[0]);
			}
			for (String query : List.of("3d rotating cube", "show me a rotating blue cube", "3d game", "3d model viewer",
					"tessellation", "height map displacement")) {
				String text = client.callTool("magichand_reference", new JSONObject().put("query", query), timeout).text();
				String first = text.substring(text.indexOf("=== Examples"));
				first = first.substring(0, Math.max(first.indexOf("\n----\n"), 0));
				check(first.contains(pipeline) && first.contains("gpu.pbr()") && first.contains("heightTexture: flutes, tessellation:"),
						"PBR with tessellation is the first 3D example for '" + query + "'");
			}

			CallResult unknownType = client.callTool("describe_node_type",
					new JSONObject().put("type", "DefinitelyNotANode"), timeout);
			check(unknownType.isError(), "unknown type is an error");

			CallResult reference = client.callTool("magichand_reference", new JSONObject().put("query", "connect"),
					timeout);
			check(!reference.isError() && reference.text().contains("getid") && reference.text().contains("Examples"),
					"reference");

			String script = String.join("\n", "# two text nodes, wired together", "create TextNode",
					"create TextNode", "getid @0 \"output\"", "getid @1 \"input\"", "connect @2 @3",
					"getid @0 \"input\"", "goto @5", "set \"hello mcp\"");
			CallResult edit = client.callTool("run_magichand", new JSONObject().put("script", script), timeout);
			check(!edit.isError(), "edit failed:\n" + edit.text());
			check(edit.text().contains("0: create TextNode") && edit.text().contains("succeeded"),
					"edit result pairs commands: " + edit.text());
			check(graph.graph.getNodeList().size() == 2, "two nodes created");

			CallResult after = client.callTool("get_graph", new JSONObject(), timeout);
			check(after.text().contains("connected to Node"), "connection visible: " + after.text());
			check(after.text().contains("Description: ") && !after.text().contains("Performs the "),
					"live graph summary includes explicit node descriptions: " + after.text());

			CallResult run = client.callTool("run_graph", new JSONObject().put("timeout_seconds", 30), timeout);
			check(run.text().startsWith("Run finished"), "run: " + run.text());
			check(run.text().contains("hello mcp"), "output value reported: " + run.text());
			CallResult mismatch = client.callTool("run_graph", new JSONObject()
					.put("expected", new JSONObject().put("missing", 42)), timeout);
			check(mismatch.isError() && mismatch.text().contains("do NOT match"), "Expected mismatch must fail");

			com.loom.graph.Node first = graph.graph.getNodeList().get(0);
			com.loom.graph.Node second = graph.graph.getNodeList().get(1);
			CallResult value = client.callTool("get_terminal_value",
					new JSONObject().put("node_id", first.getID()).put("terminal", "output"), timeout);
			check(!value.isError() && value.text().contains("Output 'output'") && value.text().contains("hello mcp")
					&& value.images().isEmpty(), "text terminal value: " + value.text());
			CallResult received = client.callTool("get_terminal_value",
					new JSONObject().put("node_id", second.getID()).put("terminal", "input"), timeout);
			check(received.text().contains("from node " + first.getID()) && received.text().contains("hello mcp"),
					"input shows the value it receives: " + received.text());

			CallResult finished = client.callTool("wait", new JSONObject().put("node_id", first.getID()), timeout);
			check(!finished.isError() && finished.text().startsWith("Done after")
					&& finished.text().contains("finished in") && finished.text().contains("hello mcp"),
					"wait for a finished node returns at once with its values: " + finished.text());
			CallResult hasValue = client.callTool("wait",
					new JSONObject().put("node_id", first.getID()).put("terminal", "output"), timeout);
			check(!hasValue.isError() && hasValue.text().contains("has a value")
					&& hasValue.text().contains("hello mcp"), "wait for a terminal with a value: " + hasValue.text());
			CallResult idle = client.callTool("wait",
					new JSONObject().put("node_id", first.getID()).put("fresh", true), timeout);
			check(idle.isError() && idle.text().contains("not running"), "fresh wait on a stopped graph: " + idle.text());
			CallResult orphanTerminal = client.callTool("wait", new JSONObject().put("terminal", "output"), timeout);
			check(orphanTerminal.isError(), "terminal without node_id is an error");

			second.getAttribute("output").setValue(null);
			graph.graph.isRunning = true;
			Thread setter = new Thread(() -> {
				try {
					Thread.sleep(400);
				} catch (InterruptedException e) {
					return;
				}
				second.getAttribute("output").setValue("arrived later");
			});
			long gainStart = System.currentTimeMillis();
			setter.start();
			CallResult gained = client.callTool("wait", new JSONObject().put("node_id", second.getID())
					.put("terminal", "output").put("seconds", 10), timeout);
			setter.join();
			graph.graph.isRunning = false;
			check(!gained.isError() && gained.text().contains("arrived later")
					&& System.currentTimeMillis() - gainStart >= 400, "wait until a terminal gains a value: "
							+ gained.text());
			CallResult timedOut = client.callTool("wait", new JSONObject().put("node_id", second.getID())
					.put("terminal", "output").put("fresh", true).put("seconds", 0.5), timeout);
			check(!timedOut.isError() && timedOut.text().startsWith("Timed out"),
					"fresh terminal wait with no change: " + timedOut.text());

			BufferedImage big = new BufferedImage(2000, 1000, BufferedImage.TYPE_INT_RGB);
			Path pictureFile = Files.createTempFile("neu-terminal-", ".png");
			ImageIO.write(new BufferedImage(30, 20, BufferedImage.TYPE_INT_ARGB), "png", pictureFile.toFile());
			second.getAttribute("output").setValue(java.util.List.of(big, pictureFile.toString()));
			CallResult pictures = client.callTool("get_terminal_value",
					new JSONObject().put("node_id", second.getID()).put("terminal", "output"), timeout);
			check(!pictures.isError() && pictures.images().size() == 2
					&& pictures.text().contains("Image 2000x1000 (attached as image 1)")
					&& pictures.text().contains("(image 30x20) (attached as image 2)"),
					"image values attach: " + pictures.text());
			BufferedImage shown = ImageIO.read(new ByteArrayInputStream(
					Base64.getDecoder().decode(pictures.images().get(0))));
			check(shown != null && shown.getWidth() == 1024 && shown.getHeight() == 512, "attached images are scaled");
			CallResult textOnly = client.callTool("get_terminal_value", new JSONObject()
					.put("node_id", second.getID()).put("terminal", "output").put("images", false), timeout);
			check(textOnly.images().isEmpty() && textOnly.text().contains("Image 2000x1000"), "images=false");
			CallResult noTerminal = client.callTool("get_terminal_value",
					new JSONObject().put("node_id", second.getID()).put("terminal", "nope"), timeout);
			check(noTerminal.isError() && noTerminal.text().contains("'output'"), "unknown terminal lists labels");
			second.getAttribute("output").setValue(null);

			String moduleFile = projects.resolve("util/join-words.neu").toString();
			CallResult added = client.callTool("run_magichand", new JSONObject().put("script",
					"createmodule \"" + moduleFile + "\"\ngetid @0 \"first\"\ngetid @0 \"joined\""), timeout);
			check(!added.isError(), "createmodule: " + added.text());
			check(graph.graph.getNodeList().size() == 3, "module node added");
			CallResult removed = client.callTool("undo_last_change", new JSONObject(), timeout);
			check(!removed.isError() && graph.graph.getNodeList().size() == 2, "module undone: " + removed.text());

			CallResult broken = client.callTool("run_magichand",
					new JSONObject().put("script", "connect 1 2\ncreate TextNode"), timeout);
			check(broken.isError() && broken.text().contains("were not run"), "failure stops: " + broken.text());
			check(graph.graph.getNodeList().size() == 2, "nothing after the failure ran");

			CallResult badArgs = client.callTool("run_magichand", new JSONObject(), timeout);
			check(badArgs.isError() && badArgs.text().contains("script"), "missing script");

			CallResult undo = client.callTool("undo_last_change", new JSONObject(), timeout);
			check(!undo.isError(), "undo: " + undo.text());

			cancelled.add(token);
			CallResult stopped = client.callTool("run_magichand", new JSONObject().put("script", "create TextNode"),
					timeout);
			check(stopped.isError() && stopped.text().contains("Stopped"), "cancelled run refuses edits");

			System.out.println("NeuMcpToolsTest: all checks passed");
		} finally {
			server.stop();
		}

	}

	private static final String MODULE_JSON = """
			{"nodes": [
			 {"id": 1, "class": "com.loom.graph.nodes.ModuleOutputNode",
			  "properties": {"label": "joined", "type": "java.lang.String", "x": 400, "y": 0},
			  "attributes": [{"label": "value", "ioState": "input", "type": "java.lang.String", "required": false}]},
			 {"id": 2, "class": "com.loom.graph.nodes.ModuleInputNode",
			  "properties": {"label": "mode", "type": "[Ljava.lang.String;", "quick_value": "a", "x": 0, "y": 50},
			  "attributes": [{"label": "value", "ioState": "input", "type": "[Ljava.lang.String;", "options": "a\\nb",
			   "required": false}, {"label": "output", "ioState": "output", "type": "[Ljava.lang.String;",
			   "required": true}]},
			 {"id": 3, "class": "com.loom.graph.nodes.ModuleInputNode",
			  "properties": {"label": "first", "type": "java.lang.String", "quick_value": "hi", "x": 0, "y": -50,
			   "options": "Text\\nSelect"},
			  "attributes": [{"label": "value", "ioState": "input", "type": "java.lang.String", "required": false},
			   {"label": "output", "ioState": "output", "type": "java.lang.String", "required": true}]}
			]}""";

	private static GraphicsPanel createPanel() {
		GraphicsPanel panel = new GraphicsPanel(60) {
			private static final long serialVersionUID = 1L;

			@Override
			public void init() {
			}

			@Override
			public void drawGui(Graphics2D graphics) {
			}

			@Override
			public void draw(Graphics2D graphics) {
			}

			@Override
			public void update(float delta) {
			}

			@Override
			public void onMouseDrag(ButtonType button) {
			}
		};
		panel.setSize(900, 650);
		return panel;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
