package com.jinteractive.particles;

import java.awt.Color;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.Random;

import com.jinteractive.math.Vector2D;

public class ParticleSystem {
	public Vector2D position;
	public ArrayList<Particle> particles = new ArrayList<Particle>();
	public boolean visible = true;
	public float beginAngle, endAngle;
	public double emitRate;
	public Random random = new Random();
	public float speed;
	public boolean emit = true;
	public float width = 1, height = 1;
	public float scale = 1.0f; // Scale factor for the entire particle system
	
	private double emitTimer;

	public ParticleSystem(Vector2D position, float beginAngle, float endAngle, float speed, double emitRate) {
		this.position = new Vector2D(position.x, position.y);
		this.beginAngle = beginAngle;
		this.endAngle = endAngle;
		this.emitRate = emitRate;
		this.speed = speed;
		this.emitTimer = emitRate;
	}

	public ParticleSystem(Vector2D position, float beginAngle, float endAngle, float speed, 
			int emitRate, float width, float height) {
		this.position = new Vector2D(position.x, position.y);
		this.beginAngle = beginAngle;
		this.endAngle = endAngle;
		this.emitRate = emitRate;
		this.speed = speed;
		this.width = width;
		this.height = height;
		this.emitTimer = emitRate;
	}
	
	// Convenience constructors that mirror the original GameOfLife API
	public ParticleSystem(float x, float y, float beginAngle, float endAngle, float speed, double emitRate) {
		this(new Vector2D(x, y), beginAngle, endAngle, speed, emitRate);
	}

	public void emit(double delta) {
		if (emitTimer >= emitRate) {
			expell();
			emitTimer = 0;
		}
		emitTimer += delta;
	}

	public void expell() {
		float angle = -(beginAngle + random.nextFloat() * (endAngle - beginAngle));
		particles.add(new Particle(this, Color.red, Color.orange, Color.darkGray, 
				position, angle, speed, 50, 10));
	}

	public void update(double delta) {
		if (visible) {
			if (emit) {
				emit(delta);
			}

			for (int i = particles.size() - 1; i >= 0; i--) {
				Particle p = particles.get(i);
				p.update(delta);
			}
		}
	}

	public void draw(Graphics2D g2d, Vector2D cameraOffset) {
		if (visible) {
			for (int i = 0; i < particles.size(); i++) {
				Particle p = particles.get(i);
				if (p != null) {
					p.scale = this.scale;
					p.draw(g2d, cameraOffset);
				}
			}
		}
	}
	
	// Convenience method that uses no camera offset
	public void draw(Graphics2D g2d) {
		draw(g2d, new Vector2D(0, 0));
	}
	
	public void setPosition(Vector2D newPosition) {
		this.position.x = newPosition.x;
		this.position.y = newPosition.y;
	}
	
	public void setPosition(float x, float y) {
		this.position.x = x;
		this.position.y = y;
	}
	
	public boolean isDead() {
		return !emit && particles.size() == 0;
	}
	
	public void stopEmitting() {
		this.emit = false;
	}
	
	public void startEmitting() {
		this.emit = true;
	}
	
	public int getParticleCount() {
		return particles.size();
	}
} 