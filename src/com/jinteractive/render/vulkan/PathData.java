package com.jinteractive.render.vulkan;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;

/**
 * A shape flattened into device-space polylines. Reused between draws to keep
 * the hot path allocation free.
 */
final class PathData {
	float[] xy = new float[512];
	int points;
	int[] start = new int[16];
	int[] count = new int[16];
	boolean[] closed = new boolean[16];
	int subpaths;
	int windingRule;
	float minX, minY, maxX, maxY;

	void clear() {
		open = false;
		points = 0;
		subpaths = 0;
		minX = minY = Float.POSITIVE_INFINITY;
		maxX = maxY = Float.NEGATIVE_INFINITY;
	}

	boolean isEmpty() {
		return points == 0 || !(maxX > minX || maxY > minY);
	}

	/** Flattens {@code s} through {@code at} with the given device-space tolerance. */
	void load(Shape s, AffineTransform at, double flatness) {
		clear();
		PathIterator it = s.getPathIterator(at, flatness);
		windingRule = it.getWindingRule();
		float[] c = new float[6];
		float sx = 0, sy = 0;
		boolean open = false;
		while (!it.isDone()) {
			int type = it.currentSegment(c);
			switch (type) {
			case PathIterator.SEG_MOVETO:
				beginSubpath();
				add(c[0], c[1]);
				sx = c[0];
				sy = c[1];
				open = true;
				break;
			case PathIterator.SEG_LINETO:
				if (!open) {
					beginSubpath();
					add(sx, sy);
					open = true;
				}
				add(c[0], c[1]);
				break;
			case PathIterator.SEG_CLOSE:
				if (open) {
					endSubpath(true);
					open = false;
				}
				// A segment after close starts at the closed subpath's first point.
				break;
			default:
				// Flattening iterator never yields curves.
				break;
			}
			it.next();
		}
		endSubpath(false);
	}

	private boolean open;

	void beginSubpath() {
		if (open) {
			endSubpath(false);
		}
		if (subpaths == start.length) {
			int n = subpaths * 2;
			start = java.util.Arrays.copyOf(start, n);
			count = java.util.Arrays.copyOf(count, n);
			closed = java.util.Arrays.copyOf(closed, n);
		}
		start[subpaths] = points;
		count[subpaths] = 0;
		closed[subpaths] = false;
		subpaths++;
		open = true;
	}

	/** Finishes the current subpath; drops it if it has no points. */
	void endSubpath(boolean close) {
		if (!open) {
			return;
		}
		open = false;
		int i = subpaths - 1;
		if (count[i] == 0) {
			subpaths--;
			return;
		}
		closed[i] = close;
		if (close && count[i] > 1) {
			// Drop a duplicated closing point.
			int last = start[i] + count[i] - 1;
			if (xy[last * 2] == xy[start[i] * 2] && xy[last * 2 + 1] == xy[start[i] * 2 + 1]) {
				count[i]--;
				points--;
			}
		}
	}

	void add(float x, float y) {
		int i = subpaths - 1;
		if (count[i] > 0) {
			int last = (points - 1) * 2;
			if (xy[last] == x && xy[last + 1] == y) {
				return;
			}
		}
		if (points * 2 + 2 > xy.length) {
			xy = java.util.Arrays.copyOf(xy, xy.length * 2);
		}
		xy[points * 2] = x;
		xy[points * 2 + 1] = y;
		points++;
		count[i]++;
		if (x < minX) {
			minX = x;
		}
		if (x > maxX) {
			maxX = x;
		}
		if (y < minY) {
			minY = y;
		}
		if (y > maxY) {
			maxY = y;
		}
	}

	/** True for a single closed (or implicitly closed) convex, simple polygon. */
	boolean isConvex() {
		if (subpaths != 1) {
			return false;
		}
		int n = count[0], s = start[0];
		if (n < 3) {
			return true;
		}
		int sign = 0;
		int xChanges = 0, yChanges = 0;
		float pdx = xy[(s + 0) * 2] - xy[(s + n - 1) * 2];
		float pdy = xy[(s + 0) * 2 + 1] - xy[(s + n - 1) * 2 + 1];
		int pxs = Float.compare(pdx, 0), pys = Float.compare(pdy, 0);
		for (int i = 0; i < n; i++) {
			int a = s + i, b = s + (i + 1) % n;
			float dx = xy[b * 2] - xy[a * 2];
			float dy = xy[b * 2 + 1] - xy[a * 2 + 1];
			float cross = pdx * dy - pdy * dx;
			if (Math.abs(cross) > 1e-4f) {
				int cs = cross > 0 ? 1 : -1;
				if (sign == 0) {
					sign = cs;
				} else if (cs != sign) {
					return false;
				}
			}
			int xs = Float.compare(dx, 0), ys = Float.compare(dy, 0);
			if (xs != 0) {
				if (pxs != 0 && xs != pxs) {
					xChanges++;
				}
				pxs = xs;
			}
			if (ys != 0) {
				if (pys != 0 && ys != pys) {
					yChanges++;
				}
				pys = ys;
			}
			pdx = dx;
			pdy = dy;
		}
		// A simple convex polygon reverses direction exactly twice on each axis.
		return xChanges <= 2 && yChanges <= 2;
	}

	/**
	 * Splits every subpath into dashes (device units) and stores the result in
	 * {@code out} as open subpaths.
	 */
	void dash(PathData out, float[] pattern, float phase) {
		out.clear();
		out.windingRule = windingRule;
		float total = 0;
		for (float p : pattern) {
			total += p;
		}
		if (total <= 0) {
			copyTo(out);
			return;
		}
		for (int sp = 0; sp < subpaths; sp++) {
			int n = count[sp], s = start[sp];
			int segs = closed[sp] ? n : n - 1;
			// Each subpath restarts the pattern at the phase, like BasicStroke.
			int idx = 0;
			float remaining = phase % total;
			while (remaining >= pattern[idx]) {
				remaining -= pattern[idx];
				idx = (idx + 1) % pattern.length;
			}
			float left = pattern[idx] - remaining;
			boolean on = (idx & 1) == 0;
			boolean drawing = false;
			for (int i = 0; i < segs; i++) {
				int a = s + i, b = s + (i + 1) % n;
				float ax = xy[a * 2], ay = xy[a * 2 + 1];
				float bx = xy[b * 2], by = xy[b * 2 + 1];
				float len = (float) Math.hypot(bx - ax, by - ay);
				float pos = 0;
				while (len - pos > 0) {
					float step = Math.min(left, len - pos);
					float t0 = pos / len, t1 = (pos + step) / len;
					if (on) {
						if (!drawing) {
							out.beginSubpath();
							out.add(ax + (bx - ax) * t0, ay + (by - ay) * t0);
							drawing = true;
						}
						out.add(ax + (bx - ax) * t1, ay + (by - ay) * t1);
					}
					pos += step;
					left -= step;
					if (left <= 1e-6f) {
						if (on && drawing) {
							out.endSubpath(false);
							drawing = false;
						}
						idx = (idx + 1) % pattern.length;
						left = pattern[idx];
						on = !on;
					}
				}
			}
			if (drawing) {
				out.endSubpath(false);
			}
		}
	}

	void copyTo(PathData out) {
		out.clear();
		out.windingRule = windingRule;
		for (int sp = 0; sp < subpaths; sp++) {
			out.beginSubpath();
			for (int i = 0; i < count[sp]; i++) {
				int p = start[sp] + i;
				out.add(xy[p * 2], xy[p * 2 + 1]);
			}
			out.endSubpath(closed[sp]);
		}
	}
}
