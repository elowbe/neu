package com.loom.agent.stats;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;

class AgentStatsTest {
	@TempDir Path root;

	@BeforeEach void setup() {
		System.setProperty("app.dir", root.toString());
		AppDirs.init("AgentStatsTest");
	}

	@Test void codexCountsTokensButIgnoresCliTools() throws Exception {
		var lines = new AtomicInteger();
		var tap = CliUsage.codex("openai:gpt-6.3-astra", event -> lines.incrementAndGet());
		tap.accept(new JSONObject("{type:'item.started',item:{type:'mcp_tool_call',server:'apps',tool:'video'}}"));
		tap.accept(new JSONObject("{type:'item.completed',item:{type:'mcp_tool_call',server:'neu',tool:'get_graph'}}"));
		tap.accept(new JSONObject("{type:'item.completed',item:{type:'mcp_tool_call',server:'apps',tool:'video',error:{}}}"));
		tap.accept(new JSONObject("{type:'item.completed',item:{type:'command_execution',command:'secret',exit_code:0}}"));
		tap.accept(new JSONObject("""
				{type:'turn.completed',usage:{input_tokens:1000,cached_input_tokens:600,cache_write_input_tokens:100,
				output_tokens:90,reasoning_output_tokens:60}}"""));
		assertEquals(5, lines.get());
		var s = AgentStats.read(1);
		assertEquals(1, s.models().size());
		var model = s.models().getFirst();
		assertEquals(1000, model.input());
		assertEquals(90, model.generated());
		assertEquals((300*8 + 600*.4 + 100*10 + 90*40)/1e6, model.cost(), 1e-12);
		assertTrue(s.tools().isEmpty());
		assertTrue(s.servers().isEmpty());
		assertFalse(Files.readString(root.resolve("agent-stats.sqlite"), java.nio.charset.StandardCharsets.ISO_8859_1)
				.contains("secret"));
	}

	@Test void claudeDoesNotDoubleBillModelsAndTracksProfileWindows() throws Exception {
		var tap = CliUsage.claude("anthropic:opus", "/private/work", line -> {});
		tap.accept(new JSONObject("{type:'assistant',message:{usage:{output_tokens:99}}}"));
		tap.accept(new JSONObject("""
				{type:'result',usage:{input_tokens:1000,output_tokens:33},modelUsage:{
				'claude-opus-5-6':{inputTokens:100,cacheReadInputTokens:500,cacheCreationInputTokens:400,outputTokens:30},
				'claude-haiku-4-5-20251001':{inputTokens:1,outputTokens:3}}}"""));
		tap.accept(new JSONObject("""
				{type:'rate_limit_event',rate_limit_info:{rateLimitType:'seven_day_fable',
				utilization:0.23,resetsAt:1900000000,status:'allowed'}}"""));
		CliUsage.claude("sonnet", null, line -> {}).accept(new JSONObject("""
				{type:'rate_limit_event',rate_limit_info:{rateLimitType:'seven_day_fable',status:'allowed'}}"""));
		var s = AgentStats.read(0);
		assertEquals(2, s.models().size());
		var opus = s.models().getFirst();
		assertEquals(1000, opus.input());
		assertEquals(30, opus.generated());
		assertEquals((100*4 + 500*.2 + 400*5 + 30*20)/1e6, opus.cost(), 1e-12);
		assertEquals(16e-6, s.models().getLast().cost(), 1e-12);
		assertEquals(2, s.limits().size());
		var work = s.limits().stream().filter(l -> !l.profile().equals("default")).findFirst().orElseThrow();
		assertEquals("Fable", work.window());
		assertEquals(77, work.remaining(), 1e-6);
		assertEquals(1900000000, work.reset());
		assertFalse(work.profile().contains("work"));
		assertNull(s.limits().stream().filter(l -> !l.equals(work)).findFirst().orElseThrow().remaining());
	}

