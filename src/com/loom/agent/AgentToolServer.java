package com.loom.agent;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A minimal Model Context Protocol endpoint (Streamable HTTP, JSON responses) that
 * exposes a graph's agent tools to the Claude Code and Codex CLIs.
 * <p>
 * Each agent run registers its tools and event sink under a fresh bearer token, so
 * concurrent chats each reach their own session. The server listens on loopback
 * only, rejects foreign {@code Origin} headers and unknown tokens, and answers both
 * handshake-era clients ({@code initialize}) and stateless clients that send their
 * protocol version in {@code _meta}.
 */
public final class AgentToolServer {

	/** Name the CLIs know the server by; tools appear to Claude as {@code mcp__graph__<tool>}. */
	public static final String SERVER_NAME = "graph";

	private static final List<String> LEGACY_VERSIONS = List.of("2025-11-25", "2025-06-18", "2025-03-26");
	private static final String META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion";
	private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;

	private static AgentToolServer shared;

	private record Registration(List<AgentTool> tools, AgentEvents events) {
	}

	private final Map<String, Registration> registrations = new ConcurrentHashMap<>();
	private final SecureRandom random = new SecureRandom();
	private final HttpServer http;

	private AgentToolServer() throws IOException {
		http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		http.createContext("/mcp", this::handle);
		http.start();
	}

	/** The process-wide server, started on first use. */
	public static synchronized AgentToolServer shared() throws IOException {
		if (shared == null) {
			// The dispatcher thread inherits daemon status from the thread that starts the
			// server; a daemon keeps the server from holding the JVM open at exit.
			AgentToolServer[] created = new AgentToolServer[1];
			IOException[] failure = new IOException[1];
			Thread starter = new Thread(() -> {
				try {
					created[0] = new AgentToolServer();
				} catch (IOException e) {
					failure[0] = e;
				}
			}, "AgentToolServer-start");
			starter.setDaemon(true);
			starter.start();
			try {
				starter.join();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IOException("Interrupted while starting the agent tool server", e);
			}
			if (failure[0] != null) {
				throw failure[0];
			}
			shared = created[0];
		}
		return shared;
	}

	public String endpoint() {
		return "http://127.0.0.1:" + http.getAddress().getPort() + "/mcp";
	}

	/** Makes {@code tools} callable with the returned bearer token until {@link #unregister}. */
	public String register(List<AgentTool> tools, AgentEvents events) {
		byte[] bytes = new byte[24];
		random.nextBytes(bytes);
		String token = HexFormat.of().formatHex(bytes);
		registrations.put(token, new Registration(List.copyOf(tools), events));
		return token;
	}

	public void unregister(String token) {
		if (token != null) {
			registrations.remove(token);
		}
	}

	// ------------------------------------------------------------------
	// HTTP
	// ------------------------------------------------------------------

