package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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

/**
 * A robust sortable table display that can serve as a base class for other table-based displays.
 * 
 * Features:
 * - Sortable columns with visual indicators
 * - Multi-row selection
 * - Column resizing
 * - Keyboard navigation
 * - Context menu
 * - Row highlighting and selection
 * - Customizable column alignment and rendering
 * - Scrollable content
 */
public class SortableTableDisplay extends Display implements KeyListener, MouseListener, ValuableDisplay {
    private static final long serialVersionUID = 1L;

    // Visual constants
    private static final Color BACKGROUND_COLOR = new Color(0x1E1E1E);
    private static final Color HEADER_BACKGROUND = new Color(0x2D2D2D);
    private static final Color HEADER_BORDER = new Color(0x3E3E3E);
    private static final Color ROW_BACKGROUND_ODD = new Color(0x252526);
    private static final Color ROW_BACKGROUND_EVEN = new Color(0x2D2D2D);
    private static final Color ROW_SELECTION_COLOR = new Color(0x264F78);
    private static final Color ROW_HOVER_COLOR = new Color(0x2A2D2E);
    public static final Color TEXT_COLOR = Colors.white;
    private static final Color HEADER_TEXT_COLOR = new Color(0xCCCCCC);
    private static final Color BORDER_COLOR = new Color(0x3E3E3E);
    private static final Color SORT_INDICATOR_COLOR = new Color(0x4FC3F7);
    
    private static final BasicStroke STROKE = new BasicStroke(1);
    private static final int HEADER_HEIGHT = 30;
    private static final int ROW_HEIGHT = 25;
    private static final int PADDING = 8;
    private static final int MIN_COLUMN_WIDTH = 50;
    private static final int RESIZE_HANDLE_WIDTH = 4;

    // Table structure
    protected List<TableColumn> columns;
    protected List<TableRow> rows;
    public List<TableRow> filteredRows;
    protected String label;
    protected Font font;
    protected Font headerFont;

    // Sorting
    private int sortColumn = -1;
    private boolean sortAscending = true;

    // Selection
    protected Set<Integer> selectedRows;
    private int lastSelectedRow = -1;
    private boolean multiSelectEnabled = true;

    // Interaction
    private int hoveredRow = -1;
    private int hoveredColumn = -1;
    private boolean isDragging = false;
    private int resizingColumn = -1;
    private int resizeStartX = 0;
    private int resizeStartWidth = 0;

    // Scrolling
    private int scrollOffsetY = 0;
    private int maxScrollY = 0;

    // Context menu
    protected JPopupMenu contextMenu;

    // Callbacks
    public interface TableCallback {
        default void onRowSelected(int[] selectedIndices) {}
        default void onRowDoubleClicked(int rowIndex) {}
        default void onColumnHeaderClicked(int columnIndex) {}
        default void onContextMenuRequested(int rowIndex, int columnIndex) {}
    }
    
    public TableCallback callback;

    public SortableTableDisplay(GraphicsPanel graphicsPanel, String label, Font font) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
        this.label = label;
        this.font = font;
        this.headerFont = font.deriveFont(Font.BOLD);
        this.columns = new ArrayList<>();
        this.rows = new ArrayList<>();
        this.filteredRows = new ArrayList<>();
        this.selectedRows = new HashSet<>();
        
        graphicsPanel.addKeyListener(this);
        graphicsPanel.addMouseListener(this);
        focusable = true;
        
