package com.neoloom.mcp;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.json.JSONObject;

import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.NeuNode;
import com.neoloom.main.Submodules;
import com.neoloom.project.NeuProject;
import com.neoloom.project.ProjectRefactor;
import com.neoloom.mcp.McpServer.CallContext;
import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;

/**
 * Tools for building {@link Submodules}: module graphs the agent makes for the
 * graph it is editing, saved next to that graph's other submodules and added to
 * it with {@code createmodule "submodule:<name>"}. A submodule is edited with
 * the same MagicHand scripts as the main graph, but in a graph that is never
 * shown, so the user's canvas only changes when instances are refreshed.
 */
final class SubmoduleMcpTools {
	/** Names scripts gave to nodes, per submodule file, so later edits can use @name. */
	private static final java.util.Map<String, java.util.Map<String, Integer>> NAMES_BY_FILE =
			new java.util.concurrent.ConcurrentHashMap<>();


	private static final int MAX_SUMMARY_CHARS = 60_000;
	private static final int DEFAULT_RUN_TIMEOUT_SECONDS = 60;
	private static final int MAX_RUN_TIMEOUT_SECONDS = 900;

	private final NeuMcpTools.GraphHost host;
	private final Predicate<String> cancelled;
	private final Supplier<GraphicsPanel> appPanel;

	SubmoduleMcpTools(NeuMcpTools.GraphHost host, Predicate<String> cancelled) {
		this(host, cancelled, () -> Neu.neu);
	}

	/**
	 * @param appPanel the panel editor nodes are built on. Tabs do not carry their
	 *                 own: Neu hands its panel to {@link NeuGraph#update} every frame.
	 */
	SubmoduleMcpTools(NeuMcpTools.GraphHost host, Predicate<String> cancelled, Supplier<GraphicsPanel> appPanel) {
		this.host = host;
		this.cancelled = cancelled;
		this.appPanel = appPanel;
	}

	void registerAll(McpServer server) {
		JSONObject name = NeuMcpTools.prop("string",
				"Submodule name, e.g. 'ui/todo-row'. '/' groups related ones in folders. In a Neu project the name is "
						+ "a path inside src/ (ui/todo-row = src/ui/todo-row.neu), new ones need a folder, and "
						+ "'lib/<name>' reads a standard-library module (read-only).");

		server.addTool(new Tool("list_submodules", "List submodules",
				"Lists the submodules of the open graph: module graphs built for it (with edit_submodule) that are "
						+ "added as nodes with 'createmodule \"submodule:<name>\"'. One per line as 'name : (inputs) ; "
						+ "(outputs)', with how many instances the graph has. In a Neu project these are all the "
						+ "project's modules in src/, grouped by folder, plus the read-only standard-library modules "
						+ "in lib/; check it before building something new and reuse or extend what is there.",
				NeuMcpTools.schema(new JSONObject()), NeuMcpTools.readOnly(), this::listSubmodules));

		server.addTool(new Tool("get_submodule", "Get submodule",
				"Returns one submodule's inputs and outputs, its instances in the open graph, and its full node "
						+ "graph with node IDs, like get_graph does for the open graph. Use those IDs in "
						+ "edit_submodule scripts.",
				NeuMcpTools.schema(new JSONObject().put("name", name), "name"), NeuMcpTools.readOnly(),
				this::getSubmodule));

		server.addTool(new Tool("edit_submodule", "Edit submodule",
				"Creates or edits a submodule of the open graph by running a MagicHand script on it, the same "
						+ "language as run_magichand, in a separate graph that starts empty for a new name. Give it "
						+ "an interface with createinput/createoutput. The result is saved to the graph's submodule "
						+ "folder, and instances already in the open graph are updated to match. Add it to the "
						+ "open graph afterwards with run_magichand: 'createmodule \"submodule:<name>\"', or "
						+ "'createmodule \"submodule:<name>\" spawn' for a node that starts a new copy on every "
						+ "run (rows a button adds, one copy per item). Node IDs come from this tool's result or "
						+ "get_submodule; @N references work within one script as in run_magichand. In a Neu project "
						+ "the module is saved in src/<name>.neu, where the whole project can use it; put a new one "
						+ "in a folder with related modules (ui/, data/, ai/...). lib/ modules and the entry point "
						+ "src/main.neu cannot be edited.",
				NeuMcpTools.schema(new JSONObject().put("name", name)
						.put("script", NeuMcpTools.prop("string", "MagicHand commands, one per line.")),
						"name", "script"),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", true)
						.put("idempotentHint", false).put("openWorldHint", false),
				host.editing(this::editSubmodule)));

		server.addTool(new Tool("run_submodule", "Run submodule",
				"Runs a submodule on its own with the given input values and reports its outputs and any node "
						+ "errors, to test a calculation before using it. A submodule that builds UI needs the "
						+ "parent graph's container: test it by running the open graph with run_graph keep_running "
						+ "instead.",
				NeuMcpTools.schema(new JSONObject().put("name", name)
						.put("inputs", NeuMcpTools.prop("object",
								"Values for the submodule's inputs by label, e.g. {\"a\": 2, \"text\": \"hi\"}. "
										+ "Inputs left out use their defaults."))
						.put("timeout_seconds", NeuMcpTools.prop("integer", "Stop the run after this many "
								+ "seconds (default " + DEFAULT_RUN_TIMEOUT_SECONDS + ", max "
								+ MAX_RUN_TIMEOUT_SECONDS + ").")),
						"name"),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", false)
						.put("idempotentHint", false).put("openWorldHint", true),
				this::runSubmodule));

		server.addTool(new Tool("delete_submodule", "Delete submodule",
				"Deletes a submodule's file. Instances in the open graph keep working from their embedded copy "
						+ "but can no longer be updated; delete those nodes with run_magichand if they are unused.",
				NeuMcpTools.schema(new JSONObject().put("name", name), "name"),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", true)
						.put("idempotentHint", true).put("openWorldHint", false),
				host.editing(this::deleteSubmodule)));
	}

