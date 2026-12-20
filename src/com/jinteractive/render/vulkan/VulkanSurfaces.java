package com.jinteractive.render.vulkan;

import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.jawt.JAWTFunctions.*;
import static org.lwjgl.vulkan.EXTMetalSurface.*;
import static org.lwjgl.vulkan.KHRWin32Surface.*;
import static org.lwjgl.vulkan.KHRXlibSurface.*;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

import java.awt.Canvas;
import java.awt.Point;
import java.nio.LongBuffer;

import javax.swing.JRootPane;
import javax.swing.SwingUtilities;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.JNI;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.system.jawt.JAWT;
import org.lwjgl.system.jawt.JAWTDrawingSurface;
import org.lwjgl.system.jawt.JAWTDrawingSurfaceInfo;
import org.lwjgl.system.jawt.JAWTRectangle;
import org.lwjgl.system.jawt.JAWTWin32DrawingSurfaceInfo;
import org.lwjgl.system.jawt.JAWTX11DrawingSurfaceInfo;
import org.lwjgl.system.libffi.FFICIF;
import org.lwjgl.system.libffi.FFIType;
import org.lwjgl.system.libffi.LibFFI;
import org.lwjgl.system.macosx.ObjCRuntime;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkMetalSurfaceCreateInfoEXT;
import org.lwjgl.vulkan.VkWin32SurfaceCreateInfoKHR;
import org.lwjgl.vulkan.VkXlibSurfaceCreateInfoKHR;

/**
 * Creates Vulkan surfaces for AWT canvases through JAWT.
 * <p>
 * On macOS a {@code CAMetalLayer} is installed as the canvas's JAWT surface
 * layer. The JDK repositions that layer whenever the canvas is reshaped, so the
 * only thing kept up to date here is the layer's contents scale (Retina).
 */
final class VulkanSurfaces {

	private VulkanSurfaces() {
	}

	/** Instance extension needed for surfaces on this platform. */
	static String surfaceExtension() {
		switch (Platform.get()) {
		case MACOSX:
			return VK_EXT_METAL_SURFACE_EXTENSION_NAME;
		case WINDOWS:
			return VK_KHR_WIN32_SURFACE_EXTENSION_NAME;
		case LINUX:
		case FREEBSD:
			return VK_KHR_XLIB_SURFACE_EXTENSION_NAME;
		default:
			throw new IllegalStateException("Unsupported platform " + Platform.get());
		}
	}

	/** Result of creating a surface: the VkSurfaceKHR and (macOS) the CAMetalLayer. */
	static final class Created {
		final long surface;
		final long metalLayer;

		Created(long surface, long metalLayer) {
			this.surface = surface;
			this.metalLayer = metalLayer;
		}
	}

	static Created create(Canvas canvas, VkInstance instance, double contentScale) {
		JAWT awt = JAWT.calloc();
		try {
			// On macOS the surface is always CALayer based since JDK 9; the old
			// JAWT_MACOSX_USE_CALAYER flag is rejected.
			awt.version(JAWT_VERSION_1_7);
			if (!JAWT_GetAWT(awt)) {
				throw new IllegalStateException("JAWT_GetAWT failed");
			}
			JAWTDrawingSurface ds = JAWT_GetDrawingSurface(canvas, awt.GetDrawingSurface());
			if (ds == null) {
				throw new IllegalStateException("JAWT_GetDrawingSurface failed");
			}
			try {
				int lock = JAWT_DrawingSurface_Lock(ds, ds.Lock());
				if ((lock & JAWT_LOCK_ERROR) != 0) {
					throw new IllegalStateException("JAWT_DrawingSurface_Lock failed");
				}
				try {
					JAWTDrawingSurfaceInfo dsi = JAWT_DrawingSurface_GetDrawingSurfaceInfo(ds,
							ds.GetDrawingSurfaceInfo());
					if (dsi == null) {
						throw new IllegalStateException("JAWT_DrawingSurface_GetDrawingSurfaceInfo failed");
					}
					try {
						switch (Platform.get()) {
						case MACOSX:
							return createMac(canvas, instance, dsi, contentScale);
						case WINDOWS:
							return new Created(createWin32(instance, dsi), NULL);
						default:
							return new Created(createXlib(instance, dsi), NULL);
						}
					} finally {
						JAWT_DrawingSurface_FreeDrawingSurfaceInfo(dsi, ds.FreeDrawingSurfaceInfo());
					}
				} finally {
					JAWT_DrawingSurface_Unlock(ds, ds.Unlock());
				}
			} finally {
				JAWT_FreeDrawingSurface(ds, awt.FreeDrawingSurface());
			}
		} finally {
			awt.free();
		}
	}

