package com.neoloom.mcp;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.Video;
import com.loom.Audio;
import com.loom.NodeLoader;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.nodes.UiCanvasNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.NeuNode;
import com.neoloom.main.Submodules;
import com.neoloom.project.NeuProject;
import com.neoloom.mcp.McpServer.CallContext;
import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;

/**
 * The tools Neu exposes over MCP. Graph edits use MagicHand so users can
 * follow the agent’s changes on the canvas.
 */
public final class NeuMcpTools {

	/** What the tools need from the running app. */
	public interface GraphHost {
		/**
		 * The graph the run holding {@code token} edits, or null when it has none
		 * (for example because its tab was closed).
		 */
		NeuGraph graph(String token);

		/** The editor serializes changes to a shared graph across agent runs. */
		default McpServer.ToolHandler editing(McpServer.ToolHandler handler) {
			return handler;
		}

		/** Keep the original when a terminal's text or sampled frames cannot represent its value. */
		default String retainOutput(CallContext context, String label, Object value) {
			return null;
		}

		/** Creates a MagicHand on the graph and registers it for drawing. */
		MagicHand openMagicHand(NeuGraph graph);

		/** Unregisters and destroys a hand from {@link #openMagicHand}. */
		void closeMagicHand(MagicHand hand);
	}

	private static final int MAX_SUMMARY_CHARS = 60_000;
	private static final int MAX_VALUE_CHARS = 400;
	private static final int DEFAULT_VALUE_CHARS = 20_000;
	private static final int MAX_VALUE_TEXT_CHARS = 200_000;
	private static final int MAX_VALUE_IMAGES = 6;
	private static final int MAX_VALUE_IMAGE_SIDE = 1024;
	private static final int DEFAULT_RUN_TIMEOUT_SECONDS = 120;
	private static final int MAX_RUN_TIMEOUT_SECONDS = 900;
	private static final int MAX_WAIT_SECONDS = 600;
	private static final int DEFAULT_WAIT_FOR_SECONDS = 60;
	/** How long the graph must stay stopped before a wait for a node gives up. */
	private static final long WAIT_IDLE_GRACE_MS = 1500;

	private static volatile List<String> nodeCatalog;
	private static volatile List<String> examples;

	private final GraphHost host;
	private final Predicate<String> cancelled;
	private final ModuleCatalog modules;

	/**
	 * @param cancelled true for a token whose run the user stopped; long tools
	 *                  poll it so Stop does not wait out a graph run
	 */
	public NeuMcpTools(GraphHost host, Predicate<String> cancelled) {
		this(host, cancelled, NeuMcpTools::moduleRoot);
	}

	/** Where modules come from: the open Neu project (src/ and lib/), else the projects folder. */
	private static Path moduleRoot() {
		NeuProject project = Neu.neu == null ? null : Neu.neu.currentProject();
		return project != null ? project.root().toPath() : NeuFiles.projects().toPath();
	}

	/** Refuses edits to a standard-library graph: lib/ is managed by the Standard Library section. */
	static void ensureEditable(NeuGraph graph) {
		NeuProject project = graph.file == null ? null : Submodules.projectOf(graph);
		if (project != null && project.isInLib(graph.file)) {
			throw new IllegalStateException("The open graph, " + project.relativize(graph.file) + ", is a "
					+ "standard-library module, and lib/ is read-only. Make changes in a module of your own in src/ "
					+ "(edit_submodule) instead, or ask the user to open the graph that should change.");
		}
	}

	/** @param projectsDir where installed modules live */
	NeuMcpTools(GraphHost host, Predicate<String> cancelled, Supplier<Path> projectsDir) {
		this.host = host;
		this.cancelled = cancelled;
		this.modules = new ModuleCatalog(projectsDir);
	}

	public void registerAll(McpServer server) {
		server.addTool(new Tool("get_graph", "Get graph",
				"Returns the current node graph: every node with its ID, type, purpose, inputs (with connections and options), "
						+ "outputs (with their last values) and quick settings. Call this first, and again after edits "
						+ "or runs to see the result. Output values are abbreviated (long text is cut, images show "
						+ "only their size); use get_terminal_value to see a value in full or look at an image.",
				schema(new JSONObject()), readOnly(), this::getGraph));

		server.addTool(new Tool("list_node_types", "List node types",
				"Lists node types that can be created, one per line as 'Name : (description) ... ; (inputs) ... ; (outputs) ...' "
						+ "plus ' ; (aliases) ...' when the type has other common names. "
						+ "Pass a query (space-separated keywords, e.g. 'image resize') to rank and filter; omit it "
						+ "for the full catalog.",
				schema(new JSONObject()
						.put("query", prop("string", "Keywords to search node names, descriptions, and terminal labels for."))
						.put("limit", prop("integer", "Maximum lines to return when a query is given (default 40)."))),
				readOnly(), searching(this::listNodeTypes)));

		server.addTool(new Tool("describe_node_type", "Describe node type",
				"Returns a node type's purpose and detailed inputs and outputs, including value types, defaults and "
						+ "options. Use the names from list_node_types.",
				schema(new JSONObject().put("type", prop("string", "Node type name, e.g. 'Text' or 'TextNode'.")),
						"type"),
				readOnly(), searching(this::describeNodeType)));

		server.addTool(new Tool("list_modules", "List installed modules",
				"Lists the custom modules installed in Neu's projects folder: saved graphs with Module Input/Output "
						+ "nodes that can be added as a single node with 'createmodule \"<path>\"'. One per line as "
						+ "'path : (inputs) ; (outputs)'. Check here before building something from scratch: the "
						+ "user may already have a module for it. Pass a query to rank and filter. While a Neu "
						+ "project is open it lists that project's modules instead: src/... (the project's own) "
						+ "and lib/... (standard library, read-only).",
				schema(new JSONObject()
						.put("query", prop("string", "Keywords to search module paths and terminal labels for."))
						.put("limit", prop("integer", "Maximum modules to return when a query is given (default 40)."))),
				readOnly(), searching(this::listModules)));

		server.addTool(new Tool("describe_module", "Describe module",
				"Returns one installed module's inputs (type, default, Select options) and outputs, the node types "
						+ "inside it, and the createmodule line to add it. Use paths from list_modules.",
				schema(new JSONObject().put("path",
						prop("string", "Module path from list_modules, e.g. 'util/brightnessadjust'.")), "path"),
				readOnly(), searching(this::describeModule)));

		server.addTool(new Tool("magichand_reference", "MagicHand reference",
				"Returns the MagicHand command reference and worked examples. Read it before your first "
						+ "run_magichand call. Pass 'command' for detailed help on one command, or 'query' to pick "
						+ "the most relevant examples.",
				schema(new JSONObject()
						.put("command", prop("string", "A MagicHand command to get detailed help for, e.g. 'getid'."))
						.put("query", prop("string", "Keywords for selecting relevant examples, e.g. 'ui canvas'."))),
				readOnly(), this::magicHandReference));

		server.addTool(new Tool("run_magichand", "Run MagicHand script",
				"Edits the graph by running a MagicHand script: one command per line, '#' starts a comment. "
						+ "Name a node when you create it and refer to it as @name, in this script and later ones: "
						+ "'sum = create Addition'. Wire and set terminals by label: 'connect @a \"output\" @sum "
						+ "\"a\"' and 'set @sum \"b\" 2'. Each created node is listed with its input and output "
						+ "labels. Execution stops at the first failing command; the commands before it stay applied. "
						+ "Returns each command with its result. The change is recorded so undo_last_change can "
						+ "revert it. (@N, the result of command N counted from 0, also works within one script.)",
				schema(new JSONObject().put("script", prop("string", "MagicHand commands, one per line.")), "script"),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", true).put("idempotentHint", false)
						.put("openWorldHint", false),
				host.editing(acting(this::runMagicHand))));

		server.addTool(new Tool("run_graph", "Run graph",
				"Executes the whole graph, waits for it to finish, and reports how it went: status, duration, any "
						+ "node errors, the values of its module outputs, and the updated graph with output values. "
						+ "Use it to test your changes. To test a graph with Module Input nodes, pass inputs: their "
						+ "values are set (and kept) before the run; pass expected to have the outputs checked.",
				schema(new JSONObject()
						.put("inputs", prop("object", "Values to set on the graph's Module Input nodes before the "
								+ "run, by label, e.g. {\"a\": 3, \"name\": \"Ada\"}. Optional."))
						.put("expected", prop("object", "Values the Module Output nodes should have after the run, "
								+ "by label, e.g. {\"sum\": 5}. The result then says, output by output, whether "
								+ "they match (numbers within 1e-9). Optional."))
						.put("timeout_seconds", prop("integer", "Stop the run after this many seconds (default "
								+ DEFAULT_RUN_TIMEOUT_SECONDS + ", max " + MAX_RUN_TIMEOUT_SECONDS + "). With "
								+ "keep_running, the longest to wait for the graph to settle; it is not stopped."))
						.put("keep_running", prop("boolean", "Start the graph and return once it settles, leaving "
								+ "it running (default false). Use it for graphs that build UI with Ui* nodes: "
								+ "the UI only stays open and responds while the graph runs. Then test the UI with "
								+ "ui_snapshot, ui_click or ui_playtest. Use stop_graph before rebuilding."))),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", false).put("idempotentHint", false)
						.put("openWorldHint", true),
				acting(this::runGraph)));

		server.addTool(new Tool("get_terminal_value", "Get terminal value",
				"Returns the current values of a node's terminals in full: complete text and JSON, list items, and "
						+ "images as pictures you can look at (image outputs, image files, a few frames of a video). "
						+ "Use it after run_graph to check what a node actually produced, for example whether a "
						+ "generated image looks right. Inputs show the value they receive. Pass a terminal label to "
						+ "see one terminal, or omit it to see all of the node's terminals.",
				schema(new JSONObject()
						.put("node_id", prop("integer", "Node ID from get_graph."))
						.put("terminal", prop("string", "Terminal label, e.g. 'image' or 'output'. Omit for all "
								+ "terminals of the node."))
						.put("max_chars", prop("integer", "Longest text to return per value (default "
								+ DEFAULT_VALUE_CHARS + ", max " + MAX_VALUE_TEXT_CHARS + ")."))
						.put("images", prop("boolean", "Attach images (default true). Set false for text only.")),
						"node_id"),
				readOnly(), this::getTerminalValue));

		server.addTool(new Tool("stop_graph", "Stop graph",
				"Stops the graph if it is running and closes the UI it created.",
				schema(new JSONObject()),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", false).put("idempotentHint", true)
						.put("openWorldHint", false),
				this::stopGraph));

		server.addTool(new Tool("wait", "Wait",
				"Pauses until something happens, or for a set time. With node_id, waits until that node finishes "
						+ "running; add terminal to wait until that terminal has a value instead. Then it returns "
						+ "the node's (or terminal's) values like get_terminal_value. A condition that already "
						+ "holds returns at once; pass fresh=true to wait for the next run or a new value. Without "
						+ "node_id it just waits the given seconds. Use it for a graph left running with "
						+ "keep_running, a slow download or model load, or a UI that updates on a timer. Returns "
						+ "early if the user stops the agent, or if the graph is not running so the node can never "
						+ "finish.",
				schema(new JSONObject()
						.put("seconds", prop("number", "Without node_id: how long to wait. With node_id: the longest "
								+ "to wait (default " + DEFAULT_WAIT_FOR_SECONDS + "). Max " + MAX_WAIT_SECONDS
								+ "; fractions such as 0.5 are allowed."))
						.put("node_id", prop("integer", "Node ID from get_graph to wait for. Optional."))
						.put("terminal", prop("string", "Output (or input) label on that node to wait for until "
								+ "it holds a non-empty value. Optional."))
						.put("fresh", prop("boolean", "Ignore the current state: wait for the node to run again "
								+ "and finish, or for the terminal to get a different value (default false)."))
						.put("reason", prop("string", "What you are waiting for. Optional."))),
				readOnly(), this::waitFor));

		server.addTool(new Tool("undo_last_change", "Undo last change",
				"Reverts the graph to the state before the most recent change (one undo step).",
				schema(new JSONObject()),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", true).put("idempotentHint", false)
						.put("openWorldHint", false),
				host.editing(this::undo)));
	}

