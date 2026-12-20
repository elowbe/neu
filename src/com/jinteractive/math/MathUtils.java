package com.jinteractive.math;

public class MathUtils {
	/**
	 * @param min minimum value
	 * @param v   value that's bout' be clamp
	 * @param max maximum value
	 * @return
	 */
	public static int clamp(int min, int v, int max) {
		return Math.min(max, Math.max(v, min));
	}
	/**
	 * @param min minimum value
	 * @param v   value that's bout' be clamp
	 * @param max maximum value
	 * @return
	 */
	public static double clamp(double min, double v, double max) {
		return Math.min(max, Math.max(v, min));
	}
	
	/**
	 * @param min minimum value
	 * @param v   value that's bout' be clamp
	 * @param max maximum value
	 * @return
	 */
	public static float clamp(float min, float v, float max) {
		return Math.min(max, Math.max(v, min));
	}
}
