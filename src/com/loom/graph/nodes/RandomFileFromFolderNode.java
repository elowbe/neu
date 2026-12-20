package com.loom.graph.nodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Picks one random regular file from a directory. Optionally filters by file extension and
 * optionally searches subdirectories.
 * <p>
 * Uses a shuffle bag per (directory, extensions, subdirectory) configuration so every matching
 * file is returned once, in random order, before any file repeats.
 */
public class RandomFileFromFolderNode extends Node {
	private static final Map<String, ShuffleBag> BAGS = new HashMap<>();

	private static final class ShuffleBag {
		final List<String> remaining = new ArrayList<>();
		final Set<String> used = new HashSet<>();
		String last;
	}
    {
        nodeDescription = "Chooses one random regular file from a directory, optionally including subdirectories and filtering by comma-separated extensions; returns its absolute path and filename.";
    }


	public RandomFileFromFolderNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_LOGIC;

		addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "extensions", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "includeSubdirectories", IOState.INPUT, false));

		addAttribute(new Attribute(this, String.class, "filePath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "fileName", IOState.OUTPUT, false));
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

		String extensionsInput = getAttributeValueAs("extensions", String.class);
		Boolean includeSubAttr = getAttributeValueAs("includeSubdirectories", Boolean.class);
		boolean includeSubdirectories = includeSubAttr != null && includeSubAttr;

		List<String> extensions = new ArrayList<>();
		if (extensionsInput != null && !extensionsInput.trim().isEmpty()) {
			extensions = Arrays.stream(extensionsInput.split(",")).map(String::trim).filter(s -> !s.isEmpty())
					.map(ext -> ext.startsWith(".") ? ext : "." + ext).map(String::toLowerCase)
					.collect(Collectors.toList());
		}

		List<Path> candidates;
		try {
			candidates = collectFiles(directory, includeSubdirectories);
		} catch (IOException e) {
			setError("Failed to read directory: " + e.getMessage());
			return;
		}

		if (!extensions.isEmpty()) {
			List<String> extList = extensions;
			candidates = candidates.stream().filter(path -> {
				String name = path.getFileName().toString().toLowerCase();
				return extList.stream().anyMatch(name::endsWith);
			}).collect(Collectors.toList());
		}

		if (candidates.isEmpty()) {
			setError(includeSubdirectories
					? "No matching files found in directory or subdirectories: " + directoryPath
					: "No matching files found in directory: " + directoryPath);
			return;
		}

		List<String> sortedExtensions = new ArrayList<>(extensions);
		Collections.sort(sortedExtensions);
		String bagKey = directory.toAbsolutePath().normalize() + "|" + includeSubdirectories + "|"
				+ String.join(",", sortedExtensions);
		Path chosen = Paths.get(nextFromBag(bagKey, candidates));
		getAttribute("filePath").setValue(chosen.toAbsolutePath().toString());
		getAttribute("fileName").setValue(chosen.getFileName().toString());
		getAttribute("error").setValue(null);
	}

	private static String nextFromBag(String key, List<Path> candidates) {
		Set<String> current = new LinkedHashSet<>();
		for (Path path : candidates) {
			current.add(path.toAbsolutePath().toString());
		}
		ThreadLocalRandom random = ThreadLocalRandom.current();
		synchronized (BAGS) {
			ShuffleBag bag = BAGS.computeIfAbsent(key, k -> new ShuffleBag());
			// Drop files that no longer exist or no longer match.
			bag.remaining.retainAll(current);
			bag.used.retainAll(current);
			// Files added since the cycle began go into the remaining set at a random position.
			for (String file : current) {
				if (!bag.used.contains(file) && !bag.remaining.contains(file)) {
					bag.remaining.add(random.nextInt(bag.remaining.size() + 1), file);
				}
			}
			if (bag.remaining.isEmpty()) {
				bag.used.clear();
				bag.remaining.addAll(current);
				Collections.shuffle(bag.remaining, random);
				// Avoid an immediate repeat across the cycle boundary.
				if (bag.remaining.size() > 1 && bag.remaining.get(bag.remaining.size() - 1).equals(bag.last)) {
					Collections.swap(bag.remaining, bag.remaining.size() - 1, random.nextInt(bag.remaining.size() - 1));
				}
			}
			String next = bag.remaining.remove(bag.remaining.size() - 1);
			bag.used.add(next);
			bag.last = next;
			return next;
		}
	}

	private static List<Path> collectFiles(Path directory, boolean includeSubdirectories) throws IOException {
		List<Path> out = new ArrayList<>();
		if (includeSubdirectories) {
			try (Stream<Path> stream = Files.walk(directory)) {
				stream.filter(Files::isRegularFile).forEach(out::add);
			}
		} else {
			try (Stream<Path> stream = Files.list(directory)) {
				stream.filter(Files::isRegularFile).forEach(out::add);
			}
		}
		return out;
	}

	private void setError(String errorMessage) {
		getAttribute("filePath").setValue(null);
		getAttribute("fileName").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
