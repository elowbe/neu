package com.jinteractive.gui.neo;

import static com.jinteractive.gui.neo.SortableTableDisplay.TEXT_COLOR;

import java.awt.Color;
import java.awt.Desktop;
import java.awt.Font;
import java.awt.Graphics2D;
import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import com.jinteractive.main.GraphicsPanel;

/**
 * A file browser display built on top of SortableTableDisplay.
 * 
 * Features:
 * - File system navigation
 * - File type filtering
 * - Search functionality
 * - File operations (open, delete, rename, etc.)
 * - Different file type icons/colors
 * - Parent directory navigation
 * - File size and date formatting
 * - Asynchronous directory loading
 * - File extension associations
 */
public class FileBrowserDisplay extends SortableTableDisplay {
    private static final long serialVersionUID = 1L;

    // File type colors
    private static final Color FOLDER_COLOR = new Color(0x4FC3F7);
    private static final Color EXECUTABLE_COLOR = new Color(0x4CAF50);
    private static final Color DOCUMENT_COLOR = new Color(0xFFC107);
    private static final Color IMAGE_COLOR = new Color(0xFF9800);
    private static final Color VIDEO_COLOR = new Color(0x9C27B0);
    private static final Color AUDIO_COLOR = new Color(0x795548);
    private static final Color ARCHIVE_COLOR = new Color(0x607D8B);
    private static final Color CODE_COLOR = new Color(0x2196F3);
    private static final Color DEFAULT_FILE_COLOR = TEXT_COLOR;

    // File type sets
    private static final Set<String> EXECUTABLE_EXTENSIONS = new HashSet<>(Arrays.asList(
        "exe", "bat", "cmd", "com", "msi", "app", "deb", "rpm", "dmg", "pkg", "run", "sh", "bash"
    ));
    
    private static final Set<String> DOCUMENT_EXTENSIONS = new HashSet<>(Arrays.asList(
        "txt", "doc", "docx", "pdf", "rtf", "odt", "xls", "xlsx", "ppt", "pptx", "csv", "md", "readme"
    ));
    
    private static final Set<String> IMAGE_EXTENSIONS = new HashSet<>(Arrays.asList(
        "jpg", "jpeg", "png", "gif", "bmp", "tiff", "tif", "webp", "svg", "ico", "psd", "ai", "raw"
    ));
    
    private static final Set<String> VIDEO_EXTENSIONS = new HashSet<>(Arrays.asList(
        "mp4", "avi", "mkv", "mov", "wmv", "flv", "webm", "m4v", "mpg", "mpeg", "3gp", "3g2", "mxf", "ts", "mts"
    ));
    
    private static final Set<String> AUDIO_EXTENSIONS = new HashSet<>(Arrays.asList(
        "mp3", "wav", "flac", "aac", "ogg", "wma", "m4a", "opus", "aiff", "au", "ra", "amr", "ac3"
    ));
    
    private static final Set<String> ARCHIVE_EXTENSIONS = new HashSet<>(Arrays.asList(
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "lz", "cab", "ace", "arj", "lzh", "sit", "sitx"
    ));
    
    private static final Set<String> CODE_EXTENSIONS = new HashSet<>(Arrays.asList(
        "java", "js", "ts", "py", "cpp", "c", "h", "hpp", "cs", "php", "rb", "go", "rs", "swift", 
        "kt", "scala", "clj", "hs", "ml", "fs", "vb", "pas", "ada", "cobol", "fortran", "sql", 
        "html", "css", "xml", "json", "yaml", "yml", "toml", "ini", "cfg", "conf", "properties"
    ));

    // Current directory and navigation
    private File currentDirectory;
    private List<File> navigationHistory;
    private int historyIndex = -1;
    
    // Filtering and searching
    private String searchQuery = "";
    private Set<String> allowedExtensions = new HashSet<>();
    private boolean showHiddenFiles = false;
    private boolean showDirectoriesOnly = false;
    private boolean showFilesOnly = false;
    
    // File operations
    private boolean allowFileOperations = true;
    
    // Formatters
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm");
    private final DecimalFormat sizeFormat = new DecimalFormat("#,##0");
    
    // Callbacks
    public interface FileBrowserCallback extends TableCallback {
        default void onDirectoryChanged(File newDirectory) {}
        default void onFileSelected(File file) {}
        default void onFileOpened(File file) {}
        default void onFileDeleted(File file) {}
        default void onFileRenamed(File oldFile, File newFile) {}
    }
    
    public FileBrowserCallback fileBrowserCallback;

    public FileBrowserDisplay(GraphicsPanel graphicsPanel, String label, Font font) {
        this(graphicsPanel, label, font, new File(System.getProperty("user.home")));
    }
    
