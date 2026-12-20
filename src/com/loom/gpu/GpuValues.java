package com.loom.gpu;

import java.awt.Color;
import java.util.Collection;

/** Converts the loose values Groovy scripts pass (lists, boxed arrays, colors) into float arrays. */
final class GpuValues {
	private GpuValues() {
	}

	static float[] floats(Object value) {
		FloatList out = new FloatList();
		append(out, value);
		return out.toArray();
	}

	static float[] floats(Object[] values) {
		FloatList out = new FloatList();
		for (Object value : values)
			append(out, value);
		return out.toArray();
	}

	static int[] ints(Object value) {
		if (value instanceof int[])
			return (int[]) value;
		float[] f = floats(value);
		int[] r = new int[f.length];
		for (int i = 0; i < f.length; i++)
			r[i] = Math.round(f[i]);
		return r;
	}

	private static void append(FloatList out, Object value) {
		if (value == null)
			throw new IllegalArgumentException("null value");
		if (value instanceof Number)
			out.add(((Number) value).floatValue());
		else if (value instanceof Boolean)
			out.add(((Boolean) value) ? 1f : 0f);
		else if (value instanceof float[])
			for (float f : (float[]) value)
				out.add(f);
		else if (value instanceof double[])
			for (double d : (double[]) value)
				out.add((float) d);
		else if (value instanceof int[])
			for (int i : (int[]) value)
				out.add(i);
		else if (value instanceof long[])
			for (long l : (long[]) value)
				out.add(l);
		else if (value instanceof Mat4)
			for (float f : ((Mat4) value).m)
				out.add(f);
		else if (value instanceof Color) {
			Color c = (Color) value;
			out.add(c.getRed() / 255f);
			out.add(c.getGreen() / 255f);
			out.add(c.getBlue() / 255f);
			out.add(c.getAlpha() / 255f);
		} else if (value instanceof Object[])
			for (Object o : (Object[]) value)
				append(out, o);
		else if (value instanceof Collection)
			for (Object o : (Collection<?>) value)
				append(out, o);
		else
			throw new IllegalArgumentException("cannot use " + value.getClass().getSimpleName() + " as numbers");
	}

	private static final class FloatList {
		private float[] data = new float[16];
		private int size;

		void add(float f) {
			if (size == data.length)
				data = java.util.Arrays.copyOf(data, size * 2);
			data[size++] = f;
		}

		float[] toArray() {
			return java.util.Arrays.copyOf(data, size);
		}
	}
}
