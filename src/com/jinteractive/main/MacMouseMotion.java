package com.jinteractive.main;

import static org.lwjgl.system.APIUtil.apiClosureRetP;
import static org.lwjgl.system.APIUtil.apiCreateCIF;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_pointer;
import static org.lwjgl.system.libffi.LibFFI.ffi_type_void;
import static org.lwjgl.system.macosx.DynamicLinkLoader.*;
import static org.lwjgl.system.macosx.ObjCRuntime.*;

import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;

import org.lwjgl.system.Callback;
import org.lwjgl.system.CallbackI;
import org.lwjgl.system.JNI;
import org.lwjgl.system.macosx.CoreGraphics;

/**
 * AppKit sends movement and drag deltas even when Quartz has disconnected
 * the cursor from the mouse. AWT drops those deltas and only reports the
 * (now constant) cursor position. Observe just this application's events
 * before AWT coalesces them, leaving clicks and other input alone.
 */
final class MacMouseMotion extends PointerLock.RelativeMotion {
	private static final long ASSOCIATE = CoreGraphics.getLibrary()
			.getFunctionAddress("CGAssociateMouseAndMouseCursorPosition");
	private static final long SEND = getLibrary().getFunctionAddress("objc_msgSend");
	private static final long EVENT = objc_getClass("NSEvent");
	private static final long DX = sel_getUid("deltaX"), DY = sel_getUid("deltaY");
	private static final long INSTALL = sel_getUid("addLocalMonitorForEventsMatchingMask:handler:");
	private static final long REMOVE = sel_getUid("removeMonitor:");
	// NSEventMaskMouseMoved, LeftMouseDragged, RightMouseDragged and OtherMouseDragged.
	private static final long MOTION = (1L << 5) | (1L << 6) | (1L << 7) | (1L << 27);
	private static final long MAIN_QUEUE = dlsym(RTLD_DEFAULT, "_dispatch_main_q");
	private static final long ASYNC = dlsym(RTLD_DEFAULT, "dispatch_async_f");
	private static final long GLOBAL_BLOCK = dlsym(RTLD_DEFAULT, "_NSConcreteGlobalBlock");

	// Cursor association is process-wide. Only the most recent capture may restore it.
	private static volatile MacMouseMotion current;
	private static long monitor;

	static synchronized MacMouseMotion start() {
		if (ASSOCIATE == 0 || SEND == 0 || EVENT == 0 || MAIN_QUEUE == 0 || ASYNC == 0 || GLOBAL_BLOCK == 0) {
			return null;
		}
		if (current != null) current.close();
		current = new MacMouseMotion();
		// AppKit's main queue is distinct from Swing's event thread. Never wait on it from AWT.
		JNI.invokePPPV(MAIN_QUEUE, 0, UPDATE, ASYNC);
		return current;
	}

	@Override
	void close() {
		synchronized (MacMouseMotion.class) {
			if (current == this) {
				current = null;
				if (active) JNI.invokeI(1, ASSOCIATE);
				active = false;
				JNI.invokePPPV(MAIN_QUEUE, 0, UPDATE, ASYNC);
			}
		}
	}

	private static synchronized void updateMonitor() {
		if (current != null && !current.active) {
			if (monitor == 0) {
				monitor = JNI.invokePPPPP(EVENT, INSTALL, MOTION, memAddress(BLOCK), SEND);
			}
			if (monitor != 0 && JNI.invokeI(0, ASSOCIATE) == 0) {
				current.active = true;
				return;
			}
			current = null; // Leave position-based capture running.
		}
		if (current == null && monitor != 0) {
			JNI.invokePPPV(EVENT, REMOVE, monitor, SEND);
			monitor = 0;
		}
	}

	// The two function pointers and the capture-free block live for the process,
	// so an already queued callback never references freed memory.
	private static final long UPDATE = new CallbackI() {
		private final Callback.Descriptor descriptor = new Callback.Descriptor(getClass(), MethodHandles.lookup(),
				apiCreateCIF(ffi_type_void, ffi_type_pointer));
		@Override public Callback.Descriptor getDescriptor() { return descriptor; }
		@Override public void callback(long result, long args) { updateMonitor(); }
	}.address();

	private static final long HANDLE_EVENT = new CallbackI() {
		private final Callback.Descriptor descriptor = new Callback.Descriptor(getClass(), MethodHandles.lookup(),
				apiCreateCIF(ffi_type_pointer, ffi_type_pointer, ffi_type_pointer));
		@Override public Callback.Descriptor getDescriptor() { return descriptor; }
		@Override public void callback(long result, long args) {
			long event = memGetAddress(memGetAddress(args + POINTER_SIZE));
			apiClosureRetP(result, event);
			MacMouseMotion target = current;
			if (target != null && target.active) {
				target.add(JNI.invokePPD(event, DX, SEND), JNI.invokePPD(event, DY, SEND));
			}
		}
	}.address();

	// Clang's 64-bit Block ABI: isa, flags, reserved, invoke, descriptor.
	// The descriptor (reserved, size) follows the block in the same allocation.
	private static final ByteBuffer BLOCK = memCalloc(48);
	static {
		BLOCK.putLong(0, GLOBAL_BLOCK).putInt(8, 1 << 28).putLong(16, HANDLE_EVENT)
				.putLong(24, memAddress(BLOCK) + 32).putLong(40, 32);
	}
}
