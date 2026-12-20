package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class BloodParticleSystem extends ParticleSystem {

	public BloodParticleSystem(Vector2D position) {
		super(position, 89, 90, .01f, 15);
	}
	
	public BloodParticleSystem(float x, float y) {
		super(x, y, 89, 90, .01f, 15);
	}

	int t = 0;

	@Override
	public void expell() {
		t++;

		float width = .75f;
		float xOff = random.nextFloat() * width;
		float angle = -(beginAngle + random.nextFloat() * (endAngle - beginAngle));

		particles.add(new Particle(this, new Color(Color.red.getRed(), 0, 0, 150), new Color(Color.red.getRed(), 0, 0, 0),
				new Color(Color.red.getRed(), 0, 0, 50),
				position.x - width / 2 + xOff - .3f, position.y - .4f, angle, 0f, 1000, 10));
	}
} 