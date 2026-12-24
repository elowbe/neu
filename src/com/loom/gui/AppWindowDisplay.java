package com.loom.gui;

import java.awt.Color;
import com.jinteractive.gui.neo.NeoWindowChrome;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;


import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Column;
import com.jinteractive.gui.ContainerDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.main.Window;
import com.jinteractive.main.WindowMode;
import com.jinteractive.math.Vector2D;

/**
 * The window of a graph's UI ({@code UiWindowNode}): a {@link Column} of the
 * graph's controls with Neu-styled chrome.
 *
 * <p>
 * It lives in one of two hosts:
 * <ul>
 * <li><b>In a panel</b> (running in Neu): a floating window drawn over the
 * editor, with a title bar, minimize/maximize/close buttons and, when
 * resizable, edges to drag. Maximized fills the editor's free workspace
 * ({@link GraphicsPanel#getWorkspaceInsets()}); full screen covers the whole
 * panel and puts the editor's OS window in the matching full-screen mode, and
 * Escape or F11 leaves it.</li>
 * <li><b>As the OS window</b> (a built app, see {@link #AppWindowDisplay(GraphicsPanel, Camera, String, Number, Number, Window)}):
 * the frame's own title bar is the chrome; the window modes and resizing apply
 * to the frame, and the content fills it.</li>
 * </ul>
 *
 * <p>
 * When its only content is a {@link CanvasDisplay} and fill-canvas is on, the
 * canvas is sized to the window's whole content area and follows every resize,
 * maximize and full-screen change. Otherwise the window sizes to its content
 * (scrolling once it is given a smaller size than the content).
 */
public class AppWindowDisplay extends Column {
	/** Hosts with an overlay at the top right of the workspace. */
	public interface TitleBarHost {
		/** Width in screen pixels to keep clear at the right of a maximized title bar. */
		int maximizedTitleBarRightInset();
	}

	public static final int HEADER_HEIGHT = NeoWindowChrome.HEADER;
	public static final int DEFAULT_WIDTH = 360;
	/** Narrowest window with chrome: room for the title and the buttons. */
	public static final int MIN_CHROME_WIDTH = 220;
	private static final int MIN_CONTENT_HEIGHT = 40;
	private static final int RESIZE_OUTSIDE = 6;
	private static final int RESIZE_INSIDE = 4;
	/** Above Neu's editor chrome (tab bar, side panels), below its menus and dialogs. */
	private static final int RAISED_ELEVATION = 10;
	private static final long DOUBLE_CLICK_NANOS = 400_000_000L;
	private static final long HINT_NANOS = 3_000_000_000L;
	private static final long MODE_SETTLE_NANOS = 600_000_000L;

	private static final Color BACKGROUND = LoomUiTheme.BACKGROUND;
	private static final Color BORDER = NeoWindowChrome.HAIRLINE;
	private static final Color TEXT = NeoWindowChrome.TEXT;
	private static final Color MUTED = NeoWindowChrome.MUTED;
	private static final Color ACCENT = LoomUiTheme.ACCENT;
	private static final int BUTTON_SIZE = NeoWindowChrome.BUTTON;
	private static final int BUTTON_GAP = 6;
	private static final int CORNER_ARC = NeoWindowChrome.ARC;
	private static final long SETTLE_NANOS = 750_000_000L;

	/** Panels whose fullscreen keys are already handled. */
	private static final Map<GraphicsPanel, Boolean> KEYS_INSTALLED = new WeakHashMap<>();

	private enum Edge {
		NONE(Cursor.DEFAULT_CURSOR), N(Cursor.N_RESIZE_CURSOR), S(Cursor.S_RESIZE_CURSOR), E(Cursor.E_RESIZE_CURSOR),
		W(Cursor.W_RESIZE_CURSOR), NE(Cursor.NE_RESIZE_CURSOR), NW(Cursor.NW_RESIZE_CURSOR),
		SE(Cursor.SE_RESIZE_CURSOR), SW(Cursor.SW_RESIZE_CURSOR);

		final int cursor;

		Edge(int cursor) {
			this.cursor = cursor;
		}

		boolean north() {
			return this == N || this == NE || this == NW;
		}

		boolean south() {
			return this == S || this == SE || this == SW;
		}

		boolean east() {
			return this == E || this == NE || this == SE;
		}

		boolean west() {
			return this == W || this == NW || this == SW;
		}
	}

	private String windowTitle;
	private final Number requestedX;
	private final Number requestedY;
	private final boolean chromeVisible;
	private final Window frameHost;
	private final SpaceDisplay headerSpacer;
	private final Rectangle titleBarBounds = new Rectangle();
	private final Rectangle minimizeBounds = new Rectangle();
	private final Rectangle maximizeBounds = new Rectangle();
	private final Rectangle closeBounds = new Rectangle();
	private final Map<Display, Boolean> hiddenBeforeMinimize = new IdentityHashMap<>();
	private final Map<Display, Integer> raisedElevations = new IdentityHashMap<>();
	private final long createdAtNanos = System.nanoTime();

	// Options
	private volatile boolean resizable;
	private volatile boolean fillCanvas = true;
	private volatile boolean fullscreenKey = true;
	private volatile float userMinWidth = -1, userMaxWidth = -1, userMinHeight = -1, userMaxHeight = -1;

	// Mode
	private volatile WindowMode mode = WindowMode.WINDOWED;
	private final AtomicReference<WindowMode> pendingMode = new AtomicReference<>();
	private final AtomicBoolean closeRequested = new AtomicBoolean();
	private volatile boolean pendingMinimizeToggle;
	private WindowMode modeBeforeFullscreen = WindowMode.WINDOWED;
	private WindowMode fullscreenKind = WindowMode.BORDERLESS;
	private long modeChangedNanos;

	// Windowed geometry (in-panel)
	private float explicitWidth = -1, explicitHeight = -1;
	private Vector2D restorePosition;
	private float restoreWidth = -1, restoreHeight = -1;
	private float lastWindowedWidth = DEFAULT_WIDTH;

	// Interaction
	private boolean draggingTitleBar;
	private boolean userPositioned;
	private boolean initialPositionApplied;
	private volatile boolean minimized;
	private Vector2D dragOffset = new Vector2D();
	private Edge resizeEdge = Edge.NONE;
	private Vector2D resizeStartMouse;
	private float resizeStartX, resizeStartY, resizeStartW, resizeStartH;
	private long lastTitleClickNanos;
	private boolean restoreDragArmed;
	private Vector2D restoreDragStart;
	private float restoreDragRatio;

	// Fill layout
	private volatile CanvasDisplay fillTarget;

	// Host frame (in-panel full screen puts the editor's OS window in full screen)
	private boolean hostFrameChanged;
	private WindowMode hostFramePreviousMode;

