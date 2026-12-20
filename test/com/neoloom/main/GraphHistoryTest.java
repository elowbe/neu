package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleOutputNode;

/** Undo and redo must revert only what changed, leaving every other node's card and results alone. */
public final class GraphHistoryTest {

	@Test
	void regression() {
		System.setProperty("java.awt.headless", "true");
		GraphicsPanel panel = createPanel();
		movingANodeLeavesOtherNodesUntouched(panel);
		quickValuesRoundTrip(panel);
		deletingAConnectedNodeRestoresItAndItsWire(panel);
		addedNodesAreRemovedAndRestored(panel);
		rewiringRoundTrips(panel);
		structuralChangesKeepDownstreamWires(panel);
		editsBetweenCheckpointsAreOneStep(panel);
		redoSurvivesUntilAnEditActuallyHappens(panel);
		buildProfileRoundTrips(panel);
		returningToTheSavedStateIsClean(panel);
		historyHoldsOnlyWhatChanged(panel);
		swappedGraphObjectsStayUndoable(panel);
		System.out.println("Graph history test passed");
	}

	private static void movingANodeLeavesOtherNodesUntouched(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		fixture.input.getAttribute("output").setValue("last run's result");
		NeuNode moved = fixture.display(fixture.input);
		NeuNode untouched = fixture.display(fixture.output);
		float startX = moved.bounds.position.x;

		fixture.editor.createHistoricRecord(true);
		moved.bounds.position.x = startX + 400;
		fixture.editor.undo();

		check(moved.bounds.position.x == startX, "undo must move the node back");
		check(fixture.editor.graph == fixture.graph, "undo must not replace the graph");
		check(fixture.graph.findNode(fixture.input.getID()) == fixture.input, "undo must keep the moved Loom node");
		check(fixture.display(fixture.input) == moved && fixture.display(fixture.output) == untouched,
				"undo must keep existing cards");
		check("last run's result".equals(fixture.input.getAttribute("output").getValue()),
				"undo must keep run results");

		fixture.editor.redo();
		check(moved.bounds.position.x == startX + 400, "redo must reapply the move");
	}

	private static void quickValuesRoundTrip(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		NeuNode card = fixture.display(fixture.input);
		card.setInputFieldValue(card.getInput("value"), "first");

		fixture.editor.createHistoricRecord(true);
		card.setInputFieldValue(card.getInput("value"), "second");
		fixture.editor.undo();
		check("first".equals(card.getInput("value").getValue()), "undo must restore the card's control");
		check("first".equals(fixture.input.properties.opt("quick_value")), "undo must restore the saved value");

		card.setInputs();
		check("first".equals(fixture.input.properties.opt("quick_value")),
				"the restored control must not write the undone value back");

		fixture.editor.redo();
		check("second".equals(card.getInput("value").getValue()), "redo must restore the card's control");
	}

	private static void deletingAConnectedNodeRestoresItAndItsWire(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		int sourceId = fixture.input.getID();
		NeuNode bystander = fixture.display(fixture.output);
		fixture.connect();
		List<Integer> order = fixture.order();

		fixture.editor.createHistoricRecord(true);
		fixture.display(fixture.input).destroy();
		check(fixture.graph.findNode(sourceId) == null, "the node must be deleted");
		check(fixture.output.getAttribute("value").getConnected() == null, "deleting must cut the wire");

		fixture.editor.undo();
		Node restored = fixture.graph.findNode(sourceId);
		check(restored != null, "undo must restore the deleted node");
		check(fixture.output.getAttribute("value").getConnected() == restored.getAttribute("output"),
				"undo must restore the wire");
		check(fixture.order().equals(order), "undo must restore the node's place in the graph");
		check(fixture.display(fixture.output) == bystander, "undo must keep the surviving card");
		check(fixture.display(restored) != null, "undo must rebuild the deleted card");
		check(bystander.getInput("value").port.getConnected() != null, "undo must redraw the wire");

		fixture.editor.redo();
		check(fixture.graph.findNode(sourceId) == null, "redo must delete the node again");
		check(fixture.display(restored) == null, "redo must remove the card");
	}