        setupContextMenu();
    }

    private void setupContextMenu() {
        contextMenu = new JPopupMenu();
        
        JMenuItem selectAllItem = new JMenuItem("Select All");
        selectAllItem.addActionListener(e -> selectAll());
        contextMenu.add(selectAllItem);
        
        JMenuItem clearSelectionItem = new JMenuItem("Clear Selection");
        clearSelectionItem.addActionListener(e -> clearSelection());
        contextMenu.add(clearSelectionItem);
        
        contextMenu.addSeparator();
        
        JMenuItem copyItem = new JMenuItem("Copy Selected");
        copyItem.addActionListener(e -> copySelected());
        contextMenu.add(copyItem);
        
        contextMenu.addSeparator();
        
        JMenuItem sortAscItem = new JMenuItem("Sort Ascending");
        sortAscItem.addActionListener(e -> sortByColumn(hoveredColumn, true));
        contextMenu.add(sortAscItem);
        
        JMenuItem sortDescItem = new JMenuItem("Sort Descending");
        sortDescItem.addActionListener(e -> sortByColumn(hoveredColumn, false));
        contextMenu.add(sortDescItem);
    }

    // Column management
    public void addColumn(String name, int width, ColumnAlignment alignment, boolean sortable) {
        columns.add(new TableColumn(name, width, alignment, sortable));
    }
    
    public void addColumn(String name, int width) {
        addColumn(name, width, ColumnAlignment.LEFT, true);
    }

    // Row management
    public void addRow(TableRow row) {
        rows.add(row);
        updateFilteredRows();
    }
    
    public void addRow(Object... cellValues) {
        TableRow row = new TableRow();
        for (Object value : cellValues) {
            row.addCell(value != null ? value.toString() : "");
        }
        addRow(row);
    }

    public void clearRows() {
        rows.clear();
        filteredRows.clear();
        selectedRows.clear();
        scrollOffsetY = 0;
    }

    // Filtering (to be overridden by subclasses)
    protected void updateFilteredRows() {
        filteredRows.clear();
        filteredRows.addAll(rows);
        applySorting();
        updateScrollBounds();
    }

    // Sorting
    public void sortByColumn(int columnIndex, boolean ascending) {
        if (columnIndex < 0 || columnIndex >= columns.size() || !columns.get(columnIndex).sortable) {
            return;
        }
        
        sortColumn = columnIndex;
        sortAscending = ascending;
        applySorting();
    }

    private void applySorting() {
        if (sortColumn >= 0 && sortColumn < columns.size()) {
            Collections.sort(filteredRows, createComparator(sortColumn, sortAscending));
        }
    }

    protected Comparator<TableRow> createComparator(int columnIndex, boolean ascending) {
        return (row1, row2) -> {
            String value1 = row1.getCellValue(columnIndex);
            String value2 = row2.getCellValue(columnIndex);
            
            // Try numeric comparison first
            try {
                double num1 = Double.parseDouble(value1);
                double num2 = Double.parseDouble(value2);
                int result = Double.compare(num1, num2);
                return ascending ? result : -result;
            } catch (NumberFormatException e) {
                // Fall back to string comparison
                int result = value1.compareToIgnoreCase(value2);
                return ascending ? result : -result;
            }
        };
    }

    // Selection
    public void selectRow(int rowIndex, boolean addToSelection) {
        if (rowIndex < 0 || rowIndex >= filteredRows.size()) return;
        
        if (!addToSelection && !multiSelectEnabled) {
            selectedRows.clear();
        }
        
        if (selectedRows.contains(rowIndex)) {
            if (addToSelection) {
                selectedRows.remove(rowIndex);
            }
        } else {
            selectedRows.add(rowIndex);
        }
        
        lastSelectedRow = rowIndex;
        
        if (callback != null) {
            int[] selectedIndices = selectedRows.stream().mapToInt(Integer::intValue).toArray();
            callback.onRowSelected(selectedIndices);
        }
    }

    public void selectRange(int startRow, int endRow) {
        if (!multiSelectEnabled) return;
        
        int start = Math.min(startRow, endRow);
        int end = Math.max(startRow, endRow);
        
        for (int i = start; i <= end && i < filteredRows.size(); i++) {
            selectedRows.add(i);
        }
        
        if (callback != null) {
            int[] selectedIndices = selectedRows.stream().mapToInt(Integer::intValue).toArray();
            callback.onRowSelected(selectedIndices);
        }
    }

    public void selectAll() {
        selectedRows.clear();
        for (int i = 0; i < filteredRows.size(); i++) {
            selectedRows.add(i);
        }
        
        if (callback != null) {
            int[] selectedIndices = selectedRows.stream().mapToInt(Integer::intValue).toArray();
            callback.onRowSelected(selectedIndices);
        }
    }

    public void clearSelection() {
        selectedRows.clear();
        lastSelectedRow = -1;
        
        if (callback != null) {
            callback.onRowSelected(new int[0]);
        }
    }

    // Scrolling
    private void updateScrollBounds() {
        int totalHeight = filteredRows.size() * ROW_HEIGHT;
        int visibleHeight = (int) bounds.size.y - HEADER_HEIGHT - PADDING * 2;
        maxScrollY = Math.max(0, totalHeight - visibleHeight);
    }

    public void scrollTo(int rowIndex) {
        if (rowIndex < 0 || rowIndex >= filteredRows.size()) return;
        
        int targetY = rowIndex * ROW_HEIGHT;
        int visibleHeight = (int) bounds.size.y - HEADER_HEIGHT - PADDING * 2;
        
        if (targetY < scrollOffsetY) {
            scrollOffsetY = targetY;
        } else if (targetY + ROW_HEIGHT > scrollOffsetY + visibleHeight) {
            scrollOffsetY = targetY + ROW_HEIGHT - visibleHeight;
        }
        
        scrollOffsetY = Math.max(0, Math.min(scrollOffsetY, maxScrollY));
    }

    // Drawing
    @Override
    public void draw(Graphics2D g2d) {
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        Font saveFont = g2d.getFont();
        
        // Calculate dimensions
        int totalWidth = calculateTotalWidth();
        int totalHeight = HEADER_HEIGHT + filteredRows.size() * ROW_HEIGHT + PADDING * 2;
        int visibleHeight =totalHeight;
        
        bounds.size.x = totalWidth + PADDING * 2;
        bounds.size.y = visibleHeight;
        
        updateScrollBounds();

        LabelBorder.apply(this, label);

        // Draw background
        g2d.setColor(BACKGROUND_COLOR);
        g2d.fillRoundRect(0, 0, (int) bounds.size.x, (int) bounds.size.y, 12, 12);

        // Draw border
        Stroke oldStroke = g2d.getStroke();
        g2d.setColor(isFocused() ? Colors.white : Colors.gray);
        g2d.setStroke(STROKE);
        g2d.drawRoundRect(0, 0, (int) bounds.size.x, (int) bounds.size.y, 12, 12);
        g2d.setStroke(oldStroke);

        // Set up clipping for content area
        //Rectangle oldClip = g2d.getClipBounds();
       // g2d.setClip(PADDING, PADDING, (int) bounds.size.x - PADDING * 2, (int) bounds.size.y - PADDING * 2);

        // Draw header
        drawHeader(g2d, PADDING, PADDING);

        // Draw rows
        drawRows(g2d, PADDING, PADDING + HEADER_HEIGHT);

        // Restore clipping
       // g2d.setClip(oldClip);
        
        g2d.setFont(saveFont);
    }

    private void drawHeader(Graphics2D g2d, int x, int y) {
        g2d.setFont(headerFont);
        FontMetrics fm = g2d.getFontMetrics();
        
        // Draw header background
        g2d.setColor(HEADER_BACKGROUND);
        g2d.fillRect(x, y, calculateTotalWidth(), HEADER_HEIGHT);
        
        // Draw header border
        g2d.setColor(HEADER_BORDER);
        g2d.drawRect(x, y, calculateTotalWidth(), HEADER_HEIGHT);
        
        int currentX = x;
        for (int i = 0; i < columns.size(); i++) {
            TableColumn column = columns.get(i);
            
            // Draw column separator
            if (i > 0) {
                g2d.setColor(HEADER_BORDER);
                g2d.drawLine(currentX, y, currentX, y + HEADER_HEIGHT);
            }
            
            // Draw column header background if hovered
            if (hoveredColumn == i) {
                g2d.setColor(ROW_HOVER_COLOR);
                g2d.fillRect(currentX + 1, y + 1, column.width - 2, HEADER_HEIGHT - 2);
            }
            
            // Draw column text
            g2d.setColor(HEADER_TEXT_COLOR);
            String text = column.name;
            int textX = currentX + PADDING;
            int textY = y + (HEADER_HEIGHT + fm.getAscent()) / 2;
            
            // Truncate text if too long
            if (fm.stringWidth(text) > column.width - PADDING * 2 - 20) {
                while (text.length() > 0 && fm.stringWidth(text + "...") > column.width - PADDING * 2 - 20) {
                    text = text.substring(0, text.length() - 1);
                }
                text += "...";
            }
            
            g2d.drawString(text, textX, textY);
            
            // Draw sort indicator
            if (sortColumn == i) {
                g2d.setColor(SORT_INDICATOR_COLOR);
                int arrowX = currentX + column.width - 15;
                int arrowY = y + HEADER_HEIGHT / 2;
                
                if (sortAscending) {
                    // Up arrow
                    g2d.fillPolygon(new int[]{arrowX, arrowX + 6, arrowX + 3}, 
                                   new int[]{arrowY + 3, arrowY + 3, arrowY - 3}, 3);
                } else {
                    // Down arrow
                    g2d.fillPolygon(new int[]{arrowX, arrowX + 6, arrowX + 3}, 
                                   new int[]{arrowY - 3, arrowY - 3, arrowY + 3}, 3);
                }
            }
            
            currentX += column.width;
        }
    }

    private void drawRows(Graphics2D g2d, int x, int y) {
        g2d.setFont(font);
        FontMetrics fm = g2d.getFontMetrics();
        
        int visibleHeight = (int) bounds.size.y - HEADER_HEIGHT - PADDING * 2;
        int startRow = Math.max(0, scrollOffsetY / ROW_HEIGHT);
        int endRow = Math.min(filteredRows.size(), (scrollOffsetY + visibleHeight) / ROW_HEIGHT + 2);
        
        for (int i = startRow; i < endRow; i++) {
            TableRow row = filteredRows.get(i);
            int rowY = y + i * ROW_HEIGHT - scrollOffsetY;
            
            // Skip if row is not visible
            if (rowY + ROW_HEIGHT < y || rowY > y + visibleHeight) continue;
            
            // Draw row background
            Color rowBg = selectedRows.contains(i) ? ROW_SELECTION_COLOR :
                         (hoveredRow == i ? ROW_HOVER_COLOR :
                         (i % 2 == 0 ? ROW_BACKGROUND_EVEN : ROW_BACKGROUND_ODD));
            g2d.setColor(rowBg);
            g2d.fillRect(x, rowY, calculateTotalWidth(), ROW_HEIGHT);
            
            // Draw row border
            g2d.setColor(BORDER_COLOR);
            g2d.drawLine(x, rowY + ROW_HEIGHT, x + calculateTotalWidth(), rowY + ROW_HEIGHT);
            
            // Draw cells
            int currentX = x;
            for (int j = 0; j < columns.size() && j < row.cells.size(); j++) {
                TableColumn column = columns.get(j);
                String cellValue = row.getCellValue(j);
                
                // Draw cell separator
                if (j > 0) {
                    g2d.setColor(BORDER_COLOR);
                    g2d.drawLine(currentX, rowY, currentX, rowY + ROW_HEIGHT);
                }
                
                // Draw cell content
                drawCell(g2d, cellValue, currentX + PADDING, rowY, column.width - PADDING * 2, ROW_HEIGHT, column.alignment, row, j);
                
                currentX += column.width;
            }
        }
    }

    protected void drawCell(Graphics2D g2d, String value, int x, int y, int width, int height, 
                           ColumnAlignment alignment, TableRow row, int columnIndex) {
        g2d.setColor(TEXT_COLOR);
        FontMetrics fm = g2d.getFontMetrics();
        
        // Truncate text if too long
        String text = value;
        if (fm.stringWidth(text) > width) {
            while (text.length() > 0 && fm.stringWidth(text + "...") > width) {
                text = text.substring(0, text.length() - 1);
            }
            text += "...";
        }
        
        int textX = x;
        switch (alignment) {
            case CENTER:
                textX = x + (width - fm.stringWidth(text)) / 2;
                break;
            case RIGHT:
                textX = x + width - fm.stringWidth(text);
                break;
            case LEFT:
            default:
                textX = x;
                break;
        }
        
        int textY = y + (height + fm.getAscent()) / 2;
        g2d.drawString(text, textX, textY);
    }

    private int calculateTotalWidth() {
        return columns.stream().mapToInt(col -> col.width).sum();
    }

    // Mouse handling
    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (!isHovered() || !isEnabled()) return;
        
        Vector2D localMouse = mouse.sub(bounds.position);
        int headerY = PADDING;
        int rowsY = PADDING + HEADER_HEIGHT;
        
        if (localMouse.y >= headerY && localMouse.y < headerY + HEADER_HEIGHT) {
            // Header click
            int columnIndex = getColumnAtX((int) localMouse.x - PADDING);
            if (columnIndex >= 0) {
                // Check if clicking on resize handle
                int columnRight = getColumnRightEdge(columnIndex);
                if (Math.abs(localMouse.x - PADDING - columnRight) <= RESIZE_HANDLE_WIDTH) {
                    // Start column resize
                    resizingColumn = columnIndex;
                    resizeStartX = (int) localMouse.x;
                    resizeStartWidth = columns.get(columnIndex).width;
                } else {
                    // Column header click
                    if (columns.get(columnIndex).sortable) {
                        boolean newAscending = sortColumn != columnIndex || !sortAscending;
                        sortByColumn(columnIndex, newAscending);
                    }
                    
                    if (callback != null) {
                        callback.onColumnHeaderClicked(columnIndex);
                    }
                }
            }
        } else if (localMouse.y >= rowsY) {
            // Row click
            int rowIndex = getRowAtY((int) localMouse.y - rowsY);
            if (rowIndex >= 0 && rowIndex < filteredRows.size()) {
                boolean ctrlDown = button == ButtonType.CTRL_LEFT;
                boolean shiftDown = button == ButtonType.SHIFT_LEFT;
                
                if (shiftDown && multiSelectEnabled && lastSelectedRow >= 0) {
                    selectRange(lastSelectedRow, rowIndex);
                } else if (ctrlDown && multiSelectEnabled) {
                    selectRow(rowIndex, true);
                } else {
                    if (!selectedRows.contains(rowIndex)) {
                        selectedRows.clear();
                        selectRow(rowIndex, false);
                    }
                }
                
                isDragging = true;
            }
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        isDragging = false;
        resizingColumn = -1;
    }

    @Override
    public void mouseClicked(MouseEvent e) {
        if (e.getClickCount() == 2 && hoveredRow >= 0 && callback != null) {
            callback.onRowDoubleClicked(hoveredRow);
        }
        
        if (e.getButton() == MouseEvent.BUTTON3 && isHovered() && isEnabled()) {
            updateContextMenuState();
            contextMenu.show(graphicsPanel, e.getX(), e.getY());
        }
    }

    private void updateContextMenuState() {
        // Update context menu items based on current state
        boolean hasSelection = !selectedRows.isEmpty();
        boolean hasRows = !filteredRows.isEmpty();
        boolean canSort = hoveredColumn >= 0 && hoveredColumn < columns.size() && columns.get(hoveredColumn).sortable;
        
        contextMenu.getComponent(0).setEnabled(hasRows); // Select All
        contextMenu.getComponent(1).setEnabled(hasSelection); // Clear Selection
        contextMenu.getComponent(3).setEnabled(hasSelection); // Copy Selected
        contextMenu.getComponent(5).setEnabled(canSort); // Sort Ascending
        contextMenu.getComponent(6).setEnabled(canSort); // Sort Descending
    }

    @Override
    public void think(Float delta) {
        if (isHovered() && isEnabled()) {
            Vector2D mouse = getCamera().getWorldMouse();
            Vector2D localMouse = mouse.sub(bounds.position);
            
            // Update hover states
            hoveredRow = getRowAtY((int) localMouse.y - PADDING - HEADER_HEIGHT);
            hoveredColumn = getColumnAtX((int) localMouse.x - PADDING);
            
            // Handle column resizing
            if (resizingColumn >= 0) {
                int deltaX = (int) localMouse.x - resizeStartX;
                int newWidth = Math.max(MIN_COLUMN_WIDTH, resizeStartWidth + deltaX);
                columns.get(resizingColumn).width = newWidth;
            }
            
            // Set cursor
            if (hoveredColumn >= 0) {
                int columnRight = getColumnRightEdge(hoveredColumn);
                if (Math.abs(localMouse.x - PADDING - columnRight) <= RESIZE_HANDLE_WIDTH) {
                    hoverCursor = new Cursor(Cursor.E_RESIZE_CURSOR);
                } else {
                    hoverCursor = new Cursor(Cursor.DEFAULT_CURSOR);
                }
            }
        } else {
            hoveredRow = -1;
            hoveredColumn = -1;
        }
    }

    private int getColumnAtX(int x) {
        int currentX = 0;
        for (int i = 0; i < columns.size(); i++) {
            if (x >= currentX && x < currentX + columns.get(i).width) {
                return i;
            }
            currentX += columns.get(i).width;
        }
        return -1;
    }

    private int getRowAtY(int y) {
        return (y + scrollOffsetY) / ROW_HEIGHT;
    }

    private int getColumnRightEdge(int columnIndex) {
        int x = 0;
        for (int i = 0; i <= columnIndex; i++) {
            x += columns.get(i).width;
        }
        return x;
    }

    // Keyboard handling
    @Override
    public void keyPressed(KeyEvent e) {
        if (!isFocused() || !isEnabled()) return;
        
        boolean ctrlDown = Settings.isMac() ? e.isMetaDown() : e.isControlDown();
        boolean shiftDown = e.isShiftDown();
        
        switch (e.getKeyCode()) {
            case KeyEvent.VK_UP:
                navigateUp(shiftDown);
                break;
            case KeyEvent.VK_DOWN:
                navigateDown(shiftDown);
                break;
            case KeyEvent.VK_HOME:
                navigateHome(shiftDown);
                break;
            case KeyEvent.VK_END:
                navigateEnd(shiftDown);
                break;
            case KeyEvent.VK_PAGE_UP:
                navigatePageUp(shiftDown);
                break;
            case KeyEvent.VK_PAGE_DOWN:
                navigatePageDown(shiftDown);
                break;
            case KeyEvent.VK_A:
                if (ctrlDown) {
                    selectAll();
                }
                break;
            case KeyEvent.VK_C:
                if (ctrlDown) {
                    copySelected();
                }
                break;
            case KeyEvent.VK_ESCAPE:
                clearSelection();
                break;
        }
    }

    private void navigateUp(boolean shiftDown) {
        if (filteredRows.isEmpty()) return;
        
        int targetRow = lastSelectedRow > 0 ? lastSelectedRow - 1 : 0;
        if (shiftDown && multiSelectEnabled) {
            selectRange(lastSelectedRow, targetRow);
        } else {
            selectedRows.clear();
            selectRow(targetRow, false);
        }
        scrollTo(targetRow);
    }

    private void navigateDown(boolean shiftDown) {
        if (filteredRows.isEmpty()) return;
        
        int targetRow = lastSelectedRow < filteredRows.size() - 1 ? lastSelectedRow + 1 : filteredRows.size() - 1;
        if (shiftDown && multiSelectEnabled) {
            selectRange(lastSelectedRow, targetRow);
        } else {
            selectedRows.clear();
            selectRow(targetRow, false);
        }
        scrollTo(targetRow);
    }

    private void navigateHome(boolean shiftDown) {
        if (filteredRows.isEmpty()) return;
        
        if (shiftDown && multiSelectEnabled) {
            selectRange(lastSelectedRow, 0);
        } else {
            selectedRows.clear();
            selectRow(0, false);
        }
        scrollTo(0);
    }

    private void navigateEnd(boolean shiftDown) {
        if (filteredRows.isEmpty()) return;
        
        int lastRow = filteredRows.size() - 1;
        if (shiftDown && multiSelectEnabled) {
            selectRange(lastSelectedRow, lastRow);
        } else {
            selectedRows.clear();
            selectRow(lastRow, false);
        }
        scrollTo(lastRow);
    }

    private void navigatePageUp(boolean shiftDown) {
        if (filteredRows.isEmpty()) return;
        
        int visibleRows = ((int) bounds.size.y - HEADER_HEIGHT - PADDING * 2) / ROW_HEIGHT;
        int targetRow = Math.max(0, lastSelectedRow - visibleRows);
        
        if (shiftDown && multiSelectEnabled) {
            selectRange(lastSelectedRow, targetRow);
        } else {
            selectedRows.clear();
            selectRow(targetRow, false);
        }
        scrollTo(targetRow);
    }

    private void navigatePageDown(boolean shiftDown) {
        if (filteredRows.isEmpty()) return;
        
        int visibleRows = ((int) bounds.size.y - HEADER_HEIGHT - PADDING * 2) / ROW_HEIGHT;
        int targetRow = Math.min(filteredRows.size() - 1, lastSelectedRow + visibleRows);
        
        if (shiftDown && multiSelectEnabled) {
            selectRange(lastSelectedRow, targetRow);
        } else {
            selectedRows.clear();
            selectRow(targetRow, false);
        }
        scrollTo(targetRow);
    }

    // Utility methods
    private void copySelected() {
        if (selectedRows.isEmpty()) return;
        
        StringBuilder sb = new StringBuilder();
        
        // Add header
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) sb.append("\t");
            sb.append(columns.get(i).name);
        }
        sb.append("\n");
        
        // Add selected rows
        List<Integer> sortedSelection = new ArrayList<>(selectedRows);
        Collections.sort(sortedSelection);
        
        for (int rowIndex : sortedSelection) {
            if (rowIndex < filteredRows.size()) {
                TableRow row = filteredRows.get(rowIndex);
                for (int i = 0; i < columns.size(); i++) {
                    if (i > 0) sb.append("\t");
                    sb.append(row.getCellValue(i));
                }
                sb.append("\n");
            }
        }
        
        StringSelection selection = new StringSelection(sb.toString());
        Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        clipboard.setContents(selection, null);
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        if (isHovered() && isEnabled()) {
            scrollOffsetY = Math.max(0, Math.min(maxScrollY, scrollOffsetY + -amount * ROW_HEIGHT));
        }
    }

    // Getters and setters
    public List<TableRow> getSelectedRows() {
        List<TableRow> selected = new ArrayList<>();
        for (int index : selectedRows) {
            if (index < filteredRows.size()) {
                selected.add(filteredRows.get(index));
            }
        }
        return selected;
    }

    public void setMultiSelectEnabled(boolean enabled) {
        this.multiSelectEnabled = enabled;
        if (!enabled && selectedRows.size() > 1) {
            int firstSelected = selectedRows.iterator().next();
            selectedRows.clear();
            selectedRows.add(firstSelected);
        }
    }

    // Inner classes
    public static class TableColumn {
        public String name;
        public int width;
        public ColumnAlignment alignment;
        public boolean sortable;
        
        public TableColumn(String name, int width, ColumnAlignment alignment, boolean sortable) {
            this.name = name;
            this.width = width;
            this.alignment = alignment;
            this.sortable = sortable;
        }
    }

    public static class TableRow {
        public List<String> cells;
        public Object userData; // For storing additional data
        
        public TableRow() {
            this.cells = new ArrayList<>();
        }
        
        public void addCell(String value) {
            cells.add(value != null ? value : "");
        }
        
        public String getCellValue(int index) {
            return index < cells.size() ? cells.get(index) : "";
        }
        
        public void setCellValue(int index, String value) {
            while (cells.size() <= index) {
                cells.add("");
            }
            cells.set(index, value != null ? value : "");
        }
    }

    public enum ColumnAlignment {
        LEFT, CENTER, RIGHT
    }

    // Unused interface methods
    @Override
    public void onFocus() {}

    @Override
    public void mousePressed(MouseEvent e) {}

    @Override
    public void mouseReleased(MouseEvent e) {}

    @Override
    public void mouseEntered(MouseEvent e) {}

    @Override
    public void mouseExited(MouseEvent e) {}

    @Override
    public void keyTyped(KeyEvent e) {}

    @Override
    public void keyReleased(KeyEvent e) {}

    @Override
    public Object getValue() {
        return rows;
    }

    @Override
    public void setValue(Object value) {
        if (value instanceof List<?>) {
            clearRows();
            List<?> list = (List<?>) value;
            for (Object item : list) {
                if (item instanceof TableRow) {
                    addRow((TableRow) item);
                } else if (item instanceof Object[]) {
                    addRow((Object[]) item);
                }
            }
        }
    }
} 