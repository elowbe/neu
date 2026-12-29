package com.jinteractive.input;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.jinteractive.input.GameInput.State;

/** Input scoped to one panel or canvas. Every consumer has its own cursor over the same samples. */
public final class InputSource {
	private final Set<Reader> readers = new HashSet<>();
	private State state = State.EMPTY;
	private String activeDevice = "keyboard";
	private int activeSlot;
	private boolean focused, simulated, sampled;
	private boolean feedbackBlocked;
	private volatile boolean playtesting;
	private List<Controller> activityBaseline = List.of();

	public synchronized Reader open() {
		Reader reader = new Reader();
		readers.add(reader);
		if (readers.size() == 1 && focused && !simulated) Controllers.subscribe(this);
		return reader;
	}

	public final class Reader implements AutoCloseable {
		private State previous = state;
		private final ArrayDeque<State> pending = new ArrayDeque<>();
		private GameInput latest;
		private long readAt;
		private boolean requestedFeedback;

		private Reader() {}

		/** One-shot graph reads may start before SDL has finished its first scan. */
		public void awaitFirstSample() throws InterruptedException {
			synchronized (InputSource.this) {
				if (focused && !simulated && !sampled) InputSource.this.wait(1000);
			}
		}

		public GameInput read() {
			synchronized (InputSource.this) {
				if (!readers.contains(this)) return GameInput.EMPTY;
				latest = new GameInput(previous, List.copyOf(pending), activeDevice, activeSlot,
						simulated ? "" : Controllers.error(), this);
				readAt = System.nanoTime();
				previous = state;
				pending.clear();
				return latest;
			}
		}

		boolean feedback(GameInput frame, Controller wheel, WheelFeedback settings) {
			synchronized (InputSource.this) {
				Controller current = state.find(wheel.slot());
				if (frame != latest || !focused || simulated || playtesting || feedbackBlocked || current == null
						|| current.id() != wheel.id() || System.nanoTime() - readAt >= WheelOutput.TIMEOUT) return false;
				if (settings == null || settings.silent()) {
					if (requestedFeedback) Controllers.stopFeedback(this, wheel.id());
					return false;
				}
				requestedFeedback = true;
				return Controllers.feedback(this, wheel.id(), settings);
			}
		}

		private void revokeFeedback() {
			latest = null;
			if (requestedFeedback) Controllers.stopFeedback(this, 0);
			requestedFeedback = false;
		}

		@Override
		public void close() {
			synchronized (InputSource.this) {
				revokeFeedback();
				readers.remove(this);
				pending.clear();
				if (readers.isEmpty()) {
					Controllers.unsubscribe(InputSource.this);
					// Panel key events may precede the next one-shot graph read.
					if (!simulated) {
						sampled = false;
						activityBaseline = List.of();
						state = new State(state.keys(), List.of());
						activeDevice = "keyboard";
						activeSlot = 0;
					}
				}
			}
		}
	}

	public synchronized void setFocused(boolean value) {
		if (focused == value) return;
		focused = value;
		if (!focused) {
			// Keep the SDL handles (and player slots and pedal calibration) until the
			// last reader closes. hardware() ignores input while we are unfocused.
			if (playtesting) {
				// Only physical devices follow focus. Keep the scripted keys and virtual devices held.
				sampled = false;
				if (!simulated) update(List.of());
			} else {
				clear();
			}
		} else if (!readers.isEmpty() && !simulated) {
			Controllers.subscribe(this);
		}
	}

	private void clear() {
		sampled = false;
		activityBaseline = List.of();
		activeDevice = "keyboard";
		activeSlot = 0;
		state = State.EMPTY;
		for (Reader reader : readers) {
			reader.revokeFeedback();
			// Drop unobserved presses on blur. Release only what the reader saw held.
			reader.pending.clear();
			if (!reader.previous.equals(State.EMPTY)) reader.pending.addLast(State.EMPTY);
		}
		notifyAll();
	}