	// ------------------------------------------------------------------
	// Tools
	// ------------------------------------------------------------------

	private ToolResult getGraph(JSONObject arguments, CallContext context) {
		NeuGraph graph = requireGraph(context);
		return ToolResult.ok(describeGraph(graph));
	}

	/** Catalog lookups in a row since the agent last edited or ran the graph, per agent run. */
	private final Map<String, Integer> searchStreaks = new java.util.concurrent.ConcurrentHashMap<>();
	/** After this many lookups in a row, every further lookup tells the model to start building. */
	static final int SEARCH_STREAK_LIMIT = 8;

	/**
	 * Counts catalog lookups. Small models can search for a node that does not
	 * exist until they run out of steps; past {@link #SEARCH_STREAK_LIMIT} in a
	 * row the result tells them to build with what they have.
	 */
	private McpServer.ToolHandler searching(McpServer.ToolHandler handler) {
		return (arguments, context) -> {
			ToolResult result = handler.call(arguments, context);
			int streak = searchStreaks.merge(streakKey(context), 1, Integer::sum);
			if (streak < SEARCH_STREAK_LIMIT || result.isError || !result.images.isEmpty()
					|| result.structured != null) {
				return result;
			}
			return ToolResult.ok(result.text + "\n\nNote: that is " + streak + " catalog lookups in a row without "
					+ "editing the graph. Stop searching now and build with the node types you have already found "
					+ "(run_magichand), then test with run_graph. If an operation has no node, combine simpler "
					+ "nodes for it, or build the rest and say plainly what is missing.");
		};
	}

	/** Edits and runs end a lookup streak. */
	private McpServer.ToolHandler acting(McpServer.ToolHandler handler) {
		return (arguments, context) -> {
			searchStreaks.remove(streakKey(context));
			return handler.call(arguments, context);
		};
	}

	private static String streakKey(CallContext context) {
		return context == null || context.token() == null ? "" : context.token();
	}

	private ToolResult listNodeTypes(JSONObject arguments, CallContext context) {
		List<String> catalog = nodeCatalog();
		String query = arguments.optString("query", "").trim();
		if (query.isEmpty()) {
			return ToolResult.ok(catalog.size() + " node types:\n" + String.join("\n", catalog));
		}
		int limit = clamp(arguments.optInt("limit", 40), 1, 400);
		List<String> ranked = rank(catalog, query, limit, NeuMcpTools::catalogKey);
		if (ranked.isEmpty()) {
			return ToolResult.ok("No node types match '" + query + "'. Try broader keywords, or omit the query to "
					+ "see the full catalog.");
		}
		return ToolResult.ok(String.join("\n", ranked) + unnamedTermsNote(catalog, query));
	}

	/**
	 * What a catalog line is searched by first: the node's name plus its search
	 * aliases ("Multiplication multiply times product *").
	 */
	static String catalogKey(String line) {
		String name = line.substring(0, Math.max(0, line.indexOf(" :")));
		int aliases = line.lastIndexOf(" ; (aliases) ");
		return aliases < 0 ? name : name + " " + line.substring(aliases + " ; (aliases) ".length());
	}

	/**
	 * Says which search words no node type is named after, so a model looking
	 * for an operation that does not exist stops searching for it.
	 */
	static String unnamedTermsNote(List<String> catalog, String query) {
		List<String> missing = new ArrayList<>();
		for (String term : query.toLowerCase(Locale.ROOT).split("[\\s,]+")) {
			if (term.length() < 3 || missing.contains(term)) {
				continue;
			}
			boolean named = false;
			for (String line : catalog) {
				if (catalogKey(line).toLowerCase(Locale.ROOT).contains(term)) {
					named = true;
					break;
				}
			}
			if (!named) {
				missing.add(term);
			}
		}
		if (missing.isEmpty()) {
			return "";
		}
		return "\n\nNo node type has a name or alias containing: " + String.join(", ", missing) + ". The list above matched "
				+ "descriptions only. If none of them does it, there is no such node: build the step from nodes "
				+ "that exist instead of searching again.";
	}

	private ToolResult describeNodeType(JSONObject arguments, CallContext context) {
		String type = arguments.getString("type").trim();
		if (type.endsWith(" :")) {
			type = type.substring(0, type.length() - 2).trim();
		}
		List<String> candidates = new ArrayList<>();
		candidates.add(type);
		if (!type.endsWith("Node")) {
			candidates.add(type + "Node");
		}
		List<Class<?>> byAlias = NodeLoader.findNodeClassesByAlias(type);
		if (byAlias.size() == 1) {
			candidates.add(byAlias.get(0).getSimpleName());
		}
		for (String candidate : candidates) {
			try {
				Class<?> nodeClass = NodeLoader.findNodeClass(candidate);
				if (nodeClass == null) {
					continue;
				}
				String details = NodeLoader.getNodeIODetails(candidate);
				if (details != null && !details.isBlank()) {
					if (nodeClass == UiCanvasNode.class
							&& Submodules.projectOf(requireGraph(context)) != null) {
						details = CanvasExamples.PROJECT_CANVAS + "\n" + details;
					}
					return ToolResult.ok(details.trim());
				}
			} catch (Exception | LinkageError e) {
				// Try the next spelling.
			}
		}
		List<String> similar = rank(nodeCatalog(), type, 5, NeuMcpTools::catalogKey);
		return ToolResult.error("Unknown node type '" + type + "'."
				+ (similar.isEmpty() ? "" : " Similar types:\n" + String.join("\n", similar)));
	}

