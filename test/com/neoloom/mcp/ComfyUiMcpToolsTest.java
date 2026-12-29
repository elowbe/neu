package com.neoloom.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.loom.LoomSettings;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Graph;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.NeuGraph;
import com.neoloom.project.NeuProject;
import com.sun.net.httpserver.HttpServer;

class ComfyUiMcpToolsTest {
	private static final Duration TIMEOUT = Duration.ofSeconds(15);
	private static final Path FIXTURES = Path.of("test/resources/comfyui");
	private static final String PREFIX = "2.(SaveImage): filename_prefix";
	private static final String WORKFLOW = """
			{"1":{"class_type":"EmptyImage","inputs":{"width":512,"height":512,"batch_size":1,"color":0}},
			 "2":{"class_type":"SaveImage","inputs":{"images":["1",0],"filename_prefix":"original"}}}
			""";
	private final AtomicReference<JSONObject> submitted = new AtomicReference<>();
	private final String previous = LoomComfyUI.COMFY_URL;
	private HttpServer http;
	private NeuMcpAgentService service;
	private NeuGraph editor;

	@BeforeEach void setUp(@TempDir Path root) throws Exception {
		System.setProperty("app.dir", root.toString());
		AppDirs.init("ComfyUiMcpToolsTest");
		var off = new McpServerConfig("blender", false, new McpServerConfig.Blender("", ""));
		http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		http.createContext("/", exchange -> {
			try (exchange) {
				String response = switch (exchange.getRequestURI().getPath()) {
				case "/object_info" -> Files.readString(FIXTURES.resolve("qwen-object-info.json"));
				case "/prompt" -> {
					submitted.set(new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
					yield "{\"prompt_id\":\"ok\"}";
				}
				case "/history/ok" -> "{\"ok\":{\"outputs\":{}}}";
				default -> "{}";
				};
				byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(200, bytes.length);
				exchange.getResponseBody().write(bytes);
			}
		});
		http.start();
		LoomComfyUI.COMFY_URL = "http://127.0.0.1:" + http.getAddress().getPort();
		LoomSettings.edit(settings -> settings.put("comfy_url", LoomComfyUI.COMFY_URL)
				.put(McpServerConfig.SETTINGS_KEY, new JSONArray().put(off.toJson())));
		LoomComfyUI.clearObjectInfoCache();
		var panel = ProjectSubmoduleMcpToolsTest.createPanel();
		editor = new NeuGraph();
		editor.setCamera(panel.getCamera());
		editor.update(panel, 0f);
		service = new NeuMcpAgentService(new NeuMcpAgentService.MagicHandHost() {
			public MagicHand openMagicHand(NeuGraph graph) {
				return new MagicHand(graph, panel.getCamera(), true);
			}
			public void closeMagicHand(MagicHand hand) { hand.destroy(); }
		}, () -> "");
	}

	@AfterEach void tearDown() {
		service.shutdown();
		editor.destroy();
		http.stop(0);
		LoomComfyUI.COMFY_URL = previous;
		LoomComfyUI.clearObjectInfoCache();
	}

	private static JSONObject call(McpClient client, String name, JSONObject args) throws Exception {
		JSONObject reply = client.callRaw(name, args, TIMEOUT);
		assertFalse(reply.getBoolean("isError"), reply::toString);
		return reply.getJSONObject("structuredContent");
	}

	@Test void createTestAndAddAcrossTurnsThenWireAndExecute(@TempDir Path folder) throws Exception {
		var session = service.newSession(editor);
		String ref = session.run((request, listener) -> {
			assertTrue(request.systemPrompt().contains("comfyui_create_workflow"));
			assertTrue(request.systemPrompt().contains("comfyui_add_node"));
			try (var client = new McpClient(request.endpoint(), request.token())) {
				var created = call(client, "comfyui_create_workflow", new JSONObject().put("workflow", new JSONObject(WORKFLOW)));
				assertEquals(2, created.getInt("node_count"));
				assertNull(submitted.get());
				return created.getString("workflow_ref");
			}
		}, "test:fake", null, null, null, "Create a workflow", null);
		var source = new JSONObject().put("workflow_ref", ref);
		service.newSession(new NeuGraph()).run((request, listener) -> {
			try (var client = new McpClient(request.endpoint(), request.token())) {
				assertTrue(client.callTool("comfyui_add_node", source, TIMEOUT).isError());
			}
			return "ok";
		}, "test:fake", null, null, null, "Another tab", null);
		session.run((request, listener) -> {
			try (var client = new McpClient(request.endpoint(), request.token())) {
				Path exported = folder.resolve("workflow.json");
				var save = new JSONObject().put("ref", ref).put("path", exported.toString());
				assertFalse(client.callTool("save_tool_output", save, TIMEOUT).isError());
				assertTrue(new JSONObject(Files.readString(exported)).similar(new JSONObject(WORKFLOW)));
				assertEquals(ref, call(client, "comfyui_run", source).getString("workflow_ref"));
				assertTrue(submitted.getAndSet(null).getJSONObject("prompt").similar(new JSONObject(WORKFLOW)));
				assertTrue(editor.graph.getNodeList().isEmpty());
				var added = call(client, "comfyui_add_node", source.put("title", "My workflow").put("x", 700));
				assertNull(submitted.get());
				int id = added.getInt("node_id");
				assertTrue(added.getJSONArray("inputs").toList().contains(PREFIX));
				assertTrue(added.getJSONArray("outputs").toList().contains("image-0"));
				var node = assertInstanceOf(AutoComfyUIWorkflowNode.class, editor.graph.findNode(id));
				assertSame(editor.graph, node.getGraph());
				assertEquals(700, node.getX());
				assertEquals("My workflow", node.properties.getString("title"));
				assertTrue(node.properties.getJSONObject("workflow").similar(new JSONObject(WORKFLOW)));
				assertEquals("original", editor.displayOf(node).getInput(PREFIX).control.getText());
				String script = "prefix = create TextNode\nset @prefix \"input\" wired\nconnect @prefix \"output\" "
						+ id + " \"" + PREFIX + "\"";
				var edit = client.callTool("run_magichand", new JSONObject().put("script", script), TIMEOUT);
				assertFalse(edit.isError(), edit.text());
				assertNotNull(node.getAttribute(PREFIX).getConnected());
				var run = client.callTool("run_graph", new JSONObject().put("timeout_seconds", 5), TIMEOUT);
				assertFalse(run.isError(), run.text());
				assertEquals("wired", submitted.get().getJSONObject("prompt").getJSONObject("2")
						.getJSONObject("inputs").getString("filename_prefix"));
				var saved = Graph.fromJSON(new JSONObject(editor.getSaveString())).findNode(id);
				assertInstanceOf(AutoComfyUIWorkflowNode.class, saved);
				assertNotNull(saved.getAttribute(PREFIX).getConnected());
			}
			return "ok";
		}, "test:fake", null, null, null, "Test and wire", null);
	}

	@Test void refusesEditsToLibraryGraphs(@TempDir Path root) throws Exception {
		var project = NeuProject.create(root.resolve("project").toFile(), "Test");
		editor.file = project.libDir().toPath().resolve("locked.neu").toFile();
		service.newSession(editor).run((request, listener) -> {
			try (var client = new McpClient(request.endpoint(), request.token())) {
				var args = new JSONObject().put("workflow", new JSONObject(WORKFLOW));
				var result = client.callTool("comfyui_add_node", args, TIMEOUT);
				assertTrue(result.isError(), result.text());
				assertTrue(result.text().contains("read-only"), result.text());
				assertTrue(editor.graph.getNodeList().isEmpty());
			}
			return "ok";
		}, "test:fake", null, null, null, "Add a node", null);
	}

	@Test void exportedUiWorkflowIsEmbeddedWithPromotedInputsAndCanBeUndone() throws Exception {
		var workflow = new JSONObject(Files.readString(FIXTURES.resolve("qwen-image-edit.json")));
		service.newSession(editor).run((request, listener) -> {
			try (var client = new McpClient(request.endpoint(), request.token())) {
				for (var invalid : new JSONObject[] { new JSONObject(), new JSONObject().put("workflow", new JSONObject()),
						new JSONObject().put("workflow", new JSONObject("{theme:'dark'}")),
						new JSONObject().put("workflow", workflow).put("workflow_ref", "$r1.workflow") }) {
					assertTrue(client.callTool("comfyui_add_node", invalid, TIMEOUT).isError());
				}
				assertTrue(editor.graph.getNodeList().isEmpty());
				var added = call(client, "comfyui_add_node", new JSONObject().put("workflow", workflow));
				int id = added.getInt("node_id");
				var node = editor.graph.findNode(id);
				assertTrue(node.properties.getJSONObject("workflow").similar(workflow));
				String prompt = "459:474.(TextEncodeQwenImage21): prompt";
				assertTrue(editor.displayOf(node).getInput(prompt).control.getText().startsWith("Keep the character"));
				assertTrue(client.callTool("get_graph", new JSONObject(), TIMEOUT).text().contains(prompt));
				assertTrue(editor.isUnsaved());
				assertFalse(client.callTool("undo_last_change", new JSONObject(), TIMEOUT).isError());
				assertTrue(editor.graph.getNodeList().isEmpty());
				assertNull(editor.displayOf(node));
				editor.redo();
				assertNotNull(editor.displayOf(editor.graph.findNode(id)).getInput(prompt));
				assertNull(submitted.get());
			}
			return "ok";
		}, "test:fake", null, null, null, "Add the workflow", null);
	}
}
