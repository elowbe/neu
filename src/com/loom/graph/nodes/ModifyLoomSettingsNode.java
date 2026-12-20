package com.loom.graph.nodes;

import java.io.File;
import java.nio.file.Path;

import org.json.JSONObject;

import com.loom.LoomSettings;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

/** Modifies host settings consumed by Loom Runtime and applies them immediately. */
public class ModifyLoomSettingsNode extends BaseMacroNode {
    {
        nodeDescription = "Merges or replaces persisted Loom settings, optionally sets/removes one key and updates Ollama/ComfyUI URLs, then saves and applies the settings to the running runtime.";
    }

	public ModifyLoomSettingsNode(Graph graph) {
		super(graph);
		category = "Settings";
		addAttribute(new Attribute(this, JSONObject.class, "settings", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, false, ""));
		addAttribute(new Attribute(this, Object.class, "value", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "remove", IOState.INPUT, false, false));
		addAttribute(new Attribute(this, Boolean.class, "replace", IOState.INPUT, false, false));
		addAttribute(new Attribute(this, String.class, "ollamaUrl", IOState.INPUT, false, ""));
		addAttribute(new Attribute(this, String.class, "comfyUIUrl", IOState.INPUT, false, ""));
		addAttribute(new Attribute(this, JSONObject.class, "updatedSettings", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "activeOllamaUrl", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "activeComfyUIUrl", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, File.class, "settingsFile", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "settingsPath", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Path file = LoomSettingsNodeSupport.file();
			JSONObject supplied = LoomSettingsNodeSupport.parseOptionalObject(getAttribute("settings").getValue());
			String key = getAttributeValueAs("key", String.class).trim();
			Object value = getAttribute("value").getValue();
			boolean remove = Boolean.TRUE.equals(getAttributeValueAs("remove", Boolean.class));
			boolean replace = Boolean.TRUE.equals(getAttributeValueAs("replace", Boolean.class));
			String ollamaUrl = LoomSettingsNodeSupport.optionalUrl(getAttribute("ollamaUrl").getValue(), "Ollama URL");
			String comfyUIUrl = LoomSettingsNodeSupport.optionalUrl(getAttribute("comfyUIUrl").getValue(), "ComfyUI URL");

			if (replace && supplied == null) {
				throw new IllegalArgumentException("Replacement settings are required when replace is enabled");
			}
			if (!replace && supplied == null && key.isEmpty() && ollamaUrl.isEmpty() && comfyUIUrl.isEmpty()) {
				throw new IllegalArgumentException("Provide settings, a key, an Ollama URL, or a ComfyUI URL");
			}

			JSONObject updated;
			if (replace) {
				JSONObject replacement = applyChanges(LoomSettingsNodeSupport.copy(supplied), null, key, value, remove,
						ollamaUrl, comfyUIUrl);
				updated = LoomSettings.saveAndApply(replacement);
			} else {
				updated = LoomSettings.updateAndApply(current -> applyChanges(current, supplied, key, value, remove,
						ollamaUrl, comfyUIUrl));
			}

			setAttribute("updatedSettings", updated);
			setAttribute("activeOllamaUrl", LoomSettingsNodeSupport.ollamaUrl(updated));
			setAttribute("activeComfyUIUrl", LoomSettingsNodeSupport.comfyUIUrl(updated));
			setAttribute("settingsFile", file.toFile());
			setAttribute("settingsPath", file.toString());
			setAttribute("error", null);
			setResult(true, "Loom Runtime settings saved and applied");
		} catch (Exception e) {
			setAttribute("updatedSettings", null);
			setAttribute("error", e.getMessage());
			setResult(false, "Could not modify Loom Runtime settings: " + e.getMessage());
		}
	}

	private static JSONObject applyChanges(JSONObject target, JSONObject supplied, String key, Object value,
			boolean remove, String ollamaUrl, String comfyUIUrl) {
		if (supplied != null) {
			for (String suppliedKey : supplied.keySet()) {
				target.put(suppliedKey, supplied.get(suppliedKey));
			}
		}
		if (!key.isEmpty()) {
			if (remove) {
				target.remove(key);
			} else {
				target.put(key, value == null ? JSONObject.NULL : value);
			}
		}
		if (!ollamaUrl.isEmpty()) {
			target.put("llm_server_url", ollamaUrl);
			target.put("ollama_host", ollamaUrl);
		}
		if (!comfyUIUrl.isEmpty()) {
			target.put("comfy_url", comfyUIUrl);
		}
		return target;
	}
}
