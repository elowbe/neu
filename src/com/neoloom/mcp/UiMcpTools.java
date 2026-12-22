package com.neoloom.mcp;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.ContainerDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.input.Controller;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.main.InputController;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.UiCameraNode;
import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpServer.CallContext;
import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;

/**
 * Lets the agent use the UI its graph builds with the Ui* nodes: list the live
 * components, look at them, and click, type, scroll and drag on them.
 * <p>
 * Input is fed to the canvas's own mouse and key listeners at the component's
 * on-screen position, so hover, focus, callbacks and the branches they trigger
 * behave exactly as they do for the user. While an action runs the virtual
 * mouse is pinned so the user's real pointer cannot pull the hover away.
 */
public final class UiMcpTools {

	/** Pause that gives the canvas's update loop time to recompute hover. */
	private static final long HOVER_WAIT_MS = 400;
	private static final long FRAME_MS = 40;
	private static final int DEFAULT_WAIT_SECONDS = 10;
	private static final int MAX_WAIT_SECONDS = 300;
	private static final int MAX_TEXT_CHARS = 160;
	private static final int SCREENSHOT_MARGIN = 24;
	private static final Color TAG_FILL = new Color(0xE6, 0x3B, 0x7A);
	private static final Color TAG_TEXT = Color.WHITE;

	private final Function<String, NeuGraph> graphs;
	private final Predicate<String> cancelled;

	/**
	 * @param graphs    the graph the run holding a token works on, or null
	 * @param cancelled true for a token whose run the user stopped
	 */
	public UiMcpTools(Function<String, NeuGraph> graphs, Predicate<String> cancelled) {
		this.graphs = graphs;
		this.cancelled = cancelled;
	}

	public void registerAll(McpServer server) {
		String targetHelp = "Element to act on: a ref from ui_snapshot (the UI node's ID, e.g. '12', or 'd3' for a "
				+ "component without its own node). Give either target or x and y.";
		String xHelp = "Canvas x in points (the coordinates ui_snapshot reports). Used when target is omitted, or as "
				+ "an offset from the target's left edge when offset is true.";
		String yHelp = "Canvas y in points. Used when target is omitted, or as an offset from the target's top edge "
				+ "when offset is true.";
		String waitHelp = "After the action, wait up to this many seconds for the graph to go quiet (branches the "
				+ "action triggered to finish) before reporting (default " + DEFAULT_WAIT_SECONDS + ").";
		String captureHelp = "Ref of the window or component to capture from ui_snapshot. Defaults to the "
				+ "graph's only visible top-level window.";
		String shotHelp = "Also return a screenshot of the UI after the action (default false).";

		server.addTool(new Tool("ui_snapshot", "Look at the graph's UI",
				"Lists the live UI components the running graph created with Ui* nodes: ref, type, text, current "
						+ "value, state (disabled, hidden, focused) and bounds in canvas points, and returns a "
						+ "screenshot with each component tagged by its ref. The graph must be running: start it "
						+ "with run_graph and keep_running=true. Use this to test UI you built, then act on it with "
						+ "ui_click, ui_type, ui_press_key, ui_playtest, ui_scroll and ui_drag.",
				schema(new JSONObject()
						.put("screenshot", prop("boolean", "Return a screenshot (default true)."))
						.put("annotate", prop("boolean", "Draw ref tags and outlines on the screenshot (default true). "
								+ "Turn off to see the UI exactly as the user does."))
						.put("full_window", prop("boolean", "Capture the whole Neu canvas instead of just the area "
								+ "around the graph's UI (default false)."))),
				readOnly(), this::snapshot));

		server.addTool(new Tool("ui_screenshot", "Screenshot a window of the graph's UI",
				"Takes a screenshot of just one window (or any component) the running graph created, cropped "
						+ "to its bounds: nothing else on the screen or in Neu is included. Without target it "
						+ "captures the graph's only top-level window; when there are several, pass the ref of "
						+ "the one you want (see ui_snapshot).",
				schema(new JSONObject()
						.put("target", prop("string", captureHelp))
						.put("annotate", prop("boolean", "Draw ref tags and outlines on it (default false)."))),
				readOnly(), (args, context) -> captureWindow(args, context, false)));

		server.addTool(new Tool("ui_record_video", "Record a short video of the graph's UI",
				"Records motion in a running graph (run_graph with keep_running=true). Captures the same visible "
						+ "area as ui_screenshot. Returns a local silent MP4 path and chronological preview frames. "
						+ "Requires FFmpeg with libx264 and ffprobe.",
				schema(new JSONObject()
						.put("target", prop("string", captureHelp))
						.put("duration_seconds", prop("integer", "Seconds to record (default 3).")
								.put("minimum", 1).put("maximum", UiVideoRecorder.MAX_SECONDS))
						.put("fps", prop("integer", "Frames per second (default 12).")
								.put("minimum", 2).put("maximum", UiVideoRecorder.MAX_FPS))
						.put("annotate", prop("boolean", "Draw ref tags and outlines (default false)."))),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", false)
						.put("idempotentHint", false).put("openWorldHint", false),
				(args, context) -> captureWindow(args, context, true)));

		server.addTool(new Tool("ui_click", "Click the graph's UI",
				"Moves the mouse onto a UI component and clicks it, the way the user would, then waits for what "
						+ "the click triggered and reports what changed: values, enabled states, new or removed "
						+ "components, and node errors. Clicks the center of the target unless x/y are given.",
				schema(new JSONObject().put("target", prop("string", targetHelp)).put("x", prop("number", xHelp))
						.put("y", prop("number", yHelp))
						.put("offset", prop("boolean", "Treat x/y as relative to the target's top-left corner "
								+ "(default false)."))
						.put("button", new JSONObject().put("type", "string").put("enum", List.of("left", "right",
								"middle")).put("description", "Mouse button (default left)."))
						.put("double_click", prop("boolean", "Double-click (default false)."))
						.put("wait_seconds", prop("integer", waitHelp)).put("screenshot", prop("boolean", shotHelp))),
				action(), this::click));

		server.addTool(new Tool("ui_type", "Type into the graph's UI",
				"Types text with the keyboard into the focused UI component. Pass target to click it first (to "
						+ "focus a text input). clear selects and deletes the current text first; submit presses "
						+ "Enter afterwards.",
				schema(new JSONObject().put("text", prop("string", "Text to type."))
						.put("target", prop("string", "Component to click before typing (optional)."))
						.put("clear", prop("boolean", "Select all and delete before typing (default false)."))
						.put("submit", prop("boolean", "Press Enter after typing (default false)."))
						.put("wait_seconds", prop("integer", waitHelp)).put("screenshot", prop("boolean", shotHelp)),
						"text"),
				action(), this::type));

		server.addTool(new Tool("ui_press_key", "Press a key in the graph's UI",
				"Taps one key (use ui_playtest for held keys), optionally with modifiers, in the focused UI component. Keys: enter, tab, "
						+ "escape, backspace, delete, space, up, down, left, right, home, end, pageup, pagedown, "
						+ "f1-f12, or a single character.",
				schema(new JSONObject().put("key", prop("string", "Key name or a single character."))
						.put("modifiers", new JSONObject().put("type", "array")
								.put("items", new JSONObject().put("type", "string").put("enum",
										List.of("shift", "ctrl", "alt", "meta")))
								.put("description", "Held modifiers. For shortcuts such as select-all or copy, "
										+ "text editors take meta (Cmd) on macOS and ctrl elsewhere, while simple "
										+ "inputs take ctrl; send both if unsure."))
						.put("target", prop("string", "Component to click before pressing the key (optional)."))
						.put("wait_seconds", prop("integer", waitHelp)).put("screenshot", prop("boolean", shotHelp)),
						"key"),
				action(), this::pressKey));

		server.addTool(new Tool("ui_playtest", "Play a sequence on a live UiCanvas",
				"Focuses the canvas and holds keys and optional simulated controllers across game ticks. "
						+ "When any step specifies controllers, each step replaces the devices for this canvas only "
						+ "(omitted or [] disconnects them). Physical devices resume at the end. Returns a "
						+ "cropped frame before and after each step, optional script telemetry from globals['playtest'], "
						+ "and node errors. Keys shared by consecutive steps stay down. All are released at the end.",
				schema(new JSONObject().put("target", prop("string", "UiCanvas ref from ui_snapshot."))
						.put("steps", prop("array", "1–3 steps, e.g. [{\"keys\":[\"w\",\"left\"],\"ms\":500},{\"keys\":[],\"ms\":250}].")
								.put("minItems", 1).put("maxItems", 3).put("items", schema(new JSONObject()
										.put("keys", prop("array", "0–6 keys as in ui_press_key. Empty means coast.")
												.put("items", new JSONObject().put("type", "string")).put("maxItems", 6))
										.put("controllers", prop("array", "Virtual devices for this step. Use keys=[] for controller alone.")
												.put("items", schema(new JSONObject()
														.put("slot", prop("integer", "Player slot, starting at 1.").put("minimum", 1))
														.put("type", prop("string", "Device type, default gamepad.")
																.put("enum", List.of("gamepad", "wheel", "pedals", "joystick")))
														.put("axes", prop("object", "leftX, leftY, rightX, rightY, steering or axis0 in -1..1. lt, rt, throttle, brake, clutch in 0..1.")
																.put("additionalProperties", new JSONObject().put("type", "number")))
														.put("buttons", prop("array", "Held buttons, e.g. south, start, dpadLeft, button0.")
																.put("items", new JSONObject().put("type", "string"))), "slot")))
										.put("ms", prop("integer", "Duration in milliseconds, 40–3000.")
												.put("minimum", 40).put("maximum", 3000)), "keys", "ms")))
						.put("screenshots", prop("boolean", "Include the frames (default true).")), "target", "steps"),
				action(), this::playtest));

		server.addTool(new Tool("ui_scroll", "Scroll the graph's UI",
				"Scrolls the mouse wheel over a UI component (lists, tables, text areas, image viewers).",
				schema(new JSONObject().put("target", prop("string", targetHelp)).put("x", prop("number", xHelp))
						.put("y", prop("number", yHelp))
						.put("offset", prop("boolean", "Treat x/y as relative to the target's top-left corner."))
						.put("amount", prop("integer", "Wheel notches; positive scrolls down, negative up "
								+ "(default 3)."))
						.put("wait_seconds", prop("integer", waitHelp)).put("screenshot", prop("boolean", shotHelp))),
				action(), this::scroll));

		server.addTool(new Tool("ui_drag", "Drag in the graph's UI",
				"Presses the left button at a point, drags to another and releases: for sliders, trackpads, "
						+ "point selectors, canvases, and moving a UiWindow by its title bar. Start at target "
						+ "(center, or x/y relative to it with offset) or canvas x/y; end at to_x/to_y, or move "
						+ "by dx/dy.",
				schema(new JSONObject().put("target", prop("string", targetHelp)).put("x", prop("number", xHelp))
						.put("y", prop("number", yHelp))
						.put("offset", prop("boolean", "Treat x/y as relative to the target's top-left corner."))
						.put("to_x", prop("number", "Canvas x to release at.")).put("to_y", prop("number",
								"Canvas y to release at."))
						.put("dx", prop("number", "Horizontal distance to drag, instead of to_x."))
						.put("dy", prop("number", "Vertical distance to drag, instead of to_y."))
						.put("wait_seconds", prop("integer", waitHelp)).put("screenshot", prop("boolean", shotHelp))),
				action(), this::drag));
	}

