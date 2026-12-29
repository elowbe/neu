package com.neoloom.mcp;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.json.JSONObject;

import com.jinteractive.main.Env;
import com.loom.CliChatUtil;
import com.loom.agent.stats.CliUsage;

/**
 * Runs the locally installed Claude Code or Codex CLI as an agent with Neu's
 * MCP server attached. Like {@link CliChatUtil}, it relies on the CLI's own
 * logged-in session and strips API keys from the child environment.
 * <p>
 * Claude gets no built-in tools and
 * an allow-list of {@code mcp__neu}; Codex runs in a read-only sandbox with
 * the user's config ignored. Astra 6.3 can use Codex Video Understanding.
 */
public final class CliMcpAgent implements McpAgent {

	public enum Cli {
		CLAUDE, CODEX
	}

	static final String SERVER_NAME = "neu";
	static final String TOKEN_ENV = "NEU_MCP_TOKEN";
	/** MCP tool calls may run a whole graph, so give them well past the default. */
	private static final int TOOL_TIMEOUT_SECONDS = 1000;

	private final Cli cli;
	private volatile Process process;

	public CliMcpAgent(Cli cli) {
		this.cli = cli;
	}

	@Override
	public void cancel() {
		Process running = process;
		if (running != null) {
			// Both CLIs spawn helpers; take the whole tree down.
			running.descendants().forEach(ProcessHandle::destroyForcibly);
			running.destroyForcibly();
		}
	}

	@Override
	public String run(Request request, Listener listener) throws Exception {
		Path workDir = Files.createTempDirectory("neu-mcp-agent-");
		try {
			return cli == Cli.CLAUDE ? runClaude(request, listener, workDir) : runCodex(request, listener, workDir);
		} finally {
			deleteTree(workDir);
		}
	}

	// ------------------------------------------------------------------
	// Claude Code
	// ------------------------------------------------------------------

	private String runClaude(Request request, Listener listener, Path workDir) throws Exception {
		String executable = CliChatUtil.resolveExecutable("claude", "CLAUDE_CLI_PATH");
		Path mcpConfig = privateFile(workDir, "mcp.json", claudeMcpConfig(request).toString());
		Path systemFile = privateFile(workDir, "system.txt", request.systemPrompt());

		List<String> command = new ArrayList<>();
		command.add(executable);
		command.add("--print");
		command.add("--model");
		command.add(CliChatUtil.normalizeClaudeModel(request.model()));
		String effort = CliChatUtil.normalizeClaudeReasoningEffort(request.reasoningEffort());
		if (effort != null) {
			command.add("--effort");
			command.add(effort);
		}
		command.add("--output-format");
		command.add("stream-json");
		command.add("--include-partial-messages");
		command.add("--verbose");
		command.add("--no-session-persistence");
		command.add("--disable-slash-commands");
		command.add("--strict-mcp-config");
		command.add("--mcp-config");
		command.add(mcpConfig.toString());
		command.add("--allowedTools");
		command.add("mcp__" + SERVER_NAME);
		command.add("--system-prompt-file");
		command.add(systemFile.toString());
		// Variadic, so last: no built-in tools, only Neu's MCP tools remain.
		command.add("--tools");
		command.add("");

		Map<String, String> env = new java.util.HashMap<>(CliChatUtil.claudeEnvironment(request.claudeConfigDir()));
		env.put("MCP_TOOL_TIMEOUT", String.valueOf(TOOL_TIMEOUT_SECONDS * 1000L));
		env.put("MCP_TIMEOUT", "30000");
		// Tool results may carry many images and outputs; Claude Code's default
		// 25k-token cap would cut them short. A user's own setting still wins.
		if (System.getenv("MAX_MCP_OUTPUT_TOKENS") == null) {
			env.putIfAbsent("MAX_MCP_OUTPUT_TOKENS", "200000");
		}
		ClaudeParser parser = new ClaudeParser(listener);
		Result result = run(command, request, env, workDir,
				CliUsage.claude(request.model(), request.claudeConfigDir(), parser::accept));
		if (parser.error != null) {
			throw new IOException(parser.error);
		}
		if (parser.finalText != null) {
			return parser.finalText;
		}
		if (result.exitCode != 0) {
			throw new IOException("claude CLI exited with " + result.exitCode + ": " + firstLine(result.stderr));
		}
		return parser.text.toString();
	}

