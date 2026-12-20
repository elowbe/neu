package com.jinteractive.main;

import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.jawt.JAWTFunctions.*;

import java.awt.Component;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import org.lwjgl.system.JNI;
import org.lwjgl.system.jawt.JAWT;
import org.lwjgl.system.jawt.JAWTDrawingSurface;
import org.lwjgl.system.jawt.JAWTDrawingSurfaceInfo;
import org.lwjgl.system.macosx.ObjCRuntime;

import com.jinteractive.gui.Settings;

/**
 * Native macOS full screen (the green-button kind: the window gets its own Space, the menu bar and Dock
 * hide). {@code GraphicsDevice.setFullScreenWindow} is no use on macOS: it captures the display, and the
 * captured display shows black instead of the window.
 *
 * <p>
 * The NSWindow is found through JAWT (its content layer) and driven with Objective-C messages; nothing
 * here needs JVM flags. Call from the event thread.
 */
final class MacFullscreen {
	/** NSWindowStyleMaskFullScreen */
	private static final long STYLE_FULL_SCREEN = 1L << 14;
	private static volatile Boolean available;
	private static long objcMsgSend;

	private MacFullscreen() {
	}

	/** True on macOS when the native calls can be made. */
	static boolean isAvailable() {
		Boolean a = available;
		if (a == null) {
			boolean ok = false;
			if (Settings.isMac()) {
				try {
					objcMsgSend = ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend");
					ok = objcMsgSend != NULL;
				} catch (Throwable t) {
					System.err.println("[JInteractive] Native macOS full screen unavailable: " + t);
				}
			}
			available = a = ok;
		}
		return a;
	}

	/** Asks for (or out of) native full screen. False if the window could not be found. */
	static boolean request(JFrame frame, boolean fullscreen) {
		long window = nsWindow(frame);
		if (window == NULL) {
			return false;
		}
		if (fullscreen) {
			// Lets the window into a full-screen Space (NSWindowCollectionBehaviorFullScreenPrimary).
			frame.getRootPane().putClientProperty("apple.awt.fullscreenable", Boolean.TRUE);
		}
		Boolean now = isFullscreen(window);
		if (now != null && now == fullscreen) {
			return true;
		}
		// AppKit work belongs on the main thread; queued after the JDK's own (style) updates.
		JNI.invokePPPPPV(window, ObjCRuntime.sel_getUid("performSelectorOnMainThread:withObject:waitUntilDone:"),
				ObjCRuntime.sel_getUid("toggleFullScreen:"), NULL, 0L, objcMsgSend);
		return true;
	}

	/** Whether the frame is in native full screen; null when that cannot be told. */
	static Boolean isFullscreen(JFrame frame) {
		long window = nsWindow(frame);
		return window == NULL ? null : isFullscreen(window);
	}

	/** Drops the full-screen permission again, so the green button zooms as before. */
	static void setFullscreenable(JFrame frame, boolean fullscreenable) {
		frame.getRootPane().putClientProperty("apple.awt.fullscreenable", fullscreenable);
	}

	private static Boolean isFullscreen(long window) {
		try {
			return (msg(window, "styleMask") & STYLE_FULL_SCREEN) != 0;
		} catch (Throwable t) {
			return null;
		}
	}

	/** The frame's NSWindow, matched through the content layer JAWT hands out; NULL if not showing. */
	private static long nsWindow(JFrame frame) {
		if (!isAvailable() || frame == null || !frame.isDisplayable() || !SwingUtilities.isEventDispatchThread()) {
			return NULL;
		}
		try {
			long windowLayer = windowLayer(frame);
			if (windowLayer == NULL) {
				return NULL;
			}
			long superlayer = msg(windowLayer, "superlayer");
			long app = msg(ObjCRuntime.objc_getClass("NSApplication"), "sharedApplication");
			long windows = msg(app, "windows");
			long count = msg(windows, "count");
			for (long i = 0; i < count; i++) {
				long window = msg(windows, "objectAtIndex:", i);
				long contentView = msg(window, "contentView");
				if (contentView == NULL) {
					continue;
				}
				long layer = msg(contentView, "layer");
				if (layer != NULL && (layer == windowLayer || layer == superlayer)) {
					return window;
				}
			}
		} catch (Throwable t) {
			System.err.println("[JInteractive] Could not find the native window: " + t);
		}
		return NULL;
	}

	private static long windowLayer(Component component) {
		JAWT awt = JAWT.calloc();
		try {
			awt.version(JAWT_VERSION_1_7);
			if (!JAWT_GetAWT(awt)) {
				return NULL;
			}
			JAWTDrawingSurface ds = JAWT_GetDrawingSurface(component, awt.GetDrawingSurface());
			if (ds == null) {
				return NULL;
			}
			try {
				int lock = JAWT_DrawingSurface_Lock(ds, ds.Lock());
				if ((lock & JAWT_LOCK_ERROR) != 0) {
					return NULL;
				}
				try {
					JAWTDrawingSurfaceInfo dsi = JAWT_DrawingSurface_GetDrawingSurfaceInfo(ds, ds.GetDrawingSurfaceInfo());
					if (dsi == null) {
						return NULL;
					}
					try {
						// id<JAWT_SurfaceLayers>
						long layers = dsi.platformInfo();
						return layers == NULL ? NULL : msg(layers, "windowLayer");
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

	private static long msg(long receiver, String selector) {
		return JNI.invokePPP(receiver, ObjCRuntime.sel_getUid(selector), objcMsgSend);
	}

	private static long msg(long receiver, String selector, long arg) {
		return JNI.invokePPPP(receiver, ObjCRuntime.sel_getUid(selector), arg, objcMsgSend);
	}
}
