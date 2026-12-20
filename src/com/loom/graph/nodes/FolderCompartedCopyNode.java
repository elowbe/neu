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
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class FolderCompartedCopyNode extends Node {
    {
        nodeDescription = "Copies immediate PNG and TXT files, sorted by filename, into numbered groups of groupSize inside the source folder's comparted subdirectory. Returns output directory, group/file counts, and status.";
    }

    public FolderCompartedCopyNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "sourceDir", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "groupSize", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputDir", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "groupsCreated", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "filesCopied", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "ok", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String sourceDirStr = (String) getAttribute("sourceDir").getValue();
        Integer groupSizeObj = getAttributeValueAs("groupSize", Integer.class);

        if (sourceDirStr == null || sourceDirStr.isBlank()) {
            setFailure("sourceDir is required");
            return;
        }
        if (groupSizeObj == null || groupSizeObj <= 0) {
            setFailure("groupSize must be > 0");
            return;
        }

        Path sourceDir = Paths.get(sourceDirStr);
        if (!Files.isDirectory(sourceDir)) {
            setFailure("sourceDir is not a directory: " + sourceDirStr);
            return;
        }

        Path outputRoot = sourceDir.resolve("comparted");
        try {
            Files.createDirectories(outputRoot);
        } catch (IOException e) {
            setFailure("Failed to create output dir: " + e.getMessage());
            return;
        }

        try {
            // List files, filter by .png and .txt (case-insensitive), sort by name
            List<Path> candidates = new ArrayList<>();
            try (var stream = Files.list(sourceDir)) {
                stream.filter(Files::isRegularFile)
                        .filter(p -> hasAllowedExtension(p.getFileName().toString()))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                        .forEach(candidates::add);
            }

            int groupSize = groupSizeObj;
            int totalFiles = candidates.size();
            int groups = (int) Math.ceil(totalFiles / (double) groupSize);

            int filesCopied = 0;
            for (int g = 0; g < groups; g++) {
                int start = g * groupSize;
                int end = Math.min(start + groupSize, totalFiles);
                if (start >= end) break;

                String groupFolderName = String.format(Locale.ROOT, "group_%03d", g + 1);
                Path groupDir = outputRoot.resolve(groupFolderName);
                Files.createDirectories(groupDir);

                for (int i = start; i < end; i++) {
                    Path src = candidates.get(i);
                    Path dst = groupDir.resolve(src.getFileName().toString());
                    Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                    filesCopied++;
                }
            }

            getAttribute("outputDir").setValue(outputRoot.toString());
            getAttribute("groupsCreated").setValue(groups);
            getAttribute("filesCopied").setValue(filesCopied);
            getAttribute("ok").setValue(true);
            getAttribute("message").setValue("OK");

        } catch (Exception e) {
            setFailure(e.getMessage());
        }
    }

    private boolean hasAllowedExtension(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".txt");
    }

    private void setFailure(String message) {
        getAttribute("outputDir").setValue(null);
        getAttribute("groupsCreated").setValue(0);
        getAttribute("filesCopied").setValue(0);
        getAttribute("ok").setValue(false);
        getAttribute("message").setValue(message);
    }
}





