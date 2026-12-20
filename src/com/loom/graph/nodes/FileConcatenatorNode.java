package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class FileConcatenatorNode extends Node {
    {
        nodeDescription = "Reads text files with the selected extension from a folder, optionally recursively, and concatenates their contents with line separators into one output string.";
    }

    public FileConcatenatorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "folderPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "fileExtension", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "includeSubfolders", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String folderPath = (String) getAttribute("folderPath").getValue();
        String fileExtension = (String) getAttribute("fileExtension").getValue();
        Boolean includeSubfolders = (Boolean) getAttribute("includeSubfolders").getValue();

        if (folderPath == null || fileExtension == null || includeSubfolders == null) {
            getAttribute("output").setValue("Error: Folder path, file extension, or subfolder option not provided");
            return;
        }

        File folder = new File(folderPath);
        if (!folder.exists() || !folder.isDirectory()) {
            getAttribute("output").setValue("Error: Invalid folder path");
            return;
        }

        StringBuilder concatenatedContent = new StringBuilder();

        try {
            Stream<Path> fileStream = includeSubfolders ?
                Files.walk(Paths.get(folderPath)) :
                Files.list(Paths.get(folderPath));

            fileStream
                .filter(Files::isRegularFile)
                .filter(path -> path.toString().toLowerCase().endsWith("." + fileExtension.toLowerCase()))
                .forEach(file -> {
                    try {
                        String content = Files.lines(file)
                                .collect(Collectors.joining(System.lineSeparator()));
                        concatenatedContent.append(content).append(System.lineSeparator());
                    } catch (IOException e) {
                        // Log the error but continue processing other files
                        System.err.println("Error reading file: " + file.getFileName() + " - " + e.getMessage());
                    }
                });

            fileStream.close();

            if (concatenatedContent.length() == 0) {
                getAttribute("output").setValue("No files found with the specified extension");
            } else {
                getAttribute("output").setValue(concatenatedContent.toString());
            }
        } catch (IOException e) {
            getAttribute("output").setValue("Error processing files: " + e.getMessage());
        }
    }
}