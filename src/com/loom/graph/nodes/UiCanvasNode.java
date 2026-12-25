package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Canvas;
import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.input.GameInput;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.jinteractive.render.JGraphics2D;
import com.loom.gpu.CanvasGpuRenderer;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.gui.AppWindowDisplay;
import com.loom.gui.LoomUiTheme;

import groovy.lang.Closure;
import groovy.lang.GroovyShell;
import groovy.lang.Script;

/**
 * UiCanvasNode creates a CanvasDisplay and allows implementing the Canvas
 * interface methods in Groovy (Java-style formatting). Users can define any of
 * the Canvas methods (tick, draw, destroy, mouseDown, mouseUp, scroll, keyDown,
 * keyUp). If a method is not defined, it is simply ignored.
 *
 * <p>A script that defines {@code setup(Gpu gpu)} and/or {@code render(Gpu gpu)}
 * also renders with the GPU (OpenGL 4.0 / GLSL 400, see {@link com.loom.gpu.Gpu}):
 * the rendered frame becomes the canvas background and draw(Graphics2D) paints
 * on top of it.
 */
public class UiCanvasNode extends BaseUINode {
    {
        nodeDescription = "Real-time canvas for games, 3D renderers, simulations and custom interactive UI, driven by a Groovy script. "
                + "For real-time rendering set gpu.pipelinedReadback = true in setup(Gpu gpu) and draw each frame in render(Gpu gpu) "
                + "(OpenGL 4.0 / GLSL 400: fullscreen fragment shaders, meshes, 3D models from .glb/.gltf/.obj/.stl files, "
                + "instancing, textures, render targets, "
                + "ping-pong simulations, and gpu.pbr(): physically based rendering with metallic-roughness materials, "
                + "sun/point/spot lights, soft shadows, HDR environment lighting, bloom and tone mapping). Prefer PBR for 3D "
                + "and tessellation for height-mapped relief. The GPU frame is the background and draw(Graphics2D g2d) paints a 2D overlay "
                + "(HUD, text) on top. tick(delta) updates state each frame. Use input for keyboard, gamepads, joysticks, steering wheels "
                + "and pedals, plus mouseX/mouseY, mouseDX/mouseDY, keysDown and buttonsDown. "
                + "mouse-capture (off, click, script) captures the pointer for first-person controls: the cursor is hidden only "
                + "while the canvas holds the capture, movement arrives as mouseDX/mouseDY without stopping at the screen edge, "
                + "and Escape releases it (showing the cursor again). "
                + "As the only content of a UiWindow (fill-canvas) the canvas fills the window and follows resize, maximize and full screen. "
                + "Call closeWindow() to close the containing UiWindow or quit the exported app from its main window. "
                + "The default script value documents the full API. Callback and shader compile errors go to exception_log "
                + "(line numbers are script lines) and GPU errors are also shown on the canvas.";
    }

	private static final String IMPORTS = String.join("\n", "import java.awt.*;", "import java.awt.event.*;",
			"import com.jinteractive.gui.*;", "import com.jinteractive.main.*;", "import com.jinteractive.math.*;",
			"import com.jinteractive.io.*;", "import com.loom.graph.*;", "import com.loom.*;", "import com.loom.gpu.*;",
			"import groovy.json.*;", "import groovy.transform.Field;", "");
	/** Lines the imports add before the user's script, subtracted from reported line numbers. */
	private static final int IMPORT_LINES = IMPORTS.split("\n", -1).length;

	private Set<String> uniqueExceptions = new LinkedHashSet<>();

	private synchronized void logException(String method, Throwable t) {
		Throwable cause = t;
		while ((cause instanceof java.lang.reflect.InvocationTargetException
				|| cause instanceof org.codehaus.groovy.runtime.InvokerInvocationException) && cause.getCause() != null)
			cause = cause.getCause();
		String lineInfo = "";
		for (StackTraceElement ste : cause.getStackTrace()) {
			if (ste.getFileName() != null && ste.getFileName().startsWith("Script") && ste.getLineNumber() > 0) {
				lineInfo = " (line " + Math.max(1, ste.getLineNumber() - IMPORT_LINES) + ")";
				break;
			}
		}
		String message = cause instanceof org.codehaus.groovy.control.MultipleCompilationErrorsException
				? shiftCompileLines(cause.getMessage())
				: cause.getMessage();
		String exceptionKey = method + ": " + cause.getClass().getSimpleName() + ": " + message + lineInfo;
		if (uniqueExceptions.add(exceptionKey)) {
			updateExceptionLog();
		}
	}

