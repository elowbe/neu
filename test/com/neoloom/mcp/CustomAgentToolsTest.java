package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.loom.agent.stats.AgentStats;
import com.neoloom.mcp.McpClient.CallResult;
import com.neoloom.mcp.McpClient.ToolInfo;

/**
 * A .neu module published as an agent tool: its inputs become arguments (labels
 * with spaces get safe keys), its outputs the result, and settings round-trip.
 */
public final class CustomAgentToolsTest {

	private static final String PASSTHROUGH = """
			{"nodes": [
			 {"id": 1, "class": "com.loom.graph.nodes.ModuleInputNode",
			  "properties": {"label": "first text", "type": "java.lang.String", "quick_value": "hi", "x": 0, "y": 0},
			  "attributes": [{"label": "value", "ioState": "input", "type": "java.lang.String", "required": false},
			   {"label": "output", "ioState": "output", "type": "java.lang.String", "required": true}]},
			 {"id": 2, "class": "com.loom.graph.nodes.ModuleOutputNode",
			  "properties": {"label": "echo", "type": "java.lang.String", "x": 400, "y": 0},
			  "attributes": [{"label": "value", "ioState": "input", "type": "java.lang.String", "required": false,
			   "connected": {"label": "output", "nodeID": 1}}]}
			]}""";

