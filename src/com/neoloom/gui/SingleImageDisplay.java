package com.neoloom.gui;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class SingleImageDisplay extends Display {
    private BufferedImage image;
    private int ww, hh; // scaled width and height

    public SingleImageDisplay(GraphicsPanel graphicsPanel, BufferedImage image) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box());
        
        if (image == null) {
            throw new IllegalArgumentException("Image must be non-null");
        }

        this.image = image;
        
        // Calculate the scaling factor to fit within 1500x1500
        double scaleFactor = .666;
        if (image.getWidth() > 1500 || image.getHeight() > 1500) {
            scaleFactor = Math.min(1500.0 / image.getWidth(), 1500.0 / image.getHeight());
        }

        // Calculate the final dimensions
        this.ww = (int) (image.getWidth() * scaleFactor);
        this.hh = (int) (image.getHeight() * scaleFactor);
        
        // Set the bounds of the display
        bounds.size.x = ww;
        bounds.size.y = hh;
    }

    @Override
    public void draw(Graphics2D g2d) {
        Graphics2D g2dCopy = (Graphics2D) g2d.create();
      
        // Enable smoother rendering
        g2dCopy.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);

        // Draw the image
        g2dCopy.drawImage(image, 0, 0, ww, hh, null);

        g2dCopy.dispose();
//        bounds.size.x = ww;
//        bounds.size.y = hh;
    }

    @Override
    public void think(Float delta) {
        // Update logic if needed
    }

    @Override
    public void onFocus() {
        // Handle focus if needed
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        // Handle mouse down if needed
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        // Handle mouse up if needed
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        // Handle scrolling if needed
    }

    @Override
    public boolean onScreen() {
        return true;
    }public int getWidth() {
		return ww;
	}

	public int getHeight() {
		return hh;
	}
}