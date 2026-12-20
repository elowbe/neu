package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;

import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * Interactive equirectangular 360 viewer. - Click + drag to adjust yaw/pitch -
 * Scroll to adjust FOV
 */
public class Equirectangular360Display extends Display {
	private static final long serialVersionUID = 1L;

	private static final Cursor HAND_CURSOR = new Cursor(Cursor.HAND_CURSOR);
	private static final double MIN_PITCH_DEG = -89.0;
	private static final double MAX_PITCH_DEG = 89.0;

	private BufferedImage sourceImage;
	private BufferedImage frameBuffer;

	private double yawDeg;
	private double pitchDeg;
	private double targetYawDeg;
	private double targetPitchDeg;
	private double fovDeg = 90.0;

	private double dragSensitivity = 0.18; // degrees per screen pixel
	private double scrollSensitivity = 2.0; // degrees per wheel notch
	private double minFovDeg = 20.0;
	private double maxFovDeg = 120.0;
	private boolean invertY;

	private boolean dragging;
	private double lastMouseX;
	private double lastMouseY;
	private boolean dirty = true;
	private double panSmoothing = 14.0; // larger = snappier, lower = smoother

	public Equirectangular360Display(GraphicsPanel panel, int width, int height, BufferedImage image) {
		super(panel, panel.getCamera(1), new Box(0, 0, Math.max(1, width), Math.max(1, height)));
		this.sourceImage = image;
		this.movable = false;
		this.focusable = true;
		this.clipBounds = true;
		this.hoverCursor = HAND_CURSOR;
	}

	@Override
	public void draw(Graphics2D g2d) {
		ensureFrameBufferSize();
		if (frameBuffer == null) {
			return;
		}

		if (dirty) {
			renderProjection();
		}
		g2d.drawImage(frameBuffer, 0, 0, null);
		g2d.setColor(isFocused() ? NeoTheme.ACCENT : NeoTheme.BORDER);
		g2d.drawRoundRect(0, 0, bounds.getWidth() - 1, bounds.getHeight() - 1, 12, 12);
	}

	@Override
	public void think(Float delta) {
		if (isHovered() && isEnabled()) {
			hoverCursor = HAND_CURSOR;
		}

		if (dragging) {
			Vector2D worldMouse = getCamera().getWorldMouse();
			double dx = worldMouse.x - lastMouseX;
			double dy = worldMouse.y - lastMouseY;
		
			if (dx != 0 || dy != 0) {
				targetYawDeg -= dx * dragSensitivity;
				double pitchDelta = dy * dragSensitivity * (invertY ? -1.0 : 1.0);
				targetPitchDeg = clamp(targetPitchDeg - pitchDelta, MIN_PITCH_DEG, MAX_PITCH_DEG);
			}

			lastMouseX = worldMouse.x;
			lastMouseY = worldMouse.y;
		}

		double blend = 1.0 - Math.exp(-panSmoothing * Math.max(0.0, delta));
		double nextYaw = yawDeg + (targetYawDeg - yawDeg) * blend;
		double nextPitch = pitchDeg + (targetPitchDeg - pitchDeg) * blend;
		if (Math.abs(nextYaw - yawDeg) > 0.000001 || Math.abs(nextPitch - pitchDeg) > 0.000001) {
			yawDeg = nextYaw;
			pitchDeg = nextPitch;
			markDirty();
		}
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT && isHovered() && isEnabled()) {
			dragging = true;
			Vector2D worldMouse = getCamera().getWorldMouse();
			lastMouseX = worldMouse.x;
			lastMouseY = worldMouse.y;
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			dragging = false;
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (!isHovered() || !isEnabled()) {
			return;
		}
		fovDeg = clamp(fovDeg - amount * scrollSensitivity, minFovDeg, maxFovDeg);
		markDirty();
	}

	public JSONObject getState() {
		JSONObject state = new JSONObject();
		state.put("yaw", yawDeg);
		state.put("pitch", pitchDeg);
		state.put("fov", fovDeg);
		return state;
	}

	public void setState(JSONObject state) {
		if (state == null) {
			return;
		}
		setYawDeg(state.optDouble("yaw", yawDeg));
		setPitchDeg(state.optDouble("pitch", pitchDeg));
		setFovDeg(state.optDouble("fov", fovDeg));
	}

