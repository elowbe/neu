package com.jinteractive.shapes;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.IllegalComponentStateException;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import com.jinteractive.gui.ImageDisplay;

public class DepthImage {
	public BufferedImage image;
	public BufferedImage depthMap;
	private int cursorX, cursorY;
	int time;
	private Map<String, BufferedImage> imageCache = new HashMap<>();
	public boolean fillPixels = true;
	public double scale = .5f;

	public DepthImage() {
	}

	public DepthImage(String image64, String depth, double scale) {
		image = ImageDisplay.convertImage(image64);
		depthMap = ImageDisplay.convertImage(depth);

		image = resizeImage(image, scale);
		depthMap = resizeImage(depthMap, scale);
	}

	public DepthImage(BufferedImage image, BufferedImage depth, double scale) {
		this.image = image;
		depthMap = depth;

		image = resizeImage(image, scale);
		depthMap = resizeImage(depthMap, scale);
	}

	private BufferedImage resizeImage(BufferedImage originalImage, double scale) {
		int newWidth = (int) (originalImage.getWidth() * scale);
		int newHeight = (int) (originalImage.getHeight() * scale);
		BufferedImage resizedImage = new BufferedImage(newWidth, newHeight, originalImage.getType());
		Graphics2D g = resizedImage.createGraphics();
		g.drawImage(originalImage, 0, 0, newWidth, newHeight, null);
		g.setColor(Color.magenta);
		g.fillRect(cursorX - 2, cursorY - 2, 4, 4);
		g.dispose();
		return resizedImage;
	}

	private BufferedImage generateTransformedImage() {
		int width = image.getWidth();
		int height = image.getHeight();

		float hor_intensity = 30;
		float vert_intensity = 30;
		BufferedImage transformedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		// int mouseX = this.mouseX * -1 + frame.getWidth();
		// int mouseY = this.mouseY * -1 + frame.getHeight();
		if (cursorX < image.getWidth() / 2f) {
			if (cursorY > image.getHeight() / 2) {
				for (int y = height - 1; y >= 0; y--) {
					for (int x = 0; x < width; x++) {
						try {
							float depth = (new Color(depthMap.getRGB(x, y)).getRed() - 128f) / 128f;

							int offsetX = (int) (((cursorX - image.getWidth() / 2) / (float) image.getWidth())
									* hor_intensity * depth);
							int offsetY = (int) (((cursorY - image.getHeight() / 2) / (float) image.getHeight())
									* vert_intensity * depth);
							int newX = Math.min(width - 1, Math.max(0, x + offsetX));
							int newY = Math.min(height - 1, Math.max(0, y + offsetY));

							transformedImage.setRGB(newX, newY, image.getRGB(x, y));
						} catch (Exception e) {

						}
					}
				}
			} else {
				for (int y = 0; y < height; y++) {
					for (int x = 0; x < width; x++) {
						try {
							float depth = (new Color(depthMap.getRGB(x, y)).getRed() - 128f) / 128f;

							int offsetX = (int) (((cursorX - image.getWidth() / 2) / (float) image.getWidth())
									* hor_intensity * depth);
							int offsetY = (int) (((cursorY - image.getHeight() / 2) / (float) image.getHeight())
									* vert_intensity * depth);
							int newX = Math.min(width - 1, Math.max(0, x + offsetX));
							int newY = Math.min(height - 1, Math.max(0, y + offsetY));

							transformedImage.setRGB(newX, newY, image.getRGB(x, y));
						} catch (Exception e) {

						}
					}
				}
			}
		} else {
			if (cursorY > image.getHeight() / 2) {
				for (int y = height - 1; y >= 0; y--) {
					for (int x = width - 1; x >= 0; x--) {
						try {
							float depth = (new Color(depthMap.getRGB(x, y)).getRed() - 128f) / 128f;

							int offsetX = (int) (((cursorX - image.getWidth() / 2) / (float) image.getWidth())
									* hor_intensity * depth);
							int offsetY = (int) (((cursorY - image.getHeight() / 2) / (float) image.getHeight())
									* vert_intensity * depth);
							int newX = Math.min(width - 1, Math.max(0, x + offsetX));
							int newY = Math.min(height - 1, Math.max(0, y + offsetY));

							transformedImage.setRGB(newX, newY, image.getRGB(x, y));
						} catch (Exception e) {

						}
					}

				}
			} else {
				for (int y = 0; y < height; y++) {
					for (int x = width - 1; x >= 0; x--) {
						try {
							float depth = (new Color(depthMap.getRGB(x, y)).getRed() - 128f) / 128f;

							int offsetX = (int) (((cursorX - image.getWidth() / 2) / (float) image.getWidth())
									* hor_intensity * depth);
							int offsetY = (int) (((cursorY - image.getHeight() / 2) / (float) image.getHeight())
									* vert_intensity * depth);

							int newX = Math.min(width - 1, Math.max(0, x + offsetX));
							int newY = Math.min(height - 1, Math.max(0, y + offsetY));

							transformedImage.setRGB(newX, newY, image.getRGB(x, y));
						} catch (Exception e) {

						}
					}

				}
			}
		}
		if (fillPixels) {
			fillMissingPixels(transformedImage);
		}
		return transformedImage;
	}

