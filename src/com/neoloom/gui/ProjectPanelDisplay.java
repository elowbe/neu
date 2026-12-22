package com.neoloom.gui;

import com.jinteractive.main.FileTrees;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.swing.Icon;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.FileDropTarget;
import com.jinteractive.gui.neo.chat.ChatMedia;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;
import com.neoloom.project.GitService;
import com.neoloom.project.GitService.Branch;
import com.neoloom.project.GitService.Change;
import com.neoloom.project.GitService.ChangeKind;
import com.neoloom.project.GitService.Commit;
import com.neoloom.project.GitService.Status;
import com.neoloom.project.NeuProject;
import com.neoloom.project.ProjectDependencies;
import com.neoloom.project.ProjectRefactor;
import com.neoloom.project.ProjectSession;
import com.neoloom.project.ProjectSession.FileNode;
import com.neoloom.project.ProjectSession.Snapshot;
import com.neoloom.project.StandardLibrary;

import jiconfont.IconCode;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * The project panel, pinned to the left edge of the window while a project is
 * open, split in two: the project's files with their git state on top, and
 * below a draggable divider the commit box and recent history. Branches and
 * sync sit in the bar under the header. Libraries live in their own window
 * ({@link LibrariesDisplay}).
 * <p>
 * The panel is drawn in immediate mode. Every frame it lays itself out from
 * the session's latest {@link Snapshot} and records the clickable areas it
 * drew; input is matched against the areas of the previous frame.
 */
public final class ProjectPanelDisplay extends Display implements KeyListener, FileDropTarget {
	private static final long serialVersionUID = 1L;

	/** Everything the panel needs from the editor around it. */
	public interface Host {
		void openFile(File file);

		/** File shown in the active tab, or null. */
		File activeFile();

		/** Open graphs in the project with unsaved edits. */
		List<File> unsavedProjectFiles();

		void saveProjectFiles();

		/** Reloads open tabs whose files changed on disk (after a checkout, pull…). */
		void reloadFromDisk();

		void runProject();

		void buildProject();

		void showProjectSettings();

		void closeProject();

		void prompt(String title, String message, String initial, Consumer<String> result);

		void confirm(String title, String message, Consumer<Boolean> result);

		/** Like {@link #confirm}, with a Cancel button that answers nothing. */
		default void confirmOrCancel(String title, String message, Consumer<Boolean> result) {
			confirm(title, message, result);
		}

		void alert(String message);

		void layoutChanged(int width, boolean visible);

		void fileMoved(File from, File to);

		void fileDeleted(File file);

		/**
		 * The project's set of graphs or its entry point changed (a new graph, a
		 * library module added, a checkout...), so lists built from them, like
		 * Spotlight's modules, need rebuilding.
		 */
		default void projectGraphsChanged() {
		}

		/** Opens the Libraries window: project dependencies and standard library modules. */
		default void showLibraries() {
		}

		/**
		 * Adds a Read File node for a res/ file at the mouse in the open graph.
		 * Returns false when there is no graph to add it to.
		 */
		default boolean addResourceNode(File file, String resourcePath) {
			return false;
		}

		/** Imports a project graph as a module at the mouse in the active graph. */
		default boolean addModuleNode(File file) {
			return false;
		}

		/**
		 * True when the mouse is over the visible agent chat. While
		 * {@code dragging} the chat shows that a drop would attach there.
		 */
		default boolean trackAgentChatDrag(boolean dragging) {
			return false;
		}

		/** Attaches files to the agent chat's next message. False when it can't take them. */
		default boolean attachToAgentChat(List<File> files) {
			return false;
		}
	}

	public static final int MIN_WIDTH = 230;
	public static final int MAX_WIDTH = 640;
	public static final int DEFAULT_WIDTH = 300;
	/** Width the collapsed panel keeps on the tab bar for its reveal button. */
	public static final int COLLAPSED_WIDTH = 44;

