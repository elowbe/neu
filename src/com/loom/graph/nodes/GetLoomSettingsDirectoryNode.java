package com.loom.graph.nodes;

import java.nio.file.Path;

import com.jinteractive.main.AppDirs;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

/** Returns the host data directory containing Loom Runtime's settings file. */
public class GetLoomSettingsDirectoryNode extends BaseMacroNode {
    {
        nodeDescription = "Returns Loom Runtime's settings directory and settings-file paths as File and string values, plus whether a custom application-data root is active.";
    }

	public GetLoomSettingsDirectoryNode(Graph graph) {
		super(graph);
		category = "Settings";
		addAttribute(new Attribute(this, java.io.File.class, "directory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "directoryPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, java.io.File.class, "settingsFile", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "settingsPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "customDirectory", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Path directory = LoomSettingsNodeSupport.directory();
			Path settingsFile = LoomSettingsNodeSupport.file();
			setAttribute("directory", directory.toFile());
			setAttribute("directoryPath", directory.toString());
			setAttribute("settingsFile", settingsFile.toFile());
			setAttribute("settingsPath", settingsFile.toString());
			setAttribute("customDirectory", AppDirs.isCustomRoot());
			setAttribute("error", null);
			setResult(true, "Loom Runtime settings directory resolved");
		} catch (Exception e) {
			setAttribute("directory", null);
			setAttribute("directoryPath", "");
			setAttribute("settingsFile", null);
			setAttribute("settingsPath", "");
			setAttribute("customDirectory", false);
			setAttribute("error", e.getMessage());
			setResult(false, "Could not resolve Loom Runtime settings directory: " + e.getMessage());
		}
	}
}
