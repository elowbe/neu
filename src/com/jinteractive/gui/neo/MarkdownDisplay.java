package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class MarkdownDisplay extends Display implements KeyListener, MouseListener, ValuableDisplay {
	private static final long serialVersionUID = 1L;

	private String markdownText = "";
	private String label;
	private int minWidth;
	private int maxWidth;
	private List<MarkdownElement> elements;
	private Font baseFont;
	private Font headerFont;
	private Font codeFont;

	// Element-based selection
	private Set<Integer> selectedElements = new HashSet<>();
	private int selectionStartElement = -1;
	private int selectionEndElement = -1;
	private boolean isDragging = false;

	// Copy buttons for code blocks
	private List<CopyButton> copyButtons;

	// Link handling
	private List<LinkInfo> links = new ArrayList<>();
	private LinkInfo hoveredLink = null;

	// Spoiler handling
	private List<SpoilerInfo> spoilers = new ArrayList<>();
	private SpoilerInfo hoveredSpoiler = null;

	// Context menu
	private JPopupMenu contextMenu;

	// Colors
	private static final Color BACKGROUND_COLOR = NeoTheme.BACKGROUND;
	private static final Color TEXT_COLOR = NeoTheme.TEXT;
	private static final Color HEADER_COLOR = NeoTheme.ACCENT;
	private static final Color CODE_BACKGROUND = NeoTheme.PANEL;
	private static final Color CODE_BORDER = NeoTheme.BORDER;
	private static final Color ELEMENT_SELECTION_COLOR = NeoTheme.SELECTED_PANEL;
	private static final Color INLINE_CODE_COLOR = NeoTheme.ACCENT;
	private static final Color COPY_BUTTON_COLOR = NeoTheme.ACCENT;
	private static final Color LINK_COLOR = NeoTheme.ACCENT;
	private static final Color LINK_HOVER_COLOR = NeoTheme.ACCENT_HOVER;
	private static final Color SPOILER_BACKGROUND = NeoTheme.PANEL;
	private static final Color SPOILER_BORDER = NeoTheme.BORDER;
	private static final Color SPOILER_HEADER_COLOR = NeoTheme.MUTED;
	private static final Color SPOILER_CONTENT_COLOR = NeoTheme.TEXT;

	private static final BasicStroke STROKE = new BasicStroke(1);
	private static final int TEXT_MARGIN = 30;
	private static final int LABEL_PADDING = 16;
	private static final int LINE_SPACING = 4;
	private static final int ELEMENT_SPACING = 12;

	public MarkdownDisplay(GraphicsPanel graphicsPanel, String label, int minWidth, int maxWidth, Font baseFont) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		this.label = label;
		this.minWidth = minWidth;
		this.maxWidth = maxWidth;
		this.baseFont = baseFont;
		this.headerFont = baseFont.deriveFont(Font.BOLD);
		this.codeFont = new Font(Font.MONOSPACED, Font.PLAIN, baseFont.getSize());
		this.elements = new ArrayList<>();
		this.copyButtons = new ArrayList<>();

		graphicsPanel.addKeyListener(this);
		graphicsPanel.addMouseListener(this);
		focusable = true;

		setupContextMenu();
	}

	private void setupContextMenu() {
		contextMenu = new JPopupMenu();

		JMenuItem copyItem = new JMenuItem("Copy");
		copyItem.addActionListener(e -> copy());
		contextMenu.add(copyItem);

		JMenuItem selectAllItem = new JMenuItem("Select All");
		selectAllItem.addActionListener(e -> selectAll());
		contextMenu.add(selectAllItem);
	}

	public void setMarkdownText(String markdownText) {
		this.markdownText = markdownText;
		parseMarkdown();
		clearSelection();
	}

	public String getMarkdownText() {
		return markdownText;
	}

	public int getMinWidth() {
		return minWidth;
	}

	public void setMinWidth(int minWidth) {
		this.minWidth = minWidth;
	}

	public int getMaxWidth() {
		return maxWidth;
	}

	public void setMaxWidth(int maxWidth) {
		this.maxWidth = maxWidth;
	}

	private int getEffectiveContentWidth() {
		return Math.max(minWidth, maxWidth);
	}

	private void parseMarkdown() {
		elements.clear();
		copyButtons.clear();
		links.clear();
		spoilers.clear();

		String[] lines = markdownText.split("\n");
		List<String> currentParagraph = new ArrayList<>();

		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].trim();

			if (line.isEmpty()) {
				if (!currentParagraph.isEmpty()) {
					elements.add(new ParagraphElement(String.join(" ", currentParagraph)));
					currentParagraph.clear();
				}
				continue;
			}

			// Headers
			if (line.startsWith("#")) {
				if (!currentParagraph.isEmpty()) {
					elements.add(new ParagraphElement(String.join(" ", currentParagraph)));
					currentParagraph.clear();
				}

				int level = 0;
				while (level < line.length() && line.charAt(level) == '#') {
					level++;
				}
				if (level <= 6 && level < line.length() && line.charAt(level) == ' ') {
					elements.add(new HeaderElement(line.substring(level + 1), level));
					continue;
				}
			}

			// Spoilers - ||content|| or <think>content</think>
			// (line.startsWith("||") && line.endsWith("||") && line.length() > 4) ||
			if ((line.startsWith("<think>") && line.endsWith("</think>"))) {

				if (!currentParagraph.isEmpty()) {
					elements.add(new ParagraphElement(String.join(" ", currentParagraph)));
					currentParagraph.clear();
				}

				String spoilerContent;
				if (line.startsWith("||")) {
					spoilerContent = line.substring(2, line.length() - 2);
				} else {
					spoilerContent = line.substring(7, line.length() - 8); // <think> = 7 chars, </think> = 8 chars
				}

				elements.add(new SpoilerElement(spoilerContent));
				continue;
			}

			// Multi-line spoilers
			if (line.equals("<think>") || line.equals("||")) {
				if (!currentParagraph.isEmpty()) {
					elements.add(new ParagraphElement(String.join(" ", currentParagraph)));
					currentParagraph.clear();
				}

				List<String> spoilerLines = new ArrayList<>();
				i++; // Skip the opening tag

				String endTag = line.equals("<think>") ? "</think>" : "||";
				while (i < lines.length && !lines[i].trim().equals(endTag)) {
					spoilerLines.add(lines[i]);
					i++;
				}

				if (!spoilerLines.isEmpty()) {
					elements.add(new SpoilerElement(String.join("\n", spoilerLines)));
				}
				continue;
			}

			// Code blocks
			if (line.startsWith("```")) {
				if (!currentParagraph.isEmpty()) {
					elements.add(new ParagraphElement(String.join(" ", currentParagraph)));
					currentParagraph.clear();
				}

				List<String> codeLines = new ArrayList<>();
				i++; // Skip the opening ```

				while (i < lines.length && !lines[i].trim().startsWith("```")) {
					codeLines.add(lines[i]);
					i++;
				}

				if (!codeLines.isEmpty()) {
					elements.add(new CodeBlockElement(String.join("\n", codeLines)));
				}
				continue;
			}

			// Lists
			if (line.startsWith("- ") || line.startsWith("* ")) {
				if (!currentParagraph.isEmpty()) {
					elements.add(new ParagraphElement(String.join(" ", currentParagraph)));
					currentParagraph.clear();
				}
				elements.add(new ListItemElement(line.substring(2)));
				continue;
			}

			// Regular paragraph
			currentParagraph.add(line);
		}

		if (!currentParagraph.isEmpty()) {
			elements.add(new ParagraphElement(String.join(" ", currentParagraph)));
		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		int totalHeight = 100;
		try {
			// Calculate total height
			totalHeight = calculateTotalHeight(g2d);
		} catch (Exception e) {
			e.printStackTrace();
		}
		if (isHovered() && isEnabled()) {
			// Check if hovering over a link or spoiler
			Vector2D mouse = getCamera().getWorldMouse();
			hoveredLink = getLinkAtPosition(mouse);
			hoveredSpoiler = getSpoilerAtPosition(mouse);

			if (hoveredLink != null) {
				hoverCursor = new Cursor(Cursor.HAND_CURSOR);
			} else if (hoveredSpoiler != null) {
				hoverCursor = new Cursor(Cursor.HAND_CURSOR);
			} else {
				hoverCursor = new Cursor(Cursor.TEXT_CURSOR);
			}
		}
		int effectiveContentWidth = getEffectiveContentWidth();
		int width = effectiveContentWidth + TEXT_MARGIN * 2;
		int height = totalHeight + TEXT_MARGIN * 2;

		bounds.size.x = width;
		bounds.size.y = height;

		LabelBorder.apply(this, label);

		// Draw background
		g2d.setColor(BACKGROUND_COLOR);
		g2d.fillRoundRect(0, 0, width, height, 12, 12);

		// Draw border
		Stroke oldStroke = g2d.getStroke();
		g2d.setColor(isFocused() ? NeoTheme.ACCENT : NeoTheme.BORDER);
		g2d.setStroke(STROKE);
		g2d.drawRoundRect(0, 0, width, height, 12, 12);
		g2d.setStroke(oldStroke);

		// Draw elements with selection highlighting
		int y = TEXT_MARGIN;

		try {
			copyButtons.clear();
			links.clear();
			spoilers.clear();
		} catch (Exception e) {
			e.printStackTrace();
		}
		for (int i = 0; i < elements.size(); i++) {
			MarkdownElement element = elements.get(i);

			// Draw element selection background if selected
			if (selectedElements.contains(i)) {
				int elementHeight = element.calculateHeight(g2d, effectiveContentWidth);
				g2d.setColor(ELEMENT_SELECTION_COLOR);
				g2d.fillRoundRect(TEXT_MARGIN - 4, y - 2, effectiveContentWidth + 8, elementHeight + 4, 6, 6);
			}

			int elementHeight = element.draw(g2d, TEXT_MARGIN, y, effectiveContentWidth, i);
			y += elementHeight + ELEMENT_SPACING;
		}

		// Draw copy buttons
		for (CopyButton button : copyButtons) {
			button.draw(g2d);
		}

		g2d.setFont(saveFont);
	}

	private int calculateTotalHeight(Graphics2D g2d) {
		int effectiveContentWidth = getEffectiveContentWidth();
		int totalHeight = 0;
		for (MarkdownElement element : elements) {
			totalHeight += element.calculateHeight(g2d, effectiveContentWidth);
			totalHeight += ELEMENT_SPACING;
		}
		return totalHeight;
	}

	@Override
	public void think(Float delta) {
		if (isHovered() && isEnabled()) {
			// Check if hovering over a link or spoiler
			Vector2D mouse = getCamera().getWorldMouse();
			hoveredLink = getLinkAtPosition(mouse);
			hoveredSpoiler = getSpoilerAtPosition(mouse);

		}

		if (isDragging) {
			updateSelection(getCamera().getWorldMouse());
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
			// Check if clicking on a spoiler
			SpoilerInfo clickedSpoiler = getSpoilerAtPosition(mouse);
			if (clickedSpoiler != null) {
				clickedSpoiler.toggleExpanded();
				return;
			}

			// Check if clicking on a link
			LinkInfo clickedLink = getLinkAtPosition(mouse);
			if (clickedLink != null) {
				openLink(clickedLink.url);
				return;
			}

			// Check if clicking on a copy button
			for (CopyButton copyButton : copyButtons) {
				if (copyButton.contains(getCamera().getWorldMouse().sub(bounds.position))) {
					copyButton.onClick();
					return;
				}
			}

			clearSelection();
			isDragging = true;
			int elementIndex = getElementAtPosition(mouse);
			if (elementIndex != -1) {
				selectionStartElement = elementIndex;
				selectionEndElement = elementIndex;
				updateElementSelection();
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
			int elementIndex = getElementAtPosition(mouse);
			if (elementIndex != -1) {
				selectionEndElement = elementIndex;
				updateElementSelection();
			}
		}
		isDragging = false;
	}

	private void updateSelection(Vector2D mouse) {
		int elementIndex = getElementAtPosition(mouse);
		if (elementIndex != -1) {
			selectionEndElement = elementIndex;
			updateElementSelection();
		}
	}

	private void updateElementSelection() {
		selectedElements.clear();
		if (selectionStartElement != -1 && selectionEndElement != -1) {
			int start = Math.min(selectionStartElement, selectionEndElement);
			int end = Math.max(selectionStartElement, selectionEndElement);
			for (int i = start; i <= end; i++) {
				selectedElements.add(i);
			}
		}
	}

	private int getElementAtPosition(Vector2D mouse) {
		int relativeY = (int) (mouse.y - bounds.getY()) - TEXT_MARGIN;
		int currentY = 0;
		int effectiveContentWidth = getEffectiveContentWidth();

		for (int i = 0; i < elements.size(); i++) {
			MarkdownElement element = elements.get(i);
			Graphics2D g2d = (Graphics2D) graphicsPanel.getGraphics();
			if (g2d == null)
				return -1;

			int elementHeight = element.calculateHeight(g2d, effectiveContentWidth);

			if (relativeY >= currentY && relativeY <= currentY + elementHeight) {
				return i;
			}

			currentY += elementHeight + ELEMENT_SPACING;
		}
		return -1;
	}

	private LinkInfo getLinkAtPosition(Vector2D mouse) {
		for (LinkInfo link : links) {
			if (link.bounds.contains((int) (mouse.x - bounds.getX()), (int) (mouse.y - bounds.getY()))) {
				return link;
			}
		}
		return null;
	}

	private SpoilerInfo getSpoilerAtPosition(Vector2D mouse) {
		for (SpoilerInfo spoiler : spoilers) {
			if (spoiler.bounds.contains((int) (mouse.x - bounds.getX()), (int) (mouse.y - bounds.getY()))) {
				return spoiler;
			}
		}
		return null;
	}

	private void openLink(String url) {
		try {
			if (Desktop.isDesktopSupported()) {
				Desktop.getDesktop().browse(new URI(url));
			}
		} catch (Exception e) {
			System.err.println("Could not open link: " + url);
			e.printStackTrace();
		}
	}

	private void selectAll() {
		selectedElements.clear();
		for (int i = 0; i < elements.size(); i++) {
			selectedElements.add(i);
		}
		selectionStartElement = 0;
		selectionEndElement = elements.size() - 1;
	}

	private void copy() {
		if (!selectedElements.isEmpty()) {
			String selectedText = getSelectedText();
			StringSelection selection = new StringSelection(selectedText);
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			clipboard.setContents(selection, null);
		}
	}

	private String getSelectedText() {
		if (selectedElements.isEmpty())
			return "";

		StringBuilder sb = new StringBuilder();
		List<Integer> sortedElements = new ArrayList<>(selectedElements);
		sortedElements.sort(Integer::compareTo);

		for (int i = 0; i < sortedElements.size(); i++) {
			int elementIndex = sortedElements.get(i);
			if (elementIndex < elements.size()) {
				sb.append(elements.get(elementIndex).getText());
				if (i < sortedElements.size() - 1) {
					sb.append("\n");
				}
			}
		}
		return sb.toString();
	}

	private void clearSelection() {
		selectedElements.clear();
		selectionStartElement = -1;
		selectionEndElement = -1;
	}

	// Link info class
	private static class LinkInfo {
		String text;
		String url;
		Rectangle bounds;

		public LinkInfo(String text, String url, Rectangle bounds) {
			this.text = text;
			this.url = url;
			this.bounds = bounds;
		}
	}

	// Spoiler info class
	private static class SpoilerInfo {
		Rectangle bounds;
		SpoilerElement element;

		public SpoilerInfo(Rectangle bounds, SpoilerElement element) {
			this.bounds = bounds;
			this.element = element;
		}

		public void toggleExpanded() {
			element.toggleExpanded();
		}
	}

	// Markdown element classes
	private abstract class MarkdownElement {
		protected String text;
		protected Rectangle bounds;

		public MarkdownElement(String text) {
			this.text = text;
			this.bounds = new Rectangle();
		}

		public abstract int draw(Graphics2D g2d, int x, int y, int maxWidth, int elementIndex);

		public abstract int calculateHeight(Graphics2D g2d, int maxWidth);

		public String getText() {
			return text;
		}

		protected List<String> wrapText(Graphics2D g2d, String text, int maxWidth, FontMetrics fm) {
			List<String> lines = new ArrayList<>();

			if (maxWidth <= 0) {
				lines.add(text);
				return lines;
			}

			String[] words = text.split("\\s+");
			StringBuilder currentLine = new StringBuilder();

			for (String word : words) {
				String testLine = currentLine.length() == 0 ? word : currentLine + " " + word;

				if (fm.stringWidth(testLine) <= maxWidth) {
					if (currentLine.length() > 0) {
						currentLine.append(" ");
					}
					currentLine.append(word);
				} else {
					// Current line is full, start a new one
					if (currentLine.length() > 0) {
						lines.add(currentLine.toString());
						currentLine = new StringBuilder(word);
					} else {
						// Single word is too long, force it on its own line
						lines.add(word);
					}
				}
			}

			if (currentLine.length() > 0) {
				lines.add(currentLine.toString());
			}

			if (lines.isEmpty()) {
				lines.add("");
			}

			return lines;
		}
	}

	private class HeaderElement extends MarkdownElement {
		private int level;

		public HeaderElement(String text, int level) {
			super(text);
			this.level = level;
		}

		@Override
		public int draw(Graphics2D g2d, int x, int y, int maxWidth, int elementIndex) {
			text = text.replace("**", "");
			Font font = headerFont.deriveFont(Font.BOLD, baseFont.getSize() + (7 - level) * 2);
			g2d.setFont(font);
			FontMetrics fm = g2d.getFontMetrics();

			// Draw text
			g2d.setColor(HEADER_COLOR);
			g2d.drawString(text, x, y + fm.getAscent());

			return fm.getHeight();
		}

		@Override
		public int calculateHeight(Graphics2D g2d, int maxWidth) {
			Font font = headerFont.deriveFont(Font.BOLD, baseFont.getSize() + (7 - level) * 2);
			FontMetrics fm = g2d.getFontMetrics(font);
			return fm.getHeight();
		}
	}

	private class ParagraphElement extends MarkdownElement {
		public ParagraphElement(String text) {
			super(text);
		}

		@Override
		public int draw(Graphics2D g2d, int x, int y, int maxWidth, int elementIndex) {
			g2d.setFont(baseFont);
			FontMetrics fm = g2d.getFontMetrics();

			// Parse inline formatting FIRST, then wrap intelligently
			List<TextRun> runs = parseInlineFormatting(text);
			List<List<TextRun>> wrappedLines = wrapTextRuns(g2d, runs, maxWidth, fm);

			int currentY = y;
			int lineHeight = fm.getHeight();

			// Draw each wrapped line
			for (List<TextRun> lineRuns : wrappedLines) {
				int lineY = currentY + fm.getAscent();
				int currentX = x;

				for (TextRun run : lineRuns) {
					Font font = getRunFont(run);
					g2d.setFont(font);
					FontMetrics runFm = g2d.getFontMetrics();

					if (run.isLink) {
						// Create link bounds
						Rectangle linkBounds = new Rectangle(currentX, lineY - runFm.getAscent(),
								runFm.stringWidth(run.text), runFm.getHeight());
						links.add(new LinkInfo(run.text, run.linkUrl, linkBounds));

						// Draw link with appropriate color
						g2d.setColor(hoveredLink != null && hoveredLink.url.equals(run.linkUrl) ? LINK_HOVER_COLOR
								: LINK_COLOR);
					} else {
						g2d.setColor(run.isCode ? INLINE_CODE_COLOR : TEXT_COLOR);
					}

					g2d.drawString(run.text, currentX, lineY);
					currentX += runFm.stringWidth(run.text);
				}

				currentY += lineHeight + LINE_SPACING;
			}

			return wrappedLines.size() * lineHeight + (wrappedLines.size() - 1) * LINE_SPACING;
		}

		@Override
		public int calculateHeight(Graphics2D g2d, int maxWidth) {
			g2d.setFont(baseFont);
			FontMetrics fm = g2d.getFontMetrics();

			List<TextRun> runs = parseInlineFormatting(text);
			List<List<TextRun>> wrappedLines = wrapTextRuns(g2d, runs, maxWidth, fm);
			return wrappedLines.size() * fm.getHeight() + (wrappedLines.size() - 1) * LINE_SPACING;
		}

		/**
		 * Wraps text runs while preserving markdown formatting boundaries
		 */
		private List<List<TextRun>> wrapTextRuns(Graphics2D g2d, List<TextRun> runs, int maxWidth, FontMetrics baseFm) {
			List<List<TextRun>> wrappedLines = new ArrayList<>();

			if (maxWidth <= 0 || runs.isEmpty()) {
				wrappedLines.add(new ArrayList<>(runs));
				return wrappedLines;
			}

			List<TextRun> currentLine = new ArrayList<>();
			int currentLineWidth = 0;

			for (TextRun run : runs) {
				Font runFont = getRunFont(run);
				FontMetrics runFm = g2d.getFontMetrics(runFont);

				// If this is a non-breakable run (like code or links), try to fit it as-is
				if (run.isCode || run.isLink) {
					int runWidth = runFm.stringWidth(run.text);

					if (currentLineWidth + runWidth <= maxWidth || currentLine.isEmpty()) {
						// Fits on current line or this is the first item
						currentLine.add(run);
						currentLineWidth += runWidth;
					} else {
						// Start new line
						if (!currentLine.isEmpty()) {
							wrappedLines.add(new ArrayList<>(currentLine));
							currentLine.clear();
							currentLineWidth = 0;
						}
						currentLine.add(run);
						currentLineWidth = runWidth;
					}
				} else {
					// Regular text - can be broken at word boundaries
					List<TextRun> wordRuns = breakTextRunIntoWords(run, runFm);

					for (TextRun wordRun : wordRuns) {
						int wordWidth = runFm.stringWidth(wordRun.text);

						if (currentLineWidth + wordWidth <= maxWidth || currentLine.isEmpty()) {
							// Word fits on current line
							currentLine.add(wordRun);
							currentLineWidth += wordWidth;
						} else {
							// Start new line
							if (!currentLine.isEmpty()) {
								wrappedLines.add(new ArrayList<>(currentLine));
								currentLine.clear();
								currentLineWidth = 0;
							}
							currentLine.add(wordRun);
							currentLineWidth = wordWidth;
						}
					}
				}
			}

			// Add the last line if not empty
			if (!currentLine.isEmpty()) {
				wrappedLines.add(currentLine);
			}

			// Ensure we have at least one line
			if (wrappedLines.isEmpty()) {
				wrappedLines.add(new ArrayList<>());
			}

			return wrappedLines;
		}

		/**
		 * Breaks a text run into individual words while preserving formatting
		 */
		private List<TextRun> breakTextRunIntoWords(TextRun run, FontMetrics fm) {
			List<TextRun> wordRuns = new ArrayList<>();
			String[] words = run.text.split("\\s+");

			for (int i = 0; i < words.length; i++) {
				String word = words[i];
				if (i > 0) {
					// Add space before word (except first word)
					wordRuns.add(new TextRun(" ", run.isBold, run.isItalic, run.isCode, run.isLink, run.linkUrl));
				}
				if (!word.isEmpty()) {
					wordRuns.add(new TextRun(word, run.isBold, run.isItalic, run.isCode, run.isLink, run.linkUrl));
				}
			}

			return wordRuns;
		}
	}

	private class CodeBlockElement extends MarkdownElement {
		public CodeBlockElement(String text) {
			super(text);
		}

		@Override
		public int draw(Graphics2D g2d, int x, int y, int maxWidth, int elementIndex) {
			g2d.setFont(codeFont);
			FontMetrics fm = g2d.getFontMetrics();

			String[] lines = text.split("\n");
			int blockHeight = lines.length * fm.getHeight() + LABEL_PADDING;
			int blockWidth = maxWidth;

			// Draw code block background
			g2d.setColor(CODE_BACKGROUND);
			g2d.fillRoundRect(x, y, blockWidth, blockHeight, 8, 8);

			// Draw border
			g2d.setColor(CODE_BORDER);
			g2d.drawRoundRect(x, y, blockWidth, blockHeight, 8, 8);

			// Add copy button
			CopyButton copyButton = new CopyButton(x + blockWidth - 60, y + 8, 50, 20, text);
			copyButtons.add(copyButton);

			// Draw text
			int currentY = y + LABEL_PADDING / 2 + fm.getAscent();
			for (String line : lines) {
				g2d.setColor(TEXT_COLOR);
				g2d.drawString(line, x + LABEL_PADDING / 2, currentY);
				currentY += fm.getHeight();
			}

			return blockHeight;
		}

		@Override
		public int calculateHeight(Graphics2D g2d, int maxWidth) {
			g2d.setFont(codeFont);
			FontMetrics fm = g2d.getFontMetrics();
			String[] lines = text.split("\n");
			return lines.length * fm.getHeight() + LABEL_PADDING;
		}
	}

	private List<TextRun> parseInlineFormatting(String text) {
		List<TextRun> runs = new ArrayList<>();

		// Pattern for links [text](url), code `text`, bold **text**, italic *text*
		Pattern pattern = Pattern
				.compile("(\\[([^\\]]+)\\]\\(([^\\)]+)\\))|(`[^`]+`)|([*]{2}[^*]+[*]{2})|([*][^*]+[*])");
		Matcher matcher = pattern.matcher(text);

		int lastEnd = 0;
		while (matcher.find()) {
			if (matcher.start() > lastEnd) {
				runs.add(new TextRun(text.substring(lastEnd, matcher.start()), false, false, false, false, null));
			}

			String match = matcher.group();
			if (match.startsWith("[")) {
				// Link
				String linkText = matcher.group(2);
				String linkUrl = matcher.group(3);
				runs.add(new TextRun(linkText, false, false, false, true, linkUrl));
			} else if (match.startsWith("`")) {
				// Code
				runs.add(new TextRun(match.substring(1, match.length() - 1), false, false, true, false, null));
			} else if (match.startsWith("**")) {
				// Bold
				runs.add(new TextRun(match.substring(2, match.length() - 2), true, false, false, false, null));
			} else if (match.startsWith("*")) {
				// Italic
				runs.add(new TextRun(match.substring(1, match.length() - 1), false, true, false, false, null));
			}

			lastEnd = matcher.end();
		}

		if (lastEnd < text.length()) {
			runs.add(new TextRun(text.substring(lastEnd), false, false, false, false, null));
		}

		return runs;
	}

	private Font getRunFont(TextRun run) {
		int style = Font.PLAIN;
		if (run.isBold)
			style |= Font.BOLD;
		if (run.isItalic)
			style |= Font.ITALIC;

		return run.isCode ? codeFont.deriveFont(style) : baseFont.deriveFont(style);
	}

	private class ListItemElement extends MarkdownElement {
		public ListItemElement(String text) {
			super(text);
		}

		@Override
		public int draw(Graphics2D g2d, int x, int y, int maxWidth, int elementIndex) {
			g2d.setFont(baseFont);
			FontMetrics fm = g2d.getFontMetrics();

			// Draw bullet (centered vertically with first line of text)
			g2d.setColor(TEXT_COLOR);
			int bulletY = y + (fm.getHeight() / 2) - 3; // Center bullet vertically with first line
			g2d.fillOval(x, bulletY, 6, 6);

			// Parse inline formatting FIRST, then wrap intelligently
			List<TextRun> runs = parseInlineFormatting(text);
			int textStartX = x + 16; // Start text after bullet point
			int availableWidth = maxWidth - 16; // Account for bullet indentation
			List<List<TextRun>> wrappedLines = wrapTextRuns(g2d, runs, availableWidth, fm);

			int currentY = y;
			int lineHeight = fm.getHeight();

			// Draw each wrapped line
			for (List<TextRun> lineRuns : wrappedLines) {
				int lineY = currentY + fm.getAscent();
				int currentX = textStartX;

				for (TextRun run : lineRuns) {
					Font font = getRunFont(run);
					g2d.setFont(font);
					FontMetrics runFm = g2d.getFontMetrics();

					if (run.isLink) {
						// Create link bounds
						Rectangle linkBounds = new Rectangle(currentX, lineY - runFm.getAscent(),
								runFm.stringWidth(run.text), runFm.getHeight());
						links.add(new LinkInfo(run.text, run.linkUrl, linkBounds));

						// Draw link with appropriate color
						g2d.setColor(hoveredLink != null && hoveredLink.url.equals(run.linkUrl) ? LINK_HOVER_COLOR
								: LINK_COLOR);
					} else {
						g2d.setColor(run.isCode ? INLINE_CODE_COLOR : TEXT_COLOR);
					}

					g2d.drawString(run.text, currentX, lineY);
					currentX += runFm.stringWidth(run.text);
				}

				currentY += lineHeight + LINE_SPACING;
			}

			return wrappedLines.size() * lineHeight + (wrappedLines.size() - 1) * LINE_SPACING;
		}

		@Override
		public int calculateHeight(Graphics2D g2d, int maxWidth) {
			g2d.setFont(baseFont);
			FontMetrics fm = g2d.getFontMetrics();

			List<TextRun> runs = parseInlineFormatting(text);
			int availableWidth = maxWidth - 16; // Account for bullet indentation
			List<List<TextRun>> wrappedLines = wrapTextRuns(g2d, runs, availableWidth, fm);
			return wrappedLines.size() * fm.getHeight() + (wrappedLines.size() - 1) * LINE_SPACING;
		}

		/**
		 * Wraps text runs while preserving markdown formatting boundaries
		 */
		private List<List<TextRun>> wrapTextRuns(Graphics2D g2d, List<TextRun> runs, int maxWidth, FontMetrics baseFm) {
			List<List<TextRun>> wrappedLines = new ArrayList<>();

			if (maxWidth <= 0 || runs.isEmpty()) {
				wrappedLines.add(new ArrayList<>(runs));
				return wrappedLines;
			}

			List<TextRun> currentLine = new ArrayList<>();
			int currentLineWidth = 0;

			for (TextRun run : runs) {
				Font runFont = getRunFont(run);
				FontMetrics runFm = g2d.getFontMetrics(runFont);

				// If this is a non-breakable run (like code or links), try to fit it as-is
				if (run.isCode || run.isLink) {
					int runWidth = runFm.stringWidth(run.text);

					if (currentLineWidth + runWidth <= maxWidth || currentLine.isEmpty()) {
						// Fits on current line or this is the first item
						currentLine.add(run);
						currentLineWidth += runWidth;
					} else {
						// Start new line
						if (!currentLine.isEmpty()) {
							wrappedLines.add(new ArrayList<>(currentLine));
							currentLine.clear();
							currentLineWidth = 0;
						}
						currentLine.add(run);
						currentLineWidth = runWidth;
					}
				} else {
					// Regular text - can be broken at word boundaries
					List<TextRun> wordRuns = breakTextRunIntoWords(run, runFm);

					for (TextRun wordRun : wordRuns) {
						int wordWidth = runFm.stringWidth(wordRun.text);

						if (currentLineWidth + wordWidth <= maxWidth || currentLine.isEmpty()) {
							// Word fits on current line
							currentLine.add(wordRun);
							currentLineWidth += wordWidth;
						} else {
							// Start new line
							if (!currentLine.isEmpty()) {
								wrappedLines.add(new ArrayList<>(currentLine));
								currentLine.clear();
								currentLineWidth = 0;
							}
							currentLine.add(wordRun);
							currentLineWidth = wordWidth;
						}
					}
				}
			}

			// Add the last line if not empty
			if (!currentLine.isEmpty()) {
				wrappedLines.add(currentLine);
			}

			// Ensure we have at least one line
			if (wrappedLines.isEmpty()) {
				wrappedLines.add(new ArrayList<>());
			}

			return wrappedLines;
		}

		/**
		 * Breaks a text run into individual words while preserving formatting
		 */
		private List<TextRun> breakTextRunIntoWords(TextRun run, FontMetrics fm) {
			List<TextRun> wordRuns = new ArrayList<>();
			String[] words = run.text.split("\\s+");

			for (int i = 0; i < words.length; i++) {
				String word = words[i];
				if (i > 0) {
					// Add space before word (except first word)
					wordRuns.add(new TextRun(" ", run.isBold, run.isItalic, run.isCode, run.isLink, run.linkUrl));
				}
				if (!word.isEmpty()) {
					wordRuns.add(new TextRun(word, run.isBold, run.isItalic, run.isCode, run.isLink, run.linkUrl));
				}
			}

			return wordRuns;
		}
	}

	private boolean isExpanded = false;

	private class SpoilerElement extends MarkdownElement {

		public SpoilerElement(String text) {
			super(text);
		}

		@Override
		public int draw(Graphics2D g2d, int x, int y, int maxWidth, int elementIndex) {
			g2d.setFont(baseFont);
			FontMetrics fm = g2d.getFontMetrics();

			int headerHeight = fm.getHeight() + 8;
			int totalHeight = headerHeight;

			if (isExpanded) {
				// Calculate content height when expanded
				List<String> lines = wrapText(g2d, text, maxWidth - 20, fm);
				int contentHeight = lines.size() * fm.getHeight() + (lines.size() - 1) * LINE_SPACING + 16;
				totalHeight += contentHeight;
			}

			// Draw spoiler background
			g2d.setColor(SPOILER_BACKGROUND);
			g2d.fillRoundRect(x, y, maxWidth, totalHeight, 8, 8);

			// Draw spoiler border
			g2d.setColor(SPOILER_BORDER);
			g2d.drawRoundRect(x, y, maxWidth, totalHeight, 8, 8);

			// Create spoiler click bounds for header
			Rectangle spoilerBounds = new Rectangle(x, y, maxWidth, headerHeight);
			spoilers.add(new SpoilerInfo(spoilerBounds, this));

			// Draw header with expand/collapse indicator
			g2d.setColor(SPOILER_HEADER_COLOR);
			String indicator = isExpanded ? "-" : "+";
			String headerText = indicator + " thoughts";
			g2d.drawString(headerText, x + 8, y + fm.getAscent() + 4);

			// Draw content if expanded
			if (isExpanded) {
				g2d.setColor(SPOILER_CONTENT_COLOR);
				List<String> lines = wrapText(g2d, text, maxWidth - 20, fm);
				int currentY = y + headerHeight + 8;

				for (String line : lines) {
					g2d.drawString(line, x + 10, currentY + fm.getAscent());
					currentY += fm.getHeight() + LINE_SPACING;
				}
			}

			return totalHeight;
		}

		@Override
		public int calculateHeight(Graphics2D g2d, int maxWidth) {
			g2d.setFont(baseFont);
			FontMetrics fm = g2d.getFontMetrics();

			int headerHeight = fm.getHeight() + 8;

			if (isExpanded) {
				List<String> lines = wrapText(g2d, text, maxWidth - 20, fm);
				int contentHeight = lines.size() * fm.getHeight() + (lines.size() - 1) * LINE_SPACING + 16;
				return headerHeight + contentHeight;
			}

			return headerHeight;
		}

		public void toggleExpanded() {
			isExpanded = !isExpanded;
		}
	}

	private static class TextRun {
		String text;
		boolean isBold;
		boolean isItalic;
		boolean isCode;
		boolean isLink;
		String linkUrl;

		public TextRun(String text, boolean isBold, boolean isItalic, boolean isCode, boolean isLink, String linkUrl) {
			this.text = text;
			this.isBold = isBold;
			this.isItalic = isItalic;
			this.isCode = isCode;
			this.isLink = isLink;
			this.linkUrl = linkUrl;
		}
	}

	private class CopyButton {
		private int x, y, width, height;
		private String textToCopy;
		private boolean isHovered = false;

		public CopyButton(int x, int y, int width, int height, String textToCopy) {
			this.x = x;
			this.y = y;
			this.width = width;
			this.height = height;
			this.textToCopy = textToCopy;
		}

		public boolean contains(Vector2D point) {
			return point.x >= x && point.x <= x + width && point.y >= y && point.y <= y + height;
		}

		public void onClick() {
			StringSelection selection = new StringSelection(textToCopy);
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			clipboard.setContents(selection, null);
		}

		public void draw(Graphics2D g2d) {
			g2d.setColor(isHovered ? COPY_BUTTON_COLOR.brighter() : COPY_BUTTON_COLOR);
			g2d.fillRoundRect(x, y, width, height, 4, 4);

			g2d.setColor(NeoTheme.BACKGROUND);
			g2d.setFont(baseFont.deriveFont(10f));
			FontMetrics fm = g2d.getFontMetrics();
			String text = "Copy";
			int textX = x + (width - fm.stringWidth(text)) / 2;
			int textY = y + (height + fm.getAscent()) / 2 - 2;
			g2d.drawString(text, textX, textY);
		}
	}

	// Mouse and keyboard event handlers
	@Override
	public void mouseClicked(MouseEvent e) {
		if (e.getButton() == MouseEvent.BUTTON3 && isHovered() && isEnabled()) {
			contextMenu.show(graphicsPanel, (int) e.getX(), (int) e.getY());
		}
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if (!isFocused() || !isEnabled())
			return;

		if ((Settings.isMac() ? e.isMetaDown() : e.isControlDown())) {
			switch (e.getKeyCode()) {
			case KeyEvent.VK_A:
				selectAll();
				break;
			case KeyEvent.VK_C:
				copy();
				break;
			}
		}
	}

	// Unused interface methods
	@Override
	public void onFocus() {
	}

	@Override
	public void mousePressed(MouseEvent e) {
	}

	@Override
	public void mouseReleased(MouseEvent e) {
	}

	@Override
	public void mouseEntered(MouseEvent e) {
	}

	@Override
	public void mouseExited(MouseEvent e) {
	}

	@Override
	public void keyTyped(KeyEvent e) {
	}

	@Override
	public void keyReleased(KeyEvent e) {
	}

	@Override
	public Object getValue() {
		return markdownText;
	}

	@Override
	public void setValue(Object value) {
		setMarkdownText(value.toString());
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub
	}
}
