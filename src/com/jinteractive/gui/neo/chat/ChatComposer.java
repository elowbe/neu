package com.jinteractive.gui.neo.chat;

import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.List;

/**
 * Text-editing model for the chat composer: caret and selection, word-wise navigation,
 * soft wrapping, vertical caret movement and coalesced undo/redo.
 *
 * File references are stored inline as tokens: a path wrapped in {@link #TOKEN_START} and
 * {@link #TOKEN_END}. Tokens behave as single characters for caret movement, deletion and
 * wrapping, and are measured with the {@link TokenMeasurer} so they can be drawn as badges.
 */
public final class ChatComposer {
	public static final int MAX_LENGTH = 200_000;
	public static final char TOKEN_START = '\uE000';
	public static final char TOKEN_END = '\uE001';

	/** Width of a rendered token badge for a path. */
	@FunctionalInterface
	public interface TokenMeasurer {
		float width(String path);
	}

	private TokenMeasurer tokenMeasurer = path -> 0f;

	private final StringBuilder text = new StringBuilder();
	private int caret;
	private int anchor;
	private float preferredX = -1;

	private final List<Snapshot> undo = new ArrayList<>();
	private final List<Snapshot> redo = new ArrayList<>();
	private long lastEditTime;
	private int lastEditKind = -1;

	private List<int[]> lines = new ArrayList<>();
	private FontMetrics metrics;
	private int wrapWidth = -1;
	private String wrappedText;

	private static final int EDIT_TYPE = 1;
	private static final int EDIT_DELETE = 2;
	private static final int EDIT_OTHER = 3;

	private static final class Snapshot {
		final String text;
		final int caret;
		final int anchor;

		Snapshot(String text, int caret, int anchor) {
			this.text = text;
			this.caret = caret;
			this.anchor = anchor;
		}
	}

	/** Raw text including token markers (round-trips through {@link #setText}). */
	public String getText() {
		return text.toString();
	}

	/** Text with token markers removed (tokens become their paths). */
	public String getExportText() {
		return stripTokens(text.toString());
	}

	public static String stripTokens(String value) {
		return value.replace(String.valueOf(TOKEN_START), "").replace(String.valueOf(TOKEN_END), "");
	}

	/** Wraps a path as a token string. */
	public static String token(String path) {
		return TOKEN_START + path + TOKEN_END;
	}

	public void setTokenMeasurer(TokenMeasurer measurer) {
		this.tokenMeasurer = measurer != null ? measurer : path -> 0f;
		wrappedText = null;
	}

	/** Paths of all tokens, in order (may contain duplicates). */
	public List<String> getTokens() {
		List<String> tokens = new ArrayList<>();
		int i = 0;
		while (i < text.length()) {
			if (text.charAt(i) == TOKEN_START) {
				int end = text.indexOf(String.valueOf(TOKEN_END), i + 1);
				if (end < 0) {
					break;
				}
				tokens.add(text.substring(i + 1, end));
				i = end + 1;
			} else {
				i++;
			}
		}
		return tokens;
	}

	/** Inserts a file token at the caret, spaced from surrounding text. */
	public void insertToken(String path) {
		if (path == null || path.isEmpty()) {
			return;
		}
		pushUndo(EDIT_OTHER, true);
		deleteSelectionInternal();
		StringBuilder insertion = new StringBuilder();
		if (caret > 0 && !Character.isWhitespace(text.charAt(caret - 1))) {
			insertion.append(' ');
		}
		insertion.append(token(path));
		if (caret >= text.length() || !Character.isWhitespace(text.charAt(caret))) {
			insertion.append(' ');
		}
		text.insert(caret, insertion);
		caret += insertion.length();
		anchor = caret;
		preferredX = -1;
	}

	/** Replaces {@code [start, end)} with tokens for {@code paths}. */
	public void replaceWithTokens(int start, int end, List<String> paths) {
		int a = Math.max(0, Math.min(start, text.length()));
		int b = Math.max(a, Math.min(end, text.length()));
		pushUndo(EDIT_OTHER, true);
		StringBuilder insertion = new StringBuilder();
		for (String path : paths) {
			if (insertion.length() > 0) {
				insertion.append(' ');
			}
			insertion.append(token(path));
		}
		boolean needsSpace = b >= text.length() || !Character.isWhitespace(text.charAt(b));
		if (needsSpace) {
			insertion.append(' ');
		}
		text.replace(a, b, insertion.toString());
		caret = anchor = a + insertion.length();
		preferredX = -1;
	}

