package com.neoloom.mcp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.loom.agent.stats.AgentStats;
import com.neoloom.main.AgentGuidance;
import com.neoloom.main.NeuFiles;

/**
 * Checks for the local LFM3 agent. The loop runs through the real
 * System One bridge against a stand-in Python worker that replies the way
 * LFM3-1.7B's chat template makes the model write tool calls.
 */
public final class LocalMcpAgentTest {

	/** Answers each job: a tool call while the last turn is the user's, then a summary. */
	private static final String FAKE_WORKER = """
			#!/usr/bin/env python3
			import json, os, sys
			log = os.environ["LOCAL_AGENT_TEST_LOG"]
			for line in sys.stdin:
			    command = json.loads(line)
			    job = json.load(open(command["request"]))
			    count = len(os.listdir(log))
			    json.dump(job, open(os.path.join(log, "job-%02d.json" % count), "w"))
			    last = job["messages"][-1]
			    if "reached the step limit" in last["content"]:
			        text = "Step limit summary."
			    elif last["role"] == "tool":
			        text = "The graph says " + last["content"] + "."
			    else:
			        text = ("Let me look.\\n<tool_call>\\n<function=run_magichand>\\n<parameter=script>\\n"
			                "create TextNode\\n</parameter>\\n<parameter=count>\\n42\\n</parameter>\\n"
			                "</function>\\n</tool_call>")
			    json.dump({"text": text, "reasoning": "thinking",
			               "usage": {"input_tokens": 40, "cached_tokens": 8, "output_tokens": 7}}, open(command["output"], "w"))
			    print("NEU_PROGRESS Generating with LFM3-1.7B", flush=True)
			    print("NEU_DONE", flush=True)
			""";

	@Tag("external")
	@Test
	void regression() throws Exception {
		parsesLfm3ToolCalls();
		conformsArgumentsToSchemas();
		mapsEffortToThinking();
		runsTheToolLoop();
		System.out.println("LocalMcpAgentTest: all checks passed");

	}

	static void parsesLfm3ToolCalls() {
		Set<String> tools = Set.of("get_graph", "run_magichand");
		var extraction = ToolCallParser.fromText("<think>plan</think>Checking first.\n<tool_call>\n<function=get_graph>\n"
				+ "</function>\n</tool_call>\n\n<tool_call>\n<function=mcp__neu__run_magichand>\n<parameter=script>\n"
				+ "create TextNode\nset @1 text \"hi\"\n</parameter>\n<parameter=options>\n{\"dry\": true}\n"
				+ "</parameter>\n<parameter=count>\n3\n</parameter>\n</function>\n</tool_call>", tools);
		check(extraction.calls().size() == 2, "Both XML calls are found: " + extraction.calls());
		check(extraction.remainingText().equals("Checking first."), "Prose stays visible, reasoning does not");
		ToolCallParser.Call second = extraction.calls().get(1);
		check(second.name().equals("run_magichand"), "Prefixed names resolve");
		check(second.arguments().getString("script").equals("create TextNode\nset @1 text \"hi\""),
				"Multi-line string values survive: " + second.arguments());
		check(second.arguments().getJSONObject("options").getBoolean("dry"), "JSON values parse");
		check(second.arguments().getInt("count") == 3, "Numbers parse");
		check(ToolCallParser.xmlValue("hello world") instanceof String, "Plain text stays a string");
		check(ToolCallParser.xmlValue("42 nodes") instanceof String, "Text that starts like a number stays text");
		check(ToolCallParser.fromText("<tool_call>\n<function=nope>\n</function>\n</tool_call>", tools).calls()
				.isEmpty(), "Unknown XML functions are not calls");
	}

	static void conformsArgumentsToSchemas() {
		JSONObject schema = new JSONObject("{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},"
				+ "\"count\":{\"type\":\"integer\"},\"keep\":{\"type\":\"boolean\"},\"any\":{}}}");
		JSONObject conformed = LocalMcpAgent.conform(
				new JSONObject().put("name", 42).put("count", "7").put("keep", "true").put("any", 1).put("extra", "x"),
				schema);
		check("42".equals(conformed.get("name")), "Strings stay strings: " + conformed);
		check(Integer.valueOf(7).equals(conformed.get("count")), "Integers parse: " + conformed);
		check(Boolean.TRUE.equals(conformed.get("keep")), "Booleans parse: " + conformed);
		check(conformed.get("any").equals(1) && conformed.get("extra").equals("x"), "Untyped values pass through");
		check(LocalMcpAgent.conform(new JSONObject().put("a", 1), null).getInt("a") == 1, "No schema, no change");
	}

	static void mapsEffortToThinking() {
		check(!LocalMcpAgent.thinking("off") && !LocalMcpAgent.thinking(null) && !LocalMcpAgent.thinking("none"),
				"off disables reasoning");
		check(LocalMcpAgent.thinking("on") && LocalMcpAgent.thinking("medium"), "Other levels enable it");
		JSONObject job = LocalMcpAgent.job(List.of(new JSONObject().put("role", "user").put("content", "hi")),
				new JSONArray(), true);
		check(job.getString("backend").equals("lfm3") && job.getString("model").equals("LFM3-1.7B"),
				"Jobs go to LFM3-1.7B: " + job);
		check(!job.has("tools") && !job.has("content") && job.getJSONArray("messages").length() == 1,
				"Jobs carry the conversation and only non-empty tools: " + job);
		check(!job.has("adapter"), "No adapter unless configured");
		System.setProperty(LocalMcpAgent.ADAPTER_SETTING, " /models/magichand-lora ");
		check(LocalMcpAgent.job(List.of(), null, false).getString("adapter").equals("/models/magichand-lora"),
				"The configured adapter reaches the worker");
		System.clearProperty(LocalMcpAgent.ADAPTER_SETTING);
	}