	// Frame host (built apps)
	private volatile Dimension lastFrameSizeRequest;
	private volatile boolean frameUserSized;
	private boolean frameCentered;
	private volatile boolean frameResizableApplied;

	private HintOverlay hint;
	private volatile long hintUntilNanos;

	/** A floating window drawn in {@code panel}, with or without its own chrome. */
	public AppWindowDisplay(GraphicsPanel panel, Camera camera, String title, Number requestedX, Number requestedY,
			boolean chromeVisible) {
		this(panel, camera, title, requestedX, requestedY, chromeVisible, null);
	}

	/**
	 * The window of a built app: {@code frame} is the OS window showing
	 * {@code panel}, and this display is its whole content (no chrome of its own).
	 */
	public AppWindowDisplay(GraphicsPanel panel, Camera camera, String title, Number requestedX, Number requestedY,
			Window frame) {
		this(panel, camera, title, requestedX, requestedY, false, frame);
	}

	private AppWindowDisplay(GraphicsPanel panel, Camera camera, String title, Number requestedX,
			Number requestedY, boolean chromeVisible, Window frameHost) {
		// The render loop can draw a registered window immediately, even while
		// the graph worker is still inside its superclass constructor.
		super(panel, camera, false);
		this.windowTitle = title == null ? "" : title;
		this.requestedX = requestedX;
		this.requestedY = requestedY;
		this.chromeVisible = chromeVisible && frameHost == null;
		this.frameHost = frameHost;
		spacing = 10;
		focusable = this.chromeVisible;
		hoverable = this.chromeVisible;
		movable = false;
		canMove = false;
		clipBounds = false;
		// The chrome paints its own scrollbar inside the content area.
		showScrollbar = false;
		font = Fonts.FONT_SMALL;
		headerSpacer = this.chromeVisible
				? SpaceDisplay.create(this, DEFAULT_WIDTH, HEADER_HEIGHT - (int) (spacing / 2))
				: null;
		panel.addDisplay(this);
		if (headerSpacer != null) {
			add(headerSpacer);
		}
		installFullscreenKeys(panel);
		if (frameHost != null) {
			frameHost.watchWindowMode();
			watchFrame(frameHost);
		} else if (panel != null && panel.window != null) {
			// Full screen hands the editor's window back in the state it was in, maximized included.
			panel.window.watchWindowMode();
		}
	}

	// ------------------------------------------------------------------
	// Options and public API (safe from any thread; applied on the next tick)
	// ------------------------------------------------------------------

	/** Finds the window a display is in (itself included), or null. */
	public static AppWindowDisplay of(Display display) {
		Display current = display;
		for (int depth = 0; current != null && depth < 128; depth++) {
			if (current instanceof AppWindowDisplay window) {
				return window;
			}
			current = current.getTether();
		}
		return null;
	}

	@Override
	public void setTitle(String title) {
		this.windowTitle = title == null ? "" : title;
		super.setTitle(title);
	}

	/** Whether the user can resize the window (edges, maximize button, double-click on the title). */
	public void setResizable(boolean resizable) {
		this.resizable = resizable;
		frameResizableApplied = false;
	}

	public boolean isResizable() {
		return resizable;
	}

	/** Whether a canvas that is the window's only content fills it. */
	public void setFillCanvas(boolean fillCanvas) {
		this.fillCanvas = fillCanvas;
	}

	public boolean isFillCanvas() {
		return fillCanvas;
	}

	/** Whether F11 (and Alt+Enter, or Cmd+Ctrl+F on macOS) toggles full screen. */
	public void setFullscreenKey(boolean fullscreenKey) {
		this.fullscreenKey = fullscreenKey;
	}

	public boolean isFullscreenKey() {
		return fullscreenKey;
	}

	/** Size limits for the window (values below zero mean none). */
	public void setSizeConstraints(float minWidth, float maxWidth, float minHeight, float maxHeight) {
		userMinWidth = minWidth;
		userMaxWidth = maxWidth;
		userMinHeight = minHeight;
		userMaxHeight = maxHeight;
	}

	public WindowMode getMode() {
		WindowMode pending = pendingMode.get();
		return pending != null ? pending : mode;
	}

	/** The mode's name: windowed, maximized, borderless or exclusive. */
	public String getModeName() {
		return getMode().id();
	}

	/** Changes the window mode (a {@link WindowMode} or its name, e.g. "borderless"). */
	public void setMode(Object mode) {
		WindowMode parsed = WindowMode.parse(mode, null);
		if (parsed == null) {
			throw new IllegalArgumentException(
					"Unknown window mode '" + mode + "'. Use windowed, maximized, borderless or exclusive.");
		}
		requestMode(parsed);
	}

	public boolean isFullscreen() {
		return getMode().isFullscreen();
	}

	public boolean isMaximized() {
		return getMode() == WindowMode.MAXIMIZED;
	}

	public void toggleMaximized() {
		requestMode(getMode() == WindowMode.MAXIMIZED ? WindowMode.WINDOWED : WindowMode.MAXIMIZED);
	}

	/** Enters full screen (the configured kind, borderless unless exclusive was chosen) or leaves it. */
	public void toggleFullscreen() {
		WindowMode current = getMode();
		requestMode(current.isFullscreen() ? exitTarget() : fullscreenKind);
	}

	public void exitFullscreen() {
		if (getMode().isFullscreen()) {
			requestMode(exitTarget());
		}
	}

	private WindowMode exitTarget() {
		return modeBeforeFullscreen == null || modeBeforeFullscreen.isFullscreen() ? WindowMode.WINDOWED
				: modeBeforeFullscreen;
	}

	private void requestMode(WindowMode target) {
		if (target.isFullscreen()) {
			fullscreenKind = target;
		}
		pendingMode.set(target);
	}

	/** True when this is a built app's window and the content is laid out to fill the OS window. */
	public boolean isViewportDriven() {
		return frameHost != null && (resizable || fillTarget != null || mode != WindowMode.WINDOWED);
	}

	/** True when the OS window is this window (built apps). */
	public boolean isFrameHosted() {
		return frameHost != null;
	}

	/** Close like the title bar, even when requested from a canvas render thread. */
	public void requestClose() {
		if (!closeRequested.compareAndSet(false, true)) {
			return;
		}
		SwingUtilities.invokeLater(() -> {
			if (isDestroyed()) {
				return;
			}
			if (isFrameHosted()) {
				graphicsPanel.onWindowClose();
			} else {
				destroy();
			}
		});
	}

	@Override
	protected boolean hasDisplayFocus() {
		// A built app owns the whole frame, even before a control takes keyboard focus.
		return !minimized && (isFrameHosted() || of(getFocused()) == this);
	}

	// ------------------------------------------------------------------
	// Tick
	// ------------------------------------------------------------------

