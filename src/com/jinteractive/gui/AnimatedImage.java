package com.jinteractive.gui;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;

public class AnimatedImage {
	private String sheetPath;
	private float ticker;
	public float speed = 1f;
	public int frame, repeats;
	private int animation;
	private int[] frames;
	public int width, height;
	private BufferedImage frameImage;
	public boolean animate = true, loop =  true;
	public Callback repeatCallback;
	public AnimatedImage(String sheetPath, int[] frames, int width, int height) {
		this.sheetPath = sheetPath;
		this.frames = frames;
		this.width = width;
		this.height = height;
		speed = .1f;
	}

	public void draw(Graphics2D g2d, float x, float y, float scalex, float scaley, float rotation) {
		if (frameImage != null) {
			float locationX = frameImage.getWidth() / 2;
			float locationY = frameImage.getHeight() / 2;
			AffineTransform tx = AffineTransform.getRotateInstance(rotation, locationX, locationY);
			AffineTransformOp op = new AffineTransformOp(tx, AffineTransformOp.TYPE_NEAREST_NEIGHBOR);
			g2d.drawImage(op.filter(frameImage, null), (int) (x - locationX * scalex), (int) (y - locationY * scaley),
					(int) (frameImage.getWidth() * scalex), (int) (frameImage.getHeight() * scaley), null);
		}

	}

	public void update(float delta) {

		ticker += delta;
		if (ticker >= speed) {
			ticker = 0;
			if (animate) {
				frame++;
			}
			frame = frame % frames[animation];
			if (frame % frames[animation] == 0) {
				onRepeat();
			}
			frameImage = getFrameImage();
		}
	}

	public BufferedImage getFrameImage() {
		return Sprite.getSprite(sheetPath, ((int) (frame) % frames[animation]), animation, width,
				height, BufferedImage.TYPE_INT_ARGB);
	}

	public void switchAnimation(int anim) {
		if (anim != animation) {
			animation = anim;
			frame = 0;
		}
	}

	public void onRepeat() {
		repeats++;
		if(repeatCallback != null) {
			repeatCallback.action();
		}
	}

}
