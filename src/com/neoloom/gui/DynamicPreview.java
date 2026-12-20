package com.neoloom.gui;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;
import com.loom.Audio;
import com.loom.graph.render.Model3d;
import com.loom.graph.render.Model3dLoader;
import com.loom.graph.render.Model3dRenderer;

/**
 * One-shot preview decoding. Results own only thumbnail pixels, never scenes or decoders.
 * A grid retains at most 4 MiB (16 x 256-square ARGB); a single preview at most 1 MiB (512-square ARGB).
 * Models are limited to 16 MiB, with additional geometry/texture limits in loadThumbnail.
 * Unsupported, corrupt, or oversized inputs remain readable as text.
 */
final class DynamicPreview {
    static final int MAX_ITEMS = 16;
    static final int SINGLE_SIZE = 512;
    static final int MAX_FILE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_TEXT = 2000;
    private static final int MAX_TEXT_FILE_BYTES = 8 * 1024;
    private static final int MAX_JSON_PARSE = 256 * 1024;
    private static final int MAX_MODEL_TRIANGLES = 2_000_000;
    private static final int MAX_INLINE_VALUES = 256;

    /**
     * @param text     body text when there are no images, otherwise a short status line
     * @param summary  one-line description of the value's type and shape, shown in the header
     * @param captions one caption per image (empty strings for a single preview)
     * @param json     whether {@code text} is JSON-like and can be syntax tinted
     */
    record Result(List<BufferedImage> images, String text, String summary, List<String> captions, boolean json) {
        Result(List<BufferedImage> images, String text) { this(images, text, "", List.of(), false); }
    }

    static final Result EMPTY = new Result(List.of(), "");

    private record Body(String text, boolean json) { }

    static Result load(Object value, int frame) {
        Object source = unwrap(value);
        try {
            String summary = summarize(source);
            List<BufferedImage> images = new ArrayList<>();
            List<String> captions = new ArrayList<>();
            boolean sequence = isSequence(source);
            int count = count(source);
            String failure = "";
            for (int i = 0; i < Math.min(count, MAX_ITEMS); i++) {
                if (Thread.currentThread().isInterrupted()) return EMPTY;
                Object item = unwrap(item(source, i));
                try {
                    BufferedImage image = thumbnail(item, count > 1 ? 256 : SINGLE_SIZE, frame);
                    if (image != null) {
                        images.add(image);
                        captions.add(sequence ? (i + 1) + " · " + caption(item) : "");
                    }
                } catch (Exception e) {
                    failure = "Preview unavailable: " + message(e);
                }
            }
            if (!images.isEmpty()) {
                int attempted = Math.min(count, MAX_ITEMS);
                String status = count > MAX_ITEMS ? "Showing first " + MAX_ITEMS + " items (" + count + " total)"
                        : sequence && images.size() < attempted ? plural(attempted - images.size(), "item") + " without a preview"
                        : detail(source);
                return new Result(List.copyOf(images), status, summary, List.copyOf(captions), false);
            }
            Body body = body(source);
            String text = body.text() + (failure.isEmpty() ? "" : (body.text().isEmpty() ? "" : "\n\n") + failure);
            return new Result(List.of(), text, summary, List.of(), body.json() && failure.isEmpty());
        } catch (RuntimeException e) {
            // Values can be mutated by the graph while we read them; never let that break the hover.
            return new Result(List.of(), "Preview unavailable: " + message(e), simpleName(source), List.of(), false);
        }
    }

    private static Object unwrap(Object value) {
        return value instanceof Optional<?> optional ? optional.orElse(null) : value;
    }

    private static String message(Throwable e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
    }

    // ---- Sequences -------------------------------------------------------------------------

    private static boolean isSequence(Object value) {
        return value instanceof Object[] || value instanceof Collection<?> || value instanceof JSONArray;
    }

    private static int count(Object value) {
        if (value instanceof Object[] array) return array.length;
        if (value instanceof Collection<?> collection) return collection.size();
        if (value instanceof JSONArray array) return array.length();
        return 1;
    }

