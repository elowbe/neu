package com.neoloom.main;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;

/**
 * Undo and redo as a log of per-node deltas.
 *
 * <p>Edits reach a graph from many places (cards, MagicHand, MCP tools, agents),
 * so instead of every one describing its own inverse, a checkpoint compares the
 * graph with the {@link #baseline}, the revision of each node at the previous
 * checkpoint. Only nodes whose fingerprint moved are serialized and logged, and
 * undoing a step restores just those nodes in place. Everything else keeps its
 * card, its selection and its last run's results.</p>
 *
 * <p>Deltas hold before and after revisions rather than relative patches, so a
 * step still applies when an unrecorded edit has since changed the same node.</p>
 */
final class GraphHistory {
	private static final int MAX_ENTRIES = 100;
	private static final long MAX_RETAINED_BYTES = 64L * 1024L * 1024L;
	/** Quick values, position and title are the only properties a live node can take without being rebuilt. */
	private static final Set<String> PATCHABLE_PROPERTIES = Set.of("x", "y", "title");

	private final NeuGraph editor;
	private final Stack undoSteps = new Stack();
	private final Stack redoSteps = new Stack();
	/** Revision of every node at the last checkpoint, in graph order. Null until the first one. */
	private Map<Integer, NodeRevision> baseline;
	private BuildProfile baselineProfile;
	/** A new edit was announced after an undo; the redo steps die if it changes anything. */
	private boolean branching;

	GraphHistory(NeuGraph editor) {
		this.editor = editor;
	}

	void checkpoint(boolean clearRedo) {
		if (baseline == null) {
			rebase();
			return;
		}
		branching |= clearRedo;
		Delta changes = takeChanges();
		if (changes != null) {
			undoSteps.push(changes);
		}
	}

	void clearRedo() {
		redoSteps.clear();
	}

	void undo() {
		if (baseline == null) {
			return;
		}
		Delta step = takeChanges();
		branching = false;
		if (step == null) {
			step = undoSteps.pop();
		}
		if (step != null) {
			apply(step, false);
			redoSteps.push(step);
		}
	}

	void redo() {
		if (baseline == null || redoSteps.isEmpty()) {
			return;
		}
		Delta pending = takeChanges();
		branching = false;
		Delta step = redoSteps.pop();
		if (pending != null) {
			undoSteps.push(pending);
		}
		if (step != null) {
			apply(step, true);
			undoSteps.push(step);
		}
	}

	long retainedBytes() {
		return undoSteps.bytes + redoSteps.bytes;
	}

	/** Takes everything changed since the last checkpoint, dropping redo steps it has invalidated. */
	private Delta takeChanges() {
		Delta changes = advanceBaseline();
		if (changes != null && branching) {
			clearRedo();
			branching = false;
		}
		return changes;
	}

	/** Moves the baseline to the graph's current state, returning what that moved past. */
	private Delta advanceBaseline() {
		Graph graph = editor.graph;
		if (graph == null) {
			return null;
		}
		editor.setNodeQuickInputs();
		Map<Integer, NodeRevision> previous = baseline == null ? Map.of() : baseline;
		Map<Integer, NodeRevision> current = new LinkedHashMap<>();
		List<NodeChange> changes = new ArrayList<>();
		for (Node node : new ArrayList<>(graph.getNodeList())) {
			if (node == null) {
				continue;
			}
			long fingerprint = GraphStateFingerprint.compute(node);
			NodeRevision known = previous.get(node.getID());
			NodeRevision revision = known != null && known.fingerprint == fingerprint ? known
					: NodeRevision.of(node, fingerprint);
			current.put(node.getID(), revision);
			if (revision != known) {
				changes.add(new NodeChange(node.getID(), known, revision));
			}
		}
		for (Map.Entry<Integer, NodeRevision> entry : previous.entrySet()) {
			if (!current.containsKey(entry.getKey())) {
				changes.add(new NodeChange(entry.getKey(), entry.getValue(), null));
			}
		}
		boolean reordered = !new ArrayList<>(previous.keySet()).equals(new ArrayList<>(current.keySet()));
		BuildProfile profile = editor.getBuildProfile();
		boolean profileChanged = baselineProfile == null || baselineProfile.fingerprint() != profile.fingerprint();
		Delta delta = changes.isEmpty() && !reordered && !profileChanged ? null
				: new Delta(changes, reordered ? new ArrayList<>(previous.keySet()) : null,
						reordered ? new ArrayList<>(current.keySet()) : null, profileChanged ? baselineProfile : null,
						profileChanged ? profile : null);
		baseline = current;
		baselineProfile = profile;
		return delta;
	}

	/**
	 * Accepts the graph as it now stands. Restored nodes can normalize a little
	 * while loading, and that must not count as a new edit.
	 */
	private void rebase() {
		advanceBaseline();
	}