	/** Removes every token for {@code path} (and one adjacent space). Returns true if any were removed. */
	public boolean removeToken(String path) {
		String target = token(path);
		int index = text.indexOf(target);
		if (index < 0) {
			return false;
		}
		pushUndo(EDIT_OTHER, true);
		while (index >= 0) {
			int end = index + target.length();
			if (end < text.length() && text.charAt(end) == ' ') {
				end++;
			} else if (index > 0 && text.charAt(index - 1) == ' ') {
				index--;
			}
			text.delete(index, end);
			if (caret > index) {
				caret = Math.max(index, caret - (end - index));
			}
			index = text.indexOf(target);
		}
		caret = Math.min(caret, text.length());
		anchor = caret;
		preferredX = -1;
		return true;
	}

	/** Token span {start, end} (end exclusive, markers included) strictly containing index, or null. */
	public int[] tokenSpanAround(int index) {
		if (index <= 0 || index >= text.length()) {
			return null;
		}
		for (int i = index - 1; i >= 0; i--) {
			char c = text.charAt(i);
			if (c == TOKEN_END) {
				return null;
			}
			if (c == TOKEN_START) {
				int end = text.indexOf(String.valueOf(TOKEN_END), i + 1);
				return end >= index ? new int[] { i, end + 1 } : null;
			}
		}
		return null;
	}

	/** Moves an index that falls inside a token to one of its edges. */
	private int snap(int index, int direction) {
		int[] span = tokenSpanAround(index);
		if (span == null) {
			return index;
		}
		if (direction < 0) {
			return span[0];
		}
		if (direction > 0) {
			return span[1];
		}
		return index - span[0] <= span[1] - index ? span[0] : span[1];
	}

	public int length() {
		return text.length();
	}

	public boolean isEmpty() {
		return text.length() == 0;
	}

	public boolean isBlank() {
		return getExportText().isBlank();
	}

	public int getCaret() {
		return caret;
	}

	public int getSelectionStart() {
		return Math.min(caret, anchor);
	}

	public int getSelectionEnd() {
		return Math.max(caret, anchor);
	}

	public boolean hasSelection() {
		return caret != anchor;
	}

	public String getSelectedText() {
		return hasSelection() ? stripTokens(text.substring(getSelectionStart(), getSelectionEnd())) : "";
	}

	public void setText(String value) {
		pushUndo(EDIT_OTHER, true);
		text.setLength(0);
		if (value != null) {
			text.append(value.length() > MAX_LENGTH ? value.substring(0, MAX_LENGTH) : value);
		}
		caret = anchor = text.length();
		preferredX = -1;
	}

	/** Replaces the text without recording undo history (used when switching sessions). */
	public void resetText(String value) {
		text.setLength(0);
		if (value != null) {
			text.append(value);
		}
		caret = anchor = text.length();
		undo.clear();
		redo.clear();
		lastEditKind = -1;
		preferredX = -1;
	}

	public void clear() {
		resetText("");
	}

	public void insert(String value) {
		if (value == null || value.isEmpty()) {
			return;
		}
		String normalized = value.replace("\r\n", "\n").replace('\r', '\n');
		pushUndo(normalized.length() == 1 && !Character.isWhitespace(normalized.charAt(0)) ? EDIT_TYPE : EDIT_OTHER,
				normalized.length() > 1);
		deleteSelectionInternal();
		int room = MAX_LENGTH - text.length();
		if (room <= 0) {
			return;
		}
		if (normalized.length() > room) {
			normalized = normalized.substring(0, room);
		}
		text.insert(caret, normalized);
		caret += normalized.length();
		anchor = caret;
		preferredX = -1;
	}

	public void backspace(boolean word, boolean line) {
		if (hasSelection()) {
			pushUndo(EDIT_DELETE, false);
			deleteSelectionInternal();
			return;
		}
		if (caret == 0) {
			return;
		}
		pushUndo(EDIT_DELETE, false);
		int start = line ? lineStart(caret) : word ? previousWordBoundary(caret) : previousUnit(caret);
		if (start == caret && caret > 0) {
			start = previousUnit(caret);
		}
		start = snap(start, -1);
		text.delete(start, caret);
		caret = anchor = start;
		preferredX = -1;
	}

