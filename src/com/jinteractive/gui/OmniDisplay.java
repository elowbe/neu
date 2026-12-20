package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.lang.reflect.Array;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import javax.imageio.ImageIO;

import org.json.JSONObject;

import com.jinteractive.gui.nodes.Node;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * A single, adaptive value editor.
 * <p>
 * Earlier versions eagerly created a row containing a number input, code editor,
 * password input, two toggles, label, image display, slider, option list, menu
 * button and a second code editor. Hidden controls still lived in the panel,
 * listened for input and retained sizeable render tables. This implementation is
 * one {@link Display}: it owns only the small amount of state needed by the active
 * mode and paints the appropriate control itself.
 * </p>
 * <p>
 * Text modes support keyboard and mouse selection, clipboard commands, undo/redo,
 * word navigation, multiline editing and scrolling. Number, boolean, secret,
 * image and select modes are likewise implemented directly rather than delegated
 * to child displays.
 * </p>
 */
public class OmniDisplay extends Display implements ValuableDisplay, KeyListener {
    private static final long serialVersionUID = 1L;

    private static final int PADDING = 10;
    private static final int TITLE_HEIGHT = 25;
    private static final int COMPACT_TITLE_HEIGHT = 8;
    private static final int CONTROL_HEIGHT = 46;
    private static final int LINE_HEIGHT = 23;
    private static final int OPTION_HEIGHT = 32;
    private static final int MAX_VISIBLE_OPTIONS = 8;
    private static final int HISTORY_LIMIT = 100;
    private static final int CORNER_RADIUS = 12;

    // OLED theme: every surface is true black; visual hierarchy comes only from
    // white opacity so the palette remains strictly monochrome.
    private static final Color BACKGROUND = Color.BLACK;
    private static final Color SURFACE = Color.BLACK;
    private static final Color SURFACE_HOVER = new Color(255, 255, 255, 32);
    private static final Color BORDER = new Color(255, 255, 255, 112);
    private static final Color MUTED = new Color(255, 255, 255, 168);
    private static final Color TEXT = Color.WHITE;
    private static final Color ACCENT = Color.WHITE;
    private static final Color ACCENT_DARK = new Color(255, 255, 255, 72);
    private static final Color DANGER = Color.WHITE;
    private static final Color CHECKER = new Color(255, 255, 255, 28);
    private static final Font UI_FONT = Fonts.FONT == null
            ? new Font(Font.MONOSPACED, Font.PLAIN, 16) : Fonts.FONT;
    private static final Cursor INPUT_CURSOR = new Cursor(Cursor.TEXT_CURSOR);
    private static final Cursor ACTION_CURSOR = new Cursor(Cursor.HAND_CURSOR);
    private static final Cursor DEFAULT_CURSOR = new Cursor(Cursor.DEFAULT_CURSOR);

    private final String title;
    private final int columns;
    private final int rows;

    // Public configuration retained from the original control.
    public OmniType type;
    public boolean editOptions;
    public boolean isInteger;
    public boolean wordwrap;
    public String[] options = new String[0];
    public Node node;
    public boolean showEditButton;
    /** Lightweight compatibility view for the former child option editor. */
    @Deprecated
    public final OptionsTextInputAccess optionsTextInput = new OptionsTextInputAccess();
    /** Lightweight compatibility view for the former child option list. */
    @Deprecated
    public final OptionsDisplayAccess optionsDisplay = new OptionsDisplayAccess();
    int selectedIndex = -1;

    private boolean showSecretCheckbox = true;
    private int minValue;
    private int maxValue;

    // Per-mode values. Keeping these separate preserves values when modes change.
    private String textValue = "";
    private String secretValue = "";
    private String optionsEditorValue = "";
    private String numberText = "0";
    private boolean booleanValue;
    private boolean revealSecret;
    private Object objectValue;
    private BufferedImage imageValue;
    private String selectedValue;

    // Interaction state shared by whichever text editor is active.
    private int cursor;
    private int selectionAnchor = -1;
    private int preferredColumn = -1;
    private int verticalScroll;
    private int horizontalScroll;
    private boolean selecting;
    private boolean sliding;
    private boolean optionsOpen;
    private int optionScroll;
    private int highlightedOption = -1;
    private float cursorBlink;
    private float toggleAnimation;
    private String typeAhead = "";
    private long lastTypeAheadTime;

    private final Deque<EditState> undo = new ArrayDeque<EditState>();
    private final Deque<EditState> redo = new ArrayDeque<EditState>();
    private transient String[] observedOptions;
    private boolean observedEditOptions;
    private transient String cachedLayoutSource;
    private transient boolean cachedLayoutWordwrap;
    private transient List<VisualLine> cachedLayout;
    private transient String obscuredSource;
    private transient String obscuredValue;

    public OmniDisplay(GraphicsPanel panel, Camera camera, OmniType type, String title, int cols, int rows) {
        super(panel, camera, new Box(0, 0, 1, 1));
        this.title = title == null ? "" : title;
        this.columns = Math.max(4, cols);
        this.rows = Math.max(1, rows);
        this.type = type == null ? OmniType.ANY : type;
        movable = false;
        clipBounds = false;
        hoverCursor = INPUT_CURSOR;
        panel.addKeyListener(this);
        panel.setFocusTraversalKeysEnabled(false);
        updateBounds();
    }

    public OmniDisplay(GraphicsPanel panel, Camera camera, Class<?> type, String title, int cols, int rows) {
        this(panel, camera, OmniType.ANY, title, cols, rows);
        setType(type);
    }

    /** Sets an inclusive numeric slider range. Equal endpoints restore text input. */
    public void setClamp(int min, int max) {
        minValue = min;
        maxValue = max;
        if (hasClamp()) {
            setNumber(numberValue());
        }
        updateBounds();
    }

    public void setType(OmniType type) {
        OmniType next = type == null ? OmniType.ANY : type;
        if (this.type != next) {
            this.type = next;
            resetEditorInteraction();
            optionsOpen = false;
        }
        updateCursorForActiveEditor();
        updateBounds();
    }

    public void setType(Class<?> valueType) {
        if (valueType == null || valueType == Object.class) {
            setType(OmniType.ANY);
        } else if (valueType.isArray() || valueType.isEnum()) {
            setType(OmniType.SELECT);
        } else if (isNumericClass(valueType)) {
            isInteger = isIntegralClass(valueType);
            setType(OmniType.NUMBER);
        } else if (valueType == String.class || CharSequence.class.isAssignableFrom(valueType)) {
            setType(OmniType.TEXT);
        } else if (valueType == Boolean.class || valueType == Boolean.TYPE) {
            setType(OmniType.BOOLEAN);
        } else if (BufferedImage.class.isAssignableFrom(valueType)
                || valueType.getSimpleName().toLowerCase(Locale.ROOT).contains("video")) {
            setType(OmniType.IMAGE);
        } else {
            setType(OmniType.ANY);
        }
    }

    /** Re-evaluates externally mutable public configuration. */
    public void build() {
        if (!Arrays.equals(observedOptions, options)) {
            applyOptions(options, false);
        }
        if (observedEditOptions != editOptions) {
            observedEditOptions = editOptions;
            resetEditorInteraction();
            updateCursorForActiveEditor();
        }
        optionsTextInput.hidden = effectiveType() != OmniType.SELECT || !editOptions;
        optionsDisplay.hidden = effectiveType() != OmniType.SELECT || editOptions;
        updateBounds();
    }

