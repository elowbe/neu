package com.neoloom.mcp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Stream;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.gpu.Model;
import com.neoloom.mcp.McpServer.CallContext;
import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;

/**
 * Blender tools for the agent, served while Blender's MCP add-on is reachable
 * (see {@link BlenderBridge}): run bpy code, read the scene, look at a render of
 * an asset, and export it as a model file that a UiCanvas loads with
 * {@code gpu.model(...)}. The tools are hidden from tools/list while Blender is
 * not running, so the agent only plans with Blender when it can use it.
 * <p>
 * Renders and exports go through temporary files, so Blender must run on this
 * computer. Exports land in the project's res/ (in a Neu project) or next to the
 * graph, and are checked with the same loader the canvas uses.
 */
public final class BlenderMcpTools {
	private static final int DEFAULT_TIMEOUT_SECONDS = 120;
	private static final int MAX_TIMEOUT_SECONDS = 900;
	private static final int MAX_TEXT_CHARS = 60_000;
	static final List<String> FORMATS = List.of("glb", "obj", "stl");

	private final BlenderBridge blender;
	private final Function<String, Path> projectResources;
	private final Function<String, Path> baseDir;

	/**
	 * @param projectResources the res/ folder of the run's Neu project, or null
	 *                         outside a project (or when writes are not allowed)
	 * @param baseDir          the folder relative export paths resolve against
	 *                         outside a project; null means the home folder
	 */
	public BlenderMcpTools(BlenderBridge blender, Function<String, Path> projectResources,
			Function<String, Path> baseDir) {
		this.blender = blender;
		this.projectResources = projectResources;
		this.baseDir = baseDir;
	}

	public void registerAll(McpServer server) {
		tools().forEach(server::addTool);
	}

