package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class LightningParticleSystem extends ParticleSystem {

	public LightningParticleSystem(Vector2D position) {
		super(position, 0, 360, .001f, .5);
	}
	
	public LightningParticleSystem(float x, float y) {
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
		Color color = new Color(70, 70, 150, 255);
		Particle p = new Particle(this, color, color, color, 
				position.x + xOff * neg(), position.y + yOff * neg(), angle, 0, 50, 30, true);
		p.sizeVel = -.5f;
		particles.add(p);
	}

	public int neg() {
		if (random.nextBoolean())
			return -1;
		return 1;
	}
} 