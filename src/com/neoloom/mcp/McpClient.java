package com.neoloom.mcp;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A minimal dual-era MCP client for the Streamable HTTP transport. It speaks
 * {@value McpServer#LATEST_PROTOCOL_VERSION} with per-request {@code _meta} and
 * falls back to the {@code initialize} handshake when the server answers a
 * modern request with something that is not a recognized modern error.
 */
public final class McpClient {

	public record ToolInfo(String name, String description, JSONObject inputSchema) {
	}

	/** @param images base64 data of the result's image content blocks */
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

	private final URI endpoint;
	private final String bearerToken;
	private final HttpClient http;
	private final AtomicLong ids = new AtomicLong();

	private volatile String protocolVersion = McpServer.LATEST_PROTOCOL_VERSION;
	private volatile boolean legacy;
	private volatile boolean connected;

	public McpClient(String endpoint, String bearerToken) {
		this.endpoint = URI.create(endpoint);
		this.bearerToken = bearerToken;
		this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(Duration.ofSeconds(5)).build();
	}

	/** Picks the protocol era. Safe to call more than once. */
	public synchronized void connect() throws IOException, InterruptedException {
		if (connected) {
			return;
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
			if (e.code == McpServer.UNSUPPORTED_PROTOCOL_VERSION || e.code == McpServer.HEADER_MISMATCH) {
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
		protocolVersion = result.optString("protocolVersion", protocolVersion);
		notifyInitialized();
	}

	private void notifyInitialized() throws IOException, InterruptedException {
		JSONObject message = new JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized");
		HttpRequest request = baseRequest("notifications/initialized", null, Duration.ofSeconds(10))
				.POST(HttpRequest.BodyPublishers.ofString(message.toString())).build();
		http.send(request, HttpResponse.BodyHandlers.discarding());
	}

	public List<ToolInfo> listTools() throws IOException, InterruptedException {
		connect();
		List<ToolInfo> tools = new ArrayList<>();
		String cursor = null;
		do {
			JSONObject params = new JSONObject();
			if (cursor != null) {
				params.put("cursor", cursor);
			}
			JSONObject result = request("tools/list", params, Duration.ofSeconds(30));
			JSONArray list = result.optJSONArray("tools");
			if (list != null) {
				for (int i = 0; i < list.length(); i++) {
					JSONObject tool = list.getJSONObject(i);
					JSONObject schema = tool.optJSONObject("inputSchema");
					tools.add(new ToolInfo(tool.getString("name"), tool.optString("description", ""),
							schema == null ? new JSONObject().put("type", "object") : schema));
				}
			}
			cursor = result.optString("nextCursor", null);
		} while (cursor != null && !cursor.isEmpty());
		return tools;
	}

	public CallResult callTool(String name, JSONObject arguments, Duration timeout)
			throws IOException, InterruptedException {
		connect();
		JSONObject params = new JSONObject().put("name", name).put("arguments",
				arguments == null ? new JSONObject() : arguments);
		JSONObject result = request("tools/call", params, timeout);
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
					images.add(block.optString("data"));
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

	// ------------------------------------------------------------------
	// Transport
	// ------------------------------------------------------------------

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
		String name = switch (method) {
		case "tools/call", "prompts/get" -> params.optString("name", null);
		case "resources/read" -> params.optString("uri", null);
		default -> null;
		};
		HttpRequest request = baseRequest(method, name, timeout)
				.POST(HttpRequest.BodyPublishers.ofString(message.toString(), StandardCharsets.UTF_8)).build();
		HttpResponse<String> response = http.send(request,
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

		if (response.statusCode() == 401 || response.statusCode() == 403) {
			throw new McpException(-1, "MCP server refused the request (HTTP " + response.statusCode()
					+ "); the agent run was probably stopped.");
		}
		String contentType = response.headers().firstValue("Content-Type").orElse("");
		JSONObject reply = contentType.startsWith("text/event-stream") ? fromEventStream(response.body(), id)
				: parseObject(response.body());
		if (reply == null) {
			throw new McpException(-1, method + ": empty response (HTTP " + response.statusCode() + ")");
		}
		JSONObject error = reply.optJSONObject("error");
		if (error != null) {
			throw new McpException(error.optInt("code"), method + ": " + error.optString("message"));
		}
		JSONObject result = reply.optJSONObject("result");
		if (result == null) {
			throw new McpException(-1, method + ": response has no result (HTTP " + response.statusCode() + ")");
		}
		if ("input_required".equals(result.optString("resultType"))) {
			// This client offers no sampling/elicitation, so it cannot satisfy MRTR.
			throw new McpException(-1, method + ": server asked for client input, which is not supported");
		}
		return result;
	}

	private HttpRequest.Builder baseRequest(String method, String name, Duration timeout) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint).timeout(timeout)
				.header("Content-Type", "application/json")
				.header("Accept", "application/json, text/event-stream")
				.header("Authorization", "Bearer " + bearerToken)
				.header("MCP-Protocol-Version", protocolVersion)
				.header("Mcp-Method", method);
		if (name != null) {
			builder.header("Mcp-Name", encodeHeaderValue(name));
		}
		return builder;
	}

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

	/** Picks our response out of an SSE stream that may also carry notifications. */
	private static JSONObject fromEventStream(String body, long id) {
		StringBuilder data = new StringBuilder();
		for (String line : (body + "\n\n").split("\r?\n", -1)) {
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
