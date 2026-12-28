package com.neoloom.mcp;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

import org.json.JSONObject;

import com.loom.ProjectResources;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpServer.CallContext;
import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;
import com.neoloom.project.NeuProject;

/**
 * Turns the user's {@link CustomAgentTool}s into MCP tools. Each call loads the
 * .neu file fresh (so edits to it apply on the next call), sets its Module Input
 * nodes from the arguments, runs it headless and reports its Module Output
 * values, images attached. A graph saved inside a Neu project resolves
 * {@code res/} against that project, as the Tools menu does.
 */
final class CustomAgentTools {

	static final String TIMEOUT_ARGUMENT = "timeout_seconds";
	private static final int DEFAULT_TIMEOUT_SECONDS = 120;
	private static final int MAX_TIMEOUT_SECONDS = 900;
	/** Text shown per output: this much in all, shared out, within the bounds below. */
	private static final int TOTAL_OUTPUT_CHARS = 40_000;
	private static final int MAX_OUTPUT_CHARS = 8_000;
	private static final int MIN_OUTPUT_CHARS = 600;

	private CustomAgentTools() {
	}

	/** An argument of the tool: a JSON-safe key standing for a Module Input's label. */
	private record Argument(String key, String label, ModuleCatalog.Endpoint endpoint) {
	}

