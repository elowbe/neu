package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;

import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Console;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.MonoDisplay;

public class Column extends Display implements ContainerDisplay {
	public ArrayList<Display> children = new ArrayList<Display>();
	public float spacing = 25;
	private String title;
	public int overscroll = 10;
	
	// New fields for smooth scrollbar animation
	private float lastContentHeight = 0;
	private float animatedContentHeight = 0;
	private boolean isResizing = false;
	private float targetHeight;
	public float scrollTarget = 0;
	
	public float maximumHeight = -1;
	public float minimumHeight = -1;
	/** Subclasses that paint their own scrollbar turn this off. */
	public boolean showScrollbar = true;
	public float maximumWidth = -1;
	public float minimumWidth = -1;

	public Column(GraphicsPanel panel, Camera camera) {
		this(panel, camera, true);
	}

	protected Column(GraphicsPanel panel, Camera camera, boolean register) {
		super(panel, camera, new Box(), false);
		focusable = false;
		movable = false;
		initializeScrolling();
		if (register)
			panel.addDisplay(this);
	}

	public Column(GraphicsPanel panel, Camera camera, Vector2D position) {
		super(panel, camera, new Box(position, new Vector2D(0, 0)));
		if (panel != null) {
			panel.addDisplay(this);
		}
		focusable = false;
		movable = false;
		initializeScrolling();
	}

	public Column(GraphicsPanel panel, Camera camera, String title, Vector2D position) {
		this(panel, camera, position);

		setBorder(new TitledBorder("outline", title, this, Color.white, true, 2, 0, 0));
		getBorder().backgroundColor = new Color(0, 0, 0, 255);
	}

	public Column(GraphicsPanel panel, Camera camera, String title) {
		this(panel, camera, title, new Vector2D());
	}
	
	private void initializeScrolling() {
		animatedContentHeight = 0;
		lastContentHeight = 0;
	}

	public static Column wrap(Display target) {
		Column col = new Column(target.graphicsPanel, target.getCamera());
		col.add(target);
		return col;
	}

	public ContainerDisplay add(Display newChild) {
		add(children.size(), newChild);
		return this;
	}

	public void onFocus() {
		for (Display d : children) {
			// graphicsPanel.putAbove(d, this);
			d.onFocus();
		}
	}

	public void add(int index, Display newChild) {
		Vector2D offset = new Vector2D(0, getHeightAtIndex(index));
		if (newChild.getBorder() != null) {
			// offset.y += newChild.getBorder().bot;
			offset.x += newChild.getBorder().left;
		}

		newChild.setCamera(getCamera());

		if (!children.contains(newChild)) {
			children.add(index, newChild);
			newChild.tether(this);
			resize();

			if (!graphicsPanel.getDisplays().contains(newChild)) {
				graphicsPanel.addDisplay(newChild);
			}
		}
		
		for (Display d : children) {
			d.initialDraw = false;
			d.aboveTimer = 10;
		}
		newChild.tetherOffset = offset;
		graphicsPanel.putAbove(newChild, this);
		
		// Update scroll state after adding child
		onContentChanged();
	}

	public void clearChildren() {
		for (Display d : children) {
			d.destroy();
		}
		children.clear();
		onContentChanged();
	}

	public void resize() {
		resize(false);
	}

	public void end() {
		resize();
		scrollTarget = maximumHeight >= 0 && (getHeightAtIndex(children.size()) > getViewportHeight())
				? -Math.abs(getHeightAtIndex(children.size()) - getViewportHeight())
				: getScrollVector().y;
	}

