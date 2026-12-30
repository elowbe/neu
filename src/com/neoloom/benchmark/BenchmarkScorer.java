package com.neoloom.benchmark;

import java.lang.reflect.Array;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.GraphExecutor;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleOutputNode;

/** Deterministic scorer for the contracts embedded in benchmarks.json. */
public final class BenchmarkScorer {
	private static final double PERFECT_SCORE_EPSILON = 0.000001;

	@FunctionalInterface
	public interface VerificationCaseRunner {
		JSONObject run(JSONObject inputs, JSONArray outputContract) throws Exception;
	}
	private static final String[] FORBIDDEN_NODE_FRAGMENTS = { "readfile", "writefile", "directory", "http",
			"curl", "browser", "websearch", "download", "upload", "environmentvariable", "random", "clock",
			"datenode", "uuid", "openai", "openrouter", "anthropic", "claude", "ollama", "gemini", "groq", "codingagent",
			"modulenode" };
	private static final String[] FORBIDDEN_SCRIPT_FRAGMENTS = { "java.io", "java.net", "java.nio.file",
			"system.getenv", "system.getproperty", "system.currenttimemillis", "system.nanotime", "math.random",
			"java.util.random", "securerandom", "instant.now", "localdate.now", "localdatetime.now", "new date(",
			"runtime.getruntime", "processbuilder", "httpclient", "urlconnection", "socket(", "import random",
			"time.time(", "requests.", "urllib.", "open(" };

	private BenchmarkScorer() { }

	public static JSONObject score(JSONObject benchmark, Graph graph, Object[] commandResults, String response) {
		return score(benchmark, graph, commandResults, response, ignored -> { });
	}

	public static JSONObject score(JSONObject benchmark, Graph graph, Object[] commandResults, String response,
			Consumer<Graph> activeGraphObserver) {
		JSONObject graphJSON = graph == null ? new JSONObject().put("nodes", new JSONArray()) : graph.toJSON();
		return scoreWithVerifier(benchmark, graph, commandResults, response,
				(inputs, outputContract) -> runHeadlessCase(graphJSON, inputs, outputContract, activeGraphObserver));
	}

	/** Scores structure normally while obtaining behavior from Neu's editor runtime. */
	public static JSONObject scoreWithVerifier(JSONObject benchmark, Graph graph, Object[] commandResults,
			String response, VerificationCaseRunner caseRunner) {
		return scoreGraph(benchmark, graph, findCommandFailure(commandResults, response), caseRunner);
	}

	/**
	 * Scores the graph an MCP agent left in the editor. The command-execution part
	 * is earned when the agent run finished on its own; {@code agentFailure} says
	 * why it did not (stopped, timed out, the agent errored), or is null.
	 */
	public static JSONObject scoreAgentRun(JSONObject benchmark, Graph graph, String agentFailure,
			VerificationCaseRunner caseRunner) {
		return scoreGraph(benchmark, graph, agentFailure, caseRunner);
	}

	private static JSONObject scoreGraph(JSONObject benchmark, Graph graph, String commandFailure,
			VerificationCaseRunner caseRunner) {
		if (caseRunner == null) throw new IllegalArgumentException("A verification case runner is required");
		JSONObject scoring = benchmark.getJSONObject("scoring");
		// "completion" in v2 suites; script-era suites called it command_execution.
		double commandMax = points(scoring, "completion", points(scoring, "command_execution", 10));
		double containmentMax = points(scoring, "self_containment", 10);
		double interfaceMax = points(scoring, "interface", 20);
		double behaviorMax = points(scoring, "behavior", 60);

		double commandScore = commandFailure == null ? commandMax : 0;
		JSONObject graphJSON = graph == null ? new JSONObject().put("nodes", new JSONArray()) : graph.toJSON();
		String containmentFailure = findContainmentFailure(graphJSON);
		double containmentScore = containmentFailure == null ? containmentMax : 0;

		JSONObject contract = benchmark.getJSONObject("interface");
		JSONArray expectedInputs = contract.getJSONArray("inputs");
		JSONArray expectedOutputs = contract.getJSONArray("outputs");
		String interfaceFailure = findInterfaceFailure(graph, expectedInputs, expectedOutputs);
		double interfaceScore = interfaceFailure == null ? interfaceMax : 0;

		JSONObject behavior = scoreBehavior(benchmark, expectedOutputs, behaviorMax, caseRunner);
		double behaviorScore = behavior.getDouble("score");
		double total = commandScore + containmentScore + interfaceScore + behaviorScore;

		JSONObject parts = new JSONObject();
		parts.put(scoring.has("completion") ? "completion" : "command_execution",
				part(commandScore, commandMax, commandFailure));
		parts.put("self_containment", part(containmentScore, containmentMax, containmentFailure));
		parts.put("interface", part(interfaceScore, interfaceMax, interfaceFailure));
		parts.put("behavior", behavior);
		double maxScore = commandMax + containmentMax + interfaceMax + behaviorMax;
		return new JSONObject().put("score", round(total)).put("max_score", round(maxScore))
				.put("passed", isStrictPass(total, maxScore)).put("parts", parts);
	}

