package com.neoloom.gui;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.BasicStroke;
import java.awt.RenderingHints;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

public class NeoStatusDisplay extends Display {
    private static final long serialVersionUID = 1L;
    private volatile String message;
    private volatile double progress;
    private double spinnerAngle;
    private volatile boolean isLoading;
    
    private static final int PADDING = 10;
    private static final int PROGRESS_HEIGHT = 4;
    private static final int SPINNER_SIZE = 16;
    private static final double SPINNER_SPEED = 5.0; // rotations per second

    public NeoStatusDisplay(GraphicsPanel graphicsPanel, String initialMessage) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
        font = Neu.font_small;
        this.message = initialMessage;
        this.progress = 0.0;
        this.spinnerAngle = 0.0;
        this.isLoading = false;
    }

    @Override
    public void draw(Graphics2D g2d) {
        // Enable antialiasing
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        
        // Save original font
        Font saveFont = g2d.getFont();
        g2d.setFont(font);
        
        // Calculate dimensions
        int messageWidth = g2d.getFontMetrics().stringWidth(message);
        int messageHeight = g2d.getFontMetrics().getHeight();
        int totalWidth = messageWidth + PADDING * 3 + SPINNER_SIZE;
        int totalHeight = Math.max(messageHeight, SPINNER_SIZE) + PADDING * 2;
        
        // Update bounds
        bounds.size.x = totalWidth;
        bounds.size.y = totalHeight;
        
        // Draw background
        g2d.setColor(Colors.black);
        g2d.fillRoundRect(0, 0, totalWidth, totalHeight, 8, 8);
        
        // Draw message
        g2d.setColor(Colors.white);
        g2d.drawString(message, PADDING, 
            PADDING + messageHeight - g2d.getFontMetrics().getDescent());
        
        // Draw progress bar
        int progressBarY = totalHeight - PADDING - PROGRESS_HEIGHT;
        g2d.setColor(Colors.gray);
        g2d.fillRoundRect(PADDING, progressBarY, 
            messageWidth, PROGRESS_HEIGHT, PROGRESS_HEIGHT, PROGRESS_HEIGHT);
        
        if (progress > 0) {
            g2d.setColor(Colors.white);
            g2d.fillRoundRect(PADDING, progressBarY,
                (int)(messageWidth * progress), PROGRESS_HEIGHT, 
                PROGRESS_HEIGHT, PROGRESS_HEIGHT);
        }
        
        // Draw spinner if loading
        if (isLoading) {
            int spinnerX = messageWidth + PADDING * 2;
            int spinnerY = PADDING + (totalHeight - PADDING * 2 - SPINNER_SIZE) / 2;
            
            g2d.setColor(Colors.white);
            g2d.setStroke(new BasicStroke(2.0f));
            
            // Draw spinner arc
            int startAngle = (int)(spinnerAngle * 360);
            g2d.drawArc(spinnerX, spinnerY, SPINNER_SIZE, SPINNER_SIZE, 
                startAngle, 270);
        }
        
        // Restore original font
        g2d.setFont(saveFont);
    }

    @Override
    public void think(Float delta) {
        if (isLoading) {
            // Update spinner rotation
            spinnerAngle += SPINNER_SPEED * delta;
            if (spinnerAngle >= 1.0) {
                spinnerAngle -= 1.0;
            }
        }
    }

    // Public methods to update state
    public void setMessage(String message) {
        this.message = message;
    }
    
    public void setProgress(double progress) {
        this.progress = Math.max(0.0, Math.min(1.0, progress));
    }
    
    public void setLoading(boolean loading) {
        this.isLoading = loading;
    }

    // Required overrides
    @Override
    public void onFocus() {}

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {}

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {}

    @Override
    public void onScroll(Vector2D mouse, int amount) {}
}
