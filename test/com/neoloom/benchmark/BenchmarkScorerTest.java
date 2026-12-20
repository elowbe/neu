package com.neoloom.benchmark;

import org.junit.jupiter.api.Test;

import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Graph;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleOutputNode;

/** Offline checks for corpus loading and deterministic score calculation. */
public final class BenchmarkScorerTest {

	@Test
	void regression() {
		check(BenchmarkSuite.bundled().size() == 100, "the packaged suite must contain 100 prompts");
		check(BenchmarkSuite.bundled().findById("neu-magic-hand-001") != null,
				"saved result IDs must resolve back to their benchmark definition");
		check(BenchmarkSuite.bundled().select(12, false, 1).size() == 12, "prompt count selection must be exact");
		check(BenchmarkSuite.bundled().select(500, false, 1).size() == 100, "selection must clamp to suite size");
		check(GeneratedTokenCounter.count("").tokens() == 0, "an empty response must estimate zero generated tokens");
		check(GeneratedTokenCounter.count("1234").tokens() == 1, "four UTF-8 bytes must estimate one token");
		check(GeneratedTokenCounter.count("12345").tokens() == 2, "the token estimate must round partial tokens up");
		check(GeneratedTokenCounter.count("commands").estimated(), "fallback token counts must be labeled as estimates");

		JSONObject history = new JSONObject().put("runs", new JSONArray()
				.put(run("openai:gpt-test", "low", 40, 100, 80))
				.put(run("openai:gpt-test", "high", 80, 100, 100))
				.put(run("openai:gpt-test", "low", 60, 100, 100, 40)));
		check(BenchmarkResultsStore.latestPassRates(history).size() == 2,
				"reasoning levels for the same model must be separate comparison series");
		check(Math.abs(BenchmarkResultsStore.latestPassRates(history).get("openai:gpt-test · low") - 66.667) < 0.001,
				"ranking must use the latest strict pass rate, not the diagnostic score");
		check(BenchmarkResultsStore.latestPassRates(history).get("openai:gpt-test · high") == 100d,
				"another reasoning series must retain its own strict pass rate");
		check(BenchmarkResultsStore.strictRunPassed(run("openai:gpt-test", "high", 70, 100, 100)),
				"a run must pass when every attempted and requested prompt is perfect");
		check(!BenchmarkResultsStore.strictRunPassed(run("openai:gpt-test", "high", 99, 100, 99)),
				"a run must fail when any prompt is below a perfect grade");
		JSONObject legacy = run("openai:gpt-test", "low", 100, 100);
		legacy.put("verification_mode", "editor_magic_hand");
		check(BenchmarkResultsStore.seriesLabel(legacy).equals("openai:gpt-test · low · script"),
				"script-only runs must not share a comparison series with MCP agent runs");
		check(!BenchmarkScorer.isStrictPass(99.999, 100), "anything below a perfect grade must fail");
		check(BenchmarkScorer.isStrictPass(100, 100), "a perfect grade must pass");

		BenchmarkConfig savedConfig = new BenchmarkConfig(17, 95, "openai:gpt-test", "high", false, 42L,
				true, false);
		check(savedConfig.equals(BenchmarkConfig.fromJSON(savedConfig.toJSON())),
				"benchmark configuration JSON must round-trip exactly");
		JSONObject workspace = new JSONObject().put("last_settings", savedConfig.toJSON()).put("config_queue",
				new JSONArray().put(savedConfig.toJSON()).put(new JSONObject().put("prompt_count", 0)));
		check(savedConfig.equals(BenchmarkResultsStore.lastConfig(workspace, null)),
				"the persistent editor configuration must restore exactly");
		List<BenchmarkConfig> restoredQueue = BenchmarkResultsStore.queuedConfigs(workspace);
		check(restoredQueue.size() == 1 && savedConfig.equals(restoredQueue.get(0)),
				"valid queue entries must restore while corrupt entries are skipped");

		Graph graph = new Graph();
		ModuleInputNode input = new ModuleInputNode(graph, "x", Double.class);
		ModuleOutputNode output = new ModuleOutputNode(graph, "y", Double.class);
		input.getAttribute("output").connect(output.getAttribute("value"));
		JSONObject benchmark = identityBenchmark(5);
		JSONObject score = BenchmarkScorer.score(benchmark, graph, new Object[] { input, output },
				"createinput Number x\ncreateoutput Number y\nconnect @0 @1");
		check(score.getDouble("score") == 100d, "a conforming identity graph must receive 100 points: " + score);
		check(score.getBoolean("passed"), "a perfect prompt result must be marked PASS");

		JSONObject wrong = BenchmarkScorer.score(identityBenchmark(6), graph, new Object[] { input, output },
				"createinput Number x\ncreateoutput Number y\nconnect @0 @1");
		check(wrong.getDouble("score") == 40d, "a behavior mismatch must preserve the 40 structural points: " + wrong);
		check(!wrong.getBoolean("passed"), "a partial prompt result must be marked FAIL");

		JSONObject editorVerified = BenchmarkScorer.scoreWithVerifier(identityBenchmark(5), graph,
				new Object[] { input, output }, "createinput Number x\ncreateoutput Number y\nconnect @0 @1",
				(inputs, outputs) -> new JSONObject().put("y", inputs.getDouble("x")));
		check(editorVerified.getDouble("score") == 100d,
				"an injected editor verification result must drive behavior scoring: " + editorVerified);
		JSONObject editorFailure = BenchmarkScorer.scoreWithVerifier(identityBenchmark(5), graph,
				new Object[] { input, output }, "createinput Number x\ncreateoutput Number y\nconnect @0 @1",
				(inputs, outputs) -> new JSONObject().put("y", inputs.getDouble("x") + 1));
		check(editorFailure.getDouble("score") == 40d,
				"editor verification failures must retain diagnostic structural points: " + editorFailure);

		JSONObject agentBuilt = BenchmarkScorer.scoreAgentRun(identityBenchmark(5), graph, null,
				(inputs, outputs) -> new JSONObject().put("y", inputs.getDouble("x")));
		check(agentBuilt.getDouble("score") == 100d && agentBuilt.getBoolean("passed"),
				"a finished agent run whose graph behaves correctly must pass: " + agentBuilt);
		JSONObject agentFailed = BenchmarkScorer.scoreAgentRun(identityBenchmark(5), graph, "The agent failed: boom",
				(inputs, outputs) -> new JSONObject().put("y", inputs.getDouble("x")));
		check(agentFailed.getDouble("score") == 90d && !agentFailed.getBoolean("passed"),
				"an agent failure must cost the command-execution points only: " + agentFailed);
		check("The agent failed: boom".equals(agentFailed.getJSONObject("parts").getJSONObject("command_execution")
				.optString("failure")), "the agent failure must be reported in the rubric");

		String prompt = BenchmarkPrompts.agentPrompt(BenchmarkSuite.bundled().findById("neu-magic-hand-001"));
		check(!prompt.contains("Return only executable"),
				"the agent prompt must drop the script-only reply instructions");
		check(prompt.contains("Task: Compute y = (a + 2*b)^2 / (c - 1)"), "the agent prompt must keep the task text");
		check(prompt.contains("createinput Number a") && prompt.contains("createoutput Number y"),
				"the agent prompt must spell out the interface as commands: " + prompt);
		check(prompt.contains("do not use edit_submodule"), "only the open graph is graded, so the prompt says so");
		check(prompt.contains("run_graph {\"inputs\": {"), "the prompt must show how to test a case: " + prompt);
		check("Boolean".equals(BenchmarkPrompts.magicHandType("True/False")),
				"True/False interfaces map onto a type createinput understands");
		for (JSONObject entry : BenchmarkSuite.bundled().all()) {
			check(!entry.getString("task").isBlank() && !entry.has("benchmark"),
					entry.getString("id") + " must be a v2 entry with its own task");
			check(entry.getJSONObject("scoring").has("completion"), entry.getString("id") + " must score completion");
		}
		JSONObject scriptEra = new JSONObject().put("benchmark",
				"You control Neu's ... Task: Add a and b. Verification cases (inputs -> required outputs): {}");
		BenchmarkSuite.upgrade(scriptEra);
		check("Add a and b.".equals(scriptEra.getString("task")), "a script-era entry must recover its task: " + scriptEra);
		System.out.println("Benchmark scorer tests passed");
	}