	/** Runs each verification case on a copy of {@code graph} without the editor. */
	public static VerificationCaseRunner headlessCaseRunner(Graph graph) {
		JSONObject graphJSON = graph == null ? new JSONObject().put("nodes", new JSONArray()) : graph.toJSON();
		return (inputs, outputContract) -> runHeadlessCase(graphJSON, inputs, outputContract, ignored -> { });
	}

	private static JSONObject runHeadlessCase(JSONObject graphJSON, JSONObject inputs, JSONArray outputContract,
			Consumer<Graph> activeGraphObserver) {
		GraphExecutor executor = GraphExecutor.fromJSON(graphJSON.toString());
		try {
			activeGraphObserver.accept(executor.getGraph());
			for (String name : inputs.keySet()) executor.setInput(name, inputs.get(name));
			executor.execute();
			JSONObject outputs = new JSONObject();
			for (int i = 0; i < outputContract.length(); i++) {
				String name = outputContract.getJSONObject(i).getString("name");
				outputs.put(name, JSONObject.wrap(executor.getOutput(name)));
			}
			return outputs;
		} finally {
			executor.getGraph().stop();
		}
	}

	/** A benchmark passes only when it earns every available rubric point. */
	public static boolean isStrictPass(JSONObject result) {
		if (result == null || !isStrictPass(result.optDouble("score", Double.NaN),
				result.optDouble("max_score", 100))) return false;
		// New results retain the unrounded scorer decision. Older results have no
		// top-level flag and are safely derived from their stored numeric grade.
		return !result.has("passed") || result.optBoolean("passed");
	}

	public static boolean isStrictPass(double score, double maxScore) {
		return Double.isFinite(score) && Double.isFinite(maxScore) && maxScore > 0
				&& Math.abs(score - maxScore) < PERFECT_SCORE_EPSILON;
	}

	private static double points(JSONObject scoring, String part, double fallback) {
		return scoring.optJSONObject(part) == null ? fallback : scoring.getJSONObject(part).optDouble("points", fallback);
	}

	private static JSONObject part(double score, double max, String failure) {
		JSONObject result = new JSONObject().put("score", round(score)).put("max_score", round(max))
				.put("passed", failure == null);
		if (failure != null) result.put("failure", failure);
		return result;
	}

	private static String findCommandFailure(Object[] results, String response) {
		if (response == null || response.isBlank()) return "The model returned an empty response.";
		if (response.contains("```") || response.stripLeading().startsWith("<")) {
			return "The response was not a commands-only Magic Hand program.";
		}
		if (results == null || results.length == 0) return "Magic Hand returned no command results.";
		for (int i = 0; i < results.length; i++) {
			if (!(results[i] instanceof String text)) continue;
			String normalized = text.trim().toLowerCase();
			if (normalized.startsWith("error") || normalized.startsWith("invalid")
					|| normalized.startsWith("usage:") || normalized.startsWith("unknown")
					|| normalized.startsWith("no ") || normalized.startsWith("cannot")
					|| normalized.startsWith("could not") || normalized.startsWith("failed")
					|| normalized.equals("empty script")) {
				return "Command " + (i + 1) + " returned: " + text.trim();
			}
		}
		return null;
	}