	public void deleteForward(boolean word) {
		if (hasSelection()) {
			pushUndo(EDIT_DELETE, false);
			deleteSelectionInternal();
			return;
		}
		if (caret >= text.length()) {
			return;
		}
		pushUndo(EDIT_DELETE, false);
		int end = snap(word ? nextWordBoundary(caret) : nextUnit(caret), 1);
		text.delete(caret, end);
		anchor = caret;
		preferredX = -1;
	}

	public String cut() {
		String selected = getSelectedText();
		if (!selected.isEmpty()) {
			pushUndo(EDIT_OTHER, true);
			deleteSelectionInternal();
		}
		return selected;
	}

	private void deleteSelectionInternal() {
		if (!hasSelection()) {
			return;
		}
		int start = snap(getSelectionStart(), -1);
		int end = snap(getSelectionEnd(), 1);
		text.delete(start, end);
		caret = anchor = start;
	}

	public void selectAll() {
		anchor = 0;
		caret = text.length();
	}

	public void collapseSelection() {
		anchor = caret;
	}

	public void moveHorizontal(int direction, boolean word, boolean select) {
		if (!select && hasSelection()) {
			caret = direction < 0 ? getSelectionStart() : getSelectionEnd();
			anchor = caret;
			preferredX = -1;
			return;
		}
		if (direction < 0) {
			caret = snap(word ? previousWordBoundary(caret) : previousUnit(caret), -1);
		} else {
			caret = snap(word ? nextWordBoundary(caret) : nextUnit(caret), 1);
		}
		if (!select) {
			anchor = caret;
		}
		preferredX = -1;
	}

	/** Home/End on the current visual line (or the whole text with {@code document}). */
	public void moveToLineEdge(boolean end, boolean document, boolean select) {
		if (document) {
			caret = end ? text.length() : 0;
		} else {
			int line = lineIndexOf(caret);
			if (line >= 0 && line < lines.size()) {
				int[] range = lines.get(line);
				caret = end ? visualLineEnd(range) : range[0];
			} else {
				caret = end ? lineEnd(caret) : lineStart(caret);
			}
		}
		if (!select) {
			anchor = caret;
		}
		preferredX = -1;
	}

	/** Moves the caret to the previous/next visual line; returns false at the edges. */
	public boolean moveVertical(int direction, boolean select) {
		if (metrics == null || lines.isEmpty()) {
			return false;
		}
		int line = lineIndexOf(caret);
		int target = line + direction;
		if (target < 0 || target >= lines.size()) {
			return false;
		}
		if (preferredX < 0) {
			preferredX = caretX();
		}
		caret = snap(indexAtX(lines.get(target), preferredX), 0);
		if (!select) {
			anchor = caret;
		}
		return true;
	}

	public void setCaret(int index, boolean select) {
		caret = snap(Math.max(0, Math.min(index, text.length())), 0);
		if (!select) {
			anchor = caret;
		}
		preferredX = -1;
	}

	public void select(int start, int end) {
		anchor = Math.max(0, Math.min(start, text.length()));
		caret = Math.max(0, Math.min(end, text.length()));
		if (anchor <= caret) {
			anchor = snap(anchor, -1);
			caret = snap(caret, 1);
		} else {
			anchor = snap(anchor, 1);
			caret = snap(caret, -1);
		}
	}

	public void selectWordAt(int index) {
		int[] span = tokenSpanAround(index);
		if (span == null && index < text.length() && text.charAt(index) == TOKEN_START) {
			span = new int[] { index, text.indexOf(String.valueOf(TOKEN_END), index) + 1 };
		}
		if (span != null && span[1] > span[0]) {
			select(span[0], span[1]);
			return;
		}
		int i = Math.max(0, Math.min(index, text.length()));
		int start = i;
		int end = i;
		while (start > 0 && isWordChar(text.charAt(start - 1))) {
			start--;
		}
		while (end < text.length() && isWordChar(text.charAt(end))) {
			end++;
		}
		if (start == end && end < text.length()) {
			end++;
		}
		select(start, end);
	}

