package clovis;

import org.junit.jupiter.api.Test;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.AdditionNode;
import com.loom.graph.nodes.AlertNode;
import com.loom.graph.nodes.NumberNode;

/** Headless regression check for the graph assembled by the connection tutorial. */
public final class ConnectingNodesTutorialGraphTest {

	@Test
	void regression() {
		Graph graph = new Graph();
		NumberNode seven = new NumberNode(graph);
		NumberNode five = new NumberNode(graph);
		AdditionNode addition = new AdditionNode(graph);
		AlertNode alert = new AlertNode(graph);

		seven.properties.put("quick_value", 7d);
		five.properties.put("quick_value", 5d);
		addition.getAttribute("a").connect(seven.getAttribute("output"));
		addition.getAttribute("b").connect(five.getAttribute("output"));
		alert.getAttribute("message").connect(addition.getAttribute("output"));

		graph.reset();
		for (Node node : graph.getNodeList()) {
			node.setInputs();
		}
		seven.execute();
		five.execute();
		addition.execute();

		Object result = alert.getAttribute("message").getValue();
		check(Double.valueOf(12d).equals(result), "Alert must receive the calculated value 12.0");
		check(addition.getAttribute("a").getConnected() == seven.getAttribute("output"),
				"Addition input a must remain connected to 7");
		check(addition.getAttribute("b").getConnected() == five.getAttribute("output"),
				"Addition input b must remain connected to 5");
		check(alert.getAttribute("message").getConnected() == addition.getAttribute("output"),
				"Alert must remain connected to the sum");

		System.out.println("Connecting nodes tutorial graph test passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