	private static String findContainmentFailure(JSONObject graphJSON) {
		JSONArray nodes = graphJSON.optJSONArray("nodes");
		if (nodes == null) return "The generated graph has no node list.";
		for (int i = 0; i < nodes.length(); i++) {
			JSONObject node = nodes.optJSONObject(i);
			if (node == null) continue;
			String className = node.optString("class").toLowerCase();
			for (String fragment : FORBIDDEN_NODE_FRAGMENTS) {
				if (className.contains(fragment)) return "Forbidden external-state node: " + node.optString("class");
			}
			JSONObject properties = node.optJSONObject("properties");
			if (properties == null) continue;
			String script = properties.optString("script", properties.optString("quick_script", "")).toLowerCase();
			for (String fragment : FORBIDDEN_SCRIPT_FRAGMENTS) {
				if (script.contains(fragment)) return "Script accesses forbidden external or nondeterministic state: " + fragment;
			}
		}
		return null;
	}

	private static String findInterfaceFailure(Graph graph, JSONArray expectedInputs, JSONArray expectedOutputs) {
		if (graph == null) return "No graph was produced.";
		Map<String, Class<?>> actualInputs = new LinkedHashMap<>();
		Map<String, Class<?>> actualOutputs = new LinkedHashMap<>();
		int inputCount = 0;
		int outputCount = 0;
		for (Node node : graph.getNodeList()) {
			if (node instanceof ModuleInputNode input) {
				inputCount++;
				if (actualInputs.put(input.label, input.type) != null) return "Duplicate module input named '" + input.label + "'.";
			}
			if (node instanceof ModuleOutputNode output) {
				outputCount++;
				if (actualOutputs.put(output.label, output.type) != null) return "Duplicate module output named '" + output.label + "'.";
			}
		}
		if (inputCount != expectedInputs.length()) {
			return "Expected " + expectedInputs.length() + " module inputs but found " + inputCount + ".";
		}
		if (outputCount != expectedOutputs.length()) {
			return "Expected " + expectedOutputs.length() + " module outputs but found " + outputCount + ".";
		}
		String failure = compareEndpoints("input", expectedInputs, actualInputs);
		return failure == null ? compareEndpoints("output", expectedOutputs, actualOutputs) : failure;
	}

	private static String compareEndpoints(String kind, JSONArray expected, Map<String, Class<?>> actual) {
		if (actual.size() != expected.length()) {
			return "Expected " + expected.length() + " module " + kind + "s but found " + actual.size() + ".";
		}
		for (int i = 0; i < expected.length(); i++) {
			JSONObject endpoint = expected.getJSONObject(i);
			String name = endpoint.getString("name");
			Class<?> type = actual.get(name);
			if (type == null) return "Missing module " + kind + " named '" + name + "'.";
			if (!compatible(endpoint.getString("type"), type)) {
				return "Module " + kind + " '" + name + "' has type " + type.getTypeName() + " instead of "
						+ endpoint.getString("type") + ".";
			}
		}
		return null;
	}

	private static boolean compatible(String expected, Class<?> actual) {
		return switch (expected) {
		case "Number" -> Number.class.isAssignableFrom(actual) || (actual.isPrimitive() && actual != boolean.class);
		case "Text" -> actual == String.class || CharSequence.class.isAssignableFrom(actual);
		case "True/False" -> actual == Boolean.class || actual == boolean.class;
		case "List" -> actual == JSONArray.class || Collection.class.isAssignableFrom(actual) || actual.isArray();
		case "JSON" -> actual == JSONObject.class || Map.class.isAssignableFrom(actual);
		default -> true;
		};
	}

