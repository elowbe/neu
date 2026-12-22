package com.loom.graph.nodes;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Graphics2D;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.input.Controller;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;

class InputNodesTest {
	private static final class Panel extends GraphicsPanel {
		Panel() { super(60); }
		@Override public void init() {}
		@Override public void drawGui(Graphics2D g) {}
		@Override public void draw(Graphics2D g) {}
		@Override public void update(float delta) {}
		@Override public void onMouseDrag(ButtonType button) {}

		void key(int code, boolean pressed) {
			processKeyEvent(new KeyEvent(this, pressed ? KeyEvent.KEY_PRESSED : KeyEvent.KEY_RELEASED,
					System.currentTimeMillis(), 0, code, KeyEvent.CHAR_UNDEFINED));
		}
	}

	@AfterEach
	void cleanup() {
		Display.setFocused(null);
		UiCameraNode.GRAPHICS_PANEL = null;
	}

	@Test
	void panelSnapshotsAndSerializedBindings() {
		Panel panel = new Panel();
		UiCameraNode.GRAPHICS_PANEL = panel;
		panel.getGameInput().simulate(List.of(Controller.virtual(2, "joystick", Map.of("axis0", .7), List.of())));
		panel.key(KeyEvent.VK_A, true);
		Graph graph = new Graph();
		KeyboardInputNode keys = new KeyboardInputNode(graph);
		keys.properties.put("quick_key", "D").put("quick_negativeKey", "A").put("quick_live", false);
		InputActionNode action = new InputActionNode(graph);
		action.properties.put("quick_binding", "key:SPACE|axis0").put("quick_slot", 2).put("quick_live", false);
		Graph loaded = Graph.fromJSON(graph.toJSON());
		loaded.execute();
		assertEquals(-1d, value(loaded.findNode(keys.getID()), "value"));
		assertEquals(.7, value(loaded.findNode(action.getID()), "value"));
		assertEquals(true, value(loaded.findNode(action.getID()), "down"));
		assertTrue(NodeLoader.findNodeClassesByAlias("gamepad").contains(ControllerInputNode.class));
		assertTrue(NodeLoader.findNodeClassesByAlias("steering wheel").contains(WheelInputNode.class));
		assertTrue(NodeLoader.findNodeClassesByAlias("TRUEFORCE").contains(WheelFeedbackNode.class));
	}

	@Test
	void bundledMonitorShowsKeyboardAndRawDeviceState() throws Exception {
		Panel panel = new Panel();
		UiCameraNode.GRAPHICS_PANEL = panel;
		Graph graph = Graph.fromJSON(new JSONObject(Files.readString(Path.of("examples/controllers.neu"))));
		assertEquals(5, graph.getNodeList().size());
		UiCanvasNode node = (UiCanvasNode) graph.findNode(2);
		Thread running = Thread.ofPlatform().start(graph::execute);
		try {
			await(() -> node.getUIOutput() != null && Boolean.FALSE.equals(value(graph.findNode(5), "sent")));
			CanvasDisplay canvas = (CanvasDisplay) node.getUIOutput();
			canvas.getInputSource().simulate(List.of());
			canvas.takeFocus();
			panel.key(KeyEvent.VK_W, true);
			BufferedImage surface = new BufferedImage(740, 464, BufferedImage.TYPE_INT_RGB);
			Graphics2D graphics = surface.createGraphics();
			try {
				canvas.think(.016f);
				canvas.draw(graphics);
				assertEquals("", value(node, "exception_log"));
				assertEquals(0x67e9bc, surface.getRGB(520, 110) & 0xffffff);
				panel.key(KeyEvent.VK_W, false);
				canvas.getInputSource().simulate(List.of(Controller.virtual(1, "wheel",
						Map.of("steering", -.75, "throttle", .4, "axis0", -.75, "axis2", .2, "axis5", 1),
						List.of("button18", "hat0up"))));
				panel.key(KeyEvent.VK_T, true);
				canvas.think(.016f);
				panel.key(KeyEvent.VK_T, false);
				canvas.think(.016f);
				canvas.draw(graphics);
				assertEquals("", value(node, "exception_log"));
				assertEquals(0x77baff, surface.getRGB(166, 243) & 0xffffff);
				String file = System.getProperty("input.monitor.frame");
				if (file != null) javax.imageio.ImageIO.write(surface, "png", new java.io.File(file));
			} finally {
				graphics.dispose();
			}
		} finally {
			graph.stop();
			running.join(2000);
		}
	}

