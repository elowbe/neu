package com.jinteractive.gui;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.neo.NeoTheme;

public class ImageDisplay extends Display implements ValuableDisplay {
	public BufferedImage image;
	public int width, height;

	public ImageDisplay(GraphicsPanel panel, Camera camera, Vector2D position, BufferedImage image, int width,
			int height) {
		super(panel, camera, new Box(position, new Vector2D()));
		this.image = image;
		this.width = width;
		this.height = height;
		bounds.size.x = 0;
		bounds.size.y = 0;
	}

	public ImageDisplay(GraphicsPanel panel, Camera camera, Vector2D position, BufferedImage image) {
		this(panel, camera, position, image, image == null ? 1 : image.getWidth(),
				image == null ? 1 : image.getHeight());

	}

	public ImageDisplay(GraphicsPanel panel, Camera camera, Vector2D position, String imagePath) {
		super(panel, camera, new Box(position, new Vector2D()));
		try {
			File imageURL = new File(imagePath);
			image = ImageIO.read(imageURL);
			// image = ImageIO.read(new File(imagePath));

			bounds.size.x = image.getWidth();
			bounds.size.y = image.getHeight();
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	public ImageDisplay(GraphicsPanel panel, Camera camera, Vector2D position, Vector2D size, String imagePath) {
		super(panel, camera, new Box(position, size));
		try {
			File imageURL = new File(imagePath);
			image = ImageIO.read(imageURL);
			double widthScale = (double) size.x / (double) image.getWidth();
			double heightScale = (double) size.y / (double) image.getHeight();
			BufferedImage resizedImage = new BufferedImage((int) (image.getWidth() * widthScale),
					(int) (image.getHeight() * widthScale), BufferedImage.TYPE_INT_ARGB);

			Graphics2D g2 = resizedImage.createGraphics();
			g2.drawImage(image, 0, 0, (int) (image.getWidth() * widthScale), (int) (image.getHeight() * widthScale),
					null);
			image = resizedImage;
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		if (image != null && !hidden && visible) {
			int imgWidth = image.getWidth(null);
			int imgHeight = image.getHeight(null);

			bounds.size.x = width;
			bounds.size.y = height;

			int targetWidth = (int) bounds.size.x;
			int targetHeight = (int) bounds.size.y;

			// Fill background (black bars)
			g2d.setColor(NeoTheme.BACKGROUND);
			g2d.fillRect(0, 0, targetWidth, targetHeight);

			// Calculate aspect ratios
			double imgAspect = (double) imgWidth / imgHeight;
			double targetAspect = (double) targetWidth / targetHeight;

			int drawWidth, drawHeight;
			int drawX, drawY;

			// Fit image to target keeping aspect ratio
			if (imgAspect > targetAspect) {
				// Image is wider than target
				drawWidth = targetWidth;
				drawHeight = (int) (targetWidth / imgAspect);
				drawX = 0;
				drawY = (targetHeight - drawHeight) / 2;
			} else {
				// Image is taller than target
				drawHeight = targetHeight;
				drawWidth = (int) (targetHeight * imgAspect);
				drawX = (targetWidth - drawWidth) / 2;
				drawY = 0;
			}

			// Draw the scaled, centered image
			g2d.drawImage(image, drawX, drawY, drawWidth, drawHeight, null);
			g2d.setColor(NeoTheme.BORDER);
			g2d.drawRoundRect(0, 0, targetWidth - 1, targetHeight - 1, 12, 12);
		} else if (hidden || !visible) {
			bounds.size.x = 0;
			bounds.size.y = 0;
		}
	}

	public static BufferedImage convertImage(String base64) {
		BufferedImage image = null;
		try {
			// Convert base64 to image use Apache Commons-io
			byte[] imageBytes = Base64.getDecoder().decode(base64);
			ByteArrayInputStream bis = new ByteArrayInputStream(imageBytes);
			image = javax.imageio.ImageIO.read(bis);
			bis.close();
		} catch (Exception e) {
			if (e instanceof NullPointerException == false) {
				e.printStackTrace();
			}
			image = null;
		}
		return image;
	}

	public static String toBase64String(BufferedImage image) {
		if (image == null)
			return "";
		final ByteArrayOutputStream os = new ByteArrayOutputStream();

		try {
			ImageIO.write(image, "PNG", os);
			return new String(Base64.getEncoder().encode(os.toByteArray()), "UTF-8");
		} catch (final IOException ioe) {
			throw new UncheckedIOException(ioe);
		}
	}

	public String toBase64String() {
		return ImageDisplay.toBase64String(image);
	}

	public void setImage(Object image) {
		if (image instanceof BufferedImage) {
			this.image = (BufferedImage) image;
		} else {
			String data = image.toString();
			if (isBase64(data)) {
				this.image = convertImage(data);
			}
		}
	}

//	public static boolean isBase64(String check) {
//		Pattern pattern = Pattern.compile("^([A-Za-z0-9+/]{4})*([A-Za-z0-9+/]{3}=|[A-Za-z0-9+/]{2}==)?$",
//				Pattern.CASE_INSENSITIVE);
//		Matcher matcher = pattern.matcher(check);
//		boolean matchFound = matcher.find();
//		return matchFound;
//	}
	public static boolean isBase64(String input) {
		if (input == null || input.trim().isEmpty()) {
			return false;
		}

		// Check if the string is valid Base64
		if (!isValidBase64(input)) {
			return false;
		}

		// Decode the Base64 string
		byte[] decodedBytes;
		try {
			decodedBytes = Base64.getDecoder().decode(input);
		} catch (IllegalArgumentException e) {
			return false;
		}

		// Check for common image signatures
		return isPNG(decodedBytes) || isJPEG(decodedBytes) || isGIF(decodedBytes);
	}

	private static boolean isValidBase64(String input) {
		String base64Pattern = "^([A-Za-z0-9+/]{4})*([A-Za-z0-9+/]{3}=|[A-Za-z0-9+/]{2}==)?$";
		return Pattern.matches(base64Pattern, input);
	}

	private static boolean isPNG(byte[] bytes) {
		return bytes.length > 8 && bytes[0] == (byte) 0x89 && bytes[1] == (byte) 0x50 && bytes[2] == (byte) 0x4E
				&& bytes[3] == (byte) 0x47 && bytes[4] == (byte) 0x0D && bytes[5] == (byte) 0x0A
				&& bytes[6] == (byte) 0x1A && bytes[7] == (byte) 0x0A;
	}

	private static boolean isJPEG(byte[] bytes) {
		return bytes.length > 2 && bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xD8
				&& bytes[bytes.length - 2] == (byte) 0xFF && bytes[bytes.length - 1] == (byte) 0xD9;
	}

	private static boolean isGIF(byte[] bytes) {
		return bytes.length > 6 && bytes[0] == (byte) 0x47 && bytes[1] == (byte) 0x49 && bytes[2] == (byte) 0x46
				&& bytes[3] == (byte) 0x38 && (bytes[4] == (byte) 0x37 || bytes[4] == (byte) 0x39)
				&& bytes[5] == (byte) 0x61;
	}

	@Override
	public void think(Float delta) {
		if (hidden || !visible) {
			bounds.size.x = 0;
			bounds.size.y = 0;
		}
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (isHovered()) {
			Vector2D trueMouse = getCamera().getWorldMouse().sub(bounds.position);// this is the true mouse position on
																					// this display

		}

	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (isHovered()) {
			Vector2D trueMouse = getCamera().getWorldMouse().sub(bounds.position);// this is the true mouse position on
																					// this display

		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public Object getValue() {
		// TODO Auto-generated method stub
		return image;
	}

	@Override
	public void setValue(Object value) {
		// TODO Auto-generated method stub
		if (value == null) {
			
			this.image = null;
		} else if (value instanceof BufferedImage) {
			this.image = (BufferedImage) value;
		}

	}
}
