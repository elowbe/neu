package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.mcp.McpClient.CallResult;

/**
 * Blender tools against a fake of Blender Lab's MCP add-on (same socket
 * protocol). With --live they also run against the
 * Blender that is open on localhost:9876: the test builds a small asset in its
 * own collection, views and exports it, then deletes what it made.
 */
public final class BlenderMcpToolsTest {
	private static final Duration TIMEOUT = Duration.ofSeconds(120);
	private static final Pattern PARAMS = Pattern.compile("b64decode\\('([A-Za-z0-9+/=]+)'\\)");

	@Test
	void regression() throws Exception {
		main(new String[] {});
	}

	public static void main(String[] args) throws Exception {
		hiddenWhileBlenderIsClosed();
		fakeBlender();
		if (List.of(args).contains("--live"))
			liveBlender();
		System.out.println("Blender MCP tools tests passed");
	}

	private static void hiddenWhileBlenderIsClosed() throws Exception {
		int port;
		try (ServerSocket probe = new ServerSocket(0)) {
			port = probe.getLocalPort();
		}
		BlenderBridge bridge = new BlenderBridge("127.0.0.1", port);
		check(!bridge.isListening(), "nothing on a closed port");
		check(!bridge.status(2).ready(), "status says not ready");
		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		new BlenderMcpTools(bridge, token -> null, token -> null).registerAll(server);
		server.start(0);
		try {
			McpClient client = new McpClient(server.endpoint(), server.issueToken());
			check(client.listTools().isEmpty(), "blender tools hidden while Blender is closed");
		} finally {
			server.stop();
		}
		String prompt = NeuMcpAgentService.systemPrompt(false, false, "127.0.0.1:" + port);
		check(prompt.contains("Blender is not connected") && !prompt.contains("blender_export it"),
				"prompt explains Blender is missing");
		check(NeuMcpAgentService.systemPrompt(true, true, "x").contains("blender_export it as .glb"),
				"prompt tells the agent to make assets in Blender");
	}

	/** Answers like the add-on: runs nothing, but writes the export file the code asks for. */
	private static void fakeBlender() throws Exception {
		Path project = Files.createTempDirectory("blender-tools");
		Path res = Files.createDirectories(project.resolve("res"));
		List<String> received = new CopyOnWriteArrayList<>();
		try (ServerSocket fake = new ServerSocket(0)) {
			Thread thread = new Thread(() -> serve(fake, received), "fake-blender");
			thread.setDaemon(true);
			thread.start();
			BlenderBridge bridge = new BlenderBridge("127.0.0.1", fake.getLocalPort());
			check(bridge.status(5).version().equals("5.2-fake"), "status reads the version");

			McpServer server = new McpServer("neu", "Neu", "test", "instructions");
			new BlenderMcpTools(bridge, token -> res, token -> project).registerAll(server);
			server.start(0);
			try {
				McpClient client = new McpClient(server.endpoint(), server.issueToken());
				List<String> names = client.listTools().stream().map(McpClient.ToolInfo::name).toList();
				check(names.equals(List.of("blender_python", "blender_scene", "blender_view", "blender_export")),
						"tools listed while Blender runs: " + names);

				CallResult ok = client.callTool("blender_python", new JSONObject().put("code", "result = {'n': 2}"),
						TIMEOUT);
				check(!ok.isError() && ok.text().contains("\"n\": 2") && ok.text().contains("hello from fake"),
						"result and stdout: " + ok.text());
				check(received.get(received.size() - 1).equals("result = {'n': 2}"), "code sent unchanged");

				CallResult failed = client.callTool("blender_python", new JSONObject().put("code", "FAIL"), TIMEOUT);
				check(failed.isError() && failed.text().contains("Traceback"), "error traceback: " + failed.text());

				CallResult wrongPlace = client.callTool("blender_export",
						new JSONObject().put("path", "models/a.stl"), TIMEOUT);
				check(wrongPlace.isError() && wrongPlace.text().contains("res/"), "project exports go to res/");
				CallResult fbx = client.callTool("blender_export", new JSONObject().put("path", "res/a.fbx"), TIMEOUT);
				check(fbx.isError() && fbx.text().contains(".glb"), "unsupported format refused");

				String quoted = "it's \"odd\" '''";
				CallResult exported = client.callTool("blender_export", new JSONObject().put("path",
						"res/models/tri.stl").put("objects", new JSONArray().put(quoted)), TIMEOUT);
				check(!exported.isError() && exported.text().contains("1 parts, 1 triangles")
						&& exported.text().contains("Res.file('res/models/tri.stl')"), "export: " + exported.text());
				check(exported.text().contains("gpu.pipelinedReadback = true") && exported.text().contains("pbr.draw(model"),
						"Export guidance uses the real-time canvas defaults");
				check(Files.isRegularFile(res.resolve("models/tri.stl")), "file copied into res/models");
				JSONObject sent = lastParams(received);
				check(sent.getJSONArray("objects").getString(0).equals(quoted), "names reach Python intact");
				check(sent.getString("format").equals("stl") && !sent.getString("path").startsWith(res.toString()),
						"Blender writes to a staging folder first");

				CallResult again = client.callTool("blender_export",
						new JSONObject().put("path", "res/models/tri.stl"), TIMEOUT);
				check(again.isError() && again.text().contains("overwrite"), "no silent overwrite");
				check(!client.callTool("blender_export", new JSONObject().put("path", "res/models/tri.stl")
						.put("overwrite", true), TIMEOUT).isError(), "overwrite=true replaces");
			} finally {
				server.stop();
			}
		}
	}

