package com.neoloom.gui;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class CommandOptionsDisplay extends Display {
	private List<CommandOption> allOptions = new ArrayList<>();
	private List<CommandOption> filteredOptions = new ArrayList<>();
	private String searchTerm = "";
	public int selectedIndex = -1;
	private int padding = 10;
	private int itemHeight = 28;
	public float minWidth;
	public float minHeight;
	public int numRows;
	public int scrollOffset = 0;
	private final Comparator<CommandOption> alphabeticalSorter = (a, b) -> a.getTitle()
			.compareToIgnoreCase(b.getTitle());
	
	// Callback for when a command is executed
	private Runnable onCommandExecuted;

	public CommandOptionsDisplay(GraphicsPanel graphicsPanel, int numRows) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());
		font = NeuUI.bodyFont();
		this.numRows = numRows;
		updateBounds();
	}

	// Navigation methods for keyboard support
	public void selectNext() {
		if (filteredOptions.isEmpty()) return;
		selectedIndex = (selectedIndex + 1) % filteredOptions.size();
		ensureSelectedVisible();
	}

	public void selectPrevious() {
		if (filteredOptions.isEmpty()) return;
		selectedIndex = selectedIndex <= 0 ? filteredOptions.size() - 1 : selectedIndex - 1;
		ensureSelectedVisible();
	}

	public void selectFirst() {
		if (filteredOptions.isEmpty()) return;
		selectedIndex = 0;
		scrollOffset = 0;
	}

	public void selectLast() {
		if (filteredOptions.isEmpty()) return;
		selectedIndex = filteredOptions.size() - 1;
		ensureSelectedVisible();
	}

	private void ensureSelectedVisible() {
		if (selectedIndex < scrollOffset) {
			scrollOffset = selectedIndex;
		} else if (selectedIndex >= scrollOffset + numRows) {
			scrollOffset = selectedIndex - numRows + 1;
		}
	}

	// Getter methods for CommandOptionDialog
	public List<CommandOption> getFilteredOptions() {
		return filteredOptions;
	}

	public CommandOption getSelectedOption() {
		if (selectedIndex >= 0 && selectedIndex < filteredOptions.size()) {
			return filteredOptions.get(selectedIndex);
		}
		return null;
	}

	// Callback setter
	public void setOnCommandExecuted(Runnable callback) {
		this.onCommandExecuted = callback;
	}

	// Enhanced doCommand method that triggers callback
	public void doCommand(int index) {
		selectedIndex = index;
		if (index >= 0 && index < filteredOptions.size()) {
			filteredOptions.get(index).act();
			if (onCommandExecuted != null) {
				onCommandExecuted.run();
			}
		}
	}

	// Method to set minimum width
	public void setMinWidth(float minWidth) {
		this.minWidth = minWidth;
		updateBounds();
	}

	private void updateBounds() {
		int maxWidth = 0;
		for (CommandOption option : filteredOptions) {
			int width = graphicsPanel.getFontMetrics(font).stringWidth(option.getTitle()) + padding * 2;
			if (width > maxWidth) {
				maxWidth = width;
			}
		}
		bounds.size.x = Math.max(minWidth, maxWidth);
		bounds.size.y = Math.max(minHeight, numRows * itemHeight);
	}

	public void setOptions(List<CommandOption> newOptions) {
		this.allOptions = new ArrayList<>(newOptions);
		applyFilter();
		selectedIndex = -1;
		scrollOffset = 0;
		updateBounds();
	}

	public void addCommand(CommandOption command) {
		allOptions.add(command);
		applyFilter();
	}

	String lastTerm;

	public void setSearchTerm(String term) {
		// Replace hyphens with spaces and convert to lowercase

		if (!term.equals(lastTerm)) {
			this.searchTerm = term.toLowerCase().replace('-', ' ').trim();
			applyFilter();
			scrollOffset = 0;
			lastTerm = term;
			selectedIndex = -1;
		}
	}