	public void setImage(BufferedImage image) {
		if (this.sourceImage != image) {
			this.sourceImage = image;
			markDirty();
		}
	}

	public BufferedImage getImage() {
		return sourceImage;
	}

	public void setViewportSize(int width, int height) {
		int safeW = Math.max(1, width);
		int safeH = Math.max(1, height);
		if (bounds.size.x != safeW || bounds.size.y != safeH) {
			bounds.size.x = safeW;
			bounds.size.y = safeH;
			markDirty();
		}
	}

	public void setYawDeg(double yawDeg) {
		if (this.yawDeg != yawDeg) {
			this.yawDeg = yawDeg;
			this.targetYawDeg = yawDeg;
			markDirty();
		}
	}

	public void setPitchDeg(double pitchDeg) {
		double clamped = clamp(pitchDeg, MIN_PITCH_DEG, MAX_PITCH_DEG);
		if (this.pitchDeg != clamped) {
			this.pitchDeg = clamped;
			this.targetPitchDeg = clamped;
			markDirty();
		}
	}

	public void setFovDeg(double fovDeg) {
		double clamped = clamp(fovDeg, minFovDeg, maxFovDeg);
		if (this.fovDeg != clamped) {
			this.fovDeg = clamped;
			markDirty();
		}
	}

	public double getYawDeg() {
		return yawDeg;
	}

	public double getPitchDeg() {
		return pitchDeg;
	}

	public double getFovDeg() {
		return fovDeg;
	}

	public void setDragSensitivity(double dragSensitivity) {
		this.dragSensitivity = Math.max(0.01, dragSensitivity);
	}

	public void setScrollSensitivity(double scrollSensitivity) {
		this.scrollSensitivity = Math.max(0.05, scrollSensitivity);
	}

	public void setMinFovDeg(double minFovDeg) {
		this.minFovDeg = clamp(minFovDeg, 1.0, 179.0);
		if (maxFovDeg < this.minFovDeg) {
			maxFovDeg = this.minFovDeg;
		}
		setFovDeg(fovDeg);
	}

	public void setMaxFovDeg(double maxFovDeg) {
		this.maxFovDeg = clamp(maxFovDeg, 1.0, 179.0);
		if (minFovDeg > this.maxFovDeg) {
			minFovDeg = this.maxFovDeg;
		}
		setFovDeg(fovDeg);
	}

	public void setInvertY(boolean invertY) {
		this.invertY = invertY;
	}

	public void setPanSmoothing(double panSmoothing) {
		this.panSmoothing = clamp(panSmoothing, 1.0, 60.0);
	}

	private void markDirty() {
		dirty = true;
	}

	private void ensureFrameBufferSize() {
		int width = Math.max(1, bounds.getWidth());
		int height = Math.max(1, bounds.getHeight());
		if (frameBuffer == null || frameBuffer.getWidth() != width || frameBuffer.getHeight() != height) {
			frameBuffer = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
			dirty = true;
		}
	}

