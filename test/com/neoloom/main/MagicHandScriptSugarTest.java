package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.util.Map;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.nodes.ModuleOutputNode;

/**
 * The script forms that spare a model from counting @N indexes and copying
 * terminal IDs: named results, connect and set by terminal label, and the
 * errors that say how to fix a wrong ID.
 */
public final class MagicHandScriptSugarTest {

	@Test
	void regression() {
		System.setProperty("java.awt.headless", "true");
		com.jinteractive.main.AppDirs.init("Neu");
		GraphicsPanel panel = createPanel();
		NeuGraph graph = new NeuGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());
		graph.update(panel, 0f);
		MagicHand hand = new MagicHand(graph, panel.getCamera(), true);
		try {
			Object[] results = hand.executeCommandSequence(new String[] {
					"a = createinput Number a   # first operand",
					"sum = create Addition",
					"y = createoutput Number y",
					"connect @a \"output\" @sum \"a\"",
					"set @sum \"b\" 2.5",
					"connect @sum output @y value" }, null);
			for (int i = 0; i < results.length; i++) {
				check(!MagicHand.isFailureResult(results[i]), "command " + i + " failed: " + results[i]);
			}
			check(results.length == 6, "every command must run");
			String created = hand.describeCreatedNode("sum = create Addition", results[1]);
			check(created != null && created.contains("\"a\"") && created.contains("\"output\""),
					"a created node must be described with its terminal labels: " + created);

			// A later script (a new hand) keeps the names.
			Map<String, Integer> names = hand.namedNodes();
			check(names.keySet().containsAll(java.util.List.of("a", "sum", "y")), "names must carry over: " + names);
			MagicHand next = new MagicHand(graph, panel.getCamera(), true);
			try {
				next.setNamedNodes(names);
				Object wrongLabel = next.executeCommandSequence(new String[] { "connect @sum \"sum\" @y \"value\"" },
						null)[0];
				check(MagicHand.isFailureResult(wrongLabel) && String.valueOf(wrongLabel).contains("\"output\""),
						"a wrong label must fail and list the real ones: " + wrongLabel);
				Object undefined = next.executeCommandSequence(new String[] { "set @total \"a\" 1" }, null)[0];
				check(MagicHand.isFailureResult(undefined) && String.valueOf(undefined).contains("@total"),
						"an undefined name must fail clearly: " + undefined);
				Object nodeAsTerminal = next.executeCommandSequence(
						new String[] { "connect " + names.get("sum") + " " + names.get("y") }, null)[0];
				check(MagicHand.isFailureResult(nodeAsTerminal) && String.valueOf(nodeAsTerminal).contains("is a node"),
						"a node ID given as a terminal must say so: " + nodeAsTerminal);
			} finally {
				next.destroy();
			}

			Object input = hand.executeCommandSequence(new String[] { "set " + names.get("a") + " \"value\" 4" },
					null)[0];
			check(!MagicHand.isFailureResult(input), "set by node and label must work: " + input);
			graph.executeSynchronously();
			ModuleOutputNode output = null;
			for (com.loom.graph.Node node : graph.graph.getNodeList()) {
				if (node instanceof ModuleOutputNode found) {
					output = found;
				}
			}
			Object value = output == null ? null : output.getAttribute("value").getValue();
			check(value instanceof Number number && Math.abs(number.doubleValue() - 6.5) < 1e-9,
					"the wired graph must compute 4 + 2.5, got " + value);
			StringBuilder report = new StringBuilder();
			boolean matched = com.neoloom.mcp.NeuMcpToolsAccess.expectedCheck(report, graph.graph,
					new org.json.JSONObject().put("y", 6.5));
			check(matched && report.toString().contains("match"), "6.5 must match: " + report);
			report.setLength(0);
			check(!com.neoloom.mcp.NeuMcpToolsAccess.expectedCheck(report, graph.graph,
					new org.json.JSONObject().put("y", 7)) && report.toString().contains("expected 7, got 6.5"),
					"a wrong value must be reported: " + report);

			// A forgotten @ before a defined name is added where a node is expected.
			Object bare = hand.executeCommandSequence(new String[] { "set sum \"b\" 3.5" }, null)[0];
			check(!MagicHand.isFailureResult(bare) && String.valueOf(bare).startsWith("Value set"),
					"set with a bare name must work: " + bare);
			check("set sum".equals(new MagicHand(graph, panel.getCamera(), true).prefixBareNames("set sum")),
					"an unknown name is left alone");
			Object extra = hand.executeCommandSequence(new String[] { "tmp = create Addition", "delete @tmp" }, null)[1];
			check(!MagicHand.isFailureResult(extra) && "1".equals(String.valueOf(extra)),
					"delete @name must delete that node: " + extra);
			check(!hand.namedNodes().containsKey("tmp"), "a deleted node is no longer named");
			Object blocked = hand.executeCommandSequence(new String[] { "set @sum \"a\" 1" }, null)[0];
			check(MagicHand.isFailureResult(blocked) && String.valueOf(blocked).contains("disconnect"),
					"setting a connected input must say how to free it: " + blocked);
			Object freed = hand.executeCommandSequence(
					new String[] { "disconnect a \"output\" sum \"a\"", "set sum \"a\" 1" }, null)[1];
			check(!MagicHand.isFailureResult(freed), "after disconnect the input can be set: " + freed);
			Object freedAll = hand.executeCommandSequence(new String[] { "disconnect @sum \"output\"" }, null)[0];
			check(!MagicHand.isFailureResult(freedAll), "disconnect by node and label must work: " + freedAll);

			Object byAlias = hand.executeCommandSequence(new String[] { "times = create Multiply" }, null)[0];
			check(!MagicHand.isFailureResult(byAlias) && String.valueOf(hand.describeCreatedNode("times = create Multiply",
					byAlias)).contains("MultiplicationNode"), "create by search alias must work: " + byAlias);

			check("goto 5".equals(MagicHand.stripTrailingComment("goto 5 # move")), "trailing comments are dropped");
			check("set \"a # b\"".equals(MagicHand.stripTrailingComment("set \"a # b\"")),
					"a # inside quotes is kept");
			check("set #ff0000".equals(MagicHand.stripTrailingComment("set #ff0000")), "a colour value is kept");
		} finally {
			hand.destroy();
			graph.destroy();
		}
		System.out.println("MagicHand script sugar test passed");

	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	private static GraphicsPanel createPanel() {
		GraphicsPanel panel = new GraphicsPanel(60) {
			private static final long serialVersionUID = 1L;

			@Override
			public void init() {
			}

			@Override
			public void drawGui(Graphics2D graphics) {
			}

			@Override
			public void draw(Graphics2D graphics) {
			}

			@Override
			public void update(float delta) {
			}

			@Override
			public void onMouseDrag(ButtonType button) {
			}
		};
		panel.setSize(900, 650);
		return panel;
	}
}