	@Test
	void wheelFeedbackNodeAndGroovyRequirePhysicalOutput() throws Exception {
		Panel panel = new Panel();
		UiCameraNode.GRAPHICS_PANEL = panel;
		Graph graph = new Graph();
		UiCanvasNode node = new UiCanvasNode(graph);
		node.setAttributeValue("script", """
				void tick(Float delta) {
				    def wheel = input.controller(1)
				    globals['ffb'] = input.wheelFeedback(1, [torque: -0.2, spring: 0.4, damper: 0.1, gain: 0.1,
				                                    trueForce: true, frequency: 60, vibration: 0.2, road: 0.05])
				    globals['mode'] = wheel.feedbackMode()
				    input.stopWheelFeedback(1)
				}
				""");
		WheelFeedbackNode feedback = new WheelFeedbackNode(graph);
		feedback.getAttribute("canvas").connect(node.getAttribute("ui"));
		feedback.properties.put("quick_trueForce", true).put("quick_torque", .1);
		Thread running = Thread.ofPlatform().start(graph::execute);
		try {
			await(() -> node.getUIOutput() != null && Boolean.FALSE.equals(value(feedback, "accepted")));
			CanvasDisplay canvas = (CanvasDisplay) node.getUIOutput();
			canvas.getInputSource().simulate(List.of());
			canvas.takeFocus();
			canvas.getInputSource().simulate(List.of(Controller.virtual(1, "wheel", Map.of("steering", .25), List.of())));
			canvas.think(.016f);
			assertEquals("", value(node, "exception_log"));
			assertEquals(false, graph.globalStorage.get("ffb"));
			assertEquals("off", graph.globalStorage.get("mode"));
			await(() -> Boolean.TRUE.equals(value(feedback, "connected")));
			assertEquals("", value(feedback, "status"));
			feedback.setAttributeValue("engage", true);
			await(() -> String.valueOf(value(feedback, "status")).contains("TRUEFORCE"));
			assertEquals(false, value(feedback, "canTrueForce"));
			assertEquals(false, value(feedback, "accepted"));
			assertEquals("off", value(feedback, "mode"));
		} finally {
			graph.stop();
			running.join(2000);
		}
	}

