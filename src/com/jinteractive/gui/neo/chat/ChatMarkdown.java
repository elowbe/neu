package com.jinteractive.gui.neo.chat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Small, streaming-tolerant Markdown parser tuned for chat transcripts.
 *
 * Supports ATX/setext headings, paragraphs, fenced code (an unclosed fence renders as an
 * in-progress code block), nested bullet/ordered/task lists, block quotes, GFM tables,
 * thematic breaks and images. Inline syntax covers bold, italic, strikethrough, code
 * spans, links, autolinks and bare URLs. Single newlines are kept as line breaks, which
 * is how chat models format their output.
 */
public final class ChatMarkdown {
	public static final int BOLD = 1;
	public static final int ITALIC = 2;
	public static final int CODE = 4;
	public static final int STRIKE = 8;
	/** A file reference rendered as a badge; {@link Inline#link} holds the path. */
	public static final int BADGE = 16;

	private ChatMarkdown() {
	}

	/** A styled run of text, a hard line break, or an inline image. */
	public static final class Inline {
		public final String text;
		public final int style;
		public final String link;
		public final boolean lineBreak;
		public final boolean image;

		Inline(String text, int style, String link, boolean lineBreak, boolean image) {
			this.text = text;
			this.style = style;
			this.link = link;
			this.lineBreak = lineBreak;
			this.image = image;
		}

		static Inline text(String text, int style, String link) {
			return new Inline(text, style, link, false, false);
		}

		static Inline lineBreak() {
			return new Inline("\n", 0, null, true, false);
		}

		static Inline image(String alt, String url) {
			return new Inline(alt, 0, url, false, true);
		}
	}

	public abstract static class Block {
	}

	public static final class Heading extends Block {
		public final int level;
		public final List<Inline> inlines;

		Heading(int level, List<Inline> inlines) {
			this.level = level;
			this.inlines = inlines;
		}
	}

	public static final class Paragraph extends Block {
		public final List<Inline> inlines;

		Paragraph(List<Inline> inlines) {
			this.inlines = inlines;
		}
	}

	public static final class CodeBlock extends Block {
		public final String language;
		public final String code;
		public final boolean closed;

		CodeBlock(String language, String code, boolean closed) {
			this.language = language;
			this.code = code;
			this.closed = closed;
		}
	}

	public static final class ListItem {
		/** {@code null} for a plain item, otherwise the task checkbox state. */
		public final Boolean task;
		public final List<Block> blocks;

		ListItem(Boolean task, List<Block> blocks) {
			this.task = task;
			this.blocks = blocks;
		}
	}

	public static final class ListBlock extends Block {
		public final boolean ordered;
		public final int start;
		public final List<ListItem> items = new ArrayList<>();

		ListBlock(boolean ordered, int start) {
			this.ordered = ordered;
			this.start = start;
		}
	}

	public static final class Quote extends Block {
		public final List<Block> blocks;

		Quote(List<Block> blocks) {
			this.blocks = blocks;
		}
	}

	public static final class Table extends Block {
		public static final int LEFT = 0;
		public static final int CENTER = 1;
		public static final int RIGHT = 2;

		public final List<List<Inline>> header;
		public final int[] align;
		public final List<List<List<Inline>>> rows;

		Table(List<List<Inline>> header, int[] align, List<List<List<Inline>>> rows) {
			this.header = header;
			this.align = align;
			this.rows = rows;
		}
	}

	public static final class Rule extends Block {
	}

	public static final class ImageBlock extends Block {
		public final String url;
		public final String alt;

		ImageBlock(String url, String alt) {
			this.url = url;
			this.alt = alt;
		}
	}

	// ------------------------------------------------------------------ blocks

	public static List<Block> parse(String markdown) {
		if (markdown == null || markdown.isEmpty()) {
			return Collections.emptyList();
		}
		String normalized = markdown.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
		List<String> lines = new ArrayList<>();
		int start = 0;
		for (int i = 0; i <= normalized.length(); i++) {
			if (i == normalized.length() || normalized.charAt(i) == '\n') {
				lines.add(normalized.substring(start, i));
				start = i + 1;
			}
		}
		return parseBlocks(lines);
	}

