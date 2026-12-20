package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;

import com.jinteractive.gui.nodes.Node;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/** Regression check for render-driven MagicHand terminal connections. */
public final class MagicHandConnectionAnimationTest {

	@Test
	void regression() {
		System.setProperty("java.awt.headless", "true");
		GraphicsPanel panel = createPanel();
		NodeGraph graph = new NodeGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());

		TestNode source = new TestNode(panel, graph, "Source", new Vector2D(40, 80));
		Field output = source.addOutput("output");
		TestNode destination = new TestNode(panel, graph, "Destination", new Vector2D(440, 80));
		Field input = destination.addInput("input");
		source.think(0f);
		destination.think(0f);

		MagicHand hand = new MagicHand(graph, panel.getCamera());
		hand.cameraFollow = false;
		check(hand.connectTerminalsAnimated(output.port, input.port),
				"MagicHand must accept a valid output-to-input animation");
		check(input.port.getConnected() == null, "the wire must not appear before the animation runs");

		for (int frame = 0; frame < 360 && input.port.getConnected() == null; frame++) {
			hand.update(1f / 60f);
		}
		check(input.port.getConnected() == output.port,
				"MagicHand must create the wire after reaching the input terminal");

		hand.destroy();
		source.destroy();
		destination.destroy();
		System.out.println("MagicHand connection animation test passed");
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
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	private static final class TestNode extends Node {
		private static final long serialVersionUID = 1L;
		TestNode(GraphicsPanel panel, NodeGraph graph, String title, Vector2D position) {
			super(panel, panel.getCamera(), graph, title, position);
		}
		@Override public String getSaveString() { return "{}"; }
		@Override public void loadFromSaveString(String saveString) { }
	}
}
