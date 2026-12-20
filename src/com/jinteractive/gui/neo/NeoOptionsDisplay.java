package com.jinteractive.gui.neo;

import java.awt.Font;
import java.awt.Graphics2D;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.OptionalDisplay;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Env;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.callbacks.OptionalCallback;

public class NeoOptionsDisplay extends Display implements ValuableDisplay, OptionalDisplay {
	public OptionalCallback callback;
	protected List<String> options;
	private int selectedIndex = 0;
	private int padding = 5;
	private int optionHeight = 25;
	int initiated;
	private int maxVisibleRows = Integer.MAX_VALUE; // Default to showing all rows
	private int scrollOffset = 0; // Current scroll position
	private int scrollbarWidth = 8;
	String directoryPath;

	public NeoOptionsDisplay(Camera camera, Font font, String[] options) {
		super(camera.graphicsPanel, camera, new Box());
		this.font = font;

		this.setOptions(Arrays.asList(options));

		// Calculate the width and height of the options display
		int maxWidth = 0;
		for (String option : options) {
			int width = graphicsPanel.getFontMetrics(font).stringWidth(option) + padding * 2;
			if (width > maxWidth) {
				maxWidth = width;
			}
		}
	}

	public void setMaxVisibleRows(int maxRows) {
		this.maxVisibleRows = maxRows;
		// Adjust scroll offset if needed
		int maxOffset = Math.max(0, getOptions().size() - maxVisibleRows);
		scrollOffset = Math.min(scrollOffset, maxOffset);
	}

