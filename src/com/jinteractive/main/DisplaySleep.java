package com.jinteractive.main;

import java.io.IOException;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import org.lwjgl.system.JNI;
import org.lwjgl.system.windows.Kernel32;

import com.jinteractive.gui.Settings;

/** One idle-display sleep inhibitor per panel, held only during a focused interval. */
final class DisplaySleep {
	private final BooleanSupplier focused;
	private final Runnable inhibit;
	private Thread worker;

	DisplaySleep(GraphicsPanel panel) {
		this(() -> {
			java.awt.Window host = SwingUtilities.getWindowAncestor(panel);
			return panel.gameRunning && panel.isShowing() && host != null && host.isFocused()
					&& (!(host instanceof java.awt.Frame frame) || (frame.getExtendedState() & java.awt.Frame.ICONIFIED) == 0);
		}, DisplaySleep::hold);
	}

	DisplaySleep(BooleanSupplier focused, Runnable inhibit) {
		this.focused = focused;
		this.inhibit = inhibit;
	}

	synchronized void update(boolean requested) {
		boolean active = requested && focused.getAsBoolean();
		if (active && worker == null) {
			// Windows scopes the request to a native thread. Keep process launches off the UI loop too.
			worker = Thread.ofPlatform().daemon().name("Display-Sleep-Inhibitor").start(inhibit);
		} else if (!active && worker != null) {
			worker.interrupt();
			worker = null;
		}
	}

	private static void hold() {
		try {
			if (Settings.isMac()) {
				// -w also releases the assertion if the JVM exits unexpectedly.
				runHelper("/usr/bin/caffeinate", "-d", "-w", Long.toString(ProcessHandle.current().pid()));
			} else if (Settings.isWindows()) {
				holdWindows();
			} else if (Settings.isUnix()) {
				holdLinux();
			}
		} catch (InterruptedException released) {
			Thread.currentThread().interrupt();
		} catch (IOException | RuntimeException | LinkageError unavailable) {
			System.err.println("[JInteractive] Could not keep the display awake: " + unavailable);
		}
	}

	private static void holdWindows() throws InterruptedException, IOException {
		final int ES_CONTINUOUS = 0x80000000, ES_DISPLAY_REQUIRED = 0x00000002;
		long setState = Kernel32.getLibrary().getFunctionAddress("SetThreadExecutionState");
		if (setState == 0 || JNI.callI(ES_CONTINUOUS | ES_DISPLAY_REQUIRED, setState) == 0) {
			throw new IOException("SetThreadExecutionState failed");
		}
		try {
			Thread.sleep(Long.MAX_VALUE);
		} finally {
			JNI.callI(ES_CONTINUOUS, setState);
		}
	}

	private static void holdLinux() throws InterruptedException, IOException {
		// The session helper holds its lock for the lifetime of cat. Its stdin pipe
		// closes on release or JVM exit, so the helper cannot outlive the app.
		for (String[] command : new String[][] {
				{ "gnome-session-inhibit", "--inhibit", "idle", "cat" },
				{ "kde-inhibit", "--screenSaver", "cat" },
				{ "systemd-inhibit", "--what=idle", "cat" } }) {
			try {
				runHelper(command);
			} catch (IOException unavailable) {
				// Try the next desktop's helper.
			}
		}
		throw new IOException("No working desktop idle inhibitor");
	}

	private static void runHelper(String... command) throws IOException, InterruptedException {
		if (Thread.interrupted()) throw new InterruptedException();
		Process helper = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.redirectError(ProcessBuilder.Redirect.DISCARD).start();
		try {
			helper.waitFor();
		} finally {
			helper.destroy();
		}
	}
}
