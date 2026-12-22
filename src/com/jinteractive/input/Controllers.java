package com.jinteractive.input;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/** One SDL owner for the process. No native library or worker is needed until an input reader has focus. */
final class Controllers {
	private static final Set<InputSource> listeners = new CopyOnWriteArraySet<>();
	private static Thread worker;
	private static volatile SdlControllers hardware;
	private static volatile String error = "";
	private static volatile boolean closing;

	static {
		Runtime.getRuntime().addShutdownHook(new Thread(Controllers::shutdown, "Neu stop wheel feedback"));
	}

	private Controllers() {}

	static synchronized void subscribe(InputSource listener) {
		if (closing) return;
		listeners.add(listener);
		if (worker == null) {
			worker = Thread.ofPlatform().daemon().name("Neu controller input").start(Controllers::poll);
		}
	}

	static void unsubscribe(InputSource listener) {
		listeners.remove(listener);
	}

	static String error() { return error; }

	static boolean feedback(Object owner, int id, WheelFeedback request) {
		SdlControllers current = hardware;
		return !closing && current != null && current.feedback(owner, id, request);
	}

	static void stopFeedback(Object owner, int id) {
		SdlControllers current = hardware;
		if (current != null) current.stopFeedback(owner, id);
	}

	private static void shutdown() {
		Thread running;
		synchronized (Controllers.class) {
			closing = true;
			listeners.clear();
			running = worker;
		}
		// Let the SDL owner stop effects and close handles in order before JVM teardown.
		if (running != null) {
			try {
				running.join(1000);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	static boolean rumble(int id, double low, double high, int milliseconds) {
		SdlControllers current = hardware;
		return current != null && current.rumble(id, low, high, milliseconds);
	}

	private static void poll() {
		// Keep initialization, hotplug detection (including the macOS HID run loop) and
		// teardown together. Never initialize SDL video or interfere with GLFW/AWT events.
		try {
			while (true) {
				try (SdlControllers backend = new SdlControllers()) {
					hardware = backend;
					error = "";
					while (!listeners.isEmpty()) {
						List<Controller> snapshot = backend.read();
						for (InputSource source : listeners) source.hardware(snapshot);
						Thread.sleep(8);
					}
				} catch (LinkageError | RuntimeException failure) {
					error = "Controller input unavailable: " + failure;
					for (InputSource source : listeners) source.hardware(List.of());
					// Keyboard input keeps working. Retry when the next session starts.
					while (!listeners.isEmpty()) Thread.sleep(250);
				} finally {
					hardware = null;
				}
				synchronized (Controllers.class) {
					if (listeners.isEmpty()) {
						worker = null;
						return;
					}
				}
			}
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			synchronized (Controllers.class) {
				worker = null;
			}
		}
	}
}
