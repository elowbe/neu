package com.jinteractive.gui.nodes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A comprehensive navigator for NodeGraph objects that provides robust selection,
 * querying, and navigation capabilities.
 * 
 * This class supports multiple selection modes:
 * - Object ID-based selection (Java object identity)
 * - Query-based selection using various criteria
 * - Pattern matching and filtering
 * - Hierarchical and connection-based navigation
 */
public class NodeGraphNavigator {
    
    private final NodeGraph nodeGraph;
    private final Map<Object, Node> nodeIdMap;
    private final Map<Object, Node.Port> terminalIdMap;
    private final Map<String, List<Node>> nodeTitleMap;
    private final Map<String, List<Node.Port>> terminalLabelMap;
    private final Map<Class<?>, List<Node>> nodeTypeMap;
    
    // Selection state
    private final Set<Node> selectedNodes;
    private final Set<Node.Port> selectedTerminals;
    private Node lastSelectedNode;
    private Node.Port lastSelectedTerminal;
    
    /**
     * Creates a new NodeGraphNavigator for the specified NodeGraph.
     * 
     * @param nodeGraph The NodeGraph to navigate
     */
    public NodeGraphNavigator(NodeGraph nodeGraph) {
        this.nodeGraph = nodeGraph;
        this.nodeIdMap = new HashMap<>();
        this.terminalIdMap = new HashMap<>();
        this.nodeTitleMap = new HashMap<>();
        this.terminalLabelMap = new HashMap<>();
        this.nodeTypeMap = new HashMap<>();
        this.selectedNodes = new HashSet<>();
        this.selectedTerminals = new HashSet<>();
        
        refreshIndexes();
    }
    
    /**
     * Refreshes all internal indexes. Call this when the NodeGraph structure changes.
     */
    public void refreshIndexes() {
        nodeIdMap.clear();
        terminalIdMap.clear();
        nodeTitleMap.clear();
        terminalLabelMap.clear();
        nodeTypeMap.clear();
        
        for (Node node : nodeGraph.nodes) {
            if (node != null && !node.isDestroyed()) {
                // Index by object ID
                nodeIdMap.put(System.identityHashCode(node), node);
                
                // Index by title
                String title = node.getTitle();
                nodeTitleMap.computeIfAbsent(title, k -> new ArrayList<>()).add(node);
                
                // Index by class type
                Class<?> nodeClass = node.getClass();
                nodeTypeMap.computeIfAbsent(nodeClass, k -> new ArrayList<>()).add(node);
                
                // Index terminals
                for (Node.Port terminal : node.ports) {
                    if (terminal != null) {
                        terminalIdMap.put(System.identityHashCode(terminal), terminal);
                        
                        String label = terminal.getLabel();
                        terminalLabelMap.computeIfAbsent(label, k -> new ArrayList<>()).add(terminal);
                    }
                }
            }
        }
    }
    
    // ==================== NODE SELECTION METHODS ====================
    
    /**
     * Selects a node by its Java object identity.
     * 
     * @param node The node to select
     * @return true if the node was found and selected, false otherwise
     */
    public boolean selectNode(Node node) {
        if (node != null && nodeGraph.nodes.contains(node) && !node.isDestroyed()) {
            selectedNodes.add(node);
            lastSelectedNode = node;
            
            return true;
        }
        return false;
    }
    
    /**
     * Selects a node by its object ID (System.identityHashCode).
     * 
     * @param objectId The object ID of the node
     * @return true if the node was found and selected, false otherwise
     */
    public boolean selectNodeById(int objectId) {
        Node node = nodeIdMap.get(objectId);
        return selectNode(node);
    }
    
    /**
     * Selects nodes by their title (exact match).
     * 
     * @param title The exact title to match
     * @return Number of nodes selected
     */
    public int selectNodesByTitle(String title) {
        List<Node> nodes = nodeTitleMap.get(title);
        if (nodes != null) {
            for (Node node : nodes) {
                if (!node.isDestroyed()) {
                    selectedNodes.add(node);
                    lastSelectedNode = node;
                }
            }
            return nodes.size();
        }
        return 0;
    }
    
    /**
     * Selects nodes by title pattern (regex).
     * 
     * @param pattern The regex pattern to match against titles
     * @return Number of nodes selected
     */
    public int selectNodesByTitlePattern(String pattern) {
        Pattern regex = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
        int count = 0;
        
        for (Node node : nodeGraph.nodes) {
            if (node != null && !node.isDestroyed() && regex.matcher(node.getTitle()).matches()) {
                selectedNodes.add(node);
                lastSelectedNode = node;
                count++;
            }
        }
        
        return count;
    }
    
