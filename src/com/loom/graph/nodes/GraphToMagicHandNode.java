package com.loom.graph.nodes;

import com.jinteractive.main.AppDirs;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class GraphToMagicHandNode extends Node {
    {
        nodeDescription = "Converts a Graph into MagicHand commands for recreating nodes, settings, and connections, optionally including comments, line numbers, positions, and optimized ordering. Returns command text and command count.";
    }

    
    public GraphToMagicHandNode(Graph graph) {
        super(graph);
        this.category = "Code Generation";
        
        // Input: the graph to convert
        addAttribute(new Attribute(this, Graph.class, "inputGraph", IOState.INPUT, true));
        
        // Configuration options
        addAttribute(new Attribute(this, Boolean.class, "includeLineNumbers", IOState.INPUT, false, true));
        addAttribute(new Attribute(this, Boolean.class, "includeComments", IOState.INPUT, false, true));
        addAttribute(new Attribute(this, Boolean.class, "includePositions", IOState.INPUT, false, false));
        addAttribute(new Attribute(this, Boolean.class, "optimizeOrder", IOState.INPUT, false, true));
        
        // Output: the generated MagicHand commands
        addAttribute(new Attribute(this, String.class, "magicHandCode", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, Integer.class, "commandCount", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Graph inputGraph = getAttributeValueAs("inputGraph", Graph.class);
        boolean includeLineNumbers = getAttributeValueAs("includeLineNumbers", Boolean.class);
        boolean includeComments = getAttributeValueAs("includeComments", Boolean.class);
        boolean includePositions = getAttributeValueAs("includePositions", Boolean.class);
        boolean optimizeOrder = getAttributeValueAs("optimizeOrder", Boolean.class);
        
        if (inputGraph == null) {
            setAttribute("error", "Input graph is required");
            return;
        }
        
        try {
            String magicHandCode = convertGraphToMagicHand(inputGraph, includeLineNumbers, includeComments, includePositions, optimizeOrder);
            setAttribute("magicHandCode", magicHandCode);
            
            // Count non-comment lines
            int commandCount = (int) magicHandCode.lines()
                .filter(line -> !line.trim().isEmpty() && !line.trim().startsWith("#"))
                .count();
            setAttribute("commandCount", commandCount);
            
        } catch (Exception e) {
            setAttribute("error", "Failed to convert graph: " + e.getMessage());
        }
    }
    
    private String convertGraphToMagicHand(Graph graph, boolean includeLineNumbers, boolean includeComments, boolean includePositions, boolean optimizeOrder) {
        StringBuilder code = new StringBuilder();
        ArrayList<Node> nodes = new ArrayList<>(graph.getNodeList());
        Map<Integer, Integer> nodeIndexMap = new HashMap<>();
        int commandIndex = 0;
        
        if (includeComments) {
            code.append("# === Generated MagicHand Script ===\n");
            code.append("# Total nodes: ").append(nodes.size()).append("\n");
            code.append("# Generated from Graph with ID references\n\n");
        }
        
        // Sort nodes if optimization is enabled (topological sort for dependencies)
        if (optimizeOrder) {
            nodes = topologicalSort(nodes);
        }
        
        // Phase 1: Create all nodes
        if (includeComments) {
            code.append("# === Phase 1: Create Nodes ===\n");
        }
        
        for (Node node : nodes) {
            String createCommand = generateCreateCommand(node);
            if (createCommand != null) {
                appendCommand(code, commandIndex, createCommand, includeLineNumbers);
                nodeIndexMap.put(node.getID(), commandIndex);
                commandIndex++;
            }
        }
        
        if (includeComments) {
            code.append("\n# === Phase 2: Set Values ===\n");
        }
        
        // Phase 2: Set quick values
        for (Node node : nodes) {
            Integer nodeIndex = nodeIndexMap.get(node.getID());
            if (nodeIndex == null) continue;
            
            // Set quick values for attributes
            for (Attribute attr : node.getAttributes()) {
                if (!attr.isInput()) continue;
                
                String quickKey = "quick_" + attr.label;
                if (node.properties.has(quickKey) && attr.getConnected() == null) {
                    Object quickValue = node.properties.get(quickKey);
                    if (quickValue != null && !quickValue.toString().trim().isEmpty()) {
                        // Skip default values for enabled
                        if (attr.label.equals("enabled") && quickValue.equals(true)) {
                            continue;
                        }
                        
                        appendCommand(code, commandIndex, "getid @" + nodeIndex + " \"" + attr.label + "\"", includeLineNumbers);
                        commandIndex++;
                        appendCommand(code, commandIndex, "goto @" + (commandIndex - 1), includeLineNumbers);
                        commandIndex++;
                        appendCommand(code, commandIndex, "set " + formatValue(quickValue), includeLineNumbers);
                        commandIndex++;
                    }
                }
            }
            
            // Set position if requested
            if (includePositions && node.properties.has("x") && node.properties.has("y")) {
                double x = node.properties.getDouble("x");
                double y = node.properties.getDouble("y");
                if (includeComments) {
                    code.append("# Position node at (").append(x).append(", ").append(y).append(")\n");
                }
                // Note: MagicHand doesn't have direct position setting, this would need a custom command
            }
        }
        
        if (includeComments) {
            code.append("\n# === Phase 3: Create Connections ===\n");
        }
        
        // Phase 3: Create connections
        Set<String> processedConnections = new HashSet<>();
        
        for (Node node : nodes) {
            for (Attribute attr : node.getAttributes()) {
                if (!attr.isInput() || attr.getConnected() == null) continue;
                
                Attribute sourceAttr = attr.getConnected();
                String connectionKey = sourceAttr.parent.getID() + ":" + sourceAttr.label + "->" + 
                                     node.getID() + ":" + attr.label;
                
                if (processedConnections.contains(connectionKey)) continue;
                processedConnections.add(connectionKey);
                
                Integer sourceNodeIndex = nodeIndexMap.get(sourceAttr.parent.getID());
                Integer targetNodeIndex = nodeIndexMap.get(node.getID());
                
                if (sourceNodeIndex != null && targetNodeIndex != null) {
                    if (includeComments) {
                        code.append("# Connect ").append(getNodeDisplayName(sourceAttr.parent))
                            .append(".").append(sourceAttr.label).append(" -> ")
                            .append(getNodeDisplayName(node)).append(".").append(attr.label).append("\n");
                    }
                    
                    // Get source terminal ID
                    appendCommand(code, commandIndex, "getid @" + sourceNodeIndex + " \"" + sourceAttr.label + "\"", includeLineNumbers);
                    int sourceTerminalIndex = commandIndex;
                    commandIndex++;
                    
                    // Get target terminal ID
                    appendCommand(code, commandIndex, "getid @" + targetNodeIndex + " \"" + attr.label + "\"", includeLineNumbers);
                    int targetTerminalIndex = commandIndex;
                    commandIndex++;
                    
                    // Create connection
                    appendCommand(code, commandIndex, "connect @" + sourceTerminalIndex + " @" + targetTerminalIndex, includeLineNumbers);
                    commandIndex++;
                }
            }
        }
        
        if (includeComments) {
            code.append("\n# === Script Complete ===\n");
            code.append("# Total commands: ").append(commandIndex).append("\n");
        }
        
        return code.toString();
    }

    private static void appendCommand(StringBuilder code, int index, String command, boolean includeLineNumbers) {
        if (includeLineNumbers) {
            code.append(index).append(": ");
        }
        code.append(command).append("\n");
    }
    
    private String generateCreateCommand(Node node) {
        String className = node.getClass().getSimpleName();
        
        // Handle special node types
        if (className.equals("ModuleInputNode")) {
            try {
                String label = node.properties.getString("label");
                String type = node.properties.getString("type");
                String simpleType = getSimpleTypeName(type);
                return "createinput " + simpleType + " \"" + label + "\"";
            } catch (Exception e) {
                return "createinput Object \"input\"";
            }
        }
        
        if (className.equals("ModuleOutputNode")) {
            try {
                String label = node.properties.getString("label");
                String type = node.properties.getString("type");
                String simpleType = getSimpleTypeName(type);
                return "createoutput " + simpleType + " \"" + label + "\"";
            } catch (Exception e) {
                return "createoutput Object \"output\"";
            }
        }
        
        // Handle AutoComfyUIWorkflowNode
        if (className.equals("AutoComfyUIWorkflowNode")) {
            if (node.properties.has("title")) {
                // This is a complex case - for now just create with class name
                return "create " + className;
            }
        }
        
        // Handle ModuleNode
        if (className.equals("ModuleNode")) {
            // Module nodes must be imported from the original .neu file (stored in
            // the node's "origin" property by Neu#importModule); otherwise playback
            // would create an empty ModuleNode with no subgraph.
            String origin = null;
            try {
                if (node.properties != null && node.properties.has("origin")) {
                    origin = node.properties.getString("origin");
                }
            } catch (Exception ignore) {
            }
            if (origin != null && !origin.trim().isEmpty()) {
                String pathArg = normalizeModuleOrigin(origin);
                return "createmodule \"" + escapeArg(pathArg) + "\"";
            }
            // Fallback: no origin available (older graphs) - best effort.
            return "create " + className;
        }
        
        // Remove "Node" suffix if present for cleaner commands
        if (className.endsWith("Node")) {
            className = className.substring(0, className.length() - 4);
        }
        
        return "create " + className;
    }

    /**
     * Normalizes a ModuleNode origin path into a portable script argument.
     *
     * - If the file is under the local {@code projects/} folder, returns a
     *   {@code projects/}-relative path (using forward slashes).
     * - Otherwise returns the absolute path.
     * - The {@code .neu} extension is stripped when present (MagicHand can
     *   auto-append it during resolution).
     */
    private static String normalizeModuleOrigin(String origin) {
        if (origin == null) return "";
        String trimmed = origin.trim();
        if (trimmed.isEmpty()) return "";
        try {
            java.nio.file.Path projects = AppDirs.dir("projects").toPath().toAbsolutePath().normalize();
            java.nio.file.Path originPath = new File(trimmed).toPath().toAbsolutePath().normalize();
            String candidate;
            if (originPath.startsWith(projects)) {
                candidate = projects.relativize(originPath).toString().replace('\\', '/');
            } else {
                candidate = originPath.toString().replace('\\', '/');
            }
            if (candidate.toLowerCase().endsWith(".neu")) {
                candidate = candidate.substring(0, candidate.length() - 4);
            }
            return candidate;
        } catch (Exception e) {
            String candidate = trimmed.replace('\\', '/');
            if (candidate.toLowerCase().endsWith(".neu")) {
                candidate = candidate.substring(0, candidate.length() - 4);
            }
            return candidate;
        }
    }

    private static String escapeArg(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
    
    private String getSimpleTypeName(String fullTypeName) {
        if (fullTypeName == null) return "Object";
        
        // Extract simple class name
        String simpleName = fullTypeName.substring(fullTypeName.lastIndexOf('.') + 1);
        
        // Common type mappings
        switch (simpleName) {
            case "String": return "Text";
            case "Boolean": return "Boolean";
            case "Integer": case "Double": case "Float": case "Long": return "Number";
            case "BufferedImage": return "Image";
            case "Video": return "Video";
            case "JSONObject": return "Object";
            case "JSONArray": return "Array";
            default: return simpleName;
        }
    }
    
    private String formatValue(Object value) {
        if (value == null) return "null";
        
        if (value instanceof String) {
            String strValue = (String) value;
            // Escape quotes and newlines
            strValue = strValue.replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
            return "\"" + strValue + "\"";
        }
        
        if (value instanceof Boolean || value instanceof Number) {
            return value.toString();
        }
        
        // For other types, convert to string and quote
        String strValue = value.toString().replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
        return "\"" + strValue + "\"";
    }
    
    private String getNodeDisplayName(Node node) {
        if (node.properties.has("label")) {
            return node.properties.getString("label");
        }
        if (node.properties.has("title")) {
            return node.properties.getString("title");
        }
        return node.getClass().getSimpleName();
    }
    
    private ArrayList<Node> topologicalSort(ArrayList<Node> nodes) {
        // Simple topological sort based on dependencies
        ArrayList<Node> sorted = new ArrayList<>();
        Set<Node> visited = new HashSet<>();
        Set<Node> visiting = new HashSet<>();
        
        for (Node node : nodes) {
            if (!visited.contains(node)) {
                topologicalSortVisit(node, visited, visiting, sorted);
            }
        }
        
        return sorted;
    }
    
    private void topologicalSortVisit(Node node, Set<Node> visited, Set<Node> visiting, ArrayList<Node> sorted) {
        if (visiting.contains(node)) {
            // Cycle detected, skip to avoid infinite loop
            return;
        }
        
        if (visited.contains(node)) {
            return;
        }
        
        visiting.add(node);
        
        // Visit dependencies first (nodes that this node depends on)
        for (Attribute attr : node.getAttributes()) {
            if (attr.isInput() && attr.getConnected() != null) {
                Node dependency = attr.getConnected().parent;
                if (!visited.contains(dependency)) {
                    topologicalSortVisit(dependency, visited, visiting, sorted);
                }
            }
        }
        
        visiting.remove(node);
        visited.add(node);
        sorted.add(0, node); // Add to beginning for correct order
    }
}