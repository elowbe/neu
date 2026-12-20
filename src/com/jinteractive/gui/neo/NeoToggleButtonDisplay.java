package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.callbacks.ToggleCallback;

public class NeoToggleButtonDisplay extends Display implements MouseListener, ValuableDisplay {
    private static final long serialVersionUID = 1L;

    private String label;
    private boolean isToggled = false;
    public ToggleCallback callback;
    
    // Visual properties
    private static final BasicStroke STROKE = new BasicStroke(2);
    private static final Cursor HAND_CURSOR = new Cursor(Cursor.HAND_CURSOR);
    
    // Colors
	private static final Color ON_BACKGROUND = NeoTheme.ACCENT;
	private static final Color ON_BACKGROUND_HOVER = NeoTheme.ACCENT_HOVER;
	private static final Color OFF_BACKGROUND = NeoTheme.PANEL;
	private static final Color OFF_BACKGROUND_HOVER = NeoTheme.PANEL_HOVER;
	private static final Color KNOB_COLOR = NeoTheme.TEXT;
	private static final Color BORDER_COLOR = NeoTheme.BORDER;
	private static final Color BORDER_FOCUSED = NeoTheme.ACCENT;
	private static final Color LABEL_COLOR = NeoTheme.TEXT;
    
    // Animation
    private float knobPosition = 0f; // 0 = left (off), 1 = right (on)
    private float targetKnobPosition = 0f;
    private static final float ANIMATION_SPEED = 8f;
    
    // Dimensions
    private static final int TOGGLE_WIDTH = 48;
    private static final int TOGGLE_HEIGHT = 26;
    private static final int KNOB_SIZE = 18;
    private static final int KNOB_PADDING = 4;
    private static final int KNOB_ARC = 12;