	private static void addedNodesAreRemovedAndRestored(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		fixture.editor.createHistoricRecord(true);
		ModuleInputNode added = new ModuleInputNode(fixture.graph, "added", String.class);
		new NeuNode(panel, fixture.editor, new Vector2D(90, 90), added);

		fixture.editor.undo();
		check(fixture.graph.findNode(added.getID()) == null, "undo must remove an added node");
		check(fixture.editor.nodes.size() == 2, "undo must remove the added card");

		fixture.editor.redo();
		check(fixture.graph.findNode(added.getID()) != null, "redo must restore the added node");
		check(fixture.editor.nodes.size() == 3, "redo must rebuild the added card");
	}

	private static void rewiringRoundTrips(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		fixture.editor.createHistoricRecord(true);
		fixture.connect();
		Attribute wire = fixture.output.getAttribute("value");

		fixture.editor.undo();
		check(wire.getConnected() == null, "undo must remove a new wire");
		check(fixture.display(fixture.output).getInput("value").port.getConnected() == null,
				"undo must remove the drawn wire");
		fixture.editor.redo();
		check(wire.getConnected() == fixture.input.getAttribute("output"), "redo must restore the wire");
	}

	private static void structuralChangesKeepDownstreamWires(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		fixture.connect();
		NeuNode card = fixture.display(fixture.input);
		Attribute wire = fixture.output.getAttribute("value");

		fixture.editor.createHistoricRecord(true);
		fixture.input.setLabel("renamed");
		fixture.editor.undo();

		Node rebuilt = fixture.graph.findNode(fixture.input.getID());
		check("a".equals(((ModuleInputNode) rebuilt).label), "undo must rebuild state cached in node fields");
		check(card.getNode() == rebuilt, "a rebuilt node must keep its card");
		check(wire.getConnected() == rebuilt.getAttribute("output"), "a rebuilt node must keep its outgoing wires");
		fixture.editor.syncDisplays();
		check(fixture.display(fixture.output).getInput("value").port.getConnected() != null,
				"a rebuilt node must keep its drawn wires");
	}

	private static void editsBetweenCheckpointsAreOneStep(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		NeuNode first = fixture.display(fixture.input);
		NeuNode second = fixture.display(fixture.output);
		float firstX = first.bounds.position.x;
		float secondX = second.bounds.position.x;

		fixture.editor.createHistoricRecord(true);
		first.bounds.position.x += 10;
		second.bounds.position.x += 10;
		fixture.editor.createHistoricRecord(true);
		fixture.editor.createHistoricRecord(true);
		first.bounds.position.x += 10;

		fixture.editor.undo();
		check(first.bounds.position.x == firstX + 10, "a repeated checkpoint must not add a step");
		fixture.editor.undo();
		check(first.bounds.position.x == firstX && second.bounds.position.x == secondX,
				"changes between checkpoints must undo together");
		fixture.editor.undo();
		check(first.bounds.position.x == firstX, "undo past the oldest step must do nothing");
	}

	private static void redoSurvivesUntilAnEditActuallyHappens(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		NeuNode card = fixture.display(fixture.input);
		float start = card.bounds.position.x;

		fixture.editor.createHistoricRecord(true);
		card.bounds.position.x = start + 50;
		fixture.editor.undo();
		fixture.editor.createHistoricRecord(true); // Clicking a card primes a move.
		fixture.editor.redo();
		check(card.bounds.position.x == start + 50, "a click that changes nothing must not cost redo");

		fixture.editor.undo();
		fixture.editor.createHistoricRecord(true);
		card.bounds.position.x = start + 70;
		fixture.editor.createHistoricRecord(true);
		fixture.editor.redo();
		check(card.bounds.position.x == start + 70, "a real edit must discard redo");
		fixture.editor.undo();
		check(card.bounds.position.x == start, "undo must follow the new branch");
	}

