package com.neoloom.benchmark;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Writes the request Neu's MCP agent gets for one benchmark, from the entry's
 * task, interface and verification cases. It tells the agent what is graded and
 * how to check its own work the same way, so a run measures how well the agent
 * builds graphs rather than how well it guesses the rules.
 */
public final class BenchmarkPrompts {
	private BenchmarkPrompts() {
	}

	public static String agentPrompt(JSONObject benchmark) {
		JSONObject contract = benchmark.getJSONObject("interface");
		JSONArray inputs = contract.getJSONArray("inputs");
		JSONArray outputs = contract.getJSONArray("outputs");
		JSONArray cases = benchmark.getJSONObject("verification").getJSONArray("cases");

		StringBuilder prompt = new StringBuilder();
		prompt.append("This is an automated benchmark: nobody will answer questions, so work on your own until the "
				+ "graph is finished.\n\n");
		prompt.append("Build the solution directly in the graph that is open in Neu (it starts empty), using "
				+ "run_magichand. Only that open graph is graded: do not use edit_submodule, submodules or installed "
				+ "modules.\n\n");
		prompt.append("Task: ").append(benchmark.getString("task").strip()).append("\n\n");

		prompt.append("Interface. Create exactly these Module Input and Module Output nodes, with these labels and "
				+ "types, and no others:\n");
		for (int i = 0; i < inputs.length(); i++) {
			JSONObject input = inputs.getJSONObject(i);
			prompt.append("  createinput ").append(magicHandType(input.getString("type"))).append(' ')
					.append(label(input.getString("name"))).append('\n');
		}
		for (int i = 0; i < outputs.length(); i++) {
			JSONObject output = outputs.getJSONObject(i);
			prompt.append("  createoutput ").append(magicHandType(output.getString("type"))).append(' ')
					.append(label(output.getString("name"))).append('\n');
		}

		prompt.append("\nTest cases (inputs -> expected outputs):\n");
		for (int i = 0; i < cases.length(); i++) {
			JSONObject testCase = cases.getJSONObject(i);
			prompt.append("  ").append(testCase.getJSONObject("inputs")).append(" -> ")
					.append(testCase.getJSONObject("expected")).append('\n');
		}
		prompt.append("Implement the general rule; do not hard-code or special-case these inputs.\n\n");

		prompt.append("Rules: the graph must be deterministic and self-contained. Do not use nodes that read files, "
				+ "the network, environment variables, the clock or randomness, or that call an AI model or API.\n\n");

		JSONObject first = cases.isEmpty() ? null : cases.getJSONObject(0);
		JSONObject firstInputs = first == null ? new JSONObject() : first.getJSONObject("inputs");
		JSONObject firstExpected = first == null ? new JSONObject() : first.getJSONObject("expected");
		List<String> outputNames = new ArrayList<>();
		for (int i = 0; i < outputs.length(); i++) {
			outputNames.add(outputs.getJSONObject(i).getString("name"));
		}
		prompt.append("How it is graded: for each test case, the inputs are set on the Module Input nodes, the graph "
				+ "is run, and the values of the Module Output nodes (").append(String.join(", ", outputNames))
				.append(") are compared with the expected ones (numbers within 1e-9). Check each case the same way, "
						+ "for example run_graph {\"inputs\": ")
				.append(firstInputs).append(", \"expected\": ").append(firstExpected)
				.append("}: its \"Check:\" line says whether every output matches. Fix the graph until every test "
						+ "case matches, then stop and reply with a one-line summary.");
		return prompt.toString();
	}

	/** The createinput/createoutput type for a benchmark interface type. */
	static String magicHandType(String type) {
		return switch (type) {
		case "True/False" -> "Boolean";
		case "Number", "Text", "List", "JSON", "Boolean" -> type;
		default -> "Any";
		};
	}

	private static String label(String name) {
		return name.matches("[A-Za-z_][A-Za-z0-9_]*") ? name : "\"" + name.replace("\"", "\\\"") + "\"";
	}
}
