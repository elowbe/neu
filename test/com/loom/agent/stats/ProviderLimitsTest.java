package com.loom.agent.stats;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.loom.agent.stats.AgentStats.Limit;

class ProviderLimitsTest {
	@Test void codexUsesNamedBucketsWithoutRepeatingTheDefault() {
		var rows = ProviderLimits.codex(new JSONObject("""
				{rateLimits:{primary:{usedPercent:10}},rateLimitsByLimitId:{
					codex:{primary:{usedPercent:10,windowDurationMins:300,resetsAt:123},
						secondary:{usedPercent:55,windowDurationMins:10080,resetsAt:456}},
					special:{primary:{usedPercent:37,windowDurationMins:60}}}}"""), 20);
		assertEquals(3, rows.size());
		assertTrue(rows.contains(new Limit("Codex", "default", "Session", 90d, "", 123, 20)));
		assertTrue(rows.contains(new Limit("Codex", "default", "Weekly", 45d, "", 456, 20)));
		assertTrue(rows.contains(new Limit("Codex", "default", "special · 60 min", 63d, "", 0, 20)));
		assertEquals(List.of(new Limit("Codex", "default", "Weekly", 91d, "", 999, 20)),
				ProviderLimits.codex(new JSONObject("""
						{rate_limits:{primary:{used_percent:9,window_minutes:10080,resets_at:999}}}"""), 20));
	}

	@Test void claudeUsesPercentagesAndRespectsBlockedAndDisabledWindows() {
		var rows = ProviderLimits.claude(new JSONObject("""
				{rate_limits_available:true,rate_limits:{
					five_hour:{utilization:1,resets_at:null},
					seven_day:{utilization:80,utilization_precise:80.5,resets_at:'2026-12-28T17:00:00+01:00'},
					seven_day_opus:{utilization:null},
					extra_usage:{is_enabled:false,utilization:0},
					model_scoped:[{display_name:'Fable',utilization:100,utilization_precise:99.9}]}}"""), "work", 10);
		assertEquals(List.of(
				new Limit("Claude", "work", "Session", 99d, "", 0, 10),
				new Limit("Claude", "work", "Weekly", 19.5, "", Instant.parse("2026-12-28T16:00:00Z").getEpochSecond(), 10),
				new Limit("Claude", "work", "Fable", 0d, "", 0, 10)), rows);
		assertTrue(ProviderLimits.claude(new JSONObject("{rate_limits_available:false,rate_limits:null}"), "other", 10).isEmpty());
	}

	@Test @Timeout(15) void requestsOnlyAccountInformation() throws Exception {
		for (boolean codex : List.of(true, false)) {
			var response = ProviderLimits.query(cli(codex ? "codex" : "claude"), codex, 5000);
			assertTrue(response.getBoolean("ok"));
		}
	}

	@Test @Timeout(5) void stopsUnresponsiveCli() {
		assertThrows(IOException.class, () -> ProviderLimits.query(cli("hang"), true, 300));
	}

	private static ProcessBuilder cli(String mode) {
		return new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp",
				System.getProperty("java.class.path"), Fixture.class.getName(), mode);
	}

	/** Simulate the interactive clients. Any prompt or extra command fails the exchange. */
	public static class Fixture {
		public static void main(String[] args) throws Exception {
			var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
			if (args[0].equals("hang")) Thread.sleep(30000);
			var init = new JSONObject(in.readLine());
			if (args[0].equals("codex")) {
				if (!init.getString("method").equals("initialize")) return;
				System.out.println("{\"id\":1,\"result\":{}}");
				if (!new JSONObject(in.readLine()).getString("method").equals("initialized")) return;
				var read = new JSONObject(in.readLine());
				if (!read.getString("method").equals("account/rateLimits/read")) return;
				System.out.println("{\"method\":\"account/updated\"}");
				System.out.println("{\"id\":2,\"result\":{\"ok\":true}}");
			} else {
				if (!init.getJSONObject("request").getString("subtype").equals("initialize")) return;
				System.out.println("""
						{"type":"control_response","response":{"request_id":"1","subtype":"success"}}""");
				var read = new JSONObject(in.readLine());
				if (!read.getString("type").equals("control_request")) return;
				var request = read.getJSONObject("request");
				if (!request.getString("subtype").equals("get_usage") || !request.getBoolean("skip_behaviors")) return;
				System.out.println("{\"type\":\"system\"}");
				System.out.println("""
						{"type":"control_response","response":{"request_id":"2","subtype":"success","response":{"ok":true}}}""");
			}
		}
	}
}
