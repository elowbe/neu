package com.neoloom.mcp;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.Env;
import com.loom.agent.stats.AgentStats;
import com.neoloom.main.NeuFiles;

/** A user-level agent server. Keep environment references unresolved until connection time. */
public record McpServerConfig(String name, boolean enabled, Connection connection) {
	public static final String SETTINGS_KEY = "mcp_servers";
	private static final Pattern VARIABLE = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");
	private static final Set<String> RESERVED = Set.of("accept", "content-type", "mcp-session-id",
			"mcp-protocol-version", "mcp-name", "mcp-method");

	public sealed interface Connection permits Blender, ComfyUI, Http, Stdio {}

	public AgentStats.Source usageSource() {
		if (connection instanceof ComfyUI) return AgentStats.Source.builtInServer("ComfyUI");
		if (connection instanceof Blender) return AgentStats.Source.builtInServer("Blender");
		return AgentStats.Source.server(name);
	}

	/** Shares the editor's ComfyUI endpoint. */
	public record ComfyUI() implements Connection {}

	/** Blank host or port inherits the corresponding BLENDER_MCP_* setting. */
	public record Blender(String host, String port) implements Connection {
		public Blender {
			host = host.strip();
			port = port.strip();
			if (host.matches(".*[\\s/].*")) throw new IllegalArgumentException("Enter a host without a URL or path.");
			if (!port.isEmpty() && (!port.matches("[0-9]{1,5}") || Integer.parseInt(port) < 1
					|| Integer.parseInt(port) > 65535)) {
				throw new IllegalArgumentException("Blender port must be between 1 and 65535.");
			}
		}

		BlenderBridge bridge() {
			BlenderBridge defaults = new BlenderBridge();
			return new BlenderBridge(host.isEmpty() ? defaults.host() : host,
					port.isEmpty() ? defaults.port() : Integer.parseInt(port));
		}
	}

	public record Http(String url, Map<String, String> headers) implements Connection {
		public Http {
			url = url.strip();
			try {
				URI uri = URI.create(url);
				if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
						|| uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
						|| uri.getPort() == 0 || uri.getPort() > 65535) throw new IllegalArgumentException();
			} catch (IllegalArgumentException e) {
				throw new IllegalArgumentException("Enter an HTTP or HTTPS endpoint without credentials or a fragment.");
			}
			headers = Map.copyOf(headers);
			validateHeaders(headers);
		}

