package com.jinteractive.main;

import static org.lwjgl.system.libffi.LibFFI.*;

import java.nio.ByteBuffer;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.libffi.FFICIF;
import org.lwjgl.system.libffi.FFIType;
import org.lwjgl.system.macosx.CoreGraphics;

/** Move the cursor directly, without posting a synthetic mouse event through Robot. */
final class MacPointer {
	private static final long WARP = CoreGraphics.getLibrary().getFunctionAddress("CGWarpMouseCursorPosition");

	private MacPointer() {
	}

	static boolean move(int x, int y) {
		if (WARP == 0) {
			return false;
		}
		// Core Graphics takes a CGPoint by value. LWJGL exposes the framework but
		// has no generated binding for this function.
		try (MemoryStack stack = MemoryStack.stackPush()) {
			FFIType point = FFIType.calloc(stack).type(FFI_TYPE_STRUCT)
					.elements(stack.pointers(ffi_type_double.address(), ffi_type_double.address(), 0L));
			FFICIF call = FFICIF.malloc(stack);
			if (ffi_prep_cif(call, FFI_DEFAULT_ABI, ffi_type_sint32, stack.pointers(point)) != FFI_OK) {
				return false;
			}
			ByteBuffer result = stack.malloc(Long.BYTES);
			ffi_call(call, WARP, result, stack.pointers(stack.doubles(x, y)));
			return result.getInt(0) == 0;
		}
	}
}
