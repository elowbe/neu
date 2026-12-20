package com.neoloom.gui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Desktop;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.Icon;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * The open-file tab strip. Lays out, animates and hit-tests its tabs itself
 * rather than tethering a display per tab to a row, so dragging a tab to a new
 * slot, opening and closing all animate smoothly and never fight the row's own
 * layout pass.
 * <p>
 * Tabs are keyed by an arbitrary object (Neu uses its graphs) and read their
 * state through a {@link TabModel}; everything the user does comes back out
 * through the callback fields.
 */
public class TabBarDisplay extends Display {
	private static final long serialVersionUID = 1L;

	/** What the bar needs to know about one tab. Polled every tick, so keep it cheap. */
	public interface TabModel {
		String title();

		/** Absolute file path, or null for an unsaved new graph. */
		default String path() {
			return null;
		}

		boolean unsaved();

		default boolean running() {
			return false;
		}

		default float progress() {
			return 0f;
		}

		default boolean agentRunning() {
			return false;
		}

		default boolean closable() {
			return true;
		}

		/** False once the tab's content is gone; the tab then animates out on its own. */
		default boolean alive() {
			return true;
		}
	}

	public static final int HEIGHT = 38;

	private static final int TAB_TOP = 5;
	private static final int TAB_HEIGHT = HEIGHT - 10;
	private static final int TAB_RADIUS = 16;
	private static final int MIN_TAB = 92;
	private static final int MAX_TAB = 236;
	private static final int GAP = 4;
	private static final int PAD_LEFT = 8;
	private static final int PAD_RIGHT = 8;
	private static final int NEW_BUTTON = 26;
	private static final int CLOSE_SIZE = 18;
	private static final float DRAG_THRESHOLD = 5f;
	private static final long DOUBLE_CLICK_NANOS = 400_000_000L;
	private static final boolean MAC = System.getProperty("os.name", "").toLowerCase().contains("mac");

	// The project panel's palette (NeuUI), so the two read as one surface
	private static final Color BAR = NeuUI.PANEL;
	private static final Color HAIRLINE = NeuUI.HAIRLINE;
	private static final Color ACTIVE_BORDER = NeuUI.HAIRLINE;
	private static final Color HOVER_FILL = NeuUI.HOVER;
	private static final Color SEPARATOR = NeuUI.DIVIDER;
	private static final Color TEXT = NeuUI.TEXT;
	/** Inactive titles, the same grey as the project panel's file names. */
	private static final Color TEXT_INACTIVE = new Color(0xA0A0AA);
	private static final Color TEXT_DIM = NeuUI.DIM;
	private static final Color UNSAVED = NeuUI.WARNING;
	private static final Color RUNNING = NeuUI.SUCCESS;
	private static final Color STOP = NeuUI.DANGER;
	/** The active tab's run/stop button, in place of its graph icon. */
	private static final int RUN_SIZE = 22;
	private static final Color CLOSE_HOVER = new Color(255, 255, 255, 26);

	private static final Icon PLUS_ICON;
	private static final Icon PLUS_ICON_HOVER;
	private static final Map<Integer, Icon> GRAPH_ICONS = new HashMap<>();

	static {
		IconFontSwing.register(FontAwesome.getIconFont());
		PLUS_ICON = IconFontSwing.buildIcon(FontAwesome.PLUS, 11, TEXT_INACTIVE);
		PLUS_ICON_HOVER = IconFontSwing.buildIcon(FontAwesome.PLUS, 11, TEXT);
	}

	private static Icon graphIcon(Color color) {
		synchronized (GRAPH_ICONS) {
			return GRAPH_ICONS.computeIfAbsent(color.getRGB(),
					rgb -> IconFontSwing.buildIcon(FontAwesome.SITEMAP, 12, new Color(rgb, true)));
		}
	}

	/** One tab's layout and animation state, plus the model values polled for it. */
	private static final class Tab {
		final Object key;
		final TabModel model;
		// Content-space layout (before scrolling); x < 0 means "not placed yet"
		float x = -1f, width;
		float targetX, targetWidth;
		float hover;
		boolean closing;
		// Polled from the model on the update thread
		volatile String title = "";
		volatile String path;
		volatile boolean unsaved, running, agentRunning, closable = true;
		volatile float progress;

		Tab(Object key, TabModel model) {
			this.key = key;
			this.model = model;
		}

		void poll() {
			try {
				String t = model.title();
				title = t == null ? "" : t;
				path = model.path();
				unsaved = model.unsaved();
				running = model.running();
				progress = model.progress();
				agentRunning = model.agentRunning();
				closable = model.closable();
				if (!model.alive()) {
					closing = true;
				}
			} catch (Exception e) {
				// A model that throws mid-teardown just keeps its last values
			}
		}
	}

	// Callbacks
	public Consumer<Object> onSelect;
	public Consumer<Object> onClose;
	/** Closes several tabs at once (Close Others and friends); falls back to onClose per tab. */
	public Consumer<List<Object>> onCloseMany;
	public Runnable onNewTab;
	/** Fired once a drag drops a tab into a new slot, with every key in its new order. */
	public Consumer<List<Object>> onReorder;
	public Supplier<Object> activeKey;
	public Runnable onReopenClosed;
	public BooleanSupplier canReopenClosed;
	/** Runs the active tab's graph, from the play button on that tab. */
	public Runnable onRun;
	/** Stops the active tab's graph, from the same button while it runs. */
	public Runnable onStop;
	/**
	 * Where the active tab's run button is, in this bar's camera space; empty
	 * when no tab is active. Updated every frame, so tutorials can point at it.
	 */
	public final Box runControlBounds = new Box(0, 0, 0, 0);

	private final Object lock = new Object();
	private volatile List<Tab> tabs = Collections.emptyList();
	private final float y;

	// Scrolling for when the tabs don't fit
	/** Width kept clear at the bar's right end for displays pinned over it. */
	public volatile int reservedRight;
	/** Width taken from the bar's left end by a side panel (the project panel); the strip starts after it. */
	public volatile int insetLeft;
	private float scroll, scrollTarget, contentWidth, stripWidth;
	private Object lastActive;

