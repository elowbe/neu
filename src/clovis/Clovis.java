package clovis;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;

import javax.imageio.ImageIO;

import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * Animated renderer for Clovis, Neu's onboarding guide.
 *
 * <p>The mascot deliberately owns no input or tutorial state. Keeping it as a
 * small renderer lets any future tutorial, empty state, or contextual hint reuse
 * the same motion and artwork.</p>
 */
public final class Clovis {
	public static final int SIZE = 112;
	private static final String IMAGE_RESOURCE = "/clovis.png";

	private static volatile BufferedImage sharedImage;

	private final Vector2D position = new Vector2D();
	private final Vector2D targetPosition = new Vector2D();
	private boolean positioned;

	public Clovis() {
	}

	/** Kept for callers of the original mascot stub; rendering is now panel-agnostic. */
	@Deprecated
	public Clovis(GraphicsPanel ignoredPanel) {
		this();
	}

	public void moveTo(float x, float y) {
		targetPosition.set(x, y);
		if (!positioned) {
			position.set(x, y);
			positioned = true;
		}
	}

	public void tick(float delta) {
		float easing = Math.min(1f, Math.max(.08f, delta * 8f));
		position.x += (targetPosition.x - position.x) * easing;
		position.y += (targetPosition.y - position.y) * easing;
	}

	public float getX() {
		return position.x;
	}

	public float getY() {
		return position.y;
	}

	public void draw(Graphics2D graphics) {
		BufferedImage image = loadImage();
		int x = Math.round(position.x);
		int y = Math.round(position.y);

		Object interpolation = graphics.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
		graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
				RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		graphics.setColor(new Color(0, 0, 0, 90));
		graphics.fillOval(x + 12, y + SIZE - 10, SIZE - 24, 16);
		if (image != null) {
			graphics.drawImage(image, x, y, SIZE, SIZE, null);
		} else {
			drawFallback(graphics, x, y);
		}
		if (interpolation != null) {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
		}
	}

	/** Loads the bundled artwork once; also used by the first-run invitation. */
	public static BufferedImage loadImage() {
		BufferedImage cached = sharedImage;
		if (cached != null) {
			return cached;
		}
		synchronized (Clovis.class) {
			if (sharedImage != null) {
				return sharedImage;
			}
			try (InputStream input = Clovis.class.getResourceAsStream(IMAGE_RESOURCE)) {
				if (input != null) {
					sharedImage = ImageIO.read(input);
				}
			} catch (IOException ignored) {
				// The vector fallback below keeps onboarding usable in a damaged install.
			}
			return sharedImage;
		}
	}

	private static void drawFallback(Graphics2D graphics, int x, int y) {
		graphics.setColor(new Color(255, 171, 119));
		graphics.fillRoundRect(x, y, SIZE, SIZE, 28, 28);
		graphics.setColor(new Color(255, 247, 247));
		graphics.fillRoundRect(x + 16, y + 22, SIZE - 32, 55, 24, 24);
		graphics.setColor(new Color(255, 113, 149));
		graphics.setFont(graphics.getFont().deriveFont(34f));
		graphics.drawString("-3-", x + 25, y + 61);
	}
}
