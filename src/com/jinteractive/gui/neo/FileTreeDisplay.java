package com.jinteractive.gui.neo;

import java.awt.Font;
import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import javax.swing.JMenuItem;

import com.jinteractive.main.GraphicsPanel;

/**
 * FileTreeDisplay - A specialized TreeDisplay that automatically loads and
 * displays files and folders from a specified directory on the file system.
 */
public class FileTreeDisplay extends TreeDisplay {
	private static final long serialVersionUID = 1L;

	private String rootDirectory;
	private boolean showHiddenFiles = false;
	private boolean sortFoldersFirst = true;
	private List<String> fileFilters = new ArrayList<>(); // Extensions to show (empty = show all)
	private int maxDepth = 3; // Default depth limit to prevent huge trees

	// File watching
	private boolean autoRefresh = false;
	private long lastRefreshTime = 0;
	private static final long REFRESH_INTERVAL = 5000; // 5 seconds

	// Store full paths for selected items (since we can't modify parent's TreeNode)
	private final Map<String, String> treePathToFilePath = new HashMap<>();

	/**
	 * Create a FileTreeDisplay with full customization
	 */
	public FileTreeDisplay(GraphicsPanel graphicsPanel, String label, Font font, int width, int height,
			String directoryPath) {
		super(graphicsPanel, label, font, width, height);
		this.rootDirectory = directoryPath;

		// Add file-specific context menu items
		setupFileContextMenu();

		// Load the directory
		//if (directoryPath != null && !directoryPath.isEmpty()) {
			loadDirectory(directoryPath);
		//}
	}

	/**
	 * Simple constructor - just specify directory
	 */
	public FileTreeDisplay(GraphicsPanel graphicsPanel, String directoryPath) {
		this(graphicsPanel, new File(directoryPath).getName(), null, 300, 400, directoryPath);
	}

	/**
	 * Constructor with custom size
	 */
	public FileTreeDisplay(GraphicsPanel graphicsPanel, String directoryPath, int width, int height) {
		this(graphicsPanel, new File(directoryPath).getName(), null, width, height, directoryPath);
	}

	private void setupFileContextMenu() {
		// Clear existing menu and add file-specific items
		contextMenu.removeAll();

		JMenuItem refreshItem = new JMenuItem("Refresh");
		refreshItem.addActionListener(e -> refresh());
		contextMenu.add(refreshItem);

		JMenuItem openLocationItem = new JMenuItem("Open in Explorer");
		openLocationItem.addActionListener(e -> openInExplorer());
		contextMenu.add(openLocationItem);

		contextMenu.addSeparator();

		JMenuItem toggleHiddenItem = new JMenuItem("Toggle Hidden Files");
		toggleHiddenItem.addActionListener(e -> toggleHiddenFiles());
		contextMenu.add(toggleHiddenItem);

		JMenuItem changeRootItem = new JMenuItem("Change Root Directory");
		changeRootItem.addActionListener(e -> changeRootDirectory());
		contextMenu.add(changeRootItem);

		contextMenu.addSeparator();

		// Keep the original expand/collapse items
		JMenuItem expandAllItem = new JMenuItem("Expand All");
		expandAllItem.addActionListener(e -> expandAll());
		contextMenu.add(expandAllItem);

		JMenuItem collapseAllItem = new JMenuItem("Collapse All");
		collapseAllItem.addActionListener(e -> collapseAll());
		contextMenu.add(collapseAllItem);
	}

	/**
	 * Load files from the specified directory
	 */
	public void loadDirectory(String directoryPath) {
		
		this.rootDirectory = directoryPath;
		treePathToFilePath.clear();

		
		// Validate directory
		Path path = Paths.get(directoryPath);
		if (!Files.exists(path) || !Files.isDirectory(path)) {
			showError("Invalid directory: " + directoryPath);
			return;
		}

		// Load asynchronously to avoid blocking UI

		try {
			loadDirectorySync(path);
		} catch (Exception e) {
			showError("Error loading directory: " + e.getMessage());
			e.printStackTrace();
		}

	}

	private void loadDirectorySync(Path rootPath) throws IOException {
		// Clear the tree first
		// We'll build the tree structure using the parent class's addNode method
		clearTree();

		// Build the tree structure by walking the file system
		buildTreeFromPath(rootPath, "", 0);
	}