	// Pointer state
	private volatile Tab pressedTab, pressedClose, pressedMiddle;
	private volatile boolean pressedNew;
	private volatile Tab pressedRun;
	private float runHover;
	private volatile boolean dragging;
	private float pressX, grabOffset, dragX;
	private List<Object> orderAtPress;
	private long lastEmptyClickNanos;
	private Tab hoveredTab;
	private float hoverTime;
	private float newHover;

	private long lastFrameNanos;
	private Font fontBase;
	private Font titleFont, tooltipFont;
	private FontMetrics titleMetrics;
	private TabContextMenu contextMenu;

	public TabBarDisplay(GraphicsPanel panel, Camera camera, float y) {
		super(panel, camera, new Box(0, 0, 1, HEIGHT));
		this.y = y;
		focusable = false;
		movable = false;
		elevation = 3;
		panel.addDisplay(this);
		syncBounds();
	}

	// Public API

	public void addTab(Object key, TabModel model) {
		synchronized (lock) {
			for (Tab tab : tabs) {
				if (tab.key == key && !tab.closing)
					return;
			}
			Tab tab = new Tab(key, model);
			tab.poll();
			List<Tab> updated = new ArrayList<>(tabs);
			updated.add(tab);
			tabs = updated;
		}
	}

	/** Animates the tab for {@code key} out of the bar. */
	public void removeTab(Object key) {
		for (Tab tab : tabs) {
			if (tab.key == key)
				tab.closing = true;
		}
	}

	public boolean contains(Object key) {
		for (Tab tab : tabs) {
			if (tab.key == key && !tab.closing)
				return true;
		}
		return false;
	}

	/** Open tab keys in display order. */
	public List<Object> keys() {
		List<Object> keys = new ArrayList<>();
		for (Tab tab : tabs) {
			if (!tab.closing)
				keys.add(tab.key);
		}
		return keys;
	}

	/** Selects the tab {@code offset} places from the active one, wrapping around. */
	public void selectRelative(int offset) {
		List<Object> keys = keys();
		if (keys.isEmpty() || onSelect == null)
			return;
		int index = keys.indexOf(active());
		int next = Math.floorMod((index < 0 ? 0 : index) + offset, keys.size());
		onSelect.accept(keys.get(next));
	}

	/** Selects the tab at {@code index}; the last tab for any index past the end. */
	public void selectIndex(int index) {
		List<Object> keys = keys();
		if (keys.isEmpty() || onSelect == null)
			return;
		onSelect.accept(keys.get(Math.max(0, Math.min(index, keys.size() - 1))));
	}

	private Object active() {
		return activeKey == null ? null : activeKey.get();
	}

	// Layout

	private void syncBounds() {
		int inset = Math.max(0, Math.min(insetLeft, graphicsPanel.getWidth() - 120));
		bounds.size.x = Math.max(1, graphicsPanel.getWidth() - inset);
		bounds.size.y = HEIGHT;
		bounds.position.set(-graphicsPanel.getWidth() / 2 + inset, -graphicsPanel.getHeight() / 2 + y);
	}

	private void ensureFonts() {
		Font base = Neu.font_small;
		if (base == fontBase && titleMetrics != null)
			return;
		fontBase = base;
		titleFont = base.deriveFont(Font.PLAIN, 13f);
		tooltipFont = NeuUI.smallFont();
		titleMetrics = graphicsPanel.getFontMetrics(titleFont);
	}

	private float naturalWidth(Tab tab) {
		// left pad + icon + gap + title + gap + close button + right pad
		return Math.max(MIN_TAB, Math.min(MAX_TAB, titleMetrics.stringWidth(tab.title) + 72));
	}

	/**
	 * Works out every tab's slot. Tabs shrink toward {@link #MIN_TAB} to fit the
	 * window; past that the strip scrolls. Closing tabs keep their shrinking width
	 * so their neighbours slide in rather than jump.
	 */
	private void computeTargets() {
		ensureFonts();
		List<Tab> list = tabs;
		stripWidth = Math.max(60, bounds.size.x - PAD_LEFT - PAD_RIGHT - NEW_BUTTON - 8 - reservedRight);

		float naturalSum = 0;
		int live = 0;
		for (Tab tab : list) {
			if (!tab.closing) {
				naturalSum += naturalWidth(tab);
				live++;
			}
		}
		float gaps = Math.max(0, live - 1) * GAP;
		float fit = naturalSum + gaps > stripWidth && naturalSum > 0 ? (stripWidth - gaps) / naturalSum : 1f;

		float cursor = 0;
		for (Tab tab : list) {
			if (tab.closing) {
				tab.targetWidth = 0;
				tab.targetX = cursor;
				cursor += tab.width + GAP * Math.min(1f, tab.width / 24f);
			} else {
				tab.targetWidth = Math.round(Math.max(MIN_TAB, naturalWidth(tab) * fit));
				tab.targetX = cursor;
				cursor += tab.targetWidth + GAP;
			}
		}
		contentWidth = Math.max(0, cursor - GAP);
	}

	private void animate(float dt) {
		List<Tab> list = tabs;
		Tab dragged = dragging ? pressedTab : null;
		boolean removed = false;
		for (Tab tab : list) {
			if (tab.x < 0) {
				// First placement: grow open from its slot
				tab.x = tab.targetX;
				tab.width = 0;
			}
			tab.width = damp(tab.width, tab.targetWidth, 20f, dt);
			if (tab == dragged) {
				tab.x = dragX;
			} else {
				tab.x = damp(tab.x, tab.targetX, 18f, dt);
			}
			boolean hovered = tab == hoveredTab && !dragging;
			tab.hover = damp(tab.hover, hovered ? 1f : 0f, 22f, dt);
			if (tab.closing && tab.width < 1f) {
				removed = true;
			}
		}
		if (removed) {
			synchronized (lock) {
				List<Tab> kept = new ArrayList<>();
				for (Tab tab : tabs) {
					if (!(tab.closing && tab.width < 1f))
						kept.add(tab);
				}
				tabs = kept;
			}
		}

		// Keep the active tab in view whenever it changes
		Object active = active();
		if (active != lastActive) {
			lastActive = active;
			for (Tab tab : list) {
				if (tab.key == active && !tab.closing) {
					revealSlot(tab.targetX, tab.targetWidth);
				}
			}
		}
		float maxScroll = Math.max(0, contentWidth - stripWidth);
		scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
		scroll = damp(scroll, scrollTarget, 16f, dt);
		if (Math.abs(scroll - scrollTarget) < 0.25f)
			scroll = scrollTarget;
		newHover = damp(newHover, isNewButtonHovered() ? 1f : 0f, 22f, dt);
	}

