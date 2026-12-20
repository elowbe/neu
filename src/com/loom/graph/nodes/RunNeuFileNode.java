package com.loom.graph.nodes;

import com.jinteractive.main.AppDirs;
import java.io.File;
import java.util.HashMap;
import java.util.UUID;

import org.json.JSONObject;

import com.loom.FileLoader;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Node that runs a .neu file as a separate graph execution.
 * Similar to how tools work in the Tools menu.
 * Each .neu file can only run once at a time (singleton per file).
 * Starting a new execution will stop any existing execution of the same file.
 * 
 * Inputs:
 * - filePath: Path to the .neu file (required)
 * - async: Whether to run asynchronously (optional, default true)
 * 
 * Outputs:
 * - graphId: Unique identifier for the running graph instance
 * - status: Status message
 * - isRunning: Boolean indicating if the graph is currently running
 */
public class RunNeuFileNode extends Node {
    {
        nodeDescription = "Loads a .neu graph from a supplied path or application tools/projects directory and starts it in a separate execution thread, registering a graph ID for later stop/control operations.";
    }

    
    /**
     * Data structure to hold information about a running graph instance
     */
    private static class RunningGraphInfo {
        final Graph graph;
        final Thread executionThread;
        final String graphId;
        
        RunningGraphInfo(Graph graph, Thread executionThread, String graphId) {
            this.graph = graph;
            this.executionThread = executionThread;
            this.graphId = graphId;
        }
    }
    
    // Static map to track running graphs by canonical file path (singleton per file)
    private static final HashMap<String, RunningGraphInfo> runningGraphs = new HashMap<>();
    
    public RunNeuFileNode(Graph graph) {
        super(graph);
        
        // Input: Path to the .neu file
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        
        // Output: Unique identifier for this graph instance
        addAttribute(new Attribute(this, String.class, "graphId", IOState.OUTPUT, false));
        
        // Output: Status message
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        
        // Output: Whether the graph is currently running
        addAttribute(new Attribute(this, Boolean.class, "isRunning", IOState.OUTPUT, false));
        
        // Run asynchronously by default
        async = true;
    }

