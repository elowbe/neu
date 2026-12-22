package com.jinteractive.input;

import static org.lwjgl.sdl.SDLError.SDL_GetError;
import static org.lwjgl.sdl.SDLHaptic.*;

import org.lwjgl.sdl.SDL_HapticEffect;
import org.lwjgl.system.MemoryStack;

/** A single finite, renewable constant-force effect on the selected joystick's steering axis. */
final class SdlWheelEffect implements WheelOutput.Driver {
	private final long handle;
	private int effect = -1;
	private short level;
	private long lastRun;

	SdlWheelEffect(long joystick) {
		handle = SDL_OpenHapticFromJoystick(joystick);
		if (handle == 0) throw new IllegalStateException("Cannot open wheel haptics: " + SDL_GetError());
		if ((SDL_GetHapticFeatures(handle) & SDL_HAPTIC_CONSTANT) == 0) {
			SDL_CloseHaptic(handle);
			throw new IllegalStateException("This wheel driver lacks constant-force effects.");
		}
	}

	static SDL_HapticEffect constant(MemoryStack stack, short level) {
		var data = SDL_HapticEffect.calloc(stack);
		var force = data.constant().type((short) SDL_HAPTIC_CONSTANT).length(120).level(level);
		force.direction().type((byte) SDL_HAPTIC_STEERING_AXIS);
		return data;
	}

	@Override public void update(double torque, WheelFeedback settings, long deadline) {
		// Opening a driver or allocating an effect may have blocked longer than the request lifetime.
		if (System.nanoTime() - deadline >= 0) return;
		short next = (short) Math.round(torque * Short.MAX_VALUE);
		if (effect < 0 || next != level) {
			try (var stack = MemoryStack.stackPush()) {
				var data = constant(stack, next);
				if (effect < 0) {
					effect = SDL_CreateHapticEffect(handle, data);
					if (effect < 0) throw new IllegalStateException("Cannot create wheel force: " + SDL_GetError());
				} else if (!SDL_UpdateHapticEffect(handle, effect, data)) {
					throw new IllegalStateException("Cannot update wheel force: " + SDL_GetError());
				}
				level = next;
			}
		}
		long now = System.nanoTime();
		if (now - deadline >= 0) return;
		if (lastRun == 0 || now - lastRun >= 60_000_000L) {
			if (!SDL_RunHapticEffect(handle, effect, 1))
				throw new IllegalStateException("Cannot run wheel force: " + SDL_GetError());
			lastRun = now;
		}
	}

	@Override public void close() {
		if (effect >= 0) {
			SDL_StopHapticEffect(handle, effect);
			SDL_DestroyHapticEffect(handle, effect);
		}
		SDL_CloseHaptic(handle);
	}
}
