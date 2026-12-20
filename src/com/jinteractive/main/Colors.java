package com.jinteractive.main;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Random;

import com.jinteractive.gui.MonoDisplay;

public class Colors {
	// from edg16 pallete
	public static Color lightred = hex(0xe43b44);
	public static Color red = new Color(255, 0, 68);
	public static Color darkred = hex(0x9e2835);

	public static Color orange = new Color(247, 118, 34);
	public static Color yellow = new Color(254, 231, 97);

	public static Color lightgreen = hex(0x63c74d);
	public static Color green = new Color(62, 137, 72);
	public static Color darkgreen = hex(0x193c3e);

	public static Color lightbrown = hex(0xb86f50);
	public static Color brown = hex(0x743f39);
	public static Color darkbrown = hex(0x3f2832);

	public static Color lightblue = hex(0x2ce8f5);
	public static Color blue = new Color(0, 149, 233);
	public static Color darkblue = hex(0x124e89);

	public static Color purple = new Color(104, 56, 108);
	public static Color pink = hex(0xf6757a);

	public static Color white = new Color(255, 255, 255);
	public static Color superlightgray = new Color(200, 200, 200);
	public static Color lightgray = new Color(90, 90, 90);
	public static Color gray = new Color(50, 50, 50);
	public static Color darkgray = new Color(30, 30, 30);
	public static Color black = new Color(0, 0, 0);

	public static Color clear = new Color(0, 0, 0, 0);
	public static Color shadow = new Color(38, 43, 68, 255);

	// class for holding static colors and color related functions
	public static Color backgroundColor = new Color(58, 68, 102);
	public static Color gridLineColor = new Color(38, 43, 68);
	private static HashMap<String, Color> colors = new HashMap<String, Color>();

	public static boolean set(String colorName, Color color) {
		boolean replaced = colors.get(colorName) != null;
		colors.put(colorName, color);
		return replaced;
	}

	public static int toInt(Color c) {
		return (c.getRGB() & 0xfffffff);
	}

	public static Color create(int r, int g, int b) {
		int hex = (r << 16) | (g << 8) | (b);
		return hex(hex);
	}

	public static Color get(String colorName) {
		return colors.get(colorName);
	}

	public static Color getColor(String colorName) {
		try {
			Field field = Colors.class.getField(colorName.toLowerCase());
			return (Color) field.get(null); // null because it's a static field
		} catch (NoSuchFieldException | IllegalAccessException e) {
			e.printStackTrace();
			return null; // or throw an exception or return a default color
		}
	}

	public static Color hex(int colorRGB) {
		// Single lookup: this runs per character cell per frame from MonoDisplay.
		Color cached = MonoDisplay.colorCache.get(colorRGB);
		if (cached != null) {
			return cached;
		}
		int b = (colorRGB) & 0xFF;
		int g = (colorRGB >> 8) & 0xFF;
		int r = (colorRGB >> 16) & 0xFF;

		Color color = new Color(r, g, b);
		MonoDisplay.colorCache.put(colorRGB, color);
		return color;
	}

	public static Color hexRGBA(int colorRGB) {
		Color cachedRGBA = MonoDisplay.colorCache.get(colorRGB);
		if (cachedRGBA != null) {
			return cachedRGBA;
		}
		int a = (colorRGB) & 0xFF;
		int b = (colorRGB >> 8) & 0xFF;
		int g = (colorRGB >> 16) & 0xFF;
		int r = (colorRGB >> 24) & 0xFF;
		Color color = new Color(r, g, b, a);
		MonoDisplay.colorCache.put(colorRGB, color);
		return color;
	}

	public static Color hex(String colorStr) {
		return (hex(Integer.decode(colorStr)));
	}

	public static BufferedImage colorImage(BufferedImage loadImg, int red, int green, int blue) {
		return colorImage(loadImg, new Color(red, green, blue));
	}

