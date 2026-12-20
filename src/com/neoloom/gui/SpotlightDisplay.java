package com.neoloom.gui;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.prefs.Preferences;
import java.util.stream.Collectors;

import javax.swing.Icon;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * Standalone SpotlightDisplay with color-coded categories and a sleek dark
 * design. Provides a macOS Spotlight / Raycast-like command palette: animated
 * open and close, a gliding selection highlight, smooth scrolling, inline
 * autocomplete, match highlighting, fuzzy "did you mean" results and
 * suggestions drawn from the commands the user actually runs.
 */
public class SpotlightDisplay extends Display implements KeyListener {

	// Palette
	// OLED black: true #000 surfaces, separated only by hairlines
	private static final Color PANEL_COLOR = Color.black;
	private static final Color HAIRLINE = new Color(255, 255, 255, 34);
	private static final Color DIVIDER = new Color(255, 255, 255, 18);
	private static final Color SELECTION_COLOR = new Color(0x007ACC);
	private static final Color HOVER_COLOR = new Color(255, 255, 255, 12);
	private static final Color TEXT_COLOR = new Color(0xEDEDF0);
	private static final Color SUBTLE_TEXT_COLOR = new Color(0x8C8C96);
	private static final Color FAINT_TEXT_COLOR = new Color(0x62626C);
	private static final Color GHOST_TEXT_COLOR = new Color(0x55555E);
	private static final Color KEYCAP_FILL = new Color(255, 255, 255, 10);
	private static final Color KEYCAP_BORDER = new Color(255, 255, 255, 28);

	// Category colors with high contrast
	private static final Color NODES_COLOR = new Color(0x4FC3F7);
	private static final Color MODULES_COLOR = new Color(0x66BB6A);
	private static final Color MACROS_COLOR = new Color(0xFFA726);
	private static final Color AI_ACTIONS_COLOR = new Color(0xAB47BC);
	private static final Color SYSTEM_COLOR = new Color(0xFF7043);
	private static final Color FILES_COLOR = new Color(0x42A5F5);
	private static final Color RECENT_COLOR = new Color(0x78909C);
	private static final Color TOOLS_COLOR = new Color(0x26A69A);
	private static final Color LIBRARY_COLOR = NeuUI.LIBRARY;
	private static final Icon LIBRARY_ICON;
	private static final EnumMap<CommandOption.ActionCategory, Icon> CATEGORY_ICONS =
			new EnumMap<>(CommandOption.ActionCategory.class);

	private static final Icon SEARCH_ICON;
	private static final Icon EMPTY_ICON;
	private static final Icon RECENT_ICON;
	private static final Icon ARROW_UP_ICON;
	private static final Icon ARROW_DOWN_ICON;

	static {
		IconFontSwing.register(FontAwesome.getIconFont());
		CATEGORY_ICONS.put(CommandOption.ActionCategory.NODES,
				IconFontSwing.buildIcon(FontAwesome.BOLT, 18, NODES_COLOR));
		CATEGORY_ICONS.put(CommandOption.ActionCategory.MODULES,
				IconFontSwing.buildIcon(FontAwesome.CUBE, 18, MODULES_COLOR));
		CATEGORY_ICONS.put(CommandOption.ActionCategory.MACROS,
				IconFontSwing.buildIcon(FontAwesome.WRENCH, 18, MACROS_COLOR));
		CATEGORY_ICONS.put(CommandOption.ActionCategory.AI_ACTIONS,
				IconFontSwing.buildIcon(FontAwesome.MAGIC, 18, AI_ACTIONS_COLOR));
		CATEGORY_ICONS.put(CommandOption.ActionCategory.SYSTEM,
				IconFontSwing.buildIcon(FontAwesome.COG, 18, SYSTEM_COLOR));
		CATEGORY_ICONS.put(CommandOption.ActionCategory.FILES,
				IconFontSwing.buildIcon(FontAwesome.FILE_O, 18, FILES_COLOR));
		CATEGORY_ICONS.put(CommandOption.ActionCategory.RECENT,
				IconFontSwing.buildIcon(FontAwesome.HISTORY, 18, RECENT_COLOR));
		CATEGORY_ICONS.put(CommandOption.ActionCategory.TOOLS,
				IconFontSwing.buildIcon(FontAwesome.SLIDERS, 18, TOOLS_COLOR));
		LIBRARY_ICON = IconFontSwing.buildIcon(FontAwesome.BOOK, 18, LIBRARY_COLOR);
		SEARCH_ICON = IconFontSwing.buildIcon(FontAwesome.SEARCH, 17, SUBTLE_TEXT_COLOR);
		EMPTY_ICON = IconFontSwing.buildIcon(FontAwesome.SEARCH, 26, FAINT_TEXT_COLOR);
		RECENT_ICON = IconFontSwing.buildIcon(FontAwesome.HISTORY, 11, FAINT_TEXT_COLOR);
		ARROW_UP_ICON = IconFontSwing.buildIcon(FontAwesome.LONG_ARROW_UP, 10, SUBTLE_TEXT_COLOR);
		ARROW_DOWN_ICON = IconFontSwing.buildIcon(FontAwesome.LONG_ARROW_DOWN, 10, SUBTLE_TEXT_COLOR);
	}

	// Layout
	private static final int PANEL_WIDTH = 660;
	private static final int SEARCH_HEIGHT = 58;
	private static final int HEADER_HEIGHT = 30;
	private static final int FOOTER_HEIGHT = 38;
	private static final int LIST_INSET = 8;
	private static final int TEXT_X = 54;
	private static final int ROW_TEXT_X = 66;
	private static final int EMPTY_ROWS = 2;
	private static final int MAX_SUGGESTED_RECENTS = 6;

	// Text input handling
	private StringBuilder searchText = new StringBuilder();
	private int cursorPosition = 0;
	private boolean isFocused = false;
	private boolean hasSelection = false;
	private int selectionStart = 0;
	private int selectionEnd = 0;

	// Command lists are published as whole immutable snapshots: the update thread
	// draws from a local reference while another thread rebuilds, so a rebuild can
	// never be seen half-populated and never trips the reader up mid-sort.
	private final Object commandLock = new Object();
	private volatile List<CommandOption> allOptions = Collections.emptyList();
	private volatile List<CommandOption> filteredOptions = Collections.emptyList();
	private List<CommandOption> pendingOptions; // staging list while a batch is open
	private int batchDepth;
	private boolean batchAborted;
	private volatile boolean rebuilding;
	private volatile String searchTerm = "";
	private int selectedIndex = -1;
	private int scrollOffset = 0;
	private int maxVisibleItems = 8;
	private int itemHeight = 50;
	private int borderRadius = 18;

	// Describes the published filteredOptions, for the header and highlighting
	private volatile String activeQuery = "";
	private volatile boolean fuzzyResults;
	private volatile boolean toolsMode;
	private volatile Set<CommandOption> recentOptions = Collections.emptySet();

	/** Typing this narrows the palette to the user's tools, which are hidden otherwise. */
	public static final String TOOL_PREFIX = "tool:";

	// Usage history, persisted so suggestions survive restarts and command rebuilds
	// (every rebuild creates fresh CommandOption instances with zeroed counters).
	private record Usage(int count, long lastUsed) {
	}

	private static final String HISTORY_KEY = "history";
	private static final int MAX_HISTORY = 40;
	private final Map<String, Usage> history = new ConcurrentHashMap<>();

	// Animation state. Everything is time based so it runs at the same pace no
	// matter the frame rate.
	private float openProgress = 0f; // 0 = hidden, 1 = fully open
	private long lastFrameNanos;
	private float animSelectionY = -1f; // list-space y of the highlight, -1 snaps
	private float animScroll = 0f; // in rows
	private float animHeight = -1f;
	private float animCaretX = -1f;
	private long resultsChangedNanos;
	private long caretResetNanos;
	private float anchorX, anchorY; // where the panel is drawn, even while closing
	private FontMetrics searchMetrics;

	private Font fontBase;
	private Font searchFont, titleFont, descFont, labelFont, keycapFont;

	// Callback for when a command is executed
	private Runnable onCommandExecuted;
	private boolean isVisible = false;

