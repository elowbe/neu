# Table Display Components

This document provides comprehensive documentation for the `SortableTableDisplay` and `FileBrowserDisplay` components.

## Overview

Two powerful table-based display components have been created to handle different data presentation needs:

1. **SortableTableDisplay** - A robust base class for creating sortable, interactive tables
2. **FileBrowserDisplay** - A specialized file browser built on top of SortableTableDisplay

Both components follow the existing codebase patterns and integrate seamlessly with the GraphicsPanel system.

## SortableTableDisplay

### Features

- **Sortable Columns**: Click column headers to sort data (ascending/descending)
- **Multi-Row Selection**: Select single or multiple rows with Ctrl/Shift
- **Column Resizing**: Drag column borders to resize
- **Keyboard Navigation**: Arrow keys, Home/End, Page Up/Down
- **Context Menu**: Right-click for copy, select all, sorting options
- **Scrollable Content**: Large datasets with smooth scrolling
- **Customizable Rendering**: Override cell drawing for custom display

### Basic Usage

```java
// Create the display
SortableTableDisplay table = new SortableTableDisplay(graphicsPanel, "My Table", font);

// Set up columns
table.addColumn("Name", 150, ColumnAlignment.LEFT, true);
table.addColumn("Score", 80, ColumnAlignment.RIGHT, true);
table.addColumn("Date", 120, ColumnAlignment.CENTER, true);

// Add data
table.addRow("Alice", "95", "2024-01-15");
table.addRow("Bob", "87", "2024-01-20");

// Handle events
table.callback = new SortableTableDisplay.TableCallback() {
    @Override
    public void onRowSelected(int[] selectedIndices) {
        System.out.println("Selected " + selectedIndices.length + " rows");
    }
    
    @Override
    public void onRowDoubleClicked(int rowIndex) {
        System.out.println("Double-clicked row " + rowIndex);
    }
};
```

### Advanced Features

#### Custom Cell Rendering

Override `drawCell()` to customize how cells are displayed:

```java
@Override
protected void drawCell(Graphics2D g2d, String value, int x, int y, int width, int height, 
                       ColumnAlignment alignment, TableRow row, int columnIndex) {
    // Custom coloring based on data
    if (columnIndex == 1) { // Score column
        int score = Integer.parseInt(value);
        if (score >= 90) {
            g2d.setColor(Color.GREEN);
        } else if (score >= 80) {
            g2d.setColor(Color.YELLOW);
        } else {
            g2d.setColor(Color.RED);
        }
    }
    
    super.drawCell(g2d, value, x, y, width, height, alignment, row, columnIndex);
}
```

#### Custom Sorting

Override `createComparator()` for specialized sorting:

```java
@Override
protected Comparator<TableRow> createComparator(int columnIndex, boolean ascending) {
    if (columnIndex == 2) { // Date column
        return (row1, row2) -> {
            // Custom date parsing and comparison
            Date date1 = parseDate(row1.getCellValue(columnIndex));
            Date date2 = parseDate(row2.getCellValue(columnIndex));
            int result = date1.compareTo(date2);
            return ascending ? result : -result;
        };
    }
    return super.createComparator(columnIndex, ascending);
}
```

### Keyboard Shortcuts

- **Arrow Keys**: Navigate between rows
- **Ctrl+A**: Select all rows
- **Ctrl+C**: Copy selected rows
- **Shift+Click**: Range selection
- **Ctrl+Click**: Multi-selection
- **Home/End**: Jump to first/last row
- **Page Up/Down**: Page navigation
- **Escape**: Clear selection

## FileBrowserDisplay

### Features

- **File System Navigation**: Browse directories with back/forward history
- **File Type Detection**: Automatic file type recognition with color coding
- **Search Functionality**: Filter files by name
- **File Operations**: Open, delete, rename files (when enabled)
- **Extension Filtering**: Show only specific file types
- **Hidden File Toggle**: Show/hide hidden files
- **File Size Formatting**: Human-readable file sizes
- **Date Formatting**: Last modified dates
- **Asynchronous Loading**: Non-blocking directory loading

### Basic Usage

```java
// Create file browser starting in home directory
File homeDir = new File(System.getProperty("user.home"));
FileBrowserDisplay browser = new FileBrowserDisplay(graphicsPanel, "Files", font, homeDir);

// Handle file browser events
browser.fileBrowserCallback = new FileBrowserDisplay.FileBrowserCallback() {
    @Override
    public void onFileSelected(File file) {
        System.out.println("Selected: " + file.getName());
    }
    
    @Override
    public void onDirectoryChanged(File newDirectory) {
        System.out.println("Changed to: " + newDirectory.getAbsolutePath());
    }
    
    @Override
    public void onFileOpened(File file) {
        System.out.println("Opened: " + file.getAbsolutePath());
    }
};
```

### Navigation Methods

```java
// Navigate to specific directory
browser.navigateToDirectory(new File("/path/to/directory"));

// Navigate back/forward in history
if (browser.canNavigateBack()) {
    browser.navigateBack();
}

if (browser.canNavigateForward()) {
    browser.navigateForward();
}

// Go up to parent directory
browser.navigateUp();

// Get current location
File current = browser.getCurrentDirectory();
String path = browser.getCurrentDirectoryPath();
```

### Filtering and Search

```java
// Search for files containing text
browser.setSearchQuery("document");

// Filter by file extensions
Set<String> extensions = Set.of("pdf", "doc", "txt");
browser.setAllowedExtensions(extensions);

// Show only directories
browser.setShowDirectoriesOnly(true);

// Show only files (not directories)
browser.setShowFilesOnly(true);

// Toggle hidden files
browser.setShowHiddenFiles(true);
browser.toggleHiddenFiles();

// Refresh current directory
browser.refreshDirectory();
```