	private void apply(Delta step, boolean forward) {
		Graph graph = editor.graph;
		try {
			// Nodes first and connections after, so every partner exists to connect to.
			List<PendingPatch> patches = new ArrayList<>();
			for (NodeChange change : step.changes) {
				if (change.target(forward) == null) {
					Node node = graph.findNode(change.id);
					if (node != null) {
						editor.destroyNode(node);
					}
				}
			}
			for (NodeChange change : step.changes) {
				NodeRevision revision = change.target(forward);
				if (revision == null) {
					continue;
				}
				JSONObject target = revision.json();
				Node live = graph.findNode(change.id);
				if (live == null) {
					create(graph, target);
				} else if (canPatch(live, target)) {
					patches.add(new PendingPatch(live, target));
				} else {
					replace(graph, live, target);
				}
			}
			for (PendingPatch patch : patches) {
				patch(graph, patch.node, patch.target);
			}
			List<Integer> order = forward ? step.orderAfter : step.orderBefore;
			if (order != null) {
				restoreOrder(graph, order);
			}
			BuildProfile profile = forward ? step.profileAfter : step.profileBefore;
			if (profile != null) {
				editor.setBuildProfile(profile);
			}
			editor.syncDisplays();
			editor.changed = true;
		} catch (RuntimeException e) {
			e.printStackTrace();
		} finally {
			rebase();
		}
	}

	private void create(Graph graph, JSONObject target) {
		Node node = Node.fromJSON(graph, target);
		GraphicsPanel panel = editor.getPanel() != null ? editor.getPanel() : Neu.neu;
		if (node != null && panel != null && editor.displaysMatchGraph()) {
			editor.createDisplay(panel, node);
		}
	}

	/** Swaps in a node rebuilt from JSON. Connections hold IDs, so wires survive under the same one. */
	private void replace(Graph graph, Node live, JSONObject target) {
		NeuNode display = editor.displayOf(live);
		live.destroy();
		Node rebuilt = Node.fromJSON(graph, target);
		if (rebuilt == null) {
			if (display != null) {
				editor.destroyNode(display.getNode());
			}
			return;
		}
		if (display != null) {
			display.setNode(rebuilt);
			moveDisplay(display, rebuilt.properties);
			display.construct();
			display.loadQuickValues();
			display.updateTitle();
		}
	}

	private void patch(Graph graph, Node live, JSONObject target) {
		JSONObject properties = target.getJSONObject("properties");
		properties.remove("graph"); // ModuleNode owns its definition, which matched in canPatch.
		boolean quickValueRemoved = false;
		for (String key : live.properties.keySet()) {
			quickValueRemoved |= key.startsWith("quick_") && !properties.has(key);
		}
		live.properties = properties;

		JSONArray attributes = target.getJSONArray("attributes");
		for (int i = 0; i < attributes.length(); i++) {
			JSONObject saved = attributes.getJSONObject(i);
			Attribute attribute = live.getAttribute(saved.getString("label"));
			JSONObject connected = saved.optJSONObject("connected");
			if (attribute == null || !attribute.isInput() || connected == null) {
				continue;
			}
			Attribute partner = graph.findAttribute(connected.optInt("nodeID"), connected.optString("label"));
			if (attribute.getConnected() == partner) {
				continue;
			}
			if (partner == null) {
				attribute.disconnect();
			} else {
				attribute.connect(partner);
			}
		}

		NeuNode display = editor.displayOf(live);
		if (display != null) {
			moveDisplay(display, properties);
			if (quickValueRemoved) {
				display.construct(); // Controls have no way back to "unset" besides a fresh start.
			}
			display.loadQuickValues();
			display.updateTitle();
		}
	}

	private static void moveDisplay(NeuNode display, JSONObject properties) {
		if (properties.has("x") && properties.has("y")) {
			display.bounds.position.x = properties.getFloat("x");
			display.bounds.position.y = properties.getFloat("y");
		}
	}

	private static void restoreOrder(Graph graph, List<Integer> order) {
		Map<Integer, Integer> rank = new HashMap<>();
		for (int i = 0; i < order.size(); i++) {
			rank.put(order.get(i), i);
		}
		graph.getNodeList().sort((first, second) -> Integer.compare(rank.getOrDefault(first.getID(), order.size()),
				rank.getOrDefault(second.getID(), order.size())));
	}

