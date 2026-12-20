package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.jinteractive.gui.ImageDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class UiImageNode extends BaseUINode {
    {
        nodeDescription = "Displays an image fitted into a sized UI area while retaining the original; clicking opens a save explorer for saving the original image.";
    }


	public UiImageNode(Graph graph) {
		super(graph, false); // false because no need for default-value
		addAttribute(new Attribute(this, BufferedImage.class, "image", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		getAttribute("width").setValue(512);
		getAttribute("height").setValue(512);

	}

	public static BufferedImage resizeImage(BufferedImage originalImage, int maxWidth, int maxHeight) {
		if (originalImage == null) {
			return null;
		}
		if (maxWidth <= 0 || maxHeight <= 0) {
			throw new IllegalArgumentException("Image dimensions must be greater than zero");
		}

		int originalWidth = originalImage.getWidth();
		int originalHeight = originalImage.getHeight();

		// Calculate scaling factor to maintain aspect ratio
		double widthScale = (double) maxWidth / originalWidth;
		double heightScale = (double) maxHeight / originalHeight;
		double scale = Math.min(widthScale, heightScale);

		// Calculate new dimensions
		int newWidth = (int) Math.round(originalWidth * scale);
		int newHeight = (int) Math.round(originalHeight * scale);

		// Keep the requested canvas size so any unused space becomes letterboxing or
		// pillarboxing instead of changing the size of the UI element.
		BufferedImage resizedImage = new BufferedImage(maxWidth, maxHeight, BufferedImage.TYPE_INT_ARGB);

		// Get graphics context and enable high-quality scaling
		Graphics2D g2d = resizedImage.createGraphics();
		g2d.setColor(Color.BLACK);
		g2d.fillRect(0, 0, maxWidth, maxHeight);
		g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		// Center the scaled image. A wide image gets bars above and below; a tall
		// image gets bars on the left and right.
		int x = (maxWidth - newWidth) / 2;
		int y = (maxHeight - newHeight) / 2;
		g2d.drawImage(originalImage, x, y, newWidth, newHeight, null);
		g2d.dispose();

		return resizedImage;
	}

	@Override
	public void execute() {
		try {

			int swidth = getAttribute("width").getValue() instanceof Number
					? ((Number) getAttribute("width").getValue()).intValue()
					: 256;
			int sheight = getAttribute("height").getValue() instanceof Number
					? ((Number) getAttribute("height").getValue()).intValue()
					: 256;
			BufferedImage oImage = getAttribute("image").getValue() instanceof BufferedImage
					? (BufferedImage) getAttribute("image").getValue()
					: null;
			BufferedImage myImage = getAttribute("image").getValue() instanceof BufferedImage
					? resizeImage((BufferedImage) getAttribute("image").getValue(), swidth, sheight)
					: null;
			ImageDisplay imageDisplay = new ImageDisplay(getGraphicsPanel(), getCamera(), getCamera(), myImage) {
				BufferedImage originalImage = oImage != null ? oImage
						: new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
				ImageSaveExplorerWindow saveWindow;

				@Override
				public void tick(float delta) {
					super.tick(delta);
					width = swidth;
					height = sheight;
					bounds.size.x = width;
					bounds.size.y = height;
					hoverCursor = graphicsPanel.getHand();
				}

				@Override
				public void mouseUp(Vector2D mouse, ButtonType button) {
					super.mouseUp(mouse, button);
					if (isHovered() && button == ButtonType.LEFT && getValue() != null) {
						if (originalImage != null) {
							showSaveExplorer(originalImage);
						}
					}
				}

				private void showSaveExplorer(BufferedImage imageToSave) {
					if (saveWindow != null && saveWindow.isOpen()) {
						saveWindow.bringWindowToFront();
						return;
					}

					File documentsDirectory = resolveDocumentsDirectory();
					ImageSaveExplorerWindow window = new ImageSaveExplorerWindow(documentsDirectory,
							UUID.randomUUID().toString() + ".png", selectedFile -> saveImage(imageToSave, selectedFile));
					window.setOnClosed(() -> {
						if (saveWindow == window) {
							saveWindow = null;
						}
					});

					saveWindow = window;
					window.showWindow(ImageSaveExplorerWindow.screenFor(UiImageNode.this.getGraphicsPanel()));
				}

				@Override
				public void destroy() {
					if (saveWindow != null) {
						saveWindow.closeWindow();
					}
					saveWindow = null;
					super.destroy();
				}

				@Override
				public void setValue(Object value) {
					if (value == null) {
						this.image = null;
					} else if (value instanceof BufferedImage) {
						this.originalImage = (BufferedImage) value;
						image = resizeImage(originalImage, swidth, sheight);
					}
				}
			};
			getGraph().createdDisplays.add(imageDisplay);
			setUIOutput(imageDisplay);
			super.execute();
		} catch (Exception e) {
			e.printStackTrace();
		}

	}

	private static File resolveDocumentsDirectory() {
		File documents = CommonDirectoryResolver.resolve(CommonDirectoryType.DOCUMENTS).toFile();
		if (documents.isDirectory()) {
			return documents;
		}
		File home = new File(System.getProperty("user.home", "."));
		return home.isDirectory() ? home : new File(".").getAbsoluteFile();
	}

	private static void saveImage(BufferedImage image, File selectedFile) {
		File output = selectedFile;
		if (!output.getName().toLowerCase(Locale.ROOT).endsWith(".png")) {
			output = new File(output.getPath() + ".png");
		}
		final File outputFile = output;
		Thread saver = new Thread(() -> {
			try {
				if (!ImageIO.write(image, "png", outputFile)) {
					throw new IOException("PNG writer is unavailable");
				}
			} catch (IOException error) {
				System.err.println("Could not save image to " + outputFile.getAbsolutePath());
				error.printStackTrace();
			}
		}, "loom-ui-image-save");
		saver.setDaemon(true);
		saver.start();
	}

}