	private static BufferedImage tint(float r, float g, float b, float a, BufferedImage sprite) {
		BufferedImage tintedSprite = new BufferedImage(sprite.getWidth(), sprite.getHeight(),
				BufferedImage.TRANSLUCENT);
		Graphics2D graphics = tintedSprite.createGraphics();
		graphics.drawImage(sprite, 0, 0, null);
		graphics.dispose();

		for (int i = 0; i < tintedSprite.getWidth(); i++) {
			for (int j = 0; j < tintedSprite.getHeight(); j++) {
				int ax = tintedSprite.getColorModel().getAlpha(tintedSprite.getRaster().getDataElements(i, j, null));
				int rx = tintedSprite.getColorModel().getRed(tintedSprite.getRaster().getDataElements(i, j, null));
				int gx = tintedSprite.getColorModel().getGreen(tintedSprite.getRaster().getDataElements(i, j, null));
				int bx = tintedSprite.getColorModel().getBlue(tintedSprite.getRaster().getDataElements(i, j, null));
				if (rx == gx && gx == bx) {
					rx *= r;
					gx *= g;
					bx *= b;
					ax *= a;
				}
				tintedSprite.setRGB(i, j, (ax << 24) | (rx << 16) | (gx << 8) | (bx));
			}
		}
		return tintedSprite;
	}

	private static HashMap<BufferedImage, HashMap<Integer, BufferedImage>> tintedImageCache = new HashMap<BufferedImage, HashMap<Integer, BufferedImage>>();

	public static BufferedImage colorImage(BufferedImage loadImg, Color newColor) {
		int rgb = newColor.getRGB();
		// check cache
		if (tintedImageCache.containsKey(loadImg)) {
			HashMap<Integer, BufferedImage> cache = tintedImageCache.get(loadImg);
			if (cache != null) {
				BufferedImage tintedImage = cache.get(rgb);
				if (tintedImage != null) {
					System.out.println("asdasdas");
					return tintedImage;
				}
			}
		}

		BufferedImage img = tint(newColor.getRed() / 255f, newColor.getGreen() / 255f, newColor.getBlue() / 255f, 1.0f,
				loadImg);

		if (tintedImageCache.containsKey(loadImg)) {
			HashMap<Integer, BufferedImage> cache = tintedImageCache.get(loadImg);
			if (cache == null) {
				cache = new HashMap<Integer, BufferedImage>();
				tintedImageCache.put(loadImg, cache);
			}
			cache.put(rgb, img);
			System.out.println("asdasdas");
		}
		return img;
	}

	public static BufferedImage colorImage(BufferedImage input, int color) {
		Color c = hex(color);
		return colorImage(input, c.getRed(), c.getGreen(), c.getBlue());
	}

	public static Color invert(Color color) {
		return new Color(255 - color.getRed(), 255 - color.getGreen(), 255 - color.getBlue(), color.getAlpha());
	}

	public static Color getFromString(String seed, float minBrightness) {
		Random random = new Random(seed.hashCode());
		seed = seed.toLowerCase();
		seed = seed + "asdas";
		// Get all color fields
		Field[] fields = Colors.class.getDeclaredFields();
		ArrayList<Color> baseColors = new ArrayList<>();

		for (Field field : fields) {
			if (field.getType() == Color.class) {
				try {
					Color color = (Color) field.get(null);
					float[] hsb = Color.RGBtoHSB(color.getRed(), color.getGreen(), color.getBlue(), null);
					// Filter out too dark/light colors and special colors like 'clear'
					if (hsb[2] >= minBrightness && hsb[2] <= 0.9 && color.getAlpha() == 255) {
						baseColors.add(color);
					}
				} catch (IllegalAccessException e) {
					continue;
				}
			}
		}

		if (baseColors.isEmpty()) {
			// Return single color
			return baseColors.get(random.nextInt(baseColors.size()));
		} else {
			// Mix two colors
			Color color1 = baseColors.get(random.nextInt(baseColors.size()));
			Color color2 = baseColors.get(random.nextInt(baseColors.size()));
			float ratio = random.nextFloat() * 0.6f + 0.2f; // Mix between 20% and 80%

			return new Color((int) (color1.getRed() * ratio + color2.getRed() * (1 - ratio)),
					(int) (color1.getGreen() * ratio + color2.getGreen() * (1 - ratio)),
					(int) (color1.getBlue() * ratio + color2.getBlue() * (1 - ratio)));
		}
	}