	List<Tool> tools() {
		List<Tool> tools = new ArrayList<>();
		tools.add(new Tool("blender_python", "Run Python in Blender",
				"Runs Python (bpy) inside the Blender the user has open and returns what it reports. Assign a "
						+ "JSON-friendly dict to `result` to send values back (result = {\"name\": obj.name}); "
						+ "print() output is returned too, and errors come back as a traceback. Use it to model 3D "
						+ "assets: bpy.ops.mesh.primitive_* and bmesh for geometry, modifiers (bevel, subdivision, "
						+ "mirror, solidify, array), and Principled BSDF materials (base color, metallic, "
						+ "roughness, emission). Build each asset in its own collection named after it, with its "
						+ "base on z = 0 (Blender is Z-up, -Y is the front), real-world scale in meters and a "
						+ "game-friendly triangle count. The scene may hold the user's own work: never delete or "
						+ "change objects you did not create unless the user asks. Code runs on Blender's main "
						+ "thread, so keep each call short (under a minute).",
				schema(new JSONObject().put("code", prop("string", "Python to run. bpy is not imported for you."))
						.put("timeout_seconds", prop("integer", "Seconds to wait for Blender (default "
								+ DEFAULT_TIMEOUT_SECONDS + ", max " + MAX_TIMEOUT_SECONDS + ")."))),
				annotations(false), this::python, this::available));

		tools.add(new Tool("blender_scene", "Blender scene",
				"Lists what is in the open Blender scene: the file, collections, and each object with its type, "
						+ "collection, location, rotation, scale, dimensions, parent, visibility, materials and "
						+ "(for meshes) vertex, face and triangle counts and modifiers. Call it before building "
						+ "so you know what the user already has.",
				schema(new JSONObject().put("collection",
						prop("string", "Only list objects in this collection (and its children)."))),
				annotations(true), this::scene, this::available));

		tools.add(new Tool("blender_view", "View in Blender",
				"Renders a picture of objects in Blender from a camera that frames them, and shows it to you, so "
						+ "you can check an asset's shape, proportions and materials before exporting it. Only the "
						+ "chosen objects are rendered, under neutral studio lights; the scene is left as it was. "
						+ "Check several angles (front, side, three-quarter, top) and fix what looks wrong.",
				schema(new JSONObject()
						.put("objects", new JSONObject().put("type", "array").put("items", new JSONObject().put(
								"type", "string")).put("description", "Object names to show (their children too)."))
						.put("collection", prop("string", "Show this collection instead of named objects. With "
								+ "neither, every visible object is shown."))
						.put("yaw", prop("number", "Degrees around the vertical axis: 0 looks at the front (from "
								+ "-Y), 90 from the right (+X), 180 from behind. Default 35."))
						.put("pitch", prop("number", "Degrees above the horizon: 0 level, 90 straight down. "
								+ "Default 20."))
						.put("size", prop("integer", "Image width and height in pixels (default 640, max 1024)."))
						.put("engine", new JSONObject().put("type", "string")
								.put("enum", new JSONArray().put("eevee").put("workbench").put("cycles"))
								.put("description", "eevee (default) shows materials as exported; workbench is "
										+ "fastest and shows only shapes and viewport colors; cycles is slow."))),
				annotations(true), this::view, this::available));

		tools.add(new Tool("blender_export", "Export from Blender",
				"Exports objects from Blender as a model file for a UiCanvas to load with gpu.model(path) in setup "
						+ "and draw with pbr.draw inside pbr.render. Use .glb (materials and textures in one file); .obj (with .mtl and "
						+ "textures beside it) and .stl (shape only) also work. Converts to Y-up and applies "
						+ "modifiers, then loads the file the way the canvas will and reports its parts, "
						+ "triangles and size. In a Neu project the path must be under res/, e.g. "
						+ "res/models/robot.glb; otherwise it is relative to the graph's folder.",
				schema(new JSONObject().put("path", prop("string", "Where to write the file, ending in .glb, .obj "
						+ "or .stl."))
						.put("objects", new JSONObject().put("type", "array").put("items", new JSONObject().put(
								"type", "string")).put("description", "Object names to export (their children too)."))
						.put("collection", prop("string", "Export this collection instead of named objects. With "
								+ "neither, every visible object is exported."))
						.put("overwrite", prop("boolean", "Replace existing files (default false).")), "path"),
				annotations(false), this::export, this::available));
		return tools;
	}

	static String prompt(boolean blenderConnected, String blenderAddress) {
		return "\n\n" + (blenderConnected ? BLENDER_CONNECTED
				: BLENDER_MISSING.formatted(blenderAddress));
	}

	static final String BLENDER_CONNECTED = """
			3D assets with Blender: Blender is open and connected (blender_python, blender_scene, blender_view, \
			blender_export). When a native Neu 3D build needs models (characters, creatures, vehicles, buildings, \
			furniture, props, weapons, plants, terrain pieces), anything a few built-in primitives would only \
			approximate, make them in Blender instead of hand-writing vertex arrays:
			1. Call blender_scene first. The scene may hold the user's own work: build each asset in a new \
			collection named after it and never change or delete objects you did not make unless asked.
			2. Model with blender_python in short steps: shaped silhouettes and proportions, bevels and \
			subdivision where they help, Principled BSDF materials (base color, metallic, roughness, emission) \
			per distinct surface. Meters, Z up, -Y is the front, the base on z = 0 at the origin, scale applied. \
			Keep each asset game-ready (usually under 20k triangles).
			3. Look at it with blender_view from the front, the side and the angle the game camera will use, and \
			refine until it reads well at that size.
			4. blender_export it as .glb (in a project under res/models/), then in the UiCanvas load it once in \
			setup with gpu.model(path) and draw it inside pbr.render { } with pbr.draw(model, transform) for \
			physically based materials, lights and shadows (gpu.pbr(), the default), or with gpu.render(model, view, transform) \
			only if the user asked for a non-PBR look. model.fitOnGround(size) scales and grounds it, gpu.orbit frames it, \
			gpu.contactShadow grounds it visually without pbr, and model.parts exposes its materials. Principled \
			BSDF base color, metallic, roughness, emission and normal maps carry over to pbr. Re-export with overwrite=true after changes; the canvas reloads on the next run.
			Simple shapes (floors, walls, boxes, balls, particles) can still use gpu.cube(), gpu.plane() and \
			gpu.sphere(). Browser apps use the exported .glb with a web 3D library instead.""";

