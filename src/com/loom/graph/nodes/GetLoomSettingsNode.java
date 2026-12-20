package com.loom.graph.nodes;

import java.io.File;
import java.nio.file.Path;

import org.json.JSONObject;

import com.loom.LoomSettings;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

/** Reads the settings used by Loom Runtime in its current host application. */
public class GetLoomSettingsNode extends BaseMacroNode {
    {
        nodeDescription = "Loads or creates Loom Runtime settings and outputs the full settings JSON, Ollama/ComfyUI URLs, and settings file/directory paths.";
    }

	public GetLoomSettingsNode(Graph graph) {
		super(graph);
		category = "Settings";
		addAttribute(new Attribute(this, JSONObject.class, "settings", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "ollamaUrl", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "comfyUIUrl", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, File.class, "settingsFile", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "settingsPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, File.class, "settingsDirectory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "settingsDirectoryPath", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Path file = LoomSettingsNodeSupport.file();
			Path directory = LoomSettingsNodeSupport.directory();
			JSONObject settings = LoomSettings.loadOrCreate();
			setAttribute("settings", settings);
			setAttribute("ollamaUrl", LoomSettingsNodeSupport.ollamaUrl(settings));
			setAttribute("comfyUIUrl", LoomSettingsNodeSupport.comfyUIUrl(settings));
			setAttribute("settingsFile", file.toFile());
			setAttribute("settingsPath", file.toString());
			setAttribute("settingsDirectory", directory.toFile());
			setAttribute("settingsDirectoryPath", directory.toString());
			setAttribute("error", null);
			setResult(true, "Loom Runtime settings loaded");
		} catch (Exception e) {
			setAttribute("settings", new JSONObject());
			setAttribute("ollamaUrl", "");
			setAttribute("comfyUIUrl", "");
			setAttribute("error", e.getMessage());
			setResult(false, "Could not read Loom Runtime settings: " + e.getMessage());
		}
	}
}