	// ------------------------------------------------------------------
	// Tools
	// ------------------------------------------------------------------

	private ToolResult snapshot(JSONObject arguments, CallContext context) throws Exception {
		NeuGraph graph = requireGraph(context);
		List<Element> elements = elements(graph.graph);
		GraphicsPanel panel = panel(elements);
		StringBuilder out = new StringBuilder();
		out.append(header(graph.graph, elements));
		if (elements.isEmpty()) {
			return ToolResult.ok(out.toString().trim());
		}
		out.append('\n');
		elements.forEach(element -> out.append(element.line()).append('\n'));
		if (!arguments.optBoolean("screenshot", true) || panel == null) {
			return ToolResult.ok(out.toString().trim());
		}
		Shot shot = screenshot(panel, elements, arguments.optBoolean("annotate", true),
				arguments.optBoolean("full_window", false));
		out.append('\n').append(shot.caption());
		return inspectedFrame(graph.graph, out.toString().trim(), shot);
	}

	private ToolResult captureWindow(JSONObject arguments, CallContext context, boolean video) throws Exception {
		NeuGraph graph = requireGraph(context);
		List<Element> elements = elements(graph.graph);
		GraphicsPanel panel = panel(elements);
		if (elements.isEmpty() || panel == null) {
			return ToolResult.error(header(graph.graph, elements).trim());
		}
		String target = arguments.optString("target", "").trim();
		Element element;
		if (target.isEmpty()) {
			List<Element> roots = elements.stream().filter(e -> e.depth == 0 && !e.flags.contains("hidden"))
					.toList();
			if (roots.size() != 1) {
				StringBuilder out = new StringBuilder("The graph has ").append(roots.size())
						.append(" top-level windows; pass target with the ref of the one to capture:\n");
				roots.forEach(root -> out.append(root.line()).append('\n'));
				return ToolResult.error(out.toString().trim());
			}
			element = roots.get(0);
		} else {
			element = elements.stream().filter(e -> e.ref.equalsIgnoreCase(target)).findFirst().orElse(null);
			if (element == null) {
				return ToolResult.error("No UI component with ref '" + target + "'. Call ui_snapshot to see the refs.");
			}
		}
		if (element.flags.contains("hidden") || element.screen.isEmpty()) {
			return ToolResult.error("Component " + element.ref + " is hidden or has no size, so there is nothing "
					+ "to capture.");
		}
		boolean annotate = arguments.optBoolean("annotate", false);
		if (video) {
			return recordVideo(graph.graph, panel, element, annotate, arguments, context);
		}
		Shot shot;
		try {
			shot = screenshot(panel, inside(elements, element), annotate, false, element.screen);
		} catch (IllegalArgumentException e) {
			return ToolResult.error(e.getMessage());
		}
		return inspectedFrame(graph.graph, element.line().strip() + "\n" + shot.caption(), shot);
	}

	private static List<Element> inside(List<Element> elements, Element target) {
		return elements.stream().filter(e -> within(e.display, target.display)).toList();
	}

	private ToolResult recordVideo(Graph graph, GraphicsPanel panel, Element target, boolean annotate,
			JSONObject arguments, CallContext context) throws Exception {
		int seconds = arguments.optBigDecimal("duration_seconds", BigDecimal.valueOf(3)).intValueExact();
		int fps = arguments.optBigDecimal("fps", BigDecimal.valueOf(12)).intValueExact();
		Runnable check = () -> {
			ensureNotCancelled(context);
			if (!graph.isRunning || target.display.isDestroyed() || !target.display.isEffectivelyVisible()) {
				throw new IllegalStateException("Recording target stopped or disappeared. Check ui_snapshot.");
			}
		};
		UiVideoRecorder recorder = new UiVideoRecorder(seconds, fps, check, () -> onEdt(() -> {
			check.run();
			Rectangle crop = screenBounds(target.display)
					.intersection(new Rectangle(0, 0, panel.getWidth(), panel.getHeight()));
			BufferedImage frame = paintCrop(panel, crop);
			if (annotate) {
				Graphics2D g = frame.createGraphics();
				try {
					annotate(g, inside(elements(graph), target), crop, 1);
				} finally {
					g.dispose();
				}
			}
			return frame;
		}));
		UiVideoRecorder.Clip clip = recorder.record();
		String caption = target.line().strip() + "\n" + clip.description() + nodeErrors(graph);
		return ToolResult.images(caption, clip.previews(), false);
	}

