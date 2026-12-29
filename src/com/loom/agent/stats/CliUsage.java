package com.loom.agent.stats;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

import org.json.JSONObject;

import com.loom.CliChatUtil;
import com.loom.agent.stats.AgentStats.Limit;

/** Tap the same CLI stream the agent already receives. No provider requests or login access. */
public final class CliUsage {
	private CliUsage() {}

	public static String profile(String dir) {
		if (dir == null || dir.isBlank()) return "default";
		String path = dir.trim();
		try {
			path = Path.of(path).toAbsolutePath().normalize().toString();
		} catch (java.nio.file.InvalidPathException ignored) {
			// A profile saved on another OS must not prevent Settings from opening.
		}
		return UUID.nameUUIDFromBytes(path.getBytes(StandardCharsets.UTF_8)).toString();
	}

	public static Consumer<JSONObject> claude(String model, String dir, Consumer<JSONObject> next) {
		return line -> {
			switch (line.optString("type")) {
			case "rate_limit_event" -> claudeLimit(line.optJSONObject("rate_limit_info"), profile(dir));
			case "result" -> {
				// Per-model totals include auxiliary models. Never add the aggregate or stream deltas again.
				var models = line.optJSONObject("modelUsage");
				var total = line.optJSONObject("usage");
				if (models == null || models.isEmpty()) {
					claudeTokens(model == null ? "unknown" : model.replaceFirst("^anthropic:", ""), total, total);
				} else {
					for (String name : models.keySet())
						claudeTokens(name, models.optJSONObject(name), models.length() == 1 ? total : null);
				}
			}
			default -> {}
			}
			next.accept(line);
		};
	}

	private static void claudeTokens(String name, JSONObject usage, JSONObject total) {
		if (usage == null) return;
		long read = usage.optLong("cacheReadInputTokens", usage.optLong("cache_read_input_tokens"));
		long written = usage.optLong("cacheCreationInputTokens", usage.optLong("cache_creation_input_tokens"));
		var creation = usage.optJSONObject("cache_creation");
		if (creation == null && total != null) creation = total.optJSONObject("cache_creation");
		long hour = creation == null ? 0 : creation.optLong("ephemeral_1h_input_tokens");
		AgentStats.tokens("anthropic:" + name, usage.optLong("inputTokens", usage.optLong("input_tokens")) + read + written,
				read, written, hour, usage.optLong("outputTokens", usage.optLong("output_tokens")));
	}

	private static void claudeLimit(JSONObject info, String profile) {
		if (info == null) return;
		String window = claudeWindow(info.optString("rateLimitType", info.optString("rate_limit_type")));
		String status = switch (info.optString("status")) {
		case "allowed" -> "Allowed";
		case "allowed_warning" -> "Near limit";
		case "rejected" -> "Limit reached";
		default -> "Unknown";
		};
		double used = info.optDouble("utilization", Double.NaN);
		Double remaining = Double.isFinite(used) ? Math.clamp(100 * (1 - used), 0, 100) : null;
		if (remaining == null && status.equals("Limit reached")) remaining = 0d;
		AgentStats.limit(new Limit("Claude", profile, window, remaining, status,
				info.optLong("resetsAt", info.optLong("resets_at")), Instant.now().getEpochSecond()));
	}

	static String claudeWindow(String type) {
		return switch (type) {
		case "five_hour" -> "Session";
		case "seven_day" -> "Weekly";
		case "seven_day_opus" -> "Opus";
		case "seven_day_sonnet" -> "Sonnet";
		case "seven_day_fable" -> "Fable";
		case "seven_day_oauth_apps" -> "OAuth apps";
		case "extra_usage", "overage" -> "Extra usage";
		default -> "Account";
		};
	}

	public static Consumer<JSONObject> codex(String model, Consumer<JSONObject> next) {
		return line -> {
			var usage = line.optJSONObject("usage");
			if ("turn.completed".equals(line.optString("type")) && usage != null) {
				AgentStats.tokens("openai:" + CliChatUtil.normalizeCodexModel(model), usage.optLong("input_tokens"),
						usage.optLong("cached_input_tokens"), usage.optLong("cache_write_input_tokens"), 0,
						usage.optLong("output_tokens"));
			}
			if (line.has("rate_limits"))
				ProviderLimits.codex(line, Instant.now().getEpochSecond()).forEach(AgentStats::limit);
			next.accept(line);
		};
	}
}
