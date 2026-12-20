package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;

import org.json.JSONObject;

import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.nodes.Node;
import com.jinteractive.gui.nodes.Node.Control;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.gui.nodes.NodeGraphNavigator;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Graph;
import com.loom.graph.nodes.AlertNode;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.TextNode;

/** Regression checks for MagicHand value access after the one-display node rewrite. */
public final class MagicHandNodeValueTest {

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		GraphicsPanel panel = createPanel();
		NodeGraph graph = new NodeGraph();
		graph.setPanel(panel);
		graph.setCamera(panel.getCamera());

		TestNode source = new TestNode(panel, graph, "Source", new Vector2D(40, 50));
		Field output = source.addOutput("result");
		output.valueSupplier = () -> "runtime output";

		TestNode target = new TestNode(panel, graph, "Target", new Vector2D(420, 50));
		Control localControl = Control.text("local default");
		Field input = target.addInput("value", localControl);
		input.port.setConnected(output.port);
		Control choiceControl = Control.select("Neutral\nWarm", "Neutral");
		Field choice = target.addInput("preset", choiceControl);
		Field number = target.addInput("amount", Control.number(Double.valueOf(0)));
		Field toggle = target.addInput("enabled", Control.toggle(Boolean.FALSE));
		Control jsonControl = new Control(OmniType.JSON);
		jsonControl.setValue(new JSONObject());
		Field json = target.addInput("config", jsonControl);

		source.think(0f);
		target.think(0f);

		MagicHand hand = new MagicHand(graph, panel.getCamera());
		hand.cameraFollow = false;
		check("runtime output".equals(read(hand, output)),
				"MagicHand must read output fields that do not have controls");
		check("runtime output".equals(read(hand, input)),
				"MagicHand must read a connected input's effective value, not its local default");
		Object connectedWrite = hand.executeCommand("set ignored");
		check(MagicHand.isFailureResult(connectedWrite) && String.valueOf(connectedWrite).contains("connected")
				&& String.valueOf(connectedWrite).contains("disconnect"),
				"MagicHand must reject a connected input write and explain how to disconnect it");
		check("runtime output".equals(input.getValue()) && "local default".equals(localControl.getValue()),
				"a rejected connected-input write must not mutate either effective or local state");

		check(output.port == hand.executeCommand("goto " + NodeGraphNavigator.getTerminalId(output.port)),
				"MagicHand must resolve the output terminal");
		Object outputWrite = hand.executeCommand("set fake-output");
		check(String.valueOf(outputWrite).startsWith("Error: cannot set an output terminal"),
				"MagicHand must report output terminals as read-only instead of returning false success");
		check("runtime output".equals(output.getValue()), "a rejected output write must preserve the runtime value");

		input.port.disconnect();
		check(input.port == hand.executeCommand("goto " + NodeGraphNavigator.getTerminalId(input.port)),
				"MagicHand must resolve the editable input terminal");
		check(String.valueOf(hand.executeCommand("set 'single quoted value'")).startsWith("Value set"),
				"MagicHand must accept the documented single-quoted set syntax");
		check("single quoted value".equals(input.getValue()) && "single quoted value".equals(localControl.getValue()),
				"single-quoted writes must remain synchronized without storing quote characters");

		check(choice.port == hand.executeCommand("goto " + NodeGraphNavigator.getTerminalId(choice.port)),
				"MagicHand must resolve a Select input");
		check(String.valueOf(hand.executeCommand("set 'warm'")).startsWith("Value set"),
				"MagicHand must normalize an unambiguous Select option case-insensitively");
		check("Warm".equals(choice.getValue()), "the canonical Select option must be persisted");
		Object invalidChoice = hand.executeCommand("set 'missing'");
		check(String.valueOf(invalidChoice).startsWith("Error: cannot set value"),
				"MagicHand must reject invalid Select options instead of silently choosing the first option");
		check("Warm".equals(choice.getValue()), "a rejected Select write must preserve the previous selection");
		String failureFeedback = Neu.findMagicHandFailure(new Object[] { choice.port, invalidChoice });
		check(failureFeedback != null && failureFeedback.contains("command 2")
				&& failureFeedback.contains("available options"),
				"the script runner must report the failed command and its available options");

