package com.neoloom.mcp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import com.loom.agent.stats.AgentStats;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A dual-era Model Context Protocol server on the Streamable HTTP transport.
 * <p>
 * Modern clients (revision {@value #LATEST_PROTOCOL_VERSION} and later) are
 * served statelessly: every request carries its protocol version in
 * {@code _meta}, the {@code MCP-Protocol-Version}/{@code Mcp-Method}/{@code Mcp-Name}
 * headers are validated against the body, and results carry
 * {@code resultType}. Legacy clients that open with {@code initialize}
 * (2025-11-25 and earlier) get the handshake they expect. No session ids are
 * minted for either era, so every request stands on its own.
 * <p>
 * The server only binds to the loopback interface, rejects foreign
 * {@code Origin}/{@code Host} headers (DNS rebinding), and requires a bearer
 * token that the host issues per agent run and revokes when the run ends.
 */
public final class McpServer {

	public static final String LATEST_PROTOCOL_VERSION = "2026-07-28";
	/** Versions served with per-request metadata, newest first. */
	public static final List<String> MODERN_VERSIONS = List.of(LATEST_PROTOCOL_VERSION);
	/** Handshake-era versions still answered for older clients, newest first. */
	public static final List<String> LEGACY_VERSIONS = List.of("2025-11-25", "2025-06-18", "2025-03-26");

	public static final String META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion";
	public static final String META_CLIENT_INFO = "io.modelcontextprotocol/clientInfo";
	public static final String META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities";
	public static final String META_SERVER_INFO = "io.modelcontextprotocol/serverInfo";

	// JSON-RPC and MCP error codes.
	static final int PARSE_ERROR = -32700;
	static final int INVALID_REQUEST = -32600;
	static final int METHOD_NOT_FOUND = -32601;
	static final int INVALID_PARAMS = -32602;
	static final int INTERNAL_ERROR = -32603;
	static final int HEADER_MISMATCH = -32020;
	static final int UNSUPPORTED_PROTOCOL_VERSION = -32022;

	private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
	private static final boolean DEBUG = Boolean.getBoolean("neu.mcp.debug");
	/** How long modern clients may cache tools/list and server/discover. */
	private static final long LIST_TTL_MS = 60_000;

	/** Handles one tools/call. Throwing reports a tool execution error to the model. */
	@FunctionalInterface
	public interface ToolHandler {
		ToolResult call(JSONObject arguments, CallContext context) throws Exception;
	}

	/** Who is calling: the bearer token identifies the agent run. */
	public record CallContext(String token, String protocolVersion, JSONObject clientInfo) {
	}

	public record Tool(String name, String title, String description, JSONObject inputSchema,
			JSONObject annotations, ToolHandler handler, Predicate<CallContext> available, AgentStats.Source usageSource) {
		public Tool(String name, String title, String description, JSONObject inputSchema,
				JSONObject annotations, ToolHandler handler, Predicate<CallContext> available) {
			this(name, title, description, inputSchema, annotations, handler, available, null);
		}

		public Tool(String name, String title, String description, JSONObject inputSchema,
				JSONObject annotations, ToolHandler handler) {
			this(name, title, description, inputSchema, annotations, handler, context -> true);
		}

		JSONObject toJSON() {
			JSONObject tool = new JSONObject();
			tool.put("name", name);
			if (title != null) {
				tool.put("title", title);
			}
			tool.put("description", description);
			tool.put("inputSchema", inputSchema);
			if (annotations != null) {
				tool.put("annotations", annotations);
			}
			return tool;
		}
	}

	public static final class ToolResult {
		final String text;
		final Object structured;
		final boolean isError;
		/** Images sent as image content blocks after the text. */
		final List<Image> images;
		private final JSONArray forwardedContent;

		/** One image: base64 data and its MIME type. */
		public record Image(String data, String mimeType) {
			public static Image of(byte[] bytes, String mimeType) {
				return new Image(Base64.getEncoder().encodeToString(bytes), mimeType);
			}
		}

		private ToolResult(String text, Object structured, boolean isError) {
			this(text, structured, isError, List.of());
		}

		private ToolResult(String text, Object structured, boolean isError, List<Image> images) {
			this.text = text == null ? "" : text;
			this.structured = structured;
			this.isError = isError;
			this.images = List.copyOf(images);
			this.forwardedContent = null;
		}

		/** Relay external content in order without exposing transport metadata. */
		static ToolResult forwarded(JSONObject result) {
			return new ToolResult(result);
		}

		private ToolResult(JSONObject result) {
			text = "";
			images = List.of();
			structured = result.opt("structuredContent");
			isError = result.optBoolean("isError", false);
			forwardedContent = result.optJSONArray("content", new JSONArray());
		}

		/** A result the model sees as {@code text} followed by the image. */
		public static ToolResult image(String text, byte[] image, String mimeType) {
			return new ToolResult(text, null, false, List.of(Image.of(image, mimeType)));
		}

		/** A result the model sees as {@code text} followed by the images. */
		public static ToolResult images(String text, List<Image> images, boolean isError) {
			return new ToolResult(text, null, isError, images);
		}

		public static ToolResult ok(String text) {
			return new ToolResult(text, null, false);
		}

		public static ToolResult ok(String text, JSONObject structured) {
			return new ToolResult(text, structured, false);
		}

		public static ToolResult error(String text) {
			return new ToolResult(text, null, true);
		}

		public String text() {
			return text;
		}

		public boolean isError() {
			return isError;
		}

		JSONObject toJSON() {
			JSONObject result = new JSONObject();
			JSONArray content = forwardedContent;
			if (content == null) {
				content = new JSONArray().put(new JSONObject().put("type", "text").put("text", text));
				for (Image image : images) {
					content.put(new JSONObject().put("type", "image").put("data", image.data()).put("mimeType",
							image.mimeType()));
				}
			}
			result.put("content", content);
			if (structured != null) {
				result.put("structuredContent", structured);
			}
			result.put("isError", isError);
			return result;
		}
	}

	/** Thrown inside dispatch to produce a JSON-RPC error with a given HTTP status. */
	static final class RpcException extends Exception {
		private static final long serialVersionUID = 1L;
		final int code;
		final int httpStatus;
		final Object data;

		RpcException(int code, String message, int httpStatus, Object data) {
			super(message);
			this.code = code;
			this.httpStatus = httpStatus;
			this.data = data;
		}
	}

	private final String name;
	private final String title;
	private final String version;
	private final String instructions;
	private final Map<String, Tool> tools = Collections.synchronizedMap(new LinkedHashMap<>());
	/** Each run has its own configured servers, never shared with a concurrent tab. */
	private record RunTools(Map<String, Tool> entries, boolean includeGlobal) {}
	private final Map<String, RunTools> tokens = new ConcurrentHashMap<>();
	private final SecureRandom random = new SecureRandom();

	private HttpServer http;
	private ExecutorService executor;
	private int port;

	public McpServer(String name, String title, String version, String instructions) {
		this.name = name;
		this.title = title;
		this.version = version;
		this.instructions = instructions;
	}

	public void addTool(Tool tool) {
		tools.put(tool.name(), tool);
	}

	/** Removes a tool; later tools/list and tools/call no longer see it. */
	public void removeTool(String toolName) {
		tools.remove(toolName);
	}

	public List<Tool> tools() {
		synchronized (tools) {
			return new ArrayList<>(tools.values());
		}
	}

	// ------------------------------------------------------------------
	// Lifecycle
	// ------------------------------------------------------------------

	/** Starts on the loopback interface. Port 0 picks a free port. */
	public synchronized void start(int requestedPort) throws IOException {
		if (http != null) {
			return;
		}
		HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), requestedPort),
				0);
		AtomicInteger threadIndex = new AtomicInteger();
		// Tool calls block for as long as a graph run takes, so each request gets its
		// own thread rather than queueing behind a slow one.
		executor = Executors.newCachedThreadPool(runnable -> {
			Thread thread = new Thread(runnable, "neu-mcp-" + threadIndex.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		});
		server.setExecutor(executor);
		server.createContext("/mcp", this::handle);
		server.start();
		http = server;
		port = server.getAddress().getPort();
	}

	public synchronized void stop() {
		if (http != null) {
			http.stop(0);
			http = null;
		}
		if (executor != null) {
			executor.shutdownNow();
			executor = null;
		}
		tokens.clear();
	}

	public synchronized boolean isRunning() {
		return http != null;
	}

	public synchronized int port() {
		return port;
	}

	public String endpoint() {
		return "http://127.0.0.1:" + port() + "/mcp";
	}

	/** Mints a bearer token that authorizes requests until it is revoked. */
	public String issueToken() {
		return issueToken(new RunTools(Map.of(), true));
	}

	/** A child starts with only its grant, including any selected global tools. */
	String issueScopedToken(Map<String, Tool> allowed) {
		return issueToken(new RunTools(Collections.unmodifiableMap(new LinkedHashMap<>(allowed)), false));
	}

	private String issueToken(RunTools run) {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		tokens.put(token, run);
		return token;
	}

	/** Publish a complete tool snapshot only if the run has not been stopped during discovery. */
	void setRunTools(String token, Map<String, Tool> runTools) {
		tokens.computeIfPresent(token, (key, current) -> current.includeGlobal()
				? new RunTools(Collections.unmodifiableMap(new LinkedHashMap<>(runTools)), true) : current);
	}

	public void revokeToken(String token) {
		if (token != null) {
			tokens.remove(token);
		}
	}

	// ------------------------------------------------------------------
	// HTTP
	// ------------------------------------------------------------------

	private void handle(HttpExchange exchange) throws IOException {
		try (exchange) {
			if (!isAllowedOrigin(exchange.getRequestHeaders().getFirst("Origin"))) {
				sendJson(exchange, 403, errorBody(null, INVALID_REQUEST, "Origin not allowed", null));
				return;
			}
			if (!isAllowedHost(exchange.getRequestHeaders().getFirst("Host"))) {
				sendJson(exchange, 403, errorBody(null, INVALID_REQUEST, "Host not allowed", null));
				return;
			}
			if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
				// No standalone SSE stream (removed in 2026-07-28, optional before) and no
				// sessions to DELETE.
				exchange.getResponseHeaders().set("Allow", "POST");
				exchange.sendResponseHeaders(405, -1);
				return;
			}
			String token = bearerToken(exchange.getRequestHeaders().getFirst("Authorization"));
			if (token == null || !tokens.containsKey(token)) {
				exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"neu\"");
				sendJson(exchange, 401, errorBody(null, INVALID_REQUEST, "Missing or revoked bearer token", null));
				return;
			}

			byte[] raw;
			try (InputStream in = exchange.getRequestBody()) {
				raw = in.readNBytes(MAX_BODY_BYTES + 1);
			}
			if (raw.length > MAX_BODY_BYTES) {
				sendJson(exchange, 413, errorBody(null, INVALID_REQUEST, "Request body too large", null));
				return;
			}
			Object parsed;
			try {
				parsed = new JSONTokener(new String(raw, StandardCharsets.UTF_8)).nextValue();
			} catch (JSONException e) {
				sendJson(exchange, 400, errorBody(null, PARSE_ERROR, "Parse error: " + e.getMessage(), null));
				return;
			}

			if (parsed instanceof JSONArray batch) {
				// Only 2025-03-26 allowed batches; answer them rather than fail an old client.
				JSONArray responses = new JSONArray();
				for (int i = 0; i < batch.length(); i++) {
					JSONObject message = batch.optJSONObject(i);
					if (message == null) {
						responses.put(errorBody(null, INVALID_REQUEST, "Batch entries must be objects", null));
						continue;
					}
					Reply reply = process(message, exchange, token, false);
					if (reply.body != null) {
						responses.put(reply.body);
					}
				}
				if (responses.isEmpty()) {
					exchange.sendResponseHeaders(202, -1);
				} else {
					sendJson(exchange, 200, responses.toString());
				}
				return;
			}
			if (!(parsed instanceof JSONObject message)) {
				sendJson(exchange, 400, errorBody(null, INVALID_REQUEST, "Body must be a JSON-RPC object", null));
				return;
			}

			Reply reply = process(message, exchange, token, true);
			if (reply.body == null) {
				exchange.sendResponseHeaders(202, -1);
			} else {
				sendJson(exchange, reply.status, reply.body.toString());
			}
		} catch (IOException e) {
			// The client went away mid-response; nothing left to tell it.
		} catch (RuntimeException e) {
			System.err.println("[MCP] Unhandled error: " + e);
			e.printStackTrace();
		}
	}

	private record Reply(int status, JSONObject body) {
	}

	private Reply process(JSONObject message, HttpExchange exchange, String token, boolean validateHeaders) {
		Object id = message.opt("id");
		String method = message.optString("method", null);

		if (method == null) {
			// A JSON-RPC response from the client. This server never sends requests, so
			// there is nothing to correlate it with.
			return new Reply(202, null);
		}
		if (!message.has("id")) {
			// Notifications (initialized, cancelled, ...) need no answer.
			return new Reply(202, null);
		}
		if (id == JSONObject.NULL || !(id instanceof String || id instanceof Number)) {
			return new Reply(400, errorBody(null, INVALID_REQUEST, "Request id must be a string or number", null));
		}

		JSONObject params = message.optJSONObject("params");
		if (params == null) {
			params = new JSONObject();
		}
		JSONObject meta = params.optJSONObject("_meta");
		String modernVersion = meta == null ? null : meta.optString(META_PROTOCOL_VERSION, null);
		boolean modern = modernVersion != null;
		if (DEBUG) {
			System.err.println("[MCP] " + (modern ? modernVersion : "legacy") + " " + method + " "
					+ (params.has("name") ? params.optString("name") : "") + " (MCP-Protocol-Version: "
					+ exchange.getRequestHeaders().getFirst("MCP-Protocol-Version") + ")");
		}

		try {
			if (modern) {
				if (!MODERN_VERSIONS.contains(modernVersion)) {
					throw unsupportedVersion(modernVersion);
				}
				if (validateHeaders) {
					validateModernHeaders(exchange, method, params, modernVersion);
				}
			} else {
				String headerVersion = exchange.getRequestHeaders().getFirst("MCP-Protocol-Version");
				if (headerVersion != null && MODERN_VERSIONS.contains(headerVersion) && !"initialize".equals(method)) {
					throw new RpcException(HEADER_MISMATCH, "Header mismatch: MCP-Protocol-Version is " + headerVersion
							+ " but params._meta has no " + META_PROTOCOL_VERSION, 400, null);
				}
				if (headerVersion != null && !MODERN_VERSIONS.contains(headerVersion)
						&& !LEGACY_VERSIONS.contains(headerVersion)) {
					throw unsupportedVersion(headerVersion);
				}
			}

			CallContext context = new CallContext(token, modern ? modernVersion : "legacy",
					meta == null ? null : meta.optJSONObject(META_CLIENT_INFO));
			JSONObject result = dispatch(method, params, modern, context);
			if (modern) {
				result.put("resultType", "complete");
				JSONObject resultMeta = result.optJSONObject("_meta");
				if (resultMeta == null) {
					resultMeta = new JSONObject();
					result.put("_meta", resultMeta);
				}
				resultMeta.put(META_SERVER_INFO, serverInfo());
			}
			return new Reply(200, new JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result));
		} catch (RpcException e) {
			// Legacy clients read a 404 as "session expired", so they only ever see 200s.
			int status = modern || e.code == UNSUPPORTED_PROTOCOL_VERSION || e.code == HEADER_MISMATCH ? e.httpStatus
					: 200;
			return new Reply(status, errorBody(id, e.code, e.getMessage(), e.data));
		} catch (Exception e) {
			System.err.println("[MCP] " + method + " failed: " + e);
			return new Reply(200, errorBody(id, INTERNAL_ERROR, "Internal error: " + e.getMessage(), null));
		}
	}

	private RpcException unsupportedVersion(String requested) {
		JSONArray supported = new JSONArray();
		MODERN_VERSIONS.forEach(supported::put);
		LEGACY_VERSIONS.forEach(supported::put);
		return new RpcException(UNSUPPORTED_PROTOCOL_VERSION, "Unsupported protocol version", 400,
				new JSONObject().put("supported", supported).put("requested", requested));
	}

	private void validateModernHeaders(HttpExchange exchange, String method, JSONObject params, String version)
			throws RpcException {
		String headerVersion = exchange.getRequestHeaders().getFirst("MCP-Protocol-Version");
		if (headerVersion == null) {
			throw new RpcException(HEADER_MISMATCH, "Header mismatch: MCP-Protocol-Version header is required", 400,
					null);
		}
		if (!headerVersion.equals(version)) {
			throw new RpcException(HEADER_MISMATCH, "Header mismatch: MCP-Protocol-Version header value '"
					+ headerVersion + "' does not match body value '" + version + "'", 400, null);
		}
		String headerMethod = exchange.getRequestHeaders().getFirst("Mcp-Method");
		if (headerMethod == null || !headerMethod.equals(method)) {
			throw new RpcException(HEADER_MISMATCH, "Header mismatch: Mcp-Method header value '" + headerMethod
					+ "' does not match body value '" + method + "'", 400, null);
		}
		String bodyName = switch (method) {
		case "tools/call", "prompts/get" -> params.optString("name", null);
		case "resources/read" -> params.optString("uri", null);
		default -> null;
		};
		if (bodyName != null) {
			String headerName = decodeHeaderValue(exchange.getRequestHeaders().getFirst("Mcp-Name"));
			if (headerName == null || !headerName.equals(bodyName)) {
				throw new RpcException(HEADER_MISMATCH, "Header mismatch: Mcp-Name header value '" + headerName
						+ "' does not match body value '" + bodyName + "'", 400, null);
			}
		}
	}

	/** Decodes the {@code =?base64?...?=} sentinel used for non-ASCII header values. */
	static String decodeHeaderValue(String value) {
		if (value == null) {
			return null;
		}
		if (value.startsWith("=?base64?") && value.endsWith("?=") && value.length() >= 11) {
			try {
				byte[] decoded = Base64.getDecoder().decode(value.substring(9, value.length() - 2));
				return new String(decoded, StandardCharsets.UTF_8);
			} catch (IllegalArgumentException e) {
				return null;
			}
		}
		return value;
	}

	// ------------------------------------------------------------------
	// Methods
	// ------------------------------------------------------------------

	private JSONObject dispatch(String method, JSONObject params, boolean modern, CallContext context)
			throws Exception {
		switch (method) {
		case "initialize":
			return initialize(params, context);
		case "ping":
			if (modern) {
				break; // Removed in 2026-07-28.
			}
			return new JSONObject();
		case "server/discover":
			return discover(context);
		case "tools/list":
			return listTools(modern, context);
		case "tools/call":
			return callTool(params, context);
		default:
			break;
		}
		throw new RpcException(METHOD_NOT_FOUND, "Method not found: " + method, 404, null);
	}

	private JSONObject initialize(JSONObject params, CallContext context) {
		String requested = params.optString("protocolVersion", "");
		// A legacy client may only speak what it asked for; answer with that when we
		// can, otherwise with our newest legacy revision and let the client decide.
		String negotiated = LEGACY_VERSIONS.contains(requested) ? requested : LEGACY_VERSIONS.get(0);
		JSONObject result = new JSONObject();
		result.put("protocolVersion", negotiated);
		result.put("capabilities", capabilities());
		result.put("serverInfo", serverInfo());
		RunTools run = tokens.get(context.token());
		if (instructions != null && run != null && run.includeGlobal()) result.put("instructions", instructions);
		return result;
	}

	private JSONObject discover(CallContext context) {
		JSONArray supported = new JSONArray();
		MODERN_VERSIONS.forEach(supported::put);
		LEGACY_VERSIONS.forEach(supported::put);
		JSONObject result = new JSONObject();
		result.put("supportedVersions", supported);
		result.put("capabilities", capabilities());
		RunTools run = tokens.get(context.token());
		if (instructions != null && run != null && run.includeGlobal()) result.put("instructions", instructions);
		result.put("ttlMs", LIST_TTL_MS);
		result.put("cacheScope", "private");
		return result;
	}

	private JSONObject capabilities() {
		return new JSONObject().put("tools", new JSONObject().put("listChanged", false));
	}

	private JSONObject serverInfo() {
		JSONObject info = new JSONObject().put("name", name).put("version", version);
		if (title != null) {
			info.put("title", title);
		}
		return info;
	}

	List<Tool> availableTools(CallContext context) {
		RunTools run = tokens.get(context.token());
		if (run == null) return List.of();
		List<Tool> visible = run.includeGlobal() ? tools() : new ArrayList<>();
		visible.addAll(run.entries().values());
		visible.removeIf(tool -> !tool.available().test(context));
		return visible;
	}

	private JSONObject listTools(boolean modern, CallContext context) {
		JSONArray list = new JSONArray();
		for (Tool tool : availableTools(context)) list.put(tool.toJSON());
		JSONObject result = new JSONObject().put("tools", list);
		if (modern) {
			result.put("ttlMs", LIST_TTL_MS);
			result.put("cacheScope", "private");
		}
		return result;
	}

	private JSONObject callTool(JSONObject params, CallContext context) throws RpcException {
		String toolName = params.optString("name", null);
		if (toolName == null || toolName.isBlank()) {
			throw new RpcException(INVALID_PARAMS, "tools/call requires a tool name", 200, null);
		}
		RunTools run = tokens.get(context.token());
		Tool tool = run != null && run.includeGlobal() ? tools.get(toolName) : null;
		if (tool == null && run != null) tool = run.entries().get(toolName);
		if (tool == null || !tool.available().test(context)) {
			throw new RpcException(INVALID_PARAMS, "Unknown tool: " + toolName, 200, null);
		}
		Object rawArguments = params.opt("arguments");
		JSONObject arguments;
		if (rawArguments == null || rawArguments == JSONObject.NULL) {
			arguments = new JSONObject();
		} else if (rawArguments instanceof JSONObject object) {
			arguments = object;
		} else {
			throw new RpcException(INVALID_PARAMS, "tools/call arguments must be an object", 200, null);
		}

		long started = System.nanoTime();
		ToolResult result;
		try {
			// Return bad arguments as a tool error so the model can try again.
			String validation = validateArguments(tool.inputSchema(), arguments);
			result = validation == null ? tool.handler().call(arguments, context)
					: ToolResult.error("Invalid arguments for " + toolName + ": " + validation);
			if (result == null) result = ToolResult.ok("");
		} catch (Exception e) {
			String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			result = ToolResult.error(toolName + " failed: " + message);
		}
		if (tool.usageSource() != null) {
			AgentStats.call(tool.usageSource(), result.isError, (System.nanoTime() - started) / 1_000_000);
		}
		return result.toJSON();
	}

	/**
	 * Checks required properties and primitive types. Enough to catch the usual
	 * model mistakes without pulling in a JSON Schema validator.
	 */
	static String validateArguments(JSONObject schema, JSONObject arguments) {
		if (schema == null) {
			return null;
		}
		JSONArray required = schema.optJSONArray("required");
		if (required != null) {
			for (int i = 0; i < required.length(); i++) {
				String key = required.optString(i);
				if (!arguments.has(key) || arguments.isNull(key)) {
					return "missing required property '" + key + "'";
				}
			}
		}
		JSONObject properties = schema.optJSONObject("properties");
		if (properties == null) {
			return null;
		}
		for (String key : arguments.keySet()) {
			JSONObject property = properties.optJSONObject(key);
			if (property == null) {
				continue;
			}
			Object value = arguments.get(key);
			if (value == JSONObject.NULL) {
				continue;
			}
			String type = property.optString("type", null);
			if (type == null) {
				continue;
			}
			boolean matches = switch (type) {
			case "string" -> value instanceof String;
			case "integer" -> value instanceof Integer || value instanceof Long
					|| (value instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue()));
			case "number" -> value instanceof Number;
			case "boolean" -> value instanceof Boolean;
			case "object" -> value instanceof JSONObject;
			case "array" -> value instanceof JSONArray;
			default -> true;
			};
			if (!matches) {
				return "property '" + key + "' must be of type " + type;
			}
			JSONArray allowed = property.optJSONArray("enum");
			if (allowed != null && !allowed.toList().contains(value)) {
				return "property '" + key + "' must be one of " + allowed;
			}
		}
		return null;
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	static JSONObject errorBody(Object id, int code, String message, Object data) {
		JSONObject error = new JSONObject().put("code", code).put("message", message);
		if (data != null) {
			error.put("data", data);
		}
		JSONObject body = new JSONObject().put("jsonrpc", "2.0");
		body.put("id", id == null ? JSONObject.NULL : id);
		return body.put("error", error);
	}

	private static void sendJson(HttpExchange exchange, int status, Object body) throws IOException {
		byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.sendResponseHeaders(status, bytes.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(bytes);
		}
	}

	private static String bearerToken(String authorization) {
		if (authorization == null) {
			return null;
		}
		String trimmed = authorization.trim();
		if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
			String token = trimmed.substring(7).trim();
			return token.isEmpty() ? null : token;
		}
		return null;
	}

	/** Browsers send Origin; CLIs do not. Only a local page may talk to us. */
	static boolean isAllowedOrigin(String origin) {
		if (origin == null || origin.isBlank()) {
			return true;
		}
		try {
			String host = URI.create(origin.trim()).getHost();
			return host != null && isLoopbackName(host);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	/** Rejects DNS-rebound requests whose Host names some other machine. */
	static boolean isAllowedHost(String hostHeader) {
		if (hostHeader == null || hostHeader.isBlank()) {
			return true;
		}
		String host = hostHeader.trim();
		if (host.startsWith("[")) {
			int end = host.indexOf(']');
			host = end > 0 ? host.substring(1, end) : host;
		} else {
			int colon = host.lastIndexOf(':');
			if (colon > 0) {
				host = host.substring(0, colon);
			}
		}
		return isLoopbackName(host);
	}

	private static boolean isLoopbackName(String host) {
		String lower = host.toLowerCase(Locale.ROOT);
		if (lower.startsWith("[") && lower.endsWith("]")) {
			lower = lower.substring(1, lower.length() - 1);
		}
		return lower.equals("localhost") || lower.equals("127.0.0.1") || lower.equals("::1");
	}
}
