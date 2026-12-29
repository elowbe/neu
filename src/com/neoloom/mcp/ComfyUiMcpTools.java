package com.neoloom.mcp;

import static com.neoloom.mcp.NeuMcpTools.prop;
import static com.neoloom.mcp.NeuMcpTools.schema;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.NodeLoader;
import com.loom.comfyui.ComfyWorkflowProcessor;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpServer.CallContext;
import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;

/** Lazy adapter for the same ComfyUI API used by workflow nodes. */
final class ComfyUiMcpTools {
	static final String PROMPT = """

			ComfyUI workflows: check installed files with comfyui_models and exact class_type, inputs and output
			slots with comfyui_nodes. Author an API prompt keyed by string node IDs. Each value has class_type
			and inputs. Link an input with ["source_id", zero_based_output_slot]. Include an output node such as
			SaveImage. An exported ComfyUI UI workflow also works.
			- Call comfyui_create_workflow with the workflow object to get a workflow_ref such as $r1.workflow.
			- When asked to add or build a workflow in Neu, call comfyui_add_node with the returned reference,
			  e.g. {"workflow_ref":"$r1.workflow","title":"Image generator"}. This embeds one editable
			  AutoComfyUIWorkflowNode with inputs from the original workflow. Generic MagicHand
			  create leaves those inputs empty. Use the returned node_id and exact terminal labels with
			  run_magichand to wire it (e.g. connect 123 "image-0" 456 "image"). Verify with get_graph.
			- Creating and adding do not generate media. When generation or testing is requested, use comfyui_run
			  with the same workflow_ref, or run_graph for the wired graph. Inspect results with get_tool_output,
			  save files with save_tool_output. A successful comfyui_run also returns a reusable workflow_ref.
			  If ComfyUI is offline, report this. You can still embed an API prompt with known node inputs.
			""";
	private final ToolOutputs outputs;
	private final ExecutorService workers;
	private final NeuMcpTools.GraphHost graphs;

	ComfyUiMcpTools(ToolOutputs outputs, ExecutorService workers, NeuMcpTools.GraphHost graphs) {
		this.graphs = graphs;
		this.outputs = outputs;
		this.workers = workers;
	}

	List<Tool> tools() {
		return List.of(
				new Tool("comfyui_models", "ComfyUI models", "List model folders or installed files in one folder.",
						schema(new JSONObject().put("folder", prop("string", "Optional folder, e.g. checkpoints or loras."))),
						NeuMcpTools.readOnly(), (args, context) -> ToolResult.ok(McpAgent.excerpt(
								models(args.optString("folder").strip()), 32000))),
				new Tool("comfyui_nodes", "ComfyUI nodes", "Find installed node classes or inspect one class's schema.",
						schema(new JSONObject().put("query", prop("string", "Filter class names by substring."))
								.put("class_type", prop("string", "Exact class name for input and output details."))),
						NeuMcpTools.readOnly(), (args, context) -> nodes(args)),
				new Tool("comfyui_create_workflow", "Create ComfyUI workflow",
						"Check the workflow structure and keep the original JSON in this conversation. Returns a "
								+ "workflow_ref for comfyui_add_node, comfyui_run or save_tool_output. Does not run it.",
						schema(new JSONObject().put("workflow", workflowProperty()), "workflow"), null, this::create),
				new Tool("comfyui_add_node", "Add Auto ComfyUI node",
						"Embed a workflow as an editable AutoComfyUIWorkflowNode in this tab without running it. "
								+ "Pass either workflow_ref or workflow. Returns node_id and terminal names for MagicHand.",
						schema(workflowSource().put("title", prop("string", "Optional title on the node card."))
								.put("x", prop("number", "Optional horizontal canvas position."))
								.put("y", prop("number", "Optional vertical canvas position."))),
						null, graphs.editing(this::addNode)),
				new Tool("comfyui_run", "Run ComfyUI workflow",
						"Submit a workflow_ref or inline workflow. Include output nodes. Returns the workflow_ref "
								+ "and file references for get_tool_output or save_tool_output.",
						schema(workflowSource()), null, (args, context) ->
								// Stop interrupts history polling along with this turn's other connections.
								workers.submit(() -> run(args, context)).get()));
	}

