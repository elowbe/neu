package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsServer;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

import java.util.Set;

public class HttpServerNode extends Node {
    {
        nodeDescription = "Starts an HTTP/HTTPS server on loopback by default for a port/basePath and routes request metadata to GET, POST, PUT, and DELETE outputs, triggering connected graph branches. Responses are sent by HttpReturnNode; supports keystore and certificate settings and stops with the graph.";
    }

	private volatile HttpServer server;
	private volatile ExecutorService requestExecutor;
	private int port = 8080;
	private String basePath = "/";
	private volatile boolean running = false;
	private final AtomicLong requestSequence = new AtomicLong();
	private final ConcurrentMap<Node, ReentrantLock> routeNodeLocks = new ConcurrentHashMap<>();

	public HttpServerNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, Integer.class, "port", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "basePath", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "keystorePath", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "keystorePassword", IOState.INPUT, false));
		// Retain legacy ports so existing graphs keep their connections. TLS uses the JVM trust policy.
		addAttribute(new Attribute(this, Boolean.class, "allowSelfSigned", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "autoCreateTrustedCert", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "certificateHosts", IOState.INPUT, false));

		// Output attributes for different HTTP methods
		addAttribute(new Attribute(this, Object.class, "GET", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "POST", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "PUT", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "DELETE", IOState.OUTPUT, false));

	}

	@Override
	public void execute() {
		try {
			// Get port from input attribute if provided
			if (getAttribute("port").getValue() instanceof Number) {
				port = ((Number) getAttribute("port").getValue()).intValue();
			}

			// Get base path from input attribute if provided
			if (getAttribute("basePath").getValue() instanceof String) {
				basePath = (String) getAttribute("basePath").getValue();
				if (!basePath.startsWith("/")) {
					basePath = "/" + basePath;
				}
			}

			if (!running) {
				try {
					startServer();
				} catch (IOException e) {
					getAttribute("error").setValue("Failed to start HTTP server: " + e.getMessage());
					return;
				}
			}

			while (running && getGraph().isRunning) {
				try {
					Thread.sleep(100);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
			}
		} finally {
			stopServer();
		}
	}

	public void handleExchange(HttpExchange exchange) throws IOException {
		Attribute methodAttr = resolveRequestAttribute(exchange);
		if (methodAttr == null) {
			handleUnmatchedExchange(exchange);
			return;
		}

		String id = getID() + "_" + requestSequence.incrementAndGet();
		org.json.JSONObject exchangeJson = GraphHttpServer.readRequest(exchange, id);
		if (exchangeJson == null) return;
		RoutePlan route = resolveRoute(methodAttr, exchangeJson.optString("path", ""));
		if (route == null) {
			handleUnmatchedRoute(exchange);
			return;
		}

		List<ReentrantLock> heldLocks;
		try {
			heldLocks = lockRoute(route);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			sendTextResponse(exchange, 503, "HTTP route execution was interrupted");
			return;
		}

		String exchangeKey = "exchange_" + id;
		try {
			getGraph().globalStorage.put(exchangeKey, exchange);
			exchangeJson.put("neu_time", System.currentTimeMillis());
			prepareRoute(route, methodAttr, exchangeJson);
			awaitRouteCompletion(route);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} finally {
			getGraph().globalStorage.remove(exchangeKey, exchange);
			unlockRoute(heldLocks);
		}
	}

	private void prepareRoute(RoutePlan route, Attribute output, org.json.JSONObject exchangeJson)
			throws InterruptedException {
		for (Node node : route.nodes) {
			node.locked = true;
		}
		try {
			while (getGraph().isRunning
					&& route.nodes.stream().anyMatch(node -> node.calculating && !node.complete)) {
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
			// Publishing under the route label is deliberately the last state change.
			// Direct consumers on sibling routes therefore retain their own value.
			output.setValueForRoute(route.key, exchangeJson);
		} finally {
			for (Node node : route.nodes) {
				node.locked = false;
			}
		}
	}

	private void awaitRouteCompletion(RoutePlan route) throws InterruptedException {
		while (getGraph().isRunning) {
			boolean complete = true;
			for (Node node : route.nodes) {
				if (!node.complete) {
					complete = false;
					break;
				}
			}
			if (complete) {
				return;
			}
			Thread.sleep(10);
		}
	}

	private List<ReentrantLock> lockRoute(RoutePlan route) throws InterruptedException {
		List<ReentrantLock> heldLocks = new ArrayList<>(route.nodes.size());
		try {
			for (Node node : route.nodes) {
				ReentrantLock lock = routeNodeLocks.computeIfAbsent(node, ignored -> new ReentrantLock(true));
				lock.lockInterruptibly();
				heldLocks.add(lock);
			}
			return heldLocks;
		} catch (InterruptedException e) {
			unlockRoute(heldLocks);
			throw e;
		}
	}

	private void unlockRoute(List<ReentrantLock> heldLocks) {
		for (int i = heldLocks.size() - 1; i >= 0; i--) {
			heldLocks.get(i).unlock();
		}
	}

	private RoutePlan resolveRoute(Attribute output, String requestPath) {
		LinkedHashSet<Node> descendantSet = new LinkedHashSet<>(getGraph().getAllDescendants(output));
		Comparator<Node> nodeOrder = Comparator.comparingInt(Node::getID)
				.thenComparingInt(node -> getGraph().getNodeList().indexOf(node));
		List<HttpReturnNode> returnNodes = new ArrayList<>();
		for (Node node : descendantSet) {
			if (node instanceof HttpReturnNode) {
				returnNodes.add((HttpReturnNode) node);
			}
		}
		returnNodes.sort(nodeOrder);

		Map<HttpReturnNode, RoutePlan> plans = new HashMap<>();
		for (HttpReturnNode returnNode : returnNodes) {
			LinkedHashSet<Node> routeNodeSet = new LinkedHashSet<>();
			for (Node node : descendantSet) {
				if (node == returnNode || canReach(node, returnNode, new LinkedHashSet<>())) {
					routeNodeSet.add(node);
				}
			}
			collectPostReturnDescendants(returnNode, routeNodeSet, new LinkedHashSet<>());
			ArrayList<Node> routeNodes = new ArrayList<>(routeNodeSet);
			routeNodes.sort(nodeOrder);
			RouteKey key = new RouteKey(getID(), output.label, returnNode.getID());
			plans.put(returnNode, new RoutePlan(key, routeNodes));
		}
		labelExclusiveRouteNodes(plans.values());

		List<HttpReturnNode> exactMatches = new ArrayList<>();
		List<HttpReturnNode> fallbackMatches = new ArrayList<>();
		for (HttpReturnNode returnNode : returnNodes) {
			String configuredPath = returnNode.getConfiguredPath();
			if (configuredPath == null || configuredPath.isEmpty()) {
				fallbackMatches.add(returnNode);
			} else if (configuredPath.equals(requestPath)) {
				exactMatches.add(returnNode);
			}
		}

		List<HttpReturnNode> candidates = exactMatches.isEmpty() ? fallbackMatches : exactMatches;
		if (candidates.isEmpty()) {
			return null;
		}
		candidates.sort(nodeOrder);
		HttpReturnNode returnNode = candidates.get(0);
		return plans.get(returnNode);
	}

	private void collectPostReturnDescendants(Node current, Set<Node> routeNodes, Set<Node> visited) {
		if (!visited.add(current)) {
			return;
		}
		for (Attribute attribute : current.getAttributes()) {
			if (!attribute.isOutput()) {
				continue;
			}
			for (Attribute connected : getGraph().getAllConnected(attribute)) {
				Node child = connected.parent;
				if (child instanceof HttpReturnNode) {
					continue;
				}
				routeNodes.add(child);
				collectPostReturnDescendants(child, routeNodes, visited);
			}
		}
	}

	private void labelExclusiveRouteNodes(Iterable<RoutePlan> plans) {
		Map<Node, RouteKey> routeByNode = new HashMap<>();
		Set<Node> sharedNodes = new LinkedHashSet<>();
		for (RoutePlan plan : plans) {
			for (Node node : plan.nodes) {
				RouteKey existing = routeByNode.putIfAbsent(node, plan.key);
				if (existing != null && !existing.equals(plan.key)) {
					sharedNodes.add(node);
				}
			}
		}
		for (Map.Entry<Node, RouteKey> entry : routeByNode.entrySet()) {
			if (!sharedNodes.contains(entry.getKey())) {
				entry.getKey().setExecutionRoute(entry.getValue());
			}
		}
	}

	private boolean canReach(Node current, Node target, Set<Node> visited) {
		if (!visited.add(current)) {
			return false;
		}
		if (current instanceof HttpReturnNode) {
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

	protected void handleUnmatchedRoute(HttpExchange exchange) throws IOException {
		sendTextResponse(exchange, 404,
				"No HTTP return route configured for " + exchange.getRequestMethod() + " "
						+ exchange.getRequestURI().getPath());
	}

	private void sendTextResponse(HttpExchange exchange, int status, String response) throws IOException {
		byte[] responseBytes = response.getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(status, responseBytes.length);
		try (OutputStream os = exchange.getResponseBody()) {
			os.write(responseBytes);
		}
	}

	/**
	 * Selects the output that should receive a request. Subclasses can override this
	 * to route by more than just the HTTP method.
	 */
	protected Attribute resolveRequestAttribute(HttpExchange exchange) {
		// HEAD uses the GET graph route; HttpReturnNode suppresses the body while
		// retaining the same headers and content length.
		if ("HEAD".equalsIgnoreCase(exchange.getRequestMethod())) {
			return getAttribute("GET");
		}
		return getAttribute(exchange.getRequestMethod());
	}

	/** Handles a request for which {@link #resolveRequestAttribute(HttpExchange)} returned null. */
	protected void handleUnmatchedExchange(HttpExchange exchange) throws IOException {
		String response = "Method not supported: " + exchange.getRequestMethod();
		byte[] responseBytes = response.getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(405, responseBytes.length);
		try (OutputStream os = exchange.getResponseBody()) {
			os.write(responseBytes);
		}
	}

	/** Methods advertised by the CORS preflight response. */
	protected String getCorsAllowedMethods() {
		return "GET, HEAD, POST, PUT, DELETE, OPTIONS";
	}

	/** The normalized context path currently used by the server. */
	protected String getBasePath() {
		return basePath;
	}

	private synchronized void startServer() throws IOException {
		if (running) return;
		server = GraphHttpServer.create(this, port, "httpserver");
		requestExecutor = Executors.newVirtualThreadPerTaskExecutor();
		server.setExecutor(requestExecutor);
		GraphHttpServer.addContext(server, basePath, this::handleExchange, this::getCorsAllowedMethods);
		boolean useHttps = server instanceof HttpsServer;
		server.start();
		running = true;
		System.out.println(
				(useHttps ? "HTTPS" : "HTTP") + " server started on port " + port + " with base path " + basePath);
	}

	private synchronized void stopServer() {
		HttpServer activeServer = server;
		server = null;
		if (activeServer != null) {
			activeServer.stop(0);
		}
		ExecutorService activeExecutor = requestExecutor;
		requestExecutor = null;
		if (activeExecutor != null) {
			activeExecutor.shutdownNow();
		}
		running = false;
	}

	private static final class RoutePlan {
		private final RouteKey key;
		private final List<Node> nodes;

		private RoutePlan(RouteKey key, List<Node> nodes) {
			this.key = key;
			this.nodes = List.copyOf(nodes);
		}
	}

	/** Stable internal label used by Attribute's route-specific value storage. */
	private static final class RouteKey {
		private final int serverId;
		private final String outputLabel;
		private final int returnNodeId;

		private RouteKey(int serverId, String outputLabel, int returnNodeId) {
			this.serverId = serverId;
			this.outputLabel = outputLabel;
			this.returnNodeId = returnNodeId;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) {
				return true;
			}
			if (!(other instanceof RouteKey)) {
				return false;
			}
			RouteKey route = (RouteKey) other;
			return serverId == route.serverId && returnNodeId == route.returnNodeId
					&& outputLabel.equals(route.outputLabel);
		}

		@Override
		public int hashCode() {
			int result = Integer.hashCode(serverId);
			result = 31 * result + outputLabel.hashCode();
			return 31 * result + Integer.hashCode(returnNodeId);
		}

		@Override
		public String toString() {
			return serverId + ":" + outputLabel + ":" + returnNodeId;
		}
	}

	@Override
	public void onRemoved() {
		stopServer();
	}

	@Override
	public void onGraphReset() {
		super.onGraphReset();
		stopServer();
	}

}
