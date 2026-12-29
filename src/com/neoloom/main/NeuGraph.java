package com.neoloom.main;

import java.io.File;
import java.util.ArrayList;
import java.util.UUID;

import org.json.JSONObject;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.loom.modelmodules.ModelTrust;
import com.neoloom.mcp.ModelCodeReviewer;

public class NeuGraph extends NodeGraph {
	private static int ports;
	public Graph graph;
	private Graph currentGraph;
	private volatile Thread executionThread;
	public File file;
	private String transientTabTitle;
	private boolean benchmarkWorkspace;
	public Vector2D cameraPos;
	public float cameraZoom = .4f;
	private BuildProfile buildProfile = BuildProfile.defaults();
	
	// Stable across recovery, even for two untitled tabs with identical contents.
	final UUID tabId;
	record Revision(long nodes, long profile) {}
	private volatile Revision savedRevision;
	String diskHash;
	private final GraphHistory history = new GraphHistory(this);

	public NeuGraph() {
		this(UUID.randomUUID());
	}

	NeuGraph(UUID tabId) {
		this.tabId = tabId;
		graph = new Graph();
		markSaved();
	}

	Revision revision() {
		return new Revision(GraphStateFingerprint.compute(graph), buildProfile.fingerprint());
	}

	boolean isUnsaved(Revision revision) {
		return !revision.equals(savedRevision);
	}

	public boolean isUnsaved() {
		return isUnsaved(revision());
	}

	/** Updates the cheap comparison baseline after a successful open or save. */
	public void markSaved() {
		savedRevision = revision();
		changed = false;
	}

	void markWritten(Revision written, String content) {
		savedRevision = written;
		diskHash = NeuFiles.sha256(content);
		changed = false;
	}

	/** Initialize controls before taking the baseline. They normalize coordinates and quick values. */
	void openDocument(GraphicsPanel panel, File source, String content, boolean recovered) {
		file = source;
		JSONObject document = new JSONObject(content);
		loadDocument(document);
		if (recovered && graph.getNodeList().size() != document.getJSONArray("nodes").length()) {
			throw new IllegalStateException("Some recovered nodes could not be loaded.");
		}
		update(panel, 0f);
		if (recovered) {
			// Even deleting the last node from a file must survive as an unsaved edit.
			savedRevision = null;
		} else {
			markWritten(revision(), content);
		}
	}

	public BuildProfile getBuildProfile() {
		return buildProfile.copy();
	}

	public void setBuildProfile(BuildProfile profile) {
		buildProfile = profile == null ? BuildProfile.defaults() : profile.copy();
		changed = true;
	}

	/** Loads both the executable graph and Neu-owned document metadata. */
	public void loadDocument(JSONObject document) {
		if (document == null) {
			throw new IllegalArgumentException("A .neu document is required");
		}
		graph = Graph.fromJSON(document);
		buildProfile = BuildProfile.fromDocument(document);
	}

	/** Serializes the graph plus editor/build metadata stored by this .neu file. */
	public JSONObject toDocumentJSON() {
		JSONObject document = graph.toJSON();
		buildProfile.writeToDocument(document);
		return document;
	}

	private final String unsavedId = java.util.UUID.randomUUID().toString();
	public volatile ModelTrust.Reviewer activeReviewer;

	/** Capture this tab before starting work. A tab switch must never lend another project its trust. */
	public ModelTrust.Scope modelScope() {
		var project = file == null ? null : Submodules.projectOf(this);
		return modelScope(project == null ? null : project.root(),
				file == null ? unsavedId : file.toPath().toAbsolutePath().normalize().toString(), activeReviewer);
	}

	public static ModelTrust.Scope toolScope(File projectRoot, File file) {
		return modelScope(projectRoot, file.toPath().toAbsolutePath().normalize().toString(), null);
	}

	private static ModelTrust.Scope modelScope(File projectRoot, String graphId, ModelTrust.Reviewer reviewer) {
		var chat = Neu.aiChatDisplay;
		if (reviewer == null && chat != null)
			reviewer = ModelCodeReviewer.forModel(chat.getSelectedModel(), chat.getSelectedClaudeConfigDir());
		return ModelTrust.scope(projectRoot == null ? null : projectRoot.toPath(), graphId, reviewer);
	}

	public synchronized void execute() {
		if (isDestroyed() || graph == null || executionInFlight()) {
			return;
		}
		graph.reset();
		modelScope().bind(graph);
		setNodeQuickInputs();
		Thread runner = new Thread(graph::execute, "Neu graph");
		executionThread = runner;
		runner.start();
	}

	@Override
	public synchronized void destroy() {
		// A newly launched runner may not have set graph.isRunning yet.
		if (executionThread != null) executionThread.interrupt();
		if (graph != null) graph.stop();
		super.destroy();
	}

	/** Graph.stop clears isRunning immediately, before the execution loop has actually returned. */
	public boolean executionInFlight() {
		Thread runner = executionThread;
		return graph.isRunning || (runner != null && runner.isAlive());
	}

	/** Executes through the same reset and editor-input synchronization as Run, but waits for completion. */
	public void executeSynchronously() {
		if (graph == null) return;
		if (graph.isRunning) graph.stop();
		graph.reset();
		modelScope().bind(graph);
		setNodeQuickInputs();
		graph.execute();
	}

