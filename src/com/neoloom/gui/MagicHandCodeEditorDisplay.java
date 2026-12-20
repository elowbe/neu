package com.neoloom.gui;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JMenuItem;

import com.jinteractive.gui.neo.CodeEditorDisplay;
import com.jinteractive.gui.nodes.Node;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.MagicHand;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.NeuNode;

public class MagicHandCodeEditorDisplay extends CodeEditorDisplay {
	private static final long serialVersionUID = 1L;

	// Magic Hand specific features
	private NeuGraph neuGraph;
	private MagicHand magicHand;
	private boolean showLineNumbers = true;
	private boolean exportWithLineNumbers = true;

	// Line number display
	private static final int LINE_NUMBER_PADDING = 8;
	private static final Color LINE_NUMBER_COLOR = new Color(0x6E7681);
	private static final Color LINE_NUMBER_BG = new Color(0x21262D);
	private int lineNumberWidth = 40;

	// @# reference tracking
	private Map<String, Set<LineReference>> referenceMap = new HashMap<>();
	private Pattern referencePattern = Pattern.compile("@(\\d+)");

	// Code completion
	private boolean showingCompletion = false;
	private List<CompletionItem> completionItems = new ArrayList<>();
	private int selectedCompletionIndex = 0;
	private Rectangle completionPopup = new Rectangle();
	private String completionPrefix = "";

	// Run button
	private Rectangle runButton = new Rectangle();
	private boolean runButtonHovered = false;
	private static final Color RUN_BUTTON_COLOR = new Color(0x238636);
	private static final Color RUN_BUTTON_HOVER = new Color(0x2EA043);

	// Magic Hand commands and suggestions
	private static final String[] MAGIC_HAND_COMMANDS = { "select", "find", "list", "goto", "connect", "disconnect",
			"delete", "clear", "info", "refresh", "create", "set", "get", "getid" };

	private static final String[] SELECT_CRITERIA = { "node", "terminal", "nodes", "terminals", "id", "type",
			"category", "label" };

	private static final String[] FIND_CRITERIA = { "node", "terminal", "nodes", "terminals", "type", "category",
			"label" };

	// Callback for script execution
	public interface MagicHandCodeCallback {
		void onRunScript(String script);

		void onScriptChanged(String script);
	}

	private MagicHandCodeCallback callback;

	public MagicHandCodeEditorDisplay(GraphicsPanel graphicsPanel, String label, int columns, int rows, Font font) {
		super(graphicsPanel, label, columns, rows, font);
		previousLineCount = lines.size();
		setupMagicHandFeatures();
	}

	private void setupMagicHandFeatures() {
		// Update context menu with Magic Hand specific items
		if (contextMenu != null) {
			contextMenu.addSeparator();

			JMenuItem runItem = new JMenuItem("Run Script");
			runItem.addActionListener(e -> runScript());
			contextMenu.add(runItem);

			JMenuItem toggleLineNumbers = new JMenuItem("Toggle Line Numbers");
			toggleLineNumbers.addActionListener(e -> toggleLineNumbers());
			contextMenu.add(toggleLineNumbers);

			JMenuItem exportWithoutLines = new JMenuItem("Export Without Line Numbers");
			exportWithoutLines.addActionListener(e -> copyScriptWithoutLineNumbers());
			contextMenu.add(exportWithoutLines);

			JMenuItem insertReference = new JMenuItem("Insert Line Reference");
			insertReference.addActionListener(e -> insertLineReference());
			contextMenu.add(insertReference);
		}
	}

	public void setNeuGraph(NeuGraph neuGraph) {
		this.neuGraph = neuGraph;
		// MagicHand should be set separately via setMagicHand()

	}

	public void setMagicHand(MagicHand magicHand) {
		this.magicHand = magicHand;
	}

	public void setCallback(MagicHandCodeCallback callback) {
		this.callback = callback;
	}

	@Override
	public void draw(Graphics2D g2d) {
		// Calculate line number width
		g2d.translate(-lineNumberWidth, 0);
		try {
			if (showLineNumbers) {
				String maxLineNum = String.valueOf(Math.max(0, lines.size() - 1));
				lineNumberWidth = g2d.getFontMetrics().stringWidth(maxLineNum) + LINE_NUMBER_PADDING * 2;
			} else {
				lineNumberWidth = 0;
			}

			// Draw line numbers first so they don't overlap text
			if (showLineNumbers) {
				drawLineNumbers(g2d);
			}

			// Save and restore Graphics2D transform to offset text drawing
			g2d.translate(lineNumberWidth, 0);
			super.draw(g2d);
			g2d.translate(-lineNumberWidth, 0);

			// Draw run button
		

			// Draw code completion popup
			if (showingCompletion) {
				drawCompletionPopup(g2d);
			}
		} finally {
			g2d.translate(lineNumberWidth, 0);
		}
		drawRunButton(g2d);
	}