	/**
	 * Patching keeps a node's runtime state, but subclasses cache other properties
	 * in fields during construction, so anything beyond attributes' connections,
	 * quick values, position and title takes a rebuild.
	 */
	private static boolean canPatch(Node live, JSONObject target) {
		JSONObject current = live.toJSON();
		if (!current.getString("class").equals(target.getString("class"))) {
			return false;
		}
		JSONArray liveAttributes = current.getJSONArray("attributes");
		JSONArray targetAttributes = target.getJSONArray("attributes");
		if (liveAttributes.length() != targetAttributes.length()) {
			return false;
		}
		for (int i = 0; i < liveAttributes.length(); i++) {
			if (!attributeShape(liveAttributes.getJSONObject(i))
					.equals(attributeShape(targetAttributes.getJSONObject(i)))) {
				return false;
			}
		}
		JSONObject liveProperties = current.getJSONObject("properties");
		JSONObject targetProperties = target.getJSONObject("properties");
		Set<String> keys = new HashSet<>(liveProperties.keySet());
		keys.addAll(targetProperties.keySet());
		for (String key : keys) {
			if (!PATCHABLE_PROPERTIES.contains(key) && !key.startsWith("quick_") && !Objects.equals(
					String.valueOf(liveProperties.opt(key)), String.valueOf(targetProperties.opt(key)))) {
				return false;
			}
		}
		return true;
	}

	private static String attributeShape(JSONObject attribute) {
		JSONObject shape = new JSONObject(attribute.toString());
		shape.remove("connected");
		return shape.toString();
	}

	/** Bounded newest-first list of steps. */
	private static final class Stack {
		private final Deque<Delta> steps = new ArrayDeque<>();
		long bytes;

		boolean isEmpty() {
			return steps.isEmpty();
		}

		void push(Delta step) {
			steps.addFirst(step);
			bytes += step.retainedBytes();
			while (steps.size() > 1 && (steps.size() > MAX_ENTRIES || bytes > MAX_RETAINED_BYTES)) {
				bytes -= steps.removeLast().retainedBytes();
			}
		}

		Delta pop() {
			Delta step = steps.pollFirst();
			if (step != null) {
				bytes -= step.retainedBytes();
			}
			return step;
		}

		void clear() {
			steps.clear();
			bytes = 0;
		}
	}

	private record PendingPatch(Node node, JSONObject target) {
	}

	private record NodeChange(int id, NodeRevision before, NodeRevision after) {
		NodeRevision target(boolean forward) {
			return forward ? after : before;
		}
	}

	private record Delta(List<NodeChange> changes, List<Integer> orderBefore, List<Integer> orderAfter,
			BuildProfile profileBefore, BuildProfile profileAfter) {
		long retainedBytes() {
			long bytes = 0;
			for (NodeChange change : changes) {
				bytes += change.before == null ? 0 : change.before.retainedBytes();
				bytes += change.after == null ? 0 : change.after.retainedBytes();
			}
			return bytes;
		}
	}

	/** One node's serialized state. Immutable, so deltas and the baseline share instances. */
	private static final class NodeRevision {
		private static final int COMPRESSION_THRESHOLD = 4096;
		private static final int BUFFER_SIZE = 8192;

		final long fingerprint;
		private final String text;
		private final byte[] compressed;
		private final int characterCount;

		private NodeRevision(long fingerprint, String text, byte[] compressed, int characterCount) {
			this.fingerprint = fingerprint;
			this.text = text;
			this.compressed = compressed;
			this.characterCount = characterCount;
		}

		static NodeRevision of(Node node, long fingerprint) {
			String state = node.toJSON().toString();
			return state.length() < COMPRESSION_THRESHOLD ? new NodeRevision(fingerprint, state, null, state.length())
					: new NodeRevision(fingerprint, null, compress(state), state.length());
		}

		long retainedBytes() {
			return compressed != null ? compressed.length : text.length();
		}

		JSONObject json() {
			return new JSONObject(text != null ? text : expand());
		}

		private static byte[] compress(String state) {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.min(state.length(), 1024 * 1024));
			Deflater deflater = new Deflater(Deflater.BEST_SPEED);
			try (DeflaterOutputStream compressed = new DeflaterOutputStream(bytes, deflater, BUFFER_SIZE);
					Writer writer = new OutputStreamWriter(compressed, StandardCharsets.UTF_8)) {
				writer.write(state);
			} catch (IOException e) {
				throw new IllegalStateException("Could not compress graph history", e);
			} finally {
				deflater.end();
			}
			return bytes.toByteArray();
		}

		private String expand() {
			StringBuilder expanded = new StringBuilder(characterCount);
			char[] buffer = new char[BUFFER_SIZE];
			try (Reader reader = new InputStreamReader(
					new InflaterInputStream(new ByteArrayInputStream(compressed)), StandardCharsets.UTF_8)) {
				for (int read; (read = reader.read(buffer)) >= 0;) {
					expanded.append(buffer, 0, read);
				}
			} catch (IOException e) {
				throw new IllegalStateException("Could not expand graph history", e);
			}
			return expanded.toString();
		}
	}
}