	/** Rendering a frame may itself expose a script or shader failure. */
	private static ToolResult inspectedFrame(Graph graph, String caption, Shot shot) {
		return ToolResult.image(caption + nodeErrors(graph), shot.png(), "image/png");
	}

	private static String nodeErrors(Graph graph) {
		List<String> errors = NeuMcpTools.collectErrors(graph);
		return errors.isEmpty() ? "" : "\nNode errors:\n" + String.join("\n", errors);
	}

	private ToolResult click(JSONObject arguments, CallContext context) throws Exception {
		NeuGraph graph = requireGraph(context);
		return act(graph, arguments, context, (elements, panel) -> {
			Point point = resolvePoint(arguments, elements, panel);
			int button = switch (arguments.optString("button", "left").toLowerCase(Locale.ROOT)) {
			case "right" -> MouseEvent.BUTTON3;
			case "middle" -> MouseEvent.BUTTON2;
			default -> MouseEvent.BUTTON1;
			};
			String hover = clickAt(panel, point, button, arguments.optBoolean("double_click", false));
			return (arguments.optBoolean("double_click", false) ? "Double-clicked " : "Clicked ")
					+ point.describe() + "." + hover;
		});
	}

	private ToolResult type(JSONObject arguments, CallContext context) throws Exception {
		NeuGraph graph = requireGraph(context);
		String text = arguments.getString("text");
		return act(graph, arguments, context, (elements, panel) -> {
			StringBuilder done = new StringBuilder();
			if (!arguments.optString("target", "").isBlank()) {
				Point point = resolvePoint(new JSONObject().put("target", arguments.getString("target")), elements,
						panel);
				done.append("Clicked ").append(point.describe()).append('.')
						.append(clickAt(panel, point, MouseEvent.BUTTON1, false)).append(' ');
			}
			done.append(focusNote());
			if (arguments.optBoolean("clear", false)) {
				// Neu's editors take Cmd on macOS and Ctrl elsewhere; simpler inputs always take Ctrl.
				key(panel, KeyEvent.VK_A, KeyEvent.CHAR_UNDEFINED,
						InputEvent.CTRL_DOWN_MASK | InputEvent.META_DOWN_MASK);
				key(panel, KeyEvent.VK_BACK_SPACE, '\b', 0);
			}
			for (char c : text.toCharArray()) {
				if (c == '\n') {
					key(panel, KeyEvent.VK_ENTER, '\n', 0);
				} else {
					int code = KeyEvent.getExtendedKeyCodeForChar(c);
					key(panel, code == KeyEvent.VK_UNDEFINED ? KeyEvent.VK_UNDEFINED : code, c,
							Character.isUpperCase(c) ? InputEvent.SHIFT_DOWN_MASK : 0);
				}
			}
			done.append("Typed ").append(text.length()).append(" character(s)");
			if (arguments.optBoolean("submit", false)) {
				key(panel, KeyEvent.VK_ENTER, '\n', 0);
				done.append(" and pressed Enter");
			}
			return done.append('.').toString();
		});
	}

	private ToolResult pressKey(JSONObject arguments, CallContext context) throws Exception {
		NeuGraph graph = requireGraph(context);
		String name = arguments.getString("key");
		int[] key = keyCode(name);
		if (key == null) {
			return ToolResult.error("Unknown key '" + name + "'. Use a single character or one of: enter, tab, "
					+ "escape, backspace, delete, space, up, down, left, right, home, end, pageup, pagedown, f1-f12.");
		}
		int modifiers = 0;
		List<String> held = new ArrayList<>();
		if (arguments.optJSONArray("modifiers") != null) {
			for (Object modifier : arguments.getJSONArray("modifiers")) {
				String m = modifier.toString().toLowerCase(Locale.ROOT);
				switch (m) {
				case "shift" -> modifiers |= InputEvent.SHIFT_DOWN_MASK;
				case "ctrl", "control" -> modifiers |= InputEvent.CTRL_DOWN_MASK;
				case "alt", "option" -> modifiers |= InputEvent.ALT_DOWN_MASK;
				case "meta", "cmd", "command" -> modifiers |= InputEvent.META_DOWN_MASK;
				default -> {
					return ToolResult.error("Unknown modifier '" + modifier + "'. Use shift, ctrl, alt or meta.");
				}
				}
				held.add(m);
			}
		}
		int mods = modifiers;
		return act(graph, arguments, context, (elements, panel) -> {
			StringBuilder done = new StringBuilder();
			if (!arguments.optString("target", "").isBlank()) {
				Point point = resolvePoint(new JSONObject().put("target", arguments.getString("target")), elements,
						panel);
				done.append("Clicked ").append(point.describe()).append('.')
						.append(clickAt(panel, point, MouseEvent.BUTTON1, false)).append(' ');
			}
			done.append(focusNote());
			char c = (char) key[1];
			if ((mods & InputEvent.SHIFT_DOWN_MASK) != 0 && Character.isLetter(c)) {
				c = Character.toUpperCase(c);
			}
			if ((mods & (InputEvent.CTRL_DOWN_MASK | InputEvent.META_DOWN_MASK | InputEvent.ALT_DOWN_MASK)) != 0) {
				c = KeyEvent.CHAR_UNDEFINED;
			}
			key(panel, key[0], c, mods);
			return done.append("Pressed ").append(held.isEmpty() ? "" : String.join("+", held) + "+").append(name)
					.append('.').toString();
		});
	}

	private record Step(Map<Integer, Character> keys, List<Controller> controllers, int ms) {
		private static List<Controller> controllers(JSONArray devices) {
			Map<Integer, Controller> ordered = new java.util.TreeMap<>();
			for (int i = 0; i < devices.length(); i++) {
				JSONObject device = devices.getJSONObject(i);
				int slot = device.getInt("slot");
				if (!(device.get("slot") instanceof Number n) || n.doubleValue() != slot || ordered.containsKey(slot))
					throw new IllegalArgumentException("Each controller needs a unique positive integer slot.");
				Map<String, Number> axes = new LinkedHashMap<>();
				if (device.has("axes")) {
					JSONObject values = device.getJSONObject("axes");
					for (String key : values.keySet()) {
						if (!(values.get(key) instanceof Number value))
							throw new IllegalArgumentException("Expected a numeric axis: " + key);
						axes.put(key, value);
					}
				}
				List<String> buttons = new ArrayList<>();
				if (device.has("buttons")) {
					JSONArray names = device.getJSONArray("buttons");
					for (int j = 0; j < names.length(); j++) buttons.add(names.getString(j));
				}
				ordered.put(slot, Controller.virtual(slot, device.optString("type", "gamepad"), axes, buttons));
			}
			return List.copyOf(ordered.values());
		}