	public void resize(boolean force) {
		float targetHeight = getHeightAtIndex(children.size());
		if (maximumHeight >= 0) {
			targetHeight = Math.min(targetHeight, maximumHeight);
		}
		if (minimumHeight >= 0) {
			targetHeight = Math.max(targetHeight, minimumHeight);
		}
		this.targetHeight = targetHeight;
		bounds.size.x = getMaxWidth();
		
		try {
			for (int i = 0; i < children.size(); i++) {
				int offset = 0;
				Display child = children.get(i);
				graphicsPanel.addDisplay(child);

				if (child.hidden)
					continue;
				if (child.isDestroyed()) {
					continue;
				}

				if (child.tetherOffset != null) {
					child.tetherOffset.y = getHeightAtIndex(i);
					child.tetherOffset.x = 0;
				}
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	public boolean somethingVisible() {
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			if (child.hidden == false) {
				return true;
			}
		}
		return false;
	}

	public float getHeightAtIndex(int index) {
		float sum = 0;
		for (int i = 0; i < index && i < children.size(); i++) {

			if (children.get(i).hidden || children.get(i).visible == false)
				continue;
			if (children.get(i).isDestroyed()) {
				continue;
			}

			if (children.get(i) instanceof Row
					&& (((Row) children.get(i)).children.size() == 0 || !((Row) children.get(i)).somethingVisible())) {
				continue;
			}
			if (children.get(i) instanceof Column && (((Column) children.get(i)).children.size() == 0
					|| !((Column) children.get(i)).somethingVisible())) {
				continue;
			}
			float h = 0;

			if (children.get(i).getBorder() != null) {
				h = children.get(i).getBorder().getBounds().size.y + spacing / 2;
			} else {
				h = children.get(i).bounds.size.y + spacing / 2;
			}

			sum += h;
		}
		return sum;
	}

	public float getMaxWidth() {
		float max = 0;
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			
			if (child.hidden)
				continue;
			if (children.get(i) instanceof Row && ((Row) children.get(i)).children.size() == 0) {
				continue;
			}
			if (children.get(i) instanceof Column && ((Column) children.get(i)).children.size() == 0) {
				continue;
			}
			float w = child.bounds.size.x;
			if (child.getBorder() != null) {
				w = child.getBorder().getBounds().getWidth();
			}
			if (w > max) {
				max = w;
			}
		}
		if (minimumWidth > 0) {
			max = Math.max(max, minimumWidth);
		}
		if (maximumWidth > 0) {
			max = Math.min(max, maximumWidth);
		}
		return max;
	}

	public void draw(Graphics2D g2d) {
		resize(true);
		
		// Smooth height animation
		float heightDiff = Math.abs(targetHeight - bounds.size.y);
		isResizing = heightDiff > 1f; // Consider resizing if difference > 1 pixel
		
		bounds.size.y = targetHeight;
		
		// Smooth content height for scrollbar calculations
		float currentContentHeight = getHeightAtIndex(children.size());
		if (Math.abs(currentContentHeight - lastContentHeight) > 1f) {
			// Content height changed, start smooth transition
			lastContentHeight = currentContentHeight;
		}
		
		// Animate the content height used for scrollbar calculations
		animatedContentHeight += (currentContentHeight - animatedContentHeight) * 0.4f;
		
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			clipChild(child, getBorder() != null ? getBorder().getBounds() : bounds);
			child.updateTetherPosition();
		}
		
		// Use animated content height for scrollbar to prevent glitches
		if (showScrollbar && maximumHeight >= 0 && animatedContentHeight > getViewportHeight()) {
			drawScrollbar(g2d, animatedContentHeight);
		}
	}
	
	// Extract scrollbar drawing to separate method for cleaner code
	private void drawScrollbar(Graphics2D g2d, float contentHeight) {
		float viewport = getViewportHeight();
		// The scroll range includes the overscroll margin, so the thumb reaches the end exactly when scrolling does.
		float diff = Math.max(1, contentHeight - viewport + overscroll);
		float ratio = viewport / (contentHeight + overscroll);
		float scroll = -getScrollVector().y / diff;
		float barHeight = viewport * ratio;
		float barWidth = 8;
		
		// Clamp scroll to prevent glitches
		scroll = Math.max(0, Math.min(1, scroll));
		
		g2d.setColor(new Color(30, 30, 30));
		g2d.fillRoundRect((int) (bounds.getWidth() - barWidth), 0, (int) barWidth,
				(int) bounds.getHeight(), (int) barWidth, (int) barWidth);
		
		g2d.setColor(new Color(60, 60, 60));
		g2d.fillRoundRect((int) (bounds.getWidth() - barWidth), 
				(int) (scroll * (viewport - barHeight)),
				(int) barWidth, (int) barHeight, (int) barWidth, (int) barWidth);
	}

