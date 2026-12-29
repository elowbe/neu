package com.loom.gpu;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL12.GL_TEXTURE_MAX_LEVEL;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL32.*;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import groovy.lang.Closure;

/**
 * Physically based rendering for UiCanvas scripts: {@code gpu.pbr()}. Draws
 * meshes and models with metallic-roughness materials (the glTF model), direct
 * lights (sun, point, spot) with soft shadows from the sun, image-based
 * lighting from an environment (built-in studio or sky, a color, or an
 * equirectangular .hdr/.png/.jpg panorama), screen-space ambient occlusion
 * and contact shadows, MSAA (and optional FXAA) anti-aliasing, height fog,
 * depth of field, then HDR bloom, color grading, exposure and filmic tone
 * mapping into the current target.
 *
 * <pre>
 * &#64;Field Pbr pbr
 * &#64;Field Model car
 * void setup(Gpu gpu) {
 *     gpu.pipelinedReadback = true
 *     pbr = gpu.pbr()
 *     pbr.environment("sky")       // or "studio", a Color, or Res.file('res/hdri/hall.hdr').path
 *     pbr.sun([0.5, 1, 0.3])       // toward the sun; casts soft shadows
 *     car = gpu.model(Res.file('res/models/car.glb').path)
 * }
 * void render(Gpu gpu) {
 *     pbr.camera(Mat4.lookAt(0, 1.5, 4, 0, 0.5, 0, 0, 1, 0))
 *     pbr.render {
 *         pbr.draw(car, car.fitOnGround(2))
 *         pbr.draw(gpu.plane(), Mat4.scaling(20, 1, 20), [color: [0.5, 0.5, 0.5], roughness: 0.9])
 *     }
 * }
 * </pre>
 *
 * Draws are collected inside {@link #render(Closure)} and rendered when it
 * returns: a shadow pass, a depth/normal prepass with ambient occlusion, the
 * environment background, opaque and cut-out surfaces (multisampled), then
 * see-through ones back to front, then depth of field, bloom and tone mapping. World
 * units are meters with +Y up. Settings and lights persist between frames.
 */
public final class Pbr implements GpuResource {
	/** Most lights a scene can hold (suns, point and spot lights together). */
	public static final int MAX_LIGHTS = 16;
	private static final int SPECULAR_LEVELS = 6, SPECULAR_WIDTH = 256, SKY_WIDTH = 512, IRRADIANCE_WIDTH = 64;

	private final Gpu gpu;
	private boolean deleted;

	// camera
	private Mat4 view = Mat4.lookAt(0, 1.5, 4, 0, 0.5, 0, 0, 1, 0);
	private Mat4 projection;
	private float fov = 45, near = 0.05f, far = 1000;

	// look
	private float exposure = 1, bloom = 0.06f, environmentIntensity = 1, environmentRotation, backgroundBlur,
			backgroundIntensity = 1;
	private String toneMapping = "aces", debug = "none";
	private float[] backgroundColor; // linear; null = environment
	private boolean transparentBackground;
	private int shadowMapSize = 2048;

	// fidelity
	private float ambientOcclusion = 1, aoRadius = 0.5f, contactShadows = 0.3f;
	private String antialiasing = "msaa";
	private int msaaSamples = 4;
	private float fogDensity, fogHeight, fogBase;
	private float[] fogColor; // linear; null = from the environment
	private float focusDistance, aperture = 1;
	private float[] focusPoint;
	private float saturation = 1, contrast = 1, temperature, vignette;

	// lights
	private final List<Light> lights = new ArrayList<>();

	// environment
	private String envMode = "studio";
	private float[] envColor = { 1, 1, 1 };
	private String envPath;
	private Texture envTexture;
	private String envKey;
	private float[] skyGround = { 0.32f, 0.29f, 0.26f };

	// GPU resources (created on first render)
	private RenderTarget skySource, irradiance, hdr;
	private final List<RenderTarget> bloomChain = new ArrayList<>();
	private Texture imageSource, specular, shadowMap;
	private int[] specularFbos;
	private int shadowFbo, shadowSize;
	private Shader patchSurface, patchDepth, patchPrepass;
	private boolean hasPatches;
	private Shader envShader, prefilterShader, irradianceShader, pbrShader, depthShader, backgroundShader,
			downShader, upShader, toneShader, prepassShader, aoShader, blurShader, resolveShader, dofShader, fxaaShader;
	private RenderTarget gbuffer, aoTarget, aoBlur, dofTarget, ldr;
	private int msaaFbo, msaaColor, msaaDepth, msaaWidth, msaaHeight, msaaActive, sceneFbo;
	private boolean msaaFailed;
	private final Map<String, Texture> pathTextures = new HashMap<>();

	// frame
	private record Item(Mesh mesh, Mat4 transform, Material material, boolean vertexColor, float[] bounds) {
		boolean displaced() {
			return material.getTessellation() > 0 && material.heightTexture != null && material.getHeightScale() > 0;
		}

		float[] shadowBounds() {
			if (!displaced())
				return bounds;
			float[] expanded = bounds.clone(), m = transform.m;
			for (int i = 0; i < 3; i++) {
				float extent = material.getHeightScale() * (float) Math.sqrt(
						m[i] * m[i] + m[i + 4] * m[i + 4] + m[i + 8] * m[i + 8]);
				expanded[i] -= extent;
				expanded[i + 3] += extent;
			}
			return expanded;
		}
	}

	private final List<Item> items = new ArrayList<>();
	private boolean recording;
	private String stats = "nothing rendered yet";

	Pbr(Gpu gpu) {
		this.gpu = gpu;
	}

	// ================================================================ camera

	public Mat4 getView() {
		return view;
	}

	/** The camera's view matrix (e.g. Mat4.lookAt or gpu.orbit). */
	public void setView(Mat4 view) {
		if (view == null)
			throw new IllegalArgumentException("view is null");
		this.view = view;
	}

	/** Sets the view matrix; returns this. */
	public Pbr camera(Mat4 view) {
		setView(view);
		return this;
	}

	/** Sets view and projection; returns this. */
	public Pbr camera(Mat4 view, Mat4 projection) {
		setView(view);
		this.projection = projection;
		return this;
	}

	/** Camera at (ex, ey, ez) looking at (tx, ty, tz), +Y up. */
	public Pbr lookAt(double ex, double ey, double ez, double tx, double ty, double tz) {
		return camera(Mat4.lookAt(ex, ey, ez, tx, ty, tz, 0, 1, 0));
	}

	/** The projection used: the one set, or a perspective from fov, near and far with the target's aspect. */
	public Mat4 getProjection() {
		return projection != null ? projection : Mat4.perspective(fov, gpu.getAspect(), near, far);
	}

	/** A custom projection matrix; null goes back to fov/near/far. */
	public void setProjection(Mat4 projection) {
		this.projection = projection;
	}

	public float getFov() {
		return fov;
	}

	/** Vertical field of view in degrees (45 default, matching gpu.orbit). */
	public void setFov(double degrees) {
		fov = (float) Math.max(1, Math.min(170, degrees));
	}

	public float getNear() {
		return near;
	}

	public void setNear(double near) {
		this.near = (float) Math.max(1e-4, near);
	}

	public float getFar() {
		return far;
	}

	public void setFar(double far) {
		this.far = (float) Math.max(near * 2, far);
	}

	/** Camera position in world space, from the view matrix. */
	public float[] getCameraPosition() {
		float[] inv = view.inverse().m;
		return new float[] { inv[12], inv[13], inv[14] };
	}

	// ================================================================ lights

	/** A sun high in the sky (toward [0.45, 1, 0.35]) with soft shadows, intensity 3. */
	public Light sun() {
		return sun(new float[] { 0.45f, 1, 0.35f });
	}

	/** A sun; direction points from the scene toward the sun. Casts shadows, warm white, intensity 3. */
	public Light sun(Object direction) {
		return sun(direction, new float[] { 1f, 0.96f, 0.9f }, 3);
	}

	public Light sun(Object direction, Object color, double intensity) {
		Light light = add(new Light(this, Light.Type.DIRECTIONAL));
		light.setDirection(direction).setColor(color).setIntensity(intensity).setCastShadows(true);
		return light;
	}

	/** A directional light without shadows (fill or rim light); direction points toward the light. */
	public Light directionalLight(Object direction, Object color, double intensity) {
		Light light = add(new Light(this, Light.Type.DIRECTIONAL));
		light.setDirection(direction).setColor(color).setIntensity(intensity);
		return light;
	}