	@Override
	public void think(Float delta) {
		applyPendingMode();
		syncWithFrameHost();
		if (pendingMinimizeToggle) {
			pendingMinimizeToggle = false;
			if (mode != WindowMode.WINDOWED) {
				applyMode(WindowMode.WINDOWED);
			}
			setMinimized(!minimized);
		}
		if (mode != WindowMode.WINDOWED && minimized) {
			setMinimized(false);
		}
		if (restoreDragArmed) {
			continueRestoreDrag();
		}
		if (draggingTitleBar) {
			Vector2D mouse = getCamera().getWorldMouse();
			bounds.position.x = mouse.x - dragOffset.x;
			bounds.position.y = mouse.y - dragOffset.y;
			constrainTitleBarToView();
		} else if (resizeEdge != Edge.NONE) {
			applyResize();
		} else {
			positionDuringInitialLayout();
		}
		findFillTarget();
		layoutWindow();
		super.think(delta);
		layoutContent();
		updateContentClips();
		updateElevation();
		syncFrame();
		updateHint();
		if (showChrome()) {
			updateControlBounds();
			updateHoverCursor();
		}
	}

	@Override
	public void draw(Graphics2D graphics) {
		if (minimized) {
			hideContentChildren();
		}
		super.draw(graphics);
		updateContentClips();
		int width = Math.max(1, Math.round(bounds.size.x));
		int height = Math.max(1, Math.round(bounds.size.y));
		if (!showChrome()) {
			if (frameHost == null && mode.isFullscreen()) {
				// Covers the editor behind a full-screen window.
				graphics.setColor(BACKGROUND);
				graphics.fillRect(0, 0, width, height);
			}
			return;
		}
		updateControlBounds();

		java.awt.Stroke oldStroke = graphics.getStroke();
		RenderingHints oldHints = graphics.getRenderingHints();
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		try {
			height = Math.max(HEADER_HEIGHT, height);
			int arc = mode == WindowMode.MAXIMIZED ? 0 : CORNER_ARC;
			// A filling canvas has square corners, so the window's bottom corners are square too.
			boolean squareBottom = fillTarget != null && !minimized;
			graphics.setColor(BACKGROUND);
			if (squareBottom && arc > 0) {
				graphics.fillRoundRect(0, 0, width, HEADER_HEIGHT + arc, arc, arc);
				graphics.fillRect(0, HEADER_HEIGHT, width, height - HEADER_HEIGHT);
			} else {
				graphics.fillRoundRect(0, 0, width, height, arc, arc);
			}
			graphics.setColor(BORDER);
			if (squareBottom && arc > 0) {
				graphics.draw(outline(width - 1, height - 1, arc));
			} else {
				graphics.drawRoundRect(0, 0, width - 1, height - 1, arc, arc);
			}
			NeoWindowChrome.header(graphics, width, HEADER_HEIGHT, width - minimizeBounds.x + 10,
					windowTitle.isBlank() ? "Window" : windowTitle, null, null, ACCENT,
					font == null ? Fonts.FONT_SMALL : font);
			drawWindowButton(graphics, minimizeBounds, ButtonKind.MINIMIZE);
			if (resizable) {
				drawWindowButton(graphics, maximizeBounds, ButtonKind.MAXIMIZE);
			}
			drawWindowButton(graphics, closeBounds, ButtonKind.CLOSE);
			if (fillTarget == null) {
				drawScrollbar(graphics, width, height);
			}
		} finally {
			graphics.setStroke(oldStroke);
			graphics.setRenderingHints(oldHints);
		}
	}

	/** Rounded top corners, square bottom corners. */
	private static Path2D outline(int width, int height, int arc) {
		float r = arc / 2f;
		Path2D.Float path = new Path2D.Float();
		path.moveTo(0, height);
		path.lineTo(0, r);
		path.quadTo(0, 0, r, 0);
		path.lineTo(width - r, 0);
		path.quadTo(width, 0, width, r);
		path.lineTo(width, height);
		path.closePath();
		return path;
	}

	@Override
	public void destroy() {
		if (frameHost == null && mode.isFullscreen()) {
			releaseHostFrame();
		}
		if (hint != null) {
			hint.destroy();
		}
		CanvasDisplay target = fillTarget;
		if (target != null) {
			graphicsPanel.getPointerLock().release(target);
		}
		super.destroy();
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (fillTarget != null) {
			// The canvas fills the window exactly; there is nothing to scroll.
			return;
		}
		super.onScroll(mouse, amount);
	}

	// ------------------------------------------------------------------
	// Modes
	// ------------------------------------------------------------------

	private void applyPendingMode() {
		WindowMode target = pendingMode.getAndSet(null);
		if (target != null) {
			applyMode(target);
		}
	}

	private void applyMode(WindowMode target) {
		WindowMode previous = mode;
		if (target == previous) {
			return;
		}
		if (minimized) {
			setMinimized(false);
		}
		if (previous == WindowMode.WINDOWED) {
			boolean laidOut = userPositioned || initialPositionApplied;
			restorePosition = laidOut ? bounds.position.clone() : null;
			restoreWidth = explicitWidth;
			restoreHeight = explicitHeight;
			if (bounds.size.x > 0) {
				lastWindowedWidth = bounds.size.x;
			}
		}
		if (target.isFullscreen()) {
			if (!previous.isFullscreen()) {
				modeBeforeFullscreen = previous;
			}
			fullscreenKind = target;
			takeOverFullscreenFromOthers();
		}
		resizeEdge = Edge.NONE;
		mode = target;
		modeChangedNanos = System.nanoTime();
		if (frameHost != null) {
			frameHost.setWindowMode(target);
		} else if (target.isFullscreen()) {
			claimHostFrame(target);
		} else if (previous.isFullscreen()) {
			releaseHostFrame();
		}
		if (target == WindowMode.WINDOWED) {
			explicitWidth = restoreWidth;
			explicitHeight = restoreHeight;
			if (restorePosition != null && !draggingTitleBar) {
				bounds.position.set(restorePosition);
				userPositioned = true;
			}
		} else {
			draggingTitleBar = false;
		}
		hintUntilNanos = target.isFullscreen() && frameHost == null ? System.nanoTime() + HINT_NANOS : 0;
		bringToFront();
	}

	/** Only one window per panel is full screen; it hands over the editor's OS window too. */
	private void takeOverFullscreenFromOthers() {
		for (AppWindowDisplay other : windowsOn(graphicsPanel)) {
			if (other == this || !other.mode.isFullscreen()) {
				continue;
			}
			if (other.hostFrameChanged && !hostFrameChanged) {
				hostFrameChanged = true;
				hostFramePreviousMode = other.hostFramePreviousMode;
			}
			other.hostFrameChanged = false;
			other.requestMode(other.exitTarget());
		}
	}

