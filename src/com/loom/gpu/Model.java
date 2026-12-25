package com.loom.gpu;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A 3D model loaded with {@link Gpu#model(String)} from a {@code .glb},
 * {@code .gltf}, {@code .obj} or {@code .stl} file: one {@link Part} per
 * material, in model space (node transforms are already applied). Draw it with
 * {@link Gpu#render(Model, Mat4, Mat4)}, or with a custom shader through
 * {@link Gpu#draw(Shader, Model)}.
 * <p>
 * Part meshes use the layout {@code "position:3 normal:3 uv:2 color:4"}
 * (locations 0 to 3); uv has v = 0 at the bottom of the texture.
 */
public final class Model implements GpuResource {
	/** Triangles that share one material. Colors are linear, as in glTF. */
	public static final class Part {
		private final String name;
		private final Mesh mesh;
		private final int triangles;
		private float[] baseColor;
		private float[] emissive;
		private float metallic, roughness, alphaCutoff;
		private Texture texture, normalTexture, metallicRoughnessTexture, occlusionTexture, emissiveTexture;
		private float normalScale, occlusionStrength, clearcoat, clearcoatRoughness, sheenRoughness;
		private float[] sheen;
		private String alphaMode;
		private boolean doubleSided;

		Part(String name, Mesh mesh, int triangles, ModelLoader.Material material, Texture texture,
				Texture normalTexture, Texture metallicRoughnessTexture, Texture occlusionTexture,
				Texture emissiveTexture) {
			this.normalTexture = normalTexture;
			this.metallicRoughnessTexture = metallicRoughnessTexture;
			this.occlusionTexture = occlusionTexture;
			this.emissiveTexture = emissiveTexture;
			this.normalScale = material.normalScale;
			this.occlusionStrength = material.occlusionStrength;
			this.clearcoat = material.clearcoat;
			this.clearcoatRoughness = material.clearcoatRoughness;
			this.sheen = material.sheen.clone();
			this.sheenRoughness = material.sheenRoughness;
			this.name = name;
			this.mesh = mesh;
			this.triangles = triangles;
			this.baseColor = material.baseColor.clone();
			this.emissive = material.emissive.clone();
			this.metallic = material.metallic;
			this.roughness = material.roughness;
			this.alphaCutoff = material.alphaCutoff;
			this.alphaMode = material.alphaMode;
			this.doubleSided = material.doubleSided;
			this.texture = texture;
		}

		/** The material name (or the file's part name). */
		public String getName() {
			return name;
		}

		public Mesh getMesh() {
			return mesh;
		}

		public int getTriangleCount() {
			return triangles;
		}

		/** Linear RGBA multiplied with the texture and vertex colors. */
		public float[] getBaseColor() {
			return baseColor.clone();
		}

		/** Sets the linear base color: r, g, b[, a] in 0..1. */
		public Part setBaseColor(Object... rgba) {
			float[] c = GpuValues.floats(rgba);
			baseColor = new float[] { at(c, 0, 1), at(c, 1, 1), at(c, 2, 1), at(c, 3, baseColor[3]) };
			return this;
		}

		/** Sets the base color from a display color, like gpu.lit: r, g, b[, a] in 0..1 or a java.awt.Color. */
		public Part setColor(Object... rgba) {
			float[] c = GpuValues.floats(rgba);
			baseColor = new float[] { srgbToLinear(at(c, 0, 1)), srgbToLinear(at(c, 1, 1)), srgbToLinear(at(c, 2, 1)),
					at(c, 3, baseColor[3]) };
			return this;
		}

		public float[] getEmissive() {
			return emissive.clone();
		}

		/** Linear emitted light added after lighting (glows in the dark). */
		public Part setEmissive(Object... rgb) {
			float[] c = GpuValues.floats(rgb);
			emissive = new float[] { at(c, 0, 0), at(c, 1, 0), at(c, 2, 0) };
			return this;
		}

		public float getMetallic() {
			return metallic;
		}

		public Part setMetallic(double metallic) {
			this.metallic = clamp(metallic);
			return this;
		}

		public float getRoughness() {
			return roughness;
		}

		public Part setRoughness(double roughness) {
			this.roughness = clamp(roughness);
			return this;
		}

		/** The base color texture, or null. */
		public Texture getTexture() {
			return texture;
		}

		public Part setTexture(Texture texture) {
			this.texture = texture;
			return this;
		}

		/** Tangent-space normal map used by gpu.pbr() (null if the material has none). */
		public Texture getNormalTexture() {
			return normalTexture;
		}

		public Part setNormalTexture(Texture texture) {
			normalTexture = texture;
			return this;
		}

		/** glTF metallic (blue) and roughness (green) map used by gpu.pbr(), or null. */
		public Texture getMetallicRoughnessTexture() {
			return metallicRoughnessTexture;
		}

		public Part setMetallicRoughnessTexture(Texture texture) {
			metallicRoughnessTexture = texture;
			return this;
		}

		/** Ambient occlusion map (red) used by gpu.pbr(), or null. */
		public Texture getOcclusionTexture() {
			return occlusionTexture;
		}

		public Part setOcclusionTexture(Texture texture) {
			occlusionTexture = texture;
			return this;
		}

		/** Emission map used by gpu.pbr(), or null. */
		public Texture getEmissiveTexture() {
			return emissiveTexture;
		}

		public Part setEmissiveTexture(Texture texture) {
			emissiveTexture = texture;
			return this;
		}

		public float getNormalScale() {
			return normalScale;
		}

		public Part setNormalScale(double scale) {
			normalScale = (float) scale;
			return this;
		}

		public float getOcclusionStrength() {
			return occlusionStrength;
		}

		public Part setOcclusionStrength(double strength) {
			occlusionStrength = clamp(strength);
			return this;
		}

		/** Clearcoat layer amount from KHR_materials_clearcoat (0 none). */
		public float getClearcoat() {
			return clearcoat;
		}

		public Part setClearcoat(double amount) {
			clearcoat = clamp(amount);
			return this;
		}

		public float getClearcoatRoughness() {
			return clearcoatRoughness;
		}

		public Part setClearcoatRoughness(double roughness) {
			clearcoatRoughness = clamp(roughness);
			return this;
		}

		/** Linear sheen color from KHR_materials_sheen (black = none). */
		public float[] getSheen() {
			return sheen.clone();
		}

		public float getSheenRoughness() {
			return sheenRoughness;
		}

		/** "OPAQUE", "MASK" (cut out below alphaCutoff) or "BLEND" (see-through, drawn last). */
		public String getAlphaMode() {
			return alphaMode;
		}

		public Part setAlphaMode(String alphaMode) {
			String mode = alphaMode == null ? "OPAQUE" : alphaMode.toUpperCase(java.util.Locale.ROOT);
			if (!mode.equals("OPAQUE") && !mode.equals("MASK") && !mode.equals("BLEND"))
				throw new IllegalArgumentException("alphaMode must be OPAQUE, MASK or BLEND");
			this.alphaMode = mode;
			return this;
		}

		public float getAlphaCutoff() {
			return alphaCutoff;
		}

		public Part setAlphaCutoff(double alphaCutoff) {
			this.alphaCutoff = clamp(alphaCutoff);
			return this;
		}

		/** true draws back faces too (thin surfaces such as leaves and cloth). */
		public boolean isDoubleSided() {
			return doubleSided;
		}

		public Part setDoubleSided(boolean doubleSided) {
			this.doubleSided = doubleSided;
			return this;
		}

		boolean isBlended() {
			return alphaMode.equals("BLEND");
		}

		@Override
		public String toString() {
			return "Part " + name + " (" + triangles + " triangles)";
		}

		private static float at(float[] c, int i, float fallback) {
			return i < c.length ? c[i] : fallback;
		}

		private static float clamp(double v) {
			return (float) Math.max(0, Math.min(1, v));
		}

		static float srgbToLinear(float c) {
			return c <= 0.04045f ? c / 12.92f : (float) Math.pow((c + 0.055f) / 1.055f, 2.4f);
		}
	}

	private final Gpu gpu;
	private final String source;
	private final List<Part> parts;
	private final List<String> warnings;
	private final List<Texture> ownTextures = new ArrayList<>();
	private final float[] min, max;
	private boolean deleted;

	Model(Gpu gpu, String source, ModelLoader.Data data) {
		this.gpu = gpu;
		this.source = source;
		List<Part> built = new ArrayList<>();
		java.util.Map<java.awt.image.BufferedImage, Texture> images = new java.util.IdentityHashMap<>();
		for (ModelLoader.Part part : data.parts) {
			Mesh mesh = gpu.mesh(ModelLoader.LAYOUT, part.vertices, part.indices);
			ModelLoader.Material m = part.material;
			built.add(new Part(part.name, mesh, part.indices.length / 3, m, texture(m.baseColorImage, images),
					texture(m.normalImage, images), texture(m.metallicRoughnessImage, images),
					texture(m.occlusionImage, images), texture(m.emissiveImage, images)));
		}
		parts = Collections.unmodifiableList(built);
		warnings = List.copyOf(data.warnings);
		min = data.min.clone();
		max = data.max.clone();
	}

	/** One GPU texture per distinct image, shared by the parts that use it. */
	private Texture texture(java.awt.image.BufferedImage image, java.util.Map<java.awt.image.BufferedImage, Texture> images) {
		if (image == null)
			return null;
		return images.computeIfAbsent(image, i -> {
			Texture texture = gpu.imageTexture(i).repeat().mipmap();
			ownTextures.add(texture);
			return texture;
		});
	}

	/**
	 * Reads a model file the way {@link Gpu#model(String)} does, without a GPU,
	 * and describes it: parts with their materials, triangle count, bounding box
	 * and any warnings. Throws if the file cannot be loaded.
	 */
	public static String inspect(String pathOrUrl) throws java.io.IOException {
		ModelLoader.Data data = ModelLoader.load(pathOrUrl);
		int triangles = 0;
		StringBuilder parts = new StringBuilder();
		for (ModelLoader.Part part : data.parts) {
			triangles += part.indices.length / 3;
			ModelLoader.Material m = part.material;
			parts.append(String.format(java.util.Locale.ROOT,
					"%n- %s: %d triangles, base color %.2f %.2f %.2f %.2f, metallic %.2f, roughness %.2f%s%s%s%s",
					part.name, part.indices.length / 3, m.baseColor[0], m.baseColor[1], m.baseColor[2],
					m.baseColor[3], m.metallic, m.roughness, m.baseColorImage == null ? "" : ", textured",
					m.alphaMode.equals("OPAQUE") ? "" : ", alpha " + m.alphaMode.toLowerCase(java.util.Locale.ROOT),
					m.emissive[0] + m.emissive[1] + m.emissive[2] > 0 ? ", emissive" : "",
					(m.normalImage == null ? "" : ", normal map")
							+ (m.metallicRoughnessImage == null ? "" : ", metallic-roughness map")
							+ (m.occlusionImage == null ? "" : ", occlusion map")
							+ (m.emissiveImage == null ? "" : ", emissive map")));
		}
		StringBuilder out = new StringBuilder(String.format(java.util.Locale.ROOT,
				"%d parts, %d triangles, size %.3f x %.3f x %.3f (x, y up, z), bounds min %.3f %.3f %.3f max %.3f %.3f %.3f",
				data.parts.size(), triangles, data.max[0] - data.min[0], data.max[1] - data.min[1],
				data.max[2] - data.min[2], data.min[0], data.min[1], data.min[2], data.max[0], data.max[1],
				data.max[2]));
		out.append(parts);
		for (String warning : data.warnings)
			out.append("\nWarning: ").append(warning);
		return out.toString();
	}

	/** Where the model was loaded from. */
	public String getSource() {
		return source;
	}

	public List<Part> getParts() {
		return parts;
	}

	/** The first part with this material name, or null. */
	public Part getPart(String name) {
		for (Part part : parts)
			if (part.getName().equals(name))
				return part;
		return null;
	}

	/** Problems that did not stop loading, such as a texture in an unsupported format. */
	public List<String> getWarnings() {
		return warnings;
	}

	public int getTriangleCount() {
		int total = 0;
		for (Part part : parts)
			total += part.getTriangleCount();
		return total;
	}

	/** Model-space bounding box corner with the smallest x, y, z. */
	public float[] getMin() {
		return min.clone();
	}

	public float[] getMax() {
		return max.clone();
	}

	/** Width, height and depth of the bounding box. */
	public float[] getSize() {
		return new float[] { max[0] - min[0], max[1] - min[1], max[2] - min[2] };
	}

	/** Center of the bounding box. */
	public float[] getCenter() {
		return new float[] { (min[0] + max[0]) / 2, (min[1] + max[1]) / 2, (min[2] + max[2]) / 2 };
	}

	/** Radius of the sphere around the bounding box. */
	public float getRadius() {
		float[] s = getSize();
		return (float) Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]) / 2;
	}

	/** A transform that centers the model on the origin and scales its longest side to 1. */
	public Mat4 fit() {
		return fit(1);
	}

	/** A transform that centers the model on the origin and scales its longest side to size. */
	public Mat4 fit(double size) {
		float[] c = getCenter();
		return Mat4.scaling(scaleFor(size), scaleFor(size), scaleFor(size)).translate(-c[0], -c[1], -c[2]);
	}

	/** Like fit(size), but stands the model on y = 0 (centered in x and z) so it sits on a floor. */
	public Mat4 fitOnGround(double size) {
		float[] c = getCenter();
		double s = scaleFor(size);
		return Mat4.scaling(s, s, s).translate(-c[0], -min[1], -c[2]);
	}

	private double scaleFor(double size) {
		float[] s = getSize();
		float longest = Math.max(s[0], Math.max(s[1], s[2]));
		return longest > 0 ? size / longest : 1;
	}

	/** The 8 corners of the bounding box after transform, as {minX, minY, minZ, maxX, maxY, maxZ}. */
	float[] worldBounds(Mat4 transform) {
		float[] out = { Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
				Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY };
		for (int i = 0; i < 8; i++) {
			float[] p = transform.transform((i & 1) == 0 ? min[0] : max[0], (i & 2) == 0 ? min[1] : max[1],
					(i & 4) == 0 ? min[2] : max[2]);
			for (int k = 0; k < 3; k++) {
				out[k] = Math.min(out[k], p[k] / p[3]);
				out[k + 3] = Math.max(out[k + 3], p[k] / p[3]);
			}
		}
		return out;
	}

	void check() {
		if (deleted)
			throw new IllegalStateException("Model was deleted");
	}

	/** Frees the model's meshes and textures now instead of when the canvas closes. */
	@Override
	public void delete() {
		if (deleted)
			return;
		gpu.checkDeleteThread();
		deleted = true;
		for (Part part : parts)
			part.getMesh().delete();
		for (Texture texture : ownTextures)
			texture.delete();
		gpu.forget(this);
	}

	@Override
	public String toString() {
		return "Model " + source + " (" + parts.size() + " parts, " + getTriangleCount() + " triangles)";
	}
}