    /**
     * Selects nodes by class type.
     * 
     * @param nodeClass The class type to match
     * @return Number of nodes selected
     */
    public int selectNodesByType(Class<?> nodeClass) {
        List<Node> nodes = nodeTypeMap.get(nodeClass);
        if (nodes != null) {
            for (Node node : nodes) {
                if (!node.isDestroyed()) {
                    selectedNodes.add(node);
                    lastSelectedNode = node;
                }
            }
            return nodes.size();
        }
        return 0;
    }
    
    /**
     * Selects nodes using a custom predicate.
     * 
     * @param predicate The predicate to test nodes against
     * @return Number of nodes selected
     */
    public int selectNodesByPredicate(Predicate<Node> predicate) {
        int count = 0;
        for (Node node : nodeGraph.nodes) {
            if (node != null && !node.isDestroyed() && predicate.test(node)) {
                selectedNodes.add(node);
                lastSelectedNode = node;
                count++;
            }
        }
        return count;
    }
    
    /**
     * Selects nodes that are connected to the specified node.
     * 
     * @param node The node to find connections for
     * @param includeAncestors Whether to include ancestor nodes
     * @param includeDescendants Whether to include descendant nodes
     * @return Number of nodes selected
     */
    public int selectConnectedNodes(Node node, boolean includeAncestors, boolean includeDescendants) {
        int count = 0;
        
        if (includeAncestors) {
            ArrayList<Node> ancestors = nodeGraph.getAllAncestors(node);
            for (Node ancestor : ancestors) {
                selectedNodes.add(ancestor);
                count++;
            }
        }
        
        if (includeDescendants) {
            ArrayList<Node> descendants = nodeGraph.getAllDescendents(node);
            for (Node descendant : descendants) {
                selectedNodes.add(descendant);
                count++;
            }
        }
        
        if (count > 0) {
            lastSelectedNode = node;
        }
        
        return count;
    }
    
    // ==================== TERMINAL SELECTION METHODS ====================
    
    /**
     * Selects a terminal by its Java object identity.
     * 
     * @param terminal The terminal to select
     * @return true if the terminal was found and selected, false otherwise
     */
    public boolean selectTerminal(Node.Port terminal) {
        if (terminal != null && nodeGraph.allPorts.contains(terminal)) {
            selectedTerminals.add(terminal);
            terminal.selected = true;
            lastSelectedTerminal = terminal;
            return true;
        }
        return false;
    }
    
    /**
     * Selects a terminal by its object ID.
     * 
     * @param objectId The object ID of the terminal
     * @return true if the terminal was found and selected, false otherwise
     */
    public boolean selectTerminalById(int objectId) {
        Node.Port terminal = terminalIdMap.get(objectId);
        return selectTerminal(terminal);
    }
    
    /**
     * Selects terminals by their label (exact match).
     * 
     * @param label The exact label to match
     * @return Number of terminals selected
     */
    public int selectTerminalsByLabel(String label) {
        List<Node.Port> terminals = terminalLabelMap.get(label);
        if (terminals != null) {
            for (Node.Port terminal : terminals) {
                if (nodeGraph.allPorts.contains(terminal)) {
                    selectedTerminals.add(terminal);
                    terminal.selected = true;
                    lastSelectedTerminal = terminal;
                }
            }
            return terminals.size();
        }
        return 0;
    }
    
    /**
     * Selects terminals by label pattern (regex).
     * 
     * @param pattern The regex pattern to match against labels
     * @return Number of terminals selected
     */
    public int selectTerminalsByLabelPattern(String pattern) {
        Pattern regex = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
        int count = 0;
        
        for (Node.Port terminal : nodeGraph.allPorts) {
            if (terminal != null && regex.matcher(terminal.getLabel()).matches()) {
                selectedTerminals.add(terminal);
                terminal.selected = true;
                lastSelectedTerminal = terminal;
                count++;
            }
        }
        
        return count;
    }
    
    /**
     * Selects terminals by type (input/output).
     * 
     * @param isInput Whether to select input or output terminals
     * @return Number of terminals selected
     */
    public int selectTerminalsByType(boolean isInput) {
        int count = 0;
        for (Node.Port terminal : nodeGraph.allPorts) {
            if (terminal != null && terminal.isInput == isInput) {
                selectedTerminals.add(terminal);
                terminal.selected = true;
                lastSelectedTerminal = terminal;
                count++;
            }
        }
        return count;
    }
    
    /**
     * Selects terminals using a custom predicate.
     * 
     * @param predicate The predicate to test terminals against
     * @return Number of terminals selected
     */
    public int selectTerminalsByPredicate(Predicate<Node.Port> predicate) {
        int count = 0;
        for (Node.Port terminal : nodeGraph.allPorts) {
            if (terminal != null && predicate.test(terminal)) {
                selectedTerminals.add(terminal);
                terminal.selected = true;
                lastSelectedTerminal = terminal;
                count++;
            }
        }
        return count;
    }
    
