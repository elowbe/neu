package com.jinteractive.render;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.render.vulkan.VulkanPanelRenderer;

/**
 * Screenshots of a {@link GraphicsPanel}, from either backend.
 * <p>
 * Also a debugging aid: start an app with
 * {@code -Djinteractive.debug.capture=/tmp/myapp} (optionally
 * {@code -Djinteractive.debug.captureDelayMs=8000},
 * {@code -Djinteractive.debug.captureCount=3}) and it writes
 * {@code /tmp/myapp-1-vulkan.png} (the presented GPU frame) next to
 * {@code /tmp/myapp-1-java2d.png} (the same scene through Java2D) so the two
 * renderers can be compared.
 */
public final class FrameCapture {

	private FrameCapture() {
	}

	/**
	 * Captures the panel's next presented frame. With Vulkan this is a GPU
	 * readback (framebuffer resolution); otherwise the scene is painted with
	 * Java2D at the screen's scale. The callback may run on any thread.
	 */
	public static void capture(GraphicsPanel panel, Consumer<BufferedImage> callback) {
		VulkanPanelRenderer v = panel.getVulkanRenderer();
		if (v != null && panel.isVulkanActive()) {
			v.captureNextFrame(callback);
		} else {
			SwingUtilities.invokeLater(() -> callback.accept(paintJava2D(panel)));
		}
	}

	/** Paints the panel through the Java2D path into an image, on the calling (event) thread. */
	public static BufferedImage paintJava2D(GraphicsPanel panel) {
		double scale = panel.getGraphicsConfiguration() != null
				? panel.getGraphicsConfiguration().getDefaultTransform().getScaleX()
				: 1;
		int w = Math.max(1, (int) Math.round(panel.getWidth() * scale));
		int h = Math.max(1, (int) Math.round(panel.getHeight() * scale));
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		g.scale(scale, scale);
		panel.paint(g);
		g.dispose();
		return img;
	}

	/** Starts the property driven debug capture if {@code jinteractive.debug.capture} is set. */
	public static void scheduleFromProperties(GraphicsPanel panel) {
		String prefix = System.getProperty("jinteractive.debug.capture");
		if (prefix == null || prefix.isEmpty()) {
			return;
		}
		long delay = Long.getLong("jinteractive.debug.captureDelayMs", 6000L);
		int count = Integer.getInteger("jinteractive.debug.captureCount", 1);
		Thread t = new Thread(() -> {
			try {
				for (int i = 1; i <= count; i++) {
					Thread.sleep(delay);
					String base = prefix + "-" + i;
					VulkanPanelRenderer v = panel.getVulkanRenderer();
					if (v != null && panel.isVulkanActive()) {
						CountDownLatch done = new CountDownLatch(1);
						v.captureNextFrame(img -> {
							write(img, base + "-vulkan.png");
							done.countDown();
						});
						done.await(5, TimeUnit.SECONDS);
					}
					SwingUtilities.invokeAndWait(() -> write(paintJava2D(panel), base + "-java2d.png"));
				}
			} catch (Exception e) {
				e.printStackTrace();
			}
		}, "JInteractive debug capture");
		t.setDaemon(true);
		t.start();
	}

	private static void write(BufferedImage img, String path) {
		try {
			File f = new File(path);
			ImageIO.write(img, "png", f);
			System.out.println("[JInteractive] wrote " + f.getAbsolutePath() + " (" + img.getWidth() + "x"
					+ img.getHeight() + ")");
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}
