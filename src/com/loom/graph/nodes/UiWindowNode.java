package com.loom.graph.nodes;

import com.jinteractive.main.Window;
import com.jinteractive.main.WindowMode;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.gui.AppWindowDisplay;

public class UiWindowNode extends BaseUINode {
	{
		nodeDescription = "Creates a movable UI window/column with title, initial position, and minimum/maximum size constraints. "
				+ "resizable lets the user drag its edges and maximize it (in a built app: resize the OS window). "
				+ "mode sets how it opens: windowed, maximized, borderless (full screen without changing the display mode) "
				+ "or exclusive (exclusive full screen); F11 toggles full screen when fullscreen-key is on, and in Neu Escape always leaves it. "
				+ "With fill-canvas on, a UiCanvas that is the window's only content fills the whole window and follows every resize. "
				+ "Enable keep-display-awake to prevent idle display sleep while this window has focus in Neu or a built app.";
	}

	public static final String[] MODES = { "windowed", "maximized", "borderless", "exclusive" };

	private boolean chromeVisible = true;
	private Window frameHost;

	public UiWindowNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, Number.class, "min-height", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "max-height", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "min-width", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "max-width", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "title", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "x", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "y", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "resizable", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "mode", IOState.INPUT, false).setOptions((Object[]) MODES));
		addAttribute(new Attribute(this, Boolean.class, "fill-canvas", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "fullscreen-key", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "keep-display-awake", IOState.INPUT, false));
		setAttributeValue("min-height", -1);
		setAttributeValue("max-height", -1);
		setAttributeValue("min-width", -1);
		setAttributeValue("max-width", -1);
		setAttributeValue("resizable", false);
		setAttributeValue("mode", "windowed");
		setAttributeValue("fill-canvas", true);
		setAttributeValue("fullscreen-key", true);
		setAttributeValue("keep-display-awake", false);
	}

	/** Controls whether this node draws its own title bar and window controls. */
	public void setChromeVisible(boolean chromeVisible) {
		this.chromeVisible = chromeVisible;
	}

	public boolean isChromeVisible() {
		return chromeVisible;
	}

	/**
	 * Makes {@code frame} (the OS window of a built app) this window: modes and
	 * resizing then apply to the frame, and the content fills it. Call before the
	 * graph runs.
	 */
	public void setFrameHost(Window frame) {
		this.frameHost = frame;
	}

	@Override
	public void execute() {
		Number maxHeight = getAttributeValueAs("max-height", Number.class);
		Number minHeight = getAttributeValueAs("min-height", Number.class);
		Number maxWidth = getAttributeValueAs("max-width", Number.class);
		Number minWidth = getAttributeValueAs("min-width", Number.class);
		String title = getAttributeValueAs("title", String.class);
		Number x = getAttributeValueAs("x", Number.class);
		Number y = getAttributeValueAs("y", Number.class);

		AppWindowDisplay window = frameHost != null
				? new AppWindowDisplay(getGraphicsPanel(), getCamera(), title, x, y, frameHost)
				: new AppWindowDisplay(getGraphicsPanel(), getCamera(), title, x, y, chromeVisible);
		boolean chrome = chromeVisible && frameHost == null;
		window.setSizeConstraints(normalizedLimit(minWidth, chrome ? AppWindowDisplay.MIN_CHROME_WIDTH : 0),
				normalizedLimit(maxWidth, chrome ? AppWindowDisplay.MIN_CHROME_WIDTH : 0),
				normalizedLimit(minHeight, chrome ? AppWindowDisplay.HEADER_HEIGHT : 0),
				normalizedLimit(maxHeight, chrome ? AppWindowDisplay.HEADER_HEIGHT : 0));
		window.setResizable(flag("resizable", false));
		window.setFillCanvas(flag("fill-canvas", true));
		window.setFullscreenKey(flag("fullscreen-key", true));
		window.setKeepDisplayAwake(flag("keep-display-awake", false));
		Object modeValue = getAttribute("mode").getValue();
		WindowMode mode = WindowMode.parse(modeValue, null);
		if (mode == null) {
			if (modeValue != null && !String.valueOf(modeValue).isBlank()) {
				getAttribute("error").setValue("Unknown window mode '" + modeValue
						+ "'. Use windowed, maximized, borderless or exclusive. Opening windowed.");
			}
			mode = WindowMode.WINDOWED;
		}
		if (mode != WindowMode.WINDOWED) {
			window.setMode(mode);
		}
		if (getFont() != null) {
			window.font = getFont();
		}

		setUIOutput(window);
		window.setTitle(title);
		super.execute();
	}

	/** Reads a boolean option, accepting "true"/"false" text from older graphs. */
	private boolean flag(String label, boolean fallback) {
		Attribute attribute = getAttribute(label);
		Object value = attribute == null ? null : attribute.getValue();
		if (value instanceof Boolean b) {
			return b;
		}
		if (value == null || String.valueOf(value).isBlank()) {
			return fallback;
		}
		return "true".equalsIgnoreCase(String.valueOf(value).trim());
	}

	/** A size limit from the node (below zero means none), raised to what the chrome needs. */
	private static float normalizedLimit(Number value, int chromeMinimum) {
		if (value == null || value.floatValue() < 0) {
			return -1;
		}
		return Math.max(chromeMinimum, value.floatValue());
	}
}
