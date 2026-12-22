package com.neoloom.gui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import javax.imageio.ImageIO;
import javax.swing.SwingWorker;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.FileDropTarget;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.BuildProfile;
import com.neoloom.main.ModelBuildOptions;
import com.neoloom.main.JarWrapperUtil;
import com.neoloom.main.NativeBuildService;
import com.neoloom.main.NativeBuildService.BuildTarget;
import com.neoloom.main.NativeBuildService.Capabilities;
import com.neoloom.main.NativeBuildService.HostPlatform;
import com.neoloom.main.NativeBuildService.TargetAvailability;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuGraph;
import com.neoloom.project.NeuProject;

/** Neu-rendered build window, styled and operated like SettingsDisplay. */
public final class BuildDisplay extends Display implements KeyListener, FileDropTarget {
	private static final int WIDTH = 920;
	private static final int HEIGHT = 660;
	private static final int HEADER_HEIGHT = NeuUI.HEADER_HEIGHT;
	private static final int FOOTER_HEIGHT = NeuUI.FOOTER_HEIGHT;
	private static final int PADDING = 24;
	private static final int CARD_TOP = 84;
	private static final int CARD_HEIGHT = 410;
	private static final int CARD_GAP = 20;
	private static final int CARD_WIDTH = (WIDTH - PADDING * 2 - CARD_GAP) / 2;

	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color DIM = NeuUI.DIM;
	private static final javax.swing.Icon BUILD_ICON;

	static {
		jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
		BUILD_ICON = jiconfont.swing.IconFontSwing.buildIcon(jiconfont.icons.font_awesome.FontAwesome.ROCKET, 16,
				NeuUI.accent());
	}

