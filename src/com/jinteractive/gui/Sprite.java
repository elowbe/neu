package com.jinteractive.gui;

import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;

import javax.imageio.ImageIO;

public class Sprite {
	private static HashMap<SpriteObj, BufferedImage> spriteSheets = new HashMap<SpriteObj, BufferedImage>();

	public static GraphicsConfiguration config = GraphicsEnvironment.getLocalGraphicsEnvironment()
			.getDefaultScreenDevice().getDefaultConfiguration();

	public static BufferedImage loadSprite(String file, int type) {

		BufferedImage sprite = null;

		try {
			sprite = ImageIO.read(new File(file));
		} catch (IOException e) {
			e.printStackTrace();
			return new BufferedImage(128, 128, type);
		}

		return sprite;
	}

	public static BufferedImage getSprite(String path, int xGrid, int yGrid, int type) {
		return getSprite(path, xGrid, yGrid, 1, 1, type);
	}

	public static BufferedImage getSprite(String path, int xGrid, int yGrid, int width, int height) {
		return getSprite(path, xGrid, yGrid, width, height, BufferedImage.TYPE_INT_RGB);
	}

	public static BufferedImage getSprite(String path, int xGrid, int yGrid, int width, int height, int type) {
		SpriteObj spriteObj = new SpriteObj(path, xGrid, yGrid, width, height);
		if (!spriteSheets.containsKey(spriteObj)) {
			//System.out.println(spriteSheets.get(spriteObj));
			spriteSheets.put(spriteObj, toCompatibleImage(
					loadSprite(path, type).getSubimage(xGrid * width, yGrid * height, width, height)));
		}
//		BufferedImage res = config.createCompatibleImage(TILE_SIZE * width,
//				TILE_SIZE * height, Transparency.OPAQUE);
//		Graphics2D g = res.createGraphics();
//		g.drawImage(spriteSheets.get(path).getSubimage(xGrid * TILE_SIZE, yGrid * TILE_SIZE, TILE_SIZE * width,
//				TILE_SIZE * height), 0,0,null);

		return spriteSheets.get(spriteObj);
	}

	static private BufferedImage toCompatibleImage(BufferedImage image) {
		// obtain the current system graphical settings
		GraphicsConfiguration gfxConfig = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice()
				.getDefaultConfiguration();

		/*
		 * if image is already compatible and optimized for current system settings,
		 * simply return it
		 */
		if (image.getColorModel().equals(gfxConfig.getColorModel()))
			return image;

		// image is not optimized, so create a new image that is
		BufferedImage newImage = gfxConfig.createCompatibleImage(image.getWidth(), image.getHeight(),
				image.getTransparency());

		// get the graphics context of the new image to draw the old image on
		Graphics2D g2d = newImage.createGraphics();

		// actually draw the image and dispose of context no longer needed
		g2d.drawImage(image, 0, 0, null);
		g2d.dispose();

		// return the new optimized image
		return newImage;
	}
}