	private ToolResult listModules(JSONObject arguments, CallContext context) throws IOException {
		NeuProject project = Neu.neu == null ? null : Neu.neu.currentProject();
		List<String> catalog = modules.modules().stream()
				.filter(module -> project == null || !project.isMain(module.file().toFile()))
				.map(module -> module.summary()
						+ (module.path().startsWith(NeuProject.LIB_DIR + "/") ? "  [standard library, read-only]" : ""))
				.toList();
		if (catalog.isEmpty()) {
			return ToolResult.ok("No modules are installed in " + modules.root() + ".");
		}
		String query = arguments.optString("query", "").trim();
		if (query.isEmpty()) {
			return ToolResult.ok(catalog.size() + " modules in " + modules.root() + ":\n" + String.join("\n", catalog));
		}
		int limit = clamp(arguments.optInt("limit", 40), 1, 400);
		List<String> ranked = rank(catalog, query, limit, NeuMcpTools::catalogKey);
		if (ranked.isEmpty()) {
			return ToolResult.ok("No modules match '" + query + "'. Try broader keywords, or omit the query to see "
					+ "all " + catalog.size() + ".");
		}
		return ToolResult.ok(String.join("\n", ranked));
	}

	private ToolResult describeModule(JSONObject arguments, CallContext context) throws IOException {
		String path = arguments.getString("path").trim();
		ModuleCatalog.Module module = modules.find(path);
		if (module == null) {
			List<String> similar = rank(modules.modules().stream().map(ModuleCatalog.Module::summary).toList(), path,
					5, NeuMcpTools::catalogKey);
			return ToolResult.error("No module '" + path + "' in " + modules.root() + "."
					+ (similar.isEmpty() ? "" : " Similar modules:\n" + String.join("\n", similar)));
		}
		StringBuilder out = new StringBuilder();
		out.append("Module '").append(module.path()).append("' (").append(module.file()).append(")")
				.append(module.path().startsWith(NeuProject.LIB_DIR + "/") && Neu.neu != null
						&& Neu.neu.currentProject() != null ? " - standard library, read-only" : "")
				.append('\n');
		out.append("Add it with: createmodule \"").append(module.path()).append("\"\n");
		if (!module.isModule()) {
			out.append("\nThis graph has no Module Input or Output nodes, so the module node would have no "
					+ "terminals.\n");
		}
		out.append("\nInputs (terminal labels on the module node):\n");
		appendEndpoints(out, module.inputs(), true);
		out.append("Outputs:\n");
		appendEndpoints(out, module.outputs(), false);
		if (!module.nodes().isEmpty()) {
			List<String> counts = new ArrayList<>();
			module.nodes().forEach((type, count) -> counts.add(count == 1 ? type : type + " x" + count));
			out.append("\nInside: ").append(String.join(", ", counts)).append('\n');
		}
		if (!module.modules().isEmpty()) {
			out.append("Uses modules: ").append(String.join(", ", module.modules())).append('\n');
		}
		return ToolResult.ok(out.toString().trim());
	}

	static void appendEndpoints(StringBuilder out, List<ModuleCatalog.Endpoint> endpoints, boolean inputs) {
		if (endpoints.isEmpty()) {
			out.append("  (none)\n");
			return;
		}
		for (ModuleCatalog.Endpoint endpoint : endpoints) {
			out.append("  - ").append(endpoint.label()).append(": ").append(endpoint.type());
			if (inputs && !endpoint.defaultValue().isBlank()) {
				out.append(" (default: ").append(truncate(endpoint.defaultValue(), 120)).append(')');
			}
			if (!endpoint.options().isBlank()) {
				String options = endpoint.options().strip();
				boolean dynamic = options.startsWith("#{") || options.startsWith("@{") || options.startsWith("${");
				out.append(dynamic ? " options from " + options
						: " options: " + truncate(String.join(" | ", options.split("\n")), 600));
			}
			out.append('\n');
		}
	}

	static final String PROJECT_WEB_EXAMPLE = """
			Instructions: Build a project webapp (web app, website, browser game) with HTML, CSS and JavaScript.
			First use write_resource for each file. Link /style.css and /app.js from index.html.
			Then run this MagicHand script, adapting the port and paths to the project:
			server = create HttpServer
			set @server "port" 8080
			set @server "basePath" "/"
			page = create ReadFile
			set @page "filePath" "res/web/index.html"
			connect @server "GET" @page "sync"
			pageResponse = create HttpReturn
			set @pageResponse "path" "/"
			set @pageResponse "mimeType" "text/html"
			set @pageResponse "statusCode" 200
			connect @server "GET" @pageResponse "httpExchange"
			connect @page "output" @pageResponse "data"
			style = create ReadFile
			set @style "filePath" "res/web/style.css"
			connect @server "GET" @style "sync"
			styleResponse = create HttpReturn
			set @styleResponse "path" "/style.css"
			set @styleResponse "mimeType" "text/css"
			set @styleResponse "statusCode" 200
			connect @server "GET" @styleResponse "httpExchange"
			connect @style "output" @styleResponse "data"
			script = create ReadFile
			set @script "filePath" "res/web/app.js"
			connect @server "GET" @script "sync"
			scriptResponse = create HttpReturn
			set @scriptResponse "path" "/app.js"
			set @scriptResponse "mimeType" "text/javascript"
			set @scriptResponse "statusCode" 200
			connect @server "GET" @scriptResponse "httpExchange"
			connect @script "output" @scriptResponse "data"
			""";

	private ToolResult magicHandReference(JSONObject arguments, CallContext context) {
		String command = arguments.optString("command", "").trim();
		String query = arguments.optString("query", "").trim();
		NeuGraph graph = requireGraph(context);

		StringBuilder out = new StringBuilder();
		MagicHand hand = new MagicHand(graph, null, true);
		try {
			out.append(hand.executeCommand(command.isEmpty() ? "help" : "help " + command)).append("\n\n");
		} finally {
			hand.destroy();
		}
		if (!command.isEmpty() && query.isEmpty()) {
			return ToolResult.ok(out.toString().trim());
		}

		boolean project = Submodules.projectOf(graph) != null;
		out.append(GUIDE).append("\n\n");
		List<String> all = examples();
		if (project) {
			// Replace the standalone inline site before ranking so its HTML cannot crowd out project guidance.
			all = new ArrayList<>(all);
			all.removeIf(example -> instructionsOf(example).contains("example website/webapp"));
			all.add(PROJECT_WEB_EXAMPLE);
			all.removeIf(example -> instructionsOf(example).contains("UiCanvasNode")
					&& !example.contains("set @canvas \"script\" "));
			all.replaceAll(CanvasExamples::projectExample);
		}
		List<String> chosen = query.isEmpty() ? all.subList(0, Math.min(8, all.size()))
				: rank(all, query, 6, example -> instructionsOf(example));
		if (query.toLowerCase(Locale.ROOT).matches(".*\\b(driving|racing|racetrack|loft|road|vehicle|steering|pedals?|logitech|trueforce|ffb|force feedback)\\b.*")) {
			out.insert(0, CanvasExamples.drivingReference(project));
		} else if (project && chosen.stream().anyMatch(example -> example.contains("\"canvas_example\""))) {
			// Project references replace the inline setup code with a write_resource call.
			out.append(CanvasExamples.GPU_PIPELINE).append("\n\n");
		}
		out.append("=== Examples").append(query.isEmpty() ? "" : " matching '" + query + "'").append(" ===\n");
		for (String example : chosen) {
			out.append(example.trim()).append("\n----\n");
		}
		out.append("\nMore examples exist; call magichand_reference with a query (e.g. 'comfy', 'ui button', "
				+ "'module input', 'json') to see the ones relevant to your task.");
		return ToolResult.ok(out.toString());
	}

	private ToolResult runMagicHand(JSONObject arguments, CallContext context) {
		NeuGraph graph = requireGraph(context);
		ensureEditable(graph);
		String script = arguments.getString("script");
		ensureNotCancelled(context);

		MagicHand hand = host.openMagicHand(graph);
		try {
			String[] commands = hand.parseNewlineSequence(script);
			if (commands.length == 0) {
				return ToolResult.error("The script has no commands (only blank lines or comments).");
			}
			hand.setNamedNodes(namesFor(graph));
			graph.createHistoricRecord(true);
			Object[] results = hand.executeCommandSequence(commands, () -> {
				if (isCancelled(context)) {
					hand.destroy();
				}
			});
			java.util.Map<String, Integer> names = hand.namedNodes();
			NAMES_BY_GRAPH.put(graph, names);

			StringBuilder out = new StringBuilder();
			boolean failed = appendScriptResults(out, hand, commands, results);
			if (isCancelled(context)) {
				return ToolResult.error("Stopped by the user.\n" + out);
			}
			appendNames(out, names);
			if (failed) {
				int skipped = commands.length - results.length;
				out.append("\nCommand ").append(results.length - 1).append(" failed")
						.append(skipped > 0 ? "; the remaining " + skipped + " command(s) were not run" : "")
						.append(". Commands before it were applied, so do not repeat them: fix the failing command "
								+ "and send it with the commands after it. Names defined above still work as @name.");
				return ToolResult.error(out.toString());
			}
			out.append("\nAll ").append(results.length).append(" command(s) succeeded.");
			if (Submodules.projectOf(graph) != null && graph.graph.getNodeList().stream()
					.anyMatch(n -> n instanceof UiCanvasNode && n.getAttribute("script").getConnected() == null)) {
				out.append("\nInline UiCanvas detected. For project code use write_resource (from_terminal to "
						+ "preserve existing code). Split assets and helpers into separate files and wire ReadFile output -> script unless inline was requested.");
			}
			return ToolResult.ok(out.toString());
		} finally {
			host.closeMagicHand(hand);
		}
	}

