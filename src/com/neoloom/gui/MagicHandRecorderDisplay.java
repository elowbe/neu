package com.neoloom.gui;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Stack;


import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Settings;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.MagicHandRecorder;
import com.neoloom.main.Neu;

/**
 * Left-aligned utility panel for recording and playing back MagicHand
 * scripts. Sits beside the node graph and exposes Record / Stop / Clear
 * (opens a new Neu tab and switches to it) / Reset / Play controls along with
 * a live, fully-editable transcript of the
 * recorded commands.
 *
 * <p>The transcript is a real text editor: arrow-key navigation,
 * shift-extended selection, mouse click + drag selection, copy/cut/paste,
 * undo/redo, keyword-aware syntax highlighting, line numbers, an active
 * line highlight and an auto-scrolling cursor are all supported. Edits
 * made in the editor are pushed back into the {@link MagicHandRecorder}
 * via {@link MagicHandRecorder#setScript(String)} so playback / export
 * always reflect what the user sees on screen. Exported JSON also includes a
 * {@code modules} array (see {@link MagicHandRecorder#exportRecording(String, String)})
 * describing each {@code ModuleNode} referenced in the script (and baseline
 * graph): paths from {@code createmodule} are resolved on disk, a headless
 * {@code ModuleNode} is instantiated, and terminals are read from the live node
 * (see {@link MagicHandRecorder#exportRecording(String, String)}).</p>
 *
 * <p>While the recorder is actively recording the editor is read-only -
 * the recorder will overwrite the buffer continuously, and accepting
 * edits in that mode would just be confusing. Navigation and copy still
 * work, so the user can still observe and grab pieces of the recording
 * mid-flight.</p>
 */