	private static JSONObject workflowProperty() {
		return prop("object", "API prompt keyed by IDs with class_type and inputs per node, or exported UI workflow JSON.");
	}

	private static JSONObject workflowSource() {
		return new JSONObject().put("workflow", workflowProperty()).put("workflow_ref",
				prop("string", "A saved workflow reference such as $r1.workflow. Omit workflow when using this."));
	}

	private JSONObject source(JSONObject args, CallContext context) {
		String ref = args.optString("workflow_ref").strip();
		if (ref.isEmpty() && args.optJSONObject("workflow") != null) return args.getJSONObject("workflow");
		if (ref.isEmpty() || !args.isNull("workflow"))
			throw new IllegalArgumentException("Provide exactly one of workflow or workflow_ref.");
		var entry = outputs.get(context, ref);
		if (entry == null || !(entry.value() instanceof JSONObject document))
			throw new IllegalArgumentException("No workflow JSON with reference " + ref + " in this conversation.");
		return document;
	}

	private static JSONObject compile(JSONObject document) throws Exception {
		JSONObject prompt = ComfyWorkflowProcessor.toApiPrompt(document,
				ComfyWorkflowProcessor.isUiWorkflow(document) ? LoomComfyUI.getObjectInfo() : null);
		if (prompt.isEmpty()) throw new IllegalArgumentException("The workflow has no executable nodes.");
		for (String id : prompt.keySet()) {
			JSONObject node = prompt.getJSONObject(id);
			if (id.isBlank() || node.getString("class_type").isBlank())
				throw new IllegalArgumentException("Every node needs an ID and a nonempty class_type.");
			node.getJSONObject("inputs");
		}
		return prompt;
	}

	private ToolResult create(JSONObject args, CallContext context) throws Exception {
		JSONObject document = args.getJSONObject("workflow");
		int count = compile(document).length();
		if (workers.isShutdown()) return ToolResult.error("This run ended.");
		String ref = outputs.put(context, outputs.beginRun(context), "comfyui_create_workflow", "workflow", document);
		return ToolResult.ok("Created workflow_ref " + ref + " (" + count + " nodes). "
				+ "Pass it to comfyui_add_node to embed the workflow in Neu.",
				new JSONObject().put("workflow_ref", ref).put("node_count", count));
	}

	private ToolResult addNode(JSONObject args, CallContext context) throws Exception {
		NeuGraph editor = graphs.graph(context.token());
		if (editor == null || editor.graph == null || editor.isDestroyed())
			return ToolResult.error("Open a graph before adding a workflow.");
		NeuMcpTools.ensureEditable(editor);
		Graph target = editor.graph;
		JSONObject document = source(args, context);
		compile(document);
		// Constructors register immediately. Stage off the live graph while ComfyUI supplies input metadata.
		var node = (AutoComfyUIWorkflowNode) NodeLoader.createNewComfyUINode(new Graph(), document);
		if (node.properties.has("workflowConversionWarning"))
			return ToolResult.error("Cannot build workflow inputs: " + node.properties.getString("workflowConversionWarning"));
		if (workers.isShutdown() || graphs.graph(context.token()) != editor || editor.graph != target)
			return ToolResult.error("The run ended or the open graph changed.");
		NeuMcpTools.ensureEditable(editor);
		String title = args.optString("title").strip();
		if (title.isEmpty()) title = "ComfyUI Workflow";
		double x = target.getNodeList().stream().mapToDouble(Node::getX).max().orElse(-500) + 500;
		node.properties.put("title", title).put("x", args.optDouble("x", x)).put("y", args.optDouble("y", 0));
		editor.addWorkflowNode(node);

		JSONObject result = new JSONObject().put("node_id", node.getID()).put("title", title)
				.put("type", node.getClass().getSimpleName());
		JSONArray inputLabels = new JSONArray(), outputLabels = new JSONArray();
		for (var attribute : node.getAttributes())
			(attribute.isInput() ? inputLabels : outputLabels).put(attribute.label);
		result.put("inputs", inputLabels).put("outputs", outputLabels);
		return ToolResult.ok("Added Auto ComfyUI node. Use these labels with run_magichand.\n" + result, result);
	}