	/** Names scripts gave to nodes (name = create ...), per graph, so later scripts can use @name. */
	private static final java.util.Map<NeuGraph, java.util.Map<String, Integer>> NAMES_BY_GRAPH = java.util.Collections
			.synchronizedMap(new java.util.WeakHashMap<>());

	private static java.util.Map<String, Integer> namesFor(NeuGraph graph) {
		java.util.Map<String, Integer> names = NAMES_BY_GRAPH.get(graph);
		return names == null ? java.util.Map.of() : names;
	}

	/**
	 * Lists each command with its result; a command that created a node also
	 * shows the node's terminal labels. Returns true if a command failed.
	 */
	static boolean appendScriptResults(StringBuilder out, MagicHand hand, String[] commands, Object[] results) {
		boolean failed = false;
		for (int i = 0; i < results.length; i++) {
			Object result = results[i];
			String created = hand.describeCreatedNode(commands[i], result);
			out.append(i).append(": ").append(truncate(commands[i], 600)).append("\n   -> ")
					.append(created != null ? created : format(hand, result)).append('\n');
			failed |= MagicHand.isFailureResult(result);
		}
		return failed;
	}

	static void appendNames(StringBuilder out, java.util.Map<String, Integer> names) {
		if (names.isEmpty()) {
			return;
		}
		List<String> listed = new ArrayList<>();
		names.forEach((name, id) -> listed.add("@" + name + " = " + id));
		out.append("\nNames you can use in later scripts: ").append(String.join(", ", listed)).append('\n');
	}

	private ToolResult runGraph(JSONObject arguments, CallContext context) throws InterruptedException {
		NeuGraph graph = requireGraph(context);
		ensureNotCancelled(context);
		int timeoutSeconds = clamp(arguments.optInt("timeout_seconds", DEFAULT_RUN_TIMEOUT_SECONDS), 1,
				MAX_RUN_TIMEOUT_SECONDS);
		Graph loom = graph.graph;
		if (loom.isRunning) {
			loom.stop();
		}
		if (!awaitShutdown(graph, context)) {
			return ToolResult.error("The previous run is still shutting down. Retry run_graph shortly.");
		}
		ensureNotCancelled(context);

		JSONObject inputs = arguments.optJSONObject("inputs");
		if (inputs != null && !inputs.isEmpty()) {
			String problem = setModuleInputs(graph, inputs);
			if (problem != null) {
				return ToolResult.error(problem);
			}
		}

		long start = System.currentTimeMillis();
		graph.execute();
		waitUntil(() -> loom.isRunning || !graph.executionInFlight(), 5000, context);
		boolean started = loom.isRunning;
		if (arguments.optBoolean("keep_running", false)) {
			boolean settled = waitForQuiet(loom, 1500, timeoutSeconds * 1000L, () -> isCancelled(context));
			return keptRunning(graph, settled, System.currentTimeMillis() - start, context);
		}
		boolean finished = waitUntil(() -> !graph.executionInFlight(), timeoutSeconds * 1000L, context);
		long elapsed = System.currentTimeMillis() - start;

		String status;
		if (isCancelled(context)) {
			loom.stop();
			status = "stopped by the user";
		} else if (!finished) {
			loom.stop();
			status = "timed out after " + timeoutSeconds + "s and was stopped";
		} else {
			status = started ? "finished" : "finished immediately";
		}

		StringBuilder out = new StringBuilder();
		out.append("Run ").append(status).append(" in ").append(String.format(Locale.ROOT, "%.1f", elapsed / 1000.0))
				.append("s.\n");
		List<String> errors = collectErrors(loom);
		if (errors.isEmpty()) {
			out.append("No node reported an error.\n");
		} else {
			out.append("Node errors:\n");
			errors.forEach(error -> out.append("  - ").append(error).append('\n'));
		}
		appendModuleValues(out, loom);
		JSONObject expected = arguments.optJSONObject("expected");
		boolean check = expected != null && !expected.isEmpty();
		boolean allMatch = check && appendExpectedCheck(out, loom, expected);
		if (allMatch && errors.isEmpty() && finished) {
			// Nothing to debug: spare a small model's context the full graph dump.
			out.append("(Graph listing skipped because everything matched; call get_graph to see it.)\n");
		} else {
			out.append("\n").append(describeGraph(graph));
		}
		boolean failed = !errors.isEmpty() || !finished || (check && !allMatch);
		return failed ? ToolResult.error(out.toString()) : ToolResult.ok(out.toString());
	}

	/**
	 * Sets Module Input values by label through a MagicHand, as a user would in
	 * the editor. Returns a problem to report, or null.
	 */
	private String setModuleInputs(NeuGraph graph, JSONObject inputs) {
		Map<String, com.loom.graph.nodes.ModuleInputNode> byLabel = new LinkedHashMap<>();
		for (com.loom.graph.Node node : graph.graph.getNodeList()) {
			if (node instanceof com.loom.graph.nodes.ModuleInputNode input) {
				byLabel.put(input.label, input);
			}
		}
		MagicHand hand = host.openMagicHand(graph);
		try {
			for (String label : inputs.keySet()) {
				com.loom.graph.nodes.ModuleInputNode input = byLabel.get(label);
				if (input == null) {
					return "The graph has no Module Input labelled '" + label + "'. Its inputs: "
							+ (byLabel.isEmpty() ? "(none)" : String.join(", ", byLabel.keySet()))
							+ ". Nothing was run.";
				}
				if (input.getAttribute("value").getConnected() != null) {
					return "Module Input '" + label + "' has its value input connected, so it cannot be set. "
							+ "Nothing was run.";
				}
				Object result = hand.executeCommand("set " + input.getID() + " \"value\" "
						+ magicHandLiteral(inputs.get(label)));
				if (MagicHand.isFailureResult(result) || !String.valueOf(result).startsWith("Value set")) {
					return "Could not set Module Input '" + label + "': " + result + ". Nothing was run.";
				}
			}
		} finally {
			host.closeMagicHand(hand);
		}
		return null;
	}

	/** A JSON value as a MagicHand set argument. */
	static String magicHandLiteral(Object value) {
		if (value instanceof Number || value instanceof Boolean) {
			return String.valueOf(value);
		}
		String text = value == null || value == JSONObject.NULL ? "" : String.valueOf(value);
		return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n")
				.replace("\t", "\\t") + "\"";
	}

	/** "Module inputs" and "Module outputs" with their values, for graphs that are modules. */
	static void appendModuleValues(StringBuilder out, Graph loom) {
		List<String> inputs = new ArrayList<>();
		List<String> outputs = new ArrayList<>();
		for (com.loom.graph.Node node : loom.getNodeList()) {
			if (node instanceof com.loom.graph.nodes.ModuleInputNode input) {
				inputs.add(input.label + " = " + shortValue(input.getAttribute("value").getValue()));
			} else if (node instanceof com.loom.graph.nodes.ModuleOutputNode output) {
				outputs.add(output.label + " = " + shortValue(output.getAttribute("value").getValue()));
			}
		}
		if (!inputs.isEmpty()) {
			out.append("Module inputs: ").append(String.join("; ", inputs)).append('\n');
		}
		if (!outputs.isEmpty()) {
			out.append("Module outputs: ").append(String.join("; ", outputs)).append('\n');
		}
	}

	/**
	 * "Check: …" lines comparing Module Output values with expected ones, so a
	 * model does not have to judge equality (or the value's type) by eye.
	 */
	static boolean appendExpectedCheck(StringBuilder out, Graph loom, JSONObject expected) {
		Map<String, Object> actual = new LinkedHashMap<>();
		for (com.loom.graph.Node node : loom.getNodeList()) {
			if (node instanceof com.loom.graph.nodes.ModuleOutputNode output) {
				actual.put(output.label, output.getAttribute("value").getValue());
			}
		}
		List<String> wrong = new ArrayList<>();
		for (String label : expected.keySet()) {
			if (!actual.containsKey(label)) {
				wrong.add(label + ": there is no Module Output with this label (outputs: "
						+ (actual.isEmpty() ? "none" : String.join(", ", actual.keySet())) + ")");
				continue;
			}
			Object want = expected.get(label);
			Object got = actual.get(label);
			if (!com.neoloom.benchmark.BenchmarkScorer.sameValue(want, got)) {
				wrong.add(label + ": expected " + shortValue(want) + ", got " + shortValue(got)
						+ (got == null ? "" : " (" + got.getClass().getSimpleName() + ")"));
			}
		}
		if (wrong.isEmpty()) {
			out.append("Check: all ").append(expected.length()).append(" expected output")
					.append(expected.length() == 1 ? "" : "s").append(" match.\n");
		} else {
			out.append("Check: ").append(wrong.size()).append(" of ").append(expected.length())
					.append(" expected outputs do NOT match:\n");
			wrong.forEach(line -> out.append("  - ").append(line).append('\n'));
		}
		return wrong.isEmpty();
	}

