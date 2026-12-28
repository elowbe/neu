package com.neoloom.gui;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import com.jinteractive.gui.neo.chat.ChatMedia;
import com.neoloom.gui.AIChatDisplay.ChatMessage;
import com.neoloom.gui.ChatMarkdown.Hit;
import com.neoloom.gui.ChatMarkdown.Theme;
import com.neoloom.mcp.McpAgent;

import jiconfont.icons.font_awesome.FontAwesome;

/** Per-call inspector. Measurements, painting and click targets all use the same visible rows. */
final class ToolDetails {
	static final String COPY_VALUE = "tool-copy-value";
	static final String TOGGLE = "tool-item", MORE = "tool-more", RAW = "tool-raw", MEDIA = "tool-media";
	private static final int PAGE = 40, STEP = 15, ROW = 24;
	private static final int MAX_RESULT_CHARS = 256 * 1024;
	private static final int MAX_EXPANDED_TEXT = 1024;
	private static final int MAX_INLINE_CHARS = 32 * 1024 * 1024;
	private static final int MAX_JSON_DEPTH = 96;
	private static final Color BORDER = new Color(0x252529), HOVER = new Color(0x101013);
	private static final Color KEY = new Color(0xDEDEE5), STRING = new Color(0xA2D9BD);
	private static final Color NUMBER = new Color(0xA6CAFF), BOOL = new Color(0xC8B0FA);
	private static final Pattern ENCODED = Pattern.compile("[A-Za-z0-9+/=_-]++");
	private static final Pattern REF = Pattern.compile("\\[(\\$r\\d+\\.[\\w.-]+)\\]|(?m)^(\\$r\\d+\\.[\\w.-]+) from ");
	private static final Pattern FILE = Pattern.compile(
			"(?i)(?:^|[\\s\\\"'(=])((?:file:/+|/|~/|\\.{1,2}/|[a-z]:[\\\\/]|[\\w.-]+/)[^\\n\\r\\\"<>|]*?\\."
			+ "(?:png|jpe?g|gif|webp|bmp|tiff?|mp4|webm|mov|mkv|avi|m4v|mp[e]?g|wav|ogg|mp3|midi?|flac|m4a|aac|aiff?))(?=$|[\\s\\\"'),.;\\]])");

	/** Extra result data stays local to the chat and out of exported model context. */
	record Result(String text, Object parsed, List<File> attachments, Path folder, Function<String, Object> resolve) {
		String summary() {
			if (parsed instanceof JSONObject obj) return "JSON · " + obj.length() + (obj.length() == 1 ? " field" : " fields");
			if (parsed instanceof JSONArray array) return "JSON · " + array.length() + (array.length() == 1 ? " item" : " items");
			if (!attachments.isEmpty()) return attachments.size() == 1 ? "1 attachment" : attachments.size() + " attachments";
			return "";
		}

		static Result capture(String text, List<String> media, Path folder, Function<String, Object> resolve) {
			return capture(text, media, folder, resolve, false);
		}

		static Result capture(String text, List<String> media, Path folder, Function<String, Object> resolve,
				boolean keepOriginal) {
			// Called on the tool worker. Keep files, not large base64 strings, in chat history.
			List<File> files = new ArrayList<>();
			for (String block : media) {
				try {
					String url = ChatMedia.isDataUrl(block) ? block : "data:image/png;base64," + block;
					if (url.length() <= MAX_INLINE_CHARS) files.add(ChatMedia.materialize(url));
				} catch (Exception ignored) {
					// A malformed attachment must not hide the text or fail the agent run.
				}
			}
			String shown = keepOriginal && text != null ? text : McpAgent.excerpt(text, MAX_RESULT_CHARS);
			if (shown.isEmpty() && !media.isEmpty() && files.isEmpty()) shown = "Media preview unavailable.";
			Object parsed = json(text == null ? "" : text);
			if (parsed instanceof String) parsed = shown;
			return new Result(shown, parsed, List.copyOf(files), folder, resolve);
		}
	}

	private final class Item {
		final String name;
		final Object value;
		final ToolMedia media;
		final String original;
		boolean open, raw;
		int limit = PAGE;
		List<Item> children;

		Item(String name, Object value, String original, boolean open) {
			this.name = name;
			this.value = value;
			this.original = original;
			this.open = open;
			media = original == null ? ToolMedia.from(value, folder) : null;
		}

		int count() {
			if (value instanceof JSONObject obj) return obj.length();
			if (value instanceof JSONArray array) return array.length();
			if (value instanceof List<?> list) return list.size();
			return -1;
		}