	/** Plain-text paragraphs where occurrences of {@code badgePaths} become file badges. */
	public static List<Block> parsePlain(String text, List<String> badgePaths) {
		java.util.Map<String, String> badges = new java.util.LinkedHashMap<>();
		if (badgePaths != null) {
			for (String path : badgePaths) {
				badges.put(path, path);
			}
		}
		return parsePlain(text, badges);
	}

	/**
	 * Plain-text paragraphs where each occurrence of a key of {@code badges} (a reference
	 * such as {@code <image1>} or a raw path) becomes a badge for the mapped file.
	 */
	public static List<Block> parsePlain(String text, java.util.Map<String, String> badges) {
		if (badges == null || badges.isEmpty() || text == null || text.isEmpty()) {
			return parsePlain(text);
		}
		List<String> keys = new ArrayList<>(badges.keySet());
		keys.sort((a, b) -> Integer.compare(b.length(), a.length()));
		List<Inline> inlines = new ArrayList<>();
		String[] lines = text.replace("\r\n", "\n").split("\n", -1);
		for (int i = 0; i < lines.length; i++) {
			if (i > 0) {
				inlines.add(Inline.lineBreak());
			}
			String line = lines[i];
			int position = 0;
			while (position < line.length()) {
				int best = -1;
				String match = null;
				for (String key : keys) {
					int found = line.indexOf(key, position);
					if (found >= 0 && (best < 0 || found < best)) {
						best = found;
						match = key;
					}
				}
				if (match == null) {
					linkifyInto(line.substring(position), 0, inlines);
					break;
				}
				if (best > position) {
					linkifyInto(line.substring(position, best), 0, inlines);
				}
				inlines.add(Inline.text(match, BADGE, badges.get(match)));
				position = best + match.length();
			}
		}
		List<Block> blocks = new ArrayList<>();
		blocks.add(new Paragraph(inlines));
		return blocks;
	}

	/** Plain-text paragraphs: every line kept, only links detected. */
	public static List<Block> parsePlain(String text) {
		List<Block> blocks = new ArrayList<>();
		if (text == null || text.isEmpty()) {
			return blocks;
		}
		List<Inline> inlines = new ArrayList<>();
		String[] lines = text.replace("\r\n", "\n").split("\n", -1);
		for (int i = 0; i < lines.length; i++) {
			if (i > 0) {
				inlines.add(Inline.lineBreak());
			}
			linkifyInto(lines[i], 0, inlines);
		}
		blocks.add(new Paragraph(inlines));
		return blocks;
	}

	private static List<Block> parseBlocks(List<String> lines) {
		List<Block> out = new ArrayList<>();
		int n = lines.size();
		int i = 0;
		while (i < n) {
			String line = lines.get(i);
			if (isBlank(line)) {
				i++;
				continue;
			}
			Fence fence = fenceStart(line);
			if (fence != null) {
				StringBuilder code = new StringBuilder();
				boolean closed = false;
				i++;
				while (i < n) {
					String codeLine = lines.get(i);
					if (isFenceClose(codeLine, fence)) {
						closed = true;
						i++;
						break;
					}
					code.append(removeIndent(codeLine, fence.indent)).append('\n');
					i++;
				}
				if (code.length() > 0 && code.charAt(code.length() - 1) == '\n') {
					code.setLength(code.length() - 1);
				}
				out.add(new CodeBlock(fence.info, code.toString(), closed));
				continue;
			}
			String trimmed = line.trim();
			int level = atxLevel(line);
			if (level > 0) {
				String content = trimmed.substring(level).trim();
				content = content.replaceAll("\\s+#+\\s*$", "");
				if (content.matches("#+")) {
					content = "";
				}
				out.add(new Heading(level, parseInline(content)));
				i++;
				continue;
			}
			if (isRule(line)) {
				out.add(new Rule());
				i++;
				continue;
			}
			if (indentOf(line) <= 3 && trimmed.startsWith(">")) {
				List<String> quoted = new ArrayList<>();
				while (i < n) {
					String quoteLine = lines.get(i);
					String quoteTrimmed = quoteLine.trim();
					if (indentOf(quoteLine) <= 3 && quoteTrimmed.startsWith(">")) {
						String rest = quoteTrimmed.substring(1);
						if (rest.startsWith(" ")) {
							rest = rest.substring(1);
						}
						quoted.add(rest);
						i++;
					} else if (!isBlank(quoteLine) && !quoted.isEmpty() && !isBlank(quoted.get(quoted.size() - 1))
							&& !startsBlock(lines, i)) {
						quoted.add(quoteLine.trim());
						i++;
					} else {
						break;
					}
				}
				out.add(new Quote(parseBlocks(quoted)));
				continue;
			}
			ListMarker marker = listMarker(line);
			if (marker != null) {
				i = parseList(lines, i, marker, out);
				continue;
			}
			if (isTableStart(lines, i)) {
				i = parseTable(lines, i, out);
				continue;
			}

			List<String> paragraph = new ArrayList<>();
			paragraph.add(line.trim());
			i++;
			int headingLevel = 0;
			while (i < n) {
				String next = lines.get(i);
				if (isBlank(next)) {
					break;
				}
				String nextTrimmed = next.trim();
				if (indentOf(next) <= 3 && nextTrimmed.matches("=+")) {
					headingLevel = 1;
					i++;
					break;
				}
				if (indentOf(next) <= 3 && nextTrimmed.matches("-+") && !nextTrimmed.isEmpty()) {
					headingLevel = 2;
					i++;
					break;
				}
				if (startsBlock(lines, i)) {
					break;
				}
				paragraph.add(nextTrimmed);
				i++;
			}
			String text = String.join("\n", paragraph);
			if (headingLevel > 0) {
				out.add(new Heading(headingLevel, parseInline(text)));
			} else {
				addParagraph(out, parseInline(text));
			}
		}
		return out;
	}