	public String getTabTitle() {
		return file != null ? file.getName()
				: transientTabTitle == null || transientTabTitle.isBlank() ? "untitled" : transientTabTitle;
	}

	public void setTransientTabTitle(String title) {
		transientTabTitle = title;
	}

	public boolean isBenchmarkWorkspace() {
		return benchmarkWorkspace;
	}

	public void setBenchmarkWorkspace(boolean value) {
		benchmarkWorkspace = value;
	}

	public void setNodeQuickInputs() {
		for (int i = 0; i < nodes.size(); i++) {
			NeuNode node = (NeuNode) nodes.get(i);
			if (node != null) {
				node.setInputs();
			}
		}
	}

	public void resetChangedState() {
		changed = false;
	}

	public NeuNode findParentNode(Attribute attribute) {
		for (int i = 0; i < nodes.size(); i++) {
			NeuNode node = (NeuNode) nodes.get(i);
			if (node.getNode().getAttributes().contains(attribute)) {
				return node;
			}
		}
		return null;
	}

	private ArrayList<NeuNode> neunodes = new ArrayList<NeuNode>();

	public void update(GraphicsPanel panel, float delta) {
		if (graph != currentGraph && graph != null) {
			setPanel(panel);
			clear();
			// clear() destroys the old displays, but this typed convenience list used
			// to retain every destroyed NeuNode forever across refresh/tab loads.
			neunodes.clear();

			for (Node node : graph.getNodeList()) {

				createDisplay(panel, node);
			}
			for (NeuNode newNode : neunodes) newNode.syncVisualConnections();
			currentGraph = graph;

		}

		setNodeQuickInputs();

	}

	/** Commit an already constructed workflow as one undoable edit, after any server lookups. */
	public synchronized void addWorkflowNode(AutoComfyUIWorkflowNode node) {
		if (isDestroyed() || graph == null || readOnly || executionInFlight())
			throw new IllegalStateException("Open an editable graph and stop any running graph before adding a workflow.");
		if (node.getGraph() == graph || graph.findNode(node.getID()) != null)
			throw new IllegalArgumentException("The workflow node is already in this graph.");
		createHistoricRecord(true);
		node.transfer(graph);
		graph.addNode(node);
		try {
			if (getPanel() != null && displaysMatchGraph()) createDisplay(getPanel(), node);
			changed = true;
		} catch (RuntimeException failure) {
			destroyNode(node);
			throw failure;
		}
	}

	/** Builds the editor card for a Loom node at its saved position with its saved quick values. */
	public NeuNode createDisplay(GraphicsPanel panel, Node node) {
		Vector2D position = new Vector2D();
		if (node.properties.has("x") && node.properties.has("y")) {
			position.x = node.properties.getFloat("x");
			position.y = node.properties.getFloat("y");
		}
		NeuNode display = new NeuNode(panel, this, position, node);
		display.loadQuickValues();
		neunodes.add(display);
		return display;
	}

	/** The editor card showing {@code node}, or null when it has none. */
	public NeuNode displayOf(Node node) {
		for (int i = 0; i < nodes.size(); i++) {
			if (nodes.get(i) instanceof NeuNode display && display.getNode() == node) {
				return display;
			}
		}
		return null;
	}

	/** Removes a node along with its card, if it has one. */
	void destroyNode(Node node) {
		NeuNode display = displayOf(node);
		if (display == null) {
			node.destroy();
			return;
		}
		display.destroy();
		neunodes.remove(display);
	}

	/** False while {@link #update} still has to rebuild every card from a newly assigned graph. */
	boolean displaysMatchGraph() {
		return graph == currentGraph;
	}

	void syncDisplays() {
		for (int i = 0; i < nodes.size(); i++) {
			if (nodes.get(i) instanceof NeuNode display) {
				display.syncVisualConnections();
			}
		}
	}

	public void forceRenderNodes() {
		for (NeuNode node : neunodes) {
			node.waitFrames = 10;
		}
	}

	@Override
	public void refresh() {
		if (Display.getFocused() instanceof InputDisplay)
			return;
		setNodeQuickInputs();
		JSONObject r = graph.toJSON();
		graph.stop();
		long startTime = System.currentTimeMillis();
		
		while(graph.active && System.currentTimeMillis() - startTime < 250) {
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
		}
		graph.reset();
		clear();
		if (graph == null) {
			graph = new Graph();
		}
		graph = Graph.fromJSON(r);
	}

	@Override
	public String getSaveString() {
		return toDocumentJSON().toString();
	}

	/** Marks an undo boundary; call before the edit it should protect. */
	@Override
	public synchronized void createHistoricRecord(boolean clearFuture) {
		history.checkpoint(clearFuture);
	}

	@Override
	public synchronized void clearFuture() {
		history.clearRedo();
		super.clearFuture();
	}

	@Override
	public synchronized void undo() {
		if (Display.getFocused() instanceof InputDisplay)
			return;
		history.undo();
	}

	@Override
	public synchronized void redo() {
		if (Display.getFocused() instanceof InputDisplay)
			return;
		history.redo();
	}

	/** Bytes of node state held by undo and redo. */
	synchronized long retainedHistoryBytes() {
		return history.retainedBytes();
	}
}
