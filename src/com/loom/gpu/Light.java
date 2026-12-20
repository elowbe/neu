package com.loom.gpu;

import java.util.Locale;

/**
 * A light in a {@link Pbr} scene, made with {@code pbr.sun(...)},
 * {@code pbr.pointLight(...)} or {@code pbr.spotLight(...)}. Lights stay in the
 * scene until {@link #remove()}; change their properties at any time, e.g.
 * {@code lamp.position = [x, 2, z]} in render().
 *
 * <p>Intensity is in scene units where a white surface facing a light of
 * intensity 1 (at distance 1 for point and spot lights) renders at 1.0 before
 * exposure and tone mapping. Point and spot light falls off with the inverse
 * square of distance and fades to zero at range. Colors are display (sRGB)
 * colors.
 */
public final class Light {
	public enum Type {
		DIRECTIONAL, POINT, SPOT
	}

	final Pbr pbr;
	final Type type;
	float[] position = { 0, 0, 0 };
	/** Directional: toward the light. Spot: the way the beam points. */
	float[] direction = { 0, -1, 0 };
	float[] color = { 1, 1, 1 };
	float intensity = 1, range = 0, innerAngle = 20, outerAngle = 30;
	boolean castShadows;
	float shadowBias = 1, shadowSoftness = 1;
	float[] shadowCenter;
	float shadowRadius;

	Light(Pbr pbr, Type type) {
		this.pbr = pbr;
		this.type = type;
	}

	public Type getType() {
		return type;
	}

	public String getKind() {
		return type.name().toLowerCase(Locale.ROOT);
	}

	public float[] getPosition() {
		return position.clone();
	}

	/** World position of a point or spot light: [x, y, z]. */
	public Light setPosition(Object xyz) {
		position = vec3(xyz, "position");
		return this;
	}

	public float[] getDirection() {
		return direction.clone();
	}

	/**
	 * Sun: the direction from the scene toward the sun, e.g. [0.5, 1, 0.3] is high
	 * in the sky. Spot: the direction the beam shines.
	 */
	public Light setDirection(Object xyz) {
		direction = normalize(vec3(xyz, "direction"));
		return this;
	}

	/** Spot: shines from its position toward the point [x, y, z]. */
	public Light aim(Object target) {
		float[] t = vec3(target, "target");
		return setDirection(new float[] { t[0] - position[0], t[1] - position[1], t[2] - position[2] });
	}

	/**
	 * Sun position in the sky: azimuth in degrees clockwise from north (-Z) seen
	 * from above (90 = east, +X), elevation in degrees above the horizon.
	 */
	public Light angles(double azimuthDegrees, double elevationDegrees) {
		double az = Math.toRadians(azimuthDegrees), el = Math.toRadians(elevationDegrees);
		return setDirection(new float[] { (float) (Math.cos(el) * Math.sin(az)), (float) Math.sin(el),
				(float) (-Math.cos(el) * Math.cos(az)) });
	}

	public float[] getColor() {
		return color.clone();
	}

	/** Display color: a java.awt.Color, [r, g, b] in 0..1, or one gray value. */
	public Light setColor(Object rgb) {
		float[] c = Material.rgba(GpuValues.floats(rgb), 1, true);
		color = new float[] { c[0], c[1], c[2] };
		return this;
	}

	public float getIntensity() {
		return intensity;
	}

	public Light setIntensity(double intensity) {
		this.intensity = (float) Math.max(0, intensity);
		return this;
	}

	public float getRange() {
		return range;
	}

	/** Point and spot: distance where the light fades out completely (0 = automatic from intensity). */
	public Light setRange(double range) {
		this.range = (float) Math.max(0, range);
		return this;
	}

	public float getInnerAngle() {
		return innerAngle;
	}

	/** Spot: half-angle in degrees of the fully lit core. */
	public Light setInnerAngle(double degrees) {
		innerAngle = (float) Math.max(0, Math.min(89, degrees));
		return this;
	}

	public float getOuterAngle() {
		return outerAngle;
	}

	/** Spot: half-angle in degrees where the beam ends. */
	public Light setOuterAngle(double degrees) {
		outerAngle = (float) Math.max(0.1, Math.min(89.9, degrees));
		return this;
	}

	public boolean isCastShadows() {
		return castShadows;
	}

	/** Sun only: casts shadows from the scene's shadow map (the first shadow-casting sun wins). */
	public Light setCastShadows(boolean cast) {
		castShadows = cast && type == Type.DIRECTIONAL;
		return this;
	}

	public float getShadowSoftness() {
		return shadowSoftness;
	}

	/** Shadow edge blur in shadow-map texels (0 = hard, 1 default, up to 8). */
	public Light setShadowSoftness(double softness) {
		shadowSoftness = (float) Math.max(0, Math.min(8, softness));
		return this;
	}

	public float getShadowBias() {
		return shadowBias;
	}

	/** Raise when surfaces show stripes (shadow acne), lower when shadows detach from contact (1 default). */
	public Light setShadowBias(double bias) {
		shadowBias = (float) Math.max(0, bias);
		return this;
	}

	/**
	 * Fixes the region the shadow map covers to a sphere around center instead of
	 * fitting it to the shadow casters each frame. Use it for big scenes: cover
	 * just the area around the camera or player.
	 */
	public Light shadowArea(Object center, double radius) {
		shadowCenter = vec3(center, "center");
		shadowRadius = (float) Math.max(1e-3, radius);
		return this;
	}

	/** Back to fitting the shadow map around the shadow casters. */
	public Light autoShadowArea() {
		shadowCenter = null;
		return this;
	}

	/** Takes the light out of the scene. */
	public void remove() {
		pbr.removeLight(this);
	}

	/** Range used by the shader: explicit, or where the light drops below 1/256 of a unit. */
	float effectiveRange() {
		if (range > 0)
			return range;
		float max = Math.max(color[0], Math.max(color[1], color[2])) * intensity;
		return (float) Math.max(1, Math.sqrt(Math.max(max, 0) * 256));
	}

	@Override
	public String toString() {
		return String.format(Locale.ROOT, "%s light, intensity %.2f", getKind(), intensity);
	}

	static float[] vec3(Object xyz, String what) {
		float[] v = GpuValues.floats(xyz);
		if (v.length < 3)
			throw new IllegalArgumentException("Light " + what + " needs 3 numbers [x, y, z], got " + v.length);
		return new float[] { v[0], v[1], v[2] };
	}

	static float[] normalize(float[] v) {
		float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
		if (l < 1e-8f)
			throw new IllegalArgumentException("A light direction cannot be [0, 0, 0]");
		return new float[] { v[0] / l, v[1] / l, v[2] / l };
	}
}