    /**
     * Selects terminals that are connected to the specified terminal.
     * 
     * @param terminal The terminal to find connections for
     * @return Number of terminals selected
     */
    public int selectConnectedTerminals(Node.Port terminal) {
        int count = 0;
        
        if (terminal != null) {
            // Select the connected terminal
            Node.Port connected = terminal.getConnected();
            if (connected != null) {
                selectedTerminals.add(connected);
                connected.selected = true;
                lastSelectedTerminal = connected;
                count++;
            }
            
            // Select all terminals connected to this terminal
            for (Node.Port other : nodeGraph.allPorts) {
                if (other != null && other.getConnected() == terminal) {
                    selectedTerminals.add(other);
                    other.selected = true;
                    count++;
                }
            }
        }
        
        return count;
    }
    
    // ==================== QUERY METHODS (NON-SELECTION) ====================
    
    /**
     * Finds a node by its object ID without selecting it.
     * 
     * @param objectId The object ID of the node
     * @return The node if found, null otherwise
     */
    public Node findNodeById(int objectId) {
        return nodeIdMap.get(objectId);
    }
    
    /**
     * Finds nodes by title without selecting them.
     * 
     * @param title The exact title to match
     * @return List of matching nodes
     */
    public List<Node> findNodesByTitle(String title) {
        List<Node> nodes = nodeTitleMap.get(title);
        if (nodes != null) {
            return nodes.stream()
                .filter(node -> !node.isDestroyed())
                .collect(Collectors.toList());
        }
        return new ArrayList<>();
    }
    
    /**
     * Finds nodes by title pattern without selecting them.
     * 
     * @param pattern The regex pattern to match
     * @return List of matching nodes
     */
    public List<Node> findNodesByTitlePattern(String pattern) {
        Pattern regex = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
        return nodeGraph.nodes.stream()
            .filter(node -> node != null && !node.isDestroyed() && regex.matcher(node.getTitle()).matches())
            .collect(Collectors.toList());
    }
    
    /**
     * Finds nodes by type without selecting them.
     * 
     * @param nodeClass The class type to match
     * @return List of matching nodes
     */
    public List<Node> findNodesByType(Class<?> nodeClass) {
        List<Node> nodes = nodeTypeMap.get(nodeClass);
        if (nodes != null) {
            return nodes.stream()
                .filter(node -> !node.isDestroyed())
                .collect(Collectors.toList());
        }
        return new ArrayList<>();
    }
    
    /**
     * Finds a terminal by its object ID without selecting it.
     * 
     * @param objectId The object ID of the terminal
     * @return The terminal if found, null otherwise
     */
    public Node.Port findTerminalById(int objectId) {
        return terminalIdMap.get(objectId);
    }
    
    /**
     * Finds terminals by label without selecting them.
     * 
     * @param label The exact label to match
     * @return List of matching terminals
     */
    public List<Node.Port> findTerminalsByLabel(String label) {
        List<Node.Port> terminals = terminalLabelMap.get(label);
        if (terminals != null) {
            return terminals.stream()
                .filter(terminal -> nodeGraph.allPorts.contains(terminal))
                .collect(Collectors.toList());
        }
        return new ArrayList<>();
    }
    
    /**
     * Finds terminals by label pattern without selecting them.
     * 
     * @param pattern The regex pattern to match
     * @return List of matching terminals
     */
    public List<Node.Port> findTerminalsByLabelPattern(String pattern) {
        Pattern regex = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
        return nodeGraph.allPorts.stream()
            .filter(terminal -> terminal != null && regex.matcher(terminal.getLabel()).matches())
            .collect(Collectors.toList());
    }
    
    /**
     * Finds terminals by type without selecting them.
     * 
     * @param isInput Whether to find input or output terminals
     * @return List of matching terminals
     */
    public List<Node.Port> findTerminalsByType(boolean isInput) {
        return nodeGraph.allPorts.stream()
            .filter(terminal -> terminal != null && terminal.isInput == isInput)
            .collect(Collectors.toList());
    }
    
    // ==================== SELECTION MANAGEMENT ====================
    
    /**
     * Clears all current selections.
     */
    public void clearSelection() {
        selectedNodes.clear();
        selectedTerminals.clear();
        lastSelectedNode = null;
        lastSelectedTerminal = null;
    }
    
    /**
     * Clears only node selections.
     */
    public void clearNodeSelection() {
        selectedNodes.clear();
        lastSelectedNode = null;
    }
    
    /**
     * Clears only terminal selections.
     */
    public void clearTerminalSelection() {
        for (Node.Port terminal : selectedTerminals) terminal.selected = false;
        selectedTerminals.clear();
        lastSelectedTerminal = null;
    }
    
