package com.loom.agent.stats;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;

import com.loom.CliChatUtil;
import com.loom.agent.stats.AgentStats.Limit;

/** Account-only requests. Each CLI handles its own credentials. No chat thread or model turn is started. */
public final class ProviderLimits {
	private ProviderLimits() {}

	public enum Issue {
		NO_PLAN("No plan limits available"), FAILED("Refresh failed");

		public final String message;
		Issue(String message) { this.message = message; }
	}

	/** Return failures by profile. Keep the last saved readings if an account is offline. */
	public static CompletableFuture<Map<String, Issue>> refresh(List<String> claudeDirs) {
		return CompletableFuture.supplyAsync(() -> {
			var errors = new java.util.concurrent.ConcurrentHashMap<String, Issue>();
			try (var pool = Executors.newFixedThreadPool(4, Thread.ofPlatform().daemon().name("neu-quota-", 0).factory())) {
				pool.execute(() -> check("Codex", null, errors));
				var profiles = new LinkedHashMap<String, String>();
				profiles.put("default", "");
				for (String dir : claudeDirs) profiles.put(CliUsage.profile(dir), dir);
				profiles.forEach((profile, dir) -> pool.execute(() -> check(profile, dir, errors)));
			}
			return Map.copyOf(errors);
		});
	}

	private static void check(String key, String dir, Map<String, Issue> errors) {
		boolean codex = dir == null;
		try {
			var response = request(codex, dir);
			long now = Instant.now().getEpochSecond();
			var limits = codex ? codex(response, now) : claude(response, key, now);
			if (!limits.isEmpty()) AgentStats.replaceLimits(limits);
			else errors.put(key, !codex && !response.optBoolean("rate_limits_available", true)
					? Issue.NO_PLAN : Issue.FAILED);
		} catch (Exception e) {
			// Raw CLI errors may contain account details. Never log them or store them in statistics.
			errors.put(key, Issue.FAILED);
		}
	}

	private static JSONObject request(boolean codex, String dir) throws Exception {
		List<String> command = codex
				? List.of(CliChatUtil.resolveExecutable("codex", "CODEX_CLI_PATH"), "app-server")
				: List.of(CliChatUtil.resolveExecutable("claude", "CLAUDE_CLI_PATH"), "--print",
						"--input-format", "stream-json", "--output-format", "stream-json", "--verbose",
						"--no-session-persistence", "--setting-sources", "", "--strict-mcp-config",
						"--settings", "{\"disableAllHooks\":true}", "--tools", "");
		var builder = CliChatUtil.loggedInCli(command, codex ? Map.of() : CliChatUtil.claudeEnvironment(dir));
		Path cwd = Files.createTempDirectory("neu-quota-");
		try {
			return query(builder.directory(cwd.toFile()), codex, 15_000);
		} finally {
			try {
				Files.deleteIfExists(cwd);
			} catch (IOException ignored) {
				// A CLI may have left files behind.
			}
		}
	}

