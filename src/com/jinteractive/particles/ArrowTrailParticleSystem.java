package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class ArrowTrailParticleSystem extends ParticleSystem {

	public ArrowTrailParticleSystem(Vector2D position) {
		super(position, 0, 360, .001f, .005f);
	}
	
	public ArrowTrailParticleSystem(float x, float y) {
		super(x, y, 0, 360, .001f, .005f);
	}

	int t = 0;

	@Override
	public void expell() {
		t++;

		float width = .00f;
		float xOff = random.nextFloat() * width;
		float yOff = random.nextFloat() * width;

		float angle = -(beginAngle + random.nextFloat() * (endAngle - beginAngle));

		Particle p = new Particle(this, new Color(175, 150, 150, 255), new Color(175, 150, 150, 255),
				new Color(175, 150, 150, 255),
				position.x + xOff * neg(), position.y + yOff * neg(), angle, 0, 50, 15, true);
		p.sizeVel = -.5f;
		particles.add(p);
	}

	public int neg() {
		if (random.nextBoolean())
			return -1;
		return 1;
	}
} 