package com.jinteractive.gui.neo;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DragGestureEvent;
import java.awt.dnd.DragGestureListener;
import java.awt.dnd.DragSource;
import java.awt.dnd.DragSourceAdapter;
import java.awt.dnd.DragSourceEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.imageio.ImageIO;
import javax.swing.Icon;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.gui.callbacks.DialogCallback;
import com.jinteractive.gui.callbacks.FileCallback;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * NeoFileExplorerDisplay
 *
 * Standalone, modern file explorer UI: back/forward history, clickable
 * breadcrumbs, a places sidebar, list/grid views with sortable columns,
 * keyboard navigation, and thumbnails for images, GIFs, and videos.
 * API-compatible with FileExplorerDialog for easy drop-in replacement.
 * <p>
 * It draws its own rounded panel and title when used on its own; a host window
 * (see {@link NeoFileDialogDisplay}) can switch that chrome off with
 * {@link #setEmbedded(boolean)} and supply its own.
 */
public class NeoFileExplorerDisplay extends Display implements KeyListener, MouseListener, MouseMotionListener, ValuableDisplay {
	private static final long serialVersionUID = 1L;

	public DialogCallback callback; // matches FileExplorerDialog usage (callback.act(action))
	public FileCallback fileCallback; // optional: direct file path callback

	// Constructor compatibility fields
	private String title;
	private String actionLabel; // e.g., "open", "save"

	// Layout and styling
	private static final int PADDING = 16;
	private static final int TITLE_H = NeoWindowChrome.HEADER;
	private static final int TOOLBAR_H = 34;
	private static final int FOOTER_H = NeoWindowChrome.FOOTER;
	private static final int CONTROL_H = 32;
	private static final int MIN_HEADER_WIDTH = 720;
	private static final int SIDEBAR_MIN_WIDTH = 860;
	private static final int SIDEBAR_W = 184;
	private static final int PANEL_RADIUS = NeoWindowChrome.ARC / 2;
	private static final int ROW_H = 28;
	private static final int LIST_HEADER_H = 30;
	private static final int GRID_TILE_W = 132;
	private static final int GRID_TILE_H = 136;
	private static final int GRID_GAP = 12;
	private static final int THUMB_W = 116;
	private static final int THUMB_H = 84;
	private static final int PLACE_H = 26;

	// Colors (OLED: true black surfaces separated by hairlines)
	private static final Color BG = Color.BLACK;
	private static final Color SURFACE = new Color(0x0C0C0E);
	private static final Color SURFACE_HOVER = new Color(0x161619);
	private static final Color HAIRLINE = NeoWindowChrome.HAIRLINE;
	private static final Color HAIRLINE_STRONG = new Color(255, 255, 255, 46);
	private static final Color DIVIDER = NeoWindowChrome.DIVIDER;
	private static final Color TEXT = NeoWindowChrome.TEXT;
	private static final Color MUTED = NeoWindowChrome.MUTED;
	private static final Color DIM = NeoWindowChrome.DIM;
	private static final Color HOVER = new Color(255, 255, 255, 12);
	public static Color ACCENT = NeoTheme.ACCENT;
	private static final Cursor TEXT_CURSOR = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR);
	private static final Cursor DEFAULT_CURSOR = Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR);

	// File type colors
	private static final Color TYPE_IMAGE = new Color(0x4FC3F7);
	private static final Color TYPE_VIDEO = new Color(0xAB47BC);
	private static final Color TYPE_AUDIO = new Color(0x26A69A);
	private static final Color TYPE_CODE = new Color(0xFFA726);
	private static final Color TYPE_ARCHIVE = new Color(0xFFCA28);
	private static final Color TYPE_PDF = new Color(0xFF7043);

	private static final Map<String, Icon> ICONS = new ConcurrentHashMap<>();

	static {
		IconFontSwing.register(FontAwesome.getIconFont());
	}

	private static Icon icon(FontAwesome glyph, int size, Color color) {
		return ICONS.computeIfAbsent(glyph.name() + ':' + size + ':' + color.getRGB(),
				key -> IconFontSwing.buildIcon(glyph, size, color));
	}

	private static void paintIcon(Graphics2D g2d, FontAwesome glyph, int size, Color color, float centerX,
			float centerY) {
		Icon i = icon(glyph, size, color);
		i.paintIcon(null, g2d, Math.round(centerX - i.getIconWidth() / 2f), Math.round(centerY - i.getIconHeight() / 2f));
	}

	// State
	private int width = 1000;
	private int height = 700;
	private boolean showing = false;
	public boolean selectionConfirmed = false;
	private boolean embedded;
	/** Lets a host window fade the explorer in and out with its own chrome. */
	public float revealAlpha = 1f;

	private File currentDirectory;
	private File selectedFile;
	private final Set<File> picked = new java.util.LinkedHashSet<>();
	private boolean multiple, allowFolders, existingOnly;
	private long folderClickTime;
	private File lastFolder;

	public void setMultipleSelection(boolean allowFolders) {
		multiple = true;
		this.allowFolders = allowFolders;
		setFileNameInputVisible(false);
	}

	public List<File> getSelectedFiles() {
		return List.copyOf(picked);
	}

	public void setExistingOnly(boolean existingOnly) {
		this.existingOnly = existingOnly;
	}

	public void setShowHidden(boolean visible) {
		showHidden = visible;
		refreshEntries();
	}

	private void togglePick(File file) {
		if (!picked.remove(file))
			picked.add(file);
	}

	/** Entry highlighted with the arrow keys; Enter opens it when it's a folder. */
	private File keyboardFocus;
	private String fileNameText = "";
	private String pathText = "";
	private String searchText = "";
	private boolean focusPath = false;
	private boolean focusSearch = false;
	private boolean focusFileName = true;
	private boolean fileNameInputVisible = true;

	private enum TextField {
		PATH, SEARCH, FILE_NAME
	}

	private static final int MAX_UNDO_HISTORY = 100;

	private static final class TextSnapshot {
		private final String text;
		private final int cursor;
		private final int selectionStart;
		private final int selectionEnd;

		private TextSnapshot(String text, int cursor, int selectionStart, int selectionEnd) {
			this.text = text;
			this.cursor = cursor;
			this.selectionStart = selectionStart;
			this.selectionEnd = selectionEnd;
		}
	}

	private static final class TextEditState {
		private int cursor;
		private int selectionStart = -1;
		private int selectionEnd = -1;
		private int viewOffset;
		private final List<TextSnapshot> history = new ArrayList<>();
		private int historyIndex = -1;

		private boolean hasSelection() {
			return selectionStart >= 0 && selectionEnd >= 0 && selectionStart != selectionEnd;
		}
	}

	private final EnumMap<TextField, TextEditState> textEditStates = new EnumMap<>(TextField.class);
	private TextField draggingTextField;

	private enum ViewMode {
		LIST, GRID
	}

	@Override
	public void takeFocus() {
		updateTetherPosition();
		if (!isInputEligible())
			return;
		super.takeFocus();
		setFocusedTextField(fileNameInputVisible ? TextField.FILE_NAME : null);
	}

	private ViewMode viewMode = ViewMode.GRID;

	private enum SortKey {
		NAME, SIZE, DATE, TYPE
	}

	public void setFileNameInputVisible(boolean visible) {
		fileNameInputVisible = visible;
		if (!visible && focusFileName) {
			setFocusedTextField(null);
		} else if (visible && isFocused() && focusedTextField() == null) {
			setFocusedTextField(TextField.FILE_NAME);
		}
	}

	public void setViewMode(boolean useGrid) {
		viewMode = useGrid ? ViewMode.GRID : ViewMode.LIST;
	}

	public void setViewMode(String mode) {
		if (mode == null)
			return;
		String normalized = mode.trim().toLowerCase(Locale.ROOT);
		if (normalized.isEmpty())
			return;
		if ("list".equals(normalized) || normalized.startsWith("list")) {
			viewMode = ViewMode.LIST;
			return;
		}
		if ("grid".equals(normalized) || normalized.startsWith("grid")) {
			viewMode = ViewMode.GRID;
			return;
		}
		if ("true".equals(normalized) || "1".equals(normalized)) {
			viewMode = ViewMode.GRID;
			return;
		}
		if ("false".equals(normalized) || "0".equals(normalized)) {
			viewMode = ViewMode.LIST;
			return;
		}
	}

	public void setViewModeFromInput(Object input) {
		if (input == null)
			return;
		if (input instanceof Boolean) {
			setViewMode(((Boolean) input).booleanValue());
			return;
		}
		if (input instanceof Number) {
			setViewMode(((Number) input).intValue() != 0);
			return;
		}
		setViewMode(String.valueOf(input));
	}

	private SortKey sortKey = SortKey.DATE;
	private boolean sortAscending = false;
	private boolean showHidden = false;

	// Optional file extension filter (lowercase, no dots). Null/empty = no filter
	private Set<String> extensionFilterSet = null;

	// When true, only directories are shown/selectable and action confirms a
	// directory
	private boolean directoriesOnly = false;

	// When true, only files are shown/selectable and navigation is disabled
	private boolean filesOnly = false;

	// Navigation history
	private final ArrayDeque<File> backStack = new ArrayDeque<>();
	private final ArrayDeque<File> forwardStack = new ArrayDeque<>();

	// Sidebar places
	private record Place(String label, File dir, FontAwesome glyph) {
	}

	private final List<Place> customPlaces = new ArrayList<>();
	private List<Place> systemPlaces;

	// Geometry (local coordinates, refreshed every frame)
	private Rectangle pathBox;
	private Rectangle searchBox;
	private Rectangle searchClearBtn;
	private Rectangle backBtn;
	private Rectangle forwardBtn;
	private Rectangle upBtn;
	private Rectangle gridBtn;
	private Rectangle listBtn;
	private Rectangle sortDirBtn;
	private Rectangle sortBtn;
	private record FileType(String label, List<String> extensions) {}
	private final List<FileType> fileTypes = new java.util.ArrayList<>();
	private int fileTypeIndex;
	private Rectangle typeButton;

	public void addFileType(String label, String... extensions) {
		if (fileTypes.isEmpty())
			fileTypes.add(new FileType("All files", List.of()));
		fileTypes.add(new FileType(label, List.of(extensions)));
	}
	private Rectangle hiddenBtn;
	private Rectangle contentRect;
	private Rectangle sidebarRect;
	private Rectangle footerBox;
	private Rectangle nameInputBox;
	private Rectangle cancelBtnRect;
	private Rectangle actionBtnRect;
	private Rectangle nameColumnBtn, sizeColumnBtn, dateColumnBtn;
	private final List<Rectangle> crumbRects = new ArrayList<>();
	private final List<File> crumbDirs = new ArrayList<>();
	private final List<Rectangle> placeRects = new ArrayList<>();
	private final List<File> placeDirs = new ArrayList<>();
	private boolean columnsVisible;
	private TextField hoveredTextField;
	private Rectangle hoveredButtonRect;
	private File hoveredEntry;
	private int hoveredCrumb = -1;
	private int hoveredPlace = -1;

	// Scrolling: scrollOffset is the target, scrollAnim what's drawn and hit-tested
	private int scrollOffset = 0;
	private int maxScrollOffset = 0;
	private float scrollAnim = 0f;
	private long lastFrameNanos;
	private long contentChangedNanos = System.nanoTime();

	// Fonts derived from the toolkit's base font
	private Font fontBase;
	private Font inputFont, labelFont, smallFont, tinyFont, titleFont, buttonFont;

	// File entries (cached per directory)
	private final List<File> visibleEntries = new ArrayList<>();

	// Thumbnail caches
	private final Map<String, BufferedImage> imageThumbs = new ConcurrentHashMap<>();
	private final Map<String, BufferedImage> videoThumbs = new ConcurrentHashMap<>();
	private final Set<String> thumbsLoading = Collections.newSetFromMap(new ConcurrentHashMap<>());
	private final ExecutorService thumbExecutor = Executors
			.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors() / 2));

	// Directory watcher
	private java.nio.file.WatchService dirWatchService;
	private Thread dirWatchThread;
	private java.nio.file.Path watchedPath;
	private volatile boolean directoryDirty = false;

	// Drag and drop
	private DragSource dragSource;
	private java.awt.dnd.DragGestureRecognizer dragGestureRecognizer;
	private File draggedFile;
	private int dragStartX, dragStartY;
	private boolean isDragging = false;
	private static final int DRAG_THRESHOLD = 5; // pixels to move before drag starts

	public NeoFileExplorerDisplay(GraphicsPanel panel, String title, File dir, String action) {
		super(panel, panel.getCamera(2), new Box(0, 0, 1000, 700));
		this.title = title;
		this.actionLabel = action != null ? action : "select";
		this.currentDirectory = normalize(
				(dir != null && dir.exists()) ? dir : new File(System.getProperty("user.home", ".")));
		this.pathText = this.currentDirectory.getAbsolutePath();
		initializeTextEditing();

		bounds.size.x = width;
		bounds.size.y = height;
		graphicsPanel.addKeyListener(this);
		graphicsPanel.addMouseListener(this);
		graphicsPanel.addMouseMotionListener(this);
		focusable = true;

		if (!java.awt.GraphicsEnvironment.isHeadless())
			installNativeDrag();
		refreshEntries();
		startWatchingDirectory(currentDirectory);
	}

	private void installNativeDrag() {
		// Initialize drag source for native file dragging
		dragSource = DragSource.getDefaultDragSource();

		// Set up drag gesture recognizer
		dragGestureRecognizer = dragSource.createDefaultDragGestureRecognizer(
			graphicsPanel,
			DnDConstants.ACTION_COPY | DnDConstants.ACTION_MOVE | DnDConstants.ACTION_LINK,
			new DragGestureListener() {
				@Override
				public void dragGestureRecognized(DragGestureEvent dge) {
					// Only allow drag while the explorer is actually visible and interactive.
					if (!isInputEligible()) {
						return;
					}

					// draggedFile is only set in onMouseDown when clicking on a file in the content area,
					// so if it's set, we know the user clicked on a file while the display was hovered.
					// We also verify isHovered() as an additional safeguard.
					if (draggedFile != null && draggedFile.exists() && isHovered()) {
						// Only allow dragging files, not directories (unless directoriesOnly mode)
						if (!draggedFile.isDirectory() || directoriesOnly) {
							try {
								FileTransferable transferable = new FileTransferable(draggedFile);
								dge.startDrag(
									null, // use default cursor
									transferable,
									new DragSourceAdapter() {
										public void dragDropEnd(DragSourceEvent dsde) {
											isDragging = false;
											draggedFile = null;
										}
									}
								);
								isDragging = true;
							} catch (Exception ex) {
								// Drag failed, reset state
								isDragging = false;
								draggedFile = null;
							}
						}
					}
				}
			}
		);
	}

	// Overload with file extensions filter
	public NeoFileExplorerDisplay(GraphicsPanel panel, String title, File dir, String action, List<String> extensions) {
		this(panel, title, dir, action);
		setExtensions(extensions);
	}

	// Overload with directories-only option
	public NeoFileExplorerDisplay(GraphicsPanel panel, String title, File dir, String action, boolean directoriesOnly) {
		this(panel, title, dir, action);
		setDirectoriesOnly(directoriesOnly);
	}

	// Overload with both extensions and directories-only
	public NeoFileExplorerDisplay(GraphicsPanel panel, String title, File dir, String action, List<String> extensions,
			boolean directoriesOnly) {
		this(panel, title, dir, action);
		setExtensions(extensions);
		setDirectoriesOnly(directoriesOnly);
	}

	/** Enable/disable files-only mode (no folders shown; navigation disabled). */
	public void setFilesOnly(boolean filesOnly) {
		this.filesOnly = filesOnly;
		refreshEntries();
	}

	/**
	 * When embedded, the explorer skips its own panel background, border and
	 * title so a host window can draw that chrome instead.
	 */
	public void setEmbedded(boolean embedded) {
		this.embedded = embedded;
	}

	/** Adds a shortcut to the sidebar's Favorites section. */
	public void addPlace(String label, File dir) {
		if (label == null || dir == null)
			return;
		for (Place place : customPlaces) {
			if (place.dir().equals(dir))
				return;
		}
		customPlaces.add(new Place(label, dir, FontAwesome.FOLDER));
	}

	public File getCurrentDirectory() {
		return currentDirectory;
	}

	public String getTitle() {
		return title;
	}

	public String getActionLabel() {
		return actionLabel;
	}

	// ValuableDisplay implementation
	@Override
	public Object getValue() {
		return getSelectedFile();
	}

	@Override
	public void setValue(Object value) {
		if(value == null) {
			clearFileNameInput();
			selectedFile = null;
			return;
		}
		try {
			File f = coerceToFile(value);
			if (f == null) {
				clearFileNameInput();
				return;
			}
			if (f.isDirectory()) {
				if (!filesOnly) {
					setDirectory(f);
					selectedFile = null;
					resetTextField(TextField.FILE_NAME, "");
				}
				return;
			}
			File parent = f.getParentFile();
			if (parent != null) {
				if (filesOnly) {
					// In files-only mode, only allow setting files within the current directory
					if (!parent.equals(currentDirectory)) {
						return;
					}
				} else {
					setDirectory(parent);
				}
			}
			selectedFile = f;
			resetTextField(TextField.FILE_NAME, f.getName());
		} catch (Throwable ignore) {
		}
	}

	private File coerceToFile(Object value) {
		try {
			if (value == null)
				return null;
			if (value instanceof File)
				return (File) value;
			if (value instanceof java.nio.file.Path)
				return ((java.nio.file.Path) value).toFile();
			if (value instanceof java.net.URI) {
				java.net.URI u = (java.net.URI) value;
				if ("file".equalsIgnoreCase(u.getScheme()))
					return new File(u);
			}
			String s = String.valueOf(value);
			if (s == null || s.trim().isEmpty())
				return null;
			File f = new File(s);
			if (!f.isAbsolute())
				f = new File(currentDirectory != null ? currentDirectory : new File("."), s);
			return f;
		} catch (Throwable t) {
			return null;
		}
	}

	public void setExtensions(List<String> extensions) {
		if (extensions == null || extensions.isEmpty()) {
			extensionFilterSet = null;
		} else {
			Set<String> normalized = new java.util.TreeSet<>();
			for (String e : extensions) {
				if (e == null)
					continue;
				String s = e.trim().toLowerCase(Locale.ROOT);
				if (s.startsWith("."))
					s = s.substring(1);
				if (!s.isEmpty())
					normalized.add(s);
			}
			extensionFilterSet = normalized.isEmpty() ? null : normalized;
		}
		refreshEntries();
	}

	public void setDirectoriesOnly(boolean directoriesOnly) {
		this.directoriesOnly = directoriesOnly;
		refreshEntries();
	}

	public File getSelectedFile() {
		String enteredName = fileNameText == null ? "" : fileNameText.trim();
		if (selectedFile != null) {
			if (selectedFile.getName().equals(enteredName))
				return selectedFile;
			selectedFile = null;
		}
		if (!enteredName.isEmpty()) {
			return new File(currentDirectory, enteredName);
		}
		return null;
	}

	public void setDirectory(File dir) {
		navigate(dir, true);
	}

	/** Moves to {@code dir}; {@code record} adds the move to the back/forward history. */
	private void navigate(File dir, boolean record) {
		// In files-only mode, prevent changing away from current directory
		dir = normalize(dir);
		if (filesOnly && dir != null && !dir.equals(currentDirectory)) {
			return;
		}
		if (dir != null && dir.exists() && dir.isDirectory()) {
			if (record && currentDirectory != null && !dir.equals(currentDirectory)) {
				backStack.push(currentDirectory);
				while (backStack.size() > 50)
					backStack.removeLast();
				forwardStack.clear();
			}
			picked.clear();
			lastFolder = null;
			currentDirectory = dir;
			resetTextField(TextField.PATH, dir.getAbsolutePath());
			selectedFile = null;
			keyboardFocus = null;
			resetTextField(TextField.FILE_NAME, preservedFileName());
			scrollOffset = 0;
			scrollAnim = 0;
			contentChangedNanos = System.nanoTime();
			refreshEntries();
			startWatchingDirectory(currentDirectory);
		}
	}

	/**
	 * A name typed for a new file survives moving between folders (you pick the
	 * name, then the place); a name that only came from clicking an existing file
	 * doesn't.
	 */
	private String preservedFileName() {
		if (selectedFile != null || directoriesOnly)
			return "";
		return "save".equalsIgnoreCase(actionLabel) ? fileNameText : "";
	}

	/** Absolute, with "." and ".." resolved, so breadcrumbs and history compare cleanly. */
	private static File normalize(File dir) {
		if (dir == null)
			return null;
		try {
			return dir.toPath().toAbsolutePath().normalize().toFile();
		} catch (Exception e) {
			return dir.getAbsoluteFile();
		}
	}

	private void goBack() {
		if (backStack.isEmpty() || filesOnly)
			return;
		forwardStack.push(currentDirectory);
		navigate(backStack.pop(), false);
	}

	private void goForward() {
		if (forwardStack.isEmpty() || filesOnly)
			return;
		backStack.push(currentDirectory);
		navigate(forwardStack.pop(), false);
	}

	private void goUp() {
		if (filesOnly)
			return;
		File parent = currentDirectory != null ? currentDirectory.getParentFile() : null;
		if (parent != null && parent.exists() && parent.isDirectory()) {
			File from = currentDirectory;
			setDirectory(parent);
			// Land on the folder we came out of
			keyboardFocus = from;
			int index = visibleEntries.indexOf(from);
			if (index >= 0)
				ensureVisible(index);
		}
	}

	public void clearFileNameInput() {
		resetTextField(TextField.FILE_NAME, "");
		selectedFile = null;
	}

	public void setSize(int width, int height) {
		this.width = Math.max(200, width);
		this.height = Math.max(200, height);
		if (bounds != null && bounds.size != null) {
			bounds.size.x = this.width;
			bounds.size.y = this.height;
		}
	}

	@Override
	public void destroy() {
		releaseFocus();
		graphicsPanel.removeKeyListener(this);
		graphicsPanel.removeMouseListener(this);
		graphicsPanel.removeMouseMotionListener(this);
		if (dragGestureRecognizer != null)
			dragGestureRecognizer.setComponent(null);
		thumbExecutor.shutdownNow();
		stopWatchingDirectory();
		if (!selectionConfirmed) {
			selectedFile = null;
			resetTextField(TextField.FILE_NAME, "");
		}
		super.destroy();
	}

	// Fonts

	private void ensureFonts() {
		Font base = Fonts.FONT_MEDIUM != null ? Fonts.FONT_MEDIUM : new Font(Font.SANS_SERIF, Font.PLAIN, 14);
		if (base == fontBase)
			return;
		fontBase = base;
		inputFont = base.deriveFont(Font.PLAIN, 13f);
		labelFont = base.deriveFont(Font.PLAIN, 13f);
		smallFont = base.deriveFont(Font.PLAIN, 11.5f);
		tinyFont = base.deriveFont(Font.BOLD, 10.5f);
		titleFont = base.deriveFont(Font.BOLD, 13f);
		buttonFont = base.deriveFont(Font.BOLD, 12.5f);
	}

	private Font inputFont() {
		ensureFonts();
		return inputFont;
	}

	/** Left inset of the text inside a field's box (room for a leading icon). */
	private int textInset(TextField field) {
		return field == TextField.SEARCH ? 32 : 12;
	}

	// Rendering
	@Override
	public void draw(Graphics2D g2d) {
		bounds.size.x = width;
		bounds.size.y = height;
		ensureFonts();

		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;
		scrollAnim += (scrollOffset - scrollAnim) * (1f - (float) Math.exp(-18f * dt));
		if (Math.abs(scrollOffset - scrollAnim) < 0.5f)
			scrollAnim = scrollOffset;

		Font saveFont = g2d.getFont();
		Stroke saveStroke = g2d.getStroke();
		Composite saveComposite = g2d.getComposite();
		Shape saveClip = g2d.getClip();
		Object saveAntialias = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object saveTextAntialias = g2d.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
		try {
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			if (revealAlpha < 1f) {
				g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.max(0f, revealAlpha)));
			}

			if (!embedded) {
				g2d.setColor(BG);
				g2d.fill(new RoundRectangle2D.Float(0, 0, width, height, PANEL_RADIUS * 2, PANEL_RADIUS * 2));
			}

			boolean showHeader = width >= MIN_HEADER_WIDTH;
			int top = 12;
			if (!embedded) {
				NeoWindowChrome.header(g2d, width, TITLE_H, 18, title != null ? title : "File Explorer",
						null, null, ACCENT, titleFont);
				top += TITLE_H;
			}
			if (showHeader) {
				drawToolbar(g2d, top);
				top += TOOLBAR_H + 12;
			} else {
				// Clear interactive header elements when hidden
				pathBox = null;
				searchBox = null;
				searchClearBtn = null;
				backBtn = forwardBtn = upBtn = gridBtn = listBtn = sortDirBtn = sortBtn = hiddenBtn = null;
				crumbRects.clear();
				crumbDirs.clear();
				if (focusPath || focusSearch) {
					setFocusedTextField(fileNameInputVisible ? TextField.FILE_NAME : null);
				}
			}

			int footerTop = height - FOOTER_H;
			int bodyBottom = footerTop - 6;
			int contentX = PADDING;
			boolean showSidebar = showHeader && width >= SIDEBAR_MIN_WIDTH && !filesOnly;
			if (showSidebar) {
				sidebarRect = new Rectangle(PADDING, top, SIDEBAR_W, bodyBottom - top);
				drawSidebar(g2d, sidebarRect);
				contentX = PADDING + SIDEBAR_W + 12;
			} else {
				sidebarRect = null;
				placeRects.clear();
				placeDirs.clear();
			}

			contentRect = new Rectangle(contentX, top, width - PADDING - contentX, Math.max(40, bodyBottom - top));
			columnsVisible = showHeader;
			drawContent(g2d, contentRect, showHeader, now);

			g2d.setColor(DIVIDER);
			g2d.fillRect(1, footerTop, width - 2, 1);
			if (showHeader)
				g2d.fillRect(1, top - 6, width - 2, 1);
			if (showSidebar)
				g2d.fillRect(contentX - 6, top - 6, 1, footerTop - top + 6);
			drawFooter(g2d, footerTop);

			if (!embedded) {
				g2d.setColor(HAIRLINE);
				g2d.setStroke(new BasicStroke(1f));
				g2d.draw(new RoundRectangle2D.Float(0.5f, 0.5f, width - 1, height - 1, PANEL_RADIUS * 2,
						PANEL_RADIUS * 2));
			}
		} finally {
			g2d.setClip(saveClip);
			g2d.setComposite(saveComposite);
			g2d.setFont(saveFont);
			g2d.setStroke(saveStroke);
			if (saveAntialias != null)
				g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, saveAntialias);
			if (saveTextAntialias != null)
				g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, saveTextAntialias);
		}
	}

	private void drawToolbar(Graphics2D g2d, int y) {
		int x = PADDING;
		int square = 32;

		backBtn = new Rectangle(x, y + 1, square, square);
		drawIconButton(g2d, backBtn, FontAwesome.CHEVRON_LEFT, !backStack.isEmpty() && !filesOnly, false);
		x += square + 2;
		forwardBtn = new Rectangle(x, y + 1, square, square);
		drawIconButton(g2d, forwardBtn, FontAwesome.CHEVRON_RIGHT, !forwardStack.isEmpty() && !filesOnly, false);
		x += square + 6;
		upBtn = new Rectangle(x, y + 1, square, square);
		boolean hasParent = currentDirectory != null && currentDirectory.getParentFile() != null;
		drawIconButton(g2d, upBtn, FontAwesome.LEVEL_UP, hasParent && !filesOnly, false);
		x += square + 10;

		// Right-hand group: view switch, sort, hidden files
		int right = width - PADDING;
		hiddenBtn = new Rectangle(right - square, y + 1, square, square);
		drawIconButton(g2d, hiddenBtn, showHidden ? FontAwesome.EYE : FontAwesome.EYE_SLASH, true, showHidden);
		right = hiddenBtn.x - 6;

		g2d.setFont(labelFont);
		int sortLabelWidth = Math.max(54, g2d.getFontMetrics().stringWidth(sortLabel()) + 22);
		sortBtn = new Rectangle(right - sortLabelWidth, y + 1, sortLabelWidth, square);
		drawTextButton(g2d, sortBtn, sortLabel());
		right = sortBtn.x - 2;
		sortDirBtn = new Rectangle(right - square, y + 1, square, square);
		drawIconButton(g2d, sortDirBtn, sortAscending ? FontAwesome.SORT_AMOUNT_ASC : FontAwesome.SORT_AMOUNT_DESC,
				true, false);
		right = sortDirBtn.x - 8;

		// Segmented grid/list switch
		Rectangle segment = new Rectangle(right - square * 2 - 4, y + 1, square * 2 + 4, square);
		g2d.setColor(SURFACE);
		g2d.fill(round(segment, 20));
		g2d.setColor(HAIRLINE);
		g2d.draw(roundInset(segment, 20));
		gridBtn = new Rectangle(segment.x + 2, segment.y + 2, square, square - 4);
		listBtn = new Rectangle(segment.x + 2 + square, segment.y + 2, square, square - 4);
		drawSegment(g2d, gridBtn, FontAwesome.TH_LARGE, viewMode == ViewMode.GRID);
		drawSegment(g2d, listBtn, FontAwesome.LIST, viewMode == ViewMode.LIST);
		right = segment.x - 10;

		// Search, when there's room for it
		int searchW = width >= 960 ? 220 : 0;
		if (searchW > 0) {
			searchBox = new Rectangle(right - searchW, y, searchW, TOOLBAR_H);
			drawTextBox(g2d, searchBox, searchText, focusSearch, "Search", TextField.SEARCH, FontAwesome.SEARCH);
			if (!searchText.isEmpty()) {
				searchClearBtn = new Rectangle(searchBox.x + searchBox.width - 28, searchBox.y + 5, 22,
						TOOLBAR_H - 10);
				boolean hovered = isHoveredButton(searchClearBtn);
				if (hovered) {
					g2d.setColor(HOVER);
					g2d.fill(round(searchClearBtn, 12));
				}
				paintIcon(g2d, FontAwesome.TIMES, 11, hovered ? TEXT : MUTED, searchClearBtn.x + 11,
						searchClearBtn.y + searchClearBtn.height / 2f);
			} else {
				searchClearBtn = null;
			}
			right = searchBox.x - 10;
		} else {
			searchBox = null;
			searchClearBtn = null;
			if (focusSearch) {
				setFocusedTextField(fileNameInputVisible ? TextField.FILE_NAME : TextField.PATH);
			}
		}

		pathBox = new Rectangle(x, y, Math.max(80, right - x), TOOLBAR_H);
		if (focusPath) {
			crumbRects.clear();
			crumbDirs.clear();
			drawTextBox(g2d, pathBox, pathText, true, "Path", TextField.PATH, null);
		} else {
			drawBreadcrumbs(g2d, pathBox);
		}
	}

	private String sortLabel() {
		switch (sortKey) {
		case NAME:
			return "Name";
		case SIZE:
			return "Size";
		case TYPE:
			return "Type";
		default:
			return "Date";
		}
	}

	/** The current folder as clickable segments; click the empty space to type a path. */
	private void drawBreadcrumbs(Graphics2D g2d, Rectangle r) {
		boolean hovered = hoveredTextField == TextField.PATH && hoveredCrumb < 0;
		g2d.setColor(hovered ? SURFACE_HOVER : SURFACE);
		g2d.fill(round(r, 20));
		g2d.setColor(hovered ? HAIRLINE_STRONG : HAIRLINE);
		g2d.setStroke(new BasicStroke(1f));
		g2d.draw(roundInset(r, 20));

		crumbRects.clear();
		crumbDirs.clear();
		List<File> chain = new ArrayList<>();
		for (File f = currentDirectory; f != null; f = f.getParentFile())
			chain.add(0, f);
		if (chain.isEmpty())
			return;

		g2d.setFont(inputFont);
		FontMetrics fm = g2d.getFontMetrics();
		int chevron = 16;
		int available = r.width - 20;
		int[] widths = new int[chain.size()];
		String[] labels = new String[chain.size()];
		for (int i = 0; i < chain.size(); i++) {
			labels[i] = crumbLabel(chain.get(i));
			widths[i] = Math.min(220, fm.stringWidth(labels[i])) + 12;
		}
		// Keep as many trailing segments as fit; earlier ones collapse into "..."
		int first = chain.size() - 1;
		int used = widths[first];
		while (first > 0 && used + chevron + widths[first - 1] + (first - 1 > 0 ? 34 : 0) <= available) {
			first--;
			used += chevron + widths[first];
		}
		int x = r.x + 6;
		int cy = r.y + r.height / 2;
		if (first > 0) {
			g2d.setColor(DIM);
			g2d.drawString("...", x + 4, cy + (fm.getAscent() - fm.getDescent()) / 2);
			x += fm.stringWidth("...") + 8;
			paintIcon(g2d, FontAwesome.ANGLE_RIGHT, 12, DIM, x + chevron / 2f - 4, cy);
			x += chevron - 4;
		}
		for (int i = first; i < chain.size(); i++) {
			boolean last = i == chain.size() - 1;
			Rectangle crumb = new Rectangle(x, r.y + 4, widths[i], r.height - 8);
			int index = crumbRects.size();
			crumbRects.add(crumb);
			crumbDirs.add(chain.get(i));
			if (index == hoveredCrumb) {
				g2d.setColor(HOVER);
				g2d.fill(round(crumb, 14));
			}
			g2d.setColor(last ? TEXT : (index == hoveredCrumb ? TEXT : MUTED));
			g2d.drawString(ellipsize(fm, labels[i], widths[i] - 12), crumb.x + 6,
					cy + (fm.getAscent() - fm.getDescent()) / 2);
			x += widths[i];
			if (!last) {
				paintIcon(g2d, FontAwesome.ANGLE_RIGHT, 12, DIM, x + chevron / 2f, cy);
				x += chevron;
			}
		}
	}

	private static String crumbLabel(File dir) {
		String name = dir.getName();
		if (name == null || name.isEmpty()) {
			String path = dir.getPath();
			return "/".equals(path) ? "Computer" : path.replace("\\", "");
		}
		return name;
	}

	private List<Place> systemPlaces() {
		if (systemPlaces != null)
			return systemPlaces;
		List<Place> places = new ArrayList<>();
		File home = new File(System.getProperty("user.home", "."));
		places.add(new Place("Home", home, FontAwesome.HOME));
		addIfDirectory(places, "Desktop", new File(home, "Desktop"), FontAwesome.DESKTOP);
		addIfDirectory(places, "Documents", new File(home, "Documents"), FontAwesome.FILE_TEXT_O);
		addIfDirectory(places, "Downloads", new File(home, "Downloads"), FontAwesome.DOWNLOAD);
		addIfDirectory(places, "Pictures", new File(home, "Pictures"), FontAwesome.FILE_IMAGE_O);
		File[] roots = File.listRoots();
		if (roots != null) {
			for (File root : roots) {
				places.add(new Place(crumbLabel(root), root, FontAwesome.HDD_O));
			}
		}
		systemPlaces = places;
		return places;
	}

	private static void addIfDirectory(List<Place> places, String label, File dir, FontAwesome glyph) {
		if (dir.isDirectory())
			places.add(new Place(label, dir, glyph));
	}

	private void drawSidebar(Graphics2D g2d, Rectangle r) {
		placeRects.clear();
		placeDirs.clear();
		int y = r.y + 2;
		if (!customPlaces.isEmpty()) {
			y = drawPlaceSection(g2d, r, y, "FAVORITES", customPlaces);
			y += 10;
		}
		drawPlaceSection(g2d, r, y, "LOCATIONS", systemPlaces());
	}

	private int drawPlaceSection(Graphics2D g2d, Rectangle r, int y, String heading, List<Place> places) {
		g2d.setFont(tinyFont);
		g2d.setColor(DIM);
		g2d.drawString(heading, r.x + 10, y + 14);
		y += 22;
		g2d.setFont(labelFont);
		FontMetrics fm = g2d.getFontMetrics();
		for (Place place : places) {
			if (y + PLACE_H > r.y + r.height)
				break;
			Rectangle row = new Rectangle(r.x, y, r.width, PLACE_H);
			int index = placeRects.size();
			placeRects.add(row);
			placeDirs.add(place.dir());
			boolean current = place.dir().equals(currentDirectory);
			if (current) {
				g2d.setColor(withAlpha(ACCENT, 0.16f));
				g2d.fill(round(row, 14));
			} else if (index == hoveredPlace) {
				g2d.setColor(HOVER);
				g2d.fill(round(row, 14));
			}
			paintIcon(g2d, place.glyph(), 13, current ? ACCENT : MUTED, row.x + 20, row.y + PLACE_H / 2f);
			g2d.setColor(current ? TEXT : (index == hoveredPlace ? TEXT : MUTED));
			g2d.drawString(ellipsize(fm, place.label(), row.width - 48), row.x + 38,
					row.y + PLACE_H / 2 + (fm.getAscent() - fm.getDescent()) / 2);
			y += PLACE_H + 2;
		}
		return y;
	}

	private void drawTextBox(Graphics2D g2d, Rectangle r, String text, boolean focused, String hint,
			TextField field, FontAwesome leading) {
		boolean hovered = field != null && field == hoveredTextField;
		if (focused) {
			// Soft focus ring
			g2d.setColor(withAlpha(ACCENT, 0.18f));
			g2d.fill(new RoundRectangle2D.Float(r.x - 3, r.y - 3, r.width + 6, r.height + 6, 26, 26));
		}
		g2d.setColor(hovered && !focused ? SURFACE_HOVER : SURFACE);
		g2d.fill(round(r, 20));
		g2d.setColor(focused ? ACCENT : hovered ? HAIRLINE_STRONG : HAIRLINE);
		g2d.setStroke(new BasicStroke(1f));
		g2d.draw(roundInset(r, 20));
		if (leading != null) {
			paintIcon(g2d, leading, 12, focused ? ACCENT : DIM, r.x + 16, r.y + r.height / 2f);
		}
		g2d.setFont(inputFont);
		FontMetrics fm = g2d.getFontMetrics();
		int inset = field == null ? 12 : textInset(field);
		int ty = r.y + (r.height + fm.getAscent() - fm.getDescent()) / 2;
		String value = text == null ? "" : text;
		int innerWidth = Math.max(1, r.width - inset - 10);
		if (!focused || field == null) {
			g2d.setColor(value.isEmpty() ? DIM : TEXT);
			String shown = value.isEmpty() ? hint : value;
			g2d.drawString(ellipsize(fm, shown, innerWidth), r.x + inset, ty);
			return;
		}

		TextEditState state = editState(field);
		clampEditState(state, value);
		int cursorWidth = fm.stringWidth(value.substring(0, state.cursor));
		if (cursorWidth < state.viewOffset) {
			state.viewOffset = cursorWidth;
		} else if (cursorWidth - state.viewOffset > innerWidth - 2) {
			state.viewOffset = cursorWidth - innerWidth + 2;
		}
		state.viewOffset = Math.max(0, Math.min(state.viewOffset,
				Math.max(0, fm.stringWidth(value) - innerWidth)));

		Graphics2D textGraphics = (Graphics2D) g2d.create();
		try {
			textGraphics.clipRect(r.x + inset - 1, r.y + 2, innerWidth + 2, r.height - 4);
			int textX = r.x + inset - state.viewOffset;
			if (state.hasSelection()) {
				int start = Math.min(state.selectionStart, state.selectionEnd);
				int end = Math.max(state.selectionStart, state.selectionEnd);
				int selectionX = textX + fm.stringWidth(value.substring(0, start));
				int selectionWidth = fm.stringWidth(value.substring(start, end));
				textGraphics.setColor(withAlpha(ACCENT, 0.38f));
				textGraphics.fill(new RoundRectangle2D.Float(selectionX - 1, r.y + 7, selectionWidth + 2,
						r.height - 14, 6, 6));
			}
			textGraphics.setColor(value.isEmpty() ? DIM : TEXT);
			textGraphics.drawString(value.isEmpty() ? hint : value, textX, ty);
			// Caret blinks, but stays solid while there's a selection being made
			boolean caretOn = ((System.nanoTime() / 530_000_000L) & 1L) == 0 || draggingTextField == field;
			if (caretOn && !state.hasSelection()) {
				int caretX = textX + cursorWidth;
				textGraphics.setColor(ACCENT);
				textGraphics.fillRect(caretX, r.y + 8, 2, r.height - 16);
			}
		} finally {
			textGraphics.dispose();
		}
	}

	private void drawIconButton(Graphics2D g2d, Rectangle r, FontAwesome glyph, boolean enabled, boolean active) {
		boolean hovered = enabled && isHoveredButton(r);
		if (active) {
			g2d.setColor(withAlpha(ACCENT, 0.16f));
			g2d.fill(round(r, 18));
		} else if (hovered) {
			g2d.setColor(HOVER);
			g2d.fill(round(r, 18));
		}
		Color color = !enabled ? new Color(0x3A3A40) : active ? ACCENT : hovered ? TEXT : MUTED;
		paintIcon(g2d, glyph, 13, color, r.x + r.width / 2f, r.y + r.height / 2f);
	}

	private void drawTextButton(Graphics2D g2d, Rectangle r, String label) {
		boolean hovered = isHoveredButton(r);
		if (hovered) {
			g2d.setColor(HOVER);
			g2d.fill(round(r, 18));
		}
		g2d.setFont(labelFont);
		g2d.setColor(hovered ? TEXT : MUTED);
		drawCentered(g2d, label, r);
	}

	private void drawSegment(Graphics2D g2d, Rectangle r, FontAwesome glyph, boolean selected) {
		boolean hovered = isHoveredButton(r);
		if (selected) {
			g2d.setColor(SURFACE_HOVER);
			g2d.fill(round(r, 16));
			g2d.setColor(HAIRLINE);
			g2d.draw(roundInset(r, 16));
		} else if (hovered) {
			g2d.setColor(HOVER);
			g2d.fill(round(r, 16));
		}
		paintIcon(g2d, glyph, 12, selected ? TEXT : hovered ? TEXT : DIM, r.x + r.width / 2f, r.y + r.height / 2f);
	}

	private Rectangle contentClip() {
		return new Rectangle(contentRect.x + 1, contentRect.y + 1, contentRect.width - 2, contentRect.height - 2);
	}

	private int listHeaderHeight() {
		return columnsVisible ? LIST_HEADER_H : 0;
	}

	private void drawContent(Graphics2D g2d, Rectangle area, boolean showHeader, long now) {
		Rectangle clip = contentClip();
		Shape oldClip = g2d.getClip();
		g2d.clip(area);
		updateScrollBounds(clip);

		if (visibleEntries.isEmpty()) {
			drawEmptyState(g2d, clip);
		} else if (viewMode == ViewMode.LIST) {
			drawListView(g2d, clip, now);
		} else {
			drawGridView(g2d, clip, now);
		}

		// Scrollbar
		if (maxScrollOffset > 0) {
			int top = clip.y + (viewMode == ViewMode.LIST ? listHeaderHeight() : 0) + 6;
			int railH = clip.y + clip.height - 6 - top;
			int thumbH = Math.max(28, (railH * railH) / (railH + maxScrollOffset));
			int thumbY = top + Math.round(scrollAnim * (railH - thumbH) / Math.max(1, maxScrollOffset));
			g2d.setColor(new Color(255, 255, 255, 46));
			g2d.fill(new RoundRectangle2D.Float(clip.x + clip.width - 7, thumbY, 4, thumbH, 4, 4));
		}

		g2d.setClip(oldClip);
	}

	private void drawEmptyState(Graphics2D g2d, Rectangle clip) {
		int cx = clip.x + clip.width / 2;
		int cy = clip.y + clip.height / 2 - 20;
		paintIcon(g2d, FontAwesome.FOLDER_OPEN, 34, new Color(0x3A3A40), cx, cy);
		String message;
		String detail = null;
		if (searchText != null && !searchText.isEmpty()) {
			message = "No matches for \"" + searchText + "\"";
			detail = "Try a different name, or clear the search";
		} else if (directoriesOnly) {
			message = "No folders here";
		} else {
			message = "This folder is empty";
			if (extensionFilterSet != null && !extensionFilterSet.isEmpty())
				detail = "Only " + extensionSummary() + " files are shown";
		}
		g2d.setFont(labelFont);
		FontMetrics fm = g2d.getFontMetrics();
		message = ellipsize(fm, message, clip.width - 40);
		g2d.setColor(MUTED);
		g2d.drawString(message, cx - fm.stringWidth(message) / 2, cy + 42);
		if (detail != null) {
			g2d.setFont(smallFont);
			fm = g2d.getFontMetrics();
			g2d.setColor(DIM);
			g2d.drawString(detail, cx - fm.stringWidth(detail) / 2, cy + 62);
		}
	}

	private String extensionSummary() {
		if (extensionFilterSet == null || extensionFilterSet.isEmpty())
			return "";
		StringBuilder sb = new StringBuilder();
		for (String ext : extensionFilterSet) {
			if (sb.length() > 0)
				sb.append(", ");
			sb.append('.').append(ext);
		}
		return sb.toString();
	}

	private void updateScrollBounds(Rectangle clip) {
		int totalHeight;
		int viewHeight = clip.height;
		if (viewMode == ViewMode.LIST) {
			totalHeight = ROW_H * visibleEntries.size() + 10;
			viewHeight -= listHeaderHeight();
		} else {
			int cols = gridColumns(clip);
			int rows = (int) Math.ceil(visibleEntries.size() / (double) cols);
			totalHeight = rows * (GRID_TILE_H + GRID_GAP) + 10;
		}
		maxScrollOffset = Math.max(0, totalHeight - viewHeight);
		scrollOffset = Math.max(0, Math.min(scrollOffset, maxScrollOffset));
		scrollAnim = Math.max(0, Math.min(scrollAnim, maxScrollOffset));
	}

	/** Fade new folder contents in over a moment; keeps rapid navigation from feeling jumpy. */
	private float entryAlpha(long now, int slot) {
		float t = (now - contentChangedNanos) / 1e9f - Math.min(slot, 12) * 0.012f;
		return Math.max(0f, Math.min(1f, t / 0.14f));
	}

	private boolean isHighlighted(File f) {
		return multiple ? picked.contains(f) : Objects.equals(f, selectedFile) || Objects.equals(f, keyboardFocus);
	}

	private void drawListView(Graphics2D g2d, Rectangle clip, long now) {
		int headerH = listHeaderHeight();
		int right = clip.x + clip.width;
		int nameX = clip.x + 44;
		int sizeX = right - 250;
		int dateX = right - 150;
		boolean narrow = clip.width < 520;

		// Sticky column header
		if (headerH > 0) {
			g2d.setFont(tinyFont);
			FontMetrics hm = g2d.getFontMetrics();
			int baseline = clip.y + headerH / 2 + (hm.getAscent() - hm.getDescent()) / 2 + 1;
			nameColumnBtn = new Rectangle(clip.x + 8, clip.y + 3, Math.max(60, (narrow ? right - 16 : sizeX - 16) - clip.x), headerH - 6);
			sizeColumnBtn = narrow ? null : new Rectangle(sizeX - 8, clip.y + 3, 92, headerH - 6);
			dateColumnBtn = narrow ? null : new Rectangle(dateX - 8, clip.y + 3, 140, headerH - 6);
			drawColumnHeader(g2d, nameColumnBtn, "NAME", SortKey.NAME, nameX - nameColumnBtn.x, baseline);
			if (!narrow) {
				drawColumnHeader(g2d, sizeColumnBtn, "SIZE", SortKey.SIZE, 8, baseline);
				drawColumnHeader(g2d, dateColumnBtn, "MODIFIED", SortKey.DATE, 8, baseline);
			}
			g2d.setColor(DIVIDER);
			g2d.fillRect(clip.x + 8, clip.y + headerH - 1, clip.width - 16, 1);
		} else {
			nameColumnBtn = sizeColumnBtn = dateColumnBtn = null;
		}

		Shape oldClip = g2d.getClip();
		g2d.clipRect(clip.x, clip.y + headerH, clip.width, clip.height - headerH);
		g2d.setFont(labelFont);
		FontMetrics fm = g2d.getFontMetrics();
		int rowsTop = clip.y + headerH + 4;
		int scroll = Math.round(scrollAnim);
		int first = Math.max(0, scroll / ROW_H - 1);
		int last = Math.min(visibleEntries.size() - 1, (scroll + clip.height) / ROW_H + 1);
		Composite base = g2d.getComposite();
		float baseAlpha = base instanceof AlphaComposite ? ((AlphaComposite) base).getAlpha() : 1f;
		for (int i = first; i <= last; i++) {
			File f = visibleEntries.get(i);
			int rowTop = rowsTop + i * ROW_H - scroll;
			float alpha = entryAlpha(now, i - first);
			if (alpha < 1f)
				g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, baseAlpha * alpha));
			Rectangle row = new Rectangle(clip.x + 6, rowTop + 1, clip.width - 12, ROW_H - 2);
			boolean sel = isHighlighted(f);
			boolean hovered = Objects.equals(f, hoveredEntry) || (multiple && f.equals(keyboardFocus));
			if (sel) {
				g2d.setColor(withAlpha(ACCENT, 0.20f));
				g2d.fill(round(row, 14));
				g2d.setColor(ACCENT);
				g2d.fillRoundRect(row.x, row.y + 5, 3, row.height - 10, 3, 3);
			} else if (hovered) {
				g2d.setColor(HOVER);
				g2d.fill(round(row, 14));
			}
			int cy = rowTop + ROW_H / 2;
			paintIcon(g2d, glyphFor(f), 14, colorFor(f), clip.x + 26, cy);

			int baseline = cy + (fm.getAscent() - fm.getDescent()) / 2;
			g2d.setColor(TEXT);
			int nameRight = narrow ? right - 16 : sizeX - 16;
			g2d.drawString(ellipsize(fm, f.getName(), nameRight - nameX), nameX, baseline);
			if (!narrow) {
				g2d.setColor(sel ? MUTED : DIM);
				g2d.drawString(f.isDirectory() ? "Folder" : humanSize(safeLen(f)), sizeX, baseline);
				g2d.drawString(friendlyDate(f.lastModified()), dateX, baseline);
			}
			if (alpha < 1f)
				g2d.setComposite(base);
		}
		g2d.setClip(oldClip);
	}

	private void drawColumnHeader(Graphics2D g2d, Rectangle r, String label, SortKey key, int textInset,
			int baseline) {
		boolean active = sortKey == key;
		boolean hovered = isHoveredButton(r);
		if (hovered) {
			g2d.setColor(HOVER);
			g2d.fill(round(r, 12));
		}
		g2d.setColor(active ? TEXT : hovered ? MUTED : DIM);
		g2d.drawString(label, r.x + textInset, baseline);
		if (active) {
			int labelWidth = g2d.getFontMetrics().stringWidth(label);
			paintIcon(g2d, sortAscending ? FontAwesome.CARET_UP : FontAwesome.CARET_DOWN, 11, ACCENT,
					r.x + textInset + labelWidth + 9, r.y + r.height / 2f);
		}
	}

	private int gridColumns(Rectangle clip) {
		return Math.max(1, (clip.width - 16 + GRID_GAP) / (GRID_TILE_W + GRID_GAP));
	}

	private int gridStartX(Rectangle clip, int cols) {
		int used = cols * GRID_TILE_W + (cols - 1) * GRID_GAP;
		return clip.x + Math.max(8, (clip.width - used) / 2);
	}

	private void drawGridView(Graphics2D g2d, Rectangle clip, long now) {
		nameColumnBtn = sizeColumnBtn = dateColumnBtn = null;
		int cols = gridColumns(clip);
		int startX = gridStartX(clip, cols);
		int scroll = Math.round(scrollAnim);
		int top = clip.y + 10 - scroll;
		int contentBottom = clip.y + clip.height;
		g2d.setFont(smallFont);
		FontMetrics fm = g2d.getFontMetrics();
		Composite base = g2d.getComposite();
		float baseAlpha = base instanceof AlphaComposite ? ((AlphaComposite) base).getAlpha() : 1f;

		for (int idx = 0; idx < visibleEntries.size(); idx++) {
			File f = visibleEntries.get(idx);
			int col = idx % cols;
			int row = idx / cols;
			Rectangle tile = new Rectangle(startX + col * (GRID_TILE_W + GRID_GAP), top + row * (GRID_TILE_H + GRID_GAP),
					GRID_TILE_W, GRID_TILE_H);
			if (tile.y + tile.height < clip.y || tile.y > contentBottom)
				continue;
			float alpha = entryAlpha(now, idx);
			if (alpha < 1f)
				g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, baseAlpha * alpha));

			boolean hovered = Objects.equals(f, hoveredEntry) || (multiple && f.equals(keyboardFocus));
			boolean sel = isHighlighted(f);
			if (sel) {
				g2d.setColor(withAlpha(ACCENT, 0.18f));
				g2d.fill(round(tile, 28));
				g2d.setColor(withAlpha(ACCENT, 0.55f));
				g2d.setStroke(new BasicStroke(1f));
				g2d.draw(roundInset(tile, 28));
			} else if (hovered) {
				g2d.setColor(SURFACE_HOVER);
				g2d.fill(round(tile, 28));
			}

			Rectangle thumbRect = new Rectangle(tile.x + (tile.width - THUMB_W) / 2, tile.y + 10, THUMB_W, THUMB_H);
			drawThumbnail(g2d, f, thumbRect, now);

			g2d.setFont(smallFont);
			g2d.setColor(TEXT);
			String name = ellipsize(fm, f.getName(), tile.width - 16);
			g2d.drawString(name, tile.x + (tile.width - fm.stringWidth(name)) / 2, tile.y + THUMB_H + 30);
			g2d.setFont(tinyFont);
			FontMetrics tm = g2d.getFontMetrics();
			String meta = f.isDirectory() ? "Folder" : humanSize(safeLen(f));
			g2d.setColor(DIM);
			g2d.drawString(meta, tile.x + (tile.width - tm.stringWidth(meta)) / 2, tile.y + THUMB_H + 45);

			if (alpha < 1f)
				g2d.setComposite(base);
		}
	}

	private void drawThumbnail(Graphics2D g2d, File f, Rectangle r, long now) {
		if (f.isDirectory()) {
			paintIcon(g2d, FontAwesome.FOLDER, 58, mix(ACCENT, Color.white, 0.08f), r.x + r.width / 2f,
					r.y + r.height / 2f + 2);
			return;
		}

		String path = f.getAbsolutePath();
		BufferedImage img = null;
		boolean previewable = isVideo(path) || isImage(path);

		// video
		if (isVideo(path)) {
			img = videoThumbs.get(path);
			if (img == null && thumbsLoading.add(path)) {
				thumbExecutor.submit(() -> {
					try {
						BufferedImage frame = FFmpegUtil.getFirstFrame(path);
						if (frame != null) {
							videoThumbs.put(path, scaleImage(frame, r.width, r.height));
						}
					} catch (Throwable ignore) {
					} finally {
						thumbsLoading.remove(path);
					}
				});
			}
		} else if (isImage(path)) {
			img = imageThumbs.get(path);
			if (img == null && thumbsLoading.add(path)) {
				thumbExecutor.submit(() -> {
					try {
						BufferedImage raw = ImageIO.read(f); // loads first frame for GIFs
						if (raw != null) {
							imageThumbs.put(path, scaleImage(raw, r.width, r.height));
						}
					} catch (Throwable ignore) {
					} finally {
						thumbsLoading.remove(path);
					}
				});
			}
		}

		if (img != null) {
			Shape oldClip = g2d.getClip();
			g2d.clip(round(r, 16));
			drawImageFit(g2d, img, r.x, r.y, r.width, r.height);
			g2d.setClip(oldClip);
			if (isVideo(path)) {
				drawBadge(g2d, "VIDEO", r.x + 6, r.y + r.height - 20, TYPE_VIDEO);
			}
			return;
		}
		if (previewable && thumbsLoading.contains(path)) {
			// Loading shimmer
			float pulse = 0.5f + 0.5f * (float) Math.sin(now / 1e9 * Math.PI * 2 / 1.1);
			g2d.setColor(new Color(255, 255, 255, Math.round(8 + 10 * pulse)));
			g2d.fill(round(r, 16));
		}
		paintIcon(g2d, glyphFor(f), 40, colorFor(f), r.x + r.width / 2f, r.y + r.height / 2f - 6);
		String ext = fileExt(f.getName()).toUpperCase(Locale.ROOT);
		if (!ext.isEmpty() && ext.length() <= 6) {
			g2d.setFont(tinyFont);
			int w = g2d.getFontMetrics().stringWidth(ext) + 12;
			drawBadge(g2d, ext, r.x + (r.width - w) / 2, r.y + r.height - 22, colorFor(f));
		}
	}

	private void drawBadge(Graphics2D g2d, String text, int x, int y, Color color) {
		g2d.setFont(tinyFont);
		FontMetrics fm = g2d.getFontMetrics();
		int w = fm.stringWidth(text) + 12;
		int h = 16;
		g2d.setColor(new Color(0, 0, 0, 170));
		g2d.fill(new RoundRectangle2D.Float(x, y, w, h, h, h));
		g2d.setColor(withAlpha(color, 0.22f));
		g2d.fill(new RoundRectangle2D.Float(x, y, w, h, h, h));
		g2d.setColor(mix(color, Color.white, 0.25f));
		g2d.drawString(text, x + 6, y + h / 2 + (fm.getAscent() - fm.getDescent()) / 2);
	}

	private FontAwesome glyphFor(File f) {
		if (f.isDirectory())
			return FontAwesome.FOLDER;
		String e = fileExt(f.getName()).toLowerCase(Locale.ROOT);
		if (isImage(f.getName()))
			return FontAwesome.FILE_IMAGE_O;
		if (isVideo(f.getName()))
			return FontAwesome.FILE_VIDEO_O;
		switch (e) {
		case "neu":
			return FontAwesome.SITEMAP;
		case "mp3": case "wav": case "flac": case "ogg": case "m4a": case "aac":
			return FontAwesome.FILE_AUDIO_O;
		case "zip": case "jar": case "tar": case "gz": case "7z": case "rar":
			return FontAwesome.FILE_ARCHIVE_O;
		case "pdf":
			return FontAwesome.FILE_PDF_O;
		case "java": case "js": case "ts": case "py": case "json": case "xml": case "html": case "css": case "c":
		case "cpp": case "h": case "groovy": case "sh": case "kt": case "rs": case "go": case "yaml": case "yml":
			return FontAwesome.FILE_CODE_O;
		case "txt": case "md": case "csv": case "log": case "rtf":
			return FontAwesome.FILE_TEXT_O;
		default:
			return FontAwesome.FILE_O;
		}
	}

	private Color colorFor(File f) {
		if (f.isDirectory())
			return ACCENT;
		FontAwesome glyph = glyphFor(f);
		if (glyph == FontAwesome.SITEMAP)
			return ACCENT;
		if (glyph == FontAwesome.FILE_IMAGE_O)
			return TYPE_IMAGE;
		if (glyph == FontAwesome.FILE_VIDEO_O)
			return TYPE_VIDEO;
		if (glyph == FontAwesome.FILE_AUDIO_O)
			return TYPE_AUDIO;
		if (glyph == FontAwesome.FILE_ARCHIVE_O)
			return TYPE_ARCHIVE;
		if (glyph == FontAwesome.FILE_PDF_O)
			return TYPE_PDF;
		if (glyph == FontAwesome.FILE_CODE_O)
			return TYPE_CODE;
		return MUTED;
	}

	private void drawFooter(Graphics2D g2d, int top) {
		int x = PADDING;
		int w = width - PADDING * 2;
		footerBox = new Rectangle(x, top, w, FOOTER_H);
		int cy = top + FOOTER_H / 2;
		int controlY = cy - CONTROL_H / 2;

		int actionWidth = Math.min(116, Math.max(72, w / 6));
		int cancelWidth = Math.min(96, Math.max(64, w / 8));
		actionBtnRect = new Rectangle(x + w - actionWidth, controlY, actionWidth, CONTROL_H);
		cancelBtnRect = new Rectangle(actionBtnRect.x - 8 - cancelWidth, controlY, cancelWidth, CONTROL_H);

		boolean cancelHovered = isHoveredButton(cancelBtnRect);
		if (cancelHovered) {
			g2d.setColor(HOVER);
			g2d.fill(round(cancelBtnRect, 18));
		}
		g2d.setFont(buttonFont);
		g2d.setColor(cancelHovered ? TEXT : MUTED);
		drawCentered(g2d, "Cancel", cancelBtnRect);

		// Primary action: filled accent, dimmed until there's something to act on
		boolean ready = actionReady();
		boolean actionHovered = ready && isHoveredButton(actionBtnRect);
		g2d.setColor(ready ? (actionHovered ? mix(ACCENT, Color.white, 0.14f) : ACCENT) : withAlpha(ACCENT, 0.32f));
		g2d.fill(round(actionBtnRect, 18));
		g2d.setColor(ready ? Color.white : MUTED);
		drawCentered(g2d, displayActionLabel(), actionBtnRect);

		int controlsLeft = cancelBtnRect.x - 14;
		typeButton = null;
		if (fileNameInputVisible) {
			String label = "save".equalsIgnoreCase(actionLabel) ? "Save as" : directoriesOnly ? "Folder" : "Name";
			g2d.setFont(labelFont);
			FontMetrics fm = g2d.getFontMetrics();
			g2d.setColor(MUTED);
			g2d.drawString(label, x + 2, cy + (fm.getAscent() - fm.getDescent()) / 2);
			int nameX = x + fm.stringWidth(label) + 14;
			String filter = extensionFilterSet != null && !directoriesOnly ? extensionSummary() : "";
			if (!fileTypes.isEmpty())
				filter = fileTypes.get(fileTypeIndex).label() + "  ›";
			int filterWidth = 0;
			if (!filter.isEmpty()) {
				g2d.setFont(fileTypes.isEmpty() ? smallFont : labelFont);
				filterWidth = g2d.getFontMetrics().stringWidth(filter) + 18;
			}
			if (controlsLeft - nameX - filterWidth < 80) {
				filterWidth = 0;
				filter = "";
			}
			nameInputBox = new Rectangle(nameX, controlY, Math.max(60, controlsLeft - nameX - filterWidth), CONTROL_H);
			drawTextBox(g2d, nameInputBox, fileNameText, focusFileName,
					directoriesOnly ? "Folder name" : "File name", TextField.FILE_NAME, null);
			if (!fileTypes.isEmpty() && filterWidth > 0) {
				typeButton = new Rectangle(controlsLeft - filterWidth + 4, controlY, filterWidth - 4, CONTROL_H);
				drawTextButton(g2d, typeButton, filter);
			} else if (!filter.isEmpty()) {
				g2d.setFont(smallFont);
				FontMetrics sm = g2d.getFontMetrics();
				g2d.setColor(DIM);
				g2d.drawString(filter, nameInputBox.x + nameInputBox.width + 10,
						cy + (sm.getAscent() - sm.getDescent()) / 2);
			}
		} else {
			nameInputBox = null;
			// Status: what's selected, or how much is here
			g2d.setFont(smallFont);
			FontMetrics fm = g2d.getFontMetrics();
			String status;
			File selected = getSelectedFile();
			if (multiple) {
				status = picked.isEmpty() ? "Click to select items" : picked.size() + " selected";
				g2d.setColor(picked.isEmpty() ? MUTED : TEXT);
			} else if (selected != null && selected.exists()) {
				status = selected.getName() + (selected.isDirectory() ? "" : "  -  " + humanSize(safeLen(selected)));
				g2d.setColor(TEXT);
			} else {
				int n = visibleEntries.size();
				status = n + (n == 1 ? " item" : " items");
				g2d.setColor(DIM);
			}
			g2d.drawString(ellipsize(fm, status, controlsLeft - x), x + 2, cy + (fm.getAscent() - fm.getDescent()) / 2);
		}
	}

	private String displayActionLabel() {
		String label = actionLabel == null || actionLabel.isBlank() ? "Select" : actionLabel.trim();
		return Character.toUpperCase(label.charAt(0)) + label.substring(1);
	}

	/** Whether the action button would do something right now. */
	private boolean actionReady() {
		if (multiple)
			return !picked.isEmpty();
		if (directoriesOnly)
			return true;
		File f = getSelectedFile();
		return f != null && (!existingOnly || f.isDirectory() || (f.isFile() && passesExtensionFilter(f)));
	}

	private void drawCentered(Graphics2D g2d, String text, Rectangle r) {
		FontMetrics fm = g2d.getFontMetrics();
		int tx = r.x + (r.width - fm.stringWidth(text)) / 2;
		int ty = r.y + (r.height + fm.getAscent() - fm.getDescent()) / 2;
		g2d.drawString(text, tx, ty);
	}

	private static RoundRectangle2D.Float round(Rectangle r, float arc) {
		return new RoundRectangle2D.Float(r.x, r.y, r.width, r.height, arc, arc);
	}

	private static RoundRectangle2D.Float roundInset(Rectangle r, float arc) {
		return new RoundRectangle2D.Float(r.x + 0.5f, r.y + 0.5f, r.width - 1, r.height - 1, arc, arc);
	}

	private static Color withAlpha(Color color, float alpha) {
		return new Color(color.getRed(), color.getGreen(), color.getBlue(),
				Math.round(Math.max(0f, Math.min(1f, alpha)) * color.getAlpha()));
	}

	private static Color mix(Color a, Color b, float t) {
		return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
				Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
				Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
	}

	// Interaction
	private static boolean hit(Rectangle r, int x, int y) {
		return r != null && r.contains(x, y);
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isInputEligible() || !isHovered() || button != ButtonType.LEFT)
			return;
		Vector2D p = mouse.sub(bounds.position);
		int px = (int) p.x;
		int py = (int) p.y;

		// Track drag start position
		dragStartX = px;
		dragStartY = py;
		draggedFile = null;
		isDragging = false;

		// Toolbar
		if (hit(typeButton, px, py)) {
			fileTypeIndex = (fileTypeIndex + 1) % fileTypes.size();
			clearFileNameInput();
			setExtensions(fileTypes.get(fileTypeIndex).extensions());
			return;
		}
		if (hit(backBtn, px, py)) {
			goBack();
			return;
		}
		if (hit(forwardBtn, px, py)) {
			goForward();
			return;
		}
		if (hit(upBtn, px, py)) {
			goUp();
			return;
		}
		if (hit(gridBtn, px, py)) {
			viewMode = ViewMode.GRID;
			return;
		}
		if (hit(listBtn, px, py)) {
			viewMode = ViewMode.LIST;
			return;
		}
		if (hit(sortBtn, px, py)) {
			cycleSort();
			return;
		}
		if (hit(sortDirBtn, px, py)) {
			sortAscending = !sortAscending;
			refreshEntries();
			return;
		}
		if (hit(hiddenBtn, px, py)) {
			showHidden = !showHidden;
			refreshEntries();
			return;
		}
		if (hit(searchClearBtn, px, py)) {
			resetTextField(TextField.SEARCH, "");
			onTextChanged(TextField.SEARCH);
			setFocusedTextField(TextField.SEARCH);
			return;
		}
		for (int i = 0; i < crumbRects.size(); i++) {
			if (crumbRects.get(i).contains(px, py)) {
				setDirectory(crumbDirs.get(i));
				return;
			}
		}
		for (int i = 0; i < placeRects.size(); i++) {
			if (placeRects.get(i).contains(px, py)) {
				setDirectory(placeDirs.get(i));
				return;
			}
		}
		if (hit(nameColumnBtn, px, py)) {
			sortBy(SortKey.NAME);
			return;
		}
		if (hit(sizeColumnBtn, px, py)) {
			sortBy(SortKey.SIZE);
			return;
		}
		if (hit(dateColumnBtn, px, py)) {
			sortBy(SortKey.DATE);
			return;
		}

		TextField clickedTextField = textFieldAt(p);
		if (clickedTextField == TextField.PATH && !focusPath) {
			// Breadcrumbs become an editable path, fully selected so typing replaces it
			resetTextField(TextField.PATH, currentDirectory.getAbsolutePath());
			setFocusedTextField(TextField.PATH);
			selectAll(TextField.PATH);
			return;
		}
		// Clicking around the dialog keeps typing going to the name field
		setFocusedTextField(clickedTextField != null ? clickedTextField
				: fileNameInputVisible ? TextField.FILE_NAME : null);
		if (clickedTextField != null) {
			beginTextSelection(clickedTextField, p);
		}

		// Click inside content: remember the file for a potential native drag
		if (contentRect != null && contentRect.contains(px, py)) {
			File clickedFile = fileAtPoint(p);
			if (clickedFile != null) {
				draggedFile = clickedFile;
			}
		}

		// Footer buttons
		if (hit(cancelBtnRect, px, py)) {
			cancelSelection();
			return;
		}
		if (hit(actionBtnRect, px, py)) {
			confirmCurrentSelection();
			return;
		}
	}

	private void sortBy(SortKey key) {
		if (sortKey == key) {
			sortAscending = !sortAscending;
		} else {
			sortKey = key;
			// Names read best A-Z; sizes and dates biggest/newest first
			sortAscending = key == SortKey.NAME || key == SortKey.TYPE;
		}
		refreshEntries();
	}

	private void selectOrOpen(File f) {
		keyboardFocus = null;
		if (f.isDirectory()) {
			if (directoriesOnly) {
				selectedFile = f;
				resetTextField(TextField.FILE_NAME, f.getName());
			} else {
				// In files-only mode, do not navigate into directories
				if (!filesOnly) {
					setDirectory(f);
				}
			}
		} else {
			if (directoriesOnly) {
				return;
			} else {
				selectedFile = f;
				resetTextField(TextField.FILE_NAME, f.getName());
			}
		}
	}

	private void confirmSelection(File f) {
		selectedFile = f;
		resetTextField(TextField.FILE_NAME, f.getName());
		selectionConfirmed = true;
		if (fileCallback != null) {
			try {
				fileCallback.onFileSelected(f.getAbsolutePath());
			} catch (Throwable ignore) {
			}
		}
		if (callback != null) {
			try {
				callback.act(actionLabel);
			} catch (Throwable ignore) {
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT)
			return;
		Vector2D p = mouse.sub(bounds.position);
		if (draggingTextField != null) {
			if (isInputEligible()) {
				updateTextSelection(draggingTextField, p);
				TextEditState state = editState(draggingTextField);
				if (state.selectionStart == state.selectionEnd)
					clearSelection(state);
			}
			draggingTextField = null;
			return;
		}
		if (!isInputEligible() || !isHovered())
			return;

		dragStartX = (int) p.x;
		dragStartY = (int) p.y;
		draggedFile = null;
		isDragging = false;

		// Click inside content selects; a second click on the selection opens it
		if (contentRect != null && contentRect.contains((int) p.x, (int) p.y)) {
			File clickedFile = fileAtPoint(p);
			if (clickedFile != null) {
				if (multiple) {
					keyboardFocus = null;
					long now = System.nanoTime();
					if (clickedFile.isDirectory() && (!allowFolders ||
							(clickedFile.equals(lastFolder) && now - folderClickTime < 450_000_000L))) {
						setDirectory(clickedFile);
					} else {
						togglePick(clickedFile);
						lastFolder = clickedFile.isDirectory() ? clickedFile : null;
						folderClickTime = now;
					}
					return;
				}
				if (selectedFile != null && selectedFile.equals(clickedFile)) {
					if (directoriesOnly && clickedFile.isDirectory()) {
						setDirectory(clickedFile);
						return;
					}
					if (!directoriesOnly && !clickedFile.isDirectory()) {
						confirmSelection(clickedFile);
						return;
					}
				}
				selectOrOpen(clickedFile);
			}
		}
	}

	@Override
	public void mouseClicked(MouseEvent e) {
	}

	@Override
	public void mousePressed(MouseEvent e) {
	}

	@Override
	public void mouseReleased(MouseEvent e) {
		// Reset drag state if drag didn't start
		if (!isDragging) {
			draggedFile = null;
		}
	}

	@Override
	public void mouseEntered(MouseEvent e) {
	}

	@Override
	public void mouseExited(MouseEvent e) {
	}

	@Override
	public void mouseDragged(MouseEvent e) {
		if (draggingTextField != null && isInputEligible()) {
			Vector2D localMouse = getCamera().getWorldMouse().sub(bounds.position);
			updateTextSelection(draggingTextField, localMouse);
		}
	}

	@Override
	public void mouseMoved(MouseEvent e) {
		updateHoverState();
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (!isInputEligible() || !isHovered() || contentRect == null)
			return;
		Vector2D p = mouse.sub(bounds.position);
		if (contentRect.contains((int) p.x, (int) p.y)) {
			scrollOffset = Math.max(0, Math.min(maxScrollOffset, scrollOffset - amount * 48));
		}
	}

	@Override
	public void keyTyped(KeyEvent e) {
		if (!isInputEligible() || !isFocused() || e.isControlDown() || e.isMetaDown()) {
			return;
		}
		TextField field = focusedTextField();
		char character = e.getKeyChar();
		if (field != null && character != KeyEvent.CHAR_UNDEFINED && !Character.isISOControl(character)) {
			replaceSelection(field, String.valueOf(character));
			e.consume();
		}
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (!isInputEligible() || !isFocused()) {
			releaseFocus();
			return;
		}

		TextField field = focusedTextField();
		boolean shortcut = e.isControlDown() || e.isMetaDown();
		int code = e.getKeyCode();

		// Navigation shortcuts work whatever field has focus
		if ((shortcut || e.isAltDown()) && code == KeyEvent.VK_UP) {
			goUp();
			e.consume();
			return;
		}
		if ((e.isAltDown() && code == KeyEvent.VK_LEFT) || (shortcut && code == KeyEvent.VK_OPEN_BRACKET)) {
			goBack();
			e.consume();
			return;
		}
		if ((e.isAltDown() && code == KeyEvent.VK_RIGHT) || (shortcut && code == KeyEvent.VK_CLOSE_BRACKET)) {
			goForward();
			e.consume();
			return;
		}
		if (shortcut && code == KeyEvent.VK_F && searchBox != null) {
			setFocusedTextField(TextField.SEARCH);
			selectAll(TextField.SEARCH);
			e.consume();
			return;
		}
		if (shortcut && code == KeyEvent.VK_L && pathBox != null) {
			resetTextField(TextField.PATH, currentDirectory.getAbsolutePath());
			setFocusedTextField(TextField.PATH);
			selectAll(TextField.PATH);
			e.consume();
			return;
		}
		if (shortcut && e.isShiftDown() && code == KeyEvent.VK_PERIOD) {
			showHidden = !showHidden;
			refreshEntries();
			e.consume();
			return;
		}

		if (multiple && field == null && shortcut && code == KeyEvent.VK_A) {
			for (File f : visibleEntries)
				if (allowFolders || f.isFile())
					picked.add(f);
			e.consume();
			return;
		}
		if (multiple && field == null && code == KeyEvent.VK_SPACE && keyboardFocus != null) {
			if (allowFolders || keyboardFocus.isFile())
				togglePick(keyboardFocus);
			e.consume();
			return;
		}
		if (shortcut && field != null) {
			switch (code) {
			case KeyEvent.VK_A:
				selectAll(field);
				e.consume();
				return;
			case KeyEvent.VK_C:
				copySelection(field);
				e.consume();
				return;
			case KeyEvent.VK_X:
				cutSelection(field);
				e.consume();
				return;
			case KeyEvent.VK_V:
				pasteClipboard(field);
				e.consume();
				return;
			case KeyEvent.VK_Z:
				if (e.isShiftDown()) {
					redo(field);
				} else {
					undo(field);
				}
				e.consume();
				return;
			case KeyEvent.VK_Y:
				redo(field);
				e.consume();
				return;
			default:
				break;
			}
			// Do not turn unhandled Command/Ctrl shortcuts into text input.
			e.consume();
			return;
		}

		switch (code) {
		case KeyEvent.VK_ESCAPE:
			if (field == TextField.PATH) {
				// Back out of editing the path without leaving the dialog
				resetTextField(TextField.PATH, currentDirectory.getAbsolutePath());
				setFocusedTextField(fileNameInputVisible ? TextField.FILE_NAME : null);
			} else if (field == TextField.SEARCH && !searchText.isEmpty()) {
				resetTextField(TextField.SEARCH, "");
				onTextChanged(TextField.SEARCH);
			} else {
				cancelSelection();
			}
			break;
		case KeyEvent.VK_ENTER:
			if (field == TextField.PATH) {
				applyPathText();
				setFocusedTextField(fileNameInputVisible ? TextField.FILE_NAME : null);
			} else if (keyboardFocus != null && keyboardFocus.isDirectory() && !directoriesOnly && !filesOnly) {
				setDirectory(keyboardFocus);
			} else {
				confirmCurrentSelection();
			}
			break;
		case KeyEvent.VK_BACK_SPACE:
			if (field != null)
				deleteBackward(field);
			else
				goUp();
			break;
		case KeyEvent.VK_DELETE:
			if (field != null)
				deleteForward(field);
			break;
		case KeyEvent.VK_LEFT:
			if (field != null)
				moveCursor(field, -1, e.isShiftDown());
			else if (viewMode == ViewMode.GRID)
				moveKeyboardSelection(-1);
			break;
		case KeyEvent.VK_RIGHT:
			if (field != null)
				moveCursor(field, 1, e.isShiftDown());
			else if (viewMode == ViewMode.GRID)
				moveKeyboardSelection(1);
			break;
		case KeyEvent.VK_HOME:
			if (field != null)
				moveCursorTo(field, 0, e.isShiftDown());
			break;
		case KeyEvent.VK_END:
			if (field != null)
				moveCursorTo(field, getText(field).length(), e.isShiftDown());
			break;
		case KeyEvent.VK_TAB:
			focusNextTextField(e.isShiftDown());
			break;
		case KeyEvent.VK_UP:
			moveKeyboardSelection(-rowStride());
			break;
		case KeyEvent.VK_DOWN:
			moveKeyboardSelection(rowStride());
			break;
		case KeyEvent.VK_PAGE_UP:
			scrollOffset = Math.max(0, scrollOffset - (contentRect == null ? 300 : contentRect.height - 40));
			break;
		case KeyEvent.VK_PAGE_DOWN:
			scrollOffset = Math.min(maxScrollOffset,
					scrollOffset + (contentRect == null ? 300 : contentRect.height - 40));
			break;
		default:
			break;
		}
		e.consume();
	}

	private int rowStride() {
		if (viewMode == ViewMode.LIST || contentRect == null)
			return 1;
		return gridColumns(contentClip());
	}

	/** Arrow-key selection: files fill the name field, folders open with Enter. */
	private void moveKeyboardSelection(int delta) {
		if (visibleEntries.isEmpty())
			return;
		File anchor = keyboardFocus != null ? keyboardFocus : selectedFile;
		int index = anchor == null ? -1 : visibleEntries.indexOf(anchor);
		int next = index < 0 ? (delta < 0 ? visibleEntries.size() - 1 : 0)
				: Math.max(0, Math.min(visibleEntries.size() - 1, index + delta));
		File f = visibleEntries.get(next);
		keyboardFocus = f;
		if (!f.isDirectory() || directoriesOnly) {
			selectedFile = f;
			resetTextField(TextField.FILE_NAME, f.getName());
		}
		ensureVisible(next);
	}

	private void ensureVisible(int index) {
		if (contentRect == null)
			return;
		Rectangle clip = contentClip();
		int top;
		int bottom;
		int viewHeight;
		if (viewMode == ViewMode.LIST) {
			top = index * ROW_H;
			bottom = top + ROW_H + 8;
			viewHeight = clip.height - listHeaderHeight();
		} else {
			int row = index / gridColumns(clip);
			top = row * (GRID_TILE_H + GRID_GAP);
			bottom = top + GRID_TILE_H + 20;
			viewHeight = clip.height;
		}
		if (top < scrollOffset)
			scrollOffset = top;
		else if (bottom > scrollOffset + viewHeight)
			scrollOffset = bottom - viewHeight;
		// Clamped against the real content height on the next frame
		scrollOffset = Math.max(0, scrollOffset);
	}

	@Override
	public void keyReleased(KeyEvent e) {
	}

	@Override
	public void think(Float delta) {
		if (!isInputEligible()) {
			draggingTextField = null;
			releaseFocus();
			clearHoverState();
		} else {
			updateHoverState();
		}
		if (directoryDirty) {
			directoryDirty = false;
			try {
				refreshEntries();
			} catch (Throwable ignore) {
			}
		}
	}

	private void updateHoverState() {
		if (!isInputEligible() || !isHovered() || getCamera() == null) {
			clearHoverState();
			return;
		}

		Vector2D point = getCamera().getWorldMouse().sub(bounds.position);
		int px = (int) point.x;
		int py = (int) point.y;
		hoveredCrumb = -1;
		for (int i = 0; i < crumbRects.size(); i++) {
			if (crumbRects.get(i).contains(px, py))
				hoveredCrumb = i;
		}
		hoveredPlace = -1;
		for (int i = 0; i < placeRects.size(); i++) {
			if (placeRects.get(i).contains(px, py))
				hoveredPlace = i;
		}
		hoveredTextField = textFieldAt(point);
		hoveredButtonRect = buttonAt(point);
		hoveredEntry = hoveredTextField == null && hoveredButtonRect == null ? fileAtPoint(point) : null;
		if (hoveredCrumb >= 0 || hoveredPlace >= 0) {
			hoverCursor = graphicsPanel.getHand();
		} else if (hoveredTextField != null && hoveredButtonRect == null) {
			hoverCursor = TEXT_CURSOR;
		} else if (hoveredButtonRect != null || hoveredEntry != null) {
			hoverCursor = graphicsPanel.getHand();
		} else {
			hoverCursor = DEFAULT_CURSOR;
		}
	}

	private void clearHoverState() {
		hoveredTextField = null;
		hoveredButtonRect = null;
		hoveredEntry = null;
		hoveredCrumb = -1;
		hoveredPlace = -1;
		hoverCursor = DEFAULT_CURSOR;
	}

	private Rectangle buttonAt(Vector2D point) {
		int x = (int) point.x;
		int y = (int) point.y;
		Rectangle[] buttons = { backBtn, forwardBtn, upBtn, gridBtn, listBtn, sortDirBtn, sortBtn, hiddenBtn,
				searchClearBtn, nameColumnBtn, sizeColumnBtn, dateColumnBtn, cancelBtnRect, actionBtnRect };
		for (Rectangle button : buttons) {
			if (button != null && button.contains(x, y))
				return button;
		}
		return null;
	}

	private boolean isHoveredButton(Rectangle button) {
		return button != null && hoveredButtonRect != null && button.equals(hoveredButtonRect);
	}

	private File fileAtPoint(Vector2D point) {
		if (contentRect == null || !contentRect.contains((int) point.x, (int) point.y))
			return null;
		Rectangle clip = contentClip();
		int x = (int) point.x;
		int scroll = Math.round(scrollAnim);
		int index;
		if (viewMode == ViewMode.LIST) {
			int rowsTop = clip.y + listHeaderHeight() + 4;
			if ((int) point.y < clip.y + listHeaderHeight())
				return null;
			int offset = (int) point.y - rowsTop + scroll;
			if (offset < 0)
				return null;
			index = offset / ROW_H;
		} else {
			int columns = gridColumns(clip);
			int startX = gridStartX(clip, columns);
			int relativeX = x - startX;
			int relativeY = (int) point.y + scroll - (clip.y + 10);
			if (relativeX < 0 || relativeY < 0)
				return null;
			int column = relativeX / (GRID_TILE_W + GRID_GAP);
			int row = relativeY / (GRID_TILE_H + GRID_GAP);
			if (column >= columns || relativeX % (GRID_TILE_W + GRID_GAP) >= GRID_TILE_W
					|| relativeY % (GRID_TILE_H + GRID_GAP) >= GRID_TILE_H) {
				return null;
			}
			index = row * columns + column;
		}
		return index >= 0 && index < visibleEntries.size() ? visibleEntries.get(index) : null;
	}

	/** "Today 14:03", "Yesterday 09:12", "Mar 4" this year, "Mar 4, 2024" before. */
	private String friendlyDate(long ms) {
		Calendar then = Calendar.getInstance();
		then.setTimeInMillis(ms);
		Calendar now = Calendar.getInstance();
		if (then.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
			int days = now.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR);
			if (days == 0)
				return "Today " + new SimpleDateFormat("HH:mm").format(new Date(ms));
			if (days == 1)
				return "Yesterday " + new SimpleDateFormat("HH:mm").format(new Date(ms));
			return new SimpleDateFormat("MMM d", Locale.ENGLISH).format(new Date(ms));
		}
		return new SimpleDateFormat("MMM d, yyyy", Locale.ENGLISH).format(new Date(ms));
	}

	// Text editing helpers
	private void initializeTextEditing() {
		for (TextField field : TextField.values()) {
			textEditStates.put(field, new TextEditState());
		}
		resetTextField(TextField.PATH, pathText);
		resetTextField(TextField.SEARCH, searchText);
		resetTextField(TextField.FILE_NAME, fileNameText);
	}

	private TextEditState editState(TextField field) {
		return textEditStates.computeIfAbsent(field, ignored -> new TextEditState());
	}

	private String getText(TextField field) {
		switch (field) {
		case PATH:
			return pathText;
		case SEARCH:
			return searchText;
		case FILE_NAME:
			return fileNameText;
		default:
			return "";
		}
	}

	private void assignText(TextField field, String text) {
		String value = text == null ? "" : text;
		switch (field) {
		case PATH:
			pathText = value;
			break;
		case SEARCH:
			searchText = value;
			break;
		case FILE_NAME:
			fileNameText = value;
			break;
		default:
			break;
		}
	}

	private void resetTextField(TextField field, String text) {
		assignText(field, text);
		TextEditState state = editState(field);
		state.cursor = getText(field).length();
		state.selectionStart = -1;
		state.selectionEnd = -1;
		state.viewOffset = 0;
		state.history.clear();
		state.history.add(new TextSnapshot(getText(field), state.cursor, -1, -1));
		state.historyIndex = 0;
	}

	private void clampEditState(TextEditState state, String text) {
		int length = text == null ? 0 : text.length();
		state.cursor = Math.max(0, Math.min(state.cursor, length));
		if (state.selectionStart < 0 || state.selectionEnd < 0) {
			state.selectionStart = -1;
			state.selectionEnd = -1;
		} else {
			state.selectionStart = Math.max(0, Math.min(state.selectionStart, length));
			state.selectionEnd = Math.max(0, Math.min(state.selectionEnd, length));
		}
	}

	private TextField focusedTextField() {
		if (focusPath)
			return TextField.PATH;
		if (focusSearch)
			return TextField.SEARCH;
		if (focusFileName && fileNameInputVisible)
			return TextField.FILE_NAME;
		return null;
	}

	private void setFocusedTextField(TextField field) {
		focusPath = field == TextField.PATH;
		focusSearch = field == TextField.SEARCH;
		focusFileName = fileNameInputVisible && field == TextField.FILE_NAME;
		if (field != null) {
			TextEditState state = editState(field);
			clampEditState(state, getText(field));
		}
	}

	private TextField textFieldAt(Vector2D point) {
		int x = (int) point.x;
		int y = (int) point.y;
		if (pathBox != null && pathBox.contains(x, y))
			return TextField.PATH;
		if (searchBox != null && searchBox.contains(x, y))
			return TextField.SEARCH;
		if (fileNameInputVisible && nameInputBox != null && nameInputBox.contains(x, y))
			return TextField.FILE_NAME;
		return null;
	}

	private Rectangle boxFor(TextField field) {
		switch (field) {
		case PATH:
			return pathBox;
		case SEARCH:
			return searchBox;
		case FILE_NAME:
			return nameInputBox;
		default:
			return null;
		}
	}

	private void beginTextSelection(TextField field, Vector2D point) {
		TextEditState state = editState(field);
		state.cursor = cursorAtPoint(field, point);
		state.selectionStart = state.cursor;
		state.selectionEnd = state.cursor;
		draggingTextField = field;
	}

	private void updateTextSelection(TextField field, Vector2D point) {
		TextEditState state = editState(field);
		state.cursor = cursorAtPoint(field, point);
		state.selectionEnd = state.cursor;
	}

	private int cursorAtPoint(TextField field, Vector2D point) {
		Rectangle box = boxFor(field);
		String text = getText(field);
		if (box == null || text.isEmpty())
			return 0;

		FontMetrics metrics = graphicsPanel.getFontMetrics(inputFont());
		int targetX = (int) point.x - box.x - textInset(field) + editState(field).viewOffset;
		if (targetX <= 0)
			return 0;
		for (int i = 0; i < text.length(); i++) {
			int left = metrics.stringWidth(text.substring(0, i));
			int right = metrics.stringWidth(text.substring(0, i + 1));
			if (targetX < left + (right - left) / 2)
				return i;
		}
		return text.length();
	}

	private void selectAll(TextField field) {
		TextEditState state = editState(field);
		state.selectionStart = 0;
		state.selectionEnd = getText(field).length();
		state.cursor = state.selectionEnd;
	}

	private void clearSelection(TextEditState state) {
		state.selectionStart = -1;
		state.selectionEnd = -1;
	}

	private void replaceSelection(TextField field, String replacement) {
		TextEditState state = editState(field);
		String text = getText(field);
		clampEditState(state, text);
		updateCurrentHistorySnapshot(field);

		int start = state.hasSelection() ? Math.min(state.selectionStart, state.selectionEnd) : state.cursor;
		int end = state.hasSelection() ? Math.max(state.selectionStart, state.selectionEnd) : state.cursor;
		String inserted = replacement == null ? "" : replacement;
		if (start == end && inserted.isEmpty())
			return;

		assignText(field, text.substring(0, start) + inserted + text.substring(end));
		state.cursor = start + inserted.length();
		clearSelection(state);
		onTextChanged(field);
		recordHistory(field);
	}

	private void deleteBackward(TextField field) {
		TextEditState state = editState(field);
		if (state.hasSelection()) {
			replaceSelection(field, "");
		} else if (state.cursor > 0) {
			state.selectionStart = state.cursor - 1;
			state.selectionEnd = state.cursor;
			replaceSelection(field, "");
		}
	}

	private void deleteForward(TextField field) {
		TextEditState state = editState(field);
		if (state.hasSelection()) {
			replaceSelection(field, "");
		} else if (state.cursor < getText(field).length()) {
			state.selectionStart = state.cursor;
			state.selectionEnd = state.cursor + 1;
			replaceSelection(field, "");
		}
	}

	private void moveCursor(TextField field, int direction, boolean extendSelection) {
		TextEditState state = editState(field);
		if (!extendSelection && state.hasSelection()) {
			state.cursor = direction < 0 ? Math.min(state.selectionStart, state.selectionEnd)
					: Math.max(state.selectionStart, state.selectionEnd);
			clearSelection(state);
			return;
		}
		moveCursorTo(field, state.cursor + direction, extendSelection);
	}

	private void moveCursorTo(TextField field, int position, boolean extendSelection) {
		TextEditState state = editState(field);
		int target = Math.max(0, Math.min(position, getText(field).length()));
		if (extendSelection) {
			if (state.selectionStart < 0)
				state.selectionStart = state.cursor;
			state.cursor = target;
			state.selectionEnd = target;
		} else {
			state.cursor = target;
			clearSelection(state);
		}
	}

	private void focusNextTextField(boolean backwards) {
		List<TextField> fields = new ArrayList<>();
		if (pathBox != null)
			fields.add(TextField.PATH);
		if (searchBox != null)
			fields.add(TextField.SEARCH);
		if (fileNameInputVisible && nameInputBox != null)
			fields.add(TextField.FILE_NAME);
		if (fields.isEmpty()) {
			setFocusedTextField(null);
			return;
		}
		int index = fields.indexOf(focusedTextField());
		int direction = backwards ? -1 : 1;
		int next = index < 0 ? (backwards ? fields.size() - 1 : 0)
				: Math.floorMod(index + direction, fields.size());
		setFocusedTextField(fields.get(next));
	}

	private void copySelection(TextField field) {
		TextEditState state = editState(field);
		if (!state.hasSelection())
			return;
		int start = Math.min(state.selectionStart, state.selectionEnd);
		int end = Math.max(state.selectionStart, state.selectionEnd);
		try {
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			clipboard.setContents(new StringSelection(getText(field).substring(start, end)), null);
		} catch (Throwable ignore) {
		}
	}

	private void cutSelection(TextField field) {
		if (!editState(field).hasSelection())
			return;
		copySelection(field);
		replaceSelection(field, "");
	}

	private void pasteClipboard(TextField field) {
		try {
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			if (!clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor))
				return;
			String pasted = String.valueOf(clipboard.getData(DataFlavor.stringFlavor));
			StringBuilder singleLine = new StringBuilder(pasted.length());
			for (int i = 0; i < pasted.length(); i++) {
				char character = pasted.charAt(i);
				if (!Character.isISOControl(character))
					singleLine.append(character);
			}
			replaceSelection(field, singleLine.toString());
		} catch (UnsupportedFlavorException | IOException | IllegalStateException ignore) {
		}
	}

	private void updateCurrentHistorySnapshot(TextField field) {
		TextEditState state = editState(field);
		if (state.historyIndex >= 0 && state.historyIndex < state.history.size()) {
			state.history.set(state.historyIndex, new TextSnapshot(getText(field), state.cursor,
					state.selectionStart, state.selectionEnd));
		}
	}

	private void recordHistory(TextField field) {
		TextEditState state = editState(field);
		if (state.historyIndex < state.history.size() - 1) {
			state.history.subList(state.historyIndex + 1, state.history.size()).clear();
		}
		state.history.add(new TextSnapshot(getText(field), state.cursor, state.selectionStart, state.selectionEnd));
		state.historyIndex = state.history.size() - 1;
		if (state.history.size() > MAX_UNDO_HISTORY) {
			state.history.remove(0);
			state.historyIndex--;
		}
	}

	private void undo(TextField field) {
		TextEditState state = editState(field);
		if (state.historyIndex <= 0)
			return;
		state.historyIndex--;
		restoreHistory(field);
	}

	private void redo(TextField field) {
		TextEditState state = editState(field);
		if (state.historyIndex >= state.history.size() - 1)
			return;
		state.historyIndex++;
		restoreHistory(field);
	}

	private void restoreHistory(TextField field) {
		TextEditState state = editState(field);
		TextSnapshot snapshot = state.history.get(state.historyIndex);
		assignText(field, snapshot.text);
		state.cursor = snapshot.cursor;
		state.selectionStart = snapshot.selectionStart;
		state.selectionEnd = snapshot.selectionEnd;
		onTextChanged(field);
	}

	private void onTextChanged(TextField field) {
		if (field == TextField.SEARCH) {
			scrollOffset = 0;
			refreshEntries();
		} else if (field == TextField.FILE_NAME) {
			selectedFile = null;
			keyboardFocus = null;
		}
	}

	private void applyPathText() {
		File directory = new File(pathText.trim());
		if (directory.exists() && directory.isDirectory()) {
			setDirectory(directory);
		}
	}

	private void confirmCurrentSelection() {
		if (multiple) {
			picked.removeIf(f -> !f.exists() || !passesExtensionFilter(f));
			if (!picked.isEmpty())
				confirmSelection(picked.iterator().next());
			return;
		}
		if (!actionReady())
			return;
		File file = getSelectedFile();
		if (directoriesOnly) {
			if (file == null)
				file = currentDirectory;
			if (file != null && file.isDirectory())
				confirmSelection(file);
		} else if (file != null && file.isDirectory()) {
			if (!filesOnly)
				setDirectory(file);
		} else if (file != null) {
			confirmSelection(file);
		}
	}

	private void cancelSelection() {
		selectionConfirmed = false;
		selectedFile = null;
		resetTextField(TextField.FILE_NAME, "");
		draggingTextField = null;
		releaseFocus();
		if (callback != null) {
			try {
				callback.act("cancel");
			} catch (Throwable ignore) {
			}
		} else {
			setVisible(false);
		}
	}

	private boolean isInputEligible() {
		if (!isEnabled() || !isEffectivelyVisible() || destroyed || graphicsPanel == null || getCamera() == null)
			return false;
		if (graphicsPanel.getWidth() <= 0 || graphicsPanel.getHeight() <= 0)
			return true;

		for (Display display = this; display != null; display = display.getTether()) {
			if (display.bounds == null || display.getCamera() == null)
				return false;
			float viewWidth = graphicsPanel.getWidth() / display.getCamera().zoom;
			float viewHeight = graphicsPanel.getHeight() / display.getCamera().zoom;
			float screenX = display.bounds.position.x - display.getCamera().x + viewWidth / 2;
			float screenY = display.bounds.position.y - display.getCamera().y + viewHeight / 2;
			if (screenX + display.bounds.size.x <= 0 || screenY + display.bounds.size.y <= 0
					|| screenX >= viewWidth || screenY >= viewHeight) {
				return false;
			}
		}
		return true;
	}

	private void releaseFocus() {
		if (Display.getFocused() == this) {
			Display.setFocused(null);
		} else {
			setFocusedTextField(null);
		}
	}

	private void refreshEntries() {
		visibleEntries.clear();
		File[] list = currentDirectory != null ? currentDirectory.listFiles() : null;
		if (list != null) {
			String q = searchText == null ? "" : searchText.toLowerCase(Locale.ROOT);
			for (File f : list) {
				if (!showHidden && f.isHidden())
					continue;
				if (!q.isEmpty() && !f.getName().toLowerCase(Locale.ROOT).contains(q))
					continue;
				// In files-only mode, do not list directories at all
				if (filesOnly && f.isDirectory())
					continue;
				if (directoriesOnly && !f.isDirectory())
					continue;
				if (!passesExtensionFilter(f))
					continue;
				visibleEntries.add(f);
			}
			Collections.sort(visibleEntries, buildComparator());
		}
		if (keyboardFocus != null && !visibleEntries.contains(keyboardFocus))
			keyboardFocus = null;
	}

	private void startWatchingDirectory(File dir) {
		stopWatchingDirectory();
		try {
			if (dir == null)
				return;
			watchedPath = dir.toPath();
			dirWatchService = watchedPath.getFileSystem().newWatchService();
			watchedPath.register(dirWatchService, java.nio.file.StandardWatchEventKinds.ENTRY_CREATE,
					java.nio.file.StandardWatchEventKinds.ENTRY_DELETE,
					java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY);

			dirWatchThread = new Thread(() -> {
				try {
					while (!Thread.currentThread().isInterrupted()) {
						java.nio.file.WatchKey key = dirWatchService.take();
						for (java.nio.file.WatchEvent<?> event : key.pollEvents()) {
							java.nio.file.WatchEvent.Kind<?> kind = event.kind();
							if (kind == java.nio.file.StandardWatchEventKinds.OVERFLOW)
								continue;
							directoryDirty = true;
						}
						key.reset();
					}
				} catch (InterruptedException ie) {
					// exit thread
				} catch (Throwable ignore) {
					// ignore
				}
			}, "NeoFileExplorer-DirWatch");
			dirWatchThread.setDaemon(true);
			dirWatchThread.start();
		} catch (Throwable ignore) {
			stopWatchingDirectory();
		}
	}

	private void stopWatchingDirectory() {
		try {
			if (dirWatchThread != null) {
				dirWatchThread.interrupt();
			}
		} catch (Throwable ignore) {
		}
		try {
			if (dirWatchService != null) {
				dirWatchService.close();
			}
		} catch (Throwable ignore) {
		}
		dirWatchThread = null;
		dirWatchService = null;
		watchedPath = null;
	}

	private boolean passesExtensionFilter(File f) {
		if (extensionFilterSet == null || extensionFilterSet.isEmpty())
			return true;
		if (f.isDirectory())
			return true;
		String ext = fileExt(f.getName()).toLowerCase(Locale.ROOT);
		if (ext.isEmpty())
			return false;
		return extensionFilterSet.contains(ext);
	}

	private Comparator<File> buildComparator() {
		return (a, b) -> {
			// Directories first
			if (a.isDirectory() && !b.isDirectory())
				return -1;
			if (!a.isDirectory() && b.isDirectory())
				return 1;
			int cmp = 0;
			switch (sortKey) {
			case NAME:
				cmp = a.getName().compareToIgnoreCase(b.getName());
				break;
			case SIZE:
				cmp = Long.compare(safeLen(a), safeLen(b));
				break;
			case DATE:
				cmp = Long.compare(a.lastModified(), b.lastModified());
				break;
			case TYPE:
				cmp = fileExt(a.getName()).compareToIgnoreCase(fileExt(b.getName()));
				break;
			}
			return sortAscending ? cmp : -cmp;
		};
	}

	/** Steps the sort key Name -> Date -> Size -> Type, each in its natural direction. */
	private void cycleSort() {
		switch (sortKey) {
		case NAME:
			sortKey = SortKey.DATE;
			break;
		case DATE:
			sortKey = SortKey.SIZE;
			break;
		case SIZE:
			sortKey = SortKey.TYPE;
			break;
		case TYPE:
			sortKey = SortKey.NAME;
			break;
		}
		sortAscending = sortKey == SortKey.NAME || sortKey == SortKey.TYPE;
		refreshEntries();
	}

	private long safeLen(File f) {
		try {
			return f.length();
		} catch (Throwable t) {
			return 0L;
		}
	}

	private String humanSize(long bytes) {
		if (bytes < 1024)
			return bytes + " B";
		if (bytes < 1024 * 1024)
			return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
		if (bytes < 1024 * 1024 * 1024)
			return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
		return String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024));
	}

	private String ellipsize(FontMetrics fm, String text, int maxWidth) {
		if (text == null)
			return "";
		if (fm.stringWidth(text) <= maxWidth)
			return text;
		String ell = "\u2026";
		int ellW = fm.stringWidth(ell);
		String s = text;
		while (!s.isEmpty() && fm.stringWidth(s) + ellW > maxWidth) {
			s = s.substring(0, s.length() - 1);
		}
		return s + ell;
	}

	private boolean isImage(String path) {
		String e = fileExt(path).toLowerCase(Locale.ROOT);
		return e.equals("png") || e.equals("jpg") || e.equals("jpeg") || e.equals("bmp") || e.equals("webp")
				|| e.equals("gif");
	}

	private boolean isVideo(String path) {
		String e = fileExt(path).toLowerCase(Locale.ROOT);
		return e.equals("mp4") || e.equals("mov") || e.equals("mkv") || e.equals("webm") || e.equals("avi");
	}

	private String fileExt(String path) {
		int i = path.lastIndexOf('.');
		return i >= 0 ? path.substring(i + 1) : "";
	}

	private BufferedImage scaleImage(BufferedImage src, int targetW, int targetH) {
		if (src == null || targetW <= 0 || targetH <= 0)
			return src;
		BufferedImage out = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		try {
			g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
					java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_SPEED);
			drawImageFit(g, src, 0, 0, targetW, targetH);
		} finally {
			g.dispose();
		}
		return out;
	}

	private void drawImageFit(Graphics2D g2d, BufferedImage src, int x, int y, int targetW, int targetH) {
		double srcRatio = (double) src.getWidth() / Math.max(1, src.getHeight());
		double dstRatio = (double) targetW / Math.max(1, targetH);
		int drawW, drawH, drawX, drawY;
		if (srcRatio > dstRatio) {
			drawW = targetW;
			drawH = (int) (targetW / srcRatio);
			drawX = x;
			drawY = y + (targetH - drawH) / 2;
		} else {
			drawH = targetH;
			drawW = (int) (targetH * srcRatio);
			drawX = x + (targetW - drawW) / 2;
			drawY = y;
		}
		g2d.drawImage(src, drawX, drawY, drawW, drawH, null);
	}

	@Override
	public void onFocus() {
		if (focusedTextField() == null)
			setFocusedTextField(fileNameInputVisible ? TextField.FILE_NAME : null);
	}

	@Override
	public void onBlur() {
		draggingTextField = null;
		setFocusedTextField(null);
	}

	@Override
	public void setVisible(boolean visible) {
		super.setVisible(visible);
		if (!visible)
			releaseFocus();
	}
	
	/**
	 * Transferable implementation for File objects to enable native drag-and-drop.
	 */
	private static class FileTransferable implements Transferable {
		private final File file;
		private final List<File> fileList;
		
		public FileTransferable(File file) {
			this.file = file;
			this.fileList = new ArrayList<>();
			this.fileList.add(file);
		}
		
		@Override
		public DataFlavor[] getTransferDataFlavors() {
			return new DataFlavor[] {
				DataFlavor.javaFileListFlavor
			};
		}
		
		@Override
		public boolean isDataFlavorSupported(DataFlavor flavor) {
			return DataFlavor.javaFileListFlavor.equals(flavor);
		}
		
		@Override
		public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException, IOException {
			if (!isDataFlavorSupported(flavor)) {
				throw new UnsupportedFlavorException(flavor);
			}
			return fileList;
		}
	}
}
