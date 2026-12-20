package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;

import com.loom.agent.AgentToolCall;
import com.loom.agent.AgentToolResult;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/** Lightweight regression tests. */
public final class UiAgentChatRoutingTest {
	@Test
	void regression() throws Exception {
		System.setProperty("app.dir", System.getProperty("java.io.tmpdir") + "/loom-agent-route-test");
		routesToolCallsToTheirResponseNode();
		fallsBackToUnlabeledResponseNode();
		answersWithBuiltInNodes();
		System.out.println("UiAgentChatNode routing tests passed");
	}

	private static void routesToolCallsToTheirResponseNode() throws Exception {
		Graph graph = new Graph();
		TestAgentChatNode agent = new TestAgentChatNode(graph);

		ToolNode echoA = new ToolNode(graph, "a");
		ToolNode echoB = new ToolNode(graph, "b");
		ImageToolNode image = new ImageToolNode(graph);
		NeverReadyNode stuck = new NeverReadyNode(graph);
		CounterNode orphan = new CounterNode(graph);
		AgentToolResponseNode responseA = response(graph, "tool_a");
		AgentToolResponseNode responseB = response(graph, "tool_b");
		AgentToolResponseNode responseImage = response(graph, "draw");
		AgentToolResponseNode responseStuck = response(graph, "stuck");
		CounterNode afterA = new CounterNode(graph);

		echoA.getAttribute("call").connect(agent.getAttribute("toolCall"));
		echoB.getAttribute("call").connect(agent.getAttribute("toolCall"));
		image.getAttribute("call").connect(agent.getAttribute("toolCall"));
		stuck.getAttribute("call").connect(agent.getAttribute("toolCall"));
		orphan.getAttribute("value").connect(agent.getAttribute("toolCall"));
		responseA.getAttribute("response").connect(echoA.getAttribute("result"));
		// Route A also hands the call over explicitly; route B finds it from its route.
		responseA.getAttribute("toolCall").connect(agent.getAttribute("toolCall"));
		responseB.getAttribute("response").connect(echoB.getAttribute("result"));
		responseImage.getAttribute("response").connect(image.getAttribute("result"));
		responseStuck.getAttribute("response").connect(stuck.getAttribute("result"));
		afterA.getAttribute("value").connect(responseA.getAttribute("sent"));

		Thread graphThread = Thread.ofPlatform().name("agent-route-test-graph").start(graph::execute);
		waitForGraph(graph);
		try {
			AgentToolResult a = agent.runTool(call("tool_a", new JSONObject().put("x", 1)));
			check("a:1".equals(a.modelText()) && !a.isError(), "tool_a answer: " + a.modelText());
			check(echoA.executions.get() == 1 && echoB.executions.get() == 0 && image.executions.get() == 0,
					"only tool_a's branch ran");
			check(orphan.executions.get() == 0, "a node outside every tool branch ran");
			waitFor(() -> afterA.executions.get() == 1, "nodes after the response node ran with their branch");

			AgentToolResult b = agent.runTool(call("tool_b", new JSONObject().put("x", 2)));
			check("b:2".equals(b.modelText()), "tool_b answer (route lookup): " + b.modelText());
			check(echoA.executions.get() == 1 && echoB.executions.get() == 1, "tool_b did not rerun tool_a");

			AgentToolResult drawn = agent.runTool(call("draw", new JSONObject()));
			check(drawn.parts().get(0).kind() == AgentToolResult.Kind.IMAGE, "BufferedImage responses become images");

			CompletableFuture<AgentToolResult> first = CompletableFuture
					.supplyAsync(() -> run(agent, call("tool_a", new JSONObject().put("x", "p"))));
			CompletableFuture<AgentToolResult> second = CompletableFuture
					.supplyAsync(() -> run(agent, call("tool_a", new JSONObject().put("x", "q"))));
			String one = first.get(10, TimeUnit.SECONDS).modelText();
			String two = second.get(10, TimeUnit.SECONDS).modelText();
			check((one.equals("a:p") && two.equals("a:q")), "parallel calls on one branch kept their own values: "
					+ one + ", " + two);
			check(echoA.maxConcurrent.get() == 1, "one branch never ran two calls at once");

			AgentToolResult unknown = agent.runTool(call("missing", new JSONObject()));
			check(unknown.isError() && unknown.modelText().contains("No AgentToolResponse node answers"),
					"unknown tools explain what is missing: " + unknown.modelText());

			long start = System.currentTimeMillis();
			AgentToolResult stalled = agent.runTool(call("stuck", new JSONObject()));
			check(stalled.isError() && stalled.modelText().contains("stopped before reaching"),
					"a branch that cannot finish is reported: " + stalled.modelText());
			check(System.currentTimeMillis() - start < 8000, "stalled branches are given up on quickly");
		} finally {
			graph.stop();
			graphThread.join(3000);
		}
	}

