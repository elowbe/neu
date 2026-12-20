package com.loom;

import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;

import java.nio.IntBuffer;
import java.util.concurrent.ConcurrentHashMap;

import static org.lwjgl.opengl.GL11.GL_VERSION;
import static org.lwjgl.opengl.GL11.glGetString;
import static org.lwjgl.opengl.GL.createCapabilities;
import static org.lwjgl.opengl.GL.setCapabilities;
import static org.lwjgl.opengl.CGL.*;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;

// GLFW fallback (non-macOS)
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.glfw.Callbacks.glfwFreeCallbacks;

/**
 * Headless GL context manager.
 *
 * - macOS: Uses CGL (no pbuffer, no window). Contexts are created with AllowOfflineRenderers and share objects.
 *          Render to FBOs/textures only.
 * - Windows/Linux: Falls back to hidden 1x1 GLFW windows with shared master context.
 *
 * API:
 *   - ensureContext(): Ensure the calling thread has a current shared GL context and caps set.
 *   - cleanupThread(): Destroy this thread's context/window.
 *   - cleanupAll(): Destroy all contexts and global state.
 */
public class GLContextManager {

    public static final String GLSL_VERSION = "#version 400 core";
    // Apple's CGLTypes.h defines this profile, missing from LWJGL's CGL bindings.
    private static final int CGL_GL4_CORE = 0x4100;

    private static final boolean IS_MAC =
            System.getProperty("os.name", "").toLowerCase().contains("mac");

    private static final Object initLock = new Object();
    private static volatile boolean initialized = false;

    /** Each GL context needs its own capabilities instance */
    private static final ThreadLocal<GLCapabilities> THREAD_CAPS = new ThreadLocal<>();

    // ===== macOS (CGL) =====
    private static volatile long cglPixelFormat   = NULL; // CGLPixelFormatObj
    private static volatile long cglMasterContext = NULL; // CGLContextObj
    private static final ConcurrentHashMap<Long, Long> macThreadContexts = new ConcurrentHashMap<>();

    // ===== Non-mac (GLFW) =====
    private static volatile boolean glfwInitted   = false;
    private static volatile long glfwMasterWindow = NULL;
    private static final ConcurrentHashMap<Long, Long> glfwThreadWindows = new ConcurrentHashMap<>();

    // -------------------------
    // Public API
    // -------------------------
    public static void ensureContext() {
        if (!initialized) initOnce();
        if (IS_MAC) ensureContextMac();
        else ensureContextGLFW();
    }

    public static void cleanupThread() {
        long tid = Thread.currentThread().threadId();
        THREAD_CAPS.remove();
        setCapabilities(null);

        if (IS_MAC) {
            Long ctx = macThreadContexts.remove(tid);
            if (ctx != null && ctx != NULL) {
                CGLSetCurrentContext(NULL);
                CGLDestroyContext(ctx);
            }
        } else {
            Long win = glfwThreadWindows.remove(tid);
            if (win != null && win != NULL) {
                glfwMakeContextCurrent(NULL);
                glfwFreeCallbacks(win);
                glfwDestroyWindow(win);
            }
        }
    }

    public static void cleanupAll() {
        synchronized (initLock) {
            macThreadContexts.forEach((tid, ctx) -> {
                if (ctx != null && ctx != NULL) CGLDestroyContext(ctx);
            });
            macThreadContexts.clear();

            glfwThreadWindows.forEach((tid, win) -> {
                if (win != null && win != NULL) {
                    glfwFreeCallbacks(win);
                    glfwDestroyWindow(win);
                }
            });
            glfwThreadWindows.clear();

            if (IS_MAC) {
                CGLSetCurrentContext(NULL);
                if (cglMasterContext != NULL) { CGLDestroyContext(cglMasterContext); cglMasterContext = NULL; }
                if (cglPixelFormat   != NULL) { CGLDestroyPixelFormat(cglPixelFormat); cglPixelFormat = NULL; }
            } else {
                if (glfwMasterWindow != NULL) {
                    glfwMakeContextCurrent(NULL);
                    glfwFreeCallbacks(glfwMasterWindow);
                    glfwDestroyWindow(glfwMasterWindow);
                    glfwMasterWindow = NULL;
                }
                if (glfwInitted) {
                    glfwTerminate();
                    glfwInitted = false;
                }
            }

            THREAD_CAPS.remove();
            setCapabilities(null);
            initialized = false;
        }
    }

    // -------------------------
    // Initialization
    // -------------------------
    private static void initOnce() {
        synchronized (initLock) {
            if (initialized) return;
            if (IS_MAC) initMacHeadless();
            else initGLFWHidden();
            initialized = true;
        }
    }

    // =========================================================================
    // macOS (CGL headless, NO PBUFFER — use FBOs)
    // =========================================================================

