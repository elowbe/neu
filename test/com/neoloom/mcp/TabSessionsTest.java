package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.neoloom.main.MagicHand;
import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpClient.CallResult;

/**
 * Two tabs, two sessions on one MCP server: each run edits only its own tab's
 * graph, both can run at once, and stopping one leaves the other alone.
 */
public final class TabSessionsTest {

	/** Edits the graph through MCP, then waits until released or stopped. */
	private static final class FakeAgent implements McpAgent {
		final String script;
		McpClient client;
		final CountDownLatch edited = new CountDownLatch(1);
		final CountDownLatch release = new CountDownLatch(1);
		final AtomicReference<String> seen = new AtomicReference<>();

		FakeAgent(String script) {
			this.script = script;
		}

		@Override
		public String run(Request request, Listener listener) throws Exception {
			client = new McpClient(request.endpoint(), request.token());
			Duration timeout = Duration.ofSeconds(30);
			CallResult edit = client.callTool("run_magichand", new JSONObject().put("script", script), timeout);
			check(!edit.isError(), "edit: " + edit.text());
			seen.set(client.callTool("get_graph", new JSONObject(), timeout).text());
			edited.countDown();
			while (!release.await(20, TimeUnit.MILLISECONDS)) {
				if (request.cancelled().getAsBoolean()) {
					throw new StoppedException();
				}
			}
			return "done";
		}
	}

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", Files.createTempDirectory("neu-tab-sessions-").toString());
		AppDirs.init("TabSessionsTest");
		GraphicsPanel panel = createPanel();
		NeuGraph first = graph(panel);
		NeuGraph second = graph(panel);

		NeuMcpAgentService service = new NeuMcpAgentService(new NeuMcpAgentService.MagicHandHost() {
			@Override
			public MagicHand openMagicHand(NeuGraph graph) {
				return new MagicHand(graph, panel.getCamera(), true);
			}

			@Override
			public void closeMagicHand(MagicHand hand) {
				hand.destroy();
			}
		}, () -> "http://localhost:11434");
		NeuMcpAgentService.Session tabA = service.newSession(first);
		NeuMcpAgentService.Session tabB = service.newSession(second);
		FakeAgent agentA = new FakeAgent("create TextNode");
		FakeAgent agentB = new FakeAgent("create TextNode\ncreate TextNode");
		AtomicReference<Throwable> failureA = new AtomicReference<>();
		AtomicReference<Throwable> failureB = new AtomicReference<>();
		AtomicReference<String> answerB = new AtomicReference<>();
		McpAgent.Listener quiet = new McpAgent.Listener() {
			@Override
			public void onText(String delta) {
			}

			@Override
			public void onToolCall(String tool, String argumentsPreview) {
			}

			@Override
			public void onToolResult(String tool, boolean isError, String resultPreview) {
			}
		};
		try {
			Thread runA = new Thread(() -> {
				try {
					tabA.run(agentA, "test:fake", null, null, null, "a", quiet);
				} catch (Throwable t) {
					failureA.set(t);
				}
			});
			Thread runB = new Thread(() -> {
				try {
					answerB.set(tabB.run(agentB, "test:fake", null, null, null, "b", quiet));
				} catch (Throwable t) {
					failureB.set(t);
				}
			});
			runA.start();
			runB.start();
			check(agentA.edited.await(30, TimeUnit.SECONDS) && agentB.edited.await(30, TimeUnit.SECONDS),
					"both runs reached their graphs");
			check(tabA.isRunning() && tabB.isRunning(), "both tabs run at once");
			check(first.graph.getNodeList().size() == 1, "tab A's graph has A's node");
			check(second.graph.getNodeList().size() == 2, "tab B's graph has B's nodes");
			check(agentA.seen.get().contains("1 node") && agentB.seen.get().contains("2 nodes"),
					"each run reads its own graph: " + agentA.seen.get() + " / " + agentB.seen.get());

			try {
				tabA.run(agentA, "test:fake", null, null, null, "again", quiet);
				check(false, "a second run in a busy tab is refused");
			} catch (IllegalStateException expected) {
				// Already running.
			}

			var node = second.graph.getNodeList().get(0);
			BufferedImage frame = new BufferedImage(24, 12, BufferedImage.TYPE_INT_RGB);
			node.getAttribute("output").setValue(frame);
			CallResult result = agentB.client.callTool("get_terminal_value", new JSONObject()
					.put("node_id", node.getID()).put("terminal", "output"), Duration.ofSeconds(10));
			check(result.text().contains("[$r1.output]"), "terminal provides a reference to its original");
			check(tabA.toolOutput("$r1.output") == null, "another tab cannot inspect this output");

			tabA.stop();
			runA.join(10_000);
			check(failureA.get() instanceof McpAgent.StoppedException, "tab A stopped: " + failureA.get());
			check(!tabA.isRunning() && tabB.isRunning(), "stopping A leaves B running");

			agentB.release.countDown();
			runB.join(10_000);
			check(failureB.get() == null && "done".equals(answerB.get()), "tab B finished: " + failureB.get());
			check(!tabB.isRunning(), "tab B idle");
			check(tabB.toolOutput("$r1.output") == frame, "the panel can inspect original media after the run");

			// Both runs pinned the default config; clearing tab A's chat frees only A.
			tabA.agentSession().reset();
			tabA.agentSession().begin("/tmp/other-config");
			tabA.agentSession().end();
			try {
				tabB.agentSession().begin("/tmp/other-config");
				check(false, "tab B keeps its own lock");
			} catch (AgentSession.ConfigLockedException expected) {
				// B is still on the default config.
			}
			System.out.println("TabSessionsTest: all checks passed");
		} finally {
			service.shutdown();
		}

	}

	private static NeuGraph graph(GraphicsPanel panel) {
		NeuGraph graph = new NeuGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());
		graph.update(panel, 0f);
		return graph;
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
		panel.setSize(900, 650);
		return panel;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
