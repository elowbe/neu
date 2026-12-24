package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.json.JSONObject;
import org.json.JSONTokener;

import com.jinteractive.input.Controller;
import com.jinteractive.input.GameInput;
import com.jinteractive.input.InputSource;
import com.loom.ProjectResources;
import com.loom.gpu.CanvasGpuRenderer;
import com.neoloom.main.GraphRuntimeJarBuilder;
import com.neoloom.runtime.Res;

import groovy.lang.GroovyShell;
import groovy.lang.Script;

/** Runs the actual agent example. Pass -Ddriving.frame=path.png to also test OpenGL 4.0. */
public final class CanvasExamplesTest {
	@Test
	void standaloneGpuExamples() throws Throwable {
		checkStandalone(resource("driving.groovy"));
		// MagicHand stores Groovy as one escaped string, on a canvas or a connected Text node.
		for (String line : resource("magichand-examples.txt").lines().toList()) {
			if (!line.contains("void render(Gpu gpu)")) continue;
			String command = line.startsWith("set @canvas") ? "set @canvas \"script\" " : "set ";
			String quoted = line.substring(line.indexOf(command) + command.length());
			checkStandalone((String) new JSONTokener(quoted).nextValue());
		}
	}

	private static String resource(String name) throws IOException {
		try (var in = CanvasExamplesTest.class.getResourceAsStream("/mcp/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static void checkStandalone(String source) throws Throwable {
		check(source.contains("gpu.pipelinedReadback = true"), "Missing pipeline in " + source.lines().findFirst());
		Script script = compileSource(source);
		if (System.getProperty("driving.frame") != null) {
			script.setProperty("globals", new HashMap<>(Map.of("celebrate_trigger", true)));
			render(script);
		}
	}

	@Test
	void regression() throws Throwable {
		Path work = Files.createTempDirectory("neu-starters");
		Path root = Files.createDirectory(work.resolve("res"));
		ProjectResources.setRoot(root);
		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		new ResourceMcpTools(token -> work).registerProjectWriter(server, token -> root, token -> null);
		server.start(0);
		try {
			var client = new McpClient(server.endpoint(), server.issueToken());
			for (String name : CanvasExamples.names()) {
				var write = client.callTool("write_resource", new JSONObject().put("canvas_example", name)
						.put("path", "res/examples/" + name + ".groovy"), Duration.ofSeconds(10));
				check(!write.isError(), write.text());
			}
			testDriving();
			testExamples(root);
			if (Boolean.getBoolean("canvas.export")) testExport(work, root);
		} finally {
			server.stop();
			ProjectResources.setRoot(null);
			ProjectSubmoduleMcpToolsTest.deleteTree(work);
		}
		System.out.println("CanvasExamplesTest passed");
	}

	private static void testDriving() throws IOException {
		Script script = compile("driving");
		Script course = (Script) script.getProperty("course");
		List<?> mesh = (List<?>) course.invokeMethod("ribbon", 320);
		List<?> points = (List<?>) mesh.get(0);
		List<?> indices = (List<?>) mesh.get(1);
		check(points.size() == 321 * 10 && indices.size() == 320 * 6, "Mesh size");
		for (int i = 0; i < 10; i++) {
			if (i % 5 != 4) check(Math.abs(value(points, i) - value(points, i + 3200)) < 1e-6, "Open seam");
		}
		for (int i = 0; i < indices.size(); i += 3) {
			int a = (int) value(indices, i) * 5, b = (int) value(indices, i+1) * 5, c = (int) value(indices, i+2) * 5;
			double normalY = (value(points, b+2)-value(points, a+2)) * (value(points, c)-value(points, a))
					- (value(points, b)-value(points, a)) * (value(points, c+2)-value(points, a+2));
			check(normalY > 0, "Folded or inverted triangle at " + i);
		}
		drive(script, 60, 60, KeyEvent.VK_W, KeyEvent.VK_LEFT);
		double left = field(script, "x");
		check(left < 0 && field(script, "z") < 0, "Left input or forward direction inverted");
		drive(script, 1, 60, KeyEvent.VK_R);
		drive(script, 30, 30, KeyEvent.VK_UP, KeyEvent.VK_D);
		check(Math.abs(field(script, "x") + left) < .02, "Asymmetric or frame-dependent handling");
		double fast = field(script, "speed");
		drive(script, 30, 60);
		check(field(script, "speed") < fast && Math.abs(field(script, "steer")) < .01, "Release");
		drive(script, 60, 60, KeyEvent.VK_SPACE);
		check(field(script, "speed") == 0, "Braking through zero");
		drive(script, 1, 60, KeyEvent.VK_R);
		drive(script, 60, 60, KeyEvent.VK_S, KeyEvent.VK_D);
		check(field(script, "z") > 0 && field(script, "heading") < 0, "Reverse steering");
		drive(script, 1, 60, KeyEvent.VK_R);
		check(field(script, "x") == 0 && field(script, "z") == 0 && field(script, "heading") == 0, "Reset");
		drive(script, 60, 60, List.of(Controller.virtual(1, "gamepad", Map.of("leftX", -1, "rt", 1), List.of())));
		check(Math.abs(field(script, "x") - left) < .02, "Equivalent gamepad controls");
		drive(script, 1, 60, List.of(Controller.virtual(1, "gamepad", Map.of(), List.of("start"))));
		check(field(script, "speed") == 0 && field(script, "x") == 0, "Controller reset");
		drive(script, 60, 60, List.of(Controller.virtual(1, "wheel", Map.of("steering", .5), List.of()),
				Controller.virtual(2, "pedals", Map.of("throttle", .5), List.of())));
		check(field(script, "x") > 0 && field(script, "speed") > 0 && field(script, "speed") < fast,
				"Wheel and separate analog pedal");
		drive(script, 60, 60, List.of(Controller.virtual(2, "pedals", Map.of("brake", .6), List.of())));
		check(field(script, "speed") == 0, "Wheel brake");

		// Advertise both modes in a simulated input source. No physical output is possible.
		var wheel = new Controller(1, -1, "Test wheel", "wheel", 0, 0, 1, 0, 0,
				Map.of("steering", .25), Set.of(), false, true, true, "off", "");
		var devices = List.of(wheel);
		drive(script, 2, 60, devices, KeyEvent.VK_F);
		drive(script, 2, 60, devices);
		check(field(script, "feedbackWheel") == wheel.id(), "Centering persists after key up");
		drive(script, 1, 60, devices, KeyEvent.VK_T);
		drive(script, 2, 60, devices);
		check(field(script, "feedbackWheel") == wheel.id()
				&& Boolean.TRUE.equals(((Script) script.getProperty("driver")).getProperty("useTrueForce")),
				"TRUEFORCE replaces centering and persists after key up");
		drive(script, 1, 60, devices, KeyEvent.VK_T);
		check(field(script, "feedbackWheel") == 0, "Second press stops feedback");
		drive(script, 1, 60, devices, KeyEvent.VK_F);
		drive(script, 1, 60, List.of(new Controller(1, -2, "Replacement", "wheel", 0, 0, 1, 0, 0,
				wheel.axes(), Set.of(), false, true, true, "off", "")));
		check(field(script, "feedbackWheel") == 0, "Feedback stays off on a replacement wheel");
	}

	private static void testExamples(Path root) throws Throwable {
		String path = System.getProperty("driving.frame");
		for (String name : CanvasExamples.names()) {
			Script example = compile(name);
			if (path == null) continue;
			BufferedImage frame = render(example);
			if (name.equals("driving")) {
				javax.imageio.ImageIO.write(frame, "png", new java.io.File(path));
				Path model = root.resolve("examples/driving/models/car.json");
				String original = Files.readString(model);
				try {
					JSONObject edited = new JSONObject(original).put("paint", List.of(0.1, 0.3, 1));
					Files.writeString(model, edited.toString());
					BufferedImage blue = render(compile(name));
					int changed = 0;
					for (int y = 0; y < frame.getHeight(); y++) {
						for (int x = 0; x < frame.getWidth(); x++) {
							if (frame.getRGB(x,y) != blue.getRGB(x,y)) changed++;
						}
					}
					check(changed > 1000, "Changing only model data did not affect the render");
				} finally {
					Files.writeString(model, original);
				}
			}
		}
	}

	private static void testExport(Path work, Path root) throws Exception {
		Path jar = work.resolve("sample.jar");
		GraphRuntimeJarBuilder.build("{}", jar, root);
		try (var loader = new java.net.URLClassLoader(new java.net.URL[] { jar.toUri().toURL() },
				ClassLoader.getPlatformClassLoader())) {
			ClassLoader previous = Thread.currentThread().getContextClassLoader();
			try {
				Thread.currentThread().setContextClassLoader(loader);
				loader.loadClass("com.loom.ProjectResources").getMethod("extractFromClasspath", ClassLoader.class, Path.class)
						.invoke(null, loader, work.resolve("cache"));
				Class<?> res = loader.loadClass("com.neoloom.runtime.Res");
				check(res.getMethod("json", String.class).invoke(null, "res/examples/driving/models/car.json")
						instanceof java.util.Map, "Packaged model");
				Object driver = res.getMethod("script", String.class).invoke(null, "res/examples/driving/logic/controls.groovy");
				check(driver.getClass().getDeclaredField("speed") != null, "Packaged helper");
			} finally {
				Thread.currentThread().setContextClassLoader(previous);
			}
		}
	}

	private static Script compile(String name) throws IOException {
		return compileSource(Res.text("res/examples/" + name + ".groovy"));
	}

	private static Script compileSource(String source) {
		Script script = new GroovyShell().parse("import java.awt.*; import java.awt.event.*; "
				+ "import com.jinteractive.gui.*; import com.jinteractive.main.*; import com.jinteractive.math.*; "
				+ "import com.loom.graph.*; import com.loom.*; import com.loom.gpu.*; import groovy.transform.Field;\n"
				+ source);
		script.setProperty("globals", new HashMap<>());
		script.setProperty("keysDown", Set.of());
		script.setProperty("input", GameInput.EMPTY);
		script.setProperty("uiWidth", 960);
		script.setProperty("uiHeight", 600);
		script.run();
		return script;
	}

	private static BufferedImage render(Script script) throws Throwable {
		try (var renderer = new CanvasGpuRenderer(g -> {
			script.invokeMethod("setup", g);
			check(g.isPipelinedReadback(), "Canvas setup must enable pipelined readback");
		},
				g -> script.invokeMethod("render", g), message -> { throw new AssertionError(message); })) {
			var frame = renderer.frame(960, 600, 0, 0, false, 15000);
			check(frame != null, "Missing first frame");
			if (!script.getMetaClass().respondsTo(script, "tick").isEmpty()) drive(script, 2, 60, KeyEvent.VK_W);
			check(renderer.frame(960, 600, 0, 0, false, 5000) != null, "Missing second frame");
			return frame;
		}
	}

	private static void drive(Script script, int frames, int fps, Integer... keys) {
		drive(script, frames, fps, List.of(), keys);
	}

	private static void drive(Script script, int frames, int fps, List<Controller> devices, Integer... keys) {
		script.setProperty("keysDown", Set.of(keys));
		InputSource source = new InputSource();
		source.simulate(List.of());
		source.setFocused(true);
		try (var reader = source.open()) {
			for (int code : keys) source.key(code, true);
			source.simulate(devices);
			for (int i = 0; i < frames; i++) {
				script.setProperty("input", reader.read());
				script.invokeMethod("tick", 1f / fps);
			}
		}
	}

	private static double field(Script script, String name) {
		return ((Number) ((Script) script.getProperty("driver")).getProperty(name)).doubleValue();
	}

	private static double value(List<?> data, int i) {
		return ((Number) data.get(i)).doubleValue();
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
