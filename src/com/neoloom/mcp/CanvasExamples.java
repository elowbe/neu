package com.neoloom.mcp;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Standalone graphs use inline examples. Projects install an entry script and its editable assets. */
final class CanvasExamples {
	private static final Pattern SCRIPT = Pattern.compile(
			"(?m)^# canvas_example: (\\w+)\\Rset @canvas \"script\" (.+)$");
	private static final String BASE = "/mcp/canvas/";
	private static final List<String> INDEX = index();

	private CanvasExamples() {
	}

	private static String bundled(String file) throws IOException {
		try (InputStream in = CanvasExamples.class.getResourceAsStream(file)) {
			if (in == null) throw new IOException("Missing Neu example file " + file);
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static List<String> index() {
		try {
			return bundled(BASE + "index.txt").lines().filter(line -> !line.isBlank()).toList();
		} catch (IOException ignored) {
			return List.of();
		}
	}

	static List<String> names() {
		return INDEX.stream().filter(path -> path.endsWith("/main.groovy"))
				.map(path -> path.substring(0, path.indexOf('/'))).toList();
	}

	/** The entry is main.groovy. Other keys are relative to the new companion directory. */
	static Map<String, String> projectFiles(String name, String folder) throws IOException {
		if (!names().contains(name)) throw new IOException("Choose a canvas_example from " + names());
		Map<String, String> result = new LinkedHashMap<>();
		for (String path : INDEX) {
			if (path.startsWith(name + "/")) {
				String source = bundled(BASE + path);
				if (path.endsWith(".groovy")) {
					source = source.replace("res/canvas/scene/", folder.replace("'", "\\'") + "/");
				}
				result.put(path.substring(name.length() + 1), source);
			}
		}
		return result;
	}

	static final String GPU_PIPELINE = "For every real-time native UiCanvas, set gpu.pipelinedReadback = true "
			+ "in setup(Gpu gpu) and keep it enabled when adapting examples. Let UiCanvas present each GPU frame.";

	private static final String SOURCE_NODE = """
			source = create ReadFile
			set @source "filePath" "res/canvas/scene.groovy"
			connect @source "output" @canvas "script"
			""";

	static final String PROJECT_CANVAS = GPU_PIPELINE + "\n" + """
			Project UiCanvas: keep the entry script small. Load each model, level, shader and behavior from \
			its own res/ file. Write dependencies first, then the entry. Alternatively write_resource with \
			canvas_example creates the entry and a sibling folder of editable files in one call. Use \
			resource_map to locate a part, read and patch just that part. Connect only the entry:
			win = create UiWindow
			canvas = create UiCanvas
			connect @win "ui" @canvas "parent"
			set @canvas "width" 800
			set @canvas "height" 500
			""" + SOURCE_NODE;

	static String projectExample(String example) {
		Matcher match = SCRIPT.matcher(example);
		if (!match.find()) return example;
		String name = match.group(1);
		return example.substring(0, match.start()) + SOURCE_NODE.stripTrailing() + example.substring(match.end())
				+ "\nSeparate write_resource call before running the graph:\n"
				+ "{\"path\":\"res/canvas/scene.groovy\",\"canvas_example\":\"" + name + "\"}"
				+ "\nFiles beside the entry under res/canvas/scene/: " + parts(name);
	}

	private static String parts(String name) {
		return String.join(", ", INDEX.stream().filter(path -> path.startsWith(name + "/"))
				.map(path -> path.substring(name.length() + 1)).filter(path -> !path.equals("main.groovy")).toList());
	}

	static String drivingReference(boolean project) {
		String intro = """
				UiCanvas driving reference. Adapt these parts to the brief. This is a handling and mesh study. \
				Finish the course, environment, rules, feedback and art direction for the requested game.
				Use input.axis for simultaneous keyboard, gamepad, steering wheel and pedal bindings. \
				Inspect InputDevices for separate pedals or reversed axes, then tune [rest,full] in the bindings.
				In this example, F toggles centering and T toggles Logitech TRUEFORCE on slot 1. \
				Keep feedback opt-in and check the driver's capabilities. Simulated playtests cannot verify motor output.
				""";
		if (project) {
			return intro + "Use canvas_example=\"driving\" in write_resource.\n" + PROJECT_CANVAS
					+ "Edit separately under res/canvas/scene/: " + parts("driving") + "\n"
					+ "models/car.json defines shape profiles and colors. geometry/loft.groovy builds the meshes. "
					+ "tracks/club.json shapes the road. logic/controls.groovy handles the vehicle.\n";
		}
		try {
			return intro + "Set this Groovy source on the UiCanvas script input.\n"
					+ bundled("/mcp/driving.groovy") + "\n--- End of Groovy source ---\n";
		} catch (IOException ignored) {
			return "";
		}
	}
}
