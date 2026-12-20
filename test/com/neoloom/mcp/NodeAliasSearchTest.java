package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.util.List;

import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ArcCosineNode;
import com.loom.graph.nodes.ArcSineNode;
import com.loom.graph.nodes.ArcTangentNode;
import com.loom.graph.nodes.Atan2Node;
import com.loom.graph.nodes.MultiplicationNode;

/**
 * Node search aliases ("multiply" finds Multiplication) in the agent's node
 * catalog and in alias lookup, and the inverse trigonometry nodes.
 */
public final class NodeAliasSearchTest {

	@Test
	void regression() {
		System.setProperty("java.awt.headless", "true");
		com.jinteractive.main.AppDirs.init("Neu");
		check(Node.aliasesOf(MultiplicationNode.class).length > 0, "Multiplication must declare aliases");
		check(NodeLoader.findNodeClassesByAlias("Multiply").equals(List.of(MultiplicationNode.class)),
				"'Multiply' must resolve to Multiplication only: " + NodeLoader.findNodeClassesByAlias("Multiply"));
		check(NodeLoader.findNodeClassesByAlias("acos").equals(List.of(ArcCosineNode.class)), "acos -> ArcCosine");
		check(NodeLoader.findNodeClassesByAlias("no such alias").isEmpty(), "unknown alias finds nothing");

		List<String> catalog = List.of(NodeLoader.getAllSimpleNodeIOs().split("\n"));
		String[][] expectations = { { "multiply", "Multiplication" }, { "acos", "ArcCosine" },
				{ "arcsin", "ArcSine" }, { "atan2", "Atan2" }, { "divide", "Division" }, { "sqrt", "SquareRoot" },
				{ "modulo", "Modulus" }, { "lowercase", "StringToLowerCase" }, { "loop", "ForEach" },
				{ "max", "MathMax" } };
		for (String[] expectation : expectations) {
			List<String> ranked = NeuMcpTools.rank(catalog, expectation[0], 3, NeuMcpTools::catalogKey);
			check(ranked.stream().anyMatch(line -> line.startsWith(expectation[1] + " :")),
					"searching '" + expectation[0] + "' must list " + expectation[1] + " near the top: " + ranked);
		}
		check(NeuMcpTools.unnamedTermsNote(catalog, "acos").isEmpty(), "acos is now an alias, so no 'missing' note");

		check(close(run(new ArcCosineNode(new Graph()), "value", 0.0), Math.PI / 2), "acos(0) = pi/2");
		check(close(run(new ArcSineNode(new Graph()), "value", 1.0), Math.PI / 2), "asin(1) = pi/2");
		check(close(run(new ArcTangentNode(new Graph()), "value", 1.0), Math.PI / 4), "atan(1) = pi/4");
		check(Double.isNaN(run(new ArcCosineNode(new Graph()), "value", 2.0)), "acos(2) is NaN");
		Atan2Node atan2 = new Atan2Node(new Graph());
		atan2.getAttribute("y").setValue(1.0);
		atan2.getAttribute("x").setValue(-1.0);
		atan2.execute();
		check(close(((Number) atan2.getAttribute("output").getValue()).doubleValue(), 3 * Math.PI / 4),
				"atan2(1, -1) = 3pi/4 (second quadrant)");
		System.out.println("Node alias search test passed");

	}

	private static double run(Node node, String input, double value) {
		node.getAttribute(input).setValue(value);
		node.execute();
		return ((Number) node.getAttribute("output").getValue()).doubleValue();
	}

	private static boolean close(double a, double b) {
		return Math.abs(a - b) < 1e-12;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
