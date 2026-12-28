package com.loom.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.CliChatUtil;
import com.loom.agent.stats.CliUsage;

/**
 * Claude through the locally installed Claude Code CLI. The run uses the session's
 * CLAUDE_CONFIG_DIR (its login, usage and settings), has every built-in tool
 * disabled, and reaches the graph's tools through {@link AgentToolServer}.
 */
public final class ClaudeCodeAgentProvider implements AgentProvider {

	/** MCP tool calls may run a whole graph branch, so give them well past the default. */
	private static final long TOOL_TIMEOUT_MS = 30L * 60 * 1000;

	private final CliProcess process = new CliProcess();
	private volatile boolean cancelled;

	@Override
	public void cancel() {
		cancelled = true;
		process.cancel();
	}

	@Override
	public String run(AgentRequest request, AgentEvents events) throws Exception {
		String executable = CliChatUtil.resolveExecutable("claude", "CLAUDE_CLI_PATH");
		Map<String, String> env = new HashMap<>(CliChatUtil.claudeEnvironment(request.claudeConfigDir()));
		env.put("MCP_TOOL_TIMEOUT", String.valueOf(TOOL_TIMEOUT_MS));
		env.put("MCP_TIMEOUT", "30000");
		if (request.maxThinkingTokens() > 0) {
			env.put("MAX_THINKING_TOKENS", String.valueOf(request.maxThinkingTokens()));
		}

		Path workDir = Files.createTempDirectory("loom-agent-claude-");
		AgentToolServer server = request.tools().isEmpty() ? null : AgentToolServer.shared();
		String token = server == null ? null : server.register(request.tools(), events);
		try {
			Path systemFile = CliProcess.privateFile(workDir, "system.txt", request.systemPrompt());
			String prompt = AgentTranscript.render(request.history()) + AgentTranscript.userText(request.userMessage());
			JSONArray images = new JSONArray();
			for (String source : AgentTranscript.imageSources(request.userMessage())) {
				AgentMedia.EncodedImage image = AgentMedia.encodeForModel(source);
				if (image != null) {
					images.put(new JSONObject().put("type", "image").put("source", new JSONObject()
							.put("type", "base64").put("media_type", image.mimeType()).put("data", image.base64())));
				}
			}
			boolean streamInput = !images.isEmpty();

			List<String> command = new ArrayList<>();
			command.add(executable);
			command.add("--print");
			command.add("--model");
			command.add(CliChatUtil.normalizeClaudeModel(request.model()));
			String effort = AgentProviderType.CLAUDE.normalizeEffort(request.effort());
			if (effort != null) {
				command.add("--effort");
				command.add(effort);
			}
			command.add("--output-format");
			command.add("stream-json");
			if (streamInput) {
				// Images can only reach the model as content blocks of a stream-json message.
				command.add("--input-format");
				command.add("stream-json");
			}
			command.add("--include-partial-messages");
			command.add("--verbose");
			command.add("--no-session-persistence");
			command.add("--disable-slash-commands");
			command.add("--system-prompt-file");
			command.add(systemFile.toString());
			if (server != null) {
				JSONObject config = new JSONObject().put("mcpServers", new JSONObject().put(AgentToolServer.SERVER_NAME,
						new JSONObject().put("type", "http").put("url", server.endpoint()).put("headers",
								new JSONObject().put("Authorization", "Bearer " + token))));
				Path mcpConfig = CliProcess.privateFile(workDir, "mcp.json", config.toString());
				command.add("--strict-mcp-config");
				command.add("--mcp-config");
				command.add(mcpConfig.toString());
				command.add("--allowedTools");
				command.add("mcp__" + AgentToolServer.SERVER_NAME);
			} else {
				command.add("--strict-mcp-config");
			}
			// Variadic, so last: no built-in tools (shell, files, web); only the graph's remain.
			command.add("--tools");
			command.add("");

			String stdin;
			if (streamInput) {
				JSONArray content = new JSONArray().put(new JSONObject().put("type", "text").put("text", prompt));
				for (int i = 0; i < images.length(); i++) {
					content.put(images.get(i));
				}
				stdin = new JSONObject().put("type", "user")
						.put("message", new JSONObject().put("role", "user").put("content", content)).toString() + "\n";
			} else {
				stdin = prompt;
			}

			Parser parser = new Parser(events, server != null);
			CliProcess.Result result = process.run(command, env, stdin, workDir,
					CliUsage.claude(request.model(), request.claudeConfigDir(), parser::accept),
					() -> cancelled || events.isCancelled());
			if (parser.error != null) {
				throw new IOException(parser.error);
			}
			if (parser.finalText == null && result.exitCode() != 0) {
				throw new IOException("claude CLI exited with " + result.exitCode() + ": "
						+ CliProcess.firstLine(result.stderr()));
			}
			return parser.finalText;
		} finally {
			if (server != null) {
				server.unregister(token);
			}
			CliProcess.deleteTree(workDir);
		}
	}

	/** Reads {@code claude --output-format stream-json}. */
	static final class Parser {
		private final AgentEvents events;
		private final boolean expectTools;
		private boolean textInMessage;
		String finalText;
		String error;

		Parser(AgentEvents events, boolean expectTools) {
			this.events = events;
			this.expectTools = expectTools;
		}

		void accept(JSONObject line) {
			switch (line.optString("type")) {
			case "system" -> {
				if (expectTools && "init".equals(line.optString("subtype"))) {
					JSONArray servers = line.optJSONArray("mcp_servers");
					for (int i = 0; servers != null && i < servers.length(); i++) {
						JSONObject server = servers.optJSONObject(i);
						if (server != null && AgentToolServer.SERVER_NAME.equals(server.optString("name"))
								&& !"connected".equals(server.optString("status"))) {
							error = "Claude Code could not connect to the graph's tools (status: "
									+ server.optString("status") + ").";
						}
					}
				}
			}
			case "stream_event" -> {
				JSONObject event = line.optJSONObject("event");
				if (event == null) {
					return;
				}
				switch (event.optString("type")) {
				case "message_start" -> textInMessage = false;
				case "content_block_start" -> {
					JSONObject block = event.optJSONObject("content_block");
					if (block != null && "text".equals(block.optString("type")) && textInMessage) {
						events.onText("\n\n");
					}
				}
				case "content_block_delta" -> {
					JSONObject delta = event.optJSONObject("delta");
					if (delta == null) {
						return;
					}
					if ("text_delta".equals(delta.optString("type"))) {
						String piece = delta.optString("text", "");
						if (!piece.isEmpty()) {
							textInMessage = true;
							events.onText(piece);
						}
					} else if ("thinking_delta".equals(delta.optString("type"))) {
						String piece = delta.optString("thinking", "");
						if (!piece.isEmpty()) {
							events.onReasoning(piece);
						}
					}
				}
				default -> {
				}
				}
			}
			case "result" -> {
				if (line.optBoolean("is_error", false)) {
					error = "Claude Code reported an error: " + line.optString("result", line.optString("subtype"));
				} else {
					finalText = line.optString("result", null);
				}
			}
			default -> {
			}
			}
		}
	}
}