		check(number.port == hand.executeCommand("goto " + NodeGraphNavigator.getTerminalId(number.port)),
				"MagicHand must resolve a Number input");
		check(String.valueOf(hand.executeCommand("set 12.5")).startsWith("Value set")
				&& Double.valueOf(12.5).equals(number.getValue()),
				"MagicHand must coerce and verify numeric values");
		Object invalidNumber = hand.executeCommand("set twelve");
		check(String.valueOf(invalidNumber).contains("not a valid number")
				&& Double.valueOf(12.5).equals(number.getValue()),
				"invalid numbers must fail without replacing the previous value with zero");

		check(toggle.port == hand.executeCommand("goto " + NodeGraphNavigator.getTerminalId(toggle.port)),
				"MagicHand must resolve a Boolean input");
		check(String.valueOf(hand.executeCommand("set TRUE")).startsWith("Value set")
				&& Boolean.TRUE.equals(toggle.getValue()),
				"MagicHand must normalize and verify boolean values");

		check(json.port == hand.executeCommand("goto " + NodeGraphNavigator.getTerminalId(json.port)),
				"MagicHand must resolve a JSON input");
		check(String.valueOf(hand.executeCommand("set '{\"ok\":true}'")).startsWith("Value set")
				&& ((JSONObject) json.getValue()).optBoolean("ok"),
				"MagicHand must parse and verify single-quoted JSON payloads");

		hand.destroy();
		source.destroy();
		target.destroy();

		Graph runtimeGraph = new Graph();
		ModuleInputNode runtimeInput = new ModuleInputNode(runtimeGraph, "prompt", String.class);
		NeuGraph neuGraph = new NeuGraph();
		neuGraph.graph = runtimeGraph;
		neuGraph.setPanel(panel);
		neuGraph.setCamera(panel.getCamera());
		NeuNode runtimeDisplay = new NeuNode(panel, neuGraph, new Vector2D(40, 240), runtimeInput);
		runtimeDisplay.think(0f);
		MagicHand neuHand = new MagicHand(neuGraph, panel.getCamera());
		neuHand.cameraFollow = false;
		Field prompt = runtimeDisplay.getInput("value");
		check(prompt != null, "the Loom-backed input must have a node field");
		check(prompt.port == neuHand.executeCommand("goto " + NodeGraphNavigator.getTerminalId(prompt.port)),
				"MagicHand must resolve the Loom-backed input");
		neuHand.executeCommand("set agent-visible");
		String beforeRun = runtimeGraph.getSummary();
		check(beforeRun.contains("value set to \"agent-visible\""),
				"the graph summary supplied to the agent must include MagicHand input edits");
		runtimeInput.getAttribute("value").setValue(runtimeInput.properties.get("quick_value"));
		runtimeInput.execute();
		String afterRun = runtimeGraph.getSummary();
		check(afterRun.contains("value: \"agent-visible\""),
				"the completion summary must include runtime output values");
		neuHand.destroy();
		runtimeDisplay.destroy();