	private static String shortValue(Object value) {
		if (value == null) {
			return "(empty)";
		}
		String text = value instanceof String string ? "\"" + string + "\"" : String.valueOf(value);
		return truncate(text, 300);
	}

	private ToolResult keptRunning(NeuGraph graph, boolean settled, long elapsed, CallContext context) {
		Graph loom = graph.graph;
		if (isCancelled(context)) {
			loom.stop();
			return ToolResult.error("Stopped by the user.");
		}
		StringBuilder out = new StringBuilder();
		String took = String.format(Locale.ROOT, "%.1f", elapsed / 1000.0) + "s";
		if (!loom.isRunning) {
			out.append("The graph finished in ").append(took).append(" and is no longer running");
		} else if (settled) {
			out.append("The graph is running and settled after ").append(took);
		} else {
			out.append("The graph is running and still busy after ").append(took);
		}
		var elements = UiMcpTools.elements(loom);
		int ui = elements.size();
		out.append(ui > 0 ? "; it has " + ui + " live UI component(s). Look at them with ui_snapshot.\n"
				: "; it has no live UI.\n");
		for (var element : elements) {
			if (element.display instanceof com.jinteractive.gui.CanvasDisplay) {
				out.append("Canvas [").append(element.ref).append("] — use ui_screenshot for layout, "
						+ "ui_record_video for motion, and ui_playtest for held controls. "
						+ "Compare frames and state after release.\n");
			}
		}
		List<String> errors = collectErrors(loom);
		if (errors.isEmpty()) {
			out.append("No node reported an error.\n");
		} else {
			out.append("Node errors:\n");
			errors.forEach(error -> out.append("  - ").append(error).append('\n'));
		}
		out.append("\n").append(describeGraph(graph));
		return errors.isEmpty() ? ToolResult.ok(out.toString()) : ToolResult.error(out.toString());
	}

	private ToolResult getTerminalValue(JSONObject arguments, CallContext context) {
		NeuGraph graph = requireGraph(context);
		int nodeId = arguments.getInt("node_id");
		com.loom.graph.Node node = graph.graph.findNode(nodeId);
		if (node == null) {
			return ToolResult.error("No node with ID " + nodeId + ". Call get_graph for the current IDs.");
		}
		String label = arguments.optString("terminal", "").trim();
		List<Attribute> attributes = new ArrayList<>();
		for (Attribute attribute : node.getAttributes()) {
			if (label.isEmpty() || label.equalsIgnoreCase(attribute.label)) {
				attributes.add(attribute);
			}
		}
		String nodeName = node.getClass().getSimpleName() + " (ID: " + nodeId + ")";
		if (attributes.isEmpty()) {
			List<String> labels = node.getAttributes().stream().map(a -> "'" + a.label + "'").toList();
			return ToolResult.error(label.isEmpty() ? nodeName + " has no terminals."
					: nodeName + " has no terminal '" + label + "'. Its terminals: " + String.join(", ", labels)
							+ ".");
		}

		ValueRenderer renderer = new ValueRenderer(
				clamp(arguments.optInt("max_chars", DEFAULT_VALUE_CHARS), 100, MAX_VALUE_TEXT_CHARS),
				arguments.optBoolean("images", true) ? MAX_VALUE_IMAGES : 0);
		StringBuilder out = new StringBuilder(nodeName).append('\n');
		for (Attribute attribute : attributes) {
			out.append('\n').append(attribute.isInput() ? "Input '" : "Output '").append(attribute.label)
					.append("' (").append(attribute.getType().getSimpleName()).append(')');
			Attribute source = attribute.isInput() ? attribute.getConnected() : null;
			if (source != null) {
				out.append(", from node ").append(source.parent.getID()).append("'s '").append(source.label)
						.append('\'');
			}
			out.append(":\n");
			try {
				Object value = attribute.getValue();
				if (value instanceof Audio || value instanceof Video || value instanceof BufferedImage
						|| value instanceof JSONObject || value instanceof JSONArray || value instanceof List<?>
						|| value instanceof Object[]) {
					String ref = host.retainOutput(context, attribute.label, value);
					if (ref != null) out.append("  [").append(ref).append("]\n");
				}
				renderer.render(value, out, "  ", 0);
			} catch (RuntimeException e) {
				out.append("  (could not read the value: ").append(e.getMessage()).append(")\n");
			}
		}
		if (renderer.skippedImages > 0) {
			out.append('\n').append(renderer.skippedImages).append(" more image(s) not attached; at most ")
					.append(MAX_VALUE_IMAGES).append(" per call, so ask for one terminal at a time.");
		}
		return ToolResult.images(out.toString().trim(), renderer.images, false);
	}

	/** Writes terminal values as text, collecting the images in them as attachments. */
	static final class ValueRenderer {
		private static final int MAX_ITEMS = 50;
		private static final int MAX_DEPTH = 4;
		private static final int VIDEO_FRAMES = 3;

		final List<ToolResult.Image> images = new ArrayList<>();
		int skippedImages;
		private final int maxChars;
		private final int maxImages;
		/**
		 * When set, every image goes here instead of being encoded and counted
		 * against {@code maxImages}; it returns the number the image is shown as.
		 * See {@link ImageGallery}.
		 */
		java.util.function.ToIntFunction<BufferedImage> imageSink;
		/** List items listed before "... N more". */
		int maxItems = MAX_ITEMS;

		/** @param maxImages 0 to describe images without attaching them */
		ValueRenderer(int maxChars, int maxImages) {
			this.maxChars = maxChars;
			this.maxImages = maxImages;
		}

		void render(Object value, StringBuilder out, String indent, int depth) {
			if (value == null) {
				out.append(indent).append("(no value)\n");
			} else if (value instanceof BufferedImage image) {
				out.append(indent).append("Image ").append(image.getWidth()).append('x').append(image.getHeight())
						.append(attach(image)).append('\n');
			} else if (value instanceof Video video) {
				renderVideo(video, out, indent);
			} else if (value instanceof File file) {
				renderFile(file.toPath(), out, indent);
			} else if (value instanceof String text) {
				Path imageFile = imageFile(text);
				if (imageFile != null) {
					renderFile(imageFile, out, indent);
				} else {
					appendText(text.isEmpty() ? "\"\" (empty text)" : text, out, indent);
				}
			} else if (value instanceof JSONObject json) {
				appendText(json.toString(2), out, indent);
			} else if (value instanceof JSONArray json) {
				if (depth < MAX_DEPTH && containsImageFiles(json)) {
					renderItems(json.length(), json, out, indent, depth);
				} else {
					appendText(json.toString(2), out, indent);
				}
			} else if (value instanceof Collection<?> items) {
				renderItems(items.size(), items, out, indent, depth);
			} else if (value instanceof Object[] array) {
				renderItems(array.length, java.util.Arrays.asList(array), out, indent, depth);
			} else if (value instanceof java.util.Map<?, ?> map) {
				out.append(indent).append("Map with ").append(map.size()).append(" entries\n");
				int shown = 0;
				for (java.util.Map.Entry<?, ?> entry : map.entrySet()) {
					if (shown++ == MAX_ITEMS) {
						out.append(indent).append("... ").append(map.size() - MAX_ITEMS).append(" more\n");
						break;
					}
					out.append(indent).append('[').append(entry.getKey()).append("]\n");
					renderNested(entry.getValue(), out, indent + "  ", depth);
				}
			} else {
				appendText(String.valueOf(value), out, indent);
			}
		}

		private void renderNested(Object value, StringBuilder out, String indent, int depth) {
			if (depth + 1 >= MAX_DEPTH) {
				appendText(truncate(String.valueOf(value), 200), out, indent);
			} else {
				render(value, out, indent, depth + 1);
			}
		}