	/** Emits a paragraph, lifting images out into their own blocks so they render as media. */
	private static void addParagraph(List<Block> out, List<Inline> inlines) {
		List<Inline> text = new ArrayList<>();
		List<ImageBlock> images = new ArrayList<>();
		for (Inline inline : inlines) {
			if (inline.image) {
				images.add(new ImageBlock(inline.link, inline.text));
			} else {
				text.add(inline);
			}
		}
		while (!text.isEmpty() && (text.get(text.size() - 1).lineBreak || text.get(text.size() - 1).text.isBlank())) {
			text.remove(text.size() - 1);
		}
		while (!text.isEmpty() && (text.get(0).lineBreak || text.get(0).text.isBlank())) {
			text.remove(0);
		}
		if (!text.isEmpty()) {
			out.add(new Paragraph(text));
		}
		out.addAll(images);
	}

	private static int parseList(List<String> lines, int i, ListMarker first, List<Block> out) {
		ListBlock list = new ListBlock(first.ordered, first.number);
		int n = lines.size();
		while (i < n) {
			ListMarker marker = listMarker(lines.get(i));
			if (marker == null || marker.ordered != first.ordered || marker.indent > first.indent + 1) {
				break;
			}
			List<String> itemLines = new ArrayList<>();
			itemLines.add(marker.rest);
			int contentIndent = marker.contentIndent;
			i++;
			boolean previousBlank = false;
			while (i < n) {
				String line = lines.get(i);
				if (isBlank(line)) {
					itemLines.add("");
					previousBlank = true;
					i++;
					continue;
				}
				int indent = indentOf(line);
				if (indent >= contentIndent) {
					itemLines.add(removeIndent(line, contentIndent));
					previousBlank = false;
					i++;
					continue;
				}
				ListMarker nested = listMarker(line);
				if (nested != null && indent > marker.indent) {
					// Under-indented child list (e.g. two spaces under "1."): keep it nested.
					itemLines.add(removeIndent(line, indent));
					previousBlank = false;
					i++;
					continue;
				}
				if (nested != null) {
					break;
				}
				if (!previousBlank && !startsBlock(lines, i)) {
					itemLines.add(line.trim());
					i++;
					continue;
				}
				break;
			}
			while (!itemLines.isEmpty() && isBlank(itemLines.get(itemLines.size() - 1))) {
				itemLines.remove(itemLines.size() - 1);
			}
			Boolean task = null;
			if (!itemLines.isEmpty()) {
				String head = itemLines.get(0);
				if (head.length() >= 3 && head.charAt(0) == '[' && head.charAt(2) == ']'
						&& (head.length() == 3 || head.charAt(3) == ' ')) {
					char state = head.charAt(1);
					if (state == ' ' || state == 'x' || state == 'X') {
						task = state != ' ';
						itemLines.set(0, head.length() > 4 ? head.substring(4) : "");
					}
				}
			}
			list.items.add(new ListItem(task, parseBlocks(itemLines)));
		}
		out.add(list);
		return i;
	}

