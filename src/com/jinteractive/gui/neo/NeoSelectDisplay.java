package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.OptionalDisplay;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;

public class NeoSelectDisplay extends Display implements ValuableDisplay, OptionalDisplay {
	private static final long serialVersionUID = 1L;
	private static final int CHEVRON = 10;
	String label;
	/** The selected option as currently shown. */
	private String text = "";
	public NeoOptionsDisplay options;
	public Color color = NeoTheme.PANEL_HOVER;
	public NeoSelectDisplay(Camera camera, Font font, String label, String... originalOptions) {
		super(camera.graphicsPanel, camera, new Box(0, 0, 1, 1));
		this.label = label;
		this.font = font;
		NeoSelectDisplay self = this;
		this.options = new NeoOptionsDisplay(camera, font, originalOptions) {
			@Override
			public void draw(Graphics2D g2d) {
				bounds.position.x = self.bounds.position.x + 2;
				bounds.position.y = self.bounds.getY() + self.bounds.getHeight() + 4;
				clipBounds = false;
				// TODO Auto-generated method stub
				//g2d.fillRect(-2, -8, self.bounds.getWidth(), 50);
				super.draw(g2d);
			}

			public void onMouseUp(Vector2D mouse, ButtonType button) {
				// Handle mouse up if needed
				if (isHovered()) {
					if (button == ButtonType.LEFT) {
						int index = getOptionIndexAt(getCamera().getWorldMouse());

						if (index != -1) {

							setSelectedIndex(index);
							setValue(this.options.get(index));
							if (callback != null) {
								callback.act( this.options.get(index));

							}
						}

					}
					visible = false;
				} else if (self.isHovered() == false) {
					visible = false;
				}
				
			}
			
			
		};
		this.options.setMaxVisibleRows(10);
		this.options.visible = false;
		this.options.callback = (option) -> {
			setValue(option);
		};
		setValue(options.getValue());
	}

	public void setOptions(NeoOptionsDisplay newOptions) {
		this.options = newOptions;
	}

	@Override
	public void draw(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		g2d.setFont(font);
		FontMetrics fm = g2d.getFontMetrics();
		int padding = NeoTheme.PADDING;
		int maxWidth = 0;
		for (String option : getOptions()) {
			maxWidth = Math.max(maxWidth, fm.stringWidth(option));
		}
		int width = maxWidth + padding * 3 + CHEVRON;
		int height = NeoTheme.CONTROL_HEIGHT;
		bounds.size.x = width;
		bounds.size.y = height;
		LabelBorder.apply(this, label);

		boolean active = isEnabled() && (isHovered() || (options != null && options.visible));
		g2d.setColor(isEnabled() ? color : NeoTheme.PANEL);
		g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);
		Stroke oldStroke = g2d.getStroke();
		g2d.setStroke(NeoTheme.BORDER_STROKE);
		g2d.setColor(active ? NeoTheme.ACCENT : NeoTheme.BORDER);
		g2d.drawRoundRect(1, 1, width - 2, height - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
		g2d.setStroke(oldStroke);

		g2d.setColor(isEnabled() ? NeoTheme.TEXT : NeoTheme.DIM);
		int baseline = (height - fm.getHeight()) / 2 + fm.getAscent();
		g2d.drawString(text, padding, baseline);

		// Chevron, flipped while the options are open.
		int cx = width - padding - CHEVRON / 2, cy = height / 2, half = CHEVRON / 2, rise = CHEVRON / 4;
		int dir = options != null && options.visible ? -1 : 1;
		g2d.setColor(active ? NeoTheme.ACCENT : NeoTheme.MUTED);
		g2d.fillPolygon(new int[] { cx - half, cx + half, cx }, new int[] { cy - rise * dir, cy - rise * dir, cy + rise * dir }, 3);
		g2d.setFont(saveFont);
	}

	@Override
	public void think(Float delta) {
		text = String.valueOf(getValue());
		clipBounds = false;
		if (isHovered() && options != null && isEnabled()) {
			hoverCursor = graphicsPanel.getHand();
		} else {
			hoverCursor = graphicsPanel.getCursor();

		}
	}

	@Override
	public void onFocus() {
		// TODO Auto-generated method stub

	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub

	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		if (isHovered() && button == ButtonType.LEFT) {
			if (options != null) {
				options.visible = true;
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub

	}

	@Override
	public Object getValue() {
		// TODO Auto-generated method stub
		return options.getValue();
	}

	@Override
	public void setValue(Object value) {
		// TODO Auto-generated method stub
		options.setValue(value.toString());

	}

	@Override
	public List<String> getOptions() {
		// TODO Auto-generated method stub
		return options.getOptions();
	}

	@Override
	public void setOptions(List<String> newOptions) {
		// TODO Auto-generated method stub
		options.setOptions(newOptions);
	}

}
