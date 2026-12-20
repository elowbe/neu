package com.loom.gpu;

import java.util.Locale;
import java.util.Map;

/**
 * A physically based (metallic-roughness) surface for {@link Pbr} draws, the
 * same model glTF uses. Make one with {@code gpu.material(color: Color.RED,
 * roughness: 0.3)} or {@code new Material(color: [1,0,0], metallic: 1)} and
 * change it at any time; it is read when the scene is drawn.
 *
 * <p>Texture properties take a {@link Texture}, a {@link RenderTarget} or a file
 * path / URL (loaded once with repeat wrapping and mipmaps). Color textures
 * (baseTexture, emissiveTexture) are sRGB; the others are linear data.
 */
public final class Material {
	private float[] baseColor = { 1, 1, 1, 1 };
	private float[] emissive = { 0, 0, 0 };
	private float metallic = 0, roughness = 0.5f, emissiveStrength = 1;
	private float normalScale = 1, occlusionStrength = 1, alphaCutoff = 0.5f, heightScale = 0.05f;
	private int tessellation;
	private boolean parallaxShadows = true;
	private float clearcoat, clearcoatRoughness = 0.05f, sheenRoughness = 0.5f;
	private float[] sheen = { 0, 0, 0 };
	private float[] uvScale = { 1, 1 }, uvOffset = { 0, 0 };
	private String alphaMode = "OPAQUE";
	private boolean doubleSided, castShadows = true, normalFlipY;
	Object baseTexture, normalTexture, metallicRoughnessTexture, roughnessTexture, metallicTexture, occlusionTexture,
			emissiveTexture, heightTexture;

	public Material() {
	}

	/** Groovy-style construction: {@code new Material([color: Color.RED, roughness: 0.2])}. */
	public Material(Map<String, ?> properties) {
		if (properties != null)
			for (Map.Entry<String, ?> e : properties.entrySet())
				set(e.getKey(), e.getValue());
	}

	/** Sets a property by name, as the map constructor does. Returns this material. */
	public Material set(String name, Object value) {
		switch (name) {
		case "color" -> setColor(value);
		case "baseColor" -> setBaseColor(value);
		case "emissive" -> setEmissive(value);
		case "metallic" -> setMetallic(number(value));
		case "roughness" -> setRoughness(number(value));
		case "emissiveStrength" -> setEmissiveStrength(number(value));
		case "normalScale" -> setNormalScale(number(value));
		case "occlusionStrength" -> setOcclusionStrength(number(value));
		case "alphaCutoff" -> setAlphaCutoff(number(value));
		case "opacity" -> setOpacity(number(value));
		case "alphaMode" -> setAlphaMode(String.valueOf(value));
		case "doubleSided" -> setDoubleSided(Boolean.TRUE.equals(value));
		case "castShadows" -> setCastShadows(!Boolean.FALSE.equals(value));
		case "normalFlipY" -> setNormalFlipY(Boolean.TRUE.equals(value));
		case "uvScale" -> setUvScale(value);
		case "uvOffset" -> setUvOffset(value);
		case "baseTexture", "map" -> setBaseTexture(value);
		case "normalTexture", "normalMap" -> setNormalTexture(value);
		case "metallicRoughnessTexture" -> setMetallicRoughnessTexture(value);
		case "roughnessTexture", "roughnessMap" -> setRoughnessTexture(value);
		case "metallicTexture", "metallicMap" -> setMetallicTexture(value);
		case "occlusionTexture", "aoMap" -> setOcclusionTexture(value);
		case "emissiveTexture", "emissiveMap" -> setEmissiveTexture(value);
		case "heightTexture", "heightMap", "displacementTexture", "displacementMap" -> setHeightTexture(value);
		case "tessellation", "tessellationLevel" -> setTessellation(number(value));
		case "heightScale" -> setHeightScale(number(value));
		case "parallaxShadows" -> setParallaxShadows(!Boolean.FALSE.equals(value));
		case "clearcoat" -> setClearcoat(number(value));
		case "clearcoatRoughness" -> setClearcoatRoughness(number(value));
		case "sheen", "sheenColor" -> setSheen(value);
		case "sheenRoughness" -> setSheenRoughness(number(value));
		default -> throw new IllegalArgumentException("Material has no property '" + name + "'");
		}
		return this;
	}