	private static int parseTable(List<String> lines, int i, List<Block> out) {
		List<String> headerCells = splitRow(lines.get(i));
		List<String> delimiter = splitRow(lines.get(i + 1));
		int columns = headerCells.size();
		int[] align = new int[columns];
		for (int c = 0; c < columns; c++) {
			String cell = c < delimiter.size() ? delimiter.get(c).trim() : "";
			boolean left = cell.startsWith(":");
			boolean right = cell.endsWith(":");
			align[c] = left && right ? Table.CENTER : right ? Table.RIGHT : Table.LEFT;
		}
		List<List<Inline>> header = new ArrayList<>();
		for (String cell : headerCells) {
			header.add(parseInline(cell.trim()));
		}
		List<List<List<Inline>>> rows = new ArrayList<>();
		i += 2;
		while (i < lines.size()) {
			String line = lines.get(i);
			if (isBlank(line) || line.indexOf('|') < 0) {
				break;
			}
			List<String> cells = splitRow(line);
			List<List<Inline>> row = new ArrayList<>();
			for (int c = 0; c < columns; c++) {
				row.add(c < cells.size() ? parseInline(cells.get(c).trim()) : new ArrayList<>());
			}
			rows.add(row);
			i++;
		}
		out.add(new Table(header, align, rows));
		return i;
	}

	private static boolean isTableStart(List<String> lines, int i) {
		if (i + 1 >= lines.size()) {
			return false;
		}
		String header = lines.get(i);
		String delimiter = lines.get(i + 1);
		if (header.indexOf('|') < 0 || !isDelimiterRow(delimiter)) {
			return false;
		}
		return splitRow(header).size() == splitRow(delimiter).size();
	}

	private static boolean isDelimiterRow(String line) {
		String trimmed = line.trim();
		if (trimmed.isEmpty() || (trimmed.indexOf('|') < 0 && !trimmed.matches(":?-+:?"))) {
			return false;
		}
		List<String> cells = splitRow(trimmed);
		if (cells.isEmpty()) {
			return false;
		}
		for (String cell : cells) {
			if (!cell.trim().matches(":?-+:?")) {
				return false;
			}
		}
		return true;
	}

	private static List<String> splitRow(String line) {
		String trimmed = line.trim();
		if (trimmed.startsWith("|")) {
			trimmed = trimmed.substring(1);
		}
		if (trimmed.endsWith("|") && !trimmed.endsWith("\\|")) {
			trimmed = trimmed.substring(0, trimmed.length() - 1);
		}
		List<String> cells = new ArrayList<>();
		StringBuilder cell = new StringBuilder();
		boolean inCode = false;
		for (int i = 0; i < trimmed.length(); i++) {
			char c = trimmed.charAt(i);
			if (c == '\\' && i + 1 < trimmed.length() && trimmed.charAt(i + 1) == '|') {
				cell.append('|');
				i++;
			} else if (c == '`') {
				inCode = !inCode;
				cell.append(c);
			} else if (c == '|' && !inCode) {
				cells.add(cell.toString());
				cell.setLength(0);
			} else {
				cell.append(c);
			}
		}
		cells.add(cell.toString());
		return cells;
	}

	/** True if the line at {@code i} would interrupt a paragraph. */
	private static boolean startsBlock(List<String> lines, int i) {
		String line = lines.get(i);
		if (fenceStart(line) != null || atxLevel(line) > 0 || isRule(line)) {
			return true;
		}
		String trimmed = line.trim();
		if (indentOf(line) <= 3 && trimmed.startsWith(">")) {
			return true;
		}
		ListMarker marker = listMarker(line);
		if (marker != null && !marker.rest.isBlank() && (!marker.ordered || marker.number == 1)) {
			return true;
		}
		return isTableStart(lines, i);
	}

	private static final class Fence {
		final char marker;
		final int length;
		final int indent;
		final String info;

		Fence(char marker, int length, int indent, String info) {
			this.marker = marker;
			this.length = length;
			this.indent = indent;
			this.info = info;
		}
	}

