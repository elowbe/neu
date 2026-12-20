package com.neoloom.gui;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.swing.Icon;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;
import com.neoloom.project.NeuProject;
import com.neoloom.project.ProjectDependencies;
import com.neoloom.project.ProjectSession;
import com.neoloom.project.StandardLibrary;

import jiconfont.IconCode;
import jiconfont.icons.font_awesome.FontAwesome;

/**
 * The project's libraries in their own window: other projects it depends on
 * (their public files are copied into lib/&lt;name&gt;/) and the standard library
 * modules copied into lib/. Opened from the lib/ folder's menu, the project
 * menu, Spotlight and Project Settings.
 */
public final class LibrariesDisplay extends Display implements KeyListener {
	public static final int WIDTH = 560;
	public static final int HEIGHT = 640;

	private static final int HEADER_HEIGHT = NeuUI.HEADER_HEIGHT;
	private static final int FOOTER_HEIGHT = NeuUI.FOOTER_HEIGHT;
	private static final int PADDING = 18;
	private static final int BUTTON_HEIGHT = 36;
	private static final int ROW = 28;
	private static final int SECTION = 34;
	private static final int PAD = 10;
	private static final int INDENT = 14;
	private static final int MAX_DEPENDENCY_FILES = 60;
	private static final int MENU_ELEVATION = Integer.MAX_VALUE - 1;

	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color DIM = NeuUI.DIM;
	private static final Color MODIFIED = NeuUI.WARNING;
	private static final Color DELETED = NeuUI.DANGER;

	/** A clickable area recorded while drawing, in window coordinates. */
	private record Hit(Rectangle2D.Float rect, Runnable click, Runnable rightClick, String tooltip, String key) {
	}

	private record Action(IconCode icon, String tooltip, Runnable run) {
	}

	private final ProjectSession session;
	private final ProjectPanelDisplay.Host host;
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private final Set<String> expandedDependencies = new HashSet<>();
	private final Rectangle closeIconBounds = new Rectangle();
	private final Rectangle doneBounds = new Rectangle();
	private final Rectangle folderBounds = new Rectangle();

	private volatile List<Hit> hits = List.of();
	private List<Hit> building;
	/** Content origin inside the window while the scrolling body is drawn. */
	private float originX, originY;
	/** Visible part of the body in content coordinates, while it is drawn. */
	private Rectangle2D.Float bodyClip;
	private float scroll, scrollTarget, contentHeight, viewHeight;

	private boolean showing;
	private TabBarDisplay.TabContextMenu menu;
	private String flash;
	private boolean flashError;
	private long flashNanos;
	private String tooltipKey;
	private String tooltip;
	private float tooltipTime;

	public LibrariesDisplay(GraphicsPanel panel, ProjectSession session, ProjectPanelDisplay.Host host) {
		super(panel, panel.getCamera(4), new Box(0, 0, WIDTH, HEIGHT));
		this.session = session;
		this.host = host;
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 2;
		panel.addKeyListener(this);
	}

	public ProjectSession session() {
		return session;
	}

	public void show() {
		showing = true;
		enabled = true;
		motion.open();
		positionAtCenter();
		bringToFront();
		takeFocus();
		session.refresh();
	}

	/** Plays the close animation; the display is really destroyed once it finishes. */
	public void close() {
		closeMenu();
		motion.close();
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void paint(Graphics2D graphics) {
		if (showing) {
			positionAtCenter();
		} else {
			bounds.position.x = -1_000_000;
			bounds.position.y = -1_000_000;
		}
		super.paint(graphics);
	}

	private void positionAtCenter() {
		bounds.position.x = -WIDTH / 2f;
		bounds.position.y = -HEIGHT / 2f;
	}

	// Drawing

	@Override
	public void draw(Graphics2D graphics) {
		float eased = motion.frame();
		if (motion.finished()) {
			finishClose();
			return;
		}
		building = new ArrayList<>();
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			NeuUI.enterWindow(g, this, WIDTH, HEIGHT, eased);
			NeuUI.shell(g, WIDTH, HEIGHT);
			ProjectSession.Snapshot snap = session.snapshot();
			drawTitleBar(g);
			drawBody(g, snap);
			drawFooter(g);
			drawTooltip(g);
		} finally {
			g.dispose();
			hits = List.copyOf(building);
			building = null;
		}
	}