	private static final int HEADER = TabBarDisplay.HEIGHT;
	private static final int BRANCH_BAR = 40;
	private static final int ROW = 26;
	private static final int SECTION = 30;
	private static final int PAD = 10;
	private static final int INDENT = 14;
	private static final int RESIZE_GRAB = 6;
	private static final int SPLIT_GRAB = 7;
	private static final int MIN_PANE = SECTION + ROW * 2;
	private static final Cursor SPLIT_CURSOR = Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR);

	private static final Color BG = Color.black;
	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color DIM = NeuUI.DIM;
	private static final Color MODIFIED = new Color(0xFFB547);
	private static final Color ADDED = new Color(0x4ADE80);
	private static final Color DELETED = new Color(0xFF5C72);
	private static final Color RENAMED = new Color(0x4FC3F7);
	private static final boolean MAC = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
	private static final Cursor RESIZE_CURSOR = Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR);
	private static final Cursor TEXT_CURSOR = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR);

	private static final Map<String, Icon> ICONS = new HashMap<>();

	static {
		IconFontSwing.register(FontAwesome.getIconFont());
	}

	public static Icon icon(IconCode code, int size, Color color) {
		String key = code.name() + "/" + size + "/" + color.getRGB();
		synchronized (ICONS) {
			return ICONS.computeIfAbsent(key, k -> IconFontSwing.buildIcon(code, size, color));
		}
	}

	/** A clickable area recorded while drawing. */
	private record Hit(Rectangle2D.Float rect, Runnable click, Runnable rightClick, Cursor cursor, String tooltip,
			String key) {
	}

	private final Host host;
	private final ProjectSession session;
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private final Set<String> expanded = new HashSet<>();

	private volatile List<Hit> hits = List.of();
	private List<Hit> building;
	private Rectangle2D.Float bodyClip;

	private volatile boolean visible = true;
	private int width = DEFAULT_WIDTH;
	private float shownWidth = -1;
	/** The Files half on top and the Source Control / History half below, each scrolling on its own. */
	private final Pane filesPane = new Pane();
	private final Pane gitPane = new Pane();
	/** Share of the body the Files half takes; the divider between the halves drags it. */
	private float split = 0.5f;
	private float splitY = -1;
	private boolean splitDragging;
	private boolean splitHovered;

	private boolean resizing;
	private boolean resizeHovered;
	private String selectedFileKey;
	private String lastClickKey;
	private long lastClickNanos;
	private String hoverTooltipKey;
	private String hoverTooltip;
	private float hoverTooltipTime;
	private TabBarDisplay.TabContextMenu menu;
	private String flash;
	private boolean flashError;
	private long flashNanos;

	// Commit message editor
	private final Rectangle2D.Float commitInput = new Rectangle2D.Float();
	private String message = "";
	private int caret;
	private int anchor = -1;
	private int visibleStart;
	private boolean editing;
	private float sinceEdit;
	private boolean messageError;

	public ProjectPanelDisplay(GraphicsPanel panel, Camera camera, ProjectSession session, Host host, int width,
			boolean visible) {
		super(panel, camera, new Box(0, 0, width, 100));
		this.session = session;
		this.host = host;
		this.width = clampWidth(width);
		this.visible = visible;
		focusable = true;
		movable = false;
		elevation = 3;
		motion.open();
		expanded.add(NeuProject.SRC_DIR);
		expanded.add(NeuProject.LIB_DIR);
		panel.addKeyListener(this);
		session.setFeedback(new ProjectSession.Feedback() {
			@Override
			public void error(String title, String text) {
				host.alert(title + " failed\n\n" + text);
			}

			@Override
			public void info(String text) {
				showFlash(text, false);
			}
		});
		panel.addDisplay(this);
	}

	public ProjectSession session() {
		return session;
	}

	// Layout

	private static int clampWidth(int value) {
		return Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, value));
	}

	public boolean isPanelVisible() {
		return visible;
	}

	public void setPanelVisible(boolean show) {
		if (visible == show) {
			return;
		}
		visible = show;
		if (!show) {
			editing = false;
			if (isFocused()) {
				Display.setFocused(null);
			}
		}
		host.layoutChanged(width, visible);
	}

	public void togglePanel() {
		setPanelVisible(!visible);
	}

	public int panelWidth() {
		return width;
	}

	/** How much of the window's left edge the panel takes right now (animated). */
	public int occupiedWidth() {
		if (shownWidth < 0) {
			shownWidth = visible ? width : COLLAPSED_WIDTH;
		}
		return Math.round(shownWidth);
	}

	private float top() {
		Display tabBar = tabBarAbove();
		return tabBar != null ? tabBar.bounds.position.y : -graphicsPanel.getHeight() / 2f;
	}

	private TabBarDisplay tabBar;

	public void setTabBar(TabBarDisplay tabBar) {
		this.tabBar = tabBar;
	}

	private TabBarDisplay tabBarAbove() {
		return tabBar;
	}

	private void syncBounds(float dt) {
		float target = visible ? width : COLLAPSED_WIDTH;
		if (shownWidth < 0 || resizing) {
			shownWidth = target;
		} else {
			shownWidth = NeuUI.slidePanelWidth(shownWidth, target, dt);
		}
		float top = top();
		bounds.position.set(-graphicsPanel.getWidth() / 2f, top);
		if (isCollapsedView()) {
			bounds.size.set(Math.max(1, shownWidth), HEADER);
		} else {
			bounds.size.set(Math.max(1, shownWidth), Math.max(1, graphicsPanel.getHeight() / 2f - top));
		}
	}

	/** True while the panel is hidden down to the reveal button. */
	private boolean isCollapsedView() {
		return !visible && shownWidth <= COLLAPSED_WIDTH + 2;
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	// Drawing

	@Override
	public void draw(Graphics2D graphics) {
		motion.frame();
		float dt = motion.dt();
		syncBounds(dt);
		building = new ArrayList<>();
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			NeuUI.hints(g);
			float w = bounds.size.x;
			float h = bounds.size.y;
			Shape clip = g.getClip();
			g.clip(new Rectangle2D.Float(0, 0, w, h));
			if (isCollapsedView()) {
				drawCollapsed(g, w);
			} else {
				g.setColor(BG);
				g.fill(new Rectangle2D.Float(0, 0, w, h));
				Snapshot snap = session.snapshot();
				drawBody(g, snap, w, h);
				drawHeader(g, snap, w);
				drawBranchBar(g, snap, w);
				drawResizeEdge(g, w, h);
				drawDropOverlay(g, w, h);
			}
			g.setClip(clip);
			if (!isCollapsedView()) {
				drawMediaPreview(g, w);
				drawResourceDrag(g, w);
			}
			drawTooltip(g, dt);
			drawFlash(g, w);
		} finally {
			g.dispose();
			hits = List.copyOf(building);
			building = null;
		}
	}

	private void drawCollapsed(Graphics2D g, float w) {
		g.setColor(BG);
		g.fill(new Rectangle2D.Float(0, 0, w, HEADER));
		g.setColor(NeuUI.HAIRLINE);
		g.fill(new Rectangle2D.Float(0, HEADER - 1, w, 1));
		Rectangle2D.Float button = new Rectangle2D.Float(8, (HEADER - 28) / 2f, 28, 28);
		iconButton(g, button, FontAwesome.COLUMNS, "Show project panel (" + NeuUI.shortcut("Shift+E") + ")",
				"reveal", this::togglePanel, true);
		g.setColor(NeuUI.DIVIDER);
		g.fill(new Rectangle2D.Float(w - 1, 9, 1, HEADER - 18));
	}

	private void drawHeader(Graphics2D g, Snapshot snap, float w) {
		g.setColor(BG);
		g.fill(new Rectangle2D.Float(0, 0, w, HEADER));
		g.setColor(NeuUI.HAIRLINE);
		g.fill(new Rectangle2D.Float(0, HEADER - 1, w, 1));

		float right = w - 8;
		Rectangle2D.Float hide = new Rectangle2D.Float(right - 28, (HEADER - 28) / 2f, 28, 28);
		Rectangle2D.Float settings = new Rectangle2D.Float(hide.x - 30, hide.y, 28, 28);
		Rectangle2D.Float build = new Rectangle2D.Float(settings.x - 30, hide.y, 28, 28);
		Rectangle2D.Float run = new Rectangle2D.Float(build.x - 30, hide.y, 28, 28);
		iconButton(g, run, FontAwesome.PLAY, "Run project (opens " + session.project().main() + ")", "run",
				host::runProject, true);
		iconButton(g, build, FontAwesome.ROCKET, "Build / export project", "build", host::buildProject, true);
		iconButton(g, settings, FontAwesome.COG, "Project settings", "settings", host::showProjectSettings, true);
		iconButton(g, hide, FontAwesome.ANGLE_DOUBLE_LEFT, "Hide panel (" + NeuUI.shortcut("Shift+E") + ")",
				"hide", this::togglePanel, true);

		// Project identity: tile + name, opens the project menu
		float nameRight = run.x - 6;
		Rectangle2D.Float identity = new Rectangle2D.Float(6, 5, Math.max(40, nameRight - 6), HEADER - 10);
		float hover = hoverOf("identity", identity);
		if (hover > 0.01f) {
			g.setColor(NeuUI.withAlpha(NeuUI.HOVER, hover));
			g.fill(NeuUI.round(identity, 16));
		}
		NeuUI.iconTile(g, icon(FontAwesome.CUBE, 13, NeuUI.accent()), 10, (HEADER - 24) / 2f, 24, NeuUI.accent(),
				hover);
		g.setFont(Neu.font_small_bold.deriveFont(13f));
		FontMetrics fm = g.getFontMetrics();
		String name = NeuUI.fit(fm, session.project().name(), Math.round(identity.width - 46));
		g.setColor(TEXT);
		g.drawString(name, 42, NeuUI.baseline(fm, HEADER / 2f));
		addHit(identity, () -> openProjectMenu(identity), () -> openProjectMenu(identity), null,
				session.project().root().getAbsolutePath(), "identity");
	}

	private void drawBranchBar(Graphics2D g, Snapshot snap, float w) {
		float y = HEADER;
		g.setColor(BG);
		g.fill(new Rectangle2D.Float(0, y, w, BRANCH_BAR));
		g.setColor(NeuUI.DIVIDER);
		g.fill(new Rectangle2D.Float(0, y + BRANCH_BAR - 1, w, 1));
		Status status = snap.status();
		float cy = y + BRANCH_BAR / 2f;

		if (!snap.gitInstalled()) {
			g.setFont(NeuUI.smallFont());
			g.setColor(DIM);
			g.drawString("Git not installed", PAD + 4, NeuUI.baseline(g.getFontMetrics(), cy));
			return;
		}
		if (!status.repository()) {
			Rectangle2D.Float init = new Rectangle2D.Float(PAD, y + 6, w - PAD * 2, BRANCH_BAR - 12);
			float hover = hoverOf("initRepo", init);
			NeuUI.button(g, init, "Initialize Git Repository", icon(FontAwesome.GIT, 13, TEXT),
					NeuUI.ButtonStyle.SECONDARY, hover, true);
			addHit(init, this::initRepository, null, null, "Start tracking this project with git", "initRepo");
			return;
		}

		// Sync control on the right
		String busy = session.busyLabel();
		float syncWidth = 0;
		if (busy != null) {
			g.setFont(NeuUI.smallFont());
			FontMetrics fm = g.getFontMetrics();
			String text = NeuUI.fit(fm, busy, Math.round(w * 0.45f));
			float tw = fm.stringWidth(text);
			NeuUI.spinner(g, w - PAD - tw - 12, cy, 5.5f);
			g.setColor(MUTED);
			g.drawString(text, w - PAD - tw, NeuUI.baseline(fm, cy));
			syncWidth = tw + 26;
		} else {
			String label;
			Icon syncIcon;
			String tip;
			boolean hasRemote = !snap.remotes().isEmpty();
			if (!hasRemote) {
				label = "";
				syncIcon = icon(FontAwesome.CLOUD_UPLOAD, 12, MUTED);
				tip = "No remote yet - click to add one";
			} else if (status.upstream().isBlank()) {
				label = "Publish";
				syncIcon = icon(FontAwesome.CLOUD_UPLOAD, 12, MUTED);
				tip = "Push this branch to " + snap.remotes().keySet().iterator().next();
			} else if (status.ahead() == 0 && status.behind() == 0) {
				label = "";
				syncIcon = icon(FontAwesome.REFRESH, 11, MUTED);
				tip = "Up to date with " + status.upstream() + " - click to sync";
			} else {
				label = (status.behind() > 0 ? status.behind() + "↓ " : "") + (status.ahead() > 0 ? status.ahead() + "↑" : "");
				label = label.strip();
				syncIcon = icon(FontAwesome.REFRESH, 11, MUTED);
				tip = "Sync with " + status.upstream() + ": pull " + status.behind() + ", push " + status.ahead();
			}
			g.setFont(NeuUI.labelFont());
			FontMetrics fm = g.getFontMetrics();
			float bw = 28 + (label.isEmpty() ? 0 : fm.stringWidth(label) + 6);
			Rectangle2D.Float sync = new Rectangle2D.Float(w - PAD - bw, y + 7, bw, BRANCH_BAR - 14);
			float hover = hoverOf("sync", sync);
			g.setColor(NeuUI.withAlpha(Color.white, 0.04f + 0.08f * hover));
			g.fill(NeuUI.round(sync, 14));
			syncIcon.paintIcon(null, g, Math.round(sync.x + 9), Math.round(cy - syncIcon.getIconHeight() / 2f));
			if (!label.isEmpty()) {
				g.setColor(status.behind() > 0 ? NeuUI.INFO : TEXT);
				g.drawString(label, sync.x + 26, NeuUI.baseline(fm, cy));
			}
			addHit(sync, hasRemote ? this::sync : this::addRemote, () -> openGitMenu(sync), null, tip, "sync");
			syncWidth = bw + 6;
		}

		// Branch picker
		String branch = status.detached() ? "detached HEAD" : status.branch();
		if (!status.operation().isEmpty()) {
			branch += " (" + status.operation() + ")";
		}
		g.setFont(NeuUI.buttonFont());
		FontMetrics fm = g.getFontMetrics();
		float maxPill = w - PAD * 2 - syncWidth - 4;
		String text = NeuUI.fit(fm, branch, Math.round(maxPill - 46));
		float pw = Math.min(maxPill, fm.stringWidth(text) + 46);
		Rectangle2D.Float pill = new Rectangle2D.Float(PAD - 2, y + 6, pw, BRANCH_BAR - 12);
		float hover = hoverOf("branch", pill);
		g.setColor(NeuUI.withAlpha(Color.white, 0.03f + 0.08f * hover));
		g.fill(NeuUI.round(pill, 16));
		Color branchColor = status.operation().isEmpty() ? NeuUI.accent() : MODIFIED;
		Icon fork = icon(FontAwesome.CODE_FORK, 13, branchColor);
		fork.paintIcon(null, g, Math.round(pill.x + 9), Math.round(cy - fork.getIconHeight() / 2f));
		g.setColor(TEXT);
		g.drawString(text, pill.x + 25, NeuUI.baseline(fm, cy));
		Icon caretIcon = icon(FontAwesome.CARET_DOWN, 11, MUTED);
		caretIcon.paintIcon(null, g, Math.round(pill.x + pill.width - 16), Math.round(cy - caretIcon.getIconHeight() / 2f));
		addHit(pill, () -> openBranchMenu(pill), () -> openBranchMenu(pill), null, "Switch, create or merge branches",
				"branch");
	}

	private void drawResizeEdge(Graphics2D g, float w, float h) {
		Rectangle2D.Float grab = new Rectangle2D.Float(w - RESIZE_GRAB, 0, RESIZE_GRAB, h);
		boolean hot = resizing || (isHovered() && grab.contains(localMouse()));
		resizeHovered = hot;
		float glow = motion.glide("resizeGlow", hot ? 1f : 0f, 18f);
		g.setColor(NeuUI.mix(new Color(0x1C1C20), NeuUI.accent(), glow));
		g.fill(new Rectangle2D.Float(w - 1 - glow, 0, 1 + glow, h));
	}

	// Body

	/** One scrolling half of the body. */
	private static final class Pane {
		float scroll, target, content, view, top;

		void settle(float dt) {
			target = Math.max(0, Math.min(Math.max(0, content - view), target));
			scroll = NeuUI.damp(scroll, target, 20f, dt);
			if (Math.abs(scroll - target) < 0.3f) {
				scroll = target;
			}
		}

		void scrollBy(int amount) {
			target = Math.max(0, Math.min(Math.max(0, content - view), target - amount * 44));
		}
	}

	@FunctionalInterface
	private interface PaneContent {
		/** Draws from {@code y} down and returns the y below the content. */
		float draw(float y);
	}

	private void drawBody(Graphics2D g, Snapshot snap, float w, float h) {
		float top = HEADER + BRANCH_BAR;
		float body = Math.max(0, h - top);
		float filesHeight = body < MIN_PANE * 2 ? body / 2f
				: Math.max(MIN_PANE, Math.min(body - MIN_PANE, Math.round(body * split)));
		splitY = top + filesHeight;

		// Files on top: a pinned header, then the tree
		float filesTop = drawFilesHeader(g, w, top);
		drawPane(g, filesPane, w, filesTop, splitY, y -> drawFilesSection(g, snap, w, y));

		// Source control and history below the divider
		float gitTop = drawChangesHeader(g, snap, w, splitY + 1);
		drawPane(g, gitPane, w, gitTop, h, y -> {
			y = drawChangesSection(g, snap, w, y);
			return drawHistorySection(g, snap, w, y);
		});
		drawSplitter(g, w);
	}

	private void drawPane(Graphics2D g, Pane pane, float w, float top, float bottom, PaneContent content) {
		pane.top = top;
		pane.view = Math.max(0, bottom - top);
		pane.settle(motion.dt());
		bodyClip = new Rectangle2D.Float(0, top, w, pane.view);
		Shape saved = g.getClip();
		g.clip(bodyClip);
		float end = content.draw(top + 2 - pane.scroll) + 8;
		pane.content = end + pane.scroll - top;
		g.setClip(saved);
		NeuUI.scrollThumb(g, w - 7, top, pane.view, pane.content, pane.scroll);
		bodyClip = null;
	}

	private void drawSplitter(Graphics2D g, float w) {
		boolean hot = splitDragging || splitHovered;
		float glow = motion.glide("splitGlow", hot ? 1f : 0f, 18f);
		g.setColor(NeuUI.mix(NeuUI.HAIRLINE, NeuUI.accent(), glow));
		g.fill(new Rectangle2D.Float(0, splitY - glow * 0.5f, w - 1, 1 + glow));
	}

	private boolean overSplitter(Vector2D local) {
		return splitY > 0 && Math.abs(local.y - splitY) <= SPLIT_GRAB / 2f + 0.5f && local.x < bounds.size.x - RESIZE_GRAB;
	}

	/** Section header with a count and hover actions. Returns the y below it. */
	private float sectionHeader(Graphics2D g, String id, String label, String count, float w, float y,
			List<HeaderAction> actions) {
		Rectangle2D.Float row = new Rectangle2D.Float(4, y, w - 8, SECTION);
		float hover = hoverOf("section:" + id, row);
		float cy = y + SECTION / 2f;
		g.setFont(NeuUI.labelFont());
		FontMetrics fm = g.getFontMetrics();
		g.setColor(NeuUI.mix(MUTED, TEXT, hover * 0.5f));
		String text = label.toUpperCase(Locale.ROOT);
		g.drawString(text, PAD + 2, NeuUI.baseline(fm, cy));
		if (count != null && !count.isEmpty()) {
			NeuUI.pillAt(g, count, Math.round(PAD + 8 + fm.stringWidth(text)), Math.round(cy), NeuUI.accent());
		}
		addHit(row, null, null, Cursor.getDefaultCursor(), null, "section:" + id);
		// Actions sit on top of the header's own hit area
		float ax = w - PAD - 2;
		float actionAlpha = Math.max(hover, motion.glide("actions:" + id, hover > 0.01f ? 1f : 0f, 18f));
		for (int i = actions.size() - 1; i >= 0; i--) {
			HeaderAction action = actions.get(i);
			Rectangle2D.Float rect = new Rectangle2D.Float(ax - 22, y + (SECTION - 22) / 2f, 22, 22);
			Composite base = g.getComposite();
			NeuUI.fade(g, NeuUI.currentAlpha(g) * Math.max(0.0f, actionAlpha));
			iconButton(g, rect, action.icon(), action.tooltip(), "action:" + id + ":" + i, action.run(), true, 11);
			g.setComposite(base);
			ax -= 24;
		}
		return y + SECTION;
	}

	private record HeaderAction(IconCode icon, String tooltip, Runnable run) {
	}

	// Files

	private float drawFilesHeader(Graphics2D g, float w, float y) {
		File srcDir = session.project().srcDir();
		return sectionHeader(g, "files", "Files", null, w, y, List.of(
				new HeaderAction(FontAwesome.SITEMAP, "New graph in src/", () -> newGraph(srcDir)),
				new HeaderAction(FontAwesome.FOLDER_O, "New folder", () -> newFolder(session.project().root())),
				new HeaderAction(FontAwesome.CUBES, "Libraries…", host::showLibraries),
				new HeaderAction(FontAwesome.REFRESH, "Refresh", session::refresh),
				new HeaderAction(FontAwesome.MINUS, "Collapse folders", expanded::clear)));
	}

	private float drawFilesSection(Graphics2D g, Snapshot snap, float w, float y) {
		FileNode root = snap.tree();
		Map<String, ChangeKind> folderChanges = folderChanges(snap.status());
		File active = isFocused() && selectedFileKey != null ? null : host.activeFile();
		for (FileNode child : root.children()) {
			y = drawFileNode(g, snap, child, 0, w, y, folderChanges, active);
		}
		return y + 8;
	}

	private float drawFileNode(Graphics2D g, Snapshot snap, FileNode node, int depth, float w, float y,
			Map<String, ChangeKind> folderChanges, File active) {
		if (!visibleRow(y, ROW)) {
			// Off screen: skip drawing but keep walking for layout
			if (node.directory() && expanded.contains(node.path())) {
				y += ROW;
				for (FileNode child : node.children()) {
					y = drawFileNode(g, snap, child, depth + 1, w, y, folderChanges, active);
				}
				return y;
			}
			return y + ROW;
		}
		Rectangle2D.Float row = new Rectangle2D.Float(4, y, w - 10, ROW);
		String key = "file:" + node.path();
		float hover = hoverOf(key, row);
		boolean isActive = active != null && !node.directory() && active.getAbsoluteFile().equals(node.file().getAbsoluteFile());
		if (isActive || (isFocused() && key.equals(selectedFileKey))) {
			NeuUI.selection(g, row, 0.8f, false);
		} else if (hover > 0.01f) {
			g.setColor(NeuUI.withAlpha(NeuUI.HOVER, hover));
			g.fill(NeuUI.round(row, 14));
		}
		float x = PAD + depth * INDENT;
		float cy = y + ROW / 2f;
		boolean open = node.directory() && expanded.contains(node.path());
		boolean isBin = node.path().equals(NeuProject.BIN_DIR) || node.path().startsWith(NeuProject.BIN_DIR + "/");

		ChangeKind kind;
		if (node.directory()) {
			kind = folderChanges.get(node.path());
			Icon chevron = icon(open ? FontAwesome.CHEVRON_DOWN : FontAwesome.CHEVRON_RIGHT, 8, DIM);
			chevron.paintIcon(null, g, Math.round(x), Math.round(cy - chevron.getIconHeight() / 2f));
		} else {
			Change change = snap.status().changeFor(node.path());
			kind = change == null ? null : change.kind();
		}
		Color nameColor = isBin ? DIM : kind == null ? (isActive ? Color.white : NeuUI.mix(new Color(0xC8C8D0), TEXT, hover))
				: kindColor(kind);
		Icon fileIcon = fileIcon(node, open, isBin ? DIM : node.directory() ? folderColor(node) : iconColor(node, kind));
		fileIcon.paintIcon(null, g, Math.round(x + 12), Math.round(cy - fileIcon.getIconHeight() / 2f));

		g.setFont(Neu.font_small.deriveFont(13f));
		FontMetrics fm = g.getFontMetrics();
		float textX = x + 32;
		float badgeSpace = 22;
		boolean isMain = !node.directory() && node.path().equals(session.project().main());
		String libraryTag = null;
		if (isMain) {
			badgeSpace += 40;
		}
		if (node.path().startsWith(NeuProject.LIB_DIR + "/") && node.name().endsWith(".neu")) {
			libraryTag = "lib";
			badgeSpace += 30;
		}
		boolean markedPublic = session.project().isMarkedPublic(node.path());
		boolean isPublic = markedPublic || session.project().isPublic(node.path());
		if (isPublic) {
			badgeSpace += 48;
		}
		String name = NeuUI.fit(fm, node.name(), Math.round(row.x + row.width - textX - badgeSpace));
		g.setColor(nameColor);
		g.drawString(name, textX, NeuUI.baseline(fm, cy));
		if (kind == ChangeKind.DELETED) {
			g.setColor(NeuUI.withAlpha(DELETED, 0.7f));
			g.fill(new Rectangle2D.Float(textX, cy, fm.stringWidth(name), 1));
		}
		float right = row.x + row.width - 8;
		if (kind != null) {
			if (node.directory()) {
				g.setColor(kindColor(kind));
				g.fill(new Ellipse2D.Float(right - 6, cy - 3, 6, 6));
				right -= 14;
			} else {
				g.setFont(NeuUI.labelFont());
				FontMetrics lm = g.getFontMetrics();
				g.setColor(kindColor(kind));
				g.drawString(kind.letter, right - lm.stringWidth(kind.letter), NeuUI.baseline(lm, cy));
				right -= 16;
			}
		}
		if (isMain) {
			right = NeuUI.pill(g, "main", Math.round(right), Math.round(cy), NeuUI.accent()) - 4;
		}
		if (libraryTag != null) {
			right = NeuUI.pill(g, libraryTag, Math.round(right), Math.round(cy), NeuUI.LIBRARY) - 4;
		}
		if (isPublic) {
			// Marked here: full color. Public through a folder above: faded.
			NeuUI.pill(g, "public", Math.round(right), Math.round(cy),
					markedPublic ? NeuUI.INFO : NeuUI.withAlpha(NeuUI.INFO, 0.45f));
		}

		if (dropActive && node.path().equals(dropFolder)) {
			g.setColor(NeuUI.withAlpha(NeuUI.INFO, 0.16f));
			g.fill(NeuUI.round(row, 14));
			g.setColor(NeuUI.INFO);
			g.setStroke(new BasicStroke(1.5f));
			g.draw(NeuUI.round(new Rectangle2D.Float(row.x + 0.75f, row.y + 0.75f, row.width - 1.5f, row.height - 1.5f), 14));
		}

		Runnable click = node.directory() ? () -> toggleFolder(node.path()) : () -> pressFile(node.file(), key);
		String tip = node.directory() ? null : session.project().relativize(node.file());
		if (isPublic) {
			String via = markedPublic ? "" : " (through a public folder)";
			tip = (tip == null ? node.path() : tip) + " - public" + via + ": projects that depend on this one get a copy";
		}
		addHit(row, click, () -> openFileMenu(node, row), null, tip, key);

		y += ROW;
		if (open) {
			for (FileNode child : node.children()) {
				y = drawFileNode(g, snap, child, depth + 1, w, y, folderChanges, active);
			}
			if (node.children().isEmpty()) {
				g.setFont(NeuUI.smallFont());
				g.setColor(DIM);
				g.drawString("empty", x + INDENT + 32, NeuUI.baseline(g.getFontMetrics(), y + ROW / 2f - 2));
				y += ROW - 4;
			}
		}
		return y;
	}

	private static Map<String, ChangeKind> folderChanges(Status status) {
		Map<String, ChangeKind> folders = new HashMap<>();
		for (Change change : status.changes()) {
			String path = change.path();
			int slash = path.lastIndexOf('/');
			while (slash > 0) {
				path = path.substring(0, slash);
				ChangeKind existing = folders.get(path);
				if (existing == null || priority(change.kind()) > priority(existing)) {
					folders.put(path, change.kind());
				}
				slash = path.lastIndexOf('/');
			}
		}
		return folders;
	}

	private static int priority(ChangeKind kind) {
		return switch (kind) {
		case CONFLICTED -> 5;
		case DELETED -> 4;
		case MODIFIED -> 3;
		case RENAMED -> 2;
		case ADDED, UNTRACKED -> 1;
		};
	}

	private Icon fileIcon(FileNode node, boolean open, Color color) {
		if (node.directory()) {
			if (node.path().equals(NeuProject.LIB_DIR)) {
				return icon(FontAwesome.BOOK, 12, color);
			}
			if (node.path().equals(NeuProject.BIN_DIR)) {
				return icon(FontAwesome.ARCHIVE, 11, color);
			}
			if (node.path().equals(NeuProject.RES_DIR)) {
				return icon(FontAwesome.PICTURE_O, 11, color);
			}
			return icon(open ? FontAwesome.FOLDER_OPEN : FontAwesome.FOLDER, 12, color);
		}
		String name = node.name().toLowerCase(Locale.ROOT);
		if (name.endsWith(".neu")) {
			return icon(FontAwesome.SITEMAP, 11, color);
		}
		if (name.equals(NeuProject.CONFIG_FILE)) {
			return icon(FontAwesome.COG, 12, color);
		}
		if (name.matches(".*\\.(png|jpe?g|gif|webp|bmp|svg|ico|icns)$")) {
			return icon(FontAwesome.FILE_IMAGE_O, 12, color);
		}
		if (name.matches(".*\\.(json|js|py|java|groovy|sh|ya?ml|toml|xml|html|css)$") || name.startsWith(".git")) {
			return icon(FontAwesome.FILE_CODE_O, 12, color);
		}
		if (name.matches(".*\\.(wav|mp3|ogg|flac|aac|m4a|aiff?)$")) {
			return icon(FontAwesome.FILE_AUDIO_O, 12, color);
		}
		if (name.matches(".*\\.(mp4|mov|webm|mkv|avi)$")) {
			return icon(FontAwesome.FILE_VIDEO_O, 12, color);
		}
		if (name.endsWith(".pdf")) {
			return icon(FontAwesome.FILE_PDF_O, 12, color);
		}
		if (name.matches(".*\\.(jar|zip|tar|gz|dmg|msi|deb|exe|app)$")) {
			return icon(FontAwesome.FILE_ARCHIVE_O, 12, color);
		}
		return icon(FontAwesome.FILE_TEXT_O, 12, color);
	}

	private Color folderColor(FileNode node) {
		return node.path().equals(NeuProject.SRC_DIR) ? NeuUI.accent()
				: node.path().equals(NeuProject.LIB_DIR) ? NeuUI.LIBRARY
						: node.path().equals(NeuProject.RES_DIR) ? NeuUI.INFO : new Color(0x9A9AA6);
	}

	private Color iconColor(FileNode node, ChangeKind kind) {
		if (kind != null) {
			return kindColor(kind);
		}
		return node.name().toLowerCase(Locale.ROOT).endsWith(".neu") ? NeuUI.accent() : new Color(0x8C8C96);
	}

	private static Color kindColor(ChangeKind kind) {
		return switch (kind) {
		case MODIFIED -> MODIFIED;
		case ADDED, UNTRACKED -> ADDED;
		case DELETED, CONFLICTED -> DELETED;
		case RENAMED -> RENAMED;
		};
	}

	private void toggleFolder(String path) {
		if (!expanded.remove(path)) {
			expanded.add(path);
		}
	}

	private static boolean isGraphFile(File file) {
		return file.getName().toLowerCase(Locale.ROOT).endsWith(".neu");
	}

	private void pressFile(File file, String key) {
		if (file.isFile()) {
			selectedFileKey = key;
			dragResource = file;
			dragStart = localMouse();
		}
	}

	private void clickFile(File file) {
		long now = System.nanoTime();
		if (selectedFileKey.equals(lastClickKey) && now - lastClickNanos < 400_000_000L) {
			lastClickKey = null;
			if (isGraphFile(file)) {
				host.openFile(file);
			} else {
				openWithSystem(file);
			}
		} else {
			lastClickKey = selectedFileKey;
			lastClickNanos = now;
		}
	}

	// Source control

	private float drawChangesHeader(Graphics2D g, Snapshot snap, float w, float y) {
		Status status = snap.status();
		List<HeaderAction> actions = new ArrayList<>();
		if (status.repository()) {
			actions.add(new HeaderAction(FontAwesome.REFRESH, "Refresh", session::refresh));
			actions.add(new HeaderAction(FontAwesome.ELLIPSIS_H, "More git actions", () -> openGitMenu(null)));
		}
		String count = status.changes().isEmpty() ? null : String.valueOf(status.changes().size());
		return sectionHeader(g, "changes", "Source Control", count, w, y, actions);
	}

	private float drawChangesSection(Graphics2D g, Snapshot snap, float w, float y) {
		Status status = snap.status();
		if (!snap.gitInstalled()) {
			return drawNote(g, w, y, "Install git to version this project:", "https://git-scm.com");
		}
		if (!status.repository()) {
			y = drawNote(g, w, y, "This project is not tracked by git yet.", "Initialize a repository to commit.");
			Rectangle2D.Float init = new Rectangle2D.Float(PAD, y, w - PAD * 2 - 4, 32);
			if (visibleRow(y, 32)) {
				NeuUI.button(g, init, "Initialize Repository", icon(FontAwesome.GIT, 13, Color.white),
						NeuUI.ButtonStyle.PRIMARY, hoverOf("initRepo2", init), true);
				addHit(init, this::initRepository, null, null, null, "initRepo2");
			}
			return y + 44;
		}

		if (!status.operation().isEmpty()) {
			Rectangle2D.Float card = new Rectangle2D.Float(PAD, y + 2, w - PAD * 2 - 4, 58);
			g.setColor(NeuUI.withAlpha(MODIFIED, 0.10f));
			g.fill(NeuUI.round(card, 16));
			g.setColor(NeuUI.withAlpha(MODIFIED, 0.5f));
			g.draw(NeuUI.outline(card, 16));
			g.setFont(NeuUI.smallFont());
			g.setColor(MODIFIED);
			g.drawString(NeuUI.fit(g.getFontMetrics(), capitalize(status.operation()) + " in progress", (int) card.width - 20),
					card.x + 10, card.y + 20);
			g.setColor(MUTED);
			g.drawString(NeuUI.fit(g.getFontMetrics(), "Resolve conflicts, then commit.", (int) card.width - 90),
					card.x + 10, card.y + 40);
			Rectangle2D.Float abort = new Rectangle2D.Float(card.x + card.width - 70, card.y + 26, 62, 26);
			NeuUI.button(g, abort, "Abort", null, NeuUI.ButtonStyle.DANGER, hoverOf("abortOp", abort), true);
			String op = status.operation();
			addHit(abort, () -> confirmThen("Abort " + op, "Throw away the " + op + " in progress and go back to where you were?",
					() -> runGit("Aborting " + op + "…", git -> git.abortOperation(op), true)), null, null, null, "abortOp");
			y += 66;
		}

		// Commit box
		y += 4;
		commitInput.setRect(PAD, y, w - PAD * 2 - 4, 34);
		drawCommitInput(g, status);
		y += 40;
		y = drawCommitButton(g, snap, w, y);

		List<Change> staged = new ArrayList<>();
		List<Change> unstaged = new ArrayList<>();
		for (Change change : status.changes()) {
			if (change.isStaged()) {
				staged.add(change);
			}
			if (!change.isFullyStaged()) {
				unstaged.add(change);
			}
		}
		if (!staged.isEmpty()) {
			y = subHeader(g, "Staged", staged.size(), w, y, List.of(new HeaderAction(FontAwesome.MINUS, "Unstage all",
					() -> runGit("Unstaging…", GitService::unstageAll, false))));
			for (Change change : staged) {
				y = drawChange(g, change, true, w, y);
			}
		}
		if (!unstaged.isEmpty()) {
			y = subHeader(g, "Changes", unstaged.size(), w, y, List.of(
					new HeaderAction(FontAwesome.UNDO, "Discard all changes", () -> discard(unstaged)),
					new HeaderAction(FontAwesome.PLUS, "Stage all", () -> runGit("Staging…", git -> git.stage(paths(unstaged)), false))));
			for (Change change : unstaged) {
				y = drawChange(g, change, false, w, y);
			}
		}
		if (status.changes().isEmpty()) {
			g.setFont(NeuUI.smallFont());
			g.setColor(DIM);
			if (visibleRow(y, 22)) {
				g.drawString("No changes since the last commit.", PAD + 4, NeuUI.baseline(g.getFontMetrics(), y + 11));
			}
			y += 24;
		}
		return y + 8;
	}

	private float subHeader(Graphics2D g, String label, int count, float w, float y, List<HeaderAction> actions) {
		Rectangle2D.Float row = new Rectangle2D.Float(4, y, w - 8, 24);
		float hover = hoverOf("sub:" + label, row);
		float cy = y + 12;
		g.setFont(NeuUI.labelFont());
		FontMetrics fm = g.getFontMetrics();
		g.setColor(DIM);
		String text = label.toUpperCase(Locale.ROOT) + "  " + count;
		g.drawString(text, PAD + 4, NeuUI.baseline(fm, cy));
		addHit(row, null, null, Cursor.getDefaultCursor(), null, "sub:" + label);
		float ax = w - PAD - 2;
		for (int i = actions.size() - 1; i >= 0; i--) {
			HeaderAction action = actions.get(i);
			Rectangle2D.Float rect = new Rectangle2D.Float(ax - 22, y + 1, 22, 22);
			Composite base = g.getComposite();
			NeuUI.fade(g, NeuUI.currentAlpha(g) * (0.45f + 0.55f * hover));
			iconButton(g, rect, action.icon(), action.tooltip(), "subaction:" + label + i, action.run(), true, 11);
			g.setComposite(base);
			ax -= 24;
		}
		return y + 24;
	}

	private float drawChange(Graphics2D g, Change change, boolean stagedList, float w, float y) {
		if (!visibleRow(y, ROW)) {
			return y + ROW;
		}
		Rectangle2D.Float row = new Rectangle2D.Float(4, y, w - 10, ROW);
		String key = (stagedList ? "staged:" : "change:") + change.path();
		float hover = hoverOf(key, row);
		if (isFocused() && key.equals(selectedFileKey)) {
			NeuUI.selection(g, row, 0.8f, false);
		} else if (hover > 0.01f) {
			g.setColor(NeuUI.withAlpha(NeuUI.HOVER, hover));
			g.fill(NeuUI.round(row, 14));
		}
		ChangeKind kind = stagedList ? change.staged() : change.unstaged();
		if (kind == null) {
			kind = change.kind();
		}
		float cy = y + ROW / 2f;
		Color color = kindColor(kind);
		Icon fileIcon = change.path().endsWith(".neu") ? icon(FontAwesome.SITEMAP, 11, color)
				: icon(FontAwesome.FILE_TEXT_O, 12, color);
		fileIcon.paintIcon(null, g, PAD + 4, Math.round(cy - fileIcon.getIconHeight() / 2f));

		// Hover actions on the right
		float right = row.x + row.width - 6;
		List<Runnable> actions = new ArrayList<>();
		List<IconCode> actionIcons = new ArrayList<>();
		List<String> tips = new ArrayList<>();
		if (stagedList) {
			actionIcons.add(FontAwesome.MINUS);
			tips.add("Unstage");
			actions.add(() -> runGit("Unstaging…", git -> git.unstage(List.of(change.path())), false));
		} else {
			actionIcons.add(FontAwesome.PLUS);
			tips.add("Stage");
			actions.add(() -> runGit("Staging…", git -> git.stage(stagePaths(change)), false));
			actionIcons.add(FontAwesome.UNDO);
			tips.add("Discard changes");
			actions.add(() -> discard(List.of(change)));
		}
		g.setFont(NeuUI.labelFont());
		FontMetrics lm = g.getFontMetrics();
		g.setColor(color);
		g.drawString(kind.letter, right - lm.stringWidth(kind.letter), NeuUI.baseline(lm, cy));
		right -= 16;
		float actionsWidth = 0;
		if (hover > 0.05f) {
			for (int i = 0; i < actions.size(); i++) {
				Rectangle2D.Float rect = new Rectangle2D.Float(right - 22, y + 2, 22, 22);
				Composite base = g.getComposite();
				NeuUI.fade(g, NeuUI.currentAlpha(g) * hover);
				iconButton(g, rect, actionIcons.get(i), tips.get(i), key + ":a" + i, actions.get(i), true, 11);
				g.setComposite(base);
				right -= 24;
				actionsWidth += 24;
			}
		}

		g.setFont(Neu.font_small.deriveFont(13f));
		FontMetrics fm = g.getFontMetrics();
		float textX = PAD + 24;
		float avail = right - textX - 4;
		String name = NeuUI.fit(fm, change.fileName(), Math.round(avail));
		g.setColor(kind == ChangeKind.DELETED ? NeuUI.mix(TEXT, DELETED, 0.5f) : TEXT);
		g.drawString(name, textX, NeuUI.baseline(fm, cy));
		float used = fm.stringWidth(name);
		if (kind == ChangeKind.DELETED) {
			g.setColor(NeuUI.withAlpha(DELETED, 0.7f));
			g.fill(new Rectangle2D.Float(textX, cy, used, 1));
		}
		String folder = change.folder();
		if (change.originalPath() != null) {
			folder = "← " + change.originalPath();
		}
		if (!folder.isEmpty() && avail - used > 30) {
			g.setFont(NeuUI.smallFont());
			FontMetrics sm = g.getFontMetrics();
			g.setColor(DIM);
			g.drawString(NeuUI.fit(sm, folder, Math.round(avail - used - 10)), textX + used + 8, NeuUI.baseline(sm, cy));
		}
		File file = new File(session.project().root(), change.path());
		addHit(row, isGraphFile(file) ? () -> pressFile(file, key) : null, () -> openChangeMenu(change, stagedList, row), null,
				change.path() + "  -  " + describe(kind) + (stagedList ? " (staged)" : ""), key);
		return y + ROW;
	}

	private static String describe(ChangeKind kind) {
		return switch (kind) {
		case MODIFIED -> "modified";
		case ADDED -> "added";
		case DELETED -> "deleted";
		case RENAMED -> "renamed";
		case UNTRACKED -> "new file";
		case CONFLICTED -> "conflict";
		};
	}

	private void drawCommitInput(Graphics2D g, Status status) {
		Rectangle2D.Float rect = commitInput;
		if (!visibleRow(rect.y, rect.height)) {
			return;
		}
		float focus = motion.glide("commitFocus", editing && isFocused() ? 1f : 0f, 20f);
		NeuUI.input(g, rect, focus, messageError);
		g.setFont(Neu.font_small.deriveFont(13f));
		FontMetrics fm = g.getFontMetrics();
		float inner = rect.width - 20;
		float cy = rect.y + rect.height / 2f;
		Shape saved = g.getClip();
		g.clip(new Rectangle2D.Float(rect.x + 8, rect.y + 2, inner + 4, rect.height - 4));
		if (message.isEmpty()) {
			g.setColor(DIM);
			String branch = status.branch().isBlank() || status.detached() ? "" : " on '" + status.branch() + "'";
			String hint = "Message (" + NeuUI.shortcut("Enter") + " to commit" + branch + ")";
			g.drawString(NeuUI.fit(fm, hint, Math.round(inner)), rect.x + 10, NeuUI.baseline(fm, cy));
		} else {
			visibleStart = Math.min(visibleStart, caret);
			while (visibleStart < caret && fm.stringWidth(message.substring(visibleStart, caret)) > inner) {
				visibleStart++;
			}
			String shown = message.substring(visibleStart);
			if (hasSelection()) {
				int lo = Math.max(visibleStart, Math.min(anchor, caret));
				int hi = Math.max(visibleStart, Math.max(anchor, caret));
				float sx = rect.x + 10 + fm.stringWidth(message.substring(visibleStart, lo));
				float sw = fm.stringWidth(message.substring(lo, hi));
				NeuUI.textSelection(g, sx, rect.y + 8, sw, rect.height - 16);
			}
			g.setColor(TEXT);
			g.drawString(shown, rect.x + 10, NeuUI.baseline(fm, cy));
		}
		if (editing && isFocused()) {
			float cx = rect.x + 10 + fm.stringWidth(message.substring(Math.min(visibleStart, caret), caret));
			NeuUI.caret(g, motion, cx, rect.y + 9, rect.height - 18, sinceEdit);
		}
		g.setClip(saved);
		addHit(new Rectangle2D.Float(rect.x, rect.y, rect.width, rect.height), this::focusCommitInput, null,
				TEXT_CURSOR, null, "commitInput");
	}

	private float drawCommitButton(Graphics2D g, Snapshot snap, float w, float y) {
		Status status = snap.status();
		int changes = status.changes().size();
		int staged = status.stagedCount();
		String label;
		Runnable action;
		boolean enabled = !session.isBusy();
		IconCode iconCode = FontAwesome.CHECK;
		if (changes > 0) {
			label = staged > 0 ? "Commit " + staged + " staged" : "Commit all " + changes;
			action = this::commit;
		} else if (status.ahead() > 0 && !snap.remotes().isEmpty()) {
			label = "Push " + status.ahead() + " commit" + (status.ahead() == 1 ? "" : "s");
			iconCode = FontAwesome.ARROW_UP;
			action = () -> runGit("Pushing…", git -> git.push(session.git().status()), false);
		} else if (status.behind() > 0) {
			label = "Pull " + status.behind() + " commit" + (status.behind() == 1 ? "" : "s");
			iconCode = FontAwesome.ARROW_DOWN;
			action = () -> runGit("Pulling…", GitService::pull, true);
		} else if (status.upstream().isBlank() && !snap.remotes().isEmpty() && status.hasCommits()) {
			label = "Publish branch";
			iconCode = FontAwesome.CLOUD_UPLOAD;
			action = () -> runGit("Publishing…", git -> git.push(session.git().status()), false);
		} else {
			label = "Nothing to commit";
			action = null;
			enabled = false;
		}
		Rectangle2D.Float more = new Rectangle2D.Float(w - PAD - 4 - 34, y, 34, 32);
		Rectangle2D.Float button = new Rectangle2D.Float(PAD, y, more.x - PAD - 6, 32);
		if (visibleRow(y, 32)) {
			Color fg = enabled ? NeuUI.readableOn(NeuUI.accent()) : DIM;
			NeuUI.button(g, button, label, icon(iconCode, 12, fg), NeuUI.ButtonStyle.PRIMARY,
					hoverOf("commitButton", button), enabled);
			if (enabled && action != null) {
				addHit(button, action, null, null, null, "commitButton");
			}
			NeuUI.button(g, more, "", icon(FontAwesome.ELLIPSIS_H, 12, TEXT), NeuUI.ButtonStyle.SECONDARY,
					hoverOf("commitMore", more), true);
			addHit(more, () -> openGitMenu(more), null, null, "More: amend, stash, push, pull…", "commitMore");
		}
		return y + 40;
	}

	// History

	private float drawHistorySection(Graphics2D g, Snapshot snap, float w, float y) {
		if (!snap.status().repository()) {
			return y;
		}
		y = sectionHeader(g, "history", "History", null, w, y, List.of());
		List<Commit> history = snap.history();
		if (history.isEmpty()) {
			g.setFont(NeuUI.smallFont());
			g.setColor(DIM);
			if (visibleRow(y, 22)) {
				g.drawString("No commits yet.", PAD + 4, NeuUI.baseline(g.getFontMetrics(), y + 11));
			}
			return y + 30;
		}
		int rowHeight = 40;
		for (int i = 0; i < history.size(); i++) {
			Commit commit = history.get(i);
			if (!visibleRow(y, rowHeight)) {
				y += rowHeight;
				continue;
			}
			Rectangle2D.Float row = new Rectangle2D.Float(4, y, w - 10, rowHeight);
			String key = "commit:" + commit.hash();
			float hover = hoverOf(key, row);
			if (hover > 0.01f) {
				g.setColor(NeuUI.withAlpha(NeuUI.HOVER, hover));
				g.fill(NeuUI.round(row, 14));
			}
			float lineX = PAD + 8;
			g.setColor(new Color(255, 255, 255, 28));
			if (i > 0) {
				g.fill(new Rectangle2D.Float(lineX - 0.5f, y, 1, 14));
			}
			if (i < history.size() - 1) {
				g.fill(new Rectangle2D.Float(lineX - 0.5f, y + 20, 1, rowHeight - 20));
			}
			boolean head = i == 0;
			g.setColor(head ? NeuUI.accent() : new Color(0x6E6E78));
			g.fill(new Ellipse2D.Float(lineX - 4, y + 13, 8, 8));
			if (head) {
				g.setColor(BG);
				g.fill(new Ellipse2D.Float(lineX - 1.5f, y + 15.5f, 3, 3));
			}
			float textX = lineX + 14;
			g.setFont(Neu.font_small.deriveFont(13f));
			FontMetrics fm = g.getFontMetrics();
			float right = row.x + row.width - 8;
			String refs = shortRefs(commit.refs());
			if (!refs.isEmpty()) {
				g.setFont(NeuUI.labelFont());
				String fitted = NeuUI.fit(g.getFontMetrics(), refs, Math.round(w * 0.35f));
				right = NeuUI.pill(g, fitted, Math.round(right), Math.round(y + 17), NeuUI.accent()) - 6;
				g.setFont(Neu.font_small.deriveFont(13f));
			}
			g.setColor(TEXT);
			g.drawString(NeuUI.fit(fm, commit.subject(), Math.round(right - textX)), textX, y + 21);
			g.setFont(NeuUI.smallFont());
			FontMetrics sm = g.getFontMetrics();
			g.setColor(DIM);
			String meta = commit.shortHash() + "  ·  " + commit.author() + "  ·  " + GitService.relativeTime(commit.epochSeconds());
			g.drawString(NeuUI.fit(sm, meta, Math.round(row.x + row.width - 8 - textX)), textX, y + 35);
			addHit(row, () -> showCommit(commit), () -> openCommitMenu(commit, row, head), null, null, key);
			y += rowHeight;
		}
		return y + 8;
	}

	private static String shortRefs(String refs) {
		if (refs == null || refs.isBlank()) {
			return "";
		}
		List<String> kept = new ArrayList<>();
		for (String ref : refs.split(",\\s*")) {
			String r = ref.replace("HEAD -> ", "").replace("tag: ", "#").strip();
			if (!r.isEmpty() && !r.equals("HEAD") && !r.endsWith("/HEAD")) {
				kept.add(r);
			}
		}
		return String.join(" ", kept);
	}

	static void chooseProjectFolder(GraphicsPanel panel, String title, File start, Consumer<File> result) {
		NeuFileChooser.folder(panel, title, start, false, chosen -> {
			File root = NeuProject.findProjectRoot(chosen);
			result.accept(root != null ? root : chosen);
		});
	}

	// Notes and widgets

	private float drawNote(Graphics2D g, float w, float y, String line1, String line2) {
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		if (visibleRow(y, 40)) {
			g.setColor(MUTED);
			g.drawString(NeuUI.fit(fm, line1, Math.round(w - PAD * 2 - 8)), PAD + 4, y + 16);
			g.setColor(DIM);
			g.drawString(NeuUI.fit(fm, line2, Math.round(w - PAD * 2 - 8)), PAD + 4, y + 34);
		}
		return y + 46;
	}

	private void iconButton(Graphics2D g, Rectangle2D.Float rect, IconCode code, String tooltip, String key,
			Runnable action, boolean enabled) {
		iconButton(g, rect, code, tooltip, key, action, enabled, 13);
	}

	private void iconButton(Graphics2D g, Rectangle2D.Float rect, IconCode code, String tooltip, String key,
			Runnable action, boolean enabled, int size) {
		float hover = enabled ? hoverOf(key, rect) : 0f;
		if (hover > 0.01f) {
			g.setColor(NeuUI.withAlpha(Color.white, 0.10f * hover));
			g.fill(NeuUI.round(rect, Math.min(rect.width, 16)));
		}
		Color color = !enabled ? DIM : NeuUI.mix(MUTED, Color.white, hover);
		Icon icon = icon(code, size, color);
		icon.paintIcon(null, g, Math.round(rect.x + (rect.width - icon.getIconWidth()) / 2f),
				Math.round(rect.y + (rect.height - icon.getIconHeight()) / 2f));
		if (enabled) {
			addHit(rect, action, null, null, tooltip, key);
		}
	}

	private void drawTooltip(Graphics2D g, float dt) {
		String tip = hoverTooltip;
		if (tip == null || hoverTooltipTime < 0.6f || resizing || resourceDragging || previewShown) {
			return;
		}
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		Vector2D mouse = localMouse();
		String text = NeuUI.fit(fm, tip, 420);
		float w = fm.stringWidth(text) + 18;
		float h = 24;
		float x = Math.max(4, Math.min(graphicsPanel.getWidth() - bounds.position.x - graphicsPanel.getWidth() / 2f - w - 4,
				mouse.x + 12));
		float y = mouse.y + 18;
		float fade = NeuUI.clamp01((hoverTooltipTime - 0.6f) / 0.12f);
		Composite base = g.getComposite();
		NeuUI.fade(g, fade);
		g.setColor(new Color(0x0B0B0D));
		g.fill(new RoundRectangle2D.Float(x, y, w, h, 12, 12));
		g.setColor(NeuUI.HAIRLINE);
		g.setStroke(new BasicStroke(1f));
		g.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1, h - 1, 12, 12));
		g.setColor(MUTED);
		g.drawString(text, x + 9, NeuUI.baseline(fm, y + h / 2f));
		g.setComposite(base);
	}

	private void drawFlash(Graphics2D g, float w) {
		String text = flash;
		if (text == null) {
			return;
		}
		float age = (System.nanoTime() - flashNanos) / 1e9f;
		if (age > 3.2f) {
			flash = null;
			return;
		}
		float alpha = age < 0.15f ? age / 0.15f : age > 2.8f ? (3.2f - age) / 0.4f : 1f;
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		String shown = NeuUI.fit(fm, text, Math.round(w - 40));
		float bw = fm.stringWidth(shown) + 24;
		float x = (w - bw) / 2f;
		float y = bounds.size.y - 44;
		Composite base = g.getComposite();
		NeuUI.fade(g, alpha);
		NeuUI.popup(g, new Rectangle2D.Float(x, y, bw, 28));
		g.setColor(flashError ? NeuUI.DANGER : NeuUI.SUCCESS);
		g.drawString(shown, x + 12, NeuUI.baseline(fm, y + 14));
		g.setComposite(base);
	}

	private void showFlash(String text, boolean error) {
		flash = text;
		flashError = error;
		flashNanos = System.nanoTime();
	}

	private boolean visibleRow(float y, float height) {
		return bodyClip == null || (y + height >= bodyClip.y && y <= bodyClip.y + bodyClip.height);
	}

	private float hoverOf(String hoverId, Rectangle2D.Float rect) {
		boolean over = isHovered() && !resizing && !resizeHovered && rect.contains(localMouse())
				&& (bodyClip == null || bodyClip.contains(localMouse()) || rect.y < HEADER + BRANCH_BAR);
		return motion.hover(hoverId, over);
	}

	private void addHit(Rectangle2D.Float rect, Runnable click, Runnable rightClick, Cursor cursor, String tooltip,
			String key) {
		if (building == null) {
			return;
		}
		Rectangle2D.Float area = new Rectangle2D.Float(rect.x, rect.y, rect.width, rect.height);
		if (bodyClip != null && rect.y >= HEADER + BRANCH_BAR - 1) {
			Rectangle2D.intersect(area, bodyClip, area);
			if (area.width <= 0 || area.height <= 0) {
				return;
			}
		}
		building.add(new Hit(area, click, rightClick, cursor, tooltip, key));
	}

	private Vector2D localMouse() {
		Vector2D mouse = getCamera().getWorldMouse();
		return new Vector2D(mouse.x - bounds.position.x, mouse.y - bounds.position.y);
	}

	private Hit hitAt(Vector2D local) {
		List<Hit> list = hits;
		for (int i = list.size() - 1; i >= 0; i--) {
			if (list.get(i).rect().contains(local.x, local.y)) {
				return list.get(i);
			}
		}
		return null;
	}

	// Update

	@Override
	public void think(Float delta) {
		session.refreshIfOlderThan(isCollapsedView() ? 8000 : 2500);
		watchProjectGraphs();
		sinceEdit += delta;
		Vector2D local = localMouse();
		if (resizing) {
			if (graphicsPanel.getInputController().lmd) {
				width = clampWidth(Math.round(local.x));
				shownWidth = width;
			} else {
				resizing = false;
				host.layoutChanged(width, visible);
			}
		}
		if (splitDragging) {
			if (graphicsPanel.getInputController().lmd) {
				float top = HEADER + BRANCH_BAR;
				float body = Math.max(1, bounds.size.y - top);
				split = Math.max(0.12f, Math.min(0.88f, (local.y - top) / body));
			} else {
				splitDragging = false;
			}
		}
		splitHovered = !resizing && !isCollapsedView() && isHovered() && overSplitter(local);
		Hit hit = isHovered() && !splitHovered && !splitDragging ? hitAt(local) : null;
		String tipKey = hit == null ? null : hit.key();
		if (tipKey != null && tipKey.equals(hoverTooltipKey)) {
			hoverTooltipTime += delta;
		} else {
			hoverTooltipKey = tipKey;
			hoverTooltip = hit == null ? null : hit.tooltip();
			hoverTooltipTime = 0;
		}
		if (resizing || (isHovered() && !isCollapsedView() && local.x >= bounds.size.x - RESIZE_GRAB)) {
			hoverCursor = RESIZE_CURSOR;
		} else if (splitDragging || splitHovered) {
			hoverCursor = SPLIT_CURSOR;
		} else if (hit != null && hit.cursor() != null) {
			hoverCursor = hit.cursor();
		} else if (hit != null && (hit.click() != null)) {
			hoverCursor = graphicsPanel.getHand();
		} else {
			hoverCursor = graphicsPanel.getDef();
		}
		if (editing && !isFocused()) {
			editing = false;
		}
		trackResourceDrag(local);
		trackMediaHover(hit, delta);
	}

	// Input

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isHovered()) {
			lastClickKey = null;
			if (editing && button == ButtonType.LEFT) {
				editing = false;
			}
			return;
		}
		Vector2D local = localMouse();
		Hit hit = hitAt(local);
		if (button != ButtonType.LEFT || hit == null || lastClickKey != null && !lastClickKey.equals(hit.key())) {
			lastClickKey = null;
		}
		if (button == ButtonType.LEFT && !isCollapsedView() && local.x >= bounds.size.x - RESIZE_GRAB) {
			resizing = true;
			return;
		}
		if (button == ButtonType.LEFT && !isCollapsedView() && overSplitter(local)) {
			splitDragging = true;
			editing = false;
			return;
		}
		if (button == ButtonType.LEFT) {
			selectedFileKey = null;
			if (hit == null || !"commitInput".equals(hit.key())) {
				editing = false;
			}
			if (hit != null && hit.click() != null) {
				hit.click().run();
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT && dragResource != null) {
			releaseFile(localMouse());
		}
		if (button == ButtonType.RIGHT && isHovered()) {
			Hit hit = hitAt(localMouse());
			if (hit != null && hit.rightClick() != null) {
				hit.rightClick().run();
			} else if (!isCollapsedView()) {
				openProjectMenu(null);
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (!isHovered() || isCollapsedView()) {
			return;
		}
		(localMouse().y < splitY ? filesPane : gitPane).scrollBy(amount);
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onBlur() {
		editing = false;
	}

	// Resource previews and dragging resources onto the graph

	private static final float PREVIEW_DELAY = 0.35f;
	private static final int PREVIEW_MAX_W = 260;
	private static final int PREVIEW_MAX_H = 200;
	private static final int DRAG_THRESHOLD = 6;
	private static final ExecutorService PREVIEW_LOADER = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, "project-media-preview");
		thread.setDaemon(true);
		return thread;
	});

	/** A loaded hover preview: the thumbnail (null when it can't be drawn) and a detail line. */
	private record MediaPreview(BufferedImage image, String detail, boolean video) {
	}

	private final Map<String, MediaPreview> previews = Collections
			.synchronizedMap(new LinkedHashMap<String, MediaPreview>(32, 0.75f, true) {
				private static final long serialVersionUID = 1L;

				@Override
				protected boolean removeEldestEntry(Map.Entry<String, MediaPreview> eldest) {
					return size() > 32;
				}
			});
	private final Set<String> previewsLoading = ConcurrentHashMap.newKeySet();
	private File previewFile;
	private Rectangle2D.Float previewRow;
	private float previewHover;
	private boolean previewShown;

	/** The pressed project file, pending a click or drag. */
	private File dragResource;
	private Vector2D dragStart;
	private boolean resourceDragging;
	/** True while the drag is over the agent chat, where releasing attaches the file. */
	private boolean dragOverChat;

	/** The res/ file a hit's row stands for, or null when it isn't one. */
	private File resourceFile(String key) {
		if (key == null || !key.startsWith("file:" + NeuProject.RES_DIR + "/")) {
			return null;
		}
		NeuProject project = session.project();
		return project == null ? null : new File(project.root(), key.substring("file:".length()));
	}

	private static boolean isMedia(File file) {
		return file != null && file.isFile() && DynamicPreview.supportedPath(file.toPath());
	}

	private void trackMediaHover(Hit hit, float delta) {
		File file = hit == null || resourceDragging || menu != null || resizing ? null : resourceFile(hit.key());
		if (!isMedia(file)) {
			previewFile = null;
			previewRow = null;
			previewHover = 0;
			return;
		}
		if (!file.equals(previewFile)) {
			previewFile = file;
			previewHover = 0;
		} else {
			previewHover += delta;
		}
		previewRow = hit.rect();
		if (previewHover >= PREVIEW_DELAY * 0.5f) {
			requestPreview(file);
		}
	}

	private static String previewKey(File file) {
		return file.getAbsolutePath() + "@" + file.lastModified() + ":" + file.length();
	}

	private void requestPreview(File file) {
		String key = previewKey(file);
		if (previews.containsKey(key) || !previewsLoading.add(key)) {
			return;
		}
		PREVIEW_LOADER.execute(() -> {
			try {
				previews.put(key, loadPreview(file));
			} finally {
				previewsLoading.remove(key);
			}
		});
	}

	private static MediaPreview loadPreview(File file) {
		String extension = extensionOf(file.getName());
		String kind = switch (extension) {
		case "mp4", "m4v", "mov", "mkv", "webm", "avi", "mpg", "mpeg" -> "Video";
		case "wav", "ogg", "mp3", "mid", "midi" -> "Audio";
		case "obj", "stl", "glb" -> "3D model";
		default -> "Image";
		};
		StringBuilder detail = new StringBuilder();
		if (kind.equals("Image")) {
			String size = imageSize(file);
			detail.append(size == null ? kind : size);
		} else {
			detail.append(kind);
		}
		detail.append("  ·  ").append(extension.toUpperCase(Locale.ROOT)).append("  ·  ")
				.append(ChatMedia.humanSize(file.length()));
		BufferedImage image = null;
		try {
			// Twice the shown size so the card stays sharp on HiDPI screens
			image = DynamicPreview.thumbnail(file.toPath(), PREVIEW_MAX_W * 2, 0);
		} catch (Throwable e) {
			detail.append("  ·  no preview");
		}
		return new MediaPreview(image, detail.toString(), kind.equals("Video"));
	}

	private static String extensionOf(String name) {
		int dot = name.lastIndexOf('.');
		return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	/** "1920 × 1080" from the image header, without decoding the pixels. */
	private static String imageSize(File file) {
		try (ImageInputStream input = ImageIO.createImageInputStream(file)) {
			if (input == null) {
				return null;
			}
			var readers = ImageIO.getImageReaders(input);
			if (!readers.hasNext()) {
				return null;
			}
			ImageReader reader = readers.next();
			try {
				reader.setInput(input, true, true);
				return reader.getWidth(0) + " × " + reader.getHeight(0);
			} finally {
				reader.dispose();
			}
		} catch (Exception e) {
			return null;
		}
	}

	/** The hover card beside the panel showing the hovered res/ media file. */
	private void drawMediaPreview(Graphics2D g, float w) {
		File file = previewFile;
		Rectangle2D.Float row = previewRow;
		previewShown = false;
		if (file == null || row == null || previewHover < PREVIEW_DELAY || resourceDragging) {
			return;
		}
		previewShown = true;
		MediaPreview preview = previews.get(previewKey(file));
		BufferedImage image = preview == null ? null : preview.image();
		float imageW = 0, imageH = 0;
		if (image != null) {
			float natural = Math.max(image.getWidth(), image.getHeight());
			// Large thumbnails come in at twice the shown size; tiny images are blown up a little.
			float scale = Math.min(PREVIEW_MAX_W / (float) image.getWidth(), PREVIEW_MAX_H / (float) image.getHeight());
			scale = Math.min(scale, Math.max(1f, 96f / natural));
			imageW = Math.max(1, image.getWidth() * scale);
			imageH = Math.max(1, image.getHeight() * scale);
		}
		g.setFont(Neu.font_small.deriveFont(13f));
		FontMetrics nameMetrics = g.getFontMetrics();
		float cardW = Math.max(200, imageW + 16);
		float textTop = image != null ? 8 + imageH + 8 : 10;
		float cardH = textTop + 40;
		float x = w + 10;
		float y = row.y + row.height / 2f - cardH / 2f;
		y = Math.max(HEADER + 4, Math.min(bounds.size.y - cardH - 8, y));
		Composite base = g.getComposite();
		NeuUI.fade(g, NeuUI.clamp01((previewHover - PREVIEW_DELAY) / 0.12f));
		Rectangle2D.Float card = new Rectangle2D.Float(x, y, cardW, cardH);
		NeuUI.popup(g, card);
		if (image != null) {
			float ix = x + (cardW - imageW) / 2f;
			float iy = y + 8;
			if (image.getColorModel().hasAlpha()) {
				drawChecker(g, new Rectangle2D.Float(ix, iy, imageW, imageH));
			}
			Graphics2D ig = (Graphics2D) g.create();
			try {
				boolean pixelArt = imageW > image.getWidth() * 1.5f;
				ig.setRenderingHint(RenderingHints.KEY_INTERPOLATION, pixelArt
						? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
						: RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				ig.drawImage(image, Math.round(ix), Math.round(iy), Math.round(imageW), Math.round(imageH), null);
			} finally {
				ig.dispose();
			}
			if (preview.video()) {
				drawPlayBadge(g, ix + imageW / 2f, iy + imageH / 2f);
			}
		}
		float textX = x + 10;
		g.setColor(TEXT);
		g.drawString(NeuUI.fit(nameMetrics, file.getName(), Math.round(cardW - 20)), textX,
				NeuUI.baseline(nameMetrics, y + textTop + 8));
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		String detail = preview == null ? "Loading preview…" : preview.detail();
		g.setColor(MUTED);
		g.drawString(NeuUI.fit(fm, detail, Math.round(cardW - 20)), textX, NeuUI.baseline(fm, y + textTop + 27));
		g.setComposite(base);
	}

	private static void drawChecker(Graphics2D g, Rectangle2D.Float rect) {
		Shape clip = g.getClip();
		g.clip(rect);
		g.setColor(new Color(0x2A2A30));
		g.fill(rect);
		g.setColor(new Color(0x1E1E22));
		int cell = 8;
		for (int cy = 0; cy * cell < rect.height; cy++) {
			for (int cx = (cy % 2); cx * cell < rect.width; cx += 2) {
				g.fill(new Rectangle2D.Float(rect.x + cx * cell, rect.y + cy * cell, cell, cell));
			}
		}
		g.setClip(clip);
	}

	private static void drawPlayBadge(Graphics2D g, float cx, float cy) {
		g.setColor(new Color(0, 0, 0, 150));
		g.fill(new Ellipse2D.Float(cx - 18, cy - 18, 36, 36));
		Path2D.Float play = new Path2D.Float();
		play.moveTo(cx - 5, cy - 9);
		play.lineTo(cx + 9, cy);
		play.lineTo(cx - 5, cy + 9);
		play.closePath();
		g.setColor(Color.white);
		g.fill(play);
	}

	private void trackResourceDrag(Vector2D local) {
		if (dragResource == null || !graphicsPanel.getInputController().lmd) {
			return;
		}
		if (resourceDragging || local.distance(dragStart) > DRAG_THRESHOLD) {
			resourceDragging = true;
			dragOverChat = host.trackAgentChatDrag(true);
		}
	}

	private void releaseFile(Vector2D local) {
		File file = dragResource;
		// A quick drag can start and finish between two frames.
		boolean dragged = resourceDragging || local.distance(dragStart) > DRAG_THRESHOLD;
		dragResource = null;
		dragStart = null;
		resourceDragging = false;
		dragOverChat = false;
		if (!dragged) {
			Hit hit = hitAt(local);
			if (hit != null && selectedFileKey.equals(hit.key())) {
				clickFile(file);
			} else {
				lastClickKey = null;
			}
			return;
		}
		lastClickKey = null;
		boolean onChat = host.trackAgentChatDrag(false);
		String path = session.project().relativize(file);
		if (onChat) {
			if (host.attachToAgentChat(List.of(file))) {
				showFlash("Attached " + path + " to the agent chat", false);
			} else {
				showFlash("Already attached, or the message is full", true);
			}
			return;
		}
		if (!overGraph(local)) {
			return;
		}
		boolean module = isGraphFile(file);
		if (!module && !path.startsWith(NeuProject.RES_DIR + "/")) {
			showFlash("Drag a .neu or res/ file onto the graph, or attach this file to the agent chat.", true);
			return;
		}
		try {
			boolean added = module ? host.addModuleNode(file) : host.addResourceNode(file, path);
			if (added) {
				showFlash(module ? "Added " + path + " as a module" : "Added a Read File node for " + path, false);
			} else {
				showFlash("Open a graph to add " + path, true);
			}
		} catch (RuntimeException e) {
			showFlash("Could not import " + path + ": " + e.getMessage(), true);
		}
	}

	/** True when the mouse is out over the graph canvas rather than the panel or the tab bar. */
	private boolean overGraph(Vector2D local) {
		return local.x > bounds.size.x && local.x < graphicsPanel.getWidth() && local.y > HEADER && local.y < bounds.size.y;
	}

	/** The chip that follows the mouse while a resource is dragged. */
	private void drawResourceDrag(Graphics2D g, float w) {
		File file = dragResource;
		if (!resourceDragging || file == null) {
			return;
		}
		Vector2D mouse = localMouse();
		String path = session.project().relativize(file);
		boolean module = isGraphFile(file);
		boolean canDrop = module || path.startsWith(NeuProject.RES_DIR + "/");
		boolean ready = dragOverChat || canDrop && overGraph(mouse);
		g.setFont(Neu.font_small.deriveFont(13f));
		FontMetrics fm = g.getFontMetrics();
		String label = NeuUI.fit(fm, path, 320);
		g.setFont(NeuUI.smallFont());
		FontMetrics hm = g.getFontMetrics();
		String hint = dragOverChat ? "Release to attach to the agent chat"
				: ready ? (module ? "Release to add a module" : "Release to add a Read File node")
						: canDrop ? "Drag onto the graph or the agent chat" : "Drag onto the agent chat";
		float chipW = Math.max(fm.stringWidth(label), hm.stringWidth(hint)) + 44;
		float chipH = 44;
		float x = mouse.x + 14;
		float y = mouse.y + 12;
		Rectangle2D.Float chip = new Rectangle2D.Float(x, y, chipW, chipH);
		NeuUI.popup(g, chip);
		g.setColor(ready ? NeuUI.INFO : NeuUI.HAIRLINE);
		g.setStroke(new BasicStroke(ready ? 1.5f : 1f));
		g.draw(NeuUI.outline(chip, NeuUI.CARD_ARC));
		Icon icon = icon(FontAwesome.FILE_O, 13, ready ? NeuUI.INFO : MUTED);
		icon.paintIcon(null, g, Math.round(x + 12), Math.round(y + 9));
		g.setFont(Neu.font_small.deriveFont(13f));
		g.setColor(TEXT);
		g.drawString(label, x + 32, NeuUI.baseline(fm, y + 15));
		g.setFont(NeuUI.smallFont());
		g.setColor(ready ? NeuUI.INFO : MUTED);
		g.drawString(hint, x + 32, NeuUI.baseline(hm, y + 31));
	}

	// Commit message editing

	private void focusCommitInput() {
		editing = true;
		anchor = -1;
		sinceEdit = 0;
		messageError = false;
		Vector2D local = localMouse();
		FontMetrics fm = graphicsPanel.getFontMetrics(Neu.font_small.deriveFont(13f));
		float rel = local.x - commitInput.x - 10;
		int index = visibleStart;
		while (index < message.length() && fm.stringWidth(message.substring(visibleStart, index + 1)) <= rel) {
			index++;
		}
		caret = Math.max(0, Math.min(message.length(), index));
		takeFocus();
	}

	private boolean hasSelection() {
		return anchor >= 0 && anchor != caret;
	}

	private void insert(String text) {
		text = text.replace("\r", "").replace("\n", " ");
		if (hasSelection()) {
			int lo = Math.min(anchor, caret);
			int hi = Math.max(anchor, caret);
			message = message.substring(0, lo) + message.substring(hi);
			caret = lo;
		}
		message = message.substring(0, caret) + text + message.substring(caret);
		caret += text.length();
		anchor = -1;
		sinceEdit = 0;
		messageError = false;
	}

	@Override
	public void keyPressed(KeyEvent event) {
		boolean command = MAC ? event.isMetaDown() : event.isControlDown();
		// Global toggle, whether or not the panel has focus
		if (command && event.isShiftDown() && event.getKeyCode() == KeyEvent.VK_E) {
			event.consume();
			togglePanel();
			return;
		}
		if (!editing || !isFocused()) {
			return;
		}
		int code = event.getKeyCode();
		boolean shift = event.isShiftDown();
		switch (code) {
		case KeyEvent.VK_ENTER -> {
			event.consume();
			commit();
		}
		case KeyEvent.VK_ESCAPE -> {
			editing = false;
			Display.setFocused(null);
		}
		case KeyEvent.VK_LEFT -> moveCaret(command ? 0 : caret - 1, shift);
		case KeyEvent.VK_RIGHT -> moveCaret(command ? message.length() : caret + 1, shift);
		case KeyEvent.VK_HOME -> moveCaret(0, shift);
		case KeyEvent.VK_END -> moveCaret(message.length(), shift);
		case KeyEvent.VK_BACK_SPACE -> {
			if (hasSelection()) {
				insert("");
			} else if (caret > 0) {
				message = message.substring(0, caret - 1) + message.substring(caret);
				caret--;
				sinceEdit = 0;
			}
		}
		case KeyEvent.VK_DELETE -> {
			if (hasSelection()) {
				insert("");
			} else if (caret < message.length()) {
				message = message.substring(0, caret) + message.substring(caret + 1);
				sinceEdit = 0;
			}
		}
		default -> {
			if (command && code == KeyEvent.VK_A) {
				anchor = 0;
				caret = message.length();
			} else if (command && (code == KeyEvent.VK_C || code == KeyEvent.VK_X) && hasSelection()) {
				String selected = message.substring(Math.min(anchor, caret), Math.max(anchor, caret));
				try {
					Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(selected), null);
				} catch (Exception ignored) {
				}
				if (code == KeyEvent.VK_X) {
					insert("");
				}
			} else if (command && code == KeyEvent.VK_V) {
				try {
					Object text = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
					if (text != null) {
						insert(text.toString());
					}
				} catch (Exception ignored) {
				}
			}
		}
		}
	}

	private void moveCaret(int target, boolean select) {
		target = Math.max(0, Math.min(message.length(), target));
		if (select) {
			if (anchor < 0) {
				anchor = caret;
			}
		} else {
			anchor = -1;
		}
		caret = target;
		sinceEdit = 0;
	}

	@Override
	public void keyTyped(KeyEvent event) {
		if (!editing || !isFocused() || event.isControlDown() || event.isMetaDown()) {
			return;
		}
		char c = event.getKeyChar();
		if (c != KeyEvent.CHAR_UNDEFINED && !Character.isISOControl(c)) {
			insert(String.valueOf(c));
		}
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	// Git actions

	private void commit() {
		Status status = session.snapshot().status();
		if (status.changes().isEmpty()) {
			showFlash("Nothing to commit", false);
			return;
		}
		String text = message.strip();
		if (text.isEmpty()) {
			messageError = true;
			editing = true;
			takeFocus();
			showFlash("Write a commit message first", true);
			return;
		}
		boolean all = status.stagedCount() == 0;
		Runnable doCommit = () -> runGit("Committing…", git -> git.commit(text, all), false, () -> {
			message = "";
			caret = 0;
			anchor = -1;
			visibleStart = 0;
			showFlash("Committed: " + text, false);
		});
		List<File> unsaved = host.unsavedProjectFiles();
		if (unsaved.isEmpty()) {
			doCommit.run();
		} else {
			host.confirm("Save before committing?",
					unsaved.size() + " open graph" + (unsaved.size() == 1 ? " has" : "s have")
							+ " unsaved changes that would not be included. Save " + (unsaved.size() == 1 ? "it" : "them")
							+ " first?",
					save -> {
						if (save) {
							host.saveProjectFiles();
						}
						// Let the save reach the disk before git looks at it
						session.refresh();
						doCommit.run();
					});
		}
	}

	private void runGit(String label, ProjectSession.Operation op, boolean reloadAfter) {
		runGit(label, op, reloadAfter, null);
	}

	private void runGit(String label, ProjectSession.Operation op, boolean reloadAfter, Runnable onSuccess) {
		session.perform(label, op, () -> {
			if (reloadAfter) {
				host.reloadFromDisk();
			}
			if (onSuccess != null) {
				onSuccess.run();
			}
		});
	}

	/** Checks out, pulls etc. only when no open graph would lose edits. */
	private void guardUnsaved(String action, Runnable then) {
		List<File> unsaved = host.unsavedProjectFiles();
		if (unsaved.isEmpty()) {
			then.run();
			return;
		}
		host.confirm("Unsaved changes",
				unsaved.size() + " open graph" + (unsaved.size() == 1 ? " has" : "s have") + " unsaved edits. Save before "
						+ action + "?",
				save -> {
					if (save) {
						host.saveProjectFiles();
					}
					then.run();
				});
	}

	private void initRepository() {
		session.perform("Creating repository…", git -> git.init(true), () -> showFlash("Repository created", false));
	}

	private void sync() {
		Status status = session.snapshot().status();
		if (status.upstream().isBlank()) {
			runGit("Publishing…", git -> git.push(git.status()), false, () -> showFlash("Branch published", false));
			return;
		}
		guardUnsaved("syncing", () -> runGit("Syncing…", git -> {
			git.pull();
			git.push(git.status());
		}, true, () -> showFlash("Synced with " + status.upstream(), false)));
	}

	private void addRemote() {
		host.prompt("Add Remote", "Paste the URL of an empty repository (GitHub, GitLab, a server…):", "", url -> {
			if (url == null || url.isBlank()) {
				return;
			}
			runGit("Adding remote…", git -> git.addRemote("origin", url.strip()), false,
					() -> showFlash("Remote 'origin' added - click sync to publish", false));
		});
	}

	private void discard(List<Change> changes) {
		if (changes.isEmpty()) {
			return;
		}
		String what = changes.size() == 1 ? changes.get(0).fileName() : changes.size() + " files";
		boolean untracked = changes.stream().anyMatch(c -> c.unstaged() == ChangeKind.UNTRACKED);
		confirmThen("Discard changes",
				"Discard changes to " + what + "? This cannot be undone" + (untracked ? "; new files will be deleted." : "."),
				() -> runGit("Discarding…", git -> git.discard(changes), true));
	}

	private static List<String> paths(List<Change> changes) {
		List<String> list = new ArrayList<>();
		for (Change change : changes) {
			list.addAll(stagePaths(change));
		}
		return list;
	}

	private static List<String> stagePaths(Change change) {
		List<String> list = new ArrayList<>();
		list.add(change.path());
		if (change.originalPath() != null) {
			list.add(change.originalPath());
		}
		return list;
	}

	private void showCommit(Commit commit) {
		session.query(git -> {
			List<String> files = git.filesInCommit(commit.hash());
			StringBuilder text = new StringBuilder();
			text.append(commit.subject()).append("\n\n");
			text.append(commit.shortHash()).append(" by ").append(commit.author()).append(", ")
					.append(GitService.relativeTime(commit.epochSeconds())).append(" ago\n\n");
			int shown = 0;
			for (String file : files) {
				if (shown++ >= 30) {
					text.append("… and ").append(files.size() - 30).append(" more\n");
					break;
				}
				String[] parts = file.split("\t");
				String letter = parts[0].substring(0, 1);
				text.append(letter).append("  ").append(parts[parts.length - 1]).append('\n');
			}
			host.alert(text.toString().strip());
		}, error -> host.alert("Could not read commit\n\n" + error.getMessage()));
	}

	// Menus

	static TabBarDisplay.TabContextMenu.Item item(String label, boolean enabled, Runnable action) {
		return new TabBarDisplay.TabContextMenu.Item(label, null, enabled, action);
	}

	static TabBarDisplay.TabContextMenu.Item item(String label, String hint, boolean enabled, Runnable action) {
		return new TabBarDisplay.TabContextMenu.Item(label, hint, enabled, action);
	}

	private void showMenu(List<TabBarDisplay.TabContextMenu.Item> items) {
		if (menu != null && !menu.isDestroyed()) {
			menu.destroy();
		}
		menu = new TabBarDisplay.TabContextMenu(graphicsPanel, getCamera(), getCamera().getWorldMouse().clone(), items);
	}

	private void openProjectMenu(Rectangle2D.Float anchorRect) {
		NeuProject project = session.project();
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		items.add(item("Run Project", null, true, host::runProject));
		items.add(item("Build / Export…", NeuUI.shortcut("B"), true, host::buildProject));
		items.add(item("Project Settings…", true, host::showProjectSettings));
		items.add(item("Libraries…", true, host::showLibraries));
		items.add(null);
		items.add(item("Open main.neu", project.mainFile().isFile(), () -> host.openFile(project.mainFile())));
		items.add(item("New Graph…", true, () -> newGraph(project.srcDir())));
		items.add(item("Open bin/ Folder", true, () -> openWithSystem(project.binDir())));
		items.add(item(revealLabel(), true, () -> reveal(project.root())));
		items.add(item("Copy Project Path", true, () -> copy(project.root().getAbsolutePath())));
		items.add(null);
		items.add(item("Hide Panel", NeuUI.shortcut("Shift+E"), true, this::togglePanel));
		items.add(item("Close Project", true, host::closeProject));
		showMenu(items);
	}

	private void openFileMenu(FileNode node, Rectangle2D.Float row) {
		NeuProject project = session.project();
		File file = node.file();
		boolean neu = !node.directory() && node.name().toLowerCase(Locale.ROOT).endsWith(".neu");
		File folder = node.directory() ? file : file.getParentFile();
		boolean protectedPath = node.path().equals(NeuProject.SRC_DIR) || node.path().equals(NeuProject.LIB_DIR)
				|| node.path().equals(NeuProject.RES_DIR) || node.path().equals(NeuProject.BIN_DIR)
				|| node.path().equals(NeuProject.CONFIG_FILE);
		boolean resource = node.path().equals(NeuProject.RES_DIR) || node.path().startsWith(NeuProject.RES_DIR + "/");
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		if (neu) {
			items.add(item("Open", true, () -> host.openFile(file)));
			items.add(item("Set as Main Entry Point", !node.path().equals(project.main()),
					() -> session.background("Updating project…", () -> wrap(() -> {
						project.setMain(node.path());
						project.save();
					}))));
			items.add(item("Add to Standard Library", !node.path().startsWith(NeuProject.LIB_DIR + "/"),
					() -> session.background("Publishing to library…", () -> wrap(() -> {
						StandardLibrary.publish(file);
						showFlash(node.name() + " added to the standard library", false);
					}))));
			items.add(null);
		} else if (!node.directory()) {
			items.add(item("Open With Default App", true, () -> openWithSystem(file)));
			items.add(null);
		}
		boolean libFolder = node.directory() && (node.path().equals(NeuProject.LIB_DIR)
				|| node.path().startsWith(NeuProject.LIB_DIR + "/"));
		if (libFolder) {
			items.add(item("Manage Libraries…", true, host::showLibraries));
			items.add(null);
		}
		if (resource) {
			items.add(item("Add Files Here…", true, () -> addResources(folder)));
		}
		items.add(item("New Graph Here…", true, () -> newGraph(folder)));
		items.add(item("New Folder Here…", true, () -> newFolder(folder)));
		items.add(null);
		addPublicityItem(items, node);
		items.add(null);
		boolean managed = ProjectRefactor.blockedReason(project, file) != null;
		items.add(item("Rename…", !protectedPath && !managed, () -> rename(file)));
		items.add(item("Move To…", !protectedPath && !managed, () -> moveTo(file)));
		if (neu) {
			items.add(item("Find Usages", true, () -> showUsages(file)));
		}
		items.add(item("Delete", !protectedPath, () -> delete(file)));
		Change change = session.snapshot().status().changeFor(node.path());
		if (change != null) {
			items.add(null);
			items.add(item(change.isFullyStaged() ? "Unstage" : "Stage", true,
					() -> runGit("Updating index…", git -> {
						if (change.isFullyStaged()) {
							git.unstage(List.of(change.path()));
						} else {
							git.stage(stagePaths(change));
						}
					}, false)));
			items.add(item("Discard Changes", !change.isFullyStaged(), () -> discard(List.of(change))));
		}
		items.add(null);
		items.add(item("Copy Path", true, () -> copy(file.getAbsolutePath())));
		items.add(item("Copy Relative Path", true, () -> copy(node.path())));
		if (resource) {
			items.add(item("Copy Resource Path", !node.directory() || !node.path().equals(NeuProject.RES_DIR),
					() -> {
						copy(node.path());
						showFlash("Copied " + node.path() + " - paste it into a file input", false);
					}));
		}
		items.add(item(revealLabel(), true, () -> reveal(file)));
		showMenu(items);
	}

	/** "Make Public" / "Make Private" for a file-tree row, or a disabled note when it cannot change. */
	private void addPublicityItem(List<TabBarDisplay.TabContextMenu.Item> items, FileNode node) {
		NeuProject project = session.project();
		String what = node.directory() ? "Folder" : "File";
		if (project.isMarkedPublic(node.path())) {
			items.add(item("Make " + what + " Private", "public", true, () -> setPublic(node, false)));
		} else if (project.isPublic(node.path())) {
			items.add(item("Public Through a Folder Above", false, () -> {
			}));
		} else {
			String blocked = ProjectDependencies.publicityBlockedReason(project, node.path());
			items.add(item("Make " + what + " Public", blocked == null ? null : "private", blocked == null,
					() -> setPublic(node, true)));
		}
	}

	private void setPublic(FileNode node, boolean isPublic) {
		session.background(isPublic ? "Making public…" : "Making private…", () -> wrap(() -> {
			ProjectDependencies.setPublic(session.project(), node.file(), isPublic);
			showFlash(node.name() + (isPublic ? " is public: projects that depend on "
					+ session.project().name() + " can use it" : " is private"), false);
		}));
	}

	private void openChangeMenu(Change change, boolean stagedList, Rectangle2D.Float row) {
		File file = new File(session.project().root(), change.path());
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		items.add(item("Open", file.isFile() && change.path().endsWith(".neu"), () -> host.openFile(file)));
		items.add(item("Open Version at HEAD", change.path().endsWith(".neu") && change.unstaged() != ChangeKind.UNTRACKED
				&& change.staged() != ChangeKind.ADDED, () -> openHeadVersion(change)));
		items.add(null);
		if (stagedList) {
			items.add(item("Unstage", true, () -> runGit("Unstaging…", git -> git.unstage(List.of(change.path())), false)));
		} else {
			items.add(item("Stage", true, () -> runGit("Staging…", git -> git.stage(stagePaths(change)), false)));
			items.add(item("Discard Changes", true, () -> discard(List.of(change))));
		}
		items.add(null);
		items.add(item("Copy Path", true, () -> copy(file.getAbsolutePath())));
		items.add(item(revealLabel(), file.exists(), () -> reveal(file)));
		showMenu(items);
	}

	/** Opens the last committed version of a graph in a scratch tab, to compare by eye. */
	private void openHeadVersion(Change change) {
		session.query(git -> {
			String content = git.showAtHead(change.path());
			if (content == null) {
				host.alert(change.path() + " has no committed version yet.");
				return;
			}
			File temp = File.createTempFile(change.fileName().replaceFirst("(?i)\\.neu$", "") + "@HEAD-", ".neu");
			temp.deleteOnExit();
			Files.writeString(temp.toPath(), content, StandardCharsets.UTF_8);
			host.openFile(temp);
		}, error -> host.alert("Could not read HEAD version\n\n" + error.getMessage()));
	}

	private void openCommitMenu(Commit commit, Rectangle2D.Float row, boolean head) {
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		items.add(item("Show Changed Files", true, () -> showCommit(commit)));
		items.add(item("Copy Commit Hash", commit.shortHash(), true, () -> copy(commit.hash())));
		items.add(null);
		items.add(item("Create Branch From Here…", true, () -> host.prompt("New Branch",
				"Create a branch starting at " + commit.shortHash() + ":", "", name -> {
					if (name != null && !name.isBlank()) {
						guardUnsaved("switching branches", () -> runGit("Creating branch…",
								git -> git.createBranchAt(name.strip(), commit.hash()), true));
					}
				})));
		items.add(item("Revert This Commit…", true, () -> confirmThen("Revert commit",
				"Create a new commit that undoes \"" + commit.subject() + "\"?",
				() -> guardUnsaved("reverting", () -> runGit("Reverting…", git -> git.revert(commit.hash()), true)))));
		if (head) {
			items.add(item("Undo Last Commit", true, () -> confirmThen("Undo last commit",
					"Undo \"" + commit.subject() + "\"? Its changes stay in your files so you can commit again.",
					() -> runGit("Undoing commit…", GitService::undoLastCommit, false))));
		}
		showMenu(items);
	}

	private void openBranchMenu(Rectangle2D.Float pill) {
		Snapshot snap = session.snapshot();
		Status status = snap.status();
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		List<Branch> local = new ArrayList<>();
		List<Branch> remote = new ArrayList<>();
		for (Branch branch : snap.branches()) {
			(branch.remote() ? remote : local).add(branch);
		}
		items.add(item("New Branch…", true, this::newBranch));
		items.add(null);
		int shown = 0;
		for (Branch branch : local) {
			if (shown++ >= 10) {
				break;
			}
			String hint = branch.current() ? "current" : branch.track().replace("[", "").replace("]", "");
			items.add(item((branch.current() ? "● " : "   ") + branch.name(), hint, !branch.current(),
					() -> guardUnsaved("switching branches",
							() -> runGit("Switching to " + branch.name() + "…", git -> git.checkout(branch.name()), true,
									() -> showFlash("Switched to " + branch.name(), false)))));
		}
		List<Branch> remoteOnly = new ArrayList<>();
		for (Branch branch : remote) {
			String shortName = branch.name().contains("/") ? branch.name().substring(branch.name().indexOf('/') + 1)
					: branch.name();
			boolean hasLocal = local.stream().anyMatch(b -> b.name().equals(shortName));
			if (!hasLocal) {
				remoteOnly.add(branch);
			}
		}
		if (!remoteOnly.isEmpty()) {
			items.add(null);
			int r = 0;
			for (Branch branch : remoteOnly) {
				if (r++ >= 6) {
					break;
				}
				items.add(item("   " + branch.name(), "remote", true, () -> guardUnsaved("switching branches",
						() -> runGit("Checking out " + branch.name() + "…", git -> git.checkoutRemote(branch.name()), true))));
			}
		}
		items.add(null);
		List<Branch> others = local.stream().filter(b -> !b.current()).toList();
		items.add(item("Merge Into " + (status.branch().isBlank() ? "Current" : status.branch()) + "…", !others.isEmpty(),
				() -> pickBranch(others, "merge", branch -> guardUnsaved("merging", () -> runGit("Merging " + branch.name() + "…",
						git -> git.merge(branch.name()), true, () -> showFlash("Merged " + branch.name(), false))))));
		items.add(item("Rename Current Branch…", status.hasCommits() && !status.detached(), () -> host.prompt(
				"Rename Branch", "New name for '" + status.branch() + "':", status.branch(), name -> {
					if (name != null && !name.isBlank() && !name.strip().equals(status.branch())) {
						runGit("Renaming branch…", git -> git.renameBranch(status.branch(), name.strip()), false);
					}
				})));
		items.add(item("Delete Branch…", !others.isEmpty(), () -> pickBranch(others, "delete",
				branch -> confirmThen("Delete branch", "Delete the branch '" + branch.name() + "'?",
						() -> session.perform("Deleting branch…", git -> {
							try {
								git.deleteBranch(branch.name(), false);
							} catch (GitService.GitException notMerged) {
								throw new GitService.GitException(notMerged.getMessage()
										+ "\n\nMerge it first, or delete it from a terminal with git branch -D.");
							}
						}, null)))));
		showMenu(items);
	}

	private void pickBranch(List<Branch> branches, String verb, Consumer<Branch> then) {
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		items.add(new TabBarDisplay.TabContextMenu.Item("Choose a branch to " + verb, null, false, null));
		items.add(null);
		for (Branch branch : branches) {
			items.add(item(branch.name(), branch.track().replace("[", "").replace("]", ""), true, () -> then.accept(branch)));
		}
		showMenu(items);
	}

	private void openGitMenu(Rectangle2D.Float anchorRect) {
		Snapshot snap = session.snapshot();
		Status status = snap.status();
		if (!status.repository()) {
			return;
		}
		boolean changes = !status.changes().isEmpty();
		boolean hasRemote = !snap.remotes().isEmpty();
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		items.add(item("Commit Staged", status.stagedCount() > 0, () -> commitWith(false)));
		items.add(item("Commit All", changes, () -> commitWith(true)));
		items.add(item("Amend Last Commit", status.hasCommits(), () -> host.prompt("Amend Last Commit",
				"New message for the last commit (leave as-is to keep it). Staged changes are added to it:",
				snap.history().isEmpty() ? "" : snap.history().get(0).subject(),
				text -> {
					if (text != null) {
						runGit("Amending…", git -> git.amend(text), false);
					}
				})));
		items.add(item("Undo Last Commit", status.hasCommits() && !snap.history().isEmpty(),
				() -> confirmThen("Undo last commit", "Undo the last commit? Its changes stay in your files.",
						() -> runGit("Undoing commit…", GitService::undoLastCommit, false))));
		items.add(null);
		items.add(item("Stage All Changes", changes, () -> runGit("Staging…", GitService::stageAll, false)));
		items.add(item("Unstage All", status.stagedCount() > 0, () -> runGit("Unstaging…", GitService::unstageAll, false)));
		items.add(item("Discard All Changes", changes, () -> discard(status.changes())));
		items.add(null);
		items.add(item("Stash Changes", changes, () -> runGit("Stashing…", git -> git.stash("Stashed from Neu"), true)));
		items.add(item("Apply Latest Stash", snap.stashes() + " saved", snap.stashes() > 0,
				() -> guardUnsaved("applying the stash", () -> runGit("Applying stash…", GitService::stashPop, true))));
		items.add(null);
		items.add(item("Pull", hasRemote, () -> guardUnsaved("pulling", () -> runGit("Pulling…", GitService::pull, true))));
		items.add(item("Push", hasRemote && status.hasCommits(),
				() -> runGit("Pushing…", git -> git.push(git.status()), false, () -> showFlash("Pushed", false))));
		items.add(item("Fetch", hasRemote, () -> runGit("Fetching…", GitService::fetch, false)));
		items.add(item(hasRemote ? "Change Remote URL…" : "Add Remote…", true, () -> host.prompt(
				hasRemote ? "Remote URL" : "Add Remote", "Repository URL for 'origin':",
				snap.remotes().getOrDefault("origin", ""), url -> {
					if (url != null && !url.isBlank()) {
						runGit("Saving remote…", git -> git.addRemote("origin", url.strip()), false);
					}
				})));
		showMenu(items);
	}

	private void commitWith(boolean all) {
		String text = message.strip();
		if (text.isEmpty()) {
			messageError = true;
			editing = true;
			takeFocus();
			showFlash("Write a commit message first", true);
			return;
		}
		runGit("Committing…", git -> git.commit(text, all), false, () -> {
			message = "";
			caret = 0;
			anchor = -1;
			showFlash("Committed: " + text, false);
		});
	}

	private void newBranch() {
		host.prompt("New Branch", "Name for the new branch (it starts from where you are now):", "", name -> {
			if (name == null || name.isBlank()) {
				return;
			}
			runGit("Creating branch…", git -> git.createBranch(name.strip().replace(' ', '-'), true), false,
					() -> showFlash("Now on branch " + name.strip().replace(' ', '-'), false));
		});
	}

	/** Snapshot last compared by {@link #watchProjectGraphs}, and what it held. */
	private Snapshot watchedSnapshot;
	private String watchedGraphs;

	/** Tells the host when a new snapshot shows graphs added, removed or moved, or a new entry point. */
	private void watchProjectGraphs() {
		Snapshot snap = session.snapshot();
		if (snap == null || snap == watchedSnapshot) {
			return;
		}
		watchedSnapshot = snap;
		StringBuilder signature = new StringBuilder(session.project().main()).append('\n');
		collectGraphPaths(snap.tree(), signature);
		String current = signature.toString();
		if (watchedGraphs != null && !watchedGraphs.equals(current)) {
			host.projectGraphsChanged();
		}
		watchedGraphs = current;
	}

	private static void collectGraphPaths(FileNode node, StringBuilder out) {
		if (node == null) {
			return;
		}
		if (node.directory()) {
			for (FileNode child : node.children()) {
				collectGraphPaths(child, out);
			}
		} else if (node.name().toLowerCase(Locale.ROOT).endsWith(".neu")) {
			out.append(node.path()).append('\n');
		}
	}

	// Dropping files into res/

	/** True while files from the OS are dragged over the panel. */
	private volatile boolean dropActive;
	/** Project-relative folder the drop would land in: res or a folder inside it. */
	private volatile String dropFolder = NeuProject.RES_DIR;
	/** Collapsed folder the drag rests on, and since when; it opens after a moment. */
	private String springFolder;
	private long springSince;

	/**
	 * Where an OS drag currently is, in panel (component) coordinates. Swing sends
	 * no mouse moves during a drag, so the editor passes the drag location here.
	 */
	public void setDragPoint(int x, int y) {
		Vector2D world = getCamera().screenToWorld(new Vector2D(x, y));
		Vector2D local = new Vector2D(world.x - bounds.position.x, world.y - bounds.position.y);
		String folder = NeuProject.RES_DIR;
		Hit hit = isCollapsedView() ? null : hitAt(local);
		if (hit != null && hit.key() != null && hit.key().startsWith("file:")) {
			String path = hit.key().substring("file:".length());
			if (path.equals(NeuProject.RES_DIR) || path.startsWith(NeuProject.RES_DIR + "/")) {
				File file = new File(session.project().root(), path);
				folder = file.isDirectory() ? path : path.substring(0, path.lastIndexOf('/'));
				springOpen(file.isDirectory() ? path : null);
			} else {
				springOpen(null);
			}
		} else {
			springOpen(null);
		}
		dropFolder = folder;
	}

	/** Opens a collapsed res/ folder once the drag has rested on it for a moment. */
	private void springOpen(String folder) {
		if (folder == null || expanded.contains(folder)) {
			springFolder = null;
			return;
		}
		long now = System.nanoTime();
		if (!folder.equals(springFolder)) {
			springFolder = folder;
			springSince = now;
		} else if (now - springSince > 650_000_000L) {
			expanded.add(folder);
			springFolder = null;
		}
	}

	@Override
	public boolean onFilesDragOver(List<File> files) {
		if (!dropActive) {
			dropActive = true;
			// Show where things land: res/ opens and the Files section with it.
			expanded.add(NeuProject.RES_DIR);
		}
		return true;
	}

	@Override
	public void onFilesDragExit() {
		dropActive = false;
		springFolder = null;
	}

	@Override
	public boolean onFilesDropped(List<File> files) {
		String folderPath = dropFolder;
		dropActive = false;
		springFolder = null;
		if (files == null || files.isEmpty()) {
			return false;
		}
		File folder = new File(session.project().root(), folderPath);
		java.nio.file.Path target = folder.toPath().toAbsolutePath().normalize();
		List<File> incoming = new ArrayList<>();
		List<String> clashes = new ArrayList<>();
		for (File file : files) {
			java.nio.file.Path source = file.toPath().toAbsolutePath().normalize();
			// Dropping a folder into itself, or a file onto where it already is, does nothing.
			if (target.startsWith(source) || source.getParent() != null && source.getParent().equals(target)) {
				continue;
			}
			incoming.add(file);
			if (new File(folder, file.getName()).exists()) {
				clashes.add(file.getName());
			}
		}
		if (incoming.isEmpty()) {
			showFlash("Those files are already in " + folderPath + "/", false);
			return true;
		}
		if (clashes.isEmpty()) {
			importResources(incoming, folder, false);
		} else {
			String names = clashes.size() <= 3 ? String.join(", ", clashes)
					: String.join(", ", clashes.subList(0, 3)) + " and " + (clashes.size() - 3) + " more";
			host.confirmOrCancel("Replace existing files?",
					folderPath + "/ already has " + names + ". Replace " + (clashes.size() == 1 ? "it" : "them")
							+ "? Choose No to keep both; the new copies get a number.",
					replace -> importResources(incoming, folder, replace));
		}
		return true;
	}

	/** Copies dropped files and folders into {@code folder}, replacing or numbering clashing names. */
	private void importResources(List<File> files, File folder, boolean replace) {
		String folderPath = session.project().relativize(folder);
		session.background("Adding to " + folderPath + "…", () -> wrap(() -> {
			Files.createDirectories(folder.toPath());
			int copied = 0;
			String last = null;
			for (File file : files) {
				File destination = new File(folder, file.getName());
				if (destination.exists() && !replace) {
					destination = numbered(folder, file.getName());
				} else if (destination.exists()) {
					FileTrees.delete(destination.toPath());
				}
				copied += copyInto(file.toPath(), destination.toPath());
				last = session.project().relativize(destination);
			}
			expanded.add(folderPath);
			String message = copied == 1 && last != null ? "Added " + last
					: "Added " + copied + " files to " + folderPath + "/";
			showFlash(message, false);
		}));
	}

	/** "logo 2.png", "logo 3.png"... the first name not taken in {@code folder}. */
	private static File numbered(File folder, String name) {
		int dot = name.lastIndexOf('.');
		String stem = dot > 0 ? name.substring(0, dot) : name;
		String extension = dot > 0 ? name.substring(dot) : "";
		for (int i = 2;; i++) {
			File candidate = new File(folder, stem + " " + i + extension);
			if (!candidate.exists()) {
				return candidate;
			}
		}
	}

	private void drawDropOverlay(Graphics2D g, float w, float h) {
		if (!dropActive) {
			return;
		}
		g.setColor(NeuUI.withAlpha(NeuUI.INFO, 0.05f));
		g.fill(new Rectangle2D.Float(0, 0, w, h));
		g.setColor(NeuUI.withAlpha(NeuUI.INFO, 0.7f));
		g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[] { 6f, 5f }, 0f));
		g.draw(new java.awt.geom.RoundRectangle2D.Float(4, 4, w - 9, h - 9, 16, 16));
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		String text = NeuUI.fit(fm, "Drop to add to " + dropFolder + "/", Math.round(w - 60));
		Icon icon = icon(FontAwesome.DOWNLOAD, 12, NeuUI.INFO);
		float bw = fm.stringWidth(text) + icon.getIconWidth() + 32;
		float x = (w - bw) / 2f;
		float y = h - 48;
		NeuUI.popup(g, new Rectangle2D.Float(x, y, bw, 30));
		icon.paintIcon(null, g, Math.round(x + 12), Math.round(y + 15 - icon.getIconHeight() / 2f));
		g.setColor(TEXT);
		g.drawString(text, x + 20 + icon.getIconWidth(), NeuUI.baseline(fm, y + 15));
	}

	// File operations

	private void newGraph(File folder) {
		host.prompt("New Graph", "Name for the new graph in " + session.project().relativize(folder) + "/:", "", name -> {
			if (name == null || name.isBlank()) {
				return;
			}
			String fileName = name.strip().replaceAll("[\\\\/:*?\"<>|]", "-");
			if (!fileName.toLowerCase(Locale.ROOT).endsWith(".neu")) {
				fileName += ".neu";
			}
			File file = new File(folder, fileName);
			if (file.exists()) {
				host.alert(file.getName() + " already exists.");
				return;
			}
			try {
				Files.createDirectories(folder.toPath());
				Files.writeString(file.toPath(), new JSONObject().put("nodes", new JSONArray()).toString(4),
						StandardCharsets.UTF_8);
				expanded.add(session.project().relativize(folder));
				session.refresh();
				host.openFile(file);
			} catch (IOException e) {
				host.alert("Could not create " + file.getName() + "\n\n" + e.getMessage());
			}
		});
	}

	/** Copies files the user picks into a folder of res/. */
	private void addResources(File folder) {
		NeuFileChooser.multiple(graphicsPanel, "Add files to " + session.project().relativize(folder),
				null, true, picked -> {
			session.background("Adding resources…", () -> wrap(() -> {
				int copied = 0;
				for (File file : picked) {
					copied += copyInto(file.toPath(), folder.toPath().resolve(file.getName()));
				}
				expanded.add(session.project().relativize(folder));
				showFlash("Added " + copied + " file" + (copied == 1 ? "" : "s") + " to "
						+ session.project().relativize(folder), false);
			}));
		});
	}

	/** Copies a file or folder, never replacing what is there. Returns the number of files copied. */
	private static int copyInto(java.nio.file.Path source, java.nio.file.Path target) throws IOException {
		if (Files.isDirectory(source)) {
			if (target.toAbsolutePath().normalize().startsWith(source.toAbsolutePath().normalize()))
				throw new IOException("Cannot copy a folder into itself.");
			Files.createDirectories(target);
			int count = 0;
			try (java.util.stream.Stream<java.nio.file.Path> children = Files.list(source)) {
				for (java.nio.file.Path child : children.toList()) {
					count += copyInto(child, target.resolve(child.getFileName().toString()));
				}
			}
			return count;
		}
		if (Files.exists(target)) {
			return 0;
		}
		Files.createDirectories(target.getParent());
		Files.copy(source, target);
		return 1;
	}

	private void newFolder(File parent) {
		host.prompt("New Folder", "Folder name:", "", name -> {
			if (name == null || name.isBlank()) {
				return;
			}
			File folder = new File(parent, name.strip().replaceAll("[\\\\:*?\"<>|]", "-"));
			if (!folder.mkdirs() && !folder.isDirectory()) {
				host.alert("Could not create the folder " + folder.getName());
				return;
			}
			String rel = session.project().relativize(folder);
			expanded.add(rel);
			String parentRel = session.project().relativize(parent);
			if (!parentRel.startsWith("/")) {
				expanded.add(parentRel);
			}
			session.refresh();
		});
	}

	private void rename(File file) {
		NeuProject project = session.project();
		String blocked = ProjectRefactor.blockedReason(project, file);
		if (blocked != null) {
			host.alert(blocked);
			return;
		}
		boolean graph = !file.isDirectory() && file.getName().toLowerCase(Locale.ROOT).endsWith(".neu");
		String current = graph ? file.getName().substring(0, file.getName().length() - 4) : file.getName();
		String hint = graph ? " (.neu is added for you; references across the project are updated)"
				: (file.isDirectory() ? " (references to anything inside are updated)" : "");
		host.prompt("Rename", "New name for " + file.getName() + hint + ":", current, name -> {
			if (name == null || name.isBlank()) {
				return;
			}
			File target;
			try {
				target = ProjectRefactor.renameTarget(file, name);
			} catch (IllegalArgumentException e) {
				host.alert(e.getMessage());
				return;
			}
			if (target.getName().equals(file.getName())) {
				return;
			}
			refactor("Renaming…", file, target);
		});
	}

	/** Moves a file or folder to another folder of the project, typed as a project-relative path. */
	private void moveTo(File file) {
		NeuProject project = session.project();
		String blocked = ProjectRefactor.blockedReason(project, file);
		if (blocked != null) {
			host.alert(blocked);
			return;
		}
		String currentFolder = project.relativize(file.getParentFile());
		host.prompt("Move " + file.getName(),
				"Destination folder, relative to the project (e.g. src/scenes). Missing folders are created:",
				currentFolder, path -> {
					if (path == null || path.isBlank()) {
						return;
					}
					String clean = path.strip().replace('\\', '/');
					while (clean.startsWith("./")) {
						clean = clean.substring(2);
					}
					while (clean.endsWith("/")) {
						clean = clean.substring(0, clean.length() - 1);
					}
					File folder = new File(project.root(), clean);
					if (clean.startsWith("/") || clean.contains("..") || !project.contains(folder)) {
						host.alert("Choose a folder inside the project, such as src/scenes.");
						return;
					}
					if (folder.exists() && !folder.isDirectory()) {
						host.alert(clean + " is a file, not a folder.");
						return;
					}
					File target = new File(folder, file.getName());
					if (target.getAbsoluteFile().equals(file.getAbsoluteFile())) {
						return;
					}
					expanded.add(clean);
					refactor("Moving…", file, target);
				});
	}

	/**
	 * Runs a rename/move refactoring: saves open graphs first (their edits would
	 * otherwise overwrite the updated references), then moves the item, updates
	 * every graph that refers to it and reloads the open tabs.
	 */
	private void refactor(String label, File from, File to) {
		Runnable run = () -> {
			ProjectRefactor.Result[] result = new ProjectRefactor.Result[1];
			session.perform(label, git -> result[0] = ProjectRefactor.move(session.project(), from, to), () -> {
				ProjectRefactor.Result done = result[0];
				String fromRel = session.project().relativize(from);
				if (expanded.remove(fromRel)) {
					expanded.add(session.project().relativize(to));
				}
				host.fileMoved(from, to);
				host.reloadFromDisk();
				showFlash(done.summary(session.project()), false);
				if (!done.warnings().isEmpty()) {
					host.alert("The move finished, with problems:\n\n" + String.join("\n", done.warnings()));
				}
			});
		};
		List<File> unsaved = host.unsavedProjectFiles();
		if (unsaved.isEmpty()) {
			run.run();
			return;
		}
		host.confirm("Save open graphs first?",
				unsaved.size() + " open graph" + (unsaved.size() == 1 ? " has" : "s have")
						+ " unsaved edits. They are saved before the project's references are updated, so nothing "
						+ "is lost or left pointing at the old path. Save and continue?",
				save -> {
					if (save) {
						host.saveProjectFiles();
						run.run();
					}
				});
	}

	/** Lists the graphs that use {@code file} as a module. */
	private void showUsages(File file) {
		NeuProject project = session.project();
		session.query(git -> {
			List<ProjectRefactor.Usage> usages = ProjectRefactor.usages(project, file);
			if (usages.isEmpty()) {
				host.alert("Nothing in the project uses " + project.relativize(file) + ".");
				return;
			}
			StringBuilder text = new StringBuilder(project.relativize(file) + " is used by:\n");
			for (ProjectRefactor.Usage usage : usages) {
				text.append("\n  ").append(ProjectRefactor.display(project, usage.file()));
				if (usage.references() > 1) {
					text.append("  (").append(usage.references()).append(" references)");
				}
			}
			host.alert(text.toString());
		}, e -> host.alert("Could not search the project: " + e.getMessage()));
	}

	private void delete(File file) {
		boolean tracked = session.snapshot().status().repository();
		session.query(git -> {
			List<ProjectRefactor.Usage> usages = ProjectRefactor.usages(session.project(), file);
			StringBuilder used = new StringBuilder();
			if (!usages.isEmpty()) {
				used.append("\n\nStill used as a module by ");
				for (int i = 0; i < usages.size() && i < 5; i++) {
					used.append(i == 0 ? "" : ", ").append(ProjectRefactor.display(session.project(), usages.get(i).file()));
				}
				if (usages.size() > 5) {
					used.append(" and ").append(usages.size() - 5).append(" more");
				}
				used.append(". Those graphs keep their embedded copy, but can no longer reload or edit it.");
			}
			confirmDelete(file, tracked, used.toString());
		}, e -> confirmDelete(file, tracked, ""));
	}

	private void confirmDelete(File file, boolean tracked, String usageNote) {
		confirmThen("Delete " + file.getName(),
				"Delete " + session.project().relativize(file) + (file.isDirectory() ? " and everything in it" : "") + "?"
						+ (tracked ? " Committed files can be restored from git." : "") + usageNote,
				() -> {
					boolean trashed = false;
					try {
						if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)) {
							trashed = Desktop.getDesktop().moveToTrash(file);
						}
						if (!trashed) {
							FileTrees.delete(file.toPath());
						}
						NeuProject project = session.project();
						if (project.movePublic(project.relativize(file), null)) {
							project.save();
						}
						host.fileDeleted(file);
					} catch (Exception e) {
						host.alert("Could not delete " + file.getName() + "\n\n" + e.getMessage());
					}
					session.refresh();
				});
	}

	private void confirmThen(String title, String text, Runnable action) {
		host.confirm(title, text, yes -> {
			if (yes) {
				action.run();
			}
		});
	}

	// Helpers

	@FunctionalInterface
	interface IoWork {
		void run() throws Exception;
	}

	static void wrap(IoWork work) {
		try {
			work.run();
		} catch (RuntimeException e) {
			throw e;
		} catch (Exception e) {
			throw new IllegalStateException(e.getMessage(), e);
		}
	}

	private static String capitalize(String text) {
		return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
	}

	static void copy(String text) {
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
		} catch (Exception ignored) {
		}
	}

	static String revealLabel() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		return os.contains("mac") ? "Reveal in Finder" : os.contains("win") ? "Show in Explorer" : "Show in Folder";
	}

	static void reveal(File file) {
		if (file == null) {
			return;
		}
		new Thread(() -> {
			try {
				if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
					Desktop.getDesktop().browseFileDirectory(file);
				} else if (Desktop.isDesktopSupported()) {
					Desktop.getDesktop().open(file.isDirectory() ? file : file.getParentFile());
				}
			} catch (Exception e) {
				e.printStackTrace();
			}
		}, "reveal-project-file").start();
	}

	static void openWithSystem(File file) {
		new Thread(() -> {
			try {
				if (!file.exists() && file.getName().equals(StandardLibrary.root().getName())) {
					file.mkdirs();
				}
				if (Desktop.isDesktopSupported()) {
					Desktop.getDesktop().open(file);
				}
			} catch (Exception e) {
				e.printStackTrace();
			}
		}, "open-project-file").start();
	}

	@Override
	public void destroy() {
		graphicsPanel.removeKeyListener(this);
		if (menu != null && !menu.isDestroyed()) {
			menu.destroy();
		}
		super.destroy();
	}
}