	static String models(String folder) throws Exception {
		if (folder.equals(".") || folder.equals("..") || folder.contains("/") || folder.contains("\\"))
			throw new IllegalArgumentException("Use a single ComfyUI model folder name.");
		String path = folder.isEmpty() ? "" : "/" + URLEncoder.encode(folder, StandardCharsets.UTF_8).replace("+", "%20");
		var request = HttpRequest.newBuilder(URI.create(LoomComfyUI.baseUrl() + "/models" + path))
				.timeout(Duration.ofSeconds(10)).build();
		try (var client = HttpClient.newHttpClient()) {
			var response = client.send(request, HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() != 200) throw new IOException("ComfyUI /models returned HTTP " + response.statusCode());
			String body = response.body().strip();
			if (body.startsWith("[")) return new JSONArray(body).toString();
			JSONObject result = new JSONObject(body);
			if (result.has("error")) throw new IOException(result.optString("error"));
			return result.toString();
		} catch (java.net.ConnectException e) {
			throw new IOException("Cannot reach ComfyUI. Start it or check the URL in Settings.", e);
		}
	}

	private static ToolResult nodes(JSONObject args) throws Exception {
		JSONObject info = LoomComfyUI.getObjectInfo();
		String type = args.optString("class_type").strip();
		if (!type.isEmpty()) {
			if (info.optJSONObject(type) == null) return ToolResult.error("Unknown ComfyUI class " + type);
			return ToolResult.ok(McpAgent.excerpt(info.get(type).toString(), 32000));
		}
		String query = args.optString("query").strip().toLowerCase(Locale.ROOT);
		var matches = info.keySet().stream().filter(name -> info.optJSONObject(name) != null)
				.filter(name -> name.toLowerCase(Locale.ROOT).contains(query)).sorted().toList();
		return ToolResult.ok(matches.size() + " matches (first 200): " + String.join(", ", matches.stream().limit(200).toList()));
	}

	private ToolResult run(JSONObject args, CallContext context) throws Exception {
		JSONObject workflow = source(args, context);
		JSONObject prompt = compile(workflow);
		boolean ui = ComfyWorkflowProcessor.isUiWorkflow(workflow);
		if (workers.isShutdown()) return ToolResult.error("This run ended.");
		var result = LoomComfyUI.sendRequestResult(prompt, ui ? workflow.optJSONObject("workflow", workflow) : null, 900);
		if (result.error != null) return ToolResult.error(McpAgent.excerpt(result.error.toString(), 4000));
		if (workers.isShutdown()) return ToolResult.error("This run ended.");
		int run = outputs.beginRun(context);
		String workflowRef = args.optString("workflow_ref").strip();
		if (workflowRef.isEmpty()) workflowRef = outputs.put(context, run, "comfyui_run", "workflow", workflow);
		StringBuilder text = new StringBuilder("Workflow completed. workflow_ref ").append(workflowRef);
		if (result.files.isEmpty()) text.append("\nNo downloadable files.");
		for (var file : result.files) {
			String ref = outputs.put(context, run, "comfyui_run", file.getName(), file);
			text.append("\n").append(ref).append(" ").append(file.getAbsolutePath());
		}
		return ToolResult.ok(text.toString(), new JSONObject().put("workflow_ref", workflowRef));
	}
}
