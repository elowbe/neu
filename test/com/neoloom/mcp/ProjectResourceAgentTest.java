package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.GraphicsPanel;
import com.loom.ProjectResources;
import com.loom.graph.nodes.UiCameraNode;
import com.loom.graph.nodes.UiCanvasNode;
import com.neoloom.main.AgentGuidance;
import com.neoloom.main.MagicHand;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuGraph;
import com.neoloom.project.NeuProject;
import com.neoloom.runtime.Res;

/** Exercises the real session tools and the project web example without a model or external network. */
public final class ProjectResourceAgentTest {
	private static final Duration TIMEOUT = Duration.ofSeconds(15);

	@Test
	void regression() throws Exception {
		main(new String[] {});
	}

	public static void main(String[] args) throws Exception {
		System.setProperty("java.awt.headless", "true");
		Path temp = Files.createTempDirectory("neu-project-web-");
		System.setProperty("app.dir", temp.toString());
		AppDirs.init("ProjectResourceAgentTest");
		NeuProject project = NeuProject.create(temp.resolve("project").toFile(), "Web");
		GraphicsPanel panel = ProjectSubmoduleMcpToolsTest.createPanel();
		UiCameraNode.GRAPHICS_PANEL = panel;
		NeuGraph graph = new NeuGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());
		graph.update(panel, 0f);
		NeuMcpAgentService service = new NeuMcpAgentService(new NeuMcpAgentService.MagicHandHost() {
			public MagicHand openMagicHand(NeuGraph g) {
				return new MagicHand(g, panel.getCamera(), true);
			}

			public void closeMagicHand(MagicHand hand) {
				hand.destroy();
			}
		}, () -> "");
		try {
			String instructions = "Use 100% local assets.\n\nKeep names like café intact.";
			Path settings = NeuFiles.settings().toPath();
			Files.writeString(settings, new JSONObject().put(AgentGuidance.CUSTOM_INSTRUCTIONS, instructions).toString());
			graph.file = temp.resolve("standalone.neu").toFile();
			service.newSession(graph).run((request, listener) -> {
				McpClient client = new McpClient(request.endpoint(), request.token());
				check(request.systemPrompt().endsWith(instructions) && !request.prompt().contains(instructions),
						"Multiline custom instructions belong in the system prompt");
				check(!request.prompt().contains("=== Project ==="), "Standalone project context");
				check(request.systemPrompt().contains("Outside a project"), "Missing standalone instructions");
				check(client.listTools().stream().noneMatch(tool -> tool.name().equals("write_resource")
						|| tool.name().equals("patch_resource") || tool.name().equals("resource_map")),
						"Standalone session advertised project writes");
				try {
					reject(client, new JSONObject().put("path", "res/test.txt").put("content", "test"));
				} catch (McpClient.McpException e) {
					check(e.getMessage().contains("Unknown tool"), e.getMessage());
				}
				check(!Files.exists(temp.resolve("res")), "Standalone graph wrote files");
				return "done";
			}, "test:fake", null, null, null, "make a webapp", null);

			Files.writeString(settings, new JSONObject().put(AgentGuidance.CUSTOM_INSTRUCTIONS, "Use metric units.").toString());
			graph.file = project.mainFile();
			ProjectResources.setRoot(project.resDir().toPath());
			service.newSession(graph).run((request, listener) -> {
				check(request.systemPrompt().endsWith("Use metric units.") && !request.systemPrompt().contains(instructions),
						"Next request picks up changed instructions");
				check(request.prompt().contains("write_resource"), "Missing project instructions");
				McpClient client = new McpClient(request.endpoint(), request.token());
				check(client.listTools().stream().anyMatch(tool -> tool.name().equals("write_resource")),
						"Project writer unavailable");
				checkWrites(client, project.resDir().toPath());
				checkPatches(client, project.resDir().toPath());
				checkWebsite(client);
				graph.file = NeuProject.create(temp.resolve("other").toFile(), "Other").mainFile();
				check(client.listTools().stream().noneMatch(tool -> tool.name().equals("write_resource")
						|| tool.name().equals("patch_resource") || tool.name().equals("resource_map")),
						"Running agent followed a project switch");
				return "done";
			}, "test:fake", null, null, null, "make a webapp", null);
			Files.writeString(settings, "{}");
			NeuGraph canvasGraph = new NeuGraph();
			canvasGraph.file = project.mainFile();
			canvasGraph.setPanel(panel);
			canvasGraph.setCamera(panel.getCamera());
			canvasGraph.update(panel, 0f);
			service.newSession(canvasGraph).run((request, listener) -> {
				check(!request.systemPrompt().contains("Use metric units."), "Cleared instructions are gone");
				check(request.systemPrompt().contains("write_resource") && request.systemPrompt().contains("ui_playtest")
						&& request.systemPrompt().contains("resource_map") && request.systemPrompt().contains("Res.json")
						&& !request.systemPrompt().contains("Outside a project"), "Incorrect project system prompt");
				checkCanvas(new McpClient(request.endpoint(), request.token()), canvasGraph, project.resDir().toPath(), panel);
				return "done";
			}, "test:fake", null, null, null, "build a game", null);
			System.out.println("ProjectResourceAgentTest passed");
		} finally {
			service.shutdown();
			ProjectResources.setRoot(null);
			ProjectSubmoduleMcpToolsTest.deleteTree(temp);
		}

	}

	private static void checkCanvas(McpClient client, NeuGraph graph, Path res, GraphicsPanel panel) throws Exception {
		String details = call(client, "describe_node_type", new JSONObject().put("type", "UiCanvas"));
		check(details.contains(CanvasExamples.PROJECT_CANVAS.trim()), "Canvas project guidance");
		String examples = call(client, "magichand_reference", new JSONObject().put("query", "gpu canvas game"));
		String pipeline = "gpu.pipelinedReadback = true";
		check(examples.contains(pipeline) && examples.contains("write_resource") && examples.contains("connect @source \"output\" @canvas \"script\"")
				&& !examples.contains("set @canvas \"script\""), "Canvas examples should use res/");
		String driving = call(client, "magichand_reference", new JSONObject().put("query", "driving"));
		check(driving.contains(pipeline) && driving.contains("canvas_example=\"driving\"") && driving.contains("models/car.json")
				&& !driving.contains("def ribbon("), "Expected a file inventory without the driving source");
		for (String name : CanvasExamples.names()) {
			String file = "canvas/" + name + ".groovy";
			call(client, "write_resource", new JSONObject().put("path", "res/" + file).put("canvas_example", name));
			String starter = Files.readString(res.resolve(file));
			check(starter.contains("void render(Gpu gpu)") && starter.contains(pipeline), "Starter " + name);
		}
		checkResourceLayout(client, res);
		String path = "res/canvas/scene.groovy";
		String script = """
				import com.neoloom.runtime.Res
				@Field def road = Res.script('res/canvas/driving/geometry/road.groovy',
				    [track: Res.json('res/canvas/driving/tracks/club.json')])
				@Field int x = road.centre(0)[0]
				@Field int starts = 0
				@Field int jumps = 0
				void keyDown(KeyEvent e) {
				    if (e.keyCode == KeyEvent.VK_W) starts++
				    if (e.keyCode == KeyEvent.VK_ESCAPE) Display.setFocused(null)
				}
				void tick(Float delta) {
				    if (keysDown.contains(KeyEvent.VK_W) && keysDown.contains(KeyEvent.VK_LEFT)) x--
				    if (input.pressed('south', 2)) jumps++
				    globals['playtest'] = "x=$x starts=$starts held=" + keysDown.size() +
				        " jumps=$jumps device=$input.activeDevice slot=$input.activeSlot" +
				        " wheel=" + input.axis('steering', 1, 0) + " throttle=" + input.axis('rt', 2, 0) +
				        " w=" + input.down('key:W') + " pads=" + input.controllers.size()
				}
				void draw(Graphics2D g) {
				    g.color = Color.RED
				    g.fillRect(400+x,100,50,50)
				}
				""";
		call(client, "write_resource", new JSONObject().put("path", path).put("content", script));
		String wiring = CanvasExamples.PROJECT_CANVAS.substring(CanvasExamples.PROJECT_CANVAS.indexOf("win = create"));
		call(client, "run_magichand", new JSONObject().put("script", wiring));
		var canvas = graph.graph.getNodeList().stream().filter(UiCanvasNode.class::isInstance)
				.map(UiCanvasNode.class::cast).findFirst().orElseThrow();
		Thread loop = UiMcpToolsTest.startLoop(panel);
		JSONObject run = new JSONObject().put("keep_running", true).put("timeout_seconds", 4);
		try {
			String report = call(client, "run_graph", run);
			check(report.contains("ui_playtest"), "No playtest hint. " + report);
			check(script.equals(canvas.getAttribute("script").getValue()), "Resource did not reach script");
			JSONObject save = new JSONObject().put("path", "res/canvas/saved.groovy")
					.put("from_terminal", new JSONObject().put("node_id", canvas.getID()).put("terminal", "script"));
			call(client, "write_resource", save);
			check(Files.readString(res.resolve("canvas/saved.groovy")).equals(script), "Export changed script");
			reject(client, save);
			reject(client, save.put("path", "res/../outside"));
			JSONObject play = new JSONObject().put("target", String.valueOf(canvas.getID()));
			JSONArray steps = new JSONArray("""
					[{"keys":["w"],"ms":160},{"keys":["w","left"],"ms":320},{"keys":[],"ms":160}]
					""");
			JSONArray invalid = new JSONArray(steps.toString());
			invalid.getJSONObject(2).put("keys", new JSONArray().put("not-a-key"));
			check(client.callTool("ui_playtest", play.put("steps", invalid), TIMEOUT).isError(), "Invalid key");
			CanvasDisplay display = (CanvasDisplay) canvas.getUIOutput();
			Display.setFocused(null);
			var result = client.callTool("ui_playtest", play.put("steps", steps), TIMEOUT);
			check(Display.getFocused() == null, "Playtest took focus");
			check(!result.isError() && result.images().size() == 4 && result.text().contains("x=-")
					&& result.text().contains("w=true")
					&& result.text().contains("starts=1 held=2") && result.text().contains("starts=1 held=0")
					&& !result.images().get(1).equals(result.images().get(2)), result.text());
			call(client, "ui_playtest", play.put("steps", new JSONArray().put(steps.get(0))).put("screenshots", false));
			Thread.sleep(150);
			check(graph.graph.globalStorage.get("playtest").toString().contains("starts=2 held=0"), "Stuck key");
			JSONArray pads = new JSONArray("""
					[{"keys":[],"ms":200,"controllers":[{"slot":1,"type":"wheel","axes":{"steering":-0.75}},
					   {"slot":2,"buttons":["south"],"axes":{"rt":0.4}}]},
					 {"keys":["left"],"ms":160,"controllers":[{"slot":2,"buttons":["south"],"axes":{"rt":0.4}}]},
					 {"keys":[],"ms":160,"controllers":[]}]
					""");
			JSONArray bad = new JSONArray(pads.toString());
			bad.getJSONObject(2).getJSONArray("controllers").put(new JSONObject("{slot:1,axes:{throttle:-1}}"));
			check(client.callTool("ui_playtest", play.put("steps", bad), TIMEOUT).isError(), "Invalid pedal");
			String reportPads = call(client, "ui_playtest", play.put("steps", pads));
			check(reportPads.contains("jumps=1 device=gamepad slot=2 wheel=-0.75 throttle=0.4 w=false pads=2")
					&& reportPads.contains("jumps=1 device=keyboard slot=0 wheel=0.0 throttle=0.4 w=false pads=1")
					&& reportPads.contains("jumps=1 device=keyboard slot=0 wheel=0.0 throttle=0.0 w=false pads=0"),
					"Simultaneous devices, one-shot press, keyboard swap, disconnect: " + reportPads);
			display.takeFocus();
			check(display.isFocused(), "Expected focus before Escape");
			play.put("steps", new JSONArray("""
					[{"keys":["w","escape"],"ms":200,"controllers":[{"slot":2,"buttons":["south"]}]},
					 {"keys":["w","left"],"ms":200,"controllers":[{"slot":2,"buttons":["south"]}]}]
					"""));
			String blurred = call(client, "ui_playtest", play);
			check(!display.isFocused() && blurred.contains("starts=3 held=2 jumps=2")
					&& blurred.contains("w=true pads=1"), blurred);
			Thread.sleep(150);
			String released = graph.graph.globalStorage.get("playtest").toString();
			check(released.contains("starts=3 held=0") && released.contains("w=false pads=0"), released);
			call(client, "stop_graph", new JSONObject());
			var image = new java.awt.image.BufferedImage(1800, 24, java.awt.image.BufferedImage.TYPE_INT_ARGB);
			image.setRGB(10, 12, 0x80123456);
			var output = graph.graph.getNodeList().stream().filter(n -> n instanceof com.loom.graph.nodes.ReadFileNode)
					.findFirst().orElseThrow();
			output.getAttribute("output").setValue(image);
			save.put("from_terminal", new JSONObject().put("node_id", output.getID()).put("terminal", "output"));
			reject(client, save.put("path", "res/art/sample.txt"));
			call(client, "write_resource", save.put("path", "res/art/sample.png"));
			var exported = javax.imageio.ImageIO.read(res.resolve("art/sample.png").toFile());
			check(exported.getWidth() == 1800 && exported.getRGB(10, 12) == image.getRGB(10, 12), "PNG export");
			output.getAttribute("output").setValue(script);
			Files.delete(res.resolve(path.substring(4)));
			check(NeuMcpTools.collectErrors(graph.graph).stream().anyMatch(error -> error.contains("missing file")),
					"Missing project file was silent");
			call(client, "write_resource", new JSONObject().put("path", path).put("content", script));

			call(client, "patch_resource", new JSONObject().put("path", path).put("edits", new JSONArray()
					.put(new JSONObject().put("find", "x--").put("replace", "x-- )"))));
			var broken = client.callTool("run_graph", run, TIMEOUT);
			check(broken.isError() && broken.text().contains("exception_log: script_compilation"), broken.text());
			call(client, "patch_resource", new JSONObject().put("path", path).put("edits", new JSONArray()
					.put(new JSONObject().put("find", "x-- )").put("replace", "x--"))));
			check(call(client, "run_graph", run).contains("ui_playtest"), "Fixed canvas did not restart");
		} finally {
			call(client, "stop_graph", new JSONObject());
			loop.interrupt();
		}
	}

	private static void checkResourceLayout(McpClient client, Path res) throws Exception {
		JSONObject entry = new JSONObject().put("path", "res/canvas/driving.groovy");
		String map = call(client, "resource_map", entry);
		check(map.contains("-> res/canvas/driving/models/car.json") && map.contains("render(Gpu gpu)")
				&& !map.contains("MISSING") && !map.contains("Mat4.lookAt"), map);
		String parts = call(client, "resource_map", new JSONObject().put("path", "res/canvas/driving/"));
		check(parts.contains("ribbon(int n)") && parts.contains("shell") && !parts.contains("MISSING"), parts);
		Path model = res.resolve("canvas/driving/models/car.json");
		String original = Files.readString(model);
		Files.delete(model);
		check(call(client, "resource_map", entry).contains("MISSING res/canvas/driving/models/car.json"), "Missing link");
		Files.writeString(model, original);
		JSONObject starter = new JSONObject().put("canvas_example", "driving").put("overwrite", true);
		Path existing = Files.createDirectories(res.resolve("canvas/existing")).resolve("notes.txt");
		Files.writeString(existing, "keep");
		for (String path : List.of("res/canvas/existing.groovy", "res/canvas/driving.groovy", "res/.groovy", "res/no.txt")) {
			reject(client, starter.put("path", path));
		}
		reject(client, starter.put("path", "res/bad.groovy").put("canvas_example", "../secret"));
		check(!Files.exists(res.resolve("canvas/existing.groovy")) && Files.readString(existing).equals("keep")
				&& Files.readString(model).equals(original), "Starter overwrote existing files");
		for (String path : List.of("res/escape", "res/../res", "res/escape/res/copy.bin", "res/../res/copy.bin")) {
			check(client.callTool("resource_map", new JSONObject().put("path", path), TIMEOUT).isError(), path);
			try {
				Res.text(path);
				throw new AssertionError("Unexpected resource access " + path);
			} catch (java.io.IOException expected) {
				check(expected.getMessage().contains(path), expected.getMessage());
			}
		}
		check(Arrays.equals(Res.bytes("res/media/a.bin"), new byte[]{0, 1, -1}), "Resource bytes");
		JSONObject page = new JSONObject().put("path", "res/levels.txt");
		Files.writeString(res.resolve("levels.txt"), "line\n".repeat(125) + "end");
		String first = call(client, "read_file", page);
		check(first.contains("offset 121") && !first.contains("\tend"), first);
		check(call(client, "read_file", page.put("offset", 121)).contains("end"), "Read second page");
		check(call(client, "read_file", page.put("offset", 1).put("limit", 126)).contains("end"), "Requested range");
		String guidance = call(client, "write_resource", new JSONObject().put("path", "res/inline.groovy")
				.put("content", "def shader = gpu.shader('embedded')"));
		check(guidance.contains("Res.text"), guidance);
	}

	private static void checkWrites(McpClient client, Path res) throws Exception {
		byte[] bytes = { 0, 1, -1 };
		call(client, "write_resource", new JSONObject().put("path", "res/media/a.bin").put("base64", "AAH/"));
		call(client, "write_resource", new JSONObject().put("path", "res/copy.bin").put("source", "res/media/a.bin"));
		check(Arrays.equals(bytes, Files.readAllBytes(res.resolve("copy.bin"))), "Binary copy changed");
		JSONObject text = new JSONObject().put("path", "res/copy.bin").put("content", "café");
		reject(client, text);
		check(Arrays.equals(bytes, Files.readAllBytes(res.resolve("copy.bin"))), "Unexpected overwrite");
		call(client, "write_resource", text.put("overwrite", true));
		check(Files.readString(res.resolve("copy.bin")).equals("café"), "UTF-8 overwrite");
		call(client, "write_resource", new JSONObject().put("path", "res/copy.bin").put("content", "!").put("append", true));
		check(Files.readString(res.resolve("copy.bin")).equals("café!"), "Append");
		Files.createSymbolicLink(res.resolve("escape"), res.getParent());
		for (String path : List.of("src/main.neu", "res/../outside", "res/escape/outside", "res/", "/absolute")) {
			reject(client, text.put("path", path));
		}
		check(!Files.exists(res.getParent().resolve("outside")), "Write escaped res/");
	}

	private static void checkPatches(McpClient client, Path res) throws Exception {
		Path file = res.resolve("sample.txt");
		Files.writeString(file, "café\r\nold\r\nremove\r\nsame same");
		JSONObject patch = new JSONObject().put("path", "res/sample.txt").put("edits", new JSONArray()
				.put(new JSONObject().put("find", "old").put("replace", "new"))
				.put(new JSONObject().put("find", "new").put("before", "$1\\"))
				.put(new JSONObject().put("find", "new").put("after", "!"))
				.put(new JSONObject().put("find", "remove\r\n").put("replace", "")));
		call(client, "patch_resource", patch);
		String expected = "café\r\n$1\\new!\r\nsame same";
		check(Files.readString(file).equals(expected), "Ordered edits and literal text");
		for (String find : List.of("missing", "same", "")) {
			patch.put("edits", new JSONArray().put(new JSONObject().put("find", "new").put("replace", "changed"))
					.put(new JSONObject().put("find", find).put("replace", "bad")));
			check(client.callTool("patch_resource", patch, TIMEOUT).isError(), "Invalid match: " + find);
			check(Files.readString(file).equals(expected), "Failed batch changed file");
		}
		Files.createSymbolicLink(res.resolve("alias"), file);
		patch.put("edits", new JSONArray().put(new JSONObject().put("find", "new").put("replace", "bad")));
		for (String path : List.of("res/alias", "res/escape/res/sample.txt", "res/../res/sample.txt",
				"res/missing/file", "res/media/a.bin")) {
			check(client.callTool("patch_resource", patch.put("path", path), TIMEOUT).isError(), path);
		}
		check(!Files.exists(res.resolve("missing")) && Files.readString(file).equals(expected), "Unsafe patch");
	}

	private static void checkWebsite(McpClient client) throws Exception {
		String reference = call(client, "magichand_reference", new JSONObject().put("query", "webapp"));
		check(reference.contains(NeuMcpTools.PROJECT_WEB_EXAMPLE.trim()), "Missing webapp example");
		String example = NeuMcpTools.PROJECT_WEB_EXAMPLE;
		int port;
		try (ServerSocket socket = new ServerSocket(0)) {
			port = socket.getLocalPort();
		}
		String[] files = { "index.html", "style.css", "app.js" };
		String[] contents = { "<link rel=stylesheet href=/style.css><script src=/app.js></script>",
				"body {color: green}", "console.log('hello')" };
		String[] types = { "text/html", "text/css", "text/javascript" };
		for (int i = 0; i < files.length; i++) {
			call(client, "write_resource", new JSONObject().put("path", "res/web/" + files[i]).put("content", contents[i]));
		}
		call(client, "patch_resource", new JSONObject().put("path", "res/web/style.css").put("edits",
				new JSONArray().put(new JSONObject().put("find", "green").put("replace", "blue"))));
		contents[1] = "body {color: blue}";
		String script = example.substring(example.indexOf("server = create")).replace("8080", Integer.toString(port));
		call(client, "run_magichand", new JSONObject().put("script", script));
		try {
			call(client, "run_graph", new JSONObject().put("keep_running", true).put("timeout_seconds", 4));
			HttpClient http = HttpClient.newHttpClient();
			for (int i = 0; i < files.length; i++) {
				URI url = URI.create("http://127.0.0.1:" + port + "/" + (i == 0 ? "" : files[i]));
				var response = http.send(HttpRequest.newBuilder(url).timeout(TIMEOUT).build(),
						HttpResponse.BodyHandlers.ofString());
				check(response.statusCode() == 200 && response.body().equals(contents[i])
						&& response.headers().firstValue("Content-Type").orElse("").startsWith(types[i]),
						url + " " + response + " " + response.body());
			}
		} finally {
			call(client, "stop_graph", new JSONObject());
		}
	}

	private static String call(McpClient client, String tool, JSONObject args) throws Exception {
		var result = client.callTool(tool, args, TIMEOUT);
		check(!result.isError(), tool + ": " + result.text());
		return result.text();
	}

	private static void reject(McpClient client, JSONObject args) throws Exception {
		check(client.callTool("write_resource", args, TIMEOUT).isError(), "Unexpected success: " + args);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
