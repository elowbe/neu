package com.neoloom.main;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.nodes.Node;
import com.loom.FileLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.ModuleOutputNode;

/**
 * Records user actions in the editor (node creation/deletion, terminal
 * connections/disconnections and value changes) by polling the live graph and
 * diffing against the previous snapshot. Each detected change is translated
 * into one or more MagicHand commands that can be played back later via
 * {@link MagicHand#executeScript(String, Runnable)}.
 *
 * <p>
 * Recordings are portable: all node references resolve through Loom Node IDs
 * (which survive save/load), and terminal references are emitted as
 * {@code getid &lt;node&gt; "&lt;label&gt;"} commands so that the script keeps
 * working even when terminals get re-instantiated with different identity
 * hashes.
 * </p>
 */
public class MagicHandRecorder {

	private NeuGraph nodeGraph;

	private boolean recording;
	private final List<String> commands = new ArrayList<>();
	private final List<RecordListener> listeners = new ArrayList<>();

	// Parallel GraphScript transcript: written in lockstep with `commands`
	// during recording so the two buffers describe the same recorded
	// session in two different surface syntaxes. After recording stops the
	// user can edit either buffer independently (each setter only touches
	// its own list); during recording new actions append to both.
	private final List<String> graphScriptLines = new ArrayList<>();

	// Maps Loom node id -> GraphScript variable name assigned to the
	// `let n<x> = create(...)` line that produced it. Used so subsequent
	// emitted GraphScript lines can reference the freshly-created node by
	// name rather than by raw loom id.
	private final Map<Integer, String> graphScriptVarName = new HashMap<>();
	private int graphScriptVarCounter;

	// Maps Loom node id -> command result index of the create command that
	// produced it. Allows later commands to reference the freshly created node
	// using @N syntax during playback.
	private final Map<Integer, Integer> createdNodeIndex = new HashMap<>();

	// Loom node id -> remaining poll cycles to skip value/options/module-type
	// edits for. When a node is freshly created the GUI populates its inputs
	// with type-specific defaults (e.g. 0.0 for numeric inputs, "" for
	// strings) over the next few frames; the recorder used to see these as
	// user edits and emit spurious `set "0"` commands. Skipping a couple of
	// poll cycles lets those defaults settle into the baseline before normal
	// diffing resumes, so only the user's actual edits get recorded.
	private final Map<Integer, Integer> newNodeSettling = new HashMap<>();
	private static final int NEW_NODE_SETTLE_POLLS = 2;

	// Debounced "in-flight" edits keyed by node + label + kind. While the
	// user is actively typing in a box (or editing the options of a Select
	// attribute) we keep coalescing the latest observed value here and only
	// flush a single command once the value has held still for more than
	// FLUSH_DELAY_MS.
	private final Map<String, PendingEdit> pendingEdits = new LinkedHashMap<>();

	private GraphSnapshot lastSnapshot;
	private float pollTimer;
	private static final float POLL_INTERVAL = 0.1f; // seconds
	private static final long FLUSH_DELAY_MS = 600L;

	// Snapshot of the graph (in the same on-disk JSON format used by save) at
	// the moment recording started or was last cleared. Used by playback() to
	// restore the editor to a known baseline before replaying the script, and
	// by exportRecording(String, String) to bundle the starting state with the script.
	private JSONObject originalGraphState;

	public interface RecordListener {
		void onScriptChanged(String script);

		default void onGraphScriptChanged(String graphScript) {
		}

		void onRecordingStateChanged(boolean recording);
	}

	public MagicHandRecorder(NeuGraph nodeGraph) {
		this.nodeGraph = nodeGraph;
	}

	public void addListener(RecordListener l) {
		if (l != null && !listeners.contains(l)) {
			listeners.add(l);
		}
	}

	public NeuGraph getNodeGraph() {
		return nodeGraph;
	}

	public void setNodeGraph(NeuGraph nodeGraph) {
		// Flush before the snapshot baseline shifts so we don't drop a
		// debounced edit on graph swap.
		flushAllPending();
		// Settling counters are tied to loom node ids in the previous graph
		// - they're meaningless against the new graph's nodes. Same for
		// GraphScript variable names: the loom ids they were keyed by belong
		// to the outgoing graph and won't repeat against the new one.
		newNodeSettling.clear();
		graphScriptVarName.clear();
		this.nodeGraph = nodeGraph;
		// Re-baseline so that switching graphs doesn't dump the new graph's
		// state into the script.
		if (recording) {
			lastSnapshot = takeSnapshot();
			// The "original" graph for the active recording must follow the
			// user to whichever graph they're now editing - otherwise
			// playback would try to restore the wrong tab.
			originalGraphState = captureGraphState();
		} else {
			lastSnapshot = null;
		}
	}

	public boolean isRecording() {
		return recording;
	}

	public void start() {
		if (recording)
			return;
		recording = true;
		// Re-baseline so we don't dump the entire current state into the script.
		lastSnapshot = takeSnapshot();
		// Snapshot the full graph as it looked just before the user started
		// recording - this is the state playback will restore to, and the
		// state that gets bundled into an exported recording.
		originalGraphState = captureGraphState();
		pollTimer = 0;
		fireRecordingStateChanged();
	}

	public void stop() {
		if (!recording)
			return;
		// Flush any in-flight typing before pausing so the partial edit
		// doesn't get lost.
		flushAllPending();
		recording = false;
		fireRecordingStateChanged();
	}

	public void clear() {
		commands.clear();
		graphScriptLines.clear();
		graphScriptVarName.clear();
		graphScriptVarCounter = 0;
		createdNodeIndex.clear();
		pendingEdits.clear();
		newNodeSettling.clear();
		// Re-baseline so the next change set is captured cleanly.
		lastSnapshot = recording ? takeSnapshot() : null;
		// Treat clear-while-recording as starting a fresh recording from the
		// current state - this keeps "playback restores original state"
		// meaningful (otherwise the recorded script would be replayed against
		// a stale baseline). When not recording we just drop the cached
		// state; the next start() will capture afresh.
		originalGraphState = recording ? captureGraphState() : null;
		fireScriptChanged();
		fireGraphScriptChanged();
	}