	/** A copy with its own settings (textures are shared). */
	public Material copy() {
		Material m = new Material();
		m.baseColor = baseColor.clone();
		m.emissive = emissive.clone();
		m.metallic = metallic;
		m.roughness = roughness;
		m.emissiveStrength = emissiveStrength;
		m.normalScale = normalScale;
		m.occlusionStrength = occlusionStrength;
		m.alphaCutoff = alphaCutoff;
		m.uvScale = uvScale.clone();
		m.uvOffset = uvOffset.clone();
		m.alphaMode = alphaMode;
		m.doubleSided = doubleSided;
		m.castShadows = castShadows;
		m.normalFlipY = normalFlipY;
		m.baseTexture = baseTexture;
		m.normalTexture = normalTexture;
		m.metallicRoughnessTexture = metallicRoughnessTexture;
		m.roughnessTexture = roughnessTexture;
		m.metallicTexture = metallicTexture;
		m.occlusionTexture = occlusionTexture;
		m.emissiveTexture = emissiveTexture;
		m.heightTexture = heightTexture;
		m.heightScale = heightScale;
		m.tessellation = tessellation;
		m.parallaxShadows = parallaxShadows;
		m.clearcoat = clearcoat;
		m.clearcoatRoughness = clearcoatRoughness;
		m.sheen = sheen.clone();
		m.sheenRoughness = sheenRoughness;
		return m;
	}

	/** A material from a model part's glTF material. */
	static Material of(Model.Part part) {
		Material m = new Material();
		m.baseColor = part.getBaseColor();
		m.emissive = part.getEmissive();
		m.metallic = part.getMetallic();
		m.roughness = part.getRoughness();
		m.alphaMode = part.getAlphaMode();
		m.alphaCutoff = part.getAlphaCutoff();
		m.doubleSided = part.isDoubleSided();
		m.normalScale = part.getNormalScale();
		m.occlusionStrength = part.getOcclusionStrength();
		m.baseTexture = part.getTexture();
		m.normalTexture = part.getNormalTexture();
		m.metallicRoughnessTexture = part.getMetallicRoughnessTexture();
		m.occlusionTexture = part.getOcclusionTexture();
		m.emissiveTexture = part.getEmissiveTexture();
		m.clearcoat = part.getClearcoat();
		m.clearcoatRoughness = part.getClearcoatRoughness();
		m.sheen = part.getSheen();
		m.sheenRoughness = part.getSheenRoughness();
		return m;
	}

	// ------------------------------------------------------------ colors

	/** Linear RGBA base color (albedo for dielectrics, reflectance for metals). */
	public float[] getBaseColor() {
		return baseColor.clone();
	}

	/** Sets the linear base color: [r, g, b(, a)] in 0..1. A java.awt.Color is decoded from sRGB. */
	public Material setBaseColor(Object rgba) {
		if (rgba instanceof java.awt.Color)
			return setColor(rgba);
		baseColor = rgba(GpuValues.floats(rgba), baseColor[3], false);
		return this;
	}

	/** Sets the base color from a display (sRGB) color: a java.awt.Color, [r, g, b(, a)] or one gray value. */
	public Material setColor(Object rgba) {
		baseColor = rgba(GpuValues.floats(rgba), baseColor[3], true);
		return this;
	}

	/** 0 transparent .. 1 solid; values below 1 switch alphaMode to BLEND. */
	public Material setOpacity(double opacity) {
		baseColor[3] = clamp(opacity);
		if (baseColor[3] < 1 && alphaMode.equals("OPAQUE"))
			alphaMode = "BLEND";
		return this;
	}

	public float getOpacity() {
		return baseColor[3];
	}

	/** Linear emitted light (before emissiveStrength); glows and blooms in HDR. */
	public float[] getEmissive() {
		return emissive.clone();
	}

	/** Emission color: [r, g, b] linear, or a java.awt.Color (sRGB). */
	public Material setEmissive(Object rgb) {
		float[] c = rgba(GpuValues.floats(rgb), 1, rgb instanceof java.awt.Color);
		emissive = new float[] { c[0], c[1], c[2] };
		return this;
	}

	public float getEmissiveStrength() {
		return emissiveStrength;
	}

	/** Multiplies emissive; values above 1 make light sources that bloom. */
	public Material setEmissiveStrength(double strength) {
		emissiveStrength = (float) Math.max(0, strength);
		return this;
	}

	// ------------------------------------------------------------ surface

	public float getMetallic() {
		return metallic;
	}

	/** 0 for dielectrics (plastic, wood, skin, stone), 1 for bare metal. */
	public Material setMetallic(double metallic) {
		this.metallic = clamp(metallic);
		return this;
	}

	public float getRoughness() {
		return roughness;
	}

	/** 0 mirror-smooth .. 1 fully matte. */
	public Material setRoughness(double roughness) {
		this.roughness = clamp(roughness);
		return this;
	}