		static void validateHeaders(Map<String, String> headers) {
			Set<String> names = new HashSet<>();
			for (var header : headers.entrySet()) {
				String key = header.getKey().toLowerCase(Locale.ROOT);
				if (RESERVED.contains(key) || !names.add(key)) {
					throw new IllegalArgumentException("Duplicate or reserved HTTP header.");
				}
				try {
					HttpRequest.newBuilder().header(key, header.getValue());
				} catch (IllegalArgumentException e) {
					throw new IllegalArgumentException("Invalid HTTP header name or value.");
				}
			}
		}
	}

	public record Stdio(String command, List<String> args, String cwd, Map<String, String> env) implements Connection {
		public Stdio {
			command = command.strip();
			cwd = cwd.strip();
			if (command.isEmpty()) throw new IllegalArgumentException("Enter the server executable.");
			args = List.copyOf(args);
			env = Map.copyOf(env);
			for (String key : env.keySet()) {
				if (key.isBlank() || key.contains("=") || key.indexOf(0) >= 0)
					throw new IllegalArgumentException("Invalid environment variable name.");
			}
		}
	}

	public McpServerConfig {
		name = name.strip();
		if (!name.matches("[A-Za-z0-9_-]{1,32}"))
			throw new IllegalArgumentException("Use 1–32 letters, digits, underscores or hyphens for the server name.");
		if (connection instanceof ComfyUI && !name.equalsIgnoreCase("comfyui"))
			throw new IllegalArgumentException("The built-in ComfyUI server must be named comfyui.");
		if (name.equalsIgnoreCase("blender") != (connection instanceof Blender)
				|| name.equalsIgnoreCase("neu"))
			throw new IllegalArgumentException("The names neu and blender are reserved.");
	}

	public JSONObject toJson() {
		JSONObject entry = new JSONObject().put("name", name).put("enabled", enabled);
		return switch (connection) {
		case ComfyUI c -> entry.put("type", "comfyui");
		case Blender b -> entry.put("type", "blender").put("host", b.host()).put("port", b.port());
		case Http h -> entry.put("type", "http").put("url", h.url()).put("headers", h.headers());
		case Stdio s -> entry.put("type", "stdio").put("command", s.command()).put("args", s.args())
				.put("cwd", s.cwd()).put("env", s.env());
		};
	}

	public static List<String> arguments(JSONArray array) {
		List<String> result = new ArrayList<>();
		for (Object item : array) {
			if (!(item instanceof String value))
				throw new IllegalArgumentException("Arguments must be a JSON array of strings.");
			result.add(value);
		}
		return result;
	}

	public static Map<String, String> values(JSONObject object) {
		Map<String, String> result = new LinkedHashMap<>();
		for (String key : object.keySet()) {
			if (!(object.get(key) instanceof String value))
				throw new IllegalArgumentException("Use a JSON object with string values.");
			result.put(key, value);
		}
		return result;
	}

	private static McpServerConfig parse(JSONObject entry) {
		Connection connection = switch (entry.getString("type")) {
		case "comfyui" -> new ComfyUI();
		case "blender" -> new Blender(entry.optString("host"), entry.optString("port"));
		case "http" -> new Http(entry.getString("url"),
				entry.has("headers") ? values(entry.getJSONObject("headers")) : Map.of());
		case "stdio" -> new Stdio(entry.getString("command"),
				entry.has("args") ? arguments(entry.getJSONArray("args")) : List.of(), entry.optString("cwd"),
				entry.has("env") ? values(entry.getJSONObject("env")) : Map.of());
		default -> throw new IllegalArgumentException("Unknown server type.");
		};
		return new McpServerConfig(entry.getString("name"), !entry.has("enabled") || entry.getBoolean("enabled"),
				connection);
	}

	/** Install built-ins once, including on upgrades. Never turn a saved disabled entry back on. */
	public static List<McpServerConfig> fromJson(JSONArray array, Consumer<String> warning) {
		List<McpServerConfig> servers = new ArrayList<>();
		Set<String> names = new HashSet<>();
		boolean hasBlender = false, hasComfyUI = false;
		for (int i = 0; array != null && i < array.length(); i++) {
			try {
				JSONObject entry = array.getJSONObject(i);
				if ("blender".equals(entry.optString("type"))) hasBlender = true;
				if ("comfyui".equals(entry.optString("type"))) hasComfyUI = true;
				McpServerConfig config = parse(entry);
				if (!names.add(config.name.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException();
				servers.add(config);
			} catch (RuntimeException error) {
				warning.accept("Skipped invalid or duplicate MCP server at position " + (i + 1) + ".");
			}
		}
		if (!names.contains("blender"))
			servers.addFirst(new McpServerConfig("blender", !hasBlender, new Blender("", "")));
		// A pre-existing user server called comfyui takes precedence on upgrade.
		if (!names.contains("comfyui"))
			servers.add(new McpServerConfig("comfyui", !hasComfyUI, new ComfyUI()));
		return List.copyOf(servers);
	}

	static List<McpServerConfig> load(Consumer<String> warning) {
		try {
			File settings = NeuFiles.settings();
			JSONObject json = settings.isFile() ? new JSONObject(Files.readString(settings.toPath())) : new JSONObject();
			return fromJson(json.has(SETTINGS_KEY) ? json.getJSONArray(SETTINGS_KEY) : null, warning);
		} catch (IOException | RuntimeException e) {
			warning.accept("Could not read MCP server settings.");
			return List.of();
		}
	}

	static Map<String, String> resolve(Map<String, String> values) {
		Map<String, String> resolved = new LinkedHashMap<>();
		values.forEach((key, value) -> resolved.put(key, VARIABLE.matcher(value).replaceAll(match -> {
			String variable = match.group(1);
			String replacement = Env.get(variable);
			if (replacement == null) throw new IllegalArgumentException("Missing environment variable " + variable + ".");
			return Matcher.quoteReplacement(replacement);
		})));
		return resolved;
	}
}
