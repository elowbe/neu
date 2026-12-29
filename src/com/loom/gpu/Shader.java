package com.loom.gpu;

import static org.lwjgl.opengl.GL11.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11.glBindTexture;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL21.GL_FLOAT_MAT2x3;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL40.*;

import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.lwjgl.system.MemoryStack;

/**
 * A compiled and linked GLSL program. Sources without a {@code #version} line
 * get {@code #version 400 core}. {@link #set(String, Object...)} reads each
 * uniform's declared GLSL type, so numbers, lists, arrays, {@link Mat4},
 * java.awt.Color, {@link Texture} and {@link RenderTarget} values are uploaded
 * the right way; uniforms the compiler removed are ignored. Values persist
 * until changed. Declared uniforms named uTime, uDelta, uFrame, uResolution and
 * uMouse (or iTime, iTimeDelta, iFrame, iResolution, iMouse) are filled in on
 * every draw.
 */
public final class Shader implements GpuResource {
	static final String DEFAULT_VERSION = com.loom.GLContextManager.GLSL_VERSION;
	private static final Pattern VERSION = Pattern.compile("(?m)^\\h*#\\h*version\\b");
	private static final Pattern LOG_LINE = Pattern.compile("(\\d+)[:(](\\d+)\\)?\\s*:");

	private record Uniform(int location, int type, int size) {
	}

	final Gpu gpu;
	final int program;
	private final Map<String, Uniform> uniforms = new HashMap<>();
	private final Map<String, Integer> samplerUnits = new LinkedHashMap<>();
	private final Map<Integer, Texture> boundTextures = new HashMap<>();
	private boolean deleted;

	final boolean patches;

	Shader(Gpu gpu, String vertex, String control, String evaluation, String fragment) {
		this.gpu = gpu;
		patches = evaluation != null;
		program = link(vertex, control, evaluation, fragment);
		try {
			readUniforms();
		} catch (RuntimeException e) {
			glDeleteProgram(program);
			throw e;
		}
	}

	/** Link in the current context. The caller owns the returned raw OpenGL program. */
	public static int link(String vertex, String fragment) {
		return link(vertex, null, null, fragment);
	}

	private static int link(String vertex, String control, String evaluation, String fragment) {
		int program = glCreateProgram();
		try {
			attach(program, GL_VERTEX_SHADER, "Vertex", vertex);
			if (evaluation != null) {
				attach(program, GL_TESS_CONTROL_SHADER, "Tessellation control", control);
				attach(program, GL_TESS_EVALUATION_SHADER, "Tessellation evaluation", evaluation);
			}
			attach(program, GL_FRAGMENT_SHADER, "Fragment", fragment);
			glLinkProgram(program);
			if (glGetProgrami(program, GL_LINK_STATUS) == 0)
				throw new IllegalArgumentException("Shader link failed: " + glGetProgramInfoLog(program).trim());
			return program;
		} catch (RuntimeException | LinkageError e) {
			glDeleteProgram(program);
			throw e;
		}
	}

	private static void attach(int program, int kind, String label, String source) {
		int stage = compile(kind, label, source);
		glAttachShader(program, stage);
		glDeleteShader(stage); // retained by the program until it is deleted
	}

	private static int compile(int kind, String label, String source) {
		if (source == null || source.isBlank())
			throw new IllegalArgumentException(label + " shader source is empty");
		boolean added = !VERSION.matcher(source).find();
		String full = added ? DEFAULT_VERSION + "\n" + source : source;
		int shader = glCreateShader(kind);
		glShaderSource(shader, full);
		glCompileShader(shader);
		if (glGetShaderi(shader, GL_COMPILE_STATUS) == 0) {
			String log = glGetShaderInfoLog(shader);
			glDeleteShader(shader);
			throw new IllegalArgumentException(label + " shader compile failed:\n" + explain(log, source, added ? 1 : 0));
		}
		return shader;
	}