	private void revealSlot(float x, float width) {
		if (x < scrollTarget) {
			scrollTarget = x;
		} else if (x + width > scrollTarget + stripWidth) {
			scrollTarget = x + width - stripWidth;
		}
	}

	private static float damp(float current, float target, float speed, float dt) {
		return current + (target - current) * (1f - (float) Math.exp(-speed * dt));
	}

	// Geometry helpers (local coordinates, relative to the bar's top-left)

	private float screenX(Tab tab) {
		return PAD_LEFT + tab.x - scroll;
	}

	private float stripRight() {
		return PAD_LEFT + stripWidth;
	}

	private float newButtonX() {
		return Math.min(PAD_LEFT + contentWidth - scroll + 6, stripRight() + 6);
	}

	private Rectangle2D.Float closeRect(Tab tab) {
		float sx = screenX(tab);
		return new Rectangle2D.Float(sx + tab.width - 8 - CLOSE_SIZE, TAB_TOP + (TAB_HEIGHT - CLOSE_SIZE) / 2f,
				CLOSE_SIZE, CLOSE_SIZE);
	}

	/** The run/stop button on the active tab, where its graph icon would be. */
	private Rectangle2D.Float runRect(Tab tab) {
		float sx = screenX(tab);
		return new Rectangle2D.Float(sx + 7, TAB_TOP + (TAB_HEIGHT - RUN_SIZE) / 2f, RUN_SIZE, RUN_SIZE);
	}

	private boolean showsRun(Tab tab) {
		return tab != null && !tab.closing && tab.key == active() && onRun != null && tab.width > 56;
	}

	private boolean isRunHit(Tab tab, float lx, float ly) {
		if (!showsRun(tab))
			return false;
		Rectangle2D.Float rect = runRect(tab);
		return lx >= rect.x - 3 && lx <= rect.x + rect.width + 3 && ly >= rect.y - 3
				&& ly <= rect.y + rect.height + 3;
	}

	private boolean isRunHovered(Tab tab) {
		if (!isHovered() || dragging)
			return false;
		Vector2D local = localMouse();
		return isRunHit(tab, local.x, local.y);
	}

	private boolean showsClose(Tab tab) {
		return tab.closable && tab.width > 64;
	}

	private Vector2D localMouse() {
		Vector2D mouse = getCamera().getWorldMouse();
		return new Vector2D(mouse.x - bounds.position.x, mouse.y - bounds.position.y);
	}

	private Tab tabAt(float lx, float ly) {
		if (ly < 0 || ly > HEIGHT || lx < PAD_LEFT || lx > stripRight())
			return null;
		List<Tab> list = tabs;
		Tab dragged = dragging ? pressedTab : null;
		if (dragged != null) {
			float sx = screenX(dragged);
			if (lx >= sx && lx <= sx + dragged.width)
				return dragged;
		}
		for (Tab tab : list) {
			if (tab.closing)
				continue;
			float sx = screenX(tab);
			if (lx >= sx && lx <= sx + tab.width)
				return tab;
		}
		return null;
	}

	private boolean isCloseHit(Tab tab, float lx, float ly) {
		if (tab == null || !showsClose(tab))
			return false;
		Rectangle2D.Float rect = closeRect(tab);
		rect.x -= 3;
		rect.y -= 3;
		rect.width += 6;
		rect.height += 6;
		return rect.contains(lx, ly);
	}

	private boolean isNewButtonHit(float lx, float ly) {
		float x = newButtonX();
		float top = (HEIGHT - NEW_BUTTON) / 2f;
		return lx >= x && lx <= x + NEW_BUTTON && ly >= top && ly <= top + NEW_BUTTON;
	}

	private boolean isNewButtonHovered() {
		if (!isHovered() || dragging)
			return false;
		Vector2D local = localMouse();
		return isNewButtonHit(local.x, local.y);
	}

	// Update thread

