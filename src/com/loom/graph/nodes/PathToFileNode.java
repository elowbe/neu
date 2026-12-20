package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.io.File;

public class PathToFileNode extends Node {
    {
        nodeDescription = "Converts a path string into a canonical File and absolute path, resolving dot segments and filesystem canonicalization without creating a file.";
    }

    public PathToFileNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "path", IOState.INPUT, true));
        addAttribute(new Attribute(this, File.class, "file", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "absolutePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String path = getAttributeValueAs("path", String.class);
        
        if (path == null || path.trim().isEmpty()) {
            setError("Path cannot be null or empty");
            return;
        }

        try {
            File file = new File(path.trim());
            
            // Get canonical file to resolve any .. or . in the path
            File canonicalFile = file.getCanonicalFile();
            
            setAttributeValue("file", canonicalFile);
            setAttributeValue("absolutePath", canonicalFile.getAbsolutePath());
            setAttributeValue("error", null);

        } catch (SecurityException e) {
            setError("Security error accessing path: " + e.getMessage());
        } catch (Exception e) {
            setError("Error processing path: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("file", null);
        setAttributeValue("absolutePath", null);
        setAttributeValue("error", message);
    }
}