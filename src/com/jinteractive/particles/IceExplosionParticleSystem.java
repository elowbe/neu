package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class IceExplosionParticleSystem extends ParticleSystem {

	public IceExplosionParticleSystem(Vector2D position) {
		super(new Vector2D(position.x - .05f, position.y - .5f), 0, 359, .02f, 100);
	}
	
	public IceExplosionParticleSystem(float x, float y) {
		super(x - .05f, y - .5f, 0, 359, .02f, 100);
	}

	@Override
	public void expell() {
		for (int i = 0; i < 360; i += 45) {
			particles.add(new Particle(this, Color.CYAN, Color.CYAN, new Color(255, 255, 255, 100), 
					position, i, speed, 100, 10));
		}
		emit = false;
	}
} 