	private void drawLineNumbers(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		g2d.setFont(font);

		int lineHeight = g2d.getFontMetrics().getHeight();
		int padding = 8;
		int ascent = g2d.getFontMetrics().getAscent();

		// Draw line number background
		g2d.setColor(LINE_NUMBER_BG);
		g2d.fillRoundRect(0, 0, lineNumberWidth, (int) bounds.size.y, 12, 12);

		// Draw separator line
		g2d.setColor(new Color(0x30363D));
		g2d.drawLine(lineNumberWidth - 1, 0, lineNumberWidth - 1, (int) bounds.size.y);

		// Draw line numbers (start at 0)
		g2d.setColor(LINE_NUMBER_COLOR);
		for (int i = 0; i < lines.size(); i++) {
			int y = i * lineHeight + ascent + padding; // align with text
			String lineNum = String.valueOf(i); // start at 0
			int x = lineNumberWidth - LINE_NUMBER_PADDING - g2d.getFontMetrics().stringWidth(lineNum);
			g2d.drawString(lineNum, x, y);
		}

		g2d.setFont(saveFont);
	}

	private void drawRunButton(Graphics2D g2d) {
		int buttonWidth = 60;
		int buttonHeight = 30;
		int margin = 10;

		// Move the button just outside the right edge of the editor
		int buttonX = (int) (bounds.size.x + margin); // right outside the editor
		int buttonY = margin;
		runButton.setBounds(buttonX, buttonY, buttonWidth, buttonHeight);

		// Draw button background
		g2d.setColor(runButtonHovered ? RUN_BUTTON_HOVER : RUN_BUTTON_COLOR);
		g2d.fillRoundRect(runButton.x, runButton.y, runButton.width, runButton.height, 8, 8);

		// Use a slightly smaller and bold font for the button text
		Font originalFont = g2d.getFont();
		Font buttonFont = originalFont.deriveFont(Font.BOLD, Math.max(12f, originalFont.getSize2D() - 2f));
		g2d.setFont(buttonFont);

		// Draw button text centered
		g2d.setColor(Colors.white);
		String text = "Run";
		java.awt.FontMetrics fm = g2d.getFontMetrics();
		int textWidth = fm.stringWidth(text);
		int textHeight = fm.getAscent();
		int textX = runButton.x + (runButton.width - textWidth) / 2;
		int textY = runButton.y + (runButton.height + textHeight) / 2 - 2; // -2 for better vertical centering
		g2d.drawString(text, textX, textY);

		g2d.setFont(originalFont);
	}

	private void drawCompletionPopup(Graphics2D g2d) {
		if (completionItems.isEmpty())
			return;

		Font saveFont = g2d.getFont();
		g2d.setFont(font);

		int itemHeight = g2d.getFontMetrics().getHeight() + 4;
		int maxWidth = 200;
		int popupHeight = Math.min(completionItems.size() * itemHeight, 150);

		// Position popup near cursor
		int popupX = (int) (bounds.position.x + lineNumberWidth + 20);
		int popupY = (int) (bounds.position.y + 40);

		completionPopup.setBounds(popupX, popupY, maxWidth, popupHeight);

		// Draw popup background
		g2d.setColor(new Color(0x161B22));
		g2d.fillRoundRect(completionPopup.x, completionPopup.y, completionPopup.width, completionPopup.height, 8, 8);

		// Draw border
		g2d.setColor(new Color(0x30363D));
		g2d.drawRoundRect(completionPopup.x, completionPopup.y, completionPopup.width, completionPopup.height, 8, 8);

		// Draw completion items
		int visibleItems = Math.min(completionItems.size(), popupHeight / itemHeight);
		int startIndex = Math.max(0, selectedCompletionIndex - visibleItems / 2);

		for (int i = 0; i < visibleItems && startIndex + i < completionItems.size(); i++) {
			CompletionItem item = completionItems.get(startIndex + i);
			int itemY = completionPopup.y + i * itemHeight;

			// Highlight selected item
			if (startIndex + i == selectedCompletionIndex) {
				g2d.setColor(new Color(0x264F78));
				g2d.fillRect(completionPopup.x + 2, itemY + 2, completionPopup.width - 4, itemHeight - 4);
			}

			// Draw item text
			g2d.setColor(item.color);
			g2d.drawString(item.text, completionPopup.x + 8, itemY + g2d.getFontMetrics().getAscent() + 2);

			// Draw description
			if (item.description != null && !item.description.isEmpty()) {
				g2d.setColor(new Color(0x7D8590));
				String desc = item.description;
				if (g2d.getFontMetrics().stringWidth(desc) > maxWidth - 100) {
					desc = desc.substring(0, Math.min(desc.length(), 20)) + "...";
				}
				g2d.drawString(desc, completionPopup.x + 120, itemY + g2d.getFontMetrics().getAscent() + 2);
			}
		}

		g2d.setFont(saveFont);
	}