	/** A bulb at position shining in all directions; it fades out by an automatic range. */
	public Light pointLight(Object position, Object color, double intensity) {
		return pointLight(position, color, intensity, 0);
	}

	/** A bulb at position that fades out completely at range (meters). */
	public Light pointLight(Object position, Object color, double intensity, double range) {
		Light light = add(new Light(this, Light.Type.POINT));
		light.setPosition(position).setColor(color).setIntensity(intensity).setRange(range);
		return light;
	}

	/** A cone of light from position toward the point target; outerAngle is the half-angle in degrees. */
	public Light spotLight(Object position, Object target, Object color, double intensity, double outerAngle) {
		Light light = add(new Light(this, Light.Type.SPOT));
		light.setPosition(position).aim(target).setColor(color).setIntensity(intensity).setOuterAngle(outerAngle)
				.setInnerAngle(outerAngle * 0.75);
		return light;
	}

	private Light add(Light light) {
		if (lights.size() >= MAX_LIGHTS)
			throw new IllegalStateException("A PBR scene holds at most " + MAX_LIGHTS
					+ " lights; reuse lights (light.position = ...) or remove some (light.remove())");
		lights.add(light);
		return light;
	}

	void removeLight(Light light) {
		lights.remove(light);
	}

	/** The scene's lights (read-only); change them through their own properties. */
	public List<Light> getLights() {
		return Collections.unmodifiableList(lights);
	}

	public void clearLights() {
		lights.clear();
	}

	// ================================================================ environment

	/**
	 * The light that surrounds the scene, reflected by every surface and shown
	 * as the background: "studio" (soft boxes in a gray room, the default),
	 * "sky" (daylight that follows the first sun), a file path or URL of an
	 * equirectangular panorama (.hdr keeps real brightness; .png/.jpg work too),
	 * a display color (java.awt.Color or [r, g, b]) for even ambient light, or a
	 * Texture holding a panorama.
	 */
	public Pbr environment(Object environment) {
		if (environment instanceof CharSequence) {
			String s = environment.toString().trim();
			String lower = s.toLowerCase(Locale.ROOT);
			if (lower.equals("studio") || lower.equals("sky")) {
				envMode = lower;
			} else if (lower.equals("none") || lower.equals("black")) {
				envMode = "color";
				envColor = new float[] { 0, 0, 0 };
			} else {
				envMode = "image";
				envPath = s;
			}
		} else if (environment instanceof RenderTarget || environment instanceof Texture) {
			envMode = "texture";
			envTexture = environment instanceof RenderTarget ? ((RenderTarget) environment).getTexture()
					: (Texture) environment;
		} else if (environment != null) {
			float[] c = Material.rgba(GpuValues.floats(environment), 1, true);
			envMode = "color";
			envColor = new float[] { c[0], c[1], c[2] };
		} else {
			throw new IllegalArgumentException("environment is null");
		}
		envKey = null;
		return this;
	}

	public void setEnvironment(Object environment) {
		environment(environment);
	}

	/** "studio", "sky", "color", "image" or "texture". */
	public String getEnvironment() {
		return envMode.equals("image") ? envPath : envMode;
	}

	public float getEnvironmentIntensity() {
		return environmentIntensity;
	}

	/** Brightness of environment lighting and background (1 default; 0 leaves only the lights). */
	public void setEnvironmentIntensity(double intensity) {
		environmentIntensity = (float) Math.max(0, intensity);
	}

	public float getEnvironmentRotation() {
		return environmentRotation;
	}

	/** Turns the environment around the vertical axis, in degrees. */
	public void setEnvironmentRotation(double degrees) {
		environmentRotation = (float) degrees;
	}

	/** Ground color of the "sky" environment (display color). */
	public void setSkyGround(Object color) {
		float[] c = Material.rgba(GpuValues.floats(color), 1, true);
		skyGround = new float[] { c[0], c[1], c[2] };
		envKey = null;
	}

	/**
	 * What fills the screen behind the objects: "environment" (default), a
	 * display color (java.awt.Color or [r, g, b]), or "none" / "transparent"
	 * to keep what was drawn before pbr.render (or show through with
	 * gpu.opaque = false).
	 */
	public void setBackground(Object background) {
		if (background instanceof CharSequence) {
			String s = background.toString().toLowerCase(Locale.ROOT);
			switch (s) {
			case "environment", "env", "sky" -> {
				backgroundColor = null;
				transparentBackground = false;
			}
			case "none", "transparent" -> {
				backgroundColor = null;
				transparentBackground = true;
			}
			default -> throw new IllegalArgumentException(
					"background must be \"environment\", \"none\" or a color, not \"" + background + "\"");
			}
		} else if (background == null) {
			backgroundColor = null;
			transparentBackground = true;
		} else {
			float[] c = Material.rgba(GpuValues.floats(background), 1, true);
			backgroundColor = new float[] { c[0], c[1], c[2] };
			transparentBackground = false;
		}
	}

	public Object getBackground() {
		return transparentBackground ? "none" : backgroundColor == null ? "environment" : backgroundColor.clone();
	}

	public float getBackgroundBlur() {
		return backgroundBlur;
	}

	/** 0 sharp .. 1 fully blurred environment background (product-shot look). */
	public void setBackgroundBlur(double blur) {
		backgroundBlur = (float) Math.max(0, Math.min(1, blur));
	}

	public float getBackgroundIntensity() {
		return backgroundIntensity;
	}

	/** Brightness of the visible background only (lighting is unchanged). */
	public void setBackgroundIntensity(double intensity) {
		backgroundIntensity = (float) Math.max(0, intensity);
	}

	// ================================================================ post-processing

	public float getExposure() {
		return exposure;
	}

	/** Brightness multiplier before tone mapping (1 default; 2 is one stop brighter). */
	public void setExposure(double exposure) {
		this.exposure = (float) Math.max(0, exposure);
	}

	public float getBloom() {
		return bloom;
	}

	/** Glow around bright areas: 0 off, 0.06 default (subtle), 0.3 dreamy. */
	public void setBloom(double bloom) {
		this.bloom = (float) Math.max(0, Math.min(1, bloom));
	}

	public String getToneMapping() {
		return toneMapping;
	}

	/** "aces" (filmic, default), "neutral" (keeps product colors true), "reinhard" or "linear" (clip). */
	public void setToneMapping(String mode) {
		String m = mode == null ? "aces" : mode.toLowerCase(Locale.ROOT);
		if (!List.of("aces", "neutral", "reinhard", "linear", "none").contains(m))
			throw new IllegalArgumentException("toneMapping must be aces, neutral, reinhard or linear");
		toneMapping = m.equals("none") ? "linear" : m;
	}

	public String getDebug() {
		return debug;
	}

	/**
	 * Shows one ingredient instead of the lit image, to find what looks wrong:
	 * "none", "albedo", "normal", "metallic", "roughness", "occlusion" (the
	 * material's and the screen's together), "shadow" (sun and contact
	 * shadows), "direct", "indirect" or "ao" (screen-space occlusion alone).
	 */
	public void setDebug(String view) {
		String v = view == null ? "none" : view.toLowerCase(Locale.ROOT);
		if (debugIndex(v) < 0)
			throw new IllegalArgumentException(
					"debug must be none, albedo, normal, metallic, roughness, occlusion, shadow, direct, indirect or ao");
		debug = v;
	}

	private static int debugIndex(String v) {
		return List.of("none", "albedo", "normal", "metallic", "roughness", "occlusion", "shadow", "direct",
				"indirect", "ao").indexOf(v);
	}

	public int getShadowMapSize() {
		return shadowMapSize;
	}

	/** Shadow map resolution in texels (2048 default; 4096 for crisper shadows over large areas). */
	public void setShadowMapSize(int size) {
		shadowMapSize = Math.max(256, Math.min(8192, Integer.highestOneBit(Math.max(1, size))));
	}

	// ================================================================ fidelity

	public float getAmbientOcclusion() {
		return ambientOcclusion;
	}

	/**
	 * Screen-space ambient occlusion: creases, corners and the ground around
	 * objects receive less surrounding light. true / 1 (default), false / 0 off,
	 * up to 3 for a heavier look. Affects environment light only.
	 */
	public void setAmbientOcclusion(Object strength) {
		ambientOcclusion = amount(strength, 1, 3);
	}

	public float getAoRadius() {
		return aoRadius;
	}

	/** How far (meters) surfaces shade each other for ambient occlusion (0.5 default). */
	public void setAoRadius(double meters) {
		aoRadius = (float) Math.max(0.01, meters);
	}

