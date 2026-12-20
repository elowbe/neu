package com.loom.graph.nodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class DirectoryInfoNode extends Node {
    {
        nodeDescription = "Returns a textual listing of immediate subfolders and files, with folders and files separately sorted by last-modified time descending.";
    }

    public DirectoryInfoNode(Graph graph) {
        super(graph);
        
        addAttribute(new Attribute(this, String.class, "inputDirectory", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "info", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String inputDirectory = getAttributeValueAs("inputDirectory", String.class);
        
        if (inputDirectory == null) {
            setAttributeValue("folders", null);
            setAttributeValue("files", null);
            return;
        }

        List<Path> folderPaths = new ArrayList<>();
        List<Path> filePaths = new ArrayList<>();

        try {
            Path path = Paths.get(inputDirectory);
            Files.list(path).forEach(entry -> {
                if (Files.isDirectory(entry)) {
                    folderPaths.add(entry);
                } else {
                    filePaths.add(entry);
                }
            });

            Collections.sort(folderPaths, (a, b) -> {
                try {
                    BasicFileAttributes attrA = Files.readAttributes(a, BasicFileAttributes.class);
                    BasicFileAttributes attrB = Files.readAttributes(b, BasicFileAttributes.class);
                    return attrB.lastModifiedTime().compareTo(attrA.lastModifiedTime());
                } catch (IOException e) {
                    return 0;
                }
            });

            Collections.sort(filePaths, (a, b) -> {
                try {
                    BasicFileAttributes attrA = Files.readAttributes(a, BasicFileAttributes.class);
                    BasicFileAttributes attrB = Files.readAttributes(b, BasicFileAttributes.class);
                    return attrB.lastModifiedTime().compareTo(attrA.lastModifiedTime());
                } catch (IOException e) {
                    return 0;
                }
            });

            StringBuilder result = new StringBuilder();
            result.append("Current Directory: ").append(inputDirectory).append("\n");

            if (!folderPaths.isEmpty()) {
                result.append("\nFolders:\n");
                for (Path folder : folderPaths) {
                    String name = folder.getFileName().toString();
                    result.append(String.format("%-30s\n", name));
                }
            }

            if (!filePaths.isEmpty()) {
                result.append("\nFiles:\n");
                for (Path file : filePaths) {
                    String fileName = file.getFileName().toString();
                    result.append(String.format("%-30s\n", fileName));
                }
            }

            setAttributeValue("info", result.toString());

        } catch (IOException e) {
            setAttributeValue("folders", "Error reading directory: " + e.getMessage());
            setAttributeValue("files", "Error reading directory: " + e.getMessage());
        }
    }
}