	/**
	 * Builds the MCP tool for {@code tool}, published as {@code toolName}.
	 *
	 * @param cancelled true for tokens whose run the user stopped
	 */
	static Tool toMcpTool(CustomAgentTool tool, String toolName, Predicate<String> cancelled, ToolOutputs outputs)
			throws Exception {
		File file = tool.file().getAbsoluteFile();
		ModuleCatalog.Module module = ModuleCatalog.parse(file.getParentFile().toPath(), file.toPath(),
				new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8)));
		Map<String, Argument> arguments = arguments(module.inputs());

		JSONObject properties = new JSONObject();
		for (Argument argument : arguments.values()) {
			properties.put(argument.key(), property(argument));
		}
		if (!properties.has(TIMEOUT_ARGUMENT)) {
			properties.put(TIMEOUT_ARGUMENT, NeuMcpTools.prop("integer", "Stop the run after this many seconds "
					+ "(default " + DEFAULT_TIMEOUT_SECONDS + ", max " + MAX_TIMEOUT_SECONDS + ")."));
		}

		JSONObject annotations = new JSONObject().put("readOnlyHint", false)
				.put("destructiveHint", false).put("idempotentHint", false).put("openWorldHint", true);
		return new Tool(toolName, tool.name(), description(tool, file, module), NeuMcpTools.schema(properties),
				annotations, (args, context) -> run(tool, toolName, file, arguments, args, context, cancelled, outputs),
				context -> true, tool.usageSource());
	}

	private static String description(CustomAgentTool tool, File file, ModuleCatalog.Module module) {
		StringBuilder out = new StringBuilder();
		out.append(tool.description().isBlank() ? "Runs the user's Neu graph " + file.getName() + "."
				: tool.description());
		out.append("\n\n(A tool the user added: it runs the Neu graph ").append(file.getName())
				.append(" headless and returns its outputs. It does not change the open graph.");
		if (module.outputs().isEmpty()) {
			out.append(" The graph has no Module Output nodes, so the result only says whether it finished.");
		} else {
			List<String> outputs = new ArrayList<>();
			for (ModuleCatalog.Endpoint output : module.outputs()) {
				outputs.add(output.label() + " (" + output.type() + ")");
			}
			out.append(" Outputs: ").append(String.join(", ", outputs)).append('.');
			out.append(" Each output comes back with a reference ($rN.<output>): pass it as an argument of any "
					+ "of the user's tools to chain them, inspect it with get_tool_output, or write it to a file "
					+ "with save_tool_output.");
		}
		return out.append(')').toString();
	}

	/** JSON-safe argument keys for the inputs, in the order the module node shows them. */
	private static Map<String, Argument> arguments(List<ModuleCatalog.Endpoint> inputs) {
		Map<String, Argument> arguments = new LinkedHashMap<>();
		int index = 1;
		for (ModuleCatalog.Endpoint input : inputs) {
			String base = input.label().trim().replaceAll("[^A-Za-z0-9_.-]+", "_").replaceAll("^_+|_+$", "");
			if (base.isEmpty()) {
				base = "input_" + index;
			}
			if (base.length() > 60) {
				base = base.substring(0, 60);
			}
			String key = base;
			for (int n = 2; arguments.containsKey(key) || key.equals(TIMEOUT_ARGUMENT); n++) {
				key = base + "_" + n;
			}
			arguments.put(key, new Argument(key, input.label(), input));
			index++;
		}
		return arguments;
	}

	private static JSONObject property(Argument argument) {
		ModuleCatalog.Endpoint input = argument.endpoint();
		String type = switch (input.type()) {
		case "Number" -> "number";
		case "True/False" -> "boolean";
		case "Text", "Select", "File", "Image", "Video", "Audio" -> "string";
		case "JSON" -> "object";
		case "List" -> "array";
		default -> null;
		};
		StringBuilder description = new StringBuilder();
		if (!argument.key().equals(argument.label())) {
			description.append("Input '").append(argument.label()).append("'. ");
		}
		description.append(switch (input.type()) {
		case "Image", "Video", "Audio", "File" -> input.type() + ": an absolute file path.";
		case "Any" -> "Any value.";
		default -> input.type() + ".";
		});
		if (!input.options().isBlank()) {
			description.append(" One of: ").append(String.join(", ", input.options().split("\\R"))).append('.');
		}
		description.append(input.defaultValue().isBlank() ? " Optional."
				: " Optional, defaults to " + NeuMcpTools.truncate(input.defaultValue(), 200) + ".");
		description.append(" Or a tool output reference such as $r1.").append(input.type().equals("Image")
				? "image" : "result").append(" to pass an earlier output in as is.");
		JSONObject property = new JSONObject().put("description", description.toString());
		if (type != null) {
			// A reference is a string, so typed inputs accept one too.
			property.put("type", type.equals("string") ? type : new org.json.JSONArray().put(type).put("string"));
		}
		return property;
	}

	private static ToolResult run(CustomAgentTool tool, String toolName, File file, Map<String, Argument> arguments,
			JSONObject args, CallContext context, Predicate<String> cancelled, ToolOutputs store) throws Exception {
		if (!file.isFile()) {
			return ToolResult.error("The graph for tool '" + toolName + "' no longer exists: " + file
					+ ". Tell the user to fix it in Settings > Agent Tools.");
		}
		Predicate<CallContext> stopped = c -> c != null && c.token() != null && cancelled.test(c.token());
		if (stopped.test(context)) {
			throw new IllegalStateException("The run was stopped by the user.");
		}
		int timeoutSeconds = NeuMcpTools.clamp(args.optInt(TIMEOUT_ARGUMENT, DEFAULT_TIMEOUT_SECONDS), 1,
				MAX_TIMEOUT_SECONDS);

		Map<String, Object> values = new LinkedHashMap<>();
		for (String key : args.keySet()) {
			Argument argument = arguments.get(key);
			if (argument != null) {
				try {
					values.put(argument.label(), store.resolve(context, args.get(key)));
				} catch (IllegalArgumentException missing) {
					return ToolResult.error("Argument '" + key + "': " + missing.getMessage());
				}
			}
		}

		Graph loom = Graph.fromJSON(new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8)));
		List<ModuleOutputNode> outputs = new ArrayList<>();
		for (Node node : loom.getNodeList()) {
			if (node instanceof ModuleInputNode input && values.containsKey(input.label)) {
				Object value = values.get(input.label);
				input.properties.put("quick_value", value == JSONObject.NULL ? null : value);
			} else if (node instanceof ModuleOutputNode output) {
				outputs.add(output);
			}
		}

		File projectRoot = NeuProject.findProjectRoot(file);
		NeuGraph.toolScope(projectRoot, file).bind(loom);
		Path resources = projectRoot == null ? null : new File(projectRoot, NeuProject.RES_DIR).toPath();
		long start = System.currentTimeMillis();
		Thread runner = new Thread(() -> ProjectResources.runWithRoot(resources, loom::execute),
				"AgentTool-" + toolName);
		runner.setDaemon(true);
		runner.start();
		long deadline = start + timeoutSeconds * 1000L;
		while (runner.isAlive() && System.currentTimeMillis() < deadline && !stopped.test(context)) {
			runner.join(25);
		}
		boolean finished = !runner.isAlive();
		String status = finished ? "finished"
				: stopped.test(context) ? "was stopped by the user"
						: "timed out after " + timeoutSeconds + "s and was stopped";

		StringBuilder out = new StringBuilder();
		out.append("Tool '").append(toolName).append("' ").append(status).append(" in ")
				.append(String.format(Locale.ROOT, "%.1f", (System.currentTimeMillis() - start) / 1000.0))
				.append("s.\n");
		outputs.sort((a, b) -> Double.compare(a.properties.optDouble("y", 0), b.properties.optDouble("y", 0)));
		// No cap on outputs or images: text is shared out across the outputs, and
		// the gallery sizes images (or contact sheets) to fit however many there are.
		int charsEach = Math.max(MIN_OUTPUT_CHARS,
				Math.min(MAX_OUTPUT_CHARS, TOTAL_OUTPUT_CHARS / Math.max(1, outputs.size())));
		NeuMcpTools.ValueRenderer renderer = new NeuMcpTools.ValueRenderer(charsEach, 0);
		ImageGallery gallery = new ImageGallery();
		renderer.imageSink = gallery::add;
		if (!outputs.isEmpty()) {
			out.append("Outputs (pass a reference to another tool, get_tool_output or save_tool_output):\n");
		}
		int run = outputs.isEmpty() ? 0 : store.beginRun(context);
		for (ModuleOutputNode output : outputs) {
			Object value;
			try {
				value = output.getAttribute("value").getValue();
			} catch (RuntimeException e) {
				out.append("- ").append(output.label).append(": (could not read the value: ").append(e.getMessage())
						.append(")\n");
				continue;
			}
			String ref = store.put(context, run, toolName, output.label, value);
			out.append("- ").append(output.label).append("  [").append(ref).append("]:\n");
			renderer.render(value, out, "  ", 0);
		}
		if (gallery.size() > 0) {
			out.append(gallery.note("get_tool_output with a reference (and items for a list) shows chosen ones "
					+ "larger")).append('\n');
		}
		List<String> errors = NeuMcpTools.collectErrors(loom);
		if (!errors.isEmpty()) {
			out.append("Node errors:\n");
			errors.forEach(error -> out.append("  - ").append(error).append('\n'));
		}
		loom.stop();
		if (!finished) {
			runner.join(3000);
		}
		return ToolResult.images(out.toString().trim(), gallery.encode(), !finished || !errors.isEmpty());
	}
}