    private static Object item(Object value, int i) {
        if (value instanceof Object[] array) return array[i];
        if (value instanceof List<?> list) return list.get(i);
        if (value instanceof JSONArray array) return array.opt(i);
        if (value instanceof Collection<?> collection) {
            Iterator<?> iterator = collection.iterator();
            for (int skip = 0; skip < i; skip++) iterator.next();
            return iterator.next();
        }
        return value;
    }

    private static String caption(Object item) {
        Path path = path(item);
        if (path != null && path.getFileName() != null && supportedPath(path)) return path.getFileName().toString();
        if (item instanceof BufferedImage image) return image.getWidth() + "×" + image.getHeight();
        if (item instanceof Video video) return "Video " + video.getWidth() + "×" + video.getHeight();
        if (item instanceof Audio audio) return "Audio " + audio.getExtension().toUpperCase(Locale.ROOT);
        if (item instanceof Model3d) return "3D model";
        if (item instanceof Color color) return hex(color);
        if (item instanceof String) return "Image";
        return simpleName(item);
    }

    /** Extra information shown under a single image preview. */
    private static String detail(Object value) {
        if (value instanceof Color color)
            return hex(color) + "   rgba(" + color.getRed() + ", " + color.getGreen() + ", " + color.getBlue() + ", "
                    + String.format(Locale.ROOT, "%.2f", color.getAlpha() / 255.0) + ")";
        Path path = path(value);
        if (path != null && Files.isRegularFile(path)) return path.toAbsolutePath().toString();
        return "";
    }

    // ---- Summaries -------------------------------------------------------------------------