    public FileBrowserDisplay(GraphicsPanel graphicsPanel, String label, Font font, File initialDirectory) {
        super(graphicsPanel, label, font);
        
        this.navigationHistory = new ArrayList<>();
        
        // Set up columns
        setupColumns();
        
        // Set up enhanced context menu
        setupFileBrowserContextMenu();
        
        // Navigate to initial directory
        navigateToDirectory(initialDirectory);
        
        // Set up callback forwarding
        this.callback = new TableCallback() {
            @Override
            public void onRowSelected(int[] selectedIndices) {
                if (fileBrowserCallback != null) {
                    List<File> selectedFiles = getSelectedFiles();
                    if (!selectedFiles.isEmpty()) {
                        fileBrowserCallback.onFileSelected(selectedFiles.get(0));
                    }
                    fileBrowserCallback.onRowSelected(selectedIndices);
                }
            }
            
            @Override
            public void onRowDoubleClicked(int rowIndex) {
                if (rowIndex >= 0 && rowIndex < filteredRows.size()) {
                    FileTableRow fileRow = (FileTableRow) filteredRows.get(rowIndex);
                    File file = fileRow.getFile();
                    
                    if (file.isDirectory()) {
                        navigateToDirectory(file);
                    } else {
                        openFile(file);
                    }
                }
                
                if (fileBrowserCallback != null) {
                    fileBrowserCallback.onRowDoubleClicked(rowIndex);
                }
            }
            
            @Override
            public void onColumnHeaderClicked(int columnIndex) {
                if (fileBrowserCallback != null) {
                    fileBrowserCallback.onColumnHeaderClicked(columnIndex);
                }
            }
        };
    }

    private void setupColumns() {
        addColumn("Name", 250, ColumnAlignment.LEFT, true);
        addColumn("Size", 80, ColumnAlignment.RIGHT, true);
        addColumn("Type", 100, ColumnAlignment.LEFT, true);
        addColumn("Modified", 130, ColumnAlignment.CENTER, true);
    }

    private void setupFileBrowserContextMenu() {
        contextMenu = new JPopupMenu();
        
        // Navigation items
        JMenuItem backItem = new JMenuItem("Back");
        backItem.addActionListener(e -> navigateBack());
        contextMenu.add(backItem);
        
        JMenuItem forwardItem = new JMenuItem("Forward");
        forwardItem.addActionListener(e -> navigateForward());
        contextMenu.add(forwardItem);
        
        JMenuItem upItem = new JMenuItem("Up to Parent");
        upItem.addActionListener(e -> navigateUp());
        contextMenu.add(upItem);
        
        JMenuItem homeItem = new JMenuItem("Go to Home");
        homeItem.addActionListener(e -> navigateToDirectory(new File(System.getProperty("user.home"))));
        contextMenu.add(homeItem);
        
        contextMenu.addSeparator();
        
        // File operations
        JMenuItem openItem = new JMenuItem("Open");
        openItem.addActionListener(e -> openSelectedFiles());
        contextMenu.add(openItem);
        
        JMenuItem deleteItem = new JMenuItem("Delete");
        deleteItem.addActionListener(e -> deleteSelectedFiles());
        contextMenu.add(deleteItem);
        
        JMenuItem renameItem = new JMenuItem("Rename");
        renameItem.addActionListener(e -> renameSelectedFile());
        contextMenu.add(renameItem);
        
        contextMenu.addSeparator();
        
        // Selection operations
        JMenuItem selectAllItem = new JMenuItem("Select All");
        selectAllItem.addActionListener(e -> selectAll());
        contextMenu.add(selectAllItem);
        
        JMenuItem clearSelectionItem = new JMenuItem("Clear Selection");
        clearSelectionItem.addActionListener(e -> clearSelection());
        contextMenu.add(clearSelectionItem);
        
        JMenuItem copyPathItem = new JMenuItem("Copy Path");
        copyPathItem.addActionListener(e -> copySelectedPaths());
        contextMenu.add(copyPathItem);
        
        contextMenu.addSeparator();
        
        // View options
        JMenuItem refreshItem = new JMenuItem("Refresh");
        refreshItem.addActionListener(e -> refreshDirectory());
        contextMenu.add(refreshItem);
        
        JMenuItem toggleHiddenItem = new JMenuItem("Toggle Hidden Files");
        toggleHiddenItem.addActionListener(e -> toggleHiddenFiles());
        contextMenu.add(toggleHiddenItem);
        
        // Sorting options
        contextMenu.addSeparator();
        JMenuItem sortByNameItem = new JMenuItem("Sort by Name");
        sortByNameItem.addActionListener(e -> sortByColumn(0, true));
        contextMenu.add(sortByNameItem);
        
        JMenuItem sortBySizeItem = new JMenuItem("Sort by Size");
        sortBySizeItem.addActionListener(e -> sortByColumn(1, false));
        contextMenu.add(sortBySizeItem);
        
        JMenuItem sortByTypeItem = new JMenuItem("Sort by Type");
        sortByTypeItem.addActionListener(e -> sortByColumn(2, true));
        contextMenu.add(sortByTypeItem);
        
        JMenuItem sortByDateItem = new JMenuItem("Sort by Date");
        sortByDateItem.addActionListener(e -> sortByColumn(3, false));
        contextMenu.add(sortByDateItem);
    }

