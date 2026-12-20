package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.SpawnModuleNode;
import com.loom.graph.nodes.UiCameraNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.Submodules;
import com.neoloom.mcp.McpClient.CallResult;

/**
 * Builds submodules over MCP: a calculation that is tested on its own and then
 * used and updated in the graph, and a row that a button spawns once per click.
 */
public final class SubmoduleMcpToolsTest {

	private static final String ADD_ONE = """
			createinput Number x
			create AdditionNode
			getid @0 "output"
			getid @1 "a"
			connect @2 @3
			getid @1 "b"
			goto @5
			set 1
			createoutput Number result
			getid @1 "output"
			getid @8 "value"
			connect @9 @10
			""";

	private static final String ROW = """
			createinput Any parent
			create UiRow
			create UiLabel
			getid @0 "output"
			getid @1 "parent"
			connect @3 @4
			getid @1 "ui"
			getid @2 "parent"
			connect @6 @7
			getid @2 "default-value"
			goto @9
			set "a row"
			""";

	private static final String LIST_APP = """
			create UiWindow
			create UiColumn
			create UiButton
			createmodule "submodule:ui/row" spawn
			getid @0 "ui"
			getid @1 "parent"
			connect @4 @5
			getid @1 "parent_"
			getid @2 "parent"
			connect @7 @8
			getid @2 "text"
			goto @10
			set "Add"
			getid @1 "ui"
			getid @3 "parent"
			connect @13 @14
			getid @2 "onClick"
			getid @3 "enabled"
			connect @16 @17
			""";

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", Files.createTempDirectory("neu-submodule-test-data-").toString());
		AppDirs.init("SubmoduleMcpToolsTest");
		GraphicsPanel panel = createPanel();
		UiCameraNode.GRAPHICS_PANEL = panel;
		NeuGraph graph = new NeuGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());
		graph.update(panel, 0f);
		Thread loop = startLoop(panel);

		Set<String> cancelled = ConcurrentHashMap.newKeySet();
		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		NeuMcpTools.GraphHost host = new NeuMcpTools.GraphHost() {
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
		};
		new NeuMcpTools(host, cancelled::contains).registerAll(server);
		new SubmoduleMcpTools(host, cancelled::contains, () -> panel).registerAll(server);
		new UiMcpTools(token -> graph, cancelled::contains).registerAll(server);
		server.start(0);
		McpClient client = new McpClient(server.endpoint(), server.issueToken());
		Duration timeout = Duration.ofSeconds(60);
		try {
			List<String> names = client.listTools().stream().map(McpClient.ToolInfo::name).toList();
			check(names.containsAll(List.of("list_submodules", "get_submodule", "edit_submodule", "run_submodule",
					"delete_submodule")), "tool list " + names);

			CallResult none = client.callTool("list_submodules", new JSONObject(), timeout);
			check(!none.isError() && none.text().contains("no submodules yet"), "empty list: " + none.text());

			CallResult badName = client.callTool("edit_submodule",
					new JSONObject().put("name", "../escape").put("script", "create TextNode"), timeout);
			check(badName.isError() && badName.text().contains("Invalid submodule name"), "bad name: " + badName.text());

			// Like Neu's tabs, which get their panel from update() rather than carrying one.
			graph.setPanel(null);
			graph.setCamera(null);

			// A calculation, built and tested on its own.
			CallResult built = call(client, "edit_submodule",
					new JSONObject().put("name", "math/add-one").put("script", ADD_ONE));
			check(built.text().contains("createmodule \"submodule:math/add-one\"")
					&& built.text().contains("x: Number") && built.text().contains("result: Number"),
					"built: " + built.text());
			File file = Submodules.file(graph, "math/add-one");
			check(file.isFile() && file.toPath().startsWith(NeuFiles.submodules().toPath().resolve("unsaved")),
					"unsaved graph keeps submodules under unsaved/: " + file);
			check(graph.graph.getNodeList().isEmpty(), "editing a submodule leaves the open graph alone");

			CallResult ran = call(client, "run_submodule",
					new JSONObject().put("name", "math/add-one").put("inputs", new JSONObject().put("x", 41)));
			check(ran.text().contains("result: 42"), "run: " + ran.text());
			CallResult wrongInput = client.callTool("run_submodule",
					new JSONObject().put("name", "math/add-one").put("inputs", new JSONObject().put("y", 1)), timeout);
			check(wrongInput.isError() && wrongInput.text().contains("Its inputs are: x"), "unknown input");

			CallResult listed = call(client, "list_submodules", new JSONObject());
			check(listed.text().contains("math/add-one : (x Number) ; (result Number)  [0 instances"),
					"listed: " + listed.text());

			CallResult failedCreate = client.callTool("edit_submodule",
					new JSONObject().put("name", "math/add-one").put("script", "create DefinitelyNotANode"), timeout);
			check(failedCreate.isError() && failedCreate.text().contains("Nothing was changed"),
					"a failed create saves nothing: " + failedCreate.text());

			graph.setPanel(panel);
			graph.setCamera(panel.getCamera());

			// Used in the graph, then changed: the instance follows.
			call(client, "run_magichand", new JSONObject().put("script", "createmodule \"submodule:math/add-one\""));
			ModuleNode instance = (ModuleNode) only(graph, ModuleNode.class);
			check(!(instance instanceof SpawnModuleNode) && instance.getAttribute("result") != null,
					"plain module instance");
			CallResult missing = client.callTool("run_magichand",
					new JSONObject().put("script", "createmodule \"submodule:nope\""), timeout);
			check(missing.isError() && missing.text().contains("no submodule 'nope'"), "missing: " + missing.text());

			CallResult described = call(client, "get_submodule", new JSONObject().put("name", "math/add-one"));
			check(described.text().contains("Instances in the open graph: 1")
					&& described.text().contains("AdditionNode"), "describe: " + described.text());
			int additionId = idOf(described.text(), "Addition Node");
			call(client, "edit_submodule", new JSONObject().put("name", "math/add-one").put("script",
					"createoutput Number again\ngetid " + additionId + " \"output\"\ngetid @0 \"value\"\nconnect @1 @2"));
			check(instance.getAttribute("again") != null, "instance gained the new output");

			// A row prefab that a button adds once per click.
			call(client, "edit_submodule", new JSONObject().put("name", "ui/row").put("script", ROW));
			call(client, "run_magichand", new JSONObject().put("script", LIST_APP));
			check(only(graph, SpawnModuleNode.class) != null, "spawn node added");
			CallResult run = call(client, "run_graph",
					new JSONObject().put("keep_running", true).put("timeout_seconds", 20));
			check(run.text().contains("live UI component"), "run: " + run.text());
			CallResult before = call(client, "ui_snapshot", new JSONObject());
			check(count(before.text(), "a row") == 0, "no rows before a click: " + before.text());
			String button = ref(before.text(), "UiButton");
			call(client, "ui_click", new JSONObject().put("target", button));
			call(client, "ui_click", new JSONObject().put("target", button));
			CallResult after = call(client, "ui_snapshot", new JSONObject());
			System.out.println(after.text());
			check(count(after.text(), "a row") == 2, "two clicks add two rows: " + after.text());
			call(client, "stop_graph", new JSONObject());

			// Saving the graph brings its submodules to the folder for the file.
			File saved = Files.createTempDirectory("neu-saved-").resolve("todo app.neu").toFile();
			graph.file = saved;
			Submodules.fileChanged(graph, null);
			File moved = Submodules.file(graph, "math/add-one");
			check(moved.isFile() && moved.getParentFile().getParentFile().getName().startsWith("todo-app-"),
					"moved to the saved file's folder: " + moved);
			check(!file.exists(), "unsaved folder handed over");
			check(instance.properties.getString("origin").equals(moved.getAbsolutePath()),
					"origin follows: " + instance.properties.getString("origin"));
			check(Files.readString(moved.getParentFile().getParentFile().toPath().resolve("source.txt"))
					.contains(saved.getAbsolutePath()), "source.txt names the file");

			CallResult deleted = call(client, "delete_submodule", new JSONObject().put("name", "math/add-one"));
			check(!moved.exists() && deleted.text().contains("keep their embedded copy"), "delete: " + deleted.text());

			System.out.println("SubmoduleMcpToolsTest: all checks passed");
		} finally {
			loop.interrupt();
			server.stop();
		}

	}

	private static CallResult call(McpClient client, String tool, JSONObject arguments) throws Exception {
		CallResult result = client.callTool(tool, arguments, Duration.ofSeconds(60));
		check(!result.isError(), tool + " failed:\n" + result.text());
		return result;
	}

	private static Node only(NeuGraph graph, Class<?> type) {
		Node found = null;
		for (Node node : graph.graph.getNodeList()) {
			if (type.isInstance(node)) {
				check(found == null, "more than one " + type.getSimpleName());
				found = node;
			}
		}
		check(found != null, "no " + type.getSimpleName());
		return found;
	}

	/** The ID get_submodule's summary lists for the first node titled {@code title}. */
	private static int idOf(String summary, String title) {
		java.util.regex.Matcher m = java.util.regex.Pattern.compile(title + " \\(ID: (\\d+)\\)").matcher(summary);
		check(m.find(), "no " + title + " ID in " + summary);
		return Integer.parseInt(m.group(1));
	}

	private static int count(String text, String needle) {
		int count = 0;
		for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) {
			count++;
		}
		return count;
	}

	private static String ref(String snapshot, String type) {
		for (String line : snapshot.split("\n")) {
			String trimmed = line.strip();
			if (trimmed.startsWith("[") && trimmed.contains("] " + type)) {
				return trimmed.substring(1, trimmed.indexOf(']'));
			}
		}
		throw new AssertionError("no " + type + " in " + snapshot);
	}

	private static Thread startLoop(GraphicsPanel panel) {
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
		return thread;
	}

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
		panel.setSize(1100, 750);
		return panel;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
