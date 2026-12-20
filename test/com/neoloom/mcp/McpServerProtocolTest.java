package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.json.JSONObject;

/** Protocol checks for both MCP eras against a live loopback server. */
public final class McpServerProtocolTest {

	private static final HttpClient CLIENT = HttpClient.newHttpClient();

	@Test
	void regression() throws Exception {
		McpServer server = new McpServer("neu-test", "Neu Test", "1.0", "Test instructions");
		server.addTool(new McpServer.Tool("echo", "Echo", "Echoes text back.",
				new JSONObject("{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}},\"required\":[\"text\"]}"),
				new JSONObject().put("readOnlyHint", true),
				(arguments, context) -> McpServer.ToolResult.ok(arguments.getString("text"))));
		server.addTool(new McpServer.Tool("boom", null, "Always throws.", new JSONObject().put("type", "object"), null,
				(arguments, context) -> {
					throw new IllegalStateException("kaboom");
				}));
		server.start(0);
		String token = server.issueToken();
		try {
			// --- Modern (2026-07-28) ---
			JSONObject discover = modern(server, token, "server/discover", new JSONObject(), null);
			check(discover.getInt("status") == 200, "discover status " + discover);
			JSONObject discoverResult = discover.getJSONObject("body").getJSONObject("result");
			check("complete".equals(discoverResult.getString("resultType")), "discover resultType");
			check(discoverResult.getJSONArray("supportedVersions").toList().contains("2026-07-28"), "discover versions");
			check(discoverResult.getJSONObject("_meta").has(McpServer.META_SERVER_INFO), "discover serverInfo");

			JSONObject list = modern(server, token, "tools/list", new JSONObject(), null);
			JSONObject listResult = list.getJSONObject("body").getJSONObject("result");
			check(listResult.getJSONArray("tools").length() == 2, "two tools");
			check("echo".equals(listResult.getJSONArray("tools").getJSONObject(0).getString("name")),
					"deterministic order");
			check(listResult.has("ttlMs") && listResult.has("cacheScope"), "cacheable list");

			JSONObject call = modern(server, token, "tools/call",
					new JSONObject().put("name", "echo").put("arguments", new JSONObject().put("text", "hi")), "echo");
			JSONObject callResult = call.getJSONObject("body").getJSONObject("result");
			check(!callResult.getBoolean("isError"), "echo ok");
			check("hi".equals(callResult.getJSONArray("content").getJSONObject(0).getString("text")), "echo text");

			JSONObject missingArg = modern(server, token, "tools/call",
					new JSONObject().put("name", "echo").put("arguments", new JSONObject()), "echo");
			check(missingArg.getJSONObject("body").getJSONObject("result").getBoolean("isError"),
					"missing arg is a tool error");

			JSONObject thrown = modern(server, token, "tools/call",
					new JSONObject().put("name", "boom").put("arguments", new JSONObject()), "boom");
			check(thrown.getJSONObject("body").getJSONObject("result").getBoolean("isError"), "throw is a tool error");

			JSONObject unicodeName = modernRaw(server, token, "tools/call",
					new JSONObject().put("name", "echo").put("arguments", new JSONObject().put("text", "x")),
					"=?base64?" + Base64.getEncoder().encodeToString("echo".getBytes(StandardCharsets.UTF_8)) + "?=",
					"2026-07-28", "tools/call");
			check(unicodeName.getInt("status") == 200, "base64 Mcp-Name accepted " + unicodeName);

			JSONObject mismatch = modernRaw(server, token, "tools/call",
					new JSONObject().put("name", "echo").put("arguments", new JSONObject().put("text", "x")), "boom",
					"2026-07-28", "tools/call");
			check(mismatch.getInt("status") == 400, "Mcp-Name mismatch rejected");
			check(mismatch.getJSONObject("body").getJSONObject("error").getInt("code") == -32020, "HeaderMismatch");

			JSONObject badVersion = modernRaw(server, token, "tools/list", new JSONObject(), null, "1900-01-01",
					"tools/list", "1900-01-01");
			check(badVersion.getInt("status") == 400, "unsupported version status");
			check(badVersion.getJSONObject("body").getJSONObject("error").getInt("code") == -32022,
					"UnsupportedProtocolVersion");

			JSONObject unknown = modern(server, token, "resources/list", new JSONObject(), null);
			check(unknown.getInt("status") == 404, "modern unknown method is 404");

			JSONObject modernPing = modern(server, token, "ping", new JSONObject(), null);
			check(modernPing.getInt("status") == 404, "ping removed in modern");

			// --- Legacy (initialize handshake) ---
			JSONObject init = legacy(server, token, "initialize",
					new JSONObject().put("protocolVersion", "2025-06-18").put("capabilities", new JSONObject())
							.put("clientInfo", new JSONObject().put("name", "old").put("version", "1")),
					null);
			JSONObject initResult = init.getJSONObject("body").getJSONObject("result");
			check("2025-06-18".equals(initResult.getString("protocolVersion")), "legacy version echoed");
			check(!initResult.has("resultType"), "no resultType for legacy");

			JSONObject futureInit = legacy(server, token, "initialize",
					new JSONObject().put("protocolVersion", "2099-01-01").put("capabilities", new JSONObject()), null);
			check("2025-11-25".equals(futureInit.getJSONObject("body").getJSONObject("result")
					.getString("protocolVersion")), "unknown legacy request falls back to newest legacy");

			JSONObject initialized = post(server, token, new JSONObject().put("jsonrpc", "2.0")
					.put("method", "notifications/initialized"), "2025-06-18", null, null);
			check(initialized.getInt("status") == 202, "notification accepted");

			JSONObject legacyCall = legacy(server, token, "tools/call",
					new JSONObject().put("name", "echo").put("arguments", new JSONObject().put("text", "old")),
					"2025-06-18");
			check("old".equals(legacyCall.getJSONObject("body").getJSONObject("result").getJSONArray("content")
					.getJSONObject(0).getString("text")), "legacy call");

			JSONObject legacyUnknown = legacy(server, token, "resources/list", new JSONObject(), "2025-06-18");
			check(legacyUnknown.getInt("status") == 200, "legacy errors stay 200");

			JSONObject legacyPing = legacy(server, token, "ping", new JSONObject(), "2025-06-18");
			check(legacyPing.getJSONObject("body").has("result"), "legacy ping");

			// --- Transport security ---
			HttpResponse<String> noAuth = CLIENT.send(HttpRequest.newBuilder(URI.create(server.endpoint()))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
					.build(), HttpResponse.BodyHandlers.ofString());
			check(noAuth.statusCode() == 401, "auth required");

			HttpResponse<String> evilOrigin = CLIENT.send(HttpRequest.newBuilder(URI.create(server.endpoint()))
					.header("Authorization", "Bearer " + token).header("Origin", "https://evil.example")
					.POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
					.build(), HttpResponse.BodyHandlers.ofString());
			check(evilOrigin.statusCode() == 403, "foreign origin rejected");

			HttpResponse<String> get = CLIENT.send(HttpRequest.newBuilder(URI.create(server.endpoint()))
					.header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
			check(get.statusCode() == 405, "GET is 405");

			server.revokeToken(token);
			JSONObject revoked = modern(server, token, "tools/list", new JSONObject(), null);
			check(revoked.getInt("status") == 401, "revoked token rejected");

			check(McpServer.isAllowedHost("127.0.0.1:1234") && McpServer.isAllowedHost("[::1]:80")
					&& !McpServer.isAllowedHost("evil.example:1234"), "host validation");

			System.out.println("McpServerProtocolTest: all checks passed");
		} finally {
			server.stop();
		}
	}

	private static JSONObject modern(McpServer server, String token, String method, JSONObject params, String name)
			throws Exception {
		return modernRaw(server, token, method, params, name, "2026-07-28", method);
	}

	private static JSONObject modernRaw(McpServer server, String token, String method, JSONObject params,
			String nameHeader, String versionHeader, String methodHeader) throws Exception {
		return modernRaw(server, token, method, params, nameHeader, versionHeader, methodHeader, "2026-07-28");
	}

	private static JSONObject modernRaw(McpServer server, String token, String method, JSONObject params,
			String nameHeader, String versionHeader, String methodHeader, String bodyVersion) throws Exception {
		params.put("_meta", new JSONObject().put(McpServer.META_PROTOCOL_VERSION, bodyVersion)
				.put(McpServer.META_CLIENT_INFO, new JSONObject().put("name", "test").put("version", "1"))
				.put(McpServer.META_CLIENT_CAPABILITIES, new JSONObject()));
		JSONObject message = new JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method)
				.put("params", params);
		return post(server, token, message, versionHeader, methodHeader, nameHeader);
	}

	private static JSONObject legacy(McpServer server, String token, String method, JSONObject params,
			String versionHeader) throws Exception {
		JSONObject message = new JSONObject().put("jsonrpc", "2.0").put("id", "a").put("method", method)
				.put("params", params);
		return post(server, token, message, versionHeader, null, null);
	}

	private static JSONObject post(McpServer server, String token, JSONObject message, String versionHeader,
			String methodHeader, String nameHeader) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(server.endpoint()))
				.header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
				.header("Authorization", "Bearer " + token)
				.POST(HttpRequest.BodyPublishers.ofString(message.toString()));
		if (versionHeader != null) {
			builder.header("MCP-Protocol-Version", versionHeader);
		}
		if (methodHeader != null) {
			builder.header("Mcp-Method", methodHeader);
		}
		if (nameHeader != null) {
			builder.header("Mcp-Name", nameHeader);
		}
		HttpResponse<String> response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
		JSONObject out = new JSONObject().put("status", response.statusCode());
		if (!response.body().isBlank()) {
			out.put("body", new JSONObject(response.body()));
		}
		return out;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
