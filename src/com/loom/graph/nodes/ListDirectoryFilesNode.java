package com.loom.graph.nodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ListDirectoryFilesNode extends Node {
    {
        nodeDescription = "Lists matching files as a JSONArray, optionally recursively and as relative paths, with extension filtering and name/date/size sort settings stored in node properties.";
    }


	public ListDirectoryFilesNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "directory", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "extensions", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "includeSubdirectories", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "excludeAbsolutePaths", IOState.INPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "files", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));

		properties.put("directory", "");
		properties.put("extensions", "");
		properties.put("includeSubdirectories", false);
		properties.put("excludeAbsolutePaths", false);
		properties.put("sortBy", "name"); // name, size, modified
		properties.put("sortOrder", "asc"); // asc, desc

		category = Constants.CATAGORY_GROOVY;
	}

	@Override
	public void execute() {
		try {
			String directoryPath = getAttributeValueAs("directory", String.class);
			if (directoryPath == null || directoryPath.isEmpty()) {
				directoryPath = properties.getString("directory");
			}

			String extensionsInput = getAttributeValueAs("extensions", String.class);
			if (extensionsInput == null || extensionsInput.isEmpty()) {
				extensionsInput = properties.getString("extensions");
			}

			Boolean includeSubAttr = getAttributeValueAs("includeSubdirectories", Boolean.class);
			boolean includeSubdirectories = includeSubAttr != null ? includeSubAttr.booleanValue()
					: properties.getBoolean("includeSubdirectories");
			Boolean excludeAbsAttr = getAttributeValueAs("excludeAbsolutePaths", Boolean.class);
			boolean excludeAbsolutePaths = excludeAbsAttr != null ? excludeAbsAttr.booleanValue()
					: properties.getBoolean("excludeAbsolutePaths");
			String sortBy = properties.getString("sortBy");
			String sortOrder = properties.getString("sortOrder");

			if (directoryPath == null || directoryPath.isEmpty()) {
				setAttributeValue("files", new JSONArray());
				setAttributeValue("error", "No directory path provided");
				return;
			}

			Path directory = Paths.get(directoryPath);
			if (!Files.exists(directory)) {
				setAttributeValue("files", new JSONArray());
				setAttributeValue("error", "Directory does not exist: " + directoryPath);
				return;
			}

			if (!Files.isDirectory(directory)) {
				setAttributeValue("files", new JSONArray());
				setAttributeValue("error", "Path is not a directory: " + directoryPath);
				return;
			}

			// Parse extensions filter
			List<String> extensions = new ArrayList<>();
			if (extensionsInput != null && !extensionsInput.trim().isEmpty()) {
				extensions = Arrays.stream(extensionsInput.split(",")).map(String::trim)
						.map(ext -> ext.startsWith(".") ? ext : "." + ext).collect(Collectors.toList());
				System.out.println(Arrays.toString(extensions.toArray()));
			}

			// Collect files
			List<Path> filePaths = new ArrayList<>();
			if (includeSubdirectories) {
				Files.walk(directory).filter(Files::isRegularFile).forEach(filePaths::add);
			} else {
				Files.list(directory).filter(Files::isRegularFile).forEach(filePaths::add);
			}

			// Filter by extensions if specified
			if (!extensions.isEmpty()) {
				List<String> finalExt = extensions;
				filePaths = filePaths.stream().filter(path -> {
					String fileName = path.getFileName().toString().toLowerCase();
					return finalExt.stream().anyMatch(ext -> fileName.endsWith(ext.toLowerCase()));
				}).collect(Collectors.toList());
			}

			// Sort files
			Collections.sort(filePaths, (a, b) -> {
				try {
					int comparison = 0;
					switch (sortBy) {
					case "size":
						long sizeA = Files.size(a);
						long sizeB = Files.size(b);
						comparison = Long.compare(sizeA, sizeB);
						break;
					case "modified":
						long timeA = Files.getLastModifiedTime(a).toMillis();
						long timeB = Files.getLastModifiedTime(b).toMillis();
						comparison = Long.compare(timeA, timeB);
						break;
					case "name":
					default:
						comparison = a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
						break;
					}
					return sortOrder.equals("desc") ? -comparison : comparison;
				} catch (IOException e) {
					return 0;
				}
			});

			// Convert to JSON array
			JSONArray filesArray = new JSONArray();
			for (Path filePath : filePaths) {
				try {
					JSONObject fileInfo = new JSONObject();
					fileInfo.put("name", filePath.getFileName().toString());
					fileInfo.put("path", directory.relativize(filePath).toString());
					if (!excludeAbsolutePaths) {
						fileInfo.put("absolutePath", filePath.toAbsolutePath().toString());
					}
					fileInfo.put("size", Files.size(filePath));
					fileInfo.put("lastModified", Files.getLastModifiedTime(filePath).toMillis());
					fileInfo.put("isDirectory", Files.isDirectory(filePath));

					// Get file extension
					String fileName = filePath.getFileName().toString();
					int lastDotIndex = fileName.lastIndexOf('.');
					if (lastDotIndex > 0) {
						fileInfo.put("extension", fileName.substring(lastDotIndex));
					} else {
						fileInfo.put("extension", "");
					}

					filesArray.put(fileInfo);
				} catch (IOException e) {
					// Skip files that can't be read
					continue;
				}
			}

			setAttributeValue("files", filesArray);
			setAttributeValue("error", null);

		} catch (Exception e) {
			setAttributeValue("files", new JSONArray());
			setAttributeValue("error", "Error listing directory: " + e.getMessage());
			e.printStackTrace();
		}
	}

	@Override
	public void onGraphReset() {
		// No cleanup needed
	}
}