package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class SpellShotTrailParticleSystem extends ParticleSystem {

	public SpellShotTrailParticleSystem(Vector2D position) {
		super(position, 0, 360, .001f, .5);
	}
	
	public SpellShotTrailParticleSystem(float x, float y) {
		super(x, y, 0, 360, .001f, .5);
	}

	int t = 0;

	@Override
	public void expell() {
		t++;

		float width = 0f;
		float xOff = random.nextFloat() * width;
		float yOff = random.nextFloat() * width;

		float angle = -(beginAngle + random.nextFloat() * (endAngle - beginAngle));

		Particle p = new Particle(this, new Color(200, 200, 200, 255), new Color(200, 200, 200, 255),
				new Color(255, 255, 255, 255),
				position.x + xOff * neg(), position.y + yOff * neg(), angle, 0, 50, 30, true);
		p.sizeVel = -1f;
		particles.add(p);
	}

	public int neg() {
		if (random.nextBoolean())
			return -1;
		return 1;
	}
} 