	public float getContactShadows() {
		return contactShadows;
	}

	/**
	 * Screen-space contact shadows for the sun: fills the small gaps the shadow
	 * map misses where objects touch. true (0.3 m, default), false / 0 off, or
	 * the ray length in meters.
	 */
	public void setContactShadows(Object length) {
		contactShadows = amount(length, 0.3f, 10);
	}

	public String getAntialiasing() {
		return antialiasing;
	}

	/**
	 * Edge smoothing: "msaa" (multisampled geometry edges, the default), "fxaa"
	 * (cheap post filter that also softens shader aliasing), "msaa+fxaa", or
	 * "none". true / false mean "msaa" / "none".
	 */
	public void setAntialiasing(Object mode) {
		if (mode instanceof Boolean) {
			antialiasing = (Boolean) mode ? "msaa" : "none";
			return;
		}
		String m = mode == null ? "none" : mode.toString().toLowerCase(Locale.ROOT).replace(" ", "");
		m = switch (m) {
		case "off", "false" -> "none";
		case "fxaa+msaa", "both" -> "msaa+fxaa";
		default -> m;
		};
		if (!List.of("msaa", "fxaa", "msaa+fxaa", "none").contains(m))
			throw new IllegalArgumentException("antialiasing must be msaa, fxaa, msaa+fxaa or none");
		antialiasing = m;
	}

	public int getMsaaSamples() {
		return msaaSamples;
	}

	/** Samples per pixel for MSAA: 2, 4 (default) or 8 (limited to what the GPU supports). */
	public void setMsaaSamples(int samples) {
		msaaSamples = Math.max(2, Math.min(8, Integer.highestOneBit(Math.max(2, samples))));
	}

	public float getFog() {
		return fogDensity;
	}

	/** Fog density per meter: 0 off (default), 0.01 light haze, 0.05 thick, 0.2 dense. */
	public void setFog(double density) {
		fogDensity = (float) Math.max(0, density);
	}

	public Object getFogColor() {
		return fogColor == null ? "environment" : fogColor.clone();
	}

	/** "environment" (default: lit by the surroundings and the sun) or a display color used as is. */
	public void setFogColor(Object color) {
		if (color == null || "environment".equalsIgnoreCase(String.valueOf(color))) {
			fogColor = null;
			return;
		}
		float[] c = Material.rgba(GpuValues.floats(color), 1, true);
		fogColor = new float[] { c[0], c[1], c[2] };
	}

	public float getFogHeight() {
		return fogHeight;
	}

	/** Height fog: meters above fogBase over which the fog halves (0 default: the same everywhere). */
	public void setFogHeight(double meters) {
		fogHeight = (float) Math.max(0, meters);
	}

	public float getFogBase() {
		return fogBase;
	}

	/** Height (y) where the fog has its full density (0 default). */
	public void setFogBase(double y) {
		fogBase = (float) y;
	}

	public float getFocusDistance() {
		return focusDistance;
	}

	/** Depth of field: the distance (meters from the camera) in sharp focus; 0 turns it off (default). */
	public void setFocusDistance(double meters) {
		focusDistance = (float) Math.max(0, meters);
		focusPoint = null;
	}

	/** Depth of field focused on a world point, followed as the camera moves; null turns it off. */
	public Pbr focusOn(Object point) {
		if (point == null) {
			focusPoint = null;
			focusDistance = 0;
			return this;
		}
		float[] p = GpuValues.floats(point);
		if (p.length < 3)
			throw new IllegalArgumentException("focusOn needs a point [x, y, z]");
		focusPoint = new float[] { p[0], p[1], p[2] };
		return this;
	}

	public float getAperture() {
		return aperture;
	}

	/** Depth of field strength: 1 default (gentle), 3 macro-like shallow focus, 0 off. */
	public void setAperture(double aperture) {
		this.aperture = (float) Math.max(0, Math.min(10, aperture));
	}

	public float getSaturation() {
		return saturation;
	}

	/** Color grading: 0 gray, 1 unchanged (default), 1.3 vivid. */
	public void setSaturation(double saturation) {
		this.saturation = (float) Math.max(0, Math.min(3, saturation));
	}

	public float getContrast() {
		return contrast;
	}

	/** Color grading around middle gray: 0.8 flat, 1 unchanged (default), 1.2 punchy. */
	public void setContrast(double contrast) {
		this.contrast = (float) Math.max(0.3, Math.min(2.5, contrast));
	}

	public float getTemperature() {
		return temperature;
	}

	/** White balance: -1 cool/blue .. 0 neutral (default) .. 1 warm/orange. */
	public void setTemperature(double temperature) {
		this.temperature = (float) Math.max(-1, Math.min(1, temperature));
	}

	public float getVignette() {
		return vignette;
	}

	/** Darkened corners like a camera lens: 0 off (default), 0.3 subtle, 1 strong. */
	public void setVignette(double vignette) {
		this.vignette = (float) Math.max(0, Math.min(1, vignette));
	}

	private static float amount(Object value, float on, float max) {
		if (value instanceof Boolean)
			return (Boolean) value ? on : 0;
		if (value == null)
			return 0;
		double d = value instanceof Number ? ((Number) value).doubleValue() : Double.parseDouble(value.toString());
		return (float) Math.max(0, Math.min(max, d));
	}

	/** What the last frame drew, for checking a scene. */
	public String getStats() {
		return stats;
	}

	// ================================================================ materials

	/** A material from properties, e.g. material(color: Color.RED, metallic: 1, roughness: 0.2). */
	public Material material(Map<String, ?> properties) {
		return new Material(properties);
	}

	public Material material() {
		return new Material();
	}

	// ================================================================ drawing

	/** Collects the closure's pbr.draw calls, then renders them into the current target. */
	public void render(Closure<?> scene) {
		begin();
		boolean ok = false;
		try {
			if (scene.getMaximumNumberOfParameters() > 0)
				scene.call(this);
			else
				scene.call();
			ok = true;
		} finally {
			if (ok)
				end();
			else
				abort();
		}
	}

	/** Java-friendly form of {@link #render(Closure)}. */
	public void render(Runnable scene) {
		begin();
		boolean ok = false;
		try {
			scene.run();
			ok = true;
		} finally {
			if (ok)
				end();
			else
				abort();
		}
	}

	/** Starts collecting draws; finish with {@link #end()} (prefer pbr.render { ... }). */
	public void begin() {
		check();
		if (recording)
			throw new IllegalStateException("pbr.render is already running; do not nest it");
		items.clear();
		recording = true;
	}

	private void abort() {
		recording = false;
		items.clear();
	}

	/** Draws a model with its own materials (including its normal, metallic-roughness, occlusion and emissive maps). */
	public void draw(Model model, Mat4 transform) {
		draw(model, transform, null);
	}

	/** Draws every part of a model with one material (a Material or a property map), or its own when null. */
	public void draw(Model model, Mat4 transform, Object material) {
		recordingCheck();
		model.check();
		Material override = material == null ? null : toMaterial(material);
		float[] bounds = model.worldBounds(transform);
		for (Model.Part part : model.getParts())
			items.add(new Item(part.getMesh(), transform, override != null ? override : Material.of(part), true,
					bounds));
	}

	/** Draws a mesh (position:3 normal:3, optionally uv:2 and color:4) with a plain white plastic material. */
	public void draw(Mesh mesh, Mat4 transform) {
		draw(mesh, transform, null);
	}

	/** Draws a mesh with a Material or a property map such as [color: Color.RED, roughness: 0.3]. */
	public void draw(Mesh mesh, Mat4 transform, Object material) {
		recordingCheck();
		if (mesh == null)
			throw new IllegalArgumentException("mesh is null");
		if (transform == null)
			throw new IllegalArgumentException("transform is null");
		int[] c = mesh.components();
		if (c.length < 2 || c[0] != 3 || c[1] != 3)
			throw new IllegalArgumentException(
					"pbr.draw needs a mesh with layout \"position:3 normal:3\" (optionally \"uv:2 color:4\" after them)");
		Material m = material == null ? new Material() : toMaterial(material);
		boolean vertexColor = c.length > 3 && c[3] >= 3;
		items.add(new Item(mesh, transform, m, vertexColor, worldBounds(mesh.getBounds(), transform)));
	}

	private void recordingCheck() {
		if (!recording)
			throw new IllegalStateException("Call pbr.draw inside pbr.render { ... }");
	}

