package com.neoloom.gui;

import java.awt.event.KeyEvent;

import com.jinteractive.gui.Column;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.Row.Alignment;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.gui.neo.CodeEditorDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

/**
 * Enhanced CommandOptionDialog with improved keyboard navigation and
 * Spotlight-like interaction.
 */
public class CommandOptionDialog extends Column {
	CodeEditorDisplay commandInput;
	CommandOptionsDisplay commandsDisplay;
	private String lastSearchTerm = "";
	Column commandsColumn;
	// Enhanced keyboard navigation
	private boolean navigationMode = false;

	public CommandOptionDialog(GraphicsPanel panel) {
		super(panel, panel.getCamera(1));
		add(SpaceDisplay.create(this, 1, 2));
		setCamera(panel.getCamera(1));

		commandInput = new CodeEditorDisplay(panel, "", 50, 1, Fonts.FONT_SMALL) {
			@Override
			public void keyPressed(KeyEvent e) {
				if (!isFocused())
					return;

				// Handle enhanced keyboard navigation
				handleKeyboardNavigation(e);

				// Let the base class handle typing
				if (!e.isConsumed()) {
					super.keyPressed(e);
				}
			}
		};
		Row row = Row.wrap(commandInput);
		row.alignment = Alignment.CENTER;
		add(row);
		commandsColumn = new Column(panel, getCamera());
		commandsDisplay = new CommandOptionsDisplay(panel, 12);

		// Set callback to hide dialog when command is executed
		commandsDisplay.setOnCommandExecuted(() -> hide());
		row = Row.wrap(commandsDisplay);
		row.alignment = Alignment.CENTER;

		// addContentChild(SpaceDisplay.create(this, 1, 1));
		commandsColumn.add(row);
		// addContentChild(SpaceDisplay.create(this, 1, 15));
	}

	private void handleKeyboardNavigation(KeyEvent e) {
		int keyCode = e.getKeyCode();
		boolean ctrlPressed = e.isControlDown();
		boolean shiftPressed = e.isShiftDown();

		switch (keyCode) {
		case KeyEvent.VK_DOWN:
			e.consume();
			if (ctrlPressed) {
				commandsDisplay.selectLast();
			} else {
				commandsDisplay.selectNext();
			}
			navigationMode = true;
			break;

		case KeyEvent.VK_UP:
			e.consume();
			if (ctrlPressed) {
				commandsDisplay.selectFirst();
			} else {
				commandsDisplay.selectPrevious();
			}
			navigationMode = true;
			break;

		case KeyEvent.VK_PAGE_DOWN:
			e.consume();
			// Jump by several items
			for (int i = 0; i < 5; i++) {
				commandsDisplay.selectNext();
			}
			navigationMode = true;
			break;

		case KeyEvent.VK_PAGE_UP:
			e.consume();
			// Jump by several items
			for (int i = 0; i < 5; i++) {
				commandsDisplay.selectPrevious();
			}
			navigationMode = true;
			break;

		case KeyEvent.VK_HOME:
			e.consume();
			commandsDisplay.selectFirst();
			navigationMode = true;
			break;

		case KeyEvent.VK_END:
			e.consume();
			commandsDisplay.selectLast();
			navigationMode = true;
			break;

		case KeyEvent.VK_ENTER:
			e.consume();
			executeSelectedCommand();
			break;

		case KeyEvent.VK_ESCAPE:
			e.consume();
			if (navigationMode) {
				// First escape clears navigation mode
				navigationMode = false;
				commandInput.takeFocus();
			} else {
				// Second escape closes dialog
				hide();
			}
			break;

		case KeyEvent.VK_TAB:
			e.consume();
			if (shiftPressed) {
				commandsDisplay.selectPrevious();
			} else {
				commandsDisplay.selectNext();
			}
			navigationMode = true;
			break;

		// Number keys for quick selection (1-9)
		case KeyEvent.VK_1:
		case KeyEvent.VK_2:
		case KeyEvent.VK_3:
		case KeyEvent.VK_4:
		case KeyEvent.VK_5:
		case KeyEvent.VK_6:
		case KeyEvent.VK_7:
		case KeyEvent.VK_8:
		case KeyEvent.VK_9:
			if (ctrlPressed || e.isAltDown()) {
				e.consume();
				int index = keyCode - KeyEvent.VK_1; // 0-based index
				if (index < commandsDisplay.getFilteredOptions().size()) {
					commandsDisplay.selectedIndex = index;
					executeSelectedCommand();
				}
			}
			break;

		// Special shortcuts
		case KeyEvent.VK_F1:
			e.consume();
			showHelp();
			break;

		default:
			// Reset navigation mode when typing
			if (Character.isLetterOrDigit(e.getKeyChar()) || keyCode == KeyEvent.VK_BACK_SPACE
					|| keyCode == KeyEvent.VK_DELETE || keyCode == KeyEvent.VK_SPACE) {
				navigationMode = false;
			}
			break;
		}
	}

