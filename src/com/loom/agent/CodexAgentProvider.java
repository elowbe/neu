package com.loom.agent;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.json.JSONObject;

import com.jinteractive.gui.neo.chat.ChatMedia;
import com.loom.CliChatUtil;
import com.loom.agent.stats.CliUsage;

/**
 * OpenAI models through the locally installed Codex CLI and its ChatGPT/OpenAI login.
 * Runs in a read-only sandbox with the user's config ignored, so only the graph's
 * tools (served by {@link AgentToolServer}) are attached.
 */
public final class CodexAgentProvider implements AgentProvider {

	private static final String TOKEN_ENV = "LOOM_AGENT_MCP_TOKEN";
	private static final int TOOL_TIMEOUT_SECONDS = 1800;

	private final CliProcess process = new CliProcess();
	private volatile boolean cancelled;

	@Override
	public void cancel() {
		cancelled = true;
		process.cancel();
	}

	@Override
	public String run(AgentRequest request, AgentEvents events) throws Exception {
		String executable = CliChatUtil.resolveExecutable("codex", "CODEX_CLI_PATH");
		Path workDir = Files.createTempDirectory("loom-agent-codex-");
		AgentToolServer server = request.tools().isEmpty() ? null : AgentToolServer.shared();
		String token = server == null ? null : server.register(request.tools(), events);
		try {
			Path lastMessage = workDir.resolve("last-message.txt");
			List<String> command = new ArrayList<>();
			command.add(executable);
			command.add("exec");
			command.add("--json");
			command.add("--skip-git-repo-check");
			command.add("--ephemeral");
			command.add("--color");
			command.add("never");
			command.add("--sandbox");
			command.add("read-only");
			// Keeps the user's other MCP servers out of the run; auth still comes from CODEX_HOME.
			command.add("--ignore-user-config");
			// --image takes several values, so another option must follow before the "-".
			for (String source : AgentTranscript.imageSources(request.userMessage())) {
				String path = localImage(source);
				if (path != null) {
					command.add("--image");
					command.add(path);
				}
			}
			command.add("--model");
			command.add(CliChatUtil.normalizeCodexModel(request.model()));
			String effort = AgentProviderType.OPENAI.normalizeEffort(request.effort());
			if (effort != null) {
				command.add("-c");
				command.add("model_reasoning_effort=\"" + effort + "\"");
			}
			if (server != null) {
				String prefix = "mcp_servers." + AgentToolServer.SERVER_NAME + ".";
				command.add("-c");
				command.add(prefix + "url=\"" + server.endpoint() + "\"");
				command.add("-c");
				command.add(prefix + "bearer_token_env_var=\"" + TOKEN_ENV + "\"");
				command.add("-c");
				command.add(prefix + "tool_timeout_sec=" + TOOL_TIMEOUT_SECONDS);
				command.add("-c");
				command.add(prefix + "startup_timeout_sec=30");
				// exec mode cannot prompt, so without this every MCP call is refused.
				command.add("-c");
				command.add(prefix + "default_tools_approval_mode=\"approve\"");
			}
			command.add("--output-last-message");
			command.add(lastMessage.toString());
			command.add("-");

			// Codex has no system prompt flag, so it goes in front of the request.
			String stdin = request.systemPrompt() + "\n\n" + AgentTranscript.render(request.history())
					+ AgentTranscript.userText(request.userMessage());
			Parser parser = new Parser(events);
			CliProcess.Result result = process.run(command, token == null ? Map.of() : Map.of(TOKEN_ENV, token), stdin,
					workDir, CliUsage.codex(request.model(), parser::accept),
					() -> cancelled || events.isCancelled());
			String finalText = Files.isRegularFile(lastMessage)
					? Files.readString(lastMessage, StandardCharsets.UTF_8).trim()
					: "";
			if (parser.error != null && finalText.isBlank()) {
				throw new IOException(parser.error);
			}
			if (finalText.isBlank() && result.exitCode() != 0) {
				throw new IOException(
						"codex CLI exited with " + result.exitCode() + ": " + CliProcess.firstLine(result.stderr()));
			}
			return finalText.isBlank() ? null : finalText;
		} finally {
			if (server != null) {
				server.unregister(token);
			}
			CliProcess.deleteTree(workDir);
		}
	}

	private static String localImage(String source) {
		try {
			if (ChatMedia.isDataUrl(source)) {
				return AgentMedia.saveBase64(source, null);
			}
			File file = ChatMedia.toLocalFile(source);
			return file != null && file.isFile() ? file.getAbsolutePath() : null;
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	/** Reads {@code codex exec --json}. Codex reports whole items, not deltas. */
	static final class Parser {
		private final AgentEvents events;
		private boolean wroteMessage;
		String error;

		Parser(AgentEvents events) {
			this.events = events;
		}

		void accept(JSONObject line) {
			String type = line.optString("type");
			if ("error".equals(type)) {
				error = "Codex reported an error: " + line.optString("message");
				return;
			}
			if ("turn.failed".equals(type)) {
				JSONObject failure = line.optJSONObject("error");
				error = "Codex turn failed: " + (failure == null ? "unknown reason" : failure.optString("message"));
				return;
			}
			if (!"item.completed".equals(type)) {
				return;
			}
			JSONObject item = line.optJSONObject("item");
			if (item == null) {
				return;
			}
			switch (item.optString("type", item.optString("item_type"))) {
			case "agent_message" -> {
				String text = item.optString("text", "");
				if (!text.isBlank()) {
					// A leading break is dropped when the message starts a new bubble.
					events.onText(wroteMessage ? "\n\n" + text : text);
					wroteMessage = true;
				}
			}
			case "reasoning" -> {
				String text = item.optString("text", "");
				if (!text.isBlank()) {
					events.onReasoning(text + "\n\n");
				}
			}
			default -> {
			}
			}
		}
	}
}