	public void selectLineAt(int index) {
		select(lineStart(index), lineEnd(index));
	}

	public boolean undo() {
		if (undo.isEmpty()) {
			return false;
		}
		redo.add(new Snapshot(text.toString(), caret, anchor));
		restore(undo.remove(undo.size() - 1));
		lastEditKind = -1;
		return true;
	}

	public boolean redo() {
		if (redo.isEmpty()) {
			return false;
		}
		undo.add(new Snapshot(text.toString(), caret, anchor));
		restore(redo.remove(redo.size() - 1));
		lastEditKind = -1;
		return true;
	}

	private void restore(Snapshot snapshot) {
		text.setLength(0);
		text.append(snapshot.text);
		caret = Math.min(snapshot.caret, text.length());
		anchor = Math.min(snapshot.anchor, text.length());
		preferredX = -1;
	}

	private void pushUndo(int kind, boolean force) {
		long now = System.currentTimeMillis();
		if (force || kind != lastEditKind || now - lastEditTime > 800) {
			undo.add(new Snapshot(text.toString(), caret, anchor));
			if (undo.size() > 300) {
				undo.remove(0);
			}
		}
		redo.clear();
		lastEditKind = kind;
		lastEditTime = now;
	}

	// ------------------------------------------------------------------ layout

	/** Recomputes soft-wrapped visual lines; each entry is {start, end} with end exclusive. */
	public List<int[]> layout(FontMetrics fm, int width) {
		String current = text.toString();
		if (fm == metrics && width == wrapWidth && current.equals(wrappedText)) {
			return lines;
		}
		metrics = fm;
		wrapWidth = width;
		wrappedText = current;
		List<int[]> result = new ArrayList<>();
		int paragraphStart = 0;
		for (int i = 0; i <= current.length(); i++) {
			if (i == current.length() || current.charAt(i) == '\n') {
				wrapParagraph(current, paragraphStart, i, fm, width, result);
				paragraphStart = i + 1;
			}
		}
		if (result.isEmpty()) {
			result.add(new int[] { 0, 0 });
		}
		lines = result;
		return lines;
	}

	private void wrapParagraph(String s, int start, int end, FontMetrics fm, int width, List<int[]> out) {
		if (start == end) {
			out.add(new int[] { start, end });
			return;
		}
		int lineStart = start;
		while (lineStart < end) {
			int lineEnd = lineStart;
			int lastBreak = -1;
			float used = 0;
			while (lineEnd < end) {
				char c = s.charAt(lineEnd);
				int next = unitEnd(s, lineEnd, end);
				float advance = unitWidth(s, lineEnd, next, fm);
				if (used + advance > width && lineEnd > lineStart && !Character.isWhitespace(c)) {
					break;
				}
				used += advance;
				lineEnd = next;
				if (Character.isWhitespace(c)) {
					lastBreak = lineEnd;
				}
			}
			if (lineEnd < end && lastBreak > lineStart) {
				lineEnd = lastBreak;
			}
			out.add(new int[] { lineStart, lineEnd });
			lineStart = lineEnd;
		}
	}

	/** End of the unit (character or whole token) starting at {@code i}. */
	private static int unitEnd(CharSequence s, int i, int limit) {
		if (s.charAt(i) == TOKEN_START) {
			for (int j = i + 1; j < limit; j++) {
				if (s.charAt(j) == TOKEN_END) {
					return j + 1;
				}
			}
			return limit;
		}
		if (Character.isHighSurrogate(s.charAt(i)) && i + 1 < limit) {
			return i + 2;
		}
		return i + 1;
	}

	private float unitWidth(CharSequence s, int start, int end, FontMetrics fm) {
		if (s.charAt(start) == TOKEN_START) {
			int pathEnd = end > start + 1 && s.charAt(end - 1) == TOKEN_END ? end - 1 : end;
			return tokenMeasurer.width(s.subSequence(start + 1, pathEnd).toString());
		}
		if (s.charAt(start) == TOKEN_END) {
			return 0;
		}
		return fm.stringWidth(s.subSequence(start, end).toString());
	}

	/** Rendered width of {@code [start, end)}, tokens measured as badges. */
	public float measure(int start, int end) {
		if (metrics == null) {
			return 0;
		}
		float width = 0;
		int i = Math.max(0, start);
		int limit = Math.min(end, text.length());
		while (i < limit) {
			int next = unitEnd(text, i, text.length());
			width += unitWidth(text, i, next, metrics);
			i = next;
		}
		return width;
	}

