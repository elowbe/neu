package com.loom.graph;

import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.input.GameInput;
import com.jinteractive.input.InputSource;
import com.loom.graph.nodes.UiCameraNode;

/** Live input follows the graph's normal changed-value scheduling, just like UI controls. */
public abstract class BaseInputNode extends Node {
	protected static final String USAGE = " Connect UiCanvas.ui to canvas for focused, playtestable input, "
			+ "or leave it free for panel input. Live updates until the graph stops. Set live=false for one sample.";
	protected static final String SIGNAL = " Outputs signed value, down (absolute value >= threshold), pressed and "
			+ "released pulses, and pressCount. Deadzone -1 uses defaults, 0 disables filtering. "
			+ "Slot 0 accepts all controllers, 1+ selects one player.";
	private volatile Object run;

	protected BaseInputNode(Graph graph) {
		super(graph);
		nodeDescription = "Reads input for one graph, optionally scoped to a focused canvas.";
		category = "Input";
		addAttribute(new Attribute(this, Display.class, "canvas", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "live", IOState.INPUT, false, true));
		output("activeDevice", String.class);
		output("activeSlot", Integer.class);
	}

	protected final void output(String label, Class<?> type) {
		addAttribute(new Attribute(this, type, label, IOState.OUTPUT, false));
	}

	protected final void slot(int defaultSlot) {
		addAttribute(new Attribute(this, Integer.class, "slot", IOState.INPUT, false, defaultSlot));
		output("connected", Boolean.class);
	}

	protected final void signalOutputs(boolean analog) {
		if (analog) {
			addAttribute(new Attribute(this, Number.class, "deadzone", IOState.INPUT, false, -1));
			addAttribute(new Attribute(this, Number.class, "threshold", IOState.INPUT, false, .5));
		}
		output("value", Number.class);
		output("down", Boolean.class);
		output("pressed", Boolean.class);
		output("released", Boolean.class);
		output("pressCount", Integer.class);
	}

	protected final void signal(GameInput frame, String binding, int slot) {
		var reading = frame.signal(binding, slot, number("deadzone", -1), number("threshold", .5));
		setAttributeValue("value", reading.value());
		setAttributeValue("down", reading.down());
		setAttributeValue("pressed", reading.pressed());
		setAttributeValue("released", reading.released());
		presses += reading.pressCount();
		setAttributeValue("pressCount", presses);
	}

	protected final double number(String name, double fallback) {
		Number value = hasAttribute(name) ? getAttributeValueAs(name, Number.class) : null;
		return value == null ? fallback : value.doubleValue();
	}

	protected final String text(String name, String fallback) {
		String value = getAttributeValueAs(name, String.class).trim();
		return value.isEmpty() ? fallback : value;
	}

	private int presses;

	protected abstract void sample(GameInput frame);

	@Override
	public final void execute() {
		Object target = getAttribute("canvas").getValue();
		if (target != null && !(target instanceof CanvasDisplay)) {
			setAttributeValue("error", "Connect a UiCanvas ui output to canvas.");
			return;
		}
		CanvasDisplay canvas = (CanvasDisplay) target;
		InputSource source;
		if (canvas != null) {
			source = canvas.getInputSource();
		} else if (UiCameraNode.GRAPHICS_PANEL != null) {
			source = UiCameraNode.GRAPHICS_PANEL.getGameInput();
		} else {
			// A console graph can use controllers without creating a Swing window.
			source = new InputSource();
			source.setFocused(true);
		}
		Object session = run = new Object();
		boolean live = getGraph().isRunning && !"false".equalsIgnoreCase(text("live", "true"));
		presses = 0;
		try (var reader = source.open()) {
			if (!live) reader.awaitFirstSample();
			do {
				GameInput frame = reader.read();
				setAttributeValue("activeDevice", frame.getActiveDevice());
				setAttributeValue("activeSlot", frame.getActiveSlot());
				sample(frame);
				setAttributeValue("error", frame.getError());
				setAttributeValue("_sync", true);
				if (!live) break;
				Thread.sleep(20);
			} while (session == run && getGraph().isRunning && isEnabled()
					&& (canvas == null || !canvas.isDestroyed()));
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		} catch (IllegalArgumentException invalid) {
			setAttributeValue("error", invalid.getMessage());
		}
	}

	@Override public void onRemoved() { run = null; }
	@Override public void onGraphReset() { run = null; }
}