	private static JSONObject scoreBehavior(JSONObject benchmark, JSONArray outputContract, double maxScore,
			VerificationCaseRunner caseRunner) {
		JSONArray cases = benchmark.getJSONObject("verification").getJSONArray("cases");
		JSONObject comparison = benchmark.getJSONObject("verification").getJSONObject("comparison");
		JSONArray caseResults = new JSONArray();
		double score = 0;
		double casePoints = cases.length() == 0 ? 0 : maxScore / cases.length();
		for (int caseIndex = 0; caseIndex < cases.length(); caseIndex++) {
			if (Thread.currentThread().isInterrupted()) throw new CancellationException("Benchmark prompt interrupted");
			JSONObject testCase = cases.getJSONObject(caseIndex);
			JSONObject expected = testCase.getJSONObject("expected");
			JSONObject outputs = new JSONObject();
			JSONArray failures = new JSONArray();
			double earned = 0;
			try {
				JSONObject caseOutputs = caseRunner.run(testCase.getJSONObject("inputs"), outputContract);
				if (caseOutputs == null) caseOutputs = new JSONObject();
				double outputPoints = outputContract.length() == 0 ? 0 : casePoints / outputContract.length();
				for (int outputIndex = 0; outputIndex < outputContract.length(); outputIndex++) {
					JSONObject endpoint = outputContract.getJSONObject(outputIndex);
					String name = endpoint.getString("name");
					Object actual = caseOutputs.opt(name);
					outputs.put(name, JSONObject.wrap(actual));
					if (matches(expected.opt(name), actual, endpoint.getString("type"), comparison)) {
						earned += outputPoints;
					} else {
						failures.put(name + ": expected " + printable(expected.opt(name)) + ", got " + printable(actual));
					}
				}
			} catch (CancellationException error) {
				throw error;
			} catch (Throwable error) {
				failures.put(error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage()));
			}
			score += earned;
			caseResults.put(new JSONObject().put("index", caseIndex + 1).put("score", round(earned))
					.put("max_score", round(casePoints)).put("passed", failures.isEmpty()).put("actual", outputs)
					.put("failures", failures));
		}
		return new JSONObject().put("score", round(score)).put("max_score", round(maxScore))
				.put("passed", isStrictPass(score, maxScore)).put("cases", caseResults);
	}

	private static boolean matches(Object expected, Object actual, String type, JSONObject comparison) {
		if (expected == JSONObject.NULL) expected = null;
		if (actual == JSONObject.NULL) actual = null;
		if (expected == null || actual == null) return expected == actual;
		JSONObject rules = comparison.optJSONObject(type);
		double absolute = rules == null ? 1e-9 : rules.optDouble("absolute_tolerance",
				rules.optDouble("numeric_absolute_tolerance", 1e-9));
		double relative = rules == null ? 1e-9 : rules.optDouble("relative_tolerance",
				rules.optDouble("numeric_relative_tolerance", 1e-9));
		return deepEquals(expected, actual, absolute, relative);
	}

	/**
	 * Whether a value matches an expected one the way the benchmark grades by
	 * default: numbers within 1e-9 (absolute or relative), lists and objects
	 * element by element, anything else exactly.
	 */
	public static boolean sameValue(Object expected, Object actual) {
		return deepEquals(expected, actual, 1e-9, 1e-9);
	}

	private static boolean deepEquals(Object expected, Object actual, double absolute, double relative) {
		if (expected == JSONObject.NULL) expected = null;
		if (actual == JSONObject.NULL) actual = null;
		if (expected == null || actual == null) return expected == actual;
		if (expected instanceof Number left && actual instanceof Number right) {
			double a = left.doubleValue();
			double b = right.doubleValue();
			return Double.isFinite(a) && Double.isFinite(b)
					&& Math.abs(a - b) <= Math.max(absolute, relative * Math.abs(a));
		}
		if (expected instanceof JSONArray array) {
			JSONArray other = asArray(actual);
			if (other == null || array.length() != other.length()) return false;
			for (int i = 0; i < array.length(); i++) {
				if (!deepEquals(array.opt(i), other.opt(i), absolute, relative)) return false;
			}
			return true;
		}
		if (expected instanceof JSONObject object) {
			JSONObject other = actual instanceof JSONObject json ? json : null;
			if (other == null || !object.keySet().equals(other.keySet())) return false;
			for (String key : object.keySet()) {
				if (!deepEquals(object.opt(key), other.opt(key), absolute, relative)) return false;
			}
			return true;
		}
		return expected.equals(actual);
	}

	private static JSONArray asArray(Object value) {
		if (value instanceof JSONArray array) return array;
		if (value instanceof Collection<?> collection) return new JSONArray(collection);
		if (value != null && value.getClass().isArray()) {
			JSONArray result = new JSONArray();
			for (int i = 0; i < Array.getLength(value); i++) result.put(Array.get(value, i));
			return result;
		}
		return null;
	}

	private static String printable(Object value) {
		return value == null || value == JSONObject.NULL ? "null" : String.valueOf(value);
	}

	private static double round(double value) {
		return Math.round(value * 1000d) / 1000d;
	}
}
