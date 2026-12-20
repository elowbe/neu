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
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class TreeDisplay extends Display implements KeyListener, MouseListener, ValuableDisplay {
    private static final long serialVersionUID = 1L;
    
    // Layout constants
    private static final int INDENT_SIZE = 20;
    private static final int NODE_HEIGHT = 24;
    private static final int ICON_SIZE = 16;
    private static final int ICON_MARGIN = 4;
    private static final int EXPAND_ICON_SIZE = 12;
    private static final int PADDING = 8;
    private static final int SCROLL_SPEED = 25;
    
    // Colors
	private static final Color BACKGROUND_COLOR = NeoTheme.BACKGROUND;
	private static final Color SELECTION_COLOR = NeoTheme.SELECTED_PANEL;
	private static final Color HOVER_COLOR = NeoTheme.PANEL_HOVER;
	private static final Color TEXT_COLOR = NeoTheme.TEXT;
	private static final Color TREE_LINE_COLOR = NeoTheme.BORDER;
	private static final Color BORDER_COLOR = NeoTheme.BORDER;
    
    // File type colors
    private static final Map<String, Color> FILE_TYPE_COLORS = new HashMap<>();
    static {
        FILE_TYPE_COLORS.put("java", new Color(0xED8B00));
        FILE_TYPE_COLORS.put("js", new Color(0xF7DF1E));
        FILE_TYPE_COLORS.put("ts", new Color(0x3178C6));
        FILE_TYPE_COLORS.put("py", new Color(0x3776AB));
        FILE_TYPE_COLORS.put("cpp", new Color(0x00599C));
        FILE_TYPE_COLORS.put("c", new Color(0x283593));
        FILE_TYPE_COLORS.put("html", new Color(0xE34F26));
        FILE_TYPE_COLORS.put("css", new Color(0x1572B6));
        FILE_TYPE_COLORS.put("json", new Color(0x000000));
        FILE_TYPE_COLORS.put("xml", new Color(0xFF6600));
        FILE_TYPE_COLORS.put("md", new Color(0x083FA1));
        FILE_TYPE_COLORS.put("txt", new Color(0x89E051));
        FILE_TYPE_COLORS.put("pdf", new Color(0xFF0000));
        FILE_TYPE_COLORS.put("jpg", new Color(0xFF69B4));
        FILE_TYPE_COLORS.put("png", new Color(0xFF69B4));
        FILE_TYPE_COLORS.put("gif", new Color(0xFF69B4));
        FILE_TYPE_COLORS.put("mp4", new Color(0x8A2BE2));
        FILE_TYPE_COLORS.put("mp3", new Color(0x1DB954));
        FILE_TYPE_COLORS.put("zip", new Color(0xFFD700));
        FILE_TYPE_COLORS.put("exe", new Color(0x800080));
        FILE_TYPE_COLORS.put("folder", new Color(0x4CAF50));
    }
    
    // Tree structure
    private TreeNode rootNode;
    private TreeNode selectedNode;
    private TreeNode hoveredNode;
    private List<TreeNode> flattenedNodes;
    
    // Display properties
    private String label;
    private Font font;
    private int scrollOffset = 0;
    private int maxVisibleHeight;
    
    // Interaction
    protected JPopupMenu contextMenu;
    private boolean isDragging = false;
    
    private static final BasicStroke STROKE = new BasicStroke(1);
    private static final Cursor textCursor = new Cursor(Cursor.HAND_CURSOR);

    public TreeDisplay(GraphicsPanel graphicsPanel, String label, Font font, int width, int height) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, width, height));
        this.label = label;
        this.font = font != null ? font : new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        this.maxVisibleHeight = height - PADDING * 2;
        this.flattenedNodes = new ArrayList<>();
        
        // Create a sample root node
        this.rootNode = new TreeNode("Root", NodeType.FOLDER, null);
        updateFlattenedNodes();
        
        graphicsPanel.addKeyListener(this);
        graphicsPanel.addMouseListener(this);
        focusable = true;
        
        setupContextMenu();
    }
    
    private void setupContextMenu() {
        contextMenu = new JPopupMenu();
        
        JMenuItem expandAllItem = new JMenuItem("Expand All");
        expandAllItem.addActionListener(e -> expandAll());
        contextMenu.add(expandAllItem);
        
        JMenuItem collapseAllItem = new JMenuItem("Collapse All");
        collapseAllItem.addActionListener(e -> collapseAll());
        contextMenu.add(collapseAllItem);
        
        contextMenu.addSeparator();
        
        JMenuItem addFolderItem = new JMenuItem("Add Folder");
        addFolderItem.addActionListener(e -> addFolder());
        contextMenu.add(addFolderItem);
        
        JMenuItem addFileItem = new JMenuItem("Add File");
        addFileItem.addActionListener(e -> addFile());
        contextMenu.add(addFileItem);
        
        contextMenu.addSeparator();
        
        JMenuItem deleteItem = new JMenuItem("Delete");
        deleteItem.addActionListener(e -> deleteSelected());
        contextMenu.add(deleteItem);
    }

    @Override
    public void draw(Graphics2D g2d) {
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        
        Font saveFont = g2d.getFont();
        g2d.setFont(font);
        
        LabelBorder.apply(this, label);
        
        // Draw background
        g2d.setColor(BACKGROUND_COLOR);
        g2d.fillRoundRect(0, 0, bounds.getWidth(), bounds.getHeight(), 12, 12);
        
        // Draw border
        Stroke oldStroke = g2d.getStroke();
		g2d.setColor(isFocused() ? NeoTheme.ACCENT : BORDER_COLOR);
        g2d.setStroke(STROKE);
        g2d.drawRoundRect(0, 0, bounds.getWidth(), bounds.getHeight(), 12, 12);
        
        // Set clipping area for content
        Rectangle clipBounds = new Rectangle(PADDING, PADDING, 
            bounds.getWidth() - PADDING * 2, bounds.getHeight() - PADDING * 2);
        g2d.setClip(clipBounds);
        
        // Draw tree nodes
        updateFlattenedNodes();
        drawTree(g2d);
        
        // Reset clipping
        g2d.setClip(null);
        g2d.setStroke(oldStroke);
        g2d.setFont(saveFont);
    }
    
    private void drawTree(Graphics2D g2d) {
        FontMetrics fm = g2d.getFontMetrics();
        int y = PADDING - scrollOffset;
        
        for (int i = 0; i < flattenedNodes.size(); i++) {
            TreeNode node = flattenedNodes.get(i);
            
            // Skip nodes that are not visible
            if (y + NODE_HEIGHT < PADDING || y > bounds.getHeight() - PADDING) {
                y += NODE_HEIGHT;
                continue;
            }
            
            // Update node bounds for click detection
            node.bounds = new Rectangle(PADDING, y, bounds.getWidth() - PADDING * 2, NODE_HEIGHT);
            
            // Draw selection/hover background
            if (node == selectedNode) {
                g2d.setColor(SELECTION_COLOR);
                g2d.fillRect(PADDING, y, bounds.getWidth() - PADDING * 2, NODE_HEIGHT);
            } else if (node == hoveredNode) {
                g2d.setColor(HOVER_COLOR);
                g2d.fillRect(PADDING, y, bounds.getWidth() - PADDING * 2, NODE_HEIGHT);
            }
            
            int x = PADDING + node.depth * INDENT_SIZE;
            
            // Draw tree lines
            drawTreeLines(g2d, node, x, y);
            
            // Draw expand/collapse icon for folders
            if (node.type == NodeType.FOLDER && !node.children.isEmpty()) {
                drawExpandIcon(g2d, node, x, y + NODE_HEIGHT / 2);
                x += EXPAND_ICON_SIZE + ICON_MARGIN;
            } else {
                x += EXPAND_ICON_SIZE + ICON_MARGIN;
            }
            
            // Draw file type icon
            drawFileIcon(g2d, node, x, y + NODE_HEIGHT / 2);
            x += ICON_SIZE + ICON_MARGIN;
            
            // Draw node text
            g2d.setColor(TEXT_COLOR);
            g2d.drawString(node.name, x, y + NODE_HEIGHT / 2 + fm.getAscent() / 2);
            
            y += NODE_HEIGHT;
        }
    }
    
    private void drawTreeLines(Graphics2D g2d, TreeNode node, int x, int y) {
        g2d.setColor(TREE_LINE_COLOR);
        g2d.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{2}, 0));
        
        int centerY = y + NODE_HEIGHT / 2;
        
        // Horizontal line to node
        if (node.parent != null) {
            g2d.drawLine(x - INDENT_SIZE, centerY, x, centerY);
        }
        
        // Vertical line from parent
        if (node.parent != null) {
            int parentX = x - INDENT_SIZE;
            
            // Check if this is the last child
            boolean isLastChild = node.parent.children.indexOf(node) == node.parent.children.size() - 1;
            
            if (isLastChild) {
                // Only draw to this node
                g2d.drawLine(parentX, y, parentX, centerY);
            } else {
                // Draw full vertical line
                g2d.drawLine(parentX, y, parentX, y + NODE_HEIGHT);
            }
        }
        
        g2d.setStroke(STROKE);
    }
    
    private void drawExpandIcon(Graphics2D g2d, TreeNode node, int x, int y) {
        g2d.setColor(TEXT_COLOR);
        int halfSize = EXPAND_ICON_SIZE / 2;
        
        if (node.expanded) {
            // Draw minus (collapse)
            g2d.fillRect(x - halfSize + 2, y - 1, EXPAND_ICON_SIZE - 4, 2);
        } else {
            // Draw plus (expand)
            g2d.fillRect(x - halfSize + 2, y - 1, EXPAND_ICON_SIZE - 4, 2);
            g2d.fillRect(x - 1, y - halfSize + 2, 2, EXPAND_ICON_SIZE - 4);
        }
        
        // Draw border
        g2d.setColor(TREE_LINE_COLOR);
        g2d.drawRect(x - halfSize, y - halfSize, EXPAND_ICON_SIZE, EXPAND_ICON_SIZE);
    }
    
    private void drawFileIcon(Graphics2D g2d, TreeNode node, int x, int y) {
        Color iconColor = getFileTypeColor(node);
        g2d.setColor(iconColor);
        
        int halfSize = ICON_SIZE / 2;
        
        switch (node.type) {
            case FOLDER:
                // Draw folder icon
                g2d.fillRect(x - halfSize, y - halfSize + 2, ICON_SIZE, ICON_SIZE - 4);
                g2d.fillRect(x - halfSize, y - halfSize, ICON_SIZE - 4, 4);
                break;
                
            case IMAGE:
                // Draw image icon (rectangle with mountain/sun)
                g2d.drawRect(x - halfSize, y - halfSize, ICON_SIZE, ICON_SIZE);
                g2d.fillOval(x - halfSize + 2, y - halfSize + 2, 4, 4);
                int[] xPoints = {x - halfSize + 8, x - halfSize + 12, x + halfSize};
                int[] yPoints = {y - 2, y - halfSize + 8, y + halfSize};
                g2d.fillPolygon(xPoints, yPoints, 3);
                break;
                
            case VIDEO:
                // Draw video icon (play button in rectangle)
                g2d.drawRect(x - halfSize, y - halfSize, ICON_SIZE, ICON_SIZE);
                int[] playX = {x - 2, x + 4, x - 2};
                int[] playY = {y - 4, y, y + 4};
                g2d.fillPolygon(playX, playY, 3);
                break;
                
            case AUDIO:
                // Draw audio icon (sound waves)
                g2d.fillRect(x - halfSize, y - 2, 4, 4);
                g2d.drawArc(x - halfSize + 4, y - 6, 6, 12, -90, 180);
                g2d.drawArc(x - halfSize + 6, y - 4, 6, 8, -90, 180);
                break;
                
            case ARCHIVE:
                // Draw archive icon (compressed rectangle)
                g2d.fillRect(x - halfSize, y - halfSize, ICON_SIZE, ICON_SIZE);
                g2d.setColor(BACKGROUND_COLOR);
                for (int i = 0; i < 3; i++) {
                    g2d.drawLine(x - halfSize + 2, y - halfSize + 3 + i * 3, 
                               x + halfSize - 2, y - halfSize + 3 + i * 3);
                }
                break;
                
            case EXECUTABLE:
                // Draw executable icon (gear)
                g2d.fillOval(x - halfSize + 2, y - halfSize + 2, ICON_SIZE - 4, ICON_SIZE - 4);
                g2d.setColor(BACKGROUND_COLOR);
                g2d.fillOval(x - 2, y - 2, 4, 4);
                break;
                
            default:
                // Draw generic file icon
                g2d.fillRect(x - halfSize, y - halfSize + 2, ICON_SIZE - 3, ICON_SIZE - 2);
                g2d.fillPolygon(new int[]{x + halfSize - 3, x + halfSize, x + halfSize}, 
                              new int[]{y - halfSize + 2, y - halfSize + 2, y - halfSize + 5}, 3);
                break;
        }
    }
    
    private Color getFileTypeColor(TreeNode node) {
        if (node.type == NodeType.FOLDER) {
            return FILE_TYPE_COLORS.get("folder");
        }
        
        String extension = getFileExtension(node.name);
		return FILE_TYPE_COLORS.getOrDefault(extension, NeoTheme.TEXT);
    }
    
    private String getFileExtension(String filename) {
        int lastDot = filename.lastIndexOf('.');
        if (lastDot > 0 && lastDot < filename.length() - 1) {
            return filename.substring(lastDot + 1).toLowerCase();
        }
        return "";
    }
    
    private NodeType determineNodeType(String filename) {
        String ext = getFileExtension(filename);
        
        if (ext.matches("jpg|jpeg|png|gif|bmp|svg")) return NodeType.IMAGE;
        if (ext.matches("mp4|avi|mov|wmv|flv|mkv")) return NodeType.VIDEO;
        if (ext.matches("mp3|wav|flac|aac|ogg")) return NodeType.AUDIO;
        if (ext.matches("zip|rar|7z|tar|gz")) return NodeType.ARCHIVE;
        if (ext.matches("exe|msi|app|deb|rpm")) return NodeType.EXECUTABLE;
        
        return NodeType.FILE;
    }
    
    private void updateFlattenedNodes() {
        flattenedNodes.clear();
        if (rootNode != null) {
            flattenNode(rootNode, 0);
        }
    }
    
    private void flattenNode(TreeNode node, int depth) {
        node.depth = depth;
        if (depth > 0) { // Don't show root node
            flattenedNodes.add(node);
        }
        
        if (node.expanded || depth == 0) {
            for (TreeNode child : node.children) {
                flattenNode(child, depth + 1);
            }
        }
    }

    @Override
    public void think(Float delta) {
        if (isHovered() && isEnabled()) {
            hoverCursor = textCursor;
            Vector2D mouse = getCamera().getWorldMouse();
            hoveredNode = getNodeAtPosition(mouse);
        } else {
            hoveredNode = null;
        }
    }
    
    private TreeNode getNodeAtPosition(Vector2D mouse) {
        Vector2D localMouse = mouse.sub(bounds.position);
        
        for (TreeNode node : flattenedNodes) {
            if (node.bounds != null && node.bounds.contains(localMouse.x, localMouse.y)) {
                return node;
            }
        }
        return null;
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
            TreeNode clickedNode = getNodeAtPosition(mouse);
            
            if (clickedNode != null) {
                Vector2D localMouse = mouse.sub(bounds.position);
                int expandIconX = PADDING + clickedNode.depth * INDENT_SIZE;
                
                // Check if clicked on expand/collapse icon
                if (clickedNode.type == NodeType.FOLDER && !clickedNode.children.isEmpty()) {
                    if (localMouse.x >= expandIconX && localMouse.x <= expandIconX + EXPAND_ICON_SIZE) {
                        clickedNode.expanded = !clickedNode.expanded;
                        return;
                    }
                }
                
                // Select node
                selectedNode = clickedNode;
            }
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        // No action needed
    }

    @Override
    public void mouseClicked(MouseEvent e) {
        if (e.getButton() == MouseEvent.BUTTON3 && isHovered() && isEnabled()) {
            contextMenu.show(graphicsPanel, (int) e.getX(), (int) e.getY());
        }
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        if (isHovered()) {
        	amount = -amount;
            scrollOffset += amount * SCROLL_SPEED;
            int maxScroll = Math.max(0, flattenedNodes.size() * NODE_HEIGHT - maxVisibleHeight);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
        }
    }

    @Override
    public void keyPressed(KeyEvent e) {
        if (!isFocused() || !isEnabled()) return;
        
        switch (e.getKeyCode()) {
            case KeyEvent.VK_UP:
                selectPrevious();
                break;
            case KeyEvent.VK_DOWN:
                selectNext();
                break;
            case KeyEvent.VK_LEFT:
                if (selectedNode != null && selectedNode.type == NodeType.FOLDER) {
                    selectedNode.expanded = false;
                }
                break;
            case KeyEvent.VK_RIGHT:
                if (selectedNode != null && selectedNode.type == NodeType.FOLDER) {
                    selectedNode.expanded = true;
                }
                break;
            case KeyEvent.VK_ENTER:
                if (selectedNode != null && selectedNode.type == NodeType.FOLDER) {
                    selectedNode.expanded = !selectedNode.expanded;
                }
                break;
        }
    }
    
    private void selectPrevious() {
        if (flattenedNodes.isEmpty()) return;
        
        if (selectedNode == null) {
            selectedNode = flattenedNodes.get(0);
        } else {
            int index = flattenedNodes.indexOf(selectedNode);
            if (index > 0) {
                selectedNode = flattenedNodes.get(index - 1);
            }
        }
        scrollToSelected();
    }
    
    private void selectNext() {
        if (flattenedNodes.isEmpty()) return;
        
        if (selectedNode == null) {
            selectedNode = flattenedNodes.get(0);
        } else {
            int index = flattenedNodes.indexOf(selectedNode);
            if (index < flattenedNodes.size() - 1) {
                selectedNode = flattenedNodes.get(index + 1);
            }
        }
        scrollToSelected();
    }
    
    private void scrollToSelected() {
        if (selectedNode == null) return;
        
        int index = flattenedNodes.indexOf(selectedNode);
        int nodeY = index * NODE_HEIGHT;
        
        if (nodeY < scrollOffset) {
            scrollOffset = nodeY;
        } else if (nodeY + NODE_HEIGHT > scrollOffset + maxVisibleHeight) {
            scrollOffset = nodeY + NODE_HEIGHT - maxVisibleHeight;
        }
    }
    
    // Public API methods
    public void addFolder() {
        if (selectedNode == null) selectedNode = rootNode;
        TreeNode parent = selectedNode.type == NodeType.FOLDER ? selectedNode : selectedNode.parent;
        if (parent != null) {
            TreeNode newFolder = new TreeNode("New Folder", NodeType.FOLDER, parent);
            parent.children.add(newFolder);
            parent.expanded = true;
        }
    }
    
    public void addFile() {
        if (selectedNode == null) selectedNode = rootNode;
        TreeNode parent = selectedNode.type == NodeType.FOLDER ? selectedNode : selectedNode.parent;
        if (parent != null) {
            TreeNode newFile = new TreeNode("new_file.txt", NodeType.FILE, parent);
            parent.children.add(newFile);
            parent.expanded = true;
        }
    }
    
    public void deleteSelected() {
        if (selectedNode != null && selectedNode.parent != null) {
            selectedNode.parent.children.remove(selectedNode);
            selectedNode = null;
        }
    }
    
    public void expandAll() {
        expandNode(rootNode);
    }
    
    public void collapseAll() {
        collapseNode(rootNode);
    }
    
    private void expandNode(TreeNode node) {
        node.expanded = true;
        for (TreeNode child : node.children) {
            expandNode(child);
        }
    }
    
    private void collapseNode(TreeNode node) {
        node.expanded = false;
        for (TreeNode child : node.children) {
            collapseNode(child);
        }
    }
    
    public TreeNode addNode(String path) {
        String[] parts = path.split("/");
        TreeNode current = rootNode;
        
        for (String part : parts) {
            if (part.isEmpty()) continue;
            
            TreeNode child = current.findChild(part);
            if (child == null) {
                boolean isFolder = !part.contains(".") || part.endsWith("/");
                NodeType type = isFolder ? NodeType.FOLDER : determineNodeType(part);
                child = new TreeNode(part, type, current);
                current.children.add(child);
            }
            current = child;
        }
        
        return current;
    }

    // Tree node class
    private static class TreeNode {
        String name;
        NodeType type;
        TreeNode parent;
        List<TreeNode> children;
        boolean expanded;
        int depth;
        Rectangle bounds;
        
        public TreeNode(String name, NodeType type, TreeNode parent) {
            this.name = name;
            this.type = type;
            this.parent = parent;
            this.children = new ArrayList<>();
            this.expanded = false;
            this.depth = 0;
        }
        
        public TreeNode findChild(String name) {
            for (TreeNode child : children) {
                if (child.name.equals(name)) {
                    return child;
                }
            }
            return null;
        }
        
        public String getPath() {
            if (parent == null || parent.parent == null) {
                return name;
            }
            return parent.getPath() + "/" + name;
        }
    }
    
    // Node types
    private enum NodeType {
        FOLDER, FILE, IMAGE, VIDEO, AUDIO, ARCHIVE, EXECUTABLE
    }

    @Override
    public Object getValue() {
        return selectedNode != null ? selectedNode.getPath() : null;
    }

    @Override
    public void setValue(Object value) {
        if (value instanceof String) {
            String path = (String) value;
            // Find and select node by path
            for (TreeNode node : flattenedNodes) {
                if (path.equals(node.getPath())) {
                    selectedNode = node;
                    scrollToSelected();
                    break;
                }
            }
        }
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
    /**
     * Clear all nodes from the tree, resetting it to an empty state
     */
    public void clearTree() {
        if (rootNode != null) {
            // Clear all children from root node
            rootNode.children.clear();
        }
        
        // Reset selection and hover states
        selectedNode = null;
        hoveredNode = null;
        
        // Reset scroll position
        scrollOffset = 0;
        
        // Update the flattened nodes list
        flattenedNodes.clear();

    }

    /**
     * Clear the tree and optionally set a new root node name
     * @param newRootName The name for the root node, or null to keep current name
     */
    public void clearTree(String newRootName) {
        clearTree();
        
        if (newRootName != null && rootNode != null) {
            rootNode.name = newRootName;
        }
    }

    /**
     * Get the current number of nodes in the tree (excluding root)
     * @return The total number of visible nodes
     */
    public int getNodeCount() {
        return flattenedNodes.size();
    }

    /**
     * Check if the tree is empty (no visible nodes)
     * @return true if the tree has no visible nodes
     */
    public boolean isEmpty() {
        return flattenedNodes.isEmpty();
    }
}
