package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.SliderDisplay;
import com.jinteractive.gui.borders.Border;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class NeoProgressBarDisplay extends SliderDisplay {
    private static final long serialVersionUID = 1L;
    private double targetValue;
    private double animationOffset;
    private Color progressColor;
    private boolean showAnimation;

    public NeoProgressBarDisplay(GraphicsPanel panel, Camera camera, Box bounds, float value) {
        super(panel, camera, bounds, value);
        this.targetValue = value;
        this.animationOffset = 0;
		this.progressColor = NeoTheme.ACCENT;
        this.showAnimation = true;
        
        // Make non-interactive
        this.selectable = false;
        this.seek = false;
        this.hoverable = false;
        
        // Set default styling
		this.background = NeoTheme.BACKGROUND;
		this.borderColor = NeoTheme.BORDER;
        this.isBar = true;
        this.rounded = true;
    }

    @Override
    public void draw(Graphics2D g2d) {
        // Draw background
        g2d.setColor(background);
        int radius = Border.CORNER_RADIUS / 2;
        g2d.fillRoundRect(0, 0, bounds.getWidth(), bounds.getHeight(), NeoTheme.RADIUS, NeoTheme.RADIUS);

        // Calculate animated progress width
        int progressWidth = (int)(value * (bounds.size.x - 8));
        int progressHeight = bounds.getHeight() - 8;
        
        // Create gradient effect
        GradientPaint gradient = new GradientPaint(
            0, 0, 
            progressColor, 
            progressWidth, 0,
            progressColor.brighter()
        );
        g2d.setPaint(gradient);

        // Draw main progress bar
        g2d.fillRoundRect(4, 4, progressWidth, progressHeight, radius, radius);

        // Draw animated highlight
        if (showAnimation) {
            animationOffset = (animationOffset + 0.02) % 1.0;
            int highlightPos = (int)(animationOffset * bounds.size.x);
            
            Color highlight = new Color(255, 255, 255, 40);
            g2d.setColor(highlight);
            
            int highlightWidth = 20;
            g2d.fillRoundRect(
                highlightPos - highlightWidth/2, 4,
                highlightWidth, progressHeight,
                radius, radius
            );
        }

        // Draw border
        java.awt.Stroke oldStroke = g2d.getStroke();
        g2d.setStroke(NeoTheme.BORDER_STROKE);
        g2d.setColor(borderColor);
        g2d.drawRoundRect(1, 1, bounds.getWidth() - 2, bounds.getHeight() - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
        g2d.setStroke(oldStroke);

        // Animate value changes
        if (Math.abs(targetValue - value) > 0.001) {
            value += (targetValue - value) * 0.1;
        }
    }

    @Override
    public void setValue(double newVal) {
        this.targetValue = Math.max(0, Math.min(1, newVal));
    }

    @Override
    public void setValue(Object value) {
        if (value instanceof Number) {
            this.targetValue = Math.max(0, Math.min(1, ((Number)value).doubleValue()));
        }
    }

    public void setProgressColor(Color color) {
        this.progressColor = color;
    }

    public void setShowAnimation(boolean show) {
        this.showAnimation = show;
    }

    // Override interaction methods to disable them
    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {}

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {}

    @Override
    public void onScroll(Vector2D mouse, int amount) {}
}
