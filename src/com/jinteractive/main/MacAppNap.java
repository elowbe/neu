package com.jinteractive.main;

import static org.lwjgl.system.MemoryUtil.NULL;

import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.system.macosx.ObjCRuntime;

import com.jinteractive.gui.Settings;

/**
 * Keeps macOS from throttling the frame loop while the app is in the background. Without this, App Nap
 * and timer coalescing slow an unfocused or covered window to a few frames a second, because the loop's
 * sleeps are stretched by the OS.
 *
 * <p>
 * Holds one {@code NSProcessInfo} activity for the life of the process, the same as an app that sets
 * {@code LSAppNapIsDisabled}, so it works for every launch (IDE, JAR or app bundle). Idle system sleep
 * is still allowed.
 */
public final class MacAppNap {
	/** NSActivityUserInitiatedAllowingIdleSystemSleep: no App Nap while the activity is held. */
	private static final long ACTIVITY_USER_INITIATED = 0x00FFFFFFL & ~(1L << 20);
	/** NSActivityLatencyCritical: no timer coalescing, so frame deadlines stay on time. */
	private static final long ACTIVITY_LATENCY_CRITICAL = 0xFF00000000L;

	private static boolean attempted;
	/** The retained activity token; never released, the activity lasts until exit. */
	@SuppressWarnings("unused")
	private static long activity;

	private MacAppNap() {
	}

	/** Opts the process out of App Nap. Safe to call more than once and on any platform. */
	public static synchronized void disable() {
		if (attempted) {
			return;
		}
		attempted = true;
		if (!Settings.isMac()) {
			return;
		}
		try {
			SharedLibrary objc = ObjCRuntime.getLibrary();
			long msgSend = objc.getFunctionAddress("objc_msgSend");
			long poolPush = objc.getFunctionAddress("objc_autoreleasePoolPush");
			long poolPop = objc.getFunctionAddress("objc_autoreleasePoolPop");
			if (msgSend == NULL) {
				return;
			}
			long nsString = ObjCRuntime.objc_getClass("NSString");
			long nsProcessInfo = ObjCRuntime.objc_getClass("NSProcessInfo");
			long stringWithUtf8 = ObjCRuntime.sel_registerName("stringWithUTF8String:");
			long processInfoSel = ObjCRuntime.sel_registerName("processInfo");
			long beginActivity = ObjCRuntime.sel_registerName("beginActivityWithOptions:reason:");
			long retain = ObjCRuntime.sel_registerName("retain");
			long reasonText = MemoryUtil.memAddress(MemoryUtil.memUTF8("Frame loop must keep running in the background"));
			long pool = poolPush != NULL ? JNI.invokeP(poolPush) : NULL;
			try {
				long reason = JNI.invokePPPP(nsString, stringWithUtf8, reasonText, msgSend);
				long processInfo = JNI.invokePPP(nsProcessInfo, processInfoSel, msgSend);
				long token = JNI.invokePPJPP(processInfo, beginActivity,
						ACTIVITY_USER_INITIATED | ACTIVITY_LATENCY_CRITICAL, reason, msgSend);
				if (token != NULL) {
					activity = JNI.invokePPP(token, retain, msgSend);
				}
			} finally {
				MemoryUtil.nmemFree(reasonText);
				if (pool != NULL && poolPop != NULL) {
					JNI.invokePV(pool, poolPop);
				}
			}
		} catch (Throwable t) {
			System.err.println("[JInteractive] Could not opt out of App Nap: " + t);
		}
	}
}