	private void buildTreeFromPath(Path currentPath, String treePath, int depth) {
		
		if (maxDepth >= 0 && depth >= maxDepth) {
			return;
		}

		try {
			if (!Files.isDirectory(currentPath)) {
				return;
			}

			List<Path> entries = new ArrayList<>();
			try (DirectoryStream<Path> stream = Files.newDirectoryStream(currentPath)) {
				for (Path entry : stream) {
					if (shouldIncludeFile(entry)) {
						entries.add(entry);
					}
				}
			}

			// Sort entries
			entries.sort((p1, p2) -> {
				// Folders first if enabled
				if (sortFoldersFirst) {
					boolean p1IsDir = Files.isDirectory(p1);
					boolean p2IsDir = Files.isDirectory(p2);
					if (p1IsDir != p2IsDir) {
						return p1IsDir ? -1 : 1;
					}
				}
				return p1.getFileName().toString().compareToIgnoreCase(p2.getFileName().toString());
			});

			// Add entries to tree
			for (Path entry : entries) {
				String entryName = entry.getFileName().toString();
				String entryTreePath = treePath.isEmpty() ? entryName : treePath + "/" + entryName;

				// Store the mapping from tree path to file path
				treePathToFilePath.put(entryTreePath, entry.toString());

				// Add node to tree
				addNode(entryTreePath);

				// Recursively add subdirectories
				if (Files.isDirectory(entry)) {
					buildTreeFromPath(entry, entryTreePath, depth + 1);
				}
			}

		} catch (IOException e) {
			// Add error node
			String errorPath = treePath.isEmpty() ? "Error" : treePath + "/Error: " + e.getMessage();
			addNode(errorPath);
		}
	}

	private boolean shouldIncludeFile(Path path) {
		String fileName = path.getFileName().toString();

		// Check hidden files
		if (!showHiddenFiles && fileName.startsWith(".")) {
			return false;
		}

		// Check file filters (only apply to files, not directories)
		if (!fileFilters.isEmpty() && Files.isRegularFile(path)) {
			String extension = getFileExtension(fileName);
			return fileFilters.contains(extension.toLowerCase());
		}

		return true;
	}

	private String getFileExtension(String filename) {
		int lastDot = filename.lastIndexOf('.');
		if (lastDot > 0 && lastDot < filename.length() - 1) {
			return filename.substring(lastDot + 1).toLowerCase();
		}
		return "";
	}

	@Override
	public void think(Float delta) {
		super.think(delta);

		// Auto-refresh if enabled
		if (autoRefresh && System.currentTimeMillis() - lastRefreshTime > REFRESH_INTERVAL) {
			refresh();
			lastRefreshTime = System.currentTimeMillis();
		}
	}

	// Public API methods

