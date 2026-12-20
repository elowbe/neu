package com.jinteractive.particles;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import com.jinteractive.math.Vector2D;

public class Particle {
	public Vector2D position;
	public float angle;
	public float speed;
	public int lifetime;
	public float size;
	public BufferedImage image;
	public Color begin, mid, end, currentColor;
	public ParticleSystem parent;
	private double t;
	public boolean circle;
	public float sizeVel;
	public float scale = 1.0f; // Scale factor for particle rendering
	
	public Particle(ParticleSystem parent, Color begin, Color mid, Color end, Vector2D position, float angle,
			float speed, int lifetime, int size) {
		this.position = new Vector2D(position.x, position.y);
		this.angle = angle;
		this.speed = speed;
		this.lifetime = lifetime;
		this.begin = begin;
		this.mid = mid;
		this.end = end;
		this.size = size;
		this.parent = parent;
		this.circle = false;
	}
	
	public Particle(ParticleSystem parent, Color begin, Color mid, Color end, Vector2D position, float angle,
			float speed, int lifetime, int size, boolean circle) {
		this.position = new Vector2D(position.x, position.y);
		this.angle = angle;
		this.speed = speed;
		this.lifetime = lifetime;
		this.begin = begin;
		this.mid = mid;
		this.end = end;
		this.size = size;
		this.parent = parent;
		this.circle = circle;
	}
	
	// Convenience constructors that mirror the original GameOfLife API
	public Particle(ParticleSystem parent, Color begin, Color mid, Color end, float x, float y, float angle,
			float speed, int lifetime, int size) {
		this(parent, begin, mid, end, new Vector2D(x, y), angle, speed, lifetime, size);
	}
	
	public Particle(ParticleSystem parent, Color begin, Color mid, Color end, float x, float y, float angle,
			float speed, int lifetime, int size, boolean circle) {
		this(parent, begin, mid, end, new Vector2D(x, y), angle, speed, lifetime, size, circle);
	}
	
	public void draw(Graphics2D g2d, Vector2D cameraOffset) {
		g2d.setColor(currentColor);
		int renderX = (int) (position.x * scale - cameraOffset.x - size/2);
		int renderY = (int) (position.y * scale - cameraOffset.y - size/2);
		
		if (!circle) {
			g2d.fillRect(renderX, renderY, (int)size, (int)size);
		} else {
			g2d.fillOval(renderX, renderY, (int)size, (int)size);
		}
	}
	
	public void update(double delta) {
		fadeColors();
		position.x += Math.cos(Math.toRadians(angle)) * speed * delta;
		position.y += Math.sin(Math.toRadians(angle)) * speed * delta;
		t += delta;
		size += sizeVel;
		if(size < 0) {
			size = 0;
		}
		if (t > lifetime) {
			parent.particles.remove(this);
		}
	}

	public void fadeColors() {
		if (t < lifetime / 2) {
			float currentTime = (float) (t * 2);
			float totalTime = currentTime;

			float fraction = (float) totalTime / lifetime;
			fraction = Math.min(1.0f, fraction);

			int red = (int) (fraction * mid.getRed() + (1 - fraction) * begin.getRed());
			int green = (int) (fraction * mid.getGreen() + (1 - fraction) * begin.getGreen());
			int blue = (int) (fraction * mid.getBlue() + (1 - fraction) * begin.getBlue());
			int alpha = (int) (fraction * mid.getAlpha() + (1 - fraction) * begin.getAlpha());

			currentColor = new Color(red, green, blue, alpha);
		} else {
			float currentTime = (float) (t * 2 - lifetime);
			float totalTime = currentTime;

			float fraction = (float) totalTime / lifetime;
			fraction = Math.min(1.0f, fraction);

			int red = (int) (fraction * end.getRed() + (1 - fraction) * mid.getRed());
			int green = (int) (fraction * end.getGreen() + (1 - fraction) * mid.getGreen());
			int blue = (int) (fraction * end.getBlue() + (1 - fraction) * mid.getBlue());
			int alpha = (int) (fraction * end.getAlpha() + (1 - fraction) * mid.getAlpha());

			currentColor = new Color(clamp(red), clamp(green), clamp(blue), clamp(alpha));
		}
	}

	public int clamp(int color) {
		return Math.max(Math.min(color, 255), 0);
	}
} 