	private static void fallsBackToUnlabeledResponseNode() throws Exception {
		Graph graph = new Graph();
		TestAgentChatNode agent = new TestAgentChatNode(graph);
		ToolNode echo = new ToolNode(graph, "any");
		AgentToolResponseNode fallback = response(graph, "");
		echo.getAttribute("call").connect(agent.getAttribute("toolCall"));
		fallback.getAttribute("response").connect(echo.getAttribute("result"));

		Thread graphThread = Thread.ofPlatform().name("agent-fallback-test-graph").start(graph::execute);
		waitForGraph(graph);
		try {
			AgentToolResult result = agent.runTool(call("whatever", new JSONObject().put("x", 3)));
			check("any:3".equals(result.modelText()), "the unlabeled response node answers any tool");
		} finally {
			graph.stop();
			graphThread.join(3000);
		}
	}

	/** The wiring the Neu MCP agent is taught: arguments read with JsonObjectGet nodes. */
	private static void answersWithBuiltInNodes() throws Exception {
		Graph graph = new Graph();
		TestAgentChatNode agent = new TestAgentChatNode(graph);
		JsonObjectGetNode diceArgs = jsonGet(graph, "arguments", agent.getAttribute("toolCall"));
		JsonObjectGetNode sides = jsonGet(graph, "sides", diceArgs.getAttribute("value"));
		RandomIntegerNode roll = new RandomIntegerNode(graph);
		roll.getAttribute("min").setValue(1);
		roll.getAttribute("max").connect(sides.getAttribute("value"));
		AgentToolResponseNode diceResponse = response(graph, "roll_dice");
		diceResponse.getAttribute("toolCall").connect(agent.getAttribute("toolCall"));
		diceResponse.getAttribute("response").connect(roll.getAttribute("output"));

		JsonObjectGetNode shoutArgs = jsonGet(graph, "arguments", agent.getAttribute("toolCall"));
		JsonObjectGetNode text = jsonGet(graph, "text", shoutArgs.getAttribute("value"));
		StringToUpperCaseNode upper = new StringToUpperCaseNode(graph);
		upper.getAttribute("input").connect(text.getAttribute("value"));
		AgentToolResponseNode shoutResponse = response(graph, "shout");
		shoutResponse.getAttribute("toolCall").connect(agent.getAttribute("toolCall"));
		shoutResponse.getAttribute("response").connect(upper.getAttribute("output"));

		Thread graphThread = Thread.ofPlatform().name("agent-builtin-test-graph").start(graph::execute);
		waitForGraph(graph);
		try {
			AgentToolResult shout = agent.runTool(call("shout", new JSONObject().put("text", "hello")));
			check("HELLO".equals(shout.modelText()) && !shout.isError(), "shout answer: " + shout.modelText());
			for (int i = 0; i < 5; i++) {
				AgentToolResult rolled = agent.runTool(call("roll_dice", new JSONObject().put("sides", 6)));
				int value = (int) Double.parseDouble(rolled.modelText().trim());
				check(!rolled.isError() && value >= 1 && value <= 6, "roll_dice answer: " + rolled.modelText());
			}
			AgentToolResult again = agent.runTool(call("shout", new JSONObject().put("text", "bye")));
			check("BYE".equals(again.modelText()), "second shout answer: " + again.modelText());
		} finally {
			graph.stop();
			graphThread.join(3000);
		}
	}