	private void handle(HttpExchange exchange) throws IOException {
		try (exchange) {
			if (!isAllowedOrigin(exchange.getRequestHeaders().getFirst("Origin"))) {
				send(exchange, 403, error(null, -32600, "Origin not allowed"));
				return;
			}
			if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
				exchange.getResponseHeaders().set("Allow", "POST");
				exchange.sendResponseHeaders(405, -1);
				return;
			}
			Registration registration = registrations.get(bearer(exchange.getRequestHeaders().getFirst("Authorization")));
			if (registration == null) {
				exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"loom\"");
				send(exchange, 401, error(null, -32600, "Missing or revoked bearer token"));
				return;
			}
			byte[] raw;
			try (InputStream in = exchange.getRequestBody()) {
				raw = in.readNBytes(MAX_BODY_BYTES + 1);
			}
			if (raw.length > MAX_BODY_BYTES) {
				send(exchange, 413, error(null, -32600, "Request body too large"));
				return;
			}
			Object parsed;
			try {
				parsed = new JSONTokener(new String(raw, StandardCharsets.UTF_8)).nextValue();
			} catch (JSONException e) {
				send(exchange, 400, error(null, -32700, "Parse error: " + e.getMessage()));
				return;
			}
			if (parsed instanceof JSONArray batch) {
				JSONArray replies = new JSONArray();
				for (int i = 0; i < batch.length(); i++) {
					JSONObject reply = batch.optJSONObject(i) == null ? error(null, -32600, "Invalid request")
							: process(batch.getJSONObject(i), registration);
					if (reply != null) {
						replies.put(reply);
					}
				}
				if (replies.isEmpty()) {
					exchange.sendResponseHeaders(202, -1);
				} else {
					send(exchange, 200, replies);
				}
				return;
			}
			if (!(parsed instanceof JSONObject message)) {
				send(exchange, 400, error(null, -32600, "Body must be a JSON-RPC object"));
				return;
			}
			JSONObject reply = process(message, registration);
			if (reply == null) {
				exchange.sendResponseHeaders(202, -1);
			} else {
				send(exchange, 200, reply);
			}
		} catch (IOException e) {
			// The client went away mid-response.
		} catch (RuntimeException e) {
			System.err.println("[AgentToolServer] " + e);
		}
	}

	/** Answers one JSON-RPC message; null for notifications and client responses. */
	JSONObject process(JSONObject message, Registration registration) {
		String method = message.optString("method", null);
		if (method == null || !message.has("id")) {
			return null;
		}
		Object id = message.opt("id");
		JSONObject params = message.optJSONObject("params");
		if (params == null) {
			params = new JSONObject();
		}
		JSONObject meta = params.optJSONObject("_meta");
		boolean stateless = meta != null && meta.has(META_PROTOCOL_VERSION);
		JSONObject result;
		switch (method) {
		case "initialize" -> {
			String requested = params.optString("protocolVersion", "");
			result = new JSONObject()
					.put("protocolVersion", LEGACY_VERSIONS.contains(requested) ? requested : LEGACY_VERSIONS.get(0))
					.put("capabilities", capabilities()).put("serverInfo", serverInfo());
		}
		case "ping" -> result = new JSONObject();
		case "server/discover" -> result = new JSONObject().put("supportedVersions", new JSONArray(LEGACY_VERSIONS))
				.put("capabilities", capabilities());
		case "tools/list" -> {
			JSONArray tools = new JSONArray();
			for (AgentTool tool : registration.tools()) {
				tools.put(tool.toMcpJson());
			}
			result = new JSONObject().put("tools", tools);
		}
		case "tools/call" -> {
			String name = params.optString("name", "");
			AgentTool tool = registration.tools().stream().filter(t -> t.name().equals(name)).findFirst().orElse(null);
			if (tool == null) {
				return error(id, -32602, "Unknown tool: " + name);
			}
			JSONObject arguments = params.optJSONObject("arguments");
			result = toMcpResult(registration.events().callTool(name, arguments == null ? new JSONObject() : arguments));
		}
		default -> {
			return error(id, -32601, "Method not found: " + method);
		}
		}
		if (stateless) {
			result.put("resultType", "complete");
		}
		return new JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result);
	}

	static JSONObject toMcpResult(AgentToolResult result) {
		JSONArray content = new JSONArray().put(new JSONObject().put("type", "text").put("text", result.modelText()));
		for (String source : result.imageSources()) {
			AgentMedia.EncodedImage image = AgentMedia.encodeForModel(source);
			if (image != null) {
				content.put(new JSONObject().put("type", "image").put("data", image.base64()).put("mimeType",
						image.mimeType()));
			}
		}
		return new JSONObject().put("content", content).put("isError", result.isError());
	}

	private static JSONObject capabilities() {
		return new JSONObject().put("tools", new JSONObject().put("listChanged", false));
	}

	private static JSONObject serverInfo() {
		return new JSONObject().put("name", SERVER_NAME).put("title", "Graph tools").put("version", "1.0.0");
	}

	private static JSONObject error(Object id, int code, String message) {
		return new JSONObject().put("jsonrpc", "2.0").put("id", id == null ? JSONObject.NULL : id).put("error",
				new JSONObject().put("code", code).put("message", message));
	}

	private static void send(HttpExchange exchange, int status, Object body) throws IOException {
		byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(bytes);
		}
	}

	private static String bearer(String authorization) {
		if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
			return "";
		}
		return authorization.substring(7).trim();
	}

	/** CLIs send no Origin; browsers on other sites must not reach the tools. */
	static boolean isAllowedOrigin(String origin) {
		if (origin == null || origin.isBlank() || "null".equals(origin)) {
			return origin == null || origin.isBlank();
		}
		try {
			String host = URI.create(origin).getHost();
			return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host)
					|| "::1".equals(host);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}
}