    static String summarize(Object value) {
        if (value == null || value == JSONObject.NULL) return "No value";
        if (value instanceof String text) {
            Path path = path(text);
            if (path != null && text.length() < 1024 && Files.exists(path)) return fileSummary(path);
            if (base64Image(text)) return "Base64 image · " + bytes(text.length() * 3L / 4);
            String trimmed = text.strip();
            if (looksLikeJson(trimmed)) return "JSON text · " + plural(text.length(), "char");
            int lines = 1;
            for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') lines++;
            return "Text · " + plural(text.length(), "char") + (lines > 1 ? " · " + plural(lines, "line") : "");
        }
        if (value instanceof Path || value instanceof File) return fileSummary(path(value));
        if (value instanceof BufferedImage image)
            return "Image · " + image.getWidth() + "×" + image.getHeight() + (image.getColorModel().hasAlpha() ? " · alpha" : "");
        if (value instanceof Image) return "Image";
        if (value instanceof Video video) {
            return "Video · " + video.getWidth() + "×" + video.getHeight() + " · "
                    + number(video.getFrameRate()) + " fps · " + String.format(Locale.ROOT, "%.1f s", video.getDuration())
                    + " · " + plural(video.getFrameCount(), "frame");
        }
        if (value instanceof Audio audio) {
            try {
                String text = "Audio · " + audio.getExtension().toUpperCase(Locale.ROOT) + " · "
                        + String.format(Locale.ROOT, "%.1f s", audio.getDuration());
                // MIDI is notes, not samples, until something renders it.
                return audio.isMidi() ? text : text + " · " + (int) audio.getSampleRate() + " Hz · "
                        + (audio.getChannels() == 1 ? "mono" : audio.getChannels() == 2 ? "stereo" : audio.getChannels() + " channels");
            } catch (IOException e) {
                return "Audio · unreadable";
            }
        }
        if (value instanceof Model3d model)
            return "3D model · " + plural(model.triangles.size(), "triangle") + " · " + plural(model.materials.size(), "material");
        if (value instanceof JSONObject object) return "JSON object · " + plural(object.length(), "key");
        if (value instanceof JSONArray array) return "JSON array · " + plural(array.length(), "item");
        if (value instanceof Map<?, ?> map) return "Map · " + plural(map.size(), "entry", "entries");
        if (value instanceof Collection<?> collection) {
            String kind = collection instanceof List<?> ? "List" : collection instanceof java.util.Set<?> ? "Set" : "Collection";
            return kind + " · " + plural(collection.size(), "item");
        }
        if (value instanceof byte[] data) return "Bytes · " + bytes(data.length) + (imageBytes(data) ? " · image" : "");
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            String stats = value.getClass().getComponentType().isPrimitive() ? numericStats(value, length) : "";
            return simpleName(value) + " · " + plural(length, "item") + stats;
        }
        if (value instanceof Boolean) return "Boolean";
        if (value instanceof Character) return "Character";
        if (value instanceof Number) return "Number · " + simpleName(value);
        if (value instanceof Color color) return "Color" + (color.getAlpha() < 255 ? " · translucent" : "");
        if (value instanceof Enum<?> e) return "Enum · " + e.getDeclaringClass().getSimpleName();
        if (value instanceof Throwable) return "Error · " + simpleName(value);
        if (value.getClass().isRecord()) return "Record · " + simpleName(value);
        return simpleName(value);
    }

    private static String numericStats(Object array, int length) {
        if (length == 0 || array instanceof boolean[] || array instanceof char[]) return "";
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY, sum = 0;
        int n = Math.min(length, 1_000_000);
        for (int i = 0; i < n; i++) {
            double v = ((Number) Array.get(array, i)).doubleValue();
            min = Math.min(min, v); max = Math.max(max, v); sum += v;
        }
        return " · min " + number(min) + " · max " + number(max) + " · mean " + number(sum / n);
    }

    private static String fileSummary(Path path) {
        if (path == null) return "File";
        try {
            if (Files.isDirectory(path)) {
                try (Stream<Path> entries = Files.list(path)) {
                    return "Folder · " + plural((int) entries.limit(10_000).count(), "entry", "entries");
                }
            }
            if (!Files.exists(path)) return "Missing file";
            String extension = extension(path).toUpperCase(Locale.ROOT);
            StringBuilder text = new StringBuilder(extension.isEmpty() ? "File" : extension + " file");
            text.append(" · ").append(bytes(Files.size(path)));
            String dimensions = imageDimensions(path);
            if (!dimensions.isEmpty()) text.append(" · ").append(dimensions);
            return text.toString();
        } catch (Exception e) {
            return "File";
        }
    }

    private static String imageDimensions(Path path) {
        if (!supportedPath(path)) return "";
        try (ImageInputStream input = ImageIO.createImageInputStream(path.toFile())) {
            if (input == null) return "";
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return "";
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                return reader.getWidth(0) + "×" + reader.getHeight(0);
            } finally { reader.dispose(); }
        } catch (Exception e) {
            return "";
        }
    }

    // ---- Text bodies -----------------------------------------------------------------------

    private static Body body(Object value) {
        if (value == null || value == JSONObject.NULL) return new Body("null", true);
        if (value instanceof String string) {
            Path path = path(string);
            if (path != null && string.length() < 1024 && Files.exists(path)) return fileBody(path);
            String trimmed = string.strip();
            if (looksLikeJson(trimmed) && trimmed.length() <= MAX_JSON_PARSE) {
                try {
                    Object parsed = trimmed.startsWith("{") ? new JSONObject(trimmed) : new JSONArray(trimmed);
                    StringBuilder text = new StringBuilder();
                    appendJson(text, parsed, 0);
                    return new Body(text.toString(), true);
                } catch (RuntimeException notJson) { }
            }
            return new Body(clip(string), false);
        }
        if (value instanceof Path || value instanceof File) return fileBody(path(value));
        if (value instanceof Number number) return new Body(number(number), false);
        if (value instanceof Throwable error) return new Body(stackTrace(error), false);
        if (value instanceof Color color) return new Body(detail(color), false);
        if (value instanceof byte[] data) return new Body(hexDump(data), false);
        if (value.getClass().isArray() && value.getClass().getComponentType().isPrimitive())
            return new Body(inlineArray(value), true);
        if (structured(value)) {
            StringBuilder text = new StringBuilder();
            appendJson(text, value, 0);
            return new Body(text.toString(), true);
        }
        return new Body(clip(readable(value)), false);
    }

    private static boolean structured(Object value) {
        return value instanceof JSONObject || value instanceof JSONArray || value instanceof Map<?, ?>
                || value instanceof Collection<?> || value instanceof Object[] || value.getClass().isRecord();
    }

    private static boolean looksLikeJson(String trimmed) {
        return (trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"));
    }

    private static Body fileBody(Path path) {
        try {
            if (Files.isDirectory(path)) {
                StringBuilder text = new StringBuilder();
                try (Stream<Path> entries = Files.list(path)) {
                    List<Path> sorted = entries.limit(2000).sorted((a, b) -> {
                        boolean da = Files.isDirectory(a), db = Files.isDirectory(b);
                        return da != db ? (da ? -1 : 1) : a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
                    }).toList();
                    int shown = Math.min(sorted.size(), 32);
                    for (int i = 0; i < shown; i++) {
                        Path entry = sorted.get(i);
                        boolean directory = Files.isDirectory(entry);
                        text.append(entry.getFileName()).append(directory ? "/" : "");
                        if (!directory) {
                            try { text.append("  ·  ").append(bytes(Files.size(entry))); } catch (IOException ignored) { }
                        }
                        text.append('\n');
                    }
                    if (sorted.size() > shown) text.append("… ").append(sorted.size() - shown).append(" more");
                    if (sorted.isEmpty()) text.append("(empty folder)");
                }
                return new Body(text.toString().stripTrailing(), false);
            }
            if (!Files.isRegularFile(path)) return new Body(path + "\n(file not found)", false);
            byte[] head;
            try (var input = Files.newInputStream(path)) { head = input.readNBytes(MAX_TEXT_FILE_BYTES); }
            if (binary(head)) {
                // Media that failed to decode reports why; a hex dump of it would only be noise.
                return new Body(path.toAbsolutePath() + (supportedPath(path) ? "" : "\n\n" + hexDump(head)), false);
            }
            String text = new String(head, StandardCharsets.UTF_8);
            if (extension(path).equals("json") && Files.size(path) <= MAX_JSON_PARSE) {
                Body json = body(Files.readString(path));
                if (json.json()) return json;
            }
            boolean truncated = Files.size(path) > head.length;
            return new Body(clip(text) + (truncated && text.length() <= MAX_TEXT ? "\n…" : ""), false);
        } catch (Exception e) {
            return new Body(path + "\nCannot read file: " + message(e), false);
        }
    }

    private static boolean binary(byte[] head) {
        int control = 0;
        for (byte b : head) {
            if (b == 0) return true;
            if (b < 0x09 || (b > 0x0d && b < 0x20)) control++;
        }
        return head.length > 0 && control > head.length / 20;
    }

    private static String hexDump(byte[] data) {
        StringBuilder text = new StringBuilder();
        int shown = Math.min(data.length, 128);
        for (int row = 0; row < shown; row += 16) {
            text.append(String.format(Locale.ROOT, "%04x  ", row));
            StringBuilder ascii = new StringBuilder();
            for (int i = row; i < row + 16; i++) {
                if (i < shown) {
                    int b = data[i] & 0xff;
                    text.append(String.format(Locale.ROOT, "%02x ", b));
                    ascii.append(b >= 0x20 && b < 0x7f ? (char) b : '.');
                } else {
                    text.append("   ");
                }
            }
            text.append(' ').append(ascii).append('\n');
        }
        if (data.length > shown) text.append("… ").append(bytes(data.length - shown)).append(" more");
        return text.toString().stripTrailing();
    }

    private static String inlineArray(Object array) {
        int length = Array.getLength(array);
        StringBuilder text = new StringBuilder("[");
        int limit = Math.min(length, MAX_INLINE_VALUES), shown = 0;
        while (shown < limit && text.length() < MAX_TEXT - 32) {
            if (shown > 0) text.append(", ");
            Object item = Array.get(array, shown++);
            text.append(item instanceof Character c ? JSONObject.quote(String.valueOf(c))
                    : item instanceof Number n ? number(n) : String.valueOf(item));
        }
        if (length > shown) text.append(", … ").append(length - shown).append(" more");
        return text.append(']').toString();
    }

    private static String stackTrace(Throwable error) {
        StringBuilder text = new StringBuilder();
        Throwable current = error;
        for (int depth = 0; current != null && depth < 3 && text.length() < MAX_TEXT; depth++) {
            if (depth > 0) text.append("\nCaused by: ");
            text.append(current.getClass().getName());
            if (current.getMessage() != null) text.append(": ").append(current.getMessage());
            StackTraceElement[] frames = current.getStackTrace();
            for (int i = 0; i < Math.min(frames.length, depth == 0 ? 8 : 3); i++) text.append("\n    at ").append(frames[i]);
            if (current.getCause() == current) break;
            current = current.getCause();
        }
        return clip(text.toString());
    }

    /** toString() with Java's default "Type@hash" replaced by something a person can read. */
    private static String readable(Object value) {
        String text;
        try { text = String.valueOf(value); } catch (RuntimeException e) { return simpleName(value); }
        String className = value.getClass().getName();
        if (text.startsWith(className + "@")) return simpleName(value) + " (no text representation)";
        if (value instanceof Enum<?> e) return e.name();
        return text;
    }

    static String describe(Object value) {
        return body(unwrap(value)).text();
    }

    /** Writes readable JSON without asking org.json to allocate an unbounded pretty-printed string. */
    private static void appendJson(StringBuilder text, Object value, int depth) {
        if (text.length() >= MAX_TEXT) return;
        boolean object = value instanceof JSONObject || value instanceof Map<?, ?> || (value != null && value.getClass().isRecord());
        boolean array = value instanceof JSONArray || value instanceof Collection<?> || value instanceof Object[];
        if (depth >= 4 && (object || array)) {
            appendLimited(text, array ? "[…]" : "{…}");
            return;
        }
        if (array) {
            int length = count(value);
            text.append('[');
            int shown = 0;
            Iterator<?> items = value instanceof Collection<?> collection && !(value instanceof List<?>) ? collection.iterator() : null;
            for (int i = 0; i < Math.min(length, MAX_ITEMS) && text.length() < 1900; i++) {
                if (items != null && !items.hasNext()) break;
                text.append(i == 0 ? '\n' : ",\n");
                indent(text, depth + 1);
                appendJson(text, items != null ? items.next() : item(value, i), depth + 1);
                shown++;
            }
            if (length > shown && text.length() < 1900) {
                text.append(shown == 0 ? '\n' : ",\n");
                indent(text, depth + 1);
                appendLimited(text, "… " + (length - shown) + " more items");
            }
            if (length > 0) {
                text.append('\n');
                indent(text, depth);
            }
            appendLimited(text, "]");
        } else if (object) {
            List<Map.Entry<String, Object>> entries = new ArrayList<>();
            int total = entries(value, entries);
            text.append('{');
            int shown = 0;
            for (Map.Entry<String, Object> entry : entries) {
                if (text.length() >= 1900) break;
                text.append(shown++ == 0 ? '\n' : ",\n");
                indent(text, depth + 1);
                appendLimited(text, JSONObject.quote(entry.getKey()));
                text.append(": ");
                appendJson(text, entry.getValue(), depth + 1);
            }
            if (total > shown && text.length() < 1900) {
                text.append(shown == 0 ? '\n' : ",\n");
                indent(text, depth + 1);
                appendLimited(text, JSONObject.quote("… " + (total - shown) + " more properties"));
            }
            if (total > 0) {
                text.append('\n');
                indent(text, depth);
            }
            appendLimited(text, "}");
        } else if (value == null || value == JSONObject.NULL) {
            appendLimited(text, "null");
        } else if (value instanceof String string) {
            String clipped = string.length() > 512 ? string.substring(0, 509) + "…" : string;
            appendLimited(text, JSONObject.quote(clipped));
        } else if (value instanceof Number || value instanceof Boolean) {
            appendLimited(text, String.valueOf(value));
        } else if (value.getClass().isArray()) {
            appendLimited(text, inlineArray(value));
        } else if (value instanceof BufferedImage image) {
            appendLimited(text, JSONObject.quote("<image " + image.getWidth() + "×" + image.getHeight() + ">"));
        } else if (value instanceof Color color) {
            appendLimited(text, JSONObject.quote(hex(color)));
        } else {
            String readable = readable(value);
            appendLimited(text, JSONObject.quote(readable.length() > 200 ? readable.substring(0, 199) + "…" : readable));
        }
    }

    /** Collects up to MAX_ITEMS key/value pairs and returns the total number of entries. */
    private static int entries(Object value, List<Map.Entry<String, Object>> out) {
        if (value instanceof JSONObject object) {
            for (String key : object.keySet()) {
                if (out.size() >= MAX_ITEMS) break;
                out.add(Map.entry(key, object.opt(key) == null ? JSONObject.NULL : object.opt(key)));
            }
            return object.length();
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (out.size() >= MAX_ITEMS) break;
                out.add(new java.util.AbstractMap.SimpleEntry<>(String.valueOf(entry.getKey()), entry.getValue()));
            }
            return map.size();
        }
        RecordComponent[] components = value.getClass().getRecordComponents();
        for (RecordComponent component : components) {
            if (out.size() >= MAX_ITEMS) break;
            Object item;
            try {
                var accessor = component.getAccessor();
                accessor.setAccessible(true);
                item = accessor.invoke(value);
            } catch (Exception | LinkageError e) {
                item = "<unreadable>";
            }
            out.add(new java.util.AbstractMap.SimpleEntry<>(component.getName(), item));
        }
        return components.length;
    }

    private static void indent(StringBuilder text, int depth) {
        appendLimited(text, "  ".repeat(depth));
    }

    private static void appendLimited(StringBuilder text, String value) {
        int remaining = MAX_TEXT - text.length();
        if (remaining > 0) text.append(value, 0, Math.min(value.length(), remaining));
    }

    private static String clip(String text) {
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT - 1) + "…";
    }

    // ---- Formatting helpers ----------------------------------------------------------------

    static String number(Number value) {
        if (value instanceof Double || value instanceof Float) return number(value.doubleValue());
        if (value instanceof BigDecimal decimal) return decimal.toPlainString();
        return String.valueOf(value);
    }

    private static String number(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return String.valueOf(value);
        if (value == Math.rint(value) && Math.abs(value) < 1e15) return String.valueOf((long) value);
        double magnitude = Math.abs(value);
        if (magnitude >= 1e-4 && magnitude < 1e15)
            return new BigDecimal(value).round(new MathContext(8)).stripTrailingZeros().toPlainString();
        return String.format(Locale.ROOT, "%.4e", value);
    }

    private static String plural(int count, String noun) {
        return plural(count, noun, noun + "s");
    }

    private static String plural(int count, String singular, String pluralForm) {
        return String.format(Locale.ROOT, "%,d %s", count, count == 1 ? singular : pluralForm);
    }

    static String bytes(long size) {
        if (size < 1024) return size + " B";
        String[] units = { "KB", "MB", "GB", "TB" };
        double value = size;
        int unit = -1;
        while (value >= 1024 && unit < units.length - 1) { value /= 1024; unit++; }
        return String.format(Locale.ROOT, value < 10 ? "%.1f %s" : "%.0f %s", value, units[unit]);
    }

    private static String hex(Color color) {
        return color.getAlpha() == 255 ? String.format(Locale.ROOT, "#%06X", color.getRGB() & 0xffffff)
                : String.format(Locale.ROOT, "#%08X", (color.getRGB() << 8) | color.getAlpha());
    }

    private static String simpleName(Object value) {
        if (value == null) return "null";
        Class<?> type = value.getClass();
        String name = type.getSimpleName();
        while (name.isEmpty() && type.getSuperclass() != null) { type = type.getSuperclass(); name = type.getSimpleName(); }
        return name;
    }

    // ---- Paths -----------------------------------------------------------------------------

    static Path path(Object value) {
        try {
            if (value instanceof Path p) return p;
            if (value instanceof File f) return f.toPath();
            if (value instanceof String s && !s.isBlank() && s.length() < 4096 && !s.contains("\n") && !s.startsWith("data:"))
                return Path.of(s.strip());
        } catch (RuntimeException ignored) { }
        return null;
    }

    private static String extension(Path path) {
        String name = path.getFileName() == null ? "" : path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static boolean supportedPath(Path path) {
        return path != null && switch (extension(path)) {
            case "obj", "stl", "glb", "png", "jpg", "jpeg", "gif", "bmp", "wbmp", "tif", "tiff",
                 "webp", "mp4", "m4v", "mov", "mkv", "webm", "avi", "mpg", "mpeg",
                 "wav", "ogg", "mp3", "mid", "midi" -> true;
            default -> false;
        };
    }

    // ---- Thumbnails ------------------------------------------------------------------------

    static BufferedImage thumbnail(Object value, int size, int frame) throws Exception {
        value = unwrap(value);
        if (value instanceof BufferedImage image) return scale(image, size);
        if (value instanceof Image image) {
            int width = image.getWidth(null), height = image.getHeight(null);
            if (width <= 0 || height <= 0) return null;
            BufferedImage copy = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = copy.createGraphics();
            try { g.drawImage(image, 0, 0, null); } finally { g.dispose(); }
            return scale(copy, size);
        }
        if (value instanceof Color color) return swatch(color);
        if (value instanceof Model3d model) {
            if (model.triangles.size() > MAX_MODEL_TRIANGLES) throw new IOException("Model too large to preview");
            return renderModel(model, size);
        }
        if (value instanceof byte[] data) {
            if (!imageBytes(data) || data.length > MAX_FILE_BYTES) return null;
            try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
                return readImage(input, size);
            }
        }
        if (value instanceof Audio audio) return waveform(audio, size);
        if (value instanceof Video video) {
            if (video.canStreamOriginal())
                return videoFrame(Path.of(video.getSourcePath()), frame / 10.0, size);
            List<BufferedImage> frames = video.getFrames();
            return frames == null || frames.isEmpty() ? null : scale(frames.get(Math.floorMod((int) (frame * Math.max(1, video.getFrameRate()) / 10.0), frames.size())), size);
        }
        Path path = path(value);
        if (supportedPath(path) && Files.isRegularFile(path)) {
            switch (extension(path)) {
                case "obj", "stl", "glb": {
                    byte[] data;
                    try (var input = Files.newInputStream(path)) {
                        data = input.readNBytes(MAX_FILE_BYTES + 1);
                    }
                    if (data.length > MAX_FILE_BYTES) throw new IOException("Model exceeds 16 MiB thumbnail limit");
                    Model3d model = Model3dLoader.loadThumbnail(data, extension(path), path.toAbsolutePath().getParent());
                    return renderModel(model, size);
                }
                case "mp4", "m4v", "mov", "mkv", "webm", "avi", "mpg", "mpeg":
                    return videoFrame(path, 0, size);
                case "wav", "ogg", "mp3", "mid", "midi":
                    // Drawing a waveform decodes the whole file, so long recordings only get their summary.
                    if (Files.size(path) > MAX_FILE_BYTES) return null;
                    return waveform(Audio.loadFromFile(path.toString()), size);
                default:
                    try (ImageInputStream input = ImageIO.createImageInputStream(path.toFile())) {
                        return readImage(input, size);
                    }
            }
        }
        if (value instanceof String text && text.length() <= MAX_FILE_BYTES * 4 / 3 + 128 && base64Image(text)) {
            String encoded = text.startsWith("data:") ? text.substring(text.indexOf(',') + 1) : text;
            byte[] bytes = Base64.getMimeDecoder().decode(encoded);
            try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                return readImage(input, size);
            }
        }
        return null;
    }

    /** Checks signatures without decoding the entire string just to identify it. */
    /** The sound's peak levels as bars, the way the Alert viewer draws them. */
    private static BufferedImage waveform(Audio audio, int size) throws IOException {
        int width = size, height = Math.max(48, size * 2 / 5), bars = Math.max(24, width / 5);
        float[] peaks = audio.waveform(bars);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(new Color(0x1B1B20));
            g.fillRect(0, 0, width, height);
            g.setColor(NeuUI.accent());
            float step = width / (float) bars;
            for (int i = 0; i < bars; i++) {
                int bar = Math.max(2, Math.round(peaks[i] * (height - 8)));
                g.fillRect(Math.round(i * step) + 1, (height - bar) / 2, Math.max(1, Math.round(step) - 2), bar);
            }
        } finally { g.dispose(); }
        return image;
    }

    private static boolean base64Image(String text) {
        if (text.startsWith("data:image/")) return text.contains(";base64,");
        return text.startsWith("iVBOR") || text.startsWith("/9j/") || text.startsWith("R0lGOD");
    }

    private static boolean imageBytes(byte[] data) {
        if (data.length < 4) return false;
        int b0 = data[0] & 0xff, b1 = data[1] & 0xff, b2 = data[2] & 0xff, b3 = data[3] & 0xff;
        return (b0 == 0x89 && b1 == 'P' && b2 == 'N' && b3 == 'G') || (b0 == 0xff && b1 == 0xd8)
                || (b0 == 'G' && b1 == 'I' && b2 == 'F') || (b0 == 'B' && b1 == 'M')
                || (b0 == 'R' && b1 == 'I' && b2 == 'F' && b3 == 'F');
    }

    private static BufferedImage renderModel(Model3d model, int size) {
        return new Model3dRenderer(new Model3dRenderer.Settings(size, size, 0, -.5, 0, 1,
                true, true, false, false, false, .4, .9, new Model3d.Vec(-3, 5, 4), 0xff20242b)).render(model);
    }

    private static BufferedImage swatch(Color color) {
        BufferedImage image = new BufferedImage(192, 72, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(color);
            g.fillRoundRect(0, 0, image.getWidth(), image.getHeight(), 12, 12);
        } finally { g.dispose(); }
        return image;
    }

    private static BufferedImage readImage(ImageInputStream input, int size) throws IOException {
        if (input == null) throw new IOException("Cannot open image");
        var readers = ImageIO.getImageReaders(input);
        if (!readers.hasNext()) throw new IOException("No image decoder for this format");
        ImageReader reader = readers.next();
        try {
            reader.setInput(input, true, true);
            var params = reader.getDefaultReadParam();
            int sample = Math.max(1, (int) Math.ceil(Math.max(reader.getWidth(0), reader.getHeight(0)) / (double) size));
            params.setSourceSubsampling(sample, sample, 0, 0);
            BufferedImage decoded = reader.read(0, params);
            try { return scale(decoded, size); } finally { decoded.flush(); }
        } finally { reader.dispose(); }
    }

    static BufferedImage scale(BufferedImage source, int size) {
        double ratio = Math.min(1, size / (double) Math.max(source.getWidth(), source.getHeight()));
        BufferedImage result = new BufferedImage(Math.max(1, (int) (source.getWidth() * ratio)),
                Math.max(1, (int) (source.getHeight() * ratio)), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(source, 0, 0, result.getWidth(), result.getHeight(), null);
        } finally { g.dispose(); }
        return result;
    }

    static BufferedImage videoFrame(Path path, double seconds, int size) throws Exception {
        Path output = Files.createTempFile("neu-preview-", ".png");
        Process process = null;
        try {
            process = new ProcessBuilder(FFmpegUtil.getFFmpegPath(), "-nostdin", "-v", "error", "-ss",
                    String.format(Locale.ROOT, "%.3f", seconds), "-i", path.toAbsolutePath().toString(),
                    "-frames:v", "1", "-vf", "scale=" + size + ":" + size + ":force_original_aspect_ratio=decrease:flags=neighbor",
                    "-y", output.toString()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(15, TimeUnit.SECONDS)) throw new IOException("Video thumbnail timed out");
            if (process.exitValue() != 0) throw new IOException("Video thumbnail decode failed");
            try (ImageInputStream input = ImageIO.createImageInputStream(output.toFile())) { return readImage(input, size); }
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
                // Do not leave a native decoder running after a hover changes.
                process.onExit().thenRun(() -> { try { Files.deleteIfExists(output); } catch (IOException ignored) { } });
            }
            Files.deleteIfExists(output);
        }
    }
}