	@Test
	void regression() throws Exception {
		Path dir = Files.createTempDirectory("agent-tools");
		System.setProperty("app.dir", dir.toString());
		AppDirs.init("CustomAgentToolsTest");
		Path file = dir.resolve("My Echo.neu");
		Files.writeString(file, PASSTHROUGH);

		check(CustomAgentTool.suggestName(file.toString()).equals("my_echo"), "suggested name");
		check(CustomAgentTool.nameProblem("bad name") != null && CustomAgentTool.nameProblem("ok_name-1") == null,
				"name rules");
		CustomAgentTool tool = new CustomAgentTool(null, "echo_text", file.toString(), "Echoes text back.", false);
		List<CustomAgentTool> round = CustomAgentTool.fromJson(new JSONArray(CustomAgentTool.toJson(List.of(tool)).toString()));
		check(round.equals(List.of(tool)), "settings round trip keeps enabled=false: " + round);
		var legacy = CustomAgentTool.toJson(List.of(tool));
		legacy.getJSONObject(0).remove("id");
		check(CustomAgentTool.fromJson(legacy).equals(CustomAgentTool.fromJson(legacy)), "stable ID for older settings");
		String signature = CustomAgentTool.signature(file.toString());
		check(signature != null && signature.contains("first text Text") && signature.contains("echo Text"),
				"signature: " + signature);

		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		ToolOutputs outputs = new ToolOutputs(token -> null, token -> dir);
		outputs.registerAll(server);
		server.addTool(CustomAgentTools.toMcpTool(tool, "echo_text", token -> false, outputs));
		server.start(0);
		try {
			McpClient client = new McpClient(server.endpoint(), server.issueToken());
			ToolInfo info = client.listTools().stream().filter(t -> t.name().equals("echo_text")).findFirst()
					.orElseThrow();
			check(info.description().startsWith("Echoes text back."), "description: " + info.description());
			JSONObject props = info.inputSchema().getJSONObject("properties");
			check(props.has("first_text") && props.getJSONObject("first_text").getString("type").equals("string"),
					"schema: " + props);

			CallResult ran = client.callTool("echo_text", new JSONObject().put("first_text", "hello agent"),
					Duration.ofSeconds(60));
			check(!ran.isError() && ran.text().contains("hello agent") && ran.text().contains("[$r1.echo]"),
					"run: " + ran.text());

			// Chained: the first run's output fed into the next run by reference.
			CallResult chained = client.callTool("echo_text", new JSONObject().put("first_text", "$r1.echo"),
					Duration.ofSeconds(60));
			check(!chained.isError() && chained.text().contains("hello agent") && chained.text().contains("$r2.echo"),
					"chained: " + chained.text());
			CallResult badRef = client.callTool("echo_text", new JSONObject().put("first_text", "$r99.echo"),
					Duration.ofSeconds(60));
			check(badRef.isError() && badRef.text().contains("Available: $r1.echo, $r2.echo"), "bad ref: " + badRef.text());

			CallResult listed = client.callTool("list_tool_outputs", new JSONObject(), Duration.ofSeconds(10));
			check(listed.text().contains("$r2.echo  from echo_text 'echo': text (11 chars): hello agent"),
					"listed: " + listed.text());
			CallResult full = client.callTool("get_tool_output", new JSONObject().put("ref", "$r1.echo"),
					Duration.ofSeconds(10));
			check(!full.isError() && full.text().contains("hello agent"), "get: " + full.text());

			CallResult saved = client.callTool("save_tool_output",
					new JSONObject().put("ref", "$r1.echo").put("path", "out/echo.txt"), Duration.ofSeconds(10));
			check(!saved.isError() && Files.readString(dir.resolve("out/echo.txt")).equals("hello agent"),
					"saved: " + saved.text());
			CallResult again = client.callTool("save_tool_output",
					new JSONObject().put("ref", "$r1.echo").put("path", "out/echo.txt"), Duration.ofSeconds(10));
			check(again.isError() && again.text().contains("overwrite"), "no silent overwrite: " + again.text());
			CallResult defaults = client.callTool("echo_text", new JSONObject(), Duration.ofSeconds(60));
			check(!defaults.isError() && defaults.text().contains("hi"), "defaults: " + defaults.text());

			var stats = AgentStats.read(1);
			check(stats.servers().isEmpty(), "Neu itself is not a user-defined server");
			check(stats.tools().size() == 1, "built-in output tools excluded");
			var echo = stats.tools().getFirst();
			check(echo.source().name().equals("echo_text") && echo.source().filename().equals("My Echo.neu"),
					"stored tool name and graph filename");
			check(echo.count() == 4 && echo.errors() == 1, "count successful and failed .neu calls once");

			server.removeTool("echo_text");
			check(client.listTools().stream().noneMatch(t -> t.name().equals("echo_text")), "removed");
		} finally {
			server.stop();
		}
		// Media saving: an image by extension, a list of images as numbered files.
		java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(4, 3,
				java.awt.image.BufferedImage.TYPE_INT_ARGB);
		List<Path> one = ToolOutputs.save(image, dir.resolve("pic"), false, false);
		check(one.get(0).getFileName().toString().equals("pic.png")
				&& javax.imageio.ImageIO.read(one.get(0).toFile()).getWidth() == 4, "image saved: " + one);
		List<Path> jpg = ToolOutputs.save(image, dir.resolve("pic.jpg"), false, false);
		check(javax.imageio.ImageIO.read(jpg.get(0).toFile()) != null, "alpha image flattened to jpg");
		List<Path> many = ToolOutputs.save(List.of(image, image), dir.resolve("frames/f.png"), false, false);
		check(many.size() == 2 && many.get(1).getFileName().toString().equals("f_2.png")
				&& Files.isRegularFile(many.get(1)), "numbered: " + many);

		// No image limit: a few come through one by one, many as labeled contact sheets.
		ImageGallery few = new ImageGallery();
		for (int i = 0; i < 3; i++) {
			few.add(new java.awt.image.BufferedImage(2000, 1000, java.awt.image.BufferedImage.TYPE_INT_RGB));
		}
		check(few.encode().size() == 3 && few.note("").contains("scaled to fit 1024px"), "few: " + few.note(""));
		ImageGallery batchOf300 = new ImageGallery();
		for (int i = 0; i < 300; i++) {
			batchOf300.add(new java.awt.image.BufferedImage(512, 512, java.awt.image.BufferedImage.TYPE_INT_RGB));
		}
		List<McpServer.ToolResult.Image> sheets = batchOf300.encode();
		check(batchOf300.usesSheets() && sheets.size() == batchOf300.sheetCount() && sheets.size() <= 6
				&& batchOf300.note("x").contains("300 images attached as " + sheets.size() + " contact sheets"),
				"batch of 300: " + sheets.size() + " " + batchOf300.note("x"));
		ImageGallery huge = new ImageGallery();
		for (int i = 0; i < 5000; i++) {
			huge.add(new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_RGB));
		}
		check(huge.encode().size() == huge.sheetCount() && huge.cellSide() == ImageGallery.MIN_CELL,
				"huge still all delivered: " + huge.sheetCount());
		check(ToolOutputs.parseItems("0,4,9-11, 4", 20).equals(List.of(0, 4, 9, 10, 11)), "items parse");

		// The renderer hands every image of a big list to the gallery, in one line.
		NeuMcpTools.ValueRenderer renderer = new NeuMcpTools.ValueRenderer(1000, 0);
		ImageGallery listed = new ImageGallery();
		renderer.imageSink = listed::add;
		StringBuilder text = new StringBuilder();
		java.util.List<java.awt.image.BufferedImage> batch = new java.util.ArrayList<>();
		for (int i = 0; i < 120; i++) {
			batch.add(new java.awt.image.BufferedImage(64, 32, java.awt.image.BufferedImage.TYPE_INT_RGB));
		}
		renderer.render(batch, text, "", 0);
		check(listed.size() == 120 && text.toString().contains("List of 120 images (64x32): items [0]-[119] are images #0-#119"),
				"batch: " + text);

		check(NeuMcpAgentService.customToolsPrompt(List.of()).isEmpty(), "no prompt without tools");
		check(NeuMcpAgentService.customToolsPrompt(List.of(tool)).contains("- echo_text: Echoes text back."),
				"prompt lists tools");
		System.out.println("CustomAgentToolsTest: all checks passed");

	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
