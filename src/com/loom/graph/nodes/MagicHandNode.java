package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.List;

import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.neoloom.main.MagicHand;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;

public class MagicHandNode extends Node {
    public MagicHandNode(Graph graph) {
        super(graph);
        nodeDescription = "Executes newline-separated MagicHand commands against a supplied live NeuGraph or NodeGraph, modifying that graph as instructed. Returns command results, total/success/error counts, and a status summary.";
        addAttribute(new Attribute(this, Object.class, "nodeGraph", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "commands", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "results", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "commandCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "successCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "errorCount", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object nodeGraphObj = getAttribute("nodeGraph").getValue();
        String commands = getAttribute("commands").getValue().toString();
        
        if (nodeGraphObj == null || commands == null || commands.trim().isEmpty()) {
            setAttribute("status", "Error: Missing nodeGraph or commands");
            setAttribute("results", null);
            setAttribute("commandCount", 0);
            setAttribute("successCount", 0);
            setAttribute("errorCount", 0);
            return;
        }
        
        try {
            // Create MagicHand instance based on the type of nodeGraph
            MagicHand magicHand = null;
            String graphType = "";
            
            if (nodeGraphObj instanceof NeuGraph) {
                NeuGraph neuGraph = (NeuGraph) nodeGraphObj;
                GraphicsPanel panel = neuGraph.getPanel();
                Camera camera = new Camera(panel);
                magicHand = new MagicHand(neuGraph, camera);
                graphType = "NeuGraph";
            } else if (nodeGraphObj instanceof NodeGraph) {
                NodeGraph nodeGraph = (NodeGraph) nodeGraphObj;
                GraphicsPanel panel = nodeGraph.getPanel();
                Camera camera = new Camera(panel);
                magicHand = new MagicHand(nodeGraph, camera);
                graphType = "NodeGraph";
            } else {
                setAttribute("status", "Error: Input must be a NeuGraph or NodeGraph, got: " + nodeGraphObj.getClass().getSimpleName());
                setAttribute("results", null);
                setAttribute("commandCount", 0);
                setAttribute("successCount", 0);
                setAttribute("errorCount", 0);
                return;
            }
            Neu.neu.magicHands.add(magicHand);
            // Execute the commands
            Object[] results = magicHand.executeNewlineSequence(commands, null);
            magicHand.destroy();
            // Analyze results
            int totalCommands = results.length;
            int successCount = 0;
            int errorCount = 0;
            List<String> errors = new ArrayList<>();
            
            for (Object result : results) {
                if (result instanceof String && ((String) result).startsWith("Error:")) {
                    errorCount++;
                    errors.add((String) result);
                } else if (result instanceof String && ((String) result).startsWith("Skipped:")) {
                    // Skipped commands are not errors
                } else {
                    successCount++;
                }
            }
            
            // Set outputs
            setAttribute("results", results);
            setAttribute("commandCount", totalCommands);
            setAttribute("successCount", successCount);
            setAttribute("errorCount", errorCount);
            
            // Create detailed status message
            StringBuilder status = new StringBuilder();
            status.append("Success: Executed ").append(totalCommands).append(" commands on ").append(graphType);
            status.append(" (").append(successCount).append(" successful, ").append(errorCount).append(" errors)");
            
            if (errorCount > 0) {
                status.append("\nErrors:\n");
                for (int i = 0; i < Math.min(errors.size(), 3); i++) {
                    status.append("  ").append(errors.get(i)).append("\n");
                }
                if (errors.size() > 3) {
                    status.append("  ... and ").append(errors.size() - 3).append(" more errors");
                }
            }
            
            setAttribute("status", status.toString());
            
        } catch (Exception e) {
            setAttribute("status", "Error: " + e.getMessage() + "\nStack trace: " + e.getStackTrace()[0]);
            setAttribute("results", null);
            setAttribute("commandCount", 0);
            setAttribute("successCount", 0);
            setAttribute("errorCount", 1);
        }
    }
}