	/**
	 * Refresh the tree by reloading the directory
	 */
	public void refresh() {
		if (rootDirectory != null) {
			String selectedPath = getSelectedFilePath();
			loadDirectory(rootDirectory);

			// Try to restore selection after a delay (since loading is async)
			if (selectedPath != null) {
				CompletableFuture.runAsync(() -> {
					try {
						Thread.sleep(100); // Give loading time to complete
						setSelectedFilePath(selectedPath);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				});
			}
		}
	}

	/**
	 * Get the full file system path of the selected item
	 */
	public String getSelectedFilePath() {
		String treePath = (String) super.getValue();
		if (treePath != null) {
			return treePathToFilePath.get(treePath);
		}
		return null;
	}

	/**
	 * Select a node by its full file system path
	 */
	public void setSelectedFilePath(String fullPath) {
		// Find the tree path that corresponds to this file path
		for (Map.Entry<String, String> entry : treePathToFilePath.entrySet()) {
			if (fullPath.equals(entry.getValue())) {
				super.setValue(entry.getKey());
				break;
			}
		}
	}

	/**
	 * Set whether to show hidden files (files starting with .)
	 */
	public void setShowHiddenFiles(boolean show) {
		if (this.showHiddenFiles != show) {
			this.showHiddenFiles = show;
			refresh();
		}
	}

	public boolean isShowHiddenFiles() {
		return showHiddenFiles;
	}

	/**
	 * Set file filters (only show files with these extensions)
	 * 
	 * @param extensions List of extensions without dots (e.g., ["java", "txt"])
	 */
	public void setFileFilters(String... extensions) {
		this.fileFilters.clear();
		this.fileFilters.addAll(Arrays.asList(extensions));
		refresh();
	}

	/**
	 * Clear all file filters (show all files)
	 */
	public void clearFileFilters() {
		if (!fileFilters.isEmpty()) {
			fileFilters.clear();
			refresh();
		}
	}

	/**
	 * Set maximum directory depth to scan (-1 for unlimited, but be careful!)
	 */
	public void setMaxDepth(int depth) {
		if (this.maxDepth != depth) {
			this.maxDepth = depth;
			refresh();
		}
	}

	public int getMaxDepth() {
		return maxDepth;
	}

	/**
	 * Set whether to automatically refresh the tree periodically
	 */
	public void setAutoRefresh(boolean enabled) {
		this.autoRefresh = enabled;
		if (enabled) {
			lastRefreshTime = System.currentTimeMillis();
		}
	}

	public boolean isAutoRefresh() {
		return autoRefresh;
	}

	/**
	 * Get the root directory being displayed
	 */
	public String getRootDirectory() {
		return rootDirectory;
	}

	/**
	 * Set whether folders should be sorted before files
	 */
	public void setSortFoldersFirst(boolean sortFoldersFirst) {
		if (this.sortFoldersFirst != sortFoldersFirst) {
			this.sortFoldersFirst = sortFoldersFirst;
			refresh();
		}
	}

	public boolean isSortFoldersFirst() {
		return sortFoldersFirst;
	}

	// Context menu actions

	private void toggleHiddenFiles() {
		setShowHiddenFiles(!showHiddenFiles);
	}

	private void changeRootDirectory() {
		HostDialogs.input("Root Directory", "Enter new root directory path", rootDirectory, newPath -> {
			if (newPath != null && !newPath.isBlank())
				loadDirectory(newPath.trim());
		});
	}

	private void openInExplorer() {
		String pathToOpen = getSelectedFilePath();
		if (pathToOpen == null) {
			pathToOpen = rootDirectory;
		}

		try {
			String os = System.getProperty("os.name").toLowerCase();
			if (os.contains("windows")) {
				Runtime.getRuntime().exec("explorer.exe /select," + pathToOpen);
			} else if (os.contains("mac")) {
				Runtime.getRuntime().exec("open -R " + pathToOpen);
			} else {
				// Linux/Unix - open parent directory
				File file = new File(pathToOpen);
				String dirToOpen = file.isDirectory() ? pathToOpen : file.getParent();
				Runtime.getRuntime().exec("xdg-open " + dirToOpen);
			}
		} catch (IOException e) {
			showError("Could not open file explorer: " + e.getMessage());
		}
	}

	private void showError(String message) {
		System.err.println("FileTreeDisplay Error: " + message);
		// Could also show a visual error indicator in the tree
	}

	@Override
	public Object getValue() {
		// Return full file path instead of tree path
		return getSelectedFilePath();
	}

	@Override
	public void setValue(Object value) {

		if (value instanceof String) {
			String path = (String) value;

			// If it's a directory path, change root
			Path pathObj = Paths.get(path);
			if (Files.exists(pathObj) && Files.isDirectory(pathObj)) {
				loadDirectory(path);
			} else if (Files.exists(pathObj)) {
				// Otherwise try to select the file
				setSelectedFilePath(path);
			} else {
				// Try as tree path
				super.setValue(path);
			}
		}
	}

	/**
	 * Convenience method to get selected file as File object
	 */
	public File getSelectedFile() {
		String path = getSelectedFilePath();
		return path != null ? new File(path) : null;
	}

	/**
	 * Check if selected item is a directory
	 */
	public boolean isSelectedDirectory() {
		File file = getSelectedFile();
		return file != null && file.isDirectory();
	}

	/**
	 * Check if selected item is a file
	 */
	public boolean isSelectedFile() {
		File file = getSelectedFile();
		return file != null && file.isFile();
	}
}