	private static void serve(ServerSocket fake, List<String> received) {
		while (!fake.isClosed()) {
			try (Socket socket = fake.accept()) {
				InputStream in = socket.getInputStream();
				ByteArrayOutputStream bytes = new ByteArrayOutputStream();
				int b;
				while ((b = in.read()) > 0)
					bytes.write(b);
				if (bytes.size() == 0)
					continue; // an availability probe: connect, then close
				JSONObject request = new JSONObject(bytes.toString(StandardCharsets.UTF_8));
				check(request.getString("type").equals("execute") && !request.getBoolean("strict_json"),
						"execute request");
				String code = request.getString("code");
				received.add(code);
				JSONObject reply;
				if (code.equals("FAIL")) {
					reply = new JSONObject().put("status", "error").put("message",
							"Traceback (most recent call last):\nNameError: FAIL");
				} else if (code.contains("bpy.app.version_string")) {
					reply = ok(new JSONObject().put("version", "5.2-fake").put("file", ""));
				} else if (code.contains("stl_export")) {
					JSONObject params = params(code);
					Files.writeString(Path.of(params.getString("path")), """
							solid t
							facet normal 0 0 1
							outer loop
							vertex 0 0 0
							vertex 1 0 0
							vertex 0 1 0
							endloop
							endfacet
							endsolid t
							""");
					reply = ok(new JSONObject().put("exported", new JSONArray().put("Tri")));
				} else {
					reply = ok(new JSONObject().put("n", 2)).put("stdout", "hello from fake\n");
				}
				socket.getOutputStream().write((reply + "\0").getBytes(StandardCharsets.UTF_8));
			} catch (Exception e) {
				if (!fake.isClosed())
					e.printStackTrace();
			}
		}
	}

	private static JSONObject ok(JSONObject result) {
		return new JSONObject().put("status", "ok").put("result", result);
	}

	private static JSONObject params(String code) {
		Matcher m = PARAMS.matcher(code);
		check(m.find(), "params embedded as base64");
		return new JSONObject(new String(Base64.getDecoder().decode(m.group(1)), StandardCharsets.UTF_8));
	}

	private static JSONObject lastParams(List<String> received) {
		for (int i = received.size() - 1; i >= 0; i--)
			if (received.get(i).contains("b64decode"))
				return params(received.get(i));
		throw new AssertionError("no params sent");
	}

	// ---------------------------------------------------------------- live

