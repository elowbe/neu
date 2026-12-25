package com.loom.gpu;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL14.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL32.GL_PROGRAM_POINT_SIZE;

import java.awt.image.BufferedImage;
import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

import javax.imageio.ImageIO;

import groovy.lang.Closure;

/**
 * Real-time GPU rendering for UiCanvas scripts (OpenGL 4.0 core, GLSL 400).
 * A canvas script that defines {@code setup(Gpu gpu)} and/or
 * {@code render(Gpu gpu)} gets one of these: setup runs once, render every
 * frame on the canvas's own OpenGL thread, and the rendered frame becomes the
 * canvas background (the script's {@code draw(Graphics2D)} paints on top of it).
 *
 * <p>Everything renders into the current target: the canvas screen unless
 * inside {@link #into(Object, Closure)} or {@link #pass(Shader, Object)}. The
 * screen is cleared to {@link #setClearColor(Object...) clearColor} at the start
 * of each frame unless {@code autoClear} is false. Shaders, built-in meshes and
 * textures made from the same source are cached, so creating them inside
 * render() is safe; create render targets and custom meshes in setup().
 * Raw OpenGL (e.g. {@code import static org.lwjgl.opengl.GL40.*}) also works
 * inside setup and render.
 */
public final class Gpu {
	private static final String FULLSCREEN_VERTEX = """
			layout(location = 0) in vec2 aPos;
			out vec2 uv;
			void main() {
			    uv = aPos * 0.5 + 0.5;
			    gl_Position = vec4(aPos, 0.0, 1.0);
			}
			""";

	private final Thread owner = Thread.currentThread();
	private final LinkedHashSet<GpuResource> resources = new LinkedHashSet<>();
	private final Map<String, Shader> shaderCache = new HashMap<>();
	private final Map<String, Mesh> meshCache = new HashMap<>();
	private final Map<String, Texture> fileTextures = new HashMap<>();
	private final Map<BufferedImage, Texture> imageTextures = new WeakHashMap<>();
	private final RenderTarget screen;
	private final CanvasReadback readback = new CanvasReadback();
	private RenderTarget current;
	private final int quadVao, quadVbo;
	private int activeProgram;

	private int canvasWidth = 1, canvasHeight = 1;
	private float time, delta, mouseX, mouseY;
	private boolean mousePressed;
	private int frame;
	private double resolutionScale = 1;
	private boolean autoClear = true, opaque = true;
	private float[] clearColor = { 0, 0, 0, 1 };

