package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class SpeedParticleSystem extends ParticleSystem {

	public SpeedParticleSystem(Vector2D position) {
		super(position, 89, 90, .01f, 6);
	}
	
	public SpeedParticleSystem(float x, float y) {
		super(x, y, 89, 90, .01f, 6);
	}

	int t = 0;
	
	@Override
	public void expell() {
		t++;

		float width = .75f;
		float xOff = random.nextFloat() * width;
		float angle = -(beginAngle + random.nextFloat() * (endAngle - beginAngle));

		particles.add(new Particle(this, Color.yellow.brighter(), Color.yellow.darker(), 
				new Color(0, 0, 0, 100).darker(), 
				position.x - width/2 + xOff - .3f, position.y - .4f, angle, .01f, 50, 10));
	}
} 