	private static Fence fenceStart(String line) {
		int indent = indentOf(line);
		if (indent > 3 || indent >= line.length()) {
			return null;
		}
		char c = line.charAt(indent);
		if (c != '`' && c != '~') {
			return null;
		}
		int run = 0;
		while (indent + run < line.length() && line.charAt(indent + run) == c) {
			run++;
		}
		if (run < 3) {
			return null;
		}
		String info = line.substring(indent + run).trim();
		if (c == '`' && info.indexOf('`') >= 0) {
			return null;
		}
		int space = info.indexOf(' ');
		String language = space >= 0 ? info.substring(0, space) : info;
		return new Fence(c, run, indent, language);
	}

	private static boolean isFenceClose(String line, Fence fence) {
		int indent = indentOf(line);
		if (indent > 3) {
			return false;
		}
		int run = 0;
		while (indent + run < line.length() && line.charAt(indent + run) == fence.marker) {
			run++;
		}
		return run >= fence.length && line.substring(indent + run).isBlank();
	}

	private static int atxLevel(String line) {
		int indent = indentOf(line);
		if (indent > 3) {
			return 0;
		}
		int level = 0;
		while (indent + level < line.length() && line.charAt(indent + level) == '#') {
			level++;
		}
		if (level == 0 || level > 6) {
			return 0;
		}
		int after = indent + level;
		return after == line.length() || line.charAt(after) == ' ' ? level : 0;
	}

	private static boolean isRule(String line) {
		if (indentOf(line) > 3) {
			return false;
		}
		String trimmed = line.trim();
		if (trimmed.length() < 3) {
			return false;
		}
		char c = trimmed.charAt(0);
		if (c != '-' && c != '*' && c != '_') {
			return false;
		}
		int count = 0;
		for (int i = 0; i < trimmed.length(); i++) {
			char ch = trimmed.charAt(i);
			if (ch == c) {
				count++;
			} else if (ch != ' ') {
				return false;
			}
		}
		return count >= 3;
	}

	private static final class ListMarker {
		final boolean ordered;
		final int number;
		final int indent;
		final int contentIndent;
		final String rest;

		ListMarker(boolean ordered, int number, int indent, int contentIndent, String rest) {
			this.ordered = ordered;
			this.number = number;
			this.indent = indent;
			this.contentIndent = contentIndent;
			this.rest = rest;
		}
	}

	private static ListMarker listMarker(String line) {
		if (isRule(line)) {
			return null;
		}
		int indent = indentOf(line);
		if (indent >= line.length()) {
			return null;
		}
		int pos = indent;
		char c = line.charAt(pos);
		boolean ordered = false;
		int number = 0;
		if (c == '-' || c == '*' || c == '+') {
			pos++;
		} else if (Character.isDigit(c)) {
			int digits = 0;
			while (pos < line.length() && Character.isDigit(line.charAt(pos)) && digits < 9) {
				pos++;
				digits++;
			}
			if (pos >= line.length() || (line.charAt(pos) != '.' && line.charAt(pos) != ')')) {
				return null;
			}
			try {
				number = Integer.parseInt(line.substring(indent, pos));
			} catch (NumberFormatException e) {
				return null;
			}
			pos++;
			ordered = true;
		} else {
			return null;
		}
		if (pos < line.length() && line.charAt(pos) != ' ') {
			return null;
		}
		int spaces = 0;
		while (pos + spaces < line.length() && line.charAt(pos + spaces) == ' ') {
			spaces++;
		}
		String rest = line.substring(Math.min(line.length(), pos + spaces));
		int contentIndent;
		if (rest.isEmpty()) {
			contentIndent = pos + 1;
		} else if (spaces > 4) {
			contentIndent = pos + 1;
			rest = line.substring(pos + 1);
		} else {
			contentIndent = pos + spaces;
		}
		return new ListMarker(ordered, number, indent, contentIndent, rest);
	}

	private static boolean isBlank(String line) {
		return line == null || line.isBlank();
	}

	private static int indentOf(String line) {
		int i = 0;
		while (i < line.length() && line.charAt(i) == ' ') {
			i++;
		}
		return i;
	}

	private static String removeIndent(String line, int amount) {
		int i = 0;
		while (i < amount && i < line.length() && line.charAt(i) == ' ') {
			i++;
		}
		return line.substring(i);
	}

	// ------------------------------------------------------------------ inlines

	public static List<Inline> parseInline(String text) {
		List<Inline> out = new ArrayList<>();
		if (text != null && !text.isEmpty()) {
			parseRange(text, 0, null, out);
		}
		return merge(out);
	}