	private static JsonObjectGetNode jsonGet(Graph graph, String key, Attribute source) {
		JsonObjectGetNode node = new JsonObjectGetNode(graph);
		node.getAttribute("key").setValue(key);
		node.getAttribute("jsonObject").connect(source);
		return node;
	}

	private static AgentToolResult run(TestAgentChatNode agent, AgentToolCall call) {
		try {
			return agent.runTool(call);
		} catch (InterruptedException e) {
			throw new RuntimeException(e);
		}
	}

	private static AgentToolCall call(String tool, JSONObject arguments) {
		return new AgentToolCall("call_" + System.nanoTime(), tool, arguments, "session", "ollama", "test");
	}

	private static AgentToolResponseNode response(Graph graph, String tool) {
		AgentToolResponseNode node = new AgentToolResponseNode(graph);
		node.setAttribute("tool", tool);
		return node;
	}

	private static void waitForGraph(Graph graph) throws InterruptedException {
		waitFor(() -> graph.isRunning, "graph did not start");
	}

	private static void waitFor(java.util.function.BooleanSupplier condition, String message)
			throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
			Thread.sleep(5);
		}
		check(condition.getAsBoolean(), message);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	/** Stays running like the real node, without creating a display. */
	private static final class TestAgentChatNode extends UiAgentChatNode {
		private TestAgentChatNode(Graph graph) {
			super(graph);
		}

		@Override
		public void execute() {
			while (getGraph().isRunning) {
				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				}
			}
		}
	}

	private static final class ToolNode extends Node {
		private final String prefix;
		private final AtomicInteger executions = new AtomicInteger();
		private final AtomicInteger concurrent = new AtomicInteger();
		private final AtomicInteger maxConcurrent = new AtomicInteger();

		private ToolNode(Graph graph, String prefix) {
			super(graph);
			this.prefix = prefix;
			addAttribute(new Attribute(this, JSONObject.class, "call", IOState.INPUT, true));
			addAttribute(new Attribute(this, Object.class, "result", IOState.OUTPUT, false));
		}

		@Override
		public void execute() {
			maxConcurrent.accumulateAndGet(concurrent.incrementAndGet(), Math::max);
			executions.incrementAndGet();
			try {
				Thread.sleep(60);
				JSONObject call = (JSONObject) getAttribute("call").getValue();
				Object x = call.getJSONObject("arguments").opt("x");
				getAttribute("result").setValue(new JSONObject().put("type", "text").put("text", prefix + ":" + x));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} finally {
				concurrent.decrementAndGet();
			}
		}
	}

	private static final class ImageToolNode extends Node {
		private final AtomicInteger executions = new AtomicInteger();

		private ImageToolNode(Graph graph) {
			super(graph);
			addAttribute(new Attribute(this, JSONObject.class, "call", IOState.INPUT, true));
			addAttribute(new Attribute(this, Object.class, "result", IOState.OUTPUT, false));
		}

		@Override
		public void execute() {
			executions.incrementAndGet();
			getAttribute("result").setValue(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB));
		}
	}

	private static final class NeverReadyNode extends Node {
		private NeverReadyNode(Graph graph) {
			super(graph);
			addAttribute(new Attribute(this, JSONObject.class, "call", IOState.INPUT, true));
			addAttribute(new Attribute(this, Object.class, "result", IOState.OUTPUT, false));
		}

		@Override
		public boolean isReady() {
			return false;
		}

		@Override
		public void execute() {
		}
	}

	private static final class CounterNode extends Node {
		private final AtomicInteger executions = new AtomicInteger();

		private CounterNode(Graph graph) {
			super(graph);
			addAttribute(new Attribute(this, Object.class, "value", IOState.INPUT, true));
		}

		@Override
		public void execute() {
			executions.incrementAndGet();
		}
	}
}
