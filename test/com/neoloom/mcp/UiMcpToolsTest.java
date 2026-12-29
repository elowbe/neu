package com.neoloom.mcp;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.media.FFmpegUtil;
import com.loom.agent.AgentMedia;
import com.loom.graph.nodes.UiCameraNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpClient.CallResult;

/**
 * Builds a small UI app over MCP, runs it with keep_running, and uses it with
 * the ui_* tools: type into an input, click a button, and check that the
 * branch the click triggered copied the text into a label.
 */
public final class UiMcpToolsTest {

	private static final String APP = """
			create UiWindow
			create UiTextInput
			create UiButton
			create UiLabel
			create UiGetValue
			create UiSetValue
			getid @0 "title"
			goto @6
			set "Echo"
			getid @2 "text"
			goto @9
			set "Copy"
			getid @3 "default-value"
			goto @12
			set "waiting"
			getid @0 "ui"
			getid @1 "parent"
			connect @15 @16
			getid @1 "parent_"
			getid @2 "parent"
			connect @18 @19
			getid @2 "parent_"
			getid @3 "parent"
			connect @21 @22
			getid @1 "ui"
			getid @4 "ui"
			connect @24 @25
			getid @2 "onClick"
			getid @4 "enabled"
			connect @27 @28
			getid @4 "value"
			getid @5 "new-value"
			connect @30 @31
			getid @4 "enabled_"
			getid @5 "enabled"
			connect @33 @34
			getid @3 "ui"
			getid @5 "ui"
			connect @36 @37
			""";

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", Files.createTempDirectory("neu-ui-test-data-").toString());
		AppDirs.init("UiMcpToolsTest");
		GraphicsPanel panel = createPanel();
		UiCameraNode.GRAPHICS_PANEL = panel;
		NeuGraph graph = new NeuGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());
		graph.update(panel, 0f);
		Thread loop = startLoop(panel);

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
		}, cancelled::contains).registerAll(server);
		new UiMcpTools(token -> graph, cancelled::contains).registerAll(server);
		server.start(0);
		String token = server.issueToken();
		McpClient client = new McpClient(server.endpoint(), token);
		Duration timeout = Duration.ofSeconds(60);
		try {
			List<String> names = client.listTools().stream().map(McpClient.ToolInfo::name).toList();
			check(names.containsAll(List.of("stop_graph", "ui_snapshot", "ui_screenshot", "ui_click", "ui_type", "ui_press_key",
					"ui_scroll", "ui_drag", "ui_playtest", "ui_record_video")), "tool list " + names);

			CallResult none = client.callTool("ui_snapshot", new JSONObject(), timeout);
			check(none.text().contains("keep_running"), "no UI yet: " + none.text());

			CallResult built = client.callTool("run_magichand", new JSONObject().put("script", APP), timeout);
			check(!built.isError(), "build: " + built.text());
			String ids = client.callTool("get_graph", new JSONObject(), timeout).text();

			CallResult run = client.callTool("run_graph",
					new JSONObject().put("keep_running", true).put("timeout_seconds", 20), timeout);
			check(run.text().contains("live UI component"), "run: " + run.text());

			CallResult snap = client.callTool("ui_snapshot", new JSONObject(), timeout);
			System.out.println(snap.text());
			check(!snap.isError() && snap.text().contains("UiTextInput") && snap.text().contains("\"Copy\"")
					&& snap.text().contains("waiting") && snap.text().contains("Screenshot of canvas area"),
					"snapshot: " + snap.text());
			String input = ref(snap.text(), "UiTextInput");
			String button = ref(snap.text(), "UiButton");
			String label = ref(snap.text(), "UiLabel");

			String window = ref(snap.text(), "UiWindow");
			CallResult shot = client.callTool("ui_screenshot", new JSONObject(), timeout);
			check(!shot.isError() && shot.text().contains("[" + window + "] UiWindow")
					&& shot.text().contains("Screenshot of canvas area " + boundsOf(snap.text(), window) + "."),
					"window screenshot is cropped to the window: " + shot.text());
			if (System.getProperty("ui.shots") != null) {
				dump(server.endpoint(), token, "ui_screenshot", new JSONObject(), System.getProperty("ui.shots")
						+ "/window.png");
				dump(server.endpoint(), token, "ui_snapshot", new JSONObject(), System.getProperty("ui.shots")
						+ "/snapshot.png");
			}
			CallResult byRef = client.callTool("ui_screenshot", new JSONObject().put("target", window), timeout);
			check(!byRef.isError() && byRef.text().equals(shot.text()), "by ref: " + byRef.text());

			for (JSONObject invalid : List.of(new JSONObject().put("duration_seconds", 11),
					new JSONObject().put("fps", 0), new JSONObject().put("target", "missing"))) {
				check(client.callTool("ui_record_video", invalid, timeout).isError(), "accepted " + invalid);
			}
			cancelled.add(token);
			CallResult cancelledClip = client.callTool("ui_record_video", new JSONObject(), timeout);
			cancelled.remove(token);
			check(cancelledClip.isError() && cancelledClip.text().contains("Stopped by the user"), cancelledClip.text());

			CallResult typed = client.callTool("ui_type",
					new JSONObject().put("target", input).put("text", "hello ui"), timeout);
			System.out.println(typed.text());
			check(!typed.isError() && typed.text().contains("hello ui"), "type: " + typed.text());

			CallResult clicked = client.callTool("ui_click",
					new JSONObject().put("target", button).put("screenshot", true), timeout);
			System.out.println(clicked.text());
			check(!clicked.isError() && clicked.text().contains("[" + label + "] UiLabel \"hello ui\""),
					"click copies text into the label: " + clicked.text());

			CallResult cleared = client.callTool("ui_type",
					new JSONObject().put("target", input).put("text", "again").put("clear", true), timeout);
			check(cleared.text().contains("value=again") || cleared.text().contains("\"again\""),
					"clear and retype: " + cleared.text());

			CallResult missing = client.callTool("ui_click", new JSONObject().put("target", "999"), timeout);
			check(missing.isError() && missing.text().contains("No UI component"), "unknown ref: " + missing.text());

			CallResult stopped = client.callTool("stop_graph", new JSONObject(), timeout);
			check(stopped.text().contains("closed its UI"), "stop: " + stopped.text());
			CallResult after = client.callTool("ui_snapshot", new JSONObject(), timeout);
			check(after.text().contains("no live UI"), "after stop: " + after.text());
			check(ids != null, "graph");
			System.out.println("UiMcpToolsTest passed");
		} finally {
			loop.interrupt();
			server.stop();
		}

	}

	@Tag("external")
	@Test
	void video() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", Files.createTempDirectory("neu-video-test-").toString());
		AppDirs.init("UiMcpToolsTest");
		GraphicsPanel panel = createPanel();
		NeuGraph graph = new NeuGraph();
		graph.graph.isRunning = true;
		AtomicInteger paints = new AtomicInteger();
		CanvasDisplay canvas = new CanvasDisplay(panel, panel.getCamera(), new Box(0, 0, 101, 73)) {
			@Override
			public void draw(Graphics2D g) {
				g.setColor(paints.getAndIncrement() == 0 ? Color.RED : Color.BLUE);
				g.fillRect(0, 0, 101, 73);
			}
		};
		graph.graph.createdDisplays.add(canvas);
		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		String cancelToken = server.issueToken();
		new UiMcpTools(token -> graph, token -> token.equals(cancelToken) && paints.get() >= 2).registerAll(server);
		server.start(0);
		try {
			McpClient client = new McpClient(server.endpoint(), server.issueToken());
			JSONObject args = new JSONObject().put("duration_seconds", 1).put("fps", 4).put("target", "d0");
			CallResult clip = client.callTool("ui_record_video", args, Duration.ofSeconds(20));
			check(!clip.isError() && clip.images().size() == 4 && !clip.images().getFirst().equals(clip.images().getLast()),
					clip.text());
			String file = clip.text().lines().filter(line -> line.endsWith(".mp4")).findFirst().orElseThrow();
			try {
				check(Math.abs(FFmpegUtil.getVideoDuration(file) - 1) < 0.01, "clip duration");
				BufferedImage first = FFmpegUtil.getFirstFrame(file);
				BufferedImage last = FFmpegUtil.getFrameAtTime(file, 0.75);
				check(first.getWidth() == 102 && first.getHeight() == 74, "crop padded to even dimensions");
				check(new Color(first.getRGB(50, 36)).getRed() > 230
						&& new Color(last.getRGB(50, 36)).getBlue() > 230, "expected red then blue");
			} finally {
				Files.deleteIfExists(Path.of(file));
			}
			paints.set(0);
			McpClient cancelling = new McpClient(server.endpoint(), cancelToken);
			CallResult stopped = cancelling.callTool("ui_record_video", args.put("annotate", true), Duration.ofSeconds(20));
			check(stopped.isError() && stopped.text().contains("Stopped by the user"), stopped.text());
			try (var files = Files.list(AgentMedia.directory())) {
				check(files.findAny().isEmpty(), "partial clip left after cancellation");
			}
		} finally {
			server.stop();
		}
	}

	/** Saves the image a tool returns, for looking at by hand (run with -Dui.shots=<dir>). */
	private static void dump(String endpoint, String token, String tool, JSONObject arguments, String path)
			throws Exception {
		JSONObject request = new JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
				.put("params", new JSONObject().put("name", tool).put("arguments", arguments));
		java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient().send(
				java.net.http.HttpRequest.newBuilder(java.net.URI.create(endpoint))
						.header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
						.header("Accept", "application/json, text/event-stream")
						.POST(java.net.http.HttpRequest.BodyPublishers.ofString(request.toString())).build(),
				java.net.http.HttpResponse.BodyHandlers.ofString());
		String body = response.body();
		int start = body.indexOf('{');
		org.json.JSONArray content = new JSONObject(body.substring(start, body.lastIndexOf('}') + 1))
				.getJSONObject("result").getJSONArray("content");
		for (int i = 0; i < content.length(); i++) {
			if ("image".equals(content.getJSONObject(i).optString("type"))) {
				Files.write(java.nio.file.Path.of(path),
						java.util.Base64.getDecoder().decode(content.getJSONObject(i).getString("data")));
			}
		}
	}

	/** The bounds a snapshot lists for {@code ref}, e.g. "[370,290 360x170]". */
	private static String boundsOf(String snapshot, String ref) {
		for (String line : snapshot.split("\n")) {
			if (line.strip().startsWith("[" + ref + "]")) {
				java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[-?\\d+,-?\\d+ \\d+x\\d+\\]")
						.matcher(line);
				if (m.find()) {
					return m.group();
				}
			}
		}
		throw new AssertionError("no bounds for " + ref + " in " + snapshot);
	}

	/** The ref of the first component of {@code type} in a snapshot. */
	private static String ref(String snapshot, String type) {
		for (String line : snapshot.split("\n")) {
			String trimmed = line.strip();
			if (trimmed.startsWith("[") && trimmed.contains("] " + type)) {
				return trimmed.substring(1, trimmed.indexOf(']'));
			}
		}
		throw new AssertionError("no " + type + " in " + snapshot);
	}

	/** Stands in for Neu's game loop: ticks (hover, layout) and paints (flushes queued displays). */
	static Thread startLoop(GraphicsPanel panel) {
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
