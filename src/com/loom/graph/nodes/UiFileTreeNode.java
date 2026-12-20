package com.loom.graph.nodes;

import java.awt.Font;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.gui.neo.FileTreeDisplay;

public class UiFileTreeNode extends BaseUINode {
    {
        nodeDescription = "Creates a hierarchical directory tree with hidden-file, depth, filter, refresh, and folder-sort options. Publishes selected-file metadata and events for selection, expansion, and collapse.";
    }


    public UiFileTreeNode(Graph graph) {
        super(graph, true);
        
        // Core attributes
        addAttribute(new Attribute(this, String.class, "directory", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
        
        // Size attributes
        addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
        
        // Display options
        addAttribute(new Attribute(this, Boolean.class, "show hidden files", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "sort folders first", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "auto refresh", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "max depth", IOState.INPUT, false));
        
        // File filtering
        addAttribute(new Attribute(this, String.class, "file filters", IOState.INPUT, false));
        
        // Callback output attributes (event triggers)
        addAttribute(new Attribute(this, Boolean.class, "onFileSelected", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "onFolderSelected", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "onSelectionChanged", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "onFolderExpanded", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "onFolderCollapsed", IOState.OUTPUT, false));
        
        // Data output attributes (information about selections)
        addAttribute(new Attribute(this, String.class, "selectedPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "selectedFileName", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "selectedFileExtension", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "selectedFileParent", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "isSelectedFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "isSelectedFolder", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "selectedFileSize", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("directory").setValue(System.getProperty("user.home")); // Default to user home
        getAttribute("label").setValue(""); // Will auto-generate from directory name if empty
        getAttribute("width").setValue(350);
        getAttribute("height").setValue(400);
        getAttribute("show hidden files").setValue(false);
        getAttribute("sort folders first").setValue(true);
        getAttribute("auto refresh").setValue(false);
        getAttribute("max depth").setValue(3);
        getAttribute("file filters").setValue(""); // Empty = show all files
    }

    @Override
    public void execute() {
        // Get attribute values
        String directory = getAttributeValueAs("directory", String.class);
        String label = getAttributeValueAs("label", String.class);
        Number width = getAttributeValueAs("width", Number.class);
        Number height = getAttributeValueAs("height", Number.class);
        Boolean showHiddenFiles = getAttributeValueAs("show hidden files", Boolean.class);
        Boolean sortFoldersFirst = getAttributeValueAs("sort folders first", Boolean.class);
        Boolean autoRefresh = getAttributeValueAs("auto refresh", Boolean.class);
        Number maxDepth = getAttributeValueAs("max depth", Number.class);
        String fileFilters = getAttributeValueAs("file filters", String.class);
        Font font = getAttributeValueAs("font", Font.class);
        
        // Get descendant nodes for each callback
        ArrayList<Node> fileSelectedDescendants = getGraph().getAllDescendants(getAttribute("onFileSelected"));
        ArrayList<Node> folderSelectedDescendants = getGraph().getAllDescendants(getAttribute("onFolderSelected"));
        ArrayList<Node> selectionChangedDescendants = getGraph().getAllDescendants(getAttribute("onSelectionChanged"));
        ArrayList<Node> folderExpandedDescendants = getGraph().getAllDescendants(getAttribute("onFolderExpanded"));
        ArrayList<Node> folderCollapsedDescendants = getGraph().getAllDescendants(getAttribute("onFolderCollapsed"));
        
        // Validate directory
        if (directory == null || directory.trim().isEmpty()) {
            directory = ".";
        }
        
        System.out.println(directory);
        
        // Create the file tree display
        FileTreeDisplay fileTreeDisplay = new FileTreeDisplay(
            getGraphicsPanel(),
            label,
            font,
            width.intValue(),
            height.intValue(),
            directory
        );
        
        // Configure display options
        if (showHiddenFiles != null) {
            fileTreeDisplay.setShowHiddenFiles(showHiddenFiles);
        }
        
        if (sortFoldersFirst != null) {
            fileTreeDisplay.setSortFoldersFirst(sortFoldersFirst);
        }
        
        if (autoRefresh != null) {
            fileTreeDisplay.setAutoRefresh(autoRefresh);
        }
        
        if (maxDepth != null) {
            fileTreeDisplay.setMaxDepth(maxDepth.intValue());
        }
        
        // Set file filters if provided
        if (fileFilters != null && !fileFilters.trim().isEmpty()) {
            String[] filters = parseFileFilters(fileFilters);
            if (filters.length > 0) {
                fileTreeDisplay.setFileFilters(filters);
            }
        }
        
        // Store reference for callbacks
        Node thisNode = this;
        String lastSelectedPath = null;
        
        // Add to graph and set as output
        getGraph().createdDisplays.add(fileTreeDisplay);
        setUIOutput(fileTreeDisplay);
        
        super.execute();
        
        // Monitor for selection changes and trigger callbacks
        while (getGraph().isRunning && !fileTreeDisplay.isDestroyed()) {
            try {
                String currentSelectedPath = (String) fileTreeDisplay.getValue();
                
                // Check if selection has changed
                if (!java.util.Objects.equals(lastSelectedPath, currentSelectedPath)) {
                    if (currentSelectedPath != null) {
                        // Update data attributes with selected file info
                        updateSelectedFileInfo(currentSelectedPath);
                        
                        // Determine what type of selection occurred
                        File selectedFile = new File(currentSelectedPath);
                        boolean isFile = selectedFile.isFile();
                        boolean isFolder = selectedFile.isDirectory();
                        
                        // Trigger appropriate callbacks
                        if (isFile && !fileSelectedDescendants.isEmpty()) {
                        	triggerDescendants(fileSelectedDescendants, "onFileSelected", thisNode);
                        }
                        
                        if (isFolder && !folderSelectedDescendants.isEmpty()) {
                        	triggerDescendants(folderSelectedDescendants, "onFolderSelected", thisNode);
                        }
                        
                        if (!selectionChangedDescendants.isEmpty()) {
                        	triggerDescendants(selectionChangedDescendants, "onSelectionChanged", thisNode);
                        }
                    }
                    
                    lastSelectedPath = currentSelectedPath;
                }
                
                Thread.sleep(50); // Check every 50ms for selection changes
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                System.err.println("Error in UIFileTreeNode monitoring: " + e.getMessage());
            }
        }
    }
    
    /**
     * Update output attributes with information about the selected file
     */
    private void updateSelectedFileInfo(String filePath) {
        if (filePath == null) {
            // Clear all selection info
            getAttribute("selectedPath").setValue(null);
            getAttribute("selectedFileName").setValue(null);
            getAttribute("selectedFileExtension").setValue(null);
            getAttribute("selectedFileParent").setValue(null);
            getAttribute("isSelectedFile").setValue(false);
            getAttribute("isSelectedFolder").setValue(false);
            getAttribute("selectedFileSize").setValue(0L);
            return;
        }
        
        File file = new File(filePath);
        
        // Basic file info
        getAttribute("selectedPath").setValue(filePath);
        getAttribute("selectedFileName").setValue(file.getName());
        getAttribute("selectedFileParent").setValue(file.getParent());
        getAttribute("isSelectedFile").setValue(file.isFile());
        getAttribute("isSelectedFolder").setValue(file.isDirectory());
        
        // File extension
        String fileName = file.getName();
        String extension = "";
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot > 0 && lastDot < fileName.length() - 1) {
            extension = fileName.substring(lastDot + 1).toLowerCase();
        }
        getAttribute("selectedFileExtension").setValue(extension);
        
        // File size (for files only)
        long fileSize = file.isFile() ? file.length() : 0L;
        getAttribute("selectedFileSize").setValue(fileSize);
    }
    
   
    
    /**
     * Check if all descendants are done executing
     */
    private boolean areDescendantsDone(ArrayList<Node> descendants) {
        for (Node n : descendants) {
            if (n != this && (n.calculating || !n.complete)) {
                return false;
            }
        }
        return true;
    }
    
    /**
     * Parse file filters from string input
     * Supports comma-separated extensions: "java,txt,md" or "java, txt, md"
     */
    private String[] parseFileFilters(String filtersStr) {
        if (filtersStr == null || filtersStr.trim().isEmpty()) {
            return new String[0];
        }
        
        // Split by comma and clean up
        String[] parts = filtersStr.split(",");
        String[] filters = new String[parts.length];
        
        for (int i = 0; i < parts.length; i++) {
            String filter = parts[i].trim();
            // Remove leading dot if present
            if (filter.startsWith(".")) {
                filter = filter.substring(1);
            }
            filters[i] = filter.toLowerCase();
        }
        
        return filters;
    }
    

    
    /**
     * Get the currently selected file path from the tree display
     * This can be called after execute() to get the selected item
     */
    public String getSelectedPath() {
        try {
            Object uiOutput = getUIOutput();
            if (uiOutput instanceof FileTreeDisplay) {
                FileTreeDisplay display = (FileTreeDisplay) uiOutput;
                return (String) display.getValue();
            }
        } catch (Exception e) {
            System.err.println("Error getting selected path: " + e.getMessage());
        }
        return null;
    }
    
    /**
     * Set the selected file path in the tree display
     * This can be called after execute() to programmatically select an item
     */
    public void setSelectedPath(String path) {
        try {
            Object uiOutput = getUIOutput();
            if (uiOutput instanceof FileTreeDisplay) {
                FileTreeDisplay display = (FileTreeDisplay) uiOutput;
                display.setValue(path);
                
                // Update output attributes
                updateSelectedFileInfo(path);
            }
        } catch (Exception e) {
            System.err.println("Error setting selected path: " + e.getMessage());
        }
    }
    
    /**
     * Refresh the file tree display
     */
    public void refresh() {
        try {
            Object uiOutput = getUIOutput();
            if (uiOutput instanceof FileTreeDisplay) {
                FileTreeDisplay display = (FileTreeDisplay) uiOutput;
                display.refresh();
            }
        } catch (Exception e) {
            System.err.println("Error refreshing file tree: " + e.getMessage());
        }
    }
}