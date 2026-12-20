package com.jinteractive.gui.neo;

import java.awt.*;
import java.util.*;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

public class NeoTabDisplay extends Display {
	private static final int TAB_HEIGHT = 30;
	private static final int TAB_PADDING = 20;
	private static final int CLOSE_BUTTON_SIZE = 16;
	private static final int TAB_SPACING = 2;
	private static final int MIN_TAB_WIDTH = 100;

	private List<Tab> tabs;
	private Map<String, Display> tabContent;
	private int selectedTabIndex;
	private int hoveredTabIndex;
	private int hoveredCloseIndex;
	private int tabsStartX;
	private boolean isDragging;
	private int draggedTabIndex;
	private double dragOffsetX;
	private int scrollOffset;

	// Callbacks
	private Runnable onTabChanged;
	private TabCloseCallback onTabClose;

	public static class Tab {
		private String id;
		private String title;
		private boolean closeable;
		private int width;
		private double currentX; // For smooth animations
		private double targetX;

		public Tab(String id, String title, boolean closeable) {
			this.id = id;
			this.title = title;
			this.closeable = closeable;
			this.width = MIN_TAB_WIDTH;
			this.currentX = 0;
			this.targetX = 0;
		}
	}

	public interface TabCloseCallback {
		boolean canClose(String tabId);
	}

	public NeoTabDisplay(Camera camera, Font font) {
		super(camera.graphicsPanel, camera, new Box(0, 0, 800, 600));
		this.font = font;
		this.tabs = new ArrayList<>();
		this.tabContent = new HashMap<>();
		this.selectedTabIndex = -1;
		this.hoveredTabIndex = -1;
		this.hoveredCloseIndex = -1;
		this.isDragging = false;
		this.draggedTabIndex = -1;
		this.scrollOffset = 0;
	}

	public void addTab(String id, String title, Display content, boolean closeable) {
		Tab tab = new Tab(id, title, closeable);
		tabs.add(tab);
		tabContent.put(id, content);

		if (selectedTabIndex == -1) {
			selectedTabIndex = 0;
		}

		updateTabPositions();
	}

