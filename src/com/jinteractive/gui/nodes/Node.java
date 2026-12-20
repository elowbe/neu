package com.jinteractive.gui.nodes;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.CubicCurve2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * A complete node editor surface implemented as one {@link Display}. Fields,
 * controls and ports are plain state owned, laid out, drawn and edited here.
 */
public abstract class Node extends Display implements KeyListener {
	private static final long serialVersionUID = 1L;

	private static final int HEADER_HEIGHT = 66;
	private static final int PADDING = 14;
	private static final int FIELD_GAP = 12;
	private static final int PORT_ROW_HEIGHT = 27;
	private static final int CONTROL_HEIGHT = 34;
	private static final int OPTION_HEIGHT = 28;
	private static final int PORT_SIZE = 14;
	private static final int PORT_HIT_MARGIN = 6;
	private static final int CORNER_RADIUS = 18;
	private static final int INFO_ELEVATION = 50;
	private static final int INFO_RADIUS = 7;
	private static final int INFO_CENTER_Y = 18;
	private static final int MIN_WIDTH = 280;
	private static final int MAX_WIDTH = 720;

	private static final Color CARD = new Color(3, 3, 3);
	private static final Color CARD_HOVER = new Color(7, 7, 7);
	private static final Color OUTLINE = new Color(60, 61, 68);
	private static final Color DIVIDER = new Color(32, 33, 37);
	private static final Color SURFACE = new Color(5, 5, 5);
	private static final Color SURFACE_HOVER = new Color(14, 14, 16);
	private static final Color MUTED = new Color(151, 151, 159);
	private static final Color TEXT = new Color(245, 245, 247);
	private static final Color DISABLED = new Color(83, 83, 90);

	private static Font titleFont() {
		return Fonts.FONT_BOLD;
	}

	private static Font bodyFont() {
		return Fonts.FONT_SMALL.deriveFont(13f);
	}

	private static Font labelFont() {
		return Fonts.FONT_SMALL_BOLD.deriveFont(13f);
	}

	private static final Cursor TEXT_CURSOR = new Cursor(Cursor.TEXT_CURSOR);
	private static final Cursor MOVE_CURSOR = new Cursor(Cursor.MOVE_CURSOR);
	private static final Cursor DEFAULT_CURSOR = new Cursor(Cursor.DEFAULT_CURSOR);

	private static final float HIGH_DETAIL_ZOOM = 0.5f;

	public final NodeGraph nodeGraph;
	// Commands may rebuild the ports while the render thread lays out a frame.
	public final CopyOnWriteArrayList<Field> fields = new CopyOnWriteArrayList<>();
	public final ArrayList<Port> ports = new ArrayList<Port>();
	public boolean resetable = true;
	public boolean changed;
	public boolean showCloseOnHover = true;

	private String title;
	private String subtitle = "";
	private float preferredWidth = 340;
	private Color borderColor = OUTLINE;
	private float borderThickness = 3f;
	private Field hoveredField;
	private Port hoveredPort;
	private Control hoveredControl;
	private Control activeControl;
	private Control selectionDragControl;
	// Metrics from the last zoomed text render. Glyph advances depend on the camera
	// transform, so hit-testing must measure with the same metrics the text was drawn with.
	private FontMetrics textMetrics;
	private Control pressedToggle;
	private boolean headerHovered;
	private boolean closeHovered;
	private String description = "";
	private boolean infoHovered;
	private boolean elevatedForInfo;
	private int baseElevation;
	private int infoX = -1;
	private boolean historyPrimed;

	public Node(GraphicsPanel panel, Camera camera, NodeGraph graph, String title, Vector2D position) {
		super(panel, camera, new Box(position, new Vector2D(MIN_WIDTH, HEADER_HEIGHT + PADDING)));
		nodeGraph = graph;
		this.title = title == null ? "" : title.trim();
		movable = false;
		hoverable = focusable = boxSelectable = true;
		hoverCursor = new Cursor(Cursor.DEFAULT_CURSOR);
		panel.addKeyListener(this);
		if (graph != null)
			graph.addNode(this);
		layoutNode();
	}

	public final Field addInput(String label) {
		return addInput(label, null);
	}

	public final Field addInput(String label, Control control) {
		return addField(new Field(this, label, true, control));
	}

	public final Field addOutput(String label) {
		return addField(new Field(this, label, false, null));
	}

	public final Field addControl(String label, Control control) {
		Field field = new Field(this, label, true, control);
		field.showPort = false;
		return addField(field);
	}

	public final Field addField(Field field) {
		if (field == null || fields.contains(field))
			return field;
		if (field.parentNode != this)
			throw new IllegalArgumentException("Field belongs to another node");
		fields.add(field);
		if (field.showPort)
			ports.add(field.port);
		if (field.control != null)
			field.control.owner = this;
		if (nodeGraph != null && field.showPort)
			nodeGraph.addPort(field.port);
		layoutNode();
		return field;
	}

	public final void removeField(Field field) {
		if (field == null || !fields.remove(field))
			return;
		if (field.showPort)
			field.port.destroy();
		ports.remove(field.port);
		if (activeControl == field.control)
			activeControl = null;
		if (pressedToggle == field.control)
			pressedToggle = null;
		layoutNode();
	}

	public final void clearFields() {
		for (Field field : new ArrayList<Field>(fields))
			removeField(field);
	}

	public final Field getField(String label) {
		if (label != null)
			for (Field field : fields)
				if (label.equals(field.label))
					return field;
		return null;
	}

	public final Port getPort(String label) {
		Field field = getField(label);
		return field == null ? null : field.port;
	}

	public final Port getTerminal(String label) {
		return getPort(label);
	}

	public final Port getTerminalByName(String label) {
		return getPort(label);
	}

	public final ArrayList<Field> getInputs() {
		ArrayList<Field> result = new ArrayList<Field>();
		for (Field field : fields)
			if (field.isInput())
				result.add(field);
		return result;
	}

	public final ArrayList<Field> getOutputs() {
		ArrayList<Field> result = new ArrayList<Field>();
		for (Field field : fields)
			if (!field.isInput())
				result.add(field);
		return result;
	}

	public final Control getControl(String label) {
		Field field = getField(label);
		return field == null ? null : field.control;
	}

	public final Port getHoveredPort() {
		return hoveredPort;
	}

	public final void setTitle(String value) {
		title = value == null ? "" : value.trim();
		layoutNode();
	}

	public final String getTitle() {
		return title;
	}

	public final void setSubtitle(String value) {
		subtitle = value == null ? "" : value.trim();
	}

	public final void setDescription(String value) {
		description = value == null ? "" : value.trim();
	}

	public final String getDescription() {
		return description;
	}

	public final String getSubtitle() {
		return subtitle;
	}

	public final Color getBorderColor() {
		return borderColor;
	}

	public final void setBorderColor(Color value) {
		borderColor = value == null ? OUTLINE : value;
	}

	public final float getBorderThickness() {
		return borderThickness;
	}

	public final void setBorderThickness(float value) {
		borderThickness = Math.max(1f, value);
	}