	Gpu(int width, int height) {
		screen = new RenderTarget(this, Math.max(1, width), Math.max(1, height), false);
		current = screen;
		quadVao = glGenVertexArrays();
		quadVbo = glGenBuffers();
		glBindVertexArray(quadVao);
		glBindBuffer(GL_ARRAY_BUFFER, quadVbo);
		glBufferData(GL_ARRAY_BUFFER, new float[] { -1, -1, 1, -1, -1, 1, 1, 1 }, GL_STATIC_DRAW);
		glEnableVertexAttribArray(0);
		glVertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0L);
		glBindVertexArray(0);
		glEnable(GL_PROGRAM_POINT_SIZE);
		bind(screen);
	}

	// ---------------------------------------------------------------- frame

	void beginFrame(int width, int height, float time, float delta, float mouseX, float mouseY, boolean pressed) {
		canvasWidth = Math.max(1, width);
		canvasHeight = Math.max(1, height);
		this.time = time;
		this.delta = delta;
		this.mouseX = mouseX;
		this.mouseY = mouseY;
		this.mousePressed = pressed;
		screen.resize(pixels(canvasWidth), pixels(canvasHeight));
		bind(screen);
		if (autoClear)
			clear(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
	}

	void endFrame() {
		frame++;
		bind(screen);
	}

	BufferedImage readScreen(BufferedImage reuse) {
		return readback.read(screen, reuse, opaque);
	}

	private int pixels(int logical) {
		return Math.max(1, (int) Math.round(logical * resolutionScale));
	}

	/** Collects pending OpenGL errors, or null if there are none. */
	String drainErrors() {
		StringBuilder out = null;
		for (int i = 0, error; i < 8 && (error = glGetError()) != GL_NO_ERROR; i++) {
			if (out == null)
				out = new StringBuilder("OpenGL error");
			out.append(' ').append(errorName(error));
		}
		return out == null ? null : out.toString();
	}

	private static String errorName(int error) {
		return switch (error) {
		case GL_INVALID_ENUM -> "GL_INVALID_ENUM";
		case GL_INVALID_VALUE -> "GL_INVALID_VALUE";
		case GL_INVALID_OPERATION -> "GL_INVALID_OPERATION";
		case GL_INVALID_FRAMEBUFFER_OPERATION -> "GL_INVALID_FRAMEBUFFER_OPERATION";
		case GL_OUT_OF_MEMORY -> "GL_OUT_OF_MEMORY";
		default -> "0x" + Integer.toHexString(error);
		};
	}

	// ---------------------------------------------------------------- frame info

	/** Width in pixels of the screen (canvas width × resolutionScale). */
	public int getWidth() {
		return screen.getWidth();
	}

	public int getHeight() {
		return screen.getHeight();
	}

	/** Width / height of the current target. */
	public float getAspect() {
		return targetWidth() / (float) targetHeight();
	}

	/** Seconds since the canvas started rendering. */
	public float getTime() {
		return time;
	}

	/** Seconds since the previous frame. */
	public float getDelta() {
		return delta;
	}

	/** Frames rendered so far (0 during setup and the first render). */
	public int getFrame() {
		return frame;
	}

	/** Mouse x in canvas coordinates (0 = left edge). */
	public float getMouseX() {
		return mouseX;
	}

	/** Mouse y in canvas coordinates (0 = top edge). */
	public float getMouseY() {
		return mouseY;
	}

	public boolean isMousePressed() {
		return mousePressed;
	}

	/** Mouse in gl_FragCoord pixels of the screen (y up), plus 1/0 for pressed. */
	float[] glMouse() {
		return new float[] { (float) (mouseX * resolutionScale), (float) ((canvasHeight - mouseY) * resolutionScale),
				mousePressed ? 1f : 0f };
	}

	int targetWidth() {
		return current.getWidth();
	}

	int targetHeight() {
		return current.getHeight();
	}

	public double getResolutionScale() {
		return resolutionScale;
	}

	/** Render at canvas size × scale (0.5 for speed, 2 for sharp HiDPI); applies next frame. */
	public void setResolutionScale(double scale) {
		resolutionScale = Math.max(0.1, Math.min(4, scale));
	}

	public boolean isAutoClear() {
		return autoClear;
	}

	/** false keeps the previous frame on screen (trails, accumulation). */
	public void setAutoClear(boolean autoClear) {
		this.autoClear = autoClear;
	}

	public boolean isOpaque() {
		return opaque;
	}

	/** false keeps shader alpha, letting the canvas background show through. */
	public void setOpaque(boolean opaque) {
		this.opaque = opaque;
	}

	/** Whether the canvas can display the preceding GPU frame while rendering the next. */
	public boolean isPipelinedReadback() {
		return readback.pipelined;
	}

	/**
	 * Set {@code gpu.pipelinedReadback = true} in setup for real-time canvases.
	 * This overlaps GPU work and readback with one frame of display latency.
	 * Scripts that omit this setting retain their original frame timing.
	 * Picking and explicit RenderTarget.toImage() calls always read the current frame.
	 */
	public void setPipelinedReadback(boolean pipelined) {
		readback.pipelined = pipelined;
	}

	/**
	 * In draw(), true when the most recent readback supplied the previous frame.
	 * Use the corresponding camera and object transforms for screen-space labels.
	 * The first frame, resizes and synchronous fallback use the current frame.
	 */
	public boolean isReadbackDelayed() {
		return readback.delayed;
	}

	public float[] getClearColor() {
		return clearColor.clone();
	}

	/** Color used by autoClear and clear(): r, g, b[, a] in 0..1, or a java.awt.Color. */
	public void setClearColor(Object... rgba) {
		float[] c = GpuValues.floats(rgba);
		clearColor = new float[] { c.length > 0 ? c[0] : 0, c.length > 1 ? c[1] : 0, c.length > 2 ? c[2] : 0,
				c.length > 3 ? c[3] : 1 };
	}

	// ---------------------------------------------------------------- resources

	/** A fullscreen fragment shader. It receives {@code in vec2 uv} (0..1, origin bottom-left). */
	public Shader shader(String fragmentSource) {
		return shader(FULLSCREEN_VERTEX, fragmentSource);
	}

	/** A vertex + fragment shader pair. Cached by source. */
	public Shader shader(String vertexSource, String fragmentSource) {
		return shader(vertexSource, null, null, fragmentSource);
	}

	/** Four stages for triangle patches. Draw with gpu.draw(shader, mesh). */
	public Shader shader(String vertexSource, String control, String evaluation, String fragmentSource) {
		if ((control == null) != (evaluation == null))
			throw new IllegalArgumentException("Supply both tessellation stages");
		String key = vertexSource + "\u0000" + fragmentSource;
		if (evaluation != null)
			key += "\u0000" + control + "\u0000" + evaluation;
		Shader cached = shaderCache.get(key);
		if (cached != null)
			return cached;
		Shader shader = track(new Shader(this, vertexSource, control, evaluation, fragmentSource));
		shaderCache.put(key, shader);
		return shader;
	}

	/** A mesh; layout like "position:3 normal:3 uv:2" maps to layout(location = 0, 1, 2). */
	public Mesh mesh(String layout, Object vertices) {
		return mesh(layout, vertices, null);
	}

	/** Per-instance data for gpu.draw(shader, mesh, instances), e.g. instances("offset:2 color:4", floats). */
	public Instances instances(String layout, Object data) {
		return track(new Instances(this, layout, data));
	}

	public Mesh mesh(String layout, Object vertices, Object indices) {
		return track(new Mesh(this, layout, GpuValues.floats(vertices),
				indices == null ? null : GpuValues.ints(indices)));
	}

	/** Unit cube centered on the origin (-0.5..0.5), layout "position:3 normal:3 uv:2". */
	public Mesh cube() {
		return builtin("cube", () -> Geometry.cube());
	}

	/** Unit plane on XZ (-0.5..0.5), facing +Y, layout "position:3 normal:3 uv:2". */
	public Mesh plane() {
		return builtin("plane", () -> Geometry.plane());
	}

	/** Unit quad on XY (-0.5..0.5), facing +Z, for sprites; layout "position:3 normal:3 uv:2". */
	public Mesh quad() {
		return builtin("quad", () -> Geometry.quad());
	}

	/** Sphere of radius 0.5, layout "position:3 normal:3 uv:2". */
	public Mesh sphere() {
		return sphere(32);
	}

	public Mesh sphere(int segments) {
		int s = Math.max(3, Math.min(256, segments));
		return builtin("sphere" + s, () -> Geometry.sphere(s));
	}

	private Mesh builtin(String key, java.util.function.Supplier<float[][]> geometry) {
		Mesh mesh = meshCache.get(key);
		if (mesh == null) {
			float[][] g = geometry.get();
			mesh = mesh(Geometry.LAYOUT, g[0], toInts(g[1]));
			meshCache.put(key, mesh);
		}
		return mesh;
	}

	private static int[] toInts(float[] f) {
		int[] r = new int[f.length];
		for (int i = 0; i < f.length; i++)
			r[i] = (int) f[i];
		return r;
	}

	/** Rasterize detailed vector art once in setup, then reuse the texture on the GPU. */
	public Texture art(int width, int height, Closure<?> paint) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = image.createGraphics();
		try {
			g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setRenderingHint(java.awt.RenderingHints.KEY_FRACTIONALMETRICS, java.awt.RenderingHints.VALUE_FRACTIONALMETRICS_ON);
			paint.call(g);
		} finally {
			g.dispose();
		}
		// Filter premultiplied colors so transparent texels cannot create black fringes.
		Texture result = texture(width, height);
		result.premultiplied = true;
		return result.update(image).mipmap();
	}

	private Instances spriteData;
	private Shader spriteShader, litShader;

	public void sprite(Texture image, double x, double y, double width, double height) {
		sprite(image, x, y, width, height, 0, 1);
	}

	public void sprite(Texture image, double x, double y, double width, double height, double angle, double opacity) {
		sprites(image, new float[] { (float)x, (float)y, (float)width, (float)height, (float)angle, (float)opacity });
	}

	/** Each row is center x/y, width/height in target pixels, clockwise radians, opacity. */
	public void sprites(Texture image, Object rows) {
		if (spriteShader == null)
			spriteShader = shader("""
					layout(location=0) in vec3 position;
					layout(location=2) in vec2 texCoord;
					layout(location=3) in vec4 rect;
					layout(location=4) in vec2 spinAlpha;
					uniform mat4 projection;
					out vec2 uv;
					out float alpha;
					void main(){
					    float c=cos(spinAlpha.x), s=sin(spinAlpha.x);
					    vec2 p=mat2(c,s,-s,c)*(position.xy*vec2(rect.z,-rect.w));
					    gl_Position=projection*vec4(rect.xy+p,0,1);
					    uv=texCoord;
					    alpha=spinAlpha.y;
					}
					""", """
					in vec2 uv;
					in float alpha;
					uniform sampler2D picture;
					uniform float premultiplied;
					out vec4 color;
					void main(){
					    color=texture(picture,uv);
					    if (premultiplied > .5 && color.a > 0.) color.rgb/=color.a;
					    color.a*=clamp(alpha,0.0,1.0);
					}
					""");
		if (spriteData == null)
			spriteData = instances("rect:4 spinAlpha:2", null);
		spriteData.update(rows);
		if (spriteData.getCount() == 0)
			return;
		spriteShader.set("projection", ortho()).set("picture", image).set("premultiplied", image.premultiplied);
		boolean depth = glIsEnabled(GL_DEPTH_TEST), cull = glIsEnabled(GL_CULL_FACE), blending = glIsEnabled(GL_BLEND);
		int src = glGetInteger(GL_BLEND_SRC_RGB), dst = glGetInteger(GL_BLEND_DST_RGB);
		int srcA = glGetInteger(GL_BLEND_SRC_ALPHA), dstA = glGetInteger(GL_BLEND_DST_ALPHA);
		try {
			glDisable(GL_DEPTH_TEST);
			glDisable(GL_CULL_FACE);
			blend("alpha");
			draw(spriteShader, quad(), spriteData);
		} finally {
			if (depth) glEnable(GL_DEPTH_TEST);
			if (cull) glEnable(GL_CULL_FACE);
			if (!blending) glDisable(GL_BLEND);
			glBlendFuncSeparate(src, dst, srcA, dstA);
		}
	}

	/** Opaque studio lighting in view space with a warm key and cool rim. */
	public void lit(Mesh mesh, Mat4 view, Mat4 model, Object color) {
		if (litShader == null)
			litShader = shader("""
					layout(location=0) in vec3 position;
					layout(location=1) in vec3 normal;
					uniform mat4 projection, modelView;
					out vec3 n, p;
					void main(){
					    p=(modelView*vec4(position,1)).xyz;
					    n=transpose(inverse(mat3(modelView)))*normal;
					    gl_Position=projection*vec4(p,1);
					}
					""", """
					in vec3 n,p;
					uniform vec3 base;
					out vec4 color;
					void main(){
					    vec3 N=normalize(n), V=normalize(-p), L=normalize(vec3(-.5,.8,.65));
					    float key=max(dot(N,L),0.);
					    float rim=pow(1.-max(dot(N,V),0.),3.);
					    float gloss=pow(max(dot(N,normalize(V+L)),0.),48.);
					    vec3 light=vec3(.19,.18,.24)+.08*N.y+vec3(1.,.93,.84)*key;
					    color=vec4(sqrt(base*base*light+vec3(.14,.21,.32)*rim+.35*gloss),1);
					}
					""");
		litShader.set("projection", perspective(45, .05, 1000)).set("modelView", view.mul(model)).set("base", color);
		boolean depth = glIsEnabled(GL_DEPTH_TEST);
		glEnable(GL_DEPTH_TEST);
		try {
			draw(litShader, mesh);
		} finally {
			if (!depth) glDisable(GL_DEPTH_TEST);
		}
	}

	// ---------------------------------------------------------------- models

	private final Map<String, Model> models = new HashMap<>();
	private Shader modelShader, shadowShader;
	private Texture white;

	/**
	 * A 3D model from a .glb, .gltf, .obj (+ .mtl) or .stl file path or http(s)
	 * URL, cached per path, so calling it in render() is safe. Prefer .glb: it
	 * keeps materials, textures and the node hierarchy in one file. Draw it with
	 * {@link #render(Model, Mat4, Mat4)}.
	 */
	public Model model(String pathOrUrl) {
		Model cached = models.get(pathOrUrl);
		if (cached != null)
			return cached;
		ModelLoader.Data data;
		try {
			data = ModelLoader.load(pathOrUrl);
		} catch (Exception e) {
			throw new IllegalArgumentException("Cannot load model '" + pathOrUrl + "': " + e.getMessage(), e);
		}
		Model model = track(new Model(this, pathOrUrl, data));
		models.put(pathOrUrl, model);
		return model;
	}

	public Model model(File file) {
		return model(file.getPath());
	}

	/**
	 * Draws a model with lit materials (base color, texture, vertex colors,
	 * metallic, roughness, emissive, alpha) using the same studio lighting and
	 * 45 degree perspective as {@link #lit}. {@code view} is the camera (e.g.
	 * Mat4.lookAt or {@link #orbit}), {@code transform} places the model (e.g.
	 * {@code model.fitOnGround(1)}). Turns on depth testing for the draw.
	 */
	public void render(Model model, Mat4 view, Mat4 transform) {
		render(model, view, transform, perspective(45, .05, 1000));
	}

	public void render(Model model, Mat4 view, Mat4 transform, Mat4 projection) {
		model.check();
		Shader shader = modelShader();
		Mat4 modelView = view.mul(transform);
		shader.set("projection", projection).set("modelView", modelView);
		withModelState(modelView, () -> {
			glDisable(GL_BLEND);
			glDepthMask(true);
			for (Model.Part part : model.getParts())
				if (!part.isBlended())
					drawPart(shader, part);
			blend("alpha");
			glDepthMask(false);
			for (Model.Part part : model.getParts())
				if (part.isBlended())
					drawPart(shader, part);
		});
	}

	/**
	 * Draws every part of a model with a custom shader (attributes position,
	 * normal, uv, color at locations 0 to 3). Before each part it sets these
	 * uniforms when the shader declares them: vec4 baseColor, sampler2D
	 * baseTexture (white when the part has none), float hasTexture, vec3
	 * emissive, float metallic, roughness, alphaMode (0 opaque, 1 mask, 2 blend)
	 * and alphaCutoff. Set the matrices yourself; no GL state is changed.
	 */
	public void draw(Shader shader, Model model) {
		model.check();
		for (Model.Part part : model.getParts()) {
			applyMaterial(shader, part);
			draw(shader, part.getMesh());
		}
	}

	/**
	 * A camera (view matrix) that frames the model placed by {@code transform}
	 * from the given angles in radians: yaw turns around the vertical axis (0
	 * looks from +Z), pitch looks down from above. Spin it with
	 * {@code orbit(model, t, gpu.time * 0.5, 0.35)}. Pair with
	 * {@link #render(Model, Mat4, Mat4)}'s 45 degree perspective.
	 */
	public Mat4 orbit(Model model, Mat4 transform, double yaw, double pitch) {
		float[] b = model.worldBounds(transform);
		double cx = (b[0] + b[3]) / 2, cy = (b[1] + b[4]) / 2, cz = (b[2] + b[5]) / 2;
		double dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
		double radius = Math.max(1e-4, Math.sqrt(dx * dx + dy * dy + dz * dz) / 2);
		double halfV = Math.toRadians(45) / 2, halfH = Math.atan(Math.tan(halfV) * getAspect());
		double distance = radius / Math.sin(Math.min(halfV, halfH)) * 1.1;
		double p = Math.max(-1.55, Math.min(1.55, pitch));
		return Mat4.lookAt(cx + distance * Math.cos(p) * Math.sin(yaw), cy + distance * Math.sin(p),
				cz + distance * Math.cos(p) * Math.cos(yaw), cx, cy, cz, 0, 1, 0);
	}

	/**
	 * A soft shadow on the ground under the model placed by {@code transform}, at
	 * the bottom of its bounding box, so it does not look like it floats. Draw
	 * it before or after the model.
	 */
	public void contactShadow(Model model, Mat4 view, Mat4 transform) {
		contactShadow(model, view, transform, perspective(45, .05, 1000));
	}

	public void contactShadow(Model model, Mat4 view, Mat4 transform, Mat4 projection) {
		if (shadowShader == null)
			shadowShader = shader("""
					layout(location=0) in vec3 position;
					layout(location=2) in vec2 texCoord;
					uniform mat4 mvp;
					out vec2 uv;
					void main(){ uv=texCoord; gl_Position=mvp*vec4(position,1); }
					""", """
					in vec2 uv;
					out vec4 color;
					void main(){
					    float d=length((uv-.5)*2.);
					    color=vec4(0,0,0,.5*(1.-smoothstep(.45,1.,d)));
					}
					""");
		float[] b = model.worldBounds(transform);
		double sx = Math.max(1e-4, (b[3] - b[0]) * 1.6), sz = Math.max(1e-4, (b[5] - b[2]) * 1.6);
		Mat4 place = Mat4.translation((b[0] + b[3]) / 2, b[1] + Math.max(sx, sz) * 0.002, (b[2] + b[5]) / 2)
				.scale(sx, 1, sz);
		shadowShader.set("mvp", projection.mul(view).mul(place));
		withModelState(Mat4.identity(), () -> {
			glDisable(GL_CULL_FACE);
			glDepthMask(false);
			blend("alpha");
			draw(shadowShader, plane());
		});
	}

	/**
	 * Shows a model on its own: scaled to fit, standing on a contact shadow and
	 * slowly turning. Handy for checking a freshly made asset.
	 */
	public void preview(Model model) {
		Mat4 transform = model.fitOnGround(1);
		Mat4 view = orbit(model, transform, time * 0.5, 0.35);
		contactShadow(model, view, transform);
		render(model, view, transform);
	}

	private void drawPart(Shader shader, Model.Part part) {
		if (part.isDoubleSided()) {
			glDisable(GL_CULL_FACE);
		} else {
			glEnable(GL_CULL_FACE);
			glCullFace(GL_BACK);
		}
		applyMaterial(shader, part);
		draw(shader, part.getMesh());
	}

	private void applyMaterial(Shader shader, Model.Part part) {
		Texture texture = part.getTexture();
		shader.set("baseColor", (Object) part.getBaseColor()).set("emissive", (Object) part.getEmissive())
				.set("metallic", part.getMetallic()).set("roughness", part.getRoughness())
				.set("alphaMode", switch (part.getAlphaMode()) {
				case "MASK" -> 1;
				case "BLEND" -> 2;
				default -> 0;
				}).set("alphaCutoff", part.getAlphaCutoff()).set("hasTexture", texture == null ? 0 : 1);
		if (shader.has("baseTexture"))
			shader.set("baseTexture", texture == null ? white() : texture);
	}

	/** Runs body with depth testing on, restoring depth, cull, blend and winding state afterwards. */
	private void withModelState(Mat4 modelView, Runnable body) {
		boolean depth = glIsEnabled(GL_DEPTH_TEST), cull = glIsEnabled(GL_CULL_FACE), blending = glIsEnabled(GL_BLEND);
		boolean depthWrite = glGetBoolean(GL_DEPTH_WRITEMASK);
		int depthFunc = glGetInteger(GL_DEPTH_FUNC), cullFace = glGetInteger(GL_CULL_FACE_MODE),
				frontFace = glGetInteger(GL_FRONT_FACE);
		int src = glGetInteger(GL_BLEND_SRC_RGB), dst = glGetInteger(GL_BLEND_DST_RGB);
		int srcA = glGetInteger(GL_BLEND_SRC_ALPHA), dstA = glGetInteger(GL_BLEND_DST_ALPHA);
		float[] m = modelView.m;
		float det = m[0] * (m[5] * m[10] - m[9] * m[6]) - m[4] * (m[1] * m[10] - m[9] * m[2])
				+ m[8] * (m[1] * m[6] - m[5] * m[2]);
		try {
			glEnable(GL_DEPTH_TEST);
			glDepthFunc(GL_LEQUAL);
			// A mirroring transform flips triangle winding.
			glFrontFace(det < 0 ? GL_CW : GL_CCW);
			body.run();
		} finally {
			if (!depth) glDisable(GL_DEPTH_TEST);
			if (cull) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
			if (blending) glEnable(GL_BLEND); else glDisable(GL_BLEND);
			glDepthMask(depthWrite);
			glDepthFunc(depthFunc);
			glCullFace(cullFace);
			glFrontFace(frontFace);
			glBlendFuncSeparate(src, dst, srcA, dstA);
		}
	}

	Texture white() {
		if (white == null)
			white = texture(1, 1).update(new float[] { 1, 1, 1, 1 });
		return white;
	}

	/** An uncached texture for an image (a model owns it and frees it with itself). */
	Texture imageTexture(BufferedImage image) {
		return track(new Texture(this, image.getWidth(), image.getHeight(), false)).update(image);
	}

	private Shader modelShader() {
		if (modelShader == null)
			modelShader = shader("""
					layout(location=0) in vec3 position;
					layout(location=1) in vec3 normal;
					layout(location=2) in vec2 texCoord;
					layout(location=3) in vec4 vertexColor;
					uniform mat4 projection, modelView;
					out vec3 n, p;
					out vec2 tc;
					out vec4 vc;
					void main(){
					    p=(modelView*vec4(position,1)).xyz;
					    n=transpose(inverse(mat3(modelView)))*normal;
					    tc=texCoord;
					    vc=vertexColor;
					    gl_Position=projection*vec4(p,1);
					}
					""", """
					in vec3 n, p;
					in vec2 tc;
					in vec4 vc;
					uniform vec4 baseColor;
					uniform sampler2D baseTexture;
					uniform float hasTexture, metallic, roughness, alphaMode, alphaCutoff;
					uniform vec3 emissive;
					out vec4 color;
					void main(){
					    vec4 albedo=baseColor*vc;
					    if (hasTexture > .5) {
					        vec4 t=texture(baseTexture,tc);
					        albedo*=vec4(pow(t.rgb,vec3(2.2)),t.a);
					    }
					    if (alphaMode > .5 && alphaMode < 1.5 && albedo.a < alphaCutoff) discard;
					    vec3 N=normalize(n);
					    if (!gl_FrontFacing) N=-N;
					    vec3 V=normalize(-p), L=normalize(vec3(-.5,.8,.65)), H=normalize(V+L);
					    float r=clamp(roughness,.04,1.), a=r*r;
					    float nv=max(dot(N,V),0.), key=max(dot(N,L),0.);
					    float shininess=min(2./(a*a)-2.,4096.);
					    float lobe=pow(max(dot(N,H),0.),shininess)*(shininess+8.)/25.13;
					    vec3 f0=mix(vec3(.04),albedo.rgb,metallic);
					    float fresnel=pow(1.-nv,5.);
					    vec3 fEnv=f0+(max(vec3(1.-r),f0)-f0)*fresnel;
					    vec3 keyLight=vec3(1.,.93,.84);
					    vec3 ambient=vec3(.19,.18,.24)+.08*N.y;
					    vec3 R=reflect(-V,N);
					    vec3 sky=mix(vec3(.12,.11,.12),vec3(.75,.8,.9),smoothstep(-.3,.6,R.y));
					    vec3 env=mix(sky,vec3(.38,.4,.44),r);
					    vec3 c=albedo.rgb*(1.-metallic)*(ambient+keyLight*key)
					          +f0*keyLight*lobe*key
					          +fEnv*env*(.25+.75*metallic)
					          +vec3(.14,.21,.32)*pow(1.-nv,3.)*.6
					          +emissive;
					    color=vec4(pow(max(c,0.),vec3(1./2.2)),alphaMode > 1.5 ? albedo.a : 1.);
					}
					""");
		return modelShader;
	}

	/** A texture from an image (cached per image object; call texture.update(img) after changing it). */
	public Texture texture(BufferedImage image) {
		Texture texture = imageTextures.get(image);
		if (texture == null) {
			texture = track(new Texture(this, image.getWidth(), image.getHeight(), false)).update(image);
			imageTextures.put(image, texture);
		}
		return texture;
	}

	/** A texture loaded from a file path or http(s) URL (cached per path). */
	public Texture texture(String pathOrUrl) {
		Texture texture = fileTextures.get(pathOrUrl);
		if (texture == null) {
			BufferedImage image;
			try {
				image = pathOrUrl.matches("(?i)https?://.*") ? ImageIO.read(URI.create(pathOrUrl).toURL())
						: ImageIO.read(new File(pathOrUrl));
			} catch (Exception e) {
				throw new IllegalArgumentException("Cannot load texture '" + pathOrUrl + "': " + e.getMessage(), e);
			}
			if (image == null)
				throw new IllegalArgumentException("Cannot load texture '" + pathOrUrl + "': not an image");
			texture = track(new Texture(this, image.getWidth(), image.getHeight(), false)).update(image);
			fileTextures.put(pathOrUrl, texture);
		}
		return texture;
	}

	/** An empty 8-bit RGBA texture. */
	public Texture texture(int width, int height) {
		return track(new Texture(this, width, height, false));
	}

	/** An empty RGBA32F texture (nearest filtering) for simulation data. */
	public Texture floatTexture(int width, int height) {
		return track(new Texture(this, width, height, true));
	}

	/** An RGBA32F texture filled with 4 floats per texel, rows from the bottom up. */
	public Texture floatTexture(int width, int height, Object rgba) {
		return floatTexture(width, height).update(rgba);
	}

	/** An offscreen 8-bit color + depth target. */
	public RenderTarget target(int width, int height) {
		return target(width, height, false);
	}

	/** An offscreen target; floating = true gives an RGBA32F color texture. */
	public RenderTarget target(int width, int height, boolean floating) {
		return track(new RenderTarget(this, width, height, floating));
	}

	/** Two float targets for read/write simulation steps. */
	public PingPong pingPong(int width, int height) {
		return pingPong(width, height, true);
	}

	public PingPong pingPong(int width, int height, boolean floating) {
		return new PingPong(target(width, height, floating), target(width, height, floating));
	}

	// ---------------------------------------------------------------- physically based rendering

	private Pbr pbr;

	/**
	 * The physically based renderer for this canvas (created once, then the same
	 * object): metallic-roughness materials, sun/point/spot lights with soft
	 * shadows, image-based lighting from an environment, HDR bloom and tone
	 * mapping. Keep it in a @Field from setup; see {@link Pbr}.
	 */
	public Pbr pbr() {
		if (pbr == null)
			pbr = track(new Pbr(this));
		return pbr;
	}

	/** A PBR material from properties, e.g. gpu.material(color: Color.RED, metallic: 1, roughness: 0.25). */
	public Material material(Map<String, ?> properties) {
		return new Material(properties);
	}

	public Material material() {
		return new Material();
	}

	/** The target draws go to now (the screen, or the target of an enclosing into()). */
	RenderTarget currentTarget() {
		return current;
	}

	// ---------------------------------------------------------------- targets

	/** Renders the closure's draws into target (a RenderTarget, or a PingPong's write target). */
	public void into(Object target, Closure<?> body) {
		RenderTarget previous = current;
		bind(resolve(target));
		try {
			if (body.getMaximumNumberOfParameters() > 0)
				body.call(this);
			else
				body.call();
		} finally {
			bind(previous);
		}
	}

	/** Java-friendly form of {@link #into(Object, Closure)}. */
	public void into(Object target, Runnable body) {
		RenderTarget previous = current;
		bind(resolve(target));
		try {
			body.run();
		} finally {
			bind(previous);
		}
	}

	/** Makes target current until bindScreen() (prefer into(target) { ... }). */
	public void bind(RenderTarget target) {
		current = target == null ? screen : target;
		glBindFramebuffer(GL_FRAMEBUFFER, current.fbo);
		glViewport(0, 0, current.getWidth(), current.getHeight());
	}

	public void bindScreen() {
		bind(screen);
	}

	private RenderTarget resolve(Object target) {
		if (target == null)
			return screen;
		if (target instanceof RenderTarget)
			return (RenderTarget) target;
		if (target instanceof PingPong)
			return ((PingPong) target).getWrite();
		throw new IllegalArgumentException("Not a render target: " + target.getClass().getSimpleName());
	}

	void rebindCurrent() {
		if (current != null)
			glBindFramebuffer(GL_FRAMEBUFFER, current.fbo);
	}

	void restoreProgram() {
		glUseProgram(activeProgram);
	}

	// ---------------------------------------------------------------- drawing

	/** Clears the current target's color and depth with clearColor. */
	public void clear() {
		clear(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
	}

	public void clear(double r, double g, double b) {
		clear(r, g, b, 1);
	}

	public void clear(double r, double g, double b, double a) {
		glClearColor((float) r, (float) g, (float) b, (float) a);
		glDepthMask(true);
		glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
	}

	/**
	 * Runs a fullscreen shader over the current target. It ignores and leaves the
	 * depth buffer alone, so a background drawn first never hides 3D drawn after.
	 */
	public void draw(Shader shader) {
		if (shader != null && shader.patches)
			throw new IllegalArgumentException("Tessellation requires a triangle mesh, use gpu.draw(shader, mesh)");
		useShader(shader);
		boolean depth = glIsEnabled(GL_DEPTH_TEST), cull = glIsEnabled(GL_CULL_FACE);
		if (depth)
			glDisable(GL_DEPTH_TEST);
		if (cull)
			glDisable(GL_CULL_FACE);
		glBindVertexArray(quadVao);
		glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
		glBindVertexArray(0);
		if (depth)
			glEnable(GL_DEPTH_TEST);
		if (cull)
			glEnable(GL_CULL_FACE);
	}

	/** Draws a mesh. */
	public void draw(Shader shader, Mesh mesh) {
		draw(shader, mesh, -1);
	}

	/** Draws one copy of mesh per instance, with the instance attributes after the mesh's locations. */
	public void draw(Shader shader, Mesh mesh, Instances instances) {
		if (instances == null)
			throw new IllegalArgumentException("instances is null");
		useShader(shader);
		mesh.render(instances, shader.patches);
	}

	/** Draws a mesh as `instances` instances; read gl_InstanceID in the vertex shader. */
	public void draw(Shader shader, Mesh mesh, int instances) {
		useShader(shader);
		mesh.render(instances, shader.patches);
	}

	private void useShader(Shader shader) {
		if (shader == null)
			throw new IllegalArgumentException("shader is null");
		shader.bind();
		activeProgram = shader.program;
	}

	/** Runs a fullscreen shader into target (a RenderTarget, or a PingPong's write target). */
	public void pass(Shader shader, Object target) {
		into(target, (Runnable) () -> draw(shader));
	}

	/** One simulation step: draws shader into sim.write, then swaps. */
	public void step(Shader shader, PingPong sim) {
		pass(shader, sim.getWrite());
		sim.swap();
	}

	/** One simulation step that first binds the current state (sim.read) to the sampler stateUniform. */
	public void step(Shader shader, PingPong sim, String stateUniform) {
		shader.set(stateUniform, sim.getRead());
		step(shader, sim);
	}

	// ---------------------------------------------------------------- state

	public void depthTest(boolean on) {
		if (on) {
			glEnable(GL_DEPTH_TEST);
			glDepthFunc(GL_LEQUAL);
		} else {
			glDisable(GL_DEPTH_TEST);
		}
	}

	/** Blending: "none", "alpha", "add", "multiply" or "premultiplied". */
	public void blend(String mode) {
		String m = mode == null ? "none" : mode.toLowerCase(Locale.ROOT);
		if (m.equals("none") || m.equals("off") || m.equals("false")) {
			glDisable(GL_BLEND);
			return;
		}
		glEnable(GL_BLEND);
		switch (m) {
		case "alpha" -> glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
		case "add", "additive" -> glBlendFunc(GL_SRC_ALPHA, GL_ONE);
		case "multiply" -> glBlendFunc(GL_DST_COLOR, GL_ZERO);
		case "premultiplied" -> glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
		default -> throw new IllegalArgumentException("Unknown blend mode '" + mode + "'");
		}
	}

	public void blend(boolean on) {
		blend(on ? "alpha" : "none");
	}

	/** Back-face culling (counter-clockwise triangles face front). */
	public void cull(boolean on) {
		if (on) {
			glEnable(GL_CULL_FACE);
			glCullFace(GL_BACK);
		} else {
			glDisable(GL_CULL_FACE);
		}
	}

	public void wireframe(boolean on) {
		glPolygonMode(GL_FRONT_AND_BACK, on ? GL_LINE : GL_FILL);
	}

	public void viewport(int x, int y, int width, int height) {
		glViewport(x, y, width, height);
	}

	// ---------------------------------------------------------------- math helpers

	/** Perspective projection with the current target's aspect ratio. */
	public Mat4 perspective(double fovYDegrees, double near, double far) {
		return Mat4.perspective(fovYDegrees, getAspect(), near, far);
	}

	/** Pixel-space orthographic projection of the current target: (0,0) top-left, y down. */
	public Mat4 ortho() {
		return Mat4.ortho(0, targetWidth(), targetHeight(), 0, -1, 1);
	}

	// ---------------------------------------------------------------- lifecycle

	/** Reject off-thread deletion before changing resource state or entering LWJGL. */
	void checkDeleteThread() {
		if (Thread.currentThread() != owner)
			throw new IllegalStateException("Delete GPU resources on the canvas OpenGL thread in setup, render or destroy");
	}

	private <T extends GpuResource> T track(T resource) {
		resources.add(resource);
		return resource;
	}

	void forget(GpuResource resource) {
		resources.remove(resource);
		if (resource instanceof Shader)
			shaderCache.values().remove(resource);
		else if (resource instanceof Mesh)
			meshCache.values().remove(resource);
		else if (resource instanceof Texture) {
			fileTextures.values().remove(resource);
			imageTextures.values().remove(resource);
		} else if (resource instanceof Model)
			models.values().remove(resource);
		else if (resource == pbr)
			pbr = null;
	}

	void dispose() {
		readback.close();
		for (GpuResource resource : new ArrayList<>(resources)) {
			try {
				resource.delete();
			} catch (RuntimeException ignored) {
				// Keep freeing the rest.
			}
		}
		resources.clear();
		glBindFramebuffer(GL_FRAMEBUFFER, 0);
		screen.delete();
		glDeleteVertexArrays(quadVao);
		glDeleteBuffers(quadVbo);
	}
}
