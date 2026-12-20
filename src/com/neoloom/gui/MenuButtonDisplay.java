package com.neoloom.gui;

import java.awt.Font;
import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

public class MenuButtonDisplay extends Display {
	private static final long serialVersionUID = 1L;
	MenuBarDisplay menuBar;
	protected String label;
	MenuButtonOptionsDisplay menuOptions;
	private float hover;
	private long lastFrameNanos;

	public MenuButtonDisplay(MenuBarDisplay menuBar, String label) {
		super(menuBar.graphicsPanel, menuBar.getCamera(), new Box(0, 0, 1, 1));
		this.label = label;
		this.menuBar = menuBar;
		font = Neu.font_small_bold;
		menuBar.add(this);
	}

	public void setMenuOptions(MenuButtonOptionsDisplay newOptions) {
		this.menuOptions = newOptions;
	}

	private javax.swing.JMenu nativeMenu;

	javax.swing.JMenu createNativeMenu() {
		nativeMenu = new javax.swing.JMenu(label);
		nativeMenu.setVisible(visible && !hidden);
		nativeMenu.addMenuListener(new javax.swing.event.MenuListener() {
			@Override
			public void menuSelected(javax.swing.event.MenuEvent event) {
				// Refresh options on opening, including tools added since startup.
				menuOptions.refreshOptions();
				populateNativeMenu();
			}

			@Override
			public void menuDeselected(javax.swing.event.MenuEvent event) { }

			@Override
			public void menuCanceled(javax.swing.event.MenuEvent event) { }
		});
		menuOptions.refreshOptions();
		populateNativeMenu();
		return nativeMenu;
	}

	private void populateNativeMenu() {
		nativeMenu.removeAll();
		for (String option : menuOptions.options) {
			if (option.isEmpty()) {
				nativeMenu.addSeparator();
			} else {
				javax.swing.JMenuItem item = new javax.swing.JMenuItem(option);
				item.addActionListener(event -> {
					if (menuOptions.callback != null) {
						menuOptions.callback.act(option);
					}
				});
				nativeMenu.add(item);
			}
		}
	}

	@Override
	public void setVisible(boolean visible) {
		super.setVisible(visible);
		if (nativeMenu != null) {
			javax.swing.SwingUtilities.invokeLater(() -> nativeMenu.setVisible(this.visible && !hidden));
		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		elevation = 2;
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;
		boolean open = menuOptions != null && menuOptions.visible;
		hover = NeuUI.damp(hover, (isHovered() && menuOptions != null) || open ? 1f : 0f, 22f, dt);

		Graphics2D g = (Graphics2D) g2d.create();
		try {
			NeuUI.hints(g);
			g.setFont(font);
			java.awt.FontMetrics metrics = g.getFontMetrics();
			int padding = 9;
			int width = metrics.stringWidth(label) + padding * 2;
			int height = metrics.getHeight() + 4;
			bounds.size.x = width;
			bounds.size.y = height;
			java.awt.Rectangle rect = new java.awt.Rectangle(0, 0, width, height);
			g.setColor(NeuUI.withAlpha(Color.white, 0.10f * hover));
			g.fill(NeuUI.round(rect, 12));
			Color base = menuOptions == null ? NeuUI.accent() : NeuUI.MUTED;
			g.setColor(NeuUI.mix(base, Color.white, hover));
			g.drawString(label, padding, NeuUI.baseline(metrics, height / 2f));
		} finally {
			g.dispose();
		}
	}

	@Override
	public void think(Float delta) {
		// TODO Auto-generated method stub
		if (isHovered() && menuOptions != null && isEnabled()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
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
			if (menuOptions != null) {
				menuOptions.visible = true;
				graphicsPanel.addDisplay(menuOptions);
				menuOptions.bounds.position.x = bounds.position.x;
				menuOptions.bounds.position.y = bounds.getY() + bounds.getHeight() + 1;
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub

	}

}