	private final NeuUI.Motion motion = new NeuUI.Motion();
	private static final Cursor TEXT_FIELD_CURSOR = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR);

	private final Neu owner;
	private final NeuGraph graph;
	/** Set when building a whole project; settings then live in project.json and output goes to bin/. */
	private final NeuProject project;
	private final BuildProfile profile;
	private ModelBuildOptions models;
	private boolean modelPage;
	private final Rectangle modelBounds = new Rectangle();
	private final Rectangle[] modelRows = {new Rectangle(), new Rectangle(), new Rectangle(),
			new Rectangle(), new Rectangle(), new Rectangle()};
	private final Consumer<BuildProfile> callback;
	private final Editor appName;
	private final List<BuildTarget> visibleTargets = new ArrayList<>();
	private final Map<BuildTarget, Boolean> targetSelections = new EnumMap<>(BuildTarget.class);
	private final Map<BuildTarget, Boolean> targetEnabled = new EnumMap<>(BuildTarget.class);
	private final Map<BuildTarget, String> targetDetails = new EnumMap<>(BuildTarget.class);
	private final Map<BuildTarget, Rectangle> targetBounds = new EnumMap<>(BuildTarget.class);

	private final Rectangle closeBounds = new Rectangle();
	private final Rectangle appNameBounds = new Rectangle();
	private final Rectangle browseBounds = new Rectangle();
	private final Rectangle clearIconBounds = new Rectangle();
	private final Rectangle iconDropBounds = new Rectangle();
	private final Rectangle settingsBounds = new Rectangle();
	private final Rectangle refreshBounds = new Rectangle();
	private final Rectangle cancelBounds = new Rectangle();
	private final Rectangle buildBounds = new Rectangle();

	private volatile List<Rectangle> textCursorBounds = List.of();
	private volatile List<Rectangle> buttonCursorBounds = List.of();
	private List<Rectangle> buildingTextCursorBounds;
	private List<Rectangle> buildingButtonCursorBounds;

	private String iconPath;
	private BufferedImage iconPreview;
	private String iconPreviewLabel = "No icon";
	private String capabilityStatus = "Checking native build tools…";
	private String statusMessage = "";
	private boolean statusIsError;
	private boolean buildEnabled;
	private boolean showing;
	private Capabilities capabilities;
	private SwingWorker<Capabilities, Void> capabilityWorker;
	private NeoFileExplorerDisplay iconExplorer;
	private Editor activeEditor;
	private boolean draggingSelection;
	private int dragAnchor;
	private boolean caretVisible = true;
	private float caretTimer;
	private String pendingNormalizedName = "";

	public BuildDisplay(Neu owner, NeuGraph graph, String defaultName, BuildProfile profile,
			Consumer<BuildProfile> callback) {
		this(owner, graph, null, defaultName, profile, callback);
	}

	/** Build window for a project: builds the project's main entry point into its bin/ folder. */
	public BuildDisplay(Neu owner, NeuProject project, BuildProfile profile, Consumer<BuildProfile> callback) {
		this(owner, null, project, project.name(), profile, callback);
	}

	private BuildDisplay(Neu owner, NeuGraph graph, NeuProject project, String defaultName, BuildProfile profile,
			Consumer<BuildProfile> callback) {
		super(owner, owner.getCamera(4), new Box(0, 0, WIDTH, HEIGHT));
		this.owner = owner;
		this.graph = graph;
		this.project = project;
		this.profile = profile == null ? BuildProfile.defaults() : profile.copy();
		this.callback = callback;
		this.models = this.profile.models();
		this.appName = new Editor(this.profile.resolvedAppName(defaultName), "Application name");
		this.iconPath = this.profile.iconPath();
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 2;
		owner.addKeyListener(this);
		initializeTargets();
		loadIconPreview();
		refreshCapabilities();
	}

	public NeuGraph graph() {
		return graph;
	}

	public NeuProject project() {
		return project;
	}

	/** Ticks {@code target} (e.g. when opened from "Export Container Image"). */
	public void preselect(BuildTarget target) {
		if (visibleTargets.contains(target)) {
			targetSelections.put(target, true);
		}
	}

	public void show() {
		showing = true;
		enabled = true;
		motion.open();
		bounds.position.x = -WIDTH / 2f;
		bounds.position.y = -HEIGHT / 2f;
		bringToFront();
		takeFocus();
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void paint(Graphics2D g2d) {
		if (showing) {
			bounds.position.x = -WIDTH / 2f;
			bounds.position.y = -HEIGHT / 2f;
		} else {
			bounds.position.x = -1000000;
			bounds.position.y = -1000000;
		}
		super.paint(g2d);
	}

	@Override
	public void destroy() {
		// Animates out; the real teardown runs once the close finishes
		activeEditor = null;
		draggingSelection = false;
		motion.close();
	}

	private void finishClose() {
		if (destroyed) {
			return;
		}
		showing = false;
		if (capabilityWorker != null && !capabilityWorker.isDone()) {
			capabilityWorker.cancel(true);
		}
		if (iconExplorer != null && !iconExplorer.isDestroyed()) {
			iconExplorer.destroy();
		}
		owner.removeKeyListener(this);
		super.destroy();
	}

	@Override
	public void draw(Graphics2D graphics) {
		float eased = motion.frame();
		if (motion.finished()) {
			finishClose();
			return;
		}
		beginCursorFrame();
		Graphics2D g2d = (Graphics2D) graphics.create();
		try {
			NeuUI.enterWindow(g2d, this, WIDTH, HEIGHT, eased);
			NeuUI.shell(g2d, WIDTH, HEIGHT);
			drawTitleBar(g2d);
			if (modelPage) {
				drawModelPage(g2d);
				return;
			}
			drawIdentityCard(g2d);
			drawTargetsCard(g2d);
			drawDocumentDetails(g2d);
			drawFooter(g2d);
		} finally {
			g2d.dispose();
			publishCursorFrame();
		}
	}

	private float hover(Object key, Rectangle rect) {
		return motion.hover(key, motion.interactive() && rect.contains(localMouse()));
	}

	private void drawTitleBar(Graphics2D g2d) {
		String subtitle = project != null ? "Project " + project.name() + "  ·  entry point " + project.main()
				: graph.file == null ? "Untitled graph" : graph.file.getName();
		NeuUI.header(g2d, WIDTH, HEADER_HEIGHT, project != null ? "Build & Export Project" : "Build Application",
				subtitle, BUILD_ICON, NeuUI.accent());
		NeuUI.placeClose(closeBounds, WIDTH, HEADER_HEIGHT);
		registerButton(closeBounds);
		NeuUI.closeButton(g2d, closeBounds, hover("close", closeBounds));
	}

	private void drawIdentityCard(Graphics2D g2d) {
		int x = PADDING;
		Rectangle card = new Rectangle(x, CARD_TOP, CARD_WIDTH, CARD_HEIGHT);
		drawCard(g2d, card);
		drawCardTitle(g2d, "Application",
				project != null ? "Name and icon saved in project.json." : "Name and icon saved in this .neu file.",
				x + 20, card.y + 31);

		drawFieldLabel(g2d, "App name", "Used for the launcher and output artifacts.", x + 20, card.y + 91);
		appNameBounds.setBounds(x + 20, card.y + 119, card.width - 40, 38);
		drawTextInput(g2d, appName, appNameBounds, statusIsError && appName.value.trim().isEmpty());

		drawFieldLabel(g2d, "Application icon", "PNG/JPEG, plus ICNS on macOS or ICO on Windows.", x + 20,
				card.y + 205);
		iconDropBounds.setBounds(x + 14, card.y + 185, card.width - 28, 211);
		clearIconBounds.setBounds(x + 20, card.y + 233, 62, 38);
		browseBounds.setBounds(card.x + card.width - 96, card.y + 233, 76, 38);
		Rectangle iconPathBounds = new Rectangle(clearIconBounds.x + clearIconBounds.width + 8, card.y + 233,
				browseBounds.x - clearIconBounds.x - clearIconBounds.width - 16, 38);
		drawButton(g2d, clearIconBounds, "Clear", false, !iconPath.isBlank());
		drawReadOnlyInput(g2d, iconPathBounds, iconPath, "No icon selected");
		drawButton(g2d, browseBounds, "Browse", false, true);

		Rectangle preview = new Rectangle(x + 20, card.y + 292, 92, 92);
		drawIconPreview(g2d, preview);
		g2d.setFont(Neu.font_small_bold);
		g2d.setColor(TEXT);
		g2d.drawString(iconPath.isBlank() ? "Default Neu icon" : clipText(g2d.getFontMetrics(), new File(iconPath).getName(),
				card.width - 154), preview.x + preview.width + 16, preview.y + 27);
		g2d.setFont(NeuUI.smallFont());
		g2d.setColor(MUTED);
		g2d.drawString(iconPath.isBlank() ? "A platform default is used when empty."
				: project != null ? "This path is stored in project.json." : "This path is stored with the graph.",
				preview.x + preview.width + 16, preview.y + 50);
		g2d.drawString(clipText(g2d.getFontMetrics(), "Drop an image anywhere in this icon section.",
				card.x + card.width - 20 - (preview.x + preview.width + 16)), preview.x + preview.width + 16,
				preview.y + 73);
	}

	private void drawTargetsCard(Graphics2D g2d) {
		int x = PADDING + CARD_WIDTH + CARD_GAP;
		Rectangle card = new Rectangle(x, CARD_TOP, CARD_WIDTH, CARD_HEIGHT);
		drawCard(g2d, card);
		drawCardTitle(g2d, "Build targets", "Only targets supported by this host are shown.", x + 20, card.y + 31);

		int rowY = card.y + 76;
		// Rows tighten up when a project adds the container target
		int step = Math.min(84, (card.height - 76 - 34) / Math.max(1, visibleTargets.size()));
		for (BuildTarget target : visibleTargets) {
			Rectangle row = new Rectangle(x + 14, rowY, card.width - 28, step - 8);
			targetBounds.put(target, row);
			boolean enabled = targetEnabled.getOrDefault(target, false);
			boolean selected = targetSelections.getOrDefault(target, false);
			float hover = enabled ? hover("target:" + target, row) : 0f;
			float lit = motion.glide("targetLit:" + target, selected && enabled ? 1f : 0f, 20f);
			NeuUI.card(g2d, row, hover);
			NeuUI.selection(g2d, row, lit * 0.7f, false);
			drawCheckbox(g2d, new Rectangle(row.x + 12, row.y + 13, 20, 20), selected, enabled,
					motion.glide("targetCheck:" + target, selected ? 1f : 0f, 22f), hover);
			g2d.setFont(NeuUI.buttonFont());
			g2d.setColor(enabled || target == BuildTarget.JAR ? TEXT : MUTED);
			g2d.drawString(target.label(), row.x + 43, row.y + 29);
			g2d.setFont(NeuUI.smallFont());
			g2d.setColor(MUTED);
			String detail = targetDetails.getOrDefault(target, "Checking availability…");
			g2d.drawString(clipText(g2d.getFontMetrics(), detail, row.width - 56), row.x + 43,
					row.y + Math.min(53, row.height - 15));
			if (enabled) {
				registerButton(row);
			}
			rowY += step;
		}

		g2d.setFont(NeuUI.smallFont());
		g2d.setColor(MUTED);
		g2d.drawString(clipText(g2d.getFontMetrics(), capabilityStatus, card.width - 40), x + 20,
				card.y + card.height - 18);
	}

	private void drawDocumentDetails(Graphics2D g2d) {
		g2d.setFont(Neu.font_small);
		g2d.setColor(MUTED);
		String fileLabel = project != null ? "Settings saved in " + project.configFile().getAbsolutePath()
				: graph.file == null ? "Untitled graph — settings will be written on Save As"
						: "Saved with " + graph.file.getName();
		g2d.drawString(clipText(g2d.getFontMetrics(), fileLabel, WIDTH - PADDING * 2), PADDING, 526);
		String output = "Output: " + (project != null ? project.binDir().getAbsolutePath()
				: NeuFiles.builds().getAbsolutePath());
		g2d.drawString(clipText(g2d.getFontMetrics(), output, WIDTH - PADDING * 2), PADDING, 549);

		if (!statusMessage.isBlank()) {
			g2d.setFont(NeuUI.bodyFont());
			Color color = statusIsError ? NeuUI.DANGER : NeuUI.INFO;
			g2d.setColor(color);
			g2d.fill(new java.awt.geom.Ellipse2D.Float(PADDING, 570, 6, 6));
			g2d.drawString(clipText(g2d.getFontMetrics(), statusMessage, WIDTH - PADDING * 2 - 14), PADDING + 14, 578);
		}
	}

	private boolean reviewRequired() {
		return models.developerApproved() || models.dependencies() || models.weights();
	}

	private void drawModelPage(Graphics2D g) {
		drawCard(g, new Rectangle(PADDING, CARD_TOP, WIDTH - 2 * PADDING, 484));
		int x = PADDING + 22;
		drawCardTitle(g, "Model Security", "Applies to embedded model modules. Each build checks the exact code and dependency manifest.", x, 116);
		modelRow(g, 0, "Review at build time", reviewRequired()
				? "Required for developer approval and bundled files. Neu asks you when the agent cannot approve."
				: "Review every model before export using your Code Execution settings.", models.review(), !reviewRequired());
		modelRow(g, 1, "Developer-approved execution", "Users run the reviewed release without prompts. Python runs with their account permissions.",
				models.developerApproved(), true);
		modelRow(g, 2, "Require user approval", "Ask inside the app before running model code. Headless apps need an explicit approval key.",
				!models.developerApproved(), true);
		modelRow(g, 3, "Bundle dependencies", "Include Python and pinned wheels for this OS and architecture. Requires uv on the build machine.",
				models.dependencies(), true);
		modelRow(g, 4, "Bundle model weights", "Include verified files for every variant. Check redistribution rights and available disk space.",
				models.weights(), true);
		modelRow(g, 5, "Download on first use", "Fetch missing weights in the app and reuse verified files on later runs.", !models.weights(), true);
		g.setColor(NeuUI.INFO);
		g.setFont(NeuUI.smallFont());
		g.drawString(models.dependencies() ? (models.weights() ? "Offline setup includes Python, dependencies and model weights."
				: "Python is included. The first run may need a network connection.")
				: "Users need compatible Python installed. Select both bundle options for offline setup.", x, 547);
		NeuUI.divider(g, 0, HEIGHT - FOOTER_HEIGHT, WIDTH);
		modelBounds.setBounds(WIDTH - PADDING - 160, HEIGHT - (FOOTER_HEIGHT + 36) / 2, 160, 36);
		drawButton(g, modelBounds, "Back to build", true, true);
	}

	private void modelRow(Graphics2D g, int index, String title, String help, boolean selected, boolean enabled) {
		Rectangle row = modelRows[index];
		row.setBounds(PADDING + 20, 152 + index * 62, WIDTH - 2 * PADDING - 40, 56);
		if (enabled) registerButton(row);
		drawCheckbox(g, new Rectangle(row.x, row.y + 16, 20, 20), selected, enabled, selected ? 1 : 0,
				enabled ? hover(title, row) : 0);
		drawFieldLabel(g, title, help, row.x + 35, row.y + 20);
	}

	private void selectModelOption(int index) {
		boolean review = models.review(), developer = models.developerApproved();
		boolean dependencies = models.dependencies(), weights = models.weights();
		switch (index) {
		case 0 -> { if (!reviewRequired()) review = !review; }
		case 1, 2 -> developer = index == 1;
		case 3 -> dependencies = !dependencies;
		case 4, 5 -> weights = index == 4;
		default -> throw new IllegalArgumentException();
		}
		models = new ModelBuildOptions(review, developer, dependencies, weights);
	}

	private void drawFooter(Graphics2D g2d) {
		int top = HEIGHT - FOOTER_HEIGHT;
		NeuUI.divider(g2d, 0, top, WIDTH);

		int buttonY = top + (FOOTER_HEIGHT - 36) / 2;
		buildBounds.setBounds(WIDTH - PADDING - 92, buttonY, 92, 36);
		cancelBounds.setBounds(buildBounds.x - 102, buttonY, 92, 36);
		refreshBounds.setBounds(cancelBounds.x - 146, buttonY, 136, 36);
		settingsBounds.setBounds(refreshBounds.x - 150, buttonY, 140, 36);

		modelBounds.setBounds(PADDING, buttonY, 156, 36);
		drawButton(g2d, modelBounds, "Model Security", false, true);
		g2d.setColor(MUTED);
		g2d.setFont(NeuUI.smallFont());
		g2d.drawString(models.developerApproved() ? "Developer approved" : "Ask users", PADDING + 168, buttonY + 23);
		drawButton(g2d, settingsBounds, "Build Settings", false, true);
		drawButton(g2d, refreshBounds, "Refresh Tools", false, capabilityWorker == null || capabilityWorker.isDone());
		drawButton(g2d, cancelBounds, "Cancel", false, true);
		drawButton(g2d, buildBounds, buildEnabled ? "Build" : "Checking…", true, buildEnabled);
	}

	private void drawCard(Graphics2D g2d, Rectangle card) {
		NeuUI.card(g2d, card);
	}

	private void drawCardTitle(Graphics2D g2d, String title, String help, int x, int y) {
		g2d.setFont(NeuUI.titleFont());
		g2d.setColor(TEXT);
		g2d.drawString(title, x, y);
		g2d.setFont(NeuUI.smallFont());
		g2d.setColor(MUTED);
		g2d.drawString(help, x, y + 20);
	}

	private void drawFieldLabel(Graphics2D g2d, String label, String help, int x, int y) {
		g2d.setFont(NeuUI.buttonFont());
		g2d.setColor(TEXT);
		g2d.drawString(label, x, y);
		g2d.setFont(NeuUI.smallFont());
		g2d.setColor(MUTED);
		g2d.drawString(help, x, y + 18);
	}

	private void drawButton(Graphics2D g2d, Rectangle rect, String label, boolean emphasized, boolean enabled) {
		if (enabled) {
			registerButton(rect);
		}
		NeuUI.button(g2d, rect, label, null, emphasized ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.SECONDARY,
				enabled ? hover(NeuUI.key(label, rect), rect) : 0f, enabled);
	}

	private void drawCheckbox(Graphics2D g2d, Rectangle box, boolean selected, boolean enabled, float on,
			float hover) {
		Graphics2D g = (Graphics2D) g2d.create();
		try {
			if (!enabled) {
				NeuUI.fade(g, NeuUI.currentAlpha(g) * 0.45f);
			}
			NeuUI.checkbox(g, box, on, hover);
		} finally {
			g.dispose();
		}
	}

	private void drawIconPreview(Graphics2D g2d, Rectangle preview) {
		NeuUI.card(g2d, preview, hover("iconDrop", iconDropBounds));
		if (iconPreview != null) {
			double scale = Math.min((preview.width - 12d) / iconPreview.getWidth(),
					(preview.height - 12d) / iconPreview.getHeight());
			int width = Math.max(1, (int) Math.round(iconPreview.getWidth() * scale));
			int height = Math.max(1, (int) Math.round(iconPreview.getHeight() * scale));
			g2d.drawImage(iconPreview, preview.x + (preview.width - width) / 2,
					preview.y + (preview.height - height) / 2, width, height,
					null);
		} else {
			g2d.setFont(NeuUI.smallFont());
			g2d.setColor(MUTED);
			String label = clipText(g2d.getFontMetrics(), iconPreviewLabel, preview.width - 12);
			g2d.drawString(label, preview.x + (preview.width - g2d.getFontMetrics().stringWidth(label)) / 2,
					preview.y + preview.height / 2 + 4);
		}
	}

	private void drawReadOnlyInput(Graphics2D g2d, Rectangle rect, String value, String placeholder) {
		NeuUI.input(g2d, rect, 0f, false);
		g2d.setFont(NeuUI.bodyFont());
		g2d.setColor(value == null || value.isBlank() ? DIM : TEXT);
		String shown = value == null || value.isBlank() ? placeholder : value;
		shown = clipText(g2d.getFontMetrics(), shown, rect.width - 18);
		int baseline = rect.y + (rect.height + g2d.getFontMetrics().getAscent()
				- g2d.getFontMetrics().getDescent()) / 2;
		g2d.drawString(shown, rect.x + 11, baseline);
	}

	private void drawTextInput(Graphics2D g2d, Editor editor, Rectangle rect, boolean error) {
		registerText(rect);
		editor.bounds = new Rectangle(rect);
		boolean active = activeEditor == editor;
		NeuUI.input(g2d, rect, motion.glide(editor, active ? 1f : 0f, 20f), error);

		g2d.setFont(NeuUI.bodyFont());
		FontMetrics fm = g2d.getFontMetrics();
		int innerWidth = Math.max(1, rect.width - 18);
		if (active) {
			editor.visibleStart = visibleStart(fm, editor.value, editor.caret, innerWidth);
		} else {
			editor.visibleStart = 0;
		}
		int end = visibleEnd(fm, editor.value, editor.visibleStart, innerWidth);
		String visible = editor.value.substring(editor.visibleStart, end);
		int baseline = rect.y + (rect.height + fm.getAscent() - fm.getDescent()) / 2;

		Shape oldClip = g2d.getClip();
		g2d.clipRect(rect.x + 8, rect.y + 2, innerWidth, rect.height - 4);
		if (visible.isEmpty()) {
			g2d.setColor(DIM);
			g2d.drawString(editor.placeholder, rect.x + 11, baseline);
		} else {
			int textX = rect.x + 11;
			if (editor.hasSelection()) {
				int low = Math.max(editor.visibleStart, editor.selectionLow());
				int high = Math.min(end, editor.selectionHigh());
				if (low < high) {
					int selectionX = textX + fm.stringWidth(editor.value.substring(editor.visibleStart, low));
					int selectionWidth = fm.stringWidth(editor.value.substring(low, high));
					NeuUI.textSelection(g2d, selectionX, rect.y + 7, selectionWidth, rect.height - 14);
				}
			}
			g2d.setColor(TEXT);
			g2d.drawString(visible, textX, baseline);
		}
		if (active && !editor.hasSelection()) {
			int caretX = rect.x + 11
					+ fm.stringWidth(editor.value.substring(editor.visibleStart, Math.min(editor.caret, end)));
			NeuUI.caret(g2d, motion, caretX, rect.y + 8, rect.height - 16, caretTimer);
		}
		g2d.setClip(oldClip);
	}

	private void initializeTargets() {
		visibleTargets.add(BuildTarget.JAR);
		HostPlatform host = HostPlatform.current();
		if (host == HostPlatform.MACOS) {
			visibleTargets.add(BuildTarget.MACOS);
			visibleTargets.add(BuildTarget.LINUX);
		} else if (host == HostPlatform.WINDOWS) {
			visibleTargets.add(BuildTarget.WINDOWS);
			visibleTargets.add(BuildTarget.LINUX);
		} else if (host == HostPlatform.LINUX) {
			visibleTargets.add(BuildTarget.LINUX);
		}
		if (project != null) {
			visibleTargets.add(BuildTarget.CONTAINER);
		}
		for (BuildTarget target : visibleTargets) {
			targetSelections.put(target, target == BuildTarget.JAR
					|| (profile.targetsConfigured() && profile.targets().contains(target)));
			targetEnabled.put(target, false);
			String jarDetail = project != null ? "Always created; runs " + project.main()
					: "Always created; contains the current graph";
			targetDetails.put(target, target == BuildTarget.JAR ? jarDetail : "Checking availability…");
		}
	}

	private void refreshCapabilities() {
		if (capabilityWorker != null && !capabilityWorker.isDone()) {
			capabilityWorker.cancel(true);
		}
		capabilityStatus = "Checking native build tools…";
		statusMessage = "";
		buildEnabled = false;
		for (BuildTarget target : visibleTargets) {
			targetEnabled.put(target, false);
		}
		capabilityWorker = new SwingWorker<>() {
			@Override
			protected Capabilities doInBackground() {
				return NativeBuildService.detectCapabilities();
			}

			@Override
			protected void done() {
				if (isCancelled() || isDestroyed()) {
					return;
				}
				try {
					capabilities = get();
					applyCapabilities(capabilities);
					capabilityStatus = "Tool check complete";
				} catch (Exception error) {
					capabilityStatus = "Could not inspect build tools";
					for (BuildTarget target : visibleTargets) {
						targetEnabled.put(target, target != BuildTarget.JAR);
					}
					showError(error.getMessage() == null ? "Tool detection failed." : error.getMessage());
				} finally {
					buildEnabled = true;
				}
			}
		};
		capabilityWorker.execute();
	}

	private void applyCapabilities(Capabilities detected) {
		for (BuildTarget target : visibleTargets) {
			TargetAvailability availability = detected.availability(target);
			targetEnabled.put(target, target != BuildTarget.JAR);
			targetDetails.put(target, availability.detail());
			boolean hostNative = (detected.host() == HostPlatform.MACOS && target == BuildTarget.MACOS)
					|| (detected.host() == HostPlatform.WINDOWS && target == BuildTarget.WINDOWS)
					|| (detected.host() == HostPlatform.LINUX && target == BuildTarget.LINUX);
			if (!profile.targetsConfigured() && availability.available() && hostNative) {
				targetSelections.put(target, true);
			}
		}
	}

	private void chooseIcon() {
		if (iconExplorer != null && !iconExplorer.isDestroyed()) {
			iconExplorer.takeFocus();
			return;
		}
		File startDirectory = iconStartDirectory();
		List<String> extensions = acceptedIconExtensions();
		NeoFileExplorerDisplay explorer = new NeoFileExplorerDisplay(owner, "Choose Application Icon", startDirectory,
				"choose", extensions);
		explorer.setCamera(owner.getCamera(4));
		explorer.setFileNameInputVisible(false);
		explorer.setViewMode(true);
		explorer.elevation = Integer.MAX_VALUE - 1;
		explorer.bounds.position.x = -explorer.bounds.size.x / 2f;
		explorer.bounds.position.y = -explorer.bounds.size.y / 2f;
		explorer.callback = action -> {
			if ("choose".equalsIgnoreCase(action) && explorer.selectionConfirmed) {
				acceptIconFile(explorer.getSelectedFile());
			}
			explorer.destroy();
			if (iconExplorer == explorer) {
				iconExplorer = null;
			}
			if (!isDestroyed()) {
				show();
			}
		};
		iconExplorer = explorer;
		explorer.takeFocus();
	}

	private File iconStartDirectory() {
		if (!iconPath.isBlank()) {
			File parent = new File(iconPath).getParentFile();
			if (parent != null && parent.isDirectory()) {
				return parent;
			}
		}
		if (project != null) {
			return project.root();
		}
		if (graph.file != null && graph.file.getParentFile() != null && graph.file.getParentFile().isDirectory()) {
			return graph.file.getParentFile();
		}
		return NeuFiles.projects();
	}

	private static List<String> acceptedIconExtensions() {
		return switch (HostPlatform.current()) {
		case MACOS -> List.of("png", "jpg", "jpeg", "icns");
		case WINDOWS -> List.of("png", "jpg", "jpeg", "ico");
		default -> List.of("png", "jpg", "jpeg");
		};
	}

	private static boolean isAcceptedIcon(File file) {
		if (file == null || !file.isFile()) {
			return false;
		}
		String name = file.getName().toLowerCase(Locale.ROOT);
		int dot = name.lastIndexOf('.');
		return dot >= 0 && acceptedIconExtensions().contains(name.substring(dot + 1));
	}

	private boolean acceptIconFile(File file) {
		if (!isAcceptedIcon(file)) {
			showError("Drop a supported image file: " + String.join(", ", acceptedIconExtensions()) + ".");
			return false;
		}
		setIconFile(file);
		return true;
	}

	@Override
	public boolean onFilesDropped(List<File> files) {
		if (modelPage || files == null || files.isEmpty() || !iconDropBounds.contains(localMouse())) {
			return false;
		}
		for (File file : files) {
			if (isAcceptedIcon(file)) {
				return acceptIconFile(file);
			}
		}
		showError("Drop a supported image file: " + String.join(", ", acceptedIconExtensions()) + ".");
		return true;
	}

	private void setIconFile(File file) {
		iconPath = file == null ? "" : file.getAbsolutePath();
		loadIconPreview();
		statusMessage = "";
	}

	private void loadIconPreview() {
		iconPreview = null;
		iconPreviewLabel = iconPath.isBlank() ? "No icon" : new File(iconPath).getName();
		if (iconPath.isBlank()) {
			return;
		}
		try {
			iconPreview = ImageIO.read(new File(iconPath));
		} catch (Exception ignored) {
			// Formats such as ICNS/ICO can still be packaged without an ImageIO preview.
		}
	}

	private BuildProfile profileFromFields() {
		EnumSet<BuildTarget> targets = EnumSet.of(BuildTarget.JAR);
		for (BuildTarget target : visibleTargets) {
			if (targetSelections.getOrDefault(target, false)) {
				targets.add(target);
			}
		}
		return new BuildProfile(appName.value, iconPath, targets, true, profile.settings(), models);
	}

	private void openBuildSettings() {
		try {
			if (project != null) {
				owner.saveProjectBuildProfile(profileFromFields());
			} else {
				owner.saveBuildProfile(graph, profileFromFields(), true);
			}
		} catch (Exception error) {
			showError("Could not save build settings: " + error.getMessage());
			return;
		}
		destroy();
		if (project != null) {
			owner.showProjectSettings("build.packaging");
		} else {
			owner.showBuildSettings(graph);
		}
	}

	private void submit() {
		if (!buildEnabled) {
			return;
		}
		String name = appName.value.trim();
		if (name.isEmpty()) {
			showError("Enter an app name.");
			return;
		}
		String normalized = JarWrapperUtil.sanitizeAppName(name);
		if (!normalized.equals(name) && !pendingNormalizedName.equals(name)) {
			pendingNormalizedName = name;
			statusIsError = false;
			statusMessage = "Output will be normalized to “" + normalized + "”. Click Build again to continue.";
			return;
		}

		BuildProfile submitted = profileFromFields();
		EnumSet<BuildTarget> targets = submitted.targets();
		if (!iconPath.isBlank() && !new File(iconPath).isFile()) {
			showError("The selected application icon no longer exists.");
			return;
		}
		if (targets.contains(BuildTarget.LINUX) && !iconPath.isBlank()) {
			String lowerIcon = iconPath.toLowerCase(Locale.ROOT);
			if (!(lowerIcon.endsWith(".png") || lowerIcon.endsWith(".jpg") || lowerIcon.endsWith(".jpeg"))) {
				showError("Choose a PNG or JPEG icon when Linux is selected with another platform.");
				return;
			}
		}
		boolean hasNativeTarget = targets.stream().anyMatch(target -> target != BuildTarget.JAR);
		if (capabilities == null && hasNativeTarget) {
			showError("Build tools have not been detected. Refresh tools and try again.");
			return;
		}
		if (capabilities != null) {
			for (BuildTarget target : targets) {
				TargetAvailability availability = capabilities.availability(target);
				if (!availability.available()) {
					showError(target.label() + " is not available. " + availability.detail());
					return;
				}
			}
		}
		if (project != null && targets.contains(BuildTarget.CONTAINER)) {
			String containerProblem = project.container().validate();
			if (containerProblem != null) {
				showError(containerProblem + " Open Build Settings → Container to correct it.");
				return;
			}
		}
		String validation = submitted.settings().validate();
		if (validation != null) {
			showError(validation + " Open Build Settings to correct it.");
			return;
		}
		destroy();
		callback.accept(submitted);
	}

	private void showError(String message) {
		statusMessage = message == null || message.isBlank() ? "The build configuration is invalid." : message;
		statusIsError = true;
	}

	@Override
	public void think(Float delta) {
		if (motion.finished()) {
			finishClose();
			return;
		}
		caretTimer += delta;
		if (draggingSelection && activeEditor != null) {
			int target = caretAtX(activeEditor, localMouse().x);
			activeEditor.caret = target;
			activeEditor.selectionStart = dragAnchor;
			activeEditor.selectionEnd = target;
		}
		updateHoverCursor();
	}

	private void updateHoverCursor() {
		java.awt.Point mouse = localMouse();
		for (Rectangle rect : textCursorBounds) {
			if (rect.contains(mouse)) {
				hoverCursor = TEXT_FIELD_CURSOR;
				return;
			}
		}
		for (Rectangle rect : buttonCursorBounds) {
			if (rect.contains(mouse)) {
				hoverCursor = graphicsPanel.getHand();
				return;
			}
		}
		hoverCursor = graphicsPanel.getDef();
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || !motion.interactive()) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		if (closeBounds.contains(local.x, local.y) || !modelPage && cancelBounds.contains(local.x, local.y)) {
			destroy();
			return;
		}
		if (modelBounds.contains(local.x, local.y)) {
			activeEditor = null;
			draggingSelection = false;
			modelPage = !modelPage;
			return;
		}
		if (modelPage) {
			for (int i = 0; i < modelRows.length; i++)
				if (modelRows[i].contains(local.x, local.y)) selectModelOption(i);
			return;
		}
		if (appNameBounds.contains(local.x, local.y)) {
			focusEditor(appName, (int) local.x);
			return;
		}
		activeEditor = null;
		draggingSelection = false;
		if (browseBounds.contains(local.x, local.y)) {
			chooseIcon();
			return;
		}
		if (clearIconBounds.contains(local.x, local.y) && !iconPath.isBlank()) {
			setIconFile(null);
			return;
		}
		if (settingsBounds.contains(local.x, local.y)) {
			openBuildSettings();
			return;
		}
		if (refreshBounds.contains(local.x, local.y)
				&& (capabilityWorker == null || capabilityWorker.isDone())) {
			refreshCapabilities();
			return;
		}
		if (buildBounds.contains(local.x, local.y) && buildEnabled) {
			submit();
			return;
		}
		for (BuildTarget target : visibleTargets) {
			Rectangle rect = targetBounds.get(target);
			if (rect != null && rect.contains(local.x, local.y) && targetEnabled.getOrDefault(target, false)) {
				targetSelections.put(target, !targetSelections.getOrDefault(target, false));
				statusMessage = "";
				return;
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			draggingSelection = false;
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void keyPressed(KeyEvent event) {
		if (!isFocused() || motion.isClosing()) {
			return;
		}
		if (modelPage) {
			if (event.getKeyCode() == KeyEvent.VK_ESCAPE || event.getKeyCode() == KeyEvent.VK_ENTER) modelPage = false;
			return;
		}
		if (event.getKeyCode() == KeyEvent.VK_ESCAPE) {
			destroy();
			return;
		}
		if (activeEditor == null) {
			if (event.getKeyCode() == KeyEvent.VK_ENTER) {
				submit();
			}
			return;
		}
		boolean command = event.isControlDown() || event.isMetaDown();
		if (command && event.getKeyCode() == KeyEvent.VK_A) {
			activeEditor.selectionStart = 0;
			activeEditor.selectionEnd = activeEditor.value.length();
			activeEditor.caret = activeEditor.value.length();
			return;
		}
		if (command && event.getKeyCode() == KeyEvent.VK_C) {
			copySelection(false);
			return;
		}
		if (command && event.getKeyCode() == KeyEvent.VK_X) {
			copySelection(true);
			return;
		}
		if (command && event.getKeyCode() == KeyEvent.VK_V) {
			replaceSelection(clipboardText());
			return;
		}
		switch (event.getKeyCode()) {
		case KeyEvent.VK_LEFT -> moveCaret(activeEditor.caret - 1, event.isShiftDown());
		case KeyEvent.VK_RIGHT -> moveCaret(activeEditor.caret + 1, event.isShiftDown());
		case KeyEvent.VK_HOME -> moveCaret(0, event.isShiftDown());
		case KeyEvent.VK_END -> moveCaret(activeEditor.value.length(), event.isShiftDown());
		case KeyEvent.VK_BACK_SPACE -> backspace();
		case KeyEvent.VK_DELETE -> deleteForward();
		case KeyEvent.VK_ENTER -> {
			activeEditor = null;
			draggingSelection = false;
		}
		default -> { }
		}
		caretVisible = true;
		caretTimer = 0f;
	}

	@Override
	public void keyTyped(KeyEvent event) {
		if (!isFocused() || activeEditor == null || event.isControlDown() || event.isMetaDown()) {
			return;
		}
		char character = event.getKeyChar();
		if (character != KeyEvent.CHAR_UNDEFINED && !Character.isISOControl(character)) {
			replaceSelection(String.valueOf(character));
			caretVisible = true;
			caretTimer = 0f;
		}
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	private void focusEditor(Editor editor, int mouseX) {
		activeEditor = editor;
		editor.clearSelection();
		editor.caret = caretAtX(editor, mouseX);
		dragAnchor = editor.caret;
		editor.selectionStart = editor.caret;
		editor.selectionEnd = editor.caret;
		draggingSelection = true;
		caretVisible = true;
		caretTimer = 0f;
		takeFocus();
	}

	private void moveCaret(int target, boolean selecting) {
		target = Math.max(0, Math.min(target, activeEditor.value.length()));
		if (selecting) {
			if (activeEditor.selectionStart < 0) {
				activeEditor.selectionStart = activeEditor.caret;
			}
			activeEditor.selectionEnd = target;
		} else {
			activeEditor.clearSelection();
		}
		activeEditor.caret = target;
	}

	private void backspace() {
		if (activeEditor.hasSelection()) {
			replaceSelection("");
		} else if (activeEditor.caret > 0) {
			int caret = activeEditor.caret;
			activeEditor.value = activeEditor.value.substring(0, caret - 1) + activeEditor.value.substring(caret);
			activeEditor.caret--;
			textChanged();
		}
	}

	private void deleteForward() {
		if (activeEditor.hasSelection()) {
			replaceSelection("");
		} else if (activeEditor.caret < activeEditor.value.length()) {
			int caret = activeEditor.caret;
			activeEditor.value = activeEditor.value.substring(0, caret) + activeEditor.value.substring(caret + 1);
			textChanged();
		}
	}

	private void replaceSelection(String replacement) {
		replacement = replacement == null ? "" : replacement.replace("\r", "").replace("\n", "");
		int start = activeEditor.hasSelection() ? activeEditor.selectionLow() : activeEditor.caret;
		int end = activeEditor.hasSelection() ? activeEditor.selectionHigh() : activeEditor.caret;
		activeEditor.value = activeEditor.value.substring(0, start) + replacement + activeEditor.value.substring(end);
		activeEditor.caret = start + replacement.length();
		activeEditor.clearSelection();
		textChanged();
	}

	private void textChanged() {
		pendingNormalizedName = "";
		statusMessage = "";
		statusIsError = false;
	}

	private void copySelection(boolean cut) {
		if (!activeEditor.hasSelection()) {
			return;
		}
		String selected = activeEditor.value.substring(activeEditor.selectionLow(), activeEditor.selectionHigh());
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(selected), null);
			if (cut) {
				replaceSelection("");
			}
		} catch (Exception ignored) {
		}
	}

	private static String clipboardText() {
		try {
			Object value = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
			return value == null ? "" : value.toString();
		} catch (Exception ignored) {
			return "";
		}
	}

	private int caretAtX(Editor editor, int mouseX) {
		FontMetrics fm = graphicsPanel.getFontMetrics(Neu.font_small);
		int relative = mouseX - editor.bounds.x - 9;
		int start = Math.max(0, Math.min(editor.visibleStart, editor.value.length()));
		if (relative <= 0) {
			return start;
		}
		int previousWidth = 0;
		for (int i = start + 1; i <= editor.value.length(); i++) {
			int width = fm.stringWidth(editor.value.substring(start, i));
			if (relative < previousWidth + (width - previousWidth) / 2) {
				return i - 1;
			}
			if (relative <= width) {
				return i;
			}
			previousWidth = width;
		}
		return editor.value.length();
	}

	private static int visibleStart(FontMetrics fm, String value, int caret, int width) {
		int start = 0;
		caret = Math.max(0, Math.min(caret, value.length()));
		while (start < caret && fm.stringWidth(value.substring(start, caret)) > width) {
			start++;
		}
		return start;
	}

	private static int visibleEnd(FontMetrics fm, String value, int start, int width) {
		int end = start;
		while (end < value.length() && fm.stringWidth(value.substring(start, end + 1)) <= width) {
			end++;
		}
		return end;
	}

	private static String clipText(FontMetrics metrics, String value, int maxWidth) {
		if (value == null || metrics.stringWidth(value) <= maxWidth) {
			return value == null ? "" : value;
		}
		String ellipsis = "…";
		int end = value.length();
		while (end > 0 && metrics.stringWidth(value.substring(0, end) + ellipsis) > maxWidth) {
			end--;
		}
		return value.substring(0, end) + ellipsis;
	}

	private java.awt.Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new java.awt.Point((int) mouse.x, (int) mouse.y);
	}

	private void beginCursorFrame() {
		buildingTextCursorBounds = new ArrayList<>();
		buildingButtonCursorBounds = new ArrayList<>();
	}

	private void publishCursorFrame() {
		textCursorBounds = List.copyOf(buildingTextCursorBounds);
		buttonCursorBounds = List.copyOf(buildingButtonCursorBounds);
		buildingTextCursorBounds = null;
		buildingButtonCursorBounds = null;
	}

	private void registerText(Rectangle bounds) {
		if (buildingTextCursorBounds != null) {
			buildingTextCursorBounds.add(new Rectangle(bounds));
		}
	}

	private void registerButton(Rectangle bounds) {
		if (buildingButtonCursorBounds != null) {
			buildingButtonCursorBounds.add(new Rectangle(bounds));
		}
	}

	private static final class Editor {
		private String value;
		private final String placeholder;
		private int caret;
		private int selectionStart = -1;
		private int selectionEnd = -1;
		private int visibleStart;
		private Rectangle bounds = new Rectangle();

		private Editor(String value, String placeholder) {
			this.value = value == null ? "" : value;
			this.placeholder = placeholder == null ? "" : placeholder;
			caret = this.value.length();
		}

		private boolean hasSelection() {
			return selectionStart >= 0 && selectionEnd >= 0 && selectionStart != selectionEnd;
		}

		private int selectionLow() {
			return Math.min(selectionStart, selectionEnd);
		}

		private int selectionHigh() {
			return Math.max(selectionStart, selectionEnd);
		}

		private void clearSelection() {
			selectionStart = -1;
			selectionEnd = -1;
		}
	}
}
