package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import java.io.File;
import org.json.JSONArray;
import org.json.JSONObject;

public class DirectoryAnalyzerNode extends Node {
    {
        nodeDescription = "Lists immediate directory entries as JSON metadata objects containing name, absolute path, directory flag, size, and last-modified time, and outputs the entry count.";
    }

    public DirectoryAnalyzerNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "directoryPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "fileCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "fileList", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object inputPath = getAttribute("directoryPath").getValue();
        File directory;
        
        if (inputPath instanceof String) {
            directory = new File((String) inputPath);
        } else if (inputPath instanceof File) {
            directory = (File) inputPath;
        } else {
            getAttribute("error").setValue("Invalid input type. Expected String or File.");
            getAttribute("fileCount").setValue(null);
            getAttribute("fileList").setValue(null);
            return;
        }

        if (!directory.exists() || !directory.isDirectory()) {
            getAttribute("error").setValue("Invalid directory path");
            getAttribute("fileCount").setValue(null);
            getAttribute("fileList").setValue(null);
            return;
        }

        File[] files = directory.listFiles();
        JSONArray fileArray = new JSONArray();
        
        if (files != null) {
            for (File file : files) {
                JSONObject fileObj = new JSONObject();
                fileObj.put("name", file.getName());
                fileObj.put("path", file.getAbsolutePath());
                fileObj.put("isDirectory", file.isDirectory());
                fileObj.put("size", file.length());
                fileObj.put("lastModified", file.lastModified());
                fileArray.put(fileObj);
            }
            
            getAttribute("fileCount").setValue(files.length);
            getAttribute("fileList").setValue(fileArray);
            getAttribute("error").setValue(null);
        } else {
            getAttribute("error").setValue("Unable to list files");
            getAttribute("fileCount").setValue(null);
            getAttribute("fileList").setValue(null);
        }
    }
}