	/** Give the playtest exclusive keyboard input without changing hardware focus. */
	public synchronized void beginPlaytest() {
		if (playtesting) throw new IllegalStateException("Canvas is already being playtested.");
		playtesting = true;
		readers.forEach(Reader::revokeFeedback);
		publish(new State(Set.of(), state.controllers()));
	}

	public boolean isPlaytesting() {
		return playtesting;
	}

	public synchronized void endPlaytest() {
		if (simulated) simulate(null);
		publish(new State(Set.of(), state.controllers()));
		playtesting = false;
	}

	public synchronized void key(int code, boolean down) {
		if (focused && !playtesting) changeKey(code, down);
	}

	public synchronized void playtestKey(int code, boolean down) {
		if (!playtesting) throw new IllegalStateException("No active playtest.");
		changeKey(code, down);
	}

	private void changeKey(int code, boolean down) {
		if (code == 0 || state.keys().contains(code) == down) return;
		Set<Integer> keys = new HashSet<>(state.keys());
		if (down) {
			keys.add(code);
			activeDevice = "keyboard";
			activeSlot = 0;
			activityBaseline = state.controllers();
		} else {
			keys.remove(code);
		}
		publish(new State(Set.copyOf(keys), state.controllers()));
	}

	/** A playtest replaces hardware for this source only. A null list restores the physical devices. */
	public synchronized void simulate(List<Controller> devices) {
		if (devices != null) readers.forEach(Reader::revokeFeedback);
		simulated = devices != null;
		sampled = false;
		update(simulated ? List.copyOf(devices) : List.of());
		if (!simulated && focused && !readers.isEmpty()) Controllers.subscribe(this);
	}

	/** Stop feedback when a graph stops but its last canvas is still visible. */
	public synchronized void setFeedbackBlocked(boolean blocked) {
		feedbackBlocked = blocked;
		if (blocked) readers.forEach(Reader::revokeFeedback);
	}

	synchronized void hardware(List<Controller> devices) {
		if (!simulated && focused && !readers.isEmpty()) {
			update(devices);
			if (!sampled) {
				sampled = true;
				notifyAll();
			}
		}
	}

	private void update(List<Controller> devices) {
		if ((!focused && !playtesting) || state.controllers().equals(devices)) return;
		State next = new State(state.keys(), devices);
		if (activeSlot != 0 && (next.find(activeSlot) == null || next.find(activeSlot).id() != state.find(activeSlot).id())) {
			activeDevice = "keyboard";
			activeSlot = 0;
		}
		// Compare motion with the last meaningful sample, so slow steering still registers.
		State baseline = new State(Set.of(), activityBaseline);
		boolean moved = false;
		for (Controller device : devices) {
			Controller last = state.find(device.slot());
			Controller start = baseline.find(device.slot());
			if (last == null || last.id() != device.id()) last = Controller.absent(device.slot());
			if (start == null || start.id() != device.id()) start = Controller.absent(device.slot());
			if (!last.buttons().containsAll(device.buttons()) || moved(device, start)) {
				activeSlot = device.slot();
				activeDevice = device.type();
				moved = true;
			}
		}
		if (moved || devices.size() != activityBaseline.size()) activityBaseline = devices;
		publish(next);
	}

	private static boolean moved(Controller device, Controller start) {
		for (var axis : device.axes().entrySet()) {
			String name = axis.getKey();
			// A mapped trigger or pedal can idle at either end of its *raw* axis.
			boolean raw = name.startsWith("axis");
			if (raw && (!start.connected() || !device.type().equals("joystick"))) continue;
			double value = axis.getValue();
			double limit = name.startsWith("left") || name.startsWith("right") ? .18 : .06;
			if (Math.abs(value) > limit && Math.abs(value - start.axes().getOrDefault(name, 0d)) > .06)
				return true;
		}
		return false;
	}

	private void publish(State next) {
		if (next.equals(state)) return;
		state = next;
		for (Reader reader : readers) {
			// Bound history if the UI is paused or a graph consumer is slow.
			if (reader.pending.size() == 128) reader.pending.removeFirst();
			reader.pending.addLast(next);
		}
	}
}