	private static List<Inline> merge(List<Inline> inlines) {
		List<Inline> merged = new ArrayList<>(inlines.size());
		for (Inline inline : inlines) {
			if (!merged.isEmpty()) {
				Inline last = merged.get(merged.size() - 1);
				if (!last.lineBreak && !last.image && !inline.lineBreak && !inline.image && last.style == inline.style
						&& (last.style & CODE) == 0 && equalsNullable(last.link, inline.link)) {
					merged.set(merged.size() - 1, Inline.text(last.text + inline.text, last.style, last.link));
					continue;
				}
			}
			if (!inline.lineBreak && !inline.image && inline.text.isEmpty()) {
				continue;
			}
			merged.add(inline);
		}
		return merged;
	}

	private static boolean equalsNullable(String a, String b) {
		return a == null ? b == null : a.equals(b);
	}

	private static void parseRange(String s, int style, String link, List<Inline> out) {
		StringBuilder buffer = new StringBuilder();
		int length = s.length();
		int i = 0;
		while (i < length) {
			char c = s.charAt(i);
			if (c == '\\' && i + 1 < length && isPunctuation(s.charAt(i + 1))) {
				buffer.append(s.charAt(i + 1));
				i += 2;
				continue;
			}
			if (c == '\\' && i + 1 < length && s.charAt(i + 1) == '\n') {
				flush(buffer, style, link, out);
				out.add(Inline.lineBreak());
				i += 2;
				continue;
			}
			if (c == '\n') {
				flush(buffer, style, link, out);
				out.add(Inline.lineBreak());
				i++;
				continue;
			}
			if (c == '`') {
				int run = runLength(s, i, '`');
				int close = findCodeClose(s, i + run, run);
				if (close >= 0) {
					flush(buffer, style, link, out);
					String code = s.substring(i + run, close).replace('\n', ' ');
					if (code.length() >= 2 && code.startsWith(" ") && code.endsWith(" ") && !code.isBlank()) {
						code = code.substring(1, code.length() - 1);
					}
					out.add(Inline.text(code, style | CODE, link));
					i = close + run;
				} else {
					buffer.append(s, i, i + run);
					i += run;
				}
				continue;
			}
			if (c == '!' && i + 1 < length && s.charAt(i + 1) == '[') {
				int[] parsed = parseLink(s, i + 1);
				if (parsed != null) {
					flush(buffer, style, link, out);
					String alt = s.substring(i + 2, parsed[0]);
					out.add(Inline.image(alt, linkDestination(s, parsed)));
					i = parsed[3];
					continue;
				}
			}
			if (c == '[' && link == null) {
				int[] parsed = parseLink(s, i);
				if (parsed != null) {
					flush(buffer, style, link, out);
					String label = s.substring(i + 1, parsed[0]);
					String destination = linkDestination(s, parsed);
					if (label.isEmpty()) {
						label = destination;
					}
					parseRange(label, style, destination, out);
					i = parsed[3];
					continue;
				}
			}
			if (c == '<') {
				int close = s.indexOf('>', i + 1);
				if (close > i) {
					String inner = s.substring(i + 1, close);
					String lower = inner.toLowerCase();
					if (lower.equals("br") || lower.equals("br/") || lower.equals("br /")) {
						flush(buffer, style, link, out);
						out.add(Inline.lineBreak());
						i = close + 1;
						continue;
					}
					if (link == null && inner.indexOf(' ') < 0 && (lower.startsWith("http://")
							|| lower.startsWith("https://") || lower.startsWith("mailto:") || lower.startsWith("file:"))) {
						flush(buffer, style, link, out);
						out.add(Inline.text(inner, style, inner));
						i = close + 1;
						continue;
					}
				}
			}
			if (c == '*' || c == '_' || c == '~') {
				int run = runLength(s, i, c);
				int consumed = tryEmphasis(s, i, c, run, style, link, out, buffer);
				if (consumed > 0) {
					i += consumed;
				} else {
					buffer.append(s, i, i + run);
					i += run;
				}
				continue;
			}
			if (link == null && (c == 'h' || c == 'w' || c == 'H' || c == 'W')
					&& (i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1)))) {
				int end = bareUrlEnd(s, i);
				if (end > i) {
					flush(buffer, style, link, out);
					String url = s.substring(i, end);
					String href = url.regionMatches(true, 0, "www.", 0, 4) ? "https://" + url : url;
					out.add(Inline.text(url, style, href));
					i = end;
					continue;
				}
			}
			buffer.append(c);
			i++;
		}
		flush(buffer, style, link, out);
	}

	/**
	 * Attempts to open an emphasis span at {@code i}; returns characters consumed (0 when
	 * the delimiter run is literal text).
	 */
	private static int tryEmphasis(String s, int i, char c, int run, int style, String link, List<Inline> out,
			StringBuilder buffer) {
		int delimiterLength;
		int flag;
		if (c == '~') {
			if (run < 2) {
				return 0;
			}
			delimiterLength = 2;
			flag = STRIKE;
		} else if (run >= 3) {
			delimiterLength = 3;
			flag = BOLD | ITALIC;
		} else if (run == 2) {
			delimiterLength = 2;
			flag = BOLD;
		} else {
			delimiterLength = 1;
			flag = ITALIC;
		}
		int open = i + delimiterLength;
		if (open >= s.length() || Character.isWhitespace(s.charAt(open))) {
			return 0;
		}
		if (c == '_' && i > 0 && Character.isLetterOrDigit(s.charAt(i - 1))) {
			return 0;
		}
		int close = findEmphasisClose(s, open, c, delimiterLength);
		if (close < 0 && delimiterLength == 3) {
			// "***a**" and friends: fall back to bold.
			delimiterLength = 2;
			flag = BOLD;
			open = i + 2;
			close = findEmphasisClose(s, open, c, 2);
		}
		if (close < 0) {
			return 0;
		}
		flush(buffer, style, link, out);
		parseRange(s.substring(open, close), style | flag, link, out);
		return close + delimiterLength - i;
	}

	private static int findEmphasisClose(String s, int from, char c, int delimiterLength) {
		int i = from;
		while (i < s.length()) {
			char ch = s.charAt(i);
			if (ch == '\\') {
				i += 2;
				continue;
			}
			if (ch == '`') {
				int run = runLength(s, i, '`');
				int close = findCodeClose(s, i + run, run);
				i = close >= 0 ? close + run : i + run;
				continue;
			}
			if (ch == c) {
				int run = runLength(s, i, c);
				boolean precededBySpace = Character.isWhitespace(s.charAt(i - 1));
				int after = i + run;
				boolean followedByWord = c == '_' && after < s.length() && Character.isLetterOrDigit(s.charAt(after));
				boolean matches = c == '*' && delimiterLength == 1 ? run == 1 || run >= 3 : run >= delimiterLength;
				if (matches && !precededBySpace && !followedByWord && i > from) {
					return i + run - delimiterLength;
				}
				i += run;
				continue;
			}
			i++;
		}
		return -1;
	}

	/**
	 * Parses {@code [label](destination "title")} starting at the bracket. Returns
	 * {labelEnd, destinationStart, destinationEnd, end} or {@code null}.
	 */
	private static int[] parseLink(String s, int open) {
		int depth = 0;
		int i = open;
		int labelEnd = -1;
		while (i < s.length()) {
			char c = s.charAt(i);
			if (c == '\\') {
				i += 2;
				continue;
			}
			if (c == '`') {
				int run = runLength(s, i, '`');
				int close = findCodeClose(s, i + run, run);
				i = close >= 0 ? close + run : i + run;
				continue;
			}
			if (c == '[') {
				depth++;
			} else if (c == ']') {
				depth--;
				if (depth == 0) {
					labelEnd = i;
					break;
				}
			} else if (c == '\n' && i + 1 < s.length() && s.charAt(i + 1) == '\n') {
				return null;
			}
			i++;
		}
		if (labelEnd < 0 || labelEnd + 1 >= s.length() || s.charAt(labelEnd + 1) != '(') {
			return null;
		}
		int p = labelEnd + 2;
		while (p < s.length() && s.charAt(p) == ' ') {
			p++;
		}
		int destinationStart;
		int destinationEnd;
		if (p < s.length() && s.charAt(p) == '<') {
			int close = s.indexOf('>', p + 1);
			if (close < 0) {
				return null;
			}
			destinationStart = p + 1;
			destinationEnd = close;
			p = close + 1;
		} else {
			destinationStart = p;
			int parens = 0;
			while (p < s.length()) {
				char c = s.charAt(p);
				if (c == '\\') {
					p += 2;
					continue;
				}
				if (Character.isWhitespace(c)) {
					break;
				}
				if (c == '(') {
					parens++;
				} else if (c == ')') {
					if (parens == 0) {
						break;
					}
					parens--;
				}
				p++;
			}
			destinationEnd = Math.min(p, s.length());
		}
		while (p < s.length() && s.charAt(p) == ' ') {
			p++;
		}
		if (p < s.length() && (s.charAt(p) == '"' || s.charAt(p) == '\'')) {
			char quote = s.charAt(p);
			int close = s.indexOf(quote, p + 1);
			if (close < 0) {
				return null;
			}
			p = close + 1;
			while (p < s.length() && s.charAt(p) == ' ') {
				p++;
			}
		}
		if (p >= s.length() || s.charAt(p) != ')') {
			return null;
		}
		return new int[] { labelEnd, destinationStart, destinationEnd, p + 1 };
	}

	private static String linkDestination(String s, int[] parsed) {
		return s.substring(parsed[1], parsed[2]).replace("\\", "").trim();
	}

	private static int findCodeClose(String s, int from, int run) {
		int i = from;
		while (i < s.length()) {
			if (s.charAt(i) == '`') {
				int length = runLength(s, i, '`');
				if (length == run) {
					return i;
				}
				i += length;
			} else {
				i++;
			}
		}
		return -1;
	}

	/** End index of a bare URL starting at {@code i}, or {@code i} when there is none. */
	static int bareUrlEnd(String s, int i) {
		boolean scheme = s.regionMatches(true, i, "https://", 0, 8) || s.regionMatches(true, i, "http://", 0, 7);
		boolean www = !scheme && s.regionMatches(true, i, "www.", 0, 4);
		if (!scheme && !www) {
			return i;
		}
		int end = i;
		while (end < s.length()) {
			char c = s.charAt(end);
			if (Character.isWhitespace(c) || c == '<' || c == '>' || c == '"' || c == '`') {
				break;
			}
			end++;
		}
		while (end > i) {
			char last = s.charAt(end - 1);
			if (".,;:!?*_~'".indexOf(last) >= 0) {
				end--;
			} else if (last == ')') {
				int open = 0;
				int close = 0;
				for (int k = i; k < end; k++) {
					if (s.charAt(k) == '(') {
						open++;
					} else if (s.charAt(k) == ')') {
						close++;
					}
				}
				if (close > open) {
					end--;
				} else {
					break;
				}
			} else {
				break;
			}
		}
		int minimum = scheme ? (s.regionMatches(true, i, "https://", 0, 8) ? 9 : 8) : 6;
		return end - i >= minimum ? end : i;
	}

	private static void linkifyInto(String text, int style, List<Inline> out) {
		StringBuilder buffer = new StringBuilder();
		int i = 0;
		while (i < text.length()) {
			char c = text.charAt(i);
			if ((c == 'h' || c == 'w' || c == 'H' || c == 'W') && (i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1)))) {
				int end = bareUrlEnd(text, i);
				if (end > i) {
					flush(buffer, style, null, out);
					String url = text.substring(i, end);
					String href = url.regionMatches(true, 0, "www.", 0, 4) ? "https://" + url : url;
					out.add(Inline.text(url, style, href));
					i = end;
					continue;
				}
			}
			buffer.append(c);
			i++;
		}
		flush(buffer, style, null, out);
	}

	private static void flush(StringBuilder buffer, int style, String link, List<Inline> out) {
		if (buffer.length() > 0) {
			out.add(Inline.text(buffer.toString(), style, link));
			buffer.setLength(0);
		}
	}

	private static int runLength(String s, int i, char c) {
		int run = 0;
		while (i + run < s.length() && s.charAt(i + run) == c) {
			run++;
		}
		return run;
	}

	private static boolean isPunctuation(char c) {
		return "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~".indexOf(c) >= 0;
	}

	/** Concatenated text of inlines (used for tables, titles and copy). */
	public static String plainText(List<Inline> inlines) {
		StringBuilder sb = new StringBuilder();
		for (Inline inline : inlines) {
			sb.append(inline.lineBreak ? "\n" : inline.text);
		}
		return sb.toString();
	}
}