    // Navigation methods
    public void navigateToDirectory(File directory) {
        if (directory == null || !directory.exists() || !directory.isDirectory()) {
            return;
        }
        
        currentDirectory = directory;
        
        // Update navigation history
        if (historyIndex == -1 || !navigationHistory.get(historyIndex).equals(directory)) {
            // Remove any forward history if we're navigating to a new directory
            while (navigationHistory.size() > historyIndex + 1) {
                navigationHistory.remove(navigationHistory.size() - 1);
            }
            
            navigationHistory.add(directory);
            historyIndex = navigationHistory.size() - 1;
            
            // Limit history size
            if (navigationHistory.size() > 50) {
                navigationHistory.remove(0);
                historyIndex--;
            }
        }
        
        // Load directory contents asynchronously
        loadDirectoryAsync();
        
        if (fileBrowserCallback != null) {
            fileBrowserCallback.onDirectoryChanged(directory);
        }
    }

    public void navigateBack() {
        if (canNavigateBack()) {
            historyIndex--;
            currentDirectory = navigationHistory.get(historyIndex);
            loadDirectoryAsync();
            
            if (fileBrowserCallback != null) {
                fileBrowserCallback.onDirectoryChanged(currentDirectory);
            }
        }
    }

    public void navigateForward() {
        if (canNavigateForward()) {
            historyIndex++;
            currentDirectory = navigationHistory.get(historyIndex);
            loadDirectoryAsync();
            
            if (fileBrowserCallback != null) {
                fileBrowserCallback.onDirectoryChanged(currentDirectory);
            }
        }
    }

    public void navigateUp() {
        if (currentDirectory != null && currentDirectory.getParent() != null) {
            navigateToDirectory(currentDirectory.getParentFile());
        }
    }

    public boolean canNavigateBack() {
        return historyIndex > 0;
    }

    public boolean canNavigateForward() {
        return historyIndex < navigationHistory.size() - 1;
    }

    private void loadDirectoryAsync() {
        clearRows();
        
        CompletableFuture.supplyAsync(() -> {
            List<File> files = new ArrayList<>();
            
            try {
                // Load directory contents
                File[] fileArray = currentDirectory.listFiles();
                if (fileArray != null) {
                    files.addAll(Arrays.asList(fileArray));
                }
            } catch (SecurityException e) {
                System.err.println("Access denied to directory: " + currentDirectory.getAbsolutePath());
            }
            
            return files;
        }).thenAcceptAsync(files -> {
            // Update UI on EDT
            javax.swing.SwingUtilities.invokeLater(() -> {
                populateTable(files);
            });
        });
    }

    private void populateTable(List<File> files) {
        clearRows();
        
        for (File file : files) {
            if (shouldIncludeFile(file)) {
                FileTableRow row = new FileTableRow(file);
                addRow(row);
            }
        }
    }

    private boolean shouldIncludeFile(File file) {
        // Check hidden files
        if (!showHiddenFiles && file.isHidden()) {
            return false;
        }
        
        // Check directory/file only filters
        if (showDirectoriesOnly && !file.isDirectory()) {
            return false;
        }
        if (showFilesOnly && file.isDirectory()) {
            return false;
        }
        
        // Check extension filter
        if (!allowedExtensions.isEmpty() && !file.isDirectory()) {
            String extension = getFileExtension(file.getName()).toLowerCase();
            if (!allowedExtensions.contains(extension)) {
                return false;
            }
        }
        
        // Check search query
        if (!searchQuery.isEmpty()) {
            String fileName = file.getName().toLowerCase();
            if (!fileName.contains(searchQuery.toLowerCase())) {
                return false;
            }
        }
        
        return true;
    }

    // Filtering and searching
    public void setSearchQuery(String query) {
        this.searchQuery = query != null ? query : "";
        updateFilteredRows();
    }

