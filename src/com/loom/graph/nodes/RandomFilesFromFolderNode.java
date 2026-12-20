package com.loom.graph.nodes;

import java.io.File;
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
 * Picks up to {@code maxFiles} distinct random regular files from a directory. Optionally filters by
 * file extension and optionally searches subdirectories.
 * <p>
 * Every file in a single selection is unique. Across runs it uses a shuffle bag per (directory,
 * extensions, subdirectory) configuration, so every matching file is returned once before any file
 * repeats.
 * <p>
 * With {@code alwaysReturnMax}, a folder with fewer matching files than {@code maxFiles} still yields
 * exactly {@code maxFiles} entries: every file once, then repeats spread evenly, never back to back.
 */
public class RandomFilesFromFolderNode extends Node {
	private static final Map<String, ShuffleBag> BAGS = new HashMap<>();

	private static final class ShuffleBag {
		final List<String> remaining = new ArrayList<>();
		final Set<String> used = new HashSet<>();
	}

	{
		nodeDescription = "Chooses up to maxFiles unique random regular files from a directory, optionally including subdirectories and filtering by comma-separated extensions; returns a list of absolute paths and a list of File objects. If alwaysReturnMax is true and there are fewer matching files than maxFiles, files are repeated (evenly, never back to back) to fill the list.";
	}

	public RandomFilesFromFolderNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_LOGIC;

		addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "maxFiles", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "extensions", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "includeSubdirectories", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "alwaysReturnMax", IOState.INPUT, false));

		addAttribute(new Attribute(this, ArrayList.class, "filePaths", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, ArrayList.class, "files", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "count", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String directoryPath = getAttributeValueAs("directoryPath", String.class);
		if (directoryPath == null || directoryPath.trim().isEmpty()) {
			setError("Directory path is required");
			return;
		}

		Integer maxFiles = getAttributeValueAs("maxFiles", Integer.class);
		if (maxFiles == null || maxFiles <= 0) {
			setError("maxFiles must be greater than 0");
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
					.map(ext -> ext.startsWith(".") ? ext : "." + ext).map(String::toLowerCase).distinct()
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

		Boolean alwaysMaxAttr = getAttributeValueAs("alwaysReturnMax", Boolean.class);
		boolean alwaysReturnMax = alwaysMaxAttr != null && alwaysMaxAttr;

		List<String> chosen = nextFromBag(bagKey, candidates, maxFiles);
		if (alwaysReturnMax && chosen.size() < maxFiles) {
			chosen = fillToCount(chosen, maxFiles);
		}
		ArrayList<String> filePaths = new ArrayList<>(chosen);
		ArrayList<File> files = new ArrayList<>(chosen.size());
		for (String path : chosen) {
			files.add(new File(path));
		}

		getAttribute("filePaths").setValue(filePaths);
		getAttribute("files").setValue(files);
		getAttribute("count").setValue(chosen.size());
		getAttribute("error").setValue(null);
	}

	/**
	 * Draws up to {@code count} distinct files. Draws from the current cycle first; if the cycle runs out
	 * mid-selection, a new cycle starts but files already picked in this selection are skipped.
	 */
	static List<String> nextFromBag(String key, List<Path> candidates, int count) {
		Set<String> current = new LinkedHashSet<>();
		for (Path path : candidates) {
			current.add(path.toAbsolutePath().normalize().toString());
		}
		int target = Math.min(count, current.size());
		ThreadLocalRandom random = ThreadLocalRandom.current();
		Set<String> picked = new LinkedHashSet<>();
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
			while (picked.size() < target) {
				if (bag.remaining.isEmpty()) {
					// Start a new cycle with everything not already in this selection.
					bag.used.clear();
					for (String file : current) {
						if (!picked.contains(file)) {
							bag.remaining.add(file);
						}
					}
					Collections.shuffle(bag.remaining, random);
					// Picked files count as used in the new cycle.
					bag.used.addAll(picked);
				}
				String next = bag.remaining.remove(bag.remaining.size() - 1);
				bag.used.add(next);
				picked.add(next);
			}
		}
		return new ArrayList<>(picked);
	}

	/**
	 * Pads a selection that already holds every matching file up to {@code count} by repeating files in
	 * further shuffled passes, so each file repeats as evenly as possible and never twice in a row.
	 */
	static List<String> fillToCount(List<String> unique, int count) {
		List<String> out = new ArrayList<>(unique);
		if (unique.isEmpty()) {
			return out;
		}
		ThreadLocalRandom random = ThreadLocalRandom.current();
		while (out.size() < count) {
			List<String> pass = new ArrayList<>(unique);
			Collections.shuffle(pass, random);
			if (pass.size() > 1 && pass.get(0).equals(out.get(out.size() - 1))) {
				Collections.swap(pass, 0, 1 + random.nextInt(pass.size() - 1));
			}
			for (String file : pass) {
				if (out.size() >= count) {
					break;
				}
				out.add(file);
			}
		}
		return out;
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
		getAttribute("filePaths").setValue(new ArrayList<String>());
		getAttribute("files").setValue(new ArrayList<File>());
		getAttribute("count").setValue(0);
		getAttribute("error").setValue(errorMessage);
	}
}
