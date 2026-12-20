package com.loom.graph.nodes;
import com.loom.LoomSettings;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra imports needed for proper function
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;

public class MkdirsNode extends Node {
    {
        nodeDescription = "Creates a directory and missing parents, resolving relative paths against Loom's user directory. Reports false if the directory already exists or creation fails.";
    }

    public MkdirsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String dirPath = (String) getAttribute("directoryPath").getValue();
        
        if (dirPath == null || dirPath.trim().isEmpty()) {
            getAttribute("success").setValue(false);
            getAttribute("error").setValue("Directory path cannot be null or empty");
            return;
        }

        try {
            File directory = resolvePath(dirPath).toFile();
            boolean created = directory.mkdirs();
            
            getAttribute("success").setValue(created);
            getAttribute("error").setValue(created ? null : "Directory already exists or couldn't be created");
            
        } catch (SecurityException e) {
            getAttribute("success").setValue(false);
            getAttribute("error").setValue("Security error: " + e.getMessage());
        } catch (Exception e) {
            getAttribute("success").setValue(false);
            getAttribute("error").setValue("Error creating directories: " + e.getMessage());
        }
    }
    static Path resolvePath(String filePath) {
		Path path = Paths.get(filePath);
		if (!path.isAbsolute()) {
			path = LoomSettings.userDirectoryPath().resolve(path);
		}
		return path.toAbsolutePath().normalize();
	}
}