    /**
     * Removes a specific node from selection.
     * 
     * @param node The node to deselect
     */
    public void deselectNode(Node node) {
        selectedNodes.remove(node);
        if (lastSelectedNode == node) {
            lastSelectedNode = selectedNodes.isEmpty() ? null : selectedNodes.iterator().next();
        }
    }
    
    /**
     * Removes a specific terminal from selection.
     * 
     * @param terminal The terminal to deselect
     */
    public void deselectTerminal(Node.Port terminal) {
        selectedTerminals.remove(terminal);
        if (terminal != null) terminal.selected = false;
        if (lastSelectedTerminal == terminal) {
            lastSelectedTerminal = selectedTerminals.isEmpty() ? null : selectedTerminals.iterator().next();
        }
    }
    
    // ==================== GETTERS ====================
    
    /**
     * Gets the currently selected nodes.
     * 
     * @return Set of selected nodes
     */
    public Set<Node> getSelectedNodes() {
        return new HashSet<>(selectedNodes);
    }
    
    /**
     * Gets the currently selected terminals.
     * 
     * @return Set of selected terminals
     */
    public Set<Node.Port> getSelectedTerminals() {
        return new HashSet<>(selectedTerminals);
    }
    
    /**
     * Gets the last selected node.
     * 
     * @return The last selected node, or null if none
     */
    public Node getLastSelectedNode() {
        return lastSelectedNode;
    }
    
    /**
     * Gets the last selected terminal.
     * 
     * @return The last selected terminal, or null if none
     */
    public Node.Port getLastSelectedTerminal() {
        return lastSelectedTerminal;
    }
    
    /**
     * Gets the number of selected nodes.
     * 
     * @return Number of selected nodes
     */
    public int getSelectedNodeCount() {
        return selectedNodes.size();
    }
    
    /**
     * Gets the number of selected terminals.
     * 
     * @return Number of selected terminals
     */
    public int getSelectedTerminalCount() {
        return selectedTerminals.size();
    }
    
    /**
     * Gets the associated NodeGraph.
     * 
     * @return The NodeGraph being navigated
     */
    public NodeGraph getNodeGraph() {
        return nodeGraph;
    }
    
    // ==================== UTILITY METHODS ====================
    
    /**
     * Gets the object ID for a node.
     * 
     * @param node The node
     * @return The object ID (System.identityHashCode)
     */
    public static int getNodeId(Node node) {
        return System.identityHashCode(node);
    }
    
    /**
     * Gets the object ID for a terminal.
     * 
     * @param terminal The terminal
     * @return The object ID (System.identityHashCode)
     */
    public static int getTerminalId(Node.Port terminal) {
        return System.identityHashCode(terminal);
    }
    
    /**
     * Checks if a node is currently selected.
     * 
     * @param node The node to check
     * @return true if the node is selected
     */
    public boolean isNodeSelected(Node node) {
        return selectedNodes.contains(node);
    }
    
    /**
     * Checks if a terminal is currently selected.
     * 
     * @param terminal The terminal to check
     * @return true if the terminal is selected
     */
    public boolean isTerminalSelected(Node.Port terminal) {
        return selectedTerminals.contains(terminal);
    }
    
    /**
     * Gets all nodes in the graph.
     * 
     * @return List of all non-destroyed nodes
     */
    public List<Node> getAllNodes() {
        return nodeGraph.nodes.stream()
            .filter(node -> node != null && !node.isDestroyed())
            .collect(Collectors.toList());
    }
    
    /**
     * Gets all terminals in the graph.
     * 
     * @return List of all terminals
     */
    public List<Node.Port> getAllTerminals() {
        return new ArrayList<>(nodeGraph.allPorts);
    }
    
    /**
     * Gets all input terminals in the graph.
     * 
     * @return List of all input terminals
     */
    public List<Node.Port> getAllInputTerminals() {
        return findTerminalsByType(true);
    }
    
    /**
     * Gets all output terminals in the graph.
     * 
     * @return List of all output terminals
     */
    public List<Node.Port> getAllOutputTerminals() {
        return findTerminalsByType(false);
    }
    
    /**
     * Gets all connected terminals in the graph.
     * 
     * @return List of all terminals that have connections
     */
    public List<Node.Port> getAllConnectedTerminals() {
        return nodeGraph.allPorts.stream()
            .filter(terminal -> terminal != null && terminal.getConnected() != null)
            .collect(Collectors.toList());
    }
    
    /**
     * Gets all disconnected terminals in the graph.
     * 
     * @return List of all terminals that have no connections
     */
    public List<Node.Port> getAllDisconnectedTerminals() {
        return nodeGraph.allPorts.stream()
            .filter(terminal -> terminal != null && terminal.getConnected() == null)
            .collect(Collectors.toList());
    }
}