	private static Material toMaterial(Object material) {
		if (material instanceof Material)
			return (Material) material;
		if (material instanceof Map) {
			@SuppressWarnings("unchecked")
			Map<String, ?> map = (Map<String, ?>) material;
			return new Material(map);
		}
		throw new IllegalArgumentException("material must be a Material or a map like [color: Color.RED]");
	}

	private static float[] worldBounds(float[] b, Mat4 t) {
		float[] out = { Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
				Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY };
		for (int i = 0; i < 8; i++) {
			float[] p = t.transform((i & 1) == 0 ? b[0] : b[3], (i & 2) == 0 ? b[1] : b[4], (i & 4) == 0 ? b[2] : b[5]);
			for (int k = 0; k < 3; k++) {
				out[k] = Math.min(out[k], p[k] / p[3]);
				out[k + 3] = Math.max(out[k + 3], p[k] / p[3]);
			}
		}
		return out;
	}

	/** Renders the collected draws into the current target (prefer pbr.render { ... }). */
	public void end() {
		if (!recording)
			throw new IllegalStateException("pbr.end without pbr.begin");
		recording = false;
		RenderTarget output = gpu.currentTarget();
		GlState state = GlState.save();
		try {
			int width = output.getWidth(), height = output.getHeight();
			ensureResources(width, height);
			updateEnvironment();
			Light shadowLight = null;
			for (Light l : lights)
				if (l.castShadows && l.type == Light.Type.DIRECTIONAL) {
					shadowLight = l;
					break;
				}
			float[] shadowInfo = shadowLight == null ? null : shadowPass(shadowLight);
			Mat4 proj = getProjection();
			boolean finalImage = debug.equals("none");
			float focus = focusPoint != null ? distanceTo(focusPoint) : focusDistance;
			boolean dofOn = finalImage && focus > 0 && aperture > 0;
			boolean aoOn = ambientOcclusion > 0;
			boolean screen = aoOn || contactShadows > 0 || dofOn;
			if (screen) {
				prepass(proj, width, height);
				if (aoOn)
					aoPass(proj, width, height);
			}
			int samples = antialiasing.startsWith("msaa") ? ensureMsaa(width, height) : 0;
			gpu.bind(hdr);
			sceneFbo = samples > 0 ? msaaFbo : hdr.getFramebuffer();
			glBindFramebuffer(GL_FRAMEBUFFER, sceneFbo);
			glViewport(0, 0, width, height);
			scenePass(shadowLight, shadowInfo, proj, screen, aoOn, samples);
			if (samples > 0)
				resolvePass(samples);
			Texture color = hdr.getTexture();
			if (dofOn)
				color = dofPass(color, focus, width, height);
			boolean bloomOn = bloom > 0 && finalImage;
			if (bloomOn)
				bloomPass(color);
			if (antialiasing.endsWith("fxaa")) {
				if (ldr == null)
					ldr = gpu.target(width, height, false);
				else
					ldr.resize(width, height);
				gpu.bind(ldr);
				tonePass(color, bloomOn, false);
				gpu.bind(output);
				fxaaPass();
			} else {
				gpu.bind(output);
				tonePass(color, bloomOn, true);
			}
		} finally {
			glDisable(GL_SAMPLE_ALPHA_TO_COVERAGE);
			glDisable(GL_SAMPLE_ALPHA_TO_ONE);
			gpu.bind(output);
			state.restore();
			items.clear();
		}
	}

