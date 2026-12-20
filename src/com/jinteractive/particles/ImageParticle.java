package com.jinteractive.particles;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;

import com.jinteractive.math.Vector2D;

public class ImageParticle extends Particle {

	public ImageParticle(ParticleSystem parent, BufferedImage sprite, Vector2D position, float angle, float speed,
			int lifetime, int size) {
		super(parent, Color.white, Color.white, Color.white, position, angle, speed, lifetime, size);
		this.sprite = sprite;
		tx = AffineTransform.getRotateInstance(0, sprite.getWidth() / 2, sprite.getHeight() / 2);
	}

	public ImageParticle(ParticleSystem parent, BufferedImage sprite, Vector2D position, float angle, float speed,
			int lifetime, int size, boolean circle) {
		super(parent, Color.white, Color.white, Color.white, position, angle, speed, lifetime, size, circle);
		this.sprite = sprite;
		tx = AffineTransform.getRotateInstance(0, sprite.getWidth() / 2, sprite.getHeight() / 2);
	}
	
	// Convenience constructors that mirror the original GameOfLife API
	public ImageParticle(ParticleSystem parent, BufferedImage sprite, float x, float y, float angle, float speed,
			int lifetime, int size) {
		this(parent, sprite, new Vector2D(x, y), angle, speed, lifetime, size);
	}

	public ImageParticle(ParticleSystem parent, BufferedImage sprite, float x, float y, float angle, float speed,
			int lifetime, int size, boolean circle) {
		this(parent, sprite, new Vector2D(x, y), angle, speed, lifetime, size, circle);
	}

	BufferedImage sprite;
	float rotSpeed, rotation;
	AffineTransform tx;

	public void draw(Graphics2D g2d, Vector2D cameraOffset) {
		if (sprite != null) {
			// Create a new transform for this draw operation to avoid accumulating rotations
			AffineTransform drawTransform = AffineTransform.getRotateInstance(rotation, 
					sprite.getWidth() / 2.0, sprite.getHeight() / 2.0);
			AffineTransformOp op = new AffineTransformOp(drawTransform, AffineTransformOp.TYPE_NEAREST_NEIGHBOR);

			int renderX = (int) (position.x * scale - cameraOffset.x - size / 2);
			int renderY = (int) (position.y * scale - cameraOffset.y - size / 2);
			
			g2d.drawImage(op.filter(sprite, null), renderX, renderY, (int)size, (int)size, null);
		} else {
			// Fallback to standard particle rendering if no sprite
			super.draw(g2d, cameraOffset);
		}
	}

	@Override
	public void update(double delta) {
		super.update(delta);
		rotation += rotSpeed * delta;
	}
	
	public void setRotationSpeed(float rotSpeed) {
		this.rotSpeed = rotSpeed;
	}
	
	public float getRotationSpeed() {
		return rotSpeed;
	}
	
	public float getRotation() {
		return rotation;
	}
	
	public void setRotation(float rotation) {
		this.rotation = rotation;
	}
	
	public BufferedImage getSprite() {
		return sprite;
	}
	
	public void setSprite(BufferedImage sprite) {
		this.sprite = sprite;
		if (sprite != null) {
			tx = AffineTransform.getRotateInstance(0, sprite.getWidth() / 2.0, sprite.getHeight() / 2.0);
		}
	}
} 