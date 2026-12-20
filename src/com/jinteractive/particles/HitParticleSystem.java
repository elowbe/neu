package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class HitParticleSystem extends ParticleSystem {

	public HitParticleSystem(Vector2D position) {
		super(new Vector2D(position.x - .05f, position.y - .5f), 0, 359, .09f, 100);
	}
	
	public HitParticleSystem(float x, float y) {
		super(x - .05f, y - .5f, 0, 359, .09f, 100);
	}

	@Override
	public void expell() {
		for (int i = 0; i < 360; i += 45) {
			Particle p = new Particle(this, Color.white, Color.white,
					new Color(255, 255, 255, 150), position, i, .04f, 15, 14, true);
			p.sizeVel = -1f;
			particles.add(p);
		}
		particles.add(new Particle(this, Color.white, Color.white, Color.white, position, 0, 0, 2, 64, true));
		emit = false;
	}
} 