		Graph textGraph = new Graph();
		TextNode textNode = new TextNode(textGraph);
		NeuGraph textNeuGraph = new NeuGraph();
		textNeuGraph.graph = textGraph;
		textNeuGraph.setPanel(panel);
		textNeuGraph.setCamera(panel.getCamera());
		NeuNode textDisplay = new NeuNode(panel, textNeuGraph, new Vector2D(40, 420), textNode);
		textDisplay.think(0f);
		MagicHand textHand = new MagicHand(textNeuGraph, panel.getCamera());
		textHand.cameraFollow = false;
		String paragraph = "Napoleon Bonaparte was a French military leader who rose to power "
				+ "during the French Revolution and became emperor in 1804.";
		Object[] textResults = textHand.executeNewlineSequence(
				"0: getid " + textNode.getID() + " \"input\"\n"
				+ "1: goto @0\n"
				+ "2: set \"" + paragraph + "\"", null);
		check(textResults.length == 3 && textResults[0] instanceof Integer,
				"the exact AI getid/goto/set sequence must execute all commands");
		check(textDisplay.getInput("input").port == textResults[1],
				"goto @0 must resolve the TextNode input returned by getid");
		check(String.valueOf(textResults[2]).startsWith("Value set"),
				"set must report success for the TextNode input");
		check(paragraph.equals(textNode.properties.optString("quick_input")),
				"setting the TextNode editor must immediately persist its Loom quick input");
		textNode.properties.remove("quick_input");
		Object repeatedSet = textHand.executeCommand("set \"" + paragraph + "\"");
		check(String.valueOf(repeatedSet).startsWith("Value set")
				&& paragraph.equals(textNode.properties.optString("quick_input")),
				"an idempotent TextNode set must restore the Loom value even when the editor did not change");
		textGraph.reset();
		textDisplay.setInputs();
		textNode.setInputs();
		textNode.execute();
		check(paragraph.equals(textNode.getAttribute("output").getValue()),
				"the TextNode runtime must receive the value written by MagicHand");
		textHand.destroy();
		textDisplay.destroy();

		NeuGraph recorderGraph = new NeuGraph();
		recorderGraph.setPanel(panel);
		recorderGraph.setCamera(panel.getCamera());
		recorderGraph.update(panel, 0f);
		MagicHand recorderHand = new MagicHand(recorderGraph, panel.getCamera());
		recorderHand.cameraFollow = false;
		Object[] recorderResults = recorderHand.executeScript(
				"create TextNode\ngetid @0 \"input\"\ngoto @1\nset \"hello world\"", null);
		check(recorderResults.length == 4 && recorderResults[0] instanceof Integer,
				"the exported test recording must execute create/getid/goto/set completely");
		com.loom.graph.Node recordedNode = recorderGraph.graph.findNode((Integer) recorderResults[0]);
		check(recordedNode instanceof TextNode
				&& "hello world".equals(recordedNode.properties.optString("quick_input")),
				"the created TextNode must retain the recorded value in its Loom model");
		recorderGraph.graph.reset();
		recordedNode.setInputs();
		recordedNode.execute();
		check("hello world".equals(recordedNode.getAttribute("output").getValue()),
				"the exact exported recording must produce TextNode output after reset");
		Object[] alertResults = recorderHand.executeScript(
				"create AlertNode\ngetid @0 \"message\"\ngoto @1\nset \"Hello World\"", null);
		check(alertResults.length == 4 && alertResults[0] instanceof Integer,
				"scripted MagicHand must execute the tutorial's AlertNode create-and-set sequence");
		com.loom.graph.Node recordedAlert = recorderGraph.graph.findNode((Integer) alertResults[0]);
		check(recordedAlert instanceof AlertNode
				&& "Hello World".equals(recordedAlert.properties.optString("quick_message")),
				"scripted MagicHand must persist AlertNode.message exactly like the tutorial");
		recorderGraph.graph.reset();
		recordedAlert.setInputs();
		check("Hello World".equals(recordedAlert.getAttribute("message").getValue()),
				"the scripted AlertNode message must survive graph reset");
		recorderHand.destroy();

		System.out.println("MagicHand node value tests passed");
	}

	private static Object read(MagicHand hand, Field field) {
		Object target = hand.executeCommand("goto " + NodeGraphNavigator.getTerminalId(field.port));
		check(target == field.port, "MagicHand must resolve terminal " + field.getLabel());
		return hand.executeCommand("get");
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

	private static final class TestNode extends Node {
		private static final long serialVersionUID = 1L;
		TestNode(GraphicsPanel panel, NodeGraph graph, String title, Vector2D position) {
			super(panel, panel.getCamera(), graph, title, position);
		}
		@Override public String getSaveString() { return "{}"; }
		@Override public void loadFromSaveString(String saveString) { }
	}
}