	private volatile boolean computing;

	public BufferedImage renderImage() {
		if (image == null || depthMap == null) {
			return null;
		}
		// imageCache.clear();
		String key = cursorX + "," + cursorY;
		BufferedImage cachedImage = imageCache.get(key);

		if (cachedImage == null) {
			cachedImage = generateTransformedImage();
			cachedImage = adjustContrast(cachedImage, 30);
			//cachedImage = adjustContrast(cachedImage, 30);
			imageCache.put(key, cachedImage);
		}
		return cachedImage;
	}

	private void fillMissingPixels(BufferedImage img) {
		int width = img.getWidth();
		int height = img.getHeight();

		for (int y = 1; y < height - 1; y++) {
			for (int x = 1; x < width - 1; x++) {
				if (new Color(img.getRGB(x, y), true).getAlpha() < 255) {
					int[] neighbors = getNeighborColors(img, x, y);
					if (neighbors != null) {
						img.setRGB(x, y, averageColor(neighbors));
					}
				} else {
				}
			}
		}

	}

	public void clearCache() {
		imageCache.clear();
	}

	private int[] getNeighborColors(BufferedImage img, int x, int y) {
		int[] neighbors = new int[8];
		int count = 0;

		neighbors[count++] = img.getRGB(x - 1, y);

		neighbors[count++] = img.getRGB(x + 1, y);

		neighbors[count++] = img.getRGB(x, y - 1);

		neighbors[count++] = img.getRGB(x, y + 1);

		neighbors[count++] = img.getRGB(x - 1, y - 1);

		neighbors[count++] = img.getRGB(x + 1, y - 1);

		neighbors[count++] = img.getRGB(x - 1, y + 1);

		neighbors[count++] = img.getRGB(x + 1, y + 1);

		return count > 0 ? neighbors : null;
	}

	private int averageColor(int[] colors) {
		int r = 0, g = 0, b = 0, a = 0, count = colors.length;
		int scount = 0;
		for (int i = 0; i < colors.length; i++) {
			int color = colors[i];
			Color c = new Color(color, true);
			if (c.getAlpha() == 255) {
				scount++;
			}
		}
		if (scount <= 3) {
			// this affects the trails and smearing
			return new Color(0, 0, 0, 255).getRGB();
		}
		for (int i = 0; i < colors.length; i++) {
			int color = colors[i];
			if (new Color(color, true).getAlpha() < 255)
				continue;

			Color c = new Color(color, true);

			r += c.getRed();
			g += c.getGreen();
			b += c.getBlue();

			a += c.getAlpha();

		}

		return new Color(r / scount, g / scount, b / scount, 255).getRGB();
	}

	public boolean twirl(float speed, float magnitude) {
		if (image == null || depthMap == null) {
			return false;
		}
		boolean done = false;
		time += (int)(speed * 50);
		if(time > 360) {
			time -= 360;
			done = true;
		}
		cursorX = (int) (Math.cos(Math.toRadians(time)) * image.getWidth() * magnitude);
		cursorY = (int) (Math.sin(Math.toRadians(time)) * image.getHeight() * magnitude);
		return done;
	}

	public volatile boolean preTwirling = false;
	
	public void preTwirl(float speed, float magnitude) {
		time = 0;
		preTwirling = true;
		do {
			renderImage();
		}while(twirl(speed, magnitude) == false);
		preTwirling = false;
	}
	public BufferedImage adjustContrast(BufferedImage img, double coefficient) {
		int width = img.getWidth();
		int height = img.getHeight();

		BufferedImage result = new BufferedImage(width, height, img.getType());

		for (int x = 1; x < width - 1; x++) {
			for (int y = 1; y < height - 1; y++) {
				Color currentColor = new Color(img.getRGB(x, y));

				double avgNeighborLuminance = 0;
				int neighborCount = 0;

				for (int dx = -1; dx <= 1; dx++) {
					for (int dy = -1; dy <= 1; dy++) {
						if (dx != 0 || dy != 0) {
							Color neighborColor = new Color(img.getRGB(x + dx, y + dy));
							if (neighborColor.getAlpha() < 255)
								continue;
							avgNeighborLuminance += getLuminance(neighborColor);
							neighborCount++;
						}
					}
				}

				avgNeighborLuminance /= neighborCount;
				double currentLuminance = getLuminance(currentColor);

				if (Math.abs(currentLuminance - avgNeighborLuminance) > coefficient) {
					int avgRed = 0, avgGreen = 0, avgBlue = 0;
					int c = averageColor(getNeighborColors(img, x, y));

					Color avgColor = new Color(c, true);// new Color(avgRed, avgGreen, avgBlue, 255);
					result.setRGB(x, y, avgColor.getRGB());
				} else {
					result.setRGB(x, y, img.getRGB(x, y));
				}
			}
		}

		return result;
	}

	private static double getLuminance(Color color) {
		double alpha = color.getAlpha() / 255.0;
		return alpha * (0.299 * color.getRed() + 0.587 * color.getGreen() + 0.114 * color.getBlue());
	}
}