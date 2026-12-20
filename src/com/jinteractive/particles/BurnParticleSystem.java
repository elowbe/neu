package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class BurnParticleSystem extends ParticleSystem {

	public BurnParticleSystem(Vector2D position) {
		super(position, 60, 120, .01f, 4);
	}
	
	public BurnParticleSystem(float x, float y) {
		super(x, y, 60, 120, .01f, 4);
	}

	int t = 0;

	@Override
	public void expell() {
		float angle = -(beginAngle + random.nextFloat() * (endAngle - beginAngle));
		
		Particle p = new Particle(this, Color.red, Color.orange,
				new Color(Color.DARK_GRAY.getRed(), Color.DARK_GRAY.getGreen(), Color.DARK_GRAY.getBlue(), 100), 
				position, angle, speed, 20, 25, true);
		p.sizeVel = -.6f;
		particles.add(p);
	}
} 