	static void runsTheToolLoop() throws Exception {
		Path dir = Files.createTempDirectory("local-agent-test-");
		System.setProperty("app.dir", dir.resolve("app").toString());
		AppDirs.init("Neu");
		Path log = Files.createDirectories(dir.resolve("log"));
		Path python = dir.resolve("fake-python");
		// The bridge runs "<python> bootstrap.py --serve ROOT lfm3"; the stand-in ignores its arguments.
		Files.writeString(python, "#!/bin/sh\nLOCAL_AGENT_TEST_LOG='" + log + "' exec python3 '"
				+ Files.writeString(dir.resolve("worker.py"), FAKE_WORKER, StandardCharsets.UTF_8) + "'\n");
		python.toFile().setExecutable(true);
		LocalMcpAgent.setPythonCommand(python.toString());

		McpServer mcp = new McpServer("neu", "Neu", "test", null);
		AtomicInteger calls = new AtomicInteger();
		List<JSONObject> received = new ArrayList<>();
		mcp.addTool(new McpServer.Tool("run_magichand", null, "Runs a script.",
				new JSONObject("{\"type\":\"object\",\"properties\":{\"script\":{\"type\":\"string\"},"
						+ "\"count\":{\"type\":\"string\"}},\"required\":[\"script\"]}"),
				null, (arguments, context) -> {
					received.add(arguments);
					return McpServer.ToolResult.ok("NODES#" + calls.incrementAndGet());
				}));
		mcp.start(0);
		try {
			StringBuilder text = new StringBuilder();
			List<String> statuses = new ArrayList<>();
			McpAgent.Listener listener = new McpAgent.Listener() {
				@Override
				public void onText(String delta) {
					text.append(delta);
				}

				@Override
				public void onToolCall(String tool, String argumentsPreview) {
				}

				@Override
				public void onToolResult(String tool, boolean isError, String resultPreview) {
					check(!isError, "The tool call succeeds: " + resultPreview);
				}

				@Override
				public void onStatus(String status) {
					statuses.add(status);
				}
			};
			String endpoint = mcp.endpoint();
			String token = mcp.issueToken();
			String answer = new LocalMcpAgent().run(new McpAgent.Request("local:LFM3-1.7B", "medium", "Be helpful.",
					"Add a text node.", endpoint, token, () -> false), listener);
			var usage = AgentStats.read(1).models().getFirst();
			check(usage.input() == 80 && usage.cached() == 16 && usage.generated() == 14, "Both local steps counted");
			check(answer.equals("The graph says NODES#1."), "The final answer follows the tool result: " + answer);
			check(text.toString().contains("Let me look.") && !text.toString().contains("<tool_call>"),
					"Prose is shown, call markup is not: " + text);
			check(received.size() == 1 && received.get(0).getString("script").equals("create TextNode")
					&& "42".equals(received.get(0).get("count")), "The call reaches the tool, typed: " + received);
			check(statuses.stream().noneMatch(s -> s.startsWith("Generating")), "Per-step progress is hidden");

			JSONObject first = new JSONObject(Files.readString(log.resolve("job-00.json")));
			JSONObject second = new JSONObject(Files.readString(log.resolve("job-01.json")));
			check(first.getBoolean("thinking") && first.getJSONArray("tools").length() == 1,
					"Tools and thinking reach the template: " + first);
			JSONArray history = second.getJSONArray("messages");
			check(history.getJSONObject(0).getString("role").equals("system")
					&& history.getJSONObject(2).getString("role").equals("assistant")
					&& history.getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function")
							.getJSONObject("arguments").getString("script").equals("create TextNode")
					&& history.getJSONObject(3).getString("role").equals("tool"),
					"The second step sees the call and its result in template form: " + history);
			check(history.getJSONObject(2).getString("reasoning").equals("thinking"),
					"The tool loop keeps each step's reasoning: " + history);

			// The worker stays loaded, so a second turn reuses it.
			Path settings = NeuFiles.settings().toPath();
			check(Files.isSameFile(settings.getParent(), dir.resolve("app")), "settings must be isolated");
			Files.writeString(settings, new JSONObject().put(AgentGuidance.STEP_LIMIT, 1).toString());
			McpAgent.Request again = new McpAgent.Request("local:LFM3-1.7B", "off", "Be helpful.", "Again.", endpoint,
					token, () -> false);
			check(new LocalMcpAgent().run(again, listener).equals("Step limit summary."), "one-step wrap-up");
			check(!new JSONObject(Files.readString(log.resolve("job-02.json"))).getBoolean("thinking"),
					"off reaches the worker");
			check(!new JSONObject(Files.readString(log.resolve("job-03.json"))).has("tools"), "no tools at the limit");
			Files.writeString(settings, new JSONObject().put(AgentGuidance.STEP_LIMIT, 0).toString());
			check(new LocalMcpAgent().run(again, listener).equals("The graph says NODES#3."), "unlimited next turn");

			try {
				new LocalMcpAgent().run(new McpAgent.Request("local:other", null, "", "", endpoint, token, () -> false),
						listener);
				check(false, "Unknown local models are refused");
			} catch (java.io.IOException expected) {
				check(expected.getMessage().contains("LFM3-1.7B"), "The refusal names the model to pick");
			}
		} finally {
			mcp.stop();
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