    @Override
    public Object getValue() {
        switch (effectiveType()) {
        case TEXT:
            return textValue;
        case JSON:
            try {
                return new JSONObject(textValue);
            } catch (Exception invalidJson) {
                return null;
            }
        case SECRET:
            return secretValue;
        case NUMBER:
            return numericResult();
        case BOOLEAN:
            return booleanValue;
        case IMAGE:
            return encodeImage(imageValue);
        case SELECT:
            return selectedValue;
        case ANY:
        default:
            return objectValue;
        }
    }

    @Override
    public void setValue(Object newValue) {
        Object before = getValue();
        switch (effectiveType()) {
        case TEXT:
            textValue = stringValue(newValue);
            break;
        case JSON:
            textValue = newValue instanceof JSONObject ? newValue.toString() : stringValue(newValue);
            break;
        case SECRET:
            secretValue = stringValue(newValue);
            break;
        case NUMBER:
            setNumber(parseNumber(newValue));
            break;
        case BOOLEAN:
            booleanValue = parseBoolean(newValue);
            break;
        case IMAGE:
            setImage(newValue);
            break;
        case SELECT:
            setSelectedValue(newValue);
            break;
        case ANY:
        default:
            inferAndSet(newValue);
            break;
        }
        resetEditorInteraction();
        updateCursorForActiveEditor();
        updateBounds();
        markNodeChanged(before, getValue());
    }

    /** Convenience API for text-like modes. */
    public String getText() {
        return editorText();
    }

    /** Convenience API for text-like modes. */
    public void setText(String text) {
        setEditorText(text == null ? "" : text);
        resetEditorInteraction();
        updateCursorForActiveEditor();
    }

    public void setOptions(String options) {
        String value = options == null ? "" : options.strip();
        applyOptions(value.isEmpty() ? new String[0] : value.split("\\R", -1), true);
    }

    public void setOptions(String[] options) {
        applyOptions(options, true);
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
        selectOption(clampIndex(index, options.length));
    }

    public boolean isSecretVisible() {
        return revealSecret;
    }

    public void setSecretVisible(boolean visible) {
        revealSecret = visible;
    }

    /** Returns whether the integrated Select-options text editor owns focus. */
    public boolean isOptionsEditorFocused() {
        return effectiveType() == OmniType.SELECT && editOptions && isFocused();
    }

    public static Class<?> getTypeFromString(String value) {
        if (value == null || "null".equals(value)) {
            return Object.class;
        }
        String trimmed = value.trim();
        if ("true".equalsIgnoreCase(trimmed) || "false".equalsIgnoreCase(trimmed)) {
            return Boolean.class;
        }
        try {
            Double.parseDouble(trimmed);
            return Double.class;
        } catch (NumberFormatException ignored) {
            // Continue with non-numeric types.
        }
        if (isEncodedImage(trimmed)) {
            return BufferedImage.class;
        }
        return String.class;
    }

    @Override
    public String toString() {
        Object value = getValue();
        return value == null ? "" : value.toString();
    }

    @Override
    public void think(Float delta) {
        build();
        if (!isEffectivelyVisible()) {
            selecting = false;
            sliding = false;
            optionsOpen = false;
            Display.getFocused(); // Clear stale focus through Display's visibility guard.
            updateBounds();
            return;
        }
        cursorBlink += delta == null ? 0f : delta.floatValue();
        if (cursorBlink > 1f) {
            cursorBlink -= 1f;
        }
        float target = booleanValue ? 1f : 0f;
        toggleAnimation += (target - toggleAnimation) * Math.min(1f, (delta == null ? .016f : delta) * 14f);
        if (selecting && isTextMode() && getCamera() != null) {
            placeCursor(getCamera().getWorldMouse(), true);
        }
        if (sliding && hasClamp() && getCamera() != null) {
            updateSlider(getCamera().getWorldMouse());
        }
        updateHoverCursor();
    }