	public final void setPreferredWidth(float value) {
		preferredWidth = Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, value));
		layoutNode();
	}

	public final float getPreferredWidth() {
		return preferredWidth;
	}

	public void resetDescendants() {
		if (nodeGraph != null)
			for (Node node : nodeGraph.getAllDescendents(this))
				node.reset();
	}

	public void process() {
		for (Field field : fields)
			field.process();
	}

	public boolean readyForProcessing() {
		for (Port port : ports)
			if (port.isInput && port.connected != null
					&& (port.connected.getValue() == null || port.getValue() == null))
				return false;
		return true;
	}

	public boolean doneProcessing() {
		for (Field field : fields)
			if (field.getValue() == null)
				return false;
		return true;
	}

	public void reset() {
		for (Field field : fields)
			field.setPortValue(null);
	}

	public String getConnections() {
		return getConnections(nodeGraph == null ? new ArrayList<Node>() : nodeGraph.nodes);
	}

	public String getConnections(ArrayList<?> nodes) {
		StringBuilder result = new StringBuilder();
		for (Port port : ports)
			if (port.isInput && port.connected != null)
				result.append(port.getID(nodes)).append('>').append(port.connected.getID(nodes)).append(',');
		return result.toString();
	}

	public abstract String getSaveString();

	public abstract void loadFromSaveString(String saveString);

	@Override
	public void draw(Graphics2D graphics) {

		layoutNode();
		Object aa = graphics.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object taa = graphics.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
		Object fm = graphics.getRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS);
		Font oldFont = graphics.getFont();
		java.awt.Stroke oldStroke = graphics.getStroke();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
			graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
					getCamera().zoom > Node.HIGH_DETAIL_ZOOM ? RenderingHints.VALUE_TEXT_ANTIALIAS_ON
							: RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
			infoX = drawFrame(graphics, showCloseOnHover && isHovered(), closeHovered);
			if (infoX >= 0)
				drawInfoIcon(graphics);
			for (Field field : fields) {
				if (field.isEffectivelyVisible()) {
					graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
							getCamera().zoom > Node.HIGH_DETAIL_ZOOM ? RenderingHints.VALUE_ANTIALIAS_ON
									: RenderingHints.VALUE_ANTIALIAS_OFF);

					drawField(graphics, field);
					graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

				}
			}
			drawOpenSelectOverlay(graphics);
			if (infoHovered && infoX >= 0)
				drawDescriptionTooltip(graphics);
		} finally {
			graphics.setFont(oldFont);
			graphics.setStroke(oldStroke);
			restoreHint(graphics, RenderingHints.KEY_ANTIALIASING, aa);
			restoreHint(graphics, RenderingHints.KEY_TEXT_ANTIALIASING, taa);
			restoreHint(graphics, RenderingHints.KEY_FRACTIONALMETRICS, fm);
		}
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

	}

	/** Paint the card and header, returning the local description icon center, or -1. */
	protected int drawFrame(Graphics2D graphics, boolean showClose, boolean closeHovered) {
		graphics.setColor(isHovered() || isFocused() ? CARD_HOVER : CARD);
		graphics.fillRoundRect(0, 0, bounds.getWidth(), bounds.getHeight(), CORNER_RADIUS, CORNER_RADIUS);
		graphics.setColor(drawSelectionBox ? Color.WHITE : borderColor);
		graphics.setStroke(new BasicStroke(borderThickness));
		int borderInset = Math.max(1, (int) Math.ceil(borderThickness / 2f));
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
				getCamera().zoom > Node.HIGH_DETAIL_ZOOM ? RenderingHints.VALUE_ANTIALIAS_ON
						: RenderingHints.VALUE_ANTIALIAS_OFF);

		graphics.drawRoundRect(borderInset, borderInset, Math.max(0, bounds.getWidth() - borderInset * 2 - 1),
				Math.max(0, bounds.getHeight() - borderInset * 2 - 1), CORNER_RADIUS, CORNER_RADIUS);
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

		graphics.setFont(titleFont());
		graphics.setColor(TEXT);
		String shownTitle = ellipsize(graphics, title, bounds.getWidth() - 48);
		graphics.drawString(shownTitle, PADDING, 24);
		int infoX = -1;
		if (!description.isEmpty()) {
			infoX = PADDING + graphics.getFontMetrics().stringWidth(shownTitle) + 6 + INFO_RADIUS;
			if (infoX + INFO_RADIUS > bounds.getWidth() - 24)
				infoX = -1;
		}
		if (!subtitle.isEmpty()) {
			graphics.setFont(bodyFont());
			graphics.setColor(MUTED);
			graphics.drawString(ellipsize(graphics, subtitle, bounds.getWidth() - 30), PADDING, 44);
		}
		graphics.setColor(DIVIDER);
		graphics.drawLine(PADDING, HEADER_HEIGHT - 10, bounds.getWidth() - PADDING, HEADER_HEIGHT - 10);
		if (showClose) {
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

			drawCloseButton(graphics, closeHovered);
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

		}
		return infoX;
	}

	protected int infoCenterY() {
		return INFO_CENTER_Y;
	}

	protected boolean overClose(float x, float y) {
		return x >= bounds.size.x - 20 && y <= 30;
	}

	private void drawInfoIcon(Graphics2D graphics) {
		int cy = infoCenterY();
		Object aa = graphics.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		graphics.setColor(infoHovered ? TEXT : MUTED);
		graphics.setStroke(new BasicStroke(1.2f));
		graphics.drawOval(infoX - INFO_RADIUS, cy - INFO_RADIUS, INFO_RADIUS * 2, INFO_RADIUS * 2);
		graphics.fillOval(infoX - 1, cy - 5, 2, 2);
		graphics.fillRect(infoX - 1, cy - 1, 2, 6);
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, aa);
	}

	private void drawDescriptionTooltip(Graphics2D graphics) {
		graphics.setFont(bodyFont());
		java.awt.FontMetrics metrics = graphics.getFontMetrics();
		int maxWidth = 280;
		ArrayList<String> lines = new ArrayList<String>();
		StringBuilder line = new StringBuilder();
		for (String word : description.split("\\s+")) {
			if (line.length() > 0 && metrics.stringWidth(line + " " + word) > maxWidth) {
				lines.add(line.toString());
				line.setLength(0);
			}
			if (line.length() > 0)
				line.append(' ');
			line.append(word);
		}
		if (line.length() > 0)
			lines.add(line.toString());
		int lineHeight = metrics.getHeight();
		int width = 0;
		for (String text : lines)
			width = Math.max(width, metrics.stringWidth(text));
		width += 20;
		int height = lines.size() * lineHeight + 16;
		int x = Math.max(0, Math.min(infoX - INFO_RADIUS, bounds.getWidth() - width));
		int y = infoCenterY() + INFO_RADIUS + 6;
		graphics.setColor(SURFACE_HOVER);
		graphics.fillRoundRect(x, y, width, height, 10, 10);
		graphics.setColor(OUTLINE);
		graphics.drawRoundRect(x, y, width - 1, height - 1, 10, 10);
		graphics.setColor(TEXT);
		for (int i = 0; i < lines.size(); i++)
			graphics.drawString(lines.get(i), x + 10, y + 8 + metrics.getAscent() + i * lineHeight);
	}

	private void drawCloseButton(Graphics2D graphics, boolean closeHovered) {
		int x = bounds.getWidth() - 13, y = 13;
		graphics.setColor(closeHovered ? TEXT : MUTED);
		graphics.setStroke(new BasicStroke(1.5f));
		graphics.drawLine(x - 4, y - 4, x + 4, y + 4);
		graphics.drawLine(x + 4, y - 4, x - 4, y + 4);
	}

	protected void styleFieldLabel(Graphics2D graphics, boolean showControl, boolean enabled) {
		graphics.setFont(showControl ? labelFont() : bodyFont());
		graphics.setColor(enabled ? TEXT : DISABLED);
	}

	private void drawField(Graphics2D graphics, Field field) {
		int y = Math.round(field.bounds.position.y - bounds.position.y);
		boolean showControl = field.control != null && field.port.connected == null && !field.control.hidden;
		styleFieldLabel(graphics, showControl, field.enabled);
		String shownLabel = ellipsize(graphics, field.getDisplayLabel(), bounds.getWidth() - 2 * PADDING);
		if (field.isInput())
			graphics.drawString(shownLabel, PADDING, y + 18);
		else
			graphics.drawString(shownLabel,
					bounds.getWidth() - PADDING - graphics.getFontMetrics().stringWidth(shownLabel), y + 18);
		if (field.showPort)
			drawPort(graphics, field.port);
		if (showControl)
			drawControl(graphics, field.control);
	}

	private void drawPort(Graphics2D graphics, Port port) {
		int x = Math.round(port.bounds.position.x - bounds.position.x);
		int y = Math.round(port.bounds.position.y - bounds.position.y);
		graphics.setColor(new Color(9, 9, 10));
		graphics.setColor(port.hovered || port.wireMode || port.selected ? Color.WHITE : Colors.black);
		graphics.fillOval(x - 3, y - 3, PORT_SIZE + 6, PORT_SIZE + 6);
		graphics.setColor(port.enabled ? port.color : DISABLED);
		graphics.fillOval(x, y, PORT_SIZE, PORT_SIZE);
		graphics.setColor(port.hovered || port.wireMode || port.selected ? Color.WHITE : port.color.darker());
		graphics.setStroke(new BasicStroke(port.hovered || port.wireMode || port.selected ? 2f : 1f));
		//graphics.drawOval(x, y, PORT_SIZE, PORT_SIZE);
	}

	protected void drawControl(Graphics2D graphics, Control control) {
		int x = Math.round(control.bounds.position.x - bounds.position.x);
		int y = Math.round(control.bounds.position.y - bounds.position.y);
		int width = control.bounds.getWidth(), height = control.bounds.getHeight();
		if (control.type == OmniType.BOOLEAN) {
			drawCheckbox(graphics, control, x, y);
			return;
		}
		if (control.type == OmniType.IMAGE) {
			drawImageControl(graphics, control, x, y, width, height);
			return;
		}
		if (control.type == OmniType.SELECT && !control.editOptions) {
			drawSelectControl(graphics, control, x, y, width);
			return;
		}
		drawTextControl(graphics, control, x, y, width, height);
	}

	protected void drawSurface(Graphics2D graphics, Control control, int x, int y, int width, int height) {
		graphics.setColor(control.hovered || control == activeControl ? SURFACE_HOVER : SURFACE);
		graphics.fillRoundRect(x, y, width, height, 12, 12);
		graphics.setColor(control == activeControl ? Color.WHITE : OUTLINE);
		graphics.setStroke(new BasicStroke(control == activeControl ? 2f : 1.4f));
		graphics.drawRoundRect(x, y, width - 1, height - 1, 12, 12);
	}

	private void drawCheckbox(Graphics2D graphics, Control control, int x, int y) {
		int box = 17, cy = y + (CONTROL_HEIGHT - box) / 2;
		graphics.setColor(control.booleanValue ? Color.WHITE : SURFACE);
		graphics.fillRoundRect(x + 2, cy, box, box, 4, 4);
		graphics.setColor(control.booleanValue ? Color.WHITE : OUTLINE);
		graphics.drawRoundRect(x + 2, cy, box, box, 4, 4);
		if (control.booleanValue) {
			graphics.setColor(Color.BLACK);
			graphics.drawLine(x + 6, cy + 8, x + 9, cy + 12);
			graphics.drawLine(x + 9, cy + 12, x + 16, cy + 4);
		}
		graphics.setFont(bodyFont());
		graphics.setColor(control.enabled ? TEXT : DISABLED);
		graphics.drawString(control.booleanValue ? "Enabled" : "Disabled", x + 28, y + 22);
	}

	private void drawTextControl(Graphics2D graphics, Control control, int x, int y, int width, int height) {
		drawSurface(graphics, control, x, y, width, height);
		String value = control.editorText();
		if (control.type == OmniType.SECRET && !control.revealSecret)
			value = "•".repeat(value.length());
		Graphics2D textGraphics = (Graphics2D) graphics.create();
		try {
			textGraphics.clipRect(x + 3, y + 3, Math.max(0, width - 6), Math.max(0, height - 6));
			textGraphics.setFont(bodyFont());
			FontMetrics metrics = textGraphics.getFontMetrics();
			textMetrics = metrics;
			int lineHeight = metrics.getHeight();
			ArrayList<VisualTextLine> lines = visualTextLines(value, metrics, textAvailableWidth(width),
					control.wordwrap);
			int visibleLines = visibleTextLines(height, lineHeight);
			control.clampScroll(lines.size(), visibleLines);
			int firstLine = control.scrollLine;
			int lastLine = Math.min(lines.size(), firstLine + visibleLines);
			if (control == activeControl && control.hasSelection()) {
				int selectionStart = Math.min(control.caret, control.selectionAnchor);
				int selectionEnd = Math.max(control.caret, control.selectionAnchor);
				textGraphics.setColor(new Color(72, 72, 78));
				for (int i = firstLine; i < lastLine; i++) {
					VisualTextLine line = lines.get(i);
					int from = Math.max(selectionStart, line.start);
					int to = Math.min(selectionEnd, line.end);
					if (to > from) {
						int sx = x + 11 + metrics.stringWidth(value.substring(line.start, from));
						int sw = Math.max(2, metrics.stringWidth(value.substring(from, to)));
						textGraphics.fillRect(sx, y + 6 + (i - firstLine) * lineHeight, sw, lineHeight);
					}
				}
			}
			boolean ellipsized = !control.wordwrap && height <= CONTROL_HEIGHT;
			TextHighlight highlight = control.enabled && control.type != OmniType.SECRET && !ellipsized
					? control.highlight(control == activeControl ? control.caret : -1) : null;
			if (highlight != null)
				drawOutlinedCharacters(textGraphics, value, lines, firstLine, lastLine, highlight.outlined(), x + 11,
						y + 6);
			textGraphics.setColor(control.enabled ? TEXT : DISABLED);
			int baseline = y + 6 + metrics.getAscent();
			for (int i = firstLine; i < lastLine; i++) {
				VisualTextLine line = lines.get(i);
				int lineBaseline = baseline + (i - firstLine) * lineHeight;
				if (highlight != null) {
					drawHighlightedLine(textGraphics, value, line, highlight.colors(), x + 11, lineBaseline);
					continue;
				}
				String rendered = value.substring(line.start, line.end);
				if (ellipsized)
					rendered = ellipsize(textGraphics, rendered, width - 24);
				textGraphics.drawString(rendered, x + 11, lineBaseline);
			}
			if (control == activeControl && control.caretVisible()) {
				int lineIndex = visualLineForCaret(lines, control.caret);
				if (lineIndex >= firstLine && lineIndex < lastLine) {
					VisualTextLine line = lines.get(lineIndex);
					int caret = Math.max(line.start, Math.min(line.end, control.caret));
					int caretX = x + 11 + metrics.stringWidth(value.substring(line.start, caret));
					textGraphics.setColor(Color.WHITE);
					textGraphics.fillRect(caretX, y + 6 + (lineIndex - firstLine) * lineHeight, 2, lineHeight);
				}
			}
			if (control.type == OmniType.NUMBER && control.hasClamp()) {
				textGraphics.setColor(MUTED);
				textGraphics.drawString("−", x + width - 49, y + 22);
				textGraphics.drawString("+", x + width - 19, y + 22);
			}
			if (lines.size() > visibleLines) {
				int trackY = y + 6;
				int trackHeight = Math.max(8, height - 12);
				int thumbHeight = Math.max(14, trackHeight * visibleLines / lines.size());
				int maxScroll = lines.size() - visibleLines;
				int thumbY = trackY + (trackHeight - thumbHeight) * control.scrollLine / maxScroll;
				textGraphics.setColor(DIVIDER);
				textGraphics.fillRect(x + width - 6, trackY, 2, trackHeight);
				textGraphics.setColor(control == activeControl ? Color.WHITE : MUTED);
				textGraphics.fillRect(x + width - 7, thumbY, 4, thumbHeight);
			}
		} finally {
			textGraphics.dispose();
		}
	}

	/** Draws one line in runs of equal colour, measuring prefixes so the caret and selection still line up. */
	private static void drawHighlightedLine(Graphics2D graphics, String value, VisualTextLine line, Color[] colors,
			int x, int baseline) {
		FontMetrics metrics = graphics.getFontMetrics();
		int start = line.start;
		while (start < line.end) {
			int end = start + 1;
			while (end < line.end && Objects.equals(colors[start], colors[end]))
				end++;
			graphics.setColor(colors[start] == null ? TEXT : colors[start]);
			graphics.drawString(value.substring(start, end), x + metrics.stringWidth(value.substring(line.start, start)),
					baseline);
			start = end;
		}
	}

	private static void drawOutlinedCharacters(Graphics2D graphics, String value, ArrayList<VisualTextLine> lines,
			int firstLine, int lastLine, int[] outlined, int x, int y) {
		FontMetrics metrics = graphics.getFontMetrics();
		int lineHeight = metrics.getHeight();
		graphics.setColor(MUTED);
		for (int index : outlined) {
			for (int i = firstLine; i < lastLine; i++) {
				VisualTextLine line = lines.get(i);
				if (index >= line.start && index < line.end) {
					int cx = x + metrics.stringWidth(value.substring(line.start, index));
					int cw = metrics.stringWidth(value.substring(index, index + 1));
					graphics.drawRect(cx - 1, y + (i - firstLine) * lineHeight, cw + 1, lineHeight - 1);
					break;
				}
			}
		}
	}

	private static int textAvailableWidth(int controlWidth) {
		return Math.max(1, controlWidth - 30);
	}

	private static int visibleTextLines(int controlHeight, int lineHeight) {
		return Math.max(1, (controlHeight - 12) / Math.max(1, lineHeight));
	}

	private static ArrayList<VisualTextLine> visualTextLines(String value, FontMetrics metrics, int availableWidth,
			boolean wrap) {
		ArrayList<VisualTextLine> result = new ArrayList<VisualTextLine>();
		String source = value == null ? "" : value;
		int logicalStart = 0;
		while (logicalStart <= source.length()) {
			int newline = source.indexOf('\n', logicalStart);
			int logicalEnd = newline < 0 ? source.length() : newline;
			if (logicalStart == logicalEnd) {
				result.add(new VisualTextLine(logicalStart, logicalEnd));
			} else if (!wrap) {
				result.add(new VisualTextLine(logicalStart, logicalEnd));
			} else {
				int segmentStart = logicalStart;
				while (segmentStart < logicalEnd) {
					int segmentEnd = segmentStart;
					int width = 0;
					while (segmentEnd < logicalEnd) {
						int charWidth = metrics.charWidth(source.charAt(segmentEnd));
						if (segmentEnd > segmentStart && width + charWidth > availableWidth)
							break;
						width += charWidth;
						segmentEnd++;
					}
					if (segmentEnd == segmentStart)
						segmentEnd++;
					if (segmentEnd < logicalEnd) {
						int wordBreak = segmentEnd;
						while (wordBreak > segmentStart + 1 && !Character.isWhitespace(source.charAt(wordBreak - 1)))
							wordBreak--;
						if (wordBreak > segmentStart + 1)
							segmentEnd = wordBreak;
					}
					result.add(new VisualTextLine(segmentStart, segmentEnd));
					segmentStart = segmentEnd;
				}
			}
			if (newline < 0)
				break;
			logicalStart = newline + 1;
		}
		if (result.isEmpty())
			result.add(new VisualTextLine(0, 0));
		return result;
	}

	private static int visualLineForCaret(ArrayList<VisualTextLine> lines, int caret) {
		for (int i = 0; i < lines.size(); i++) {
			VisualTextLine line = lines.get(i);
			if (caret == line.end && i + 1 < lines.size() && lines.get(i + 1).start == caret)
				continue;
			if (caret >= line.start && caret <= line.end)
				return i;
		}
		return Math.max(0, lines.size() - 1);
	}

	private static final class VisualTextLine {
		final int start;
		final int end;

		VisualTextLine(int start, int end) {
			this.start = start;
			this.end = end;
		}
	}

	private void drawSelectControl(Graphics2D graphics, Control control, int x, int y, int width) {
		drawSurface(graphics, control, x, y, width, CONTROL_HEIGHT);
		graphics.setFont(bodyFont());
		graphics.setColor(control.selectedValue == null ? MUTED : TEXT);
		graphics.drawString(
				ellipsize(graphics, control.selectedValue == null ? "Select…" : control.selectedValue, width - 45),
				x + 11, y + 22);
		graphics.setColor(MUTED);
		int ax = x + width - 17, ay = y + 15;
		graphics.drawLine(ax - 5, ay, ax, ay + 5);
		graphics.drawLine(ax, ay + 5, ax + 5, ay);
	}

	private void drawOpenSelectOverlay(Graphics2D graphics) {
		Control control = activeControl;
		if (control == null || control.type != OmniType.SELECT || control.editOptions || !control.optionsOpen)
			return;
		if (control.options.length == 0)
			return;
		int x = Math.round(control.overlayBounds.position.x - bounds.position.x);
		int y = Math.round(control.overlayBounds.position.y - bounds.position.y);
		int width = control.overlayBounds.getWidth();
		graphics.setFont(bodyFont());
		for (int i = 0; i < control.options.length; i++) {
			int oy = y + i * OPTION_HEIGHT;
			graphics.setColor(i == control.hoveredOption || i == control.selectedIndex ? SURFACE_HOVER : SURFACE);
			graphics.fillRect(x, oy, width, OPTION_HEIGHT);
			graphics.setColor(i == control.hoveredOption || i == control.selectedIndex ? TEXT : MUTED);
			graphics.drawString(control.options[i], x + 11, oy + 19);
		}
		graphics.setColor(OUTLINE);
		graphics.drawRoundRect(x, y, width - 1, control.options.length * OPTION_HEIGHT - 1, 10, 10);
	}

	private void drawImageControl(Graphics2D graphics, Control control, int x, int y, int width, int height) {
		drawSurface(graphics, control, x, y, width, height);
		for (int cy = y + 4; cy < y + height - 4; cy += 12)
			for (int cx = x + 4; cx < x + width - 4; cx += 12) {
				graphics.setColor(
						(((cx - x) + (cy - y)) / 12 & 1) == 0 ? new Color(20, 20, 20) : new Color(34, 34, 34));
				graphics.fillRect(cx, cy, Math.min(12, x + width - 4 - cx), Math.min(12, y + height - 4 - cy));
			}
		if (control.imageValue != null) {
			double scale = Math.min((width - 8d) / control.imageValue.getWidth(),
					(height - 8d) / control.imageValue.getHeight());
			int iw = Math.max(1, (int) (control.imageValue.getWidth() * scale));
			int ih = Math.max(1, (int) (control.imageValue.getHeight() * scale));
			graphics.drawImage(control.imageValue, x + (width - iw) / 2, y + (height - ih) / 2, iw, ih, null);
		} else {
			graphics.setFont(bodyFont());
			graphics.setColor(MUTED);
			String empty = "No image";
			graphics.drawString(empty, x + (width - graphics.getFontMetrics().stringWidth(empty)) / 2,
					y + height / 2 + 5);
		}
	}

	@Override
	public void think(Float delta) {
		layoutNode();
		Vector2D mouse = getCamera().getWorldMouse();
		headerHovered = mouse.x >= bounds.position.x && mouse.x <= bounds.position.x + bounds.size.x
				&& mouse.y >= bounds.position.y && mouse.y <= bounds.position.y + HEADER_HEIGHT;
		closeHovered = showCloseOnHover && headerHovered
				&& overClose(mouse.x - bounds.position.x, mouse.y - bounds.position.y);
		infoHovered = headerHovered && infoX >= 0
				&& Math.abs(mouse.x - (bounds.position.x + infoX)) <= INFO_RADIUS + 2
				&& Math.abs(mouse.y - (bounds.position.y + infoCenterY())) <= INFO_RADIUS + 2;
		// Lift the node above its siblings while its tooltip is showing so the
		// description is never painted underneath another node.
		if (infoHovered && !elevatedForInfo) {
			baseElevation = elevation;
			elevation = Math.max(elevation, INFO_ELEVATION);
			elevatedForInfo = true;
		} else if (!infoHovered && elevatedForInfo) {
			elevation = baseElevation;
			elevatedForInfo = false;
		}
		hoveredPort = null;
		hoveredControl = null;
		hoveredField = null;
		Control overlayControl = openOverlayAt(mouse);
		for (Field field : fields) {
			field.tick(delta == null ? 0f : delta);
			field.port.hovered = false;
			if (!field.isEffectivelyVisible())
				continue;
			if (overlayControl == null && field.showPort && field.port.contains(mouse)) {
				hoveredPort = field.port;
				hoveredField = field;
			}
			if (field.control != null && field.port.connected == null && !field.control.hidden) {
				field.control.tick(delta == null ? 0f : delta);
				field.control.hoveredOption = -1;
				field.control.hovered = false;
				if (overlayControl == null && field.control.bounds.contains(mouse)) {
					field.control.hovered = true;
					hoveredControl = field.control;
					hoveredField = field;
				}
			}
		}
		// An open selector is a modal layer within the card. Resolve it after all
		// ordinary fields so ports and controls geometrically beneath it cannot
		// steal the press.
		if (overlayControl != null) {
			overlayControl.hoveredOption = optionIndexAt(overlayControl, mouse);
			overlayControl.hovered = true;
			hoveredControl = overlayControl;
			hoveredField = fieldFor(overlayControl);
			hoveredPort = null;
		}
		if (selectionDragControl != null) {
			if (!isEffectivelyVisible() || !selectionDragControl.enabled)
				selectionDragControl = null;
			else {
				selectionDragControl.caret = caretAt(selectionDragControl, mouse);
				revealControlCaret(selectionDragControl);
				selectionDragControl.blink = 0f;
			}
		}
		if (hoveredPort != null)
			hoveredPort.hovered = true;
		boolean selectedEmptySpace = drawSelectionBox && bounds.contains(mouse) && hoveredPort == null
				&& hoveredControl == null && !closeHovered;
		// Every selected member must remain movable so SelectionBoxDisplay can
		// propagate the initiating node's drag while preserving group offsets.
		// Once a drag begins, keep it latched until the real left-button release.
		// A fast pointer can leave the header between frames; recomputing movable
		// solely from hover in that frame used to cancel the move prematurely.
		movable = isMouseHold() || drawSelectionBox || (headerHovered && !closeHovered && !infoHovered);
		boolean textHover = hoveredControl != null && hoveredControl.isTextEditable();
		hoverCursor = textHover ? TEXT_CURSOR
				: hoveredPort != null || hoveredControl != null || closeHovered || infoHovered ? graphicsPanel.getHand()
						: (headerHovered && !closeHovered) || selectedEmptySpace ? MOVE_CURSOR : DEFAULT_CURSOR;
		if (isMouseHold() && !historyPrimed && (headerHovered || selectedEmptySpace) && nodeGraph != null) {
			nodeGraph.createHistoricRecord(true);
			historyPrimed = true;
		}
		if (!isMouseHold())
			historyPrimed = false;
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onBlur() {
		closeActiveControl();
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT)
			pressedToggle = null;
		if (!isEffectivelyVisible() || (Display.getHovered() != null && !isHovered()))
			return;
		if (closeHovered && button == ButtonType.LEFT) {
			if (nodeGraph != null)
				nodeGraph.createHistoricRecord(true);
			destroy();
			return;
		}
		if (hoveredPort != null) {
			if (button == ButtonType.LEFT && hoveredPort.enabled && nodeGraph != null)
				nodeGraph.beginConnection(hoveredPort);
			else if (button == ButtonType.RIGHT)
				hoveredPort.disconnect();
			else if (button == ButtonType.CTRL_RIGHT && hoveredPort.contextAction != null)
				hoveredPort.contextAction.accept(hoveredPort);
			return;
		}
		if (hoveredControl != null && button == ButtonType.LEFT) {
			if (activeControl != hoveredControl)
				closeActiveControl();
			activeControl = hoveredControl;
			takeFocus();
			handleControlClick(hoveredControl, mouse);
			return;
		}
		boolean selectedEmptySpace = drawSelectionBox && bounds.contains(mouse) && hoveredPort == null
				&& hoveredControl == null && !closeHovered;
		if (button == ButtonType.LEFT && ((headerHovered && !closeHovered) || selectedEmptySpace)) {
			closeActiveControl();
			movable = true;
			if (!historyPrimed && nodeGraph != null) {
				nodeGraph.createHistoricRecord(true);
				historyPrimed = true;
			}
			setMouseHold(true);
		} else if (button == ButtonType.LEFT)
			closeActiveControl();
	}

	private void handleControlClick(Control control, Vector2D mouse) {
		float localX = mouse.x - control.bounds.position.x;
		if (control.buttonAction != null)
			control.buttonAction.run();
		else if (control.type == OmniType.BOOLEAN)
			pressedToggle = control.enabled ? control : null;
		else if (control.type == OmniType.SELECT && !control.editOptions) {
			int option = optionIndexAt(control, mouse);
			if (control.optionsOpen && option >= 0) {
				control.setSelectedIndex(option);
				control.optionsOpen = false;
			} else if (control.bounds.contains(mouse)) {
				control.optionsOpen = !control.optionsOpen;
				if (control.optionsOpen)
					graphicsPanel.bringToFront(this);
			}
		} else if (control.type == OmniType.NUMBER && control.hasClamp() && localX > control.bounds.size.x - 58) {
			double step = control.isInteger ? 1d : Math.max(.01d, (control.maxValue - control.minValue) / 100d);
			if (localX < control.bounds.size.x - 29)
				step = -step;
			control.setValue(control.numberValue + step);
		} else if (control.isTextEditable()) {
			control.caret = caretAt(control, mouse);
			control.selectionAnchor = control.caret;
			selectionDragControl = control;
			revealControlCaret(control);
			control.blink = 0f;
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			Control toggle = pressedToggle;
			pressedToggle = null;
			Field field = toggle == null ? null : fieldFor(toggle);
			if (field != null && isEnabled() && isEffectivelyVisible() && field.isEffectivelyVisible()
					&& field.enabled && toggle.enabled && !toggle.hidden && field.port.connected == null
					&& mouse != null && toggle.bounds.contains(mouse))
				toggle.setValue(!toggle.booleanValue);
			setMouseHold(false);
			historyPrimed = false;
			if (selectionDragControl != null) {
				selectionDragControl.caret = caretAt(selectionDragControl, mouse);
				revealControlCaret(selectionDragControl);
				selectionDragControl.blink = 0f;
			}
			selectionDragControl = null;
		}
		if (button == ButtonType.LEFT && nodeGraph != null && nodeGraph.getDraggingPort() != null)
			nodeGraph.finishConnection(nodeGraph.findPortAt(mouse));
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		Control control = findControlAt(mouse);
		if (control == null || amount == 0)
			return;
		else if (control.supportsTextScrolling())
			scrollTextControl(control, -amount * 3);
	}

	@Override
	public boolean blocksCameraZoomAt(Vector2D point) {
		Control control = findControlAt(point);
		return control != null && control.supportsTextScrolling();
	}

	@Override
	protected boolean containsInteractivePoint(Vector2D point) {
		if (super.containsInteractivePoint(point))
			return true;
		if (point != null && activeControl != null && activeControl.optionsOpen
				&& activeControl.overlayBounds.contains(point))
			return true;
		if (point != null)
			for (Port port : ports)
				if (port.isEffectivelyVisible() && port.contains(point))
					return true;
		return false;
	}

	private Control findControlAt(Vector2D mouse) {
		Control overlay = openOverlayAt(mouse);
		if (overlay != null)
			return overlay;
		if (mouse != null)
			for (Field field : fields)
				if (field.control != null && field.port.connected == null && field.control.bounds.contains(mouse))
					return field.control;
		return null;
	}

	private Control openOverlayAt(Vector2D mouse) {
		return mouse != null && activeControl != null && activeControl.optionsOpen
				&& activeControl.overlayBounds.contains(mouse) ? activeControl : null;
	}

	private Field fieldFor(Control control) {
		for (Field field : fields)
			if (field.control == control)
				return field;
		return null;
	}

	private int optionIndexAt(Control control, Vector2D mouse) {
		if (control == null || mouse == null || !control.optionsOpen || !control.overlayBounds.contains(mouse))
			return -1;
		int index = (int) ((mouse.y - control.overlayBounds.position.y) / OPTION_HEIGHT);
		return index >= 0 && index < control.options.length ? index : -1;
	}

	FontMetrics textMetrics() {
		return textMetrics != null ? textMetrics : graphicsPanel.getFontMetrics(bodyFont());
	}

	private int caretAt(Control control, Vector2D mouse) {
		FontMetrics metrics = textMetrics();
		return control.caretAt(mouse.x - control.bounds.position.x - 11, mouse.y - control.bounds.position.y - 6,
				metrics, textAvailableWidth(control.bounds.getWidth()));
	}

	private void scrollTextControl(Control control, int lineDelta) {
		if (control == null || lineDelta == 0)
			return;
		FontMetrics metrics = textMetrics();
		ArrayList<VisualTextLine> lines = visualTextLines(control.editorText(), metrics,
				textAvailableWidth(control.bounds.getWidth()), control.wordwrap);
		int visibleLines = visibleTextLines(control.bounds.getHeight(), metrics.getHeight());
		control.scrollBy(lineDelta, lines.size(), visibleLines);
	}

	private void revealControlCaret(Control control) {
		if (control == null || !control.supportsTextScrolling())
			return;
		FontMetrics metrics = textMetrics();
		ArrayList<VisualTextLine> lines = visualTextLines(control.editorText(), metrics,
				textAvailableWidth(control.bounds.getWidth()), control.wordwrap);
		int visibleLines = visibleTextLines(control.bounds.getHeight(), metrics.getHeight());
		int caretLine = visualLineForCaret(lines, control.caret);
		control.revealLine(caretLine, lines.size(), visibleLines);
	}

	private void closeActiveControl() {
		if (activeControl != null) {
			activeControl.optionsOpen = false;
			activeControl.commitEditor();
		}
		activeControl = null;
		selectionDragControl = null;
		pressedToggle = null;
	}

	private void layoutNode() {
		float width = preferredWidth;
		int widest = Math.max(title.length(), subtitle.length());
		for (Field field : fields) {
			widest = Math.max(widest, field.getDisplayLabel().length());
			if (field.control != null && field.control.type != OmniType.SELECT)
				width = Math.max(width, field.control.columns * 9f + PADDING * 2f);
		}
		width = Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, Math.max(width, widest * 9f + 70)));
		bounds.size.x = width;
		float y = HEADER_HEIGHT;
		for (Field field : fields) {
			if (!field.isEffectivelyVisible()) {
				field.bounds.position.set(bounds.position.x, bounds.position.y + y);
				field.bounds.size.set(0, 0);
				continue;
			}
			boolean showControl = field.control != null && field.port.connected == null && !field.control.hidden;
			int controlWidth = Math.round(width - PADDING * 2);
			int controlHeight = showControl ? field.control.preferredHeight(controlWidth) : 0;
			int height = PORT_ROW_HEIGHT + (showControl ? 6 + controlHeight : 0);
			field.bounds.position.set(bounds.position.x, bounds.position.y + y);
			field.bounds.size.set(width, height);
			float px = field.isInput() ? bounds.position.x - PORT_SIZE / 2f
					: bounds.position.x + width - PORT_SIZE / 2f;
			field.port.bounds.position.set(px, bounds.position.y + y + 7);
			field.port.bounds.size.set(field.showPort ? PORT_SIZE : 0, field.showPort ? PORT_SIZE : 0);
			if (showControl) {
				field.control.bounds.position.set(bounds.position.x + PADDING,
						bounds.position.y + y + PORT_ROW_HEIGHT + 2);
				field.control.bounds.size.set(controlWidth, controlHeight);
				if (field.control.type == OmniType.SELECT && !field.control.editOptions) {
					FontMetrics metrics = graphicsPanel.getFontMetrics(bodyFont());
					int overlayWidth = controlWidth;
					for (String option : field.control.options)
						overlayWidth = Math.max(overlayWidth, metrics.stringWidth(option) + 22);
					field.control.overlayBounds.set(field.control.bounds.position.x,
							field.control.bounds.position.y + CONTROL_HEIGHT, overlayWidth,
							field.control.options.length * OPTION_HEIGHT);
				} else {
					field.control.overlayBounds.set(0, 0, 0, 0);
				}
			} else if (field.control != null) {
				field.control.overlayBounds.set(0, 0, 0, 0);
				field.control.optionsOpen = false;
			}
			y += height + FIELD_GAP;
		}
		bounds.size.y = Math.max(HEADER_HEIGHT + PADDING, y + PADDING - FIELD_GAP);
	}

	@Override
	public void keyTyped(KeyEvent event) {
		if (activeControl == null || !isFocused() || !activeControl.isTextEditable())
			return;
		if (Settings.isMac() ? event.isMetaDown() : event.isControlDown())
			return;
		char c = event.getKeyChar();
		if (!Character.isISOControl(c))
			activeControl.replaceSelection(String.valueOf(c));
	}

	@Override
	public void keyPressed(KeyEvent event) {
		if (activeControl == null || !isFocused())
			return;
		Control control = activeControl;
		boolean command = Settings.isMac() ? event.isMetaDown() : event.isControlDown();
		if (command && event.getKeyCode() == KeyEvent.VK_ENTER)
			return;
		if (command) {
			switch (event.getKeyCode()) {
			case KeyEvent.VK_A:
				control.selectAll();
				return;
			case KeyEvent.VK_C:
				copy(control.selectedText());
				return;
			case KeyEvent.VK_X:
				copy(control.selectedText());
				if (control.hasSelection())
					control.replaceSelection("");
				return;
			case KeyEvent.VK_V:
				control.replaceSelection(paste());
				return;
			case KeyEvent.VK_Z:
				if (event.isShiftDown())
					control.redo();
				else
					control.undo();
				return;
			case KeyEvent.VK_Y:
				control.redo();
				return;
			default:
				break;
			}
		}
		boolean selecting = (event.getModifiersEx() & InputEvent.SHIFT_DOWN_MASK) != 0;
		switch (event.getKeyCode()) {
		case KeyEvent.VK_BACK_SPACE:
			control.backspace();
			break;
		case KeyEvent.VK_DELETE:
			control.deleteForward();
			break;
		case KeyEvent.VK_LEFT:
			control.moveCaret(-1, selecting);
			break;
		case KeyEvent.VK_RIGHT:
			control.moveCaret(1, selecting);
			break;
		case KeyEvent.VK_HOME:
			control.moveCaretTo(0, selecting);
			break;
		case KeyEvent.VK_END:
			control.moveCaretTo(control.editorText().length(), selecting);
			break;
		case KeyEvent.VK_ENTER:
			if (control.multiline || control.rows > 1 || control.editOptions)
				control.replaceSelection("\n");
			break;
		case KeyEvent.VK_UP:
			if (control.type == OmniType.SELECT)
				control.setSelectedIndex(control.selectedIndex - 1);
			break;
		case KeyEvent.VK_DOWN:
			if (control.type == OmniType.SELECT)
				control.setSelectedIndex(control.selectedIndex + 1);
			break;
		case KeyEvent.VK_ESCAPE:
			control.optionsOpen = false;
			activeControl = null;
			break;
		default:
			break;
		}
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	@Override
	public void destroy() {
		if (isDestroyed())
			return;
		graphicsPanel.removeKeyListener(this);
		clearFields();
		super.destroy();
		if (nodeGraph != null) {
			nodeGraph.removeNode(this);
			nodeGraph.changed = true;
		}
	}

	private static void restoreHint(Graphics2D graphics, RenderingHints.Key key, Object value) {
		if (value != null)
			graphics.setRenderingHint(key, value);
	}

	private static String ellipsize(Graphics2D graphics, String value, int width) {
		if (value == null)
			return "";
		FontMetrics metrics = graphics.getFontMetrics();
		if (metrics.stringWidth(value) <= width)
			return value;
		int end = value.length();
		while (end > 0 && metrics.stringWidth(value.substring(0, end) + "…") > width)
			end--;
		return value.substring(0, end) + "…";
	}

	private static void copy(String value) {
		if (value == null || value.isEmpty())
			return;
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(value), null);
		} catch (Exception ignored) {
		}
	}

	private static String paste() {
		try {
			Object value = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
			return value == null ? "" : String.valueOf(value);
		} catch (Exception ignored) {
			return "";
		}
	}

	/** Plain field state; never a Display. */
	public static class Field implements ValuableDisplay {
		public final Node parentNode;
		public final Port port;
		public final Box bounds = new Box();
		public final String label;
		/**
		 * Optional text drawn in place of {@link #label}. The label stays the field's
		 * identity for lookups and connections; this only changes what is shown.
		 */
		public String displayLabel;
		public Control control;
		public boolean visible = true;
		public boolean hidden;
		public boolean enabled = true;
		public boolean showLabel = true;
		public boolean showPort = true;
		public Consumer<Float> tickAction;
		public Runnable processAction;
		public Supplier<Object> valueSupplier;
		private Object value;

		public Field(Node parentNode, String label, boolean input, Control control) {
			this.parentNode = Objects.requireNonNull(parentNode);
			this.label = label == null ? "" : label.trim();
			this.control = control;
			port = new Port(this, input);
			if (control != null)
				control.owner = parentNode;
		}

		public boolean isInput() {
			return port.isInput;
		}

		public String getLabel() {
			return label;
		}

		public String getDisplayLabel() {
			return displayLabel == null || displayLabel.isBlank() ? label : displayLabel;
		}

		public Port getPort() {
			return port;
		}

		@Override
		public Object getValue() {
			if (isInput() && port.connected != null)
				return port.getValue();
			if (valueSupplier != null)
				return valueSupplier.get();
			if (control != null)
				return control.getValue();
			return value;
		}

		@Override
		public void setValue(Object value) {
			this.value = value;
			port.value = value;
			if (control != null && port.connected == null)
				control.setValue(value);
		}

		void setPortValue(Object value) {
			this.value = value;
			port.value = value;
		}

		public void process() {
			if (processAction != null)
				processAction.run();
		}

		public void tick(float delta) {
			if (tickAction != null)
				tickAction.accept(delta);
		}

		public boolean isEffectivelyVisible() {
			return visible && !hidden && parentNode.isEffectivelyVisible();
		}

		public Field setControl(Control value) {
			control = value;
			if (value != null)
				value.owner = parentNode;
			parentNode.layoutNode();
			return this;
		}

		public Field setColor(Color value) {
			port.color = value == null ? Color.WHITE : value;
			return this;
		}
	}

	/** Plain connection endpoint; never a Display. */
	public static class Port {
		public final Field field;
		public final Node parentNode;
		public final boolean isInput;
		public final Box bounds = new Box();
		public boolean enabled = true;
		public boolean editable;
		public boolean drawLabel = true;
		public boolean selected;
		public Color color;
		public Consumer<Port> contextAction;
		public Consumer<Port> connectAction;
		public Consumer<Port> disconnectAction;
		private volatile Object value;
		private Port connected;
		private boolean hovered;
		private boolean wireMode;

		private Port(Field field, boolean input) {
			this.field = field;
			parentNode = field.parentNode;
			isInput = input;
			color = input ? new Color(77, 151, 255) : new Color(0, 194, 153);
		}

		public String getLabel() {
			return field.label;
		}

		public boolean isHovered() {
			return hovered;
		}

		public Color getColor() {
			return color;
		}

		public Port getConnected() {
			return connected;
		}

		public void setConnected(Port other) {
			if (other == this)
				return;
			if (!isInput) {
				if (other != null && other.isInput)
					other.setConnected(this);
				return;
			}
			if (other != null && other.isInput)
				return;
			Port previous = connected;
			if (previous == other)
				return;
			if (previous != null && disconnectAction != null)
				disconnectAction.accept(previous);
			connected = other;
			if (other != null && connectAction != null)
				connectAction.accept(other);
			parentNode.changed = true;
			parentNode.layoutNode();
		}

		public void disconnect() {
			if (isInput) {
				Port previous = connected;
				connected = null;
				if (previous != null && disconnectAction != null)
					disconnectAction.accept(previous);
			} else if (parentNode.nodeGraph != null)
				for (Port port : new ArrayList<Port>(parentNode.nodeGraph.allPorts))
					if (port.connected == this)
						port.disconnect();
			parentNode.layoutNode();
		}

		public void severConnections() {
			disconnect();
		}

		public void detach() {
			if (isInput)
				connected = null;
			else if (parentNode.nodeGraph != null)
				for (Port port : new ArrayList<Port>(parentNode.nodeGraph.allPorts))
					if (port.connected == this)
						port.connected = null;
		}

		public Object getValue() {
			if (isInput && connected != null)
				value = connected.getValue();
			if (!isInput)
				return field.valueSupplier != null ? field.valueSupplier.get() : field.value;
			return value;
		}

		public void setValue(Object value) {
			this.value = value;
		}

		public String getID() {
			return getID(parentNode.nodeGraph == null ? new ArrayList<Node>() : parentNode.nodeGraph.nodes);
		}

		public String getID(ArrayList<?> nodes) {
			return nodes.indexOf(parentNode) + ":" + field.label;
		}

		public Vector2D getCenter() {
			return bounds.getCenter();
		}

		public boolean contains(Vector2D point) {
			return point != null && point.x >= bounds.position.x - PORT_HIT_MARGIN
					&& point.x < bounds.position.x + bounds.size.x + PORT_HIT_MARGIN
					&& point.y >= bounds.position.y - PORT_HIT_MARGIN
					&& point.y < bounds.position.y + bounds.size.y + PORT_HIT_MARGIN;
		}

		public boolean isEffectivelyVisible() {
			return enabled && field.isEffectivelyVisible();
		}

		public void drawConnection(Graphics2D graphics) {
			if (!isInput || connected == null || !isEffectivelyVisible() || !connected.isEffectivelyVisible())
				return;

			Vector2D from = connected.getCenter(), to = getCenter();
			float handle = Math.min(180f, Math.max(45f, Math.abs(to.x - from.x) * .48f));
			CubicCurve2D.Float curve = new CubicCurve2D.Float(from.x, from.y, from.x + handle, from.y, to.x - handle,
					to.y, to.x, to.y);
			graphics.setColor(new Color(0, 0, 0, 220));
			graphics.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			graphics.draw(curve);
			graphics.setColor(hovered || connected.hovered ? Color.WHITE : connected.color);
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
					parentNode.getCamera().zoom > Node.HIGH_DETAIL_ZOOM ? RenderingHints.VALUE_ANTIALIAS_ON
							: RenderingHints.VALUE_ANTIALIAS_OFF);
			graphics.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			graphics.draw(curve);
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

		}

		void drawConnectionTo(Graphics2D graphics, Vector2D target, Color wireColor) {
			if (target == null || !isEffectivelyVisible())
				return;
			Vector2D from = getCenter();
			Vector2D to = target;
			if (isInput) {
				Vector2D swap = from;
				from = to;
				to = swap;
			}
			float handle = Math.min(180f, Math.max(45f, Math.abs(to.x - from.x) * .48f));
			CubicCurve2D.Float curve = new CubicCurve2D.Float(from.x, from.y, from.x + handle, from.y, to.x - handle,
					to.y, to.x, to.y);
			graphics.setColor(new Color(0, 0, 0, 220));
			graphics.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			graphics.draw(curve);
			graphics.setColor(wireColor == null ? Color.WHITE : wireColor);
			graphics.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			graphics.draw(curve);
		}

		void setWireMode(boolean value) {
			wireMode = value;
		}

		private void destroy() {
			disconnect();
			if (parentNode.nodeGraph != null)
				parentNode.nodeGraph.removePort(this);
		}
	}

	/**
	 * Styling for one text value. {@code colors} holds one entry per character, null
	 * for the default text colour; {@code outlined} lists characters to box.
	 */
	public record TextHighlight(Color[] colors, int[] outlined) {
	}

	/** Styles a text control's value. {@code caret} is -1 while the control is unfocused. */
	@FunctionalInterface
	public interface TextHighlighter {
		TextHighlight highlight(String text, int caret);
	}

	/** Plain editable value state. Node performs all drawing and input. */
	public static class Control implements ValuableDisplay {
		public final Box bounds = new Box();
		public final Box overlayBounds = new Box();
		public OmniType type;
		public String[] options = new String[0];
		public boolean editOptions;
		public boolean showEditButton = true;
		public boolean isInteger;
		public boolean wordwrap;
		public boolean multiline;
		public boolean hidden;
		public boolean enabled = true;
		public int columns;
		public int rows;
		public Consumer<Control> changeAction;
		public Consumer<Float> tickAction;
		public Runnable buttonAction;
		public TextHighlighter highlighter;
		private Node owner;
		private String text = "";
		private Object objectValue;
		private BufferedImage imageValue;
		private boolean booleanValue;
		private double numberValue;
		private double minValue;
		private double maxValue;
		private int selectedIndex = -1;
		private String selectedValue;
		private boolean hovered;
		private boolean optionsOpen;
		private int hoveredOption = -1;
		private boolean revealSecret;
		private int caret;
		private int selectionAnchor = -1;
		private int scrollLine;
		private float blink;
		private final Deque<String> undo = new ArrayDeque<String>();
		private final Deque<String> redo = new ArrayDeque<String>();
		private String highlightedText;
		private int highlightedCaret;
		private TextHighlight highlight;

		public Control(OmniType type) {
			this(type, 25, 1);
		}

		public Control(OmniType type, int columns, int rows) {
			this.type = type == null ? OmniType.ANY : type;
			this.columns = Math.max(8, columns);
			this.rows = Math.max(1, rows);
			multiline = wordwrap = this.type == OmniType.TEXT;
		}

		public static Control text(Object value) {
			Control c = new Control(OmniType.TEXT);
			c.setValue(value);
			return c;
		}

		public static Control number(Number value) {
			Control c = new Control(OmniType.NUMBER);
			c.setValue(value);
			return c;
		}

		public static Control toggle(Boolean value) {
			Control c = new Control(OmniType.BOOLEAN);
			c.setValue(value);
			return c;
		}

		public static Control select(String options, Object value) {
			Control c = new Control(OmniType.SELECT);
			c.setOptions(options);
			c.setValue(value);
			return c;
		}

		public static Control button(String label, Runnable action) {
			Control c = new Control(OmniType.ANY);
			c.objectValue = label == null ? "" : label;
			c.text = String.valueOf(c.objectValue);
			c.buttonAction = action;
			return c;
		}

		public Object getValue() {
			switch (type) {
			case TEXT:
			case SECRET:
				return text;
			case JSON:
				try {
					String json = text == null ? "" : text.trim();
					return json.startsWith("[") ? new JSONArray(json) : new JSONObject(json);
				} catch (Exception e) {
					return null;
				}
			case NUMBER:
				if (isInteger)
					return Integer.valueOf((int) Math.round(numberValue));
				return Double.valueOf(numberValue);
			case BOOLEAN:
				return booleanValue;
			case SELECT:
				return selectedValue;
			case IMAGE:
				// Video controls share this type and keep their value in objectValue.
				return imageValue != null ? encodeImage(imageValue) : objectValue;
			case ANY:
			default:
				return objectValue;
			}
		}

		public void setValue(Object value) {
			Object before = getValue();
			switch (type) {
			case TEXT:
			case SECRET:
			case JSON:
				text = value == null ? "" : String.valueOf(value);
				scrollLine = 0;
				break;
			case NUMBER:
				try {
					numberValue = value instanceof Number ? ((Number) value).doubleValue()
							: Double.parseDouble(String.valueOf(value));
				} catch (Exception e) {
					numberValue = 0;
				}
				clampNumber();
				text = formatNumber(numberValue);
				break;
			case BOOLEAN:
				booleanValue = value instanceof Boolean ? (Boolean) value : Boolean.parseBoolean(String.valueOf(value));
				break;
			case SELECT:
				selectValue(value);
				break;
			case IMAGE:
				// Saved quick values come back as base64 text; decode them so the
				// image is shown and getValue() does not silently report null.
				imageValue = decodeImage(value);
				objectValue = imageValue == null ? value : null;
				break;
			case ANY:
			default:
				objectValue = value;
				text = value == null ? "" : String.valueOf(value);
				break;
			}
			caret = editorText().length();
			if (!Objects.equals(before, getValue()))
				changed();
		}

		public String getText() {
			return editorText();
		}

		public int getScrollLine() {
			return scrollLine;
		}

		public void setText(String value) {
			replaceEditorText(value == null ? "" : value, false);
		}

		public void setType(OmniType value) {
			type = value == null ? OmniType.ANY : value;
		}

		public void setType(Class<?> value) {
			if (value == null || value == Object.class)
				type = OmniType.ANY;
			else if (Boolean.class.isAssignableFrom(value) || value == boolean.class)
				type = OmniType.BOOLEAN;
			else if (Number.class.isAssignableFrom(value) || value.isPrimitive())
				type = OmniType.NUMBER;
			else if (BufferedImage.class.isAssignableFrom(value))
				type = OmniType.IMAGE;
			else if (JSONObject.class.isAssignableFrom(value) || JSONArray.class.isAssignableFrom(value))
				type = OmniType.JSON;
			else if (value.isArray())
				type = OmniType.SELECT;
			else
				type = OmniType.TEXT;
		}

		public void setClamp(int min, int max) {
			minValue = min;
			maxValue = max;
			clampNumber();
		}

		public boolean hasClamp() {
			return maxValue > minValue;
		}

		public void setOptions(String value) {
			setOptions(value == null || value.trim().isEmpty() ? new String[0] : value.trim().split("\\R"));
		}

		public void setOptions(String[] value) {
			options = value == null ? new String[0]
					: Arrays.stream(value).map(v -> v == null ? "" : v.trim()).toArray(String[]::new);
			scrollLine = 0;
			if (options.length == 0) {
				selectedIndex = -1;
				selectedValue = null;
			} else if (selectedValue == null || !Arrays.asList(options).contains(selectedValue))
				setSelectedIndex(0);
			if (editOptions)
				text = String.join("\n", options);
		}

		public int getSelectedIndex() {
			return selectedIndex;
		}

		public void setSelectedIndex(int index) {
			if (options.length == 0) {
				selectedIndex = -1;
				selectedValue = null;
				return;
			}
			selectedIndex = Math.max(0, Math.min(options.length - 1, index));
			selectedValue = options[selectedIndex];
			changed();
		}

		public boolean isHovered() {
			return hovered;
		}

		public boolean isOptionsEditorFocused() {
			return owner != null && owner.activeControl == this && type == OmniType.SELECT && editOptions;
		}

		public boolean isFocused() {
			return owner != null && owner.activeControl == this;
		}

		public void tick(float delta) {
			blink = (blink + delta) % 1.1f;
			if (tickAction != null)
				tickAction.accept(delta);
		}

		int preferredHeight(int availableWidth) {
			if (type == OmniType.IMAGE)
				return Math.max(130, rows * 28);
			if (type == OmniType.TEXT || type == OmniType.JSON || type == OmniType.SECRET
					|| (type == OmniType.SELECT && editOptions)) {
				int visualRows = editorText().split("\\R", -1).length;
				if (wordwrap && owner != null) {
					FontMetrics metrics = owner.textMetrics();
					visualRows = visualTextLines(editorText(), metrics, textAvailableWidth(availableWidth), true)
							.size();
				}
				int desiredRows = Math.min(12, Math.max(rows, multiline ? visualRows : rows));
				if (desiredRows > 1)
					return desiredRows * 22 + 18;
			}
			return CONTROL_HEIGHT;
		}

		boolean isTextEditable() {
			if (buttonAction != null)
				return false;
			return type == OmniType.TEXT || type == OmniType.JSON || type == OmniType.SECRET || type == OmniType.NUMBER
					|| type == OmniType.ANY || (type == OmniType.SELECT && editOptions);
		}

		boolean supportsTextScrolling() {
			return isTextEditable() && (multiline || wordwrap || rows > 1 || editOptions);
		}

		String editorText() {
			if (type == OmniType.SELECT && editOptions)
				return text.isEmpty() ? String.join("\n", options) : text;
			if (type == OmniType.NUMBER)
				return text;
			if (type == OmniType.ANY && objectValue != null)
				return String.valueOf(objectValue);
			return text;
		}

		private TextHighlight highlight(int caretPosition) {
			if (highlighter == null)
				return null;
			String value = editorText();
			if (highlight == null || caretPosition != highlightedCaret || !value.equals(highlightedText)) {
				highlight = highlighter.highlight(value, caretPosition);
				highlightedText = value;
				highlightedCaret = caretPosition;
			}
			return highlight;
		}

		int caretAt(float localX, float localY, FontMetrics metrics, int availableWidth) {
			String value = editorText();
			if (type == OmniType.SECRET && !revealSecret)
				value = "•".repeat(value.length());
			ArrayList<VisualTextLine> lines = visualTextLines(value, metrics, availableWidth, wordwrap);
			int lineIndex = Math.max(0, Math.min(lines.size() - 1,
					scrollLine + (int) Math.floor(Math.max(0, localY) / metrics.getHeight())));
			VisualTextLine line = lines.get(lineIndex);
			// Measure prefixes with stringWidth, matching how the selection and caret are drawn.
			int previous = 0;
			int index = line.start;
			while (index < line.end) {
				int next = metrics.stringWidth(value.substring(line.start, index + 1));
				if (localX < (previous + next) / 2f)
					break;
				previous = next;
				index++;
			}
			return Math.max(0, Math.min(value.length(), index));
		}

		void replaceEditorText(String value, boolean record) {
			String current = editorText();
			if (record && !Objects.equals(current, value)) {
				undo.push(current);
				redo.clear();
			}
			text = value;
			caret = Math.min(caret, text.length());
			selectionAnchor = -1;
			scrollLine = 0;
			syncEditorValue();
			changed();
		}

		void syncEditorValue() {
			if (type == OmniType.NUMBER)
				try {
					numberValue = Double.parseDouble(text.trim());
					clampNumber();
				} catch (Exception ignored) {
				}
			else if (type == OmniType.SELECT && editOptions) {
				options = text.isEmpty() ? new String[0] : text.split("\\R", -1);
				if (selectedValue == null && options.length > 0)
					setSelectedIndex(0);
			} else if (type == OmniType.ANY)
				objectValue = text;
		}

		void replaceSelection(String replacement) {
			String value = editorText();
			int start = hasSelection() ? Math.min(caret, selectionAnchor) : caret;
			int end = hasSelection() ? Math.max(caret, selectionAnchor) : caret;
			String candidate = value.substring(0, start) + replacement + value.substring(end);
			if (type == OmniType.NUMBER && !isPotentialNumber(candidate))
				return;
			undo.push(value);
			redo.clear();
			text = candidate;
			caret = start + replacement.length();
			selectionAnchor = -1;
			syncEditorValue();
			changed();
			revealCaret();
		}

		void commitEditor() {
			if (type != OmniType.NUMBER)
				return;
			try {
				numberValue = Double.parseDouble(text.trim());
				clampNumber();
			} catch (Exception ignored) {
			}
			text = formatNumber(numberValue);
			caret = Math.min(caret, text.length());
			selectionAnchor = -1;
		}

		void backspace() {
			if (hasSelection()) {
				replaceSelection("");
				return;
			}
			if (caret > 0) {
				selectionAnchor = caret - 1;
				replaceSelection("");
			}
		}

		void deleteForward() {
			if (hasSelection()) {
				replaceSelection("");
				return;
			}
			if (caret < editorText().length()) {
				selectionAnchor = caret + 1;
				replaceSelection("");
			}
		}

		void moveCaret(int delta, boolean selecting) {
			moveCaretTo(caret + delta, selecting);
		}

		void moveCaretTo(int position, boolean selecting) {
			if (selecting && selectionAnchor < 0)
				selectionAnchor = caret;
			if (!selecting)
				selectionAnchor = -1;
			caret = Math.max(0, Math.min(editorText().length(), position));
			blink = 0;
			revealCaret();
		}

		void selectAll() {
			selectionAnchor = 0;
			caret = editorText().length();
			revealCaret();
		}

		boolean hasSelection() {
			return selectionAnchor >= 0 && selectionAnchor != caret;
		}

		String selectedText() {
			return hasSelection()
					? editorText().substring(Math.min(caret, selectionAnchor), Math.max(caret, selectionAnchor))
					: "";
		}

		void undo() {
			if (undo.isEmpty())
				return;
			redo.push(editorText());
			text = undo.pop();
			caret = text.length();
			syncEditorValue();
			changed();
			revealCaret();
		}

		void redo() {
			if (redo.isEmpty())
				return;
			undo.push(editorText());
			text = redo.pop();
			caret = text.length();
			syncEditorValue();
			changed();
			revealCaret();
		}

		boolean caretVisible() {
			return blink < .55f;
		}

		void selectValue(Object value) {
			if (value instanceof Number) {
				setSelectedIndex(((Number) value).intValue());
				return;
			}
			String requested = value == null ? null : String.valueOf(value);
			int index = requested == null ? -1 : Arrays.asList(options).indexOf(requested);
			if (index >= 0)
				setSelectedIndex(index);
			else if (options.length > 0)
				setSelectedIndex(0);
			else
				selectedValue = requested;
		}

		void clampNumber() {
			if (hasClamp())
				numberValue = Math.max(minValue, Math.min(maxValue, numberValue));
		}

		void scrollBy(int delta, int totalLines, int visibleLines) {
			scrollLine += delta;
			clampScroll(totalLines, visibleLines);
		}

		void revealLine(int line, int totalLines, int visibleLines) {
			if (line < scrollLine)
				scrollLine = line;
			else if (line >= scrollLine + visibleLines)
				scrollLine = line - visibleLines + 1;
			clampScroll(totalLines, visibleLines);
		}

		void clampScroll(int totalLines, int visibleLines) {
			scrollLine = Math.max(0, Math.min(Math.max(0, totalLines - visibleLines), scrollLine));
		}

		private void revealCaret() {
			if (owner != null)
				owner.revealControlCaret(this);
		}

		void changed() {
			if (owner != null)
				owner.changed = true;
			if (changeAction != null)
				changeAction.accept(this);
		}

		static String formatNumber(double value) {
			if (Math.rint(value) == value)
				return Long.toString(Math.round(value));
			return String.format(java.util.Locale.ROOT, "%.6f", value).replaceFirst("0+$", "").replaceFirst("\\.$", "");
		}

		private static boolean isPotentialNumber(String value) {
			if (value == null || value.isEmpty())
				return true;
			return value.matches("[-+]?(?:(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][-+]?\\d*)?|\\d*\\.?\\d*)");
		}

		/** Accepts an image, PNG/JPEG bytes, base64, a data URL or an image file path. */
		static BufferedImage decodeImage(Object value) {
			if (value instanceof BufferedImage)
				return (BufferedImage) value;
			try {
				byte[] bytes = null;
				if (value instanceof byte[]) {
					bytes = (byte[]) value;
				} else if (value instanceof CharSequence) {
					String data = value.toString().trim();
					if (data.isEmpty())
						return null;
					if (data.startsWith("data:")) {
						data = data.substring(data.indexOf(',') + 1);
					} else {
						java.io.File file = new java.io.File(data);
						if (data.length() < 4096 && file.isFile())
							return ImageIO.read(file);
					}
					bytes = Base64.getDecoder().decode(data.replaceAll("\\s", ""));
				}
				return bytes == null || bytes.length == 0 ? null
						: ImageIO.read(new java.io.ByteArrayInputStream(bytes));
			} catch (Exception e) {
				return null;
			}
		}

		static String encodeImage(BufferedImage image) {
			if (image == null)
				return null;
			try {
				ByteArrayOutputStream output = new ByteArrayOutputStream();
				ImageIO.write(image, "png", output);
				return Base64.getEncoder().encodeToString(output.toByteArray());
			} catch (Exception e) {
				return null;
			}
		}
	}
}
