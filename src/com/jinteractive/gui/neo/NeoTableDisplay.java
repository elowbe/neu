package com.jinteractive.gui.neo;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.*;
import java.util.List;
import java.util.function.Function;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

public class NeoTableDisplay<T> extends Display {
    private static final int DEFAULT_ROW_HEIGHT = 30;
    private static final int DEFAULT_HEADER_HEIGHT = 35;
    private static final int RESIZE_HANDLE_WIDTH = 5;
    private static final int MIN_COLUMN_WIDTH = 50;
    
    // Table data
    private List<T> data;
    private List<Column<T>> columns;
    private List<Integer> selectedRows;
    private Map<Integer, Integer> columnWidths;
    private int totalWidth;
    
    // Sorting state
    private Column<T> sortColumn;
    private boolean sortAscending;
    
    // UI State
    private int resizingColumnIndex = -1;
    private double resizeStartX;
    private int startWidth;
    private Vector2D lastMousePosition;
    private int scrollOffset = 0;
    private int visibleRows;
    
    // Callbacks
    private Runnable onSelectionChanged;
    
    public static class Column<T> {
        private String header;
        private Function<T, Object> valueExtractor;
        private boolean sortable;
        private int preferredWidth;
        private Function<Object, String> formatter;
        
        public Column(String header, Function<T, Object> valueExtractor, boolean sortable, int preferredWidth) {
            this.header = header;
            this.valueExtractor = valueExtractor;
            this.sortable = sortable;
            this.preferredWidth = preferredWidth;
            this.formatter = Object::toString;
        }
        
        public Column<T> withFormatter(Function<Object, String> formatter) {
            this.formatter = formatter;
            return this;
        }
    }

    public NeoTableDisplay(Camera camera, Font font) {
        super(camera.graphicsPanel, camera, new Box(0, 0, 800, 600));
        this.font = font;
        this.data = new ArrayList<>();
        this.columns = new ArrayList<>();
        this.selectedRows = new ArrayList<>();
        this.columnWidths = new HashMap<>();
        this.totalWidth = 0;
    }

    public void addColumn(Column<T> column) {
        columns.add(column);
        columnWidths.put(columns.size() - 1, column.preferredWidth);
        recalculateTotalWidth();
    }

    public void setData(List<T> data) {
        this.data = new ArrayList<>(data);
        this.selectedRows.clear();
        if (sortColumn != null) {
            sortData();
        }
    }

    private void recalculateTotalWidth() {
        totalWidth = columnWidths.values().stream().mapToInt(Integer::intValue).sum();
        bounds.size.x = totalWidth;
    }

    private void sortData() {
        if (sortColumn != null) {
            data.sort((a, b) -> {
                Object valueA = sortColumn.valueExtractor.apply(a);
                Object valueB = sortColumn.valueExtractor.apply(b);
                
                if (valueA instanceof Comparable && valueB instanceof Comparable) {
                    @SuppressWarnings("unchecked")
                    int comparison = ((Comparable<Object>) valueA).compareTo(valueB);
                    return sortAscending ? comparison : -comparison;
                }
                return 0;
            });
        }
    }

    @Override
    public void draw(Graphics2D g2d) {
        Font savedFont = g2d.getFont();
        g2d.setFont(font);

        // Calculate visible rows
        visibleRows = (int) Math.ceil(bounds.size.y / DEFAULT_ROW_HEIGHT);
        int maxDisplayRows = Math.min(visibleRows, data.size());

        // Draw background
		g2d.setColor(NeoTheme.BACKGROUND);
        g2d.fillRect(0, 0, (int)bounds.size.x, (int)bounds.size.y);

        // Draw header
        drawHeader(g2d);

        // Draw rows
        drawRows(g2d, maxDisplayRows);

        // Draw column resize handles
        drawResizeHandles(g2d);

        // Draw scrollbar if needed
        if (data.size() > visibleRows) {
            drawScrollbar(g2d);
        }

        g2d.setFont(savedFont);
    }

    private void drawHeader(Graphics2D g2d) {
        int x = 0;
		g2d.setColor(NeoTheme.PANEL);
        g2d.fillRect(0, 0, (int)bounds.size.x, DEFAULT_HEADER_HEIGHT);

        for (int i = 0; i < columns.size(); i++) {
            Column<T> column = columns.get(i);
            int width = columnWidths.get(i);

            // Draw header background
            if (column == sortColumn) {
				g2d.setColor(NeoTheme.PANEL_HOVER);
                g2d.fillRect(x, 0, width, DEFAULT_HEADER_HEIGHT);
            }

            // Draw header text
			g2d.setColor(column == sortColumn ? NeoTheme.ACCENT : NeoTheme.TEXT);
            String headerText = column.header;
            if (column == sortColumn) {
                headerText += sortAscending ? " ▲" : " ▼";
            }
            
            int textX = x + 5;
            int textY = (DEFAULT_HEADER_HEIGHT + g2d.getFontMetrics().getAscent()) / 2;
            g2d.drawString(headerText, textX, textY);

            x += width;
        }
    }

