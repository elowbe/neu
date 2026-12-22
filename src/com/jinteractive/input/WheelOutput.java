package com.jinteractive.input;

import java.util.function.Supplier;

/** One output owner per physical wheel. Only the controller polling thread opens and drives effects. */
final class WheelOutput implements AutoCloseable {
	static final long TIMEOUT = 120_000_000L;

	interface Driver extends AutoCloseable {
		void update(double torque, WheelFeedback settings, long deadline);
		default String mode() { return "sdl"; }
		default boolean ready() { return true; }
		@Override void close();
	}

	private final Supplier<Driver> steering, trueForce;
	private Driver driver;
	private Object owner;
	private WheelFeedback request;
	private boolean reset;
	private long deadline, lastUpdate;
	private double previousPosition, velocity, output;
	private String error = "";

	WheelOutput(Supplier<Driver> steering, Supplier<Driver> trueForce) {
		this.steering = steering;
		this.trueForce = trueForce;
	}

	String error() { return error; }

	String mode() {
		if (!error.isEmpty()) return "error";
		if (driver == null) return "off";
		if (!driver.ready()) return "starting";
		return request.trueForce() ? "trueforce" : driver.mode();
	}

	boolean request(Object source, WheelFeedback settings, long now) {
		if (owner != null && owner != source && deadline != 0 && now - deadline < 0) return false;
		if (settings == null || settings.silent()) {
			stop(source);
			return false;
		}
		if (request != null && (deadline == 0 || now - deadline >= 0
				|| settings.trueForce() != request.trueForce() || source != owner)) {
			reset = true;
			error = "";
		}
		owner = source;
		request = settings;
		deadline = now + TIMEOUT;
		if (settings.trueForce() ? trueForce == null : steering == null)
			error = settings.trueForce() ? "No matching Logitech TRUEFORCE interface." : "No steering effect available.";
		return error.isEmpty();
	}

	void stop(Object source) {
		if (owner == source) deadline = 0;
	}

	void tick(double position, long now) {
		if (request == null) return;
		if (reset) {
			release();
			reset = false;
		}
		if (deadline == 0 || now - deadline >= 0) {
			close();
			return;
		}
		if (!error.isEmpty()) return;
		try {
			if (driver == null) {
				driver = (request.trueForce() ? trueForce : steering).get();
				previousPosition = position;
			}
			// Damping opposes measured wheel movement. Filter quantization noise and
			// discard discontinuities after a stall. Limit the rate of torque buildup.
			double dt = (now - lastUpdate) * 1e-9;
			if (lastUpdate == 0 || dt <= 0 || dt > .05) {
				dt = .008;
				velocity = 0;
			} else {
				double speed = (position - previousPosition) / dt;
				velocity += (speed - velocity) * dt / (.025 + dt);
			}
			previousPosition = position;
			lastUpdate = now;
			double demand = request.torque() - request.spring() * position
					- request.damper() * Math.clamp(velocity / 4, -1, 1);
			double target = Math.clamp(demand, -1, 1) * request.gain() * (request.invert() ? -1 : 1);
			output += Math.clamp(target - output, -dt * 3, dt * 3);
			driver.update(output, request, deadline);
		} catch (RuntimeException | LinkageError failure) {
			// An unavailable driver must never take down input or retry motor setup every tick.
			error = failure.getMessage() == null ? failure.toString() : failure.getMessage();
			release();
		}
	}

	private void release() {
		if (driver != null) driver.close();
		driver = null;
		lastUpdate = 0;
		velocity = output = 0;
	}

	@Override public void close() {
		release();
		owner = null;
		request = null;
		reset = false;
		error = "";
	}
}
