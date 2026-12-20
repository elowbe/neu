package com.jinteractive.gui.borders;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.MonoDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.math.Vector2D;

public class TitledBorder extends Border {
	public boolean rightAlign;
	public Font font = Fonts.FONT_BOLD.deriveFont(24f);

	public TitledBorder(String label, String title, Display display, Color color, boolean enabled, float thickness,
			float top, float bot, float right, float left) {
		super(label, display, color, enabled, thickness, top, bot, right, left);
		setTitle(title);
		
	}

	public TitledBorder(String label, String title, Display display, Color color, boolean enabled, float thickness,
			float vertical, float horizontal) {
		this(label, title, display, color, enabled, thickness, vertical, vertical, horizontal, horizontal);
		setTitle(title);
	}

	public TitledBorder(String label, String title, Display display, Color color, boolean enabled, float thickness) {
		this(label, title, display, color, enabled, thickness, 0, 0, 0, 0);
		setTitle(title);
	}

	public void tick(float delta) {
	}
	public void drawOutlinedString(Graphics2D g2d, String text, int x, int y, Color textColor, Color outlineColor, float outlineWidth) {
	    // Save the original stroke and color
	    Stroke originalStroke = g2d.getStroke();
	    Color originalColor = g2d.getColor();
	    
	    // Get the current font's attributes
	    FontRenderContext frc = g2d.getFontRenderContext();
	    TextLayout tl = new TextLayout(text, g2d.getFont(), frc);
	    
	    // Create the outline shape
	    Shape outline = tl.getOutline(AffineTransform.getTranslateInstance(x, y));
	    
	    // Draw the outline
	    g2d.setColor(outlineColor);
	    g2d.setStroke(new BasicStroke(outlineWidth));
	    g2d.draw(outline);
	    
	    // Fill the text
	    g2d.setColor(textColor);
	    g2d.fill(outline);
	    
	    // Restore original graphics settings
	    g2d.setStroke(originalStroke);
	    g2d.setColor(originalColor);
	}
	public void drawLabel(Graphics2D g2d, String label, double x, double y) {

		Color savedColor = g2d.getColor();
		Font saveFont = g2d.getFont();
		try {
			g2d.setFont(Fonts.FONT.deriveFont(Font.BOLD));
			g2d.setColor(savedColor);
		
			
			TextRenderer.drawOutlinedString(g2d, label.toUpperCase(), (int) (x), (int) (y+5), savedColor, Colors.black, 2);
		} finally {
			g2d.setFont(saveFont);
		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		if (!isEnabled())
			return;
		CORNER_RADIUS = 16;
		if (title != null && title.trim().length() > 0) {

			g2d.setColor(color);
			int padding = 0;
			g2d.setStroke(getStroke());
			Box scaled = new Box(display.bounds.position, display.getBounds().size);

			scaled = new Box(display.bounds.position, display.getBounds().size.add(new Vector2D(0, top + bot)));

			int w = Math.max((int) (scaled.size.x - thickness * 2),
					(int) (MonoDisplay.getFullCellWidth() * title.length() - 14 + thickness) + 10 + padding);
//			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
//			g2d.drawRect((int) (display.bounds.position.x - left + thickness+1),
//					(int) (display.bounds.position.y  - top), (int) (w),
//					10);
//			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			FontMetrics fm = g2d.getFontMetrics();

			// Height is total height of font
			int height = fm.getHeight();
			if (drawBackground) {
				if (drawBackgroundBorder) {
					g2d.setColor(color);

					int border = 10;
					g2d.fillRoundRect((int) (display.bounds.position.x - left + thickness) - border,
							(int) (display.bounds.position.y - height - top) - border, (int) (w + border * 2),
							(int) (scaled.getHeight() +3), CORNER_RADIUS * 2, CORNER_RADIUS * 2);
				}
				g2d.setColor(color);
				int border = 10;
				border = 8;
				thickness = 6;
//				g2d.fillRoundRect((int) (display.bounds.position.x - left + thickness) - border,
//						(int) (display.bounds.position.y - height - top) - border, (int) (w + border * 2),
//						(int) (scaled.getHeight() - bot), CORNER_RADIUS, CORNER_RADIUS);
			}

//			g2d.fillRoundRect((int) (display.bounds.position.x - left + thickness),
//					(int) (display.bounds.position.y - MonoDisplay.getFullCellHeight() - top), (int) (w),
//					(int) (MonoDisplay.getFullCellHeight() * 1.5), CORNER_RADIUS, CORNER_RADIUS);
//			g2d.drawRoundRect((int) (display.bounds.position.x - left + thickness),
//					(int) (display.bounds.position.y - MonoDisplay.getFullCellHeight() - top), (int) (w),
//					(int) (MonoDisplay.getFullCellHeight() * 1.5), CORNER_RADIUS, CORNER_RADIUS);

			g2d.setColor(titleColor);

			drawLabel(g2d, title, (int) (padding / 2 + display.bounds.position.x - left + thickness + 2),
					(int) (display.bounds.position.y - top - g2d.getFontMetrics().getHeight()/3));

		}
		super.draw(g2d);

	}

	/** Draws only the plain Border outline and fill, without the title. */
	protected void drawOutline(Graphics2D g2d) {
		super.draw(g2d);
	}

	Color titleColor = Color.white;

	public void setTitleColor(int color) {
		titleColor = Colors.hex(color);
	}

	public void setTitleColor(Color color) {
		titleColor = color;
	}

	String title = "";

	public String getTitle() {
		return title;
	}

	public void setTitle(String title) {
		if (title == null)
			title = "";
		this.title = title.trim();
	}

	@Override
	public void destroy() {
		super.destroy();

	}

	public Box getBounds() {
		if (title == null || title.trim().length() == 0) {
			return super.getBounds();
		} else if (drawBackgroundBorder == false) {
			Box bounds = super.getBounds();
			int width = (int) (MonoDisplay.getFullCellWidth() * title.length() + right + left);
			Vector2D diff = new Vector2D(0, (int) (MonoDisplay.getFullCellHeight() + 10));
			bounds.size.x = Math.max(width, bounds.size.x);
			return new Box(bounds.position, bounds.size.add(diff));
		} else {
			Box bounds = super.getBounds();
			int width = (int) (MonoDisplay.getFullCellWidth() * title.length() + right + left);
			Vector2D diff = new Vector2D(0, (int) (MonoDisplay.getFullCellHeight() * 2) - bot);
			bounds.size.x = Math.max(width, bounds.size.x);
			return new Box(bounds.position.sub(diff), bounds.size.add(diff));
		}
	}

	@Override
	public void set(float top, float bot, float right, float left) {
		super.set(top, bot, right, left);
	}

	@Override
	public void setEnabled(boolean enabled) {
		super.setEnabled(enabled);
	}

	@Override
	public void onMouseUp(ButtonType button) {
		super.onMouseUp(button);
	}

	public Color getTitleColor() {
		// TODO Auto-generated method stub
		return titleColor;
	}
}