    @Override
    public void execute() {
        try {
            // Get file path
            Object filePathValue = getAttribute("filePath").getValue();
            if (filePathValue == null || filePathValue.toString().trim().isEmpty()) {
                getAttribute("graphId").setValue("");
                getAttribute("status").setValue("Error: File path is required");
                getAttribute("isRunning").setValue(false);
                return;
            }
            
            String filePath = filePathValue.toString().trim();
            
            // Clean up quotes if present
            filePath = filePath.replace("\"", "").replace("'", "").trim();
            
            // Ensure .neu extension
            if (!filePath.toLowerCase().endsWith(".neu")) {
                filePath += ".neu";
            }
            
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
            
            if (!neuFile.exists()) {
                getAttribute("graphId").setValue("");
                getAttribute("status").setValue("Error: File not found: " + filePath);
                getAttribute("isRunning").setValue(false);
                return;
            }
            
            if (!neuFile.isFile()) {
                getAttribute("graphId").setValue("");
                getAttribute("status").setValue("Error: Path is not a file: " + neuFile.getAbsolutePath());
                getAttribute("isRunning").setValue(false);
                return;
            }
            
            // Load and parse the .neu file
            String content;
            try {
                content = FileLoader.loadExternalFile(neuFile.getAbsolutePath());
            } catch (Exception e) {
                getAttribute("graphId").setValue("");
                getAttribute("status").setValue("Error: Failed to load file: " + e.getMessage());
                getAttribute("isRunning").setValue(false);
                return;
            }
            
            // Get canonical file path for singleton tracking
            String canonicalPath;
            try {
                canonicalPath = neuFile.getCanonicalPath();
            } catch (Exception e) {
                canonicalPath = neuFile.getAbsolutePath();
            }
            
            // Check if this file is already running - if so, stop it first (singleton behavior)
            synchronized (runningGraphs) {
                RunningGraphInfo existing = runningGraphs.get(canonicalPath);
                if (existing != null) {
                    // Stop the existing graph
                    if (existing.graph.isRunning) {
                        existing.graph.stop();
                        // Wait a bit for it to stop
                        try {
                            int attempts = 0;
                            while (existing.graph.isRunning && attempts < 50) {
                                Thread.sleep(50);
                                attempts++;
                            }
                        } catch (InterruptedException e) {
                            // Continue anyway
                        }
                        // Interrupt the thread if it's still running
                        if (existing.executionThread.isAlive()) {
                            existing.executionThread.interrupt();
                        }
                    }
                    // Remove from map
                    runningGraphs.remove(canonicalPath);
                }
            }
            
            // Parse JSON and create graph
            Graph targetGraph;
            try {
                JSONObject graphJson = new JSONObject(content);
                targetGraph = Graph.fromJSON(graphJson);
            } catch (Exception e) {
                getAttribute("graphId").setValue("");
                getAttribute("status").setValue("Error: Failed to parse graph JSON: " + e.getMessage());
                getAttribute("isRunning").setValue(false);
                return;
            }
            
            // Generate unique ID for this graph instance
            String graphId = UUID.randomUUID().toString();
            
            // Set outputs
            getAttribute("graphId").setValue(graphId);
            getAttribute("status").setValue("Starting graph execution: " + neuFile.getName());
            getAttribute("isRunning").setValue(true);
            
            // Execute the graph in a separate thread
            final String finalGraphId = graphId;
            final Graph finalGraph = targetGraph;
            final String fileName = neuFile.getName();
            final String finalCanonicalPath = canonicalPath;
            
            Thread executionThread = new Thread(() -> {
                try {
                    // Execute the graph
                    finalGraph.execute();
                    
                    // Wait for completion or stop
                    while (finalGraph.isRunning) {
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException e) {
                            break;
                        }
                    }
                    
                } catch (Exception e) {
                    e.printStackTrace();
                } finally {
                    // Remove from running graphs when done
                    synchronized (runningGraphs) {
                        RunningGraphInfo info = runningGraphs.get(finalCanonicalPath);
                        // Only remove if this is still our entry (could have been replaced)
                        if (info != null && info.graphId.equals(finalGraphId)) {
                            runningGraphs.remove(finalCanonicalPath);
                        }
                    }
                    
                    // Update status
                    getAttribute("isRunning").setValue(false);
                    getAttribute("status").setValue("Graph execution completed: " + fileName);
                }
            }, "RunNeuFile-" + fileName);
            
            // Store the graph and thread in the running graphs map
            synchronized (runningGraphs) {
                runningGraphs.put(canonicalPath, new RunningGraphInfo(targetGraph, executionThread, graphId));
            }
            
            executionThread.start();
            
            getAttribute("status").setValue("Graph execution started: " + fileName + " (ID: " + graphId.substring(0, 8) + "...)");
            
        } catch (Exception e) {
            getAttribute("graphId").setValue("");
            getAttribute("status").setValue("Error: " + e.getMessage());
            getAttribute("isRunning").setValue(false);
            e.printStackTrace();
        }
    }
    
    /**
     * Get a running graph by canonical file path
     */
    public static Graph getRunningGraphByPath(String canonicalPath) {
        synchronized (runningGraphs) {
            RunningGraphInfo info = runningGraphs.get(canonicalPath);
            return info != null ? info.graph : null;
        }
    }
    
    /**
     * Get a running graph by graph ID (for backwards compatibility)
     */
    public static Graph getRunningGraph(String graphId) {
        synchronized (runningGraphs) {
            for (RunningGraphInfo info : runningGraphs.values()) {
                if (info.graphId.equals(graphId)) {
                    return info.graph;
                }
            }
            return null;
        }
    }
    
    /**
     * Get all running graph file paths
     */
    public static String[] getRunningGraphPaths() {
        synchronized (runningGraphs) {
            return runningGraphs.keySet().toArray(new String[0]);
        }
    }
    
    /**
     * Get all running graph IDs (for backwards compatibility)
     */
    public static String[] getRunningGraphIds() {
        synchronized (runningGraphs) {
            String[] ids = new String[runningGraphs.size()];
            int index = 0;
            for (RunningGraphInfo info : runningGraphs.values()) {
                ids[index++] = info.graphId;
            }
            return ids;
        }
    }
    
    /**
     * Remove a graph from the running graphs map by file path
     */
    public static Graph removeRunningGraphByPath(String canonicalPath) {
        synchronized (runningGraphs) {
            RunningGraphInfo info = runningGraphs.remove(canonicalPath);
            return info != null ? info.graph : null;
        }
    }
    
    /**
     * Remove a graph from the running graphs map by graph ID (for backwards compatibility)
     */
    public static Graph removeRunningGraph(String graphId) {
        synchronized (runningGraphs) {
            for (java.util.Map.Entry<String, RunningGraphInfo> entry : runningGraphs.entrySet()) {
                if (entry.getValue().graphId.equals(graphId)) {
                    RunningGraphInfo info = runningGraphs.remove(entry.getKey());
                    return info != null ? info.graph : null;
                }
            }
            return null;
        }
    }
    
    /**
     * Stop a running graph by file path
     */
    public static boolean stopRunningGraphByPath(String canonicalPath) {
        synchronized (runningGraphs) {
            RunningGraphInfo info = runningGraphs.get(canonicalPath);
            if (info != null && info.graph.isRunning) {
                info.graph.stop();
                // Interrupt thread if still alive
                if (info.executionThread.isAlive()) {
                    info.executionThread.interrupt();
                }
                return true;
            }
            return false;
        }
    }
}