	private static void buildProfileRoundTrips(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		BuildProfile original = fixture.editor.getBuildProfile();
		BuildSettings settings = original.settings();
		settings.setVendor("Changed Co");

		fixture.editor.createHistoricRecord(true);
		fixture.editor.setBuildProfile(original.withSettings(settings));
		fixture.editor.undo();
		check(fixture.editor.getBuildProfile().fingerprint() == original.fingerprint(),
				"undo must restore the build profile");
		fixture.editor.redo();
		check("Changed Co".equals(fixture.editor.getBuildProfile().settings().vendor()),
				"redo must restore the changed build profile");
	}

	private static void returningToTheSavedStateIsClean(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		NeuNode card = fixture.display(fixture.input);
		fixture.connect();
		fixture.editor.setNodeQuickInputs();
		fixture.editor.markSaved();

		fixture.editor.createHistoricRecord(true);
		card.destroy();
		check(fixture.editor.isUnsaved(), "deleting must leave unsaved changes");
		fixture.editor.undo();
		fixture.editor.setNodeQuickInputs();
		check(!fixture.editor.isUnsaved(), "undoing back to the saved state must read as saved");
	}

	private static void historyHoldsOnlyWhatChanged(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		String large = randomText(2_000_000);
		fixture.output.properties.put("payload", large);
		NeuNode card = fixture.display(fixture.input);
		fixture.editor.createHistoricRecord(true);
		for (int step = 0; step < 20; step++) {
			card.bounds.position.x += 10;
			fixture.editor.createHistoricRecord(true);
		}
		long retained = fixture.editor.retainedHistoryBytes();
		check(retained < 100_000, "twenty moves of a small node must not retain the large one: " + retained);

		fixture.editor.createHistoricRecord(true);
		fixture.output.properties.put("payload", large + "!");
		fixture.editor.undo();
		check(large.equals(fixture.graph.findNode(fixture.output.getID()).properties.getString("payload")),
				"large revisions must survive compression");
	}

	private static void swappedGraphObjectsStayUndoable(GraphicsPanel panel) {
		Fixture fixture = new Fixture(panel);
		float startX = fixture.display(fixture.input).bounds.position.x;
		fixture.editor.createHistoricRecord(true);
		fixture.display(fixture.input).bounds.position.x = startX + 25;

		fixture.editor.refresh();
		fixture.editor.update(panel, 0f);
		fixture.editor.undo();

		Node reloaded = fixture.editor.graph.findNode(fixture.input.getID());
		check(fixture.editor.displayOf(reloaded).bounds.position.x == startX,
				"history must follow node IDs across a graph refresh");
	}

	private static String randomText(int length) {
		java.util.Random random = new java.util.Random(7);
		StringBuilder text = new StringBuilder(length);
		for (int i = 0; i < length; i++) {
			text.append((char) ('a' + random.nextInt(26)));
		}
		return text.toString();
	}

	private static final class Fixture {
		final Graph graph = new Graph();
		final NeuGraph editor = new NeuGraph();
		final ModuleInputNode input = new ModuleInputNode(graph, "a", String.class);
		final ModuleOutputNode output = new ModuleOutputNode(graph, "b", String.class);

		Fixture(GraphicsPanel panel) {
			input.properties.put("x", 40f);
			input.properties.put("y", 80f);
			output.properties.put("x", 440f);
			output.properties.put("y", 80f);
			editor.graph = graph;
			editor.setPanel(panel);
			editor.setCamera(panel.getCamera());
			editor.update(panel, 0f);
		}

		NeuNode display(Node node) {
			return editor.displayOf(node);
		}

		void connect() {
			output.getAttribute("value").connect(input.getAttribute("output"));
			editor.syncDisplays();
		}

		List<Integer> order() {
			List<Integer> ids = new ArrayList<>();
			for (Node node : editor.graph.getNodeList()) ids.add(node.getID());
			return ids;
		}
	}

	private static GraphicsPanel createPanel() {
		GraphicsPanel panel = new GraphicsPanel(60) {
			private static final long serialVersionUID = 1L;
			@Override public void init() { }
			@Override public void drawGui(Graphics2D graphics) { }
			@Override public void draw(Graphics2D graphics) { }
			@Override public void update(float delta) { }
			@Override public void onMouseDrag(ButtonType button) { }
		};
		panel.setSize(900, 650);
		return panel;
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