	/** In a panel: full screen also makes the editor's OS window full screen, unless the user already did. */
	private void claimHostFrame(WindowMode target) {
		Window host = graphicsPanel.window;
		if (host == null) {
			return;
		}
		if (!hostFrameChanged) {
			if (host.isFrameFullscreen()) {
				return;
			}
			hostFramePreviousMode = host.getWindowMode();
			hostFrameChanged = true;
		}
		host.setWindowMode(target);
	}

	private void releaseHostFrame() {
		if (!hostFrameChanged) {
			return;
		}
		hostFrameChanged = false;
		Window host = graphicsPanel.window;
		if (host != null) {
			WindowMode previous = hostFramePreviousMode;
			host.setWindowMode(previous == null || previous.isFullscreen() ? WindowMode.WINDOWED : previous);
		}
	}

	/** Built apps: follow maximize/restore done with the OS window's own controls. */
	private void syncWithFrameHost() {
		if (pendingMode.get() != null) {
			return;
		}
		if (frameHost == null) {
			// In a panel: the user left the OS full screen this window put the editor in (macOS green
			// button, Ctrl+Cmd+F); leave the in-panel full screen with it.
			Window host = graphicsPanel.window;
			if (hostFrameChanged && mode.isFullscreen() && host != null && !host.getWindowMode().isFullscreen()) {
				hostFrameChanged = false;
				requestMode(exitTarget());
			}
			return;
		}
		WindowMode actual = frameHost.getWindowMode();
		if (actual != mode) {
			mode = actual;
			modeChangedNanos = System.nanoTime();
		}
	}

	private boolean showChrome() {
		return chromeVisible && !mode.isFullscreen();
	}

	private int headerHeight() {
		return showChrome() ? HEADER_HEIGHT : 0;
	}

	/** One pixel keeps a floating window's border visible around a filling canvas. */
	private int contentInset() {
		return showChrome() && mode == WindowMode.WINDOWED ? 1 : 0;
	}

	// ------------------------------------------------------------------
	// Layout
	// ------------------------------------------------------------------

	/** Sets the window's position and size limits for its mode. */
	private void layoutWindow() {
		if (headerSpacer != null) {
			headerSpacer.hidden = !showChrome();
		}
		float[] rect = modeRect();
		if (rect != null) {
			bounds.position.x = rect[0];
			bounds.position.y = rect[1];
			setFixedWidth(rect[2]);
			setFixedHeight(rect[3]);
			return;
		}
		CanvasDisplay target = fillTarget;
		float width = explicitWidth;
		float height = explicitHeight;
		if (target != null && width < 0) {
			width = target.getPreferredWidth() + 2 * contentInset();
		}
		if (target != null && height < 0) {
			height = headerHeight() + target.getPreferredHeight() + contentInset();
		}
		if (width >= 0) {
			setFixedWidth(clampWidth(width));
		} else {
			minimumWidth = userMinWidth;
			maximumWidth = userMaxWidth;
		}
		if (minimized) {
			// Collapsed to the title bar.
			minimumHeight = -1;
			maximumHeight = -1;
		} else if (height >= 0) {
			setFixedHeight(clampHeight(height));
		} else {
			minimumHeight = userMinHeight;
			maximumHeight = userMaxHeight;
		}
	}

	private void setFixedWidth(float width) {
		float w = Math.max(1, width);
		minimumWidth = w;
		maximumWidth = w;
	}

	private void setFixedHeight(float height) {
		float h = Math.max(1, height);
		minimumHeight = h;
		maximumHeight = h;
	}

	private float clampWidth(float width) {
		float floor = Math.max(userMinWidth, chromeVisible ? MIN_CHROME_WIDTH : 1);
		float w = width;
		if (userMaxWidth > 0) {
			w = Math.min(w, userMaxWidth);
		}
		return Math.max(floor, w);
	}

	private float clampHeight(float height) {
		float floor = Math.max(userMinHeight, headerHeight() + (chromeVisible ? MIN_CONTENT_HEIGHT : 1));
		float h = height;
		if (userMaxHeight > 0) {
			h = Math.min(h, userMaxHeight);
		}
		return Math.max(floor, h);
	}

	/** The world rectangle {x, y, width, height} the mode dictates, or null for a free floating window. */
	private float[] modeRect() {
		if (frameHost != null) {
			return isViewportDriven() ? viewRect(false) : null;
		}
		if (mode == WindowMode.MAXIMIZED) {
			return viewRect(true);
		}
		if (mode.isFullscreen()) {
			return viewRect(false);
		}
		return null;
	}

	/** The panel (or its workspace, without the host's chrome) in this window's world coordinates. */
	private float[] viewRect(boolean workspace) {
		Camera camera = getCamera();
		GraphicsPanel panel = graphicsPanel;
		if (camera == null || panel == null || panel.getWidth() <= 0 || panel.getHeight() <= 0) {
			return null;
		}
		Insets insets = workspace ? panel.getWorkspaceInsets() : new Insets(0, 0, 0, 0);
		if (insets == null) {
			insets = new Insets(0, 0, 0, 0);
		}
		float zoom = Math.max(0.0001f, camera.zoom);
		float left = camera.x - panel.getWidth() / (2f * zoom) + insets.left / zoom;
		float top = camera.y - panel.getHeight() / (2f * zoom) + insets.top / zoom;
		float width = Math.max(1, (panel.getWidth() - insets.left - insets.right) / zoom);
		float height = Math.max(1, (panel.getHeight() - insets.top - insets.bottom) / zoom);
		return new float[] { left, top, width, height };
	}

	/** Picks the canvas to fill the window with: the only visible content, alone or in its row. */
	private void findFillTarget() {
		CanvasDisplay found = fillCanvas ? soleCanvas() : null;
		CanvasDisplay previous = fillTarget;
		if (previous != null && previous != found) {
			previous.setFillSize(0, 0);
			previous.tetherNudge = null;
		}
		fillTarget = found;
	}

	private CanvasDisplay soleCanvas() {
		Display only = null;
		for (Display child : childSnapshot()) {
			if (child == null || child == headerSpacer || child.isDestroyed()) {
				continue;
			}
			boolean hidden = minimized ? Boolean.TRUE.equals(hiddenBeforeMinimize.get(child))
					: (child.hidden || !child.visible);
			if (hidden) {
				continue;
			}
			if (only != null) {
				return null;
			}
			only = child;
		}
		if (only instanceof CanvasDisplay canvas) {
			return canvas;
		}
		if (only instanceof Row row) {
			CanvasDisplay inRow = null;
			for (Display child : snapshot(row.children)) {
				if (child == null || child.isDestroyed()) {
					continue;
				}
				if (inRow != null || !(child instanceof CanvasDisplay canvas)) {
					return null;
				}
				inRow = canvas;
			}
			return inRow;
		}
		return null;
	}