    public void setAllowedExtensions(Set<String> extensions) {
        this.allowedExtensions = new HashSet<>(extensions);
        updateFilteredRows();
    }

    public void setShowHiddenFiles(boolean show) {
        this.showHiddenFiles = show;
        updateFilteredRows();
    }

    public void setShowDirectoriesOnly(boolean show) {
        this.showDirectoriesOnly = show;
        if (show) {
            this.showFilesOnly = false;
        }
        updateFilteredRows();
    }

    public void setShowFilesOnly(boolean show) {
        this.showFilesOnly = show;
        if (show) {
            this.showDirectoriesOnly = false;
        }
        updateFilteredRows();
    }

    public void toggleHiddenFiles() {
        setShowHiddenFiles(!showHiddenFiles);
    }

    public void refreshDirectory() {
        if (currentDirectory != null) {
            loadDirectoryAsync();
        }
    }

    // Additional search and refresh methods for compatibility
    public void setSearchFilter(String filter) {
        setSearchQuery(filter);
    }

    public void clearSearchFilter() {
        setSearchQuery("");
    }

    public void refresh() {
        refreshDirectory();
    }

    // File operations
    private void openSelectedFiles() {
        List<File> selectedFiles = getSelectedFiles();
        for (File file : selectedFiles) {
            openFile(file);
        }
    }

    private void openFile(File file) {
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(file);
            }
            