	static JSONObject query(ProcessBuilder builder, boolean codex, long timeoutMs) throws Exception {
		Process process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
		var watchdog = Thread.ofVirtual().start(() -> {
			try {
				if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) stop(process);
			} catch (InterruptedException done) {
				// Request completed.
			}
		});
		try (var in = process.inputReader(StandardCharsets.UTF_8);
				var out = process.outputWriter(StandardCharsets.UTF_8)) {
			if (codex) {
				send(out, """
						{"id":1,"method":"initialize","params":{"clientInfo":{"name":"neu","title":"Neu","version":"1.0"}}}""");
				reply(in, true, "1");
				send(out, "{\"method\":\"initialized\"}");
				send(out, "{\"id\":2,\"method\":\"account/rateLimits/read\"}");
			} else {
				send(out, """
						{"type":"control_request","request_id":"1","request":{"subtype":"initialize"}}""");
				reply(in, false, "1");
				// Claude Code's experimental get_usage control request. Skip local behavior/transcript analysis.
				send(out, """
						{"type":"control_request","request_id":"2","request":{"subtype":"get_usage","skip_behaviors":true}}""");
			}
			return reply(in, codex, "2");
		} finally {
			watchdog.interrupt();
			if (!process.waitFor(500, TimeUnit.MILLISECONDS)) stop(process);
		}
	}

	private static void stop(Process process) {
		process.descendants().forEach(ProcessHandle::destroyForcibly);
		process.destroyForcibly();
	}

	private static void send(BufferedWriter out, String request) throws IOException {
		out.write(request);
		out.newLine();
		out.flush();
	}

	private static JSONObject reply(BufferedReader in, boolean codex, String id) throws IOException {
		for (String line; (line = in.readLine()) != null;) {
			if (!line.startsWith("{")) continue;
			var event = new JSONObject(line);
			if (codex) {
				if (!id.equals(event.optString("id")) || event.has("method")) continue;
				if (event.has("error")) break;
				return event.getJSONObject("result");
			}
			if (!"control_response".equals(event.optString("type"))) continue;
			var response = event.getJSONObject("response");
			if (!id.equals(response.optString("request_id"))) continue;
			if (!"success".equals(response.optString("subtype"))) break;
			return response.optJSONObject("response", new JSONObject());
		}
		throw new IOException("No usage response from CLI");
	}

	static List<Limit> codex(JSONObject result, long now) {
		var rows = new ArrayList<Limit>();
		var groups = result.optJSONObject("rateLimitsByLimitId");
		if (groups != null) {
			for (String id : groups.keySet()) codexWindows(rows, groups.optJSONObject(id), id, now);
		}
		if (rows.isEmpty()) codexWindows(rows, result.optJSONObject("rateLimits", result.optJSONObject("rate_limits")), "codex", now);
		return rows;
	}

	private static void codexWindows(List<Limit> rows, JSONObject limits, String id, long now) {
		if (limits == null) return;
		id = limits.optString("limitId", limits.optString("limit_id", id));
		String prefix = id.equals("codex") || id.isBlank() ? "" : id + " · ";
		for (String key : List.of("primary", "secondary")) {
			var bucket = limits.optJSONObject(key);
			if (bucket == null) continue;
			int minutes = bucket.optInt("windowDurationMins", bucket.optInt("window_minutes"));
			String window = switch (minutes) {
			case 300 -> "Session";
			case 10080 -> "Weekly";
			case 0 -> key.equals("primary") ? "Session" : "Weekly";
			default -> minutes + " min";
			};
			double used = bucket.optDouble("usedPercent", bucket.optDouble("used_percent"));
			if (Double.isFinite(used))
				rows.add(new Limit("Codex", "default", prefix + window, Math.clamp(100 - used, 0, 100),
						"", bucket.optLong("resetsAt", bucket.optLong("resets_at")), now));
		}
	}

	static List<Limit> claude(JSONObject result, String profile, long now) {
		var rows = new ArrayList<Limit>();
		var limits = result.optJSONObject("rate_limits");
		if (limits == null || !result.optBoolean("rate_limits_available", true)) return rows;
		for (String key : List.of("five_hour", "seven_day", "seven_day_opus", "seven_day_sonnet",
				"seven_day_fable", "seven_day_oauth_apps", "extra_usage")) {
			var window = limits.optJSONObject(key);
			if (window == null || ("extra_usage".equals(key) && !window.optBoolean("is_enabled"))) continue;
			claudeWindow(rows, profile, CliUsage.claudeWindow(key), window, now);
		}
		var scoped = limits.optJSONArray("model_scoped");
		if (scoped != null) for (var item : scoped) {
			if (item instanceof JSONObject window && !window.optString("display_name").isBlank())
				claudeWindow(rows, profile, window.optString("display_name"), window, now);
		}
		return rows;
	}

	private static void claudeWindow(List<Limit> rows, String profile, String name, JSONObject bucket, long now) {
		// Unlike streaming rate_limit_event fractions, get_usage reports percentages.
		double used = bucket.optDouble("utilization");
		if (used < 100 || !Double.isFinite(used)) used = bucket.optDouble("utilization_precise", used);
		if (!Double.isFinite(used)) return;
		long reset = bucket.optLong("resets_at");
		if (reset == 0 && !bucket.isNull("resets_at")) {
			try {
				reset = Instant.parse(bucket.optString("resets_at")).getEpochSecond();
			} catch (DateTimeParseException ignored) {
				// Still show a percentage if the provider has no usable reset time.
			}
		}
		rows.add(new Limit("Claude", profile, name, Math.clamp(100 - used, 0, 100), "", reset, now));
	}
}
