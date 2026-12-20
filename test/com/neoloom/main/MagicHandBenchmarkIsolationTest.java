package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;

/** Proves benchmark scripts cannot mutate Neu's active user graph. */
public final class MagicHandBenchmarkIsolationTest {

	@Test
	void regression() {
		System.setProperty("java.awt.headless", "true");
		GraphicsPanel panel = createPanel();
		NeuGraph previous = Neu.mainNodeGraph;
		NeuGraph active = graph(panel);
		NeuGraph benchmark = graph(panel);
		Neu.mainNodeGraph = active;
		try {
			MagicHand hand = new MagicHand(benchmark, panel.getCamera(), true);
			Object[] results = hand.executeScript("create TextNode", null);
			check(results.length == 1 && results[0] instanceof Integer,
					"the isolated benchmark script must execute successfully");
			check(benchmark.graph.getNodeList().size() == 1,
					"the generated node must be created in the benchmark graph");
			check(active.graph.getNodeList().isEmpty(),
					"the active user graph must remain unchanged");
			hand.destroy();
		} finally {
			Neu.mainNodeGraph = previous;
			active.destroy();
			benchmark.destroy();
		}
		System.out.println("MagicHand benchmark isolation test passed");
	}

	private static NeuGraph graph(GraphicsPanel panel) {
		NeuGraph graph = new NeuGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());
		graph.update(panel, 0f);
		return graph;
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