	static final String BLENDER_MISSING = """
			Blender is not connected (nothing answers on %s), so there are no blender_* tools this run. Build \
			3D geometry in the canvas script, or load existing .glb, .gltf, .obj or .stl files with gpu.model. If \
			the user asks for Blender, tell them to open Blender 5.1 or newer with Blender Lab's MCP add-on \
			enabled and its server started, then ask again.""";

	private boolean available(CallContext context) {
		return blender.isListening();
	}

	// ---------------------------------------------------------------- tools

	private ToolResult python(JSONObject args, CallContext context) throws IOException {
		String code = args.optString("code", "");
		if (code.isBlank())
			return ToolResult.error("Pass the Python to run as code.");
		JSONObject reply = blender.execute(code, timeout(args));
		return reply(reply);
	}

	private ToolResult scene(JSONObject args, CallContext context) throws IOException {
		JSONObject params = new JSONObject().put("collection", args.optString("collection", ""));
		return reply(blender.execute(SELECTION + params(params) + SCENE, 60));
	}

	private ToolResult view(JSONObject args, CallContext context) throws IOException {
		Path dir = Files.createTempDirectory("neu-blender-view");
		try {
			Path image = dir.resolve("view.png");
			String engine = args.optString("engine", "eevee").toLowerCase(Locale.ROOT);
			if (!List.of("eevee", "workbench", "cycles").contains(engine))
				return ToolResult.error("engine must be eevee, workbench or cycles.");
			JSONObject params = targets(args).put("path", image.toAbsolutePath().toString())
					.put("yaw", args.optDouble("yaw", 35)).put("pitch", args.optDouble("pitch", 20))
					.put("size", Math.max(64, Math.min(1024, args.optInt("size", 640)))).put("engine", engine);
			JSONObject reply = blender.execute(SELECTION + params(params) + VIEW, MAX_TIMEOUT_SECONDS);
			if (!"ok".equals(reply.optString("status")))
				return reply(reply);
			if (!Files.isRegularFile(image))
				return ToolResult.error("Blender rendered but no image appeared at " + image + ". Blender must run "
						+ "on this computer (it is configured as " + blender.address() + ").");
			JSONObject result = reply.optJSONObject("result");
			return ToolResult.image(result == null ? "Rendered." : "Rendered " + result.toString(), Files.readAllBytes(image),
					"image/png");
		} finally {
			deleteTree(dir);
		}
	}