	/** Sizes a filling canvas to the content area and pins it to the area's top-left corner. */
	private void layoutContent() {
		CanvasDisplay target = fillTarget;
		if (target == null) {
			return;
		}
		// Nothing to scroll while the canvas fits exactly.
		scrollTarget = 0;
		getScrollVector().set(0, 0);
		scrollable = false;
		if (minimized) {
			return;
		}
		int inset = contentInset();
		int header = headerHeight();
		float width = minimumWidth > 0 ? minimumWidth : bounds.size.x;
		float height = minimumHeight > 0 ? minimumHeight : bounds.size.y;
		target.setFillSize(Math.max(1, width - 2 * inset), Math.max(1, height - header - inset));
		// Where the container layout puts the canvas, relative to the window; the nudge moves it to the corner.
		float x = 0, y = 0;
		Display parent = target.getTether();
		if (parent instanceof Row row && parent != this) {
			row.resize();
			if (row.tetherOffset != null) {
				x += row.tetherOffset.x;
				y += row.tetherOffset.y;
			}
			if (row.tetherNudge != null) {
				x += row.tetherNudge.x;
				y += row.tetherNudge.y;
			}
		}
		if (target.tetherOffset != null) {
			x += target.tetherOffset.x;
			y += target.tetherOffset.y;
		}
		target.tetherNudge = new Vector2D(inset - x, header - y);
	}

	/** Built apps: the OS window follows the content size until the user resizes it. */
	private void syncFrame() {
		if (frameHost == null) {
			return;
		}
		JFrame frame = frameHost.frame;
		if (frame == null) {
			return;
		}
		if (!frameResizableApplied && !mode.isFullscreen()) {
			frameResizableApplied = true;
			boolean wantResizable = resizable;
			SwingUtilities.invokeLater(() -> {
				if (!frameHost.getWindowMode().isFullscreen() && frame.isResizable() != wantResizable) {
					frame.setResizable(wantResizable);
				}
			});
		}
		if (!isViewportDriven() || mode != WindowMode.WINDOWED || (resizable && frameUserSized)
				|| System.nanoTime() - modeChangedNanos < MODE_SETTLE_NANOS) {
			return;
		}
		Dimension natural = naturalContentSize();
		if (natural == null) {
			return;
		}
		Insets insets = frame.getInsets();
		Dimension wanted = new Dimension(natural.width + insets.left + insets.right,
				natural.height + insets.top + insets.bottom);
		if (wanted.equals(lastFrameSizeRequest)) {
			return;
		}
		lastFrameSizeRequest = wanted;
		SwingUtilities.invokeLater(() -> {
			if (frameHost.getWindowMode() != WindowMode.WINDOWED || frameHost.frame != frame) {
				return;
			}
			if (!frame.getSize().equals(wanted)) {
				frame.setSize(wanted);
			}
			if (resizable) {
				Dimension minimum = minimumFrameSize(insets);
				frame.setMinimumSize(minimum);
			}
			if (!frameCentered) {
				frameCentered = true;
				frame.setLocationRelativeTo(null);
			}
		});
	}

	private Dimension minimumFrameSize(Insets insets) {
		int width = Math.max(160, Math.round(Math.max(0, userMinWidth)));
		int height = Math.max(120, Math.round(Math.max(0, userMinHeight)));
		return new Dimension(width + insets.left + insets.right, height + insets.top + insets.bottom);
	}

	/** The size the content asks for: the canvas's own size, or the column's natural size within the limits. */
	private Dimension naturalContentSize() {
		CanvasDisplay target = fillTarget;
		if (target != null) {
			return new Dimension(Math.max(1, Math.round(target.getPreferredWidth())),
					Math.max(1, Math.round(target.getPreferredHeight())));
		}
		float width = 0;
		for (Display child : childSnapshot()) {
			if (child == null || child.hidden || child.isDestroyed() || child == headerSpacer) {
				continue;
			}
			if (child instanceof ContainerDisplay container && container.getChildren().isEmpty()) {
				continue;
			}
			float w = child.getBorder() != null ? child.getBorder().getBounds().getWidth() : child.bounds.size.x;
			width = Math.max(width, w);
		}
		float height = getHeightAtIndex(children.size());
		if (userMinWidth > 0) {
			width = Math.max(width, userMinWidth);
		}
		if (userMaxWidth > 0) {
			width = Math.min(width, userMaxWidth);
		}
		if (userMinHeight > 0) {
			height = Math.max(height, userMinHeight);
		}
		if (userMaxHeight > 0) {
			height = Math.min(height, userMaxHeight);
		}
		if (width <= 0 || height <= 0) {
			return null;
		}
		return new Dimension(Math.round(width), Math.round(height));
	}

	private void watchFrame(Window host) {
		SwingUtilities.invokeLater(() -> {
			JFrame frame = host.frame;
			if (frame == null) {
				return;
			}
			frame.addComponentListener(new ComponentAdapter() {
				@Override
				public void componentResized(ComponentEvent e) {
					Dimension requested = lastFrameSizeRequest;
					boolean settled = System.nanoTime() - modeChangedNanos > MODE_SETTLE_NANOS;
					if (requested != null && settled && !host.isApplyingWindowMode()
							&& host.getWindowMode() == WindowMode.WINDOWED && !frame.getSize().equals(requested)) {
						frameUserSized = true;
					}
				}
			});
		});
	}

	// ------------------------------------------------------------------
	// Chrome interaction (in-panel)
	// ------------------------------------------------------------------

	@Override
	protected boolean containsInteractivePoint(Vector2D point) {
		if (point == null) {
			return false;
		}
		if (bounds.contains(point)) {
			return true;
		}
		// The resize band reaches a little outside the window, where the mouse is not over its content.
		return canResizeByEdges() && edgeAt(point.x - bounds.position.x, point.y - bounds.position.y) != Edge.NONE;
	}

	private boolean canResizeByEdges() {
		return resizable && showChrome() && mode == WindowMode.WINDOWED && !minimized && frameHost == null;
	}