public class MagicHandRecorderDisplay extends Display
		implements MagicHandRecorder.RecordListener, KeyListener {
	private static final long serialVersionUID = 1L;

	// --- layout ----------------------------------------------------------
	private static final int HEADER_HEIGHT = 88;
	private static final int FOOTER_HEIGHT = 44;
	private static final int PADDING = 12;
	private static final int BUTTON_HEIGHT = 32;
	private static final int BUTTON_GAP = 8;
	private static final int CORNER_RADIUS = 12;
	private static final int SCRIPT_INNER_PAD = 8;
	private static final String DEFAULT_MAGIC_HAND_EXPORT_FILENAME = "magic-hand-recording.json";

	// --- colors ----------------------------------------------------------
	private static final Color BACKGROUND = NeuUI.PANEL;
	private static final Color HEADER_BG = NeuUI.PANEL;
	private static final Color BORDER = NeuUI.HAIRLINE;
	private static final Color SCRIPT_BG = Colors.black;
	private static final Color GUTTER_BG = new Color(0x0B0B0D);
	private static final Color TEXT = NeuUI.TEXT;
	private static final Color TEXT_DIM = NeuUI.MUTED;
	private static final Color BUTTON_BG = new Color(0x21262D);
	private static final Color BUTTON_BG_HOVER = new Color(0x30363D);
	private static final Color RECORD_RED = new Color(0xDA3633);
	private static final Color RECORD_RED_HOVER = new Color(0xF85149);
	private static final Color PLAY_GREEN = new Color(0x238636);
	private static final Color PLAY_GREEN_HOVER = new Color(0x2EA043);
	private static final Color ACCENT = NeuUI.accent();
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private static final Color SELECTION_BG = new Color(0x264F78);
	private static final Color ACTIVE_LINE_BG = new Color(255, 255, 255, 12);

	// Token colors (loosely inspired by VS Code dark+).
	private static final Color C_COMMENT = new Color(0x6A9955);
	private static final Color C_STRING = new Color(0xCE9178);
	private static final Color C_REF = new Color(0x9CDCFE);
	private static final Color C_NUMBER = new Color(0xB5CEA8);
	private static final Color C_KW_CREATE = new Color(0x4EC9B0);
	private static final Color C_KW_FLOW = new Color(0x569CD6);
	private static final Color C_KW_SET = new Color(0xDCDCAA);
	private static final Color C_KW_DELETE = new Color(0xC586C0);
	private static final Color C_KW_REF = new Color(0x9CDCFE);

	private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
			"create", "createinput", "createoutput",
			"connect", "disconnect",
			"set", "setoptions", "setmoduletype", "setmodulelabel",
			"delete", "select", "selected", "byid", "node",
			"getid", "goto",
			// GraphScript surface syntax additions. JS-flavoured keywords are
			// highlighted with the flow colour, GraphScript builtins reuse
			// the existing function-call colours where they share names with
			// MagicHand commands above.
			"let", "const", "var", "function", "return",
			"if", "else", "while", "for", "of", "in",
			"true", "false", "null", "undefined",
			"break", "continue", "try", "catch", "finally", "throw", "new", "typeof",
			"createInput", "createOutput", "createModule",
			"setOptions", "setModuleType", "setModuleLabel", "setValue",
			"del", "deleteSelected"));

	// --- state -----------------------------------------------------------
	private final MagicHandRecorder recorder;
	private int width;
	private int height;
	private float pulseTimer;

	private final Rectangle recordButton = new Rectangle();
	private final Rectangle stopButton = new Rectangle();
	private final Rectangle clearButton = new Rectangle();
	private final Rectangle resetButton = new Rectangle();
	private final Rectangle playButton = new Rectangle();
	private final Rectangle exportButton = new Rectangle();
	private final Rectangle importButton = new Rectangle();
	private final Rectangle viewToggleButton = new Rectangle();
	private final Rectangle scriptArea = new Rectangle();

	private boolean recordHovered, stopHovered, clearHovered, resetHovered, playHovered, exportHovered,
			importHovered, viewToggleHovered;
	private boolean exportInProgress;
	private boolean importInProgress;

	// 0 = MagicHand transcript (recorder.getScript), 1 = GraphScript
	// transcript (recorder.getGraphScript). The editor maintains a single
	// `lines` buffer that mirrors whichever view is currently active; toggle
	// pushes any unsaved edits back to the recorder, swaps mode, and pulls
	// the other buffer in.
	private static final int VIEW_MAGIC_HAND = 0;
	private static final int VIEW_GRAPH_SCRIPT = 1;
	private int viewMode = VIEW_MAGIC_HAND;

	/** Last imported/exported dataset JSON; drives export defaults and footer; cleared by Clear. */
	private File datasetTrackedFile;
	private String datasetTrackedTriggerQuery = "";
	private String datasetTrackedThinking = "";
	private int scrollOffset;
	private int hScrollOffset;
	private int maxScrollOffset;
	private int maxHScrollOffset;

	private static final Cursor HAND_CURSOR = new Cursor(Cursor.HAND_CURSOR);
	private static final Cursor TEXT_CURSOR = new Cursor(Cursor.TEXT_CURSOR);

	// --- editor state ----------------------------------------------------
	// The buffer the user is editing. Kept in sync with the recorder via
	// syncFromRecorder() / pushToRecorder().
	private final List<String> lines = new ArrayList<>();
	private int cursorLine;
	private int cursorColumn;
	// Sticky column for vertical movement: when arrow-up/down would land
	// past the end of a shorter line, we clamp visually but remember the
	// "intended" column so the cursor snaps back out on longer lines.
	private int desiredColumn = -1;

	private int selStartLine = -1, selStartCol = -1;
	private int selEndLine = -1, selEndCol = -1;

	private boolean draggingSelection;
	private float cursorBlinkTimer;
	private boolean cursorBlinkOn = true;

	private String lastSyncedScript = "";

	private final Stack<EditorSnapshot> undoStack = new Stack<>();
	private final Stack<EditorSnapshot> redoStack = new Stack<>();
	private static final int MAX_UNDO_HISTORY = 200;
	private boolean undoTrackingEnabled = true;

	// Per-frame metrics (recomputed in drawScriptArea).
	private int lineHeight;
	private int charWidth;
	private int textOriginX;
	private int textOriginY;
	private int viewWidthPx;
	private int viewHeightPx;
	private int gutterW;

	public MagicHandRecorderDisplay(GraphicsPanel graphicsPanel, MagicHandRecorder recorder, int width, int height) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, width, height));
		this.recorder = recorder;
		this.width = width;
		this.height = height;
		bounds.size.x = width;
		bounds.size.y = height;
		movable = false;
		// Editing requires keyboard focus, so we accept focus on click.
		focusable = true;
		hoverable = true;
		visible = false;

		recorder.addListener(this);

		// Listen on the panel so we get key events whenever this display
		// holds focus. Tab handling is otherwise eaten by Swing's
		// focus-traversal logic.
		graphicsPanel.addKeyListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);

		syncFromRecorder();
	}

	public void resize(int width, int height) {
		this.width = Math.max(260, width);
		this.height = Math.max(260, height);
		bounds.size.x = this.width;
		bounds.size.y = this.height;
	}

	public MagicHandRecorder getRecorder() {
		return recorder;
	}

	@Override
	public void destroy() {
		try {
			graphicsPanel.removeKeyListener(this);
		} catch (Exception ignore) {
		}
		super.destroy();
	}

	private boolean isReadOnly() {
		return recorder.isRecording();
	}

	// --------------------------------------------------------------------
	// Drawing
	// --------------------------------------------------------------------
	@Override
	public void draw(Graphics2D g2d) {
		bounds.size.x = width;
		bounds.size.y = height;
		pulseTimer += 0.03f;
		motion.frame();
		NeuUI.hints(g2d);

		// Outer panel background
		NeuUI.shell(g2d, width, height);

		drawHeader(g2d);
		drawScriptArea(g2d);
		drawFooter(g2d);
	}

	private void drawHeader(Graphics2D g2d) {
		NeuUI.divider(g2d, 0, HEADER_HEIGHT, width);

		g2d.setFont(NeuUI.buttonFont());
		g2d.setColor(TEXT);
		String title = "Magic Hand Recorder";
		g2d.drawString(title, PADDING, PADDING + g2d.getFontMetrics().getAscent() - 2);

		boolean rec = recorder.isRecording();
		int dotX = width - PADDING - 12;
		int dotY = PADDING + 4;
		if (rec) {
			float pulse = (float) (0.5 + 0.5 * Math.sin(pulseTimer * 5));
			// Soft halo that breathes with the pulse
			g2d.setColor(NeuUI.withAlpha(NeuUI.DANGER, 0.25f * pulse));
			g2d.fillOval(dotX - 5, dotY - 5, 22, 22);
			g2d.setColor(NeuUI.withAlpha(NeuUI.DANGER, (160 + 95 * pulse) / 255f));
			g2d.fillOval(dotX, dotY, 12, 12);
			g2d.setColor(Colors.white);
			Font small = Fonts.FONT.deriveFont(10f);
			g2d.setFont(small);
			String lbl = "REC";
			int tw = g2d.getFontMetrics().stringWidth(lbl);
			g2d.drawString(lbl, dotX - tw - 6, dotY + 10);
		} else {
			g2d.setColor(NeuUI.DIM);
			g2d.fillOval(dotX, dotY, 12, 12);
		}

		// View toggle lives on the title row (top-right) so it doesn't
		// compete for width with the action buttons on smaller panels.
		int viewW = measureButton(g2d, "GraphScript");
		int viewH = 22;
		int viewX = Math.max(PADDING + 140, dotX - 6 - viewW);
		int viewY = PADDING - 2;
		viewToggleButton.setBounds(viewX, viewY, viewW, viewH);
		String viewLabel = viewMode == VIEW_GRAPH_SCRIPT ? "GraphScript" : "Magic Hand";
		drawButton(g2d, viewToggleButton, viewLabel, viewToggleHovered, ACCENT,
				new Color(Math.min(255, ACCENT.getRed() + 20),
						Math.min(255, ACCENT.getGreen() + 20),
						Math.min(255, ACCENT.getBlue() + 20)),
				Colors.white, true);

		int btnY = HEADER_HEIGHT - PADDING - BUTTON_HEIGHT;
		int x = PADDING;
		int recordW = layoutButton(recordButton, x, btnY, "Record");
		x += recordW + BUTTON_GAP;
		int stopW = layoutButton(stopButton, x, btnY, "Stop");
		x += stopW + BUTTON_GAP;
		int clearW = layoutButton(clearButton, x, btnY, "Clear");
		x += clearW + BUTTON_GAP;
		int resetW = layoutButton(resetButton, x, btnY, "Reset");
		x += resetW + BUTTON_GAP;
		int playW = measureButton(g2d, "Play");
		int exportW = measureButton(g2d, "Export");
		int importW = measureButton(g2d, "Import");
		playButton.setBounds(width - PADDING - playW, btnY, playW, BUTTON_HEIGHT);
		exportButton.setBounds(playButton.x - BUTTON_GAP - exportW, btnY, exportW, BUTTON_HEIGHT);
		importButton.setBounds(exportButton.x - BUTTON_GAP - importW, btnY, importW, BUTTON_HEIGHT);

		drawButton(g2d, recordButton, rec ? "Recording" : "Record", recordHovered, rec ? RECORD_RED : BUTTON_BG,
				rec ? RECORD_RED_HOVER : BUTTON_BG_HOVER, rec ? Colors.white : TEXT, true);
		drawButton(g2d, stopButton, "Stop", stopHovered, BUTTON_BG, BUTTON_BG_HOVER, TEXT, !rec);
		drawButton(g2d, clearButton, "Clear", clearHovered, BUTTON_BG, BUTTON_BG_HOVER, TEXT, false);
		boolean resetAvailable = recorder.getOriginalGraphState() != null;
		Color resetBg = resetAvailable ? BUTTON_BG : new Color(0x161B22);
		Color resetBgHover = resetAvailable ? BUTTON_BG_HOVER : new Color(0x1C2128);
		Color resetFg = resetAvailable ? TEXT : TEXT_DIM;
		drawButton(g2d, resetButton, "Reset", resetHovered && resetAvailable, resetBg, resetBgHover, resetFg, false);
		drawButton(g2d, importButton, "Import", importHovered, BUTTON_BG, BUTTON_BG_HOVER, TEXT, false);
		drawButton(g2d, exportButton, "Export", exportHovered, BUTTON_BG, BUTTON_BG_HOVER, TEXT, false);
		drawButton(g2d, playButton, "Play", playHovered, PLAY_GREEN, PLAY_GREEN_HOVER, Colors.white, false);
	}

	private int layoutButton(Rectangle target, int x, int y, String label) {
		int w = measureButton(label);
		target.setBounds(x, y, w, BUTTON_HEIGHT);
		return w;
	}

	private int measureButton(String label) {
		int approx = label.length() * 9 + 24;
		return Math.max(72, approx);
	}

	private int measureButton(Graphics2D g2d, String label) {
		Font f = Fonts.FONT.deriveFont(Font.BOLD, 12f);
		FontMetrics fm = g2d.getFontMetrics(f);
		return Math.max(72, fm.stringWidth(label) + 24);
	}

	private void drawButton(Graphics2D g2d, Rectangle r, String text, boolean hovered, Color base, Color hover,
			Color textColor, boolean filled) {
		NeuUI.ButtonStyle style;
		if (base == RECORD_RED) {
			style = NeuUI.ButtonStyle.DANGER_FILLED;
		} else if (base == PLAY_GREEN) {
			style = NeuUI.ButtonStyle.PRIMARY;
		} else {
			style = NeuUI.ButtonStyle.SECONDARY;
		}
		boolean enabled = textColor != TEXT_DIM;
		NeuUI.button(g2d, r, text, null, style, motion.hover("button:" + r.x + "," + r.y, hovered), enabled);
	}

	private void drawPlayIcon(Graphics2D g2d, Rectangle r) {
		int size = 8;
		int cy = r.y + r.height / 2;
		int cx = r.x + 12;
		Polygon tri = new Polygon();
		tri.addPoint(cx - size / 2, cy - size / 2);
		tri.addPoint(cx - size / 2, cy + size / 2);
		tri.addPoint(cx + size / 2, cy);
		g2d.setColor(new Color(255, 255, 255, 90));
		g2d.fillPolygon(tri);
	}

	private void drawScriptArea(Graphics2D g2d) {
		int x = PADDING;
		int y = HEADER_HEIGHT + PADDING;
		int w = width - PADDING * 2;
		int h = height - HEADER_HEIGHT - FOOTER_HEIGHT - PADDING * 2;
		scriptArea.setBounds(x, y, w, h);

		NeuUI.card(g2d, new Rectangle(x, y, w, h));

		// Defensive: a single empty line is the canonical "empty" state so
		// the cursor always has something to attach to.
		if (lines.isEmpty()) {
			lines.add("");
		}

		Font monoFont = Fonts.FONT.deriveFont(11f);
		g2d.setFont(monoFont);
		FontMetrics fm = g2d.getFontMetrics();
		lineHeight = fm.getHeight();
		charWidth = fm.charWidth('M');

		int gutterDigits = String.valueOf(Math.max(lines.size(), 1)).length();
		gutterW = Math.max(28, fm.charWidth('0') * gutterDigits + 16);

		textOriginX = x + gutterW + SCRIPT_INNER_PAD;
		textOriginY = y + SCRIPT_INNER_PAD;
		// Reserve a few pixels on the right for the vertical scroll bar.
		viewWidthPx = w - gutterW - SCRIPT_INNER_PAD - 14;
		viewHeightPx = h - SCRIPT_INNER_PAD * 2;

		clampCursor();

		// Vertical scroll metrics
		int totalHeight = lines.size() * lineHeight;
		maxScrollOffset = Math.max(0, totalHeight - viewHeightPx);

		// Horizontal scroll metrics: width is the longest line in chars.
		int maxLineChars = 0;
		for (String l : lines) {
			if (l.length() > maxLineChars) {
				maxLineChars = l.length();
			}
		}
		int contentWidthPx = maxLineChars * charWidth + 4;
		maxHScrollOffset = Math.max(0, contentWidthPx - viewWidthPx);

		// While actively recording and not editing, stick to the bottom so
		// new commands stay on screen.
		if (recorder.isRecording() && !isFocused()) {
			scrollOffset = maxScrollOffset;
		}

		if (isFocused() && !isReadOnly()) {
			ensureCursorVisible();
		}

		scrollOffset = clampInt(scrollOffset, 0, maxScrollOffset);
		hScrollOffset = clampInt(hScrollOffset, 0, maxHScrollOffset);

		java.awt.Shape oldClip = g2d.getClip();
		g2d.clip(NeuUI.round(new Rectangle(x + 1, y + 1, w - 2, h - 2), NeuUI.CARD_ARC - 2));

		// Gutter background
		g2d.setColor(GUTTER_BG);
		g2d.fillRect(x + 1, y + 1, gutterW, h - 2);
		g2d.setColor(NeuUI.DIVIDER);
		g2d.drawLine(x + gutterW, y + 1, x + gutterW, y + h - 1);

		// Empty placeholder shown only when the buffer is truly empty and
		// the user isn't actively interacting with the editor.
		boolean isEmpty = lines.size() == 1 && lines.get(0).isEmpty();
		if (isEmpty && !isFocused()) {
			g2d.setColor(TEXT_DIM);
			g2d.setFont(Fonts.FONT.deriveFont(Font.ITALIC, 12f));
			String langLabel = viewMode == VIEW_GRAPH_SCRIPT ? "GraphScript" : "Magic Hand";
			String empty = isReadOnly()
					? "Press Record to capture editor actions..."
					: "Click here to type a " + langLabel + " script";
			int tw = g2d.getFontMetrics().stringWidth(empty);
			g2d.drawString(empty, x + (w - tw) / 2, y + h / 2);
			g2d.setClip(oldClip);
			return;
		}

		// Restore mono font for the editor body.
		g2d.setFont(monoFont);

		// Active-line highlight (under the cursor's row).
		if (isFocused()) {
			int activeY = textOriginY + cursorLine * lineHeight - scrollOffset;
			if (activeY + lineHeight >= y && activeY <= y + h) {
				g2d.setColor(ACTIVE_LINE_BG);
				g2d.fillRect(x + gutterW + 1, activeY, w - gutterW - 2, lineHeight);
			}
		}

		// Selection background (drawn beneath the text).
		drawSelection(g2d);

		for (int i = 0; i < lines.size(); i++) {
			int ly = textOriginY + i * lineHeight - scrollOffset;
			if (ly + lineHeight < y || ly > y + h) {
				continue;
			}
			int textBaseY = ly + fm.getAscent();
			// Line number
			String num = String.valueOf(i);
			int nw = fm.stringWidth(num);
			boolean isActive = (i == cursorLine && isFocused());
			g2d.setColor(isActive ? new Color(0xC8C8C8) : TEXT_DIM);
			g2d.drawString(num, x + gutterW - nw - 6, textBaseY);

			// Tokenized line text, offset by hScrollOffset.
			drawTokenizedLine(g2d, lines.get(i), textOriginX - hScrollOffset, textBaseY);
		}

		// Cursor (vertical bar).
		if (isFocused() && cursorBlinkOn && !hasSelection()) {
			int cx = textOriginX + cursorColumn * charWidth - hScrollOffset;
			int cy = textOriginY + cursorLine * lineHeight - scrollOffset;
			if (cy + lineHeight >= y && cy <= y + h
					&& cx >= textOriginX - 1 && cx <= x + w - 8) {
				g2d.setColor(isReadOnly() ? new Color(255, 255, 255, 100) : Colors.white);
				g2d.fillRect(cx, cy + 2, 2, lineHeight - 4);
			}
		}

		// Vertical scrollbar
		if (maxScrollOffset > 0) {
			int barH = Math.max(20, (int) ((float) viewHeightPx / Math.max(1, totalHeight) * h));
			int barY = y + (int) ((float) scrollOffset / Math.max(1, maxScrollOffset) * (h - barH));
			NeuUI.scrollThumb(g2d, x + w - 6, barY + 2, barH - 4);
		}

		// Horizontal scrollbar
		if (maxHScrollOffset > 0) {
			int barW = Math.max(20, (int) ((float) viewWidthPx / Math.max(1, contentWidthPx) * (w - gutterW - 10)));
			int barX = x + gutterW + 4
					+ (int) ((float) hScrollOffset / Math.max(1, maxHScrollOffset) * (w - gutterW - 10 - barW));
			g2d.setColor(new Color(255, 255, 255, 50));
			g2d.fillRoundRect(barX, y + h - 6, barW, 4, 4, 4);
		}

		g2d.setClip(oldClip);
	}

	private void drawSelection(Graphics2D g2d) {
		if (!hasSelection()) {
			return;
		}
		int s1Line, s1Col, s2Line, s2Col;
		if (selStartLine < selEndLine || (selStartLine == selEndLine && selStartCol <= selEndCol)) {
			s1Line = selStartLine;
			s1Col = selStartCol;
			s2Line = selEndLine;
			s2Col = selEndCol;
		} else {
			s1Line = selEndLine;
			s1Col = selEndCol;
			s2Line = selStartLine;
			s2Col = selStartCol;
		}
		g2d.setColor(SELECTION_BG);
		for (int li = s1Line; li <= s2Line && li < lines.size(); li++) {
			String line = lines.get(li);
			int lineLen = line.length();
			int from, to;
			if (li == s1Line) {
				from = Math.min(s1Col, lineLen);
				to = (li == s2Line) ? Math.min(s2Col, lineLen) : lineLen;
			} else if (li == s2Line) {
				from = 0;
				to = Math.min(s2Col, lineLen);
			} else {
				from = 0;
				to = lineLen;
			}
			int sx = textOriginX + from * charWidth - hScrollOffset;
			int ex = textOriginX + to * charWidth - hScrollOffset;
			// Visualise the line break as a small selected gap so multi-line
			// selections clearly include the intervening newline.
			if (li < s2Line) {
				ex += charWidth / 2;
			}
			int sy = textOriginY + li * lineHeight - scrollOffset;
			if (sy + lineHeight < scriptArea.y || sy > scriptArea.y + scriptArea.height) {
				continue;
			}
			g2d.fillRect(sx, sy + 2, Math.max(1, ex - sx), lineHeight - 4);
		}
	}

	/**
	 * Walks the line and emits coloured runs based on a simple, line-local
	 * tokenization of the MagicHand command grammar.
	 */
	private void drawTokenizedLine(Graphics2D g2d, String line, int x, int y) {
		if (line.isEmpty()) {
			return;
		}
		String trimmed = line.trim();
		if (trimmed.startsWith("#")) {
			g2d.setColor(C_COMMENT);
			drawAtFixedPitch(g2d, line, x, y);
			return;
		}
		int i = 0;
		int curX = x;
		final int n = line.length();
		while (i < n) {
			char c = line.charAt(i);
			if (Character.isWhitespace(c)) {
				int j = i;
				while (j < n && Character.isWhitespace(line.charAt(j))) {
					j++;
				}
				curX += (j - i) * charWidth;
				i = j;
				continue;
			}
			if (c == '"') {
				int j = i + 1;
				while (j < n) {
					char cc = line.charAt(j);
					if (cc == '\\' && j + 1 < n) {
						j += 2;
						continue;
					}
					if (cc == '"') {
						j++;
						break;
					}
					j++;
				}
				String tok = line.substring(i, j);
				g2d.setColor(C_STRING);
				drawAtFixedPitch(g2d, tok, curX, y);
				curX += tok.length() * charWidth;
				i = j;
				continue;
			}
			if (c == '@') {
				int j = i + 1;
				while (j < n && Character.isDigit(line.charAt(j))) {
					j++;
				}
				String tok = line.substring(i, j);
				g2d.setColor(C_REF);
				drawAtFixedPitch(g2d, tok, curX, y);
				curX += tok.length() * charWidth;
				i = j;
				continue;
			}
			boolean isNegativeNumber = c == '-' && i + 1 < n && Character.isDigit(line.charAt(i + 1));
			if (Character.isDigit(c) || isNegativeNumber) {
				int j = i + 1;
				while (j < n && (Character.isDigit(line.charAt(j)) || line.charAt(j) == '.')) {
					j++;
				}
				String tok = line.substring(i, j);
				g2d.setColor(C_NUMBER);
				drawAtFixedPitch(g2d, tok, curX, y);
				curX += tok.length() * charWidth;
				i = j;
				continue;
			}
			if (Character.isLetter(c) || c == '_') {
				int j = i + 1;
				while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) {
					j++;
				}
				String tok = line.substring(i, j);
				Color color = colorForKeyword(tok);
				g2d.setColor(color);
				drawAtFixedPitch(g2d, tok, curX, y);
				curX += tok.length() * charWidth;
				i = j;
				continue;
			}
			// Single non-letter char (e.g., punctuation we don't classify).
			g2d.setColor(TEXT);
			drawAtFixedPitch(g2d, String.valueOf(c), curX, y);
			curX += charWidth;
			i++;
		}
	}

	/**
	 * Draws a string at a fixed cell pitch so x positions stay perfectly
	 * aligned with cursor / selection math (which assumes monospaced
	 * column widths).
	 */
	private void drawAtFixedPitch(Graphics2D g2d, String s, int x, int y) {
		for (int k = 0; k < s.length(); k++) {
			g2d.drawString(String.valueOf(s.charAt(k)), x + k * charWidth, y);
		}
	}

	private Color colorForKeyword(String tok) {
		// Keep the existing case-insensitive match for the MagicHand keyword
		// surface, but also recognise the camelCased GraphScript builtins
		// ("createInput", "setOptions", ...) by matching against the original
		// token first.
		if (!KEYWORDS.contains(tok) && !KEYWORDS.contains(tok.toLowerCase())) {
			return TEXT;
		}
		String lower = tok.toLowerCase();
		if (lower.startsWith("create")) {
			return C_KW_CREATE;
		}
		if (lower.equals("connect") || lower.equals("disconnect")) {
			return C_KW_FLOW;
		}
		if (lower.equals("set") || lower.startsWith("setoptions") || lower.startsWith("setmodule")
				|| lower.equals("setvalue") || lower.equals("setmoduletype")
				|| lower.equals("setmodulelabel")) {
			return C_KW_SET;
		}
		if (lower.equals("delete") || lower.equals("del") || lower.equals("deleteselected")
				|| lower.equals("select") || lower.equals("selected")
				|| lower.equals("byid") || lower.equals("node")) {
			return C_KW_DELETE;
		}
		if (lower.equals("getid") || lower.equals("goto")) {
			return C_KW_REF;
		}
		// GraphScript / JS-flavoured control words: let / const / var,
		// function / return, if / else / while / for / of / in,
		// true / false / null / undefined, break / continue / try / catch /
		// finally / throw / new / typeof — all rendered with the flow
		// colour so they read as language scaffolding rather than as
		// MagicHand commands.
		return C_KW_FLOW;
	}

	private void drawFooter(Graphics2D g2d) {
		int y = height - FOOTER_HEIGHT;
		NeuUI.divider(g2d, 0, y, width);

		g2d.setFont(NeuUI.smallFont());
		FontMetrics fm = g2d.getFontMetrics();
		g2d.setColor(NeuUI.DIM);
		int count = viewMode == VIEW_GRAPH_SCRIPT
				? recorder.getGraphScriptCommands().size()
				: recorder.getCommands().size();
		String mode;
		if (recorder.isRecording()) {
			mode = "Recording";
		} else if (isFocused()) {
			mode = "Editing";
		} else {
			mode = "Idle";
		}
		String viewLabel = viewMode == VIEW_GRAPH_SCRIPT ? "GraphScript" : "Magic Hand";
		String unit = viewMode == VIEW_GRAPH_SCRIPT
				? (count == 1 ? " line" : " lines")
				: (count == 1 ? " command" : " commands");
		String status = mode + "  -  View: " + viewLabel + "  -  Ln " + (cursorLine + 1)
				+ ", Col " + (cursorColumn + 1) + "  -  " + count + unit;
		g2d.drawString(status, PADDING, y + 16);

		String hint = "Ctrl+M to toggle";
		int hw = fm.stringWidth(hint);
		g2d.drawString(hint, width - PADDING - hw, y + 16);

		String filePart = datasetTrackedFile != null ? datasetTrackedFile.getName() : "-";
		String fileLine = "File: " + filePart;
		fileLine = truncateToWidth(fileLine, fm, width - PADDING * 2);
		g2d.drawString(fileLine, PADDING, y + 32);
	}

	private static String truncateToWidth(String s, FontMetrics fm, int maxW) {
		if (s.isEmpty() || fm.stringWidth(s) <= maxW) {
			return s;
		}
		final String ell = "...";
		int ellW = fm.stringWidth(ell);
		if (maxW <= ellW + 8) {
			return ell;
		}
		for (int n = s.length(); n >= 1; n--) {
			String t = s.substring(0, n) + ell;
			if (fm.stringWidth(t) <= maxW) {
				return t;
			}
		}
		return ell;
	}

	private void clearDatasetFileTracking() {
		datasetTrackedFile = null;
		datasetTrackedTriggerQuery = "";
		datasetTrackedThinking = "";
	}

	// --------------------------------------------------------------------
	// Sync with recorder
	// --------------------------------------------------------------------
	/**
	 * Returns the recorder's transcript for the currently active view —
	 * MagicHand commands when {@link #viewMode} is {@link #VIEW_MAGIC_HAND},
	 * GraphScript code when it is {@link #VIEW_GRAPH_SCRIPT}.
	 */
	private String currentRecorderScript() {
		return viewMode == VIEW_GRAPH_SCRIPT ? recorder.getGraphScript() : recorder.getScript();
	}

	private void writeCurrentToRecorder(String script) {
		if (viewMode == VIEW_GRAPH_SCRIPT) {
			recorder.setGraphScript(script);
		} else {
			recorder.setScript(script);
		}
	}

	private void syncFromRecorder() {
		String script = currentRecorderScript();
		lines.clear();
		if (script.isEmpty()) {
			lines.add("");
		} else {
			for (String line : script.split("\n", -1)) {
				lines.add(line);
			}
		}
		lastSyncedScript = script;
		clampCursor();
		clearSelection();
	}

	private void pushToRecorder() {
		String script = joinLines();
		if (script.equals(lastSyncedScript)) {
			return;
		}
		lastSyncedScript = script;
		writeCurrentToRecorder(script);
	}

	/**
	 * Swaps the editor between the MagicHand and GraphScript transcripts.
	 * Any pending edits to the current view are pushed back to the recorder
	 * first so the swap doesn't drop work, then the editor reloads from the
	 * other transcript with a clean cursor / undo history (history isn't
	 * portable across the two surface syntaxes).
	 */
	private void toggleViewMode() {
		pushToRecorder();
		viewMode = (viewMode == VIEW_GRAPH_SCRIPT) ? VIEW_MAGIC_HAND : VIEW_GRAPH_SCRIPT;
		scrollOffset = 0;
		hScrollOffset = 0;
		cursorLine = 0;
		cursorColumn = 0;
		clearSelection();
		undoStack.clear();
		redoStack.clear();
		syncFromRecorder();
	}

	private String joinLines() {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < lines.size(); i++) {
			if (i > 0) {
				sb.append('\n');
			}
			sb.append(lines.get(i));
		}
		return sb.toString();
	}

	// --------------------------------------------------------------------
	// Interaction
	// --------------------------------------------------------------------
	@Override
	public void think(Float delta) {
		setCamera(graphicsPanel.getCamera(1));
		if (!visible || hidden) {
			recordHovered = stopHovered = clearHovered = resetHovered = playHovered = exportHovered = importHovered = viewToggleHovered = false;
			draggingSelection = false;
			return;
		}

		// Cursor blink
		cursorBlinkTimer += delta;
		if (cursorBlinkTimer >= 0.5f) {
			cursorBlinkOn = !cursorBlinkOn;
			cursorBlinkTimer = 0;
		}

		// External sync. The recorder is the source of truth when the user
		// isn't actively editing, or when the recorder is recording (which
		// makes the editor read-only).
		if (!isFocused() || isReadOnly()) {
			String script = currentRecorderScript();
			if (!script.equals(lastSyncedScript)) {
				syncFromRecorder();
			}
		}

		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		recordHovered = recordButton.contains(mouse.x, mouse.y);
		stopHovered = stopButton.contains(mouse.x, mouse.y);
		clearHovered = clearButton.contains(mouse.x, mouse.y);
		resetHovered = resetButton.contains(mouse.x, mouse.y) && recorder.getOriginalGraphState() != null;
		playHovered = playButton.contains(mouse.x, mouse.y);
		exportHovered = exportButton.contains(mouse.x, mouse.y);
		importHovered = importButton.contains(mouse.x, mouse.y);
		viewToggleHovered = viewToggleButton.contains(mouse.x, mouse.y);

		boolean overScript = scriptArea.contains(mouse.x, mouse.y);
		if (recordHovered || stopHovered || clearHovered || resetHovered || playHovered || exportHovered
				|| importHovered || viewToggleHovered) {
			hoverCursor = HAND_CURSOR;
		} else if (overScript) {
			hoverCursor = TEXT_CURSOR;
		} else {
			hoverCursor = null;
		}

		// Drag-select while the left button was pressed in the script area.
		// We key off draggingSelection (cleared on mouse up) plus the shared
		// mouseHold bit so stray drifts without a paired release don't leave
		// the latch stuck indefinitely.
		if (draggingSelection && isMouseHold()) {
			updateCursorAtMouse(mouse, true);
			cursorBlinkOn = true;
			cursorBlinkTimer = 0;
		}
		if (!isMouseHold()) {
			draggingSelection = false;
		}
	}

	@Override
	public void onFocus() {
		cursorBlinkOn = true;
		cursorBlinkTimer = 0;
	}

	@Override
	public void onScroll(Vector2D mouseIgnored, int amount) {
		if (!visible || hidden) {
			return;
		}
		
		amount *= -1;
		Vector2D rel = getCamera().getWorldMouse().sub(bounds.position);
		if (scriptArea.contains(rel.x, rel.y)) {
			scrollOffset = clampInt(scrollOffset + amount * 18, 0, maxScrollOffset);
		}
	}

	@Override
	public void onMouseDown(Vector2D ignored, ButtonType button) {
		if (!visible || hidden || button != ButtonType.LEFT) {
			return;
		}
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		if (!pointInPanel(mouse)) {
			return;
		}
		if (recordButton.contains(mouse.x, mouse.y)) {
			if (recorder.isRecording()) {
				recorder.stop();
			} else {
				recorder.start();
			}
			return;
		}
		if (stopButton.contains(mouse.x, mouse.y)) {
			recorder.stop();
			return;
		}
		if (clearButton.contains(mouse.x, mouse.y)) {
			if (graphicsPanel instanceof Neu) {
				((Neu) graphicsPanel).createNewFile();
				recorder.setNodeGraph(Neu.mainNodeGraph);
			}
			recorder.clear();
			clearDatasetFileTracking();
			scrollOffset = 0;
			hScrollOffset = 0;
			cursorLine = 0;
			cursorColumn = 0;
			// Pull the cleared buffer through immediately - clicking the
			// button focuses the editor, so the lazy sync in think() would
			// otherwise leave a stale view on screen.
			syncFromRecorder();
			undoStack.clear();
			redoStack.clear();
			return;
		}
		if (resetButton.contains(mouse.x, mouse.y)) {
			if (recorder.getOriginalGraphState() != null) {
				recorder.restoreOriginalGraph();
			}
			return;
		}
		if (playButton.contains(mouse.x, mouse.y)) {
			// Make sure the recorder has the user's latest edits before
			// playback kicks off.
			pushToRecorder();
			if (viewMode == VIEW_GRAPH_SCRIPT) {
				recorder.playbackGraphScript();
			} else {
				recorder.playback();
			}
			return;
		}
		if (exportButton.contains(mouse.x, mouse.y)) {
			pushToRecorder();
			exportRecording();
			return;
		}
		if (importButton.contains(mouse.x, mouse.y)) {
			importRecording();
			return;
		}
		if (viewToggleButton.contains(mouse.x, mouse.y)) {
			toggleViewMode();
			return;
		}
		if (scriptArea.contains(mouse.x, mouse.y)) {
			// Display#setMouseHold is normally only asserted for bordered
			// windows (see Display.mouseDown), so plain clicks here never flip
			// mouseHold to true — isMouseHold() would stay false, our think()
			// drag loop would tear down draggingSelection instantly, and
			// click-drag selection would silently never run. Track the grab
			// explicitly alongside the scripted drag latch.
			setMouseHold(true);
			updateCursorAtMouse(mouse, false);
			draggingSelection = true;
			cursorBlinkOn = true;
			cursorBlinkTimer = 0;
		}
	}

	@Override
	public void onMouseUp(Vector2D ignored, ButtonType button) {
		if (button == ButtonType.LEFT) {
			draggingSelection = false;
		}
	}

	private void updateCursorAtMouse(Vector2D mouse, boolean extendSelection) {
		if (charWidth <= 0 || lineHeight <= 0 || lines.isEmpty()) {
			return;
		}
		int relY = (int) (mouse.y - textOriginY) + scrollOffset;
		int line = clampInt(relY / lineHeight, 0, lines.size() - 1);
		int relX = (int) (mouse.x - textOriginX) + hScrollOffset;
		int col = Math.round((float) relX / charWidth);
		col = clampInt(col, 0, lines.get(line).length());
		if (extendSelection) {
			if (!hasSelection()) {
				selStartLine = cursorLine;
				selStartCol = cursorColumn;
			}
			cursorLine = line;
			cursorColumn = col;
			selEndLine = cursorLine;
			selEndCol = cursorColumn;
		} else {
			cursorLine = line;
			cursorColumn = col;
			clearSelection();
			selStartLine = cursorLine;
			selStartCol = cursorColumn;
			selEndLine = cursorLine;
			selEndCol = cursorColumn;
		}
		desiredColumn = -1;
	}

	private boolean pointInPanel(Vector2D mouse) {
		return mouse.x >= 0 && mouse.y >= 0 && mouse.x <= width && mouse.y <= height;
	}

	// --------------------------------------------------------------------
	// Keyboard
	// --------------------------------------------------------------------
	@Override
	public void keyTyped(KeyEvent e) {
		// Handled in keyPressed for consistent modifier handling.
	}

	@Override
	public void keyReleased(KeyEvent e) {
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (!isFocused() || !visible || hidden) {
			return;
		}

		boolean ctrlOrMeta = Settings.isMac() ? e.isMetaDown() : e.isControlDown();
		boolean shift = e.isShiftDown();
		int code = e.getKeyCode();

		// Wake the cursor blink so the user gets immediate feedback.
		cursorBlinkOn = true;
		cursorBlinkTimer = 0;

		if (ctrlOrMeta && handleControlCombo(code, shift)) {
			return;
		}

		switch (code) {
		case KeyEvent.VK_ESCAPE:
			// First press clears selection, second press releases focus so
			// global shortcuts (e.g. Ctrl+M to toggle this panel) work
			// again. The recorder display is on a different camera than
			// the world, so keeping focus blocks those shortcuts in Neu.
			if (hasSelection()) {
				clearSelection();
			} else {
				Display.setFocused(null);
			}
			return;
		case KeyEvent.VK_LEFT:
			moveCursorLeft(shift, ctrlOrMeta);
			return;
		case KeyEvent.VK_RIGHT:
			moveCursorRight(shift, ctrlOrMeta);
			return;
		case KeyEvent.VK_UP:
			moveCursorUp(shift);
			return;
		case KeyEvent.VK_DOWN:
			moveCursorDown(shift);
			return;
		case KeyEvent.VK_HOME:
			moveCursorHome(shift, ctrlOrMeta);
			return;
		case KeyEvent.VK_END:
			moveCursorEnd(shift, ctrlOrMeta);
			return;
		case KeyEvent.VK_PAGE_UP:
			pageMove(-1, shift);
			return;
		case KeyEvent.VK_PAGE_DOWN:
			pageMove(1, shift);
			return;
		}

		if (isReadOnly()) {
			// Below this line are all mutations - block them while the
			// recorder is overwriting the buffer.
			return;
		}

		switch (code) {
		case KeyEvent.VK_BACK_SPACE:
			handleBackspace();
			return;
		case KeyEvent.VK_DELETE:
			handleDelete();
			return;
		case KeyEvent.VK_ENTER:
			handleEnter();
			return;
		case KeyEvent.VK_TAB:
			handleTab(shift);
			return;
		}

		// Plain character input.
		if (!ctrlOrMeta && !e.isAltDown()) {
			char c = e.getKeyChar();
			if (c != KeyEvent.CHAR_UNDEFINED && c >= 32 && c != 127) {
				handleTextInput(c);
			}
		}
	}

	private boolean handleControlCombo(int code, boolean shift) {
		switch (code) {
		case KeyEvent.VK_A:
			selectAll();
			return true;
		case KeyEvent.VK_C:
			copy();
			return true;
		case KeyEvent.VK_X:
			if (!isReadOnly()) {
				cut();
			} else {
				copy();
			}
			return true;
		case KeyEvent.VK_V:
			if (!isReadOnly()) {
				paste();
			}
			return true;
		case KeyEvent.VK_Z:
			if (!isReadOnly()) {
				if (shift) {
					redo();
				} else {
					undo();
				}
			}
			return true;
		case KeyEvent.VK_Y:
			if (!isReadOnly()) {
				redo();
			}
			return true;
		case KeyEvent.VK_HOME:
			moveCursorTopOfFile(shift);
			return true;
		case KeyEvent.VK_END:
			moveCursorEndOfFile(shift);
			return true;
		case KeyEvent.VK_LEFT:
			moveCursorLeft(shift, true);
			return true;
		case KeyEvent.VK_RIGHT:
			moveCursorRight(shift, true);
			return true;
		}
		// Don't claim the event - lets things like Ctrl+M (toggle visible)
		// reach other listeners.
		return false;
	}

	// --- text editing ---------------------------------------------------
	private void handleTextInput(char c) {
		saveUndoState();
		if (hasSelection()) {
			deleteSelection();
		}
		String currentLine = currentLine();
		String newLine = currentLine.substring(0, cursorColumn) + c + currentLine.substring(cursorColumn);
		lines.set(cursorLine, newLine);
		cursorColumn++;
		desiredColumn = -1;
		clearSelection();
		pushToRecorder();
	}

	private void handleEnter() {
		saveUndoState();
		if (hasSelection()) {
			deleteSelection();
		}
		int spliceLine = cursorLine;
		String currentLine = currentLine();
		String before = currentLine.substring(0, cursorColumn);
		String after = currentLine.substring(cursorColumn);
		lines.set(cursorLine, before);
		lines.add(cursorLine + 1, after);
		cursorLine++;
		cursorColumn = 0;
		desiredColumn = -1;
		clearSelection();
		// Splitting line K into K + (K+1) shifts all later refs by +1 and
		// preserves any ref to K.
		applySplice(spliceLine, spliceLine + 1, 2);
		pushToRecorder();
	}

	private void handleTab(boolean shift) {
		saveUndoState();
		if (shift) {
			// Outdent: remove up to 4 leading spaces from every selected line
			int from = hasSelection() ? Math.min(selStartLine, selEndLine) : cursorLine;
			int to = hasSelection() ? Math.max(selStartLine, selEndLine) : cursorLine;
			for (int li = from; li <= to; li++) {
				String l = lines.get(li);
				int strip = 0;
				while (strip < 4 && strip < l.length() && l.charAt(strip) == ' ') {
					strip++;
				}
				if (strip > 0) {
					lines.set(li, l.substring(strip));
					if (li == cursorLine) {
						cursorColumn = Math.max(0, cursorColumn - strip);
					}
				}
			}
		} else if (hasSelection() && Math.min(selStartLine, selEndLine) != Math.max(selStartLine, selEndLine)) {
			// Block indent
			int from = Math.min(selStartLine, selEndLine);
			int to = Math.max(selStartLine, selEndLine);
			for (int li = from; li <= to; li++) {
				lines.set(li, "    " + lines.get(li));
			}
			if (cursorLine >= from && cursorLine <= to) {
				cursorColumn += 4;
			}
		} else {
			if (hasSelection()) {
				deleteSelection();
			}
			String currentLine = currentLine();
			String newLine = currentLine.substring(0, cursorColumn) + "    " + currentLine.substring(cursorColumn);
			lines.set(cursorLine, newLine);
			cursorColumn += 4;
		}
		desiredColumn = -1;
		clearSelection();
		pushToRecorder();
	}

	private void handleBackspace() {
		if (hasSelection()) {
			saveUndoState();
			deleteSelection();
			pushToRecorder();
			return;
		}
		if (cursorColumn > 0) {
			saveUndoState();
			String currentLine = currentLine();
			lines.set(cursorLine,
					currentLine.substring(0, cursorColumn - 1) + currentLine.substring(cursorColumn));
			cursorColumn--;
			desiredColumn = -1;
			pushToRecorder();
		} else if (cursorLine > 0) {
			saveUndoState();
			int removedLine = cursorLine;
			String currentLine = currentLine();
			cursorLine--;
			cursorColumn = lines.get(cursorLine).length();
			lines.set(cursorLine, lines.get(cursorLine) + currentLine);
			lines.remove(cursorLine + 1);
			desiredColumn = -1;
			// Joining line K into K-1 deletes line K. Refs > K shift down,
			// refs to K fall back to the surviving merged line K-1.
			applySplice(removedLine, removedLine + 1, 0);
			pushToRecorder();
		}
	}

	private void handleDelete() {
		if (hasSelection()) {
			saveUndoState();
			deleteSelection();
			pushToRecorder();
			return;
		}
		String currentLine = currentLine();
		if (cursorColumn < currentLine.length()) {
			saveUndoState();
			lines.set(cursorLine,
					currentLine.substring(0, cursorColumn) + currentLine.substring(cursorColumn + 1));
			pushToRecorder();
		} else if (cursorLine < lines.size() - 1) {
			saveUndoState();
			int removedLine = cursorLine + 1;
			String next = lines.get(cursorLine + 1);
			lines.set(cursorLine, currentLine + next);
			lines.remove(cursorLine + 1);
			// Joining line K+1 into K deletes line K+1. Refs > K+1 shift
			// down, refs to K+1 fall back to the surviving merged line K.
			applySplice(removedLine, removedLine + 1, 0);
			pushToRecorder();
		}
	}

	// --- @N reference auto-renumbering ---------------------------------
	//
	// MagicHand scripts use absolute, line-indexed back-references of the
	// form @N, where N is the index of the command line whose result the
	// caller wants to consume (typically a `getid ...` line). When the
	// user inserts or deletes lines in this editor those indices have to
	// follow, otherwise a script that originally said `connect @3 @5`
	// would now point at random lines after a single Enter keystroke.
	//
	// Each line-topology mutation describes its effect as a "splice":
	// lines [removeStart, removeEnd) (in OLD line indexing) are taken out
	// and `inserted` new lines are placed at removeStart. From that we
	// can derive a remap for every reference:
	//
	//   ref < removeStart                 -> unchanged
	//   ref in [removeStart, removeEnd)   -> "broken": fall back to the
	//                                         closest surviving line
	//   ref >= removeEnd                  -> ref + (inserted - removed)
	//
	// The fall-back for broken refs depends on whether new lines were
	// inserted in place of the removed ones - if yes, the first inserted
	// line is the natural successor; if no, the line immediately before
	// the removed range absorbed the deletion (e.g. backspace at column 0
	// merges line K into line K-1) so we point at K-1 instead.
	//
	// Refs inside string literals are deliberately preserved, so things
	// like `set "@4 friends"` survive un-mangled.
	private void applySplice(int removeStart, int removeEnd, int inserted) {
		if (removeStart < 0) {
			removeStart = 0;
		}
		if (removeEnd < removeStart) {
			removeEnd = removeStart;
		}
		int removed = removeEnd - removeStart;
		int delta = inserted - removed;
		if (delta == 0 && removed == 0) {
			return;
		}
		boolean hasInsertion = inserted > 0;

		// Track cursor & selection columns through length changes that
		// happen when @N grows or shrinks across digit boundaries (e.g.
		// @9 -> @10 or @99 -> @100). Without this, the cursor would
		// drift relative to the surrounding text.
		int[] cursorTrack = { cursorLine == -1 ? -1 : cursorColumn };
		int[] selStartTrack = { selStartLine == -1 ? -1 : selStartCol };
		int[] selEndTrack = { selEndLine == -1 ? -1 : selEndCol };

		for (int i = 0; i < lines.size(); i++) {
			String original = lines.get(i);
			if (original.indexOf('@') < 0) {
				continue;
			}
			int[] track = null;
			boolean trackCursor = (i == cursorLine);
			boolean trackSelStart = (i == selStartLine);
			boolean trackSelEnd = (i == selEndLine);
			if (trackCursor || trackSelStart || trackSelEnd) {
				track = new int[] {
						trackCursor ? cursorTrack[0] : -1,
						trackSelStart ? selStartTrack[0] : -1,
						trackSelEnd ? selEndTrack[0] : -1
				};
			}
			String updated = remapReferencesInLine(original, removeStart, removeEnd, delta, hasInsertion, track);
			if (!updated.equals(original)) {
				lines.set(i, updated);
			}
			if (track != null) {
				if (trackCursor) {
					cursorTrack[0] = track[0];
				}
				if (trackSelStart) {
					selStartTrack[0] = track[1];
				}
				if (trackSelEnd) {
					selEndTrack[0] = track[2];
				}
			}
		}

		if (cursorTrack[0] >= 0) {
			cursorColumn = cursorTrack[0];
		}
		if (selStartTrack[0] >= 0) {
			selStartCol = selStartTrack[0];
		}
		if (selEndTrack[0] >= 0) {
			selEndCol = selEndTrack[0];
		}
		// clampCursor() will run on the next draw, but be safe in case any
		// caller queries cursor positions before the next render.
		clampCursor();
	}

	/**
	 * Walks {@code line} once, rewriting each {@code @N} reference per the
	 * splice parameters and (optionally) translating column positions in
	 * {@code trackedOldCols} from old-line space to new-line space. Each
	 * non-negative entry is updated in place; -1 entries are left alone.
	 *
	 * <p>String literals and comments are passed through verbatim so a
	 * literal {@code "@4"} inside a {@code set "..."} call survives.</p>
	 */
	private static String remapReferencesInLine(String line, int removeStart, int removeEnd,
			int delta, boolean brokenToInserted, int[] trackedOldCols) {
		final int n = line.length();
		StringBuilder out = new StringBuilder(n + 8);
		boolean[] frozen = trackedOldCols != null ? new boolean[trackedOldCols.length] : null;
		int i = 0;
		int adjust = 0;
		while (i < n) {
			// Snap any tracked position whose old column we've now reached
			// to its new column using the current cumulative adjust. Plain
			// (non-token) chars don't shift adjust, so this catches all
			// "between" positions correctly.
			freezeTrackedAt(trackedOldCols, frozen, i, adjust);
			char c = line.charAt(i);
			if (c == '"') {
				out.append(c);
				int j = i + 1;
				while (j < n) {
					char cc = line.charAt(j);
					if (cc == '\\' && j + 1 < n) {
						out.append(cc).append(line.charAt(j + 1));
						j += 2;
						continue;
					}
					out.append(cc);
					j++;
					if (cc == '"') {
						break;
					}
				}
				i = j;
				continue;
			}
			if (c == '#') {
				out.append(line, i, n);
				i = n;
				break;
			}
			if (c == '@' && i + 1 < n && Character.isDigit(line.charAt(i + 1))) {
				int j = i + 1;
				while (j < n && Character.isDigit(line.charAt(j))) {
					j++;
				}
				int oldRef;
				try {
					oldRef = Integer.parseInt(line.substring(i + 1, j));
				} catch (NumberFormatException e) {
					out.append(line, i, j);
					i = j;
					continue;
				}
				int newRef;
				if (oldRef < removeStart) {
					newRef = oldRef;
				} else if (oldRef < removeEnd) {
					newRef = brokenToInserted ? removeStart : Math.max(0, removeStart - 1);
				} else {
					newRef = oldRef + delta;
				}
				if (newRef < 0) {
					newRef = 0;
				}
				String newTok = "@" + newRef;
				int oldTokLen = j - i;
				int lenDiff = newTok.length() - oldTokLen;
				// A column position that lands strictly inside the old
				// token (between the @ and the end of the digits) doesn't
				// have a clean equivalent in the rewritten token, so snap
				// it to the end of the new token rather than leaving it
				// hanging in the middle of @42 or similar.
				if (trackedOldCols != null) {
					int newTokEndInOut = out.length() + newTok.length();
					for (int k = 0; k < trackedOldCols.length; k++) {
						int oc = trackedOldCols[k];
						if (oc < 0 || frozen[k]) {
							continue;
						}
						if (oc > i && oc < j) {
							trackedOldCols[k] = newTokEndInOut;
							frozen[k] = true;
						}
					}
				}
				out.append(newTok);
				adjust += lenDiff;
				i = j;
				continue;
			}
			out.append(c);
			i++;
		}
		// Anything still tracked is past end-of-line or exactly at it.
		if (trackedOldCols != null) {
			for (int k = 0; k < trackedOldCols.length; k++) {
				if (trackedOldCols[k] < 0 || frozen[k]) {
					continue;
				}
				trackedOldCols[k] = trackedOldCols[k] + adjust;
				frozen[k] = true;
			}
		}
		return out.toString();
	}

	private static void freezeTrackedAt(int[] trackedOldCols, boolean[] frozen, int oldPos, int adjust) {
		if (trackedOldCols == null) {
			return;
		}
		for (int k = 0; k < trackedOldCols.length; k++) {
			if (trackedOldCols[k] < 0 || frozen[k]) {
				continue;
			}
			if (trackedOldCols[k] <= oldPos) {
				trackedOldCols[k] = trackedOldCols[k] + adjust;
				frozen[k] = true;
			}
		}
	}

	private void deleteSelection() {
		if (!hasSelection()) {
			return;
		}
		int s1Line, s1Col, s2Line, s2Col;
		if (selStartLine < selEndLine || (selStartLine == selEndLine && selStartCol <= selEndCol)) {
			s1Line = selStartLine;
			s1Col = selStartCol;
			s2Line = selEndLine;
			s2Col = selEndCol;
		} else {
			s1Line = selEndLine;
			s1Col = selEndCol;
			s2Line = selStartLine;
			s2Col = selStartCol;
		}
		s1Col = clampInt(s1Col, 0, lines.get(s1Line).length());
		s2Col = clampInt(s2Col, 0, lines.get(s2Line).length());
		boolean multiLine = s1Line != s2Line;
		int spliceStart = s1Line + 1;
		int spliceEnd = s2Line + 1;
		if (s1Line == s2Line) {
			String line = lines.get(s1Line);
			lines.set(s1Line, line.substring(0, s1Col) + line.substring(s2Col));
		} else {
			String first = lines.get(s1Line).substring(0, s1Col);
			String last = lines.get(s2Line).substring(s2Col);
			for (int li = s2Line; li > s1Line; li--) {
				lines.remove(li);
			}
			lines.set(s1Line, first + last);
		}
		cursorLine = s1Line;
		cursorColumn = s1Col;
		desiredColumn = -1;
		clearSelection();
		// A multi-line selection deletion removes lines (s1Line+1 ..
		// s2Line] - the line at s1Line is kept (with its prefix + suffix
		// merged in). Refs to deleted lines fall back to s1Line.
		if (multiLine) {
			applySplice(spliceStart, spliceEnd, 0);
		}
	}

	private void insertTextAtCursor(String text) {
		if (text == null || text.isEmpty()) {
			return;
		}
		String[] segs = text.split("\n", -1);
		String currentLine = currentLine();
		String before = currentLine.substring(0, cursorColumn);
		String after = currentLine.substring(cursorColumn);
		int spliceLine = cursorLine;
		if (segs.length == 1) {
			lines.set(cursorLine, before + segs[0] + after);
			cursorColumn += segs[0].length();
			// No topology change, no splice.
		} else {
			lines.set(cursorLine, before + segs[0]);
			for (int i = 1; i < segs.length - 1; i++) {
				lines.add(cursorLine + i, segs[i]);
			}
			int lastIdx = cursorLine + segs.length - 1;
			lines.add(lastIdx, segs[segs.length - 1] + after);
			cursorLine = lastIdx;
			cursorColumn = segs[segs.length - 1].length();
			// The original line K is "replaced" by segs.length lines, so
			// later refs shift by (segs.length - 1) and refs to K stay at
			// K (now the first inserted line).
			applySplice(spliceLine, spliceLine + 1, segs.length);
		}
		desiredColumn = -1;
	}

	// --- selection ------------------------------------------------------
	private boolean hasSelection() {
		return selStartLine >= 0 && selEndLine >= 0
				&& !(selStartLine == selEndLine && selStartCol == selEndCol);
	}

	private void clearSelection() {
		selStartLine = -1;
		selStartCol = -1;
		selEndLine = -1;
		selEndCol = -1;
	}

	private void selectAll() {
		selStartLine = 0;
		selStartCol = 0;
		selEndLine = lines.size() - 1;
		selEndCol = lines.get(selEndLine).length();
		cursorLine = selEndLine;
		cursorColumn = selEndCol;
		desiredColumn = -1;
	}

	private void beginOrExtendSelection(boolean shift, int prevLine, int prevCol) {
		if (shift) {
			if (!hasSelection()) {
				selStartLine = prevLine;
				selStartCol = prevCol;
			}
			selEndLine = cursorLine;
			selEndCol = cursorColumn;
		} else {
			clearSelection();
		}
	}

	private String getSelectedText() {
		if (!hasSelection()) {
			return "";
		}
		int s1Line, s1Col, s2Line, s2Col;
		if (selStartLine < selEndLine || (selStartLine == selEndLine && selStartCol <= selEndCol)) {
			s1Line = selStartLine;
			s1Col = selStartCol;
			s2Line = selEndLine;
			s2Col = selEndCol;
		} else {
			s1Line = selEndLine;
			s1Col = selEndCol;
			s2Line = selStartLine;
			s2Col = selStartCol;
		}
		s1Col = clampInt(s1Col, 0, lines.get(s1Line).length());
		s2Col = clampInt(s2Col, 0, lines.get(s2Line).length());
		if (s1Line == s2Line) {
			return lines.get(s1Line).substring(s1Col, s2Col);
		}
		StringBuilder sb = new StringBuilder();
		sb.append(lines.get(s1Line).substring(s1Col)).append('\n');
		for (int li = s1Line + 1; li < s2Line; li++) {
			sb.append(lines.get(li)).append('\n');
		}
		sb.append(lines.get(s2Line), 0, s2Col);
		return sb.toString();
	}

	// --- clipboard ------------------------------------------------------
	private void copy() {
		if (!hasSelection()) {
			return;
		}
		try {
			Clipboard cb = Toolkit.getDefaultToolkit().getSystemClipboard();
			cb.setContents(new StringSelection(getSelectedText()), null);
		} catch (Exception ignore) {
		}
	}

	private void cut() {
		if (!hasSelection()) {
			return;
		}
		copy();
		saveUndoState();
		deleteSelection();
		pushToRecorder();
	}

	private void paste() {
		try {
			Clipboard cb = Toolkit.getDefaultToolkit().getSystemClipboard();
			Object data = cb.getData(DataFlavor.stringFlavor);
			if (data == null) {
				return;
			}
			String text = data.toString();
			if (text.isEmpty()) {
				return;
			}
			saveUndoState();
			if (hasSelection()) {
				deleteSelection();
			}
			insertTextAtCursor(text);
			clearSelection();
			pushToRecorder();
		} catch (Exception ignore) {
		}
	}

	// --- undo/redo ------------------------------------------------------
	private EditorSnapshot snapshotCurrent() {
		return new EditorSnapshot(lines, cursorLine, cursorColumn,
				selStartLine, selStartCol, selEndLine, selEndCol);
	}

	/**
	 * Pushes a snapshot of the editor state right before a mutation. The
	 * undo machinery then rolls forward by popping this snapshot and
	 * applying it (so the mutation is effectively reversed). Duplicate
	 * snapshots at the top of the stack are coalesced so internal helpers
	 * that call this in a loop don't bloat history.
	 */
	private void saveUndoState() {
		if (!undoTrackingEnabled) {
			return;
		}
		EditorSnapshot snap = snapshotCurrent();
		if (!undoStack.isEmpty() && undoStack.peek().equalsContent(snap)) {
			return;
		}
		undoStack.push(snap);
		if (undoStack.size() > MAX_UNDO_HISTORY) {
			undoStack.remove(0);
		}
		redoStack.clear();
	}

	private void undo() {
		if (undoStack.isEmpty()) {
			return;
		}
		EditorSnapshot before = snapshotCurrent();
		EditorSnapshot target = undoStack.pop();
		redoStack.push(before);
		applySnapshot(target);
		pushToRecorder();
	}

	private void redo() {
		if (redoStack.isEmpty()) {
			return;
		}
		EditorSnapshot before = snapshotCurrent();
		EditorSnapshot target = redoStack.pop();
		undoStack.push(before);
		applySnapshot(target);
		pushToRecorder();
	}

	private void applySnapshot(EditorSnapshot snap) {
		undoTrackingEnabled = false;
		lines.clear();
		lines.addAll(snap.lines);
		cursorLine = snap.cursorLine;
		cursorColumn = snap.cursorColumn;
		selStartLine = snap.selStartLine;
		selStartCol = snap.selStartCol;
		selEndLine = snap.selEndLine;
		selEndCol = snap.selEndCol;
		desiredColumn = -1;
		undoTrackingEnabled = true;
	}

	// --- cursor movement ------------------------------------------------
	private void moveCursorLeft(boolean shift, boolean wholeWord) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		if (wholeWord) {
			cursorColumn = prevWordBoundary(currentLine(), cursorColumn);
			if (cursorColumn == prevCol && cursorLine > 0) {
				cursorLine--;
				cursorColumn = lines.get(cursorLine).length();
			}
		} else if (cursorColumn > 0) {
			cursorColumn--;
		} else if (cursorLine > 0) {
			cursorLine--;
			cursorColumn = lines.get(cursorLine).length();
		}
		desiredColumn = -1;
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private void moveCursorRight(boolean shift, boolean wholeWord) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		String line = currentLine();
		if (wholeWord) {
			cursorColumn = nextWordBoundary(line, cursorColumn);
			if (cursorColumn == prevCol && cursorLine < lines.size() - 1) {
				cursorLine++;
				cursorColumn = 0;
			}
		} else if (cursorColumn < line.length()) {
			cursorColumn++;
		} else if (cursorLine < lines.size() - 1) {
			cursorLine++;
			cursorColumn = 0;
		}
		desiredColumn = -1;
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private void moveCursorUp(boolean shift) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		if (cursorLine > 0) {
			if (desiredColumn < 0) {
				desiredColumn = cursorColumn;
			}
			cursorLine--;
			cursorColumn = Math.min(desiredColumn, lines.get(cursorLine).length());
		}
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private void moveCursorDown(boolean shift) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		if (cursorLine < lines.size() - 1) {
			if (desiredColumn < 0) {
				desiredColumn = cursorColumn;
			}
			cursorLine++;
			cursorColumn = Math.min(desiredColumn, lines.get(cursorLine).length());
		}
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private void moveCursorHome(boolean shift, boolean ctrl) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		if (ctrl) {
			cursorLine = 0;
		}
		// "Smart" home: jump to first non-whitespace, then to col 0 on
		// repeat press.
		String line = currentLine();
		int firstNonWs = 0;
		while (firstNonWs < line.length() && Character.isWhitespace(line.charAt(firstNonWs))) {
			firstNonWs++;
		}
		if (cursorColumn != firstNonWs) {
			cursorColumn = firstNonWs;
		} else {
			cursorColumn = 0;
		}
		desiredColumn = -1;
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private void moveCursorEnd(boolean shift, boolean ctrl) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		if (ctrl) {
			cursorLine = lines.size() - 1;
		}
		cursorColumn = currentLine().length();
		desiredColumn = -1;
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private void moveCursorTopOfFile(boolean shift) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		cursorLine = 0;
		cursorColumn = 0;
		desiredColumn = -1;
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private void moveCursorEndOfFile(boolean shift) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		cursorLine = lines.size() - 1;
		cursorColumn = lines.get(cursorLine).length();
		desiredColumn = -1;
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private void pageMove(int direction, boolean shift) {
		int prevLine = cursorLine;
		int prevCol = cursorColumn;
		int rowsPerPage = Math.max(1, viewHeightPx / Math.max(1, lineHeight) - 1);
		if (desiredColumn < 0) {
			desiredColumn = cursorColumn;
		}
		cursorLine = clampInt(cursorLine + direction * rowsPerPage, 0, lines.size() - 1);
		cursorColumn = Math.min(desiredColumn, lines.get(cursorLine).length());
		scrollOffset = clampInt(scrollOffset + direction * rowsPerPage * lineHeight, 0, maxScrollOffset);
		beginOrExtendSelection(shift, prevLine, prevCol);
	}

	private static int prevWordBoundary(String line, int col) {
		int i = clampInt(col, 0, line.length());
		while (i > 0 && Character.isWhitespace(line.charAt(i - 1))) {
			i--;
		}
		while (i > 0 && !Character.isWhitespace(line.charAt(i - 1))) {
			i--;
		}
		return i;
	}

	private static int nextWordBoundary(String line, int col) {
		int i = clampInt(col, 0, line.length());
		while (i < line.length() && Character.isWhitespace(line.charAt(i))) {
			i++;
		}
		while (i < line.length() && !Character.isWhitespace(line.charAt(i))) {
			i++;
		}
		return i;
	}

	// --- helpers --------------------------------------------------------
	private String currentLine() {
		return (cursorLine >= 0 && cursorLine < lines.size()) ? lines.get(cursorLine) : "";
	}

	private void clampCursor() {
		if (lines.isEmpty()) {
			lines.add("");
		}
		cursorLine = clampInt(cursorLine, 0, lines.size() - 1);
		cursorColumn = clampInt(cursorColumn, 0, lines.get(cursorLine).length());
	}

	private void ensureCursorVisible() {
		int curPx = cursorColumn * charWidth;
		if (curPx < hScrollOffset) {
			hScrollOffset = Math.max(0, curPx - charWidth * 2);
		} else if (curPx > hScrollOffset + viewWidthPx - charWidth) {
			hScrollOffset = curPx - viewWidthPx + charWidth * 2;
		}

		int curY = cursorLine * lineHeight;
		if (curY < scrollOffset) {
			scrollOffset = Math.max(0, curY - lineHeight);
		} else if (curY > scrollOffset + viewHeightPx - lineHeight) {
			scrollOffset = curY - viewHeightPx + lineHeight * 2;
		}
	}

	private static int clampInt(int v, int lo, int hi) {
		if (hi < lo) {
			return lo;
		}
		return Math.min(hi, Math.max(lo, v));
	}

	private void importRecording() {
		if (importInProgress) {
			return;
		}
		importInProgress = true;
		NeuFileChooser.importRecording(graphicsPanel, ensureMagicHandDatasetDirectory(), source -> {
			try {
				String content = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
				JSONObject payload = new JSONObject(content);
				datasetTrackedFile = source.getAbsoluteFile();
				datasetTrackedTriggerQuery = payload.optString("triggerQuery", "");
				datasetTrackedThinking = payload.optString("thinking", "");
				recorder.importRecording(payload);
				scrollOffset = 0;
				hScrollOffset = 0;
				cursorLine = 0;
				cursorColumn = 0;
				clearSelection();
				// Re-sync because the editor is likely focused (the user
				// just clicked Import) and think() suppresses syncs while
				// focused.
				syncFromRecorder();
				undoStack.clear();
				redoStack.clear();
			} catch (Exception e) {
				e.printStackTrace();
			} finally {
				importInProgress = false;
			}
		}, () -> importInProgress = false);
	}

	private void exportRecording() {
		if (exportInProgress)
			return;
		exportInProgress = true;
		NeuModal.export(graphicsPanel, ensureMagicHandDatasetDirectory(),
				datasetTrackedFile == null ? DEFAULT_MAGIC_HAND_EXPORT_FILENAME : datasetTrackedFile.getName(),
				datasetTrackedTriggerQuery, datasetTrackedThinking, (target, query, thinking) -> {
					JSONObject payload = recorder.exportRecording(query, thinking);
					Files.writeString(target.toPath(), payload.toString(4), StandardCharsets.UTF_8);
					datasetTrackedFile = target.getAbsoluteFile();
					datasetTrackedTriggerQuery = query;
					datasetTrackedThinking = thinking;
				}, () -> exportInProgress = false);
	}

	/**
	 * Default export location inside Neu's data folder:
	 * {@code <app data>/data/magichand-dataset}. Creates the tree if missing.
	 */
	private static File ensureMagicHandDatasetDirectory() {
		return NeuFiles.dir("data", "magichand-dataset");
	}

	// --------------------------------------------------------------------
	// Recorder listener
	// --------------------------------------------------------------------
	@Override
	public void onScriptChanged(String script) {
		// Sync happens lazily in think() so the editor's pending state
		// (active selection, cursor position) isn't blown away mid-edit.
	}

	@Override
	public void onRecordingStateChanged(boolean recording) {
		if (recording) {
			// Recorder takes over - drop any active selection so it doesn't
			// linger over the auto-streamed content.
			clearSelection();
		}
	}

	public void toggleVisible() {
		visible = !visible;
		if (visible) {
			cursorBlinkOn = true;
			cursorBlinkTimer = 0;
		}
	}

	// --------------------------------------------------------------------
	// Snapshot for undo/redo
	// --------------------------------------------------------------------
	private static final class EditorSnapshot {
		final List<String> lines;
		final int cursorLine;
		final int cursorColumn;
		final int selStartLine;
		final int selStartCol;
		final int selEndLine;
		final int selEndCol;

		EditorSnapshot(List<String> lines, int cursorLine, int cursorColumn,
				int selStartLine, int selStartCol, int selEndLine, int selEndCol) {
			this.lines = new ArrayList<>(lines);
			this.cursorLine = cursorLine;
			this.cursorColumn = cursorColumn;
			this.selStartLine = selStartLine;
			this.selStartCol = selStartCol;
			this.selEndLine = selEndLine;
			this.selEndCol = selEndCol;
		}

		boolean equalsContent(EditorSnapshot other) {
			if (other == null || other.lines.size() != lines.size()) {
				return false;
			}
			for (int i = 0; i < lines.size(); i++) {
				if (!lines.get(i).equals(other.lines.get(i))) {
					return false;
				}
			}
			return cursorLine == other.cursorLine && cursorColumn == other.cursorColumn;
		}
	}
}
