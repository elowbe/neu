package com.jinteractive.gui;

import java.awt.Color;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class CommandBar extends Column implements KeyListener {
	public class ShortcutDisplay extends OptionsDisplay {
		Shortcut[] shortcutsArr;

		public ShortcutDisplay(GraphicsPanel panel, Camera camera) {
			super(panel, camera, new Vector2D(), CommandBar.width, CommandBar.opts, new Shortcut[0]);
			// dynamic = true;
			canScroll = true;
			getBorder().thickness = 0;
			getBorder().color = Color.black;
		}

		@Override
		public void tick(float delta) {
			super.tick(delta);
			minimumColumns = commandInput.columns();
			setTables(minimumColumns, lines());
			getBorder().thickness = 0;
			getBorder().color = new Color(0, 0, 0, 0);
			for (int i = 0; i < shortcutsArr.length; i++) {
				colorRow(i - scroll, shortcutsArr[i].color.getRGB());
			}
			if (!showShortcuts) {
				hidden = true;
			} else {
				hidden = false;
			}
		}

		public void onSelect(int selectedRow, String line) {
			super.onSelect(selectedRow, line);
			try {
				shortcutsArr[selectedRow].act();
				hide();
			} catch (Exception e) {
				e.printStackTrace();
			}
		}

		public void setOptions(Object[] options) {
			if (options instanceof Shortcut[] == false)
				return;
			shortcutsArr = (Shortcut[]) options;
			super.setOptions(options);

		}
	}

	Column log;
	protected TextDisplay commandInput;
	protected ArrayList<Shortcut> shortcuts = new ArrayList<Shortcut>();
	protected ShortcutDisplay shortcutDisplay;
	public static int width = 50;
	public static int opts = 15;;
	public boolean showShortcuts = true;

	public CommandBar(GraphicsPanel graphicsPanel) {
		super(graphicsPanel, graphicsPanel.cameras.get(1));
		commandInput = new TextDisplay(graphicsPanel, graphicsPanel.cameras.get(1), "", new Vector2D(), width + 1, 1) {
			@Override
			public void type(char c) {
				shortcutDisplay.selectRow(0);
				super.type(c);
			}

		};
		// commandInput.setBorder(new Border("", commandInput, Colors.darkgray, true, 3,
		// 10, 15));

		commandInput.legalCharacters = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.\"\',;$ @/+-|&%!#*()[]{}:?><";
		log = new Column(graphicsPanel, getCamera());
		add(new SpaceDisplay(graphicsPanel, getCamera(), new Box(0, 0, 10, 20)));
		add(Row.wrap(commandInput));

		shortcutDisplay = new ShortcutDisplay(graphicsPanel, getCamera());
		add(Row.wrap(shortcutDisplay));
		visible = false;
		spacing = 30;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
		shortcutDisplay.selectRow(0);
		add(new SpaceDisplay(graphicsPanel, getCamera(), new Box(0, 0, 10, 5)));
		spacing = -1;
	}


	public void tick(float delta) {
		spacing = 0;
		Shortcut[] results = findShortcuts(commandInput.getText());
		shortcutDisplay.getBorder().set(10, 14);
		shortcutDisplay.getBorder().ignoreCornerRadius = false;
		// shortcutDisplay.hidden = ;
		commandInput.getBorder().setEnabled(true);
		if (results.length == 0) {
			shortcutDisplay.setOptions(results);
			shortcutDisplay.setText("");
		} else {
			shortcutDisplay.setOptions(results);
		}
		super.tick(delta);
		setPosition();
		// shortcutDisplay.getBorder().setEnabled(shortcutDisplay.options.length > 0);

	}
	
	public void setPosition() {
		bounds.position.x = -bounds.size.x / 2;
		bounds.position.y = -bounds.size.y / 2;
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		super.onMouseUp(mouse, button);
		if (button == ButtonType.LEFT) {
			if (!isHovered()) {
				hide();
			}
		}
	}

	public void show() {
		Runnable r = new Runnable() {
			@Override
			public void run() {
				try {
					Thread.sleep(100);
				} catch (InterruptedException e) {
					e.printStackTrace();
				}
				commandInput.takeFocus();
				commandInput.selectAll();
			}
		};
		new Thread(r).start();
		commandInput.takeFocus();
		commandInput.selectAll();
		visible = true;
	}

	public void destroy() {
		super.destroy();
		graphicsPanel.removeKeyListener(this);

	}

	public void hide() {
		visible = false;
	}

	public void addShortcut(Shortcut shortcut) {
		if (!shortcuts.contains(shortcut)) {
			shortcuts.add(shortcut);
		}
	}

	public void removeShortcut(Shortcut shortcut) {
		if (!shortcuts.contains(shortcut)) {
			shortcuts.remove(shortcut);
		}
	}

	public void clearShortcuts() {
		shortcuts.clear();
	}

	public Shortcut[] findShortcuts(String term) {
		ArrayList<Shortcut> results = new ArrayList<Shortcut>();
		for (Shortcut shortcut : shortcuts) {
			if (term.trim().length() > 0 && shortcut.getTitle().trim().startsWith("[")) {
				continue;
			}
			if (term.trim().length() == 0 || shortcut.getTitle().toLowerCase().contains(term.toLowerCase())) {
				results.add(shortcut);
			}
		}
		return (Shortcut[]) results.toArray(new Shortcut[results.size()]);
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (Display.getFocused() == null && ((e.getKeyCode() == KeyEvent.VK_BACK_QUOTE)
				|| (e.getKeyCode() == KeyEvent.VK_SPACE) && ((e.getModifiers() & KeyEvent.CTRL_MASK) != 0))) {
			show();
		}
		if (!visible)
			return;
		if ((e.getKeyCode() == KeyEvent.VK_ESCAPE)) {
			hide();
		}
		if (shortcutDisplay.hidden == false) {
			if ((e.getKeyCode() == KeyEvent.VK_UP)) {
				shortcutDisplay.selectRow(shortcutDisplay.getSelectedRow() - 1);
			}
			if ((e.getKeyCode() == KeyEvent.VK_DOWN)) {
				shortcutDisplay.selectRow(shortcutDisplay.getSelectedRow() + 1);
			}
			if ((e.getKeyCode() == KeyEvent.VK_ENTER)) {
				shortcutDisplay.onSelect(shortcutDisplay.getSelectedRow(), shortcutDisplay.getSelectedRowText());
			}
		}
	}

	@Override
	public void keyReleased(KeyEvent arg0) {
	}

	@Override
	public void keyTyped(KeyEvent arg0) {
	}

	public void sortShortcuts() {
		Collections.sort(shortcuts, new Comparator<Shortcut>() {
			@Override
			public int compare(Shortcut s1, Shortcut s2) {
				return s1.toString().compareToIgnoreCase(s2.toString());
			}
		});
		Arrays.sort(shortcutDisplay.options);
		shortcutDisplay.setOptions();
	}
}
