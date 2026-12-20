package com.jinteractive.gui.neo;

import java.awt.Font;
import java.awt.Graphics2D;

import com.jinteractive.gui.Callback;
import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.Row.Alignment;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.gui.borders.WindowBorder;
import com.jinteractive.gui.callbacks.DialogCallback;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;

public class NeoDialogDisplay extends Column {
	public DialogCallback callback;
	Row headerRow, footerRow;
	Column optionsRow;
	Column contentColumn;
	String title;
	public boolean destroyOnClose = false;

	public NeoDialogDisplay(GraphicsPanel panel, String title, String... options) {
		super(panel, panel.getCamera(2));
		font = Fonts.FONT_SMALL;
		WindowBorder border = new WindowBorder("outline", title, this, Colors.black, true, 1, 5, 5);
		border.closeCallback = new Callback() {

			@Override
			public void action() {
				if (destroyOnClose) {
					destroy();
				} else {
					hide();
				}

			}

		};
		border.hide = true;
		border.font = Fonts.FONT_BOLD;
		setBorder(border);
		add(SpaceDisplay.create(this, 1, 15));
		optionsRow = new Column(panel, getCamera());
		optionsRow.maximumHeight = 400;
		this.title = title;
		headerRow = new Row(panel, getCamera());
		headerRow.alignment = Alignment.CENTER;
		footerRow = new Row(panel, getCamera());
		footerRow.alignment = Alignment.CENTER;
		for (int i = 0; i < options.length; i++) {
			NeoButtonDisplay optionBtn = new NeoButtonDisplay(getCamera(), Fonts.FONT_SMALL, options[i]);
			optionBtn.callback = () -> {
				if (callback != null) {
					callback.act(optionBtn.label);
				}
			};
			Row row = Row.wrap(optionBtn);
			row.alignment = Alignment.CENTER;
			optionsRow.add(row);
		}
		elevation = -1;
		contentColumn = new Column(panel, getCamera());
		contentColumn.scrollable = true;
		contentColumn.maximumHeight = 900;
		contentColumn.minimumHeight = 500;

		add(headerRow);
		add(contentColumn);
		add(footerRow);
		add(optionsRow);
		add(SpaceDisplay.create(this, 1, 10));
		hide();
		spacing = 10;
		movable = false;
	}

	@Override
	public boolean onScreen() {
		// TODO Auto-generated method stub
		return true;
	}

	boolean showing;

	public void hide() {
		showing = false;
		bounds.position.x = -1000000;
		bounds.position.y = -1000000;
	}

	public void show() {
		bounds.position.x = -bounds.size.x / 2;
		bounds.position.y = -bounds.size.y / 2;
		showing = true;
	}

	@Override
	public void paint(Graphics2D g2d) {
		// TODO Auto-generated method stub
		if (showing) {
			bounds.position.x = -bounds.size.x / 2;
			bounds.position.y = -bounds.size.y / 2;
		} else {
			bounds.position.x = -1000000;
			bounds.position.y = -1000000;
		}
		super.paint(g2d);
	}

	public void draw(Graphics2D g2d) {
		// elevation =1;
		for (Display child : children) {
			child.font = font;
		}

		clipBounds = false;
		optionsRow.clipBounds = false;
		contentColumn.clipBounds = false;

		Font saveFont = g2d.getFont();
		try {
			// Calculate the width and height of the options display

			g2d.setFont(font);

			// Draw background
			g2d.setColor(Colors.black);
			// g2d.fillRect(0, -2, (int) bounds.getWidth(), (int) bounds.getHeight() / 2);
			// g2d.drawRect(0, -2, (int) bounds.getWidth(), (int) bounds.getHeight() / 2);
			// g2d.fillRoundRect(0, 0, (int) bounds.getWidth(), (int) bounds.getHeight(), 8,
			// 8);

			// Draw border
			g2d.setColor(Colors.black);
			// g2d.drawRoundRect(0, 0, (int) bounds.getWidth(), (int) bounds.getHeight(), 8,
			// 8);

			// Draw options
			if (title != null && title.length() > 0) {
				String title = "   " + this.title.toUpperCase() + "   ";
				int titleWidth = g2d.getFontMetrics().stringWidth(title);
				int titleHeight = g2d.getFontMetrics().getHeight();
				g2d.setColor(Colors.black);
				// g2d.fillRoundRect(0, -titleHeight / 2 - 10, titleWidth, titleHeight * 2, 8,
				// 8);
				// g2d.drawRoundRect(0, -titleHeight / 2 - 10, titleWidth, titleHeight * 2, 8,
				// 8);
				g2d.setColor(Colors.white);
				// g2d.drawString(title, 0, 0);
			}
		} finally {
			g2d.setFont(saveFont);
		}
		super.draw(g2d);
	}

	public void addContentChild(Display child) {
		contentColumn.add(child);
		child.font = font;
	}

	public void addHeaderChild(Display child) {
		headerRow.add(child);
		child.font = font;
	}

	public void addFooterChild(Display child) {
		footerRow.add(child);
		child.font = font;
	}
}