	@Override
	public void think(Float delta) {
		syncBounds();
		for (Tab tab : tabs) {
			tab.poll();
		}

		Vector2D local = localMouse();
		Tab hovered = isHovered() ? tabAt(local.x, local.y) : null;
		if (hovered != hoveredTab) {
			hoveredTab = hovered;
			hoverTime = 0;
		} else if (hovered != null) {
			hoverTime += delta;
		}

		if (pressedTab != null) {
			if (graphicsPanel.getInputController().lmd) {
				updateDrag(local.x, delta);
			} else {
				// The release never reached us (it landed outside the window)
				endDrag();
			}
		}

		if (dragging || hovered != null || isNewButtonHit(local.x, local.y) && isHovered()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
	}

	private void updateDrag(float mouseX, float delta) {
		Tab tab = pressedTab;
		if (tab == null || tab.closing)
			return;
		if (!dragging) {
			if (Math.abs(mouseX - pressX) < DRAG_THRESHOLD)
				return;
			dragging = true;
		}
		computeTargets();

		// Edge auto-scroll when the strip overflows
		float dt = Math.max(0f, Math.min(0.05f, delta));
		if (contentWidth > stripWidth) {
			if (mouseX < PAD_LEFT + 28)
				scrollTarget -= 700 * dt;
			else if (mouseX > stripRight() - 28)
				scrollTarget += 700 * dt;
			scrollTarget = Math.max(0, Math.min(contentWidth - stripWidth, scrollTarget));
		}

		// The tab follows the cursor, held where it was grabbed, within the strip
		float x = mouseX - PAD_LEFT + scroll - grabOffset;
		dragX = Math.max(0, Math.min(Math.max(0, contentWidth - tab.targetWidth), x));
		reorderTo(tab, dragX + tab.targetWidth / 2f);
	}

	/**
	 * Moves {@code tab} past each neighbour whose centre its own centre has
	 * crossed. Slots are recomputed after every move, so a fast drag across
	 * several tabs settles in one pass and differing widths can't make it flicker.
	 */
	private void reorderTo(Tab tab, float center) {
		for (int guard = 0; guard < 64; guard++) {
			List<Tab> list = tabs;
			int index = list.indexOf(tab);
			if (index < 0)
				return;
			Tab prev = neighbour(list, index, -1);
			Tab next = neighbour(list, index, 1);
			int target;
			if (next != null && center > next.targetX + next.targetWidth / 2f) {
				target = list.indexOf(next);
			} else if (prev != null && center < prev.targetX + prev.targetWidth / 2f) {
				target = list.indexOf(prev);
			} else {
				return;
			}
			synchronized (lock) {
				List<Tab> updated = new ArrayList<>(tabs);
				int from = updated.indexOf(tab);
				if (from < 0)
					return;
				updated.remove(from);
				updated.add(Math.max(0, Math.min(updated.size(), target)), tab);
				tabs = updated;
			}
			computeTargets();
		}
	}

	private static Tab neighbour(List<Tab> list, int index, int direction) {
		for (int i = index + direction; i >= 0 && i < list.size(); i += direction) {
			Tab candidate = list.get(i);
			if (!candidate.closing)
				return candidate;
		}
		return null;
	}

	private void endDrag() {
		boolean wasDragging = dragging;
		dragging = false;
		pressedTab = null;
		if (wasDragging) {
			List<Object> order = keys();
			if (orderAtPress != null && !order.equals(orderAtPress) && onReorder != null) {
				onReorder.accept(order);
			}
		}
		orderAtPress = null;
	}

	// Input

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isHovered())
			return;
		Vector2D local = localMouse();
		Tab tab = tabAt(local.x, local.y);

