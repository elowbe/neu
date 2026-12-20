package com.loom.graph.nodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Picks one random directory from a parent directory. Optionally searches nested
 * subdirectories.
 */
public class RandomFolderFromDirectoryNode extends Node {
    {
        nodeDescription = "Chooses one random subdirectory, optionally searching recursively, and returns its absolute path and folder name.";
    }


	public RandomFolderFromDirectoryNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_LOGIC;

		addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "includeSubdirectories", IOState.INPUT, false));

		addAttribute(new Attribute(this, String.class, "folderPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "folderName", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String directoryPath = getAttributeValueAs("directoryPath", String.class);
		if (directoryPath == null || directoryPath.trim().isEmpty()) {
			setError("Directory path is required");
			return;
		}

		Path directory = Paths.get(directoryPath.trim());
		if (!Files.exists(directory)) {
			setError("Directory does not exist: " + directoryPath);
			return;
		}
		if (!Files.isDirectory(directory)) {
			setError("Path is not a directory: " + directoryPath);
			return;
		}

		Boolean includeSubAttr = getAttributeValueAs("includeSubdirectories", Boolean.class);
		boolean includeSubdirectories = includeSubAttr != null && includeSubAttr;

		List<Path> candidates;
		try {
			candidates = collectDirectories(directory, includeSubdirectories);
		} catch (IOException e) {
			setError("Failed to read directory: " + e.getMessage());
			return;
		}

		if (candidates.isEmpty()) {
			setError(includeSubdirectories ? "No subfolders found in directory or subdirectories: " + directoryPath
					: "No subfolders found in directory: " + directoryPath);
			return;
		}

		Path chosen = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
		getAttribute("folderPath").setValue(chosen.toAbsolutePath().toString());
		getAttribute("folderName").setValue(chosen.getFileName().toString());
		getAttribute("error").setValue(null);
	}

	private static List<Path> collectDirectories(Path directory, boolean includeSubdirectories) throws IOException {
		List<Path> out = new ArrayList<>();
		if (includeSubdirectories) {
			try (Stream<Path> stream = Files.walk(directory)) {
				stream.filter(Files::isDirectory).filter(path -> !path.equals(directory)).forEach(out::add);
			}
		} else {
			try (Stream<Path> stream = Files.list(directory)) {
				stream.filter(Files::isDirectory).forEach(out::add);
			}
		}
		return out;
	}

	private void setError(String errorMessage) {
		getAttribute("folderPath").setValue(null);
		getAttribute("folderName").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
