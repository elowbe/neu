package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Area;
import java.awt.geom.RoundRectangle2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

public class NeoLabelDisplay extends Display implements ValuableDisplay {
	private String text;
	private int maxLength;
	private int wrapWidth;
	private int fixedWidth = 0; // 0 means auto-width, > 0 means fixed pixel width
	private String alignment = "left"; // "left", "center", "right"
	public Color color = NeoTheme.TEXT;
	public Color backgroundColor = NeoTheme.BACKGROUND;

	public NeoLabelDisplay(Camera camera, Font font, String text, int maxLength, int wrapWidth) {
		super(camera.graphicsPanel, camera, new Box());
		this.text = text;
		this.maxLength = maxLength;
		this.wrapWidth = wrapWidth;
		this.font = font;
	}

	public NeoLabelDisplay(Camera camera, Font font, String text, int maxLength, int wrapWidth, int fixedWidth, String alignment) {
		super(camera.graphicsPanel, camera, new Box());
		this.text = text;
		this.maxLength = maxLength;
		this.wrapWidth = wrapWidth;
		this.fixedWidth = fixedWidth;
		this.alignment = alignment != null ? alignment.toLowerCase() : "left";
		this.font = font;
	}

	@Override
	public void draw(Graphics2D g2d) {
		Font savedFont = g2d.getFont();
		g2d.setFont(font);
		g2d.setColor(color);
		Box textBox = drawMultilineString(g2d, text, 0, 0, maxLength, wrapWidth, fixedWidth, alignment);
		bounds.size.x = textBox.size.x;
		bounds.size.y = textBox.size.y;

		g2d.setFont(savedFont);
	}

	public Box drawMultilineString(Graphics2D g2d, String text, int x, int y, int maxLength, int wrapWidth) {
		return drawMultilineString(g2d, text, x, y, maxLength, wrapWidth, 0, "left");
	}