		String summary() {
			int n = count();
			if (n < 0) return "";
			return n + (value instanceof JSONObject ? (n == 1 ? " field" : " fields") : (n == 1 ? " item" : " items"));
		}

		List<Item> children() {
			if (children == null) children = new ArrayList<>();
			int end = Math.min(count(), limit);
			if (children.size() >= end) return children;
			if (value instanceof JSONObject obj) {
				for (String key : obj.keySet().stream().sorted().skip(children.size()).limit(end - children.size()).toList())
					children.add(new Item(key, obj.opt(key), null, false));
			} else {
				for (int i = children.size(); i < end; i++) {
					Object child = value instanceof JSONArray a ? a.opt(i) : ((List<?>) value).get(i);
					children.add(new Item("[" + i + "]", child, null, false));
				}
			}
			return children;
		}
	}

	private enum Type { SECTION, FIELD, LINE, MORE, MEDIA }
	private record Row(Type type, Item item, int depth, int y, int height, String text, boolean toggle) { }

	private final Path folder;
	private final List<Item> roots = new ArrayList<>();
	private final List<Item> previews = new ArrayList<>();
	private boolean hasStructuredPreview;
	private final List<Row> rows = new ArrayList<>();
	private int width = -1, height;
	private Theme theme;

	ToolDetails(String detail, Result result, boolean error) {
		this(detail, result, error, null);
	}

	ToolDetails(String detail, Result result, boolean error, String originalInput) {
		folder = result == null ? null : result.folder();
		int marker = detail.indexOf("\n→ ");
		String input = marker >= 0 ? detail.substring(0, marker) : detail.startsWith("→ ") ? "" : detail;
		if (originalInput != null) input = originalInput;
		String output = result != null ? result.text() : marker >= 0 ? detail.substring(marker + 3)
				: detail.startsWith("→ ") ? detail.substring(2) : "";
		if (error && output.startsWith("Error: ")) output = output.substring(7);
		boolean hasResult = !output.isBlank() || result != null && !result.attachments().isEmpty();
		if (hasResult) {
			Object parsed = result == null ? json(output) : result.parsed();
			Item root = new Item(error ? "Error" : "Output", parsed, output, true);
			roots.add(root);
			if (parsed instanceof String) {
				addPreviews(output, result);
				hasStructuredPreview = !error && !previews.isEmpty()
						&& (ChatMedia.isDataUrl(output) || previews.stream().anyMatch(p -> p.count() >= 0));
				// Older traces may already be clipped mid-JSON. Keep them accessible without filling the chat.
				if (!hasStructuredPreview && output.length() > MAX_EXPANDED_TEXT) {
					previews.add(new Item("Response", output, output, false));
					hasStructuredPreview = true;
				}
			} else if (result != null) {
				if (result.attachments().isEmpty()) addReferences(output, result);
				else addAttachments(result);
			}
		}
		if (!input.isBlank()) roots.add(new Item("Input", json(input), input, !hasResult));
	}

	private void addAttachments(Result result) {
		int i = 0;
		for (File file : result.attachments()) previews.add(new Item("Attachment " + ++i, file, null, false));
	}

	private void addReferences(String text, Result result) {
		// Neu's custom tools keep originals in their tab, including in-memory video and audio.
		if (result != null && result.resolve() != null) {
			Matcher refs = REF.matcher(text);
			while (refs.find()) {
				String ref = refs.group(1) != null ? refs.group(1) : refs.group(2);
				Object value = result.resolve().apply(ref);
				if (value instanceof Object[] array) value = Arrays.asList(array);
				if (value instanceof Map<?, ?> map) {
					JSONObject object = new JSONObject();
					map.forEach((key, child) -> object.put(String.valueOf(key), child == null ? JSONObject.NULL : child));
					value = object;
				}
				if (value instanceof String s) value = json(s);
				Item item = new Item(ref, value, null, true);
				if (item.media != null || item.count() >= 0) previews.add(item);
			}
		}
	}

	private void addPreviews(String text, Result result) {
		addReferences(text, result);
		if (!previews.isEmpty()) return;
		// Some tools prefix JSON with a result label or a status line. Keep that text under Raw.
		int firstLine = text.indexOf('\n');
		if (firstLine >= 0 && firstLine < 240) {
			Object body = json(text.substring(firstLine + 1));
			if (body instanceof JSONObject || body instanceof JSONArray) {
				previews.add(new Item(text.substring(0, firstLine).strip(), body, null, true));
				if (result != null) addAttachments(result);
				return;
			}
		}
		if (ChatMedia.isDataUrl(text) && ToolMedia.from(text, folder) != null) {
			previews.add(new Item("", text, null, false));
			return;
		}
		Set<String> paths = new LinkedHashSet<>();
		Matcher path = FILE.matcher(text);
		while (path.find() && paths.size() < 64) paths.add(path.group(1));
		if (paths.isEmpty() && ToolMedia.from(text, folder) != null) paths.add(text);
		for (String file : paths) previews.add(new Item("", file, null, false));
		if (result != null && paths.isEmpty()) addAttachments(result);
	}