	private void drawTitleBar(Graphics2D g) {
		NeuUI.header(g, WIDTH, HEADER_HEIGHT, "Libraries", session.project().name() + " · lib/",
				ProjectPanelDisplay.icon(FontAwesome.CUBES, 15, NeuUI.LIBRARY), NeuUI.LIBRARY);
		NeuUI.placeClose(closeIconBounds, WIDTH, HEADER_HEIGHT);
		NeuUI.closeButton(g, closeIconBounds, hoverOf("close", toFloat(closeIconBounds)));
		addHit(toFloat(closeIconBounds), this::close, null, "Close (Esc)", "close");
	}

	private void drawBody(Graphics2D graphics, ProjectSession.Snapshot snap) {
		float top = HEADER_HEIGHT + 1;
		float bottom = HEIGHT - FOOTER_HEIGHT;
		viewHeight = Math.max(0, bottom - top);
		float maxScroll = Math.max(0, contentHeight - viewHeight);
		scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
		scroll = NeuUI.damp(scroll, scrollTarget, 20f, motion.dt());
		if (Math.abs(scroll - scrollTarget) < 0.3f) {
			scroll = scrollTarget;
		}
		float w = WIDTH - PADDING * 2;
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			g.clip(new Rectangle2D.Float(0, top, WIDTH, viewHeight));
			originX = PADDING;
			originY = top;
			g.translate(originX, originY);
			bodyClip = new Rectangle2D.Float(0, 0, w, viewHeight);
			float y = 10 - scroll;
			y = drawDependencies(g, snap.dependencies(), w, y);
			y += 10;
			y = drawStandardLibrary(g, snap.library(), w, y);
			y += 12;
			contentHeight = y + scroll;
			NeuUI.scrollThumb(g, w + PADDING - 8, 0, viewHeight, contentHeight, scroll);
		} finally {
			bodyClip = null;
			originX = 0;
			originY = 0;
			g.dispose();
		}
	}

	private void drawFooter(Graphics2D g) {
		int top = HEIGHT - FOOTER_HEIGHT;
		NeuUI.divider(g, 0, top, WIDTH);
		int buttonY = top + (FOOTER_HEIGHT - BUTTON_HEIGHT) / 2;
		doneBounds.setBounds(WIDTH - 24 - 92, buttonY, 92, BUTTON_HEIGHT);
		folderBounds.setBounds(doneBounds.x - 190 - 10, buttonY, 190, BUTTON_HEIGHT);
		NeuUI.button(g, folderBounds, "Standard Library Folder",
				ProjectPanelDisplay.icon(FontAwesome.FOLDER_OPEN_O, 12, TEXT), NeuUI.ButtonStyle.SECONDARY,
				hoverOf("folder", toFloat(folderBounds)), true);
		NeuUI.button(g, doneBounds, "Done", NeuUI.ButtonStyle.PRIMARY, hoverOf("done", toFloat(doneBounds)));
		addHit(toFloat(folderBounds), () -> ProjectPanelDisplay.openWithSystem(StandardLibrary.root()), null,
				StandardLibrary.root().getAbsolutePath(), "folder");
		addHit(toFloat(doneBounds), this::close, null, null, "done");

		// Status: what the session is doing, or the last message
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		float cy = top + FOOTER_HEIGHT / 2f;
		int maxWidth = folderBounds.x - 24 - 12;
		String busy = session.busyLabel();
		boolean recentFlash = flash != null && (System.nanoTime() - flashNanos) < 4_000_000_000L;
		if (busy != null) {
			NeuUI.spinner(g, 24 + 5, cy, 5.5f);
			g.setColor(MUTED);
			g.drawString(NeuUI.fit(fm, busy, maxWidth - 18), 24 + 16, NeuUI.baseline(fm, cy));
		} else if (recentFlash) {
			g.setColor(flashError ? DELETED : NeuUI.SUCCESS);
			g.drawString(NeuUI.fit(fm, flash, maxWidth), 24, NeuUI.baseline(fm, cy));
		} else {
			g.setColor(DIM);
			g.drawString(NeuUI.fit(fm, "Graphs use these with createmodule \"lib/…\"", maxWidth), 24,
					NeuUI.baseline(fm, cy));
		}
	}

	/** Section title with a count, a caption and actions on the right. Returns the y below it. */
	private float sectionHeader(Graphics2D g, String label, int count, String caption, float w, float y,
			List<Action> actions) {
		float cy = y + 14;
		g.setFont(NeuUI.labelFont());
		FontMetrics fm = g.getFontMetrics();
		String text = label.toUpperCase(Locale.ROOT);
		if (visibleRow(y, SECTION + 18)) {
			g.setColor(MUTED);
			g.drawString(text, PAD - 6, NeuUI.baseline(fm, cy));
			if (count > 0) {
				NeuUI.pillAt(g, String.valueOf(count), Math.round(PAD + fm.stringWidth(text)), Math.round(cy),
						NeuUI.LIBRARY);
			}
			g.setFont(NeuUI.smallFont());
			g.setColor(DIM);
			g.drawString(NeuUI.fit(g.getFontMetrics(), caption, Math.round(w - PAD - actions.size() * 26 - 8)),
					PAD - 6, y + 34);
			float ax = w - 2;
			for (int i = actions.size() - 1; i >= 0; i--) {
				Action action = actions.get(i);
				Rectangle2D.Float rect = new Rectangle2D.Float(ax - 26, y + 2, 26, 26);
				iconButton(g, rect, action.icon(), action.tooltip(), "action:" + label + ":" + i, action.run());
				ax -= 28;
			}
		}
		return y + SECTION + 12;
	}

	// Project dependencies

	private float drawDependencies(Graphics2D g, List<ProjectDependencies.Dependency> dependencies, float w,
			float y) {
		y = sectionHeader(g, "Projects", dependencies.size(),
				"Other projects whose public files are copied into lib/<name>/", w, y,
				List.of(new Action(FontAwesome.PLUS, "Add another project as a dependency", this::addDependency)));
		if (dependencies.isEmpty()) {
			return drawNote(g, w, y, "No project dependencies.", "Add a project with + to use its public files.");
		}
		for (ProjectDependencies.Dependency dep : dependencies) {
			y = drawDependency(g, dep, w, y);
		}
		return y + 6;
	}

	private float drawDependency(Graphics2D g, ProjectDependencies.Dependency dep, float w, float y) {
		boolean open = expandedDependencies.contains(dep.name());
		String key = "dep:" + dep.name();
		if (visibleRow(y, ROW)) {
			Rectangle2D.Float row = new Rectangle2D.Float(0, y, w, ROW);
			float hover = hoverOf(key, row);
			if (hover > 0.01f) {
				g.setColor(NeuUI.withAlpha(NeuUI.HOVER, hover));
				g.fill(NeuUI.round(row, 14));
			}
			float cy = y + ROW / 2f;
			Icon chevron = ProjectPanelDisplay.icon(open ? FontAwesome.CHEVRON_DOWN : FontAwesome.CHEVRON_RIGHT, 8, DIM);
			chevron.paintIcon(null, g, PAD, Math.round(cy - chevron.getIconHeight() / 2f));
			Icon cube = ProjectPanelDisplay.icon(FontAwesome.CUBE, 13, dep.found() ? NeuUI.LIBRARY : DELETED);
			cube.paintIcon(null, g, PAD + 12, Math.round(cy - cube.getIconHeight() / 2f));
			float right = row.x + row.width - 8;
			if (!dep.found()) {
				right = NeuUI.pill(g, "missing", Math.round(right), Math.round(cy), DELETED) - 4;
			} else if (dep.outdated()) {
				int left = NeuUI.pill(g, "sync", Math.round(right), Math.round(cy), MODIFIED);
				Rectangle2D.Float sync = new Rectangle2D.Float(left, cy - 10, right - left, 20);
				addHit(sync, () -> syncDependency(dep), null,
						dep.displayName() + "'s public files changed - click to copy the new versions into lib/"
								+ dep.name() + "/",
						key + ":sync");
				right = left - 4;
			} else {
				g.setFont(NeuUI.smallFont());
				FontMetrics sm = g.getFontMetrics();
				String count = dep.publicFiles().size() + (dep.publicFiles().size() == 1 ? " file" : " files");
				g.setColor(DIM);
				g.drawString(count, right - sm.stringWidth(count), NeuUI.baseline(sm, cy));
				right -= sm.stringWidth(count) + 8;
			}
			g.setFont(Neu.font_small.deriveFont(13f));
			FontMetrics fm = g.getFontMetrics();
			g.setColor(dep.found() ? TEXT : MUTED);
			g.drawString(NeuUI.fit(fm, dep.displayName(), Math.round(right - (PAD + 32))), PAD + 32,
					NeuUI.baseline(fm, cy));
			String tip = dep.found()
					? "Project dependency at " + dep.root() + " - its public files are copied into lib/" + dep.name()
							+ "/"
					: "Project dependency not found at " + dep.root() + " - right-click to locate it";
			addHit(row, () -> toggleDependency(dep), () -> openDependencyMenu(dep), tip, key);
		}
		y += ROW;
		if (!open) {
			return y;
		}
		List<String> files = dep.publicFiles();
		if (files.isEmpty()) {
			g.setFont(NeuUI.smallFont());
			if (visibleRow(y, ROW)) {
				g.setColor(DIM);
				g.drawString(NeuUI.fit(g.getFontMetrics(), dep.found() ? "No public files yet. Right-click files in "
						+ dep.displayName() + " and choose Make Public." : "Not found. Right-click to locate it.",
						Math.round(w - PAD * 2 - INDENT - 32)), PAD + INDENT + 12,
						NeuUI.baseline(g.getFontMetrics(), y + ROW / 2f - 2));
			}
			return y + ROW - 4;
		}
		File libFolder = dep.libFolder(session.project());
		File active = host.activeFile();
		int shown = 0;
		for (String file : files) {
			if (shown++ >= MAX_DEPENDENCY_FILES) {
				if (visibleRow(y, ROW)) {
					g.setFont(NeuUI.smallFont());
					g.setColor(DIM);
					g.drawString("and " + (files.size() - MAX_DEPENDENCY_FILES) + " more in lib/" + dep.name() + "/",
							PAD + INDENT + 12, NeuUI.baseline(g.getFontMetrics(), y + ROW / 2f - 2));
				}
				return y + ROW - 4;
			}
			String libPath = ProjectDependencies.libPath(file);
			File local = new File(libFolder, libPath);
			if (visibleRow(y, ROW)) {
				Rectangle2D.Float row = new Rectangle2D.Float(0, y, w, ROW);
				String rowKey = key + ":" + file;
				float hover = hoverOf(rowKey, row);
				boolean isActive = active != null && active.getAbsoluteFile().equals(local.getAbsoluteFile());
				if (isActive) {
					NeuUI.selection(g, row, 0.8f, false);
				} else if (hover > 0.01f) {
					g.setColor(NeuUI.withAlpha(NeuUI.HOVER, hover));
					g.fill(NeuUI.round(row, 14));
				}
				float cy = y + ROW / 2f;
				boolean present = local.isFile();
				boolean neu = libPath.toLowerCase(Locale.ROOT).endsWith(".neu");
				Icon fileIcon = ProjectPanelDisplay.icon(neu ? FontAwesome.SITEMAP : FontAwesome.FILE_O, 11,
						present ? (neu ? NeuUI.LIBRARY : MUTED) : DIM);
				fileIcon.paintIcon(null, g, Math.round(PAD + INDENT + 12),
						Math.round(cy - fileIcon.getIconHeight() / 2f));
				float right = row.x + row.width - 8;
				if (!present) {
					right = NeuUI.pill(g, "not synced", Math.round(right), Math.round(cy), MODIFIED) - 4;
				}
				g.setFont(Neu.font_small.deriveFont(12.5f));
				FontMetrics fm = g.getFontMetrics();
				g.setColor(present ? NeuUI.mix(new Color(0xC8C8D0), TEXT, hover) : DIM);
				float textX = PAD + INDENT + 30;
				g.drawString(NeuUI.fit(fm, libPath, Math.round(right - textX)), textX, NeuUI.baseline(fm, cy));
				String relative = NeuProject.LIB_DIR + "/" + dep.name() + "/" + libPath;
				addHit(row, present ? () -> openDependencyFile(local) : null,
						() -> openDependencyFileMenu(local, relative),
						present ? relative + (neu ? " - use it with createmodule \"" + relative + "\"" : "")
								: "Not copied yet - sync " + dep.displayName(),
						rowKey);
			}
			y += ROW;
		}
		return y + 2;
	}

	private void toggleDependency(ProjectDependencies.Dependency dep) {
		if (!expandedDependencies.remove(dep.name())) {
			expandedDependencies.add(dep.name());
		}
	}

	private void openDependencyFile(File local) {
		if (local.getName().toLowerCase(Locale.ROOT).endsWith(".neu")) {
			host.openFile(local);
			close();
		} else {
			ProjectPanelDisplay.openWithSystem(local);
		}
	}

	private void openDependencyFileMenu(File local, String relative) {
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		items.add(ProjectPanelDisplay.item("Open", local.isFile(), () -> openDependencyFile(local)));
		items.add(ProjectPanelDisplay.item("Copy Relative Path", true, () -> ProjectPanelDisplay.copy(relative)));
		items.add(ProjectPanelDisplay.item(ProjectPanelDisplay.revealLabel(), local.isFile(),
				() -> ProjectPanelDisplay.reveal(local)));
		showMenu(items);
	}

	private void openDependencyMenu(ProjectDependencies.Dependency dep) {
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		items.add(ProjectPanelDisplay.item("Sync Public Files", dep.outdated() ? "changed" : null, dep.found(),
				() -> syncDependency(dep)));
		items.add(ProjectPanelDisplay.item("Change Location…", true, () -> relocateDependency(dep)));
		items.add(null);
		File libFolder = dep.libFolder(session.project());
		items.add(ProjectPanelDisplay.item("Reveal Copies in lib/", libFolder.isDirectory(),
				() -> ProjectPanelDisplay.reveal(libFolder)));
		items.add(ProjectPanelDisplay.item("Reveal Dependency Project", dep.root().isDirectory(),
				() -> ProjectPanelDisplay.reveal(dep.root())));
		items.add(ProjectPanelDisplay.item("Copy Dependency Path", true,
				() -> ProjectPanelDisplay.copy(dep.root().getAbsolutePath())));
		items.add(null);
		items.add(ProjectPanelDisplay.item("Remove Dependency", true, () -> confirmThen("Remove " + dep.displayName(),
				"Stop depending on " + dep.displayName() + "? Its copies in lib/" + dep.name()
						+ "/ are deleted. Graphs that already use them keep their embedded copy.",
				() -> session.background("Removing " + dep.displayName() + "…",
						() -> ProjectPanelDisplay.wrap(() -> ProjectDependencies.remove(session.project(), dep.name()))))));
		showMenu(items);
	}

	private void syncDependency(ProjectDependencies.Dependency dep) {
		session.background("Syncing " + dep.displayName() + "…", () -> ProjectPanelDisplay.wrap(() -> {
			ProjectDependencies.sync(session.project(), dep.name());
			showFlash(dep.displayName() + " synced into lib/" + dep.name() + "/", false);
		}));
	}

	private void relocateDependency(ProjectDependencies.Dependency dep) {
		File parent = dep.root().getParentFile();
		ProjectPanelDisplay.chooseProjectFolder(graphicsPanel, "Locate " + dep.displayName(),
				parent != null && parent.isDirectory() ? parent : session.project().root().getParentFile(),
				chosen -> session.background("Relocating " + dep.displayName() + "…",
						() -> ProjectPanelDisplay.wrap(() -> ProjectDependencies.relocate(session.project(), dep.name(), chosen))));
	}

	/** Offers nearby projects (siblings of this one and those in the projects folder), then a folder picker. */
	private void addDependency() {
		NeuProject project = session.project();
		java.nio.file.Path self = project.root().toPath().toAbsolutePath().normalize();
		Set<java.nio.file.Path> taken = new HashSet<>();
		taken.add(self);
		for (ProjectDependencies.Dependency dep : session.snapshot().dependencies()) {
			taken.add(dep.root().toPath().toAbsolutePath().normalize());
		}
		Map<java.nio.file.Path, String> candidates = new LinkedHashMap<>();
		List<File> places = new ArrayList<>();
		if (project.root().getParentFile() != null) {
			places.add(project.root().getParentFile());
		}
		try {
			places.add(com.neoloom.main.NeuFiles.projects());
		} catch (RuntimeException e) {
			// No app folders (headless)
		}
		for (File place : places) {
			File[] children = place.listFiles(File::isDirectory);
			if (children == null) {
				continue;
			}
			java.util.Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
			for (File child : children) {
				java.nio.file.Path path = child.toPath().toAbsolutePath().normalize();
				if (candidates.size() < 20 && !taken.contains(path) && NeuProject.isProject(child)) {
					String name = child.getName();
					try {
						name = NeuProject.openReadOnly(child).name();
					} catch (IOException ignored) {
						// Fall back to the folder name
					}
					candidates.putIfAbsent(path, name);
				}
			}
		}
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		for (Map.Entry<java.nio.file.Path, String> candidate : candidates.entrySet()) {
			File root = candidate.getKey().toFile();
			items.add(ProjectPanelDisplay.item(candidate.getValue(),
					root.getParentFile() == null ? null : root.getParentFile().getName(), true,
					() -> addDependency(root)));
		}
		if (!items.isEmpty()) {
			items.add(null);
		}
		items.add(ProjectPanelDisplay.item("Choose Project Folder…", true, () -> {
			ProjectPanelDisplay.chooseProjectFolder(graphicsPanel, "Add a Project Dependency",
					project.root().getParentFile(), this::addDependency);
		}));
		showMenu(items);
	}

	private void addDependency(File root) {
		session.background("Adding dependency…", () -> ProjectPanelDisplay.wrap(() -> {
			ProjectDependencies.Dependency dep = ProjectDependencies.add(session.project(), root);
			expandedDependencies.add(dep.name());
			showFlash(dep.publicFiles().isEmpty()
					? dep.displayName() + " added - it has no public files yet"
					: dep.displayName() + " added: " + dep.publicFiles().size() + " public files in lib/" + dep.name()
							+ "/",
					false);
		}));
	}

	// Standard library

	private float drawStandardLibrary(Graphics2D g, List<StandardLibrary.Entry> entries, float w, float y) {
		int used = 0;
		for (StandardLibrary.Entry entry : entries) {
			if (entry.enabled()) {
				used++;
			}
		}
		y = sectionHeader(g, "Standard Library", used, "Shared modules - check one to copy it into lib/", w, y,
				List.of(new Action(FontAwesome.FOLDER_OPEN_O, "Open the standard library folder",
						() -> ProjectPanelDisplay.openWithSystem(StandardLibrary.root())),
						new Action(FontAwesome.REFRESH, "Refresh", session::refresh)));
		if (entries.isEmpty()) {
			return drawNote(g, w, y, "The standard library is empty.",
					"Add .neu files to its folder, or right-click a graph and choose Add to Standard Library.");
		}
		for (StandardLibrary.Entry entry : entries) {
			if (!visibleRow(y, ROW)) {
				y += ROW;
				continue;
			}
			Rectangle2D.Float row = new Rectangle2D.Float(0, y, w, ROW);
			String key = "lib:" + entry.fileName();
			float hover = hoverOf(key, row);
			if (hover > 0.01f) {
				g.setColor(NeuUI.withAlpha(NeuUI.HOVER, hover));
				g.fill(NeuUI.round(row, 14));
			}
			float cy = y + ROW / 2f;
			Rectangle2D.Float box = new Rectangle2D.Float(PAD + 2, cy - 8, 16, 16);
			NeuUI.checkbox(g, box, motion.glide("libcheck:" + entry.fileName(), entry.enabled() ? 1f : 0f, 20f),
					hover);
			g.setFont(Neu.font_small.deriveFont(13f));
			FontMetrics fm = g.getFontMetrics();
			float right = row.x + row.width - 8;
			if (entry.source() == null) {
				right = NeuUI.pill(g, "missing", Math.round(right), Math.round(cy), DELETED) - 4;
			} else if (entry.outdated()) {
				int left = NeuUI.pill(g, "update", Math.round(right), Math.round(cy), MODIFIED);
				Rectangle2D.Float update = new Rectangle2D.Float(left, cy - 10, right - left, 20);
				addHit(update, () -> updateLibrary(entry), null,
						"The standard library has a newer version - click to update the project's copy",
						key + ":update");
				right = left - 4;
			} else if (entry.enabled() && !entry.presentInProject()) {
				right = NeuUI.pill(g, "not in lib/", Math.round(right), Math.round(cy), DELETED) - 4;
			}
			g.setColor(entry.enabled() ? TEXT : MUTED);
			g.drawString(NeuUI.fit(fm, entry.displayName(), Math.round(right - (PAD + 28))), PAD + 28,
					NeuUI.baseline(fm, cy));
			boolean canToggle = entry.source() != null || entry.enabled();
			addHit(row, canToggle ? () -> toggleLibrary(entry) : null, () -> openLibraryMenu(entry),
					entry.enabled() ? "In this project's lib/ - click to remove" : "Click to add to this project's lib/",
					key);
			y += ROW;
		}
		return y + 8;
	}

	private void updateLibrary(StandardLibrary.Entry entry) {
		session.background("Updating " + entry.displayName() + "…",
				() -> ProjectPanelDisplay.wrap(() -> StandardLibrary.update(session.project(), entry.fileName())));
	}

	private void toggleLibrary(StandardLibrary.Entry entry) {
		boolean enable = !entry.enabled();
		if (!enable && entry.source() == null) {
			confirmThen("Remove " + entry.displayName(),
					entry.fileName()
							+ " is not in the standard library anymore. Removing it deletes the project's only copy.",
					() -> session.background("Removing " + entry.displayName() + "…", () -> ProjectPanelDisplay
							.wrap(() -> StandardLibrary.setEnabled(session.project(), entry.fileName(), false))));
			return;
		}
		session.background((enable ? "Adding " : "Removing ") + entry.displayName() + "…",
				() -> ProjectPanelDisplay.wrap(() -> StandardLibrary.setEnabled(session.project(), entry.fileName(), enable)));
	}

	private void openLibraryMenu(StandardLibrary.Entry entry) {
		List<TabBarDisplay.TabContextMenu.Item> items = new ArrayList<>();
		File local = new File(session.project().libDir(), entry.fileName());
		items.add(ProjectPanelDisplay.item(entry.enabled() ? "Remove From Project" : "Add To Project",
				entry.source() != null || entry.enabled(), () -> toggleLibrary(entry)));
		items.add(ProjectPanelDisplay.item("Update From Library", entry.outdated(), () -> updateLibrary(entry)));
		items.add(null);
		items.add(ProjectPanelDisplay.item("Open Project Copy", local.isFile(), () -> {
			host.openFile(local);
			close();
		}));
		items.add(ProjectPanelDisplay.item("Open Library Version", entry.source() != null, () -> {
			host.openFile(entry.source());
			close();
		}));
		items.add(ProjectPanelDisplay.item(ProjectPanelDisplay.revealLabel(), entry.source() != null,
				() -> ProjectPanelDisplay.reveal(entry.source())));
		showMenu(items);
	}

	// Widgets

	private float drawNote(Graphics2D g, float w, float y, String line1, String line2) {
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		if (visibleRow(y, 40)) {
			g.setColor(MUTED);
			g.drawString(NeuUI.fit(fm, line1, Math.round(w - PAD * 2)), PAD, y + 14);
			g.setColor(DIM);
			g.drawString(NeuUI.fit(fm, line2, Math.round(w - PAD * 2)), PAD, y + 32);
		}
		return y + 46;
	}

	private void iconButton(Graphics2D g, Rectangle2D.Float rect, IconCode code, String tip, String key,
			Runnable action) {
		float hover = hoverOf(key, rect);
		if (hover > 0.01f) {
			g.setColor(NeuUI.withAlpha(Color.white, 0.10f * hover));
			g.fill(NeuUI.round(rect, Math.min(rect.width, 16)));
		}
		Icon icon = ProjectPanelDisplay.icon(code, 12, NeuUI.mix(MUTED, Color.white, hover));
		icon.paintIcon(null, g, Math.round(rect.x + (rect.width - icon.getIconWidth()) / 2f),
				Math.round(rect.y + (rect.height - icon.getIconHeight()) / 2f));
		addHit(rect, action, null, tip, key);
	}

	private void drawTooltip(Graphics2D g) {
		String tip = tooltip;
		if (tip == null || tooltipTime < 0.6f || !motion.interactive()) {
			return;
		}
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		Vector2D mouse = localMouse();
		String text = NeuUI.fit(fm, tip, WIDTH - 40);
		float w = fm.stringWidth(text) + 18;
		float h = 24;
		float x = Math.max(8, Math.min(WIDTH - w - 8, mouse.x + 12));
		float y = mouse.y + 20;
		if (y + h > HEIGHT - 6) {
			y = mouse.y - h - 8;
		}
		Rectangle2D.Float rect = new Rectangle2D.Float(x, y, w, h);
		NeuUI.popup(g, rect);
		g.setColor(TEXT);
		g.drawString(text, x + 9, NeuUI.baseline(fm, y + h / 2f));
	}

	private void showMenu(List<TabBarDisplay.TabContextMenu.Item> items) {
		closeMenu();
		menu = new TabBarDisplay.TabContextMenu(graphicsPanel, getCamera(), getCamera().getWorldMouse().clone(), items,
				MENU_ELEVATION);
	}

	private void closeMenu() {
		if (menu != null && !menu.isDestroyed()) {
			menu.destroy();
		}
		menu = null;
	}

	private void confirmThen(String title, String text, Runnable action) {
		host.confirm(title, text, yes -> {
			if (yes) {
				action.run();
			}
		});
	}

	private void showFlash(String text, boolean error) {
		flash = text;
		flashError = error;
		flashNanos = System.nanoTime();
	}

	// Hit testing

	private static Rectangle2D.Float toFloat(Rectangle rect) {
		return new Rectangle2D.Float(rect.x, rect.y, rect.width, rect.height);
	}

	private boolean visibleRow(float y, float height) {
		return bodyClip == null || (y + height >= bodyClip.y && y <= bodyClip.y + bodyClip.height);
	}

	/** Hover for {@code rect}, given in the coordinates currently drawn in. */
	private float hoverOf(String hoverId, Rectangle2D.Float rect) {
		Vector2D mouse = localMouse();
		float mx = mouse.x - originX;
		float my = mouse.y - originY;
		boolean over = motion.interactive() && isHovered() && rect.contains(mx, my)
				&& (bodyClip == null || bodyClip.contains(mx, my));
		return motion.hover(hoverId, over);
	}

	private void addHit(Rectangle2D.Float rect, Runnable click, Runnable rightClick, String tip, String key) {
		if (building == null) {
			return;
		}
		Rectangle2D.Float area = new Rectangle2D.Float(rect.x, rect.y, rect.width, rect.height);
		if (bodyClip != null) {
			Rectangle2D.intersect(area, bodyClip, area);
			if (area.width <= 0 || area.height <= 0) {
				return;
			}
		}
		area.x += originX;
		area.y += originY;
		building.add(new Hit(area, click, rightClick, tip, key));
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

	// Update and input

	@Override
	public void think(Float delta) {
		if (motion.finished()) {
			finishClose();
			return;
		}
		session.refreshIfOlderThan(2500);
		Hit hit = isHovered() ? hitAt(localMouse()) : null;
		String key = hit == null ? null : hit.key();
		if (key != null && key.equals(tooltipKey)) {
			tooltipTime += delta;
		} else {
			tooltipKey = key;
			tooltip = hit == null ? null : hit.tooltip();
			tooltipTime = 0;
		}
		hoverCursor = hit != null && hit.click() != null ? graphicsPanel.getHand() : graphicsPanel.getDef();
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || !motion.interactive() || !isHovered()) {
			return;
		}
		Hit hit = hitAt(localMouse());
		if (hit != null && hit.click() != null) {
			hit.click().run();
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.RIGHT || !motion.interactive() || !isHovered()) {
			return;
		}
		Hit hit = hitAt(localMouse());
		if (hit != null && hit.rightClick() != null) {
			hit.rightClick().run();
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (!isHovered()) {
			return;
		}
		scrollTarget = Math.max(0, Math.min(Math.max(0, contentHeight - viewHeight), scrollTarget - amount * 44));
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void keyPressed(KeyEvent event) {
		if (!isFocused() || motion.isClosing()) {
			return;
		}
		if (event.getKeyCode() == KeyEvent.VK_ESCAPE) {
			if (menu != null && !menu.isDestroyed()) {
				closeMenu();
			} else {
				close();
			}
			event.consume();
		}
	}

	@Override
	public void keyTyped(KeyEvent event) {
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	@Override
	public void destroy() {
		close();
	}

	/** Destroys at once, without the closing animation (e.g. when the project closes). */
	public void dispose() {
		closeMenu();
		finishClose();
	}

	private void finishClose() {
		if (destroyed) {
			return;
		}
		showing = false;
		graphicsPanel.removeKeyListener(this);
		super.destroy();
	}
}