		if (button == ButtonType.LEFT) {
			if (isNewButtonHit(local.x, local.y)) {
				pressedNew = true;
				return;
			}
			if (tab == null) {
				// Double-click on empty space opens a new tab, as in a browser
				long now = System.nanoTime();
				if (now - lastEmptyClickNanos < DOUBLE_CLICK_NANOS) {
					lastEmptyClickNanos = 0;
					newTab();
				} else {
					lastEmptyClickNanos = now;
				}
				return;
			}
			if (isCloseHit(tab, local.x, local.y)) {
				pressedClose = tab;
				return;
			}
			if (isRunHit(tab, local.x, local.y)) {
				pressedRun = tab;
				return;
			}
			select(tab);
			pressX = local.x;
			grabOffset = local.x - screenX(tab);
			dragX = tab.x;
			orderAtPress = keys();
			pressedTab = tab;
		} else if (button == ButtonType.MIDDLE) {
			pressedMiddle = tab;
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		Vector2D local = localMouse();
		boolean hovered = isHovered();
		Tab tab = hovered ? tabAt(local.x, local.y) : null;

		if (button == ButtonType.LEFT) {
			endDrag();
			Tab close = pressedClose;
			pressedClose = null;
			if (close != null && close == tab && isCloseHit(tab, local.x, local.y)) {
				close(tab);
			}
			Tab run = pressedRun;
			pressedRun = null;
			if (run != null && run == tab && isRunHit(tab, local.x, local.y)) {
				Runnable action = tab.running ? onStop : onRun;
				if (action != null)
					action.run();
			}
			if (pressedNew && hovered && isNewButtonHit(local.x, local.y)) {
				newTab();
			}
			pressedNew = false;
		} else if (button == ButtonType.MIDDLE) {
			Tab middle = pressedMiddle;
			pressedMiddle = null;
			if (middle != null && middle == tab && tab.closable) {
				close(tab);
			}
		} else if (button == ButtonType.RIGHT && hovered) {
			openContextMenu(tab, mouse);
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (!isHovered() || contentWidth <= stripWidth)
			return;
		scrollTarget = Math.max(0, Math.min(contentWidth - stripWidth, scrollTarget + amount * 60));
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void onFocus() {
	}

	private void select(Tab tab) {
		if (onSelect != null)
			onSelect.accept(tab.key);
	}

	private void close(Tab tab) {
		if (tab.closable && onClose != null)
			onClose.accept(tab.key);
	}

	private void closeMany(List<Tab> list) {
		List<Object> keys = new ArrayList<>();
		for (Tab tab : list) {
			if (tab.closable && !tab.closing)
				keys.add(tab.key);
		}
		if (keys.isEmpty())
			return;
		if (onCloseMany != null) {
			onCloseMany.accept(keys);
		} else if (onClose != null) {
			keys.forEach(onClose);
		}
	}

	private void newTab() {
		if (onNewTab != null)
			onNewTab.run();
	}

	private void openContextMenu(Tab tab, Vector2D mouse) {
		if (contextMenu != null && !contextMenu.isDestroyed()) {
			contextMenu.destroy();
		}
		List<TabContextMenu.Item> items = new ArrayList<>();
		List<Tab> live = new ArrayList<>();
		for (Tab t : tabs) {
			if (!t.closing)
				live.add(t);
		}
		if (tab != null) {
			int index = live.indexOf(tab);
			List<Tab> others = new ArrayList<>(live);
			others.remove(tab);
			List<Tab> right = index < 0 ? List.of() : new ArrayList<>(live.subList(index + 1, live.size()));
			List<Tab> saved = new ArrayList<>();
			for (Tab t : live) {
				if (!t.unsaved)
					saved.add(t);
			}
			String path = tab.path;
			items.add(new TabContextMenu.Item("Close", MAC ? "Cmd+W" : "Ctrl+W", tab.closable,
					() -> close(tab)));
			items.add(new TabContextMenu.Item("Close Others", null, !others.isEmpty(), () -> closeMany(others)));
			items.add(new TabContextMenu.Item("Close Tabs to the Right", null, !right.isEmpty(),
					() -> closeMany(right)));
			items.add(new TabContextMenu.Item("Close Saved Tabs", null, !saved.isEmpty(), () -> closeMany(saved)));
			items.add(null);
			items.add(new TabContextMenu.Item("Copy File Path", null, path != null,
					() -> copyToClipboard(path)));
			items.add(new TabContextMenu.Item(revealLabel(), null, path != null, () -> reveal(path)));
			items.add(null);
		}
		items.add(new TabContextMenu.Item("New Tab", MAC ? "Cmd+N" : "Ctrl+N", onNewTab != null,
				this::newTab));
		if (onReopenClosed != null) {
			boolean available = canReopenClosed == null || canReopenClosed.getAsBoolean();
			items.add(new TabContextMenu.Item("Reopen Closed Tab",
					MAC ? "Cmd+Shift+T" : "Ctrl+Shift+T", available, onReopenClosed));
		}
		contextMenu = new TabContextMenu(graphicsPanel, getCamera(), mouse.clone(), items);
	}

	private static String revealLabel() {
		String os = System.getProperty("os.name", "").toLowerCase();
		return os.contains("mac") ? "Reveal in Finder" : os.contains("win") ? "Show in Explorer" : "Show in Folder";
	}

	private static void copyToClipboard(String text) {
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
		} catch (Exception e) {
			// Clipboard unavailable; nothing useful to report
		}
	}

	private static void reveal(String path) {
		new Thread(() -> {
			try {
				File file = new File(path);
				if (Desktop.isDesktopSupported()
						&& Desktop.getDesktop().isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
					Desktop.getDesktop().browseFileDirectory(file);
				} else if (Desktop.isDesktopSupported() && file.getParentFile() != null) {
					Desktop.getDesktop().open(file.getParentFile());
				}
			} catch (Exception e) {
				e.printStackTrace();
			}
		}, "reveal-tab-file").start();
	}

	// Rendering

	@Override
	public void draw(Graphics2D g2d) {
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;

		syncBounds();
		computeTargets();
		animate(dt);

		Font saveFont = g2d.getFont();
		Stroke saveStroke = g2d.getStroke();
		Paint savePaint = g2d.getPaint();
		Composite saveComposite = g2d.getComposite();
		Shape saveClip = g2d.getClip();
		Object saveAntialias = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object saveTextAntialias = g2d.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
		try {
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

			int width = Math.round(bounds.size.x);
			g2d.setColor(BAR);
			g2d.fillRect(0, 0, width, HEIGHT);
			g2d.setColor(HAIRLINE);
			g2d.fillRect(0, HEIGHT - 1, width, 1);

			List<Tab> list = tabs;
			Object active = active();
			Tab dragged = dragging ? pressedTab : null;
			runControlBounds.size.set(0, 0);

			g2d.clip(new Rectangle2D.Float(PAD_LEFT - 2, 0, stripWidth + 4, HEIGHT));
			// Separators first, so tab fills cover them where they meet
			for (int i = 0; i < list.size() - 1; i++) {
				Tab a = list.get(i);
				Tab b = list.get(i + 1);
				if (a.closing || b.closing || a == dragged || b == dragged)
					continue;
				boolean quiet = a.key != active && b.key != active && a.hover < 0.5f && b.hover < 0.5f;
				if (quiet) {
					float sepX = screenX(a) + a.width + GAP / 2f;
					g2d.setColor(SEPARATOR);
					g2d.fill(new Rectangle2D.Float(sepX - 0.5f, TAB_TOP + 7, 1, TAB_HEIGHT - 14));
				}
			}
			for (Tab tab : list) {
				if (tab != dragged)
					drawTab(g2d, tab, tab.key == active, false, now);
			}
			if (dragged != null) {
				drawTab(g2d, dragged, dragged.key == active, true, now);
			}
			drawOverflowFades(g2d);
			g2d.setClip(saveClip);

			drawNewButton(g2d);
			drawTooltip(g2d);
		} finally {
			g2d.setClip(saveClip);
			g2d.setComposite(saveComposite);
			g2d.setPaint(savePaint);
			g2d.setFont(saveFont);
			g2d.setStroke(saveStroke);
			if (saveAntialias != null)
				g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, saveAntialias);
			if (saveTextAntialias != null)
				g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, saveTextAntialias);
		}
	}

	private void drawTab(Graphics2D g2d, Tab tab, boolean active, boolean lifted, long now) {
		if (tab.width < 2f)
			return;
		float sx = screenX(tab);
		float w = tab.width;
		float alpha = Math.min(1f, tab.width / Math.max(1f, tab.targetWidth > 0 ? tab.targetWidth : w));
		if (tab.closing)
			alpha = Math.min(1f, tab.width / 60f);
		Composite base = g2d.getComposite();
		g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.max(0f, Math.min(1f, alpha))));
		Shape oldClip = g2d.getClip();
		g2d.clip(new Rectangle2D.Float(sx - 6, 0, w + 12, HEIGHT));

		RoundRectangle2D.Float shape = new RoundRectangle2D.Float(sx, TAB_TOP, w, TAB_HEIGHT, TAB_RADIUS,
				TAB_RADIUS);
		Color accent = Neu.neuColor;
		if (lifted) {
			// A held tab floats above the strip
			g2d.setColor(new Color(0, 0, 0, 160));
			g2d.fill(new RoundRectangle2D.Float(sx - 2, TAB_TOP + 1, w + 4, TAB_HEIGHT + 3, TAB_RADIUS + 4,
					TAB_RADIUS + 4));
		}
		if (lifted) {
			g2d.setColor(new Color(0x1C1C20));
			g2d.fill(shape);
			g2d.setColor(withAlpha(accent, 0.55f));
			g2d.setStroke(new BasicStroke(1f));
			g2d.draw(new RoundRectangle2D.Float(sx + 0.5f, TAB_TOP + 0.5f, w - 1, TAB_HEIGHT - 1, TAB_RADIUS,
					TAB_RADIUS));
		} else if (active) {
			// The same accent wash as the active file in the project panel
			NeuUI.selection(g2d, new Rectangle2D.Float(sx, TAB_TOP, w, TAB_HEIGHT), 0.8f, false);
		} else if (tab.hover > 0.01f) {
			g2d.setColor(withAlpha(HOVER_FILL, tab.hover));
			g2d.fill(shape);
		}

		// Leading glyph: the run/stop button on the active tab; elsewhere the agent
		// spinner, run pulse, or the graph icon
		float iconCenterX = sx + 12 + 6;
		float centerY = TAB_TOP + TAB_HEIGHT / 2f;
		if (showsRun(tab) && !lifted) {
			drawRunButton(g2d, tab, now);
		} else if (tab.agentRunning) {
			drawSpinner(g2d, iconCenterX, centerY, now, accent);
		} else if (tab.running) {
			float pulse = 0.55f + 0.45f * (float) Math.sin(now / 1e9 * Math.PI * 2 / 1.2);
			g2d.setColor(withAlpha(RUNNING, 0.25f * pulse));
			g2d.fill(new Ellipse2D.Float(iconCenterX - 7, centerY - 7, 14, 14));
			g2d.setColor(RUNNING);
			g2d.fill(new Ellipse2D.Float(iconCenterX - 3.5f, centerY - 3.5f, 7, 7));
		} else {
			Icon icon = graphIcon(active ? accent : mix(TEXT_INACTIVE, TEXT, tab.hover * 0.5f));
			icon.paintIcon(null, g2d, Math.round(iconCenterX - icon.getIconWidth() / 2f),
					Math.round(centerY - icon.getIconHeight() / 2f));
		}

		// Title
		boolean closeVisible = showsClose(tab);
		float textLeft = sx + 12 + 12 + 9;
		float textRight = sx + w - (closeVisible ? 8 + CLOSE_SIZE + 6 : 12);
		g2d.setFont(titleFont);
		FontMetrics metrics = g2d.getFontMetrics();
		String title = fit(metrics, tab.title, Math.round(textRight - textLeft));
		g2d.setColor(active || lifted ? Color.white : mix(TEXT_INACTIVE, TEXT, tab.hover * 0.6f));
		g2d.drawString(title, textLeft, centerY + (metrics.getAscent() - metrics.getDescent()) / 2f);

		// Trailing control: unsaved dot that turns into a close button on hover
		if (closeVisible) {
			Rectangle2D.Float rect = closeRect(tab);
			Vector2D local = localMouse();
			boolean closeHovered = isHovered() && !dragging && isCloseHit(tab, local.x, local.y);
			boolean showCross = closeHovered || tab.hover > 0.5f || (active && !tab.unsaved) || lifted;
			float cx = rect.x + rect.width / 2f;
			float cy = rect.y + rect.height / 2f;
			if (closeHovered) {
				g2d.setColor(CLOSE_HOVER);
				g2d.fill(new RoundRectangle2D.Float(rect.x, rect.y, rect.width, rect.height, 8, 8));
			}
			if (showCross) {
				g2d.setColor(closeHovered ? TEXT : active ? TEXT_INACTIVE : TEXT_DIM);
				g2d.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g2d.draw(new Line2D.Float(cx - 3.5f, cy - 3.5f, cx + 3.5f, cy + 3.5f));
				g2d.draw(new Line2D.Float(cx + 3.5f, cy - 3.5f, cx - 3.5f, cy + 3.5f));
			} else if (tab.unsaved) {
				g2d.setColor(UNSAVED);
				g2d.fill(new Ellipse2D.Float(cx - 3.5f, cy - 3.5f, 7, 7));
			}
		} else if (tab.unsaved) {
			g2d.setColor(UNSAVED);
			g2d.fill(new Ellipse2D.Float(sx + w - 14, centerY - 3, 6, 6));
		}

		// Active marker, or a run progress bar while the graph executes
		float barY = TAB_TOP + TAB_HEIGHT - 2;
		if (tab.running) {
			float progress = Math.max(0.04f, Math.min(1f, tab.progress));
			g2d.setColor(withAlpha(RUNNING, 0.18f));
			g2d.fill(new RoundRectangle2D.Float(sx + 10, barY, w - 20, 2, 2, 2));
			g2d.setColor(RUNNING);
			g2d.fill(new RoundRectangle2D.Float(sx + 10, barY, (w - 20) * progress, 2, 2, 2));
		}

		g2d.setClip(oldClip);
		g2d.setComposite(base);
	}

	/**
	 * Play while idle, stop while the graph runs. A soft tinted disc that warms
	 * on hover, like the project panel's icon tiles.
	 */
	private void drawRunButton(Graphics2D g2d, Tab tab, long now) {
		Rectangle2D.Float rect = runRect(tab);
		boolean hovered = isRunHovered(tab);
		runHover = hovered ? 1f : 0f;
		Color tint = tab.running ? STOP : RUNNING;
		float cx = rect.x + rect.width / 2f;
		float cy = rect.y + rect.height / 2f;
		if (tab.running) {
			// A slow breathing ring says it is working
			float pulse = 0.5f + 0.5f * (float) Math.sin(now / 1e9 * Math.PI * 2 / 1.4);
			g2d.setColor(withAlpha(tint, 0.10f + 0.12f * pulse));
			g2d.fill(new Ellipse2D.Float(rect.x - 3, rect.y - 3, rect.width + 6, rect.height + 6));
		}
		g2d.setColor(withAlpha(tint, hovered ? 0.95f : 0.18f));
		g2d.fill(new Ellipse2D.Float(rect.x, rect.y, rect.width, rect.height));
		Color glyph = hovered ? Color.black : tint;
		g2d.setColor(glyph);
		if (tab.running) {
			g2d.fill(new RoundRectangle2D.Float(cx - 4, cy - 4, 8, 8, 3, 3));
		} else {
			java.awt.geom.Path2D.Float play = new java.awt.geom.Path2D.Float();
			play.moveTo(cx - 2.6f, cy - 5f);
			play.lineTo(cx + 5f, cy);
			play.lineTo(cx - 2.6f, cy + 5f);
			play.closePath();
			g2d.fill(play);
		}
		runControlBounds.position.set(bounds.position.x + rect.x, bounds.position.y + rect.y);
		runControlBounds.size.set(rect.width, rect.height);
	}

	private void drawSpinner(Graphics2D g2d, float cx, float cy, long now, Color accent) {
		float angle = (float) ((now / 1e9 * 360.0) % 360.0);
		g2d.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2d.setColor(new Color(255, 255, 255, 40));
		g2d.draw(new Ellipse2D.Float(cx - 5.5f, cy - 5.5f, 11, 11));
		g2d.setColor(accent);
		g2d.draw(new Arc2D.Float(cx - 5.5f, cy - 5.5f, 11, 11, -angle, 100, Arc2D.OPEN));
	}

	/** Fades the strip's edges into the bar when there are tabs scrolled out of view. */
	private void drawOverflowFades(Graphics2D g2d) {
		Color clear = new Color(0, 0, 0, 0);
		if (scroll > 0.5f) {
			g2d.setPaint(new GradientPaint(PAD_LEFT - 2, 0, BAR, PAD_LEFT + 26, 0, clear));
			g2d.fill(new Rectangle2D.Float(PAD_LEFT - 2, 0, 28, HEIGHT - 1));
		}
		if (scroll < contentWidth - stripWidth - 0.5f) {
			float right = stripRight() + 2;
			g2d.setPaint(new GradientPaint(right - 28, 0, clear, right, 0, BAR));
			g2d.fill(new Rectangle2D.Float(right - 28, 0, 28, HEIGHT - 1));
		}
	}

	private void drawNewButton(Graphics2D g2d) {
		float x = newButtonX();
		float top = (HEIGHT - NEW_BUTTON) / 2f;
		if (newHover > 0.01f) {
			g2d.setColor(withAlpha(Color.white, 0.10f * newHover));
			g2d.fill(new RoundRectangle2D.Float(x, top, NEW_BUTTON, NEW_BUTTON, 16, 16));
		}
		Icon icon = newHover > 0.5f ? PLUS_ICON_HOVER : PLUS_ICON;
		icon.paintIcon(null, g2d, Math.round(x + (NEW_BUTTON - icon.getIconWidth()) / 2f),
				Math.round(top + (NEW_BUTTON - icon.getIconHeight()) / 2f));
	}

	/** After a short hover, shows where the tab's file lives (or that it isn't saved yet). */
	private void drawTooltip(Graphics2D g2d) {
		Tab tab = hoveredTab;
		if (tab == null || dragging || tab.closing)
			return;
		boolean overRun = isRunHovered(tab);
		if (hoverTime < (overRun ? 0.35f : 0.7f))
			return;
		String text;
		if (overRun) {
			text = tab.running ? "Stop " + tab.title : "Run " + tab.title + "  (" + NeuUI.shortcut("Enter") + ")";
		} else {
			text = tab.path != null ? tab.path : tab.title + "  (not saved yet)";
			if (tab.unsaved && tab.path != null)
				text += "  - unsaved changes";
		}
		g2d.setFont(tooltipFont);
		FontMetrics metrics = g2d.getFontMetrics();
		int maxWidth = Math.max(120, Math.round(bounds.size.x) - 24);
		text = fit(metrics, text, maxWidth - 20);
		float w = metrics.stringWidth(text) + 18;
		float h = 24;
		float x = Math.max(8, Math.min(bounds.size.x - w - 8, screenX(tab)));
		float yTop = HEIGHT + 4;
		float fade = Math.min(1f, (hoverTime - (overRun ? 0.35f : 0.7f)) / 0.12f);
		Composite base = g2d.getComposite();
		g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, fade));
		g2d.setColor(new Color(0x0B0B0D));
		g2d.fill(new RoundRectangle2D.Float(x, yTop, w, h, 12, 12));
		g2d.setColor(ACTIVE_BORDER);
		g2d.setStroke(new BasicStroke(1f));
		g2d.draw(new RoundRectangle2D.Float(x + 0.5f, yTop + 0.5f, w - 1, h - 1, 12, 12));
		g2d.setColor(TEXT_INACTIVE);
		g2d.drawString(text, x + 9, yTop + h / 2f + (metrics.getAscent() - metrics.getDescent()) / 2f);
		g2d.setComposite(base);
	}

	static String fit(FontMetrics metrics, String text, int maxWidth) {
		if (text == null)
			return "";
		if (metrics.stringWidth(text) <= maxWidth)
			return text;
		String ellipsis = "...";
		int end = text.length();
		while (end > 0 && metrics.stringWidth(text.substring(0, end)) + metrics.stringWidth(ellipsis) > maxWidth)
			end--;
		return end <= 0 ? "" : text.substring(0, end).trim() + ellipsis;
	}

	static Color withAlpha(Color color, float alpha) {
		return new Color(color.getRed(), color.getGreen(), color.getBlue(),
				Math.round(Math.max(0f, Math.min(1f, alpha)) * color.getAlpha()));
	}

	static Color mix(Color a, Color b, float t) {
		t = Math.max(0f, Math.min(1f, t));
		return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
				Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
				Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
	}

	/** Right-click menu for a tab. Dismissed by any click outside it. */
	static final class TabContextMenu extends Display {
		private static final long serialVersionUID = 1L;

		/** A null entry in the item list draws a separator. */
		record Item(String label, String hint, boolean enabled, Runnable action) {
		}

		private static final int WIDTH = 248;
		private static final int ITEM_HEIGHT = 30;
		private static final int SEPARATOR_HEIGHT = 9;
		private static final int PADDING = 6;

		private final List<Item> items;
		private final long openedNanos = System.nanoTime();
		private final Font labelFont = Neu.font_small.deriveFont(Font.PLAIN, 13f);
		private final Font hintFont = Neu.font_small.deriveFont(Font.PLAIN, 11f);

		TabContextMenu(GraphicsPanel panel, Camera camera, Vector2D at, List<Item> items) {
			this(panel, camera, at, items, Integer.MAX_VALUE - 3);
		}

		/** A menu at {@code elevation}, e.g. above a window that opened it. */
		TabContextMenu(GraphicsPanel panel, Camera camera, Vector2D at, List<Item> items, int elevation) {
			super(panel, camera, new Box(at.x, at.y, WIDTH, measure(items)));
			this.items = trimSeparators(items);
			bounds.size.y = measure(this.items);
			focusable = false;
			movable = false;
			this.elevation = elevation;
			// Keep it on screen
			float halfW = panel.getWidth() / 2f;
			float halfH = panel.getHeight() / 2f;
			bounds.position.x = Math.max(-halfW + 6, Math.min(halfW - WIDTH - 6, at.x + 2));
			bounds.position.y = Math.max(-halfH + 6, Math.min(halfH - bounds.size.y - 6, at.y + 2));
			panel.addDisplay(this);
		}

		private static List<Item> trimSeparators(List<Item> items) {
			List<Item> trimmed = new ArrayList<>(items);
			while (!trimmed.isEmpty() && trimmed.get(trimmed.size() - 1) == null)
				trimmed.remove(trimmed.size() - 1);
			while (!trimmed.isEmpty() && trimmed.get(0) == null)
				trimmed.remove(0);
			return trimmed;
		}

		private static int measure(List<Item> items) {
			int h = PADDING * 2;
			for (Item item : items)
				h += item == null ? SEPARATOR_HEIGHT : ITEM_HEIGHT;
			return h;
		}

		private int itemAt(float ly) {
			float y = PADDING;
			for (int i = 0; i < items.size(); i++) {
				float h = items.get(i) == null ? SEPARATOR_HEIGHT : ITEM_HEIGHT;
				if (ly >= y && ly < y + h)
					return items.get(i) == null ? -1 : i;
				y += h;
			}
			return -1;
		}

		private int hoveredItem() {
			if (!isHovered())
				return -1;
			Vector2D mouse = getCamera().getWorldMouse();
			float lx = mouse.x - bounds.position.x;
			if (lx < 0 || lx > WIDTH)
				return -1;
			return itemAt(mouse.y - bounds.position.y);
		}

		@Override
		public void draw(Graphics2D g2d) {
			Object saveAntialias = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
			Composite base = g2d.getComposite();
			Font saveFont = g2d.getFont();
			try {
				g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
				float open = Math.min(1f, (System.nanoTime() - openedNanos) / 1e9f / 0.12f);
				float eased = 1f - (1f - open) * (1f - open) * (1f - open);
				g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, eased));
				g2d.translate(0, -4 * (1f - eased));

				float h = bounds.size.y;
				for (int i = 6; i >= 1; i--) {
					float spread = i * 2.5f;
					g2d.setColor(new Color(0, 0, 0, 14));
					g2d.fill(new RoundRectangle2D.Float(-spread, -spread + i, WIDTH + spread * 2, h + spread * 2,
							20 + spread * 2, 20 + spread * 2));
				}
				g2d.setColor(Color.black);
				g2d.fill(new RoundRectangle2D.Float(0, 0, WIDTH, h, 20, 20));
				g2d.setColor(ACTIVE_BORDER);
				g2d.setStroke(new BasicStroke(1f));
				g2d.draw(new RoundRectangle2D.Float(0.5f, 0.5f, WIDTH - 1, h - 1, 20, 20));

				int hovered = hoveredItem();
				float y = PADDING;
				for (int i = 0; i < items.size(); i++) {
					Item item = items.get(i);
					if (item == null) {
						g2d.setColor(SEPARATOR);
						g2d.fill(new Rectangle2D.Float(12, y + SEPARATOR_HEIGHT / 2f, WIDTH - 24, 1));
						y += SEPARATOR_HEIGHT;
						continue;
					}
					if (i == hovered && item.enabled()) {
						g2d.setColor(withAlpha(Neu.neuColor, 0.22f));
						g2d.fill(new RoundRectangle2D.Float(PADDING, y, WIDTH - PADDING * 2, ITEM_HEIGHT, 14, 14));
					}
					g2d.setFont(labelFont);
					FontMetrics metrics = g2d.getFontMetrics();
					float baseline = y + ITEM_HEIGHT / 2f + (metrics.getAscent() - metrics.getDescent()) / 2f;
					g2d.setColor(item.enabled() ? (i == hovered ? Color.white : TEXT) : TEXT_DIM);
					g2d.drawString(item.label(), 16, baseline);
					if (item.hint() != null) {
						g2d.setFont(hintFont);
						FontMetrics hintMetrics = g2d.getFontMetrics();
						g2d.setColor(TEXT_DIM);
						g2d.drawString(item.hint(), WIDTH - 16 - hintMetrics.stringWidth(item.hint()),
								y + ITEM_HEIGHT / 2f + (hintMetrics.getAscent() - hintMetrics.getDescent()) / 2f);
					}
					y += ITEM_HEIGHT;
				}
			} finally {
				g2d.setComposite(base);
				g2d.setFont(saveFont);
				if (saveAntialias != null)
					g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, saveAntialias);
			}
		}

		@Override
		public void think(Float delta) {
			int hovered = hoveredItem();
			if (hovered >= 0 && items.get(hovered).enabled()) {
				graphicsPanel.setCustomCursor(graphicsPanel.getHand());
			}
		}

		@Override
		public void onMouseDown(Vector2D mouse, ButtonType button) {
			if (!isHovered()) {
				destroy();
			}
		}

		@Override
		public void onMouseUp(Vector2D mouse, ButtonType button) {
			if (button != ButtonType.LEFT || !isHovered())
				return;
			int index = hoveredItem();
			if (index < 0)
				return;
			Item item = items.get(index);
			if (!item.enabled())
				return;
			destroy();
			if (item.action() != null)
				item.action().run();
		}

		@Override
		public boolean onScreen() {
			return true;
		}

		@Override
		public void onScroll(Vector2D mouse, int amount) {
		}

		@Override
		public void onFocus() {
		}
	}
}
