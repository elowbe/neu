package com.loom.graph.nodes;

import com.jinteractive.main.AppDirs;
import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.json.JSONArray;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ChooseFileNode extends Node {
    {
        nodeDescription = "Shows a file chooser with optional extension filters and starting directory, using a configured UI callback when available. Returns the selected absolute path or null on cancellation.";
    }

    private static FileChooserCallback fileChooserCallback = null;
    
    public interface FileChooserCallback {
        File chooseFile(List<String> extensions, String startDirectory);
    }
    
    public ChooseFileNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "fileTypes", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "startDirectory", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "selectedFile", IOState.OUTPUT, true));
    }
    
    @Override
    public void execute() {
        List<String> extensions = parseFileTypes(getAttribute("fileTypes").getValue());
        String startDirPath = (String) getAttribute("startDirectory").getValue();
        
        File selectedFile;
        if (fileChooserCallback != null) {
            selectedFile = fileChooserCallback.chooseFile(extensions, startDirPath);
        } else {
            selectedFile = showFileChooserDialog(extensions, startDirPath);
        }
        
        // Convert selected file to path string if not null
        getAttribute("selectedFile").setValue(selectedFile != null ? selectedFile.getAbsolutePath() : null);
    }
    
    private List<String> parseFileTypes(Object fileTypes) {
        List<String> extensions = new ArrayList<>();
        
        if (fileTypes == null) {
            return extensions;
        }
        
        if (fileTypes instanceof JSONArray) {
            JSONArray jsonArray = (JSONArray) fileTypes;
            for (int i = 0; i < jsonArray.length(); i++) {
                extensions.add(normalizeExtension(jsonArray.getString(i)));
            }
        } else if (fileTypes instanceof Collection<?>) {
            Collection<?> collection = (Collection<?>) fileTypes;
            for (Object item : collection) {
                if (item != null) {
                    extensions.add(normalizeExtension(item.toString()));
                }
            }
        } else if (fileTypes instanceof String[]) {
            for (String ext : (String[]) fileTypes) {
                if (ext != null) {
                    extensions.add(normalizeExtension(ext));
                }
            }
        } else if (fileTypes instanceof String) {
            String[] parts = ((String) fileTypes).split(",");
            for (String part : parts) {
                if (!part.trim().isEmpty()) {
                    extensions.add(normalizeExtension(part));
                }
            }
        }
        
        return extensions;
    }
    
    private String normalizeExtension(String extension) {
        return extension.trim().replaceFirst("^\\.*", "");
    }
    
    private File showFileChooserDialog(List<String> extensions, String startDirPath) {
        JFileChooser fileChooser = new JFileChooser();
        
        // Set directory based on input or defaults
        if (startDirPath != null && !startDirPath.trim().isEmpty()) {
            File startDir = new File(startDirPath);
            if (startDir.exists() && startDir.isDirectory()) {
                fileChooser.setCurrentDirectory(startDir);
            }
        } else {
            // Fall back to data directory or user home
            File dataDir = AppDirs.dir("data");
            if (dataDir.exists() && dataDir.isDirectory()) {
                fileChooser.setCurrentDirectory(dataDir);
            } else {
                fileChooser.setCurrentDirectory(new File(System.getProperty("user.home")));
            }
        }
        
        // Add file filter if extensions are specified
        if (!extensions.isEmpty()) {
            StringBuilder description = new StringBuilder("Accepted files (");
            for (int i = 0; i < extensions.size(); i++) {
                if (i > 0) description.append(", ");
                description.append("*.").append(extensions.get(i));
            }
            description.append(")");
            
            FileNameExtensionFilter filter = new FileNameExtensionFilter(
                description.toString(),
                extensions.toArray(new String[0])
            );
            fileChooser.setFileFilter(filter);
        }
        
        int result = fileChooser.showOpenDialog(null);
        if (result == JFileChooser.APPROVE_OPTION) {
            return fileChooser.getSelectedFile();
        }
        return null;
    }
    
    public static void setFileChooserCallback(FileChooserCallback callback) {
        fileChooserCallback = callback;
    }
}