	/** Detaches and releases the CAMetalLayer installed by {@link #create}. */
	static void releaseMetalLayer(Canvas canvas, long metalLayer) {
		if (metalLayer == NULL || Platform.get() != Platform.MACOSX) {
			return;
		}
		long release = ObjCRuntime.sel_getUid("release");
		JNI.invokePPP(metalLayer, release, Mac.objc_msgSend);
	}

	// ------------------------------------------------------------------
	// macOS
	// ------------------------------------------------------------------

	private static Created createMac(Canvas canvas, VkInstance instance, JAWTDrawingSurfaceInfo dsi,
			double contentScale) {
		long surfaceLayers = dsi.platformInfo();
		if (surfaceLayers == NULL) {
			throw new IllegalStateException("No JAWT surface layers");
		}
		// The Metal framework must be loaded before CAMetalLayer can be looked up.
		Mac.metal();
		long layerClass = ObjCRuntime.objc_getClass("CAMetalLayer");
		long layer = JNI.invokePPP(layerClass, ObjCRuntime.sel_getUid("layer"), Mac.objc_msgSend);
		if (layer == NULL) {
			throw new IllegalStateException("[CAMetalLayer layer] returned nil");
		}
		JNI.invokePPP(layer, ObjCRuntime.sel_getUid("retain"), Mac.objc_msgSend);
		// Opaque: the panel always paints its full background, and an opaque layer
		// lets the compositor skip blending the window behind it.
		JNI.invokePPPV(layer, ObjCRuntime.sel_getUid("setOpaque:"), 1L, Mac.objc_msgSend);
		Mac.setDouble(layer, "setContentsScale:", contentScale);

		// [surfaceLayers performSelectorOnMainThread:@selector(setLayer:) withObject:layer waitUntilDone:YES]
		JNI.invokePPPPV(surfaceLayers, ObjCRuntime.sel_getUid("performSelectorOnMainThread:withObject:waitUntilDone:"),
				ObjCRuntime.sel_getUid("setLayer:"), layer, ObjCRuntime.YES, Mac.objc_msgSend);

		// The JDK repositions the layer on every reshape, but not when the layer is
		// first installed. Place it once here, in content view coordinates (the
		// surface layers object flips y itself).
		JAWTRectangle bounds = dsi.bounds();
		int x = bounds.x(), y = bounds.y();
		JRootPane root = SwingUtilities.getRootPane(canvas);
		if (root != null) {
			Point p = SwingUtilities.convertPoint(canvas, new Point(), root);
			x = p.x;
			y = p.y;
		}
		Mac.setRect(surfaceLayers, "setBounds:", x, y, canvas.getWidth(), canvas.getHeight());
		Mac.caFlush();

		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkMetalSurfaceCreateInfoEXT ci = VkMetalSurfaceCreateInfoEXT.calloc(stack)
					.sType(VK_STRUCTURE_TYPE_METAL_SURFACE_CREATE_INFO_EXT).pLayer(PointerBuffer.create(layer, 1));
			LongBuffer pSurface = stack.mallocLong(1);
			int err = vkCreateMetalSurfaceEXT(instance, ci, null, pSurface);
			if (err != VK_SUCCESS) {
				JNI.invokePPP(layer, ObjCRuntime.sel_getUid("release"), Mac.objc_msgSend);
				throw new IllegalStateException("vkCreateMetalSurfaceEXT failed: " + VulkanContext.errorName(err));
			}
			return new Created(pSurface.get(0), layer);
		}
	}

	/**
	 * Diagnostic: the CAMetalLayer's frame converted to top-left based window
	 * content coordinates, {x, y, w, h}, or null when not on macOS.
	 */
	static double[] layerFrameInWindow(long metalLayer) {
		if (metalLayer == NULL) {
			return null;
		}
		long superlayer = JNI.invokePPP(metalLayer, ObjCRuntime.sel_getUid("superlayer"), Mac.objc_msgSend);
		double[] f = Mac.getRect(metalLayer, "frame");
		if (superlayer == NULL) {
			return f;
		}
		double[] sb = Mac.getRect(superlayer, "bounds");
		// Superlayer (the window layer) is y-up; flip to AWT's y-down.
		return new double[] { f[0], sb[3] - f[1] - f[3], f[2], f[3] };
	}

	/** Updates the Retina scale of the layer so its drawable matches the swapchain. */
	static void setContentScale(long metalLayer, double scale) {
		if (metalLayer == NULL) {
			return;
		}
		Mac.setDouble(metalLayer, "setContentsScale:", scale);
		Mac.caFlush();
	}

	/** Objective-C helpers. Calls taking floating point arguments go through libffi. */
	private static final class Mac {
		static final long objc_msgSend = ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend");
		private static SharedLibrary metal;
		private static FFIType cgRectType;
		// Referenced only through cgRectType's native pointer; must stay reachable.
		private static PointerBuffer cgRectElements;

		static synchronized void metal() {
			if (metal == null) {
				metal = org.lwjgl.system.macosx.MacOSXLibrary.create("/System/Library/Frameworks/Metal.framework");
				// Loading the framework registers its classes (CAMetalLayer lives in QuartzCore,
				// which AWT already loaded, but the Metal device classes need Metal).
				metal.getFunctionAddress("MTLCreateSystemDefaultDevice");
			}
		}

		static void caFlush() {
			JNI.invokePPP(ObjCRuntime.objc_getClass("CATransaction"), ObjCRuntime.sel_getUid("flush"), objc_msgSend);
		}

		/** {@code [obj sel:(double) value]} */
		static void setDouble(long obj, String selector, double value) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				PointerBuffer argTypes = stack.pointers(LibFFI.ffi_type_pointer, LibFFI.ffi_type_pointer,
						LibFFI.ffi_type_double);
				FFICIF cif = FFICIF.malloc(stack);
				if (LibFFI.ffi_prep_cif(cif, LibFFI.FFI_DEFAULT_ABI, LibFFI.ffi_type_void, argTypes) != LibFFI.FFI_OK) {
					throw new IllegalStateException("ffi_prep_cif failed");
				}
				PointerBuffer ptrs = stack.pointers(obj, ObjCRuntime.sel_getUid(selector));
				java.nio.DoubleBuffer d = stack.doubles(value);
				PointerBuffer args = stack.pointers(MemoryUtil.memAddress(ptrs, 0), MemoryUtil.memAddress(ptrs, 1),
						MemoryUtil.memAddress(d));
				LibFFI.ffi_call(cif, objc_msgSend, null, args);
			}
		}

		/** {@code CGRect r = [obj sel]} as {x, y, w, h}. */
		static double[] getRect(long obj, String selector) {
			setRect(0, null, 0, 0, 0, 0); // ensures cgRectType exists
			try (MemoryStack stack = MemoryStack.stackPush()) {
				PointerBuffer argTypes = stack.pointers(LibFFI.ffi_type_pointer, LibFFI.ffi_type_pointer);
				FFICIF cif = FFICIF.malloc(stack);
				if (LibFFI.ffi_prep_cif(cif, LibFFI.FFI_DEFAULT_ABI, cgRectType, argTypes) != LibFFI.FFI_OK) {
					throw new IllegalStateException("ffi_prep_cif failed");
				}
				PointerBuffer ptrs = stack.pointers(obj, ObjCRuntime.sel_getUid(selector));
				PointerBuffer args = stack.pointers(MemoryUtil.memAddress(ptrs, 0), MemoryUtil.memAddress(ptrs, 1));
				java.nio.ByteBuffer ret = stack.malloc(32);
				LibFFI.ffi_call(cif, objc_msgSend, ret, args);
				return new double[] { ret.getDouble(0), ret.getDouble(8), ret.getDouble(16), ret.getDouble(24) };
			}
		}

		/** {@code [obj sel:CGRectMake(x, y, w, h)]} with a real struct argument (correct on x86_64 too). */
		static void setRect(long obj, String selector, double x, double y, double w, double h) {
			synchronized (Mac.class) {
				if (cgRectType == null) {
					// Lives for the process; libffi computes size/alignment in prep_cif.
					PointerBuffer elements = cgRectElements = PointerBuffer.allocateDirect(5);
					for (int i = 0; i < 4; i++) {
						elements.put(i, LibFFI.ffi_type_double);
					}
					elements.put(4, NULL);
					cgRectType = FFIType.calloc().type((short) LibFFI.FFI_TYPE_STRUCT).elements(elements);
				}
			}
			if (obj == NULL) {
				return;
			}
			try (MemoryStack stack = MemoryStack.stackPush()) {
				PointerBuffer argTypes = stack.pointers(LibFFI.ffi_type_pointer, LibFFI.ffi_type_pointer, cgRectType);
				FFICIF cif = FFICIF.malloc(stack);
				if (LibFFI.ffi_prep_cif(cif, LibFFI.FFI_DEFAULT_ABI, LibFFI.ffi_type_void, argTypes) != LibFFI.FFI_OK) {
					throw new IllegalStateException("ffi_prep_cif failed");
				}
				PointerBuffer ptrs = stack.pointers(obj, ObjCRuntime.sel_getUid(selector));
				java.nio.DoubleBuffer rect = stack.doubles(x, y, w, h);
				PointerBuffer args = stack.pointers(MemoryUtil.memAddress(ptrs, 0), MemoryUtil.memAddress(ptrs, 1),
						MemoryUtil.memAddress(rect));
				LibFFI.ffi_call(cif, objc_msgSend, null, args);
			}
		}
	}

	// ------------------------------------------------------------------
	// Windows / X11
	// ------------------------------------------------------------------

	private static long createWin32(VkInstance instance, JAWTDrawingSurfaceInfo dsi) {
		JAWTWin32DrawingSurfaceInfo win = JAWTWin32DrawingSurfaceInfo.create(dsi.platformInfo());
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long hinstance = org.lwjgl.system.windows.WinBase.nGetModuleHandle(NULL, NULL);
			VkWin32SurfaceCreateInfoKHR ci = VkWin32SurfaceCreateInfoKHR.calloc(stack)
					.sType(VK_STRUCTURE_TYPE_WIN32_SURFACE_CREATE_INFO_KHR).hinstance(hinstance).hwnd(win.hwnd());
			LongBuffer pSurface = stack.mallocLong(1);
			int err = vkCreateWin32SurfaceKHR(instance, ci, null, pSurface);
			if (err != VK_SUCCESS) {
				throw new IllegalStateException("vkCreateWin32SurfaceKHR failed: " + VulkanContext.errorName(err));
			}
			return pSurface.get(0);
		}
	}

	private static SharedLibrary x11;
	private static long vulkanDisplay;

	private static long createXlib(VkInstance instance, JAWTDrawingSurfaceInfo dsi) {
		JAWTX11DrawingSurfaceInfo info = JAWTX11DrawingSurfaceInfo.create(dsi.platformInfo());
		long display = xlibDisplay(info.display());
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkXlibSurfaceCreateInfoKHR ci = VkXlibSurfaceCreateInfoKHR.calloc(stack)
					.sType(VK_STRUCTURE_TYPE_XLIB_SURFACE_CREATE_INFO_KHR).dpy(display).window(info.drawable());
			LongBuffer pSurface = stack.mallocLong(1);
			int err = vkCreateXlibSurfaceKHR(instance, ci, null, pSurface);
			if (err != VK_SUCCESS) {
				throw new IllegalStateException("vkCreateXlibSurfaceKHR failed: " + VulkanContext.errorName(err));
			}
			return pSurface.get(0);
		}
	}

	/**
	 * Vulkan presents from the render thread while AWT keeps using its own Xlib
	 * connection, so open a dedicated connection to the same display.
	 */
	private static synchronized long xlibDisplay(long awtDisplay) {
		if (vulkanDisplay != NULL) {
			return vulkanDisplay;
		}
		if (x11 == null) {
			SharedLibrary lib;
			try {
				lib = Library.loadNative(VulkanSurfaces.class, "org.lwjgl", "libX11.so.6", true);
			} catch (Throwable t) {
				lib = Library.loadNative(VulkanSurfaces.class, "org.lwjgl", "libX11.so", true);
			}
			x11 = lib;
		}
		long displayString = JNI.invokePP(awtDisplay, x11.getFunctionAddress("XDisplayString"));
		long opened = JNI.invokePP(displayString, x11.getFunctionAddress("XOpenDisplay"));
		vulkanDisplay = opened != NULL ? opened : awtDisplay;
		return vulkanDisplay;
	}
}