	private void updateTabPositions() {
		int x = tabsStartX;
		for (int i = 0; i < tabs.size(); i++) {
			Tab tab = tabs.get(i);
			// Update tab width based on text
			FontMetrics fm = graphicsPanel.getFontMetrics(font);
			tab.width = Math.max(MIN_TAB_WIDTH, fm.stringWidth(tab.title) + TAB_PADDING * 2
					+ (tab.closeable ? CLOSE_BUTTON_SIZE + TAB_PADDING : 0));

			if (i != draggedTabIndex) {
				tab.targetX = x;
				if (Math.abs(tab.currentX - tab.targetX) > 0.1) {
					tab.currentX += (tab.targetX - tab.currentX) * 0.3;
				} else {
					tab.currentX = tab.targetX;
				}
			}
			x += tab.width + TAB_SPACING;
		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		Font savedFont = g2d.getFont();
		g2d.setFont(font);

		// Draw tab bar background
		g2d.setColor(new Color(30, 30, 30));
		g2d.fillRect(0, 0, (int) bounds.size.x, TAB_HEIGHT);

		// Draw tabs
		drawTabs(g2d);

		// Draw content area background
		g2d.setColor(new Color(40, 40, 40));
		g2d.fillRect(0, TAB_HEIGHT, (int) bounds.size.x, (int) bounds.size.y - TAB_HEIGHT);

		// Draw selected tab content
		if (selectedTabIndex >= 0 && selectedTabIndex < tabs.size()) {
			Display content = tabContent.get(tabs.get(selectedTabIndex).id);
			if (content != null) {
				// Set content bounds
				content.bounds.position.x = 0;
				content.bounds.position.y = TAB_HEIGHT;
				content.bounds.size.x = bounds.size.x;
				content.bounds.size.y = bounds.size.y - TAB_HEIGHT;

				// Create clipping region for content
				Shape oldClip = g2d.getClip();
				g2d.setClip(0, TAB_HEIGHT, (int) bounds.size.x, (int) bounds.size.y - TAB_HEIGHT);

				content.draw(g2d);

				g2d.setClip(oldClip);
			}
		}

		// Draw navigation arrows if needed
		if (scrollOffset > 0 || getLastTabX() > bounds.size.x) {
			drawNavigationArrows(g2d);
		}

		g2d.setFont(savedFont);
	}

	private void drawTabs(Graphics2D g2d) {
		for (int i = 0; i < tabs.size(); i++) {
			Tab tab = tabs.get(i);

			// Skip if tab is completely out of view
			if (tab.currentX + tab.width < scrollOffset || tab.currentX > bounds.size.x + scrollOffset) {
				continue;
			}

			boolean isSelected = i == selectedTabIndex;
			boolean isHovered = i == hoveredTabIndex;
			boolean isDragged = i == draggedTabIndex;

			// Calculate tab position
			int tabX = (int) tab.currentX - scrollOffset;
			if (isDragged) {
				tabX = (int) (getCamera().getWorldMouse().x - dragOffsetX);
			}

			// Draw tab background
			g2d.setColor(
					isSelected ? new Color(50, 50, 50) : isHovered ? new Color(45, 45, 45) : new Color(35, 35, 35));

			// Draw tab shape
			int[] xPoints = { tabX, tabX + tab.width, tabX + tab.width, tabX };
			int[] yPoints = { TAB_HEIGHT, TAB_HEIGHT, 0, 0 };
			g2d.fillPolygon(xPoints, yPoints, 4);

			// Draw tab border
			g2d.setColor(isSelected ? Colors.white : new Color(60, 60, 60));
			g2d.drawPolygon(xPoints, yPoints, 4);

			// Draw tab title
			g2d.setColor(isSelected ? Colors.white : new Color(200, 200, 200));
			FontMetrics fm = g2d.getFontMetrics();
			int textY = TAB_HEIGHT / 2 + fm.getAscent() / 2 - 2;
			g2d.drawString(tab.title, tabX + TAB_PADDING, textY);

			// Draw close button if needed
			if (tab.closeable) {
				int closeX = tabX + tab.width - TAB_PADDING - CLOSE_BUTTON_SIZE;
				int closeY = (TAB_HEIGHT - CLOSE_BUTTON_SIZE) / 2;
				boolean isCloseHovered = i == hoveredCloseIndex;

				g2d.setColor(isCloseHovered ? new Color(255, 100, 100)
						: isSelected ? Colors.white : new Color(150, 150, 150));

				// Draw X
				int margin = 4;
				g2d.drawLine(closeX + margin, closeY + margin, closeX + CLOSE_BUTTON_SIZE - margin,
						closeY + CLOSE_BUTTON_SIZE - margin);
				g2d.drawLine(closeX + CLOSE_BUTTON_SIZE - margin, closeY + margin, closeX + margin,
						closeY + CLOSE_BUTTON_SIZE - margin);
			}
		}
	}

	private void drawNavigationArrows(Graphics2D g2d) {
		// Left arrow
		if (scrollOffset > 0) {
			g2d.setColor(new Color(60, 60, 60));
			int[] xPoints = { 20, 10, 20 };
			int[] yPoints = { 5, TAB_HEIGHT / 2, TAB_HEIGHT - 5 };
			g2d.fillPolygon(xPoints, yPoints, 3);
		}

		// Right arrow
		if (getLastTabX() > bounds.size.x + scrollOffset) {
			g2d.setColor(new Color(60, 60, 60));
			int[] xPoints = { (int) bounds.size.x - 20, (int) bounds.size.x - 10, (int) bounds.size.x - 20 };
			int[] yPoints = { 5, TAB_HEIGHT / 2, TAB_HEIGHT - 5 };
			g2d.fillPolygon(xPoints, yPoints, 3);
		}
	}

	private double getLastTabX() {
		if (tabs.isEmpty())
			return 0;
		Tab lastTab = tabs.get(tabs.size() - 1);
		return lastTab.currentX + lastTab.width;
	}

	@Override
	public void think(Float delta) {
		updateTabPositions();

		// Update hover states
		Vector2D mouse = getCamera().getWorldMouse();
		hoveredTabIndex = -1;
		hoveredCloseIndex = -1;

		if (isHovered() && mouse.y <= TAB_HEIGHT) {
			// Check for tab hovers
			for (int i = 0; i < tabs.size(); i++) {
				Tab tab = tabs.get(i);
				int tabX = (int) tab.currentX - scrollOffset;

				if (mouse.x >= tabX && mouse.x < tabX + tab.width) {
					hoveredTabIndex = i;

					// Check for close button hover
					if (tab.closeable) {
						int closeX = tabX + tab.width - TAB_PADDING - CLOSE_BUTTON_SIZE;
						int closeY = (TAB_HEIGHT - CLOSE_BUTTON_SIZE) / 2;

						if (mouse.x >= closeX && mouse.x <= closeX + CLOSE_BUTTON_SIZE && mouse.y >= closeY
								&& mouse.y <= closeY + CLOSE_BUTTON_SIZE) {
							hoveredCloseIndex = i;
						}
					}
					break;
				}
			}
		}

		// Update cursor
		if (hoveredCloseIndex != -1) {
			graphicsPanel.setCustomCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		} else if (hoveredTabIndex != -1) {
			graphicsPanel.setCustomCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		}

		// Update content
		if (selectedTabIndex >= 0 && selectedTabIndex < tabs.size()) {
			Display content = tabContent.get(tabs.get(selectedTabIndex).id);
			if (content != null) {
				content.think(delta);
			}
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			if (hoveredCloseIndex != -1) {
				// Handle close button click
				Tab tab = tabs.get(hoveredCloseIndex);
				if (onTabClose == null || onTabClose.canClose(tab.id)) {
					closeTab(hoveredCloseIndex);
				}
			} else if (hoveredTabIndex != -1) {
				// Start potential drag operation
				isDragging = true;
				draggedTabIndex = hoveredTabIndex;
				Tab tab = tabs.get(draggedTabIndex);
				dragOffsetX = mouse.x - (tab.currentX - scrollOffset);
			}
		}

		// Pass events to content
		if (selectedTabIndex >= 0 && selectedTabIndex < tabs.size()) {
			Display content = tabContent.get(tabs.get(selectedTabIndex).id);
			if (content != null) {
				content.onMouseDown(mouse, button);
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			if (isDragging) {
				// Finalize tab drag
				if (hoveredTabIndex != -1 && hoveredTabIndex != draggedTabIndex) {
					// Reorder tabs
					Tab draggedTab = tabs.remove(draggedTabIndex);
					tabs.add(hoveredTabIndex, draggedTab);
					if (selectedTabIndex == draggedTabIndex) {
						selectedTabIndex = hoveredTabIndex;
					}
				}
				isDragging = false;
				draggedTabIndex = -1;
				updateTabPositions();
			} else if (hoveredTabIndex != -1 && hoveredCloseIndex == -1) {
				// Select tab
				setSelectedTab(hoveredTabIndex);
			}
		}

		// Pass events to content
		if (selectedTabIndex >= 0 && selectedTabIndex < tabs.size()) {
			Display content = tabContent.get(tabs.get(selectedTabIndex).id);
			if (content != null) {
				content.onMouseUp(mouse, button);
			}
		}
	}

	
	public void onScroll(Vector2D mouse, ButtonType button) {
		// Handle horizontal scrolling for tabs
		if (mouse.y <= TAB_HEIGHT) {
			scrollOffset = Math.max(0,
					Math.min(scrollOffset + button.ordinal() * 50, (int) (getLastTabX() - bounds.size.x)));
		} else {
			// Pass scroll to content
			if (selectedTabIndex >= 0 && selectedTabIndex < tabs.size()) {
				Display content = tabContent.get(tabs.get(selectedTabIndex).id);
				if (content != null) {
					//content.onScroll(mouse, button);
				}
			}
		}
	}

	public void setSelectedTab(int index) {
		if (index >= 0 && index < tabs.size() && index != selectedTabIndex) {
			selectedTabIndex = index;
			if (onTabChanged != null) {
				onTabChanged.run();
			}
		}
	}

	public void closeTab(int index) {
		if (index >= 0 && index < tabs.size()) {
			Tab tab = tabs.get(index);
			tabs.remove(index);
			tabContent.remove(tab.id);

			if (tabs.isEmpty()) {
				selectedTabIndex = -1;
			} else if (selectedTabIndex >= index) {
				selectedTabIndex = Math.max(0, selectedTabIndex - 1);
			}

			if (onTabChanged != null) {
				onTabChanged.run();
			}

			updateTabPositions();
		}
	}


	public void setOnTabChanged(Runnable callback) {
		this.onTabChanged = callback;
	}

	public void setOnTabClose(TabCloseCallback callback) {
		this.onTabClose = callback;
	}

	@Override
	public void onFocus() {
		if (selectedTabIndex >= 0 && selectedTabIndex < tabs.size()) {
			Display content = tabContent.get(tabs.get(selectedTabIndex).id);
			if (content != null) {
				content.onFocus();
			}
		}
	}

	// Utility methods

	public String getSelectedTabId() {
		if (selectedTabIndex >= 0 && selectedTabIndex < tabs.size()) {
			return tabs.get(selectedTabIndex).id;
		}
		return null;
	}

	public String getSelectedTabTitle() {
		if (selectedTabIndex >= 0 && selectedTabIndex < tabs.size()) {
			return tabs.get(selectedTabIndex).title;
		}
		return null;
	}

	public void setTabTitle(String tabId, String newTitle) {
		for (Tab tab : tabs) {
			if (tab.id.equals(tabId)) {
				tab.title = newTitle;
				updateTabPositions();
				break;
			}
		}
	}

	public Display getTabContent(String tabId) {
		return tabContent.get(tabId);
	}

	public void removeAllTabs() {
		tabs.clear();
		tabContent.clear();
		selectedTabIndex = -1;
		if (onTabChanged != null) {
			onTabChanged.run();
		}
	}

	public boolean hasTab(String tabId) {
		return tabContent.containsKey(tabId);
	}

	public int getTabCount() {
		return tabs.size();
	}

	public void selectTab(String tabId) {
		for (int i = 0; i < tabs.size(); i++) {
			if (tabs.get(i).id.equals(tabId)) {
				setSelectedTab(i);
				break;
			}
		}
	}

	public List<String> getTabIds() {
		List<String> ids = new ArrayList<>();
		for (Tab tab : tabs) {
			ids.add(tab.id);
		}
		return ids;
	}

	public void setTabCloseable(String tabId, boolean closeable) {
		for (Tab tab : tabs) {
			if (tab.id.equals(tabId)) {
				tab.closeable = closeable;
				updateTabPositions();
				break;
			}
		}
	}

	// Animation and visual customization methods

	public void ensureTabVisible(int index) {
		if (index >= 0 && index < tabs.size()) {
			Tab tab = tabs.get(index);
			double tabStart = tab.currentX;
			double tabEnd = tabStart + tab.width;

			if (tabStart < scrollOffset) {
				scrollOffset = (int) tabStart;
			} else if (tabEnd > scrollOffset + bounds.size.x) {
				scrollOffset = (int) (tabEnd - bounds.size.x);
			}
			scrollOffset = Math.max(0, Math.min(scrollOffset, (int) (getLastTabX() - bounds.size.x)));
		}
	}

	public void ensureSelectedTabVisible() {
		ensureTabVisible(selectedTabIndex);
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub
		
	}
}
