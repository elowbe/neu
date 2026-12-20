package com.loom.graph.nodes;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class FileSearchNode extends BaseMacroNode {
    {
        nodeDescription = "Recursively searches a directory for files whose entire filename matches searchRegex and returns their absolute paths as a List.";
    }

    public FileSearchNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "directory", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "searchRegex", IOState.INPUT, true));
        addAttribute(new Attribute(this, List.class, "results", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String directory = (String) getAttribute("directory").getValue();
        String searchPattern = (String) getAttribute("searchRegex").getValue();
        
        if (directory != null && searchPattern != null) {
            File dir = new File(directory);
            List<String> results = searchFiles(dir, searchPattern);
            getAttribute("results").setValue(results);
            setResult(true, "Search completed. Found " + results.size() + " files.");
        } else {
            setResult(false, "Directory or search pattern not provided");
        }
    }

    private List<String> searchFiles(File directory, String searchPattern) {
        List<String> results = new ArrayList<>();
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    results.addAll(searchFiles(file, searchPattern));
                } else if (file.getName().matches(searchPattern)) {
                    results.add(file.getAbsolutePath());
                }
            }
        }
        return results;
    }
}