		static List<Step> parse(JSONArray steps) {
			if (steps.isEmpty() || steps.length() > 3) {
				throw new IllegalArgumentException("Give 1–3 steps.");
			}
			List<Step> parsed = new ArrayList<>();
			for (int i = 0; i < steps.length(); i++) {
				JSONObject step = steps.getJSONObject(i);
				JSONArray names = step.getJSONArray("keys");
				int ms = step.getInt("ms");
				if (!(step.get("ms") instanceof Number n) || n.doubleValue() != ms || ms < 40 || ms > 3000
						|| names.length() > 6) {
					throw new IllegalArgumentException("Each step needs 0–6 keys and ms from 40 to 3000.");
				}
				Map<Integer, Character> keys = new LinkedHashMap<>();
				for (int j = 0; j < names.length(); j++) {
					String name = names.getString(j);
					int[] key = keyCode(name);
					if (key == null || key[0] == KeyEvent.VK_UNDEFINED || keys.put(key[0], (char) key[1]) != null) {
						throw new IllegalArgumentException("Unknown or duplicate key: " + name);
					}
				}
				parsed.add(new Step(keys, step.has("controllers") ? controllers(step.getJSONArray("controllers")) : null, ms));
			}
			return parsed;
		}
	}

	private ToolResult playtest(JSONObject arguments, CallContext context) throws Exception {
		List<Step> steps = Step.parse(arguments.getJSONArray("steps")); // Validate before any input.
		Graph graph = requireGraph(context).graph;
		List<Element> elements = elements(graph);
		GraphicsPanel panel = panel(elements);
		if (!graph.isRunning || elements.isEmpty() || panel == null) {
			return ToolResult.error(header(graph, elements));
		}
		Point point = resolvePoint(new JSONObject().put("target", arguments.getString("target")), elements, panel);
		if (!(point.display instanceof CanvasDisplay canvas) || canvas.canvas == null) {
			return ToolResult.error("Target a live UiCanvas from ui_snapshot.");
		}
		ensureNotCancelled(context);
		Map<Integer, Character> held = new LinkedHashMap<>();
		List<BufferedImage> frames = new ArrayList<>();
		StringBuilder out = new StringBuilder("UiCanvas ").append(point.element.ref);
		boolean capture = arguments.optBoolean("screenshots", true);
		boolean simulate = steps.stream().anyMatch(step -> step.controllers != null);
		canvas.getInputSource().setFeedbackBlocked(true);
		try {
			if (!canvas.isFocused()) {
				clickAt(panel, point, MouseEvent.BUTTON1, false);
			}
			for (int i = 0; i <= steps.size(); i++) {
				ensureNotCancelled(context);
				if (!graph.isRunning || canvas.isDestroyed() || !canvas.acceptsInput()) {
					return ToolResult.error("Canvas stopped or lost keyboard focus. Check ui_snapshot.");
				}
				out.append("\n").append(i == 0 ? "Before" : "After " + arguments.getJSONArray("steps").get(i - 1));
				if (capture) {
					frames.add(capturePanel(panel, point.element.screen));
				}
				Object state = graph.globalStorage.get("playtest");
				if (state != null) {
					out.append(" playtest=").append(truncate(oneLine(state.toString()), 500));
				}
				if (i == steps.size()) {
					break;
				}
				Step step = steps.get(i);
				if (simulate) canvas.getInputSource().simulate(step.controllers == null ? List.of() : step.controllers);
				changeKeys(canvas, held, step.keys);
				long end = System.nanoTime() + step.ms * 1_000_000L;
				while (System.nanoTime() < end && graph.isRunning && !canvas.isDestroyed() && canvas.acceptsInput()) {
					ensureNotCancelled(context);
					Thread.sleep(Math.clamp((end - System.nanoTime()) / 1_000_000L, 1, FRAME_MS));
				}
			}
		} finally {
			try {
				if (simulate) canvas.getInputSource().simulate(null);
				changeKeys(canvas, held, Map.of());
			} finally {
				if (graph.isRunning && !canvas.isDestroyed()) canvas.getInputSource().setFeedbackBlocked(false);
			}
		}
		List<String> errors = NeuMcpTools.collectErrors(graph);
		out.append(errors.isEmpty() ? "\nNo node errors." : "\n" + String.join("\n", errors));
		List<ToolResult.Image> images = new ArrayList<>();
		for (BufferedImage frame : frames) {
			images.add(NeuMcpTools.ValueRenderer.encode(frame));
		}
		return ToolResult.images(out.toString(), images, !errors.isEmpty());
	}

	/** Target only this canvas. Release directly even after a focus change, which filters normal key events. */
	private static void changeKeys(CanvasDisplay canvas, Map<Integer, Character> held, Map<Integer, Character> next)
			throws Exception {
		onEdt(() -> {
			for (int code : new ArrayList<>(held.keySet())) {
				if (!next.containsKey(code)) {
					KeyEvent event = new KeyEvent(canvas.graphicsPanel, KeyEvent.KEY_RELEASED,
							System.currentTimeMillis(), 0, code, held.remove(code));
					if (canvas.isFocused()) canvas.keyReleased(event);
					else if (canvas.canvas != null && !canvas.isDestroyed()) canvas.canvas.keyUp(event);
				}
			}
			for (var key : next.entrySet()) {
				if (!canvas.acceptsInput() || canvas.isDestroyed()) {
					throw new IllegalStateException("Canvas lost focus.");
				}
				if (held.putIfAbsent(key.getKey(), key.getValue()) == null) {
					canvas.keyPressed(new KeyEvent(canvas.graphicsPanel, KeyEvent.KEY_PRESSED,
							System.currentTimeMillis(), 0, key.getKey(), key.getValue()));
				}
			}
			return null;
		});
	}

	private ToolResult scroll(JSONObject arguments, CallContext context) throws Exception {
		NeuGraph graph = requireGraph(context);
		int amount = arguments.optInt("amount", 3);
		return act(graph, arguments, context, (elements, panel) -> {
			Point point = resolvePoint(arguments, elements, panel);
			InputController input = panel.getInputController();
			try {
				String hover = hoverAt(panel, point);
				int step = amount < 0 ? -1 : 1;
				for (int i = 0; i < Math.abs(amount); i++) {
					onEdt(() -> {
						java.awt.Point origin = origin(panel);
						MouseWheelEvent event = new MouseWheelEvent(panel, MouseEvent.MOUSE_WHEEL,
								System.currentTimeMillis(), 0, point.ix(), point.iy(), origin.x + point.ix(),
								origin.y + point.iy(), 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, step);
						for (MouseWheelListener listener : panel.getMouseWheelListeners()) {
							listener.mouseWheelMoved(event);
						}
						return null;
					});
					Thread.sleep(FRAME_MS);
				}
				return "Scrolled " + amount + " notch(es) at " + point.describe() + "." + hover;
			} finally {
				input.setManualMouseMode(false);
			}
		});
	}

	private ToolResult drag(JSONObject arguments, CallContext context) throws Exception {
		NeuGraph graph = requireGraph(context);
		return act(graph, arguments, context, (elements, panel) -> {
			Point from = resolvePoint(arguments, elements, panel);
			double toX;
			double toY;
			if (arguments.has("to_x") || arguments.has("to_y")) {
				toX = arguments.optDouble("to_x", from.x);
				toY = arguments.optDouble("to_y", from.y);
			} else if (arguments.has("dx") || arguments.has("dy")) {
				toX = from.x + arguments.optDouble("dx", 0);
				toY = from.y + arguments.optDouble("dy", 0);
			} else {
				throw new IllegalArgumentException("Give the end point as to_x/to_y or the distance as dx/dy.");
			}
			Point to = new Point(toX, toY, null, null);
			InputController input = panel.getInputController();
			try {
				String hover = hoverAt(panel, from);
				mouse(panel, MouseEvent.MOUSE_PRESSED, from, MouseEvent.BUTTON1, 1);
				int steps = 12;
				for (int i = 1; i <= steps; i++) {
					double x = from.x + (to.x - from.x) * i / steps;
					double y = from.y + (to.y - from.y) * i / steps;
					Point step = new Point(x, y, null, null);
					onEdt(() -> {
						input.setManualMousePosition((float) x, (float) y);
						java.awt.Point origin = origin(panel);
						MouseEvent event = new MouseEvent(panel, MouseEvent.MOUSE_DRAGGED, System.currentTimeMillis(),
								InputEvent.BUTTON1_DOWN_MASK, step.ix(), step.iy(), origin.x + step.ix(),
								origin.y + step.iy(), 0, false, MouseEvent.BUTTON1);
						for (MouseMotionListener listener : panel.getMouseMotionListeners()) {
							listener.mouseDragged(event);
						}
						return null;
					});
					Thread.sleep(FRAME_MS);
				}
				Thread.sleep(FRAME_MS * 2);
				mouse(panel, MouseEvent.MOUSE_RELEASED, to, MouseEvent.BUTTON1, 1);
				return "Dragged from " + from.describe() + " to " + to.describe() + "." + hover;
			} finally {
				input.setManualMouseMode(false);
			}
		});
	}

