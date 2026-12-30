package com.loom.graph.nodes;

import java.awt.Font;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.CliChatUtil;
import com.loom.agent.AgentChatDisplay;
import com.loom.agent.AgentProviderType;
import com.loom.agent.AgentTool;
import com.loom.agent.AgentToolCall;
import com.loom.agent.AgentToolResult;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiAgentChatNode extends BaseUINode {
	{
		nodeDescription = "A complete AI agent chat UI with built-in Ollama, Claude (Claude Code login, one Claude account "
				+ "per session, chosen per chat and locked once the chat starts), OpenAI (Codex login) and OpenRouter (OPENROUTER_API_KEY) support. The "
				+ "display manages sessions (tabs, history), attachments and media, model selection and the "
				+ "conversation with the AI by itself. Give it tools as JSON ([{\"name\":...,\"description\":..., "
				+ "\"parameters\":{JSON Schema}}]); when the AI calls one, toolCall outputs {callId, tool, arguments, "
				+ "sessionId, provider, model} and only the nodes leading to the AgentToolResponse node whose tool "
				+ "matches run, like HttpServer routes. The response (text, image, video, audio, link, file or JSON) "
				+ "goes back to the AI and is shown in the chat. thinkingEffort is the starting effort of new chats "
				+ "(also changeable per chat in the toolbar; auto or blank lets the model decide). maxThinkingTokens caps "
				+ "reasoning for Ollama (the reply is cut off and the model is asked to answer), Claude and OpenRouter; "
				+ "contextLength (num_ctx) and temperature apply to Ollama. Width/height 0 fill the container or window.";
	}

	/** How long a tool branch may sit idle (nothing running or finishing) before it is given up on. */
	private static final long STALL_MS = 2000;

	private final ConcurrentMap<Node, Semaphore> routeNodeLocks = new ConcurrentHashMap<>();

	public UiAgentChatNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "tools", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "systemPrompt", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "provider", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "claudeProfile", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "thinkingEffort", IOState.INPUT, false)
				.setOptions("auto", "off", "minimal", "low", "medium", "high", "xhigh", "max"));
		addAttribute(new Attribute(this, Number.class, "maxThinkingTokens", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "contextLength", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "temperature", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "historyFile", IOState.INPUT, false));

		addAttribute(new Attribute(this, JSONObject.class, "toolCall", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "lastReply", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "sessionId", IOState.OUTPUT, false));

		setAttributeValue("provider", "ollama");
		setAttributeValue("width", 0);
		setAttributeValue("height", 0);
	}

	/** Older graphs persist the provider choices that were available when saved. */
	@Override
	public void addAttribute(Attribute attr) {
		if ("provider".equals(attr.label) && attr.isInput()) {
			attr.setOptions(java.util.Arrays.stream(AgentProviderType.values()).map(type -> type.id).toList());
		}
		super.addAttribute(attr);
	}

	@Override
	public void execute() {
		if (getGraph().canCreateUI == false || getCamera() == null) {
			super.execute();
			return;
		}
		Font font = getAttributeValueAs("font", Font.class);
		String label = getAttributeValueAs("label", String.class);

		List<AgentTool> tools;
		try {
			tools = AgentTool.parseAll(getAttribute("tools").getValue());
		} catch (IllegalArgumentException e) {
			tools = List.of();
			getAttribute("error").setValue(e.getMessage());
		}
		Set<String> answered = new HashSet<>();
		boolean fallback = collectAnsweredTools(answered);

		AgentChatDisplay display = new AgentChatDisplay(getCamera().graphicsPanel, label, font);
		display.setTools(tools, name -> fallback || answered.contains(name));
		display.setToolExecutor(this::runTool);
		display.setSystemPrompt(getAttributeValueAs("systemPrompt", String.class));
		String profile = getAttributeValueAs("claudeProfile", String.class);
		if (profile == null || profile.isBlank()) {
			Object hostDir = getGraph().runContext.get(CliChatUtil.CLAUDE_CONFIG_DIR_CONTEXT);
			profile = hostDir == null ? null : hostDir.toString();
		}
		display.setDefaults(getAttributeValueAs("provider", String.class), getAttributeValueAs("model", String.class),
				profile);
		JSONObject ollamaOptions = new JSONObject();
		if (intInput("contextLength") > 0) {
			ollamaOptions.put("num_ctx", intInput("contextLength"));
		}
		Double temperature = numberInput("temperature");
		if (temperature != null) {
			ollamaOptions.put("temperature", temperature);
		}
		display.setThinkingDefaults(getAttributeValueAs("thinkingEffort", String.class), intInput("maxThinkingTokens"),
				ollamaOptions);
		display.setRequestedSize(intInput("width"), intInput("height"));
		String historyFile = getAttributeValueAs("historyFile", String.class);
		if (historyFile != null && !historyFile.isBlank()) {
			String path = historyFile.trim();
			if (path.startsWith("~/")) {
				path = System.getProperty("user.home") + path.substring(1);
			}
			display.setHistoryFile(new File(path));
		}
		display.setListener(new AgentChatDisplay.Listener() {
			@Override
			public void onChatlogChanged(String sessionId, JSONArray chatlog) {
				setAttributeValue("chatlog", chatlog);
			}

			@Override
			public void onSessionChanged(String sessionId, JSONArray chatlog) {
				setAttributeValue("sessionId", sessionId);
				setAttributeValue("chatlog", chatlog);
			}

			@Override
			public void onReply(String sessionId, String reply) {
				setAttributeValue("lastReply", reply);
			}
		});
		display.prefetchModels();
		display.visible = true;
		display.hidden = false;
		setAttributeValue("sessionId", display.getChat().getActiveSessionId());
		setAttributeValue("chatlog", display.getChat().getChatlog());

		setUIOutput(display);
		getGraph().createdDisplays.add(display.getChat());
		super.execute();
		try {
			while (getGraph().isRunning && !display.isDestroyed()) {
				Thread.sleep(10);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} finally {
			display.cancelAll();
		}
	}

	private int intInput(String name) {
		Double value = numberInput(name);
		return value == null ? 0 : value.intValue();
	}

	/** The input as a number, or null when it is unset or not numeric. */
	private Double numberInput(String name) {
		Object value = getAttribute(name).getValue();
		if (value instanceof Number number) {
			return number.doubleValue();
		}
		try {
			return value == null || value.toString().isBlank() ? null : Double.parseDouble(value.toString().trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	// ------------------------------------------------------------------
	// Tool calls
	// ------------------------------------------------------------------

	/** A tool call waiting for its AgentToolResponse node. */
	public static final class PendingToolCall {
		private final AgentToolCall call;
		private final CompletableFuture<AgentToolResult> result = new CompletableFuture<>();

		private PendingToolCall(AgentToolCall call) {
			this.call = call;
		}

		public AgentToolCall call() {
			return call;
		}

		/** Delivers the response; false if the call already has one or was abandoned. */
		public boolean complete(AgentToolResult response) {
			return result.complete(response);
		}
	}

	private static String callKey(String callId) {
		return "agent_tool_" + callId;
	}

	private static String routeKey(Object route) {
		return "agent_tool_route_" + route;
	}

	/** The pending call with {@code callId}, or null. */
	public static PendingToolCall pendingCall(Graph graph, String callId) {
		Object pending = graph.globalStorage.get(callKey(callId));
		return pending instanceof PendingToolCall call ? call : null;
	}

	/** The call currently running on the route a response node executes under, or null. */
	public static PendingToolCall pendingCallForRoute(Graph graph, Object route) {
		if (!(route instanceof ToolRouteKey)) {
			return null;
		}
		Object pending = graph.globalStorage.get(routeKey(route));
		return pending instanceof PendingToolCall call ? call : null;
	}

	/**
	 * Runs the branch that answers {@code call}: resets and labels only the nodes between
	 * the toolCall output and the matching AgentToolResponse node (and the nodes after
	 * it), publishes the call to them, and waits for the response.
	 */
	AgentToolResult runTool(AgentToolCall call) throws InterruptedException {
		Attribute output = getAttribute("toolCall");
		RoutePlan route = resolveRoute(output, call.tool());
		if (route == null) {
			return AgentToolResult.error("No AgentToolResponse node answers the tool \"" + call.tool()
					+ "\". Add one downstream of the chat's toolCall output with tool set to \"" + call.tool() + "\".");
		}
		List<Semaphore> held = lockRoute(route);
		PendingToolCall pending = new PendingToolCall(call);
		Graph graph = getGraph();
		boolean released = false;
		try {
			graph.globalStorage.put(callKey(call.callId()), pending);
			graph.globalStorage.put(routeKey(route.key), pending);
			prepareRoute(route, output, call.toJson());
			AgentToolResult result = awaitResponse(route, pending);
			// The model gets its answer now; the branch's remaining nodes finish in the
			// background and only then free the route for the next call.
			releaseWhenSettled(route, pending, held);
			released = true;
			return result;
		} finally {
			if (!released) {
				releaseWhenSettled(route, pending, held);
			}
		}
	}

	private AgentToolResult awaitResponse(RoutePlan route, PendingToolCall pending) throws InterruptedException {
		long lastActivity = System.currentTimeMillis();
		int lastComplete = -1;
		while (getGraph().isRunning) {
			try {
				return pending.result.get(10, TimeUnit.MILLISECONDS);
			} catch (java.util.concurrent.TimeoutException waiting) {
				// Keep watching the branch.
			} catch (java.util.concurrent.ExecutionException e) {
				return AgentToolResult.error(String.valueOf(e.getCause()));
			}
			int complete = 0;
			boolean running = false;
			for (Node node : route.nodes) {
				if (node.complete) {
					complete++;
				} else if (isWorking(node)) {
					running = true;
				}
			}
			long now = System.currentTimeMillis();
			if (running || complete != lastComplete) {
				lastActivity = now;
				lastComplete = complete;
			}
			if (now - lastActivity > STALL_MS) {
				return AgentToolResult.error("The graph branch for \"" + pending.call.tool()
						+ "\" stopped before reaching its AgentToolResponse node (check that the node's inputs are "
						+ "connected and the branch is enabled).");
			}
		}
		return AgentToolResult.error("The graph stopped before \"" + pending.call.tool() + "\" answered.");
	}

	private void releaseWhenSettled(RoutePlan route, PendingToolCall pending, List<Semaphore> held) {
		Graph graph = getGraph();
		Thread.ofVirtual().name("AgentToolRoute-" + route.key).start(() -> {
			try {
				long lastChange = System.currentTimeMillis();
				int lastComplete = -1;
				while (graph.isRunning) {
					int complete = 0;
					boolean running = false;
					for (Node node : route.nodes) {
						if (node.complete) {
							complete++;
						} else if (isWorking(node)) {
							running = true;
						}
					}
					if (complete == route.nodes.size()) {
						break;
					}
					long now = System.currentTimeMillis();
					if (running || complete != lastComplete) {
						lastComplete = complete;
						lastChange = now;
					} else if (now - lastChange > STALL_MS) {
						break;
					}
					Thread.sleep(10);
				}
			} catch (InterruptedException ignored) {
				// Release now.
			} finally {
				pending.result.complete(AgentToolResult.error("The tool call was abandoned."));
				graph.globalStorage.remove(callKey(pending.call.callId()), pending);
				graph.globalStorage.remove(routeKey(route.key), pending);
				for (int i = held.size() - 1; i >= 0; i--) {
					held.get(i).release();
				}
			}
		});
	}

	private void prepareRoute(RoutePlan route, Attribute output, JSONObject payload) throws InterruptedException {
		for (Node node : route.nodes) {
			node.locked = true;
		}
		try {
			while (getGraph().isRunning && route.nodes.stream().anyMatch(UiAgentChatNode::isWorking)) {
				Thread.sleep(5);
			}
			for (Node node : route.nodes) {
				node.setExecutionRoute(route.key);
			}
			Node.resetNodesScoped(route.nodes);
			for (Node node : route.nodes) {
				node.onGraphReset();
				node.complete = false;
				node.calculating = false;
			}
			// Published last, so sibling routes keep their own values.
			output.setValueForRoute(route.key, payload);
		} finally {
			for (Node node : route.nodes) {
				node.locked = false;
			}
		}
	}

	/**
	 * True while a node is still computing. UI nodes keep "calculating" for as long as
	 * their display lives, so they never hold a tool branch open.
	 */
	private static boolean isWorking(Node node) {
		return node.calculating && !node.complete && !(node instanceof BaseUINode);
	}

	private List<Semaphore> lockRoute(RoutePlan route) throws InterruptedException {
		List<Semaphore> held = new ArrayList<>(route.nodes.size());
		try {
			for (Node node : route.nodes) {
				Semaphore lock = routeNodeLocks.computeIfAbsent(node, ignored -> new Semaphore(1, true));
				lock.acquire();
				held.add(lock);
			}
			return held;
		} catch (InterruptedException e) {
			for (int i = held.size() - 1; i >= 0; i--) {
				held.get(i).release();
			}
			throw e;
		}
	}

	// ------------------------------------------------------------------
	// Route planning (mirrors HttpServerNode)
	// ------------------------------------------------------------------

	/** Fills {@code answered} with tool names that have a response node; true if a fallback exists. */
	private boolean collectAnsweredTools(Set<String> answered) {
		boolean fallback = false;
		for (Node node : getGraph().getAllDescendants(getAttribute("toolCall"))) {
			if (node instanceof AgentToolResponseNode response) {
				String tool = response.getConfiguredTool();
				if (tool == null || tool.isEmpty()) {
					fallback = true;
				} else {
					answered.add(tool);
				}
			}
		}
		return fallback;
	}

	private RoutePlan resolveRoute(Attribute output, String tool) {
		LinkedHashSet<Node> descendants = new LinkedHashSet<>(getGraph().getAllDescendants(output));
		Comparator<Node> nodeOrder = Comparator.comparingInt(Node::getID)
				.thenComparingInt(node -> getGraph().getNodeList().indexOf(node));
		List<AgentToolResponseNode> responses = new ArrayList<>();
		for (Node node : descendants) {
			if (node instanceof AgentToolResponseNode response) {
				responses.add(response);
			}
		}
		responses.sort(nodeOrder);

		Map<AgentToolResponseNode, RoutePlan> plans = new HashMap<>();
		for (AgentToolResponseNode response : responses) {
			LinkedHashSet<Node> routeNodes = new LinkedHashSet<>();
			for (Node node : descendants) {
				if (node == response || canReach(node, response, new HashSet<>())) {
					routeNodes.add(node);
				}
			}
			collectAfterResponse(response, routeNodes, new HashSet<>());
			ArrayList<Node> sorted = new ArrayList<>(routeNodes);
			sorted.sort(nodeOrder);
			plans.put(response, new RoutePlan(new ToolRouteKey(getID(), response.getID()), sorted));
		}
		labelExclusiveRouteNodes(plans.values());

		List<AgentToolResponseNode> exact = new ArrayList<>();
		List<AgentToolResponseNode> fallbacks = new ArrayList<>();
		for (AgentToolResponseNode response : responses) {
			String configured = response.getConfiguredTool();
			if (configured == null || configured.isEmpty()) {
				fallbacks.add(response);
			} else if (configured.equals(tool)) {
				exact.add(response);
			}
		}
		List<AgentToolResponseNode> candidates = exact.isEmpty() ? fallbacks : exact;
		return candidates.isEmpty() ? null : plans.get(candidates.get(0));
	}

	private void collectAfterResponse(Node current, Set<Node> routeNodes, Set<Node> visited) {
		if (!visited.add(current)) {
			return;
		}
		for (Attribute attribute : current.getAttributes()) {
			if (!attribute.isOutput()) {
				continue;
			}
			for (Attribute connected : getGraph().getAllConnected(attribute)) {
				Node child = connected.parent;
				if (child instanceof AgentToolResponseNode || child == this) {
					continue;
				}
				routeNodes.add(child);
				collectAfterResponse(child, routeNodes, visited);
			}
		}
	}

	private void labelExclusiveRouteNodes(Iterable<RoutePlan> plans) {
		Map<Node, ToolRouteKey> routeByNode = new HashMap<>();
		Set<Node> shared = new HashSet<>();
		for (RoutePlan plan : plans) {
			for (Node node : plan.nodes) {
				ToolRouteKey existing = routeByNode.putIfAbsent(node, plan.key);
				if (existing != null && !existing.equals(plan.key)) {
					shared.add(node);
				}
			}
		}
		for (Map.Entry<Node, ToolRouteKey> entry : routeByNode.entrySet()) {
			if (!shared.contains(entry.getKey())) {
				entry.getKey().setExecutionRoute(entry.getValue());
			}
		}
	}

	private boolean canReach(Node current, Node target, Set<Node> visited) {
		if (!visited.add(current) || current instanceof AgentToolResponseNode) {
			return false;
		}
		for (Attribute attribute : current.getAttributes()) {
			if (!attribute.isOutput()) {
				continue;
			}
			for (Attribute connected : getGraph().getAllConnected(attribute)) {
				Node child = connected.parent;
				if (child == target || canReach(child, target, visited)) {
					return true;
				}
			}
		}
		return false;
	}

	private record RoutePlan(ToolRouteKey key, List<Node> nodes) {
		RoutePlan {
			nodes = List.copyOf(nodes);
		}
	}

	/** Route label for Attribute's per-route values: one per agent node and response node. */
	private record ToolRouteKey(int agentId, int responseId) {
		@Override
		public String toString() {
			return agentId + ":toolCall:" + responseId;
		}
	}
}