	private static void liveBlender() throws Exception {
		BlenderBridge bridge = new BlenderBridge();
		BlenderBridge.Status status = bridge.status(10);
		check(status.ready(), "Blender is reachable for --live: " + status.detail());
		System.out.println("Live Blender " + status.version() + " at " + bridge.address());
		Path project = Files.createTempDirectory("blender-live");
		Path res = Files.createDirectories(project.resolve("res"));
		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		new BlenderMcpTools(bridge, token -> res, token -> project).registerAll(server);
		server.start(0);
		McpClient client = new McpClient(server.endpoint(), server.issueToken());
		try {
			CallResult built = client.callTool("blender_python", new JSONObject().put("code", """
					import bpy
					col = bpy.data.collections.new('NeuTestAsset')
					bpy.context.scene.collection.children.link(col)
					mat = bpy.data.materials.new('NeuTestRed')
					mat.use_nodes = True
					bsdf = mat.node_tree.nodes['Principled BSDF']
					bsdf.inputs['Base Color'].default_value = (0.8, 0.05, 0.05, 1)
					bsdf.inputs['Roughness'].default_value = 0.3
					mesh = bpy.data.meshes.new('NeuTestBody')
					import bmesh
					bm = bmesh.new()
					bmesh.ops.create_cone(bm, cap_ends=True, segments=24, radius1=0.5, radius2=0.2, depth=1.5)
					bmesh.ops.translate(bm, verts=bm.verts, vec=(0, 0, 0.75))
					bm.to_mesh(mesh)
					bm.free()
					mesh.materials.append(mat)
					obj = bpy.data.objects.new('NeuTestBody', mesh)
					col.objects.link(obj)
					result = {'triangles': sum(len(p.vertices) - 2 for p in mesh.polygons)}
					"""), TIMEOUT);
			check(!built.isError(), "built: " + built.text());

			CallResult scene = client.callTool("blender_scene", new JSONObject().put("collection", "NeuTestAsset"),
					TIMEOUT);
			check(!scene.isError() && scene.text().contains("NeuTestBody") && scene.text().contains("NeuTestRed"),
					"scene: " + scene.text());

			CallResult view = client.callTool("blender_view", new JSONObject().put("collection", "NeuTestAsset")
					.put("size", 256), TIMEOUT);
			check(!view.isError() && view.images().size() == 1, "view: " + view.text());
			Path picture = Path.of(System.getProperty("blender.test.out", project.toString()), "blender-view.png");
			Files.write(picture, Base64.getDecoder().decode(view.images().get(0)));
			System.out.println("View saved to " + picture);

			CallResult exported = client.callTool("blender_export", new JSONObject()
					.put("path", "res/models/cone.glb").put("collection", "NeuTestAsset"), TIMEOUT);
			check(!exported.isError() && exported.text().contains("NeuTestRed"), "export: " + exported.text());
			System.out.println(exported.text());
			// Blender is Z-up; the export is Y-up, so the 1.5 m tall cone stands along y from 0.
			check(exported.text().contains("bounds min -0.500 0.000"), "converted to y-up on the ground");

			CallResult obj = client.callTool("blender_export", new JSONObject()
					.put("path", "res/models/cone.obj").put("objects", new JSONArray().put("NeuTestBody")), TIMEOUT);
			check(!obj.isError() && Files.isRegularFile(res.resolve("models/cone.mtl")), "obj + mtl: " + obj.text());

			CallResult sceneAfter = client.callTool("blender_python", new JSONObject().put("code",
					"import bpy\nresult = {'camera': bpy.context.scene.camera.name if bpy.context.scene.camera else None,"
							+ " 'temp': [o.name for o in bpy.data.objects if o.name.startswith('NeuView')]}"),
					TIMEOUT);
			check(sceneAfter.text().contains("\"temp\": []"), "view leaves no temporary objects: " + sceneAfter.text());
		} finally {
			client.callTool("blender_python", new JSONObject().put("code", """
					import bpy
					col = bpy.data.collections.get('NeuTestAsset')
					if col:
					    for o in list(col.objects):
					        bpy.data.objects.remove(o)
					    bpy.data.collections.remove(col)
					for m in [m for m in bpy.data.meshes if m.name.startswith('NeuTestBody') and m.users == 0]:
					    bpy.data.meshes.remove(m)
					for m in [m for m in bpy.data.materials if m.name.startswith('NeuTestRed') and m.users == 0]:
					    bpy.data.materials.remove(m)
					result = {'cleaned': True}
					"""), TIMEOUT);
			server.stop();
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition)
			throw new AssertionError(message);
	}
}