	/** Accept whole JSON values, including fenced results. Never discard trailing text. */
	static Object json(String raw) {
		String text = raw.strip();
		if (text.startsWith("```") && text.endsWith("```") && text.indexOf('\n') >= 0 && text.length() > 6)
			text = text.substring(text.indexOf('\n') + 1, text.length() - 3).strip();
		if (text.startsWith("{") || text.startsWith("[")) {
			text = boundedJson(text);
			if (text == null) return raw;
			try {
				JSONTokener tokener = new JSONTokener(text);
				Object parsed = tokener.nextValue();
				if (tokener.nextClean() == 0) return parsed;
			} catch (RuntimeException ignored) {
				// A partial trace or plain text starting with a bracket remains readable.
			}
		}
		return raw;
	}

	/** Bound parser depth and shorten large string values before the result limit cuts off closing brackets. */
	private static String boundedJson(String text) {
		StringBuilder compact = text.length() > MAX_RESULT_CHARS ? new StringBuilder() : null;
		int depth = 0, quote = -1, start = 0;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (quote >= 0) {
				if (c == '\\') {
					i++;
					continue;
				}
				if (c != '"') continue;
				int length = i - quote - 1;
				if (compact != null && length > 4096
						&& (length > MAX_RESULT_CHARS || ENCODED.matcher(text).region(quote + 1, i).matches())) {
					int next = i + 1;
					while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
					if (next < text.length() && text.charAt(next) == ':') return null; // Never shorten keys.
					compact.append(text, start, quote + 1).append(String.format(Locale.ROOT, "%,d characters omitted", length));
					start = i;
				}
				quote = -1;
			} else if (c == '"') {
				quote = i;
			} else if (c == '{' || c == '[') {
				if (++depth > MAX_JSON_DEPTH) return null;
			} else if (c == '}' || c == ']') {
				if (--depth < 0) return null;
			}
			if (compact != null && compact.length() + (i - start) >= MAX_RESULT_CHARS) return null;
		}
		if (quote >= 0 || depth != 0) return null;
		return compact == null ? text : compact.append(text, start, text.length()).toString();
	}

	int measure(Graphics2D g, Theme theme, int width) {
		if (this.width == width && this.theme == theme) return height;
		this.width = width;
		this.theme = theme;
		height = 4;
		rows.clear();
		for (Item root : roots) {
			row(Type.SECTION, root, 0, 32, root.summary(), true);
			if (!root.open) continue;
			if (!root.raw && root == roots.getFirst()) {
				for (Item extra : previews) layout(g, extra, 0);
			}
			if (root.raw) text(g, root, 0, root.original);
			else if (root.count() >= 0) children(g, root, 0);
			else if (!hasStructuredPreview || root != roots.getFirst()) text(g, root, 0, root.original);
		}
		height += 5;
		return height;
	}

	private void row(Type type, Item item, int depth, int h, String text, boolean toggle) {
		rows.add(new Row(type, item, depth, height, h, text, toggle));
		height += h;
	}

	private void children(Graphics2D g, Item item, int depth) {
		for (Item child : item.children()) layout(g, child, depth);
		int remaining = item.count() - item.limit;
		if (remaining > 0) row(Type.MORE, item, depth, ROW, "Show next " + Math.min(remaining, PAGE)
				+ "  ·  " + remaining + " remaining", false);
	}

	private int indent(int depth) {
		return Math.min(depth * STEP, width / 3);
	}

	private void layout(Graphics2D g, Item item, int depth) {
		if (item.media != null) {
			row(Type.MEDIA, item, depth, 82, "", false);
			return;
		}
		int count = item.count();
		String value = count >= 0 ? item.summary() : String.valueOf(item.value);
		FontMetrics fm = g.getFontMetrics(theme.code);
		int space = width - 54 - indent(depth) - Math.min(width / 3, fm.stringWidth(item.name));
		boolean longValue = count < 0 && (value.length() > 240 || value.contains("\n") || fm.stringWidth(value) > space);
		boolean summarize = longValue && (item.original != null || item.name.equals("data")
				|| item.name.equals("base64") || item.name.equals("blob"));
		String label = summarize ? String.format(Locale.ROOT, "%,d characters", value.length()) : value;
		row(Type.FIELD, item, depth, ROW, label, count > 0 || longValue);
		if (item.open && depth < 100) {
			if (count > 0) children(g, item, depth + 1);
			else if (longValue) text(g, item, depth + 1, value);
		}
	}

	private void text(Graphics2D g, Item item, int depth, String text) {
		if (text.isEmpty()) return;
		FontMetrics fm = g.getFontMetrics(theme.code);
		int available = Math.max(32, width - 32 - indent(depth));
		int lines = 0;
		for (String line : text.replace("\t", "    ").split("\\R", -1)) {
			int start = 0;
			do {
				if (lines++ >= item.limit) {
					row(Type.MORE, item, depth, ROW, "Show more lines", false);
					return;
				}
				int end = start, pixels = 0;
				while (end < line.length()) {
					int cp = line.codePointAt(end);
					pixels += fm.charWidth(cp);
					if (pixels > available && end > start) break;
					end += Character.charCount(cp);
				}
				row(Type.LINE, item, depth, fm.getHeight() + 4, line.substring(start, end), false);
				start = end;
			} while (start < line.length());
		}
		height += 5;
	}

	void draw(Graphics2D graphics, int x, int y, int mx, int my, List<Hit> hits, ChatMessage owner) {
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			g.clipRect(x, y, width, height);
			Rectangle clip = g.getClipBounds();
			g.setColor(Color.BLACK);
			g.fillRoundRect(x, y, width, height, 16, 16);
			g.setColor(BORDER);
			g.drawRoundRect(x, y, width - 1, height - 1, 16, 16);
			for (int i = 0; i < rows.size(); i++) {
				Row row = rows.get(i);
				int top = y + row.y, cy = top + row.height / 2;
				if (top + row.height < clip.y) continue;
				if (top >= clip.y + clip.height) break;
				int left = x + 14 + indent(row.depth), right = x + width - 14;
				Item item = row.item;
				Rectangle area = new Rectangle(left - 8, top, right - left + 16, row.height);
				boolean hot = area.contains(mx, my);
				String id = Integer.toString(i);
				if (row.toggle || row.type == Type.MORE || row.type == Type.MEDIA) {
					if (hot) {
						g.setColor(HOVER);
						g.fillRoundRect(area.x, top, area.width, area.height, 10, 10);
					}
					String action = row.type == Type.MEDIA ? MEDIA : row.type == Type.MORE ? MORE : TOGGLE;
					hits.add(new Hit(area, action, id, owner));
				}
				if (row.depth > 0) {
					g.setColor(BORDER);
					g.drawLine(left - 10, top, left - 10, top + row.height);
				}
				if (row.toggle) AIChatDisplay.drawDisclosure(g, left + 5, cy, item.open, hot ? KEY : NeuUI.MUTED);
				switch (row.type) {
				case SECTION -> {
					if (i > 0) {
						g.setColor(BORDER);
						g.drawLine(x + 12, top, right, top);
					}
					g.setFont(theme.badge);
					g.setColor(item.name.equals("Error") ? NeuUI.DANGER : KEY);
					label(g, item.name.toUpperCase(Locale.ROOT), left + 20, cy);
					g.setFont(theme.small);
					g.setColor(NeuUI.MUTED);
					label(g, row.text, left + 88, cy);
					if (!item.original.isBlank()) {
						hits.add(new Hit(copyIcon(g, right, cy, mx, my), ChatMarkdown.HIT_COPY, item.original, owner));
					}
					if (item.count() >= 0 || item == roots.getFirst() && !previews.isEmpty() && !item.original.isBlank()) {
						Rectangle raw = new Rectangle(right - 66, cy - 12, 42, 24);
						g.setColor(raw.contains(mx, my) ? KEY : NeuUI.MUTED);
						label(g, item.raw ? "Tree" : "Raw", raw.x + 9, cy);
						hits.add(new Hit(raw, RAW, id, owner));
					}
				}
				case FIELD -> {
					g.setFont(theme.code);
					FontMetrics fm = g.getFontMetrics();
					String key = fit(fm, item.name, width / 3);
					g.setColor(KEY);
					label(g, key, left + 20, cy);
					int tx = left + 32 + fm.stringWidth(key);
					g.setColor(item.count() >= 0 || item.value == JSONObject.NULL ? NeuUI.MUTED
							: item.value instanceof Number ? NUMBER : item.value instanceof Boolean ? BOOL : STRING);
					boolean copy = hot && !(item.value instanceof List<?>);
					label(g, fit(fm, row.text, right - tx - (copy ? 26 : 0)), tx, cy);
					if (copy) hits.add(new Hit(copyIcon(g, right, cy, mx, my), COPY_VALUE, id, owner));
				}
				case MORE, LINE -> {
					g.setFont(row.type == Type.MORE ? theme.badge : theme.code);
					g.setColor(row.type == Type.MORE ? NeuUI.accent() : KEY);
					label(g, row.text, left + 2, cy);
				}
				case MEDIA -> drawMedia(g, item, left, right, cy, hot);
				}
			}
		} finally {
			g.dispose();
		}
	}

	private static Rectangle copyIcon(Graphics2D g, int right, int cy, int mx, int my) {
		Rectangle copy = new Rectangle(right - 20, cy - 12, 26, 24);
		ProjectPanelDisplay.icon(FontAwesome.CLONE, 12, copy.contains(mx, my) ? KEY : NeuUI.MUTED)
				.paintIcon(null, g, right - 13, cy - 6);
		return copy;
	}

	String copyValue(Hit hit) {
		int index = Integer.parseInt(hit.payload);
		if (index < 0 || index >= rows.size()) return null;
		Object value = rows.get(index).item.value;
		if (value instanceof JSONObject obj) return obj.toString(2);
		if (value instanceof JSONArray array) return array.toString(2);
		return String.valueOf(value);
	}

	private static void label(Graphics2D g, String text, int x, int cy) {
		g.drawString(text, x, NeuUI.baseline(g.getFontMetrics(), cy));
	}

	private static String fit(FontMetrics fm, String value, int width) {
		String sample = value.length() > 240 ? value.substring(0, 240) + "…" : value;
		return ChatMarkdown.ellipsize(fm, sample.replace('\n', ' '), width);
	}

	private void drawMedia(Graphics2D g, Item item, int x, int right, int cy, boolean hot) {
		ToolMedia media = item.media;
		media.requestThumbnail();
		BufferedImage thumb = media.thumbnail;
		int w = Math.min(112, (right - x) / 3), h = 68;
		Shape frame = new RoundRectangle2D.Float(x, cy - h / 2, w, h, 10, 10);
		g.setColor(HOVER);
		g.fill(frame);
		if (thumb != null) {
			double scale = Math.min((double) w / thumb.getWidth(), (double) h / thumb.getHeight());
			int tw = (int) Math.round(thumb.getWidth() * scale), th = (int) Math.round(thumb.getHeight() * scale);
			Shape old = g.getClip();
			g.clip(frame);
			g.drawImage(thumb, x + (w - tw) / 2, cy - th / 2, tw, th, null);
			g.setClip(old);
		} else {
			ProjectPanelDisplay.icon(media.icon(), 18, NeuUI.MUTED).paintIcon(null, g, x + w / 2 - 9, cy - 9);
		}
		g.setColor(hot ? NeuUI.accent() : BORDER);
		g.draw(frame);
		int tx = x + w + 14;
		g.setFont(theme.bold);
		g.setColor(KEY);
		String title = item.name.isEmpty() ? media.name : item.name + "  ·  " + media.name;
		if (media.name.startsWith("chat_media_")) title = item.name;
		label(g, fit(g.getFontMetrics(), title, right - tx - 23), tx, cy - 10);
		ProjectPanelDisplay.icon(media.icon(), 11, NeuUI.MUTED).paintIcon(null, g, tx, cy + 6);
		g.setFont(theme.small);
		g.setColor(NeuUI.MUTED);
		String info = media.kind.name() + (media.status.isBlank() ? "" : "  ·  " + media.status);
		label(g, fit(g.getFontMetrics(), info, right - tx - 40), tx + 18, cy + 11);
		ProjectPanelDisplay.icon(FontAwesome.EXPAND, 12, hot ? KEY : NeuUI.MUTED).paintIcon(null, g, right - 13, cy - 6);
	}

	ToolMedia click(Hit hit) {
		int index = Integer.parseInt(hit.payload);
		if (index < 0 || index >= rows.size()) return null;
		Item item = rows.get(index).item;
		switch (hit.kind) {
		case MEDIA -> { return item.media; }
		case MORE -> item.limit += PAGE;
		case RAW -> {
			item.raw = !item.raw;
			item.open = true;
		}
		case TOGGLE -> item.open = !item.open;
		}
		width = -1;
		return null;
	}
}