	// ------------------------------------------------------------------
	// Acting and reporting
	// ------------------------------------------------------------------

	private interface Action {
		String run(List<Element> elements, GraphicsPanel panel) throws Exception;
	}

	/** Runs an action, waits for the graph to settle, and reports what changed. */
	private ToolResult act(NeuGraph graph, JSONObject arguments, CallContext context, Action action)
			throws Exception {
		ensureNotCancelled(context);
		Graph loom = graph.graph;
		List<Element> before = elements(loom);
		GraphicsPanel panel = panel(before);
		if (before.isEmpty() || panel == null) {
			return ToolResult.error(header(loom, before).trim());
		}
		List<String> errorsBefore = NeuMcpTools.collectErrors(loom);

		String done;
		try {
			done = action.run(before, panel);
		} catch (IllegalArgumentException e) {
			return ToolResult.error(e.getMessage() + "\n\n" + header(loom, before)
					+ before.stream().map(Element::line).reduce("", (a, b) -> a + b + "\n"));
		}

		int waitSeconds = Math.max(0, Math.min(MAX_WAIT_SECONDS, arguments.optInt("wait_seconds",
				DEFAULT_WAIT_SECONDS)));
		Thread.sleep(250);
		boolean quiet = NeuMcpTools.waitForQuiet(loom, 600, waitSeconds * 1000L, () -> isCancelled(context));
		Thread.sleep(FRAME_MS * 2);

		List<Element> after = elements(loom);
		StringBuilder out = new StringBuilder(done).append('\n');
		if (!quiet) {
			out.append("The graph was still busy after ").append(waitSeconds)
					.append("s; call ui_snapshot later to see the final state.\n");
		}
		if (!loom.isRunning) {
			out.append("The graph is not running any more, so components may no longer react.\n");
		}
		String changes = diff(before, after);
		out.append(changes.isEmpty() ? "No component changed.\n" : "Changes:\n" + changes);
		List<String> errors = NeuMcpTools.collectErrors(loom);
		errors.removeAll(errorsBefore);
		if (!errors.isEmpty()) {
			out.append("New node errors:\n");
			errors.forEach(error -> out.append("  - ").append(error).append('\n'));
		}
		if (arguments.optBoolean("screenshot", false)) {
			GraphicsPanel shotPanel = panel(after) != null ? panel(after) : panel;
			Shot shot = screenshot(shotPanel, after, true, false);
			out.append('\n').append(shot.caption());
			return ToolResult.image(out.toString().trim(), shot.png(), "image/png");
		}
		return ToolResult.ok(out.toString().trim());
	}

	private static String diff(List<Element> before, List<Element> after) {
		Map<String, Element> old = new LinkedHashMap<>();
		before.forEach(element -> old.put(element.ref, element));
		StringBuilder out = new StringBuilder();
		for (Element element : after) {
			Element previous = old.remove(element.ref);
			if (previous == null) {
				out.append("  + ").append(element.line()).append('\n');
			} else if (!previous.state().equals(element.state())) {
				out.append("  ~ ").append(element.line()).append('\n');
			}
		}
		old.values().forEach(element -> out.append("  - removed ").append(element.ref).append(' ')
				.append(element.type).append('\n'));
		return out.toString();
	}

	private static String header(Graph graph, List<Element> elements) {
		StringBuilder out = new StringBuilder();
		out.append("Graph is ").append(graph.isRunning ? "running" : "not running").append(". ");
		if (elements.isEmpty()) {
			out.append(graph.isRunning
					? "It has not created any UI yet; wait a moment and call ui_snapshot again."
					: "It has no live UI. Start it with run_graph and keep_running=true, then call ui_snapshot.");
			return out.append('\n').toString();
		}
		out.append(elements.size()).append(" UI component(s). Bounds are canvas points [x,y wxh]; "
				+ "indentation shows nesting.\n");
		return out.toString();
	}

	private static String focusNote() {
		Display focused = Display.getFocused();
		return focused == null ? "(No component has keyboard focus; pass target to click one first.) " : "";
	}

	// ------------------------------------------------------------------
	// Input
	// ------------------------------------------------------------------

	/** Moves the virtual mouse to {@code point} and waits for the canvas to update its hover. */
	private static String hoverAt(GraphicsPanel panel, Point point) throws Exception {
		InputController input = panel.getInputController();
		onEdt(() -> {
			input.setManualMouseMode(true);
			input.setManualMousePosition((float) point.x, (float) point.y);
			java.awt.Point origin = origin(panel);
			MouseEvent event = new MouseEvent(panel, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0,
					point.ix(), point.iy(), origin.x + point.ix(), origin.y + point.iy(), 0, false,
					MouseEvent.NOBUTTON);
			for (MouseMotionListener listener : panel.getMouseMotionListeners()) {
				listener.mouseMoved(event);
			}
			return null;
		});
		long deadline = System.currentTimeMillis() + HOVER_WAIT_MS;
		Display hovered = null;
		while (System.currentTimeMillis() < deadline) {
			Thread.sleep(FRAME_MS);
			hovered = Display.getHovered();
			if (point.display != null && hovered != null && within(hovered, point.display)) {
				return "";
			}
		}
		if (point.display == null) {
			return hovered == null ? "" : " The pointer is over " + hovered.getClass().getSimpleName() + ".";
		}
		if (hovered == null) {
			return " Warning: the target did not register the pointer (hidden, off screen, or not hoverable), so "
					+ "the action may have had no effect.";
		}
		throw new IllegalArgumentException("Did not act: " + point.describe() + " is covered by "
				+ hovered.getClass().getSimpleName() + " at that spot. Move what covers it (for example drag a "
				+ "UiWindow by its title bar), or act on canvas x/y instead.");
	}

	private static String clickAt(GraphicsPanel panel, Point point, int button, boolean doubleClick)
			throws Exception {
		InputController input = panel.getInputController();
		try {
			String hover = hoverAt(panel, point);
			for (int count = 1; count <= (doubleClick ? 2 : 1); count++) {
				mouse(panel, MouseEvent.MOUSE_PRESSED, point, button, count);
				Thread.sleep(FRAME_MS * 2);
				mouse(panel, MouseEvent.MOUSE_RELEASED, point, button, count);
				mouse(panel, MouseEvent.MOUSE_CLICKED, point, button, count);
				Thread.sleep(FRAME_MS * 2);
			}
			return hover;
		} finally {
			input.setManualMouseMode(false);
		}
	}

	private static void mouse(GraphicsPanel panel, int id, Point point, int button, int clickCount)
			throws Exception {
		int mask = switch (button) {
		case MouseEvent.BUTTON2 -> InputEvent.BUTTON2_DOWN_MASK;
		case MouseEvent.BUTTON3 -> InputEvent.BUTTON3_DOWN_MASK;
		default -> InputEvent.BUTTON1_DOWN_MASK;
		};
		onEdt(() -> {
			java.awt.Point origin = origin(panel);
			MouseEvent event = new MouseEvent(panel, id, System.currentTimeMillis(),
					id == MouseEvent.MOUSE_PRESSED ? mask : 0, point.ix(), point.iy(), origin.x + point.ix(),
					origin.y + point.iy(), clickCount, button == MouseEvent.BUTTON3, button);
			for (MouseListener listener : panel.getMouseListeners()) {
				switch (id) {
				case MouseEvent.MOUSE_PRESSED -> listener.mousePressed(event);
				case MouseEvent.MOUSE_RELEASED -> listener.mouseReleased(event);
				default -> listener.mouseClicked(event);
				}
			}
			return null;
		});
	}

