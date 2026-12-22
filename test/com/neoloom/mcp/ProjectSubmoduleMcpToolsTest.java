package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.UiCameraNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.Submodules;
import com.neoloom.mcp.McpClient.CallResult;
import com.neoloom.project.NeuProject;

/**
 * The agent's submodule tools inside a Neu project: modules go to src/ in
 * topic folders, existing ones are listed for reuse, lib/ and the entry point
 * are read-only, and modules other graphs use are not deleted.
 */
public final class ProjectSubmoduleMcpToolsTest {

	private static final String ADD_ONE = """
			createinput Number x
			sum = create AdditionNode
			connect @0 "output" @sum "a"
			set @sum "b" 1
			createoutput Number result
			connect @sum "output" @4 "value"
			""";

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", Files.createTempDirectory("neu-project-agent-test-data-").toString());
		AppDirs.init("ProjectSubmoduleMcpToolsTest");

		// A project with an entry point, one module in src/ui/, a library module and a resource
		File root = Files.createTempDirectory("neu-project-agent-test-").toFile();
		NeuProject project = NeuProject.create(root, "Agent Test");
		Files.writeString(new File(project.libDir(), "text-tools.neu").toPath(), "{\"nodes\":[]}");
		project.reload();
		JSONObject projectJson = new JSONObject(Files.readString(project.configFile().toPath()));
		projectJson.put("libraries", new JSONArray().put("text-tools.neu"));
		Files.writeString(project.configFile().toPath(), projectJson.toString(4));
		project = NeuProject.open(root);
		new File(project.srcDir(), "ui").mkdirs();
		Files.writeString(new File(project.srcDir(), "ui/button.neu").toPath(), "{\"nodes\":[]}");
		Files.writeString(new File(project.resDir(), "logo.png").toPath(), "png");