	/** Rewrites driver line numbers to the script's source lines and quotes each failing line. */
	private static String explain(String log, String source, int offset) {
		String[] lines = source.split("\n", -1);
		StringBuilder out = new StringBuilder();
		for (String entry : log.trim().split("\n")) {
			Matcher m = LOG_LINE.matcher(entry);
			if (m.find()) {
				int line = Integer.parseInt(m.group(2)) - offset;
				out.append("line ").append(line).append(": ").append(entry.substring(m.end()).trim());
				if (line >= 1 && line <= lines.length)
					out.append("\n    > ").append(lines[line - 1].trim());
			} else {
				out.append(entry.trim());
			}
			out.append('\n');
		}
		return out.toString().trim();
	}

	private void readUniforms() {
		int count = glGetProgrami(program, GL_ACTIVE_UNIFORMS);
		int nextUnit = 0;
		glUseProgram(program);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer size = stack.mallocInt(1), type = stack.mallocInt(1);
			for (int i = 0; i < count; i++) {
				String name = glGetActiveUniform(program, i, size, type);
				int location = glGetUniformLocation(program, name);
				if (location < 0)
					continue;
				Uniform uniform = new Uniform(location, type.get(0), size.get(0));
				String base = name.endsWith("[0]") ? name.substring(0, name.length() - 3) : name;
				uniforms.put(base, uniform);
				uniforms.put(name, uniform);
				if (isSampler(uniform.type)) {
					samplerUnits.put(base, nextUnit);
					glUniform1i(location, nextUnit);
					nextUnit++;
				}
			}
		}
		gpu.restoreProgram();
	}

	private static boolean isSampler(int type) {
		return type == GL_SAMPLER_2D || type == GL_INT_SAMPLER_2D || type == GL_UNSIGNED_INT_SAMPLER_2D
				|| type == GL_SAMPLER_2D_SHADOW;
	}

	/** True if the program has an active uniform with this name. */
	public boolean has(String name) {
		return uniforms.containsKey(name);
	}

	/**
	 * Sets a uniform: {@code set("uColor", 1, 0.5, 0)}, {@code set("uMvp", mat)},
	 * {@code set("uTex", texture)}, {@code set("uLights", [x0,y0,z0, x1,y1,z1])}.
	 * One number fills every component of a vector. Returns this shader.
	 */
	public Shader set(String name, Object... values) {
		check();
		Uniform uniform = uniforms.get(name);
		if (uniform == null || values == null || values.length == 0)
			return this;
		if (isSampler(uniform.type)) {
			Object value = values[0];
			Texture texture = value instanceof RenderTarget ? ((RenderTarget) value).getTexture()
					: value instanceof Texture ? (Texture) value : null;
			if (texture == null)
				throw new IllegalArgumentException("uniform " + name + " is a sampler; pass a Texture or RenderTarget");
			boundTextures.put(samplerUnits.get(name.endsWith("[0]") ? name.substring(0, name.length() - 3) : name),
					texture);
			return this;
		}
		float[] data;
		try {
			data = GpuValues.floats(values);
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("uniform " + name + ": " + e.getMessage());
		}
		glUseProgram(program);
		try {
			upload(name, uniform, data);
		} finally {
			gpu.restoreProgram();
		}
		return this;
	}

	private void upload(String name, Uniform u, float[] data) {
		int components = components(u.type);
		boolean matrix = isMatrix(u.type);
		if (data.length < components) {
			if (data.length == 1 && !matrix) {
				float v = data[0];
				data = new float[components];
				java.util.Arrays.fill(data, v);
			} else {
				throw new IllegalArgumentException("uniform " + name + " needs " + components + " values, got "
						+ data.length);
			}
		}
		int count = Math.min(u.size, data.length / components);
		if (count * components != data.length)
			data = java.util.Arrays.copyOf(data, count * components);
		int loc = u.location;
		switch (u.type) {
		case GL_FLOAT -> glUniform1fv(loc, data);
		case GL_FLOAT_VEC2 -> glUniform2fv(loc, data);
		case GL_FLOAT_VEC3 -> glUniform3fv(loc, data);
		case GL_FLOAT_VEC4 -> glUniform4fv(loc, data);
		case GL_FLOAT_MAT2 -> glUniformMatrix2fv(loc, false, data);
		case GL_FLOAT_MAT3 -> glUniformMatrix3fv(loc, false, data);
		case GL_FLOAT_MAT4 -> glUniformMatrix4fv(loc, false, data);
		case GL_INT, GL_BOOL -> glUniform1iv(loc, GpuValues.ints(data));
		case GL_INT_VEC2, GL_BOOL_VEC2 -> glUniform2iv(loc, GpuValues.ints(data));
		case GL_INT_VEC3, GL_BOOL_VEC3 -> glUniform3iv(loc, GpuValues.ints(data));
		case GL_INT_VEC4, GL_BOOL_VEC4 -> glUniform4iv(loc, GpuValues.ints(data));
		case GL_UNSIGNED_INT -> glUniform1uiv(loc, GpuValues.ints(data));
		case GL_UNSIGNED_INT_VEC2 -> glUniform2uiv(loc, GpuValues.ints(data));
		case GL_UNSIGNED_INT_VEC3 -> glUniform3uiv(loc, GpuValues.ints(data));
		case GL_UNSIGNED_INT_VEC4 -> glUniform4uiv(loc, GpuValues.ints(data));
		default -> throw new IllegalArgumentException("uniform " + name + " has an unsupported type (0x"
				+ Integer.toHexString(u.type) + "); set it with raw GL");
		}
	}

	private static boolean isMatrix(int type) {
		return type == GL_FLOAT_MAT2 || type == GL_FLOAT_MAT3 || type == GL_FLOAT_MAT4 || type == GL_FLOAT_MAT2x3;
	}

	private static int components(int type) {
		return switch (type) {
		case GL_FLOAT_VEC2, GL_INT_VEC2, GL_BOOL_VEC2, GL_UNSIGNED_INT_VEC2 -> 2;
		case GL_FLOAT_VEC3, GL_INT_VEC3, GL_BOOL_VEC3, GL_UNSIGNED_INT_VEC3 -> 3;
		case GL_FLOAT_VEC4, GL_INT_VEC4, GL_BOOL_VEC4, GL_UNSIGNED_INT_VEC4, GL_FLOAT_MAT2 -> 4;
		case GL_FLOAT_MAT3 -> 9;
		case GL_FLOAT_MAT4 -> 16;
		default -> 1;
		};
	}

	/** Makes this program current, binds its textures and fills the automatic uniforms. */
	void bind() {
		check();
		glUseProgram(program);
		for (Map.Entry<Integer, Texture> entry : boundTextures.entrySet()) {
			glActiveTexture(GL_TEXTURE0 + entry.getKey());
			glBindTexture(GL_TEXTURE_2D, entry.getValue().id);
		}
		glActiveTexture(GL_TEXTURE0);
		float w = gpu.targetWidth(), h = gpu.targetHeight();
		auto("uTime", "iTime", gpu.getTime());
		auto("uDelta", "iTimeDelta", gpu.getDelta());
		auto("uFrame", "iFrame", gpu.getFrame());
		auto("uResolution", "iResolution", w, h, 1f);
		float[] mouse = gpu.glMouse();
		auto("uMouse", "iMouse", mouse[0], mouse[1], mouse[2], 0f);
	}

	private void auto(String name, String alias, float... values) {
		Uniform u = uniforms.get(name);
		if (u == null)
			u = uniforms.get(alias);
		if (u != null && !isSampler(u.type))
			upload(name, u, components(u.type) >= values.length || values.length == 1 ? values
					: java.util.Arrays.copyOf(values, components(u.type)));
	}

	/** The OpenGL program name, for raw GL calls. */
	public int getProgram() {
		return program;
	}

	private void check() {
		if (deleted)
			throw new IllegalStateException("Shader was deleted");
	}

	@Override
	public void delete() {
		if (!deleted) {
			gpu.checkDeleteThread();
			deleted = true;
			glDeleteProgram(program);
			gpu.forget(this);
		}
	}
}
