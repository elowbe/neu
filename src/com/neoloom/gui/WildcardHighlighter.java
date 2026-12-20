package com.neoloom.gui;

import java.awt.Color;
import java.util.ArrayDeque;
import java.util.Arrays;

import com.jinteractive.gui.nodes.Node.TextHighlight;

/**
 * Styles wildcard prompts the way {@link com.loom.WildcardStringProcessor} reads
 * them: brackets coloured by depth, option separators, weights, and whatever the
 * processor will ignore. Text that never expands is left unstyled, so an
 * unmatched {@code ]} visibly ends the wildcards after it, as it does at runtime.
 */
public final class WildcardHighlighter {
	private static final Color[] BRACKETS = { new Color(255, 215, 0), new Color(218, 112, 214),
			new Color(23, 159, 255) };
	private static final Color SEPARATOR = new Color(255, 160, 90);
	private static final Color WEIGHT = new Color(0, 194, 153);
	private static final Color DISCARDED = new Color(110, 110, 118);
	private static final Color UNMATCHED = new Color(255, 84, 84);

	private WildcardHighlighter() { }

	public static TextHighlight highlight(String text, int caret) {
		Color[] colors = new Color[text.length()];
		int[] partner = new int[text.length()];
		Arrays.fill(partner, -1);
		ArrayDeque<Integer> open = new ArrayDeque<Integer>();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '[') {
				open.push(i);
			} else if (c == ']') {
				if (open.isEmpty()) {
					// The processor stops at this bracket, leaving the rest literal.
					colors[i] = UNMATCHED;
					break;
				}
				int start = open.pop();
				partner[start] = i;
				partner[i] = start;
				paintOptions(text, colors, partner, start, i);
				colors[start] = colors[i] = BRACKETS[open.size() % BRACKETS.length];
			}
		}
		for (int start : open)
			colors[start] = UNMATCHED;
		return new TextHighlight(colors, activePair(text, partner, caret));
	}

	private static void paintOptions(String text, Color[] colors, int[] partner, int start, int close) {
		int option = start + 1;
		for (int i = option; i <= close; i++) {
			if (partner[i] > i) {
				i = partner[i];
			} else if (i == close || text.charAt(i) == '|') {
				paintWeight(text, colors, partner, option, i);
				if (i != close)
					colors[i] = SEPARATOR;
				option = i + 1;
			}
		}
	}

	/** Mirrors the processor's trim, then {@code split(":")}, which drops trailing empty parts. */
	private static void paintWeight(String text, Color[] colors, int[] partner, int from, int to) {
		while (from < to && text.charAt(from) <= ' ')
			from++;
		while (to > from && text.charAt(to - 1) <= ' ')
			to--;
		int end = to;
		while (end > from && text.charAt(end - 1) == ':')
			end--;
		int colon = -1;
		int colons = 0;
		boolean groupInWeight = false;
		for (int i = from; i < end; i++) {
			if (partner[i] > i) {
				groupInWeight |= colon >= 0;
				i = partner[i];
			} else if (text.charAt(i) == ':') {
				if (colon < 0)
					colon = i;
				colons++;
			}
		}
		if (colon < 0) {
			paint(colors, partner, end, to, DISCARDED);
		} else if (colons == 1 && (groupInWeight || isInteger(text.substring(colon + 1, end).trim()))) {
			paint(colors, partner, colon, end, WEIGHT);
			paint(colors, partner, end, to, DISCARDED);
		} else {
			paint(colors, partner, colon, to, DISCARDED);
		}
	}

	/** Colours a range of one option, leaving nested groups their own colours. */
	private static void paint(Color[] colors, int[] partner, int from, int to, Color color) {
		for (int i = from; i < to; i++) {
			if (partner[i] > i)
				i = partner[i];
			else
				colors[i] = color;
		}
	}

	private static boolean isInteger(String value) {
		try {
			Integer.parseInt(value);
			return true;
		} catch (NumberFormatException e) {
			return false;
		}
	}

	/** The pair touching the caret, otherwise the innermost pair around it. */
	private static int[] activePair(String text, int[] partner, int caret) {
		if (caret < 0)
			return new int[0];
		for (int index : new int[] { caret - 1, caret }) {
			if (index >= 0 && index < text.length() && partner[index] >= 0)
				return new int[] { index, partner[index] };
		}
		for (int i = Math.min(caret, text.length()) - 1; i >= 0; i--) {
			if (partner[i] > i)
				return new int[] { i, partner[i] };
			if (partner[i] >= 0)
				i = partner[i];
		}
		return new int[0];
	}
}