	@Test
	void liveGraphAndCanvasReceiveIndependentTransitions() throws Exception {
		Panel panel = new Panel();
		UiCameraNode.GRAPHICS_PANEL = panel;
		Graph graph = new Graph();
		UiCanvasNode node = new UiCanvasNode(graph);
		node.setAttributeValue("script", """
				void tick(Float delta) {
				    globals['jump'] = input.pressed('key:SPACE|south')
				    globals['keys'] = keysDown.size()
				    globals['axis'] = input.axis('axis2[1,-1]', 2, 0.0)
				    globals['connected'] = input.controller(2).connected()
				}
				""");
		InputActionNode action = new InputActionNode(graph);
		InputDevicesNode devices = new InputDevicesNode(graph);
		ControllerInputNode controller = new ControllerInputNode(graph);
		WheelInputNode wheel = new WheelInputNode(graph);
		KeyboardInputNode keyboard = new KeyboardInputNode(graph);
		InputVectorNode move = new InputVectorNode(graph);
		for (Node input : List.of(action, devices, controller, wheel, keyboard, move))
			input.getAttribute("canvas").connect(node.getAttribute("ui"));
		move.setAttributeValue("slot", 3);
		devices.setAttributeValue("slot", 2);
		controller.setAttributeValue("control", "button18");
		controller.setAttributeValue("slot", 1);
		wheel.setAttributeValue("slot", 1);
		wheel.setAttributeValue("pedalSlot", 2);
		wheel.setAttributeValue("deadzone", 0);
		wheel.setAttributeValue("brakeBinding", "axis2[1,-1]");
		AtomicInteger hits = new AtomicInteger();
		Node branch = new Node(graph) {
			@Override public void execute() { setAttributeValue("_sync", hits.incrementAndGet()); }
		};
		branch.getAttribute("enabled").connect(action.getAttribute("pressed"));
		Thread running = Thread.ofPlatform().start(graph::execute);
		try {
			await(() -> node.getUIOutput() != null && Boolean.FALSE.equals(value(action, "down"))
					&& Boolean.FALSE.equals(value(keyboard, "down")) && branch.complete);
			CanvasDisplay canvas = (CanvasDisplay) node.getUIOutput();
			canvas.getInputSource().simulate(List.of());
			canvas.takeFocus();
			panel.key(KeyEvent.VK_SPACE, true);
			panel.key(KeyEvent.VK_SPACE, true);
			canvas.think(.016f);
			assertEquals(true, graph.globalStorage.get("jump"));
			assertEquals(1, graph.globalStorage.get("keys"));
			await(() -> hits.get() == 1 && Boolean.TRUE.equals(value(keyboard, "down")));
			canvas.think(.016f);
			assertEquals(false, graph.globalStorage.get("jump"));
			panel.key(KeyEvent.VK_SPACE, false);
			await(() -> Boolean.FALSE.equals(value(action, "down")) && branch.complete
					&& Boolean.FALSE.equals(branch.getAttribute("enabled").getLastValue()));
			assertEquals(1, value(branch, "_sync"));
			canvas.getInputSource().simulate(List.of(
					Controller.virtual(1, "wheel", Map.of("steering", -.5), List.of("button18")),
					Controller.virtual(2, "pedals", Map.of("axis2", -.5, "throttle", .6), List.of()),
					Controller.virtual(3, "gamepad", Map.of("leftX", 1, "leftY", -1), List.of("south"))));
			canvas.think(.016f);
			assertEquals(true, graph.globalStorage.get("jump"));
			assertEquals(.75, graph.globalStorage.get("axis"));
			assertEquals(true, graph.globalStorage.get("connected"));
			await(() -> hits.get() == 2 && Integer.valueOf(3).equals(value(devices, "count"))
					&& Boolean.TRUE.equals(value(controller, "down")) && Double.valueOf(.75).equals(value(wheel, "brake"))
					&& value(move, "length") instanceof Number length && length.doubleValue() > .99);
			assertEquals(Math.sqrt(.5), ((Number) value(move, "x")).doubleValue(), .00001);
			assertEquals(-Math.sqrt(.5), ((Number) value(move, "y")).doubleValue(), .00001);
			assertEquals(.6, value(wheel, "throttle"));
			assertEquals(-.5, value(wheel, "steering"));
			assertEquals("pedals", value(devices, "type"));
			assertEquals(2, value(action, "pressCount"));
			assertEquals("", value(node, "exception_log"));
			panel.key(KeyEvent.VK_A, true);
			Display.setFocused(null);
			canvas.think(.016f);
			assertEquals(false, graph.globalStorage.get("connected"));
			assertEquals(0, graph.globalStorage.get("keys"));
			await(() -> Boolean.FALSE.equals(value(controller, "down")) && Double.valueOf(0d).equals(value(wheel, "throttle")));
			assertEquals(2, hits.get());
		} finally {
			graph.stop();
			running.join(2000);
		}
		assertFalse(running.isAlive());
		await(() -> !devices.calculating && !action.calculating && !node.calculating);
	}

	private static Object value(Node node, String name) {
		return node.getAttribute(name).getValue();
	}

	private static void await(BooleanSupplier condition) throws InterruptedException {
		long start = System.nanoTime();
		while (!condition.getAsBoolean()) {
			if (System.nanoTime() - start > 5_000_000_000L) fail("Input state did not arrive");
			Thread.sleep(5);
		}
	}
}