	private void renderProjection() {
		if (frameBuffer == null) {
			return;
		}

		int width = frameBuffer.getWidth();
		int height = frameBuffer.getHeight();

		if (sourceImage == null || sourceImage.getWidth() <= 0 || sourceImage.getHeight() <= 0) {
			Graphics2D g = frameBuffer.createGraphics();
			g.setColor(NeoTheme.BACKGROUND);
			g.fillRect(0, 0, width, height);
			g.setColor(NeoTheme.BORDER);
			g.drawRect(0, 0, width - 1, height - 1);
			g.dispose();
			dirty = false;
			return;
		}

		final int srcW = sourceImage.getWidth();
		final int srcH = sourceImage.getHeight();

		double yawRad = Math.toRadians(yawDeg);
		double pitchRad = Math.toRadians(pitchDeg);
		double cosYaw = Math.cos(yawRad);
		double sinYaw = Math.sin(yawRad);
		double cosPitch = Math.cos(pitchRad);
		double sinPitch = Math.sin(pitchRad);

		double halfFovRad = Math.toRadians(fovDeg) * 0.5;
		double tanHalfHFov = Math.tan(halfFovRad);
		double aspect = width / (double) height;
		double tanHalfVFov = tanHalfHFov / aspect;

		int[] pixels = ((DataBufferInt) frameBuffer.getRaster().getDataBuffer()).getData();
		int step = dragging ? 2 : 1; // lower sampling density while dragging for responsiveness
		for (int y = 0; y < height; y += step) {
			double ndcY = 1.0 - 2.0 * ((y + 0.5) / height);
			for (int x = 0; x < width; x += step) {
				double ndcX = 2.0 * ((x + 0.5) / width) - 1.0;

				double dx = ndcX * tanHalfHFov;
				double dy = ndcY * tanHalfVFov;
				double dz = 1.0;

				double invLen = 1.0 / Math.sqrt(dx * dx + dy * dy + dz * dz);
				dx *= invLen;
				dy *= invLen;
				dz *= invLen;

				// Apply local camera rotations: pitch first, then yaw.
				// This keeps drag direction consistent regardless of current yaw.
				double x1 = dx;
				double y1 = cosPitch * dy - sinPitch * dz;
				double z1 = sinPitch * dy + cosPitch * dz;

				double x2 = cosYaw * x1 + sinYaw * z1;
				double z2 = -sinYaw * x1 + cosYaw * z1;
				double y2 = y1;

				double lon = Math.atan2(x2, z2);
				double lat = Math.asin(clamp(y2, -1.0, 1.0));

				double u = lon / (2.0 * Math.PI) + 0.5;
				u = u - Math.floor(u); // wrap horizontally
				double v = 0.5 - (lat / Math.PI);
				v = clamp(v, 0.0, 1.0);

				int color = sampleBilinear(u * srcW, v * srcH, srcW, srcH);
				for (int yy = y; yy < y + step && yy < height; yy++) {
					int rowIndex = yy * width;
					for (int xx = x; xx < x + step && xx < width; xx++) {
						pixels[rowIndex + xx] = color;
					}
				}
			}
		}

		dirty = false;
	}

	private int sampleBilinear(double x, double y, int srcW, int srcH) {
		int x0 = floorMod((int) Math.floor(x), srcW);
		int y0 = clamp((int) Math.floor(y), 0, srcH - 1);
		int x1 = floorMod(x0 + 1, srcW);
		int y1 = clamp(y0 + 1, 0, srcH - 1);

		double fx = x - Math.floor(x);
		double fy = y - Math.floor(y);

		int c00 = sourceImage.getRGB(x0, y0);
		int c10 = sourceImage.getRGB(x1, y0);
		int c01 = sourceImage.getRGB(x0, y1);
		int c11 = sourceImage.getRGB(x1, y1);

		return bilerp(c00, c10, c01, c11, fx, fy);
	}

	private int bilerp(int c00, int c10, int c01, int c11, double fx, double fy) {
		int a = lerp(lerp((c00 >>> 24) & 0xFF, (c10 >>> 24) & 0xFF, fx),
				lerp((c01 >>> 24) & 0xFF, (c11 >>> 24) & 0xFF, fx), fy);
		int r = lerp(lerp((c00 >>> 16) & 0xFF, (c10 >>> 16) & 0xFF, fx),
				lerp((c01 >>> 16) & 0xFF, (c11 >>> 16) & 0xFF, fx), fy);
		int g = lerp(lerp((c00 >>> 8) & 0xFF, (c10 >>> 8) & 0xFF, fx), lerp((c01 >>> 8) & 0xFF, (c11 >>> 8) & 0xFF, fx),
				fy);
		int b = lerp(lerp(c00 & 0xFF, c10 & 0xFF, fx), lerp(c01 & 0xFF, c11 & 0xFF, fx), fy);

		return (a << 24) | (r << 16) | (g << 8) | b;
	}

	private int lerp(int a, int b, double t) {
		return (int) Math.round(a + (b - a) * t);
	}

	private int floorMod(int value, int modulus) {
		int m = value % modulus;
		return m < 0 ? m + modulus : m;
	}

	private double clamp(double value, double min, double max) {
		return Math.min(max, Math.max(min, value));
	}
}