	private void executeSelectedCommand() {
		CommandOption selectedOption = commandsDisplay.getSelectedOption();
		if (selectedOption != null) {
			selectedOption.act();
			hide();
		}
	}

	private void showHelp() {
		// Could show a help overlay or tooltip
		// For now, just print to console
		System.out.println("Command Palette Help:");
		System.out.println("↑/↓ - Navigate");
		System.out.println("Ctrl+↑/↓ - First/Last");
		System.out.println("Page Up/Down - Jump");
		System.out.println("Enter - Execute");
		System.out.println("Escape - Close");
		System.out.println("Ctrl+1-9 - Quick select");
		System.out.println("Tab/Shift+Tab - Navigate");
	}

	public void addCommand(CommandOption command) {
		commandsDisplay.addCommand(command);
	}

	public void clearFileNameInput() {
		commandInput.setValue("");
		lastSearchTerm = "";
	}

	@Override
	public void think(Float delta) {
		super.think(delta);
		maximumHeight = -1;
		minimumHeight = -1;
		commandsColumn.maximumHeight = 500;
		commandsColumn.minimumHeight = 500;
		commandsColumn.clipBounds = false;
		commandsColumn.scrollable = true;
		commandsColumn.bounds.position.x = bounds.getX();
		commandsColumn.bounds.position.y = bounds.getY() + bounds.getHeight();
		// Update search term and display
		String currentSearchTerm = commandInput.getValue().toString().trim();
		if (!currentSearchTerm.equals(lastSearchTerm)) {
			// commandsDisplay.setMinWidth(Math.max(400, commandInput.bounds.size.x));
			commandsDisplay.setSearchTerm(currentSearchTerm);
			lastSearchTerm = currentSearchTerm;

			// Auto-select first item when search changes (unless in navigation mode)
			if (!navigationMode && !commandsDisplay.getFilteredOptions().isEmpty()) {
				commandsDisplay.selectedIndex = 0;
			}
		}
	}

	public void clearCommands() {
		commandsDisplay.clearCommands();
	}

	@Override
	public void mouseDown(Vector2D mouse, ButtonType button) {
		super.mouseDown(mouse, button);
		if (!bounds.contains(getCamera().getWorldMouse())) {
			hide();
		}
	}

	// Method to add different types of commands
	public void addNodeCommand(String className, String displayName, String description) {
		CommandOption nodeCommand = new NodeCommandOption(className, displayName, description);
		addCommand(nodeCommand);
	}

	public void addModuleCommand(String filePath, String displayName) {
		CommandOption moduleCommand = new ModuleCommandOption(filePath, displayName);
		addCommand(moduleCommand);
	}

	public void addMacroCommand(String macroName, String description, Runnable action) {
		CommandOption macroCommand = new MacroCommandOption(macroName, description, action);
		addCommand(macroCommand);
	}

	public void addSystemCommand(String commandName, String description, Runnable action) {
		CommandOption systemCommand = new SystemCommandOption(commandName, description, action);
		addCommand(systemCommand);
	}