		private void renderItems(int size, Iterable<?> items, StringBuilder out, String indent, int depth) {
			if (imageSink != null && size > 1 && allImages(items)) {
				// A batch of images: one line, every image numbered in the gallery.
				int first = -1, last = -1;
				java.util.Set<String> sizes = new java.util.LinkedHashSet<>();
				for (Object item : items) {
					BufferedImage image = (BufferedImage) item;
					sizes.add(image.getWidth() + "x" + image.getHeight());
					last = imageSink.applyAsInt(image);
					first = first < 0 ? last : first;
				}
				out.append(indent).append("List of ").append(size).append(" images (")
						.append(sizes.size() == 1 ? sizes.iterator().next() : "sizes vary").append("): items [0]-[")
						.append(size - 1).append("] are images #").append(first).append("-#").append(last)
						.append('\n');
				return;
			}
			out.append(indent).append("List with ").append(size).append(size == 1 ? " item\n" : " items\n");
			int index = 0;
			for (Object item : items) {
				if (index == maxItems) {
					out.append(indent).append("... ").append(size - maxItems).append(" more")
							.append(imageSink != null ? " (ask get_tool_output for items " + maxItems + "-" + (size - 1)
									+ ")" : "")
							.append('\n');
					break;
				}
				out.append(indent).append('[').append(index++).append("]\n");
				renderNested(item, out, indent + "  ", depth);
			}
		}

		private void renderVideo(Video video, StringBuilder out, String indent) {
			int frames = video.getFrameCount();
			out.append(indent).append("Video ").append(video.getWidth()).append('x').append(video.getHeight())
					.append(", ").append(frames).append(" frames at ")
					.append(String.format(Locale.ROOT, "%.1f fps (%.1fs)", video.getFrameRate(), video.getDuration()));
			if (video.getSourcePath() != null) {
				out.append(", file ").append(video.getSourcePath());
			}
			out.append('\n');
			if (frames <= 0 || video.isDisposed()) {
				return;
			}
			List<BufferedImage> all = video.getFrames();
			int count = Math.min(VIDEO_FRAMES, frames);
			for (int i = 0; i < count; i++) {
				int index = count == 1 ? 0 : (int) Math.round((double) i * (frames - 1) / (count - 1));
				BufferedImage frame = all.get(index);
				if (frame != null) {
					out.append(indent).append("  frame ").append(index).append(attach(frame)).append('\n');
				}
			}
		}

		private void renderFile(Path file, StringBuilder out, String indent) {
			out.append(indent).append("File ").append(file);
			if (!Files.isRegularFile(file)) {
				out.append(" (does not exist)\n");
				return;
			}
			if (ResourceMcpTools.imageType(file) != null && (maxImages > 0 || imageSink != null)) {
				if (imageSink == null && images.size() >= maxImages) {
					skippedImages++;
					out.append(" (image not attached: image limit reached)");
				} else {
					try {
						BufferedImage image = ImageIO.read(file.toFile());
						out.append(image == null ? " (image that could not be decoded; try view_image)"
								: " (image " + image.getWidth() + "x" + image.getHeight() + ")" + attach(image));
					} catch (IOException e) {
						out.append(" (could not read: ").append(e.getMessage()).append(')');
					}
				}
			}
			out.append('\n');
		}

		/** Adds the image as an attachment and returns the note to print after it. */
		private String attach(BufferedImage image) {
			if (imageSink != null) {
				return " (image #" + imageSink.applyAsInt(image) + ")";
			}
			if (maxImages == 0) {
				return "";
			}
			if (images.size() >= maxImages) {
				skippedImages++;
				return " (not attached: image limit reached)";
			}
			try {
				images.add(encode(image));
			} catch (IOException | RuntimeException e) {
				return " (could not encode: " + e.getMessage() + ")";
			}
			return " (attached as image " + images.size() + ")";
		}

		private void appendText(String text, StringBuilder out, String indent) {
			String shown = text.length() <= maxChars ? text
					: text.substring(0, maxChars) + "\n... [" + (text.length() - maxChars)
							+ " more chars; raise max_chars to see more]";
			for (String line : shown.split("\n", -1)) {
				out.append(indent).append(line).append('\n');
			}
		}

		private static boolean allImages(Iterable<?> items) {
			for (Object item : items) {
				if (!(item instanceof BufferedImage)) {
					return false;
				}
			}
			return true;
		}

		private static boolean containsImageFiles(JSONArray array) {
			for (Object item : array) {
				if (item instanceof String text && imageFile(text) != null) {
					return true;
				}
			}
			return false;
		}

		/** The image file a text value names, or null when it is not an existing image's absolute path. */
		static Path imageFile(String text) {
			String trimmed = text.strip();
			if (trimmed.isEmpty() || trimmed.length() > 1024 || trimmed.indexOf('\n') >= 0) {
				return null;
			}
			try {
				Path path = trimmed.startsWith("file:") ? Path.of(java.net.URI.create(trimmed)) : Path.of(trimmed);
				return path.isAbsolute() && ResourceMcpTools.imageType(path) != null && Files.isRegularFile(path)
						? path
						: null;
			} catch (RuntimeException e) {
				return null;
			}
		}

		/** A PNG (JPEG for large opaque images) scaled to fit {@link #MAX_VALUE_IMAGE_SIDE}. */
		static ToolResult.Image encode(BufferedImage image) throws IOException {
			return encode(image, MAX_VALUE_IMAGE_SIDE);
		}

		/** As {@link #encode(BufferedImage)}, scaled to fit {@code maxSide}. */
		static ToolResult.Image encode(BufferedImage image, int maxSide) throws IOException {
			BufferedImage scaled = ResourceMcpTools.scaleToFit(image, maxSide);
			boolean alpha = scaled.getColorModel().hasAlpha();
			// Normalize odd image types (indexed, 16-bit, custom) that the encoders reject.
			BufferedImage target = new BufferedImage(scaled.getWidth(), scaled.getHeight(),
					alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
			java.awt.Graphics2D g = target.createGraphics();
			try {
				g.drawImage(scaled, 0, 0, null);
			} finally {
				g.dispose();
			}
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			ImageIO.write(target, "png", bytes);
			if (!alpha && bytes.size() > 1_000_000) {
				bytes.reset();
				ImageIO.write(target, "jpg", bytes);
				return ToolResult.Image.of(bytes.toByteArray(), "image/jpeg");
			}
			return ToolResult.Image.of(bytes.toByteArray(), "image/png");
		}
	}

	/** Old UI workers can otherwise mark a freshly reset node complete during the next run. */
	private boolean awaitShutdown(NeuGraph graph, CallContext context) throws InterruptedException {
		return waitUntil(() -> !graph.executionInFlight() && graph.graph.getNodeList().stream()
				.noneMatch(n -> n instanceof BaseUINode && n.calculating && !n.complete), 3000, context);
	}

	private ToolResult stopGraph(JSONObject arguments, CallContext context) throws InterruptedException {
		NeuGraph graph = requireGraph(context);
		Graph loom = graph.graph;
		boolean hadUi = !loom.createdDisplays.isEmpty();
		if (!graph.executionInFlight() && !hadUi) {
			return ToolResult.ok("The graph was not running.");
		}
		loom.stop();
		return ToolResult.ok(!awaitShutdown(graph, context) ? "Asked the graph to stop; it is still shutting down."
				: "Stopped the graph" + (hadUi ? " and closed its UI." : "."));
	}

