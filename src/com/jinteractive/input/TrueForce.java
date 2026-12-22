package com.jinteractive.input;

import java.nio.ByteBuffer;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/** Owns one high-rate USB stream. Opening, setup, playback and teardown all run off the game thread. */
final class TrueForce implements WheelOutput.Driver {
	interface Port extends AutoCloseable {
		void write(ByteBuffer packet);
		int read(ByteBuffer packet, int timeoutMs);
		@Override void close();
	}

	private record Target(double torque, WheelFeedback settings, long deadline) {}
	private final Supplier<Port> open;
	private final TrueForceReports reports = new TrueForceReports();
	private final ByteBuffer reply = ByteBuffer.allocateDirect(TrueForceReports.SIZE);
	private Thread writer;
	private volatile Target target;
	private volatile boolean stopping, ready;
	private volatile String failure;

	TrueForce(Supplier<Port> open) { this.open = open; }

	@Override public boolean ready() { return ready; }

	@Override public void update(double torque, WheelFeedback settings, long deadline) {
		if (failure != null) throw new IllegalStateException(failure);
		target = new Target(torque, settings, deadline);
		if (writer == null) writer = Thread.ofPlatform().daemon().name("Neu TRUEFORCE").start(this::run);
	}

	private boolean live() {
		return !stopping && System.nanoTime() - target.deadline < 0;
	}

	private void run() {
		try (Port port = open.get()) {
			// An active stream already owns the wheel. Do not send any commands, even stop.
			if (!live()) return;
			if (port.read(reply, 15) != 0) throw new IllegalStateException("TRUEFORCE interface is busy.");
			if (!live()) return;
			port.write(reports.setup(1));
			if (!response(port, 5, 60) || reply.get(5) != 1 || reply.get(6) != 0)
				throw new IllegalStateException("No matching TRUEFORCE query reply.");
			try {
				for (int pass = 0; pass < 2; pass++) {
					for (int step = pass == 0 ? 2 : 1; step <= 68; step++) {
						pauseUntil(System.nanoTime() + 2_000_000L);
						if (!live()) return;
						port.write(reports.setup(step));
						drain(port);
					}
				}
				// Require an actual status report before applying any force.
				if (!live()) return;
				port.write(reports.neutral());
				if (!response(port, 2, 60)) throw new IllegalStateException("No TRUEFORCE steering status.");
				ready = true;
				play(port);
			} finally {
				ready = false;
				// Zero the motor, then return the device to armed idle with the documented stop/start pair.
				try {
					port.write(reports.neutral());
				} finally {
					// Still attempt stop if the neutral write failed.
					port.write(reports.command(4));
					pauseUntil(System.nanoTime() + 2_000_000L);
					port.write(reports.command(3));
				}
			}
		} catch (RuntimeException | LinkageError e) {
			failure = e.getMessage() == null ? e.toString() : e.getMessage();
		} finally {
			if (!stopping && failure == null) failure = "TRUEFORCE stream expired. Turn feedback off and back on.";
		}
	}

	private void play(Port port) {
		long sampleClock = System.nanoTime(), lastStatus = sampleClock;
		double torque = 0;
		while (live()) {
			pauseUntil(sampleClock + 1_000_000L);
			long now = System.nanoTime();
			Target current = target;
			if (stopping || now - current.deadline >= 0) break;
			if (now - lastStatus > 100_000_000L) throw new IllegalStateException("TRUEFORCE status stopped.");
			// Advance by whole 250 µs samples. Preserve fractional time across USB writes
			// and drop any backlog over three milliseconds instead of bursting stale forces.
			long elapsed = now - sampleClock;
			int samples = Math.clamp(elapsed / 250_000L, 4, 12);
			sampleClock = elapsed > 3_000_000L ? now : sampleClock + samples * 250_000L;
			// Start gently even when the game's demand has risen during the handshake.
			double step = samples * (3d / 4000);
			torque += Math.clamp(current.torque - torque, -step, step);
			port.write(reports.stream(torque, current.settings, samples));
			if (drain(port)) lastStatus = now;
		}
	}

	private boolean response(Port port, int type, int timeoutMs) {
		long end = System.nanoTime() + timeoutMs * 1_000_000L;
		while (live() && System.nanoTime() - end < 0) {
			if (port.read(reply, 4) == TrueForceReports.SIZE && reply.get(0) == 1 && reply.get(4) == type) return true;
		}
		return false;
	}

	private boolean drain(Port port) {
		boolean status = false;
		for (int i = 0; i < 16; i++) {
			int size = port.read(reply, 0);
			if (size == 0) break;
			if (size == TrueForceReports.SIZE && reply.get(0) == 1 && reply.get(4) == 2) status = true;
		}
		return status;
	}

	private static void pauseUntil(long deadline) {
		long remaining;
		while ((remaining = deadline - System.nanoTime()) > 0) LockSupport.parkNanos(remaining);
	}

	@Override public void close() {
		stopping = true;
		if (writer != null) {
			try {
				writer.join();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}
}