	public String getScript() {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < commands.size(); i++) {
			sb.append(commands.get(i));
			if (i < commands.size() - 1) {
				sb.append("\n");
			}
		}
		return sb.toString();
	}

	/**
	 * Replaces the recorded command list with the lines of {@code script}.
	 * Used by the recorder display so user edits made directly in the
	 * transcript are persisted back to the recorder (and therefore visible
	 * to playback / export). Any in-flight debounced edits are dropped:
	 * the user's hand-edited script is the new source of truth.
	 *
	 * <p>Notifies listeners via {@link #fireScriptChanged()} so other
	 * panels watching the recorder stay in sync.</p>
	 */
	public void setScript(String script) {
		commands.clear();
		pendingEdits.clear();
		// We can't safely keep the @N back-references from the previous
		// recording session against a hand-edited script - the user may
		// have inserted/removed create commands and shifted indices. The
		// editor writes scripts that already use absolute @N indices that
		// match the new layout, so dropping the cached map is correct.
		createdNodeIndex.clear();
		if (script != null && !script.isEmpty()) {
			for (String line : script.split("\n", -1)) {
				commands.add(line);
			}
		}
		fireScriptChanged();
	}

	public List<String> getCommands() {
		return new ArrayList<>(commands);
	}

	/**
	 * Returns the GraphScript form of the recording — the same actions
	 * recorded in {@link #getScript()} expressed as a sequence of
	 * {@link GraphScript} statements (e.g. {@code let n1 = create("Foo");
	 * connect(getid(n1, "a"), getid(n2, "b"));}). Updated alongside the
	 * MagicHand transcript while recording, and editable independently
	 * via {@link #setGraphScript(String)} after recording stops.
	 */
	public String getGraphScript() {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < graphScriptLines.size(); i++) {
			sb.append(graphScriptLines.get(i));
			if (i < graphScriptLines.size() - 1) {
				sb.append("\n");
			}
		}
		return sb.toString();
	}

	public List<String> getGraphScriptCommands() {
		return new ArrayList<>(graphScriptLines);
	}

	/**
	 * Replaces the recorded GraphScript transcript with the lines of
	 * {@code script}. Mirrors {@link #setScript(String)} but for the
	 * GraphScript view: hand-edited GraphScript becomes the new source
	 * of truth for that buffer, and any cached loom-id → variable-name
	 * mappings are dropped because the user may have renamed or removed
	 * the {@code let n... = create(...)} lines those mappings indexed.
	 *
	 * <p>The MagicHand buffer is not touched — both transcripts can
	 * diverge after manual editing.</p>
	 */
	public void setGraphScript(String script) {
		graphScriptLines.clear();
		graphScriptVarName.clear();
		graphScriptVarCounter = 0;
		if (script != null && !script.isEmpty()) {
			for (String line : script.split("\n", -1)) {
				graphScriptLines.add(line);
			}
		}
		fireGraphScriptChanged();
	}

	/**
	 * Polls the live graph and emits any newly-detected actions. Should be
	 * called from the main update loop.
	 */
	public void tick(float delta) {
		if (!recording || nodeGraph == null) {
			return;
		}
		pollTimer += delta;
		if (pollTimer < POLL_INTERVAL) {
			return;
		}
		pollTimer = 0;

		try {
			GraphSnapshot current = takeSnapshot();
			boolean changed = diff(lastSnapshot, current);
			lastSnapshot = current;
			// Emit any pending edits that have been stable long enough to
			// look like the user is done typing.
			if (flushExpiredPending()) {
				changed = true;
			}
			if (changed) {
				fireScriptChanged();
				fireGraphScriptChanged();
			}
		} catch (Throwable t) {
			// Defensive: never let recording crash the editor.
			t.printStackTrace();
		}
	}

	/**
	 * Plays back the current script using a freshly-created MagicHand on the
	 * active graph. Before executing the script the active graph is restored
	 * to the snapshot taken when recording started, so the script's node-id
	 * references resolve to the same nodes they did during recording.
	 */
	public void playback() {
		if (commands.isEmpty() || nodeGraph == null)
			return;
		final String script = getScript();
		final NeuGraph target = nodeGraph;
		final JSONObject baseline = originalGraphState;
		new Thread(() -> {
			// Restore the original graph state before replaying the script.
			// This must finish (and the editor's GUI nodes must be rebuilt
			// from the new graph) before MagicHand starts issuing commands,
			// so we sleep briefly to let NeuGraph.update() pick up the swap.
			if (baseline != null) {
				restoreGraphState(target, baseline);
				try {
					Thread.sleep(300);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
				}
			}
			MagicHand hand = new MagicHand(target, Neu.neu.getCamera());
			synchronized (Neu.neu.magicHands) {
				Neu.neu.magicHands.add(hand);
			}
			try {
				hand.executeScript(script, null);
			} finally {
				hand.destroy();
			}
		}, "MagicHandRecorder-Playback").start();
	}

	/**
	 * Plays back the current GraphScript transcript using a freshly-created
	 * MagicHand + GraphScript interpreter on the active graph. Like
	 * {@link #playback()}, the active graph is first restored to the snapshot
	 * taken when recording started (or when the baseline was last updated).
	 *
	 * <p>GraphScript is executed in "readOnly" graph mode during interpretation
	 * (see {@link GraphScript#run(String)}), but the underlying MagicHand
	 * commands it issues still mutate the graph.</p>
	 */
	public void playbackGraphScript() {
		System.out.println("playing graphscript");
		if (graphScriptLines.isEmpty() || nodeGraph == null) {
			return;
		}
		final String script = getGraphScript();
		final NeuGraph target = nodeGraph;
		final JSONObject baseline = originalGraphState;
		new Thread(() -> {
			if (baseline != null) {
				restoreGraphState(target, baseline);
				try {
					Thread.sleep(300);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
				}
			}
			MagicHand hand = new MagicHand(target, Neu.neu.getCamera());
			synchronized (Neu.neu.magicHands) {
				Neu.neu.magicHands.add(hand);
			}
			try {
				GraphScript gs = new GraphScript(hand);
				gs.run(script);
			} finally {
				hand.destroy();
			}
		}, "MagicHandRecorder-PlaybackGraphScript").start();
	}

	/**
	 * Returns the captured "before recording" graph state, or {@code null} if
	 * no recording has been started yet on the current graph. The returned
	 * object is the same JSON shape that {@code .neu} files use on disk.
	 */
	public JSONObject getOriginalGraphState() {
		return originalGraphState;
	}

	/**
	 * Restores the live editor graph to the current playback baseline — the
	 * same JSON snapshot taken when recording last started, after Clear while
	 * recording, after Import, or when following the graph during an active
	 * recording ({@link #setNodeGraph(NeuGraph)}). Does not modify the script.
	 * No-op if there is no baseline or no graph attached.
	 *
	 * <p>If recording is active, the poll baseline is refreshed so the
	 * restore itself is not interpreted as a burst of user edits.</p>
	 */
	public void restoreOriginalGraph() {
		if (nodeGraph == null || originalGraphState == null) {
			return;
		}
		flushAllPending();
		restoreGraphState(nodeGraph, originalGraphState);
		if (recording) {
			lastSnapshot = takeSnapshot();
		}
	}

	/**
	 * Builds the export payload for the current recording: an object pairing
	 * the original graph state with the recorded MagicHand script. Falls back
	 * to the current live graph state if nothing has been recorded yet, so
	 * the export always contains a usable starting point.
	 *
	 * <pre>
	 * {
	 *   "originalGraph": { ...same JSON shape as a saved .neu file... },
	 *   "magicHandCode": "create ...\nset ...",
	 *   "triggerQuery": "natural-language prompt that should elicit this script",
	 *   "thinking":     "step-by-step reasoning an LLM should follow to edit the graph",
	 *   "modules":      [ { "path", "inputs", "outputs" }, ... ]
	 *                   (from {@code createmodule} lines + graph origins, each
	 *                    resolved via a headless {@link ModuleNode} clone)
	 * }
	 * </pre>
	 *
	 * @param triggerQuery user-facing prompt or query intended to trigger this
	 *                     recording (for LLM training metadata); may be empty
	 * @param thinking     reasoning trace describing the thought process an LLM
	 *                     should take when editing graphs to produce this script
	 *                     (LLM training metadata); may be empty
	 */
	public JSONObject exportRecording(String triggerQuery, String thinking) {
		// Make sure any in-flight typing makes it into the script before we
		// snapshot it for export.
		flushAllPending();
		JSONObject out = new JSONObject();
		JSONObject original = originalGraphState != null ? originalGraphState : captureGraphState();
		out.put("originalGraph", original != null ? original : new JSONObject());
		out.put("magicHandCode", getScript());
		out.put("graphscript", getGraphScript());
		out.put("triggerQuery", triggerQuery != null ? triggerQuery : "");
		out.put("thinking", thinking != null ? thinking : "");
		out.put("modules", buildModulesExportList(getScript(), original));
		return out;
	}

	/**
	 * Loads a previously-exported recording (see {@link #exportRecording(String, String)}).
	 * Stops any active recording, replaces the current graph and script with
	 * the imported {@code originalGraph} / {@code magicHandCode}, and stores
	 * the imported graph as the playback baseline so pressing Play replays
	 * the script against the same starting state it was recorded from.
	 *
	 * <p>
	 * Tolerant of partial payloads: missing {@code originalGraph} leaves the
	 * current graph alone, missing {@code magicHandCode} loads an empty
	 * script. Optional {@code triggerQuery} and {@code thinking} fields from
	 * export are ignored when restoring the editor; they are preserved in the
	 * JSON file for tooling. The optional {@code modules} summary from export
	 * is likewise ignored by the importer.
	 * </p>
	 */
	public void importRecording(JSONObject payload) {
		if (payload == null) {
			return;
		}
		// Drop any in-progress recording state before loading external data
		// so we don't merge a half-finished session with the imported one.
		if (recording) {
			stop();
		}
		commands.clear();
		graphScriptLines.clear();
		graphScriptVarName.clear();
		graphScriptVarCounter = 0;
		createdNodeIndex.clear();
		pendingEdits.clear();
		newNodeSettling.clear();
		lastSnapshot = null;

		String script = payload.optString("magicHandCode", "");
		if (script != null && !script.isEmpty()) {
			for (String line : script.split("\n", -1)) {
				commands.add(line);
			}
		}
		String gsScript = payload.optString("graphscript", "");
		if (gsScript != null && !gsScript.isEmpty()) {
			for (String line : gsScript.split("\n", -1)) {
				graphScriptLines.add(line);
			}
		}

		JSONObject originalGraph = null;
		try {
			if (payload.has("originalGraph") && !payload.isNull("originalGraph")) {
				Object og = payload.get("originalGraph");
				if (og instanceof JSONObject && ((JSONObject) og).has("nodes")) {
					originalGraph = (JSONObject) og;
				}
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		originalGraphState = originalGraph;

		// Apply the imported original graph to the live editor so the user
		// sees the starting state immediately and so a subsequent Play runs
		// against the same baseline the script was recorded against.
		if (originalGraph != null && nodeGraph != null) {
			restoreGraphState(nodeGraph, originalGraph);
		}

		fireScriptChanged();
		fireGraphScriptChanged();
	}

	/**
	 * Collects module metadata by resolving paths from {@code createmodule}
	 * lines in the script and from {@code origin} on {@link ModuleNode}s in the
	 * snapshot graph (including nested {@code graph} JSON). For each path,
	 * loads the {@code .neu} file, instantiates a headless {@link ModuleNode}
	 * (host {@link Graph} with {@code canCreateUI == false}), and reads
	 * terminals from the live {@link ModuleNode#inputNodes} / {@link ModuleNode#outputNodes}.
	 * Nested module files referenced from instantiated subgraphs are queued the same way.
	 *
	 * <p>
	 * Public so graphs can reuse the same logic (e.g.
	 * {@code MagicHandModulesMetadataNode}) as {@link #exportRecording(String, String)}.
	 * </p>
	 */
	public static JSONArray buildModulesExportList(String magicHandCode, JSONObject graphState) {
		JSONArray modules = new JSONArray();
		ArrayDeque<String> queue = new ArrayDeque<>();
		LinkedHashSet<String> seenPortable = new LinkedHashSet<>();
		for (String raw : extractCreateModulePathsFromScript(magicHandCode)) {
			tryEnqueueModulePath(raw, queue, seenPortable);
		}
		for (String raw : collectModuleOriginsFromGraph(graphState)) {
			tryEnqueueModulePath(raw, queue, seenPortable);
		}
		while (!queue.isEmpty()) {
			String pathSpec = queue.removeFirst();
			File file = resolveModuleFile(pathSpec);
			if ((file == null || !file.isFile()) && pathSpec != null) {
				File direct = new File(pathSpec);
				if (direct.isFile()) {
					file = direct;
				}
			}
			JSONObject entry = new JSONObject();
			String pathOut = "";
			if (file != null && file.isFile()) {
				pathOut = portableModulePath(file.getAbsolutePath());
			} else {
				pathOut = portableModulePath(pathSpec != null ? pathSpec : "");
			}
			entry.put("path", pathOut);
			JSONArray inputs = new JSONArray();
			JSONArray outputs = new JSONArray();
			if (file != null && file.isFile()) {
				ModuleNode mod = null;
				try {
					mod = instantiateHeadlessModuleNode(file);
					inputs = terminalsFromModuleNode(mod, true);
					outputs = terminalsFromModuleNode(mod, false);
					enqueueNestedModuleOrigins(mod, queue, seenPortable);
				} catch (Throwable t) {
					t.printStackTrace();
				} finally {
					if (mod != null) {
						try {
							mod.destroy();
						} catch (Throwable ignore) {
						}
					}
				}
			}
			entry.put("inputs", inputs);
			entry.put("outputs", outputs);
			modules.put(entry);
		}
		return modules;
	}

	private static List<String> extractCreateModulePathsFromScript(String script) {
		List<String> paths = new ArrayList<>();
		if (script == null || script.isEmpty()) {
			return paths;
		}
		for (String line : script.split("\n", -1)) {
			String trimmed = line.trim();
			if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) {
				continue;
			}
			String[] parts = parseMagicHandCommandLine(trimmed);
			if (parts.length < 2 || !"createmodule".equalsIgnoreCase(parts[0])) {
				continue;
			}
			paths.add(MagicHand.removeQuotes(parts[1]));
		}
		return paths;
	}

	/** Same tokenization rules as {@link MagicHand}'s command parser. */
	private static String[] parseMagicHandCommandLine(String command) {
		List<String> parts = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		boolean inQuotes = false;
		char quoteChar = 0;
		boolean justClosedQuotedToken = false;

		for (int i = 0; i < command.length(); i++) {
			char c = command.charAt(i);

			if (!inQuotes) {
				if (c == '"' || c == '\'') {
					inQuotes = true;
					quoteChar = c;
				} else if (Character.isWhitespace(c)) {
					if (current.length() > 0 || justClosedQuotedToken) {
						parts.add(current.toString());
						current.setLength(0);
						justClosedQuotedToken = false;
					}
				} else {
					current.append(c);
				}
			} else {
				if (c == quoteChar) {
					inQuotes = false;
					quoteChar = 0;
					justClosedQuotedToken = true;
				} else {
					current.append(c);
				}
			}
		}

		if (current.length() > 0 || justClosedQuotedToken) {
			parts.add(current.toString());
		}
		return parts.toArray(new String[0]);
	}

	private static void tryEnqueueModulePath(String rawPath, ArrayDeque<String> queue,
			LinkedHashSet<String> seenPortable) {
		if (rawPath == null) {
			return;
		}
		String trimmed = rawPath.trim();
		if (trimmed.isEmpty()) {
			return;
		}
		File f = resolveModuleFile(trimmed);
		String canonical = f != null ? portableModulePath(f.getAbsolutePath()) : trimmed.replace('\\', '/');
		if (seenPortable.add(canonical)) {
			queue.addLast(f != null ? f.getAbsolutePath() : trimmed);
		}
	}

	private static List<String> collectModuleOriginsFromGraph(JSONObject graphState) {
		List<String> out = new ArrayList<>();
		if (graphState == null) {
			return out;
		}
		collectModuleOriginsRecursive(graphState, out);
		return out;
	}

	private static void collectModuleOriginsRecursive(JSONObject graphState, List<String> out) {
		JSONArray nodes = graphState.optJSONArray("nodes");
		if (nodes == null) {
			return;
		}
		for (int i = 0; i < nodes.length(); i++) {
			JSONObject node = nodes.optJSONObject(i);
			if (node == null || !ModuleNode.class.getName().equals(node.optString("class"))) {
				continue;
			}
			JSONObject props = node.optJSONObject("properties");
			if (props == null) {
				continue;
			}
			try {
				if (props.has("origin") && !props.isNull("origin")) {
					out.add(props.getString("origin"));
				}
			} catch (Exception ignore) {
			}
			String graphStr = props.optString("graph", "");
			if (!graphStr.isEmpty()) {
				try {
					collectModuleOriginsRecursive(new JSONObject(graphStr), out);
				} catch (Exception ignore) {
				}
			}
		}
	}

	private static ModuleNode instantiateHeadlessModuleNode(File file) throws Exception {
		String text = FileLoader.loadExternalFile(file.getAbsolutePath());
		if (text == null || text.isEmpty()) {
			throw new IllegalStateException("empty module file: " + file.getAbsolutePath());
		}
		JSONObject obj = new JSONObject(text);
		Graph host = new Graph();
		host.canCreateUI = false;
		ModuleNode mod = new ModuleNode(host, obj, text);
		mod.properties.put("origin", file.getAbsolutePath());
		if (mod.getModuleGraph() != null) {
			mod.getModuleGraph().canCreateUI = false;
		}
		return mod;
	}

	private static JSONArray terminalsFromModuleNode(ModuleNode mod, boolean inputs) {
		JSONArray arr = new JSONArray();
		if (mod == null) {
			return arr;
		}
		if (inputs) {
			for (ModuleInputNode in : mod.inputNodes) {
				if (in == null) {
					continue;
				}
				JSONObject t = new JSONObject();
				t.put("name", in.label != null ? in.label : "");
				t.put("type", NeuNode.classToString(in.type));
				arr.put(t);
			}
		} else {
			for (ModuleOutputNode out : mod.outputNodes) {
				if (out == null) {
					continue;
				}
				JSONObject t = new JSONObject();
				t.put("name", out.label != null ? out.label : "");
				t.put("type", NeuNode.classToString(out.type));
				arr.put(t);
			}
		}
		return arr;
	}

	private static void enqueueNestedModuleOrigins(ModuleNode mod, ArrayDeque<String> queue,
			LinkedHashSet<String> seenPortable) {
		if (mod == null || mod.getModuleGraph() == null) {
			return;
		}
		for (com.loom.graph.Node n : new ArrayList<>(mod.getModuleGraph().getNodeList())) {
			if (!(n instanceof ModuleNode)) {
				continue;
			}
			ModuleNode child = (ModuleNode) n;
			String origin = "";
			try {
				if (child.properties != null && child.properties.has("origin")
						&& !child.properties.isNull("origin")) {
					origin = child.properties.getString("origin");
				}
			} catch (Exception ignore) {
			}
			if (!origin.isEmpty()) {
				tryEnqueueModulePath(origin, queue, seenPortable);
			}
		}
	}

	/**
	 * Same rules as {@link MagicHand#handleCreateModule}: working directory,
	 * optional {@code .neu}, then {@code projects/}.
	 */
	private static File resolveModuleFile(String rawPath) {
		if (rawPath == null || rawPath.isEmpty()) {
			return null;
		}
		File projects = NeuFiles.projects();
		String[] candidates = new String[] {
				rawPath,
				rawPath.toLowerCase().endsWith(".neu") ? null : rawPath + ".neu"
		};
		for (String candidate : candidates) {
			if (candidate == null) {
				continue;
			}
			File direct = new File(candidate);
			if (direct.exists() && direct.isFile()) {
				return direct;
			}
			if (!direct.isAbsolute()) {
				File scoped = new File(projects, candidate);
				if (scoped.exists() && scoped.isFile()) {
					return scoped;
				}
			}
		}
		return null;
	}

	private JSONObject captureGraphState() {
		if (nodeGraph == null || nodeGraph.graph == null) {
			return null;
		}
		try {
			// Push any user-edited "quick" input values into the loom node
			// properties before serialising, mirroring saveFile() so the
			// exported / restored graph carries those values.
			nodeGraph.setNodeQuickInputs();
			return new JSONObject(nodeGraph.graph.toJSON().toString());
		} catch (Exception e) {
			e.printStackTrace();
			return null;
		}
	}

	private static void restoreGraphState(NeuGraph target, JSONObject state) {
		if (target == null || state == null) {
			return;
		}
		try {
			Graph existing = target.graph;
			if (existing != null) {
				// Mirror NeuGraph.refresh(): stop any currently-running
				// execution so we don't tear the graph out from under it.
				try {
					existing.stop();
				} catch (Exception ignore) {
				}
				long startTime = System.currentTimeMillis();
				while (existing.active && System.currentTimeMillis() - startTime < 250) {
					try {
						Thread.sleep(10);
					} catch (InterruptedException ie) {
						Thread.currentThread().interrupt();
						break;
					}
				}
				try {
					existing.reset();
				} catch (Exception ignore) {
				}
			}
			// Swap the graph reference; NeuGraph.update() detects the change
			// next frame and rebuilds the GUI nodes from the new graph.
			target.graph = Graph.fromJSON(new JSONObject(state.toString()));
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	// --- snapshotting -------------------------------------------------------

	private GraphSnapshot takeSnapshot() {
		GraphSnapshot snap = new GraphSnapshot();
		if (nodeGraph == null) {
			return snap;
		}
		List<Node> nodes;
		try {
			nodes = new ArrayList<>(nodeGraph.nodes);
		} catch (Exception e) {
			return snap;
		}
		for (Node guiNode : nodes) {
			if (!(guiNode instanceof NeuNode)) {
				continue;
			}
			NeuNode neu = (NeuNode) guiNode;
			com.loom.graph.Node loom = neu.getNode();
			if (loom == null) {
				continue;
			}
			NodeSnapshot ns = new NodeSnapshot();
			ns.loomId = loom.getID();
			ns.className = loom.getClass().getName();

			// Module Input / Output nodes carry user-editable type + label
			// that aren't terminal values - capture them explicitly so we can
			// emit createinput/createoutput and setmoduletype/setmodulelabel
			// commands instead of the generic create.
			if (loom instanceof ModuleInputNode) {
				ModuleInputNode mi = (ModuleInputNode) loom;
				ns.isModuleNode = true;
				ns.moduleKind = ModuleKind.INPUT;
				ns.moduleType = mi.type;
				ns.moduleLabel = mi.label == null ? "" : mi.label;
			} else if (loom instanceof ModuleOutputNode) {
				ModuleOutputNode mo = (ModuleOutputNode) loom;
				ns.isModuleNode = true;
				ns.moduleKind = ModuleKind.OUTPUT;
				ns.moduleType = mo.type;
				ns.moduleLabel = mo.label == null ? "" : mo.label;
			} else if (loom instanceof ModuleNode) {
				// Imported .neu sub-graph. The originating file path lives on
				// the node properties (see Neu#importModule); we use it to
				// emit a `createmodule "<path>"` command at diff time.
				ns.isImportedModule = true;
				try {
					if (loom.properties != null && loom.properties.has("origin")) {
						ns.moduleOrigin = loom.properties.getString("origin");
					}
				} catch (Exception ignore) {
				}
			}

			for (Attribute attr : new ArrayList<>(loom.getAttributes())) {
				if (attr == null || attr.label == null) {
					continue;
				}
				if (attr.isInput()) {
					Attribute connected = null;
					try {
						connected = attr.getConnected();
					} catch (Exception ignore) {
					}
					if (connected != null && connected.parent != null) {
						ns.connections.put(attr.label,
								new ConnectionRef(connected.parent.getID(), connected.label));
					}
					// Pull the user-entered "quick" value from the loom node
					// properties (kept in sync by NeuNode#setInputs).
					String key = "quick_" + attr.label;
					Object val = null;
					try {
						if (loom.properties != null && loom.properties.has(key)) {
							val = loom.properties.get(key);
						}
					} catch (Exception ignore) {
					}
					ns.inputValues.put(attr.label, val);

					// Capture the editable Select-style option list. For
					// ModuleInputNode of type Select this is the user-typed
					// dropdown contents; NeuNode#addSelectInput keeps it in
					// sync with the OmniDisplay.
					if (attr.options != null) {
						ns.inputOptions.put(attr.label, attr.options);
					}
				}
			}
			snap.nodes.put(ns.loomId, ns);
		}
		return snap;
	}

	// --- diffing ------------------------------------------------------------

	private boolean diff(GraphSnapshot prev, GraphSnapshot curr) {
		if (prev == null || curr == null) {
			return false;
		}
		boolean any = false;

		// 1. Newly created nodes
		for (Map.Entry<Integer, NodeSnapshot> e : curr.nodes.entrySet()) {
			if (!prev.nodes.containsKey(e.getKey())) {
				NodeSnapshot ns = e.getValue();
				int idx;
				String gsVar = makeGsVar(e.getKey());
				if (ns.isModuleNode) {
					// Use createinput/createoutput which take the type up front,
					// matching MagicHand's existing module-aware constructors.
					String typeStr = friendlyType(ns.moduleType);
					String label = ns.moduleLabel == null ? "" : ns.moduleLabel;
					String cmd = (ns.moduleKind == ModuleKind.INPUT ? "createinput " : "createoutput ")
							+ "\"" + escape(typeStr) + "\" \"" + escape(label) + "\"";
					idx = addCmd(cmd);
					String gsFn = ns.moduleKind == ModuleKind.INPUT ? "createInput" : "createOutput";
					addGsLine("let " + gsVar + " = " + gsFn + "(\"" + escape(typeStr) + "\", \""
							+ escape(label) + "\");");
				} else if (ns.isImportedModule && ns.moduleOrigin != null && !ns.moduleOrigin.isEmpty()) {
					// Re-import the .neu file so playback recreates the same
					// sub-graph with all its inputs/outputs intact, rather
					// than spawning an empty ModuleNode. Normalise the origin
					// to a `projects/`-relative path when possible so the
					// recording stays portable across machines.
					String pathArg = portableModulePath(ns.moduleOrigin);
					idx = addCmd("createmodule \"" + escape(pathArg) + "\"");
					addGsLine("let " + gsVar + " = createModule(\"" + escape(pathArg) + "\");");
				} else {
					String cls = simpleClassName(ns.className);
					idx = addCmd("create " + cls);
					addGsLine("let " + gsVar + " = create(\"" + escape(cls) + "\");");
				}
				createdNodeIndex.put(e.getKey(), idx);
				// Suppress value/options/module-type diffs for the next
				// couple of poll cycles so the GUI's default-input population
				// (e.g. 0.0 for fresh numeric inputs on AdditionNode) doesn't
				// get mistaken for user edits.
				newNodeSettling.put(e.getKey(), NEW_NODE_SETTLE_POLLS);
				any = true;
			}
		}

		// 2. Deleted nodes
		for (Map.Entry<Integer, NodeSnapshot> e : prev.nodes.entrySet()) {
			if (!curr.nodes.containsKey(e.getKey())) {
				// Drop any pending edits on this node - the node is gone, so
				// emitting them would fail at playback (and would clutter the
				// script).
				dropPendingForNode(e.getKey());
				addCmd("select node byid " + nodeRef(e.getKey()));
				addCmd("delete selected");
				addGsLine("select(\"node\", \"byid\", " + gsRef(e.getKey()) + ");");
				addGsLine("del();");
				createdNodeIndex.remove(e.getKey());
				graphScriptVarName.remove(e.getKey());
				newNodeSettling.remove(e.getKey());
				any = true;
			}
		}

		// 3. Surviving nodes: module type/label, connections + values
		for (Map.Entry<Integer, NodeSnapshot> e : curr.nodes.entrySet()) {
			Integer loomId = e.getKey();
			NodeSnapshot now = e.getValue();
			NodeSnapshot before = prev.nodes.get(loomId);
			if (before == null) {
				before = new NodeSnapshot();
			}

			// Freshly-created nodes have a few-poll grace period during which
			// we ignore value / options / module-type / module-label diffs
			// while the GUI populates type-specific defaults. Connections
			// are still tracked so an immediate drag-connect after creation
			// is captured.
			boolean settling = newNodeSettling.containsKey(loomId);

			// Module Input / Output node specific edits. Both label and
			// type are user-editable through inputs that fire change
			// events on every keystroke / dropdown selection, so they're
			// debounced through the same pending mechanism as values to
			// keep the playback script tidy and to avoid hammering the
			// expensive refresh() that setmoduletype/setmodulelabel
			// trigger.
			if (!settling && now.isModuleNode && before.isModuleNode) {
				if (!classesEqual(before.moduleType, now.moduleType)) {
					stagePendingEdit(loomId, "__module__", EditKind.MODULE_TYPE,
							friendlyType(now.moduleType));
				}
				String oldLabel = before.moduleLabel == null ? "" : before.moduleLabel;
				String newLabel = now.moduleLabel == null ? "" : now.moduleLabel;
				if (!oldLabel.equals(newLabel)) {
					stagePendingEdit(loomId, "__module__", EditKind.MODULE_LABEL, newLabel);
				}
			}

			// Connection changes (input-side perspective)
			for (Map.Entry<String, ConnectionRef> conn : now.connections.entrySet()) {
				String label = conn.getKey();
				ConnectionRef cur = conn.getValue();
				ConnectionRef old = before.connections.get(label);
				if (!Objects.equals(old, cur)) {
					if (old != null) {
						emitDisconnect(loomId, label);
					}
					emitConnect(loomId, label, cur);
					any = true;
				}
			}
			// Removed connections
			for (Map.Entry<String, ConnectionRef> conn : before.connections.entrySet()) {
				String label = conn.getKey();
				if (!now.connections.containsKey(label)) {
					emitDisconnect(loomId, label);
					any = true;
				}
			}

			if (!settling) {
				// Value changes (only when no incoming connection - otherwise
				// the value is derived from the wire and shouldn't be set
				// manually). We debounce these because the editor fires a
				// change for every keystroke; the actual command is emitted
				// once the value has held still long enough (see
				// flushExpiredPending).
				for (Map.Entry<String, Object> v : now.inputValues.entrySet()) {
					String label = v.getKey();
					Object cur = v.getValue();
					Object old = before.inputValues.get(label);
					boolean connected = now.connections.containsKey(label);
					if (!connected && !valuesEqual(cur, old)) {
						stagePendingEdit(loomId, label, EditKind.VALUE, cur);
					}
				}

				// Options changes for Select-style attributes. Same
				// debouncing applies - the user is typically typing a
				// multi-line option list and we don't want one command per
				// character.
				for (Map.Entry<String, String> v : now.inputOptions.entrySet()) {
					String label = v.getKey();
					String cur = v.getValue();
					String old = before.inputOptions.get(label);
					if (!stringsEqual(cur, old)) {
						stagePendingEdit(loomId, label, EditKind.OPTIONS, cur);
					}
				}
			} else {
				// Tick down the settle counter so this node gets normal
				// diffing once the GUI defaults have stabilised.
				int n = newNodeSettling.get(loomId) - 1;
				if (n <= 0) {
					newNodeSettling.remove(loomId);
				} else {
					newNodeSettling.put(loomId, n);
				}
			}
		}

		return any;
	}

	private void emitConnect(int inputLoomId, String inputLabel, ConnectionRef out) {
		// If there's a debounced edit pending against the input we're about
		// to overwrite with a wire, flush it first so its `set` is recorded
		// before the connect (and thereby preserved in script order).
		flushPending(inputLoomId, inputLabel);
		int g1 = addCmd("getid " + nodeRef(out.nodeId) + " \"" + escape(out.label) + "\"");
		int g2 = addCmd("getid " + nodeRef(inputLoomId) + " \"" + escape(inputLabel) + "\"");
		addCmd("connect @" + g1 + " @" + g2);
		addGsLine("connect(getid(" + gsRef(out.nodeId) + ", \"" + escape(out.label) + "\"), getid("
				+ gsRef(inputLoomId) + ", \"" + escape(inputLabel) + "\"));");
	}

	private void emitDisconnect(int inputLoomId, String inputLabel) {
		int g = addCmd("getid " + nodeRef(inputLoomId) + " \"" + escape(inputLabel) + "\"");
		addCmd("disconnect @" + g);
		addGsLine("disconnect(getid(" + gsRef(inputLoomId) + ", \"" + escape(inputLabel) + "\"));");
	}

	private void emitSet(int loomId, String label, Object value) {
		int g = addCmd("getid " + nodeRef(loomId) + " \"" + escape(label) + "\"");
		addCmd("goto @" + g);
		String v = value == null ? "" : value.toString();
		addCmd("set \"" + escape(v) + "\"");
		addGsLine("set(getid(" + gsRef(loomId) + ", \"" + escape(label) + "\"), \"" + escape(v) + "\");");
	}

	private void emitSetOptions(int loomId, String label, String optionsValue) {
		int g = addCmd("getid " + nodeRef(loomId) + " \"" + escape(label) + "\"");
		String opts = optionsValue == null ? "" : optionsValue;
		addCmd("setoptions @" + g + " \"" + escape(opts) + "\"");
		addGsLine("setOptions(getid(" + gsRef(loomId) + ", \"" + escape(label) + "\"), \""
				+ escape(opts) + "\");");
	}

	// --- pending edit batching ---------------------------------------------

	private static String pendingKey(int loomId, String label, EditKind kind) {
		return loomId + "\u0000" + (label == null ? "" : label) + "\u0000" + kind.name();
	}

	private void stagePendingEdit(int loomId, String label, EditKind kind, Object value) {
		String key = pendingKey(loomId, label, kind);
		PendingEdit edit = pendingEdits.get(key);
		if (edit == null) {
			edit = new PendingEdit(loomId, label, kind);
			pendingEdits.put(key, edit);
		}
		edit.value = value;
		edit.lastChangedMs = System.currentTimeMillis();
	}

	private boolean flushExpiredPending() {
		if (pendingEdits.isEmpty())
			return false;
		long now = System.currentTimeMillis();
		boolean any = false;
		java.util.Iterator<Map.Entry<String, PendingEdit>> it = pendingEdits.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<String, PendingEdit> e = it.next();
			PendingEdit pe = e.getValue();
			if (now - pe.lastChangedMs >= FLUSH_DELAY_MS) {
				emitPending(pe);
				it.remove();
				any = true;
			}
		}
		return any;
	}

	private void flushAllPending() {
		if (pendingEdits.isEmpty())
			return;
		for (PendingEdit pe : pendingEdits.values()) {
			emitPending(pe);
		}
		pendingEdits.clear();
		fireScriptChanged();
		fireGraphScriptChanged();
	}

	/**
	 * Flush only the pending edit (if any) for a single attribute. Used
	 * before emitting another command that depends on that value being
	 * already settled (e.g. connecting an input that the user just typed
	 * a value into).
	 */
	private void flushPending(int loomId, String label) {
		if (pendingEdits.isEmpty())
			return;
		boolean changed = false;
		for (EditKind k : EditKind.values()) {
			String key = pendingKey(loomId, label, k);
			PendingEdit pe = pendingEdits.remove(key);
			if (pe != null) {
				emitPending(pe);
				changed = true;
			}
		}
		if (changed) {
			fireScriptChanged();
			fireGraphScriptChanged();
		}
	}

	private void emitPending(PendingEdit pe) {
		switch (pe.kind) {
		case VALUE:
			Object v = pe.value;
			if (v == null || v.toString().isEmpty()) {
				return; // never emit a noop set "" for a freshly-cleared field
			}
			emitSet(pe.loomId, pe.label, v);
			break;
		case OPTIONS:
			String opts = pe.value == null ? "" : pe.value.toString();
			emitSetOptions(pe.loomId, pe.label, opts);
			break;
		case MODULE_LABEL:
			String newLabel = pe.value == null ? "" : pe.value.toString();
			addCmd("setmodulelabel " + nodeRef(pe.loomId) + " \"" + escape(newLabel) + "\"");
			addGsLine("setModuleLabel(" + gsRef(pe.loomId) + ", \"" + escape(newLabel) + "\");");
			break;
		case MODULE_TYPE:
			String typeStr = pe.value == null ? "Any" : pe.value.toString();
			addCmd("setmoduletype " + nodeRef(pe.loomId) + " \"" + escape(typeStr) + "\"");
			addGsLine("setModuleType(" + gsRef(pe.loomId) + ", \"" + escape(typeStr) + "\");");
			break;
		}
	}

	private void dropPendingForNode(int loomId) {
		if (pendingEdits.isEmpty())
			return;
		java.util.Iterator<Map.Entry<String, PendingEdit>> it = pendingEdits.entrySet().iterator();
		while (it.hasNext()) {
			if (it.next().getValue().loomId == loomId) {
				it.remove();
			}
		}
	}

	// --- helpers ------------------------------------------------------------

	private String nodeRef(int loomId) {
		Integer idx = createdNodeIndex.get(loomId);
		if (idx != null) {
			return "@" + idx;
		}
		return String.valueOf(loomId);
	}

	/**
	 * GraphScript counterpart of {@link #nodeRef(int)}: the variable name
	 * assigned to the node when it was created within this recording, or
	 * the raw loom id (which {@link GraphScript}'s {@code idOf} accepts as
	 * a numeric reference) for nodes that pre-existed the recording.
	 */
	private String gsRef(int loomId) {
		String v = graphScriptVarName.get(loomId);
		return v != null ? v : String.valueOf(loomId);
	}

	private String makeGsVar(int loomId) {
		String name = "n" + (++graphScriptVarCounter);
		graphScriptVarName.put(loomId, name);
		return name;
	}

	private int addCmd(String cmd) {
		commands.add(cmd);
		return commands.size() - 1;
	}

	private void addGsLine(String line) {
		graphScriptLines.add(line);
	}

	private static String simpleClassName(String fqcn) {
		if (fqcn == null)
			return "";
		int dot = fqcn.lastIndexOf('.');
		return dot >= 0 ? fqcn.substring(dot + 1) : fqcn;
	}

	/**
	 * If {@code origin} points inside the local {@code projects/} folder,
	 * return a forward-slash, projects-relative path so the recording stays
	 * portable across machines. Otherwise return the original absolute path.
	 * MagicHand's createmodule command resolves both forms.
	 */
	private static String portableModulePath(String origin) {
		if (origin == null || origin.isEmpty()) {
			return origin;
		}
		try {
			java.nio.file.Path projects = NeuFiles.projects().toPath()
					.toAbsolutePath().normalize();
			java.nio.file.Path originPath = new java.io.File(origin).toPath()
					.toAbsolutePath().normalize();
			if (originPath.startsWith(projects)) {
				return projects.relativize(originPath).toString().replace('\\', '/');
			}
		} catch (Exception ignore) {
		}
		return origin;
	}

	private static String friendlyType(Class<?> type) {
		if (type == null) {
			return "Any";
		}
		try {
			return NeuNode.classToString(type);
		} catch (Throwable t) {
			return "Any";
		}
	}

	private static boolean classesEqual(Class<?> a, Class<?> b) {
		if (a == null && b == null)
			return true;
		if (a == null || b == null)
			return false;
		return a.equals(b);
	}

	private static String escape(String s) {
		if (s == null)
			return "";
		return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t");
	}

	private static boolean valuesEqual(Object a, Object b) {
		if (a == null && b == null)
			return true;
		if (a == null || b == null) {
			return (a == null && (b == null || b.toString().isEmpty()))
					|| (b == null && (a == null || a.toString().isEmpty()));
		}
		return a.toString().equals(b.toString());
	}

	private static boolean stringsEqual(String a, String b) {
		String la = a == null ? "" : a;
		String lb = b == null ? "" : b;
		return la.equals(lb);
	}

	private void fireScriptChanged() {
		String script = getScript();
		for (RecordListener l : listeners) {
			try {
				l.onScriptChanged(script);
			} catch (Exception ignore) {
			}
		}
	}

	private void fireGraphScriptChanged() {
		String script = getGraphScript();
		for (RecordListener l : listeners) {
			try {
				l.onGraphScriptChanged(script);
			} catch (Exception ignore) {
			}
		}
	}

	private void fireRecordingStateChanged() {
		for (RecordListener l : listeners) {
			try {
				l.onRecordingStateChanged(recording);
			} catch (Exception ignore) {
			}
		}
	}

	// --- snapshot containers ------------------------------------------------

	private static class GraphSnapshot {
		final Map<Integer, NodeSnapshot> nodes = new LinkedHashMap<>();
	}

	private enum ModuleKind {
		INPUT, OUTPUT
	}

	private enum EditKind {
		VALUE, OPTIONS, MODULE_LABEL, MODULE_TYPE
	}

	private static class PendingEdit {
		final int loomId;
		final String label;
		final EditKind kind;
		Object value;
		long lastChangedMs;

		PendingEdit(int loomId, String label, EditKind kind) {
			this.loomId = loomId;
			this.label = label;
			this.kind = kind;
		}
	}

	private static class NodeSnapshot {
		int loomId;
		String className = "";
		final Map<String, ConnectionRef> connections = new LinkedHashMap<>();
		final Map<String, Object> inputValues = new LinkedHashMap<>();
		final Map<String, String> inputOptions = new LinkedHashMap<>();

		// Populated for ModuleInputNode / ModuleOutputNode instances so the
		// recorder can emit type-aware createinput/createoutput commands and
		// detect later type/label edits.
		boolean isModuleNode;
		ModuleKind moduleKind;
		Class<?> moduleType;
		String moduleLabel;

		// Populated for ModuleNode (imported .neu sub-graph) instances so the
		// recorder can emit a createmodule "<path>" command rather than a bare
		// `create ModuleNode` (which would produce an empty module on
		// playback).
		boolean isImportedModule;
		String moduleOrigin;
	}

	private static class ConnectionRef {
		final int nodeId;
		final String label;

		ConnectionRef(int nodeId, String label) {
			this.nodeId = nodeId;
			this.label = label == null ? "" : label;
		}

		@Override
		public boolean equals(Object o) {
			if (this == o)
				return true;
			if (!(o instanceof ConnectionRef))
				return false;
			ConnectionRef r = (ConnectionRef) o;
			return nodeId == r.nodeId && label.equals(r.label);
		}

		@Override
		public int hashCode() {
			return Objects.hash(nodeId, label);
		}
	}
}
