package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;

import com.jinteractive.gui.ImageGrid;
import com.jinteractive.main.ButtonType;
import com.loom.ImageDisplayFrame;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class UiImageGridNode extends BaseUINode {
    {
        nodeDescription = "Creates a grid of image thumbnails with configurable columns, cell dimensions, and spacing; retains originals for image interactions and supports replacing the image list through the value interface.";
    }


	public UiImageGridNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, ArrayList.class, "images", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "columns", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "cellWidth", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "cellHeight", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "spacing", IOState.INPUT, false));

		// Set default values
		getAttribute("columns").setValue(3);
		getAttribute("cellWidth").setValue(256);
		getAttribute("cellHeight").setValue(256);
		getAttribute("spacing").setValue(10);
	}

	public static BufferedImage resizeImage(BufferedImage originalImage, int maxWidth, int maxHeight) {
		if (originalImage == null)
			return null;

		int originalWidth = originalImage.getWidth();
		int originalHeight = originalImage.getHeight();

		// Calculate scaling factor to maintain aspect ratio
		double widthScale = (double) maxWidth / originalWidth;
		double heightScale = (double) maxHeight / originalHeight;
		double scale = Math.min(widthScale, heightScale);

		// Calculate new dimensions
		int newWidth = (int) Math.round(originalWidth * scale);
		int newHeight = (int) Math.round(originalHeight * scale);

		// Create new image with calculated dimensions
		BufferedImage resizedImage = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_ARGB);

		// Get graphics context and enable high-quality scaling
		Graphics2D g2d = resizedImage.createGraphics();
		g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		// Draw the original image scaled to new dimensions
		g2d.drawImage(originalImage, 0, 0, newWidth, newHeight, null);
		g2d.dispose();

		return resizedImage;
	}

	@Override
	public void execute() {
		try {
			// Get attribute values with defaults
			int columns = getAttribute("columns").getValue() instanceof Number
					? ((Number) getAttribute("columns").getValue()).intValue()
					: 3;
			int cellWidth = getAttribute("cellWidth").getValue() instanceof Number
					? ((Number) getAttribute("cellWidth").getValue()).intValue()
					: 256;
			int cellHeight = getAttribute("cellHeight").getValue() instanceof Number
					? ((Number) getAttribute("cellHeight").getValue()).intValue()
					: 256;
			int spacing = getAttribute("spacing").getValue() instanceof Number
					? ((Number) getAttribute("spacing").getValue()).intValue()
					: 10;

			ArrayList<BufferedImage> originalImages = new ArrayList<>();
			ArrayList<Object> resizedImages = new ArrayList<>();

			// Get and process images
			if (getAttribute("images").getValue() instanceof ArrayList<?>) {
				ArrayList<?> inputImages = (ArrayList<?>) getAttribute("images").getValue();
				for (Object obj : inputImages) {
					if (obj instanceof BufferedImage) {
						BufferedImage img = (BufferedImage) obj;
						originalImages.add(img);
						resizedImages.add(resizeImage(img, cellWidth, cellHeight));
					}
				}
			}
			final ArrayList<BufferedImage> originals = new ArrayList<>(originalImages);
			ImageGrid imageGrid = new ImageGrid(getGraphicsPanel(), getCamera(), getCamera(), columns, cellWidth,
					cellHeight, spacing) {

				

				@Override
				public void tick(float delta) {
					super.tick(delta);
					hoverCursor = graphicsPanel.getHand();
				}

				@Override
				public void setValue(Object value) {
					if (value instanceof ArrayList<?>) {
						ArrayList<?> inputImages = (ArrayList<?>) value;
						originals.clear();
						ArrayList<Object> resized = new ArrayList<>();

						for (Object obj : inputImages) {
							if (obj instanceof BufferedImage) {
								BufferedImage img = (BufferedImage) obj;
								originals.add(img);
								resized.add(resizeImage(img, cellWidth, cellHeight));
							}
						}
						setImages(resized);
					}
				}
			};
			getGraph().createdDisplays.add(imageGrid);
			imageGrid.setOnClick((index, button) -> {
				if (button == ButtonType.LEFT) {
					
					 if (index >= 0 && index < originals.size() && button == ButtonType.LEFT) {
						 BufferedImage image = imageGrid.getImage(index);
	                        BufferedImage originalImage = originals.get(index);
	                        if (originalImage != null) {
	                            new ImageDisplayFrame(originalImage);
	                            
	                        }
	                    }
				}
			});
			// Set initial images
			imageGrid.setImages(resizedImages);

			setUIOutput(imageGrid);
			super.execute();

		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}