	private float distanceTo(float[] p) {
		float[] eye = getCameraPosition();
		float dx = p[0] - eye[0], dy = p[1] - eye[1], dz = p[2] - eye[2];
		return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	// ================================================================ passes

	private void ensureResources(int width, int height) {
		if (pbrShader == null)
			compileShaders();
		hasPatches = items.stream().anyMatch(Item::displaced);
		if (hasPatches && patchSurface == null) {
			patchDepth = patchShader(PbrShaders.DEPTH_VERTEX, PbrShaders.DEPTH_FRAGMENT);
			patchPrepass = patchShader(PbrShaders.PREPASS_VERTEX, PbrShaders.PREPASS_FRAGMENT);
			patchSurface = patchShader(PbrShaders.SURFACE_VERTEX, SURFACE_FRAGMENT);
		}
		if (hdr == null) {
			hdr = gpu.target(width, height, true);
			hdr.getTexture().linear();
		} else if (hdr.getWidth() != width || hdr.getHeight() != height) {
			hdr.resize(width, height);
			hdr.getTexture().linear();
		}
		if (skySource == null) {
			skySource = gpu.target(SKY_WIDTH, SKY_WIDTH / 2, true);
			irradiance = gpu.target(IRRADIANCE_WIDTH, IRRADIANCE_WIDTH / 2, true);
			irradiance.getTexture().linear();
			wrapEquirect(irradiance.getTexture());
			specular = new Texture(gpu, SPECULAR_WIDTH, SPECULAR_WIDTH / 2, true);
			glBindTexture(GL_TEXTURE_2D, specular.id);
			specularFbos = new int[SPECULAR_LEVELS];
			for (int level = 0; level < SPECULAR_LEVELS; level++) {
				int w = Math.max(1, SPECULAR_WIDTH >> level), h = Math.max(1, (SPECULAR_WIDTH / 2) >> level);
				glTexImage2D(GL_TEXTURE_2D, level, GL_RGBA16F, w, h, 0, GL_RGBA, GL_FLOAT, (FloatBuffer) null);
			}
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, SPECULAR_LEVELS - 1);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
			wrapEquirect(specular);
			for (int level = 0; level < SPECULAR_LEVELS; level++) {
				specularFbos[level] = glGenFramebuffers();
				glBindFramebuffer(GL_FRAMEBUFFER, specularFbos[level]);
				glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, specular.id, level);
				int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
				if (status != GL_FRAMEBUFFER_COMPLETE)
					throw new IllegalStateException("PBR environment target is incomplete (0x"
							+ Integer.toHexString(status) + "); this GPU may not render to half-float textures");
			}
			gpu.rebindCurrent();
		}
		if (shadowMap == null) {
			shadowMap = new Texture(gpu, 1, 1, false);
			shadowFbo = glGenFramebuffers();
			allocateShadowMap(1);
		}
	}

	private void allocateShadowMap(int size) {
		shadowSize = size;
		glBindTexture(GL_TEXTURE_2D, shadowMap.id);
		glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, size, size, 0, GL_DEPTH_COMPONENT, GL_FLOAT,
				(FloatBuffer) null);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);
		glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, shadowMap.id, 0);
		glDrawBuffer(GL_NONE);
		glReadBuffer(GL_NONE);
		int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		if (size == 1) {
			// The 1x1 placeholder is never rendered to; clear it to "far" so it shadows nothing.
			glViewport(0, 0, 1, 1);
			glDepthMask(true);
			glClear(GL_DEPTH_BUFFER_BIT);
		}
		gpu.rebindCurrent();
		if (status != GL_FRAMEBUFFER_COMPLETE)
			throw new IllegalStateException("PBR shadow map is incomplete (0x" + Integer.toHexString(status) + ")");
	}

	private static void wrapEquirect(Texture texture) {
		glBindTexture(GL_TEXTURE_2D, texture.id);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
	}

	/** The sun used by the sky: the first directional light, or a default. */
	private float[] skySun() {
		for (Light l : lights)
			if (l.type == Light.Type.DIRECTIONAL)
				return l.direction;
		return Light.normalize(new float[] { 0.45f, 1, 0.35f });
	}

	private float[] skySunColor() {
		for (Light l : lights)
			if (l.type == Light.Type.DIRECTIONAL)
				return l.color;
		return new float[] { 1, 0.96f, 0.9f };
	}

	/** Rotates a world direction into environment space (the inverse of the lookup rotation). */
	private float[] toEnv(float[] d) {
		double a = Math.toRadians(environmentRotation), c = Math.cos(a), s = Math.sin(a);
		return new float[] { (float) (c * d[0] - s * d[2]), d[1], (float) (s * d[0] + c * d[2]) };
	}

	private void updateEnvironment() {
		float[] sun = toEnv(skySun()), sunColor = skySunColor();
		String key = switch (envMode) {
		case "sky" -> "sky " + sun[0] + " " + sun[1] + " " + sun[2] + " " + sunColor[0] + " " + sunColor[1] + " "
				+ sunColor[2] + " " + skyGround[0] + " " + skyGround[1] + " " + skyGround[2];
		case "color" -> "color " + envColor[0] + " " + envColor[1] + " " + envColor[2];
		case "image" -> "image " + envPath;
		case "texture" -> "texture " + System.identityHashCode(envTexture);
		default -> "studio";
		};
		if (key.equals(envKey))
			return;
		Texture source;
		if (envMode.equals("image")) {
			if (imageSource != null) {
				imageSource.delete();
				imageSource = null;
			}
			HdrImage image;
			try {
				image = HdrImage.load(envPath, 2048);
			} catch (Exception e) {
				envKey = key; // do not retry every frame
				throw new IllegalArgumentException("Cannot load environment '" + envPath + "': " + e.getMessage(), e);
			}
			imageSource = new Texture(gpu, image.width, image.height, true).update(image.rgba);
			source = imageSource;
		} else {
			envShader.set("mode", switch (envMode) {
			case "sky" -> 1;
			case "color" -> 2;
			case "texture" -> 3;
			default -> 0;
			});
			envShader.set("sunDir", (Object) sun).set("sunColor", (Object) sunColor)
					.set("groundColor", (Object) skyGround).set("color", (Object) envColor);
			if (envMode.equals("texture")) {
				envShader.set("picture", envTexture).set("decode", envTexture.floating ? 0 : 1);
			}
			gpu.bind(skySource);
			glDisable(GL_BLEND);
			gpu.draw(envShader);
			source = skySource.getTexture();
		}
		source.mipmap();
		wrapEquirect(source);
		float sourceWidth = source.getWidth();
		glDisable(GL_BLEND);
		// Specular: one roughness per mip level.
		prefilterShader.set("source", source).set("sourceWidth", sourceWidth);
		for (int level = 0; level < SPECULAR_LEVELS; level++) {
			int w = Math.max(1, SPECULAR_WIDTH >> level), h = Math.max(1, (SPECULAR_WIDTH / 2) >> level);
			glBindFramebuffer(GL_FRAMEBUFFER, specularFbos[level]);
			glViewport(0, 0, w, h);
			prefilterShader.set("roughness", level / (float) (SPECULAR_LEVELS - 1))
					.set("baseLod", (float) Math.max(0, Math.log(sourceWidth / w) / Math.log(2)));
			gpu.draw(prefilterShader);
		}
		// Diffuse: cosine-weighted average radiance per normal.
		irradianceShader.set("source", source).set("lod",
				(float) Math.max(0, Math.log(sourceWidth / 32) / Math.log(2)));
		gpu.bind(irradiance);
		gpu.draw(irradianceShader);
		envKey = key;
	}

	/** Renders shadow casters into the shadow map; returns the light matrix and texel size, or null. */
	private float[] shadowPass(Light light) {
		float[] center;
		float radius;
		if (light.shadowCenter != null) {
			center = light.shadowCenter;
			radius = light.shadowRadius;
		} else {
			float[] all = null, solid = null;
			for (Item item : items) {
				if (!item.material.isCastShadows() || item.material.getAlphaMode().equals("BLEND"))
					continue;
				float[] bounds = item.shadowBounds();
				all = union(all, bounds);
				if (!flat(bounds))
					solid = union(solid, bounds);
			}
			float[] b = solid != null ? solid : all;
			if (b == null)
				return null;
			center = new float[] { (b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2 };
			float dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
			radius = (float) Math.max(1e-3, Math.sqrt(dx * dx + dy * dy + dz * dz) / 2 * 1.05);
		}
		if (shadowSize != shadowMapSize)
			allocateShadowMap(shadowMapSize);
		float[] d = light.direction;
		boolean vertical = Math.abs(d[1]) > 0.99f;
		Mat4 lightView = Mat4.lookAt(center[0] + d[0] * radius * 2, center[1] + d[1] * radius * 2,
				center[2] + d[2] * radius * 2, center[0], center[1], center[2], 0, vertical ? 0 : 1, vertical ? 1 : 0);
		Mat4 lightMatrix = Mat4.ortho(-radius, radius, -radius, radius, 0, radius * 4).mul(lightView);

		glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo);
		glViewport(0, 0, shadowSize, shadowSize);
		glDepthMask(true);
		glClear(GL_DEPTH_BUFFER_BIT);
		glEnable(GL_DEPTH_TEST);
		glDepthFunc(GL_LEQUAL);
		glDisable(GL_BLEND);
		glEnable(GL_POLYGON_OFFSET_FILL);
		glPolygonOffset(1.5f * light.shadowBias, 2f * light.shadowBias);
		int casters = 0;
		for (Item item : items) {
			Material m = item.material;
			if (!m.isCastShadows() || m.getAlphaMode().equals("BLEND"))
				continue;
			cull(m.isDoubleSided() ? null : item.transform);
			boolean masked = m.getAlphaMode().equals("MASK");
			Texture base = masked ? resolve(m.baseTexture) : null;
			Shader depth = geometryShader(item, depthShader, patchDepth);
			depth.set("mvp", lightMatrix.mul(item.transform)).set("masked", masked ? 1 : 0)
					.set("alphaCutoff", m.getAlphaCutoff()).set("baseColor", (Object) m.getBaseColor())
					.set("uvScale", (Object) m.getUvScale()).set("uvOffset", (Object) m.getUvOffset())
					.set("hasBase", base != null ? 1 : 0).set("baseTexture", base != null ? base : gpu.white());
			gpu.draw(depth, item.mesh);
			casters++;
		}
		glDisable(GL_POLYGON_OFFSET_FILL);
		gpu.rebindCurrent();
		if (casters == 0)
			return null;
		float[] info = new float[17];
		System.arraycopy(lightMatrix.m, 0, info, 0, 16);
		info[16] = 2 * radius / shadowSize;
		return info;
	}

	private static float[] union(float[] a, float[] b) {
		if (a == null)
			return b.clone();
		return new float[] { Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2]), Math.max(a[3], b[3]),
				Math.max(a[4], b[4]), Math.max(a[5], b[5]) };
	}

	/** Thin in one axis compared to the others, like a floor plane: it should not stretch the shadow map. */
	private static boolean flat(float[] b) {
		float dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
		float max = Math.max(dx, Math.max(dy, dz)), min = Math.min(dx, Math.min(dy, dz));
		return min < max * 0.01f;
	}

	/** Culls back faces (flipping the winding for mirroring transforms), or disables culling when null. */
	private static void cull(Mat4 transform) {
		if (transform == null) {
			glDisable(GL_CULL_FACE);
			return;
		}
		float[] m = transform.m;
		float det = m[0] * (m[5] * m[10] - m[9] * m[6]) - m[4] * (m[1] * m[10] - m[9] * m[2])
				+ m[8] * (m[1] * m[6] - m[5] * m[2]);
		glEnable(GL_CULL_FACE);
		glCullFace(GL_BACK);
		glFrontFace(det < 0 ? GL_CW : GL_CCW);
	}

	private void scenePass(Light shadowLight, float[] shadowInfo, Mat4 proj, boolean screen, boolean aoOn,
			int samples) {
		Mat4 viewProjection = proj.mul(view);
		float[] eye = getCameraPosition();
		int debugMode = debugIndex(debug);

		// Background (depth untouched).
		float[] bg = backgroundColor != null ? backgroundColor : new float[] { 0, 0, 0 };
		glDepthMask(true);
		glClearColor(bg[0] * backgroundIntensity, bg[1] * backgroundIntensity, bg[2] * backgroundIntensity,
				transparentBackground ? 0 : 1);
		glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
		glDisable(GL_BLEND);
		if (backgroundColor == null && !transparentBackground && debugMode == 0) {
			Texture source = imageSource != null && envMode.equals("image") ? imageSource : skySource.getTexture();
			float[] sun = toEnv(skySun());
			backgroundShader.set("inverseViewProjection", viewProjection.inverse()).set("source", source)
					.set("specular", specular).set("blur", backgroundBlur)
					.set("maxLod", (float) (SPECULAR_LEVELS - 1))
					.set("intensity", environmentIntensity * backgroundIntensity)
					.set("envRotation", (float) Math.toRadians(environmentRotation))
					.set("sun", sun[0], sun[1], sun[2], envMode.equals("sky") ? 1 : 0)
					.set("sunColor", (Object) skySunColor()).set("cameraPosition", (Object) eye);
			fogUniforms(backgroundShader);
			gpu.draw(backgroundShader);
		}

		// Lights.
		float[] pos = new float[MAX_LIGHTS * 4], dir = new float[MAX_LIGHTS * 4], col = new float[MAX_LIGHTS * 4],
				cone = new float[MAX_LIGHTS * 2];
		int count = 0, shadowIndex = -1, firstSun = -1;
		for (Light l : lights) {
			if (l.intensity <= 0)
				continue;
			int i = count++;
			if (firstSun < 0 && l.type == Light.Type.DIRECTIONAL)
				firstSun = i;
			pos[i * 4] = l.position[0];
			pos[i * 4 + 1] = l.position[1];
			pos[i * 4 + 2] = l.position[2];
			pos[i * 4 + 3] = l.type.ordinal();
			dir[i * 4] = l.direction[0];
			dir[i * 4 + 1] = l.direction[1];
			dir[i * 4 + 2] = l.direction[2];
			dir[i * 4 + 3] = l.effectiveRange();
			float scale = (float) (l.intensity * Math.PI);
			col[i * 4] = l.color[0] * scale;
			col[i * 4 + 1] = l.color[1] * scale;
			col[i * 4 + 2] = l.color[2] * scale;
			cone[i * 2] = (float) Math.cos(Math.toRadians(l.outerAngle));
			cone[i * 2 + 1] = (float) Math.cos(Math.toRadians(Math.min(l.innerAngle, l.outerAngle - 0.05)));
			if (l == shadowLight && shadowInfo != null)
				shadowIndex = i;
		}
		screenEffects = screen;
		msaaOn = samples > 0;
		for (int variant = 0; variant < (hasPatches ? 2 : 1); variant++) {
			Shader s = variant == 0 ? pbrShader : patchSurface;
			s.set("viewProjection", viewProjection).set("cameraPosition", (Object) eye).set("lightCount", count)
					.set("lightPosition", (Object) pos).set("lightDirection", (Object) dir)
					.set("lightColor", (Object) col).set("lightCone", (Object) cone).set("shadowLight", shadowIndex)
					.set("envSpecular", specular).set("envIrradiance", irradiance)
					.set("envMaxLod", (float) (SPECULAR_LEVELS - 1)).set("envIntensity", environmentIntensity)
					.set("envRotation", (float) Math.toRadians(environmentRotation)).set("debugMode", debugMode)
					.set("shadowMap", shadowMap).set("viewMatrix", view).set("projectionMatrix", proj)
					.set("screenSize", (float) hdr.getWidth(), (float) hdr.getHeight())
					.set("gbuffer", screen ? gbuffer.getTexture() : gpu.white())
					.set("aoTexture", aoOn ? aoTarget.getTexture() : gpu.white()).set("useScreenAo", aoOn ? 1 : 0)
					.set("contactLength", screen ? contactShadows : 0)
					.set("contactLight", shadowIndex >= 0 ? shadowIndex : firstSun);
			fogUniforms(s);
			if (shadowIndex >= 0) {
				float[] m = new float[16];
				System.arraycopy(shadowInfo, 0, m, 0, 16);
				s.set("shadowMatrix", Mat4.of(m)).set("shadowTexelWorld", shadowInfo[16])
						.set("shadowTexel", 1f / shadowSize).set("shadowBias", shadowLight.shadowBias)
						.set("shadowSoftness", shadowLight.shadowSoftness);
			}
		}

		// Opaque and cut-out surfaces, then see-through ones back to front.
		glEnable(GL_DEPTH_TEST);
		glDepthFunc(GL_LEQUAL);
		glDepthMask(true);
		glDisable(GL_BLEND);
		List<Item> blended = new ArrayList<>();
		long triangles = 0;
		for (Item item : items) {
			if (item.material.getAlphaMode().equals("BLEND")) {
				blended.add(item);
				continue;
			}
			triangles += drawItem(item, screenEffects);
		}
		if (!blended.isEmpty()) {
			blended.sort((a, b) -> Float.compare(distance(b, eye), distance(a, eye)));
			glEnable(GL_BLEND);
			glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
			glDepthMask(false);
			for (Item item : blended)
				triangles += drawItem(item, false);
			glDepthMask(true);
			glDisable(GL_BLEND);
		}
		List<String> effects = new ArrayList<>();
		if (aoOn)
			effects.add("ambient occlusion");
		if (screen && contactShadows > 0 && (shadowIndex >= 0 || firstSun >= 0))
			effects.add("contact shadows");
		effects.add(samples > 0 ? samples + "x MSAA" : "no MSAA");
		if (antialiasing.endsWith("fxaa"))
			effects.add("FXAA");
		if (fogDensity > 0)
			effects.add("fog");
		if (debug.equals("none") && aperture > 0 && (focusPoint != null || focusDistance > 0))
			effects.add("depth of field");
		stats = String.format(Locale.ROOT, "%d draws (%d see-through), %d triangles, %d lights%s, environment %s; %s",
				items.size(), blended.size(), triangles, count, shadowIndex >= 0 ? " (sun shadows on)" : "",
				getEnvironment(), String.join(", ", effects));
	}

	private static float distance(Item item, float[] eye) {
		float[] b = item.bounds;
		float dx = (b[0] + b[3]) / 2 - eye[0], dy = (b[1] + b[4]) / 2 - eye[1], dz = (b[2] + b[5]) / 2 - eye[2];
		return dx * dx + dy * dy + dz * dz;
	}

	private boolean screenEffects, msaaOn;

	private long drawItem(Item item, boolean screen) {
		Material m = item.material;
		cull(m.isDoubleSided() ? null : item.transform);
		Texture base = resolve(m.baseTexture), normal = resolve(m.normalTexture),
				mr = resolve(m.metallicRoughnessTexture), rough = resolve(m.roughnessTexture),
				metal = resolve(m.metallicTexture), occlusion = resolve(m.occlusionTexture),
				emissive = resolve(m.emissiveTexture), height = resolve(m.heightTexture);
		glBindFramebuffer(GL_FRAMEBUFFER, sceneFbo);
		boolean coverage = msaaOn && m.getAlphaMode().equals("MASK");
		float[] sheen = m.getSheen();
		Texture white = gpu.white();
		float[] e = m.getEmissive();
		float strength = m.getEmissiveStrength();
		Shader surface = geometryShader(item, pbrShader, patchSurface);
		surface.set("model", item.transform).set("normalMatrix", item.transform.inverse().transpose())
				.set("baseColor", (Object) m.getBaseColor()).set("metallic", m.getMetallic())
				.set("roughness", m.getRoughness())
				.set("emissive", e[0] * strength, e[1] * strength, e[2] * strength)
				.set("normalScale", m.getNormalScale()).set("normalFlipY", m.isNormalFlipY() ? 1 : 0)
				.set("occlusionStrength", m.getOcclusionStrength())
				.set("alphaMode", switch (m.getAlphaMode()) {
				case "MASK" -> 1;
				case "BLEND" -> 2;
				default -> 0;
				}).set("alphaCutoff", m.getAlphaCutoff()).set("uvScale", (Object) m.getUvScale())
				.set("uvOffset", (Object) m.getUvOffset()).set("useVertexColor", item.vertexColor ? 1 : 0)
				.set("baseTexture", base != null ? base : white).set("hasBase", base != null ? 1 : 0)
				.set("normalTexture", normal != null ? normal : white).set("hasNormal", normal != null ? 1 : 0)
				.set("metallicRoughnessTexture", mr != null ? mr : white).set("hasMR", mr != null ? 1 : 0)
				.set("roughnessTexture", rough != null ? rough : white).set("hasRough", rough != null ? 1 : 0)
				.set("metallicTexture", metal != null ? metal : white).set("hasMetal", metal != null ? 1 : 0)
				.set("occlusionTexture", occlusion != null ? occlusion : white)
				.set("hasOcclusion", occlusion != null ? 1 : 0)
				.set("emissiveTexture", emissive != null ? emissive : white)
				.set("hasEmissive", emissive != null ? 1 : 0)
				.set("heightTexture", height != null ? height : white).set("hasHeight", height != null && !item.displaced() ? 1 : 0)
				.set("heightScale", m.getHeightScale()).set("parallaxShadows", m.isParallaxShadows() ? 1 : 0)
				.set("clearcoat", m.getClearcoat()).set("clearcoatRoughness", m.getClearcoatRoughness())
				.set("sheenColor", (Object) sheen).set("sheenRoughness", m.getSheenRoughness())
				.set("alphaToCoverage", coverage ? 1 : 0).set("screenEffects", screen ? 1 : 0);
		if (coverage) {
			glEnable(GL_SAMPLE_ALPHA_TO_COVERAGE);
			glEnable(GL_SAMPLE_ALPHA_TO_ONE);
		}
		gpu.draw(surface, item.mesh);
		if (coverage) {
			glDisable(GL_SAMPLE_ALPHA_TO_COVERAGE);
			glDisable(GL_SAMPLE_ALPHA_TO_ONE);
		}
		return item.mesh.triangleCount();
	}

	/** A material texture: a Texture, a RenderTarget's texture, or a path loaded once with repeat and mipmaps. */
	private Texture resolve(Object texture) {
		if (texture == null)
			return null;
		if (texture instanceof Texture)
			return (Texture) texture;
		if (texture instanceof RenderTarget)
			return ((RenderTarget) texture).getTexture();
		String path = texture.toString();
		Texture loaded = pathTextures.get(path);
		if (loaded == null) {
			loaded = gpu.texture(path).repeat().mipmap();
			pathTextures.put(path, loaded);
		}
		return loaded;
	}

	/** Creates or resizes a float screen target. */
	private RenderTarget screenTarget(RenderTarget target, int width, int height) {
		if (target == null)
			return gpu.target(width, height, true);
		return target.resize(width, height);
	}

	/** Opaque surfaces' view-space normals and depth, for ambient occlusion, contact shadows and depth of field. */
	private void prepass(Mat4 proj, int width, int height) {
		gbuffer = screenTarget(gbuffer, width, height);
		gpu.bind(gbuffer);
		glClearColor(0, 0, 0, 0);
		glDepthMask(true);
		glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
		glEnable(GL_DEPTH_TEST);
		glDepthFunc(GL_LEQUAL);
		glDisable(GL_BLEND);
		for (Item item : items) {
			Material m = item.material;
			if (m.getAlphaMode().equals("BLEND"))
				continue;
			cull(m.isDoubleSided() ? null : item.transform);
			boolean masked = m.getAlphaMode().equals("MASK");
			Texture base = masked ? resolve(m.baseTexture) : null;
			Mat4 modelView = view.mul(item.transform);
			Shader prepass = geometryShader(item, prepassShader, patchPrepass);
			prepass.set("projection", proj).set("modelView", modelView).set("normalView", modelView.inverse().transpose())
					.set("masked", masked ? 1 : 0).set("alphaCutoff", m.getAlphaCutoff())
					.set("baseColor", (Object) m.getBaseColor()).set("uvScale", (Object) m.getUvScale())
					.set("uvOffset", (Object) m.getUvOffset()).set("hasBase", base != null ? 1 : 0)
					.set("baseTexture", base != null ? base : gpu.white());
			gpu.draw(prepass, item.mesh);
		}
	}

	/** Screen-space ambient occlusion from the prepass, blurred along depth edges, into aoTarget. */
	private void aoPass(Mat4 proj, int width, int height) {
		aoTarget = screenTarget(aoTarget, width, height);
		aoBlur = screenTarget(aoBlur, width, height);
		float[] m = proj.m;
		boolean ortho = m[15] > 0.5f;
		glDisable(GL_BLEND);
		glDisable(GL_DEPTH_TEST);
		aoShader.set("gbuffer", gbuffer).set("projInfo", m[0], m[5], ortho ? m[12] : m[8], ortho ? m[13] : m[9])
				.set("ortho", ortho ? 1 : 0).set("texel", 1f / width, 1f / height).set("radius", aoRadius)
				.set("intensity", ambientOcclusion).set("projScale", m[5] * height / 2f);
		gpu.bind(aoTarget);
		gpu.draw(aoShader);
		blurShader.set("src", aoTarget).set("step", 1f / width, 0f);
		gpu.bind(aoBlur);
		gpu.draw(blurShader);
		blurShader.set("src", aoBlur).set("step", 0f, 1f / height);
		gpu.bind(aoTarget);
		gpu.draw(blurShader);
	}

	/** Allocates the multisampled scene buffer; returns its sample count, or 0 when MSAA is unavailable. */
	private int ensureMsaa(int width, int height) {
		if (msaaFailed)
			return 0;
		int samples = Math.min(msaaSamples,
				Math.min(glGetInteger(GL_MAX_SAMPLES), glGetInteger(GL_MAX_COLOR_TEXTURE_SAMPLES)));
		if (samples < 2)
			return 0;
		if (msaaFbo != 0 && width == msaaWidth && height == msaaHeight && samples == msaaActive)
			return samples;
		if (msaaFbo == 0) {
			msaaFbo = glGenFramebuffers();
			msaaColor = glGenTextures();
			msaaDepth = glGenRenderbuffers();
		}
		glBindTexture(GL_TEXTURE_2D_MULTISAMPLE, msaaColor);
		glTexImage2DMultisample(GL_TEXTURE_2D_MULTISAMPLE, samples, GL_RGBA16F, width, height, true);
		glBindTexture(GL_TEXTURE_2D_MULTISAMPLE, 0);
		glBindRenderbuffer(GL_RENDERBUFFER, msaaDepth);
		glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_DEPTH_COMPONENT24, width, height);
		glBindFramebuffer(GL_FRAMEBUFFER, msaaFbo);
		glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D_MULTISAMPLE, msaaColor, 0);
		glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, msaaDepth);
		int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
		gpu.rebindCurrent();
		if (status != GL_FRAMEBUFFER_COMPLETE) {
			msaaFailed = true;
			freeMsaa();
			return 0;
		}
		msaaWidth = width;
		msaaHeight = height;
		msaaActive = samples;
		return samples;
	}

	private void freeMsaa() {
		if (msaaFbo != 0) {
			glDeleteFramebuffers(msaaFbo);
			glDeleteTextures(msaaColor);
			glDeleteRenderbuffers(msaaDepth);
		}
		msaaFbo = msaaColor = msaaDepth = msaaActive = 0;
	}

	private static final int MSAA_UNIT = 15;

	/** Averages the samples into hdr, weighted so bright edges stay smooth after tone mapping. */
	private void resolvePass(int samples) {
		gpu.bind(hdr);
		glDisable(GL_BLEND);
		glActiveTexture(GL_TEXTURE0 + MSAA_UNIT);
		glBindTexture(GL_TEXTURE_2D_MULTISAMPLE, msaaColor);
		glActiveTexture(GL_TEXTURE0);
		resolveShader.set("samples", samples).set("exposure", exposure);
		gpu.draw(resolveShader);
		glActiveTexture(GL_TEXTURE0 + MSAA_UNIT);
		glBindTexture(GL_TEXTURE_2D_MULTISAMPLE, 0);
		glActiveTexture(GL_TEXTURE0);
	}

	private Texture dofPass(Texture color, float focus, int width, int height) {
		dofTarget = screenTarget(dofTarget, width, height);
		dofTarget.getTexture().linear();
		float aperturePixels = aperture * 0.012f * height;
		float maxBlur = Math.max(2, Math.min(Math.min(aperturePixels * 2, 0.04f * height), 40));
		glDisable(GL_BLEND);
		dofShader.set("scene", color).set("gbuffer", gbuffer).set("texel", 1f / width, 1f / height)
				.set("focus", focus).set("aperturePixels", aperturePixels).set("maxBlur", maxBlur);
		gpu.bind(dofTarget);
		gpu.draw(dofShader);
		return dofTarget.getTexture();
	}

	private void fxaaPass() {
		fxaaShader.set("src", ldr).set("texel", 1f / ldr.getWidth(), 1f / ldr.getHeight());
		blendForOutput();
		gpu.draw(fxaaShader);
	}

	private void blendForOutput() {
		if (transparentBackground) {
			glEnable(GL_BLEND);
			glBlendFuncSeparate(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
		} else {
			glDisable(GL_BLEND);
		}
	}

	/** Fog uniforms shared by the background and surface shaders. */
	private void fogUniforms(Shader s) {
		boolean on = fogDensity > 0 && debug.equals("none");
		float k = fogHeight > 0 ? (float) (Math.log(2) / fogHeight) : 0;
		s.set("fog", fogDensity, k, fogBase, on ? 1 : 0);
		if (fogColor != null)
			s.set("fogColor", fogColor[0], fogColor[1], fogColor[2], 1);
		else
			s.set("fogColor", 0, 0, 0, 0);
		float[] sunDir = { 0, 1, 0 }, sunGlow = { 0, 0, 0 };
		for (Light l : lights)
			if (l.type == Light.Type.DIRECTIONAL && l.intensity > 0) {
				sunDir = l.direction;
				float g = l.intensity;
				sunGlow = new float[] { l.color[0] * g, l.color[1] * g, l.color[2] * g };
				break;
			}
		s.set("fogSunDir", (Object) sunDir).set("fogSunColor", (Object) sunGlow).set("fogIrradiance", irradiance)
				.set("fogEnvIntensity", environmentIntensity)
				.set("fogEnvRotation", (float) Math.toRadians(environmentRotation));
	}

	private void bloomPass(Texture source) {
		int w = source.getWidth() / 2, h = source.getHeight() / 2;
		int levels = 0;
		while (levels < 6 && w >= 8 && h >= 8) {
			if (bloomChain.size() <= levels) {
				RenderTarget t = gpu.target(w, h, true);
				bloomChain.add(t);
			} else {
				bloomChain.get(levels).resize(w, h);
			}
			bloomChain.get(levels).getTexture().linear().clamp();
			levels++;
			w /= 2;
			h /= 2;
		}
		if (levels == 0)
			return;
		glDisable(GL_BLEND);
		Texture previous = source;
		for (int i = 0; i < levels; i++) {
			RenderTarget target = bloomChain.get(i);
			downShader.set("src", previous).set("srcTexel", 1f / previous.getWidth(), 1f / previous.getHeight());
			gpu.bind(target);
			gpu.draw(downShader);
			previous = target.getTexture();
		}
		glEnable(GL_BLEND);
		glBlendFunc(GL_ONE, GL_ONE);
		for (int i = levels - 1; i > 0; i--) {
			Texture small = bloomChain.get(i).getTexture();
			upShader.set("src", small).set("srcTexel", 1f / small.getWidth(), 1f / small.getHeight());
			gpu.bind(bloomChain.get(i - 1));
			gpu.draw(upShader);
		}
		glDisable(GL_BLEND);
		bloomLevels = levels;
	}

	private int bloomLevels;

	private void tonePass(Texture color, boolean bloomOn, boolean toOutput) {
		float t = temperature;
		float[] balance = { 1 + 0.18f * t, 1 + 0.02f * t, 1 - 0.30f * t };
		float luma = 0.2126f * balance[0] + 0.7152f * balance[1] + 0.0722f * balance[2];
		RenderTarget target = gpu.currentTarget();
		toneShader.set("scene", color).set("bloomTexture", bloomOn && bloomLevels > 0 ? bloomChain.get(0).getTexture() : color)
				.set("whiteBalance", balance[0] / luma, balance[1] / luma, balance[2] / luma)
				.set("saturation", saturation).set("contrast", contrast).set("vignette", vignette)
				.set("aspect", target.getWidth() / (float) Math.max(1, target.getHeight()))
				.set("dither", toOutput ? 1 : 0)
				.set("bloomStrength", bloomOn && bloomLevels > 0 ? bloom : 0)
				.set("bloomScale", 1f / Math.max(1, bloomLevels)).set("exposure", exposure)
				.set("toneMode", switch (toneMapping) {
				case "neutral" -> 1;
				case "reinhard" -> 2;
				case "linear" -> 3;
				default -> 0;
				}).set("debugView", debug.equals("none") ? 0 : 1)
				.set("transparent", transparentBackground ? 1 : 0);
		if (toOutput)
			blendForOutput();
		else
			glDisable(GL_BLEND);
		gpu.draw(toneShader);
	}

	// ================================================================ lifecycle

	private void check() {
		if (deleted)
			throw new IllegalStateException("Pbr was deleted");
	}

	/** Frees the renderer's GPU resources (lights and settings stay; it rebuilds on the next render). */
	@Override
	public void delete() {
		if (deleted)
			return;
		gpu.checkDeleteThread();
		deleted = true;
		freeResources();
		gpu.forget(this);
	}

	private void freeResources() {
		for (GpuResource r : new GpuResource[] { skySource, irradiance, hdr, imageSource, specular, shadowMap, gbuffer,
				aoTarget, aoBlur, dofTarget, ldr })
			if (r != null)
				r.delete();
		gbuffer = aoTarget = aoBlur = dofTarget = ldr = null;
		freeMsaa();
		for (RenderTarget t : bloomChain)
			t.delete();
		bloomChain.clear();
		if (specularFbos != null)
			for (int fbo : specularFbos)
				glDeleteFramebuffers(fbo);
		if (shadowFbo != 0)
			glDeleteFramebuffers(shadowFbo);
		skySource = irradiance = hdr = null;
		imageSource = specular = shadowMap = null;
		specularFbos = null;
		shadowFbo = 0;
		envKey = null;
	}

	@Override
	public String toString() {
		return "Pbr " + stats;
	}

	/** GL state that the passes change, restored at the end of a frame. */
	private record GlState(boolean depth, boolean cull, boolean blend, boolean depthWrite, boolean offset,
			int depthFunc, int cullFace, int frontFace, int src, int dst, int srcA, int dstA) {
		static GlState save() {
			return new GlState(glIsEnabled(GL_DEPTH_TEST), glIsEnabled(GL_CULL_FACE), glIsEnabled(GL_BLEND),
					glGetBoolean(GL_DEPTH_WRITEMASK), glIsEnabled(GL_POLYGON_OFFSET_FILL), glGetInteger(GL_DEPTH_FUNC),
					glGetInteger(GL_CULL_FACE_MODE), glGetInteger(GL_FRONT_FACE), glGetInteger(GL_BLEND_SRC_RGB),
					glGetInteger(GL_BLEND_DST_RGB), glGetInteger(GL_BLEND_SRC_ALPHA), glGetInteger(GL_BLEND_DST_ALPHA));
		}

		void restore() {
			set(GL_DEPTH_TEST, depth);
			set(GL_CULL_FACE, cull);
			set(GL_BLEND, blend);
			set(GL_POLYGON_OFFSET_FILL, offset);
			glDepthMask(depthWrite);
			glDepthFunc(depthFunc);
			glCullFace(cullFace);
			glFrontFace(frontFace);
			glBlendFuncSeparate(src, dst, srcA, dstA);
		}

		private static void set(int cap, boolean on) {
			if (on)
				glEnable(cap);
			else
				glDisable(cap);
		}
	}

	// ================================================================ shaders

	private static final String SURFACE_FRAGMENT = PbrShaders.COMMON + PbrShaders.FOG + PbrShaders.SURFACE_FRAGMENT;

	private Shader patchShader(String projection, String fragment) {
		return gpu.shader(PbrShaders.PATCH_VERTEX, PbrShaders.PATCH_CONTROL,
				PbrShaders.PATCH_EVALUATION + projection, "#define DISPLACED\n" + fragment);
	}

	private Shader geometryShader(Item item, Shader regular, Shader patches) {
		if (!item.displaced())
			return regular;
		int[] layout = item.mesh.components();
		if (layout.length < 3 || layout[2] != 2)
			throw new IllegalArgumentException("Displacement needs position:3 normal:3 uv:2");
		Material m = item.material;
		return patches.set("segments", m.getTessellation()).set("heightTexture", resolve(m.heightTexture))
				.set("heightScale", m.getHeightScale());
	}

	private void compileShaders() {
		envShader = gpu.shader(PbrShaders.COMMON + PbrShaders.ENVIRONMENT);
		prefilterShader = gpu.shader(PbrShaders.COMMON + PbrShaders.PREFILTER);
		irradianceShader = gpu.shader(PbrShaders.COMMON + PbrShaders.IRRADIANCE);
		backgroundShader = gpu.shader(PbrShaders.COMMON + PbrShaders.FOG + PbrShaders.BACKGROUND);
		pbrShader = gpu.shader(PbrShaders.VERTEX + PbrShaders.SURFACE_VERTEX, SURFACE_FRAGMENT);
		depthShader = gpu.shader(PbrShaders.VERTEX + PbrShaders.DEPTH_VERTEX, PbrShaders.DEPTH_FRAGMENT);
		downShader = gpu.shader(PbrShaders.BLOOM_DOWN);
		upShader = gpu.shader(PbrShaders.BLOOM_UP);
		toneShader = gpu.shader(PbrShaders.TONE);
		prepassShader = gpu.shader(PbrShaders.VERTEX + PbrShaders.PREPASS_VERTEX, PbrShaders.PREPASS_FRAGMENT);
		aoShader = gpu.shader(PbrShaders.SAO);
		blurShader = gpu.shader(PbrShaders.AO_BLUR);
		dofShader = gpu.shader(PbrShaders.DOF);
		fxaaShader = gpu.shader(PbrShaders.FXAA);
		resolveShader = gpu.shader(PbrShaders.RESOLVE);
		glUseProgram(resolveShader.getProgram());
		glUniform1i(glGetUniformLocation(resolveShader.getProgram(), "msaaColor"), MSAA_UNIT);
		gpu.restoreProgram();
	}
}
