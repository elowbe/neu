package com.neoloom.main;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jinteractive.main.Colors;

public class CodeHighlighter {
	private LanguageData currentLanguage;
	private Color stringColor;
	private Color commentColor;
	private Color defaultColor;
	private Color numberColor;

	public CodeHighlighter() {
		stringColor = Colors.green;
		commentColor = Colors.gray;
		defaultColor = Color.WHITE;
		numberColor = Colors.orange;
	}

	public void setLanguage(LanguageData language) {
		this.currentLanguage = language;
	}

	public void setNumberColor(Color color) { // New setter for number color
		this.numberColor = color;
	}

	public void setStringColor(Color color) {
		this.stringColor = color;
	}

	public void setCommentColor(Color color) {
		this.commentColor = color;
	}

	public void setDefaultColor(Color color) {
		this.defaultColor = color;
	}

	public List<List<Token>> highlightCode(String code) {

		if (currentLanguage == null) {
			throw new IllegalStateException("Language not set");
		}
		try {
			List<List<Token>> highlightedLines = new ArrayList<>();
			String[] lines = code.split("\\R", -1);

			Pattern numberPattern = Pattern.compile("\\b\\d+(\\.\\d+)?([eE][+-]?\\d+)?\\b"); // Pattern for numbers

			for (String line : lines) {
				List<Token> lineTokens = new ArrayList<>();
				Matcher matcher = currentLanguage.getTokenPattern().matcher(line);
				int lastEnd = 0;

				while (matcher.find()) {
					// Add any text before the match as a default-colored token
					if (matcher.start() > lastEnd) {
						lineTokens.add(new Token(line.substring(lastEnd, matcher.start()), defaultColor));
					}

					String token = matcher.group();
					Color tokenColor = defaultColor;

					if (currentLanguage.getSingleLineCommentStart() != null
							&& token.startsWith(currentLanguage.getSingleLineCommentStart())
							|| currentLanguage.getMultiLineCommentStart() != null
									&& token.startsWith(currentLanguage.getMultiLineCommentStart())) {
						tokenColor = commentColor;
					} else if (token.startsWith("\"") || token.startsWith("'")) {
						tokenColor = stringColor;
					} else if (numberPattern.matcher(token).matches()) { // Check if token is a number
						tokenColor = numberColor;
					} else if (currentLanguage.getKeywordColors().containsKey(token)) {
						tokenColor = currentLanguage.getKeywordColors().get(token);
					}

					lineTokens.add(new Token(token, tokenColor));
					lastEnd = matcher.end();
				}

				// Add any remaining text as a default-colored token
				if (lastEnd < line.length()) {
					lineTokens.add(new Token(line.substring(lastEnd), defaultColor));
				}

				highlightedLines.add(lineTokens);
			}

			return highlightedLines;
		} catch (Exception e) {
			e.printStackTrace();
		}
		return null;

	}

	public void drawHighlightedCode(Graphics2D g2d, List<List<Token>> highlightedLines, int x, int y, int lineHeight) {
		Font originalFont = g2d.getFont();
		Color originalColor = g2d.getColor();

		int currentY = y;
		for (List<Token> line : highlightedLines) {
			int currentX = x;
			for (Token token : line) {
				g2d.setColor(token.color);
				g2d.drawString(token.text, currentX, currentY);
				currentX += g2d.getFontMetrics().stringWidth(token.text);
			}
			currentY += lineHeight;
		}

		g2d.setFont(originalFont);
		g2d.setColor(originalColor);
	}

}