	public void addAICommand(String commandName, String description, Runnable action) {
		CommandOption aiCommand = new AICommandOption(commandName, description, action);
		addCommand(aiCommand);
	}

	// Concrete command implementations
	private class NodeCommandOption extends CommandOption {
		private String className;

		public NodeCommandOption(String className, String displayName, String description) {
			super(displayName, description, ActionCategory.NODES, ActionPriority.NORMAL);
			this.className = className;
			setKeywords("node create add " + displayName.toLowerCase());
		}

		@Override
		public void execute() {
			Neu.mainNodeGraph.createHistoricRecord(true);
			Vector2D position = Neu.neu.cameras.get(0).getWorldMouse().clone()
					.add(new Vector2D(Math.random() * 100 - 50, Math.random() * 100 - 50));

			// Handle special module node types
			if (className.equals("module-input")) {
				new com.neoloom.main.NeuNode(Neu.neu, Neu.mainNodeGraph, position,
						(com.loom.graph.Node) new com.loom.graph.nodes.ModuleInputNode(Neu.mainNodeGraph.graph, "",
								String.class));
			} else if (className.equals("module-output")) {
				new com.neoloom.main.NeuNode(Neu.neu, Neu.mainNodeGraph, position,
						(com.loom.graph.Node) new com.loom.graph.nodes.ModuleOutputNode(Neu.mainNodeGraph.graph, "",
								String.class));
			} else {
				// Regular node creation
				new com.neoloom.main.NeuNode(Neu.neu, Neu.mainNodeGraph, position,
						(com.loom.graph.Node) com.loom.NodeLoader.createNewNode(className, Neu.mainNodeGraph.graph));
			}
		}
	}

	private class ModuleCommandOption extends CommandOption {
		private String filePath;

		public ModuleCommandOption(String filePath, String displayName) {
			super(displayName, "Import module: " + displayName, ActionCategory.MODULES, ActionPriority.NORMAL);
			this.filePath = filePath;
			setKeywords("module import " + displayName.toLowerCase());
		}

		@Override
		public void execute() {
			Neu.neu.importModule(filePath, Neu.neu.cameras.get(0).getWorldMouse().clone());
		}
	}

	private class MacroCommandOption extends CommandOption {
		private Runnable action;

		public MacroCommandOption(String name, String description, Runnable action) {
			super(name, description, ActionCategory.MACROS, ActionPriority.NORMAL);
			this.action = action;
			setKeywords("macro script " + name.toLowerCase());
		}

		@Override
		public void execute() {
			if (action != null) {
				action.run();
			}
		}
	}

	private class SystemCommandOption extends CommandOption {
		private Runnable action;

		public SystemCommandOption(String name, String description, Runnable action) {
			super(name, description, ActionCategory.SYSTEM, ActionPriority.HIGH);
			this.action = action;
			setKeywords("system command " + name.toLowerCase());
		}

		@Override
		public void execute() {
			if (action != null) {
				action.run();
			}
		}
	}

	private class AICommandOption extends CommandOption {
		private Runnable action;

		public AICommandOption(String name, String description, Runnable action) {
			super(name, description, ActionCategory.AI_ACTIONS, ActionPriority.HIGH);
			this.action = action;
			setKeywords("ai artificial intelligence " + name.toLowerCase());
			setShortcut("⌘AI");
		}

		@Override
		public void execute() {
			if (action != null) {
				action.run();
			}
		}
	}

	boolean showing;

	public void hide() {
		showing = false;
		bounds.position.x = -1000000;
		bounds.position.y = -1000000;
	}

	public void show() {
		commandInput.takeFocus();
		commandInput.selectAll();
		navigationMode = false;
		bounds.position.x = -bounds.size.x / 2;
		bounds.position.y = -bounds.size.y / 2;
		showing = true;

		// Reset to first item when showing
		if (!commandsDisplay.getFilteredOptions().isEmpty()) {
			commandsDisplay.selectedIndex = 0;
		}

	}
}
