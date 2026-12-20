package com.loom.agent;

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
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.json.JSONObject;

import com.jinteractive.main.Env;

/**
 * Runs a CLI that prints JSON lines, feeding it stdin and handing each parsed line to
 * a callback. API keys are stripped from the child environment so the Claude Code and
 * Codex CLIs use their own logged-in sessions.
 */
final class CliProcess {

	private static final long DEFAULT_TIMEOUT_SECONDS = 1800;

	record Result(int exitCode, String stderr) {
	}

	private volatile Process process;

	void cancel() {
		Process running = process;
		if (running != null) {
			// Both CLIs spawn helpers; take the whole tree down.
			running.descendants().forEach(ProcessHandle::destroyForcibly);
			running.destroyForcibly();
		}
	}

	Result run(List<String> command, Map<String, String> extraEnv, String stdin, Path workDir,
			Consumer<JSONObject> onLine, BooleanSupplier cancelled) throws Exception {
		ProcessBuilder builder = new ProcessBuilder(command);
		builder.directory(workDir.toFile());
		Map<String, String> environment = builder.environment();
		environment.remove("ANTHROPIC_API_KEY");
		environment.remove("ANTHROPIC_AUTH_TOKEN");
		environment.remove("CLAUDE_API_KEY");
		environment.remove("OPENAI_API_KEY");
		environment.putAll(extraEnv);
		// npm launchers use /usr/bin/env node; desktop launches have a thin PATH.
		File parent = new File(command.get(0)).getAbsoluteFile().getParentFile();
		environment.put("PATH", parent.getAbsolutePath() + File.pathSeparator + environment.getOrDefault("PATH", ""));

		if (cancelled.getAsBoolean()) {
			throw new AgentProvider.CancelledException();
		}
		Process started = builder.start();
		process = started;

		Thread stdinPump = Thread.ofVirtual().start(() -> {
			try (Writer writer = new OutputStreamWriter(started.getOutputStream(), StandardCharsets.UTF_8)) {
				writer.write(stdin == null ? "" : stdin);
			} catch (IOException ignored) {
				// The process closed its input; the exit code tells the story.
			}
		});
		StringBuilder stderr = new StringBuilder();
		Thread stderrPump = Thread.ofVirtual().start(() -> drain(started.getErrorStream(), stderr));

		long timeoutSeconds = timeoutSeconds();
		AtomicBoolean timedOut = new AtomicBoolean();
		Thread watchdog = Thread.ofVirtual().start(() -> {
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
			try {
				while (started.isAlive()) {
					if (cancelled.getAsBoolean()) {
						cancel();
						return;
					}
					if (System.nanoTime() > deadline) {
						timedOut.set(true);
						cancel();
						return;
					}
					Thread.sleep(200);
				}
			} catch (InterruptedException ignored) {
				// Finished first.
			}
		});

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
			stdinPump.join(2000);
			stderrPump.join(2000);
			process = null;
		}

		if (cancelled.getAsBoolean()) {
			throw new AgentProvider.CancelledException();
		}
		if (timedOut.get()) {
			throw new IOException(new File(command.get(0)).getName() + " timed out after " + timeoutSeconds + "s");
		}
		if (listenerFailure != null) {
			throw listenerFailure;
		}
		return new Result(started.exitValue(), stderr.toString());
	}

	private static long timeoutSeconds() {
		String configured = Env.get("LOOM_AGENT_TIMEOUT_SECONDS");
		if (configured != null && !configured.isBlank()) {
			try {
				return Long.parseLong(configured.trim());
			} catch (NumberFormatException ignored) {
				// Use the default.
			}
		}
		return DEFAULT_TIMEOUT_SECONDS;
	}

	/** Writes a file only the current user can read: it may hold a bearer token. */
	static Path privateFile(Path dir, String name, String content) throws IOException {
		Path file = dir.resolve(name);
		Files.writeString(file, content == null ? "" : content, StandardCharsets.UTF_8);
		try {
			Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
		} catch (UnsupportedOperationException ignored) {
			// Windows: the temp directory is already per-user.
		}
		return file;
	}

	static void deleteTree(Path root) {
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

	static String firstLine(String text) {
		if (text == null || text.isBlank()) {
			return "no output";
		}
		String trimmed = text.trim();
		int newline = trimmed.indexOf('\n');
		return newline < 0 ? trimmed : trimmed.substring(0, newline);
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
}