	public Box drawMultilineString(Graphics2D g2d, String text, int x, int y, int maxLength, int wrapWidth, int fixedWidth, String alignment) {
		g2d.setColor(backgroundColor);
		
		// Calculate text dimensions
		FontMetrics fm = g2d.getFontMetrics();
		int lineHeight = fm.getHeight() / 2;
		int padding = 5;
		String processedText = text;
		if (maxLength > 0 && processedText != null && processedText.length() > maxLength) {
			int cutoff = Math.max(0, maxLength - 3);
			processedText = processedText.substring(0, Math.min(cutoff, processedText.length())) + "...";
		}
		
		// Normalize alignment
		String align = (alignment != null ? alignment.toLowerCase() : "left");
		if (!align.equals("left") && !align.equals("center") && !align.equals("centre") && !align.equals("right")) {
			align = "left";
		}
		
		int totalHeight = lineHeight + padding * 2;
		int totalWidth;
		
		// Save original clip
		java.awt.Shape originalClip = g2d.getClip();
		
		if (wrapWidth > 0) {
			String wrappedText = processedText == null ? ""
					: (wrapWidth > 0 ? InputDisplay.wrap(processedText, wrapWidth) : processedText);
			String[] lines = wrappedText.split("\n");

			// Calculate max width from content
			int maxWidth = 0;
			for (String line : lines) {
				maxWidth = Math.max(maxWidth, fm.stringWidth(line));
			}

			// Use fixed width if specified, otherwise use content width
			if (fixedWidth > 0) {
				totalWidth = fixedWidth;
			} else {
				totalWidth = maxWidth;
			}

			totalHeight = lineHeight * lines.length + padding * 2;

			// Create rounded rectangle for background
			RoundRectangle2D rect = new RoundRectangle2D.Float(x, y, totalWidth, totalHeight, 15, 15);
			//g2d.fill(rect);

			// Set clipping region to prevent text overflow (intersect with existing clip)
			if (fixedWidth > 0) {
				RoundRectangle2D clipRect = new RoundRectangle2D.Float(x, y, totalWidth, totalHeight, 15, 15);
				Area clipArea = new Area(clipRect);
				
				// Intersect with existing clip if present
				if (originalClip != null) {
					Area existingClipArea = new Area(originalClip);
					clipArea.intersect(existingClipArea);
				}
				
				g2d.setClip(clipArea);
			}

			// Set text color
			g2d.setColor(color);

			// Draw each line of text with alignment and clipping
			int currentY = y + padding / 2 + fm.getAscent();
			int availableWidth = fixedWidth > 0 ? (totalWidth) : Integer.MAX_VALUE;
			
			for (String line : lines) {
				int textX = x; // Default left alignment
				int lineWidth = fm.stringWidth(line);
				
				// Truncate line if it exceeds available width
				String displayLine = line;
				if (fixedWidth > 0 && lineWidth > availableWidth) {
					displayLine = truncateToFit(fm, line, availableWidth);
					lineWidth = fm.stringWidth(displayLine);
				}
				
				if (fixedWidth > 0) {
					// Calculate x position based on alignment
					if (align.equals("center") || align.equals("centre")) {
						textX = x + (availableWidth - lineWidth) / 2;
					} else if (align.equals("right")) {
						textX = x + totalWidth - lineWidth;
					}
					// else: left alignment (already set)
				}
				
				g2d.drawString(displayLine, textX, currentY);
				currentY += lineHeight;
			}

		} else {
			// Single line mode
			int textWidth = fm.stringWidth(processedText);
			
			// Use fixed width if specified, otherwise use content width
			if (fixedWidth > 0) {
				totalWidth = fixedWidth;
			} else {
				totalWidth = textWidth ;
			}

			RoundRectangle2D rect = new RoundRectangle2D.Float(x, y, totalWidth, totalHeight, 15, 15);
			g2d.fill(rect);
			
			// Set clipping region to prevent text overflow (intersect with existing clip)
			if (fixedWidth > 0) {
				RoundRectangle2D clipRect = new RoundRectangle2D.Float(x, y, totalWidth, totalHeight, 15, 15);
				Area clipArea = new Area(clipRect);
				
				// Intersect with existing clip if present
				if (originalClip != null) {
					Area existingClipArea = new Area(originalClip);
					clipArea.intersect(existingClipArea);
				}
				
				g2d.setClip(clipArea);
			}
			
			// Set text color
			g2d.setColor(color);

			// Truncate text if it exceeds available width
			int availableWidth = fixedWidth > 0 ? (totalWidth ) : Integer.MAX_VALUE;
			String displayText = processedText;
			if (fixedWidth > 0 && textWidth > availableWidth) {
				displayText = truncateToFit(fm, processedText, availableWidth);
				textWidth = fm.stringWidth(displayText);
			}

			// Calculate x position based on alignment
			int textX = x; // Default left alignment
			if (fixedWidth > 0) {
				if (align.equals("center") || align.equals("centre")) {
					textX = x + (availableWidth - textWidth) / 2;
				} else if (align.equals("right")) {
					textX = x + totalWidth  - textWidth;
				}
				// else: left alignment (already set)
			}

			g2d.drawString(displayText, textX, y + padding / 2 + fm.getAscent());
		}
		
		// Restore original clip
		g2d.setClip(originalClip);
		
		return new Box(0, 0, totalWidth, totalHeight);
	}
	
	/**
	 * Helper method to truncate a string to fit within the given pixel width
	 */
	private String truncateToFit(FontMetrics fm, String text, int maxWidth) {
		if (text == null || text.isEmpty()) {
			return text;
		}
		
		int textWidth = fm.stringWidth(text);
		if (textWidth <= maxWidth) {
			return text;
		}
		
		// Binary search for optimal truncation point
		int low = 0;
		int high = text.length();
		String bestFit = text;
		
		while (low <= high) {
			int mid = (low + high) / 2;
			String candidate = text.substring(0, mid);
			int candidateWidth = fm.stringWidth(candidate);
			
			if (candidateWidth <= maxWidth) {
				bestFit = candidate;
				low = mid + 1;
			} else {
				high = mid - 1;
			}
		}
		
		return bestFit;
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

	@Override
	public Object getValue() {
		// TODO Auto-generated method stub
		return text;
	}

	@Override
	public void setValue(Object value) {
		// TODO Auto-generated method stub
		text = value.toString();
	}

	// Getters and setters for width and alignment
	public int getFixedWidth() {
		return fixedWidth;
	}

	public void setFixedWidth(int fixedWidth) {
		this.fixedWidth = fixedWidth;
	}

	public String getAlignment() {
		return alignment;
	}

	public void setAlignment(String alignment) {
		if (alignment != null) {
			String align = alignment.toLowerCase();
			if (align.equals("left") || align.equals("center") || align.equals("centre") || align.equals("right")) {
				this.alignment = align;
			}
		}
	}
}
