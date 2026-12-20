package com.loom.graph.nodes;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import org.json.JSONArray;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.gui.callbacks.DialogCallback;
import com.jinteractive.gui.callbacks.FileCallback;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;

/**
 * UI node that shows a file explorer dialog and exposes selection + confirm
 * callbacks. Uses JInteractive's FileExplorerDisplay for compatibility with
 * existing UI system.
 */
public class UiFileExplorerNode extends BaseUINode {
    {
        nodeDescription = "Creates an embedded file/folder browser with extension filters, view mode, size, and filename-entry options. On confirmation outputs the selected path/name/parent and file/folder flags and triggers onConfirm.";
    }


	public UiFileExplorerNode(Graph graph) {
		super(graph, true);

		// Inputs
		addAttribute(new Attribute(this, String.class, "directory", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "title", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "directories only", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "files only", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "extensions", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "show file name input", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "view mode", IOState.INPUT, false));
		getAttribute("width").setValue(1000);
		getAttribute("height").setValue(700);
		getAttribute("show file name input").setValue(Boolean.TRUE);
		getAttribute("view mode").setValue("grid");

		// Outputs
		addAttribute(new Attribute(this, Boolean.class, "onConfirm", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "selectedPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "selectedFileName", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "selectedFileParent", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "isSelectedFile", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "isSelectedFolder", IOState.OUTPUT, false));

		// Defaults
		getAttribute("directory").setValue(System.getProperty("user.home", "."));
		getAttribute("title").setValue("File Explorer");
	}

	@Override
	public void execute() {
		String directoryStr = getAttributeValueAs("directory", String.class);
		String title = getAttributeValueAs("title", String.class);
		Boolean directoriesOnly = getAttributeValueAs("directories only", Boolean.class);
		Boolean filesOnly = getAttributeValueAs("files only", Boolean.class);
		Object extensionsInput = getAttribute("extensions").getValue();
		final Set<String> allowedExtensions = parseExtensions(extensionsInput);

		if (directoryStr == null || directoryStr.trim().isEmpty()) {
			directoryStr = System.getProperty("user.home", ".");
		}
		File initialDir = new File(directoryStr);
		if (!initialDir.exists() || !initialDir.isDirectory()) {
			initialDir = new File(System.getProperty("user.home", "."));
		}

		final java.util.List<String> extList = new java.util.ArrayList<>(allowedExtensions);
		final boolean enforceFilesOnly = filesOnly != null ? filesOnly.booleanValue() : false;
		boolean directoriesOnlyFlag = !enforceFilesOnly && (directoriesOnly != null ? directoriesOnly.booleanValue() : false);
		final boolean dof = directoriesOnlyFlag;
		
		final NeoFileExplorerDisplay explorer = new NeoFileExplorerDisplay(getGraphicsPanel(),
				title != null ? title : "File Explorer", initialDir, "select", extList.isEmpty() ? null : extList,
				directoriesOnlyFlag);
		explorer.setFilesOnly(enforceFilesOnly);

		Boolean showFileNameInput = getAttributeValueAs("show file name input", Boolean.class);
		explorer.setFileNameInputVisible(showFileNameInput == null ? true : showFileNameInput.booleanValue());

		Object viewModeInput = getAttribute("view mode").getValue();
		if (viewModeInput != null) {
			explorer.setViewModeFromInput(viewModeInput);
		}

		// Apply optional size
		Number wIn = getAttributeValueAs("width", Number.class);
		Number hIn = getAttributeValueAs("height", Number.class);
		if (wIn != null || hIn != null) {
			int w = wIn != null ? Math.max(200, wIn.intValue()) : 1000;
			int h = hIn != null ? Math.max(200, hIn.intValue()) : 700;
			explorer.setSize(w, h);
		}

		// Wire confirm callback to trigger descendants and update outputs
		final Node thisNode = this;
		final ArrayList<Node> confirmDescendants = getGraph().getAllDescendants(getAttribute("onConfirm"));
		explorer.fileCallback = new FileCallback() {
			@Override
			public void onFileSelected(String path) {
				try {
					File selected = path != null ? new File(path) : null;
					// If files-only, ignore directory selections
					if (enforceFilesOnly && selected != null && selected.isDirectory()) {
						return;
					}
					if (selected != null && !allowedExtensions.isEmpty() && selected.isFile()) {
						String ext = getExtensionLower(selected.getName());
						if (!allowedExtensions.contains(ext)) {
							return;
						}
					}
					updateSelectionOutputs(selected, selected != null ? selected.getParentFile() : null);
				} catch (Throwable ignore) {
				}
			}
		};

		explorer.callback = new DialogCallback() {
			@Override
			public void act(String action) {
				try {
					File selected = explorer.getSelectedFile();
					// Validate selection before triggering confirm
					if (selected == null) return;
					if (directoriesOnlyFlag && !selected.isDirectory()) return;
					if (enforceFilesOnly && !selected.isFile()) return;
					if (!allowedExtensions.isEmpty() && selected.isFile()) {
						String ext = getExtensionLower(selected.getName());
						if (!allowedExtensions.contains(ext)) return;
					}
					if (!confirmDescendants.isEmpty()) triggerDescendants(confirmDescendants, "onConfirm", thisNode);
				} catch (Throwable ignore) {
				}
			}
		};

		getGraph().createdDisplays.add(explorer);
		setUIOutput(explorer);

		super.execute();

		// Update outputs periodically while UI is alive
		while (getGraph().isRunning && explorer.isDestroyed() == false) {
			try {
				File selected = explorer.getSelectedFile();
				// Clear outputs if current selection violates mode constraints
				if ((directoriesOnlyFlag && selected != null && selected.isFile())
						|| (enforceFilesOnly && selected != null && selected.isDirectory())) {
					updateSelectionOutputs(null, null);
				} else {
					updateSelectionOutputs(selected, selected != null ? selected.getParentFile() : null);
				}
				Thread.sleep(50);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			} catch (Throwable ignore) {
			}
		}
	}

	private void updateSelectionOutputs(File selected, File directory) {
		if (selected == null) {
			getAttribute("selectedPath").setValue(null);
			getAttribute("selectedFileName").setValue(null);
			getAttribute("selectedFileParent").setValue(null);
			getAttribute("isSelectedFile").setValue(false);
			getAttribute("isSelectedFolder").setValue(false);
			return;
		}
		getAttribute("selectedPath").setValue(selected.getAbsolutePath());
		getAttribute("selectedFileName").setValue(selected.getName());
		getAttribute("selectedFileParent")
				.setValue(selected.getParentFile() != null ? selected.getParentFile().getAbsolutePath()
						: (directory != null ? directory.getAbsolutePath() : null));
		getAttribute("isSelectedFile").setValue(selected.isFile());
		getAttribute("isSelectedFolder").setValue(selected.isDirectory());
	}

	private Set<String> parseExtensions(Object input) {
		Set<String> out = new HashSet<>();
		try {
			if (input == null)
				return out;
			if (input instanceof String) {
				String s = ((String) input).replace('\n', ',');
				for (String part : s.split(",")) {
					String token = normalizeExt(part);
					if (!token.isEmpty())
						out.add(token);
				}
				return out;
			}
			if (input instanceof JSONArray) {
				JSONArray arr = (JSONArray) input;
				for (int i = 0; i < arr.length(); i++) {
					Object v = arr.get(i);
					String token = normalizeExt(String.valueOf(v));
					if (!token.isEmpty())
						out.add(token);
				}
				return out;
			}
			if (input.getClass().isArray()) {
				int len = java.lang.reflect.Array.getLength(input);
				for (int i = 0; i < len; i++) {
					Object v = java.lang.reflect.Array.get(input, i);
					String token = normalizeExt(String.valueOf(v));
					if (!token.isEmpty())
						out.add(token);
				}
				return out;
			}
			if (input instanceof Collection<?>) {
				for (Object v : ((Collection<?>) input)) {
					String token = normalizeExt(String.valueOf(v));
					if (!token.isEmpty())
						out.add(token);
				}
				return out;
			}
		} catch (Throwable ignore) {
		}
		return out;
	}

	private String normalizeExt(String s) {
		if (s == null)
			return "";
		String t = s.trim().toLowerCase();
		if (t.startsWith("."))
			t = t.substring(1);
		return t;
	}

	private String getExtensionLower(String name) {
		int i = name.lastIndexOf('.');
		return i >= 0 ? name.substring(i + 1).toLowerCase() : "";
	}
}