	private ToolResult waitFor(JSONObject arguments, CallContext context) throws InterruptedException {
		boolean forNode = arguments.has("node_id") && !arguments.isNull("node_id");
		String label = arguments.optString("terminal", "").trim();
		if (!label.isEmpty() && !forNode) {
			return ToolResult.error("Pass node_id with terminal, to say which node's terminal to wait for.");
		}
		double seconds = arguments.optDouble("seconds", forNode ? DEFAULT_WAIT_FOR_SECONDS : Double.NaN);
		if (Double.isNaN(seconds) || seconds < 0) {
			return ToolResult.error("Pass seconds as a number of seconds to wait, e.g. 5, or node_id to wait "
					+ "for a node to finish.");
		}
		seconds = Math.min(seconds, MAX_WAIT_SECONDS);
		long start = System.currentTimeMillis();
		long deadline = start + Math.round(seconds * 1000);
		if (!forNode) {
			while (System.currentTimeMillis() < deadline) {
				ensureNotCancelled(context);
				Thread.sleep(Math.min(100, Math.max(1, deadline - System.currentTimeMillis())));
			}
			StringBuilder out = new StringBuilder("Waited " + elapsed(start) + ".");
			NeuGraph graph = host.graph(context == null ? null : context.token());
			if (graph != null && graph.graph != null) {
				out.append(graph.graph.isRunning ? " The graph is running." : " The graph is not running.");
			}
			return ToolResult.ok(out.toString());
		}

		NeuGraph graph = requireGraph(context);
		Graph loom = graph.graph;
		int nodeId = arguments.optInt("node_id");
		com.loom.graph.Node node = loom.findNode(nodeId);
		if (node == null) {
			return ToolResult.error("No node with ID " + nodeId + ". Call get_graph for the current IDs.");
		}
		String nodeName = node.getClass().getSimpleName() + " (ID: " + nodeId + ")";
		Attribute attribute = null;
		if (!label.isEmpty()) {
			for (Attribute candidate : node.getAttributes()) {
				if (label.equalsIgnoreCase(candidate.label)) {
					attribute = candidate;
					break;
				}
			}
			if (attribute == null) {
				List<String> labels = node.getAttributes().stream().map(a -> "'" + a.label + "'").toList();
				return ToolResult.error(nodeName + " has no terminal '" + label + "'. Its terminals: "
						+ String.join(", ", labels) + ".");
			}
		}
		boolean fresh = arguments.optBoolean("fresh", false);
		Attribute watched = attribute;
		Object initialValue = watched == null ? null : safeValue(watched);
		long initialStart = node.startTime;
		java.util.function.BooleanSupplier done = watched != null
				? () -> {
					Object value = safeValue(watched);
					return hasValue(value) && (!fresh || value != initialValue);
				}
				: () -> node.complete && !node.calculating && (!fresh || node.startTime != initialStart);
		String target = watched == null ? nodeName + " to finish"
				: "'" + watched.label + "' on " + nodeName + " to get " + (fresh ? "a new" : "a") + " value";

		long stoppedSince = -1;
		while (!done.getAsBoolean()) {
			ensureNotCancelled(context);
			long now = System.currentTimeMillis();
			if (now >= deadline) {
				return ToolResult.ok("Timed out after " + elapsed(start) + " waiting for " + target + ". "
						+ (node.calculating ? "The node is still running." : "The node is not running.")
						+ (loom.isRunning ? " The graph is running." : " The graph is not running."));
			}
			if (loom.isRunning || node.calculating) {
				stoppedSince = -1;
			} else if (stoppedSince < 0) {
				stoppedSince = now;
			} else if (now - stoppedSince >= WAIT_IDLE_GRACE_MS) {
				return ToolResult.error("Stopped waiting for " + target + " after " + elapsed(start)
						+ ": the graph is not running, so it will not happen. Start it with run_graph (use "
						+ "keep_running to leave it running) and wait again.");
			}
			Thread.sleep(Math.min(50, Math.max(1, deadline - now)));
		}

		JSONObject valueArgs = new JSONObject().put("node_id", nodeId).put("max_chars", 4000);
		if (watched != null) {
			valueArgs.put("terminal", watched.label);
		}
		ToolResult values = getTerminalValue(valueArgs, context);
		String headline = "Done after " + elapsed(start) + ": " + (watched == null
				? nodeName + " finished in " + node.executionTime + " ms."
				: "'" + watched.label + "' on " + nodeName + " has a value.");
		return ToolResult.images(headline + "\n\n" + values.text, values.images, false);
	}

