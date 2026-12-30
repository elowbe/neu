package com.neoloom.mcp;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A dual-era MCP client. For Neu’s loopback endpoint it speaks
 * {@value McpServer#LATEST_PROTOCOL_VERSION} with per-request {@code _meta} and
 * falls back to the {@code initialize} handshake when the server answers a
 * modern request with something that is not a recognized modern error. Configured
 * servers start with initialize for compatibility with stateful HTTP and stdio servers.
 */
public final class McpClient implements AutoCloseable {

	interface Transport {
		JSONObject send(JSONObject message, String version, Duration timeout) throws IOException, InterruptedException;
		void close();
	}

	public record ToolInfo(String name, String description, JSONObject inputSchema, String title, JSONObject annotations) {
		public ToolInfo(String name, String description, JSONObject inputSchema) {
			this(name, description, inputSchema, null, null);
		}
	}

	/** @param images base64 image data, or complete data URLs when requested */
	public record CallResult(String text, boolean isError, List<String> images) {
		public CallResult(String text, boolean isError) {
			this(text, isError, List.of());
		}
	}

	public static final class McpException extends IOException {
		private static final long serialVersionUID = 1L;
		final int code;

		McpException(int code, String message) {
			super(message);
			this.code = code;
		}

		public int code() {
			return code;
		}
	}

	private static final String CLIENT_NAME = "neu-agent";
	private static final String CLIENT_VERSION = "1.0";

	private final Transport transport;
	private final boolean initializeFirst;
	private final Set<FutureTask<JSONObject>> pending = ConcurrentHashMap.newKeySet();
	private final AtomicBoolean closed = new AtomicBoolean();
	private final AtomicLong ids = new AtomicLong();

	private volatile String protocolVersion = McpServer.LATEST_PROTOCOL_VERSION;
	private volatile boolean legacy;
	private volatile boolean connected;

	public McpClient(String endpoint, String bearerToken) {
		this(new HttpTransport(endpoint, Map.of("Authorization", "Bearer " + bearerToken)), false);
	}

	private McpClient(Transport transport, boolean initializeFirst) {
		this.transport = transport;
		this.initializeFirst = initializeFirst;
	}

	static McpClient open(McpServerConfig.Connection connection) throws IOException {
		return switch (connection) {
		case McpServerConfig.Http h -> {
			Map<String, String> headers = McpServerConfig.resolve(h.headers());
			McpServerConfig.Http.validateHeaders(headers);
			yield new McpClient(new HttpTransport(h.url(), headers), true);
		}
		case McpServerConfig.Stdio s -> new McpClient(new McpStdioTransport(s), true);
		case McpServerConfig.ComfyUI c -> throw new IllegalArgumentException("ComfyUI uses its own API adapter.");
		case McpServerConfig.Blender b -> throw new IllegalArgumentException("Blender uses its own socket adapter.");
		};
	}

	@Override
	public void close() {
		if (!closed.compareAndSet(false, true)) return;
		pending.forEach(task -> task.cancel(true));
		transport.close();
	}

	/** Picks the protocol era. Safe to call more than once. */
	public synchronized void connect() throws IOException, InterruptedException {
		if (connected) {
			return;
		}
		if (initializeFirst) {
			try {
				initializeLegacy();
				connected = true;
				return;
			} catch (McpException e) {
				if (e.code != McpServer.METHOD_NOT_FOUND && e.code != McpServer.UNSUPPORTED_PROTOCOL_VERSION)
					throw e;
				legacy = false;
				protocolVersion = McpServer.LATEST_PROTOCOL_VERSION;
			}
		}
		try {
			JSONObject discovered = request("server/discover", new JSONObject(), Duration.ofSeconds(15));
			JSONArray versions = discovered.optJSONArray("supportedVersions");
			if (versions != null && !versions.toList().contains(protocolVersion)) {
				String chosen = null;
				for (Object version : versions.toList()) {
					if (!McpServer.LEGACY_VERSIONS.contains(version)) {
						chosen = version.toString();
						break;
					}
				}
				if (chosen == null) {
					initializeLegacy();
				} else {
					protocolVersion = chosen;
				}
			}
		} catch (McpException e) {
			if (initializeFirst || e.code == McpServer.UNSUPPORTED_PROTOCOL_VERSION || e.code == McpServer.HEADER_MISMATCH) {
				throw e;
			}
			// Not a modern server: fall back to the handshake.
			initializeLegacy();
		}
		connected = true;
	}

	private void initializeLegacy() throws IOException, InterruptedException {
		legacy = true;
		protocolVersion = McpServer.LEGACY_VERSIONS.get(0);
		JSONObject params = new JSONObject().put("protocolVersion", protocolVersion)
				.put("capabilities", new JSONObject())
				.put("clientInfo", new JSONObject().put("name", CLIENT_NAME).put("version", CLIENT_VERSION));
		JSONObject result = request("initialize", params, Duration.ofSeconds(15));
		String negotiated = result.optString("protocolVersion", protocolVersion);
		if (!negotiated.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
			throw new IOException("Invalid MCP protocol version.");
		protocolVersion = negotiated;
		notifyInitialized();
	}

	private void notifyInitialized() throws IOException, InterruptedException {
		JSONObject message = new JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized");
		exchange(message, Duration.ofSeconds(10));
	}

	public List<ToolInfo> listTools() throws IOException, InterruptedException {
		connect();
		List<ToolInfo> tools = new ArrayList<>();
		String cursor = null;
		Set<String> seen = new HashSet<>();
		do {
			JSONObject params = new JSONObject();
			if (cursor != null) {
				params.put("cursor", cursor);
			}
			JSONObject result = request("tools/list", params, Duration.ofSeconds(30));
			JSONArray list = result.getJSONArray("tools");
			for (int i = 0; i < list.length(); i++) {
				JSONObject tool = list.getJSONObject(i);
				JSONObject schema = tool.optJSONObject("inputSchema");
				tools.add(new ToolInfo(tool.getString("name"), tool.optString("description", ""),
						schema == null ? new JSONObject().put("type", "object") : schema,
						tool.optString("title", null), tool.optJSONObject("annotations")));
			}
			cursor = result.optString("nextCursor", null);
			if (cursor != null && (!seen.add(cursor) || seen.size() > 100))
				throw new IOException("Invalid tools/list pagination.");
		} while (cursor != null && !cursor.isEmpty());
		return tools;
	}

	public CallResult callTool(String name, JSONObject arguments, Duration timeout)
			throws IOException, InterruptedException {
		return callTool(name, arguments, timeout, false);
	}

	/** Chat completions require the MIME type alongside each image. */
	CallResult callTool(String name, JSONObject arguments, Duration timeout, boolean imageDataUrls)
			throws IOException, InterruptedException {
		JSONObject result = callRaw(name, arguments, timeout);
		StringBuilder text = new StringBuilder();
		List<String> images = new ArrayList<>();
		JSONArray content = result.optJSONArray("content");
		if (content != null) {
			for (int i = 0; i < content.length(); i++) {
				JSONObject block = content.optJSONObject(i);
				if (block == null) {
					continue;
				}
				if ("text".equals(block.optString("type"))) {
					if (text.length() > 0) {
						text.append('\n');
					}
					text.append(block.optString("text"));
				} else if ("image".equals(block.optString("type")) && !block.optString("data").isEmpty()) {
					String data = block.getString("data");
					images.add(imageDataUrls ? "data:" + block.optString("mimeType", "image/png") + ";base64," + data : data);
				} else {
					text.append("[").append(block.optString("type")).append(" content omitted]");
				}
			}
		}
		if (text.length() == 0 && result.has("structuredContent")) {
			text.append(result.get("structuredContent").toString());
		}
		return new CallResult(text.toString(), result.optBoolean("isError", false), images);
	}

	/** Preserve the original content blocks, MIME types, structured data and error flag when proxying. */
	JSONObject callRaw(String name, JSONObject arguments, Duration timeout) throws IOException, InterruptedException {
		connect();
		JSONObject params = new JSONObject().put("name", name).put("arguments",
				arguments == null ? new JSONObject() : arguments);
		return request("tools/call", params, timeout);
	}

	private JSONObject request(String method, JSONObject params, Duration timeout)
			throws IOException, InterruptedException {
		long id = ids.incrementAndGet();
		if (!legacy) {
			params.put("_meta", new JSONObject().put(McpServer.META_PROTOCOL_VERSION, protocolVersion)
					.put(McpServer.META_CLIENT_INFO,
							new JSONObject().put("name", CLIENT_NAME).put("version", CLIENT_VERSION))
					.put(McpServer.META_CLIENT_CAPABILITIES, new JSONObject()));
		}
		JSONObject message = new JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method)
				.put("params", params);
		JSONObject reply = exchange(message, timeout);
		JSONObject error = reply.optJSONObject("error");
		if (error != null) {
			throw new McpException(error.optInt("code"), method + ": " + error.optString("message"));
		}
		JSONObject result = reply.optJSONObject("result");
		if (result == null) {
			throw new McpException(-1, method + ": response has no result");
		}
		if ("input_required".equals(result.optString("resultType"))) {
			// This client offers no sampling/elicitation, so it cannot satisfy MRTR.
			throw new McpException(-1, method + ": server asked for client input, which is not supported");
		}
		return result;
	}

	/** Bound the whole reply, including a blocked child pipe or an SSE stream left open after headers. */
	private JSONObject exchange(JSONObject message, Duration timeout) throws IOException, InterruptedException {
		FutureTask<JSONObject> task = new FutureTask<>(() -> transport.send(message, protocolVersion, timeout));
		pending.add(task);
		try {
			if (closed.get()) throw new IOException("MCP connection closed.");
			Thread.startVirtualThread(task);
			return task.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		} catch (CancellationException e) {
			throw new IOException("MCP connection closed.");
		} catch (TimeoutException e) {
			throw new IOException("MCP request timed out.");
		} catch (ExecutionException e) {
			if (e.getCause() instanceof IOException io) throw io;
			throw new IOException("Invalid MCP response.", e.getCause());
		} finally {
			pending.remove(task);
			if (!task.isDone()) {
				task.cancel(true);
				close();
			}
		}
	}

	private static final class HttpTransport implements Transport {
		private final URI endpoint;
		private final Map<String, String> headers;
		private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(Duration.ofSeconds(5)).build();
		private volatile String session;
		private volatile String protocolVersion;

		HttpTransport(String endpoint, Map<String, String> headers) {
			this.endpoint = URI.create(endpoint);
			this.headers = headers;
		}

		private HttpRequest.Builder baseRequest(String version, Duration timeout) {
			HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint).timeout(timeout)
					.header("Content-Type", "application/json")
					.header("Accept", "application/json, text/event-stream")
					.header("MCP-Protocol-Version", version);
			headers.forEach(builder::header);
			if (session != null) builder.header("Mcp-Session-Id", session);
			return builder;
		}

		@Override
		public JSONObject send(JSONObject message, String version, Duration timeout)
				throws IOException, InterruptedException {
			String method = message.getString("method");
			HttpRequest.Builder builder = baseRequest(version, timeout).header("Mcp-Method", method);
			if ("tools/call".equals(method)) {
				builder.header("Mcp-Name", encodeHeaderValue(message.getJSONObject("params").getString("name")));
			}
			HttpRequest request = builder.POST(HttpRequest.BodyPublishers.ofString(message.toString())).build();
			protocolVersion = version;
			HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
			try (var body = response.body()) {
				int status = response.statusCode();
				if (status == 401 || status == 403)
					throw new McpException(-1, "MCP server refused the request (HTTP " + status + ").");
				if (!message.has("id")) {
					if (status / 100 != 2) throw new IOException("MCP notification failed (HTTP " + status + ").");
					return null;
				}
				if ("initialize".equals(method) && status / 100 == 2)
					session = response.headers().firstValue("Mcp-Session-Id").filter(v -> v.matches("[!-~]+")).orElse(null);
				String contentType = response.headers().firstValue("Content-Type").orElse("");
				long id = message.getLong("id");
				JSONObject reply;
				if (contentType.startsWith("text/event-stream")) {
					reply = fromEventStream(new BufferedInputStream(body), id);
				} else {
					byte[] bytes = body.readNBytes(MAX_BYTES + 1);
					if (bytes.length > MAX_BYTES) throw new IOException("MCP reply exceeds 64 MB.");
					reply = parseObject(new String(bytes, StandardCharsets.UTF_8));
				}
				if (reply == null || (reply.has("id") && !reply.isNull("id") && reply.optLong("id", -1) != id)
						|| (!reply.has("error") && (status / 100 != 2 || reply.isNull("id"))))
					throw new McpException(-1, method + ": invalid response (HTTP " + status + ")");
				return reply;
			}
		}

		@Override
		public void close() {
			if (session != null) {
				HttpRequest end = baseRequest(protocolVersion, Duration.ofSeconds(2)).DELETE().build();
				http.sendAsync(end, HttpResponse.BodyHandlers.discarding()).whenComplete((r, e) -> http.shutdownNow());
			} else {
				http.shutdownNow();
			}
		}
	}

	static final int MAX_BYTES = 64 * 1024 * 1024;

	static String encodeHeaderValue(String value) {
		boolean safe = !value.isEmpty() && value.equals(value.strip())
				&& !(value.startsWith("=?base64?") && value.endsWith("?="));
		for (int i = 0; safe && i < value.length(); i++) {
			char c = value.charAt(i);
			safe = (c >= 0x20 && c <= 0x7E) || c == '\t';
		}
		return safe ? value
				: "=?base64?" + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)) + "?=";
	}

	private static JSONObject parseObject(String body) {
		if (body == null || body.isBlank()) {
			return null;
		}
		try {
			return new JSONObject(body);
		} catch (RuntimeException e) {
			return null;
		}
	}

	static String readLine(BufferedInputStream input) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		for (int b; (b = input.read()) != -1;) {
			if (b == '\n') return bytes.toString(StandardCharsets.UTF_8);
			if (bytes.size() >= MAX_BYTES) throw new IOException("MCP line exceeds 64 MB.");
			if (b != '\r') bytes.write(b);
		}
		return bytes.size() == 0 ? null : bytes.toString(StandardCharsets.UTF_8);
	}

	/** Picks our response out of an SSE stream that may also carry notifications. */
	private static JSONObject fromEventStream(BufferedInputStream reader, long id) throws IOException {
		StringBuilder data = new StringBuilder();
		for (String line; (line = readLine(reader)) != null;) {
			if (data.length() + line.length() > MAX_BYTES) throw new IOException("MCP event exceeds 64 MB.");
			if (line.startsWith("data:")) {
				data.append(line.substring(5).stripLeading()).append('\n');
			} else if (line.isEmpty() && data.length() > 0) {
				JSONObject event = parseObject(data.toString());
				data.setLength(0);
				if (event != null && event.has("id") && event.optLong("id", -1) == id) {
					return event;
				}
			}
		}
		return null;
	}
}