            if (fileBrowserCallback != null) {
                fileBrowserCallback.onFileOpened(file);
            }
        } catch (IOException e) {
            System.err.println("Failed to open file: " + file.getAbsolutePath());
            e.printStackTrace();
        }
    }

    private void deleteSelectedFiles() {
        if (!allowFileOperations) return;
        
        List<File> selectedFiles = getSelectedFiles();
        if (selectedFiles.isEmpty()) return;
        
        String message = selectedFiles.size() == 1 
            ? "Delete file: " + selectedFiles.get(0).getName() + "?"
            : "Delete " + selectedFiles.size() + " selected files?";
            
        HostDialogs.confirm("Confirm Delete", message, confirmed -> {
            if (!confirmed) return;
            for (File file : selectedFiles) {
                try {
                    if (file.delete()) {
                        if (fileBrowserCallback != null) {
                            fileBrowserCallback.onFileDeleted(file);
                        }
                    } else {
                        System.err.println("Failed to delete file: " + file.getAbsolutePath());
                    }
                } catch (SecurityException e) {
                    System.err.println("Access denied when deleting: " + file.getAbsolutePath());
                }
            }
            refreshDirectory();
        });
    }

    private void renameSelectedFile() {
        if (!allowFileOperations) return;
        
        List<File> selectedFiles = getSelectedFiles();
        if (selectedFiles.size() != 1) return;
        
        File file = selectedFiles.get(0);
        HostDialogs.input("Rename File", "Enter new name", file.getName(), newName -> {
            if (newName == null || newName.isBlank() || newName.equals(file.getName())) return;
            File newFile = new File(file.getParent(), newName.trim());
            try {
                if (file.renameTo(newFile)) {
                    if (fileBrowserCallback != null) {
                        fileBrowserCallback.onFileRenamed(file, newFile);
                    }
                    refreshDirectory();
                } else {
                    HostDialogs.message("Rename Error", "Failed to rename file.");
                }
            } catch (SecurityException e) {
                HostDialogs.message("Rename Error", "Access denied when renaming file.");
            }
        });
    }

    private void copySelectedPaths() {
        List<File> selectedFiles = getSelectedFiles();
        if (selectedFiles.isEmpty()) return;
        
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < selectedFiles.size(); i++) {
            if (i > 0) sb.append("\n");
            sb.append(selectedFiles.get(i).getAbsolutePath());
        }
        
        java.awt.datatransfer.StringSelection selection = 
            new java.awt.datatransfer.StringSelection(sb.toString());
        java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, null);
    }

    // Utility methods
    public List<File> getSelectedFiles() {
        List<File> selectedFiles = new ArrayList<>();
        for (TableRow row : getSelectedRows()) {
            if (row instanceof FileTableRow) {
                selectedFiles.add(((FileTableRow) row).getFile());
            }
        }
        return selectedFiles;
    }

    public File getCurrentDirectory() {
        return currentDirectory;
    }

    public String getCurrentDirectoryPath() {
        return currentDirectory != null ? currentDirectory.getAbsolutePath() : "";
    }

    private String getFileExtension(String fileName) {
        int lastDot = fileName.lastIndexOf('.');
        return lastDot > 0 && lastDot < fileName.length() - 1 
            ? fileName.substring(lastDot + 1) 
            : "";
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return sizeFormat.format(bytes / 1024.0) + " KB";
        if (bytes < 1024 * 1024 * 1024) return sizeFormat.format(bytes / (1024.0 * 1024.0)) + " MB";
        return sizeFormat.format(bytes / (1024.0 * 1024.0 * 1024.0)) + " GB";
    }

    private String getFileType(File file) {
        if (file.isDirectory()) {
            return "Folder";
        }
        
        String extension = getFileExtension(file.getName()).toLowerCase();
        if (extension.isEmpty()) {
            return "File";
        }
        
        return extension.toUpperCase() + " File";
    }

    private Color getFileTypeColor(File file) {
        if (file.isDirectory()) {
            return FOLDER_COLOR;
        }
        
        String extension = getFileExtension(file.getName()).toLowerCase();
        
        if (EXECUTABLE_EXTENSIONS.contains(extension)) return EXECUTABLE_COLOR;
        if (DOCUMENT_EXTENSIONS.contains(extension)) return DOCUMENT_COLOR;
        if (IMAGE_EXTENSIONS.contains(extension)) return IMAGE_COLOR;
        if (VIDEO_EXTENSIONS.contains(extension)) return VIDEO_COLOR;
        if (AUDIO_EXTENSIONS.contains(extension)) return AUDIO_COLOR;
        if (ARCHIVE_EXTENSIONS.contains(extension)) return ARCHIVE_COLOR;
        if (CODE_EXTENSIONS.contains(extension)) return CODE_COLOR;
        
        return DEFAULT_FILE_COLOR;
    }

    // Enhanced sorting
    @Override
    protected Comparator<TableRow> createComparator(int columnIndex, boolean ascending) {
        return (row1, row2) -> {
            FileTableRow fileRow1 = (FileTableRow) row1;
            FileTableRow fileRow2 = (FileTableRow) row2;
            File file1 = fileRow1.getFile();
            File file2 = fileRow2.getFile();
            
            // Always put directories first
            if (file1.isDirectory() && !file2.isDirectory()) {
                return ascending ? -1 : 1;
            }
            if (!file1.isDirectory() && file2.isDirectory()) {
                return ascending ? 1 : -1;
            }
            
            int result = 0;
            switch (columnIndex) {
                case 0: // Name
                    result = file1.getName().compareToIgnoreCase(file2.getName());
                    break;
                case 1: // Size
                    result = Long.compare(file1.length(), file2.length());
                    break;
                case 2: // Type
                    String type1 = getFileType(file1);
                    String type2 = getFileType(file2);
                    result = type1.compareToIgnoreCase(type2);
                    break;
                case 3: // Modified
                    result = Long.compare(file1.lastModified(), file2.lastModified());
                    break;
            }
            
            return ascending ? result : -result;
        };
    }

    // Enhanced cell rendering
    @Override
    protected void drawCell(Graphics2D g2d, String value, int x, int y, int width, int height, 
                           ColumnAlignment alignment, TableRow row, int columnIndex) {
        if (row instanceof FileTableRow) {
            FileTableRow fileRow = (FileTableRow) row;
            File file = fileRow.getFile();
            
            // Set color based on file type for the name column
            if (columnIndex == 0) {
                g2d.setColor(getFileTypeColor(file));
            } else {
                g2d.setColor(TEXT_COLOR);
            }
        } else {
            g2d.setColor(TEXT_COLOR);
        }
        
        // Use parent's cell drawing logic
        super.drawCell(g2d, value, x, y, width, height, alignment, row, columnIndex);
    }

    // Custom table row for files
    private class FileTableRow extends TableRow {
        private File file;
        
        public FileTableRow(File file) {
            super();
            this.file = file;
            this.userData = file;
            
            // Populate cells
            addCell(file.getName());
            addCell(file.isDirectory() ? "" : formatFileSize(file.length()));
            addCell(getFileType(file));
            addCell(dateFormat.format(new Date(file.lastModified())));
        }
        
        public File getFile() {
            return file;
        }
    }

    // Getters and setters
    public boolean isAllowFileOperations() {
        return allowFileOperations;
    }

    public void setAllowFileOperations(boolean allowFileOperations) {
        this.allowFileOperations = allowFileOperations;
    }

    public String getSearchQuery() {
        return searchQuery;
    }

    public Set<String> getAllowedExtensions() {
        return new HashSet<>(allowedExtensions);
    }

    public boolean isShowHiddenFiles() {
        return showHiddenFiles;
    }

    public boolean isShowDirectoriesOnly() {
        return showDirectoriesOnly;
    }

    public boolean isShowFilesOnly() {
        return showFilesOnly;
    }
} 