	@Test void accountQueryReplacesObsoleteWindowsButPreservesOtherProfilesAndNewerEvents() throws Exception {
		AgentStats.limit(new AgentStats.Limit("Claude", "work", "Fable", 85d, "", 0, 10));
		AgentStats.limit(new AgentStats.Limit("Claude", "personal", "Fable", 70d, "", 0, 10));
		AgentStats.limit(new AgentStats.Limit("Claude", "work", "Weekly", 55d, "", 0, 30));
		AgentStats.replaceLimits(ProviderLimits.claude(new JSONObject("""
				{rate_limits:{seven_day:{utilization:30},five_hour:{utilization:1}}}"""), "work", 20));
		var s = AgentStats.read(1);
		assertTrue(s.models().isEmpty());
		assertEquals(3, s.limits().size());
		assertEquals(55d, s.limits().stream().filter(l -> l.window().equals("Weekly")).findFirst().orElseThrow().remaining());
		assertEquals("personal", s.limits().stream().filter(l -> l.window().equals("Fable")).findFirst().orElseThrow().profile());
	}

	@Test void separateConfiguredSourcesAndPreserveRenames() throws Exception {
		var tool = AgentStats.Source.tool("one", "echo", "Echo.neu");
		var renamed = AgentStats.Source.tool("one", "new_echo", "Echo.neu");
		var server = AgentStats.Source.server("one");
		var unused = AgentStats.Source.server("unused");
		AgentStats.call(tool, true, 10);
		AgentStats.call(server, false, 30);
		try (var db = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("agent-stats.sqlite"));
				var statement = db.createStatement()) {
			statement.executeUpdate("UPDATE user_calls SET day='" + LocalDate.now().minusDays(1) + "'");
			// Old, unclassified rows cannot distinguish built-ins from custom tools.
			statement.executeUpdate("CREATE TABLE calls (day TEXT, server TEXT, tool TEXT, calls INTEGER, errors INTEGER, millis INTEGER)");
			statement.executeUpdate("INSERT INTO calls VALUES ('2026-01-01','neu','get_graph',100,0,1000)");
		}
		var configured = List.of(renamed, server, unused);
		assertEquals(new AgentStats.Calls(renamed, 1, 1, 10), AgentStats.read(7, configured).tools().getFirst());
		AgentStats.call(renamed, false, 25);
		var all = AgentStats.read(0, configured);
		assertEquals(List.of(new AgentStats.Calls(renamed, 2, 1, 35)), all.tools());
		assertEquals(List.of(new AgentStats.Calls(server, 1, 0, 30), new AgentStats.Calls(unused, 0, 0, 0)), all.servers());
		assertEquals(new AgentStats.Calls(renamed, 2, 1, 35), AgentStats.read(0).tools().getFirst());
		assertEquals(0, AgentStats.read(1, configured).servers().getFirst().count());
	}

	@Test void parallelWritersAndDailyFiltering() throws Exception {
		try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int i = 0; i < 25; i++) pool.submit(() -> {
				AgentStats.call(AgentStats.Source.tool("one", "resize", "Resize.neu"), false, 15);
				AgentStats.tokens("local:lfm", 100, 10, 0, 0, 20);
			});
		}
		assertEquals(25, AgentStats.read(0).tools().getFirst().count());
		assertEquals(500, AgentStats.read(1).models().getFirst().generated());
		assertEquals(0, AgentStats.read(1).models().getFirst().cost());
		try (var db = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("agent-stats.sqlite"));
				var statement = db.createStatement()) {
			statement.executeUpdate("UPDATE models SET day='" + LocalDate.now().minusDays(7) + "'");
		}
		AgentStats.tokens("openai:unlisted", 10, 0, 0, 0, 2);
		assertEquals(1, AgentStats.read(7).models().size());
		assertNull(AgentStats.read(7).models().getFirst().cost());
		assertEquals(2, AgentStats.read(30).models().size());
	}
}
