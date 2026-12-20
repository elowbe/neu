package com.loom.graph.nodes;

import com.jinteractive.main.AppDirs;
import javax.swing.JFileChooser;
import java.io.File;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ChooseFolderNode extends Node {
    {
        nodeDescription = "Shows a directory chooser starting at the requested directory or a default location. Returns the selected absolute directory path or null on cancellation.";
    }

    private static FolderChooserCallback folderChooserCallback = null;
    
    public interface FolderChooserCallback {
        File chooseFolder(String startDirectory);
    }
    
    public ChooseFolderNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "startDirectory", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "selectedFolder", IOState.OUTPUT, true));
    }
    
    @Override
    public void execute() {
        String startDirPath = (String) getAttribute("startDirectory").getValue();
        
        File selectedFolder;
        if (folderChooserCallback != null) {
            selectedFolder = folderChooserCallback.chooseFolder(startDirPath);
        } else {
            selectedFolder = showFolderChooserDialog(startDirPath);
        }
        
        // Convert selected folder to path string if not null
        getAttribute("selectedFolder").setValue(selectedFolder != null ? selectedFolder.getAbsolutePath() : null);
    }
    
    private File showFolderChooserDialog(String startDirPath) {
        JFileChooser folderChooser = new JFileChooser();
        
        // Set directory based on input or defaults
        if (startDirPath != null && !startDirPath.trim().isEmpty()) {
            File startDir = new File(startDirPath);
            if (startDir.exists() && startDir.isDirectory()) {
                folderChooser.setCurrentDirectory(startDir);
            }
        } else {
            // Fall back to data directory or user home
            File dataDir = AppDirs.dir("data");
            if (dataDir.exists() && dataDir.isDirectory()) {
                folderChooser.setCurrentDirectory(dataDir);
            } else {
                folderChooser.setCurrentDirectory(new File(System.getProperty("user.home")));
            }
        }
        
        // Configure for directory selection only
        folderChooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        folderChooser.setDialogTitle("Choose Folder");
        
        int result = folderChooser.showOpenDialog(null);
        if (result == JFileChooser.APPROVE_OPTION) {
            return folderChooser.getSelectedFile();
        }
        return null;
    }
    
    public static void setFolderChooserCallback(FolderChooserCallback callback) {
        folderChooserCallback = callback;
    }
}