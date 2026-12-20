package com.neoloom.gui;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.RoundRectangle2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

public class NeoLabelDisplay extends Display {
	private String text;
	private int maxLength;
	private int wrapWidth;
	public Color backgroundColor = Colors.black;
	public int left;
	public NeoLabelDisplay(GraphicsPanel graphicsPanel, String text, int maxLength, int wrapWidth) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());
		this.text = text;
		this.maxLength = maxLength;
		this.wrapWidth = wrapWidth;
		font = Neu.font_large;
	}

	@Override
	public void draw(Graphics2D g2d) {
		Font savedFont = g2d.getFont();
		g2d.setFont(font);

		Box textBox = drawMultilineString(g2d, text, 0, 0, maxLength, wrapWidth);
		bounds.size.x = textBox.size.x;
		bounds.size.y = textBox.size.y;

		g2d.setFont(savedFont);
	}


	public Box drawMultilineString(Graphics2D g2d, String text, int x, int y, int maxLength, int wrapWidth) {
		// Set colors and font
		g2d.setColor(backgroundColor);
		x += left;
		// Calculate text dimensions
		FontMetrics fm = g2d.getFontMetrics();
		int lineHeight = fm.getHeight() / 2 + 4;
		int padding = 10;

		// Truncate text if exceeding maxLength
		StringBuilder truncatedText = new StringBuilder();
		int currentLength = 0;
		for (char c : text.toCharArray()) {
			if (currentLength < maxLength) {
				truncatedText.append(c);
				currentLength++;
			} else {
				if (currentLength > maxLength - 3) {
					truncatedText.setLength(maxLength - 3);
				}
				truncatedText.append("...");
				break;
			}
		}

		// Apply word wrap to the truncated text
		String wrappedText = InputDisplay.wrap(truncatedText.toString(), wrapWidth);
		String[] lines = wrappedText.split("\n");

		// Calculate max width
		int maxWidth = 0;
		for (String line : lines) {
			maxWidth = Math.max(maxWidth, fm.stringWidth(line));
		}

		int totalHeight = lineHeight * lines.length + padding * 2;
		int totalWidth = maxWidth + padding * 2;

		// Create rounded rectangle for background
		RoundRectangle2D rect = new RoundRectangle2D.Float(x, y, totalWidth, totalHeight, 15, 15);
		g2d.fill(rect);

		// Set text color to white
		if (isEnabled()) {
			g2d.setColor(Color.WHITE);
		} else {
			g2d.setColor(Colors.darkgray);

		}
		// Draw each line of text
		int currentY = y + padding / 2 + fm.getAscent();
		for (String line : lines) {
			g2d.drawString(line, x + padding, currentY);
			currentY += lineHeight;
		}

		return new Box(0, 0, totalWidth, totalHeight);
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
	}

	// Getter and setter for text
	public String getText() {
		return text;
	}

	public void setText(String text) {
		this.text = text;
	}
}
