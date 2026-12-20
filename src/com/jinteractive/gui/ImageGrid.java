package com.jinteractive.gui;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import org.json.JSONArray;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.neo.NeoTheme;

public class ImageGrid extends Display implements ValuableDisplay {
    private List<BufferedImage> images;
    private int columns;
    private int cellWidth;
    private int cellHeight;
    private int spacing;
    private BiConsumer<Integer, ButtonType> onClick;  // Callback for click events

    public ImageGrid(GraphicsPanel panel, Camera camera, Vector2D position, int columns, int cellWidth, int cellHeight, int spacing) {
        super(panel, camera, new Box(position, new Vector2D()));
        this.images = new ArrayList<>();
        this.columns = columns;
        this.cellWidth = cellWidth;
        this.cellHeight = cellHeight;
        this.spacing = spacing;
        updateBounds();
    }

    private void updateBounds() {
        int rows = (int) Math.ceil((double) images.size() / columns);
        bounds.size.x = columns * cellWidth + (columns - 1) * spacing;
        bounds.size.y = rows * cellHeight + (rows - 1) * spacing;
    }

    // Set click callback
    public void setOnClick(BiConsumer<Integer, ButtonType> callback) {
        this.onClick = callback;
    }

    // Get the image index at a specific position
    private int getImageIndexAt(Vector2D mousePos) {
        int col = (int) (mousePos.x / (cellWidth + spacing));
        int row = (int) (mousePos.y / (cellHeight + spacing));
        
        // Check if click is within spacing
        if (mousePos.x % (cellWidth + spacing) >= cellWidth ||
            mousePos.y % (cellHeight + spacing) >= cellHeight) {
            return -1;
        }
        
        int index = row * columns + col;
        return (index >= 0 && index < images.size()) ? index : -1;
    }

    @Override
    public void draw(Graphics2D g2d) {
        int row = 0;
        int col = 0;

		for (BufferedImage image : images) {
			int x = col * (cellWidth + spacing);
			int y = row * (cellHeight + spacing);
			g2d.setColor(NeoTheme.BACKGROUND);
			g2d.fillRoundRect(x, y, cellWidth, cellHeight, 12, 12);
			if (image != null) {
				// Scale image to fit cell while maintaining aspect ratio
                double scale = Math.min(
                    (double) cellWidth / image.getWidth(),
                    (double) cellHeight / image.getHeight()
                );

                int scaledWidth = (int) (image.getWidth() * scale);
                int scaledHeight = (int) (image.getHeight() * scale);

                // Center image in cell
                int xOffset = (cellWidth - scaledWidth) / 2;
                int yOffset = (cellHeight - scaledHeight) / 2;

				g2d.drawImage(image, x + xOffset, y + yOffset, scaledWidth, scaledHeight, null);
			}
			g2d.setColor(NeoTheme.BORDER);
			g2d.drawRoundRect(x, y, cellWidth - 1, cellHeight - 1, 12, 12);

            col++;
            if (col >= columns) {
                col = 0;
                row++;
            }
        }
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (onClick != null && isHovered()) {
            int index = getImageIndexAt(getCamera().getWorldMouse().sub(bounds.position));
            if (index != -1) {
                onClick.accept(index, button);
            }
        }
    }

    // Set images from ArrayList
    public void setImages(ArrayList<Object> imageList) {
        images.clear();
        for (Object item : imageList) {
            addImage(item);
        }
        updateBounds();
    }

    // Set images from array
    public void setImages(Object[] imageArray) {
        images.clear();
        for (Object item : imageArray) {
            addImage(item);
        }
        updateBounds();
    }

    // Set images from JSONArray
    public void setImages(JSONArray jsonArray) {
        images.clear();
        for (int i = 0; i < jsonArray.length(); i++) {
            addImage(jsonArray.get(i));
        }
        updateBounds();
    }

    // Helper method to add individual images
    private void addImage(Object item) {
        if (item instanceof BufferedImage) {
            images.add((BufferedImage) item);
        } else if (item instanceof String) {
            String data = (String) item;
            if (ImageDisplay.isBase64(data)) {
                BufferedImage img = ImageDisplay.convertImage(data);
                if (img != null) {
                    images.add(img);
                }
            }
        }
    }

    // Add a single image
    public void addImage(BufferedImage image) {
        images.add(image);
        updateBounds();
    }

    // Add a single image from base64 string
    public void addImage(String base64Image) {
        if (ImageDisplay.isBase64(base64Image)) {
            BufferedImage img = ImageDisplay.convertImage(base64Image);
            if (img != null) {
                images.add(img);
                updateBounds();
            }
        }
    }

    // Clear all images
    public void clearImages() {
        images.clear();
        updateBounds();
    }

    // Get image at index
    public BufferedImage getImage(int index) {
        if (index >= 0 && index < images.size()) {
            return images.get(index);
        }
        return null;
    }

    // Getters and setters for grid properties
    public void setColumns(int columns) {
        this.columns = columns;
        updateBounds();
    }

    public void setCellDimensions(int width, int height) {
        this.cellWidth = width;
        this.cellHeight = height;
        updateBounds();
    }

    public void setSpacing(int spacing) {
        this.spacing = spacing;
        updateBounds();
    }

    @Override
    public void think(Float delta) {
    }

    @Override
    public void onFocus() {
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
    }

    @Override
    public Object getValue() {
        return images;
    }

    @Override
    public void setValue(Object value) {
        if (value instanceof ArrayList<?>) {
            setImages((ArrayList<Object>) value);
        } else if (value instanceof Object[]) {
            setImages((Object[]) value);
        } else if (value instanceof JSONArray) {
            setImages((JSONArray) value);
        }
    }
}