	public SpotlightDisplay(GraphicsPanel graphicsPanel) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());

		// The highest elevation renders last within a camera, and show() moves the
		// palette onto the last camera, so it sits above every other display.
		elevation = Integer.MAX_VALUE;
		movable = false;

		// Register as key listener
		graphicsPanel.addKeyListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);

		loadHistory();

		// Set initial bounds
		updateBounds();
		hide();
	}

	@Override
	public void keyTyped(KeyEvent e) {
		if (!isVisible || !isFocused) return;

		char c = e.getKeyChar();
		// Don't handle control characters here - they're handled in keyPressed
		if (Character.isISOControl(c)) return;
		if (e.isControlDown() || e.isMetaDown()) return;

		// Insert character at cursor position
		if (hasSelection) {
			deleteSelection();
		}
		searchText.insert(cursorPosition, c);
		cursorPosition++;
		resetCaret();
		updateSearchTerm();
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (!isVisible || !isFocused) return;

		int keyCode = e.getKeyCode();
		boolean ctrlPressed = e.isControlDown() || e.isMetaDown();
		boolean shiftPressed = e.isShiftDown();
		boolean altPressed = e.isAltDown();
		resetCaret();

		switch (keyCode) {
		case KeyEvent.VK_BACK_SPACE:
			e.consume();
			if (hasSelection) {
				deleteSelection();
			} else if (cursorPosition > 0) {
				searchText.deleteCharAt(cursorPosition - 1);
				cursorPosition--;
			}
			updateSearchTerm();
			break;

		case KeyEvent.VK_DELETE:
			e.consume();
			if (hasSelection) {
				deleteSelection();
			} else if (cursorPosition < searchText.length()) {
				searchText.deleteCharAt(cursorPosition);
			}
			updateSearchTerm();
			break;

		case KeyEvent.VK_LEFT:
			e.consume();
			if (shiftPressed) {
				// Extend selection
				if (!hasSelection) {
					hasSelection = true;
					selectionStart = cursorPosition;
				}
				if (cursorPosition > 0) {
					cursorPosition--;
					selectionEnd = cursorPosition;
				}
			} else {
				// Clear selection and move cursor
				clearSelection();
				if (cursorPosition > 0) {
					cursorPosition--;
				}
			}
			break;

		case KeyEvent.VK_RIGHT:
			e.consume();
			if (shiftPressed) {
				// Extend selection
				if (!hasSelection) {
					hasSelection = true;
					selectionStart = cursorPosition;
				}
				if (cursorPosition < searchText.length()) {
					cursorPosition++;
					selectionEnd = cursorPosition;
				}
			} else if (!acceptCompletion()) {
				// Clear selection and move cursor
				clearSelection();
				if (cursorPosition < searchText.length()) {
					cursorPosition++;
				}
			}
			break;

		case KeyEvent.VK_HOME:
			e.consume();
			if (shiftPressed) {
				// Extend selection to beginning
				if (!hasSelection) {
					hasSelection = true;
					selectionStart = cursorPosition;
				}
				cursorPosition = 0;
				selectionEnd = cursorPosition;
			} else {
				// Clear selection and move to beginning
				clearSelection();
				cursorPosition = 0;
			}
			break;

		case KeyEvent.VK_END:
			e.consume();
			if (shiftPressed) {
				// Extend selection to end
				if (!hasSelection) {
					hasSelection = true;
					selectionStart = cursorPosition;
				}
				cursorPosition = searchText.length();
				selectionEnd = cursorPosition;
			} else {
				// Clear selection and move to end
				clearSelection();
				cursorPosition = searchText.length();
			}
			break;

		case KeyEvent.VK_A:
			if (ctrlPressed) {
				e.consume();
				selectAll();
			}
			break;

		case KeyEvent.VK_C:
			if (ctrlPressed) {
				e.consume();
				copySelection();
			}
			break;

		case KeyEvent.VK_X:
			if (ctrlPressed) {
				e.consume();
				cutSelection();
			}
			break;

		case KeyEvent.VK_V:
			if (ctrlPressed) {
				e.consume();
				pasteFromClipboard();
			}
			break;

		case KeyEvent.VK_Z:
			if (ctrlPressed) {
				e.consume();
				if (shiftPressed) {
					redo(); // Ctrl+Shift+Z
				} else {
					undo(); // Ctrl+Z
				}
			}
			break;

		case KeyEvent.VK_Y:
			if (ctrlPressed) {
				e.consume();
				redo(); // Ctrl+Y
			}
			break;

		case KeyEvent.VK_DOWN:
			e.consume();
			if (ctrlPressed) {
				selectLast();
			} else {
				selectNext();
			}
			break;

		case KeyEvent.VK_UP:
			e.consume();
			if (ctrlPressed) {
				selectFirst();
			} else {
				selectPrevious();
			}
			break;

		case KeyEvent.VK_PAGE_DOWN:
			e.consume();
			for (int i = 0; i < 5; i++) {
				selectNext();
			}
			break;

		case KeyEvent.VK_PAGE_UP:
			e.consume();
			for (int i = 0; i < 5; i++) {
				selectPrevious();
			}
			break;

		case KeyEvent.VK_ENTER:
			e.consume();
			executeSelectedCommand();
			break;

		case KeyEvent.VK_ESCAPE:
			e.consume();
			hide();
			break;

		case KeyEvent.VK_TAB:
			e.consume();
			if (shiftPressed) {
				selectPrevious();
			} else if (!acceptCompletion()) {
				selectNext();
			}
			break;

		// Number keys for quick selection (1-9)
		case KeyEvent.VK_1:
		case KeyEvent.VK_2:
		case KeyEvent.VK_3:
		case KeyEvent.VK_4:
		case KeyEvent.VK_5:
		case KeyEvent.VK_6:
		case KeyEvent.VK_7:
		case KeyEvent.VK_8:
		case KeyEvent.VK_9:
			if (ctrlPressed || altPressed) {
				e.consume();
				int index = keyCode - KeyEvent.VK_1;
				if (index < filteredOptions.size()) { // snapshot read; execute re-checks bounds
					selectedIndex = index;
					executeSelectedCommand();
				}
			}
			break;

		default:
			// Reset selection when typing
			if (Character.isLetterOrDigit(e.getKeyChar()) || keyCode == KeyEvent.VK_BACK_SPACE
					|| keyCode == KeyEvent.VK_DELETE || keyCode == KeyEvent.VK_SPACE) {
				selectedIndex = -1;
			}
			break;
		}
	}

	@Override
	public void keyReleased(KeyEvent e) {
		// Not needed for this implementation
	}

	// Text editing methods
	private void selectAll() {
		hasSelection = true;
		selectionStart = 0;
		selectionEnd = searchText.length();
		cursorPosition = searchText.length();
	}

	private void clearSelection() {
		hasSelection = false;
		selectionStart = 0;
		selectionEnd = 0;
	}

	private void deleteSelection() {
		if (!hasSelection) return;

		int start = Math.min(selectionStart, selectionEnd);
		int end = Math.max(selectionStart, selectionEnd);

		searchText.delete(start, end);
		cursorPosition = start;
		clearSelection();
	}

	private void copySelection() {
		if (!hasSelection) return;

		int start = Math.min(selectionStart, selectionEnd);
		int end = Math.max(selectionStart, selectionEnd);
		String selectedText = searchText.substring(start, end);

		// Copy to clipboard
		try {
			java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
				.setContents(new java.awt.datatransfer.StringSelection(selectedText), null);
		} catch (Exception ex) {
			// Handle clipboard errors silently
		}
	}

	private void cutSelection() {
		copySelection();
		deleteSelection();
		updateSearchTerm();
	}

	private void pasteFromClipboard() {
		try {
			java.awt.datatransfer.Clipboard clipboard = java.awt.Toolkit.getDefaultToolkit().getSystemClipboard();
			String text = (String) clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor);
			if (text != null) {
				// Single-line field: newlines from a multi-line paste become spaces
				text = text.replaceAll("[\\r\\n\\t]+", " ");
				if (hasSelection) {
					deleteSelection();
				}
				searchText.insert(cursorPosition, text);
				cursorPosition += text.length();
				updateSearchTerm();
			}
		} catch (Exception ex) {
			// Handle clipboard errors silently
		}
	}

	// Undo/Redo functionality (simplified)
	private java.util.Stack<String> undoStack = new java.util.Stack<>();
	private java.util.Stack<String> redoStack = new java.util.Stack<>();

	private void saveState() {
		undoStack.push(searchText.toString());
		redoStack.clear(); // Clear redo stack when new action is performed
	}

	private void undo() {
		if (undoStack.size() > 1) { // Keep at least one state
			redoStack.push(searchText.toString());
			undoStack.pop(); // Remove current state
			searchText = new StringBuilder(undoStack.peek());
			cursorPosition = Math.min(cursorPosition, searchText.length());
			clearSelection();
			updateSearchTerm();
		}
	}

	private void redo() {
		if (!redoStack.isEmpty()) {
			undoStack.push(searchText.toString());
			searchText = new StringBuilder(redoStack.pop());
			cursorPosition = Math.min(cursorPosition, searchText.length());
			clearSelection();
			updateSearchTerm();
		}
	}

	private void updateSearchTerm() {
		String currentSearchTerm = searchText.toString().trim();
		if (!currentSearchTerm.equals(searchTerm)) {
			searchTerm = currentSearchTerm;
			applyFilter();
			scrollOffset = 0;
			selectedIndex = -1;

			// Auto-select first item when search changes
			if (!filteredOptions.isEmpty()) {
				selectedIndex = 0;
			}
		}
	}

	private void resetCaret() {
		caretResetNanos = System.nanoTime();
	}

	// Inline autocomplete

	/**
	 * The text that would complete the search field to the highlighted command's
	 * title (shown as ghost text, accepted with Tab or Right), or null when the
	 * caret isn't at the end or nothing extends what's typed.
	 */
	private String completionSuffix() {
		if (hasSelection || cursorPosition != searchText.length() || searchText.length() == 0)
			return null;
		String typed = searchText.toString();
		int prefixLength = toolPrefixLength(typed);
		String rest = typed.substring(prefixLength);
		if (!rest.isEmpty() && !rest.startsWith(" ")) {
			CommandOption target = getSelectedOption();
			if (target != null) {
				String title = target.getTitle();
				if (title.length() > rest.length() && title.regionMatches(true, 0, rest, 0, rest.length())) {
					return title.substring(rest.length());
				}
			}
		}
		// Nothing to finish - offer the tool prefix itself once it's clearly being typed
		if (prefixLength == 0 && typed.length() >= 3 && typed.length() < TOOL_PREFIX.length()
				&& TOOL_PREFIX.regionMatches(true, 0, typed, 0, typed.length())) {
			return TOOL_PREFIX.substring(typed.length());
		}
		return null;
	}

	private boolean acceptCompletion() {
		String suffix = completionSuffix();
		if (suffix == null)
			return false;
		searchText.append(suffix);
		cursorPosition = searchText.length();
		clearSelection();
		updateSearchTerm();
		return true;
	}

	/** Length of a leading "tool:" (and the spaces after it) in {@code text}, or 0. */
	private static int toolPrefixLength(String text) {
		if (!text.regionMatches(true, 0, TOOL_PREFIX, 0, TOOL_PREFIX.length()))
			return 0;
		int length = TOOL_PREFIX.length();
		while (length < text.length() && text.charAt(length) == ' ')
			length++;
		return length;
	}

	// Navigation methods
	public void selectNext() {
		List<CommandOption> items = filteredOptions;
		if (items.isEmpty())
			return;
		selectedIndex = (Math.min(selectedIndex, items.size() - 1) + 1) % items.size();
		ensureSelectedVisible();
	}

	public void selectPrevious() {
		List<CommandOption> items = filteredOptions;
		if (items.isEmpty())
			return;
		selectedIndex = selectedIndex <= 0 ? items.size() - 1 : Math.min(selectedIndex, items.size()) - 1;
		ensureSelectedVisible();
	}

	public void selectFirst() {
		if (filteredOptions.isEmpty())
			return;
		selectedIndex = 0;
		scrollOffset = 0;
	}

	public void selectLast() {
		List<CommandOption> items = filteredOptions;
		if (items.isEmpty())
			return;
		selectedIndex = items.size() - 1;
		ensureSelectedVisible();
	}

	private void ensureSelectedVisible() {
		if (selectedIndex < 0)
			return;
		if (selectedIndex < scrollOffset) {
			scrollOffset = selectedIndex;
		} else if (selectedIndex >= scrollOffset + maxVisibleItems) {
			scrollOffset = selectedIndex - maxVisibleItems + 1;
		}
		scrollOffset = Math.max(0, scrollOffset);
	}

	private void executeSelectedCommand() {
		List<CommandOption> items = filteredOptions;
		if (selectedIndex >= 0 && selectedIndex < items.size()) {
			CommandOption selectedOption = items.get(selectedIndex);
			recordUsage(selectedOption);
			selectedOption.act();
			if (onCommandExecuted != null) {
				onCommandExecuted.run();
			}
			hide();
		}
	}

	// Usage history

	private static String historyKey(CommandOption option) {
		return option.getCategory().name() + '\t' + option.getTitle();
	}

	private static Preferences preferences() {
		return Preferences.userRoot().node("com/neoloom/spotlight");
	}

	private void loadHistory() {
		try {
			String stored = preferences().get(HISTORY_KEY, "");
			for (String line : stored.split("\n")) {
				String[] parts = line.split("\t", 4);
				if (parts.length == 4) {
					history.put(parts[2] + '\t' + parts[3],
							new Usage(Integer.parseInt(parts[0]), Long.parseLong(parts[1])));
				}
			}
		} catch (Exception e) {
			// A missing or corrupt history just means no personal suggestions yet
		}
	}

	private void recordUsage(CommandOption option) {
		String key = historyKey(option);
		Usage previous = history.get(key);
		history.put(key, new Usage(previous == null ? 1 : previous.count() + 1, System.currentTimeMillis()));

		// Keep the most recently used entries only, so the stored value stays small
		List<Map.Entry<String, Usage>> entries = new ArrayList<>(history.entrySet());
		entries.sort((a, b) -> Long.compare(b.getValue().lastUsed(), a.getValue().lastUsed()));
		StringBuilder stored = new StringBuilder();
		for (int i = 0; i < entries.size(); i++) {
			Map.Entry<String, Usage> entry = entries.get(i);
			if (i >= MAX_HISTORY) {
				history.remove(entry.getKey());
				continue;
			}
			String line = entry.getValue().count() + "\t" + entry.getValue().lastUsed() + "\t" + entry.getKey() + "\n";
			if (stored.length() + line.length() < Preferences.MAX_VALUE_LENGTH) {
				stored.append(line);
			}
		}
		try {
			preferences().put(HISTORY_KEY, stored.toString());
		} catch (Exception e) {
			// Suggestions just won't survive a restart
		}
	}

	/** How strongly the user's history points at this command: frequency weighted by recency. */
	private double frecency(CommandOption option) {
		Usage usage = history.get(historyKey(option));
		if (usage == null)
			return 0;
		double ageHours = (System.currentTimeMillis() - usage.lastUsed()) / 3_600_000d;
		double recency = ageHours < 1 ? 4 : ageHours < 24 ? 3 : ageHours < 24 * 7 ? 2 : 1;
		return usage.count() * recency;
	}

	// Public API methods
	public void addCommand(CommandOption command) {
		if (command == null)
			return;
		synchronized (commandLock) {
			if (batchDepth > 0) {
				pendingOptions.add(command);
				return;
			}
			List<CommandOption> updated = new ArrayList<>(allOptions);
			updated.add(command);
			publish(updated);
		}
	}

	public void setCommands(List<CommandOption> commands) {
		synchronized (commandLock) {
			if (batchDepth > 0) {
				pendingOptions.clear();
				pendingOptions.addAll(commands);
				return;
			}
			publish(new ArrayList<>(commands));
		}
	}

	public void clearCommands() {
		synchronized (commandLock) {
			if (batchDepth > 0) {
				pendingOptions.clear();
				return;
			}
			publish(new ArrayList<>());
		}
	}

	/**
	 * Starts a bulk rebuild. Everything added until the matching
	 * {@link #endBatch(boolean)} is staged off to the side, so the palette keeps
	 * showing the previous command set - instead of an empty or half-filled one -
	 * while a slow discovery pass runs on a background thread. Nestable; always
	 * close it in a finally block.
	 */
	public void beginBatch() {
		synchronized (commandLock) {
			if (batchDepth++ == 0) {
				pendingOptions = new ArrayList<>(allOptions);
				batchAborted = false;
			}
			rebuilding = true;
		}
	}

	/**
	 * Closes a bulk rebuild. Publishes the staged commands in one atomic swap when
	 * {@code commit} is true; on false (an aborted or failed rebuild) the staged
	 * commands are dropped and the previous set stays live.
	 */
	public void endBatch(boolean commit) {
		synchronized (commandLock) {
			if (batchDepth == 0)
				return;
			if (!commit)
				batchAborted = true;
			if (--batchDepth > 0)
				return;

			List<CommandOption> staged = pendingOptions;
			boolean aborted = batchAborted;
			pendingOptions = null;
			rebuilding = false;
			if (!aborted && staged != null) {
				publish(staged);
			}
		}
	}

	/** Swaps in a new command set and re-derives everything that depends on it. */
	private void publish(List<CommandOption> options) {
		CommandOption previouslySelected = getSelectedOption();
		allOptions = options;
		applyFilter();
		restoreSelection(previouslySelected);
		updateBounds();
	}

	private CommandOption getSelectedOption() {
		List<CommandOption> items = filteredOptions;
		int index = selectedIndex;
		return index >= 0 && index < items.size() ? items.get(index) : null;
	}

	/**
	 * Keeps the highlight on whatever the user had selected across a rebuild, so
	 * commands landing while the palette is open don't move the selection out from
	 * under them.
	 */
	private void restoreSelection(CommandOption previouslySelected) {
		List<CommandOption> items = filteredOptions;
		if (items.isEmpty()) {
			selectedIndex = -1;
			scrollOffset = 0;
			return;
		}

		int index = previouslySelected == null ? -1 : items.indexOf(previouslySelected);
		selectedIndex = index >= 0 ? index : 0;
		scrollOffset = Math.max(0, Math.min(scrollOffset, Math.max(0, items.size() - maxVisibleItems)));
		ensureSelectedVisible();
	}

	public void setOnCommandExecuted(Runnable callback) {
		this.onCommandExecuted = callback;
	}

	public void show() {
		boolean reopening = !isVisible && openProgress <= 0f;
		isVisible = true;
		isFocused = true;
		selectedIndex = -1;
		scrollOffset = 0;

		// Keep the previous search, fully selected so typing replaces it outright.
		if (searchText.length() > 0) {
			selectAll();
		} else {
			clearSelection();
			cursorPosition = 0;
		}
		searchTerm = searchText.toString().trim();
		applyFilter();

		// Auto-select first item if available
		if (!filteredOptions.isEmpty()) {
			selectedIndex = 0;
		}

		if (reopening) {
			// Start from a clean slate rather than gliding in from the last session
			animSelectionY = -1f;
			animScroll = 0f;
			animHeight = -1f;
			animCaretX = -1f;
			lastFrameNanos = 0;
			resultsChangedNanos = System.nanoTime();
		}
		// Cameras render in order and later ones win hover too, so ride the last one:
		// dialogs on the higher UI cameras would otherwise draw over the palette.
		setCamera(graphicsPanel.cameras.get(graphicsPanel.cameras.size() - 1));
		resetCaret();
		updateLayout();

		// Nothing may draw over the palette, including displays added after it
		bringToFront();
	}

	public void hide() {
		isVisible = false;
		isFocused = false;
		// Out of the way for hit testing right away; draw() keeps rendering at the
		// anchor until the close animation finishes.
		bounds.position.x = -10000;
		bounds.position.y = -10000;
	}

	public boolean isVisible() {
		return isVisible;
	}

	public boolean isFocused() {
		return isFocused && isVisible;
	}

	public void takeFocus() {
		isFocused = true;
	}

	private void updateBounds() {
		bounds.size.x = PANEL_WIDTH;
		if (animHeight < 0) {
			bounds.size.y = targetHeight(filteredOptions.size());
		}
	}

	private int visibleRows(int itemCount) {
		return itemCount == 0 ? EMPTY_ROWS : Math.min(maxVisibleItems, itemCount);
	}

	private int targetHeight(int itemCount) {
		return SEARCH_HEIGHT + 1 + HEADER_HEIGHT + visibleRows(itemCount) * itemHeight + 6 + FOOTER_HEIGHT;
	}

	/** Re-centers the panel horizontally and pins it to the upper part of the window. */
	private void updateLayout() {
		int screenWidth = Math.max(1, graphicsPanel.getWidth());
		int screenHeight = Math.max(1, graphicsPanel.getHeight());
		Vector2D topLeft = getCamera().screenToWorld(new Vector2D(0, 0)).clone();
		Vector2D bottomRight = getCamera().screenToWorld(new Vector2D(screenWidth, screenHeight)).clone();
		float viewWidth = bottomRight.x - topLeft.x;
		float viewHeight = bottomRight.y - topLeft.y;

		bounds.size.x = Math.max(320, Math.min(PANEL_WIDTH, viewWidth - 48));
		float height = animHeight < 0 ? targetHeight(filteredOptions.size()) : animHeight;
		anchorX = topLeft.x + (viewWidth - bounds.size.x) / 2f;
		// Upper third like Spotlight, but never pushed off the bottom of a short window
		anchorY = topLeft.y + Math.max(24, Math.min(viewHeight * 0.16f, viewHeight - height - 24));
		if (isVisible) {
			bounds.position.x = anchorX;
			bounds.position.y = anchorY;
		}
	}

	private void applyFilter() {
		// Locked so a typed keystroke and a background rebuild can't each publish a
		// result built from the other's half of the state.
		synchronized (commandLock) {
			String term = searchTerm;
			boolean toolsOnly = term.regionMatches(true, 0, TOOL_PREFIX, 0, TOOL_PREFIX.length());
			if (toolsOnly) {
				term = term.substring(TOOL_PREFIX.length()).trim();
			}
			String query = term;
			List<CommandOption> source = allOptions.stream()
					.filter(option -> (option.getCategory() == CommandOption.ActionCategory.TOOLS) == toolsOnly)
					.collect(Collectors.toList());
			List<CommandOption> result;
			Set<CommandOption> recent = new HashSet<>();
			boolean fuzzy = false;
			if (query.isEmpty()) {
				result = suggestionsFor(source, recent);
			} else {
				result = rankMatches(source, query);
				if (result.isEmpty() && query.length() >= 2) {
					result = rankFuzzy(source, query);
					fuzzy = !result.isEmpty();
				}
			}
			if (!result.equals(filteredOptions)) {
				resultsChangedNanos = System.nanoTime();
			}
			// Published only once fully built - readers never see a list mid-sort.
			activeQuery = query;
			fuzzyResults = fuzzy;
			toolsMode = toolsOnly;
			recentOptions = recent;
			filteredOptions = result;
		}
	}

	/**
	 * Where a module offered in Spotlight comes from. Project graphs rank above
	 * library modules, which rank above the built-in nodes.
	 */
	public enum ModuleSource {
		/** A graph of the open project (or, with no project, of the projects folder). */
		PROJECT,
		/** A standard-library module in the project's lib/ folder. */
		LIBRARY
	}

	/**
	 * Result tiers, in order: project graphs, library modules, built-in nodes,
	 * then commands (system, AI, macros). Every list Spotlight shows is grouped
	 * by tier first; relevance and history only order items within a tier.
	 */
	static int tier(CommandOption option) {
		if (option instanceof ModuleCommandOption module) {
			return module.source == ModuleSource.LIBRARY ? 1 : 0;
		}
		if (option.getCategory() == CommandOption.ActionCategory.MODULES) {
			return 0;
		}
		if (option.getCategory() == CommandOption.ActionCategory.NODES) {
			return 2;
		}
		return 3;
	}

	/**
	 * With nothing typed: the tiers in order; within each, what the user reaches
	 * for most often and most recently first, then high-priority actions, then
	 * the rest alphabetically. The most used items overall carry a Recent label.
	 */
	private List<CommandOption> suggestionsFor(List<CommandOption> source, Set<CommandOption> recentOut) {
		Map<CommandOption, Double> scores = new java.util.HashMap<>();
		List<CommandOption> recent = new ArrayList<>();
		for (CommandOption option : source) {
			double score = frecency(option);
			scores.put(option, score);
			if (score > 0) {
				recent.add(option);
			}
		}
		recent.sort((a, b) -> Double.compare(scores.get(b), scores.get(a)));
		recentOut.addAll(recent.subList(0, Math.min(MAX_SUGGESTED_RECENTS, recent.size())));
		List<CommandOption> result = new ArrayList<>(source);
		result.sort((a, b) -> {
			int compare = Integer.compare(tier(a), tier(b));
			if (compare != 0) {
				return compare;
			}
			compare = Double.compare(scores.get(b), scores.get(a));
			if (compare != 0) {
				return compare;
			}
			boolean featuredA = a.getPriority().value >= CommandOption.ActionPriority.HIGH.value;
			boolean featuredB = b.getPriority().value >= CommandOption.ActionPriority.HIGH.value;
			if (featuredA != featuredB) {
				return featuredA ? -1 : 1;
			}
			return a.getTitle().compareToIgnoreCase(b.getTitle());
		});
		return result;
	}

	private record Scored(CommandOption option, double score) {
	}

	/** Text matches, best first; history nudges the user's usual picks up within a tier. */
	private List<CommandOption> rankMatches(List<CommandOption> source, String query) {
		List<Scored> scored = new ArrayList<>();
		for (CommandOption option : source) {
			int relevance = option.calculateRelevance(query);
			if (relevance > 0) {
				scored.add(new Scored(option, relevance + Math.min(150, frecency(option) * 15)));
			}
		}
		return sortScored(scored);
	}

	/** Closest titles for a query with no direct match, e.g. a typo or skipped letters. */
	private List<CommandOption> rankFuzzy(List<CommandOption> source, String query) {
		List<Scored> scored = new ArrayList<>();
		for (CommandOption option : source) {
			int score = fuzzyScore(query, option.getTitle());
			if (score > 0) {
				scored.add(new Scored(option, score + Math.min(30, frecency(option) * 3)));
			}
		}
		List<CommandOption> result = sortScored(scored);
		return result.size() > 20 ? new ArrayList<>(result.subList(0, 20)) : result;
	}

	private static List<CommandOption> sortScored(List<Scored> scored) {
		scored.sort((a, b) -> {
			int compare = Integer.compare(tier(a.option()), tier(b.option())); // Project, library, nodes, commands
			if (compare != 0) {
				return compare;
			}
			compare = Double.compare(b.score(), a.score()); // Higher score first
			return compare != 0 ? compare : a.option().getTitle().compareToIgnoreCase(b.option().getTitle());
		});
		List<CommandOption> result = new ArrayList<>(scored.size());
		for (Scored s : scored) {
			result.add(s.option());
		}
		return result;
	}

	/**
	 * Scores {@code query} as an in-order subsequence of {@code text}: rewards
	 * consecutive runs and word starts, penalises gaps. 0 when it isn't one.
	 */
	private static int fuzzyScore(String query, String text) {
		int[] positions = subsequencePositions(query, text);
		if (positions == null)
			return 0;
		int score = 0;
		int previous = -2;
		for (int position : positions) {
			score += 10;
			if (position == previous + 1)
				score += 15;
			else if (previous >= 0)
				score -= Math.min(10, position - previous - 1);
			if (position == 0 || isWordBoundary(text.charAt(position - 1)))
				score += 20;
			previous = position;
		}
		return Math.max(1, score);
	}

	private static boolean isWordBoundary(char c) {
		return c == ' ' || c == '-' || c == '_' || c == '.' || c == '/';
	}

	private static int[] subsequencePositions(String query, String text) {
		String q = query.toLowerCase().replace(" ", "");
		if (q.isEmpty())
			return null;
		String t = text.toLowerCase();
		int[] positions = new int[q.length()];
		int from = 0;
		for (int i = 0; i < q.length(); i++) {
			int found = t.indexOf(q.charAt(i), from);
			if (found < 0)
				return null;
			positions[i] = found;
			from = found + 1;
		}
		return positions;
	}

	/** Which characters of {@code title} to highlight for {@code query}. */
	private static boolean[] matchMask(String query, String title, boolean fuzzy) {
		boolean[] mask = new boolean[title.length()];
		if (query.isEmpty())
			return mask;
		String normalizedQuery = query.toLowerCase().replace('-', ' ').replace('_', ' ').trim();
		String normalizedTitle = title.toLowerCase().replace('-', ' ').replace('_', ' ');
		int index = normalizedTitle.indexOf(normalizedQuery);
		if (index >= 0 && !normalizedQuery.isEmpty()) {
			for (int i = index; i < index + normalizedQuery.length(); i++)
				mask[i] = true;
		} else if (fuzzy) {
			int[] positions = subsequencePositions(query, title);
			if (positions != null)
				for (int position : positions)
					mask[position] = true;
		}
		return mask;
	}

	// Rendering

	private void ensureFonts() {
		Font base = Fonts.FONT_MEDIUM;
		if (base == null || base == fontBase)
			return;
		fontBase = base;
		searchFont = base.deriveFont(Font.PLAIN, 19f);
		titleFont = base.deriveFont(Font.PLAIN, 14.5f);
		descFont = base.deriveFont(Font.PLAIN, 12f);
		labelFont = base.deriveFont(Font.BOLD, 10.5f);
		keycapFont = base.deriveFont(Font.PLAIN, 11f);
	}

	private static float damp(float current, float target, float speed, float dt) {
		return current + (target - current) * (1f - (float) Math.exp(-speed * dt));
	}

	private static float easeOutCubic(float t) {
		float inv = 1f - t;
		return 1f - inv * inv * inv;
	}

	private static float clamp01(float value) {
		return Math.max(0f, Math.min(1f, value));
	}

	private static Color withAlpha(Color color, float alpha) {
		return new Color(color.getRed(), color.getGreen(), color.getBlue(),
				Math.round(clamp01(alpha) * color.getAlpha()));
	}

	private static Color mix(Color a, Color b, float t) {
		return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
				Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
				Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
	}

	private static Color accent() {
		return Neu.neuColor != null ? Neu.neuColor : SELECTION_COLOR;
	}

	@Override
	public void draw(Graphics2D g2d) {
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;

		// Open quickly with a slight overshoot-free ease, close a touch faster
		openProgress = clamp01(openProgress + (isVisible ? dt / 0.18f : -dt / 0.12f));
		if (!isVisible && openProgress <= 0f) {
			lastFrameNanos = 0;
			return;
		}
		if (isVisible) {
			updateLayout();
		}
		ensureFonts();
		float eased = easeOutCubic(openProgress);

		List<CommandOption> items = filteredOptions;
		int rows = visibleRows(items.size());
		float targetHeight = targetHeight(items.size());
		animHeight = animHeight < 0 ? targetHeight : damp(animHeight, targetHeight, 22f, dt);
		if (Math.abs(animHeight - targetHeight) < 0.5f)
			animHeight = targetHeight;
		bounds.size.y = Math.round(animHeight);

		Font saveFont = g2d.getFont();
		Stroke saveStroke = g2d.getStroke();
		Composite saveComposite = g2d.getComposite();
		Paint savePaint = g2d.getPaint();
		AffineTransform saveTransform = g2d.getTransform();
		Shape saveClip = g2d.getClip();
		Object saveAntialias = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object saveTextAntialias = g2d.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
		Object saveStrokeControl = g2d.getRenderingHint(RenderingHints.KEY_STROKE_CONTROL);

		try {
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g2d.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

			// paint() translated to bounds, which jump away on hide - draw at the anchor
			g2d.translate(anchorX - bounds.position.x, anchorY - bounds.position.y);

			float width = bounds.size.x;
			float height = animHeight;

			drawScrim(g2d, eased);

			// Rise and scale into place
			g2d.translate(width / 2f, height / 2f - 10f * (1f - eased));
			float scale = 0.965f + 0.035f * eased;
			g2d.scale(scale, scale);
			g2d.translate(-width / 2f, -height / 2f);
			g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, eased));

			drawPanel(g2d, width, height);
			drawSearchField(g2d, width, now, dt);

			int headerY = SEARCH_HEIGHT + 1;
			drawHeader(g2d, width, headerY, items.size());

			int listTop = headerY + HEADER_HEIGHT;
			int footerY = Math.round(height) - FOOTER_HEIGHT;
			int listHeight = Math.max(0, footerY - 6 - listTop);

			// Clip saved in this transform's space, so restoring it lands in the same place
			Shape panelClip = g2d.getClip();
			g2d.clipRect(0, listTop, Math.round(width), listHeight);
			if (items.isEmpty()) {
				drawEmptyState(g2d, width, listTop, rows * itemHeight);
			} else {
				drawResults(g2d, items, width, listTop, listHeight, now, dt);
			}
			g2d.setClip(panelClip);
			drawFooter(g2d, width, footerY, items);

		} finally {
			g2d.setTransform(saveTransform);
			g2d.setClip(saveClip);
			g2d.setComposite(saveComposite);
			g2d.setPaint(savePaint);
			g2d.setFont(saveFont);
			g2d.setStroke(saveStroke);
			restoreHint(g2d, RenderingHints.KEY_ANTIALIASING, saveAntialias);
			restoreHint(g2d, RenderingHints.KEY_TEXT_ANTIALIASING, saveTextAntialias);
			restoreHint(g2d, RenderingHints.KEY_STROKE_CONTROL, saveStrokeControl);
		}
	}

	private static void restoreHint(Graphics2D g2d, RenderingHints.Key key, Object value) {
		if (value != null) {
			g2d.setRenderingHint(key, value);
		}
	}

	/** Dims everything behind the palette so it reads as the one thing on screen. */
	private void drawScrim(Graphics2D g2d, float eased) {
		int screenWidth = Math.max(1, graphicsPanel.getWidth());
		int screenHeight = Math.max(1, graphicsPanel.getHeight());
		Vector2D topLeft = getCamera().screenToWorld(new Vector2D(0, 0)).clone();
		Vector2D bottomRight = getCamera().screenToWorld(new Vector2D(screenWidth, screenHeight)).clone();
		g2d.setColor(new Color(0, 0, 0, Math.round(150 * eased)));
		g2d.fill(new java.awt.geom.Rectangle2D.Float(topLeft.x - anchorX - 2, topLeft.y - anchorY - 2,
				bottomRight.x - topLeft.x + 4, bottomRight.y - topLeft.y + 4));
	}

	private void drawPanel(Graphics2D g2d, float width, float height) {
		// Soft layered drop shadow
		for (int i = 8; i >= 1; i--) {
			float spread = i * 3f;
			g2d.setColor(new Color(0, 0, 0, 10));
			g2d.fill(new RoundRectangle2D.Float(-spread, -spread + i * 1.5f, width + spread * 2, height + spread * 2,
					borderRadius + spread * 2, borderRadius + spread * 2));
		}

		RoundRectangle2D.Float panel = new RoundRectangle2D.Float(0, 0, width, height, borderRadius * 2,
				borderRadius * 2);
		g2d.setColor(PANEL_COLOR);
		g2d.fill(panel);

		g2d.setStroke(new BasicStroke(1f));
		g2d.setColor(HAIRLINE);
		g2d.draw(new RoundRectangle2D.Float(0.5f, 0.5f, width - 1, height - 1, borderRadius * 2, borderRadius * 2));
	}

	private void drawSearchField(Graphics2D g2d, float width, long now, float dt) {
		int centerY = SEARCH_HEIGHT / 2;
		SEARCH_ICON.paintIcon(null, g2d, 22, centerY - SEARCH_ICON.getIconHeight() / 2);

		g2d.setFont(searchFont);
		FontMetrics metrics = g2d.getFontMetrics();
		searchMetrics = metrics;
		int baseline = centerY + (metrics.getAscent() - metrics.getDescent()) / 2;
		String text = searchText.toString();

		// Right-side status: indexing spinner, or the active tools filter
		int rightEdge = Math.round(width) - 20;
		if (rebuilding) {
			drawSpinner(g2d, rightEdge - 8, centerY, now);
			rightEdge -= 28;
		}
		if (toolsMode) {
			rightEdge = drawPill(g2d, "TOOLS", rightEdge, centerY, TOOLS_COLOR) - 10;
		}

		if (text.isEmpty()) {
			g2d.setColor(FAINT_TEXT_COLOR);
			g2d.drawString("Search commands, nodes and modules", TEXT_X, baseline);
		} else {
			drawTextWithSelection(g2d, text, TEXT_X, baseline);
			String suffix = isFocused ? completionSuffix() : null;
			if (suffix != null) {
				g2d.setColor(GHOST_TEXT_COLOR);
				g2d.drawString(suffix, TEXT_X + metrics.stringWidth(text), baseline);
			}
		}

		// Caret glides to its spot and pulses softly, staying solid while typing
		if (isFocused && isVisible && !hasSelection) {
			int caretIndex = Math.min(cursorPosition, text.length());
			float targetX = TEXT_X + metrics.stringWidth(text.substring(0, caretIndex));
			animCaretX = animCaretX < 0 ? targetX : damp(animCaretX, targetX, 40f, dt);
			float sinceEdit = (now - caretResetNanos) / 1e9f;
			float alpha = sinceEdit < 0.5f ? 1f
					: 0.5f + 0.5f * (float) Math.cos((sinceEdit - 0.5f) * Math.PI * 2 / 1.1f);
			alpha = clamp01(alpha * 1.4f - 0.2f);
			g2d.setColor(withAlpha(accent(), alpha));
			g2d.fill(new RoundRectangle2D.Float(animCaretX, centerY - 11, 2f, 22, 2, 2));
		}

		g2d.setColor(DIVIDER);
		g2d.fillRect(0, SEARCH_HEIGHT, Math.round(width), 1);
	}

	private void drawSpinner(Graphics2D g2d, int centerX, int centerY, long now) {
		float angle = (float) ((now / 1e9 * 360.0) % 360.0);
		g2d.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2d.setColor(new Color(255, 255, 255, 30));
		g2d.draw(new java.awt.geom.Ellipse2D.Float(centerX - 7, centerY - 7, 14, 14));
		g2d.setColor(accent());
		g2d.draw(new Arc2D.Float(centerX - 7, centerY - 7, 14, 14, -angle, 100, Arc2D.OPEN));
	}

	/** Draws a small tinted label right-aligned to {@code rightX}; returns its left edge. */
	private int drawPill(Graphics2D g2d, String label, int rightX, int centerY, Color color) {
		g2d.setFont(labelFont);
		FontMetrics metrics = g2d.getFontMetrics();
		int pillWidth = metrics.stringWidth(label) + 14;
		int pillHeight = 20;
		int x = rightX - pillWidth;
		g2d.setColor(withAlpha(color, 0.16f));
		g2d.fill(new RoundRectangle2D.Float(x, centerY - pillHeight / 2f, pillWidth, pillHeight, pillHeight,
				pillHeight));
		g2d.setColor(color);
		g2d.drawString(label, x + 7, centerY + (metrics.getAscent() - metrics.getDescent()) / 2);
		return x;
	}

	private void drawHeader(Graphics2D g2d, float width, int y, int count) {
		String label;
		if (rebuilding && count == 0) {
			label = "INDEXING";
		} else if (fuzzyResults) {
			label = "NO EXACT MATCH  -  CLOSEST RESULTS";
		} else if (activeQuery.isEmpty()) {
			label = toolsMode ? "YOUR TOOLS" : recentOptions.isEmpty() ? "SUGGESTED" : "RECENT & SUGGESTED";
		} else {
			label = toolsMode ? "TOOLS" : "RESULTS";
		}
		g2d.setFont(labelFont);
		FontMetrics metrics = g2d.getFontMetrics();
		int baseline = y + HEADER_HEIGHT / 2 + (metrics.getAscent() - metrics.getDescent()) / 2 + 2;
		g2d.setColor(FAINT_TEXT_COLOR);
		g2d.drawString(label, 22, baseline);

		if (count > 0) {
			String countText = count + (count == 1 ? " item" : " items");
			g2d.setFont(descFont);
			g2d.drawString(countText, Math.round(width) - 22 - g2d.getFontMetrics().stringWidth(countText), baseline);
		}
	}

	private void drawResults(Graphics2D g2d, List<CommandOption> items, float width, int listTop, int listHeight,
			long now, float dt) {
		int maxScroll = Math.max(0, items.size() - maxVisibleItems);
		int scrollTarget = Math.max(0, Math.min(scrollOffset, maxScroll));
		animScroll = damp(animScroll, scrollTarget, 24f, dt);
		if (Math.abs(animScroll - scrollTarget) < 0.002f)
			animScroll = scrollTarget;
		animScroll = Math.max(0, Math.min(animScroll, maxScroll));

		int rowLeft = LIST_INSET;
		float rowWidth = width - LIST_INSET * 2;
		int hovered = hoveredIndex(items.size(), listTop, listHeight);

		// The highlight glides between rows rather than jumping
		int selected = selectedIndex;
		if (selected >= 0 && selected < items.size()) {
			float targetY = selected * itemHeight;
			animSelectionY = animSelectionY < 0 ? targetY : damp(animSelectionY, targetY, 30f, dt);
			float y = listTop + animSelectionY - animScroll * itemHeight;
			Color accent = accent();
			g2d.setColor(withAlpha(accent, 0.22f));
			g2d.fill(new RoundRectangle2D.Float(rowLeft, y + 2, rowWidth, itemHeight - 4, 20, 20));
			g2d.setColor(withAlpha(accent, 0.45f));
			g2d.setStroke(new BasicStroke(1f));
			g2d.draw(new RoundRectangle2D.Float(rowLeft + 0.5f, y + 2.5f, rowWidth - 1, itemHeight - 5, 20, 20));
			g2d.setColor(accent);
			g2d.fill(new RoundRectangle2D.Float(rowLeft + 3, y + itemHeight / 2f - 9, 3, 18, 3, 3));
		}

		String query = activeQuery;
		boolean fuzzy = fuzzyResults;
		Set<CommandOption> recent = recentOptions;
		float sinceChange = (now - resultsChangedNanos) / 1e9f;
		int first = (int) Math.floor(animScroll);
		int last = Math.min(items.size() - 1, (int) Math.ceil(animScroll + listHeight / (float) itemHeight));
		Composite base = g2d.getComposite();
		float baseAlpha = base instanceof AlphaComposite ? ((AlphaComposite) base).getAlpha() : 1f;

		for (int itemIndex = first; itemIndex <= last; itemIndex++) {
			CommandOption item = items.get(itemIndex);
			int visibleSlot = itemIndex - first;
			// New results cascade in, a few milliseconds apart
			float appear = clamp01((sinceChange - visibleSlot * 0.018f) / 0.16f);
			float appearEased = easeOutCubic(appear);
			float y = listTop + (itemIndex - animScroll) * itemHeight + 6f * (1f - appearEased);
			g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, baseAlpha * appearEased));

			boolean isSelected = itemIndex == selected;
			if (!isSelected && itemIndex == hovered) {
				g2d.setColor(HOVER_COLOR);
				g2d.fill(new RoundRectangle2D.Float(rowLeft, y + 2, rowWidth, itemHeight - 4, 20, 20));
			}

			// Icon tile tinted with the category color. Icons are drawn by JiConFont,
			// independently of Neu's text face.
			boolean library = isLibrary(item);
			Color categoryColor = library ? LIBRARY_COLOR : item.getCategory().color;
			float tileSize = 32;
			float tileX = 22;
			float tileY = y + (itemHeight - tileSize) / 2f;
			g2d.setColor(withAlpha(categoryColor, isSelected ? 0.24f : 0.14f));
			g2d.fill(new RoundRectangle2D.Float(tileX, tileY, tileSize, tileSize, 18, 18));
			Icon categoryIcon = library ? LIBRARY_ICON : getCategoryIcon(item.getCategory());
			if (categoryIcon != null) {
				categoryIcon.paintIcon(null, g2d, Math.round(tileX + (tileSize - categoryIcon.getIconWidth()) / 2f),
						Math.round(tileY + (tileSize - categoryIcon.getIconHeight()) / 2f));
			}

			// Right side: shortcut keycap, recent marker, or the open hint on the selection
			int rightEdge = Math.round(rowLeft + rowWidth) - 14;
			int centerY = Math.round(y + itemHeight / 2f);
			int textRight;
			if (item.getShortcut() != null && !item.getShortcut().isEmpty()) {
				textRight = drawKeycap(g2d, item.getShortcut(), null, rightEdge, centerY) - 12;
			} else if (isSelected) {
				textRight = drawKeycap(g2d, "Enter", null, rightEdge, centerY) - 12;
			} else if (recent.contains(item)) {
				g2d.setFont(descFont);
				FontMetrics metrics = g2d.getFontMetrics();
				int labelWidth = metrics.stringWidth("Recent");
				int labelX = rightEdge - labelWidth;
				g2d.setColor(FAINT_TEXT_COLOR);
				g2d.drawString("Recent", labelX, centerY + (metrics.getAscent() - metrics.getDescent()) / 2);
				RECENT_ICON.paintIcon(null, g2d, labelX - RECENT_ICON.getIconWidth() - 5,
						centerY - RECENT_ICON.getIconHeight() / 2);
				textRight = labelX - RECENT_ICON.getIconWidth() - 17;
			} else {
				textRight = rightEdge;
			}
			int textWidth = Math.max(40, textRight - ROW_TEXT_X);

			// Title with the matched characters lit up
			g2d.setFont(titleFont);
			String title = fitText(g2d.getFontMetrics(), item.getTitle(), textWidth);
			boolean[] mask = matchMask(query, title, fuzzy);
			drawHighlighted(g2d, title, mask, ROW_TEXT_X, Math.round(y + itemHeight / 2f - 3),
					isSelected ? Color.white : TEXT_COLOR, mix(accent(), Color.white, 0.45f));

			// Description, or the category when there isn't one
			String subtitle = item.getDescription() != null && !item.getDescription().isEmpty()
					? item.getDescription()
					: item.getCategory().displayName;
			g2d.setFont(descFont);
			g2d.setColor(isSelected ? new Color(0xB8B8C2) : SUBTLE_TEXT_COLOR);
			g2d.drawString(fitText(g2d.getFontMetrics(), subtitle, textWidth), ROW_TEXT_X,
					Math.round(y + itemHeight / 2f + 14));
		}
		g2d.setComposite(base);

		// Draw scroll indicator if needed
		if (items.size() > maxVisibleItems) {
			drawScrollIndicator(g2d, width, listTop, listHeight, items.size());
		}
	}

	private void drawHighlighted(Graphics2D g2d, String text, boolean[] mask, int x, int y, Color normal,
			Color highlight) {
		FontMetrics metrics = g2d.getFontMetrics();
		int runStart = 0;
		for (int i = 1; i <= text.length(); i++) {
			if (i == text.length() || mask[i] != mask[runStart]) {
				String run = text.substring(runStart, i);
				boolean lit = runStart < mask.length && mask[runStart];
				g2d.setColor(lit ? highlight : normal);
				g2d.drawString(run, x, y);
				if (lit) {
					// A faint underline makes the match legible on any accent color
					g2d.setColor(withAlpha(highlight, 0.45f));
					g2d.fillRect(x, y + 2, metrics.stringWidth(run), 1);
				}
				x += metrics.stringWidth(run);
				runStart = i;
			}
		}
	}

	private static String fitText(FontMetrics metrics, String text, int maxWidth) {
		if (text == null)
			return "";
		if (metrics.stringWidth(text) <= maxWidth)
			return text;
		String ellipsis = "...";
		int end = text.length();
		while (end > 0 && metrics.stringWidth(text.substring(0, end)) + metrics.stringWidth(ellipsis) > maxWidth) {
			end--;
		}
		return text.substring(0, end).trim() + ellipsis;
	}

	/** Draws a keycap right-aligned to {@code rightX} with a label or icon; returns its left edge. */
	private int drawKeycap(Graphics2D g2d, String label, Icon icon, int rightX, int centerY) {
		g2d.setFont(keycapFont);
		FontMetrics metrics = g2d.getFontMetrics();
		int contentWidth = icon != null ? icon.getIconWidth() : metrics.stringWidth(label);
		int capWidth = Math.max(20, contentWidth + 12);
		int capHeight = 20;
		int x = rightX - capWidth;
		float top = centerY - capHeight / 2f;
		g2d.setColor(KEYCAP_FILL);
		g2d.fill(new RoundRectangle2D.Float(x, top, capWidth, capHeight, 10, 10));
		g2d.setColor(KEYCAP_BORDER);
		g2d.setStroke(new BasicStroke(1f));
		g2d.draw(new RoundRectangle2D.Float(x + 0.5f, top + 0.5f, capWidth - 1, capHeight - 1, 10, 10));
		if (icon != null) {
			icon.paintIcon(null, g2d, x + (capWidth - icon.getIconWidth()) / 2, centerY - icon.getIconHeight() / 2);
		} else {
			g2d.setColor(SUBTLE_TEXT_COLOR);
			g2d.drawString(label, x + (capWidth - contentWidth) / 2,
					centerY + (metrics.getAscent() - metrics.getDescent()) / 2);
		}
		return x;
	}

	private void drawEmptyState(Graphics2D g2d, float width, int listTop, int areaHeight) {
		int centerX = Math.round(width / 2f);
		int iconY = listTop + areaHeight / 2 - 26;
		String message;
		String tip;
		if (rebuilding) {
			message = "Indexing commands...";
			tip = "Your commands will appear in a moment";
		} else if (toolsMode) {
			message = "No matching tools";
			tip = "Add some in Settings > Tools";
		} else if (activeQuery.isEmpty()) {
			message = "No commands yet";
			tip = "Use Refresh Shortcuts to rescan";
		} else {
			message = "No results for \"" + activeQuery + "\"";
			tip = "Try fewer letters, or type tool: to search your tools";
		}
		if (rebuilding) {
			drawSpinner(g2d, centerX, iconY + 12, System.nanoTime());
		} else {
			EMPTY_ICON.paintIcon(null, g2d, centerX - EMPTY_ICON.getIconWidth() / 2, iconY);
		}
		g2d.setFont(titleFont);
		FontMetrics metrics = g2d.getFontMetrics();
		message = fitText(metrics, message, Math.round(width) - 60);
		g2d.setColor(SUBTLE_TEXT_COLOR);
		g2d.drawString(message, centerX - metrics.stringWidth(message) / 2, iconY + 48);
		g2d.setFont(descFont);
		metrics = g2d.getFontMetrics();
		g2d.setColor(FAINT_TEXT_COLOR);
		g2d.drawString(tip, centerX - metrics.stringWidth(tip) / 2, iconY + 66);
	}

	private void drawFooter(Graphics2D g2d, float width, int y, List<CommandOption> items) {
		g2d.setColor(DIVIDER);
		g2d.fillRect(0, y, Math.round(width), 1);

		int centerY = y + FOOTER_HEIGHT / 2;
		int x = 16;
		x = drawHint(g2d, x, centerY, "Navigate", null, ARROW_UP_ICON, ARROW_DOWN_ICON);
		x = drawHint(g2d, x, centerY, "Open", "Enter");
		if (completionSuffix() != null) {
			x = drawHint(g2d, x, centerY, "Complete", "Tab");
		}
		drawHint(g2d, x, centerY, "Close", "Esc");

		// Right: what the highlighted command is, or how to reach the tools
		CommandOption selected = getSelectedOption();
		int rightEdge = Math.round(width) - 18;
		g2d.setFont(descFont);
		FontMetrics metrics = g2d.getFontMetrics();
		int baseline = centerY + (metrics.getAscent() - metrics.getDescent()) / 2;
		if (selected != null && !items.isEmpty()) {
			boolean library = isLibrary(selected);
			String name = library ? "Library" : selected.getCategory().displayName;
			int nameX = rightEdge - metrics.stringWidth(name);
			g2d.setColor(SUBTLE_TEXT_COLOR);
			g2d.drawString(name, nameX, baseline);
			g2d.setColor(library ? LIBRARY_COLOR : selected.getCategory().color);
			g2d.fill(new java.awt.geom.Ellipse2D.Float(nameX - 12, centerY - 3, 6, 6));
		} else if (!toolsMode) {
			String tip = "Type tool: for your tools";
			g2d.setColor(FAINT_TEXT_COLOR);
			g2d.drawString(tip, rightEdge - metrics.stringWidth(tip), baseline);
		}
	}

	/** Draws keycaps (labels or icons) followed by a caption; returns the x after it. */
	private int drawHint(Graphics2D g2d, int x, int centerY, String caption, String key, Icon... icons) {
		if (key != null) {
			g2d.setFont(keycapFont);
			int capWidth = Math.max(20, g2d.getFontMetrics().stringWidth(key) + 12);
			drawKeycap(g2d, key, null, x + capWidth, centerY);
			x += capWidth + 4;
		}
		for (Icon icon : icons) {
			drawKeycap(g2d, null, icon, x + 20, centerY);
			x += 24;
		}
		g2d.setFont(descFont);
		FontMetrics metrics = g2d.getFontMetrics();
		g2d.setColor(FAINT_TEXT_COLOR);
		g2d.drawString(caption, x + 2, centerY + (metrics.getAscent() - metrics.getDescent()) / 2);
		return x + 2 + metrics.stringWidth(caption) + 16;
	}

	private void drawTextWithSelection(Graphics2D g2d, String text, int x, int y) {
		if (hasSelection) {
			int start = Math.min(selectionStart, selectionEnd);
			int end = Math.max(selectionStart, selectionEnd);
			FontMetrics metrics = g2d.getFontMetrics();

			// Selection background, then the text over it in one pass
			int selectionX = x + metrics.stringWidth(text.substring(0, start));
			int selectionWidth = metrics.stringWidth(text.substring(start, end));
			g2d.setColor(withAlpha(accent(), 0.38f));
			g2d.fill(new RoundRectangle2D.Float(selectionX - 1, y - metrics.getAscent(), selectionWidth + 2,
					metrics.getAscent() + metrics.getDescent(), 6, 6));
		}
		g2d.setColor(TEXT_COLOR);
		g2d.drawString(text, x, y);
	}

	/** Index of the row under the mouse, or -1. */
	private int hoveredIndex(int itemCount, int listTop, int listHeight) {
		if (!isVisible || itemCount == 0)
			return -1;
		Vector2D mouse = getCamera().getWorldMouse();
		float relativeX = mouse.x - anchorX;
		float relativeY = mouse.y - anchorY - listTop;
		if (relativeX < LIST_INSET || relativeX > bounds.size.x - LIST_INSET || relativeY < 0
				|| relativeY >= listHeight)
			return -1;
		int index = (int) Math.floor(relativeY / itemHeight + animScroll);
		return index >= 0 && index < itemCount ? index : -1;
	}

	private void drawScrollIndicator(Graphics2D g2d, float width, int listTop, int listHeight, int itemCount) {
		int indicatorWidth = 3;
		float maxScroll = Math.max(1, itemCount - maxVisibleItems);
		float thumbHeight = Math.max(24, listHeight * (maxVisibleItems / (float) itemCount));
		float thumbY = listTop + (listHeight - thumbHeight) * (animScroll / maxScroll);
		float x = width - LIST_INSET - indicatorWidth + 4;

		g2d.setColor(new Color(255, 255, 255, 50));
		g2d.fill(new RoundRectangle2D.Float(x, thumbY + 2, indicatorWidth, thumbHeight - 4, indicatorWidth,
				indicatorWidth));
	}

	public static Icon getCategoryIcon(CommandOption.ActionCategory category) {
		return category == null ? null : CATEGORY_ICONS.get(category);
	}

	@Override
	public void think(Float delta) {
		if (!isVisible)
			return;

		// Update hover cursor
		if (isHovered()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
	}

	private int listTop() {
		return SEARCH_HEIGHT + 1 + HEADER_HEIGHT;
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (!isVisible || !isHovered())
			return;

		if (button == ButtonType.LEFT) {
			int relativeY = (int) (mouse.y - bounds.getY());

			// Check if clicking on search input area
			if (relativeY >= 0 && relativeY < SEARCH_HEIGHT) {
				// Clicked in search input area - set cursor position
				int relativeX = (int) (mouse.x - bounds.getX()) - TEXT_X;
				FontMetrics metrics = searchMetrics;
				String text = searchText.toString();
				if (metrics != null) {
					cursorPosition = text.length();
					for (int i = 0; i < text.length(); i++) {
						// Nearest gap between characters
						int mid = (metrics.stringWidth(text.substring(0, i)) + metrics.stringWidth(text.substring(0, i + 1)))
								/ 2;
						if (relativeX < mid) {
							cursorPosition = i;
							break;
						}
					}
				}
				takeFocus();
				clearSelection();
				resetCaret();
				return;
			}

			// Check if clicking on a result item
			List<CommandOption> items = filteredOptions;
			int listTop = listTop();
			int listHeight = Math.round(animHeight) - FOOTER_HEIGHT - 6 - listTop;
			int index = hoveredIndex(items.size(), listTop, listHeight);
			if (index >= 0 && index < items.size()) {
				selectedIndex = index;
				executeSelectedCommand();
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (!isVisible || !isHovered())
			return;

		scrollOffset = Math.max(0, Math.min(filteredOptions.size() - maxVisibleItems, scrollOffset - amount));
	}

	@Override
	public boolean onScreen() {
		// Still on screen while the close animation plays out
		return isVisible || openProgress > 0f;
	}

	@Override
	public void onFocus() {
		if (isVisible) {
			isFocused = true;
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isVisible)
			return;
		if (button == ButtonType.LEFT) {
			if (!isHovered()) {
				hide();
				return;
			}
		}
		if (!isHovered())
			return;

		if (button == ButtonType.LEFT) {
			// Check if clicking on search input area
			int relativeY = (int) (mouse.y - bounds.getY());
			if (relativeY >= 0 && relativeY < SEARCH_HEIGHT) {
				takeFocus();
				clearSelection();
			}
		}
	}

	// Convenience methods for adding different types of commands
	public void addNodeCommand(String className, String displayName, String description) {
		CommandOption nodeCommand = new NodeCommandOption(className, displayName, description);
		addCommand(nodeCommand);
	}

	/** A node command that also matches the node's search aliases, e.g. "multiply" for Multiplication. */
	public void addNodeCommand(String className, String displayName, String description, String aliases) {
		CommandOption nodeCommand = new NodeCommandOption(className, displayName, description);
		if (aliases != null && !aliases.isBlank()) {
			nodeCommand.setKeywords(nodeCommand.getKeywords() + " " + aliases);
		}
		addCommand(nodeCommand);
	}

	public void addModuleCommand(String filePath, String displayName) {
		addModuleCommand(filePath, displayName, ModuleSource.PROJECT);
	}

	/** A module to import, ranked by where it comes from (see {@link #tier}). */
	public void addModuleCommand(String filePath, String displayName, ModuleSource source) {
		addCommand(new ModuleCommandOption(filePath, displayName, source));
	}

	private static boolean isLibrary(CommandOption option) {
		return option instanceof ModuleCommandOption module && module.source == ModuleSource.LIBRARY;
	}

	public void addMacroCommand(String macroName, String description, Runnable action) {
		CommandOption macroCommand = new MacroCommandOption(macroName, description, action);
		addCommand(macroCommand);
	}

	public void addSystemCommand(String commandName, String description, Runnable action) {
		CommandOption systemCommand = new SystemCommandOption(commandName, description, action);
		addCommand(systemCommand);
	}

	public void addAICommand(String commandName, String description, Runnable action) {
		CommandOption aiCommand = new AICommandOption(commandName, description, action);
		addCommand(aiCommand);
	}

	public void addToolCommand(String toolName, String filePath, Runnable action) {
		addCommand(new ToolCommandOption(toolName, filePath, action));
	}

	// Concrete command implementations
	private class NodeCommandOption extends CommandOption {
		private String className;

		public NodeCommandOption(String className, String displayName, String description) {
			super(displayName, description, ActionCategory.NODES, ActionPriority.NORMAL);
			this.className = className;
			setKeywords("node create add " + displayName.toLowerCase());
		}

		@Override
		public void execute() {
			// Implementation for Neu system
			if (Neu.mainNodeGraph != null) {
				Neu.mainNodeGraph.createHistoricRecord(true);
				Vector2D position = Neu.neu.cameras.get(0).getWorldMouse().clone()
						.add(new Vector2D(Math.random() * 100 - 50, Math.random() * 100 - 50));

				// Handle special module node types
				if (className.equals("module-input")) {
					new com.neoloom.main.NeuNode(Neu.neu, Neu.mainNodeGraph, position,
							(com.loom.graph.Node) new com.loom.graph.nodes.ModuleInputNode(Neu.mainNodeGraph.graph, "",
									String.class));
				} else if (className.equals("module-output")) {
					new com.neoloom.main.NeuNode(Neu.neu, Neu.mainNodeGraph, position,
							(com.loom.graph.Node) new com.loom.graph.nodes.ModuleOutputNode(Neu.mainNodeGraph.graph, "",
									String.class));
				} else {
					// Regular node creation
					new com.neoloom.main.NeuNode(Neu.neu, Neu.mainNodeGraph, position,
							(com.loom.graph.Node) com.loom.NodeLoader.createNewNode(className, Neu.mainNodeGraph.graph));
				}
			}
		}
	}

	private class ModuleCommandOption extends CommandOption {
		private String filePath;
		private final ModuleSource source;

		public ModuleCommandOption(String filePath, String displayName, ModuleSource source) {
			super(displayName, (source == ModuleSource.LIBRARY ? "Library module: " : "Import module: ") + displayName,
					ActionCategory.MODULES, ActionPriority.NORMAL);
			this.filePath = filePath;
			this.source = source == null ? ModuleSource.PROJECT : source;
			setKeywords("module import " + (this.source == ModuleSource.LIBRARY ? "library lib " : "")
					+ displayName.toLowerCase());
		}

		@Override
		public void execute() {
			// Implementation for Neu system
			if (Neu.neu != null) {
				Neu.neu.importModule(filePath, Neu.neu.cameras.get(0).getWorldMouse().clone());
			}
		}
	}

	private class MacroCommandOption extends CommandOption {
		private Runnable action;

		public MacroCommandOption(String name, String description, Runnable action) {
			super(name, description, ActionCategory.MACROS, ActionPriority.NORMAL);
			this.action = action;
			setKeywords("macro script " + name.toLowerCase());
		}

		@Override
		public void execute() {
			if (action != null) {
				action.run();
			}
		}
	}

	private class SystemCommandOption extends CommandOption {
		private Runnable action;

		public SystemCommandOption(String name, String description, Runnable action) {
			super(name, description, ActionCategory.SYSTEM, ActionPriority.HIGH);
			this.action = action;
			setKeywords("system command " + name.toLowerCase());
		}

		@Override
		public void execute() {
			if (action != null) {
				action.run();
			}
		}
	}

	private class ToolCommandOption extends CommandOption {
		private Runnable action;

		public ToolCommandOption(String name, String filePath, Runnable action) {
			super(name, "Run tool: " + filePath, ActionCategory.TOOLS, ActionPriority.NORMAL);
			this.action = action;
			setKeywords("tool run " + name.toLowerCase());
		}

		@Override
		public void execute() {
			if (action != null) {
				action.run();
			}
		}
	}

	private class AICommandOption extends CommandOption {
		private Runnable action;

		public AICommandOption(String name, String description, Runnable action) {
			super(name, description, ActionCategory.AI_ACTIONS, ActionPriority.HIGH);
			this.action = action;
			setKeywords("ai artificial intelligence " + name.toLowerCase());
			setShortcut("⌘AI");
		}

		@Override
		public void execute() {
			if (action != null) {
				action.run();
			}
		}
	}
}