	/** The canvas's top-left on screen, or 0,0 when it is not showing (events need absolute coordinates). */
	private static java.awt.Point origin(GraphicsPanel panel) {
		try {
			return panel.isShowing() ? panel.getLocationOnScreen() : new java.awt.Point();
		} catch (RuntimeException e) {
			return new java.awt.Point();
		}
	}

	/** Presses and releases one key, sending a typed event for printable characters. */
	private static void key(GraphicsPanel panel, int code, char c, int modifiers) throws Exception {
		onEdt(() -> {
			long now = System.currentTimeMillis();
			KeyListener[] listeners = panel.getKeyListeners();
			KeyEvent pressed = new KeyEvent(panel, KeyEvent.KEY_PRESSED, now, modifiers, code, c);
			for (KeyListener listener : listeners) {
				listener.keyPressed(pressed);
			}
			if (c != KeyEvent.CHAR_UNDEFINED) {
				KeyEvent typed = new KeyEvent(panel, KeyEvent.KEY_TYPED, now, modifiers, KeyEvent.VK_UNDEFINED, c);
				for (KeyListener listener : listeners) {
					listener.keyTyped(typed);
				}
			}
			KeyEvent released = new KeyEvent(panel, KeyEvent.KEY_RELEASED, now, modifiers, code, c);
			for (KeyListener listener : listeners) {
				listener.keyReleased(released);
			}
			return null;
		});
		Thread.sleep(8);
	}

	/** {keyCode, keyChar} for a key name, or null. */
	static int[] keyCode(String name) {
		String key = name.trim();
		if (key.length() == 1) {
			char c = key.charAt(0);
			int code = KeyEvent.getExtendedKeyCodeForChar(c);
			return new int[] { code, c };
		}
		String lower = key.toLowerCase(Locale.ROOT);
		if (lower.matches("f([1-9]|1[0-2])")) {
			return new int[] { KeyEvent.VK_F1 + Integer.parseInt(lower.substring(1)) - 1, KeyEvent.CHAR_UNDEFINED };
		}
		return switch (lower) {
		case "enter", "return" -> new int[] { KeyEvent.VK_ENTER, '\n' };
		case "tab" -> new int[] { KeyEvent.VK_TAB, '\t' };
		case "escape", "esc" -> new int[] { KeyEvent.VK_ESCAPE, 27 };
		case "backspace" -> new int[] { KeyEvent.VK_BACK_SPACE, '\b' };
		case "delete", "del" -> new int[] { KeyEvent.VK_DELETE, 127 };
		case "space" -> new int[] { KeyEvent.VK_SPACE, ' ' };
		case "up", "arrowup" -> new int[] { KeyEvent.VK_UP, KeyEvent.CHAR_UNDEFINED };
		case "down", "arrowdown" -> new int[] { KeyEvent.VK_DOWN, KeyEvent.CHAR_UNDEFINED };
		case "left", "arrowleft" -> new int[] { KeyEvent.VK_LEFT, KeyEvent.CHAR_UNDEFINED };
		case "right", "arrowright" -> new int[] { KeyEvent.VK_RIGHT, KeyEvent.CHAR_UNDEFINED };
		case "home" -> new int[] { KeyEvent.VK_HOME, KeyEvent.CHAR_UNDEFINED };
		case "end" -> new int[] { KeyEvent.VK_END, KeyEvent.CHAR_UNDEFINED };
		case "pageup" -> new int[] { KeyEvent.VK_PAGE_UP, KeyEvent.CHAR_UNDEFINED };
		case "pagedown" -> new int[] { KeyEvent.VK_PAGE_DOWN, KeyEvent.CHAR_UNDEFINED };
		default -> null;
		};
	}

	private static <T> T onEdt(Callable<T> task) throws Exception {
		if (SwingUtilities.isEventDispatchThread()) {
			return task.call();
		}
		AtomicReference<T> result = new AtomicReference<>();
		AtomicReference<Exception> failure = new AtomicReference<>();
		SwingUtilities.invokeAndWait(() -> {
			try {
				result.set(task.call());
			} catch (Exception e) {
				failure.set(e);
			}
		});
		if (failure.get() != null) {
			throw failure.get();
		}
		return result.get();
	}

	// ------------------------------------------------------------------
	// Finding components
	// ------------------------------------------------------------------

	/** A point on the canvas, and the component it was resolved from (if any). */
	private record Point(double x, double y, Display display, Element element) {
		int ix() {
			return (int) Math.round(x);
		}

		int iy() {
			return (int) Math.round(y);
		}

		String describe() {
			String at = "(" + ix() + ", " + iy() + ")";
			return element == null ? "canvas point " + at : element.ref + " " + element.type
					+ (element.text.isEmpty() ? "" : " '" + truncate(element.text, 40) + "'") + " at " + at;
		}
	}

	private static Point resolvePoint(JSONObject arguments, List<Element> elements, GraphicsPanel panel) {
		String target = arguments.optString("target", "").trim();
		boolean hasXY = arguments.has("x") && arguments.has("y");
		if (target.isEmpty()) {
			if (!hasXY) {
				throw new IllegalArgumentException("Give a target ref or both x and y.");
			}
			return new Point(arguments.getDouble("x"), arguments.getDouble("y"), null, null);
		}
		Element element = elements.stream().filter(e -> e.ref.equalsIgnoreCase(target)).findFirst().orElse(null);
		if (element == null) {
			throw new IllegalArgumentException("No UI component with ref '" + target + "'.");
		}
		Rectangle r = element.screen;
		if (arguments.optBoolean("offset", false) && hasXY) {
			return new Point(r.x + arguments.getDouble("x"), r.y + arguments.getDouble("y"), element.display,
					element);
		}
		if (!element.display.isEffectivelyVisible()) {
			throw new IllegalArgumentException("Component " + target + " is hidden.");
		}
		if (r.width <= 0 || r.height <= 0) {
			throw new IllegalArgumentException("Component " + target + " has no size yet.");
		}
		Rectangle canvas = new Rectangle(0, 0, panel.getWidth(), panel.getHeight());
		Rectangle visible = r.intersection(canvas);
		if (visible.isEmpty()) {
			throw new IllegalArgumentException("Component " + target + " at " + bounds(r) + " is outside the "
					+ "visible canvas (" + panel.getWidth() + "x" + panel.getHeight() + ").");
		}
		return new Point(visible.getCenterX(), visible.getCenterY(), element.display, element);
	}

	/** One live component, captured at a moment in time. */
	static final class Element {
		final String ref;
		final String type;
		final String text;
		final String value;
		final Display display;
		final Rectangle screen;
		final int depth;
		final List<String> flags = new ArrayList<>();

		Element(String ref, String type, String text, String value, Display display, Rectangle screen, int depth) {
			this.ref = ref;
			this.type = type;
			this.text = text;
			this.value = value;
			this.display = display;
			this.screen = screen;
			this.depth = depth;
		}

		/** Everything an action can change, for diffing. */
		String state() {
			return text + "|" + value + "|" + flags + "|" + bounds(screen);
		}