	/** Groovy compile errors report "@ line N"; make N a line of the user's script. */
	private static String shiftCompileLines(String message) {
		if (message == null)
			return null;
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("@ line (\\d+)").matcher(message);
		StringBuilder out = new StringBuilder();
		while (m.find())
			m.appendReplacement(out, "@ line " + Math.max(1, Integer.parseInt(m.group(1)) - IMPORT_LINES));
		m.appendTail(out);
		return out.toString();
	}

	private void updateExceptionLog() {
		StringBuilder log = new StringBuilder();
		for (String exception : uniqueExceptions) {
			if (log.length() > 0) {
				log.append("\n");
			}
			log.append(exception);
		}
		setAttributeValue("exception_log", log.toString());
	}

	public UiCanvasNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "script", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "exception_log", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "mouse-capture", IOState.INPUT, false).setOptions("off", "click",
				"script"));

		setAttributeValue("mouse-capture", "off");
		setAttributeValue("width", 400);
		setAttributeValue("height", 300);
		setAttributeValue("script", DEFAULT_SCRIPT);
		setAttributeValue("exception_log", "");
		category = "UI";
	}

	private static boolean defines(Script script, String method) {
		return script != null && !script.getMetaClass().respondsTo(script, method).isEmpty();
	}

	private static boolean definesGpuHook(Script script, String method) {
		return script != null
				&& !script.getMetaClass().respondsTo(script, method, new Object[] { com.loom.gpu.Gpu.class }).isEmpty();
	}

	@Override
	public void execute() {
		synchronized (this) {
			uniqueExceptions.clear();
			updateExceptionLog();
		}
		Number width = getAttributeValueAs("width", Number.class);
		Number height = getAttributeValueAs("height", Number.class);
		String userScript = getAttributeValueAs("script", String.class);

		int w = width != null ? width.intValue() : 400;
		int h = height != null ? height.intValue() : 300;

		Set<Integer> keysDown = ConcurrentHashMap.newKeySet();
		Set<ButtonType> buttonsDown = ConcurrentHashMap.newKeySet();
		Script script = null;
		try {
			// Groovy reads this once, before its first dynamic dispatch. The default
			// 10,000 calls leaves frame callbacks unspecialized for almost three
			// minutes at 60 Hz. Respect any explicit JVM setting.
			System.getProperties().putIfAbsent("groovy.indy.optimize.threshold", "64");
			GroovyShell shell = new GroovyShell();
			script = shell.parse(IMPORTS + "\n" + (userScript == null ? "" : userScript));
		} catch (Throwable e) {
			logException("script_compilation", e);
		}
		if (script != null) {
			script.setProperty("globals", getGraph().globalStorage);
			script.setProperty("input", GameInput.EMPTY);
			script.setProperty("keysDown", Collections.unmodifiableSet(keysDown));
			script.setProperty("buttonsDown", Collections.unmodifiableSet(buttonsDown));
			script.setProperty("mouseX", 0f);
			script.setProperty("mouseY", 0f);
			script.setProperty("uiWidth", w);
			script.setProperty("uiHeight", h);
			try {
				// Initialize top-level script variables once
				script.run();
			} catch (Throwable e) {
				logException("script_run", e);
			}
		}

		final Script compiledScript = script; // capture for inner class
		// setup/render/tick/draw run later on the render loop and the GPU worker, which
		// this run did not start: carry its res/ folder (a tool's own project) to them.
		final java.nio.file.Path resources = com.loom.ProjectResources.scopedRoot();
		final boolean hasTick = defines(script, "tick"), hasDraw = defines(script, "draw");
		final Runnable destroyScript = defines(script, "destroy") ? () -> {
			try {
				com.loom.ProjectResources.runWithRoot(resources,
						() -> compiledScript.invokeMethod("destroy", new Object[0]));
			} catch (Throwable t) {
				logException("destroy", t);
			}
		} : null;
		// GPU hooks must take the Gpu, so unrelated helpers named setup()/render(g2d) are left alone.
		final boolean hasSetup = definesGpuHook(script, "setup"), hasRender = definesGpuHook(script, "render");
		final CanvasGpuRenderer gpu = hasSetup || hasRender ? new CanvasGpuRenderer(
				hasSetup ? g -> com.loom.ProjectResources.runWithRoot(resources,
						() -> compiledScript.invokeMethod("setup", new Object[] { g })) : null,
				hasRender ? g -> com.loom.ProjectResources.runWithRoot(resources,
						() -> compiledScript.invokeMethod("render", new Object[] { g })) : null,
				destroyScript,
				warning -> logException("gpu", new IllegalStateException(warning))) : null;

		CanvasDisplay display = new CanvasDisplay(getGraphicsPanel(), getCamera(), new Box(0, 0, w, h)) {
			@Override
			public void draw(Graphics2D graphics) {
				if (isFilling()) {
					// Filling a window: edge to edge, the window draws the frame.
					graphics.setColor(LoomUiTheme.BACKGROUND);
					graphics.fillRect(0, 0, bounds.getWidth(), bounds.getHeight());
					super.draw(graphics);
					return;
				}
				graphics.setColor(LoomUiTheme.BACKGROUND);
				graphics.fillRoundRect(0, 0, bounds.getWidth(), bounds.getHeight(), 12, 12);
				super.draw(graphics);
				graphics.setColor(LoomUiTheme.BORDER);
				graphics.drawRoundRect(0, 0, bounds.getWidth() - 1, bounds.getHeight() - 1, 12, 12);
			}
		};
		if (script != null) {
			script.setProperty("closeWindow", new Closure<Void>(script) {
				public Void doCall() {
					AppWindowDisplay window = AppWindowDisplay.of(display);
					if (window != null) {
						window.requestClose();
					}
					return null;
				}
			});
		}
		Object captureValue = getAttribute("mouse-capture").getValue();
		display.mouseCapture = CanvasDisplay.MouseCapture.parse(captureValue, CanvasDisplay.MouseCapture.OFF);
		if (CanvasDisplay.MouseCapture.parse(captureValue, null) == null && captureValue != null
				&& !String.valueOf(captureValue).isBlank()) {
			logException("mouse-capture",
					new IllegalArgumentException("Unknown mouse-capture '" + captureValue + "'; use off, click or script."));
		}

		display.canvas = new Canvas() {
			private volatile float mouseX, mouseY;

			// A timed-out canvas can still paint its last frame after its script has been destroyed.
			private boolean scriptActive() {
				return compiledScript != null && (gpu == null || !gpu.isClosed());
			}

			private void setUiSizeProps() {
				if (!scriptActive() || display.bounds == null)
					return;
				try {
					Vector2D mouse = display.getCamera() == null ? null : display.getCamera().getWorldMouse();
					Vector2D position = display.bounds.position;
					if (mouse != null) {
						mouseX = position == null ? mouse.x : mouse.x - position.x;
						mouseY = position == null ? mouse.y : mouse.y - position.y;
					}
				} catch (Throwable ignore) {
					// Keep the last known mouse position.
				}
				setProperty("uiWidth", display.bounds.getWidth());
				setProperty("uiHeight", display.bounds.getHeight());
				setProperty("uiDisplay", display);
				setProperty("uiWindow", AppWindowDisplay.of(display));
				setProperty("globals", UiCanvasNode.this.getGraph().globalStorage);
				setProperty("input", display.getInput());
				setProperty("mouseX", mouseX);
				setProperty("mouseY", mouseY);
				setProperty("mouseDX", display.getPointerDeltaX());
				setProperty("mouseDY", display.getPointerDeltaY());
				setProperty("pointerLocked", display.isPointerLocked());
			}

			private void setProperty(String name, Object value) {
				try {
					compiledScript.setProperty(name, value);
				} catch (Throwable ignore) {
					// A script field of another type with this name; leave it alone.
				}
			}

			@Override
			public void tick(Float delta) {
				if (!display.acceptsInput() && !display.getInputSource().isPlaytesting()) keysDown.clear();
				setUiSizeProps();
				if (!hasTick || !scriptActive())
					return;
				try {
					com.loom.ProjectResources.runWithRoot(resources,
							() -> compiledScript.invokeMethod("tick", new Object[] { delta }));
				} catch (Throwable t) {
					logException("tick", t);
				}
			}

			@Override
			public void draw(Graphics2D g2d) {
				if (compiledScript == null)
					return;
				g2d = (Graphics2D) g2d.create();
				g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
				try {
					setUiSizeProps();
					display.clipBounds = true;
					int cw = display.bounds.getWidth(), ch = display.bounds.getHeight();
					g2d.clipRect(0, 0, cw, ch);
					if (gpu != null)
						drawGpuFrame(g2d, cw, ch);
					if (hasDraw && scriptActive()) {
						Graphics2D target = g2d;
						com.loom.ProjectResources.runWithRoot(resources,
								() -> compiledScript.invokeMethod("draw", new Object[] { target }));
					}
				} catch (Throwable e) {
					logException("draw", e);
				} finally {
					g2d.dispose();
				}
			}

			private void drawGpuFrame(Graphics2D g2d, int cw, int ch) {
				BufferedImage frame = null;
				try {
					frame = gpu.frame(cw, ch, mouseX, mouseY, !buttonsDown.isEmpty(), 200);
				} catch (Throwable t) {
					logException("render", t);
				}
				if (frame != null) {
					Object interpolation = g2d.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
					g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
							RenderingHints.VALUE_INTERPOLATION_BILINEAR);
					JGraphics2D.of(g2d).drawFrame(frame, 0, 0, cw, ch);
					if (interpolation != null)
						g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
				}
				Throwable failure = gpu.getFailure();
				if (failure != null) {
					logException("setup", failure);
					drawError(g2d, cw, ch, failure);
				}
			}

			private void drawError(Graphics2D g2d, int cw, int ch, Throwable failure) {
				Throwable cause = failure;
				while (cause.getCause() != null && cause.getMessage() == null)
					cause = cause.getCause();
				String text = "GPU setup failed: " + cause.getMessage();
				g2d.setColor(new Color(30, 8, 8, 220));
				g2d.fillRect(0, 0, cw, ch);
				g2d.setColor(new Color(255, 120, 110));
				g2d.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
				int y = 18;
				for (String line : text.split("\n")) {
					g2d.drawString(line, 8, y);
					y += 15;
					if (y > ch - 4)
						break;
				}
			}

			@Override
			public void destroy() {
				if (gpu != null)
					gpu.close();
				else if (destroyScript != null)
					destroyScript.run();
			}

			@Override
			public void mouseDown(ButtonType button) {
				// Held buttons are tracked without modifiers: a Shift+click is released as a plain click.
				buttonsDown.add(button.base());
				invoke("mouseDown", button);
			}

			@Override
			public void mouseUp(ButtonType button) {
				buttonsDown.remove(button.base());
				invoke("mouseUp", button);
			}

			@Override
			public void scroll(int amount) {
				invoke("scroll", amount);
			}

			@Override
			public void clearKeys() {
				keysDown.clear();
			}

			@Override
			public void inputLost() {
				if (!display.getInputSource().isPlaytesting()) clearKeys();
				buttonsDown.clear();
			}

			@Override
			public void keyDown(KeyEvent e) {
				keysDown.add(e.getKeyCode());
				invoke("keyDown", e);
			}

			@Override
			public void keyUp(KeyEvent e) {
				keysDown.remove(e.getKeyCode());
				invoke("keyUp", e);
			}

			private void invoke(String method, Object argument) {
				if (!scriptActive() || !defines(compiledScript, method))
					return;
				try {
					compiledScript.invokeMethod(method, new Object[] { argument });
				} catch (Throwable t) {
					logException(method, t);
				}
			}
		};

        setUIOutput(display);
        // Keep node active while the canvas exists (similar to UiButtonNode)
        getAttribute("_sync").setValue("");
        super.execute();
        while (getGraph().isRunning && display.isDestroyed() == false) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                break;
            }
        }
        // On timeout the last canvas may stay visible after its graph stops.
        display.getInputSource().setFeedbackBlocked(true);
        // Free the GPU context once the graph stops; the last frame stays visible.
        if (gpu != null)
            gpu.close();
	}

	private static final String DEFAULT_SCRIPT = """
			// UiCanvas script (Java-formatted Groovy). Define only the callbacks you need.
			//
			// Context properties (refreshed every frame):
			//   uiWidth, uiHeight : canvas size in pixels      uiDisplay : the CanvasDisplay
			//   mouseX, mouseY    : mouse in canvas pixels (0,0 = top-left)
			//   mouseDX, mouseDY  : mouse movement this frame in pixels (raw and unbounded while captured)
			//   keysDown          : Set<Integer> of held key codes, e.g. keysDown.contains(KeyEvent.VK_LEFT)
			//   buttonsDown       : Set<ButtonType> of held mouse buttons (LEFT/RIGHT/MIDDLE, without modifiers)
			//   input             : frozen keyboard + controller state. Read each tick on the focused canvas.
			//     input.axis('-key:A|key:D|-dpadLeft|dpadRight|leftX|steering')  // -1 left, +1 right
			//     input.axis('key:W|rt|throttle')   input.axis('key:SPACE|lt|brake')   // 0..1
			//     def move = input.vector('-key:A|key:D|leftX', '-key:W|key:S|leftY')  // move.x, move.y, radial deadzone
			//     input.down('key:SPACE|south')   input.pressed('key:R|start')   input.released('south')
			//     Slot 0 (default) accepts any device. input.axis('leftY', 2) reads player 2, down positive.
			//     Optional third axis argument overrides deadzone, e.g. input.axis('axis2[1,-1]', 1, 0.04).
			//     Use [rest,full] to calibrate a pedal. Raw axis0, button0, hat0up start at 0.
			//     Face positions south/east/west/north (A/B/X/Y), lb rb ls rs back guide start dpadUp,
			//     leftX leftY rightX rightY lt rt, steering throttle brake clutch. Keys use key:VK_NAME or key:NAME.
			//     input.signal(binding, slot, deadzone, threshold) gives value, down, pressed, released.
			//     input.activeDevice and input.activeSlot select prompts. input.controllers lists connected devices.
			//     def pad = input.controller(1)   // pad.connected(), name, type, axes, buttons, canRumble
			//     if (input.pressed('south', 1)) pad.rumble(0.3, 0.6, 120)   // low, high, milliseconds
			//     Use the game's driving state and player settings to refresh feedback each tick.
			//     def feedback = globals['driving'] && globals['feedbackEnabled']
			//     def useTrueForce = globals['useTrueForce']
			//     if (feedback && useTrueForce && pad.canTrueForce())
			//         input.wheelFeedback(1, [trueForce:true, spring:0.3, damper:0.1, gain:0.08, frequency:80, vibration:0.3, road:0.1])
			//     else if (feedback && !useTrueForce && pad.canForceFeedback())
			//         input.wheelFeedback(1, [torque:0.0, spring:0.3, damper:0.1, gain:0.08])
			//     else input.stopWheelFeedback(1)
			//     Torque is signed. Set invert:true for reversed output. Check pad.feedbackMode() and pad.feedbackError().
			//     Missing controls are neutral. Pass input explicitly to Res.script helpers. input.error reports backend errors.
			//   pointerLocked     : true while the canvas has captured the pointer
			//   uiWindow          : the UiWindow holding this canvas (or null): uiWindow.mode = "borderless",
			//                       uiWindow.toggleFullscreen(), uiWindow.toggleMaximized(), uiWindow.fullscreen
			//   closeWindow()     : call from a callback to close this UiWindow in Neu or quit an exported
			//                       app from its main window. Does nothing without a containing UiWindow.
			// Mouse capture (first-person controls): set the node's mouse-capture to "click", or call
			//   uiDisplay.requestPointerLock() / uiDisplay.exitPointerLock(). While captured the cursor is
			//   hidden, mouseX/mouseY stay at the centre and mouseDX/mouseDY carry the movement; Escape
			//   or switching to another app releases it. The click that captures still calls
			//   mouseDown with pointerLocked == false, so a game can ignore it:
			//   void tick(Float delta){ yaw += mouseDX * 0.003; pitch += mouseDY * 0.003 }
			//   globals           : Map<String,Object> shared across the graph (GlobalNode-compatible)
			// Script fields: declare state with @groovy.transform.Field, e.g. @Field float x = 0
			// java.awt.* is imported, so a bare List means java.awt.List: write java.util.List or def.
			// Errors go to the exception_log output (unique errors, script line numbers).
			//
			// ---- GPU rendering (games, 3D, simulations, shader art) ---------------------------
			// Initialize in setup(Gpu gpu) and draw in render(Gpu gpu). They run on the canvas's OpenGL thread
			// (OpenGL 4.0 core, GLSL 400; "#version 400 core" is added when a shader has no #version).
			// Each frame the screen is cleared (gpu.clearColor, gpu.autoClear = false to keep it),
			// render() draws, and the result becomes the canvas background; draw(g2d) paints on top.
			//   gpu.width/height (pixels), gpu.aspect, gpu.time, gpu.delta, gpu.frame, gpu.mouseX/mouseY
			//   gpu.resolutionScale (render size multiplier), gpu.opaque (false keeps shader alpha)
			//   Set gpu.pipelinedReadback = true in setup to overlap frame transfer and rendering.
			//   Keep input and HUD live. For labels attached to moving objects, declare @Field Gpu canvasGpu,
			//   assign canvasGpu = gpu in setup and save camera and object positions each render.
			//   In draw use the previous render's state when canvasGpu?.readbackDelayed is true.
			//   Otherwise use the current render's state, including on the first frame and after resize.
			// Illustrated 2D: bake paths, gradients or text once in setup. @Field is imported.
			//   @Field Texture dot
			//   void setup(Gpu gpu){
			//       gpu.pipelinedReadback = true
			//       dot=gpu.art(128,128){ g -> g.color=Color.PINK; g.fillOval(2,2,124,124) }
			//   }
			//   void render(Gpu gpu){ gpu.sprite(dot,gpu.width/2,gpu.height/2,60,60,0,0.9) }
			//   gpu.sprite(tex,centerX,centerY,width,height[,clockwiseRadians,opacity])
			//   gpu.sprites(tex, [[x,y,w,h,angle,alpha], ...]) batches one texture per call, in painter order.
			//   Top-left target pixels, y down. Alpha blending automatic, depth ignored. gpu.art is mipmapped
			//   with premultiplied alpha (use gpu.blend("premultiplied") in custom shaders).
			//   Reuse textures. For changing content use tex.update(image), or delete old art before replacing.
			// Stylized lit 3D, only when a flat/non-physical look is asked for (default 3D: gpu.pbr() below):
			//   gpu.lit(mesh,view,model,Color.PINK) uses position:3 normal:3, depth, 45 degree perspective.
			//   def view=Mat4.lookAt(0,1,4, 0,0,0, 0,1,0)
			//   gpu.lit(gpu.cube(),view,Mat4.identity().rotateY(gpu.time),[0.4,0.7,1])
			//   Use the same view for all objects. For custom lights or projection use shaders below.
			// 3D models (.glb preferred, also .gltf, .obj + .mtl, .stl; path or URL, cached, safe in render):
			//   Model car=gpu.model(Res.file('res/models/car.glb').path)   load once in setup into a @Field
			//   gpu.render(car,view,transform[,projection]) (pbr.draw(car,transform) for PBR)   lit materials: base color, textures, vertex
			//     colors, metallic, roughness, emissive, alpha; same lights and 45 degree lens as gpu.lit
			//   car.fit(size) / car.fitOnGround(size)   transform that centers (or stands on y=0) and scales
			//     the longest side to size; combine: Mat4.translation(x,0,z).rotateY(a) * car.fitOnGround(2)
			//   gpu.orbit(car,transform,yaw,pitch)   view matrix framing it; gpu.contactShadow(car,view,transform)
			//   gpu.preview(car)   fitted, turning, on a shadow: quick look at a new asset
			//   car.parts (one per material): part.setColor(r,g,b) part.roughness part.metallic part.emissive
			//   car.size car.center car.min car.max car.radius car.triangleCount car.warnings
			//   gpu.draw(shader,car) custom shader: attributes position:3 normal:3 uv:2 color:4; per part it sets
			//     uniforms baseColor (vec4), baseTexture, hasTexture, emissive, metallic, roughness if declared
			// ---- Physically based rendering, the default for all 3D: Pbr pbr = gpu.pbr() ---------
			// Metallic-roughness materials (glTF model), lights with soft sun shadows, image-based lighting,
			// ambient occlusion, contact shadows, MSAA, HDR bloom and tone mapping, all on by default; fog,
			// depth of field and color grading on request. Meters, +Y up. Keep pbr in a @Field; settings persist.
			//   @Field Pbr pbr
			//   void setup(Gpu gpu){
			//       gpu.pipelinedReadback = true
			//       pbr=gpu.pbr(); pbr.environment("sky"); pbr.sun([0.5,1,0.3])
			//   }
			//   void render(Gpu gpu){
			//       pbr.camera(Mat4.lookAt(0,1.5,5, 0,0.5,0, 0,1,0))     // or pbr.lookAt(ex,ey,ez, tx,ty,tz)
			//       pbr.render {                                       // collect draws, then shade them all
			//           pbr.draw(gpu.plane(), Mat4.scaling(20,1,20), [color:[0.5,0.5,0.5], roughness:0.9])
			//           pbr.draw(gpu.sphere(64), Mat4.translation(0,0.5,0), [color:Color.RED, metallic:0, roughness:0.3])
			//           pbr.draw(car, car.fitOnGround(2))              // a Model keeps its glTF materials and maps
			//       }
			//   }
			// pbr.draw(mesh|model, transform[, material]) only inside pbr.render { }; meshes need "position:3 normal:3"
			//   (uv:2 color:4 optional: built-in meshes and models qualify). Draws render into the current target.
			// Materials: a map, gpu.material(...) or new Material(...): color (display/sRGB) or baseColor (linear),
			//   metallic 0..1 (1 = bare metal), roughness 0..1 (0 = mirror), emissive [r,g,b] + emissiveStrength (glows,
			//   blooms), opacity (<1 = see-through), alphaMode OPAQUE|MASK|BLEND, alphaCutoff, doubleSided,
			//   castShadows, uvScale/uvOffset (tiling), and textures (Texture or file path): baseTexture,
			//   normalTexture (+normalScale, normalFlipY for DirectX maps), metallicRoughnessTexture (G rough, B metal),
			//   roughnessTexture, metallicTexture, occlusionTexture, emissiveTexture. Reuse Material objects in @Fields.
			//   Prefer tessellation for surface relief. It changes the silhouette and casts shadows.
			//   def stone = gpu.material(heightTexture: heightMap, tessellation: 8, heightScale: 0.02)
			//   Use position:3 normal:3 uv:2 triangles with matching normals and UVs along shared edges.
			//   The red channel controls displacement. White rises by heightScale in object units.
			//   Use 1..64 segments per triangle edge. Start low on dense meshes as cost grows quadratically.
			//   If parallax occlusion mapping is requested, set tessellation to 0. The outline stays flat.
			//   Parallax heightScale uses texture-tile units (0.05 default). parallaxShadows: false skips self-shadowing.
			//   Layers: clearcoat 0..1 + clearcoatRoughness (0.05) for car paint, lacquer, coated plastic;
			//   sheen (color, or a number for white) + sheenRoughness (0.5) for velvet, cloth, felt.
			// Lights (max 16; change their fields any time, light.remove()):
			//   pbr.sun([x,y,z])  toward the sun; soft shadows; sun.angles(azimuthDeg, elevationDeg); sun.intensity=3
			//   pbr.pointLight([x,y,z], color, intensity[, range])   pbr.spotLight(pos, target, color, intensity, angleDeg)
			//   pbr.directionalLight(dir, color, intensity) (no shadows)   light.color/intensity/position/direction
			//   Intensity 1 lights a white surface to 1.0 (point/spot at 1 m, falling off with distance squared).
			//   Shadows fit the casters; for big worlds use sun.shadowArea(center, radius) around the player.
			//   sun.shadowSoftness (0 hard..8), sun.shadowBias (raise if stripes), pbr.shadowMapSize (2048)
			// Environment (reflections + ambient light + background): pbr.environment("studio") default soft boxes,
			//   "sky" (follows the first sun: animate sun.angles for day/night), a color, or an equirectangular
			//   panorama path (.hdr best, .png/.jpg ok): pbr.environment(Res.file('res/hdri/park.hdr').path)
			//   pbr.environmentIntensity, pbr.environmentRotation (deg), pbr.background = "environment"|color|"none",
			//   pbr.backgroundBlur 0..1 (blurred product-shot backdrop), pbr.backgroundIntensity
			// Camera/look: pbr.fov (45, like gpu.orbit), near, far, or pbr.camera(view, projection); pbr.exposure (1),
			//   pbr.bloom (0.06; 0 off), pbr.toneMapping "aces"|"neutral" (true product colors)|"reinhard"|"linear".
			//   Draw HUD in draw(g2d) or gpu.sprite after pbr.render.
			// Fidelity (defaults already look good; change only what the scene needs):
			//   pbr.antialiasing "msaa" (default) | "fxaa" | "msaa+fxaa" | "none", pbr.msaaSamples 2|4|8 (4);
			//     cut-out (MASK) leaves and fences get smooth edges from MSAA automatically.
			//   pbr.ambientOcclusion true (default) | false | strength 0..3; pbr.aoRadius meters (0.5; match scene
			//     scale: 0.05 for a tabletop, 2 for buildings). Darkens creases and contacts in ambient light.
			//   pbr.contactShadows true (0.3 m) | false | meters: fine sun shadows where objects touch.
			//   Fog: pbr.fog density per meter (0 off; 0.01 haze, 0.05 thick), pbr.fogColor "environment"|color,
			//     pbr.fogHeight meters for ground fog that thins upward (0 = even), pbr.fogBase (ground y).
			//   Depth of field: pbr.focusOn([x,y,z]) (follows the camera) or pbr.focusDistance = m (0 off),
			//     pbr.aperture 1 gentle .. 3 macro.
			//   Grading: pbr.saturation (1), pbr.contrast (1), pbr.temperature -1 cool..1 warm, pbr.vignette 0..1.
			// Checking a scene: pbr.debug = "albedo"|"normal"|"metallic"|"roughness"|"occlusion"|"shadow"|"direct"|
			//   "indirect"|"ao" (back to "none"); pbr.stats describes the last frame (draws, triangles, lights,
			//   shadows, effects on).
			// Shaders (cached by source; build them in setup or keep them in @Field variables):
			//   Shader s = gpu.shader(frag)          fullscreen pass; frag gets `in vec2 uv;` (0..1, bottom-left)
			//                                        and writes `out vec4 fragColor;`
			//   Shader s = gpu.shader(vert, frag)    meshes; attributes use layout(location = N)
			//   Shader s = gpu.shader(vert, control, evaluation, frag)   tessellation, 3 vertices per triangle patch
			//   s.set("uColor", 1, 0.5, 0)  s.set("uMvp", mat4)  s.set("uTex", textureOrTarget)
			//   Declared uniforms uTime, uDelta, uFrame, uResolution (vec2), uMouse (vec2/vec4,
			//   gl_FragCoord pixels; z = pressed) are filled automatically (Shadertoy iTime/iResolution/iMouse too).
			// Drawing (into the screen, or a target inside gpu.into(target) { ... }):
			//   gpu.draw(s)                          fullscreen
			//   gpu.draw(s, mesh)                    a mesh
			//   gpu.draw(s, mesh, instances)         one copy per instance (sprites, particles, tiles)
			//   gpu.draw(s, mesh, count)             `count` copies, gl_InstanceID in the shader
			//   gpu.clear(r,g,b)  gpu.depthTest(true)  gpu.blend("alpha"|"add"|"none")  gpu.cull(true)
			// Meshes (layout "position:3 normal:3 uv:2" -> locations 0,1,2):
			//   gpu.cube()  gpu.sphere(32)  gpu.plane()  gpu.quad()       built in, cached
			//   Mesh m = gpu.mesh("position:2 color:3", floats[, indices])   m.update(floats)  m.mode("lines")
			//   Instances inst = gpu.instances("offset:2 color:4", floats)   inst.update(floats) each frame;
			//   instance attributes take the locations after the mesh's (3, 4, ... for built-in meshes)
			// Textures and targets (create in setup):
			//   gpu.texture(bufferedImage | "path/or/url.png")   gpu.texture(w,h)   gpu.floatTexture(w,h[,rgba])
			//   tex.update(img)  tex.nearest()  tex.repeat()
			//   RenderTarget t = gpu.target(w,h[,float])   gpu.into(t) { ... }   gpu.pass(s, t)   t.texture
			//   PingPong sim = gpu.pingPong(w,h)   gpu.step(s, sim, "uState")  (reads sim.read, writes, swaps)
			// Math: Mat4.perspective(fovDeg, aspect, near, far) / gpu.perspective(fovDeg, near, far),
			//   Mat4.lookAt(ex,ey,ez, cx,cy,cz, 0,1,0), Mat4.identity().translate(x,y,z).rotateY(a).scale(s),
			//   proj * view * model, m.inverse(), gpu.ortho() (pixel space, y down)
			// Raw OpenGL also works in setup/render: import static org.lwjgl.opengl.GL40.*
			//
			// Example (animated GPU background + 2D HUD):
			// @groovy.transform.Field Shader bg
			// void setup(Gpu gpu) {
			//     gpu.pipelinedReadback = true
			//     bg = gpu.shader('''
			//         in vec2 uv; out vec4 fragColor; uniform float uTime;
			//         void main() { fragColor = vec4(0.5 + 0.5 * cos(uTime + uv.xyx + vec3(0, 2, 4)), 1.0); }''')
			// }
			// void render(Gpu gpu) { gpu.draw(bg) }

			void tick(Float delta){
			    // Called every frame with delta time in seconds (approx). Update game state here.
			}

			void draw(Graphics2D g2d){
			    // 2D drawing (on top of the GPU frame when render() is defined).
			    // g2d.setColor(java.awt.Color.BLACK);
			    // g2d.fillRect(0, 0, (uiWidth as int), (uiHeight as int));
			}

			void destroy(){
			    // GPU scripts run this once on the OpenGL thread at graph stop or canvas close,
			    // after the last render and before automatic GPU cleanup. Setup may not have run.
			    // Other scripts run this when the canvas is destroyed.
			}

			void mouseDown(ButtonType button){
			    // Mouse button pressed (mouseX/mouseY hold the position).
			}

			void mouseUp(ButtonType button){
			    // Mouse button released.
			}

			void scroll(int amount){
			    // Mouse wheel scrolled; positive is scroll up in most cases.
			}

			void keyDown(KeyEvent e){
			    // Key pressed; check e.getKeyCode().
			}

			void keyUp(KeyEvent e){
			    // Key released.
			}""";
}
