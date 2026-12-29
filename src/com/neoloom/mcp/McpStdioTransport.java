package com.neoloom.mcp;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

import org.json.JSONObject;

import com.loom.CliChatUtil;

/** A private child for one agent turn. Serialize exchanges so a reply always goes to its caller. */
final class McpStdioTransport implements McpClient.Transport {
	private final Process process;
	private final BufferedInputStream input;
	private final OutputStream output;
	private final ReentrantLock exchange = new ReentrantLock();

	McpStdioTransport(McpServerConfig.Stdio config) throws IOException {
		String command = config.command();
		if (new File(command).getParent() == null) command = CliChatUtil.resolveExecutable(command, null);
		List<String> argv = new ArrayList<>();
		argv.add(command);
		argv.addAll(config.args());
		ProcessBuilder builder = new ProcessBuilder(argv).redirectError(ProcessBuilder.Redirect.DISCARD);
		if (!config.cwd().isEmpty()) builder.directory(new File(config.cwd()));
		// Desktop launches often have a minimal PATH. Let scripts find a sibling interpreter.
		Map<String, String> env = builder.environment();
		if (new File(command).isAbsolute())
			env.put("PATH", new File(command).getParent() + File.pathSeparator + env.getOrDefault("PATH", ""));
		env.putAll(McpServerConfig.resolve(config.env()));
		process = builder.start();
		input = new BufferedInputStream(process.getInputStream());
		output = process.getOutputStream();
	}

	@Override
	public JSONObject send(JSONObject message, String version, Duration timeout) throws IOException, InterruptedException {
		exchange.lockInterruptibly();
		try {
			write(message);
			if (!message.has("id")) return null;
			long id = message.getLong("id");
			while (true) {
				String line = McpClient.readLine(input);
				if (line == null) throw new IOException("Server closed stdout. Check the command and arguments.");
				if (line.isBlank()) continue;
				JSONObject reply = new JSONObject(line);
				if (!reply.has("id")) continue; // Notification.
				if (reply.has("method")) {
					write("ping".equals(reply.getString("method"))
							? new JSONObject().put("jsonrpc", "2.0").put("id", reply.get("id")).put("result", new JSONObject())
							: McpServer.errorBody(reply.get("id"), McpServer.METHOD_NOT_FOUND, "Unsupported request", null));
				} else if (reply.optLong("id", -1) == id) {
					return reply;
				}
			}
		} finally {
			exchange.unlock();
		}
	}

	private void write(JSONObject message) throws IOException {
		output.write((message.toString() + "\n").getBytes(StandardCharsets.UTF_8));
		output.flush();
	}

	@Override
	public void close() {
		// Never wait for a pipe lock on the UI thread. A launcher may have spawned the real server.
		List<ProcessHandle> children = process.descendants().toList();
		Thread.startVirtualThread(() -> {
			// EOF lets a server shut itself down cleanly between calls. Never wait on a stuck write.
			if (exchange.tryLock()) {
				try {
					output.close();
				} catch (IOException ignored) {
					// Already closed.
				} finally {
					exchange.unlock();
				}
			}
			try {
				if (process.isAlive()) process.waitFor(250, java.util.concurrent.TimeUnit.MILLISECONDS);
				for (ProcessHandle child : children) if (child.isAlive()) child.destroy();
				if (process.isAlive()) process.toHandle().destroy();
				Thread.sleep(500);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			for (ProcessHandle child : children) if (child.isAlive()) child.destroyForcibly();
			if (process.isAlive()) process.toHandle().destroyForcibly();
			try {
				input.close();
				output.close();
			} catch (IOException ignored) {
				// Process already exited.
			}
		});
	}
}