    private static void initMacHeadless() {
        try (MemoryStack stack = stackPush()) {
            IntBuffer attribs = stack.mallocInt(32);
            attribs.put(kCGLPFAAccelerated);
            attribs.put(kCGLPFAColorSize).put(24);
            attribs.put(kCGLPFADepthSize).put(24);
            attribs.put(kCGLPFAAllowOfflineRenderers);   // allow headless/offline rendering
            attribs.put(kCGLPFAOpenGLProfile).put(CGL_GL4_CORE);
            attribs.put(0).flip();

            PointerBuffer pixFmtOut = stack.mallocPointer(1);
            IntBuffer nPix = stack.mallocInt(1);
            int err = CGLChoosePixelFormat(attribs, pixFmtOut, nPix);
            if (err != kCGLNoError || nPix.get(0) < 1) {
                throw new IllegalStateException("OpenGL 4.1 core pixel format unavailable: "
                        + cglErrorString(err != kCGLNoError ? err : kCGLBadPixelFormat));
            }
            cglPixelFormat = pixFmtOut.get(0);

            // Create master context (no drawable/pbuffer)
            PointerBuffer ctxOut = stack.mallocPointer(1);
            err = CGLCreateContext(cglPixelFormat, NULL, ctxOut);
            if (err != kCGLNoError) {
                CGLDestroyPixelFormat(cglPixelFormat); cglPixelFormat = NULL;
                throw new IllegalStateException("OpenGL 4.1 context creation failed: " + cglErrorString(err));
            }
            cglMasterContext = ctxOut.get(0);
        }
    }

    private static void ensureContextMac() {
        final long tid = Thread.currentThread().threadId();
        long ctx = macThreadContexts.getOrDefault(tid, NULL);

        if (ctx == NULL) {
            ctx = createMacSharedContext();
            macThreadContexts.put(tid, ctx);
        }

        int err = CGLSetCurrentContext(ctx);
        if (err != kCGLNoError) {
            throw new IllegalStateException("CGLSetCurrentContext(thread) failed: " + cglErrorString(err));
        }

        bindCapabilities();
    }

    private static long createMacSharedContext() {
        if (cglMasterContext == NULL || cglPixelFormat == NULL) {
            throw new IllegalStateException("macOS headless not initialized");
        }
        try (MemoryStack stack = stackPush()) {
            PointerBuffer ctxOut = stack.mallocPointer(1);
            int err = CGLCreateContext(cglPixelFormat, cglMasterContext, ctxOut);
            if (err != kCGLNoError) {
                throw new IllegalStateException("CGLCreateContext(shared) failed: " + cglErrorString(err));
            }
            long ctx = ctxOut.get(0);

            // No drawable attached. Render to FBOs/textures only.
            return ctx;
        }
    }

    // =========================================================================
    // Windows/Linux (GLFW hidden window) PATH
    // =========================================================================

    private static void initGLFWHidden() {
        GLFWErrorCallback.createPrint(System.err).set();
        if (!glfwInit()) throw new IllegalStateException("Unable to initialize GLFW");
        glfwInitted = true;

        configureWindow();
        glfwMasterWindow = glfwCreateWindow(1, 1, "Master-Context", NULL, NULL);
        if (glfwMasterWindow == NULL) throw new IllegalStateException("Failed to create OpenGL 4.0 core GLFW context");
    }

    private static void ensureContextGLFW() {
        final long tid = Thread.currentThread().threadId();
        long win = glfwThreadWindows.getOrDefault(tid, NULL);

        if (win == NULL) {
            configureWindow();
            win = glfwCreateWindow(1, 1, "Hidden-" + tid, NULL, glfwMasterWindow);
            if (win == NULL) throw new IllegalStateException("Failed to create GLFW window for thread " + tid);

            glfwThreadWindows.put(tid, win);
        }

        glfwMakeContextCurrent(win);

        bindCapabilities();
    }

    private static void configureWindow() {
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 4);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 0);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
    }

    private static void bindCapabilities() {
        GLCapabilities caps = THREAD_CAPS.get();
        if (caps == null) {
            caps = createCapabilities();
            if (!caps.OpenGL40)
                throw new IllegalStateException("OpenGL 4.0 core required, got " + glGetString(GL_VERSION));
            THREAD_CAPS.set(caps);
        } else {
            setCapabilities(caps);
        }
    }

    // -------------------------
    // Error helper (macOS)
    // -------------------------
    private static String cglErrorString(int err) {
        return switch (err) {
            case kCGLNoError -> "kCGLNoError";
            case kCGLBadAttribute -> "kCGLBadAttribute (10000)";
            case kCGLBadProperty -> "kCGLBadProperty (10001)";
            case kCGLBadPixelFormat -> "kCGLBadPixelFormat (10002)";
            case kCGLBadRendererInfo -> "kCGLBadRendererInfo (10003)";
            case kCGLBadContext -> "kCGLBadContext (10004)";
            case kCGLBadDrawable -> "kCGLBadDrawable (10005)";
            case kCGLBadDisplay -> "kCGLBadDisplay (10006)";
            case kCGLBadState -> "kCGLBadState (10007)";
            case kCGLBadValue -> "kCGLBadValue (10008)";
            case kCGLBadMatch -> "kCGLBadMatch (10009)";
            case kCGLBadEnumeration -> "kCGLBadEnumeration (10010)";
            case kCGLBadOffScreen -> "kCGLBadOffScreen (10011)";
            case kCGLBadFullScreen -> "kCGLBadFullScreen (10012)";
            case kCGLBadWindow -> "kCGLBadWindow (10013)";
            case kCGLBadAddress -> "kCGLBadAddress (10014)";
            case kCGLBadCodeModule -> "kCGLBadCodeModule (10015)";
            case kCGLBadAlloc -> "kCGLBadAlloc (10016)";
            case kCGLBadConnection -> "kCGLBadConnection (10017)";
            default -> "Unknown(" + err + ")";
        };
    }
}