	// ------------------------------------------------------------------
	// Tools
	// ------------------------------------------------------------------

	private ToolResult listSubmodules(JSONObject arguments, CallContext context) throws IOException {
		NeuGraph graph = requireGraph(context);
		NeuProject project = Submodules.projectOf(graph);
		if (project != null) {
			return ToolResult.ok(projectModules(graph, project));
		}
		File folder = Submodules.folder(graph);
		List<ModuleCatalog.Module> submodules = new ModuleCatalog(folder::toPath).graphs();
		if (submodules.isEmpty()) {
			return ToolResult.ok("'" + graph.getTabTitle() + "' has no submodules yet. Build one with edit_submodule; "
					+ "it is saved in " + folder + ".");
		}
		StringBuilder out = new StringBuilder();
		out.append(submodules.size()).append(" submodule(s) of '").append(graph.getTabTitle()).append("' in ")
				.append(folder).append(":\n");
		for (ModuleCatalog.Module module : submodules) {
			int instances = Submodules.instances(graph, module.file().toFile()).size();
			out.append(module.summary()).append("  [").append(instances)
					.append(instances == 1 ? " instance" : " instances").append(" in the graph]\n");
		}
		return ToolResult.ok(out.toString().trim());
	}

	private ToolResult getSubmodule(JSONObject arguments, CallContext context) throws IOException {
		NeuGraph graph = requireGraph(context);
		String name = Submodules.normalizeName(arguments.getString("name"));
		File file = locate(graph, name, false);
		if (!file.isFile()) {
			return missing(graph, name);
		}
		JSONObject document = new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8));
		Graph loom = Graph.fromJSON(document);
		StringBuilder out = new StringBuilder();
		appendOverview(out, graph, name, file, document);
		out.append('\n').append(summary(loom));
		return ToolResult.ok(out.toString());
	}

	private ToolResult editSubmodule(JSONObject arguments, CallContext context) throws IOException {
		NeuGraph graph = requireGraph(context);
		String name = Submodules.normalizeName(arguments.getString("name"));
		String script = arguments.getString("script");
		ensureNotCancelled(context);
		File file = locate(graph, name, true);
		boolean created = !file.isFile();
		NeuProject project = Submodules.projectOf(graph);
		String similarNote = "";
		if (created && project != null) {
			String rule = newProjectModuleProblem(project, name);
			if (rule != null) {
				return ToolResult.error(rule);
			}
			similarNote = similarModules(project, name);
		}

		GraphicsPanel panel = graph.getPanel() != null ? graph.getPanel() : appPanel.get();
		if (panel == null) {
			return ToolResult.error("Submodules can only be edited while Neu's editor is open.");
		}
		Camera camera = graph.getCamera() != null ? graph.getCamera() : panel.getCamera();
		NeuGraph submodule = new NeuGraph();
		submodule.setPanel(panel);
		submodule.setCamera(camera);
		submodule.setTransientTabTitle(name);
		if (!created) {
			submodule.loadDocument(new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8)));
		}
		submodule.update(panel, 0f);
		String before = submodule.getSaveString();
		MagicHand hand = new MagicHand(submodule, camera, true);
		try {
			String[] commands = hand.parseNewlineSequence(script);
			if (commands.length == 0) {
				return ToolResult.error("The script has no commands (only blank lines or comments).");
			}
			String namesKey = file.getAbsolutePath();
			hand.setNamedNodes(NAMES_BY_FILE.getOrDefault(namesKey, java.util.Map.of()));
			Object[] results = hand.executeCommandSequence(commands, () -> {
				if (isCancelled(context)) {
					hand.destroy();
				}
			});
			java.util.Map<String, Integer> names = hand.namedNodes();
			NAMES_BY_FILE.put(namesKey, names);
			StringBuilder out = new StringBuilder();
			boolean failed = NeuMcpTools.appendScriptResults(out, hand, commands, results);
			NeuMcpTools.appendNames(out, names);
			if (isCancelled(context)) {
				return ToolResult.error("Stopped by the user; the submodule was not saved.\n" + out);
			}

			if (failed) {
				removeHalfCreatedNodes(submodule);
			}
			submodule.setNodeQuickInputs();
			boolean changed = !before.equals(submodule.getSaveString());
			int refreshed = 0;
			if (changed) {
				submodule.autoArrangeNodes();
				submodule.setNodeQuickInputs();
				Submodules.ensureFolder(graph);
				Files.createDirectories(file.getParentFile().toPath());
				Files.writeString(file.toPath(), submodule.toDocumentJSON().toString(2), StandardCharsets.UTF_8);
				refreshed = refreshInstances(graph, file);
			}

			if (changed && created && !similarNote.isEmpty()) {
				out.append('\n').append(similarNote).append('\n');
			}
			if (failed) {
				int skipped = commands.length - results.length;
				out.append("\nCommand ").append(results.length - 1).append(" failed")
						.append(skipped > 0 ? "; the remaining " + skipped + " command(s) were not run" : "")
						.append(". ");
				out.append(changed ? "The commands before it were applied and saved. Fix the problem and run "
						+ "only the remaining commands (get_submodule shows fresh IDs).\n"
						: "Nothing was changed" + (created ? ", so the submodule was not created" : "") + ".\n");
			} else {
				out.append("\nAll ").append(results.length).append(" command(s) succeeded.\n");
			}
			if (changed || !created) {
				out.append('\n');
				appendOverview(out, graph, name, file,
						new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8)));
				if (refreshed > 0) {
					out.append("Updated ").append(refreshed).append(refreshed == 1 ? " instance" : " instances")
							.append(" in the open graph to this version.\n");
				}
				out.append('\n').append(summary(submodule.graph));
			}
			return failed ? ToolResult.error(out.toString()) : ToolResult.ok(out.toString());
		} finally {
			hand.destroy();
			submodule.destroy();
		}
	}

	private ToolResult runSubmodule(JSONObject arguments, CallContext context) throws Exception {
		NeuGraph graph = requireGraph(context);
		String name = Submodules.normalizeName(arguments.getString("name"));
		File file = locate(graph, name, false);
		if (!file.isFile()) {
			return missing(graph, name);
		}
		ensureNotCancelled(context);
		int timeoutSeconds = NeuMcpTools.clamp(arguments.optInt("timeout_seconds", DEFAULT_RUN_TIMEOUT_SECONDS), 1,
				MAX_RUN_TIMEOUT_SECONDS);
		JSONObject inputs = arguments.optJSONObject("inputs");
		if (inputs == null) {
			inputs = new JSONObject();
		}

		Graph loom = Graph.fromJSON(new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8)));
		List<String> labels = new ArrayList<>();
		List<ModuleOutputNode> outputs = new ArrayList<>();
		for (Node node : loom.getNodeList()) {
			if (node instanceof ModuleInputNode input) {
				labels.add(input.label);
				if (inputs.has(input.label)) {
					Object value = inputs.get(input.label);
					input.properties.put("quick_value", value == JSONObject.NULL ? null : value);
				}
			} else if (node instanceof ModuleOutputNode output) {
				outputs.add(output);
			}
		}
		List<String> unknown = new ArrayList<>();
		for (String key : inputs.keySet()) {
			if (!labels.contains(key)) {
				unknown.add(key);
			}
		}
		if (!unknown.isEmpty()) {
			return ToolResult.error("Submodule '" + name + "' has no input(s) " + String.join(", ", unknown)
					+ ". Its inputs are: " + (labels.isEmpty() ? "(none)" : String.join(", ", labels)) + ".");
		}

		long start = System.currentTimeMillis();
		graph.modelScope().bind(loom);
		Thread runner = new Thread(loom::execute, "RunSubmodule-" + name);
		runner.setDaemon(true);
		runner.start();
		long deadline = start + timeoutSeconds * 1000L;
		while (runner.isAlive() && System.currentTimeMillis() < deadline && !isCancelled(context)) {
			runner.join(25);
		}
		boolean finished = !runner.isAlive();
		String status = finished ? "finished"
				: isCancelled(context) ? "stopped by the user" : "timed out after " + timeoutSeconds + "s and was stopped";
		StringBuilder out = new StringBuilder();
		out.append("Submodule '").append(name).append("' ").append(status).append(" in ")
				.append(String.format(Locale.ROOT, "%.1f", (System.currentTimeMillis() - start) / 1000.0))
				.append("s.\n");
		outputs.sort((a, b) -> Double.compare(a.properties.optDouble("y", 0), b.properties.optDouble("y", 0)));
		out.append(outputs.isEmpty() ? "It has no outputs.\n" : "Outputs:\n");
		for (ModuleOutputNode output : outputs) {
			Object value = output.getAttribute("value").getValue();
			out.append("  - ").append(output.label).append(": ")
					.append(value == null ? "(no value)" : NeuMcpTools.truncate(String.valueOf(value), 2000))
					.append('\n');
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
		return finished && errors.isEmpty() ? ToolResult.ok(out.toString().trim())
				: ToolResult.error(out.toString().trim());
	}

	private ToolResult deleteSubmodule(JSONObject arguments, CallContext context) throws IOException {
		NeuGraph graph = requireGraph(context);
		ensureNotCancelled(context);
		String name = Submodules.normalizeName(arguments.getString("name"));
		File file = locate(graph, name, true);
		if (!file.isFile()) {
			return missing(graph, name);
		}
		NeuProject project = Submodules.projectOf(graph);
		if (project != null) {
			List<String> users = new ArrayList<>();
			for (ProjectRefactor.Usage usage : ProjectRefactor.usages(project, file)) {
				if (graph.file == null || !usage.file().getAbsoluteFile().equals(graph.file.getAbsoluteFile())) {
					users.add(ProjectRefactor.display(project, usage.file()));
				}
			}
			if (!users.isEmpty()) {
				return ToolResult.error(project.relativize(file) + " is still used by " + String.join(", ", users)
						+ ". Other graphs of the project depend on it, so it was not deleted. Leave it, or remove "
						+ "it from those graphs first if the user asked for that.");
			}
		}
		Files.delete(file.toPath());
		List<ModuleNode> instances = Submodules.instances(graph, file);
		StringBuilder out = new StringBuilder("Deleted submodule '").append(name).append("'.");
		if (!instances.isEmpty()) {
			out.append(" The graph still has ").append(instances.size())
					.append(instances.size() == 1 ? " instance" : " instances").append(" (node ID")
					.append(instances.size() == 1 ? " " : "s ").append(ids(instances))
					.append("), which keep their embedded copy.");
		}
		return ToolResult.ok(out.toString());
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	/**
	 * Drops runtime nodes that have no editor node, which a create command leaves
	 * behind when building the editor node fails, so they are not saved.
	 */
	private static void removeHalfCreatedNodes(NeuGraph graph) {
		Set<Node> shown = new HashSet<>();
		for (com.jinteractive.gui.nodes.Node node : new ArrayList<>(graph.nodes)) {
			if (node instanceof NeuNode neuNode && neuNode.getNode() != null) {
				shown.add(neuNode.getNode());
			}
		}
		for (Node node : new ArrayList<>(graph.graph.getNodeList())) {
			if (!shown.contains(node)) {
				graph.graph.removeNode(node.getID());
			}
		}
	}

	/** Reloads every instance of {@code file} in {@code graph}, as the node's Reload action does. */
	private static int refreshInstances(NeuGraph graph, File file) throws IOException {
		List<ModuleNode> instances = Submodules.instances(graph, file);
		if (instances.isEmpty()) {
			return 0;
		}
		String json = Files.readString(file.toPath(), StandardCharsets.UTF_8);
		graph.createHistoricRecord(true);
		for (ModuleNode module : instances) {
			module.setModuleGraph(Graph.fromJSON(new JSONObject(json)));
		}
		List<NeuNode> editorNodes = new ArrayList<>();
		for (com.jinteractive.gui.nodes.Node node : new ArrayList<>(graph.nodes)) {
			if (node instanceof NeuNode neuNode) {
				editorNodes.add(neuNode);
				if (instances.contains(neuNode.getNode())) {
					neuNode.construct();
				}
			}
		}
		// Rebuilt terminals drop their wires on both ends; redraw them from the model.
		editorNodes.forEach(NeuNode::syncVisualConnections);
		return instances.size();
	}

	private static void appendOverview(StringBuilder out, NeuGraph graph, String name, File file,
			JSONObject document) {
		ModuleCatalog.Module module = ModuleCatalog.parse(file.getParentFile().toPath(), file.toPath(), document);
		NeuProject project = Submodules.projectOf(graph);
		boolean library = project != null && project.isInLib(file);
		out.append(library ? "Library module '" : "Submodule '").append(name).append("' (").append(file).append(")")
				.append(library ? " - read-only" : "").append('\n');
		String reference = library ? project.relativize(file).replaceFirst("(?i)\\.neu$", "")
				: Submodules.PREFIX + name;
		out.append("Add it with: createmodule \"").append(reference)
				.append("\"   (append ' spawn' for a new copy on every run)\n");
		List<ModuleNode> instances = Submodules.instances(graph, file);
		out.append("Instances in the open graph: ")
				.append(instances.isEmpty() ? "none" : instances.size() + " (node ID" + (instances.size() == 1 ? " " : "s ")
						+ ids(instances) + ")")
				.append('\n');
		out.append("Inputs (terminal labels on the module node):\n");
		NeuMcpTools.appendEndpoints(out, module.inputs(), true);
		out.append("Outputs:\n");
		NeuMcpTools.appendEndpoints(out, module.outputs(), false);
	}

	private static String ids(List<ModuleNode> modules) {
		List<String> ids = new ArrayList<>();
		for (ModuleNode module : modules) {
			ids.add(String.valueOf(module.getID()));
		}
		return String.join(", ", ids);
	}

	private static String summary(Graph loom) {
		int count = loom.getNodeList().size();
		if (count == 0) {
			return "The submodule graph is empty.";
		}
		String summary = loom.getSummary();
		StringBuilder out = new StringBuilder("Submodule graph with ").append(count)
				.append(count == 1 ? " node" : " nodes").append(":\n\n");
		if (summary.length() > MAX_SUMMARY_CHARS) {
			out.append(summary, 0, MAX_SUMMARY_CHARS).append("\n... [summary truncated at ").append(MAX_SUMMARY_CHARS)
					.append(" characters]");
		} else {
			out.append(summary);
		}
		return out.toString();
	}

	private ToolResult missing(NeuGraph graph, String name) throws IOException {
		NeuProject project = Submodules.projectOf(graph);
		if (project != null) {
			return ToolResult.error("The project has no module '" + name + "'.\n\n" + projectModules(graph, project));
		}
		List<String> names = new ArrayList<>();
		for (ModuleCatalog.Module module : new ModuleCatalog(() -> Submodules.folder(graph).toPath()).graphs()) {
			names.add(module.path());
		}
		return ToolResult.error("'" + graph.getTabTitle() + "' has no submodule '" + name + "'."
				+ (names.isEmpty() ? " It has no submodules yet; create one with edit_submodule."
						: " Its submodules: " + String.join(", ", names) + "."));
	}

	// ------------------------------------------------------------------
	// Projects
	// ------------------------------------------------------------------

	/**
	 * The file a submodule name means for {@code graph}. In a project, names are
	 * paths in src/; 'lib/...' reaches the standard-library copies, which are
	 * read-only, as are the entry point and the graph being edited.
	 *
	 * @param forWrite whether the caller will change or delete the file
	 * @throws IllegalArgumentException with a message for the agent when that is not allowed
	 */
	private static File locate(NeuGraph graph, String name, boolean forWrite) {
		NeuProject project = Submodules.projectOf(graph);
		if (project == null) {
			return Submodules.file(graph, name);
		}
		File file = name.startsWith(NeuProject.LIB_DIR + "/")
				? new File(project.root(), name + ".neu")
				: Submodules.file(graph, name);
		if (!forWrite) {
			return file;
		}
		if (project.isInLib(file)) {
			throw new IllegalArgumentException(project.relativize(file) + " is a standard-library module: lib/ is "
					+ "read-only. Use it as it is (createmodule \"" + name + "\"), or build a module of your own in "
					+ "src/ that wraps or replaces it.");
		}
		if (project.isMain(file)) {
			throw new IllegalArgumentException(project.main() + " is the project's entry point, not a module. "
					+ "Edit it with run_magichand when it is the open graph.");
		}
		if (graph.file != null && graph.file.getAbsoluteFile().equals(file.getAbsoluteFile())) {
			throw new IllegalArgumentException(project.relativize(file) + " is the graph you are editing; change it "
					+ "with run_magichand.");
		}
		return file;
	}

	/** Why a new project module named {@code name} should not be made, or null when it is fine. */
	private static String newProjectModuleProblem(NeuProject project, String name) {
		if (name.contains("/")) {
			return null;
		}
		Set<String> folders = new java.util.TreeSet<>();
		File[] children = project.srcDir().listFiles();
		if (children != null) {
			for (File child : children) {
				if (child.isDirectory() && !child.getName().startsWith(".")) {
					folders.add(child.getName() + "/");
				}
			}
		}
		return "Put new modules in a folder of src/ with related ones, e.g. '"
				+ (folders.isEmpty() ? "ui/" : folders.iterator().next()) + name + "'. "
				+ (folders.isEmpty() ? "src/ has no folders yet; start one named for what the module is about "
						+ "(ui/, data/, ai/, media/, io/...)."
						: "Existing folders: " + String.join(", ", folders)
								+ ". Pick the one that fits, or start a new one named for the topic.");
	}

	/** A note pointing at existing modules whose names are close to a new one, so they get reused. */
	private static String similarModules(NeuProject project, String name) {
		String leaf = leaf(name).toLowerCase(Locale.ROOT);
		List<String> similar = new ArrayList<>();
		for (File existing : project.neuFiles()) {
			if (project.isMain(existing)) {
				continue;
			}
			String path = project.relativize(existing).replaceFirst("(?i)\\.neu$", "");
			String other = leaf(path).toLowerCase(Locale.ROOT);
			if (other.equals(leaf) || (leaf.length() >= 4 && other.length() >= 4
					&& (other.contains(leaf) || leaf.contains(other))) || editDistance(leaf, other) <= 2) {
				similar.add(path);
			}
		}
		if (similar.isEmpty()) {
			return "";
		}
		return "Note: the project already has similar module(s): " + String.join(", ", similar) + ". If one does "
				+ "the same job, use or update it instead and delete this new one with delete_submodule.";
	}

	/** list_submodules for a project: src/ modules by folder, then lib/. */
	private static String projectModules(NeuGraph graph, NeuProject project) throws IOException {
		StringBuilder out = new StringBuilder();
		out.append("Modules of the project '").append(project.name()).append("' (").append(project.root())
				.append(").\n");
		List<ModuleCatalog.Module> src = new ModuleCatalog(() -> project.srcDir().toPath()).graphs();
		String currentFolder = null;
		int listed = 0;
		for (ModuleCatalog.Module module : src) {
			File file = module.file().toFile();
			if (project.isMain(file) || (graph.file != null && graph.file.getAbsoluteFile().equals(file.getAbsoluteFile()))) {
				continue;
			}
			if (listed == 0) {
				out.append("\nsrc/ - yours to use, update and extend (createmodule \"submodule:<name>\"):\n");
			}
			String path = module.path();
			int slash = path.lastIndexOf('/');
			String folder = slash < 0 ? "" : path.substring(0, slash + 1);
			if (!folder.equals(currentFolder)) {
				out.append("  ").append(folder.isEmpty() ? "(top level)" : folder).append('\n');
				currentFolder = folder;
			}
			int instances = Submodules.instances(graph, file).size();
			out.append("    ").append(module.summary());
			if (instances > 0) {
				out.append("  [").append(instances).append(instances == 1 ? " instance" : " instances")
						.append(" in the open graph]");
			}
			out.append('\n');
			listed++;
		}
		if (listed == 0) {
			out.append("\nsrc/ has no modules besides the entry point yet. Create one with edit_submodule, in a "
					+ "folder named for its topic (e.g. 'ui/todo-row').\n");
		}
		List<ModuleCatalog.Module> lib = new ModuleCatalog(() -> project.libDir().toPath()).graphs();
		if (!lib.isEmpty()) {
			out.append("\nlib/ - standard library and, in lib/<project>/, public files of project dependencies; read-only (createmodule \"lib/<name>\"; get_submodule and "
					+ "run_submodule accept 'lib/<name>'):\n");
			for (ModuleCatalog.Module module : lib) {
				out.append("    lib/").append(module.summary()).append('\n');
			}
		}
		out.append("\nEntry point (not a module): ").append(project.main());
		return out.toString();
	}

	private static String leaf(String path) {
		int slash = path.lastIndexOf('/');
		return slash < 0 ? path : path.substring(slash + 1);
	}

	private static int editDistance(String a, String b) {
		int[] previous = new int[b.length() + 1];
		int[] current = new int[b.length() + 1];
		for (int j = 0; j <= b.length(); j++) {
			previous[j] = j;
		}
		for (int i = 1; i <= a.length(); i++) {
			current[0] = i;
			for (int j = 1; j <= b.length(); j++) {
				int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
				current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
			}
			int[] swap = previous;
			previous = current;
			current = swap;
		}
		return previous[b.length()];
	}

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
}
