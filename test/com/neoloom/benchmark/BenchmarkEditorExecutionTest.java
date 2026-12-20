package com.neoloom.benchmark;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Graph;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.NeuGraph;

/** Offline regression for the editor-backed verification execution path. */
public final class BenchmarkEditorExecutionTest {

	@Test
	void regression() {
		System.setProperty("java.awt.headless", "true");
		GraphicsPanel panel = createPanel();
		Graph runtime = new Graph();
		ModuleInputNode input = new ModuleInputNode(runtime, "x", Double.class);
		ModuleOutputNode output = new ModuleOutputNode(runtime, "y", Double.class);
		input.getAttribute("output").connect(output.getAttribute("value"));

		NeuGraph editor = new NeuGraph();
		editor.graph = runtime;
		editor.setPanel(panel);
		editor.setCamera(panel.getCamera());
		editor.update(panel, 0f);
		MagicHand hand = new MagicHand(editor, panel.getCamera(), true);
		try {
			setInput(hand, input, 12.5);
			editor.executeSynchronously();
			check(Double.valueOf(12.5).equals(output.getAttribute("value").getValue()),
					"the editor run must expose the Magic Hand input at the module output");

			setInput(hand, input, -3.25);
			editor.executeSynchronously();
			check(Double.valueOf(-3.25).equals(output.getAttribute("value").getValue()),
					"a second verification case must replace the editor input before rerunning");
		} finally {
			hand.destroy();
			editor.destroy();
		}
		System.out.println("Benchmark editor execution tests passed");
	}

	private static void setInput(MagicHand hand, ModuleInputNode input, double value) {
		int terminal = hand.getTerminalId(input.getID(), "value");
		check(terminal >= 0, "the verification input terminal must exist in the editor");
		check(!(hand.executeCommand("goto " + terminal) instanceof String),
				"Magic Hand must navigate to the verification input terminal");
		check(String.valueOf(hand.executeCommand("set " + value)).startsWith("Value set"),
				"Magic Hand must update the verification input");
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
