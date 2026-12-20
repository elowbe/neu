package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class FireTrailParticleSystem extends ParticleSystem {

	public FireTrailParticleSystem(Vector2D position) {
		super(position, 0, 360, .01f, 1);
	}
	
	public FireTrailParticleSystem(float x, float y) {
		super(x, y, 0, 360, .01f, 1);
	}

	int t = 0;

	@Override
	public void expell() {
		t++;

		float width = .1f;
		float xOff = random.nextFloat() * width;
		float yOff = random.nextFloat() * width;

		float angle = -(beginAngle + random.nextFloat() * (endAngle - beginAngle));
		
		Particle p = new Particle(this, Color.red, Color.orange,
				new Color(Color.DARK_GRAY.getRed(), Color.DARK_GRAY.getGreen(), Color.DARK_GRAY.getBlue(), 255),
				position.x + xOff * neg(), position.y + yOff * neg(), angle, 0, 45, 32, true);
	
		p.sizeVel = -.7f;
		particles.add(p);
		p = new Particle(this, Color.red, Color.orange,
				new Color(Color.DARK_GRAY.getRed(), Color.DARK_GRAY.getGreen(), Color.DARK_GRAY.getBlue(), 255),
				position.x + xOff * neg(), position.y + yOff * neg(), angle, 0, 45, 32, true);
	
		p.sizeVel = -.7f;
		particles.add(p);
	}

	public int neg() {
		if (random.nextBoolean())
			return -1;
		return 1;
	}
} 