		String line() {
			StringBuilder out = new StringBuilder("  ".repeat(depth)).append('[').append(ref).append("] ")
					.append(type);
			if (!text.isEmpty()) {
				out.append(" \"").append(truncate(text, MAX_TEXT_CHARS)).append('"');
			}
			if (!value.isEmpty() && !value.equals(text)) {
				out.append(" value=").append(truncate(value, MAX_TEXT_CHARS));
			}
			out.append(' ').append(bounds(screen));
			if (!flags.isEmpty()) {
				out.append(" (").append(String.join(", ", flags)).append(')');
			}
			return out.toString();
		}
	}

	/** The graph's live components, parents before their children. */
	static List<Element> elements(Graph graph) {
		Map<Display, Node> owners = new IdentityHashMap<>();
		List<Display> roots = new ArrayList<>();
		for (Node node : new ArrayList<>(graph.getNodeList())) {
			if (node instanceof BaseUINode ui && ui.getUIOutput() != null && !ui.getUIOutput().isDestroyed()) {
				owners.put(ui.getUIOutput(), node);
			}
		}
		List<Display> all = new ArrayList<>(owners.keySet());
		for (Display display : new ArrayList<>(graph.createdDisplays)) {
			if (display != null && !display.isDestroyed() && !owners.containsKey(display) && !all.contains(display)
					&& !(display instanceof SpaceDisplay)) {
				all.add(display);
			}
		}
		// Popups such as dropdown lists are tethered to a component but belong to no node.
		GraphicsPanel panel = all.stream().map(d -> d.graphicsPanel).filter(p -> p != null).findFirst()
				.orElse(UiCameraNode.GRAPHICS_PANEL);
		if (panel != null) {
			for (Display display : panelDisplays(panel)) {
				if (display == null || display.isDestroyed() || all.contains(display)
						|| display instanceof ContainerDisplay || display instanceof SpaceDisplay
						|| display.getTether() == null) {
					continue;
				}
				for (Display d = display.getTether(); d != null; d = d.getTether()) {
					if (all.contains(d)) {
						all.add(display);
						break;
					}
				}
			}
		}
		for (Display display : all) {
			if (parentIn(display, all) == null) {
				roots.add(display);
			}
		}
		roots.sort((a, b) -> Float.compare(a.getBounds().position.y, b.getBounds().position.y));

		Map<Display, String> refs = new IdentityHashMap<>();
		int[] next = { 0 };
		List<Element> out = new ArrayList<>();
		for (Display root : roots) {
			addTree(root, 0, all, owners, refs, next, out);
		}
		return out;
	}

	private static void addTree(Display display, int depth, List<Display> all, Map<Display, Node> owners,
			Map<Display, String> refs, int[] next, List<Element> out) {
		if (refs.containsKey(display)) {
			return;
		}
		Node node = owners.get(display);
		String ref = node != null ? String.valueOf(node.getID()) : "d" + next[0]++;
		refs.put(display, ref);
		out.add(describe(display, node, ref, depth));
		List<Display> children = new ArrayList<>();
		for (Display other : all) {
			if (other != display && parentIn(other, all) == display) {
				children.add(other);
			}
		}
		if (display instanceof ContainerDisplay container && container.getChildren() != null) {
			List<Display> ordered = new ArrayList<>();
			collectOrdered(container, children, ordered);
			children.removeAll(ordered);
			ordered.addAll(children);
			children = ordered;
		}
		for (Display child : children) {
			addTree(child, depth + 1, all, owners, refs, next, out);
		}
	}

	/** Children of {@code container} in layout order, looking through wrapper rows that are not in the list. */
	private static void collectOrdered(ContainerDisplay container, List<Display> wanted, List<Display> out) {
		for (Display child : new ArrayList<>(container.getChildren())) {
			if (wanted.contains(child)) {
				out.add(child);
			} else if (child instanceof ContainerDisplay nested && nested.getChildren() != null) {
				collectOrdered(nested, wanted, out);
			}
		}
	}

	/** Nearest ancestor (through tethers) that is in {@code all}. */
	private static Display parentIn(Display display, List<Display> all) {
		int depth = 0;
		for (Display d = display.getTether(); d != null && depth++ < 64; d = d.getTether()) {
			if (all.contains(d)) {
				return d;
			}
		}
		return null;
	}

	private static Element describe(Display display, Node node, String ref, int depth) {
		String type = node != null ? nodeType(node) : display.getClass().getSimpleName();
		String text = "";
		if (node != null) {
			for (String label : List.of("text", "title", "label", "placeholder")) {
				Attribute attribute = node.getAttribute(label);
				if (attribute != null && attribute.isInput() && attribute.getValue() != null
						&& !attribute.getValue().toString().isBlank()) {
					text = attribute.getValue().toString();
					break;
				}
			}
		}
		String live = liveText(display);
		if (!live.isBlank()) {
			text = live;
		}
		String value = "";
		if (display instanceof ValuableDisplay valuable) {
			try {
				Object v = valuable.getValue();
				value = v == null ? "" : v.toString();
			} catch (RuntimeException e) {
				value = "";
			}
		}
		Element element = new Element(ref, type, oneLine(text), oneLine(value), display, screenBounds(display), depth);
		if (!display.isEnabled()) {
			element.flags.add("disabled");
		}
		if (!display.isEffectivelyVisible()) {
			element.flags.add("hidden");
		}
		if (display.isFocused()) {
			element.flags.add("focused");
		}
		GraphicsPanel panel = display.graphicsPanel;
		if (panel != null && element.flags.indexOf("hidden") < 0 && !element.screen
				.intersects(new Rectangle(0, 0, panel.getWidth(), panel.getHeight()))) {
			element.flags.add("off screen");
		}
		return element;
	}

	private static String nodeType(Node node) {
		String name = node.getClass().getSimpleName();
		if (name.endsWith("Node")) {
			name = name.substring(0, name.length() - 4);
		}
		return name;
	}