	private ToolResult export(JSONObject args, CallContext context) throws IOException {
		String path = args.optString("path", "").strip();
		String extension = path.contains(".") ? path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)
				: "";
		if (!FORMATS.contains(extension))
			return ToolResult.error("End the path in .glb, .obj or .stl (got '" + path + "').");
		Path target;
		try {
			target = target(path, context);
		} catch (IOException e) {
			return ToolResult.error(e.getMessage());
		}
		boolean overwrite = args.optBoolean("overwrite", false);
		if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !overwrite)
			return ToolResult.error(path + " already exists. Use overwrite=true to replace it.");

		Path dir = Files.createTempDirectory("neu-blender-export");
		try {
			Path staged = dir.resolve(target.getFileName().toString());
			JSONObject params = targets(args).put("path", staged.toAbsolutePath().toString()).put("format", extension);
			JSONObject reply = blender.execute(SELECTION + params(params) + EXPORT, MAX_TIMEOUT_SECONDS);
			if (!"ok".equals(reply.optString("status")))
				return reply(reply);
			if (!Files.isRegularFile(staged))
				return ToolResult.error("Blender reported success but wrote no file. Blender must run on this "
						+ "computer (it is configured as " + blender.address() + ").");
			List<Path> produced;
			try (Stream<Path> files = Files.list(dir)) {
				produced = files.sorted().toList();
			}
			for (Path file : produced) {
				Path destination = target.resolveSibling(file.getFileName().toString());
				if (Files.isSymbolicLink(destination) || Files.isDirectory(destination))
					return ToolResult.error("Cannot replace a link or folder: " + destination);
				if (!destination.equals(target) && Files.exists(destination, LinkOption.NOFOLLOW_LINKS) && !overwrite)
					return ToolResult.error(destination.getFileName() + " (written with the model) already exists "
							+ "next to it. Use overwrite=true to replace it.");
			}
			List<Path> written = new ArrayList<>();
			for (Path file : produced) {
				Path destination = target.resolveSibling(file.getFileName().toString());
				Files.copy(file, destination, StandardCopyOption.REPLACE_EXISTING);
				written.add(destination);
			}
			String inspected;
			try {
				inspected = Model.inspect(target.toString());
			} catch (IOException | RuntimeException e) {
				return ToolResult.error("Exported " + target + ", but Neu cannot load it: " + e.getMessage());
			}
			StringBuilder text = new StringBuilder("Exported ").append(path).append(" (")
					.append(Files.size(target)).append(" bytes)");
			List<String> extras = written.stream().filter(file -> !file.equals(target))
					.map(file -> file.getFileName().toString()).toList();
			if (!extras.isEmpty())
				text.append(" with ").append(String.join(", ", extras));
			JSONObject result = reply.optJSONObject("result");
			if (result != null)
				text.append("\nBlender: ").append(result);
			text.append("\nAs loaded by gpu.model: ").append(inspected);
			text.append("\n").append(CanvasExamples.GPU_PIPELINE)
					.append(" In setup initialize pbr = gpu.pbr() and model = gpu.model(")
					.append(projectResources.apply(context.token()) != null ? "Res.file('" + path + "').path"
							: "'" + target.toString().replace("\\", "/") + "'")
					.append("). After setting the camera, draw with pbr.render { pbr.draw(model, model.fitOnGround(size)) }.");
			return ToolResult.ok(text.toString());
		} finally {
			deleteTree(dir);
		}
	}

	// ---------------------------------------------------------------- helpers

	/** Where an export goes: under res/ in a project, else relative to the graph's folder (or home). */
	Path target(String path, CallContext context) throws IOException {
		Path res = projectResources.apply(context.token());
		if (res != null)
			return ResourceMcpTools.resourceTarget(res, path, true);
		Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
		Path base = baseDir == null ? null : baseDir.apply(context.token());
		String expanded = path.startsWith("~/") ? home.resolve(path.substring(2)).toString() : path;
		Path target = (base == null ? home : base).resolve(expanded).toAbsolutePath().normalize();
		if (!target.startsWith(home))
			throw new IOException("Export inside your home folder, e.g. next to the graph (models/name.glb).");
		Files.createDirectories(target.getParent());
		return target;
	}

	private static JSONObject targets(JSONObject args) {
		JSONObject params = new JSONObject();
		JSONArray objects = args.optJSONArray("objects");
		params.put("objects", objects == null ? new JSONArray() : objects);
		params.put("collection", args.optString("collection", ""));
		return params;
	}

	/** Python that decodes params without quoting problems. */
	private static String params(JSONObject params) {
		return "P = json.loads(base64.b64decode('"
				+ Base64.getEncoder().encodeToString(params.toString().getBytes(StandardCharsets.UTF_8))
				+ "').decode('utf-8'))\n";
	}

	private static ToolResult reply(JSONObject reply) {
		StringBuilder text = new StringBuilder();
		boolean ok = "ok".equals(reply.optString("status"));
		if (ok) {
			Object result = reply.opt("result");
			text.append(result instanceof JSONObject json && json.isEmpty() ? "Done (result is empty)."
					: "result: " + (result instanceof JSONObject json ? json.toString(1) : String.valueOf(result)));
		} else {
			text.append("Blender error:\n").append(reply.optString("message", reply.toString()));
		}
		if (!reply.optString("stdout").isEmpty())
			text.append("\nstdout:\n").append(reply.optString("stdout"));
		if (!reply.optString("stderr").isEmpty())
			text.append("\nstderr:\n").append(reply.optString("stderr"));
		String out = text.length() > MAX_TEXT_CHARS
				? text.substring(0, MAX_TEXT_CHARS) + "… [" + (text.length() - MAX_TEXT_CHARS) + " more chars]"
				: text.toString();
		return ok ? ToolResult.ok(out) : ToolResult.error(out);
	}

	private static int timeout(JSONObject args) {
		return Math.max(1, Math.min(MAX_TIMEOUT_SECONDS, args.optInt("timeout_seconds", DEFAULT_TIMEOUT_SECONDS)));
	}

	private static void deleteTree(Path dir) {
		try (Stream<Path> files = Files.walk(dir)) {
			files.sorted(Comparator.reverseOrder()).forEach(file -> {
				try {
					Files.deleteIfExists(file);
				} catch (IOException ignored) {
					// Temp files; the OS cleans up the rest.
				}
			});
		} catch (IOException ignored) {
			// Nothing to clean.
		}
	}

	private static JSONObject schema(JSONObject properties, String... required) {
		return NeuMcpTools.schema(properties, required);
	}

	private static JSONObject prop(String type, String description) {
		return NeuMcpTools.prop(type, description);
	}

	private static JSONObject annotations(boolean readOnly) {
		return new JSONObject().put("readOnlyHint", readOnly).put("openWorldHint", false);
	}

	// ---------------------------------------------------------------- Python

	/** Shared imports and the object picker; P is defined after it. */
	private static final String SELECTION = """
			import bpy, json, base64, math, mathutils
			GEOMETRY = {'MESH', 'CURVE', 'SURFACE', 'META', 'FONT', 'CURVES', 'POINTCLOUD', 'VOLUME', 'GREASEPENCIL', 'GPENCIL'}
			def picked(P):
			    names = P.get('objects') or []
			    collection = P.get('collection') or ''
			    if names:
			        missing = [n for n in names if n not in bpy.data.objects]
			        if missing:
			            raise ValueError('No object named ' + ', '.join(missing))
			        out = []
			        for name in names:
			            o = bpy.data.objects[name]
			            for x in [o] + list(o.children_recursive):
			                if x not in out:
			                    out.append(x)
			        return out
			    if collection:
			        c = bpy.data.collections.get(collection)
			        if c is None:
			            raise ValueError('No collection named ' + collection + '. Collections: '
			                             + ', '.join(x.name for x in bpy.data.collections))
			        return list(c.all_objects)
			    return [o for o in bpy.context.scene.objects if o.visible_get()]
			""";

	private static final String SCENE = """
			scene = bpy.context.scene
			r3 = lambda v: [round(x, 4) for x in v]
			def tree(c):
			    return {'name': c.name, 'objects': len(c.objects), 'children': [tree(x) for x in c.children]}
			objects = picked(P) if P.get('collection') else list(scene.objects)
			listed = []
			for o in objects[:300]:
			    e = {'name': o.name, 'type': o.type, 'collections': [c.name for c in o.users_collection],
			         'location': r3(o.location), 'rotation_deg': r3([math.degrees(a) for a in o.rotation_euler]),
			         'scale': r3(o.scale), 'dimensions': r3(o.dimensions),
			         'parent': o.parent.name if o.parent else None, 'visible': o.visible_get(),
			         'materials': [s.material.name for s in o.material_slots if s.material]}
			    if o.type == 'MESH':
			        m = o.data
			        e.update({'vertices': len(m.vertices), 'faces': len(m.polygons),
			                  'triangles': sum(len(p.vertices) - 2 for p in m.polygons),
			                  'modifiers': [x.type for x in o.modifiers]})
			    listed.append(e)
			result = {'file': bpy.data.filepath or '(unsaved)', 'blender': bpy.app.version_string, 'scene': scene.name,
			          'unit_scale': scene.unit_settings.scale_length, 'collections': tree(scene.collection),
			          'object_count': len(objects), 'objects': listed,
			          'materials': [m.name for m in bpy.data.materials][:200]}
			if len(objects) > 300:
			    result['note'] = 'Only the first 300 objects are listed; pass collection to narrow it.'
			""";

	private static final String VIEW = """
			scene = bpy.context.scene
			render = scene.render
			objs = [o for o in picked(P) if o.type in GEOMETRY]
			if not objs:
			    raise ValueError('Nothing to show: no visible geometry among the chosen objects')
			depsgraph = bpy.context.evaluated_depsgraph_get()
			points = []
			for o in objs:
			    e = o.evaluated_get(depsgraph)
			    points += [e.matrix_world @ mathutils.Vector(c) for c in e.bound_box]
			lo = mathutils.Vector([min(p[i] for p in points) for i in range(3)])
			hi = mathutils.Vector([max(p[i] for p in points) for i in range(3)])
			center = (lo + hi) / 2
			radius = max((hi - lo).length / 2, 1e-4)
			yaw, pitch = math.radians(P['yaw']), math.radians(max(-89.0, min(89.0, P['pitch'])))
			fov = math.radians(40)
			distance = radius / math.sin(fov / 2) * 1.1
			direction = mathutils.Vector((math.sin(yaw) * math.cos(pitch), -math.cos(yaw) * math.cos(pitch), math.sin(pitch)))
			made = []
			def new_object(name, data):
			    o = bpy.data.objects.new(name, data)
			    scene.collection.objects.link(o)
			    made.append((o, data))
			    return o
			cam_data = bpy.data.cameras.new('NeuViewCamera')
			cam_data.angle = fov
			cam_data.clip_start = max(distance - radius * 2, distance * 0.001)
			cam_data.clip_end = distance + radius * 4
			cam = new_object('NeuViewCamera', cam_data)
			cam.location = center + direction * distance
			cam.rotation_euler = (center - cam.location).to_track_quat('-Z', 'Y').to_euler()
			saved = {'camera': scene.camera, 'engine': render.engine, 'x': render.resolution_x, 'y': render.resolution_y,
			         'pct': render.resolution_percentage, 'path': render.filepath,
			         'format': render.image_settings.file_format, 'film': render.film_transparent}
			hidden = []
			restore = []
			try:
			    keep = set(objs)
			    for o in scene.objects:
			        if ((o.type in GEOMETRY and o not in keep) or o.type == 'LIGHT') and not o.hide_render:
			            o.hide_render = True
			            hidden.append(o)
			    for name, energy, rot in (('NeuViewKey', 3.0, (math.radians(50), 0, math.radians(-35) + yaw)),
			                              ('NeuViewFill', 1.0, (math.radians(65), 0, math.radians(150) + yaw))):
			        sun = bpy.data.lights.new(name, 'SUN')
			        sun.energy = energy
			        sun.angle = math.radians(8)
			        new_object(name, sun).rotation_euler = rot
			    scene.camera = cam
			    engines = {e.identifier for e in render.bl_rna.properties['engine'].enum_items}
			    if P['engine'] == 'cycles':
			        render.engine = 'CYCLES'
			        restore.append((scene.cycles, 'samples', scene.cycles.samples))
			        scene.cycles.samples = 32
			    elif P['engine'] == 'workbench':
			        render.engine = 'BLENDER_WORKBENCH'
			        shading = scene.display.shading
			        for attr, value in (('light', 'STUDIO'), ('color_type', 'MATERIAL')):
			            restore.append((shading, attr, getattr(shading, attr)))
			            setattr(shading, attr, value)
			    else:
			        render.engine = 'BLENDER_EEVEE_NEXT' if 'BLENDER_EEVEE_NEXT' in engines else 'BLENDER_EEVEE'
			        if hasattr(scene.eevee, 'taa_render_samples'):
			            restore.append((scene.eevee, 'taa_render_samples', scene.eevee.taa_render_samples))
			            scene.eevee.taa_render_samples = 16
			    world = scene.world
			    if world is None:
			        world = bpy.data.worlds.new('NeuViewWorld')
			        made.append((None, world))
			        scene.world = world
			        restore.append((scene, 'world', None))
			    if not world.use_nodes:
			        restore.append((world, 'color', tuple(world.color)))
			        world.color = (0.35, 0.37, 0.4)
			    render.resolution_x = render.resolution_y = int(P['size'])
			    render.resolution_percentage = 100
			    render.film_transparent = False
			    render.image_settings.file_format = 'PNG'
			    render.filepath = P['path']
			    bpy.ops.render.render(write_still=True)
			    used = render.engine
			finally:
			    for o in hidden:
			        o.hide_render = False
			    for owner, attr, value in reversed(restore):
			        setattr(owner, attr, value)
			    scene.camera = saved['camera']
			    render.engine = saved['engine']
			    render.resolution_x, render.resolution_y = saved['x'], saved['y']
			    render.resolution_percentage = saved['pct']
			    render.filepath = saved['path']
			    render.image_settings.file_format = saved['format']
			    render.film_transparent = saved['film']
			    for o, data in made:
			        if o is not None:
			            bpy.data.objects.remove(o)
			        if isinstance(data, bpy.types.Camera):
			            bpy.data.cameras.remove(data)
			        elif isinstance(data, bpy.types.Light):
			            bpy.data.lights.remove(data)
			        elif isinstance(data, bpy.types.World):
			            bpy.data.worlds.remove(data)
			size = hi - lo
			result = {'objects': [o.name for o in objs][:50], 'engine': used,
			          'size_m': [round(x, 3) for x in size], 'center': [round(x, 3) for x in center]}
			""";

	private static final String EXPORT = """
			layer = bpy.context.view_layer
			objs = [o for o in picked(P) if o.type in GEOMETRY or o.type in ('EMPTY', 'ARMATURE')]
			if not any(o.type in GEOMETRY for o in objs):
			    raise ValueError('Nothing to export: no geometry among the chosen objects')
			skipped = [o.name for o in objs if not o.visible_get()]
			objs = [o for o in objs if o.visible_get()]
			selected = [o for o in layer.objects if o.select_get()]
			active = layer.objects.active
			try:
			    for o in selected:
			        o.select_set(False)
			    for o in objs:
			        o.select_set(True)
			    layer.objects.active = objs[0]
			    if P['format'] == 'glb':
			        bpy.ops.export_scene.gltf(filepath=P['path'], export_format='GLB', use_selection=True,
			                                  export_apply=True, export_yup=True)
			    elif P['format'] == 'obj':
			        bpy.ops.wm.obj_export(filepath=P['path'], export_selected_objects=True, apply_modifiers=True,
			                              forward_axis='NEGATIVE_Z', up_axis='Y', export_materials=True,
			                              path_mode='COPY')
			    else:
			        bpy.ops.wm.stl_export(filepath=P['path'], export_selected_objects=True, apply_modifiers=True,
			                              forward_axis='NEGATIVE_Z', up_axis='Y')
			finally:
			    for o in objs:
			        o.select_set(False)
			    for o in selected:
			        try:
			            o.select_set(True)
			        except RuntimeError:
			            pass
			    layer.objects.active = active
			result = {'exported': [o.name for o in objs][:100]}
			if skipped:
			    result['skipped_hidden'] = skipped[:50]
			""";
}