	private static Object safeValue(Attribute attribute) {
		try {
			return attribute.getValue();
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** Null and empty values do not count: the runtime fills unset outputs with "". */
	private static boolean hasValue(Object value) {
		if (value == null) {
			return false;
		}
		if (value instanceof CharSequence text) {
			return text.length() > 0;
		}
		if (value instanceof java.util.Collection<?> items) {
			return !items.isEmpty();
		}
		if (value instanceof java.util.Map<?, ?> map) {
			return !map.isEmpty();
		}
		return true;
	}

	private static String elapsed(long start) {
		return String.format(Locale.ROOT, "%.1f s", (System.currentTimeMillis() - start) / 1000.0);
	}

	/**
	 * Waits until no node has started or finished for {@code quietMs}, the graph
	 * stops running, or {@code timeoutMs} passes. Nodes that keep running on
	 * purpose (UI components polling their value) do not count as activity.
	 *
	 * @return false on timeout or cancellation
	 */
	static boolean waitForQuiet(Graph graph, long quietMs, long timeoutMs, java.util.function.BooleanSupplier cancelled)
			throws InterruptedException {
		long deadline = System.currentTimeMillis() + timeoutMs;
		String last = activity(graph);
		long lastChange = System.currentTimeMillis();
		while (graph.isRunning) {
			if (cancelled.getAsBoolean()) {
				return false;
			}
			long now = System.currentTimeMillis();
			// A canvas stays "calculating" both while compiling its script and
			// after opening. Only the latter is ready to receive playtest input.
			if (now - lastChange >= quietMs && graph.getNodeList().stream().noneMatch(node ->
					node instanceof UiCanvasNode canvas && canvas.calculating && !canvas.complete
							&& canvas.getUIOutput() == null)) {
				return true;
			}
			if (now >= deadline) {
				return false;
			}
			Thread.sleep(50);
			String current = activity(graph);
			if (!current.equals(last)) {
				last = current;
				lastChange = System.currentTimeMillis();
			}
		}
		return true;
	}

	private static String activity(Graph graph) {
		StringBuilder out = new StringBuilder();
		for (com.loom.graph.Node node : new ArrayList<>(graph.getNodeList())) {
			out.append(node.complete ? 'c' : node.calculating ? 'r' : '-');
		}
		return out.append(graph.createdDisplays.size()).toString();
	}

	private ToolResult undo(JSONObject arguments, CallContext context) {
		NeuGraph graph = requireGraph(context);
		ensureEditable(graph);
		ensureNotCancelled(context);
		String before = graph.getSaveString();
		graph.undo();
		if (before.equals(graph.getSaveString())) {
			return ToolResult.error("Nothing to undo.");
		}
		return ToolResult.ok("Reverted the last change.\n\n" + describeGraph(graph));
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	private NeuGraph requireGraph(CallContext context) {
		NeuGraph graph = host.graph(context == null ? null : context.token());
		if (graph == null || graph.graph == null) {
			throw new IllegalStateException("The graph this agent works on is no longer open in Neu.");
		}
		return graph;
	}

	private boolean isCancelled(CallContext context) {
		return cancelled != null && context != null && cancelled.test(context.token());
	}

	private void ensureNotCancelled(CallContext context) {
		if (isCancelled(context)) {
			throw new IllegalStateException("Stopped by the user.");
		}
	}

	private boolean waitUntil(java.util.function.BooleanSupplier condition, long timeoutMs, CallContext context)
			throws InterruptedException {
		long deadline = System.currentTimeMillis() + timeoutMs;
		while (!condition.getAsBoolean()) {
			if (System.currentTimeMillis() >= deadline || isCancelled(context)) {
				return condition.getAsBoolean();
			}
			Thread.sleep(25);
		}
		return true;
	}

	static String describeGraph(NeuGraph graph) {
		Graph loom = graph.graph;
		int count = loom.getNodeList().size();
		if (count == 0) {
			return "The graph is empty.";
		}
		// Keep large inline values from crowding subsequent nodes out of a model's context.
		String summary = loom.getSummary().lines().map(line -> line.startsWith("Quick Settings: ") && line.length() > 2000
				? truncate(line, 2000) + " (use get_terminal_value for the full input)" : line)
				.collect(java.util.stream.Collectors.joining("\n"));
		StringBuilder out = new StringBuilder();
		out.append("Graph '").append(graph.getTabTitle()).append("' with ").append(count)
				.append(count == 1 ? " node" : " nodes").append(":\n\n");
		if (summary.length() > MAX_SUMMARY_CHARS) {
			out.append(summary, 0, MAX_SUMMARY_CHARS).append("\n... [graph summary truncated at ")
					.append(MAX_SUMMARY_CHARS).append(" characters]");
		} else {
			out.append(summary);
		}
		return out.toString();
	}

	/** Include canvas, script and shader exceptions even if the graph kept running. */
	static List<String> collectErrors(Graph graph) {
		List<String> errors = new ArrayList<>();
		for (com.loom.graph.Node node : new ArrayList<>(graph.getNodeList())) {
			if (node instanceof com.loom.graph.nodes.ReadFileNode && node.complete
					&& com.loom.ProjectResources.isResourcePath(node.properties.optString("quick_filePath"))) {
				// ReadFile can return empty text on a missing file without setting its error output.
				Object loaded = node.getAttribute("loadedFilePath").getValue();
				if (loaded instanceof String path && !path.isBlank() && !Files.isRegularFile(Path.of(path))) {
					errors.add("ReadFile (ID: " + node.getID() + ") missing file: " + path);
				}
			}
			for (Attribute attribute : node.getAttributes()) {
				if (attribute.isInput() || attribute.label == null
						|| !(attribute.label.toLowerCase(Locale.ROOT).contains("error")
								|| attribute.label.equalsIgnoreCase("exception_log"))) {
					continue;
				}
				Object value = attribute.getValue();
				if (value == null || value.toString().isBlank() || "false".equalsIgnoreCase(value.toString())) {
					continue;
				}
				errors.add(node.getClass().getSimpleName() + " (ID: " + node.getID() + ") " + attribute.label + ": "
						+ truncate(value.toString(), MAX_VALUE_CHARS));
			}
		}
		return errors;
	}

	static String format(MagicHand hand, Object result) {
		if (result == null) {
			return "(no result)";
		}
		if (result instanceof com.jinteractive.gui.nodes.Node.Port port) {
			return formatPort(hand, port);
		}
		if (result instanceof com.jinteractive.gui.nodes.Node node) {
			return formatNode(node);
		}
		if (result instanceof Collection<?> items) {
			if (items.isEmpty()) {
				return "(none)";
			}
			StringBuilder out = new StringBuilder().append(items.size()).append(" item(s)");
			int shown = 0;
			for (Object item : items) {
				if (shown++ == 50) {
					out.append("\n      ... ").append(items.size() - 50).append(" more");
					break;
				}
				out.append("\n      [").append(shown - 1).append("] ").append(format(hand, item));
			}
			return out.toString();
		}
		if (result instanceof Object[] array) {
			return format(hand, java.util.Arrays.asList(array));
		}
		return truncate(String.valueOf(result), 4000);
	}

	private static String formatNode(com.jinteractive.gui.nodes.Node node) {
		if (node instanceof NeuNode neuNode && neuNode.getNode() != null) {
			return "node '" + node.getTitle() + "' (ID: " + neuNode.getNode().getID() + ", "
					+ neuNode.getNode().getClass().getSimpleName() + ")";
		}
		return "node '" + node.getTitle() + "'";
	}

	private static String formatPort(MagicHand hand, com.jinteractive.gui.nodes.Node.Port port) {
		StringBuilder out = new StringBuilder("terminal '").append(port.getLabel()).append("' (ID: ");
		try {
			out.append(hand.getTerminalId(port));
		} catch (RuntimeException e) {
			out.append('?');
		}
		out.append(", ").append(port.isInput ? "input" : "output");
		if (port.parentNode != null) {
			out.append(" of ").append(formatNode(port.parentNode));
		}
		out.append(port.getConnected() != null ? ", connected" : "");
		Object value = port.getValue();
		if (value != null && !value.toString().isEmpty()) {
			out.append(", value: ").append(truncate(value.toString(), 120));
		}
		return out.append(')').toString();
	}

	private static List<String> nodeCatalog() {
		List<String> catalog = nodeCatalog;
		if (catalog == null) {
			synchronized (NeuMcpTools.class) {
				catalog = nodeCatalog;
				if (catalog == null) {
					// Instantiates every node class once, so it is worth keeping.
					catalog = List.of(NodeLoader.getAllSimpleNodeIOs().split("\n"));
					nodeCatalog = catalog;
				}
			}
		}
		return catalog;
	}

	private static List<String> examples() {
		List<String> loaded = examples;
		if (loaded == null) {
			synchronized (NeuMcpTools.class) {
				loaded = examples;
				if (loaded == null) {
					loaded = splitExamples(loadExamplesText());
					examples = loaded;
				}
			}
		}
		return loaded;
	}

	private static String loadExamplesText() {
		// Prefer the working copy so edits show up when running from the IDE.
		Path working = Path.of(System.getProperty("user.dir"), "src", "magic-hand-examples.txt");
		try {
			if (Files.isRegularFile(working)) {
				return Files.readString(working, StandardCharsets.UTF_8);
			}
		} catch (IOException ignored) {
			// Fall back to the bundled copy.
		}
		try (InputStream in = NeuMcpTools.class.getResourceAsStream("/mcp/magichand-examples.txt")) {
			if (in != null) {
				return new String(in.readAllBytes(), StandardCharsets.UTF_8);
			}
		} catch (IOException ignored) {
			// No examples available.
		}
		return "";
	}

	static List<String> splitExamples(String text) {
		List<String> out = new ArrayList<>();
		int examplesStart = text.indexOf("Examples:");
		String body = examplesStart >= 0 ? text.substring(examplesStart + "Examples:".length()) : text;
		for (String chunk : body.split("\n\\*{5,}\\s*\n")) {
			if (chunk.contains("Instructions:")) {
				out.add(chunk.trim());
			}
		}
		return List.copyOf(out);
	}

	private static String instructionsOf(String example) {
		int index = example.indexOf("Instructions:");
		if (index < 0) {
			return example;
		}
		int end = example.indexOf('\n', index);
		return end < 0 ? example.substring(index) : example.substring(index, end);
	}

	/**
	 * Ranks lines by how many query terms they contain, counting terms found in
	 * the key (e.g. the node name) double.
	 */
	static List<String> rank(List<String> lines, String query, int limit,
			java.util.function.Function<String, String> key) {
		String[] terms = query.toLowerCase(Locale.ROOT).split("[\\s,]+");
		for (int i = 0; i < terms.length; i++) {
			// "AdditionNode" finds "Addition": catalog names drop the Node suffix.
			if (terms[i].length() > 4 && terms[i].endsWith("node")) {
				terms[i] = terms[i].substring(0, terms[i].length() - 4);
			}
		}
		record Scored(String line, int score) {
		}
		List<Scored> scored = new ArrayList<>();
		for (String line : lines) {
			String lower = line.toLowerCase(Locale.ROOT);
			String lowerKey = key.apply(line).toLowerCase(Locale.ROOT);
			int score = 0;
			for (String term : terms) {
				if (term.isEmpty()) {
					continue;
				}
				if (lowerKey.contains(term)) {
					score += 3;
				} else if (lower.contains(term)) {
					score += 1;
				}
			}
			if (score > 0) {
				scored.add(new Scored(line, score));
			}
		}
		scored.sort(Comparator.comparingInt(Scored::score).reversed());
		List<String> out = new ArrayList<>();
		for (int i = 0; i < scored.size() && i < limit; i++) {
			out.add(scored.get(i).line());
		}
		return out;
	}

	static String truncate(String text, int max) {
		return text.length() <= max ? text : text.substring(0, max) + "… [" + (text.length() - max) + " more chars]";
	}

	static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	static JSONObject schema(JSONObject properties, String... required) {
		JSONObject schema = new JSONObject().put("type", "object").put("properties", properties);
		if (required.length > 0) {
			schema.put("required", new JSONArray(required));
		}
		return schema.put("additionalProperties", false);
	}

	static JSONObject prop(String type, String description) {
		return new JSONObject().put("type", type).put("description", description);
	}

	static JSONObject readOnly() {
		return new JSONObject().put("readOnlyHint", true).put("openWorldHint", false);
	}

	private static final String GUIDE = """
			=== How to edit a Neu graph with MagicHand ===
			The simplest way, with names and terminal labels (no IDs to copy, no lines to count):
			  a = createinput Number a          # a Module Input; its value comes out of "output"
			  b = createinput Number b
			  sum = create Addition             # the result lists the node's input and output labels
			  y = createoutput Number y         # a Module Output; connect into its "value" input
			  connect @a "output" @sum "a"      # connect <node> "<output label>" <node> "<input label>"
			  connect @b "output" @sum "b"
			  connect @sum "output" @y "value"
			  set @sum "b" 2                    # set <node> "<input label>" <value> (unconnected inputs only)
			- 'name = <command>' names a result. @name works in this script and in later run_magichand calls.
			  Existing nodes can be used by their numeric node ID from get_graph instead of a name.
			- Terminal labels come from the create result, describe_node_type or get_graph. Use them exactly.
			- Module Input nodes: set their test value with set <node> "value" <x>; read them from "output".
			  Module Output nodes: connect the result into "value".
			- Older forms still work: 'getid <node> "<label>"' returns a terminal ID; 'goto <terminal>' then
			  'set <value>'; 'connect <output_terminal_id> <input_terminal_id>'; @N is the result of command N
			  of the same script, counted from 0. Terminal IDs can change after edits, so prefer labels.
			- Do not set outputs or inputs that are already connected. To change one, remove its link first:
			  disconnect @sum "a" (or disconnect @a "output" @sum "a" for one link). delete @sum removes a node.
			- createmodule "<path>" adds an installed module (see list_modules) as one node; its terminals are
			  the module's input and output labels.
			- Strings with spaces or newlines go in double quotes; escape inner quotes and newlines (\\n, \\").
			- createinput/createoutput types: Text, Select, Number, Boolean, JSON, Image, Video, List, File, Any.
			- A Select module input shows a dropdown. Set its choices on the node's "value" terminal:
			  getid <node_id> "value", then setoptions <terminal_id> "<options>". Options can be a fixed list,
			  one per line ("fast\\nbalanced\\nbest"), or one dynamic source that the dropdown fills when it is shown:
			    #{<folder>}        ComfyUI models in that models folder: #{checkpoints}, #{loras}, #{vae},
			                       #{upscale_models}, #{controlnet}. Aliases: checkpoint/ckpt, lora, control_net.
			    #{<folder>/<sub>}  only models under that subfolder, e.g. #{loras/flux}.
			    #{model-folder}    uses the input's own label as the folder, so label the input e.g. "loras".
			    @{models}          models installed in Ollama (same as @{ollama-models}).
			    @{local-models}    every local model, across Ollama, LM Studio and llama.cpp.
			    ${VAR}/<dir>       file names in a local directory; ${VAR} and $VAR expand from Neu's
			                       environment settings or the OS, e.g. ${HOME}/Pictures/styles.
			  Prefer a dynamic source over a hard-coded list of model or file names, so the module keeps
			  working on other machines. Set the input's default value to one of the expected options.
			- Execution stops at the first failing command; the commands before it are already applied.
			- Line-number prefixes such as '0: ' in the examples are optional.""";
}