	/** What the component currently shows, from a getText/getTitle/getLabel method or text field. */
	private static String liveText(Display display) {
		for (String name : List.of("getText", "getTitle", "getLabel")) {
			try {
				Method method = display.getClass().getMethod(name);
				if (method.getParameterCount() == 0) {
					Object result = method.invoke(display);
					if (result instanceof CharSequence s && !s.toString().isBlank()) {
						return s.toString();
					}
				}
			} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
				// Try the next way.
			}
		}
		for (Class<?> type = display.getClass(); type != null && type != Display.class; type = type
				.getSuperclass()) {
			for (String name : List.of("text", "title", "label")) {
				try {
					Field field = type.getDeclaredField(name);
					field.setAccessible(true);
					Object result = field.get(display);
					if (result instanceof CharSequence s && !s.toString().isBlank()) {
						return s.toString();
					}
				} catch (ReflectiveOperationException | RuntimeException e) {
					// Try the next way.
				}
			}
		}
		return "";
	}

	/** The component's bounds in canvas points (the coordinates mouse events use). */
	static Rectangle screenBounds(Display display) {
		var box = display.getBounds();
		Camera camera = display.getCamera();
		if (box == null || box.position == null || box.size == null) {
			return new Rectangle();
		}
		if (camera == null) {
			return new Rectangle(Math.round(box.position.x), Math.round(box.position.y), Math.round(box.size.x),
					Math.round(box.size.y));
		}
		float zoom = camera.zoom == 0 ? 1 : camera.zoom;
		float width = camera.size.x;
		float height = camera.size.y;
		if ((width == 0 || height == 0) && display.graphicsPanel != null) {
			width = display.graphicsPanel.getWidth();
			height = display.graphicsPanel.getHeight();
		}
		float x = (box.position.x - camera.x) * zoom + width / 2f;
		float y = (box.position.y - camera.y) * zoom + height / 2f;
		return new Rectangle(Math.round(x), Math.round(y), Math.round(box.size.x * zoom),
				Math.round(box.size.y * zoom));
	}

	private static boolean within(Display hovered, Display target) {
		int depth = 0;
		for (Display d = hovered; d != null && depth++ < 64; d = d.getTether()) {
			if (d == target) {
				return true;
			}
		}
		// The target may sit inside the hovered display (e.g. a label drawn inside a button).
		depth = 0;
		for (Display d = target; d != null && depth++ < 64; d = d.getTether()) {
			if (d == hovered) {
				return !(hovered instanceof ContainerDisplay);
			}
		}
		return false;
	}

	private static List<Display> panelDisplays(GraphicsPanel panel) {
		var displays = panel.getDisplays();
		if (displays instanceof GraphicsPanel.DisplayList list) {
			return Arrays.asList(list.snapshot());
		}
		synchronized (displays) {
			return new ArrayList<>(displays);
		}
	}

	private static GraphicsPanel panel(List<Element> elements) {
		for (Element element : elements) {
			if (element.display.graphicsPanel != null) {
				return element.display.graphicsPanel;
			}
		}
		return UiCameraNode.GRAPHICS_PANEL;
	}

	// ------------------------------------------------------------------
	// Screenshots
	// ------------------------------------------------------------------

	/** Paint only the requested area. Encode after releasing keys so compression does not extend a hold. */
	private static BufferedImage capturePanel(GraphicsPanel panel, Rectangle area) throws Exception {
		Rectangle crop = area.intersection(new Rectangle(0, 0, panel.getWidth(), panel.getHeight()));
		return onEdt(() -> paintCrop(panel, crop));
	}

	/** Called on the event thread with the visible part of the target. */
	private static BufferedImage paintCrop(GraphicsPanel panel, Rectangle crop) {
		if (crop.isEmpty()) throw new IllegalArgumentException("Canvas is outside the visible area.");
		BufferedImage image = new BufferedImage(crop.width, crop.height, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = image.createGraphics();
		try {
			g.translate(-crop.x, -crop.y);
			panel.paint(g);
		} finally {
			g.dispose();
		}
		return image;
	}

	private record Shot(byte[] png, String caption) {
	}

	private static Shot screenshot(GraphicsPanel panel, List<Element> elements, boolean annotate, boolean full)
			throws Exception {
		return screenshot(panel, elements, annotate, full, null);
	}

	/** @param only capture just these canvas bounds (one window), or null for the UI area or whole canvas */
	private static Shot screenshot(GraphicsPanel panel, List<Element> elements, boolean annotate, boolean full,
			Rectangle only) throws Exception {
		int width = Math.max(1, panel.getWidth());
		int height = Math.max(1, panel.getHeight());
		Rectangle canvas = new Rectangle(0, 0, width, height);
		Rectangle area = null;
		if (only != null) {
			area = only.intersection(canvas);
			if (area.isEmpty()) {
				throw new IllegalArgumentException("That component at " + bounds(only)
						+ " is outside the visible canvas (" + width + "x" + height + ").");
			}
		} else if (!full) {
			for (Element element : elements) {
				if (element.flags.contains("hidden") || element.screen.isEmpty()) {
					continue;
				}
				area = area == null ? new Rectangle(element.screen) : area.union(element.screen);
			}
		}
		area = only != null ? area : area == null ? canvas
				: new Rectangle(area.x - SCREENSHOT_MARGIN, area.y - SCREENSHOT_MARGIN,
						area.width + SCREENSHOT_MARGIN * 2, area.height + SCREENSHOT_MARGIN * 2).intersection(canvas);
		if (area.isEmpty()) {
			area = canvas;
		}

		Rectangle crop = area;
		BufferedImage image = capturePanel(panel, crop);
		double scale = Math.min(1.0,
				(double) ResourceMcpTools.MAX_IMAGE_SIDE / Math.max(crop.width, crop.height));
		int outW = Math.max(1, (int) Math.round(crop.width * scale));
		int outH = Math.max(1, (int) Math.round(crop.height * scale));
		BufferedImage out = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.drawImage(image, 0, 0, outW, outH, null);
			if (annotate) {
				annotate(g, elements, crop, scale);
			}
		} finally {
			g.dispose();
		}
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try {
			ImageIO.write(out, "png", bytes);
		} catch (IOException e) {
			throw new IllegalStateException("Could not encode the screenshot: " + e.getMessage(), e);
		}
		String caption = String.format(Locale.ROOT,
				"Screenshot of canvas area %s%s. Image pixel (px, py) is canvas point (%d + px/%.3f, %d + py/%.3f)%s.",
				bounds(crop), only == null && (full || crop.equals(canvas)) ? " (whole canvas)" : "", crop.x, scale, crop.y, scale,
				annotate ? "; tags show each component's ref" : "");
		return new Shot(bytes.toByteArray(), caption);
	}

	private static void annotate(Graphics2D g, List<Element> elements, Rectangle crop, double scale) {
		Font font = new Font(Font.SANS_SERIF, Font.BOLD, 11);
		g.setFont(font);
		FontMetrics metrics = g.getFontMetrics();
		g.setStroke(new BasicStroke(1f));
		for (Element element : elements) {
			if (element.flags.contains("hidden") || element.screen.isEmpty()
					|| element.display instanceof ContainerDisplay && element.depth > 0) {
				continue;
			}
			int x = (int) Math.round((element.screen.x - crop.x) * scale);
			int y = (int) Math.round((element.screen.y - crop.y) * scale);
			int w = (int) Math.round(element.screen.width * scale);
			int h = (int) Math.round(element.screen.height * scale);
			g.setColor(new Color(TAG_FILL.getRed(), TAG_FILL.getGreen(), TAG_FILL.getBlue(), 150));
			g.drawRect(x, y, w, h);
			int tagW = metrics.stringWidth(element.ref) + 6;
			int tagH = metrics.getHeight();
			// Above the box when there is room, so the tag does not hide what the component shows.
			int tagY = y - tagH >= 0 ? y - tagH : y;
			g.setColor(TAG_FILL);
			g.fillRect(x, tagY, tagW, tagH);
			g.setColor(TAG_TEXT);
			g.drawString(element.ref, x + 3, tagY + metrics.getAscent());
		}
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	private NeuGraph requireGraph(CallContext context) {
		NeuGraph graph = graphs.apply(context == null ? null : context.token());
		if (graph == null || graph.graph == null) {
			throw new IllegalStateException("The graph this agent works on is no longer open in Neu.");
		}
		return graph;
	}

	private boolean isCancelled(CallContext context) {
		return cancelled != null && context != null && cancelled.test(context.token());
	}

	private void ensureNotCancelled(CallContext context) {
		if (isCancelled(context)) {
			throw new IllegalStateException("Stopped by the user.");
		}
	}

	static String bounds(Rectangle r) {
		return "[" + r.x + "," + r.y + " " + r.width + "x" + r.height + "]";
	}

	private static String oneLine(String text) {
		return text == null ? "" : text.replace("\r", "").replace("\n", "\\n").strip();
	}

	private static String truncate(String text, int max) {
		return text.length() <= max ? text : text.substring(0, max) + "…";
	}

	private static JSONObject schema(JSONObject properties, String... required) {
		JSONObject schema = new JSONObject().put("type", "object").put("properties", properties);
		if (required.length > 0) {
			schema.put("required", new org.json.JSONArray(required));
		}
		return schema.put("additionalProperties", false);
	}

	private static JSONObject prop(String type, String description) {
		return new JSONObject().put("type", type).put("description", description);
	}

	private static JSONObject readOnly() {
		return new JSONObject().put("readOnlyHint", true).put("openWorldHint", false);
	}

	private static JSONObject action() {
		return new JSONObject().put("readOnlyHint", false).put("destructiveHint", false)
				.put("idempotentHint", false).put("openWorldHint", true);
	}
}