	public float getNormalScale() {
		return normalScale;
	}

	/** Strength of the normal map's bumps (1 = as authored). */
	public Material setNormalScale(double scale) {
		normalScale = (float) scale;
		return this;
	}

	public boolean isNormalFlipY() {
		return normalFlipY;
	}

	/** true for DirectX-style (-Y, green down) normal maps. */
	public Material setNormalFlipY(boolean flip) {
		normalFlipY = flip;
		return this;
	}

	public float getOcclusionStrength() {
		return occlusionStrength;
	}

	public Material setOcclusionStrength(double strength) {
		occlusionStrength = clamp(strength);
		return this;
	}

	public float[] getUvScale() {
		return uvScale.clone();
	}

	/** Texture tiling: one number or [u, v]. */
	public Material setUvScale(Object scale) {
		float[] s = GpuValues.floats(scale);
		uvScale = new float[] { s.length > 0 ? s[0] : 1, s.length > 1 ? s[1] : s.length > 0 ? s[0] : 1 };
		return this;
	}

	public float[] getUvOffset() {
		return uvOffset.clone();
	}

	public Material setUvOffset(Object offset) {
		float[] s = GpuValues.floats(offset);
		uvOffset = new float[] { s.length > 0 ? s[0] : 0, s.length > 1 ? s[1] : 0 };
		return this;
	}

	/** "OPAQUE", "MASK" (cut out below alphaCutoff) or "BLEND" (see-through, sorted and drawn last). */
	public String getAlphaMode() {
		return alphaMode;
	}

	public Material setAlphaMode(String mode) {
		String m = mode == null ? "OPAQUE" : mode.toUpperCase(Locale.ROOT);
		if (!m.equals("OPAQUE") && !m.equals("MASK") && !m.equals("BLEND"))
			throw new IllegalArgumentException("alphaMode must be OPAQUE, MASK or BLEND");
		alphaMode = m;
		return this;
	}

	public float getAlphaCutoff() {
		return alphaCutoff;
	}

	public Material setAlphaCutoff(double cutoff) {
		alphaCutoff = clamp(cutoff);
		return this;
	}

	public boolean isDoubleSided() {
		return doubleSided;
	}

	/** true draws back faces too (leaves, cloth, open shells). */
	public Material setDoubleSided(boolean doubleSided) {
		this.doubleSided = doubleSided;
		return this;
	}

	public boolean isCastShadows() {
		return castShadows;
	}

	/** false keeps this surface out of the shadow map (it still receives shadows). */
	public Material setCastShadows(boolean cast) {
		castShadows = cast;
		return this;
	}

	// ------------------------------------------------------------ textures

	public Object getBaseTexture() {
		return baseTexture;
	}

	/** sRGB color (and alpha) multiplied with baseColor. */
	public Material setBaseTexture(Object texture) {
		baseTexture = texture(texture);
		return this;
	}

	public Object getNormalTexture() {
		return normalTexture;
	}

	/** Tangent-space normal map (OpenGL convention, +Y up; set normalFlipY for DirectX maps). */
	public Material setNormalTexture(Object texture) {
		normalTexture = texture(texture);
		return this;
	}

	public Object getMetallicRoughnessTexture() {
		return metallicRoughnessTexture;
	}

	/** glTF packing: green = roughness, blue = metallic, multiplied with the factors. */
	public Material setMetallicRoughnessTexture(Object texture) {
		metallicRoughnessTexture = texture(texture);
		return this;
	}

	public Object getRoughnessTexture() {
		return roughnessTexture;
	}

	/** Grayscale roughness map (red channel), multiplied with roughness. */
	public Material setRoughnessTexture(Object texture) {
		roughnessTexture = texture(texture);
		return this;
	}

	public Object getMetallicTexture() {
		return metallicTexture;
	}

	/** Grayscale metallic map (red channel), multiplied with metallic. */
	public Material setMetallicTexture(Object texture) {
		metallicTexture = texture(texture);
		return this;
	}

	public Object getOcclusionTexture() {
		return occlusionTexture;
	}

	/** Ambient occlusion (red channel), darkens environment light only. */
	public Material setOcclusionTexture(Object texture) {
		occlusionTexture = texture(texture);
		return this;
	}

	public Object getEmissiveTexture() {
		return emissiveTexture;
	}

	/** sRGB emission multiplied with emissive (set emissive to [1,1,1] to use the texture as is). */
	public Material setEmissiveTexture(Object texture) {
		emissiveTexture = texture(texture);
		return this;
	}