	private static JSONObject identityBenchmark(double expected) {
		JSONArray inputs = new JSONArray().put(new JSONObject().put("name", "x").put("type", "Number"));
		JSONArray outputs = new JSONArray().put(new JSONObject().put("name", "y").put("type", "Number"));
		JSONObject comparison = new JSONObject().put("Number", new JSONObject().put("mode", "numeric")
				.put("absolute_tolerance", 1e-9).put("relative_tolerance", 1e-9));
		JSONObject verification = new JSONObject().put("comparison", comparison).put("cases",
				new JSONArray().put(new JSONObject().put("inputs", new JSONObject().put("x", 5))
						.put("expected", new JSONObject().put("y", expected))));
		JSONObject scoring = new JSONObject().put("command_execution", new JSONObject().put("points", 10))
				.put("self_containment", new JSONObject().put("points", 10))
				.put("interface", new JSONObject().put("points", 20))
				.put("behavior", new JSONObject().put("points", 60));
		return new JSONObject().put("interface", new JSONObject().put("inputs", inputs).put("outputs", outputs))
				.put("verification", verification).put("scoring", scoring);
	}

	private static JSONObject run(String model, String reasoning, double diagnosticScore, double... promptScores) {
		JSONArray results = new JSONArray();
		for (double score : promptScores) results.put(new JSONObject().put("score", score).put("max_score", 100));
		return new JSONObject().put("model", model).put("reasoning_effort", reasoning).put("score", diagnosticScore)
				.put("prompt_count", results.length()).put("results", results)
				.put("verification_mode", BenchmarkRunner.VERIFICATION_MODE);
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