    @Override
    public void draw(Graphics2D graphics) {
        if (!isEffectivelyVisible()) return;
        Color oldColor = graphics.getColor();
        Font oldFont = graphics.getFont();
        java.awt.Stroke oldStroke = graphics.getStroke();
        Shape oldClip = graphics.getClip();
        Object oldAntialiasing = graphics.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        Object oldTextAntialiasing = graphics.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
        Object oldFractionalMetrics = graphics.getRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS);
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
            graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
                    RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
            graphics.setFont(UI_FONT);
            drawTitle(graphics);
            switch (effectiveType()) {
            case TEXT:
            case JSON:
            case SECRET:
                drawTextEditor(graphics);
                break;
            case NUMBER:
                if (hasClamp()) {
                    drawSlider(graphics);
                } else {
                    drawTextEditor(graphics);
                }
                break;
            case BOOLEAN:
                drawToggle(graphics);
                break;
            case IMAGE:
                drawImage(graphics);
                break;
            case SELECT:
                if (editOptions) {
                    drawTextEditor(graphics);
                } else {
                    drawSelect(graphics);
                }
                drawEditButton(graphics);
                break;
            case ANY:
            default:
                drawObject(graphics);
                break;
            }
        } finally {
            graphics.setColor(oldColor);
            graphics.setFont(oldFont);
            graphics.setStroke(oldStroke);
            graphics.setClip(oldClip);
            restoreRenderingHint(graphics, RenderingHints.KEY_ANTIALIASING, oldAntialiasing);
            restoreRenderingHint(graphics, RenderingHints.KEY_TEXT_ANTIALIASING, oldTextAntialiasing);
            restoreRenderingHint(graphics, RenderingHints.KEY_FRACTIONALMETRICS, oldFractionalMetrics);
        }
    }

    private void drawTitle(Graphics2D graphics) {
        if (title.isEmpty()) {
            return;
        }
        graphics.setFont(UI_FONT.deriveFont(Font.BOLD, 13f));
        graphics.setColor(isEnabled() ? MUTED : BORDER);
        graphics.drawString(title, PADDING, 17);
        graphics.setFont(UI_FONT);
    }

    private void drawTextEditor(Graphics2D graphics) {
        int y = contentY();
        int height = editorHeight();
        drawSurface(graphics, 0, y, getControlWidth(), height, isFocused());

        String value = editorText();
        String display = editorDisplayText();
        FontMetrics metrics = graphics.getFontMetrics(UI_FONT);
        List<VisualLine> lines = layoutLines(display);
        ensureCursorVisible(lines);

        int rightInset = effectiveType() == OmniType.SECRET && showSecretCheckbox ? 54 : PADDING;
        int textX = PADDING;
        int textY = y + PADDING;
        int textWidth = getControlWidth() - PADDING - rightInset;
        int textHeight = height - PADDING * 2;
        Shape oldClip = graphics.getClip();
        graphics.clipRect(textX, textY, Math.max(1, textWidth), Math.max(1, textHeight));

        int first = Math.min(verticalScroll, Math.max(0, lines.size() - 1));
        int maxLines = editorRows();
        for (int visibleLine = 0; visibleLine < maxLines && first + visibleLine < lines.size(); visibleLine++) {
            VisualLine line = lines.get(first + visibleLine);
            int baseline = textY + metrics.getAscent() + visibleLine * LINE_HEIGHT;
            int lineX = textX - horizontalScroll * metrics.charWidth('M');
            drawSelection(graphics, metrics, line, lineX, baseline);
            graphics.setColor(isEnabled() ? TEXT : MUTED);
            graphics.drawString(line.text, lineX, baseline);
            if (isFocused() && cursorBlink < .55f && cursor >= line.start && cursor <= line.end
                    && cursorLine(lines) == first + visibleLine) {
                int caretColumn = Math.max(0, Math.min(cursor - line.start, line.text.length()));
                int caretX = lineX + metrics.stringWidth(line.text.substring(0, caretColumn));
                graphics.setColor(ACCENT);
                graphics.fillRoundRect(caretX, baseline - metrics.getAscent(), 2, metrics.getHeight(), 2, 2);
            }
        }
        graphics.setClip(oldClip);

        if (value.isEmpty() && !isFocused()) {
            graphics.setColor(MUTED);
            graphics.drawString(placeholder(), textX, textY + metrics.getAscent());
        }
        if (effectiveType() == OmniType.JSON && !value.isBlank() && !isValidJson(value)) {
            graphics.setColor(DANGER);
            graphics.fillOval(getControlWidth() - 12, y + 6, 6, 6);
        }
        if (effectiveType() == OmniType.SECRET && showSecretCheckbox) {
            drawRevealButton(graphics, y, height);
        }
        drawTextScrollbar(graphics, lines.size(), y, height);
    }

    private void drawSelection(Graphics2D graphics, FontMetrics metrics, VisualLine line, int x, int baseline) {
        if (!hasSelection()) {
            return;
        }
        int start = Math.max(selectionStart(), line.start);
        int end = Math.min(selectionEnd(), line.end);
        if (end <= start) {
            return;
        }
        int startColumn = start - line.start;
        int endColumn = end - line.start;
        int sx = x + metrics.stringWidth(line.text.substring(0, startColumn));
        int ex = x + metrics.stringWidth(line.text.substring(0, endColumn));
        graphics.setColor(ACCENT_DARK);
        graphics.fillRect(sx, baseline - metrics.getAscent(), Math.max(2, ex - sx), metrics.getHeight());
    }

    private void drawRevealButton(Graphics2D graphics, int y, int height) {
        int x = getControlWidth() - 45;
        int cy = y + height / 2;
        graphics.setColor(revealSecret ? ACCENT : MUTED);
        graphics.setStroke(new BasicStroke(2f));
        graphics.drawOval(x, cy - 7, 26, 14);
        graphics.fillOval(x + 11, cy - 2, 5, 5);
        if (!revealSecret) {
            graphics.drawLine(x + 2, cy + 9, x + 25, cy - 9);
        }
    }

    private void drawTextScrollbar(Graphics2D graphics, int lineCount, int y, int height) {
        int visible = editorRows();
        if (lineCount <= visible) {
            return;
        }
        int trackHeight = height - PADDING * 2;
        int thumbHeight = Math.max(14, trackHeight * visible / lineCount);
        int maxScroll = Math.max(1, lineCount - visible);
        int thumbY = y + PADDING + (trackHeight - thumbHeight) * verticalScroll / maxScroll;
        graphics.setColor(BORDER);
        graphics.fillRoundRect(getControlWidth() - 5, thumbY, 3, thumbHeight, 3, 3);
    }

    private void drawSlider(Graphics2D graphics) {
        int y = contentY();
        drawSurface(graphics, 0, y, getControlWidth(), CONTROL_HEIGHT, isFocused());
        int trackX = PADDING + 4;
        int trackWidth = getControlWidth() - PADDING * 2 - 8;
        int trackY = y + CONTROL_HEIGHT / 2 - 3;
        double ratio = sliderRatio();
        int fill = (int) Math.round(trackWidth * ratio);
        graphics.setColor(BORDER);
        graphics.fillRoundRect(trackX, trackY, trackWidth, 6, 6, 6);
        graphics.setColor(isEnabled() ? ACCENT : MUTED);
        graphics.fillRoundRect(trackX, trackY, fill, 6, 6, 6);
        int thumbX = trackX + fill;
        graphics.fillOval(thumbX - 8, trackY - 5, 16, 16);

        String label = formatNumber(numberValue());
        FontMetrics fm = graphics.getFontMetrics();
        int pillWidth = fm.stringWidth(label) + 14;
        int pillX = Math.max(PADDING, Math.min(getControlWidth() - PADDING - pillWidth, thumbX - pillWidth / 2));
        graphics.setColor(BACKGROUND);
        graphics.fillRoundRect(pillX, y + 5, pillWidth, 22, 9, 9);
        graphics.setColor(TEXT);
        graphics.drawString(label, pillX + 7, y + 21);
    }

    private void drawToggle(Graphics2D graphics) {
        int y = contentY();
        drawSurface(graphics, 0, y, getControlWidth(), CONTROL_HEIGHT, isFocused());
        int trackWidth = 58;
        int trackHeight = 30;
        int trackX = PADDING;
        int trackY = y + (CONTROL_HEIGHT - trackHeight) / 2;
        graphics.setColor(booleanValue ? ACCENT : BORDER);
        graphics.fillRoundRect(trackX, trackY, trackWidth, trackHeight, trackHeight, trackHeight);
        int knob = 24;
        int knobX = trackX + 3 + Math.round(toggleAnimation * (trackWidth - knob - 6));
        graphics.setColor(booleanValue ? BACKGROUND : TEXT);
        graphics.fillOval(knobX, trackY + 3, knob, knob);
        graphics.setColor(isEnabled() ? TEXT : MUTED);
        graphics.drawString(booleanValue ? "On" : "Off", trackX + trackWidth + 14,
                y + CONTROL_HEIGHT / 2 + graphics.getFontMetrics().getAscent() / 2 - 2);
    }

    private void drawSelect(Graphics2D graphics) {
        int y = contentY();
        drawSurface(graphics, 0, y, getControlWidth(), CONTROL_HEIGHT, isFocused() || optionsOpen);
        String value = selectedValue == null ? "Select…" : selectedValue;
        graphics.setColor(selectedValue == null ? MUTED : TEXT);
        graphics.drawString(ellipsize(graphics.getFontMetrics(), value, getControlWidth() - 80), PADDING,
                y + CONTROL_HEIGHT / 2 + graphics.getFontMetrics().getAscent() / 2 - 2);
        int arrowX = getControlWidth() - (showEditButton ? 65 : 28);
        int arrowY = y + CONTROL_HEIGHT / 2;
        graphics.setColor(MUTED);
        graphics.setStroke(new BasicStroke(2f));
        if (optionsOpen) {
            graphics.drawLine(arrowX - 5, arrowY + 3, arrowX, arrowY - 2);
            graphics.drawLine(arrowX, arrowY - 2, arrowX + 5, arrowY + 3);
        } else {
            graphics.drawLine(arrowX - 5, arrowY - 2, arrowX, arrowY + 3);
            graphics.drawLine(arrowX, arrowY + 3, arrowX + 5, arrowY - 2);
        }
        if (!optionsOpen) {
            return;
        }
        int visible = visibleOptionCount();
        for (int row = 0; row < visible; row++) {
            int optionIndex = optionScroll + row;
            int rowY = y + CONTROL_HEIGHT + row * OPTION_HEIGHT;
            boolean highlighted = optionIndex == highlightedOption;
            boolean selected = optionIndex == selectedIndex;
            graphics.setColor(highlighted ? SURFACE_HOVER : SURFACE);
            graphics.fillRect(0, rowY, getControlWidth(), OPTION_HEIGHT);
            if (selected) {
                graphics.setColor(ACCENT);
                graphics.fillRoundRect(4, rowY + 6, 3, OPTION_HEIGHT - 12, 3, 3);
            }
            graphics.setColor(selected ? TEXT : MUTED);
            graphics.drawString(ellipsize(graphics.getFontMetrics(), options[optionIndex], getControlWidth() - 28),
                    PADDING + 4, rowY + 21);
        }
        graphics.setColor(BORDER);
        graphics.drawRoundRect(0, y + CONTROL_HEIGHT, getControlWidth() - 1,
                visible * OPTION_HEIGHT - 1, CORNER_RADIUS, CORNER_RADIUS);
    }

    private void drawEditButton(Graphics2D graphics) {
        if (!showEditButton) {
            return;
        }
        int y = contentY() + 7;
        int x = getControlWidth() - 47;
        graphics.setColor(editOptions ? ACCENT : SURFACE_HOVER);
        graphics.fillRoundRect(x, y, 38, 31, 9, 9);
        graphics.setColor(editOptions ? BACKGROUND : MUTED);
        graphics.setFont(UI_FONT.deriveFont(Font.BOLD, 11f));
        graphics.drawString(editOptions ? "done" : "edit", x + 7, y + 20);
        graphics.setFont(UI_FONT);
    }

    private void drawImage(Graphics2D graphics) {
        int y = contentY();
        int width = getControlWidth();
        int height = imageHeight();
        graphics.setColor(BACKGROUND);
        graphics.fillRoundRect(0, y, width, height, CORNER_RADIUS, CORNER_RADIUS);
        for (int cy = 0; cy < height; cy += 16) {
            for (int cx = 0; cx < width; cx += 16) {
                if (((cx + cy) / 16 & 1) == 0) {
                    graphics.setColor(CHECKER);
                    graphics.fillRect(cx, y + cy, 16, 16);
                }
            }
        }
        if (imageValue == null) {
            graphics.setColor(MUTED);
            String empty = "No image";
            FontMetrics fm = graphics.getFontMetrics();
            graphics.drawString(empty, (width - fm.stringWidth(empty)) / 2,
                    y + (height + fm.getAscent()) / 2);
        } else {
            double scale = Math.min((double) width / imageValue.getWidth(), (double) height / imageValue.getHeight());
            int drawWidth = Math.max(1, (int) Math.round(imageValue.getWidth() * scale));
            int drawHeight = Math.max(1, (int) Math.round(imageValue.getHeight() * scale));
            int drawX = (width - drawWidth) / 2;
            int drawY = y + (height - drawHeight) / 2;
            Shape oldClip = graphics.getClip();
            graphics.clipRect(0, y, width, height);
            graphics.drawImage(imageValue, drawX, drawY, drawWidth, drawHeight, null);
            graphics.setClip(oldClip);
        }
        graphics.setColor(isFocused() ? ACCENT : BORDER);
        graphics.drawRoundRect(0, y, width - 1, height - 1, CORNER_RADIUS, CORNER_RADIUS);
    }

    private void drawObject(Graphics2D graphics) {
        int y = contentY();
        drawSurface(graphics, 0, y, getControlWidth(), CONTROL_HEIGHT, false);
        String value = objectValue == null ? "null" : String.valueOf(objectValue);
        graphics.setColor(objectValue == null ? MUTED : TEXT);
        graphics.drawString(ellipsize(graphics.getFontMetrics(), value, getControlWidth() - PADDING * 2), PADDING,
                y + CONTROL_HEIGHT / 2 + graphics.getFontMetrics().getAscent() / 2 - 2);
    }

    private void drawSurface(Graphics2D graphics, int x, int y, int width, int height, boolean active) {
        graphics.setColor(BACKGROUND);
        graphics.fillRoundRect(x, y, width, height, CORNER_RADIUS, CORNER_RADIUS);
        graphics.setColor(active ? ACCENT : BORDER);
        graphics.setStroke(new BasicStroke(active ? 2f : 1f));
        graphics.drawRoundRect(x, y, width - 1, height - 1, CORNER_RADIUS, CORNER_RADIUS);
        graphics.setColor(isEnabled() ? SURFACE : BACKGROUND);
        graphics.fillRoundRect(x + 3, y + 3, width - 6, height - 6, CORNER_RADIUS - 3, CORNER_RADIUS - 3);
    }

    private static void restoreRenderingHint(Graphics2D graphics, RenderingHints.Key key, Object value) {
        if (value != null) graphics.setRenderingHint(key, value);
    }

    @Override
    public void onFocus() {
        cursorBlink = 0f;
        if (effectiveType() == OmniType.SELECT && !editOptions) {
            highlightedOption = selectedIndex < 0 ? 0 : selectedIndex;
        }
    }

    @Override
    public void onBlur() {
        selecting = false;
        sliding = false;
        optionsOpen = false;
        selectionAnchor = -1;
        typeAhead = "";
        updateBounds();
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (button != ButtonType.LEFT || !isEnabled() || !isEffectivelyVisible() || !isHovered()) {
            return;
        }
        float localX = mouse.x - bounds.position.x;
        float localY = mouse.y - bounds.position.y;
        int y = contentY();

        if (effectiveType() == OmniType.SELECT && showEditButton && localX >= getControlWidth() - 52
                && localY >= y && localY < y + CONTROL_HEIGHT) {
            editOptions = !editOptions;
            optionsOpen = false;
            resetEditorInteraction();
            updateCursorForActiveEditor();
            updateBounds();
            return;
        }
        switch (effectiveType()) {
        case BOOLEAN:
            booleanValue = !booleanValue;
            markNodeEdited();
            break;
        case NUMBER:
            if (hasClamp()) {
                sliding = true;
                updateSlider(mouse);
            } else {
                beginTextSelection(mouse);
            }
            break;
        case TEXT:
        case JSON:
            beginTextSelection(mouse);
            break;
        case SECRET:
            if (showSecretCheckbox && localX >= getControlWidth() - 54 && localY >= y
                    && localY < y + editorHeight()) {
                revealSecret = !revealSecret;
            } else {
                beginTextSelection(mouse);
            }
            break;
        case SELECT:
            if (editOptions) {
                beginTextSelection(mouse);
            } else if (localY < y + CONTROL_HEIGHT) {
                optionsOpen = !optionsOpen;
                highlightedOption = selectedIndex < 0 ? 0 : selectedIndex;
                ensureHighlightedOptionVisible();
                updateBounds();
            } else if (optionsOpen) {
                int index = optionScroll + (int) ((localY - y - CONTROL_HEIGHT) / OPTION_HEIGHT);
                if (index >= 0 && index < options.length) {
                    selectOption(index);
                    optionsOpen = false;
                    updateBounds();
                    markNodeEdited();
                }
            }
            break;
        default:
            break;
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        if (button == ButtonType.LEFT) {
            selecting = false;
            sliding = false;
        }
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        if (!isEnabled() || !isEffectivelyVisible() || !isHovered() || amount == 0) {
            return;
        }
        if (effectiveType() == OmniType.SELECT && optionsOpen) {
            int max = Math.max(0, options.length - MAX_VISIBLE_OPTIONS);
            optionScroll = Math.max(0, Math.min(max, optionScroll - Integer.signum(amount)));
        } else if (effectiveType() == OmniType.SELECT && !editOptions) {
            moveOption(-Integer.signum(amount));
        } else if (effectiveType() == OmniType.NUMBER && hasClamp()) {
            stepNumber(Integer.signum(amount));
        } else if (isTextMode()) {
            int max = Math.max(0, layoutLines(editorDisplayText()).size() - editorRows());
            verticalScroll = Math.max(0, Math.min(max, verticalScroll - Integer.signum(amount)));
        }
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (!isEffectivelyVisible() || !isFocused() || !isEnabled()) {
            return;
        }
        boolean command = event.isControlDown() || event.isMetaDown();
        if (effectiveType() == OmniType.BOOLEAN && (event.getKeyCode() == KeyEvent.VK_SPACE
                || event.getKeyCode() == KeyEvent.VK_ENTER)) {
            booleanValue = !booleanValue;
            markNodeEdited();
            event.consume();
            return;
        }
        if (effectiveType() == OmniType.NUMBER && hasClamp()) {
            handleSliderKey(event);
            return;
        }
        if (effectiveType() == OmniType.SELECT && !editOptions) {
            handleSelectKey(event);
            return;
        }
        if (!isTextMode()) {
            return;
        }
        if (command && handleCommandKey(event)) {
            event.consume();
            return;
        }
        boolean shift = event.isShiftDown();
        switch (event.getKeyCode()) {
        case KeyEvent.VK_BACK_SPACE:
            deleteBackward(command);
            break;
        case KeyEvent.VK_DELETE:
            deleteForward(command);
            break;
        case KeyEvent.VK_LEFT:
            moveCursor(command ? wordBoundary(cursor, -1) : cursor - 1, shift);
            break;
        case KeyEvent.VK_RIGHT:
            moveCursor(command ? wordBoundary(cursor, 1) : cursor + 1, shift);
            break;
        case KeyEvent.VK_UP:
            moveCursorVertically(-1, shift);
            break;
        case KeyEvent.VK_DOWN:
            moveCursorVertically(1, shift);
            break;
        case KeyEvent.VK_HOME:
            moveCursor(command ? 0 : currentLine().start, shift);
            break;
        case KeyEvent.VK_END:
            moveCursor(command ? editorText().length() : currentLine().end, shift);
            break;
        case KeyEvent.VK_ENTER:
            if (editorRows() > 1 && effectiveType() != OmniType.NUMBER && effectiveType() != OmniType.SECRET) {
                insertText("\n");
            }
            break;
        case KeyEvent.VK_TAB:
            if (editorRows() > 1) {
                insertText("    ");
            }
            break;
        case KeyEvent.VK_ESCAPE:
            selectionAnchor = -1;
            break;
        default:
            return;
        }
        preferredColumn = -1;
        cursorBlink = 0;
        ensureCursorVisible(layoutLines(editorDisplayText()));
        event.consume();
    }

    @Override
    public void keyTyped(KeyEvent event) {
        if (!isEffectivelyVisible() || !isFocused() || !isEnabled()
                || event.isControlDown() || event.isMetaDown() || event.isAltDown()) {
            return;
        }
        char character = event.getKeyChar();
        if (effectiveType() == OmniType.SELECT && !editOptions) {
            if (!Character.isISOControl(character)) {
                typeAhead(character);
            }
            return;
        }
        if (!isTextMode() || Character.isISOControl(character)) {
            return;
        }
        if (effectiveType() == OmniType.NUMBER && !isLegalNumberInsertion(character)) {
            return;
        }
        insertText(String.valueOf(character));
        event.consume();
    }

    @Override
    public void keyReleased(KeyEvent event) {
        // No key-up state is retained.
    }

    private void handleSliderKey(KeyEvent event) {
        switch (event.getKeyCode()) {
        case KeyEvent.VK_LEFT:
        case KeyEvent.VK_DOWN:
            stepNumber(-1);
            event.consume();
            break;
        case KeyEvent.VK_RIGHT:
        case KeyEvent.VK_UP:
            stepNumber(1);
            event.consume();
            break;
        case KeyEvent.VK_HOME:
            setNumber(minValue);
            event.consume();
            break;
        case KeyEvent.VK_END:
            setNumber(maxValue);
            event.consume();
            break;
        default:
            break;
        }
    }

    private void handleSelectKey(KeyEvent event) {
        switch (event.getKeyCode()) {
        case KeyEvent.VK_UP:
            if (optionsOpen) {
                highlightedOption = clampIndex(highlightedOption - 1, options.length);
                ensureHighlightedOptionVisible();
            } else {
                moveOption(-1);
            }
            break;
        case KeyEvent.VK_DOWN:
            if (optionsOpen) {
                highlightedOption = clampIndex(highlightedOption + 1, options.length);
                ensureHighlightedOptionVisible();
            } else {
                moveOption(1);
            }
            break;
        case KeyEvent.VK_ENTER:
        case KeyEvent.VK_SPACE:
            if (optionsOpen && highlightedOption >= 0 && highlightedOption < options.length) {
                selectOption(highlightedOption);
                optionsOpen = false;
            } else {
                optionsOpen = true;
                highlightedOption = selectedIndex < 0 ? 0 : selectedIndex;
                ensureHighlightedOptionVisible();
            }
            updateBounds();
            break;
        case KeyEvent.VK_ESCAPE:
            optionsOpen = false;
            updateBounds();
            break;
        case KeyEvent.VK_HOME:
            if (options.length > 0) {
                highlightedOption = 0;
                if (!optionsOpen) selectOption(0);
            }
            break;
        case KeyEvent.VK_END:
            if (options.length > 0) {
                highlightedOption = options.length - 1;
                if (!optionsOpen) selectOption(highlightedOption);
            }
            break;
        default:
            return;
        }
        event.consume();
    }

    private boolean handleCommandKey(KeyEvent event) {
        switch (event.getKeyCode()) {
        case KeyEvent.VK_A:
            selectionAnchor = 0;
            cursor = editorText().length();
            return true;
        case KeyEvent.VK_C:
            copySelection();
            return true;
        case KeyEvent.VK_X:
            if (hasSelection()) {
                copySelection();
                recordEdit();
                deleteSelection();
                finishEdit();
            }
            return true;
        case KeyEvent.VK_V:
            pasteClipboard();
            return true;
        case KeyEvent.VK_Z:
            if (event.isShiftDown()) redo(); else undo();
            return true;
        case KeyEvent.VK_Y:
            redo();
            return true;
        default:
            return false;
        }
    }

    private void beginTextSelection(Vector2D mouse) {
        selectionAnchor = -1;
        placeCursor(mouse, false);
        selectionAnchor = cursor;
        selecting = true;
        cursorBlink = 0;
    }

    private void placeCursor(Vector2D worldMouse, boolean extendSelection) {
        String display = editorDisplayText();
        List<VisualLine> lines = layoutLines(display);
        int localY = (int) (worldMouse.y - bounds.position.y) - contentY() - PADDING;
        int lineIndex = Math.max(0, Math.min(lines.size() - 1, verticalScroll + localY / LINE_HEIGHT));
        VisualLine line = lines.get(lineIndex);
        int localX = (int) (worldMouse.x - bounds.position.x) - PADDING;
        FontMetrics metrics = graphicsPanel.getFontMetrics(UI_FONT);
        int column = closestColumn(metrics, line.text, localX + horizontalScroll * metrics.charWidth('M'));
        if (!extendSelection || selectionAnchor < 0) {
            selectionAnchor = line.start + column;
        }
        cursor = Math.max(0, Math.min(editorText().length(), line.start + column));
        preferredColumn = column;
    }

    private int closestColumn(FontMetrics metrics, String line, int x) {
        if (x <= 0) return 0;
        int left = 0;
        for (int i = 0; i < line.length(); i++) {
            int right = left + metrics.charWidth(line.charAt(i));
            if (x < left + (right - left) / 2) return i;
            left = right;
        }
        return line.length();
    }

    private void moveCursor(int target, boolean extend) {
        if (!extend && hasSelection()) {
            cursor = target < cursor ? selectionStart() : selectionEnd();
            selectionAnchor = -1;
            return;
        }
        if (extend && selectionAnchor < 0) {
            selectionAnchor = cursor;
        } else if (!extend) {
            selectionAnchor = -1;
        }
        cursor = Math.max(0, Math.min(editorText().length(), target));
        cursorBlink = 0;
    }

    private void moveCursorVertically(int direction, boolean extend) {
        List<VisualLine> lines = layoutLines(editorDisplayText());
        int lineIndex = cursorLine(lines);
        VisualLine line = lines.get(lineIndex);
        int column = preferredColumn >= 0 ? preferredColumn : cursor - line.start;
        int targetLine = Math.max(0, Math.min(lines.size() - 1, lineIndex + direction));
        VisualLine target = lines.get(targetLine);
        preferredColumn = column;
        moveCursor(target.start + Math.min(column, target.text.length()), extend);
    }

    private void insertText(String insertion) {
        if (insertion == null || insertion.isEmpty()) return;
        recordEdit();
        if (hasSelection()) deleteSelection();
        String value = editorText();
        setEditorText(value.substring(0, cursor) + insertion + value.substring(cursor));
        cursor += insertion.length();
        selectionAnchor = -1;
        finishEdit();
    }

    private void deleteBackward(boolean byWord) {
        if (hasSelection()) {
            recordEdit();
            deleteSelection();
            finishEdit();
        } else if (cursor > 0) {
            recordEdit();
            int start = byWord ? wordBoundary(cursor, -1) : cursor - 1;
            String value = editorText();
            setEditorText(value.substring(0, start) + value.substring(cursor));
            cursor = start;
            finishEdit();
        }
    }

    private void deleteForward(boolean byWord) {
        if (hasSelection()) {
            recordEdit();
            deleteSelection();
            finishEdit();
        } else if (cursor < editorText().length()) {
            recordEdit();
            int end = byWord ? wordBoundary(cursor, 1) : cursor + 1;
            String value = editorText();
            setEditorText(value.substring(0, cursor) + value.substring(end));
            finishEdit();
        }
    }

    private void deleteSelection() {
        if (!hasSelection()) return;
        int start = selectionStart();
        int end = selectionEnd();
        String value = editorText();
        setEditorText(value.substring(0, start) + value.substring(end));
        cursor = start;
        selectionAnchor = -1;
    }

    private int wordBoundary(int from, int direction) {
        String value = editorText();
        int index = Math.max(0, Math.min(value.length(), from));
        if (direction < 0) {
            while (index > 0 && Character.isWhitespace(value.charAt(index - 1))) index--;
            while (index > 0 && isWordCharacter(value.charAt(index - 1))) index--;
        } else {
            while (index < value.length() && isWordCharacter(value.charAt(index))) index++;
            while (index < value.length() && Character.isWhitespace(value.charAt(index))) index++;
        }
        return index;
    }

    private boolean isWordCharacter(char character) {
        return Character.isLetterOrDigit(character) || character == '_';
    }

    private void copySelection() {
        if (!hasSelection()) return;
        try {
            String selection = editorText().substring(selectionStart(), selectionEnd());
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(selection), null);
        } catch (Exception ignored) {
            // Clipboard access can be unavailable in headless/sandboxed environments.
        }
    }

    private void pasteClipboard() {
        try {
            Object data = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
            if (data instanceof String) {
                String insertion = (String) data;
                if (effectiveType() == OmniType.NUMBER) {
                    insertion = insertion.replaceAll("[^0-9eE+\\-.]", "");
                }
                insertText(insertion);
            }
        } catch (Exception ignored) {
            // Clipboard access can be unavailable in headless/sandboxed environments.
        }
    }

    private void recordEdit() {
        undo.push(new EditState(editorText(), cursor, selectionAnchor));
        while (undo.size() > HISTORY_LIMIT) undo.removeLast();
        redo.clear();
    }

    private void undo() {
        if (undo.isEmpty()) return;
        redo.push(new EditState(editorText(), cursor, selectionAnchor));
        restoreEdit(undo.pop());
    }

    private void redo() {
        if (redo.isEmpty()) return;
        undo.push(new EditState(editorText(), cursor, selectionAnchor));
        restoreEdit(redo.pop());
    }

    private void restoreEdit(EditState state) {
        setEditorText(state.text);
        cursor = Math.min(state.cursor, state.text.length());
        selectionAnchor = state.anchor < 0 ? -1 : Math.min(state.anchor, state.text.length());
        finishEdit();
    }

    private void finishEdit() {
        if (effectiveType() == OmniType.SELECT && editOptions) {
            updateOptionsFromEditor();
        }
        cursorBlink = 0;
        ensureCursorVisible(layoutLines(editorDisplayText()));
        markNodeEdited();
    }

    private void typeAhead(char character) {
        long now = System.currentTimeMillis();
        if (now - lastTypeAheadTime > 800) typeAhead = "";
        lastTypeAheadTime = now;
        typeAhead += Character.toLowerCase(character);
        for (int i = 0; i < options.length; i++) {
            if (options[i].toLowerCase(Locale.ROOT).startsWith(typeAhead)) {
                selectOption(i);
                highlightedOption = i;
                ensureHighlightedOptionVisible();
                break;
            }
        }
    }

    private boolean isLegalNumberInsertion(char character) {
        if (Character.isDigit(character)) return true;
        String value = editorText();
        if (character == '-' || character == '+') {
            return cursor == 0 || cursor > 0 && (value.charAt(cursor - 1) == 'e' || value.charAt(cursor - 1) == 'E');
        }
        if (character == '.') return !isInteger && !value.contains(".");
        if (character == 'e' || character == 'E') return !isInteger && !value.toLowerCase(Locale.ROOT).contains("e");
        return false;
    }

    private void updateSlider(Vector2D worldMouse) {
        double ratio = (worldMouse.x - bounds.position.x - PADDING - 4)
                / Math.max(1d, getControlWidth() - PADDING * 2 - 8d);
        ratio = Math.max(0d, Math.min(1d, ratio));
        setNumber(minValue + ratio * (maxValue - minValue));
        markNodeEdited();
    }

    private void stepNumber(int direction) {
        double step = isInteger ? 1d : Math.max(.01d, (maxValue - minValue) / 100d);
        setNumber(numberValue() + direction * step);
        markNodeEdited();
    }

    private void moveOption(int direction) {
        if (options.length == 0) return;
        int start = selectedIndex < 0 ? (direction > 0 ? -1 : 0) : selectedIndex;
        selectOption(Math.floorMod(start + direction, options.length));
        highlightedOption = selectedIndex;
        markNodeEdited();
    }

    private void selectOption(int index) {
        if (index < 0 || index >= options.length) return;
        selectedIndex = index;
        selectedValue = options[index];
    }

    private void setSelectedValue(Object value) {
        if (value instanceof Number && options.length > 0) {
            selectOption(clampIndex(((Number) value).intValue(), options.length));
            highlightedOption = selectedIndex;
            return;
        }
        selectedValue = value == null ? null : String.valueOf(value);
        selectedIndex = -1;
        for (int i = 0; i < options.length; i++) {
            if (Objects.equals(options[i], selectedValue)) {
                selectedIndex = i;
                break;
            }
        }
        highlightedOption = selectedIndex;
    }

    private void applyOptions(String[] values, boolean replaceEditorText) {
        String[] normalized = values == null ? new String[0] : values.clone();
        for (int i = 0; i < normalized.length; i++) {
            normalized[i] = normalized[i] == null ? "" : normalized[i];
        }
        options = normalized;
        observedOptions = normalized.clone();
        if (replaceEditorText) {
            optionsEditorValue = String.join("\n", normalized);
        }
        setSelectedValue(selectedValue);
        if (selectedIndex < 0 && options.length > 0) selectOption(0);
        optionScroll = Math.min(optionScroll, Math.max(0, options.length - MAX_VISIBLE_OPTIONS));
        updateBounds();
    }

    private void updateOptionsFromEditor() {
        String[] next = optionsEditorValue.isEmpty() ? new String[0] : optionsEditorValue.split("\\R", -1);
        applyOptions(next, false);
    }

    private void ensureHighlightedOptionVisible() {
        if (highlightedOption < 0) return;
        if (highlightedOption < optionScroll) optionScroll = highlightedOption;
        if (highlightedOption >= optionScroll + MAX_VISIBLE_OPTIONS) {
            optionScroll = highlightedOption - MAX_VISIBLE_OPTIONS + 1;
        }
    }

    private void inferAndSet(Object value) {
        if (value == null) {
            objectValue = null;
        } else if (value instanceof Boolean) {
            booleanValue = (Boolean) value;
            setType(OmniType.BOOLEAN);
        } else if (value instanceof Number) {
            isInteger = value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long;
            setNumber((Number) value);
            setType(OmniType.NUMBER);
        } else if (value instanceof BufferedImage) {
            imageValue = (BufferedImage) value;
            setType(OmniType.IMAGE);
        } else if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            String[] strings = new String[length];
            for (int i = 0; i < length; i++) strings[i] = String.valueOf(Array.get(value, i));
            setOptions(strings);
            setType(OmniType.SELECT);
        } else {
            String text = String.valueOf(value).trim();
            if ("true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text)) {
                booleanValue = Boolean.parseBoolean(text);
                setType(OmniType.BOOLEAN);
            } else {
                try {
                    Integer integer = Integer.valueOf(text);
                    isInteger = true;
                    setNumber(integer);
                    setType(OmniType.NUMBER);
                } catch (NumberFormatException notInteger) {
                    try {
                        Double decimal = Double.valueOf(text);
                        isInteger = false;
                        setNumber(decimal);
                        setType(OmniType.NUMBER);
                    } catch (NumberFormatException notNumber) {
                        if (isEncodedImage(text)) {
                            setImage(text);
                            setType(OmniType.IMAGE);
                        } else {
                            textValue = text;
                            setType(OmniType.TEXT);
                        }
                    }
                }
            }
        }
    }

    private void setImage(Object value) {
        if (value == null) {
            imageValue = null;
        } else if (value instanceof BufferedImage) {
            imageValue = (BufferedImage) value;
        } else {
            String source = String.valueOf(value).trim();
            try {
                if (source.startsWith("data:image/") && source.contains(",")) {
                    source = source.substring(source.indexOf(',') + 1);
                }
                if (isEncodedImage(source)) {
                    imageValue = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(source)));
                } else {
                    File file = new File(source);
                    imageValue = file.isFile() ? ImageIO.read(file) : null;
                }
            } catch (Exception ignored) {
                imageValue = null;
            }
        }
    }

    private void setNumber(Number number) {
        double value = number == null ? 0d : number.doubleValue();
        if (!Double.isFinite(value)) value = 0d;
        if (hasClamp()) value = Math.max(minValue, Math.min(maxValue, value));
        if (isInteger) value = Math.rint(value);
        numberText = formatNumber(value);
    }

    private Number parseNumber(Object value) {
        if (value instanceof Number) return (Number) value;
        try {
            return Double.valueOf(stringValue(value));
        } catch (NumberFormatException invalidNumber) {
            return Integer.valueOf(0);
        }
    }

    private double numberValue() {
        try {
            return Double.parseDouble(numberText);
        } catch (NumberFormatException invalidNumber) {
            return 0d;
        }
    }

    private Object numericResult() {
        double value = numberValue();
        if (isInteger) return Integer.valueOf((int) Math.round(value));
        return Double.valueOf(value);
    }

    private boolean parseBoolean(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        return "true".equalsIgnoreCase(stringValue(value).trim());
    }

    private double sliderRatio() {
        if (!hasClamp()) return 0d;
        return Math.max(0d, Math.min(1d, (numberValue() - minValue) / (maxValue - minValue)));
    }

    private boolean hasClamp() {
        return maxValue > minValue;
    }

    private String formatNumber(double value) {
        if (isInteger) return Integer.toString((int) Math.round(value));
        if (value == Math.rint(value)) return String.format(Locale.ROOT, "%.1f", value);
        String result = Double.toString(value);
        return result.length() > 10 ? String.format(Locale.ROOT, "%.5g", value) : result;
    }

    private void resetEditorInteraction() {
        undo.clear();
        redo.clear();
        selectionAnchor = -1;
        selecting = false;
        cursor = 0;
        verticalScroll = 0;
        horizontalScroll = 0;
        preferredColumn = -1;
    }

    private void updateCursorForActiveEditor() {
        cursor = editorText().length();
    }

    private OmniType effectiveType() {
        return type == null ? OmniType.ANY : type;
    }

    private boolean isTextMode() {
        OmniType current = effectiveType();
        return current == OmniType.TEXT || current == OmniType.JSON || current == OmniType.SECRET
                || current == OmniType.NUMBER && !hasClamp() || current == OmniType.SELECT && editOptions;
    }

    private String editorText() {
        switch (effectiveType()) {
        case SECRET: return secretValue;
        case NUMBER: return numberText;
        case SELECT: return editOptions ? optionsEditorValue : "";
        case TEXT:
        case JSON: return textValue;
        default: return "";
        }
    }

    private String editorDisplayText() {
        String value = editorText();
        if (effectiveType() != OmniType.SECRET || revealSecret) return value;
        if (!value.equals(obscuredSource)) {
            obscuredSource = value;
            obscuredValue = "\u2022".repeat(value.length());
        }
        return obscuredValue;
    }

    private void setEditorText(String value) {
        String safe = value == null ? "" : value;
        switch (effectiveType()) {
        case SECRET: secretValue = safe.replace("\r", "").replace("\n", ""); break;
        case NUMBER: numberText = safe.replace("\r", "").replace("\n", ""); break;
        case SELECT:
            if (editOptions) optionsEditorValue = safe;
            break;
        case TEXT:
        case JSON: textValue = safe;
            break;
        default: break;
        }
    }

    private List<VisualLine> layoutLines(String value) {
        String safe = value == null ? "" : value;
        if (cachedLayout != null && cachedLayoutWordwrap == wordwrap && safe.equals(cachedLayoutSource)) {
            return cachedLayout;
        }
        ArrayList<VisualLine> result = new ArrayList<VisualLine>();
        int logicalStart = 0;
        while (logicalStart <= safe.length()) {
            int newline = safe.indexOf('\n', logicalStart);
            int logicalEnd = newline < 0 ? safe.length() : newline;
            String logicalLine = safe.substring(logicalStart, logicalEnd);
            if (wordwrap && columns > 0 && logicalLine.length() > columns) {
                int offset = 0;
                while (offset < logicalLine.length()) {
                    int length = Math.min(columns, logicalLine.length() - offset);
                    result.add(new VisualLine(logicalStart + offset, logicalStart + offset + length,
                            logicalLine.substring(offset, offset + length)));
                    offset += length;
                }
            } else {
                result.add(new VisualLine(logicalStart, logicalEnd, logicalLine));
            }
            if (newline < 0) break;
            logicalStart = newline + 1;
            if (logicalStart == safe.length()) {
                result.add(new VisualLine(logicalStart, logicalStart, ""));
                break;
            }
        }
        if (result.isEmpty()) result.add(new VisualLine(0, 0, ""));
        cachedLayoutSource = safe;
        cachedLayoutWordwrap = wordwrap;
        cachedLayout = result;
        return cachedLayout;
    }

    private VisualLine currentLine() {
        List<VisualLine> lines = layoutLines(editorDisplayText());
        return lines.get(cursorLine(lines));
    }

    private int cursorLine(List<VisualLine> lines) {
        for (int i = 0; i < lines.size(); i++) {
            VisualLine line = lines.get(i);
            if (cursor >= line.start && cursor <= line.end) {
                if (cursor == line.end && i + 1 < lines.size() && lines.get(i + 1).start == cursor) continue;
                return i;
            }
        }
        return lines.size() - 1;
    }

    private void ensureCursorVisible(List<VisualLine> lines) {
        if (lines.isEmpty()) return;
        int line = cursorLine(lines);
        if (line < verticalScroll) verticalScroll = line;
        if (line >= verticalScroll + editorRows()) verticalScroll = line - editorRows() + 1;
        verticalScroll = Math.max(0, Math.min(verticalScroll, Math.max(0, lines.size() - editorRows())));
        if (wordwrap) {
            horizontalScroll = 0;
        } else {
            VisualLine current = lines.get(line);
            int column = Math.max(0, cursor - current.start);
            if (column < horizontalScroll) horizontalScroll = column;
            if (column >= horizontalScroll + columns) horizontalScroll = column - columns + 1;
        }
    }

    private int selectionStart() {
        return Math.min(cursor, selectionAnchor);
    }

    private int selectionEnd() {
        return Math.max(cursor, selectionAnchor);
    }

    private boolean hasSelection() {
        return selectionAnchor >= 0 && selectionAnchor != cursor;
    }

    private String placeholder() {
        switch (effectiveType()) {
        case JSON: return "Enter JSON…";
        case SECRET: return "Enter secret…";
        case NUMBER: return "0";
        case SELECT: return "One option per line…";
        default: return "Enter text…";
        }
    }

    private void updateBounds() {
        if (bounds == null) bounds = new Box();
        int width = getControlWidth();
        int height;
        switch (effectiveType()) {
        case TEXT:
        case JSON:
        case SECRET:
            height = editorHeight();
            break;
        case NUMBER:
            height = hasClamp() ? CONTROL_HEIGHT : editorHeight();
            break;
        case IMAGE:
            height = imageHeight();
            break;
        case SELECT:
            height = editOptions ? editorHeight()
                    : CONTROL_HEIGHT + (optionsOpen ? visibleOptionCount() * OPTION_HEIGHT : 0);
            break;
        default:
            height = CONTROL_HEIGHT;
            break;
        }
        int totalHeight = contentY() + height;
        if (bounds.size.x != width || bounds.size.y != totalHeight) {
            bounds.size.x = width;
            bounds.size.y = totalHeight;
            resizeDisplayImage();
        }
    }

    private int contentY() {
        return title.isEmpty() ? COMPACT_TITLE_HEIGHT : TITLE_HEIGHT;
    }

    private int getControlWidth() {
        return Math.max(220, columns * 11 + PADDING * 2);
    }

    private int editorRows() {
        if (effectiveType() == OmniType.SECRET || effectiveType() == OmniType.NUMBER) return 1;
        return rows;
    }

    private int editorHeight() {
        return editorRows() * LINE_HEIGHT + PADDING * 2;
    }

    private int imageHeight() {
        return Math.max(180, Math.min(360, getControlWidth()));
    }

    private int visibleOptionCount() {
        return Math.min(MAX_VISIBLE_OPTIONS, options.length);
    }

    private void updateHoverCursor() {
        OmniType current = effectiveType();
        if (!isEnabled()) {
            hoverCursor = DEFAULT_CURSOR;
            return;
        }
        boolean action = current == OmniType.BOOLEAN || current == OmniType.SELECT && !editOptions
                || current == OmniType.NUMBER && hasClamp();
        if (getCamera() != null) {
            Vector2D mouse = getCamera().getWorldMouse();
            float localX = mouse.x - bounds.position.x;
            float localY = mouse.y - bounds.position.y;
            boolean overSideAction = current == OmniType.SECRET && showSecretCheckbox
                    && localX >= getControlWidth() - 54
                    || current == OmniType.SELECT && showEditButton && localX >= getControlWidth() - 52
                            && localY >= contentY() && localY < contentY() + CONTROL_HEIGHT;
            action |= overSideAction;
        }
        hoverCursor = action ? ACTION_CURSOR : isTextMode() ? INPUT_CURSOR : DEFAULT_CURSOR;
    }

    private void markNodeEdited() {
        if (node != null && node.nodeGraph != null) node.nodeGraph.changed = true;
    }

    private void markNodeChanged(Object before, Object after) {
        if (!Objects.equals(before, after)) markNodeEdited();
    }

    private boolean isValidJson(String value) {
        try {
            new JSONObject(value);
            return true;
        } catch (Exception invalid) {
            return false;
        }
    }

    private static boolean isNumericClass(Class<?> type) {
        return Number.class.isAssignableFrom(type) || type == Byte.TYPE || type == Short.TYPE || type == Integer.TYPE
                || type == Long.TYPE || type == Float.TYPE || type == Double.TYPE;
    }

    private static boolean isIntegralClass(Class<?> type) {
        return type == Byte.class || type == Short.class || type == Integer.class || type == Long.class
                || type == Byte.TYPE || type == Short.TYPE || type == Integer.TYPE || type == Long.TYPE;
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int clampIndex(int index, int length) {
        return length <= 0 ? -1 : Math.max(0, Math.min(length - 1, index));
    }

    private static String ellipsize(FontMetrics metrics, String value, int maxWidth) {
        if (value == null) return "";
        if (metrics.stringWidth(value) <= maxWidth) return value;
        String ellipsis = "…";
        int end = value.length();
        while (end > 0 && metrics.stringWidth(value.substring(0, end) + ellipsis) > maxWidth) end--;
        return value.substring(0, end) + ellipsis;
    }

    private static String encodeImage(BufferedImage image) {
        if (image == null) return "";
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ImageIO.write(image, "PNG", output);
            return Base64.getEncoder().encodeToString(output.toByteArray());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static boolean isEncodedImage(String value) {
        if (value == null || value.isBlank()) return false;
        try {
            byte[] bytes = Base64.getDecoder().decode(value);
            return bytes.length > 8 && ((bytes[0] == (byte) 0x89 && bytes[1] == 'P' && bytes[2] == 'N'
                    && bytes[3] == 'G') || (bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8)
                    || (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F'));
        } catch (IllegalArgumentException invalidBase64) {
            return false;
        }
    }

    @Override
    public void destroy() {
        if (graphicsPanel != null) graphicsPanel.removeKeyListener(this);
        super.destroy();
    }

    /**
     * Source-compatible access to the old {@code optionsTextInput} entry point
     * without constructing another display or registering another listener.
     */
    public final class OptionsTextInputAccess implements Serializable {
        private static final long serialVersionUID = 1L;
        public boolean dynamic = true;
        public boolean hidden = true;

        public String getText() {
            return optionsEditorValue;
        }

        public void setText(String value) {
            optionsEditorValue = value == null ? "" : value;
            updateOptionsFromEditor();
        }

        public Object getValue() {
            return getText();
        }

        public void setValue(Object value) {
            setText(stringValue(value));
        }
    }

    /**
     * Source-compatible access to the old {@code optionsDisplay} entry point.
     * It is a state facade, not a child {@link Display}.
     */
    public final class OptionsDisplayAccess implements Serializable {
        private static final long serialVersionUID = 1L;
        public boolean dynamic = true;
        public boolean canScroll = true;
        public boolean hidden = true;

        public Object getValue() {
            return selectedValue;
        }

        public void setValue(Object value) {
            setSelectedValue(value);
        }

        public void setOptions(Object[] values) {
            if (values == null) {
                applyOptions(new String[0], true);
                return;
            }
            String[] strings = Arrays.stream(values).map(String::valueOf).toArray(String[]::new);
            applyOptions(strings, true);
        }
    }

    private static final class VisualLine {
        private final int start;
        private final int end;
        private final String text;

        private VisualLine(int start, int end, String text) {
            this.start = start;
            this.end = end;
            this.text = text;
        }
    }

    private static final class EditState implements Serializable {
        private static final long serialVersionUID = 1L;
        private final String text;
        private final int cursor;
        private final int anchor;

        private EditState(String text, int cursor, int anchor) {
            this.text = text;
            this.cursor = cursor;
            this.anchor = anchor;
        }
    }

}