	private Edge edgeAt(float x, float y) {
		float width = bounds.size.x;
		float height = bounds.size.y;
		if (x < -RESIZE_OUTSIDE || y < -RESIZE_OUTSIDE || x > width + RESIZE_OUTSIDE || y > height + RESIZE_OUTSIDE) {
			return Edge.NONE;
		}
		boolean west = x <= RESIZE_INSIDE;
		boolean east = x >= width - RESIZE_INSIDE;
		boolean north = y <= RESIZE_INSIDE;
		boolean south = y >= height - RESIZE_INSIDE;
		// Corners are easier to grab with a larger target.
		int corner = RESIZE_INSIDE + 10;
		if ((north || south) && x <= corner) {
			west = true;
		}
		if ((north || south) && x >= width - corner) {
			east = true;
		}
		if ((west || east) && y <= corner) {
			north = true;
		}
		if ((west || east) && y >= height - corner) {
			south = true;
		}
		if (north && west) {
			return Edge.NW;
		}
		if (north && east) {
			return Edge.NE;
		}
		if (south && west) {
			return Edge.SW;
		}
		if (south && east) {
			return Edge.SE;
		}
		if (north) {
			return Edge.N;
		}
		if (south) {
			return Edge.S;
		}
		if (west) {
			return Edge.W;
		}
		if (east) {
			return Edge.E;
		}
		return Edge.NONE;
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!showChrome() || button != ButtonType.LEFT || !isHovered()) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		Edge edge = canResizeByEdges() ? edgeAt(local.x, local.y) : Edge.NONE;
		if (edge != Edge.NONE) {
			bringToFront();
			takeFocus();
			resizeEdge = edge;
			resizeStartMouse = mouse.clone();
			resizeStartX = bounds.position.x;
			resizeStartY = bounds.position.y;
			resizeStartW = bounds.size.x;
			resizeStartH = bounds.size.y;
			return;
		}
		if (closeBounds.contains(local.x, local.y)) {
			destroy();
			return;
		}
		if (resizable && maximizeBounds.contains(local.x, local.y)) {
			toggleMaximized();
			return;
		}
		if (minimizeBounds.contains(local.x, local.y)) {
			pendingMinimizeToggle = true;
			return;
		}
		if (titleBarBounds.contains(local.x, local.y)) {
			bringToFront();
			takeFocus();
			long now = System.nanoTime();
			boolean doubleClick = now - lastTitleClickNanos < DOUBLE_CLICK_NANOS;
			lastTitleClickNanos = doubleClick ? 0 : now;
			if (doubleClick && resizable) {
				toggleMaximized();
				return;
			}
			if (mode == WindowMode.MAXIMIZED) {
				// Dragging a maximized window's title restores it under the pointer, like an OS window.
				restoreDragArmed = true;
				restoreDragStart = mouse.clone();
				restoreDragRatio = local.x / Math.max(1f, bounds.size.x);
				dragOffset = new Vector2D(0, local.y);
				return;
			}
			dragOffset = local;
			draggingTitleBar = true;
			userPositioned = true;
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			draggingTitleBar = false;
			resizeEdge = Edge.NONE;
			restoreDragArmed = false;
		}
	}

	private void continueRestoreDrag() {
		Vector2D mouse = getCamera().getWorldMouse();
		if (mode != WindowMode.MAXIMIZED) {
			restoreDragArmed = false;
			return;
		}
		if (mouse.sub(restoreDragStart).length() < 5) {
			return;
		}
		restoreDragArmed = false;
		float width = restoreWidth > 0 ? restoreWidth : lastWindowedWidth;
		dragOffset = new Vector2D(Math.max(24, Math.min(width - 24, restoreDragRatio * width)), dragOffset.y);
		draggingTitleBar = true;
		userPositioned = true;
		applyMode(WindowMode.WINDOWED);
	}

	private void applyResize() {
		Vector2D mouse = getCamera().getWorldMouse();
		float dx = mouse.x - resizeStartMouse.x;
		float dy = mouse.y - resizeStartMouse.y;
		float width = resizeStartW;
		float height = resizeStartH;
		if (resizeEdge.east()) {
			width = resizeStartW + dx;
		} else if (resizeEdge.west()) {
			width = resizeStartW - dx;
		}
		if (resizeEdge.south()) {
			height = resizeStartH + dy;
		} else if (resizeEdge.north()) {
			height = resizeStartH - dy;
		}
		width = clampWidth(width);
		height = clampHeight(height);
		float x = resizeEdge.west() ? resizeStartX + resizeStartW - width : resizeStartX;
		float y = resizeEdge.north() ? resizeStartY + resizeStartH - height : resizeStartY;
		explicitWidth = width;
		explicitHeight = height;
		bounds.position.x = x;
		bounds.position.y = y;
		userPositioned = true;
	}

	private void setMinimized(boolean minimize) {
		if (minimize == minimized) {
			return;
		}
		minimized = minimize;
		if (minimize) {
			hideContentChildren();
		} else {
			for (Map.Entry<Display, Boolean> entry : hiddenBeforeMinimize.entrySet()) {
				if (!entry.getKey().isDestroyed()) {
					entry.getKey().hidden = entry.getValue();
				}
			}
			hiddenBeforeMinimize.clear();
		}
		resize(true);
	}

	private void hideContentChildren() {
		for (Display child : childSnapshot()) {
			if (child == null || child == headerSpacer) {
				continue;
			}
			hiddenBeforeMinimize.putIfAbsent(child, child.hidden);
			child.hidden = true;
		}
	}

	private void updateHoverCursor() {
		java.awt.Point local = localMouse();
		Edge edge = resizeEdge != Edge.NONE ? resizeEdge
				: (canResizeByEdges() ? edgeAt(local.x, local.y) : Edge.NONE);
		if (edge != Edge.NONE) {
			hoverCursor = Cursor.getPredefinedCursor(edge.cursor);
		} else if (closeBounds.contains(local) || minimizeBounds.contains(local)
				|| (resizable && maximizeBounds.contains(local))) {
			hoverCursor = graphicsPanel.getHand();
		} else if (draggingTitleBar || (titleBarBounds.contains(local) && mode == WindowMode.WINDOWED)) {
			hoverCursor = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR);
		} else {
			hoverCursor = graphicsPanel.getDef();
		}
	}

	private void positionDuringInitialLayout() {
		if (frameHost != null || mode != WindowMode.WINDOWED) {
			return;
		}
		if (userPositioned || (initialPositionApplied && System.nanoTime() - createdAtNanos > SETTLE_NANOS)) {
			return;
		}
		float offsetX = requestedOffset(requestedX, graphicsPanel.getWidth());
		float offsetY = requestedOffset(requestedY, graphicsPanel.getHeight());
		bounds.position.x = getCamera().x - bounds.size.x / 2f + offsetX;
		bounds.position.y = getCamera().y - bounds.size.y / 2f + offsetY;
		initialPositionApplied = true;
	}

	private static float requestedOffset(Number requested, int viewportSize) {
		if (requested == null) {
			return 0;
		}
		float value = requested.floatValue();
		return value > -1f && value < 1f ? value * viewportSize / 2f : value;
	}

	private void constrainTitleBarToView() {
		float zoom = Math.max(0.0001f, getCamera().zoom);
		float halfWidth = graphicsPanel.getWidth() / zoom / 2f;
		float halfHeight = graphicsPanel.getHeight() / zoom / 2f;
		float left = getCamera().x - halfWidth;
		float right = getCamera().x + halfWidth;
		float top = getCamera().y - halfHeight;
		float bottom = getCamera().y + halfHeight;
		float visibleTitleWidth = Math.min(140f, Math.max(80f, bounds.size.x));
		bounds.position.x = Math.max(left - bounds.size.x + visibleTitleWidth,
				Math.min(right - visibleTitleWidth, bounds.position.x));
		bounds.position.y = Math.max(top, Math.min(bottom - HEADER_HEIGHT, bounds.position.y));
	}

	private void updateControlBounds() {
		int width = Math.max(1, Math.round(bounds.size.x));
		int y = (HEADER_HEIGHT - BUTTON_SIZE) / 2;
		int right = width - 18;
		if (mode == WindowMode.MAXIMIZED && frameHost == null && graphicsPanel instanceof TitleBarHost host) {
			float zoom = Math.max(0.0001f, getCamera().zoom);
			right -= (int) Math.ceil(host.maximizedTitleBarRightInset() / zoom);
		}
		closeBounds.setBounds(right - BUTTON_SIZE, y, BUTTON_SIZE, BUTTON_SIZE);
		int next = closeBounds.x;
		if (resizable) {
			maximizeBounds.setBounds(next - BUTTON_SIZE - BUTTON_GAP, y, BUTTON_SIZE, BUTTON_SIZE);
			next = maximizeBounds.x;
		} else {
			maximizeBounds.setBounds(0, 0, 0, 0);
		}
		minimizeBounds.setBounds(next - BUTTON_SIZE - BUTTON_GAP, y, BUTTON_SIZE, BUTTON_SIZE);
		titleBarBounds.setBounds(0, 0, width, HEADER_HEIGHT);
	}

	private void updateContentClips() {
		int headerHeight = headerHeight();
		double clipX, clipY, clipWidth, clipHeight;
		if (fillTarget != null) {
			int inset = contentInset();
			float width = minimumWidth > 0 ? minimumWidth : bounds.size.x;
			float height = minimumHeight > 0 ? minimumHeight : bounds.size.y;
			clipX = bounds.position.x + inset;
			clipY = bounds.position.y + headerHeight;
			clipWidth = Math.max(0, width - 2 * inset);
			clipHeight = Math.max(0, height - headerHeight - inset);
		} else {
			float contentHeight = getHeightAtIndex(children.size());
			boolean scrolls = maximumHeight >= 0 && contentHeight > getViewportHeight();
			int inset = showChrome() ? 1 : 0;
			clipX = bounds.position.x + inset;
			clipY = bounds.position.y + headerHeight + inset;
			clipWidth = Math.max(0, bounds.size.x - (scrolls ? 14 : 2 * inset));
			clipHeight = Math.max(0, bounds.size.y - headerHeight - 2 * inset);
		}
		for (Display child : childSnapshot()) {
			if (child == null || child == headerSpacer) {
				continue;
			}
			if (child.clip == null) {
				child.clip = new Rectangle.Double();
			}
			child.clip.setRect(clipX, clipY, clipWidth, clipHeight);
		}
	}

	/**
	 * A maximized or full-screen window in a panel is raised above the host's
	 * own chrome, with everything in it; a floating window goes back to its
	 * normal layer.
	 */
	private void updateElevation() {
		int base = frameHost == null && mode != WindowMode.WINDOWED ? RAISED_ELEVATION : 0;
		if (base == 0) {
			if (!raisedElevations.isEmpty()) {
				for (Map.Entry<Display, Integer> entry : raisedElevations.entrySet()) {
					entry.getKey().elevation = entry.getValue();
				}
				raisedElevations.clear();
			}
			return;
		}
		raisedElevations.keySet().removeIf(Display::isDestroyed);
		raise(this, base, 0);
		if (hint != null) {
			hint.elevation = base + 1;
		}
	}

	private void raise(Display display, int base, int depth) {
		if (display == null || depth > 64) {
			return;
		}
		Integer original = raisedElevations.get(display);
		if (original == null) {
			original = display.elevation;
			raisedElevations.put(display, original);
		}
		display.elevation = Math.max(original, base);
		if (display instanceof ContainerDisplay container) {
			for (Display child : snapshot(container.getChildren())) {
				raise(child, base, depth + 1);
			}
		}
	}

	private void updateHint() {
		boolean show = frameHost == null && mode.isFullscreen() && System.nanoTime() < hintUntilNanos;
		if (!show) {
			if (hint != null) {
				hint.hidden = true;
			}
			return;
		}
		if (hint == null) {
			hint = new HintOverlay(graphicsPanel, getCamera());
		}
		hint.hidden = false;
		hint.elevation = RAISED_ELEVATION + 1;
		hint.untilNanos = hintUntilNanos;
		hint.text = fullscreenKey ? "Press Esc or F11 to exit full screen" : "Press Esc to exit full screen";
		hint.bounds.size.set(HintOverlay.WIDTH, HintOverlay.HEIGHT);
		hint.bounds.position.set(bounds.position.x + (bounds.size.x - HintOverlay.WIDTH) / 2f,
				bounds.position.y + 28);
	}

	private java.awt.Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new java.awt.Point((int) mouse.x, (int) mouse.y);
	}

	// ------------------------------------------------------------------
	// Painting helpers
	// ------------------------------------------------------------------

	private enum ButtonKind {
		MINIMIZE, MAXIMIZE, CLOSE
	}

	private void drawWindowButton(Graphics2D graphics, Rectangle button, ButtonKind kind) {
		boolean hovered = isHovered() && button.contains(localMouse());
		NeoWindowChrome.control(graphics, button, hovered ? 1f : 0f, kind == ButtonKind.CLOSE);
		int centerX = button.x + button.width / 2;
		int centerY = button.y + button.height / 2;
		switch (kind) {
		case CLOSE -> { } // Drawn by the shared window controls.
		case MAXIMIZE -> {
			if (mode == WindowMode.MAXIMIZED) {
				// Restore: two overlapping squares.
				graphics.drawRect(centerX - 5, centerY - 2, 8, 8);
				graphics.drawLine(centerX - 2, centerY - 5, centerX + 6, centerY - 5);
				graphics.drawLine(centerX + 6, centerY - 5, centerX + 6, centerY + 3);
			} else {
				graphics.drawRect(centerX - 5, centerY - 5, 10, 10);
			}
		}
		case MINIMIZE -> {
			if (minimized) {
				graphics.drawLine(centerX - 5, centerY, centerX + 5, centerY);
				graphics.drawLine(centerX, centerY - 5, centerX, centerY + 5);
			} else {
				graphics.drawLine(centerX - 5, centerY + 3, centerX + 5, centerY + 3);
			}
		}
		}
	}

	private void drawScrollbar(Graphics2D graphics, int width, int height) {
		float contentHeight = getHeightAtIndex(children.size());
		if (minimized || maximumHeight < 0 || contentHeight <= getViewportHeight()) {
			return;
		}
		int trackY = HEADER_HEIGHT + 10;
		int trackHeight = Math.max(1, height - HEADER_HEIGHT - 20);
		float visibleContent = Math.max(1, getViewportHeight() - HEADER_HEIGHT);
		// Column lets content scroll past its end by the overscroll margin; the thumb covers that range too.
		float totalContent = Math.max(visibleContent, contentHeight - HEADER_HEIGHT) + overscroll;
		int thumbHeight = Math.min(trackHeight,
				Math.max(28, Math.round(trackHeight * visibleContent / totalContent)));
		float maximumScroll = Math.max(1f, totalContent - visibleContent);
		float scrollProgress = Math.max(0f, Math.min(1f, -getScrollVector().y / maximumScroll));
		int thumbY = trackY + Math.round((trackHeight - thumbHeight) * scrollProgress);
		graphics.setColor(BORDER);
		graphics.fillRoundRect(width - 10, trackY, 4, trackHeight, 4, 4);
		graphics.setColor(MUTED);
		graphics.fillRoundRect(width - 10, thumbY, 4, thumbHeight, 4, 4);
	}

	// ------------------------------------------------------------------
	// Fullscreen keys (one handler per panel)
	// ------------------------------------------------------------------

	private static void installFullscreenKeys(GraphicsPanel panel) {
		if (panel == null) {
			return;
		}
		synchronized (KEYS_INSTALLED) {
			if (KEYS_INSTALLED.containsKey(panel)) {
				return;
			}
			KEYS_INSTALLED.put(panel, Boolean.TRUE);
		}
		Predicate<KeyEvent> interceptor = e -> handleFullscreenKey(panel, e);
		panel.addKeyInterceptor(interceptor);
	}

	private static boolean handleFullscreenKey(GraphicsPanel panel, KeyEvent e) {
		int code = e.getKeyCode();
		boolean toggle = code == KeyEvent.VK_F11
				|| (!Settings.isMac() && code == KeyEvent.VK_ENTER && e.isAltDown() && !e.isControlDown())
				|| (Settings.isMac() && code == KeyEvent.VK_F && e.isMetaDown() && e.isControlDown());
		if (toggle) {
			AppWindowDisplay target = keyTarget(panel);
			if (target == null) {
				// No graph window wants the key: the host's own shortcut applies.
				return false;
			}
			if (e.getID() == KeyEvent.KEY_PRESSED) {
				target.toggleFullscreen();
			}
			return true;
		}
		if (code == KeyEvent.VK_ESCAPE && e.getID() == KeyEvent.KEY_PRESSED) {
			// In the editor, Escape always leaves a graph's full screen, so it can never trap the user.
			for (AppWindowDisplay window : windowsOn(panel)) {
				if (window.frameHost == null && window.getMode().isFullscreen()) {
					window.exitFullscreen();
					return true;
				}
			}
		}
		return false;
	}

	/** The window the fullscreen key goes to: the full-screen one, else the frontmost that accepts it. */
	private static AppWindowDisplay keyTarget(GraphicsPanel panel) {
		List<AppWindowDisplay> windows = windowsOn(panel);
		for (AppWindowDisplay window : windows) {
			if (window.fullscreenKey && window.getMode().isFullscreen()) {
				return window;
			}
		}
		for (int i = windows.size() - 1; i >= 0; i--) {
			AppWindowDisplay window = windows.get(i);
			if (window.fullscreenKey) {
				return window;
			}
		}
		return null;
	}

	/** Live, visible windows on a panel, back to front. */
	private static List<AppWindowDisplay> windowsOn(GraphicsPanel panel) {
		List<AppWindowDisplay> windows = new ArrayList<>();
		if (panel == null) {
			return windows;
		}
		Display[] displays;
		List<Display> list = panel.getDisplays();
		if (list instanceof GraphicsPanel.DisplayList displayList) {
			displays = displayList.snapshot();
		} else {
			displays = snapshot(list).toArray(new Display[0]);
		}
		for (Display display : displays) {
			if (display instanceof AppWindowDisplay window && !window.isDestroyed()
					&& window.isEffectivelyVisible()) {
				windows.add(window);
			}
		}
		return windows;
	}

	private List<Display> childSnapshot() {
		return snapshot(children);
	}

	/** A copy of a list another thread may be changing. */
	private static <T> List<T> snapshot(List<T> list) {
		for (int attempt = 0; attempt < 4; attempt++) {
			try {
				return new ArrayList<>(list);
			} catch (RuntimeException concurrentChange) {
				// Retry.
			}
		}
		return new ArrayList<>();
	}

	/** "Press Esc to exit full screen", fading out above a full-screen window. */
	private static final class HintOverlay extends Display {
		static final int WIDTH = 340;
		static final int HEIGHT = 40;
		volatile String text = "";
		volatile long untilNanos;

		HintOverlay(GraphicsPanel panel, Camera camera) {
			super(panel, camera, new com.jinteractive.gui.Box(0, 0, WIDTH, HEIGHT));
			hoverable = false;
			focusable = false;
			movable = false;
			canMove = false;
		}

		@Override
		public void draw(Graphics2D graphics) {
			long remaining = untilNanos - System.nanoTime();
			if (remaining <= 0) {
				return;
			}
			float alpha = Math.min(1f, remaining / 500_000_000f);
			RenderingHints oldHints = graphics.getRenderingHints();
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			try {
				graphics.setColor(withAlpha(new Color(12, 12, 12), 0.85f * alpha));
				graphics.fillRoundRect(0, 0, WIDTH, HEIGHT, HEIGHT, HEIGHT);
				graphics.setColor(withAlpha(BORDER, alpha));
				graphics.drawRoundRect(0, 0, WIDTH - 1, HEIGHT - 1, HEIGHT, HEIGHT);
				graphics.setFont(Fonts.FONT_SMALL.deriveFont(14f));
				FontMetrics metrics = graphics.getFontMetrics();
				String value = text == null ? "" : text;
				graphics.setColor(withAlpha(TEXT, alpha));
				graphics.drawString(value, (WIDTH - metrics.stringWidth(value)) / 2,
						(HEIGHT - metrics.getHeight()) / 2 + metrics.getAscent());
			} finally {
				graphics.setRenderingHints(oldHints);
			}
		}

		private static Color withAlpha(Color color, float alpha) {
			int a = Math.max(0, Math.min(255, Math.round(alpha * 255)));
			return new Color(color.getRed(), color.getGreen(), color.getBlue(), a);
		}

		@Override
		public void think(Float delta) {
		}

		@Override
		public void onFocus() {
		}

		@Override
		public void onMouseDown(Vector2D mouse, ButtonType button) {
		}

		@Override
		public void onMouseUp(Vector2D mouse, ButtonType button) {
		}

		@Override
		public void onScroll(Vector2D mouse, int amount) {
		}
	}
}