	public void think(Float delta) {
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			graphicsPanel.putAbove(child, this);
			child.sleeping = sleeping;
			if (child.isDestroyed()) {
				children.remove(i);
				i--; // Adjust index after removal
			} else {
				graphicsPanel.addDisplay(child);
			}
		}
		
		if (maximumHeight >= 0) {
			float currentContentHeight = getHeightAtIndex(children.size());
			
			if (bounds.contains(getCamera().getWorldMouse()) && currentContentHeight > getViewportHeight()) {
				getCamera().canZoom = false;
				scrollable = true;
			} else {
				scrollable = false;
			}
			
			// Smooth scroll animation
			getScrollVector().y += (scrollTarget - getScrollVector().y) * 9f * delta;
			
			// Update scroll limits based on current content height
			float maxScroll = Math.min(0, -(currentContentHeight - getViewportHeight() + overscroll));
			scrollTarget = Math.min(Math.max(maxScroll, scrollTarget), 0);
			
			// Clamp actual scroll position to prevent overshooting during animation
			getScrollVector().y = Math.min(Math.max(maxScroll, getScrollVector().y), 0);
		}

		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
			clipChild(child, getBorder() != null ? getBorder().getBounds() : bounds);
			child.updateTetherPosition();
		}
	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {
		for (int i = 0; i < children.size(); i++) {
			Display child = children.get(i);
		}
	}

	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	public void onScroll(Vector2D mouse, int amount) {
		if (maximumHeight >= 0
				&& (isHovered()
						|| (children.contains(getHovered()) && getHovered() instanceof Column
								&& ((Column) getHovered()).maximumHeight < 0)
						|| (getHovered() != null && getHovered().getTether() != null
								&& children.contains(getHovered().getTether())))) {
			
			float currentContentHeight = getHeightAtIndex(children.size());
			if (currentContentHeight > getViewportHeight()) {
				float maxScroll = -(currentContentHeight - getViewportHeight() + overscroll);
				float newScrollTarget = scrollTarget + amount * 20;
				scrollTarget = Math.min(Math.max(maxScroll, newScrollTarget), 0);
			}
		}
	}

	/** The visible height: content clamped to maximumHeight, then raised to minimumHeight. */
	public float getViewportHeight() {
		return targetHeight;
	}

	public void scrollTo(int index) {
		double h = getHeightAtIndex(index);
		scrollTarget = -(float) h;
	}

	public void scrollTo(Display child) {
		if (!children.contains(child)) {
			return;
		}
		scrollTo(children.indexOf(child));
	}
	
	// Add this method to handle dynamic content changes
	public void onContentChanged() {
		// Call this when you know content has changed significantly
		float currentContentHeight = getHeightAtIndex(children.size());
		animatedContentHeight = currentContentHeight;
		lastContentHeight = currentContentHeight;
		
		// Adjust scroll position if it's now out of bounds
		if (maximumHeight >= 0 && currentContentHeight > getViewportHeight()) {
			float maxScroll = -(currentContentHeight - getViewportHeight() + overscroll);
			scrollTarget = Math.min(Math.max(maxScroll, scrollTarget), 0);
			getScrollVector().y = scrollTarget;
		}
	}

	@Override
	public void destroy() {
		super.destroy();
		try {
			for (int i = 0; i < children.size(); i++) {
				Display child = children.get(i);
				child.destroy();
			}
		} catch (Exception e) {

		}
		children.clear();
	}

	public void setCamera(Camera camera) {
		super.setCamera(camera);
		if (children != null) {
			for (Display child : children) {
				child.setCamera(camera);
			}
		}
	}

	@Override
	public ArrayList<Display> getChildren() {
		return children;
	}

	public String getTitle() {
		return title;
	}

	public void setTitle(String title) {
		this.title = title;
	}

	public void update(Graphics2D g2d, float delta) {
		// Call parent update first to handle movement
		
		// Constrain window position to stay on screen (only if not stored)
		if (movable && getCamera() != null && graphicsPanel != null) {
			// Check if this window is stored (only for NeuOS)
			boolean isStored = false;
			try {
				// Use reflection to check if graphicsPanel is NeuOS and has WindowStorageManager
				Class<?> graphicsPanelClass = graphicsPanel.getClass();
				if (graphicsPanelClass.getName().equals("com.neuos.main.NeuOS")) {
					java.lang.reflect.Method getWindowStorageManager = graphicsPanelClass.getMethod("getWindowStorageManager");
					Object windowStorageManager = getWindowStorageManager.invoke(graphicsPanel);
					if (windowStorageManager != null) {
						java.lang.reflect.Method isStoredMethod = windowStorageManager.getClass().getMethod("isStored", Column.class);
						isStored = (Boolean) isStoredMethod.invoke(windowStorageManager, this);
					}
				}
			} catch (Exception e) {
				// If reflection fails, assume not stored (safe default)
			}
			
			// Only constrain if window is not stored
			if (!isStored) {
				constrainToScreenBounds();
			}
		}
	}
	
	/**
	 * Constrain window position to ensure it stays on screen with window bar visible
	 */
	private void constrainToScreenBounds() {
		if (getCamera() == null || graphicsPanel == null) {
			return;
		}
		
		// Get screen dimensions
		float screenWidth = graphicsPanel.getWidth();
		float screenHeight = graphicsPanel.getHeight();
		
		// Get window bounds (including border)
		Box windowBounds = getBounds();
		
		// Get window bar height (title bar area) - same calculation as WindowBorder uses
		float windowBarHeight = 0;
		if (getBorder() != null && getBorder() instanceof TitledBorder) {
			windowBarHeight = MonoDisplay.getFullCellHeight() * 1.3f;
		}
		
		// Get the top-left corner of the window border in world coordinates
		float borderLeft = getBorder() != null ? getBorder().left : 0;
		float borderTop = getBorder() != null ? getBorder().top : 0;
		float borderRight = getBorder() != null ? getBorder().right : 0;
		float borderBot = getBorder() != null ? getBorder().bot : 0;
		
		Vector2D worldTopLeft = new Vector2D(
			bounds.position.x - borderLeft,
			bounds.position.y - borderTop
		);
		
		Vector2D worldBottomRight = new Vector2D(
			bounds.position.x + bounds.size.x + borderRight,
			bounds.position.y + bounds.size.y + borderBot
		);
		
		// Convert to screen coordinates
		Vector2D screenTopLeft = getCamera().worldToScreen(worldTopLeft);
		Vector2D screenBottomRight = getCamera().worldToScreen(worldBottomRight);
		
		// Calculate adjustments needed in screen coordinates
		float adjustX = 0;
		float adjustY = 0;
		
		// Constrain horizontally - ensure window borders stay within screen
		if (screenTopLeft.x < 0) {
			adjustX = -screenTopLeft.x;
		} else if (screenBottomRight.x > screenWidth) {
			adjustX = screenWidth - screenBottomRight.x;
		}
		
		// Constrain vertically - ensure window bar is always visible
		// The window bar should always be visible (at least partially)
		if (screenTopLeft.y < 0) {
			// Window bar going off top of screen - move it down
			adjustY = -screenTopLeft.y;
		} else if (screenTopLeft.y + windowBarHeight > screenHeight) {
			// Window bar would be off bottom of screen - move it up
			adjustY = screenHeight - (screenTopLeft.y + windowBarHeight);
		}
		
		// Apply adjustments if needed
		if (Math.abs(adjustX) > 0.1f || Math.abs(adjustY) > 0.1f) {
			// Convert screen adjustment to world coordinate adjustment
			// Calculate the difference between adjusted and current screen positions
			Vector2D adjustedScreenTopLeft = new Vector2D(
				screenTopLeft.x + adjustX,
				screenTopLeft.y + adjustY
			);
			
			// Convert back to world coordinates
			Vector2D adjustedWorldTopLeft = getCamera().screenToWorld(adjustedScreenTopLeft);
			
			// Calculate the world coordinate adjustment
			float worldAdjustX = adjustedWorldTopLeft.x - worldTopLeft.x;
			float worldAdjustY = adjustedWorldTopLeft.y - worldTopLeft.y;
			
			// Apply the adjustment
			bounds.position.x += worldAdjustX;
			bounds.position.y += worldAdjustY;
		}
	}
}
