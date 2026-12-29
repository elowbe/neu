package com.jinteractive.input;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.jinteractive.math.Vector2D;

/** Immutable frame shared by tick, draw and GPU callbacks. Reading an edge never consumes it. */
public final class GameInput {
	record State(Set<Integer> keys, List<Controller> controllers) {
		static final State EMPTY = new State(Set.of(), List.of());
		Controller find(int slot) {
			for (Controller device : controllers) if (device.slot() == slot) return device;
			return null;
		}
	}

	public static final GameInput EMPTY = new GameInput(State.EMPTY, List.of(), "keyboard", 0, "", null);
	private final State before, current;
	private final List<State> changes;
	private final String activeDevice, error;
	private final int activeSlot;
	private final InputSource.Reader reader;

	GameInput(State before, List<State> changes, String activeDevice, int activeSlot, String error, InputSource.Reader reader) {
		this.before = before;
		this.changes = changes;
		this.current = changes.isEmpty() ? before : changes.getLast();
		this.activeDevice = activeDevice;
		this.activeSlot = activeSlot;
		this.error = error;
		this.reader = reader;
	}

	public String getActiveDevice() { return activeDevice; }
	public int getActiveSlot() { return activeSlot; }
	public String getError() { return error; }
	public Set<Integer> getKeys() { return current.keys; }
	public List<Controller> getControllers() { return current.controllers; }

	public Controller controller(int slot) {
		Controller device = current.find(slot);
		return device == null ? Controller.absent(slot) : device;
	}

	public boolean connected(int slot) {
		return slot == 0 ? !current.controllers.isEmpty() : current.find(slot) != null;
	}

	/** Renew the selected wheel's effect from tick. An explicit slot prevents output following a prompt change. */
	public boolean wheelFeedback(int slot, Map<String, ?> options) {
		return wheelFeedback(slot, WheelFeedback.from(options));
	}

	public boolean wheelFeedback(int slot, WheelFeedback settings) {
		if (slot <= 0) throw new IllegalArgumentException("Wheel feedback requires a positive player slot.");
		Controller wheel = current.find(slot);
		return reader != null && wheel != null && wheel.type().equals("wheel")
				&& reader.feedback(this, wheel, settings);
	}

	public void stopWheelFeedback(int slot) {
		wheelFeedback(slot, (WheelFeedback) null);
	}

	public double axis(String binding) { return axis(binding, 0); }
	public double axis(String binding, int slot) { return axis(binding, slot, -1); }

	public double axis(String binding, int slot, double deadzone) {
		validate(slot, deadzone, .5);
		return InputBinding.parse(binding).value(current, slot, deadzone);
	}

	public Vector2D vector(String x, String y) { return vector(x, y, 0, .15); }
	public Vector2D vector(String x, String y, int slot) { return vector(x, y, slot, .15); }

	/** Radial dead zone preserves stick direction. Clamp diagonals to the same speed as straight movement. */
	public Vector2D vector(String x, String y, int slot, double deadzone) {
		validate(slot, deadzone, .5);
		if (deadzone == -1) deadzone = .15;
		double dx = axis(x, slot, 0), dy = axis(y, slot, 0);
		double length = Math.hypot(dx, dy);
		if (length <= deadzone) return new Vector2D();
		double scale = (Math.min(1, length) - deadzone) / (1 - deadzone) / length;
		return new Vector2D(dx * scale, dy * scale);
	}

	public boolean down(String binding) { return down(binding, 0); }
	public boolean down(String binding, int slot) { return Math.abs(axis(binding, slot)) >= .5; }
	public boolean pressed(String binding) { return pressed(binding, 0); }
	public boolean pressed(String binding, int slot) { return signal(binding, slot, -1, .5).pressed; }
	public boolean released(String binding) { return released(binding, 0); }
	public boolean released(String binding, int slot) { return signal(binding, slot, -1, .5).released; }

	public record Signal(double value, boolean down, boolean pressed, boolean released, int pressCount) {}

	/** Walk every change since the last read so a tap between ticks can have both edges. */
	public Signal signal(String binding, int slot, double deadzone, double threshold) {
		validate(slot, deadzone, threshold);
		InputBinding action = InputBinding.parse(binding);
		double value = action.value(before, slot, deadzone);
		boolean down = Math.abs(value) >= threshold, released = false;
		int presses = 0;
		for (State state : changes) {
			value = action.value(state, slot, deadzone);
			boolean held = Math.abs(value) >= threshold;
			if (held && !down) presses++;
			released |= !held && down;
			down = held;
		}
		return new Signal(value, down, presses > 0, released, presses);
	}

	private static void validate(int slot, double deadzone, double threshold) {
		if (slot < 0 || !(deadzone == -1 || deadzone >= 0 && deadzone < 1) || !(threshold > 0 && threshold <= 1))
			throw new IllegalArgumentException("Use slot >= 0, deadzone -1 (auto) or [0,1), and threshold (0,1].");
	}
}
