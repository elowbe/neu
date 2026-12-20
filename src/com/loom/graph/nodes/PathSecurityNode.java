package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;

public class PathSecurityNode extends Node {
    {
        nodeDescription = "Normalizes a candidate path against a base directory and returns it only when it starts within the normalized base. Performs a lexical path check and does not resolve symlinks.";
    }


    public PathSecurityNode(Graph graph) {
        super(graph);
        // Inputs
        addAttribute(new Attribute(this, String.class, "baseDirectory", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "candidatePath", IOState.INPUT, true));
        // Outputs
        addAttribute(new Attribute(this, String.class, "safePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "isWithinBase", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, File.class, "fileObj", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        // Read and sanitize inputs similar to FileNode conventions
        String baseDir = getAttribute("baseDirectory").getValue().toString();
        String candidate = getAttribute("candidatePath").getValue().toString();

        baseDir = baseDir.replace("\"", "").replace("'", "");
        candidate = candidate.replace("\"", "").replace("'", "");

        // Normalize path separators for cross-platform handling
        baseDir = baseDir.replace("\\", "/");
        candidate = candidate.replace("\\", "/");

        // Build normalized absolute base path
        Path basePath = Paths.get(baseDir).toAbsolutePath().normalize();

        // Resolve candidate against base if relative, otherwise normalize absolute
        Path candidatePath = Paths.get(candidate);
        Path normalizedCandidate = (candidatePath.isAbsolute()
                ? candidatePath.toAbsolutePath()
                : basePath.resolve(candidatePath))
                .normalize();

        // Enforce sandbox: candidate must start with base path (by segments)
        boolean within = normalizedCandidate.startsWith(basePath);

        // Set outputs
        getAttribute("isWithinBase").setValue(within);
        if (within) {
            String safe = normalizedCandidate.toString();
            getAttribute("safePath").setValue(safe);
            getAttribute("fileObj").setValue(normalizedCandidate.toFile());
            getAttribute("message").setValue("OK");
        } else {
            getAttribute("safePath").setValue(null);
            getAttribute("fileObj").setValue(null);
            getAttribute("message").setValue("Candidate path escapes base directory");
        }
    }
}
