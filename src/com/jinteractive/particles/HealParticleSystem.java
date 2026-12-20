package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class HealParticleSystem extends ParticleSystem {
	Color l = new Color(0, 1, 0, .1f);
	
	public HealParticleSystem(Vector2D position) {
		super(position, 180 - 15, 15, .01f, 10);
	}
	
	public HealParticleSystem(float x, float y) {
		super(x, y, 180 - 15, 15, .01f, 10);
	}

	int t = 0;

	@Override
	public void expell() {
		t++;

		float width = .75f;
		float xOff = random.nextFloat() * width;
		float angle = -(beginAngle + random.nextFloat() * (endAngle - beginAngle));
		Particle p = new Particle(this, Color.green.brighter(), Color.green.darker(),
				new Color(0, 255, 0, 100).darker(), 
				position.x - width / 2 + xOff - .3f, position.y - .4f, angle, .01f, 50, 10);
		particles.add(p);
	}
} 