package com.loom.graph.nodes;

import com.jinteractive.main.AppDirs;
import java.io.File;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Node that stops a running .neu file execution.
 * 
 * Inputs:
 * - filePath: Path to the .neu file to stop (preferred - stops by file path)
 * - graphId: Unique identifier of the running graph (alternative - for backwards compatibility)
 * 
 * Outputs:
 * - status: Status message
 * - stopped: Boolean indicating if a graph was stopped
 */
public class StopNeuFileNode extends Node {
    {
        nodeDescription = "Stops a graph previously launched by RunNeuFileNode, identifying it by its registered graphId or resolved .neu file path, and reports whether it was stopped.";
    }

    
    public StopNeuFileNode(Graph graph) {
        super(graph);
        
        // Input: File path to stop (preferred method - singleton by file)
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, false));
        
        // Input: Graph ID from RunNeuFileNode (alternative method - for backwards compatibility)
        addAttribute(new Attribute(this, String.class, "graphId", IOState.INPUT, false));
        
        // Output: Status message
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        
        // Output: Whether a graph was successfully stopped
        addAttribute(new Attribute(this, Boolean.class, "stopped", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            // Try to get file path first (preferred method)
            Object filePathValue = getAttribute("filePath").getValue();
            String filePath = null;
            if (filePathValue != null && !filePathValue.toString().trim().isEmpty()) {
                filePath = filePathValue.toString().trim();
                // Clean up quotes if present
                filePath = filePath.replace("\"", "").replace("'", "").trim();
                
                // Ensure .neu extension
                if (!filePath.toLowerCase().endsWith(".neu")) {
                    filePath += ".neu";
                }
                
                // Resolve the file path (same logic as RunNeuFileNode)
                File neuFile = new File(filePath);
                
                // Try relative path from tools directory if absolute path doesn't exist
                if (!neuFile.exists()) {
                    neuFile = AppDirs.path("tools", filePath);
                }
                
                // Try relative path from projects directory
                if (!neuFile.exists()) {
                    neuFile = AppDirs.path("projects", filePath);
                }
                
                // Try just the filename in tools directory
                if (!neuFile.exists() && !filePath.contains(File.separator) && !filePath.contains("/")) {
                    String fileName = filePath;
                    if (fileName.toLowerCase().endsWith(".neu")) {
                        fileName = fileName.substring(0, fileName.length() - 4);
                    }
                    neuFile = AppDirs.path("tools", fileName + ".neu");
                }
                
                if (neuFile.exists() && neuFile.isFile()) {
                    // Get canonical path
                    String canonicalPath;
                    try {
                        canonicalPath = neuFile.getCanonicalPath();
                    } catch (Exception e) {
                        canonicalPath = neuFile.getAbsolutePath();
                    }
                    
                    // Stop by file path (singleton behavior)
                    boolean stopped = RunNeuFileNode.stopRunningGraphByPath(canonicalPath);
                    if (stopped) {
                        getAttribute("status").setValue("Graph stopped successfully: " + neuFile.getName());
                        getAttribute("stopped").setValue(true);
                    } else {
                        Graph graph = RunNeuFileNode.getRunningGraphByPath(canonicalPath);
                        if (graph != null && !graph.isRunning) {
                            getAttribute("status").setValue("Graph is not currently running: " + neuFile.getName());
                            getAttribute("stopped").setValue(false);
                        } else {
                            getAttribute("status").setValue("Error: No running graph found for file: " + neuFile.getName());
                            getAttribute("stopped").setValue(false);
                        }
                    }
                    return;
                }
            }
            
            // Fall back to graph ID method (for backwards compatibility)
            Object graphIdValue = getAttribute("graphId").getValue();
            if (graphIdValue == null || graphIdValue.toString().trim().isEmpty()) {
                getAttribute("status").setValue("Error: Either filePath or graphId is required");
                getAttribute("stopped").setValue(false);
                return;
            }
            
            String graphId = graphIdValue.toString().trim();
            
            // Get the running graph
            Graph runningGraph = RunNeuFileNode.getRunningGraph(graphId);
            
            if (runningGraph == null) {
                getAttribute("status").setValue("Error: No running graph found with ID: " + graphId.substring(0, Math.min(8, graphId.length())) + "...");
                getAttribute("stopped").setValue(false);
                return;
            }
            
            // Stop the graph
            if (runningGraph.isRunning) {
                runningGraph.stop();
                getAttribute("status").setValue("Graph stopped successfully (ID: " + graphId.substring(0, Math.min(8, graphId.length())) + "...)");
                getAttribute("stopped").setValue(true);
                
                // Wait a bit for the graph to actually stop
                new Thread(() -> {
                    try {
                        int attempts = 0;
                        while (runningGraph.isRunning && attempts < 50) {
                            Thread.sleep(100);
                            attempts++;
                        }
                        
                        // Graph stopped - it will be cleaned up by RunNeuFileNode's thread when it completes
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }).start();
            } else {
                getAttribute("status").setValue("Graph is not currently running (ID: " + graphId.substring(0, Math.min(8, graphId.length())) + "...)");
                getAttribute("stopped").setValue(false);
            }
            
        } catch (Exception e) {
            getAttribute("status").setValue("Error stopping graph: " + e.getMessage());
            getAttribute("stopped").setValue(false);
            e.printStackTrace();
        }
    }
}