	public static Color getFromString(String seed, float minBrightness, float maxBrightness) {
		seed = seed + "asdas";
		if (minBrightness > maxBrightness) {
			float temp = minBrightness;
			minBrightness = maxBrightness;
			maxBrightness = temp;
		}
		seed = seed.toLowerCase();

		Random random = new Random(seed.hashCode());

		// Get all color fields
		Field[] fields = Colors.class.getDeclaredFields();
		ArrayList<Color> baseColors = new ArrayList<>();

		for (Field field : fields) {
			if (field.getType() == Color.class) {
				try {
					Color color = (Color) field.get(null);
					float[] hsb = Color.RGBtoHSB(color.getRed(), color.getGreen(), color.getBlue(), null);
					if(color.equals(green)||color.equals(orange)) {
						continue;
					}
					// Filter colors within brightness range and not transparent
					if (hsb[2] >= minBrightness && hsb[2] <= maxBrightness && color.getAlpha() == 255) {
						baseColors.add(color);
					}
				} catch (IllegalAccessException e) {
					continue;
				}
			}
		}

		if (random.nextBoolean() || baseColors.isEmpty()) {
			// Return single color
			return baseColors.get(random.nextInt(baseColors.size()));
		} else {
			// Mix two colors
			Color color1 = baseColors.get(random.nextInt(baseColors.size()));
			Color color2 = baseColors.get(random.nextInt(baseColors.size()));
			float ratio = random.nextFloat() * 0.6f + 0.2f; // Mix between 20% and 80%

			Color mixedColor = new Color((int) (color1.getRed() * ratio + color2.getRed() * (1 - ratio)),
					(int) (color1.getGreen() * ratio + color2.getGreen() * (1 - ratio)),
					(int) (color1.getBlue() * ratio + color2.getBlue() * (1 - ratio)));

			// Verify mixed color brightness
			float[] mixedHSB = Color.RGBtoHSB(mixedColor.getRed(), mixedColor.getGreen(), mixedColor.getBlue(), null);
			if (mixedHSB[2] < minBrightness || mixedHSB[2] > maxBrightness) {
				// If mixed color is out of range, return a single color instead
				return baseColors.get(random.nextInt(baseColors.size()));
			}

			return mixedColor;
		}
	}
	 public static Color randomColorFromSeed(String seed, float minBrightness, float maxBrightness) {
	        Random random = new Random(seed.hashCode());
	        
	        // Get all color fields
	        Field[] fields = Colors.class.getFields();
	        ArrayList<Color> baseColors = new ArrayList<>();
	        for (Field field : fields) {
	            if (field.getType() == Color.class) {
	                try {
	                    Color color = (Color) field.get(null);
	                    if (color != clear && color != shadow) { // Exclude special colors
	                        baseColors.add(color);
	                    }
	                } catch (IllegalAccessException e) {
	                    e.printStackTrace();
	                }
	            }
	        }
	        
	        // Pick random base color
	        Color baseColor = baseColors.get(random.nextInt(baseColors.size()));
	        
	        // Convert to HSB
	        float[] hsb = Color.RGBtoHSB(baseColor.getRed(), baseColor.getGreen(), baseColor.getBlue(), null);
	        
	        // Perturb the color while maintaining contrast
	        float newHue = (hsb[0] + random.nextFloat() * 0.2f - 0.1f) % 1.0f; // Slight hue shift
	        float newSat = Math.min(1.0f, Math.max(0.5f, hsb[1] + random.nextFloat() * 0.3f - 0.15f)); // Keep good saturation
	        float newBright = Math.min(maxBrightness, Math.max(minBrightness, 
	                                 hsb[2] + random.nextFloat() * 0.4f - 0.2f));
	        
	        return Color.getHSBColor(newHue, newSat, newBright);
	    }

}
