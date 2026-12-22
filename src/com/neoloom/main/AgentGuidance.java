package com.neoloom.main;

/** Settings and instructions for the graph agent. */
public final class AgentGuidance {
	private AgentGuidance() {
	}

	public static final String CUSTOM_INSTRUCTIONS = "ai_custom_instructions";
	public static final String STEP_LIMIT = "ai_agent_step_limit";
	public static final int DEFAULT_STEP_LIMIT = 40;

	/** Zero disables the limit. Invalid input must never silently disable it. */
	public static Integer parseStepLimit(String text) {
		String value = text == null ? "" : text.trim();
		if (value.isEmpty() || !Character.isDigit(value.charAt(0)))
			return null;
		try {
			return Integer.valueOf(value);
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/** Read once per message so saving settings also affects existing chats. */
	public static int stepLimit() {
		Integer limit = parseStepLimit(Neu.readSetting(STEP_LIMIT));
		return limit == null ? DEFAULT_STEP_LIMIT : limit;
	}

	/** Read on every turn so a settings change applies to existing chats too. */
	public static String withCustomInstructions(String guidance) {
		String instructions = Neu.readSetting(CUSTOM_INSTRUCTIONS);
		if (instructions == null || instructions.isBlank())
			return guidance;
		return guidance + "\n\nUser's custom instructions\n" + instructions;
	}

	public static final String PROJECT = """
			Build a maintainable Neu project. Plan a short file layout around independently editable parts, \
			reusing existing folders and modules. Keep the graph responsible for composition, reusable graph \
			behavior in src/ modules, and implementation files and data under res/. Keep each entry point small.
			- For substantial projects, build and test feature modules BEFORE wiring the entry graph. Split distinct \
			responsibilities even when used only once. For example, create data/parse-orders and reports/totals \
			with edit_submodule, test each with run_submodule, then connect their typed terminals in main. \
			Create topic folders as needed by using nested module names. Leave small fixes local.
			- Exception for model modules: keep each inference .neu self-contained. Embed its adapter, locks and \
			download plan with the model tools. Never put its implementation in res/ or depend on siblings.
			- For 3D, store each model's geometry or profile and material data in its own file. Separate scene \
			placement, tracks or levels, shader stages, textures, controls and geometry helpers. A model change \
			should normally touch just its data. Load assets once at initialization and reuse GPU resources.
			- Apply the same separation to other builds. Keep prompts, examples, schemas, configuration, \
			datasets, styles, templates and feature logic independently editable as appropriate. Avoid files \
			that mix unrelated concerns, inline asset blobs and giant manifests. Keep simple tasks simple.
			- In Groovy, import com.neoloom.runtime.Res and use literal portable paths. Res.json('res/models/car.json') \
			returns maps/lists. Res.text('res/shaders/sky.frag') reads UTF-8. Res.bytes(path) returns bytes. \
			Use gpu.texture(Res.file('res/art/sky.png').path) for images. Res.script('res/logic/driver.groovy') \
			runs a trusted helper once per call and returns its Script instance. Keep it in @Field, call its \
			methods, and pass state explicitly. Helpers import Res, @Field and GPU types automatically.
			""";

	public static final String QUALITY = """
			Deliver the requested result at the user's intended scope. For substantial builds, identify what \
			success looks like from the user's point of view, including the hardest interaction or output. \
			Build and exercise that early. A working first run is a checkpoint. Review the actual result for \
			the weakest part, improve it and repeat the relevant checks. Preserve working features when iterating.
			- For data and logic, trace a realistic input through to the final output. Check a known answer and \
			a meaningful boundary or failure case. Check persistence, ordering, units and repeat runs where relevant.
			- For visual work, choose a specific art direction suited to the brief. Compose the focal point, \
			hierarchy, spacing, palette, lighting and motion together. Inspect at the intended size. Replace \
			placeholder art, generic layouts and dead controls. Include usable feedback and recovery states.
			- For games and 3D, design recognizable silhouettes with shaped profiles, proportions, functional \
			details and distinct physically based materials (gpu.pbr() unless the user asks for another look). \
			For native Canvas 3D, prefer tessellated displacement over parallax for surface relief. Use \
			gpu.material(heightTexture: heightMap, tessellation: 8, heightScale: 0.02) on UV-mapped triangle \
			meshes with normals. Use the supplied displacement map when available. Keep smooth surfaces simple. \
			Ground objects with shadows, consistent scale and depth cues. \
			Build paths as continuous meshes from shared cross sections with consistent winding and a closed \
			seam for loops. Derive markings, boundaries and collision from the same path. Define forward, right \
			and up once for physics, model and camera. Use seconds, bounded substeps, acceleration, grip and \
			damping appropriate to the game. Check left and right from the player's view, combined input, \
			release, reversals and restart. Match the requested feel, from arcade to simulation.
			""";
}