	public void draw(Graphics2D g2d) {

		padding = 22;
		Font saveFont = g2d.getFont();
		int hovered = getOptionIndexAt(getCamera().getWorldMouse());
		try {
			// Calculate the width and height of the options display
			int maxWidth = 0;
			g2d.setFont(font);
			for (String option : getOptions()) {
				int width = g2d.getFontMetrics().stringWidth(option) + padding * 2;
				if (width > maxWidth) {
					maxWidth = width;
				}
			}

			// Set bounds size based on maxVisibleRows
			bounds.size.x = maxWidth + scrollbarWidth; // Add space for scrollbar
			int visibleRows = Math.min(maxVisibleRows, getOptions().size());
			bounds.size.y = visibleRows * optionHeight;

			// Draw background
			g2d.setColor(NeoTheme.PANEL);
			g2d.fillRect(0, -2, (int) bounds.getWidth(), (int) bounds.getHeight() / 2);
			g2d.fillRoundRect(0, 0, (int) bounds.getWidth(), (int) bounds.getHeight(), 8, 8);
			g2d.setColor(NeoTheme.BORDER);
			g2d.drawRoundRect(0, 0, (int) bounds.getWidth(), (int) bounds.getHeight(), 8, 8);
//			// Draw border
//			g2d.setColor(Colors.black);
//			g2d.drawRoundRect(0, 0, (int) bounds.getWidth(), (int) bounds.getHeight(), 8, 8);
			elevation = 1;
			// Calculate visible range
			int startIndex = scrollOffset;
			int endIndex = Math.min(startIndex + visibleRows, getOptions().size());
			hoverCursor = graphicsPanel.getHand();
			// Draw visible options
			for (int i = startIndex; i < endIndex; i++) {
				int y = (i - startIndex) * optionHeight;
				if (i == getSelectedIndex() || hovered == i) {
					g2d.setColor(i == getSelectedIndex() ? NeoTheme.ACCENT : NeoTheme.PANEL_HOVER);
					g2d.fillRoundRect(-2, y + 2, (int) bounds.getWidth() - scrollbarWidth + 12, optionHeight, 0, 0);
					g2d.setColor(i == getSelectedIndex() ? NeoTheme.BACKGROUND : NeoTheme.TEXT);
					g2d.drawString(getOptions().get(i), padding,
							y + optionHeight - g2d.getFontMetrics().getDescent() + 4);
				} else {
					g2d.setColor(NeoTheme.TEXT);
					g2d.drawString(getOptions().get(i), padding,
							y + optionHeight - g2d.getFontMetrics().getDescent() + 4);
				}
			}

			// Draw scrollbar if needed
			if (getOptions().size() > maxVisibleRows) {
				int scrollbarHeight = (int) (((float) visibleRows / getOptions().size()) * bounds.getHeight());
				int scrollbarY = (int) (((float) scrollOffset / (getOptions().size() - visibleRows))
						* (bounds.getHeight() - scrollbarHeight));

				// Draw scrollbar background
				g2d.setColor(NeoTheme.BORDER);
				g2d.fillRect(0, 0, scrollbarWidth, (int) bounds.getHeight());
				g2d.drawRect(0, 0, scrollbarWidth, (int) bounds.getHeight());
				// Draw scrollbar handle
				g2d.setColor(NeoTheme.MUTED);
				g2d.fillRoundRect(1, scrollbarY, scrollbarWidth - 2, scrollbarHeight, 4, 4);
			}
		} finally {
			g2d.setFont(saveFont);
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (isHovered() && getOptions().size() > maxVisibleRows) {
			// Scroll up or down based on amount
			scrollOffset = Math.max(0, Math.min(getOptions().size() - maxVisibleRows, scrollOffset + (-amount)));
		}
	}

	protected int getOptionIndexAt(Vector2D mouse) {
		Vector2D trueMouse = getCamera().getWorldMouse();
		if (bounds.contains(trueMouse) && trueMouse.x < bounds.getX() + bounds.getWidth() - scrollbarWidth) {
			int relativeY = (int) (trueMouse.y - bounds.getY());
			int index = relativeY / optionHeight + scrollOffset;
			return (index >= 0 && index < options.size()) ? index : -1;
		}
		return -1;
	}

	float refreshTimer;

	public void think(Float delta) {
		// Update logic if needed

		int hovered = getOptionIndexAt(getCamera().getWorldMouse());
		try {
			if (getOptions().get(hovered) != null && getOptions().get(hovered).trim().length() > 0) {
				graphicsPanel.setCustomCursor(graphicsPanel.getHand());
			}
		} catch (Exception e) {

		}
		refreshTimer += delta;
		if (refreshTimer > 5) {
			refreshTimer = 0;
			if (directoryPath != null) {
				File dir = new File(directoryPath);
				if (dir.exists()) {
					String oldValue = (String) getValue();
					try {
						setOptions(Arrays.asList(new String[] { directoryPath }));
					} catch (Exception e) {
						e.printStackTrace();
					} finally {
						setValue(oldValue);
					}
				}
			}
		}

	}

	@Override
	public void onFocus() {
		// Handle focus if needed
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// Handle mouse up if needed
		if (isHovered()) {

			if (button == ButtonType.LEFT) {
				int index = getOptionIndexAt(getCamera().getWorldMouse());
				if (index != -1) {
					setSelectedIndex(index);
					if (callback != null) {
						callback.act(getOptions().get(index));
					}
				}

			}
		}

	}

//	@Override
//	public void onScroll(Vector2D mouse, int amount) {
//		// Handle scrolling if needed
//	}
//
//	protected int getOptionIndexAt(Vector2D mouse) {
//		Vector2D trueMouse = getCamera().getWorldMouse();
//		if (bounds.contains(trueMouse)) {
//			int relativeY = (int) (trueMouse.y - bounds.getY());
//			return relativeY / optionHeight;
//		}
//		return -1;
//	}

	@Override
	public boolean onScreen() {
		// TODO Auto-generated method stub
		return true;
	}

	public int getSelectedIndex() {
		return selectedIndex;
	}

	public void setSelectedIndex(int selectedIndex) {
		this.selectedIndex = selectedIndex;
	}

	public List<String> getOptions() {
		return options;
	}

	private static String resolveEnvVars(String pathWithEnvVars) {
		if (pathWithEnvVars == null || !pathWithEnvVars.contains("$")) {
			return pathWithEnvVars;
		}

		Pattern pattern = Pattern.compile("\\$\\{([^}]+)}");
		Matcher matcher = pattern.matcher(pathWithEnvVars);
		StringBuffer result = new StringBuffer();

		while (matcher.find()) {
			String envVar = matcher.group(1);
			String envValue = Env.get(envVar);
			if (envValue != null) {
				envValue = envValue.replace("\\", "/");
				matcher.appendReplacement(result, envValue != null ? envValue : matcher.group());
			}
		}
		matcher.appendTail(result);
		return result.toString();
	}

	private static String[] getDirectoryContents(String pathStr) {
		try {
			Path path = Paths.get(resolveEnvVars(pathStr));

			if (Files.isDirectory(path)) {
				return Files.list(path).map(Path::getFileName).map(Path::toString).sorted().toArray(String[]::new);
			}
			return new String[] { pathStr }; // Return single-element array if not a directory
		} catch (Exception e) {
			e.printStackTrace();
			return new String[] { pathStr }; // Return single-element array on error
		}
	}

	public void setOptions(List<String> options) {

		int maxWidth = 0;
		if (options.size() == 1) {
			String path = resolveEnvVars(options.get(0));
			List<String> list = Arrays.asList(getDirectoryContents(path));
			if (list.size() > 0) {
				options = list;
				directoryPath = path;
			}
		}
		this.options = options;
		for (String option : options) {
			int width = graphicsPanel.getFontMetrics(font).stringWidth(option) + padding * 2;
			if (width > maxWidth) {
				maxWidth = width;
			}
		}
	}

	@Override
	public Object getValue() {
		// TODO Auto-generated method stub
		try {
			return options.get(selectedIndex);
		} catch (Exception e) {
			return "";
		}
	}

	@Override
	public void setValue(Object value) {

		if (value == null || options == null) {
			selectedIndex = -1;
			return;
		}

		for (int i = 0; i < options.size(); i++) {
			if (value.equals(options.get(i).trim())) {
				selectedIndex = i;
				return;
			}
		}

	}

}