    private void drawRows(Graphics2D g2d, int maxDisplayRows) {
        int y = DEFAULT_HEADER_HEIGHT;
        
        for (int i = scrollOffset; i < scrollOffset + maxDisplayRows && i < data.size(); i++) {
            T item = data.get(i);
            int x = 0;

            // Draw row background
            if (selectedRows.contains(i)) {
				g2d.setColor(NeoTheme.SELECTED_PANEL);
                g2d.fillRect(0, y, (int)bounds.size.x, DEFAULT_ROW_HEIGHT);
            } else if (i % 2 == 0) {
				g2d.setColor(NeoTheme.PANEL);
                g2d.fillRect(0, y, (int)bounds.size.x, DEFAULT_ROW_HEIGHT);
            }

            // Draw cell contents
            for (int j = 0; j < columns.size(); j++) {
                Column<T> column = columns.get(j);
                int width = columnWidths.get(j);

                Object value = column.valueExtractor.apply(item);
                String displayValue = column.formatter.apply(value);

				g2d.setColor(NeoTheme.TEXT);
                g2d.drawString(displayValue, x + 5, y + DEFAULT_ROW_HEIGHT/2 + g2d.getFontMetrics().getAscent()/2);

                x += width;
            }

            y += DEFAULT_ROW_HEIGHT;
        }
    }

    private void drawResizeHandles(Graphics2D g2d) {
        int x = 0;
        for (int i = 0; i < columns.size() - 1; i++) {
            x += columnWidths.get(i);
            
            if (isMouseNearResizeHandle(x)) {
				g2d.setColor(NeoTheme.ACCENT);
                g2d.fillRect(x - 1, 0, 3, DEFAULT_HEADER_HEIGHT);
            }
        }
    }

    private void drawScrollbar(Graphics2D g2d) {
        int scrollbarWidth = 10;
        int scrollbarX = (int)bounds.size.x - scrollbarWidth;
        
        // Background
		g2d.setColor(NeoTheme.BORDER);
        g2d.fillRect(scrollbarX, 0, scrollbarWidth, (int)bounds.size.y);

        // Thumb
        double viewableRatio = (double)visibleRows / data.size();
        int thumbHeight = (int)(bounds.size.y * viewableRatio);
        int thumbY = (int)((bounds.size.y - thumbHeight) * ((double)scrollOffset / (data.size() - visibleRows)));
        
		g2d.setColor(NeoTheme.MUTED);
        g2d.fillRect(scrollbarX, thumbY, scrollbarWidth, thumbHeight);
    }

    @Override
    public void think(Float delta) {
        lastMousePosition = getCamera().getWorldMouse();
        
        // Update cursor for resize handles
        int x = 0;
        for (int i = 0; i < columns.size() - 1; i++) {
            x += columnWidths.get(i);
            if (isMouseNearResizeHandle(x)) {
                graphicsPanel.setCustomCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
                return;
            }
        }
        
        // Reset cursor if not over resize handle
        if (isHovered()) {
            graphicsPanel.setCustomCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
        }
    }

    private boolean isMouseNearResizeHandle(int handleX) {
        if (lastMousePosition == null) return false;
        return Math.abs(lastMousePosition.x - (bounds.position.x + handleX)) <= RESIZE_HANDLE_WIDTH &&
               lastMousePosition.y >= bounds.position.y &&
               lastMousePosition.y <= bounds.position.y + DEFAULT_HEADER_HEIGHT;
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (button != ButtonType.LEFT) return;

        // Check for column resize
        int x = 0;
        for (int i = 0; i < columns.size() - 1; i++) {
            x += columnWidths.get(i);
            if (isMouseNearResizeHandle(x)) {
                resizingColumnIndex = i;
                resizeStartX = mouse.x;
                startWidth = columnWidths.get(i);
                return;
            }
        }

        // Check for header click (sorting)
        if (mouse.y >= bounds.position.y && mouse.y <= bounds.position.y + DEFAULT_HEADER_HEIGHT) {
            x = 0;
            for (int i = 0; i < columns.size(); i++) {
                Column<T> column = columns.get(i);
                if (mouse.x >= bounds.position.x + x && 
                    mouse.x <= bounds.position.x + x + columnWidths.get(i)) {
                    if (column.sortable) {
                        if (sortColumn == column) {
                            sortAscending = !sortAscending;
                        } else {
                            sortColumn = column;
                            sortAscending = true;
                        }
                        sortData();
                    }
                    break;
                }
                x += columnWidths.get(i);
            }
            return;
        }

        // Row selection
        int rowIndex = getRowIndexAtY(mouse.y);
        if (rowIndex >= 0 && rowIndex < data.size()) {
            if (button == ButtonType.CTRL_LEFT) {
                // Control-click for multi-select
                if (selectedRows.contains(rowIndex)) {
                    selectedRows.remove(Integer.valueOf(rowIndex));
                } else {
                    selectedRows.add(rowIndex);
                }
            } else {
                // Normal click for single select
                selectedRows.clear();
                selectedRows.add(rowIndex);
            }
            if (onSelectionChanged != null) {
                onSelectionChanged.run();
            }
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        resizingColumnIndex = -1;
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        if (data.size() > visibleRows) {
            scrollOffset = Math.max(0, Math.min(scrollOffset + amount, data.size() - visibleRows));
        }
    }

    private int getRowIndexAtY(double y) {
        int relativeY = (int)(y - bounds.position.y - DEFAULT_HEADER_HEIGHT);
        if (relativeY < 0) return -1;
        
        int rowIndex = scrollOffset + (relativeY / DEFAULT_ROW_HEIGHT);
        return rowIndex < data.size() ? rowIndex : -1;
    }

    @Override
    public void onFocus() {
        // Handle focus if needed
    }

    public void setOnSelectionChanged(Runnable callback) {
        this.onSelectionChanged = callback;
    }

    public List<T> getSelectedItems() {
        List<T> selected = new ArrayList<>();
        for (Integer index : selectedRows) {
            selected.add(data.get(index));
        }
        return selected;
    }

    public void clearSelection() {
        selectedRows.clear();
        if (onSelectionChanged != null) {
            onSelectionChanged.run();
        }
    }
}
