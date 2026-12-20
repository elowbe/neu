package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.BaseRandomNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
// Extra Imports needed for proper function
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.json.JSONArray;

public class RandomFileSelectionNode extends BaseRandomNode {
    {
        nodeDescription = "Randomly selects up to arrayLength distinct matching files from a directory and returns their paths as a JSONArray and text separated by blank lines; filters by required acceptedExtensions.";
    }

    public RandomFileSelectionNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "acceptedExtensions", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "arrayLength", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONArray.class, "jsonArray", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "delimitedString", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String dirPath = (String) getAttribute("directoryPath").getValue();
        String acceptedExtensions = (String) getAttribute("acceptedExtensions").getValue();
        Integer arrayLength = (Integer) getAttribute("arrayLength").getValue();

        // Validate inputs
        if (dirPath == null || dirPath.trim().isEmpty()) {
            getAttribute("error").setValue("Directory path cannot be empty");
            getAttribute("jsonArray").setValue(null);
            getAttribute("delimitedString").setValue(null);
            return;
        }

        if (acceptedExtensions == null || acceptedExtensions.trim().isEmpty()) {
            getAttribute("error").setValue("Accepted extensions cannot be empty");
            getAttribute("jsonArray").setValue(null);
            getAttribute("delimitedString").setValue(null);
            return;
        }

        if (arrayLength == null || arrayLength <= 0) {
            getAttribute("error").setValue("Array length must be greater than 0");
            getAttribute("jsonArray").setValue(null);
            getAttribute("delimitedString").setValue(null);
            return;
        }

        File directory = new File(dirPath);
        if (!directory.exists() || !directory.isDirectory()) {
            getAttribute("error").setValue("Invalid directory path");
            getAttribute("jsonArray").setValue(null);
            getAttribute("delimitedString").setValue(null);
            return;
        }

        try {
            // Parse accepted extensions
            List<String> extensionList = Arrays.stream(acceptedExtensions.split(","))
                .map(String::trim)
                .map(ext -> ext.startsWith(".") ? ext.toLowerCase() : "." + ext.toLowerCase())
                .collect(Collectors.toList());

            // Get all files that match the extensions
            File[] allFiles = directory.listFiles();
            if (allFiles == null) {
                getAttribute("error").setValue("Could not list files in directory");
                getAttribute("jsonArray").setValue(null);
                getAttribute("delimitedString").setValue(null);
                return;
            }

            List<File> matchingFiles = Arrays.stream(allFiles)
                .filter(File::isFile)
                .filter(file -> {
                    String fileName = file.getName().toLowerCase();
                    return extensionList.stream().anyMatch(fileName::endsWith);
                })
                .collect(Collectors.toList());

            if (matchingFiles.isEmpty()) {
                getAttribute("error").setValue("No files found matching the specified extensions");
                getAttribute("jsonArray").setValue(new JSONArray());
                getAttribute("delimitedString").setValue("");
                return;
            }

            // Initialize random
            initializeRandom();

            // Randomly select files
            List<File> selectedFiles = new ArrayList<>(matchingFiles);
            Collections.shuffle(selectedFiles, random);
            
            // Limit to requested array length
            int actualLength = Math.min(arrayLength, selectedFiles.size());
            selectedFiles = selectedFiles.subList(0, actualLength);

            // Create JSONArray output
            JSONArray jsonArray = new JSONArray();
            for (File file : selectedFiles) {
                jsonArray.put(file.getAbsolutePath());
            }

            // Create double newline delimited string output
            String delimitedString = selectedFiles.stream()
                .map(File::getAbsolutePath)
                .collect(Collectors.joining("\n\n"));

            // Set outputs
            getAttribute("jsonArray").setValue(jsonArray);
            getAttribute("delimitedString").setValue(delimitedString);
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            getAttribute("error").setValue("Error processing files: " + e.getMessage());
            getAttribute("jsonArray").setValue(null);
            getAttribute("delimitedString").setValue(null);
        }
    }
} 