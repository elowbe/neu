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
import java.awt.Stroke;
import java.awt.TexturePaint;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.swing.Timer;
import com.jinteractive.gui.Box;
import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.nodes.Node;
import com.jinteractive.gui.nodes.Node.Port;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.Video;
import com.neoloom.main.Neu;

/**
 * Hover preview card for node ports, with off-thread decoding and at most sixteen retained thumbnails.
 * The card is laid out before it is positioned, so it never paints a frame at a stale size or location.
 */
public class DynamicDisplay extends Column {
    private static final ThreadPoolExecutor PREVIEWS = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), runnable -> {
                Thread thread = new Thread(runnable, "neu-hover-preview");
                thread.setDaemon(true);
                return thread;
            });
    static { PREVIEWS.allowCoreThreadTimeOut(true); }

    private static final Color CARD = new Color(0x1E1F22);
    private static final Color CARD_BORDER = new Color(0x3A3D42);
    private static final Color DIVIDER = new Color(0x2E3135);
    private static final Color CELL = new Color(0x26282C);
    private static final Color CHECKER_LIGHT = new Color(0x3A3D42);
    private static final Color CHECKER_DARK = new Color(0x2C2E32);
    private static final TexturePaint CHECKER = checker();
    private static final Color TEXT = new Color(0xE6E6E6);
    private static final Color SUBTLE = new Color(0x9DA1A8);
    private static final Color ACCENT = new Color(0x00B4D8);
    private static final Color JSON_KEY = new Color(0x7CC4FA);
    private static final Color JSON_STRING = new Color(0xA5D6A7);
    private static final Color JSON_NUMBER = new Color(0xFFB74D);
    private static final Color JSON_LITERAL = new Color(0xCE93D8);
    private static final int PAD = 12, GAP = 8, RADIUS = 12, CURSOR_OFFSET = 18, EDGE = 8;
    private static final int IMAGE_TARGET = 512;
    private static final int MAX_TEXT_WIDTH = 640, MIN_WIDTH = 180, MAX_LINES = 30;
    /** Hovering past a port should not flash a card; only show "Loading" if decoding is actually slow. */
    private static final long SHOW_DELAY = TimeUnit.MILLISECONDS.toNanos(120);
    private static final long FADE = TimeUnit.MILLISECONDS.toNanos(110);

    private volatile Object value;
    private volatile DynamicPreview.Result preview = DynamicPreview.EMPTY;
    private volatile boolean loading;
    private final Timer videoPreviewTimer;
    private FutureTask<Void> pending;
    private long generation;
    private long nextFileCheck;
    private long fileStamp;
    private long contentStamp;
    private long loadingSince;
    private long shownSince;
    private int videoFrameIndex;
    private boolean closed;
    private Port previewPort;
    private Layout layout;
    volatile Port viewing;

    /** A wrapped line of body text. Characters before {@code keyEnd} are a JSON key. */
    private record Line(String text, int keyEnd, Color color) { }

    private record Layout(DynamicPreview.Result result, Port port, boolean empty, boolean loading, int panelWidth,
            int panelHeight, int width, int height, String title, String summary, int headerHeight, List<Line> lines,
            int imageColumns, int imageRows, int cell, int captionHeight, int imageWidth, int imageHeight,
            String footer) { }

    public DynamicDisplay(GraphicsPanel panel, Camera camera) {
        super(panel, camera);
        videoPreviewTimer = new Timer(100, event -> advanceVideo());
        videoPreviewTimer.setCoalesce(true);
        hoverable = false;
        focusable = false;
        canMove = false;
    }

    private synchronized void advanceVideo() {
        if (!(value instanceof Video video) || closed || (pending != null && !pending.isDone())) return;
        // Decode no faster than 10fps. File videos are sampled by time without retaining a Video decoder.
        int count = video.getFrameCount();
        double fps = video.getFrameRate();
        int durationTicks = Math.max(1, (int) (count / Math.max(1, fps) * 10));
        videoFrameIndex = (videoFrameIndex + 1) % durationTicks;
        schedule(value, videoFrameIndex);
    }

    public synchronized void setValue(Object newValue) {
        if (closed) return;
        boolean same = sameValue(value, newValue);
        long contents = collectionStamp(newValue);
        if (same && contents == contentStamp && !fileChanged(newValue)) return;
        // When the hovered port's value changes (e.g. a graph run finishes), keep showing the previous preview
        // until the new one is ready instead of collapsing the card to "Loading".
        boolean refresh = newValue != null && viewing != null && viewing == previewPort;
        contentStamp = contents;
        cancelPending();
        value = newValue;
        previewPort = viewing;
        videoFrameIndex = 0;
        if (!refresh) preview = DynamicPreview.EMPTY;
        loading = newValue != null;
        loadingSince = System.nanoTime();
        if (newValue instanceof Video) videoPreviewTimer.start(); else videoPreviewTimer.stop();
        if (newValue != null) schedule(newValue, 0);
        if (!same) { nextFileCheck = 0; fileChanged(newValue); }
    }

    private static boolean sameValue(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null || a.getClass() != b.getClass()) return false;
        // Only immutable values compare by equality; anything mutable is compared by identity plus contents.
        return (a instanceof String || a instanceof Number || a instanceof Boolean || a instanceof Character
                || a instanceof Path || a instanceof java.io.File || a instanceof Color || a instanceof Enum<?>)
                && a.equals(b);
    }

    private static long collectionStamp(Object source) {
        long stamp = 0;
        try {
            if (source instanceof org.json.JSONObject object) {
                stamp = object.length();
                int visited = 0;
                for (String key : object.keySet()) {
                    if (visited++ == DynamicPreview.MAX_ITEMS) break;
                    stamp = stamp * 31 + key.hashCode();
                    stamp = stamp * 31 + System.identityHashCode(object.opt(key));
                }
                return stamp;
            }
            if (source instanceof Map<?, ?> map) {
                stamp = map.size();
                int visited = 0;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (visited++ == DynamicPreview.MAX_ITEMS) break;
                    stamp = stamp * 31 + Objects.hashCode(entry.getKey());
                    stamp = stamp * 31 + System.identityHashCode(entry.getValue());
                }
                return stamp;
            }
            if (source instanceof Collection<?> collection && !(source instanceof List<?>)) {
                stamp = collection.size();
                int visited = 0;
                for (Object item : collection) {
                    if (visited++ == DynamicPreview.MAX_ITEMS) break;
                    stamp = stamp * 31 + System.identityHashCode(item);
                }
                return stamp;
            }
            int count = source instanceof List<?> list ? list.size() : source instanceof Object[] array ? array.length
                    : source instanceof org.json.JSONArray array ? array.length() : 0;
            stamp = count;
            for (int i = 0; i < Math.min(count, DynamicPreview.MAX_ITEMS); i++) {
                Object item = source instanceof List<?> list ? list.get(i) : source instanceof Object[] array ? array[i]
                        : ((org.json.JSONArray) source).opt(i);
                stamp = stamp * 31 + System.identityHashCode(item);
            }
        } catch (RuntimeException ignored) { }
        return stamp;
    }

    private boolean fileChanged(Object source) {
        long now = System.nanoTime();
        if (now < nextFileCheck) return false;
        nextFileCheck = now + TimeUnit.SECONDS.toNanos(1);
        Path path = DynamicPreview.path(source);
        long stamp = 0;
        try {
            if (path != null && Files.exists(path)) {
                var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class);
                stamp = attributes.lastModifiedTime().hashCode() * 31L + attributes.size();
            }
        } catch (Exception ignored) { }
        boolean changed = stamp != fileStamp;
        fileStamp = stamp;
        return changed;
    }

    private void schedule(Object source, int frame) {
        long request = ++generation;
        pending = new FutureTask<>(() -> {
            DynamicPreview.Result result = DynamicPreview.load(source, frame);
            synchronized (DynamicDisplay.this) {
                if (!closed && request == generation && !Thread.currentThread().isInterrupted()) {
                    preview = result;
                    loading = false;
                    graphicsPanel.repaint();
                }
            }
            return null;
        });
        try { PREVIEWS.execute(pending); }
        catch (java.util.concurrent.RejectedExecutionException e) {
            pending.cancel(false);
            preview = new DynamicPreview.Result(List.of(), "Preview worker busy");
            loading = false;
        }
    }

    private void cancelPending() {
        generation++;
        if (pending != null) {
            pending.cancel(true);
            PREVIEWS.remove(pending);
            pending = null;
        }
    }

    public static Box scaleImage(BufferedImage image, int width, int height, boolean keepAspectRatio) {
        if (image == null) return new Box(0, 0, 1, 1);
        if (keepAspectRatio) {
            double ratio = Math.min(width / (double) image.getWidth(), height / (double) image.getHeight());
            width = Math.max(1, (int) (image.getWidth() * ratio));
            height = Math.max(1, (int) (image.getHeight() * ratio));
        }
        return new Box(0, 0, width, height);
    }

    private static TexturePaint checker() {
        BufferedImage tile = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = tile.createGraphics();
        try {
            g.setColor(CHECKER_DARK);
            g.fillRect(0, 0, 16, 16);
            g.setColor(CHECKER_LIGHT);
            g.fillRect(0, 0, 8, 8);
            g.fillRect(8, 8, 8, 8);
        } finally { g.dispose(); }
        return new TexturePaint(tile, new java.awt.Rectangle(0, 0, 16, 16));
    }

    // ---- Layout ----------------------------------------------------------------------------

    private Layout layout(Graphics2D g, Port port, DynamicPreview.Result result, boolean empty, boolean isLoading) {
        int panelWidth = graphicsPanel.getWidth(), panelHeight = graphicsPanel.getHeight();
        Layout cached = layout;
        if (cached != null && cached.result == result && cached.port == port && cached.empty == empty
                && cached.loading == isLoading && cached.panelWidth == panelWidth && cached.panelHeight == panelHeight)
            return cached;

        FontMetrics fm = g.getFontMetrics(Neu.font_small);
        FontMetrics bold = g.getFontMetrics(Neu.font_small_bold);
        int lineHeight = fm.getHeight();
        int maxContent = Math.max(MIN_WIDTH, Math.min(MAX_TEXT_WIDTH, panelWidth / 2));
        int maxBodyHeight = Math.max(lineHeight * 4, (int) (panelHeight * 0.7));

        String title = port.getLabel() == null || port.getLabel().isBlank() ? "Value" : port.getLabel().strip();
        String summary = empty ? "No value yet" : !result.summary().isEmpty() ? result.summary()
                : isLoading ? "Loading preview…" : "";
        title = fit(title, bold, maxContent - 18);
        int titleWidth = 18 + bold.stringWidth(title);
        summary = fit(summary, fm, Math.max(60, maxContent + 120 - titleWidth));
        int headerWidth = titleWidth + (summary.isEmpty() ? 0 : 12 + fm.stringWidth(summary));
        int headerHeight = Math.max(bold.getHeight(), lineHeight);

        List<Line> lines = List.of();
        int columns = 0, rows = 0, cell = 0, captionHeight = 0, imageWidth = 0, imageHeight = 0;
        int bodyWidth = 0, bodyHeight = 0;
        String footer = "";
        List<BufferedImage> images = result.images();
        if (!images.isEmpty()) {
            if (images.size() == 1) {
                BufferedImage image = images.get(0);
                // Aim for a 512 box (up- or down-scaled, aspect preserved), shrunk only as far as needed to stay on screen.
                int chrome = PAD * 2 + headerHeight + GAP * 3 + 1 + lineHeight;
                int maxWidth = Math.max(96, Math.min(IMAGE_TARGET, panelWidth - EDGE * 2 - PAD * 2));
                int maxHeight = Math.max(96, Math.min(IMAGE_TARGET, panelHeight - EDGE * 2 - chrome));
                double ratio = Math.min(maxWidth / (double) image.getWidth(), maxHeight / (double) image.getHeight());
                // A color swatch is not an image; keep it at its natural size.
                if (result.summary().startsWith("Color")) ratio = Math.min(ratio, 1);
                imageWidth = Math.max(1, (int) Math.round(image.getWidth() * ratio));
                imageHeight = Math.max(1, (int) Math.round(image.getHeight() * ratio));
                bodyWidth = imageWidth;
                bodyHeight = imageHeight;
            } else {
                columns = (int) Math.ceil(Math.sqrt(images.size()));
                rows = (images.size() + columns - 1) / columns;
                boolean captions = result.captions().stream().anyMatch(caption -> !caption.isEmpty());
                captionHeight = captions ? lineHeight + 2 : 0;
                cell = images.size() <= 4 ? 200 : 136;
                cell = Math.min(cell, ((int) (panelWidth * 0.6) - (columns - 1) * GAP) / columns);
                cell = Math.min(cell, (maxBodyHeight - (rows - 1) * GAP) / rows - captionHeight);
                cell = Math.max(48, cell);
                bodyWidth = columns * cell + (columns - 1) * GAP;
                bodyHeight = rows * (cell + captionHeight) + (rows - 1) * GAP;
            }
            footer = !result.text().isEmpty() ? result.text() : isLoading ? "Updating…" : "";
            footer = fit(footer, fm, Math.max(bodyWidth, maxContent));
        } else if (!result.text().isEmpty()) {
            int maxLines = Math.max(3, Math.min(MAX_LINES, maxBodyHeight / lineHeight));
            lines = wrap(result.text(), fm, maxContent, maxLines, result.json());
            for (Line line : lines) bodyWidth = Math.max(bodyWidth, fm.stringWidth(line.text));
            bodyHeight = lines.size() * lineHeight;
            if (isLoading) footer = "Updating…";
        }

        int contentWidth = Math.max(MIN_WIDTH - PAD * 2, Math.max(headerWidth, Math.max(bodyWidth, fm.stringWidth(footer))));
        int height = PAD + headerHeight;
        if (bodyHeight > 0) height += GAP + 1 + GAP + bodyHeight;
        if (!footer.isEmpty()) height += GAP + lineHeight;
        height += PAD;
        Layout next = new Layout(result, port, empty, isLoading, panelWidth, panelHeight, contentWidth + PAD * 2, height,
                title, summary, headerHeight, lines, columns, rows, cell, captionHeight, imageWidth, imageHeight, footer);
        layout = next;
        return next;
    }

    /** Wraps by pixel width, preserving indentation and JSON key boundaries for syntax tinting. */
    private static List<Line> wrap(String text, FontMetrics fm, int maxWidth, int maxLines, boolean json) {
        List<Line> lines = new ArrayList<>();
        String[] source = text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ").split("\n", -1);
        int remaining = 0;
        for (int index = 0; index < source.length; index++) {
            String line = source[index];
            int keyEnd = json ? keyEnd(line) : 0;
            Color color = json ? valueColor(line.substring(keyEnd)) : TEXT;
            int start = 0;
            boolean first = true;
            do {
                if (lines.size() == maxLines) {
                    remaining = source.length - index;
                    break;
                }
                int end = breakPoint(line, start, fm, maxWidth);
                String segment = line.substring(start, end);
                lines.add(new Line(segment, first ? Math.min(keyEnd, segment.length()) : Math.max(0, Math.min(segment.length(), keyEnd - start)), color));
                first = false;
                start = end;
                while (start < line.length() && line.charAt(start) == ' ' && start > keyEnd) start++;
            } while (start < line.length());
            if (remaining > 0) break;
        }
        if (remaining > 0) {
            lines.set(lines.size() - 1, new Line("… " + remaining + " more line" + (remaining == 1 ? "" : "s"), 0, SUBTLE));
        }
        return lines;
    }

    private static int breakPoint(String line, int start, FontMetrics fm, int maxWidth) {
        int width = 0, lastSpace = -1;
        boolean indent = true;
        for (int i = start; i < line.length(); i++) {
            char c = line.charAt(i);
            width += fm.charWidth(c);
            if (width > maxWidth && i > start) {
                return lastSpace > start ? lastSpace + 1 : i;
            }
            // Never break inside leading indentation; that would leave an empty-looking line.
            if (c != ' ') indent = false;
            else if (!indent) lastSpace = i;
            if (c == ',' || c == '/' || c == '.') lastSpace = i;
        }
        return line.length();
    }

    private static int keyEnd(String line) {
        int start = 0;
        while (start < line.length() && line.charAt(start) == ' ') start++;
        if (start >= line.length() || line.charAt(start) != '"') return 0;
        for (int i = start + 1; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == '"') return i + 1 < line.length() && line.charAt(i + 1) == ':' ? i + 2 : 0;
        }
        return 0;
    }

    private static Color valueColor(String value) {
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return TEXT;
        char c = trimmed.charAt(0);
        if (c == '"') return trimmed.startsWith("\"…") ? SUBTLE : JSON_STRING;
        if (c == '-' || Character.isDigit(c)) return JSON_NUMBER;
        if (trimmed.startsWith("true") || trimmed.startsWith("false") || trimmed.startsWith("null")) return JSON_LITERAL;
        return SUBTLE;
    }

    private static String fit(String text, FontMetrics fm, int maxWidth) {
        if (text == null) return "";
        text = text.replace('\n', ' ');
        if (fm.stringWidth(text) <= maxWidth) return text;
        int end = text.length();
        while (end > 0 && fm.stringWidth(text.substring(0, end)) + fm.stringWidth("…") > maxWidth) end--;
        return text.substring(0, end).stripTrailing() + "…";
    }

    // ---- Painting --------------------------------------------------------------------------

    @Override
    public void draw(Graphics2D g) {
        // Column.draw would size this to its (nonexistent) children every frame; the card sizes itself.
        hoverable = false;
        focusable = false;
        canMove = false;
        Port port = viewing;
        Object current = value;
        DynamicPreview.Result result = preview;
        boolean isLoading = loading;
        boolean hasContent = !result.images().isEmpty() || !result.text().isEmpty();
        long now = System.nanoTime();
        boolean visible = port != null && !closed
                && (current == null || hasContent || now - loadingSince > SHOW_DELAY);
        if (!visible) {
            bounds.size.set(0, 0);
            shownSince = 0;
            if (port != null && isLoading) graphicsPanel.repaint();
            return;
        }
        if (shownSince == 0) shownSince = now;

        Layout card = layout(g, port, result, current == null, isLoading);
        float oldX = bounds.position.x, oldY = bounds.position.y;
        bounds.size.set(card.width, card.height);
        positionPreview();
        float dx = bounds.position.x - oldX, dy = bounds.position.y - oldY;

        Font font = g.getFont();
        Composite composite = g.getComposite();
        Stroke stroke = g.getStroke();
        Object antialias = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        Object textAntialias = g.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
        Object interpolation = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        g.translate(dx, dy);
        try {
            float alpha = (float) Math.min(1, (now - shownSince) / (double) FADE);
            if (alpha < 1) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
                graphicsPanel.repaint();
            }
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            paintCard(g, card, port, result);
        } finally {
            g.translate(-dx, -dy);
            g.setFont(font);
            g.setComposite(composite);
            g.setStroke(stroke);
            if (antialias != null) g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, antialias);
            if (textAntialias != null) g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, textAntialias);
            if (interpolation != null) g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
        }
    }

    private void paintCard(Graphics2D g, Layout card, Port port, DynamicPreview.Result result) {
        int width = card.width, height = card.height;
        for (int i = 3; i >= 1; i--) {
            g.setColor(new Color(0, 0, 0, 22 * (4 - i)));
            g.fillRoundRect(-i, -i + 3, width + i * 2, height + i * 2, RADIUS + i * 2, RADIUS + i * 2);
        }
        g.setColor(CARD);
        g.fillRoundRect(0, 0, width, height, RADIUS, RADIUS);
        g.setColor(CARD_BORDER);
        g.setStroke(new BasicStroke(1f));
        g.drawRoundRect(0, 0, width - 1, height - 1, RADIUS, RADIUS);

        // Header: port color dot, label, and a one-line description of the value.
        FontMetrics bold = g.getFontMetrics(Neu.font_small_bold);
        FontMetrics fm = g.getFontMetrics(Neu.font_small);
        int y = PAD;
        int baseline = y + (card.headerHeight - bold.getHeight()) / 2 + bold.getAscent();
        g.setColor(port.color != null ? port.color : ACCENT);
        g.fillOval(PAD, y + (card.headerHeight - 10) / 2, 10, 10);
        g.setFont(Neu.font_small_bold);
        g.setColor(TEXT);
        g.drawString(card.title, PAD + 18, baseline);
        if (!card.summary.isEmpty()) {
            g.setFont(Neu.font_small);
            g.setColor(SUBTLE);
            g.drawString(card.summary, PAD + 18 + bold.stringWidth(card.title) + 12,
                    y + (card.headerHeight - fm.getHeight()) / 2 + fm.getAscent());
        }
        y += card.headerHeight;

        boolean hasBody = !card.lines.isEmpty() || card.imageWidth > 0 || card.cell > 0;
        if (hasBody) {
            y += GAP;
            g.setColor(DIVIDER);
            g.fillRect(PAD, y, width - PAD * 2, 1);
            y += 1 + GAP;
        }

        g.setFont(Neu.font_small);
        List<BufferedImage> images = result.images();
        if (card.imageWidth > 0 && !images.isEmpty()) {
            BufferedImage image = images.get(0);
            int x = PAD + (width - PAD * 2 - card.imageWidth) / 2;
            drawImage(g, image, x, y, card.imageWidth, card.imageHeight);
            y += card.imageHeight;
        } else if (card.cell > 0) {
            int gridX = PAD + (width - PAD * 2 - (card.imageColumns * card.cell + (card.imageColumns - 1) * GAP)) / 2;
            for (int i = 0; i < images.size(); i++) {
                int cx = gridX + i % card.imageColumns * (card.cell + GAP);
                int cy = y + i / card.imageColumns * (card.cell + card.captionHeight + GAP);
                g.setColor(CELL);
                g.fillRoundRect(cx, cy, card.cell, card.cell, 8, 8);
                BufferedImage image = images.get(i);
                double ratio = Math.min(card.cell / (double) image.getWidth(), card.cell / (double) image.getHeight());
                ratio = Math.min(ratio, Math.max(1, 64.0 / Math.max(image.getWidth(), image.getHeight())));
                int w = Math.max(1, (int) (image.getWidth() * ratio)), h = Math.max(1, (int) (image.getHeight() * ratio));
                drawImage(g, image, cx + (card.cell - w) / 2, cy + (card.cell - h) / 2, w, h);
                if (card.captionHeight > 0 && i < result.captions().size()) {
                    String caption = fit(result.captions().get(i), fm, card.cell);
                    g.setColor(SUBTLE);
                    g.drawString(caption, cx + (card.cell - fm.stringWidth(caption)) / 2, cy + card.cell + 2 + fm.getAscent());
                }
            }
            y += card.imageRows * (card.cell + card.captionHeight) + (card.imageRows - 1) * GAP;
        } else if (!card.lines.isEmpty()) {
            int lineY = y + fm.getAscent();
            for (Line line : card.lines) {
                int x = PAD;
                if (line.keyEnd > 0) {
                    String key = line.text.substring(0, line.keyEnd);
                    g.setColor(JSON_KEY);
                    g.drawString(key, x, lineY);
                    x += fm.stringWidth(key);
                }
                g.setColor(line.color);
                g.drawString(line.text.substring(line.keyEnd), x, lineY);
                lineY += fm.getHeight();
            }
            y += card.lines.size() * fm.getHeight();
        }

        if (!card.footer.isEmpty()) {
            y += GAP;
            g.setColor(SUBTLE);
            g.drawString(card.footer, PAD, y + fm.getAscent());
        }
    }

    private static void drawImage(Graphics2D g, BufferedImage image, int x, int y, int width, int height) {
        if (image.getColorModel().hasAlpha()) {
            // Checkerboard so transparent regions read as transparent instead of black.
            Paint paint = g.getPaint();
            g.setPaint(CHECKER);
            g.fillRect(x, y, width, height);
            g.setPaint(paint);
        }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(image, x, y, width, height, null);
    }

    /** Places the card beside the cursor, flipping to the other side instead of covering the cursor at edges. */
    private void positionPreview() {
        float halfWidth = graphicsPanel.getWidth() / 2f, halfHeight = graphicsPanel.getHeight() / 2f;
        float width = bounds.getWidth(), height = bounds.getHeight();
        Vector2D mouse = getCamera().getWorldMouse();
        float left = -halfWidth + EDGE, right = halfWidth - EDGE, top = -halfHeight + EDGE, bottom = halfHeight - EDGE;
        float x = mouse.x + CURSOR_OFFSET;
        if (x + width > right && mouse.x - CURSOR_OFFSET - width >= left) x = mouse.x - CURSOR_OFFSET - width;
        x = Math.max(left, Math.min(x, right - width));
        float y = mouse.y + CURSOR_OFFSET / 2f;
        if (y + height > bottom) y = Math.max(top, bottom - height);
        bounds.position.set(Math.round(x), Math.round(y));
    }

    @Override
    public void think(Float delta) {
        Display hovered = Display.getHovered();
        Port port = hovered instanceof Node node ? node.getHoveredPort() : null;
        viewing = port;
        setValue(port == null ? null : port.field.getValue());
        positionPreview();
    }

    @Override public void onFocus() { }
    @Override public void onMouseDown(Vector2D mouse, ButtonType button) { }
    @Override public void onMouseUp(Vector2D mouse, ButtonType button) { }
    @Override public void onScroll(Vector2D mouse, int amount) { }

    @Override
    public synchronized void destroy() {
        closed = true;
        videoPreviewTimer.stop();
        cancelPending();
        value = null;
        viewing = null;
        previewPort = null;
        layout = null;
        preview = DynamicPreview.EMPTY;
        super.destroy();
    }
}