### File Operations

```java
// Enable/disable file operations (delete, rename)
browser.setAllowFileOperations(true);

// Get selected files
List<File> selectedFiles = browser.getSelectedFiles();

// Check current settings
boolean showHidden = browser.isShowHiddenFiles();
boolean dirsOnly = browser.isShowDirectoriesOnly();
String searchQuery = browser.getSearchQuery();
```

### File Type Colors

The file browser automatically color-codes files based on type:

- **Folders**: Blue (`#4FC3F7`)
- **Executables**: Green (`#4CAF50`)
- **Documents**: Amber (`#FFC107`)
- **Images**: Orange (`#FF9800`)
- **Videos**: Purple (`#9C27B0`)
- **Audio**: Brown (`#795548`)
- **Archives**: Blue Gray (`#607D8B`)
- **Code**: Blue (`#2196F3`)
- **Default**: White

### Context Menu Options

Right-click in the file browser for:

- **Navigation**: Back, Forward, Up to Parent, Go to Home
- **File Operations**: Open, Delete, Rename
- **Selection**: Select All, Clear Selection, Copy Path
- **View Options**: Refresh, Toggle Hidden Files
- **Sorting**: Sort by Name, Size, Type, Date

## UIPanel Integration

The table components have been integrated into the UIPanel system with convenient methods:

### SortableTableDisplay Methods

```java
// Basic usage
SortableTableDisplay table = addTable("My Table");
SortableTableDisplay table = addTable("My Table", customFont);

// Add to specific parent container
SortableTableDisplay table = addTable(parentColumn, "My Table");
SortableTableDisplay table = addTable(parentColumn, "My Table", customFont);
```

### FileBrowserDisplay Methods

```java
// Basic usage (starts in user home directory)
FileBrowserDisplay browser = addFileBrowser("Files");
FileBrowserDisplay browser = addFileBrowser("Files", customFont);

// Start in specific directory
File startDir = new File("/path/to/directory");
FileBrowserDisplay browser = addFileBrowser("Files", startDir);
FileBrowserDisplay browser = addFileBrowser("Files", customFont, startDir);

// Add to specific parent container
FileBrowserDisplay browser = addFileBrowser(parentColumn, "Files");
FileBrowserDisplay browser = addFileBrowser(parentColumn, "Files", customFont);
FileBrowserDisplay browser = addFileBrowser(parentColumn, "Files", customFont, startDir);
```

### UIPanel Example

```java
public class MyUIPanel extends UIPanel {
    @Override
    public void construct() {
        // Create a row to hold both components
        Row mainRow = addRow();
        
        // Add table to left side
        Column leftColumn = new Column(this, getCamera(1));
        mainRow.add(leftColumn);
        SortableTableDisplay table = addTable(leftColumn, "Data");
        
        // Add file browser to right side
        Column rightColumn = new Column(this, getCamera(1));
        mainRow.add(rightColumn);
        FileBrowserDisplay browser = addFileBrowser(rightColumn, "Files");
        
        // Configure components
        table.addColumn("Name", 150);
        table.addColumn("Value", 100);
        table.addRow("Item 1", "123");
        
        browser.setShowHiddenFiles(false);
        browser.setAllowFileOperations(true);
    }
}
```

## Example Applications

### Complete Examples

1. **TableAndFileBrowserExample.java** - Standalone Swing application demonstrating both components with custom controls
2. **UIPanelTableExample.java** - UIPanel-based application showing integration with the UIPanel system

Both examples demonstrate:

1. Creating table and file browser components
2. Adding interactive controls and callbacks
3. Handling user events
4. Dynamic data updates
5. File browser navigation and operations

## Integration Tips

### Threading Considerations

- File browser loads directories asynchronously to prevent UI blocking
- All UI updates are performed on the Event Dispatch Thread
- Large file operations should be wrapped in CompletableFuture

### Memory Management

- Tables automatically manage visible row rendering for performance
- File browser caches navigation history (limited to 50 entries)
- Large datasets are handled efficiently with virtual scrolling

### Customization

Both displays can be extended for specific use cases:

1. **Inherit from SortableTableDisplay** for specialized table types
2. **Override drawing methods** for custom visual styling
3. **Implement custom callbacks** for application-specific behavior
4. **Add custom context menu items** for additional functionality

### Performance Optimization

- Use `updateFilteredRows()` sparingly when filtering large datasets
- Implement custom comparators for better sorting performance
- Consider pagination for very large file directories
- Cache expensive computations in TableRow.userData

## Common Use Cases

### Data Analysis Tables
```java
// Scientific data with custom number formatting
SortableTableDisplay scientificTable = new SortableTableDisplay(panel, "Experiments", font) {
    @Override
    protected void drawCell(Graphics2D g2d, String value, int x, int y, int width, int height, 
                           ColumnAlignment alignment, TableRow row, int columnIndex) {
        if (columnIndex == 2) { // Scientific notation column
            try {
                double val = Double.parseDouble(value);
                value = String.format("%.2e", val);
            } catch (NumberFormatException e) {
                // Keep original value
            }
        }
        super.drawCell(g2d, value, x, y, width, height, alignment, row, columnIndex);
    }
};
```

### Image File Browser
```java
// Browser specialized for image files
FileBrowserDisplay imageBrowser = new FileBrowserDisplay(panel, "Images", font);
imageBrowser.setAllowedExtensions(Set.of("jpg", "jpeg", "png", "gif", "bmp"));
imageBrowser.fileBrowserCallback = new FileBrowserDisplay.FileBrowserCallback() {
    @Override
    public void onFileOpened(File file) {
        // Open in image viewer
        openImageViewer(file);
    }
};
```

This documentation provides a comprehensive guide to using both table display components effectively in your applications. 