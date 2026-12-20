package com.jinteractive.gui.neo;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class NeoImageDisplay extends Display {
    private BufferedImage image;
    private int displayWidth, displayHeight; // target display dimensions
    private int scaledWidth, scaledHeight; // scaled image dimensions
    private int offsetX, offsetY; // offset for centering

    public NeoImageDisplay(GraphicsPanel graphicsPanel, BufferedImage image, int displayWidth, int displayHeight) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box());
        
        this.image = image;
        this.displayWidth = displayWidth;
        this.displayHeight = displayHeight;
        
        // Set the bounds of the display to the target dimensions
        bounds.size.x = displayWidth;
        bounds.size.y = displayHeight;
        
        // Calculate layout for the initial image
        calculateImageLayout();
    }
    
    /**
     * Sets a new image and recalculates the layout
     */
    public void setImage(BufferedImage image) {
        this.image = image;
        calculateImageLayout();
    }
    
    /**
     * Calculates the scaling and positioning for the current image
     */
    private void calculateImageLayout() {
        // Only calculate scaling if image is not null
        if (image != null) {
            // Calculate the scaling factor to fit within the display bounds while preserving aspect ratio
            double scaleX = (double) displayWidth / image.getWidth();
            double scaleY = (double) displayHeight / image.getHeight();
            double scaleFactor = Math.min(scaleX, scaleY);

            // Calculate the scaled dimensions
            this.scaledWidth = (int) (image.getWidth() * scaleFactor);
            this.scaledHeight = (int) (image.getHeight() * scaleFactor);
            
            // Calculate offsets to center the image
            this.offsetX = (displayWidth - scaledWidth) / 2;
            this.offsetY = (displayHeight - scaledHeight) / 2;
        } else {
            // Default values for null image
            this.scaledWidth = 0;
            this.scaledHeight = 0;
            this.offsetX = 0;
            this.offsetY = 0;
        }
    }

    @Override
    public void draw(Graphics2D g2d) {
    	elevation = 10;
        Graphics2D g2dCopy = (Graphics2D) g2d.create();
        
        // Only draw if image is not null
        if (image != null) {
            // Enable smoother rendering
            g2dCopy.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            // Draw the image centered within the display bounds
            g2dCopy.drawImage(image, offsetX, offsetY, scaledWidth, scaledHeight, null);
        }

        g2dCopy.dispose();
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
    	if(isHovered()) {
    		Vector2D trueMouse = getCamera().getWorldMouse().sub(bounds.position);// this is the true mouse position on this display
    		
    	}
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        // Handle scrolling if needed
    }

    @Override
    public boolean onScreen() {
        return true;
    }
}