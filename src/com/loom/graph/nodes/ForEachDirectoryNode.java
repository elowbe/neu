package com.loom.graph.nodes;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;

import com.loom.LoomSettings;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.RepeatableNode;

public class ForEachDirectoryNode extends RepeatableNode {
    {
        nodeDescription = "Iterates matching directory entries, optionally recursively and by extension, exposing each File, name, path, directory flag, and progress while rerunning downstream nodes once per entry.";
    }

	private List<File> files = new ArrayList<>();

	public ForEachDirectoryNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, String.class, "directory", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "includeSubfolders", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "fileExtension", IOState.INPUT, false));

		// Output attributes
		addAttribute(new Attribute(this, File.class, "file", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "fileName", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "filePath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "isDirectory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "totalFiles", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Double.class, "progress", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "complete", IOState.OUTPUT, false));

		async = false;
	}

	@Override
	public void reset() {
		super.reset();

	}
	static Path resolvePath(String filePath) {
		Path path = Paths.get(filePath);
		if (!path.isAbsolute()) {
			path = LoomSettings.userDirectoryPath().resolve(path);
		}
		return path.toAbsolutePath().normalize();
	}

	@Override
	public void execute() {

		// First iteration, collect files
		if (iterationIndex == 0) {
			collectFiles();
		}

		// Safety check
		if (files.isEmpty()) {
			getAttribute("totalFiles").setValue(0);
			getAttribute("progress").setValue(1.0);
			getAttribute("complete").setValue(true);
			super.execute();
			return;
		}

		// Get the current file
		File currentFile = files.get(iterationIndex);

		// Set the output attributes
		getAttribute("file").setValue(currentFile);
		getAttribute("fileName").setValue(currentFile.getName());
		getAttribute("filePath").setValue(currentFile.getAbsolutePath());
		getAttribute("isDirectory").setValue(currentFile.isDirectory());
		getAttribute("totalFiles").setValue(files.size());
		getAttribute("progress").setValue((iterationIndex + 1.0) / files.size());
		getAttribute("complete").setValue(iterationIndex == files.size() - 1);

		super.execute();

	}

	private void collectFiles() {
		if (files != null) {
			files.clear();
		}
		String directoryPath = getAttributeValueAs("directory", String.class);
		Boolean includeSubfolders = getAttributeValueAs("includeSubfolders", Boolean.class);
		List<String> fileExtensions = parseFileExtensions(getAttributeValueAs("fileExtension", String.class));

		// Default to true if not specified
		if (includeSubfolders == null) {
			includeSubfolders = false;
		}

		File directory = resolvePath(directoryPath).toFile();
		if (!directory.exists() || !directory.isDirectory()) {
			// Handle invalid directory
			return;
		}

		if (includeSubfolders) {
			// Use breadth-first search to traverse all subdirectories
			Queue<File> queue = new LinkedList<>();
			queue.add(directory);

			while (!queue.isEmpty()) {
				File current = queue.poll();
				File[] fileList = current.listFiles();

				if (fileList != null) {
					for (File file : fileList) {
						if (isHiddenFile(file)) {
							continue;
						}
						if (file.isDirectory()) {
							queue.add(file);
							files.add(file);
						} else if (isValidFile(file, fileExtensions)) {
							files.add(file);
						}
					}
				}
			}
		} else {
			// Just process files in the top directory
			File[] fileList = directory.listFiles();

			if (fileList != null) {
				for (File file : fileList) {
					if (isValidFile(file, fileExtensions)) {
						files.add(file);
					}
				}
			}
		}
	}

	private boolean isValidFile(File file, List<String> fileExtensions) {
		if (isHiddenFile(file)) {
			return false;
		}

		if (file.isDirectory()) {
			return true; // Always accept directories
		}

		if (fileExtensions.isEmpty()) {
			return true; // No extension filter, accept all files
		}

		String fileName = file.getName().toLowerCase();
		for (String fileExtension : fileExtensions) {
			if (fileName.endsWith(fileExtension)) {
				return true;
			}
		}

		return false;
	}

	private boolean isHiddenFile(File file) {
		return file.isHidden() || file.getName().startsWith(".");
	}

	private List<String> parseFileExtensions(String fileExtensionInput) {
		List<String> fileExtensions = new ArrayList<>();

		if (fileExtensionInput == null || fileExtensionInput.trim().isEmpty()) {
			return fileExtensions;
		}

		for (String fileExtension : fileExtensionInput.split(",")) {
			fileExtension = fileExtension.trim().toLowerCase();
			if (fileExtension.isEmpty()) {
				continue;
			}
			if (!fileExtension.startsWith(".")) {
				fileExtension = "." + fileExtension;
			}
			fileExtensions.add(fileExtension);
		}

		return fileExtensions;
	}

	@Override
	public boolean canRepeat() {
		return getGraph().isRunning && iterationIndex < files.size();
	}
}