	public Object getHeightTexture() {
		return heightTexture;
	}

	public int getTessellation() {
		return tessellation;
	}

	/** Segments per triangle edge (1..64). Zero keeps parallax occlusion mapping. */
	public Material setTessellation(double level) {
		tessellation = (int) Math.round(Math.max(0, Math.min(64, level)));
		return this;
	}

	/** Red channel, black at the base surface and white raised along the normal with tessellation. */
	public Material setHeightTexture(Object texture) {
		heightTexture = texture(texture);
		return this;
	}

	public float getHeightScale() {
		return heightScale;
	}

	/** Parallax depth in texture tiles, or tessellated displacement in object units (0.05 default, 0 off). */
	public Material setHeightScale(double scale) {
		heightScale = (float) Math.max(0, Math.min(0.5, scale));
		return this;
	}

	public boolean isParallaxShadows() {
		return parallaxShadows;
	}

	/** Bumps of the height map shade each other in sunlight (true default). */
	public Material setParallaxShadows(boolean on) {
		parallaxShadows = on;
		return this;
	}

	// ------------------------------------------------------------ layers

	public float getClearcoat() {
		return clearcoat;
	}

	/**
	 * A clear varnish layer over the surface, 0 none .. 1 full: car paint,
	 * lacquered wood, coated plastic. It reflects with its own (usually low)
	 * roughness and ignores the normal map, so flakes and grain stay under a
	 * smooth coat.
	 */
	public Material setClearcoat(double amount) {
		clearcoat = clamp(amount);
		return this;
	}

	public float getClearcoatRoughness() {
		return clearcoatRoughness;
	}

	/** Roughness of the clearcoat layer (0.05 default: glossy). */
	public Material setClearcoatRoughness(double roughness) {
		clearcoatRoughness = clamp(roughness);
		return this;
	}

	/** Linear sheen color; black (the default) is no sheen. */
	public float[] getSheen() {
		return sheen.clone();
	}

	/**
	 * Soft rim glow of fabric fibers (velvet, cloth, felt, peach skin): a display
	 * color (java.awt.Color or [r, g, b]) or one number for white at that amount.
	 */
	public Material setSheen(Object color) {
		if (color instanceof Number) {
			float v = clamp(((Number) color).doubleValue());
			sheen = new float[] { v, v, v };
		} else {
			float[] c = rgba(GpuValues.floats(color), 1, true);
			sheen = new float[] { c[0], c[1], c[2] };
		}
		return this;
	}

	public float getSheenRoughness() {
		return sheenRoughness;
	}

	/** How wide the sheen spreads: 0.3 tight satin rim .. 1 soft velvet (0.5 default). */
	public Material setSheenRoughness(double roughness) {
		sheenRoughness = (float) Math.max(0.07, Math.min(1, roughness));
		return this;
	}

	private static Object texture(Object value) {
		if (value == null || value instanceof Texture || value instanceof RenderTarget)
			return value;
		if (value instanceof CharSequence || value instanceof java.io.File)
			return value.toString();
		throw new IllegalArgumentException("A material texture must be a Texture, RenderTarget or file path, not "
				+ value.getClass().getSimpleName());
	}

	@Override
	public String toString() {
		return String.format(Locale.ROOT, "Material base %.2f %.2f %.2f %.2f, metallic %.2f, roughness %.2f%s",
				baseColor[0], baseColor[1], baseColor[2], baseColor[3], metallic, roughness,
				alphaMode.equals("OPAQUE") ? "" : ", " + alphaMode.toLowerCase(Locale.ROOT));
	}

	// ------------------------------------------------------------ helpers

	static float[] rgba(float[] c, float alpha, boolean srgb) {
		float r, g, b, a = alpha;
		if (c.length == 1) {
			r = g = b = c[0];
		} else if (c.length >= 3) {
			r = c[0];
			g = c[1];
			b = c[2];
			if (c.length > 3)
				a = c[3];
		} else {
			throw new IllegalArgumentException("A color needs 1, 3 or 4 values, got " + c.length);
		}
		if (srgb) {
			r = Model.Part.srgbToLinear(r);
			g = Model.Part.srgbToLinear(g);
			b = Model.Part.srgbToLinear(b);
		}
		return new float[] { r, g, b, clamp(a) };
	}

	private static double number(Object value) {
		if (value instanceof Number)
			return ((Number) value).doubleValue();
		return Double.parseDouble(String.valueOf(value));
	}

	private static float clamp(double v) {
		return (float) Math.max(0, Math.min(1, v));
	}
}
