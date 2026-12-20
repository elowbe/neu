package com.loom;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import com.jinteractive.gui.ImageDisplay;

public class NeuDepthImage extends BufferedImage {
	public BufferedImage depthMap;
	public int cursorX;
	public int cursorY;
	private int time;
	private Map<String, BufferedImage> imageCache = new HashMap<>();
	private boolean fillPixels = true;
	private double scale = 0.5;
	private volatile boolean computing;
	public volatile boolean preTwirling = false;

	public NeuDepthImage(int width, int height, int imageType) {
		super(width, height, imageType);
	}

	public NeuDepthImage(BufferedImage image, BufferedImage depthMap, double scale) {
		super(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
		this.depthMap = depthMap;
		this.scale = scale;

		// Copy original image data
		Graphics2D g = createGraphics();
		g.drawImage(image, 0, 0, null);
		g.dispose();

		// Resize both images
		this.depthMap = resizeImage(this.depthMap, scale);
		BufferedImage resized = resizeImage(this, scale);

		// Update this image with resized data
		Graphics2D g2 = createGraphics();
		g2.drawImage(resized, 0, 0, null);
		g2.dispose();
	}

	public NeuDepthImage(String image64, String depth, double scale) {
		this(ImageDisplay.convertImage(image64).getWidth(), ImageDisplay.convertImage(image64).getHeight(),
				BufferedImage.TYPE_INT_ARGB);

		BufferedImage originalImage = ImageDisplay.convertImage(image64);
		this.depthMap = ImageDisplay.convertImage(depth);
		this.scale = scale;

		// Copy original image data to this BufferedImage
		Graphics2D g = createGraphics();
		g.drawImage(originalImage, 0, 0, null);
		g.dispose();

		// Resize both images
		this.depthMap = resizeImage(this.depthMap, scale);
		BufferedImage resized = resizeImage(this, scale);

		// Update this image with resized data
		Graphics2D g2 = createGraphics();
		g2.drawImage(resized, 0, 0, null);
		g2.dispose();
	}

	public void setFillPixels(boolean fillPixels) {
		this.fillPixels = fillPixels;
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

	public BufferedImage renderImage() {
		if (depthMap == null) {
			return this;
		}

		String key = cursorX + "," + cursorY;
		BufferedImage cachedImage = imageCache.get(key);

		if (cachedImage == null) {
			cachedImage = generateTransformedImage();
			cachedImage = adjustContrast(cachedImage, 30);
			imageCache.put(key, cachedImage);
		}
		return cachedImage;
	}

	private BufferedImage generateTransformedImage() {
		int width = getWidth();
		int height = getHeight();

		float hor_intensity = 30;
		float vert_intensity = 30;
		BufferedImage transformedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
	    CountDownLatch latch = new CountDownLatch(width * height);
		if (cursorX < width / 2f) {
			if (cursorY > height / 2) {
				for (int y = height - 1; y >= 0; y--) {
					for (int x = 0; x < width; x++) {
						final int xx = x;
						final int yy = y;
						Thread.startVirtualThread(() -> {
							transformPixel(transformedImage, xx, yy, width, height, hor_intensity, vert_intensity);
							latch.countDown();
						});

					}
				}
			} else {
				for (int y = 0; y < height; y++) {
					for (int x = 0; x < width; x++) {
						final int xx = x;
						final int yy = y;
						Thread.startVirtualThread(() -> {
							transformPixel(transformedImage, xx, yy, width, height, hor_intensity, vert_intensity);
							latch.countDown();
						});

					}
				}
			}
		} else {
			if (cursorY > height / 2) {
				for (int y = height - 1; y >= 0; y--) {
					for (int x = width - 1; x >= 0; x--) {
						final int xx = x;
						final int yy = y;
						Thread.startVirtualThread(() -> {
							transformPixel(transformedImage, xx, yy, width, height, hor_intensity, vert_intensity);
							latch.countDown();
						});
					}
				}
			} else {
				for (int y = 0; y < height; y++) {
					for (int x = width - 1; x >= 0; x--) {
						final int xx = x;
						final int yy = y;
						Thread.startVirtualThread(() -> {
							transformPixel(transformedImage, xx, yy, width, height, hor_intensity, vert_intensity);
							latch.countDown();
						});
					}
				}
			}
		}
		 try {
		        latch.await();
		    } catch (InterruptedException e) {
		        Thread.currentThread().interrupt();
		    }
		if (fillPixels) {
		//	fillMissingPixels(transformedImage);
		}
		return transformedImage;
	}

	private void transformPixel(BufferedImage transformedImage, int x, int y, int width, int height,
			float hor_intensity, float vert_intensity) {
		try {
			float depth = (new Color(depthMap.getRGB(x, y)).getRed() - 128f) / 128f;

			int offsetX = (int) (((cursorX - width / 2) / (float) width) * hor_intensity * depth);
			int offsetY = (int) (((cursorY - height / 2) / (float) height) * vert_intensity * depth);

			int newX = Math.min(width - 1, Math.max(0, x + offsetX));
			int newY = Math.min(height - 1, Math.max(0, y + offsetY));

			transformedImage.setRGB(newX, newY, getRGB(x, y));
		} catch (Exception e) {
			// Handle exception if needed
		}
	}

	public boolean twirl(float speed, float magnitude) {
		if (depthMap == null) {
			return false;
		}
		boolean done = false;
		time += (int) (speed * 50);
		if (time > 360) {
			time -= 360;
			done = true;
		}
		cursorX = (int) (Math.cos(Math.toRadians(time)) * getWidth() * magnitude);
		cursorY = (int) (Math.sin(Math.toRadians(time)) * getHeight() * magnitude);
		return done;
	}

	public void preTwirl(float speed, float magnitude) {
		time = 0;
		preTwirling = true;
		do {
			renderImage();
		} while (twirl(speed, magnitude) == false);
		preTwirling = false;
	}

	// Include the remaining helper methods (fillMissingPixels, getNeighborColors,
	// averageColor, adjustContrast, getLuminance)
	// exactly as they were in the original class, but using 'this' instead of
	// 'image' where appropriate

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
				}
			}
		}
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
		int r = 0, g = 0, b = 0, scount = 0;

		for (int color : colors) {
			Color c = new Color(color, true);
			if (c.getAlpha() == 255) {
				scount++;
			}
		}

		if (scount <= 3) {
			return new Color(0, 0, 0, 255).getRGB();
		}

		for (int color : colors) {
			Color c = new Color(color, true);
			if (c.getAlpha() < 255)
				continue;

			r += c.getRed();
			g += c.getGreen();
			b += c.getBlue();
		}

		return new Color(r / scount, g / scount, b / scount, 255).getRGB();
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
					int c = averageColor(getNeighborColors(img, x, y));
					result.setRGB(x, y, c);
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

	public void clearCache() {
		imageCache.clear();
	}
}