	static JSONObject claudeMcpConfig(Request request) {
		JSONObject server = new JSONObject().put("type", "http").put("url", request.endpoint()).put("headers",
				new JSONObject().put("Authorization", "Bearer " + request.token()));
		return new JSONObject().put("mcpServers", new JSONObject().put(SERVER_NAME, server));
	}

	/** Reads {@code claude --output-format stream-json}. */
	static final class ClaudeParser {
		private final Listener listener;
		final StringBuilder text = new StringBuilder();
		String finalText;
		String error;
		private final Map<String, String> toolNamesById = new java.util.HashMap<>();

		ClaudeParser(Listener listener) {
			this.listener = listener;
		}

		void accept(JSONObject line) {
			switch (line.optString("type")) {
			case "system" -> {
				if ("init".equals(line.optString("subtype"))) {
					var servers = line.optJSONArray("mcp_servers");
					for (int i = 0; servers != null && i < servers.length(); i++) {
						JSONObject server = servers.optJSONObject(i);
						if (server != null && SERVER_NAME.equals(server.optString("name"))
								&& !"connected".equals(server.optString("status"))) {
							error = "Claude Code could not connect to Neu's MCP server (status: "
									+ server.optString("status") + ").";
						}
					}
				}
			}
			case "stream_event" -> {
				JSONObject event = line.optJSONObject("event");
				if (event != null && "content_block_delta".equals(event.optString("type"))) {
					JSONObject delta = event.optJSONObject("delta");
					if (delta != null && "text_delta".equals(delta.optString("type"))) {
						String piece = delta.optString("text", "");
						text.append(piece);
						listener.onText(piece);
					} else if (delta != null && "thinking_delta".equals(delta.optString("type"))) {
						listener.onThinking(delta.optString("thinking", ""));
					}
				} else if (event != null && "content_block_stop".equals(event.optString("type"))) {
					// Separate consecutive text blocks around tool calls.
					if (text.length() > 0 && text.charAt(text.length() - 1) != '\n') {
						text.append('\n');
						listener.onText("\n");
					}
				}
			}
			case "assistant" -> {
				JSONObject message = line.optJSONObject("message");
				var content = message == null ? null : message.optJSONArray("content");
				for (int i = 0; content != null && i < content.length(); i++) {
					JSONObject block = content.optJSONObject(i);
					if (block != null && "tool_use".equals(block.optString("type"))) {
						String name = toolName(block.optString("name"));
						toolNamesById.put(block.optString("id"), name);
						listener.onToolStart(block.optString("id"), name, block.optJSONObject("input"));
					}
				}
			}
			case "user" -> {
				JSONObject message = line.optJSONObject("message");
				var content = message == null ? null : message.optJSONArray("content");
				for (int i = 0; content != null && i < content.length(); i++) {
					JSONObject block = content.optJSONObject(i);
					if (block != null && "tool_result".equals(block.optString("type"))) {
						String name = toolNamesById.getOrDefault(block.optString("tool_use_id"), "tool");
						listener.onToolEnd(block.optString("tool_use_id"), name, block.optBoolean("is_error", false),
								toolResultText(block.opt("content")), toolMedia(block.opt("content")));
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

		private static String toolName(String name) {
			String prefix = "mcp__" + SERVER_NAME + "__";
			return name.startsWith(prefix) ? name.substring(prefix.length()) : name;
		}

		static List<String> toolMedia(Object content) {
			List<String> media = new ArrayList<>();
			if (content instanceof org.json.JSONArray blocks) {
				for (Object item : blocks) {
					if (!(item instanceof JSONObject block)) continue;
					JSONObject source = block.optJSONObject("source");
					if (source == null) source = block;
					String mime = source.optString("mimeType", source.optString("mime_type", source.optString("media_type")));
					if (mime.isBlank() && "image".equals(block.optString("type"))) mime = "image/png";
					String data = source.optString("data");
					if (!data.isBlank() && mime.matches("(image|audio|video)/[a-zA-Z0-9.+-]+")) {
						media.add("data:" + mime + ";base64," + data);
					}
				}
			}
			return media;
		}

		private static String toolResultText(Object content) {
			if (content instanceof org.json.JSONArray blocks) {
				StringBuilder out = new StringBuilder();
				for (int i = 0; i < blocks.length(); i++) {
					JSONObject block = blocks.optJSONObject(i);
					if (block != null) {
						if (out.length() > 0 && block.has("text")) out.append('\n');
						out.append(block.optString("text"));
					}
				}
				return out.toString();
			}
			return content == null ? "" : content.toString();
		}
	}

	// ------------------------------------------------------------------
	// Codex
	// ------------------------------------------------------------------

	private String runCodex(Request request, Listener listener, Path workDir) throws Exception {
		String executable = CliChatUtil.resolveExecutable("codex", "CODEX_CLI_PATH");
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
		// Keeps the user's other MCP servers out of the run; auth still comes from
		// CODEX_HOME.
		command.add("--ignore-user-config");
		// Attached to the prompt directly. --image takes several values, so an
		// option has to follow it before the "-" that reads the prompt from stdin.
		for (Path image : request.images()) {
			command.add("--image");
			command.add(image.toString());
		}
		CliChatUtil.addCodexChatOptions(command, request.model(), request.reasoningEffort());
		if (request.scoped()) {
			// Keep provider-side execution and connectors outside a restricted MCP task.
			command.addAll(List.of("--disable", "shell_tool", "--disable", "unified_exec",
					"--disable", "apps", "--disable", "plugins", "--disable", "view_image",
					"--disable", "image_generation", "-c", "web_search=\"disabled\""));
		} else if (NeuMcpAgentService.usesCodexVideo(request.model())) {
			// exec has no --video. The connector uploads the original file and gives
			// video_view a server-side reference, including on follow-up turns.
			command.addAll(List.of("--enable", "apps",
					"-c", "plugins.\"video-tool@openai-curated-remote\".enabled=true",
					"-c", "apps.connector_openai_video_tool.enabled=true",
					"-c", "apps.connector_openai_video_tool.default_tools_approval_mode=\"approve\""));
		}
		String prefix = "mcp_servers." + SERVER_NAME + ".";
		command.add("-c");
		command.add(prefix + "url=\"" + request.endpoint() + "\"");
		command.add("-c");
		command.add(prefix + "bearer_token_env_var=\"" + TOKEN_ENV + "\"");
		command.add("-c");
		command.add(prefix + "tool_timeout_sec=" + TOOL_TIMEOUT_SECONDS);
		command.add("-c");
		command.add(prefix + "startup_timeout_sec=30");
		// exec mode cannot prompt, so without this every MCP call is refused.
		command.add("-c");
		command.add(prefix + "default_tools_approval_mode=\"approve\"");
		command.add("--output-last-message");
		command.add(lastMessage.toString());
		command.add("-");

		CodexParser parser = new CodexParser(listener);
		Result result = run(command, request, Map.of(TOKEN_ENV, request.token()), workDir,
				CliUsage.codex(request.model(), parser::accept));
		String finalText = Files.isRegularFile(lastMessage)
				? Files.readString(lastMessage, StandardCharsets.UTF_8).trim()
				: "";
		if (parser.error != null && finalText.isBlank()) {
			throw new IOException(parser.error);
		}
		if (finalText.isBlank()) {
			finalText = parser.lastMessage == null ? "" : parser.lastMessage;
		}
		if (finalText.isBlank() && result.exitCode != 0) {
			throw new IOException("codex CLI exited with " + result.exitCode + ": " + firstLine(result.stderr));
		}
		parser.verifyUploads(request.videos());
		return finalText;
	}

	/** Reads {@code codex exec --json}. Codex reports whole items, not deltas. */
	static final class CodexParser {
		private final Listener listener;
		String lastMessage;
		String error;

		private final List<Path> uploaded = new ArrayList<>();

		void verifyUploads(List<Path> videos) throws IOException {
			for (Path video : videos) {
				if (!uploaded.contains(video.normalize())) {
					throw new IOException("Codex did not confirm a full upload of " + video
							+ ". Check Video Understanding access and the video format. Neu did not sample frames.");
				}
			}
		}

		CodexParser(Listener listener) {
			this.listener = listener;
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
			JSONObject item = line.optJSONObject("item");
			if (item == null) {
				return;
			}
			String itemType = item.optString("type", item.optString("item_type"));
			boolean started = "item.started".equals(type);
			boolean completed = "item.completed".equals(type);
			switch (itemType) {
			case "reasoning" -> {
				if (completed) {
					listener.onThinking(item.optString("text", "") + "\n");
				}
			}
			case "agent_message" -> {
				if (completed) {
					lastMessage = item.optString("text", "");
					listener.onText(lastMessage + "\n");
				}
			}
			case "mcp_tool_call" -> {
				String tool = item.optString("tool");
				if (started) {
					listener.onToolStart(item.optString("id"), tool, item.opt("arguments"));
				} else if (completed) {
					JSONObject failure = item.optJSONObject("error");
					JSONObject result = item.optJSONObject("result");
					boolean isError = failure != null || "failed".equals(item.optString("status"))
							|| (result != null && result.optBoolean("is_error", result.optBoolean("isError", false)));
					String preview = failure != null ? failure.optString("message")
							: result == null ? "" : ClaudeParser.toolResultText(result.opt("content"));
					if (!isError && "codex_apps".equals(item.optString("server"))
							&& "video_understanding.get_metadata".equals(tool) && result != null) {
						JSONObject metadata = result.optJSONObject("structured_content");
						JSONObject args = item.optJSONObject("arguments");
						if (metadata != null && !metadata.optString("source_ref").isBlank()
								&& args != null && !args.optString("path").isBlank()) {
							uploaded.add(Path.of(args.getString("path")).normalize());
						}
					}
					if (result != null && preview.isBlank()) {
						preview = result.optString("structured_content", result.optString("structuredContent"));
					}
					listener.onToolEnd(item.optString("id"), tool, isError, preview,
							result == null ? List.of() : ClaudeParser.toolMedia(result.opt("content")));
				}
			}
			case "command_execution" -> {
				if (started) {
					listener.onToolStart(item.optString("id"), "shell", item.optString("command"));
				} else if (completed) {
					int exit = item.optInt("exit_code", 0);
					boolean failed = exit != 0 || "failed".equals(item.optString("status"));
					String output = item.optString("aggregated_output");
					listener.onToolEnd(item.optString("id"), "shell", failed, output.isBlank() ? "Exit code " + exit : output, List.of());
				}
			}
			case "error" -> {
				if (completed) {
					listener.onStatus(item.optString("message"));
				}
			}
			default -> {
			}
			}
		}
	}

	// ------------------------------------------------------------------
	// Process plumbing
	// ------------------------------------------------------------------

	private record Result(int exitCode, String stderr) {
	}

	private Result run(List<String> command, Request request, Map<String, String> extraEnv, Path workDir,
			java.util.function.Consumer<JSONObject> onLine) throws Exception {
		String stdin = cli == Cli.CODEX
				// Codex has no system prompt flag, so it goes in front of the request.
				? request.systemPrompt() + "\n\n" + request.prompt()
				: request.prompt();

		ProcessBuilder builder = new ProcessBuilder(command);
		builder.directory(workDir.toFile());
		Map<String, String> environment = builder.environment();
		// Force the CLI onto its logged-in session instead of an inherited key.
		environment.remove("ANTHROPIC_API_KEY");
		environment.remove("ANTHROPIC_AUTH_TOKEN");
		environment.remove("CLAUDE_API_KEY");
		environment.remove("OPENAI_API_KEY");
		environment.putAll(extraEnv);
		// npm launchers use /usr/bin/env node; desktop launches have a thin PATH.
		File parent = new File(command.get(0)).getAbsoluteFile().getParentFile();
		environment.put("PATH", parent.getAbsolutePath() + File.pathSeparator + environment.getOrDefault("PATH", ""));

		if (request.cancelled().getAsBoolean()) {
			throw new StoppedException();
		}
		Process started = builder.start();
		process = started;

		Thread stdinPump = new Thread(() -> {
			try (Writer writer = new OutputStreamWriter(started.getOutputStream(), StandardCharsets.UTF_8)) {
				writer.write(stdin);
			} catch (IOException ignored) {
				// The process closed its input; the exit code tells the story.
			}
		}, "mcp-agent-stdin");
		stdinPump.setDaemon(true);
		stdinPump.start();

		StringBuilder stderr = new StringBuilder();
		Thread stderrPump = new Thread(() -> drain(started.getErrorStream(), stderr), "mcp-agent-stderr");
		stderrPump.setDaemon(true);
		stderrPump.start();

		long timeoutSeconds = timeoutSeconds();
		AtomicBoolean timedOut = new AtomicBoolean(false);
		Thread watchdog = new Thread(() -> {
			long start = System.nanoTime();
			long timeoutNanos = TimeUnit.SECONDS.toNanos(timeoutSeconds);
			try {
				while (started.isAlive()) {
					if (request.cancelled().getAsBoolean()) {
						cancel();
						return;
					}
					if (timeoutNanos > 0 && System.nanoTime() - start >= timeoutNanos) {
						timedOut.set(true);
						cancel();
						return;
					}
					Thread.sleep(200);
				}
			} catch (InterruptedException ignored) {
				// Finished first.
			}
		}, "mcp-agent-watchdog");
		watchdog.setDaemon(true);
		watchdog.start();

		RuntimeException listenerFailure = null;
		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(started.getInputStream(), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				String trimmed = line.trim();
				if (trimmed.isEmpty() || trimmed.charAt(0) != '{') {
					continue;
				}
				JSONObject parsed;
				try {
					parsed = new JSONObject(trimmed);
				} catch (RuntimeException e) {
					continue;
				}
				try {
					onLine.accept(parsed);
				} catch (RuntimeException e) {
					// Keep draining so the CLI can exit, then report.
					listenerFailure = e;
				}
			}
		} finally {
			started.waitFor();
			watchdog.interrupt();
			stderrPump.join(2000);
			process = null;
		}

		if (request.cancelled().getAsBoolean()) {
			throw new StoppedException();
		}
		if (timedOut.get()) {
			throw new IOException(new File(command.get(0)).getName() + " timed out after " + timeoutSeconds + "s");
		}
		if (listenerFailure != null) {
			throw listenerFailure;
		}
		return new Result(started.exitValue(), stderr.toString());
	}

	/** Agent runs are unlimited unless a positive timeout is explicitly configured. */
	private static long timeoutSeconds() {
		String configured = Env.get("NEU_MCP_AGENT_TIMEOUT_SECONDS");
		if (configured != null && !configured.isBlank()) {
			try {
				return Long.parseLong(configured.trim());
			} catch (NumberFormatException ignored) {
				// Ignore invalid overrides.
			}
		}
		return 0;
	}

	/** Writes a file only the current user can read: it may hold the bearer token. */
	private static Path privateFile(Path dir, String name, String content) throws IOException {
		Path file = dir.resolve(name);
		Files.writeString(file, content == null ? "" : content, StandardCharsets.UTF_8);
		try {
			Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
		} catch (UnsupportedOperationException ignored) {
			// Windows: the temp directory is already per-user.
		}
		return file;
	}

	private static void drain(InputStream stream, StringBuilder into) {
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				synchronized (into) {
					into.append(line).append('\n');
				}
			}
		} catch (IOException ignored) {
			// The process died; what was captured is enough.
		}
	}

	private static String firstLine(String text) {
		if (text == null || text.isBlank()) {
			return "no output";
		}
		String trimmed = text.trim();
		int newline = trimmed.indexOf('\n');
		return newline < 0 ? trimmed : trimmed.substring(0, newline);
	}

	private static void deleteTree(Path root) {
		if (root == null || !Files.exists(root)) {
			return;
		}
		try (var paths = Files.walk(root)) {
			paths.sorted((a, b) -> Integer.compare(b.getNameCount(), a.getNameCount())).forEach(path -> {
				try {
					Files.deleteIfExists(path);
				} catch (IOException ignored) {
					// Best effort.
				}
			});
		} catch (IOException ignored) {
			// Best effort.
		}
	}
}
