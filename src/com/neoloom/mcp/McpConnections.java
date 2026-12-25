package com.neoloom.mcp;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;

/** Connections are private to one agent run (or one Settings test), including child processes. */
public final class McpConnections implements AutoCloseable {
	private static final Duration TOOL_TIMEOUT = Duration.ofMinutes(15);
	private final ExecutorService discovery = Executors.newVirtualThreadPerTaskExecutor();
	private final Set<McpClient> clients = ConcurrentHashMap.newKeySet();

	private record Discovered(List<Tool> tools, String prompt) {}

	/** Probe in parallel, but publish in settings order so aliases are deterministic. */
	String publish(List<McpServerConfig> configs, Map<String, Tool> tools, Set<String> taken,
			Function<String, Path> resources, Function<String, Path> folder, Consumer<String> warning)
			throws InterruptedException {
		List<McpServerConfig> enabled = configs.stream().filter(McpServerConfig::enabled).toList();
		List<Callable<Discovered>> tasks = new ArrayList<>();
		for (var config : enabled) tasks.add(() -> discover(config, resources, folder));
		var results = discovery.invokeAll(tasks, 15, TimeUnit.SECONDS);
		if (discovery.isShutdown()) return "";
		StringBuilder prompt = new StringBuilder();
		for (int i = 0; i < results.size(); i++) {
			String name = enabled.get(i).name();
			try {
				Discovered server = results.get(i).get();
				for (Tool tool : server.tools()) {
					String alias = uniqueName(tool.name(), taken);
					tools.put(alias, new Tool(alias, tool.title(), tool.description(), tool.inputSchema(),
							tool.annotations(), tool.handler(), tool.available()));
				}
				prompt.append(server.prompt());
			} catch (ExecutionException e) {
				warning.accept("MCP server " + name + " unavailable. " + problem(e.getCause()));
			} catch (CancellationException e) {
				warning.accept("MCP server " + name + " timed out.");
			}
		}
		return prompt.toString();
	}

	private Discovered discover(McpServerConfig config, Function<String, Path> resources,
			Function<String, Path> folder) throws Exception {
		if (config.connection() instanceof McpServerConfig.Blender blender) {
			BlenderBridge bridge = blender.bridge();
			return new Discovered(new BlenderMcpTools(bridge, resources, folder).tools(),
					BlenderMcpTools.prompt(bridge.isListening(), bridge.address()));
		}

		McpClient client = McpClient.open(config.connection());
		clients.add(client);
		try {
			if (discovery.isShutdown() || Thread.interrupted()) throw new InterruptedException();
			List<Tool> tools = new ArrayList<>();
			for (McpClient.ToolInfo tool : client.listTools()) {
				String alias = config.name() + "__" + tool.name().replaceAll("[^a-zA-Z0-9_-]", "_");
				tools.add(new Tool(alias, tool.title(), "[" + config.name() + "] " + tool.description(),
						tool.inputSchema(), tool.annotations(), (arguments, context) -> ToolResult.forwarded(
								client.callRaw(tool.name(), arguments, TOOL_TIMEOUT))));
			}
			return new Discovered(tools, tools.isEmpty() ? "" : "\n\nThe user enabled MCP server "
					+ config.name() + ". Its tools start with " + config.name() + "__.");
		} catch (Exception failure) {
			clients.remove(client);
			client.close();
			throw failure;
		}
	}

	private static String uniqueName(String name, Set<String> taken) {
		String suffix = "";
		for (int n = 2; ; n++) {
			String candidate = name.substring(0, Math.min(name.length(), 64 - suffix.length())) + suffix;
			if (taken.add(candidate.toLowerCase(Locale.ROOT))) return candidate;
			suffix = "_" + n;
		}
	}

	/** Explicit user action. Never start a process just to paint Settings or validate the form. */
	public String test(McpServerConfig config) throws Exception {
		if (config.connection() instanceof McpServerConfig.Blender blender) {
			BlenderBridge.Status status = blender.bridge().status(5);
			if (!status.ready()) throw new IOException(status.detail());
			return "Connected to Blender " + status.version();
		}
		var result = discovery.submit(() -> discover(config, token -> null, token -> null));
		try {
			int count = result.get(15, TimeUnit.SECONDS).tools().size();
			return "Connected · " + count + (count == 1 ? " tool" : " tools");
		} catch (ExecutionException e) {
			throw new IOException(problem(e.getCause()));
		} catch (java.util.concurrent.TimeoutException e) {
			result.cancel(true);
			throw new IOException("Server timed out.");
		}
	}

	private static String problem(Throwable error) {
		if (error instanceof ConnectException) return "Connection refused. Check the endpoint.";
		if (error instanceof HttpTimeoutException) return "Connection timed out.";
		if (error instanceof IllegalArgumentException || error instanceof IOException) {
			String message = error.getMessage();
			if (message != null && !message.isBlank()) return McpAgent.preview(message, 160);
		}
		return "Check the configuration and server response.";
	}

	@Override
	public void close() {
		discovery.shutdownNow();
		clients.forEach(McpClient::close);
	}
}