    public NeoToggleButtonDisplay(GraphicsPanel graphicsPanel, String label) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
        this.label = label;
        graphicsPanel.addMouseListener(this);
        focusable = true;
        this.font = new Font("Segoe UI", Font.PLAIN, 12);
    }

    public NeoToggleButtonDisplay(GraphicsPanel graphicsPanel, String label, Font font) {
        this(graphicsPanel, label);
        this.font = font;
    }

    @Override
    public void draw(Graphics2D g2d) {
        Font saveFont = g2d.getFont();
        g2d.setFont(font);
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        bounds.size.x = TOGGLE_WIDTH;
        // Occupy a full control-height cell so the switch lines up with inputs and buttons in a Row.
        bounds.size.y = NeoTheme.CONTROL_HEIGHT;
        LabelBorder.apply(this, label);
        int toggleX = 0;
        int toggleY = (NeoTheme.CONTROL_HEIGHT - TOGGLE_HEIGHT) / 2;

        // Draw toggle background
        drawToggleBackground(g2d, toggleX, toggleY);
        
        // Draw toggle knob
        drawToggleKnob(g2d, toggleX, toggleY);
        
        // Draw border if focused
        if (isFocused() && isEnabled()) {
            drawFocusBorder(g2d, toggleX, toggleY);
        }

        g2d.setFont(saveFont);
    }

    private void drawToggleBackground(Graphics2D g2d, int x, int y) {
        Color bgColor;
        
        if (!isEnabled()) {
			bgColor = NeoTheme.PANEL;
        } else if (isToggled) {
            bgColor = isHovered() ? ON_BACKGROUND_HOVER : ON_BACKGROUND;
        } else {
            bgColor = isHovered() ? OFF_BACKGROUND_HOVER : OFF_BACKGROUND;
        }
        
        g2d.setColor(bgColor);
        g2d.fillRoundRect(x, y, TOGGLE_WIDTH, TOGGLE_HEIGHT, NeoTheme.RADIUS, NeoTheme.RADIUS);

        if (isEnabled()) {
            g2d.setColor(isHovered() ? BORDER_FOCUSED : BORDER_COLOR);
            Stroke oldStroke = g2d.getStroke();
            g2d.setStroke(NeoTheme.BORDER_STROKE);
            g2d.drawRoundRect(x + 1, y + 1, TOGGLE_WIDTH - 2, TOGGLE_HEIGHT - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
            g2d.setStroke(oldStroke);
        }
    }

    private void drawToggleKnob(Graphics2D g2d, int toggleX, int toggleY) {
        if (!isEnabled()) {
			g2d.setColor(NeoTheme.DIM);
        } else {
            g2d.setColor(KNOB_COLOR);
        }
        
        // Calculate knob position based on animation
        int knobX = toggleX + KNOB_PADDING + (int) (knobPosition * (TOGGLE_WIDTH - KNOB_SIZE - KNOB_PADDING * 2));
        int knobY = toggleY + KNOB_PADDING;
        
        // Draw knob shadow for depth
        if (isEnabled()) {
            g2d.setColor(new Color(0, 0, 0, 30));
            g2d.fillOval(knobX + 1, knobY + 1, KNOB_SIZE, KNOB_SIZE);
        }
        
        // Draw knob
		g2d.setColor(isEnabled() ? KNOB_COLOR : NeoTheme.DIM);
        g2d.fillRoundRect(knobX, knobY, KNOB_SIZE, KNOB_SIZE, KNOB_ARC, KNOB_ARC);
        
        // Draw knob highlight
        if (isEnabled()) {
            g2d.setColor(new Color(255, 255, 255, 40));
            g2d.fillRoundRect(knobX, knobY, KNOB_SIZE, KNOB_SIZE, KNOB_ARC, KNOB_ARC);
        }
    }

    private void drawFocusBorder(Graphics2D g2d, int toggleX, int toggleY) {
        g2d.setColor(BORDER_FOCUSED);
        Stroke oldStroke = g2d.getStroke();
        g2d.setStroke(STROKE);
        g2d.drawRoundRect(toggleX - 2, toggleY - 2, TOGGLE_WIDTH + 4, TOGGLE_HEIGHT + 4,
                          NeoTheme.RADIUS + 4, NeoTheme.RADIUS + 4);
        g2d.setStroke(oldStroke);
    }

    @Override
    public void think(Float delta) {
        // Animate knob position
        if (Math.abs(knobPosition - targetKnobPosition) > 0.01f) {
            float diff = targetKnobPosition - knobPosition;
            knobPosition += diff * ANIMATION_SPEED * delta;
            
            // Snap to target when close enough
            if (Math.abs(diff) < 0.01f) {
                knobPosition = targetKnobPosition;
            }
        }
        
        // Set hover cursor
        if (isHovered() && isEnabled()) {
            hoverCursor = HAND_CURSOR;
        }
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
            toggle();
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        // Not needed for toggle
    }

    @Override
    public void mouseClicked(MouseEvent e) {
        // Handled in onMouseDown
    }

    @Override
    public void mousePressed(MouseEvent e) {
        // Handled in onMouseDown
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        // Handled in onMouseUp
    }

    @Override
    public void mouseEntered(MouseEvent e) {
        // Handled by parent hover system
    }

    @Override
    public void mouseExited(MouseEvent e) {
        // Handled by parent hover system
    }

    public void toggle() {
        setToggled(!isToggled);
    }

    public void setToggled(boolean toggled) {
        if (this.isToggled != toggled) {
            this.isToggled = toggled;
            this.targetKnobPosition = toggled ? 1f : 0f;
            
            if (callback != null) {
                callback.onToggle(toggled);
            }
        }
    }

    public boolean isToggled() {
        return isToggled;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public void setCallback(ToggleCallback callback) {
        this.callback = callback;
    }

    @Override
    public Object getValue() {
        return isToggled;
    }

    @Override
    public void setValue(Object value) {
        if (value instanceof Boolean) {
            setToggled((Boolean) value);
        } else if (value instanceof String) {
            setToggled(Boolean.parseBoolean(value.toString()));
        }
    }

    @Override
    public void onFocus() {
        // Auto-generated method stub
    }

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub
		
	}
}
