package com.neoloom.gui;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.util.Arrays;

import com.jinteractive.gui.nodes.Node.TextHighlight;

/** The highlighting must agree with how the wildcard processor actually reads a prompt. */
public final class WildcardHighlighterTest {
	private static final char PLAIN = '.';


	@Test
	void regression() {
		// Key: . plain, 0-2 bracket depth, | separator, w weight, d discarded, ! unmatched
		expect("a [b|c] d", ". 0.|.0 .");
		expect("[a [b|c] d|e]", "0. 1.|.1 .|.0");
		expect("[[[a]]]", "012.210");
		expect("[[[[a]]]]", "0120.0210");
		expect("[cat:3|dog:1]", "0...ww|...ww0");
		expect("[[a|b]:3|c]", "01.|.1ww|.0");
		expect("[a : 3 | b]", "0. www | .0");
		expect("[a:3:|b]", "0.wwd|.0");
		expect("[12:30:15|b]", "0..dddddd|.0");
		expect("[a:b|c]", "0.dd|.0");
		expect("[a:|b]", "0.d|.0");
		expect("[a:[1|2]|b]", "0.w1.|.1|.0");
		expect("[a:b[c|d]|e]", "0.ww1.|.1|.0");

		// Unmatched brackets, and the text the processor leaves alone because of them
		expect("[a|b", "!...");
		expect("[a [b|c]", "!. 1.|.1");
		expect("a|b:3", ".....");
		expect("a] [b|c]", ".! .....");
		expect("[a] ] [b|c]", "0.0 ! .....");

		pair("[a|b]", -1);
		pair("[a|b]", 0, 0, 4);
		pair("[a|b]", 1, 0, 4);
		pair("[a|b]", 5, 4, 0);
		pair("[a [b|c] d]", 2, 0, 10);
		pair("[a [b|c] d]", 4, 3, 7);
		pair("[a [b|c] d]", 9, 0, 10);
		pair("x [a] y", 0);
		pair("x [a] y", 7);
		pair("[a", 2);
		pair("a] [b]", 3);
		pair("", 0);
		System.out.println("WildcardHighlighterTest passed");
	}

	private static void expect(String text, String expected) {
		String actual = classify(text);
		if (!expected.equals(actual))
			throw new AssertionError(text + "\n expected " + expected + "\n actual   " + actual);
	}

	private static String classify(String text) {
		TextHighlight highlight = WildcardHighlighter.highlight(text, -1);
		Color[] colors = highlight.colors();
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < text.length(); i++)
			out.append(symbol(text.charAt(i), colors[i]));
		return out.toString();
	}

	private static char symbol(char character, Color color) {
		if (color == null)
			return character == ' ' ? ' ' : PLAIN;
		if (color.equals(new Color(255, 215, 0))) return '0';
		if (color.equals(new Color(218, 112, 214))) return '1';
		if (color.equals(new Color(23, 159, 255))) return '2';
		if (color.equals(new Color(255, 160, 90))) return '|';
		if (color.equals(new Color(0, 194, 153))) return 'w';
		if (color.equals(new Color(110, 110, 118))) return 'd';
		if (color.equals(new Color(255, 84, 84))) return '!';
		throw new AssertionError("Unknown colour " + color);
	}

	private static void pair(String text, int caret, int... expected) {
		int[] actual = WildcardHighlighter.highlight(text, caret).outlined();
		if (!Arrays.equals(expected, actual))
			throw new AssertionError(text + " at " + caret + ": " + Arrays.toString(actual));
	}
}