	@Override
	public void setText(String text) {
		super.setText(text);
		updateReferences();
		if (callback != null) {
			callback.onScriptChanged(getText());
		}
	}

	@Override
	public String getText() {
		if (exportWithLineNumbers) {
			return getTextWithLineNumbers();
		}
		return super.getText();
	}

	public String getTextWithLineNumbers() {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < lines.size(); i++) {
			sb.append(String.format("%3d: %s", i + 1, lines.get(i)));
			if (i < lines.size() - 1) {
				sb.append("\n");
			}
		}
		return sb.toString();
	}

	public String getTextWithoutLineNumbers() {
		return super.getText();
	}

	@Override
	public void keyPressed(KeyEvent e) {
		if(!visible || hidden || isFocused() == false) return;
		if (showingCompletion) {
			if (handleCompletionKeys(e)) {
				return;
			}
		}

		// Check for completion trigger
		if (e.getKeyCode() == KeyEvent.VK_SPACE && e.isControlDown()) {
			showCodeCompletion();
			return;
		}

		// Handle other special keys
		if (e.getKeyCode() == KeyEvent.VK_F5 || (e.getKeyCode() == KeyEvent.VK_R && e.isControlDown())) {
			runScript();
			return;
		}

		super.keyPressed(e);

		// Check for line count changes and update references
		checkForLineChanges();
		updateReferences();

		// Auto-show completion in certain contexts
		if (shouldShowAutoCompletion()) {
			showCodeCompletion();
		}

		if (callback != null) {
			callback.onScriptChanged(getText());
		}
	}

	private boolean handleCompletionKeys(KeyEvent e) {
		switch (e.getKeyCode()) {
		case KeyEvent.VK_ESCAPE:
			hideCompletion();
			return true;
		case KeyEvent.VK_UP:
			selectedCompletionIndex = Math.max(0, selectedCompletionIndex - 1);
			return true;
		case KeyEvent.VK_DOWN:
			selectedCompletionIndex = Math.min(completionItems.size() - 1, selectedCompletionIndex + 1);
			return true;
		case KeyEvent.VK_TAB:
			if (!completionItems.isEmpty() && selectedCompletionIndex < completionItems.size()) {
				insertCompletion(completionItems.get(selectedCompletionIndex));
			}
			hideCompletion();
			return true;
		}
		return false;
	}

	private boolean shouldShowAutoCompletion() {
		String currentLine = getCurrentLine();
		if (currentLine.length() == 0)
			return false;

		// Show completion after certain characters
		char lastChar = currentLine.charAt(Math.min(cursorColumn - 1, currentLine.length() - 1));
		return lastChar == ' ' || lastChar == '.' || Character.isLetter(lastChar);
	}

	private void showCodeCompletion() {
		String currentLine = getCurrentLine();
		String[] words = currentLine.substring(0, cursorColumn).split("\\s+");
		String lastWord = words.length > 0 ? words[words.length - 1] : "";

		completionPrefix = lastWord;
		completionItems.clear();
		selectedCompletionIndex = 0;

		// Generate completions based on context
		generateCompletions(words, lastWord);

		if (!completionItems.isEmpty()) {
			showingCompletion = true;
		}
	}

	private void generateCompletions(String[] words, String prefix) {
		if (words.length <= 1) {
			// First word - show commands
			for (String command : MAGIC_HAND_COMMANDS) {
				if (command.toLowerCase().startsWith(prefix.toLowerCase())) {
					completionItems.add(new CompletionItem(command, Colors.yellow, "Magic Hand command"));
				}
			}
		} else {
			String command = words[0].toLowerCase();

			// Context-specific completions
			switch (command) {
			case "select":
			case "find":
				for (String criteria : SELECT_CRITERIA) {
					if (criteria.toLowerCase().startsWith(prefix.toLowerCase())) {
						completionItems.add(new CompletionItem(criteria, Colors.blue, "Selection criteria"));
					}
				}
				break;
			case "goto":
			case "info":
			case "delete":
				addNodeCompletionsForIdContext(prefix);
				addTerminalCompletions(prefix);
				break;
			case "connect":
			case "disconnect":
				addTerminalCompletions(prefix);
				break;
			case "create":
				addNodeTypeCompletions(prefix);
				break;
			}

			// Always include @# references
			addReferenceCompletions(prefix);
		}
	}

	private void addNodeCompletions(String prefix) {
		if (neuGraph == null)
			return;

		// Add node IDs and types
		for (Node node : neuGraph.nodes) {
			if (node instanceof NeuNode) {
				NeuNode neuNode = (NeuNode) node;
				String nodeId = magicHand != null ? String.valueOf(magicHand.getNodeId(node)) : "?";
				if (nodeId.startsWith(prefix)) {
					completionItems.add(new CompletionItem(nodeId, Colors.green, "Node ID: " + neuNode.getTitle()));
				}

				String nodeType = node.getClass().getSimpleName();
				if (nodeType.toLowerCase().startsWith(prefix.toLowerCase())) {
					completionItems.add(new CompletionItem(nodeType, Colors.orange, "Node type"));
				}
			}
		}
	}

	private void addTerminalCompletions(String prefix) {
		if (neuGraph == null || magicHand == null)
			return;

		// Add terminal IDs - this would need access to terminals
		// Implementation would depend on how terminals are accessible
	}

	private void addNodeTypeCompletions(String prefix) {
		// Add common node types
		String[] nodeTypes = { "TextNode", "NumberNode", "ImageNode", "VideoNode", "MathNode", "LogicNode", "FileNode",
				"JSONNode" };

		for (String type : nodeTypes) {
			if (type.toLowerCase().startsWith(prefix.toLowerCase())) {
				completionItems.add(new CompletionItem(type, Colors.purple, "Node type"));
			}
		}
	}

	private void addReferenceCompletions(String prefix) {
		if (prefix.startsWith("@")) {
			for (int i = 1; i <= lines.size(); i++) {
				String ref = "@" + i;
				if (ref.startsWith(prefix)) {
					String lineContent = i <= lines.size() ? lines.get(i - 1) : "";
					completionItems.add(new CompletionItem(ref, Colors.blue,
							"Line: " + lineContent.substring(0, Math.min(20, lineContent.length()))));
				}
			}
		}
	}

	// Add this new helper for ID context
	private void addNodeCompletionsForIdContext(String prefix) {
		if (neuGraph == null)
			return;
		boolean showAll = prefix.isEmpty() || prefix.matches("\\d*");
		Set<String> addedIds = new HashSet<>();
		for (Node node : neuGraph.nodes) {
			if (node instanceof NeuNode) {
				NeuNode neuNode = (NeuNode) node;
				String nodeId = magicHand != null ? String.valueOf(magicHand.getNodeId(node)) : "?";
				if (showAll || nodeId.startsWith(prefix)) {
					if (!addedIds.contains(nodeId)) {
						completionItems.add(new CompletionItem(nodeId, Colors.green, "Node ID: " + neuNode.getTitle()));
						addedIds.add(nodeId);
					}
				}
				String nodeType = node.getClass().getSimpleName();
				if (nodeType.toLowerCase().startsWith(prefix.toLowerCase())) {
					completionItems.add(new CompletionItem(nodeType, Colors.orange, "Node type"));
				}
			}
		}
	}

	private void insertCompletion(CompletionItem item) {
		String currentLine = getCurrentLine();

		// Replace the prefix with the completion
		int prefixStart = cursorColumn - completionPrefix.length();
		String newLine = currentLine.substring(0, prefixStart) + item.text + currentLine.substring(cursorColumn);

		lines.set(cursorLine, newLine);
		cursorColumn = prefixStart + item.text.length();

		updateWrappedLines();
	}

	private void hideCompletion() {
		showingCompletion = false;
		completionItems.clear();
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// Check if clicking run button
		if(!visible || hidden) return;

		mouse = getCamera().getWorldMouse().sub(bounds.position);
		if (runButton.contains(mouse.x, mouse.y)) {
			runScript();
			return;
		}

		// Hide completion popup
		hideCompletion();

		super.onMouseDown(mouse, button);
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
		if(!visible || hidden) return;

		mouse = getCamera().getWorldMouse().sub(bounds.position);
		super.onMouseUp(mouse, button);
	}

	@Override
	public void think(Float delta) {
		super.think(delta);
		movable = true;

		// Update button hover states
		Vector2D mouse = getCamera().getWorldMouse();
		runButtonHovered = runButton.contains(mouse.x, mouse.y);
	}

	private void updateReferences() {
		referenceMap.clear();

		for (int lineNum = 0; lineNum < lines.size(); lineNum++) {
			String line = lines.get(lineNum);
			Matcher matcher = referencePattern.matcher(line);

			while (matcher.find()) {
				String refNum = matcher.group(1);
				referenceMap.computeIfAbsent(refNum, k -> new HashSet<>())
						.add(new LineReference(lineNum, matcher.start(), matcher.end()));
			}
		}
	}

	private void insertLineReference() {
		int targetLine = cursorLine + 1; // 1-based line numbering
		String reference = "@" + targetLine;

		String currentLine = getCurrentLine();
		String newLine = currentLine.substring(0, cursorColumn) + reference + currentLine.substring(cursorColumn);
		lines.set(cursorLine, newLine);
		cursorColumn += reference.length();

		updateWrappedLines();
		updateReferences();
	}

	private void adjustReferencesAfterInsertion(int insertedLine) {
		// Update @# references when lines are inserted
		for (int lineNum = 0; lineNum < lines.size(); lineNum++) {
			String line = lines.get(lineNum);
			if (line.contains("@")) {
				String updatedLine = updateReferencesInLine(line, insertedLine, 1);
				if (!updatedLine.equals(line)) {
					lines.set(lineNum, updatedLine);
				}
			}
		}
	}

	private void adjustReferencesAfterDeletion(int deletedLine) {
		// Update @# references when lines are deleted
		for (int lineNum = 0; lineNum < lines.size(); lineNum++) {
			String line = lines.get(lineNum);
			if (line.contains("@")) {
				String updatedLine = updateReferencesInLine(line, deletedLine, -1);
				if (!updatedLine.equals(line)) {
					lines.set(lineNum, updatedLine);
				}
			}
		}
	}

	private String updateReferencesInLine(String line, int changedLine, int offset) {
		Matcher matcher = referencePattern.matcher(line);
		StringBuilder result = new StringBuilder();
		int lastEnd = 0;

		while (matcher.find()) {
			int refNum = Integer.parseInt(matcher.group(1));
			result.append(line, lastEnd, matcher.start());

			if (offset > 0 && refNum >= changedLine) {
				// Line inserted - increment references at or after the insertion point
				result.append("@").append(refNum + offset);
			} else if (offset < 0 && refNum > changedLine) {
				// Line deleted - decrement references after the deletion point
				result.append("@").append(refNum + offset);
			} else {
				// No change needed
				result.append(matcher.group());
			}

			lastEnd = matcher.end();
		}

		result.append(line.substring(lastEnd));
		return result.toString();
	}

	public void toggleLineNumbers() {
		showLineNumbers = !showLineNumbers;
	}

	public void setShowLineNumbers(boolean show) {
		showLineNumbers = show;
	}

	public void setExportWithLineNumbers(boolean export) {
		exportWithLineNumbers = export;
	}

	private void copyScriptWithoutLineNumbers() {
		String script = getTextWithoutLineNumbers();
		java.awt.datatransfer.StringSelection selection = new java.awt.datatransfer.StringSelection(script);
		java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, null);
	}

	private void runScript() {

		if (callback != null) {
			callback.onRunScript(getTextWithoutLineNumbers());

		} else {
			magicHand = new MagicHand(neuGraph, Neu.neu.getCamera());
			Neu.neu.magicHands.add(magicHand);
			// Direct execution if no callback is set
			String script = getTextWithoutLineNumbers();
			new Thread(() -> {
				try {
					magicHand.executeScript(script, () -> neuGraph.autoArrangeNodes());
				} finally {
					magicHand.destroy();
				}
			}).start();

		}
	}

	// Track line insertions/deletions in keyPressed override
	private int previousLineCount = 0;

	private void checkForLineChanges() {
		int currentLineCount = lines.size();
		if (currentLineCount > previousLineCount) {
			// Lines were added
			adjustReferencesAfterInsertion(cursorLine);
		} else if (currentLineCount < previousLineCount) {
			// Lines were deleted
			adjustReferencesAfterDeletion(cursorLine);
		}
		previousLineCount = currentLineCount;
	}

	// Helper classes
	private static class LineReference {
		int line;
		int start;
		int end;

		LineReference(int line, int start, int end) {
			this.line = line;
			this.start = start;
			this.end = end;
		}
	}

	private static class CompletionItem {
		String text;
		Color color;
		String description;

		CompletionItem(String text, Color color, String description) {
			this.text = text;
			this.color = color;
			this.description = description;
		}
	}

	// Helper method to get current line safely
	private String getCurrentLine() {
		if (cursorLine >= 0 && cursorLine < lines.size()) {
			return lines.get(cursorLine);
		}
		return "";
	}
}