//	private void applyFilter() {
//		filteredOptions = allOptions.stream().filter(option -> option.getTitle().toLowerCase().contains(searchTerm))
//				.collect(Collectors.toList());
//		updateBounds();
//		scroll = 0;
//
//	}

	@Override
	public void draw(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		Stroke saveStroke = g2d.getStroke();
		int hovered = getItemIndexAt(getCamera().getWorldMouse());
		try {
			// Calculate the width and height of the file explorer
			int maxWidth = 0;
			g2d.setFont(font);
			for (int i = 0; i < filteredOptions.size(); i++) {
				CommandOption item = filteredOptions.get(i);
				int width = g2d.getFontMetrics().stringWidth(item.getTitle()) + padding * 2;
				if (width > maxWidth) {
					maxWidth = width;
				}
			}

			// Set bounds size
			bounds.size.x = Math.max(minWidth, maxWidth);
			bounds.size.y = Math.max(minHeight, (numRows) * itemHeight);

			int displayedItems = Math.min(numRows, filteredOptions.size() - scrollOffset);
			for (int i = 0; i < displayedItems; i++) {
				int index = i + scrollOffset;
				String label = filteredOptions.get(index).getTitle().replace("-", " ").replace(".neu", "").replace("/", " : ");
				NeuUI.optionRow(g2d, i * itemHeight, bounds.getWidth(), itemHeight, capitalize(label),
						index == selectedIndex, hovered == index);
			}
		} finally {
			g2d.setFont(saveFont);
			g2d.setStroke(saveStroke);
		}
		selectedIndex = Math.max(-1, selectedIndex);
	}

	public String capitalize(String text) {
	    if (text == null || text.isEmpty()) {
	        return text;
	    }

	    StringBuilder result = new StringBuilder();
	    boolean newWord = true;  // Track if we're at the start of a new word
	    
	    for (int i = 0; i < text.length(); i++) {
	        char c = text.charAt(i);
	        
	        if (Character.isLetter(c)) {
	            // If it's a letter and start of new word, capitalize it
	            if (newWord) {
	                result.append(Character.toUpperCase(c));
	                newWord = false;
	            } else {
	                result.append(Character.toLowerCase(c));
	            }
	        } else {
	            // If it's not a letter, append it and mark the next character as start of new word
	            result.append(c);
	            newWord = true;
	        }
	    }

	    return result.toString();
	}

	@Override
	public void think(Float delta) {
		if (isHovered()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}

	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (isHovered() && button == ButtonType.LEFT) {
			int index = getItemIndexAt(getCamera().getWorldMouse());
			if (index != -1 && index < filteredOptions.size()) {
				doCommand(index);
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (isHovered()) {
			scrollOffset = Math.max(0, Math.min(filteredOptions.size() - numRows, scrollOffset - amount));
		}
	}

	private int getItemIndexAt(Vector2D mouse) {
		Vector2D trueMouse = getCamera().getWorldMouse();
		if (bounds.contains(trueMouse)) {
			int relativeY = (int) (trueMouse.y - bounds.getY());
			int rowIndex = relativeY / itemHeight;
			return scrollOffset + rowIndex;
		}
		return -1;
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void onFocus() {
		// TODO Auto-generated method stub
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// TODO Auto-generated method stub
	}

	public void clearCommands() {
		allOptions.clear();
		filteredOptions.clear();
	}

	private int calculateRelevanceScore(String title, String searchTerm) {
		String normalizedTitle = title.toLowerCase().replace('-', ' ');

		// Exact match gets highest score
		if (normalizedTitle.equals(searchTerm)) {
			return 1000;
		}

		// Starts with search term gets second highest score
		if (normalizedTitle.startsWith(searchTerm)) {
			return 500;
		}

		// Contains whole word match gets third highest score
		String[] words = normalizedTitle.split("\\s+");
		for (String word : words) {
			if (word.equals(searchTerm)) {
				return 200;
			}
		}

		// Contains the search term gets lowest positive score
		if (normalizedTitle.contains(searchTerm)) {
			return 100;
		}

		return 0;
	}

	private void applyFilter() {
		// First, filter the options
		filteredOptions = allOptions.stream()
				.filter(option -> option.getTitle().toLowerCase().replace('-', ' ').contains(searchTerm))
				.collect(Collectors.toList());

		// If there's a search term, sort by relevance
		if (!searchTerm.isEmpty()) {
			filteredOptions.sort((a, b) -> {
				int scoreA = calculateRelevanceScore(a.getTitle(), searchTerm);
				int scoreB = calculateRelevanceScore(b.getTitle(), searchTerm);

				// If scores are equal, fall back to alphabetical order
				if (scoreA == scoreB) {
					return alphabeticalSorter.compare(a, b);
				}

				return Integer.compare(scoreB, scoreA); // Higher score first
			});
		} else {
			// If no search term, sort alphabetically
			filteredOptions.sort(alphabeticalSorter);
		}

		updateBounds();
		scrollOffset = 0;
	}
}