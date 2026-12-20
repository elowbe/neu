package com.jinteractive.particles;

import java.awt.Color;

import com.jinteractive.math.Vector2D;

public class ExplosionParticleSystem extends ParticleSystem {

	public ExplosionParticleSystem(Vector2D position) {
		super(new Vector2D(position.x - .05f, position.y - .5f), 0, 359, .03f, 100);
	}
	
	public ExplosionParticleSystem(float x, float y) {
		super(x - .05f, y - .5f, 0, 359, .03f, 100);
	}

	@Override
	public void expell() {
		for (int i = 0; i < 360; i += 1) {
			if (i % 10 == 0) {
				particles.add(new Particle(this, Color.red, Color.orange,
						new Color(Color.DARK_GRAY.getRed(), Color.DARK_GRAY.getGreen(),
								Color.DARK_GRAY.getBlue(), 100),
						(float) (position.x + Math.cos(Math.toRadians(i)) * 2),
						(float) (position.y + Math.sin(Math.toRadians(i)) * 2), i, .01f, 35, 12, true));
			}
			if (i % 11 == 0) {
				particles.add(new Particle(this, Color.red, Color.orange,
						new Color(Color.DARK_GRAY.getRed(), Color.DARK_GRAY.getGreen(),
								Color.DARK_GRAY.getBlue(), 100),
						(float) (position.x + Math.cos(Math.toRadians(i)) * 1.85),
						(float) (position.y + Math.sin(Math.toRadians(i)) * 1.85), i, .01f, 50, 10, true));
			}
			if (i % 13 == 0) {
				particles.add(new Particle(this, Color.red, Color.orange,
						new Color(Color.DARK_GRAY.getRed(), Color.DARK_GRAY.getGreen(),
								Color.DARK_GRAY.getBlue(), 100),
						(float) (position.x + Math.cos(Math.toRadians(i)) * 1.95),
						(float) (position.y + Math.sin(Math.toRadians(i)) * 1.95), i, .01f, 60, 5, true));
			}
		
			if (i % (random.nextInt(360) + 1) == 0) {
				particles.add(new Particle(this, Color.red, Color.orange,
						new Color(Color.DARK_GRAY.getRed(), Color.DARK_GRAY.getGreen(),
								Color.DARK_GRAY.getBlue(), 100),
						(float) (position.x + Math.cos(Math.toRadians(i)) * random.nextFloat() * 2),
						(float) (position.y + Math.sin(Math.toRadians(i)) * random.nextFloat() * 2), i, .01f, 150, 5, true));
			}
			if(i % 30 == 0){
				particles.add(new Particle(this, Color.red, Color.orange,
						new Color(Color.DARK_GRAY.getRed(), Color.DARK_GRAY.getGreen(),
								Color.DARK_GRAY.getBlue(), 100),
						(float) (position.x + Math.cos(Math.toRadians(i)) * 1.5),
						(float) (position.y + Math.sin(Math.toRadians(i)) * 1.5), i, .008f, 50, 5, true));
			}
		}
		particles.add(new Particle(this, Color.white, Color.white, Color.white, position, 0, 0, 3, 180, true));
		emit = false;
	}
} 