		GraphicsPanel panel = createPanel();
		UiCameraNode.GRAPHICS_PANEL = panel;
		NeuGraph graph = new NeuGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());
		graph.file = project.mainFile();
		graph.update(panel, 0f);
		startLoop(panel);
		NeuGraph[] current = { graph };

		Set<String> cancelled = ConcurrentHashMap.newKeySet();
		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		NeuMcpTools.GraphHost host = new NeuMcpTools.GraphHost() {
			@Override
			public NeuGraph graph(String token) {
				return current[0];
			}

			@Override
			public MagicHand openMagicHand(NeuGraph g) {
				return new MagicHand(g, panel.getCamera(), true);
			}

			@Override
			public void closeMagicHand(MagicHand hand) {
				hand.destroy();
			}
		};
		new NeuMcpTools(host, cancelled::contains).registerAll(server);
		new SubmoduleMcpTools(host, cancelled::contains, () -> panel).registerAll(server);
		server.start(0);
		McpClient client = new McpClient(server.endpoint(), server.issueToken());
		Duration timeout = Duration.ofSeconds(60);
		try {
			check(Submodules.folder(graph).equals(project.srcDir()), "project graphs keep submodules in src/");

			// The agent sees the project, its modules, library and resources.
			Files.createDirectories(project.srcDir().toPath().resolve("ui/forms"));
			String entry = Files.readString(project.mainFile().toPath());
			String context = ProjectAgentContext.describe(graph);
			check(context.contains("ui/forms/") && context.contains("even when used once"), context);
			check(context.contains("src/main.neu, the project's entry point") && context.contains("ui/button")
					&& context.contains("lib/text-tools") && context.contains("res/logo.png")
					&& !context.contains("  main :"), "context:\n" + context);

			CallResult listed = call(client, "list_submodules", new JSONObject());
			check(listed.text().contains("ui/") && listed.text().contains("button")
					&& listed.text().contains("lib/text-tools") && listed.text().contains("Entry point (not a module)")
					&& !listed.text().contains("    main"), "list:\n" + listed.text());

			// New modules need a topic folder.
			CallResult loose = client.callTool("edit_submodule",
					new JSONObject().put("name", "add-one").put("script", ADD_ONE), timeout);
			check(loose.isError() && loose.text().contains("Existing folders: ui/"), "loose: " + loose.text());

			CallResult built = call(client, "edit_submodule",
					new JSONObject().put("name", "math/add-one").put("script", ADD_ONE));
			check(entry.equals(Files.readString(project.mainFile().toPath())), "module-only edit touched entry");
			File addOne = new File(project.srcDir(), "math/add-one.neu");
			check(addOne.isFile() && !new File(project.srcDir(), "source.txt").exists(),
					"saved to src/math/add-one.neu: " + built.text());
			check(call(client, "run_submodule", new JSONObject().put("name", "math/add-one")
					.put("inputs", new JSONObject().put("x", 41))).text().contains("result: 42"), "runs");

			// A near-duplicate is pointed at the existing module.
			CallResult similar = call(client, "edit_submodule",
					new JSONObject().put("name", "math/add-ones").put("script", ADD_ONE));
			check(similar.text().contains("similar module(s): src/math/add-one"), "similar: " + similar.text());
			call(client, "delete_submodule", new JSONObject().put("name", "math/add-ones"));

			// lib/ and the entry point are read-only; lib modules are still usable.
			CallResult editLib = client.callTool("edit_submodule",
					new JSONObject().put("name", "lib/text-tools").put("script", "create TextNode"), timeout);
			check(editLib.isError() && editLib.text().contains("read-only"), "lib edit: " + editLib.text());
			CallResult deleteLib = client.callTool("delete_submodule",
					new JSONObject().put("name", "lib/text-tools"), timeout);
			check(deleteLib.isError() && deleteLib.text().contains("read-only"), "lib delete: " + deleteLib.text());
			CallResult editMain = client.callTool("edit_submodule",
					new JSONObject().put("name", "main").put("script", "create TextNode"), timeout);
			check(editMain.isError() && editMain.text().contains("entry point"), "main edit: " + editMain.text());
			check(call(client, "get_submodule", new JSONObject().put("name", "lib/text-tools")).text()
					.contains("read-only"), "lib readable");

			call(client, "run_magichand", new JSONObject().put("script",
					"createmodule \"lib/text-tools\"\ncreatemodule \"submodule:math/add-one\"\ncreatemodule \"ui/button\""));
			int modules = 0;
			for (Node node : graph.graph.getNodeList()) {
				if (node instanceof ModuleNode) {
					modules++;
				}
			}
			check(modules == 3, "lib, submodule and src-relative modules added: " + modules);
			CallResult mainAsModule = client.callTool("run_magichand",
					new JSONObject().put("script", "createmodule \"src/main\""), timeout);
			check(mainAsModule.isError() && mainAsModule.text().contains("entry point"), "main as module");

			// A module another graph of the project uses is not deleted.
			Graph user = new Graph();
			ModuleNode use = new ModuleNode(user, new JSONObject(Files.readString(addOne.toPath())),
					Files.readString(addOne.toPath()));
			use.properties.put("origin", addOne.getAbsolutePath());
			Files.writeString(new File(project.srcDir(), "feature.neu").toPath(), user.toJSON().toString(2),
					StandardCharsets.UTF_8);
			CallResult deleteUsed = client.callTool("delete_submodule",
					new JSONObject().put("name", "math/add-one"), timeout);
			check(deleteUsed.isError() && deleteUsed.text().contains("src/feature.neu") && addOne.isFile(),
					"used module kept: " + deleteUsed.text());

			// The agent cannot edit a library graph open in a tab.
			NeuGraph libGraph = new NeuGraph();
			libGraph.setPanel(panel);
			libGraph.setCamera(panel.getCamera());
			libGraph.file = new File(project.libDir(), "text-tools.neu");
			libGraph.update(panel, 0f);
			current[0] = libGraph;
			CallResult libScript = client.callTool("run_magichand",
					new JSONObject().put("script", "create TextNode"), timeout);
			check(libScript.isError() && libScript.text().contains("read-only"), "lib graph: " + libScript.text());
			check(ProjectAgentContext.describe(libGraph).contains("read-only, so do not edit it"), "lib role");

			System.out.println("ProjectSubmoduleMcpToolsTest passed");
		} finally {
			server.stop();
			deleteTree(root.toPath());
		}

	}

	private static CallResult call(McpClient client, String tool, JSONObject arguments) throws Exception {
		CallResult result = client.callTool(tool, arguments, Duration.ofSeconds(60));
		check(!result.isError(), tool + " failed:\n" + result.text());
		return result;
	}

	static void deleteTree(Path root) throws Exception {
		try (var walk = Files.walk(root)) {
			for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	private static void startLoop(GraphicsPanel panel) {
		Thread thread = new Thread(() -> {
			BufferedImage frame = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
			while (!Thread.currentThread().isInterrupted()) {
				try {
					panel.tick(1 / 60f);
					Graphics2D g = frame.createGraphics();
					panel.paint(g);
					g.dispose();
					Thread.sleep(16);
				} catch (InterruptedException e) {
					return;
				} catch (RuntimeException e) {
					e.printStackTrace();
				}
			}
		}, "test-loop");
		thread.setDaemon(true);
		thread.start();
	}

	static GraphicsPanel createPanel() {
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
		panel.setSize(1100, 750);
		return panel;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