	public List<int[]> getLines() {
		return lines;
	}

	public int lineIndexOf(int index) {
		int result = 0;
		for (int i = 0; i < lines.size(); i++) {
			if (lines.get(i)[0] <= index) {
				result = i;
			} else {
				break;
			}
		}
		return result;
	}

	public float caretX() {
		if (metrics == null || lines.isEmpty()) {
			return 0;
		}
		int line = lineIndexOf(caret);
		int[] range = lines.get(line);
		return measure(range[0], Math.min(caret, text.length()));
	}

	public int caretLine() {
		return lineIndexOf(caret);
	}

	public float xOf(int index) {
		if (metrics == null || lines.isEmpty()) {
			return 0;
		}
		int line = lineIndexOf(index);
		int[] range = lines.get(line);
		return measure(range[0], Math.max(range[0], Math.min(index, text.length())));
	}

	public int indexAt(int line, float x) {
		if (lines.isEmpty()) {
			return 0;
		}
		int clamped = Math.max(0, Math.min(line, lines.size() - 1));
		return indexAtX(lines.get(clamped), x);
	}

	private int indexAtX(int[] range, float x) {
		int end = visualLineEnd(range);
		float previous = 0;
		int i = range[0];
		while (i < end) {
			int next = unitEnd(text, i, text.length());
			float advance = previous + unitWidth(text, i, next, metrics);
			if (x < (previous + advance) / 2f) {
				return i;
			}
			previous = advance;
			i = next;
		}
		return end;
	}

	/** Last caret position that still renders on this visual line. */
	private int visualLineEnd(int[] range) {
		int end = range[1];
		boolean softWrapped = end < text.length() && text.charAt(end) != '\n';
		return softWrapped && end > range[0] ? end - 1 : end;
	}

	// ------------------------------------------------------------------ boundaries

	private int previousUnit(int index) {
		if (index > 0 && text.charAt(index - 1) == TOKEN_END) {
			int start = text.lastIndexOf(String.valueOf(TOKEN_START), index - 1);
			return start >= 0 ? start : index - 1;
		}
		return previousCodePoint(index);
	}

	private int nextUnit(int index) {
		if (index < text.length() && text.charAt(index) == TOKEN_START) {
			return unitEnd(text, index, text.length());
		}
		return nextCodePoint(index);
	}

	private int previousCodePoint(int index) {
		if (index <= 0) {
			return 0;
		}
		return Character.isLowSurrogate(text.charAt(index - 1)) && index >= 2 ? index - 2 : index - 1;
	}

	private int nextCodePoint(int index) {
		if (index >= text.length()) {
			return text.length();
		}
		return Character.isHighSurrogate(text.charAt(index)) && index + 1 < text.length() ? index + 2 : index + 1;
	}

	private int previousWordBoundary(int index) {
		int i = Math.max(0, index);
		while (i > 0 && !isWordChar(text.charAt(i - 1)) && text.charAt(i - 1) != TOKEN_END) {
			i--;
		}
		if (i > 0 && text.charAt(i - 1) == TOKEN_END) {
			return previousUnit(i);
		}
		while (i > 0 && isWordChar(text.charAt(i - 1))) {
			i--;
		}
		return i;
	}

	private int nextWordBoundary(int index) {
		int i = Math.min(text.length(), index);
		while (i < text.length() && !isWordChar(text.charAt(i)) && text.charAt(i) != TOKEN_START) {
			i++;
		}
		if (i < text.length() && text.charAt(i) == TOKEN_START) {
			return nextUnit(i);
		}
		while (i < text.length() && isWordChar(text.charAt(i))) {
			i++;
		}
		return i;
	}

	private int lineStart(int index) {
		int i = Math.max(0, Math.min(index, text.length()));
		while (i > 0 && text.charAt(i - 1) != '\n') {
			i--;
		}
		return i;
	}

	private int lineEnd(int index) {
		int i = Math.max(0, Math.min(index, text.length()));
		while (i < text.length() && text.charAt(i) != '\n') {
			i++;
		}
		return i;
	}

	private static boolean isWordChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}
}
