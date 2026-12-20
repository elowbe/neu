package com.neoloom.gui;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuTools;

/** Discovers local graphs and previews their metadata without running any nodes. */
final class ToolCatalog {

	enum Source {
		BROWSED("Browsed"), RECENT("Recent"), TOOLS("Tools folder"), PROJECTS("Projects"), WORKFLOWS("Workflows");

		final String label;

		Source(String label) {
			this.label = label;
		}
	}

	/** What a graph does, read from its nodes. */
	record Summary(int nodeCount, boolean opensWindow, String windowTitle, List<String> controls,
			List<String> nodeTypes, int moduleInputs, int moduleOutputs, String description, String error) {

		static final Summary UNREAD = new Summary(0, false, "", List.of(), List.of(), 0, 0, "", "");

		static Summary note(String description, String error) {
			return new Summary(0, false, "", List.of(), List.of(), 0, 0, description, error);
		}
	}

	/** Ui node types the user interacts with, as opposed to layout and plumbing. */
	private static final Set<String> CONTROL_TYPES = Set.of("UiButton", "UiCheckbox", "UiSelect", "UiSlider",
			"UiTwoWaySlider", "UiTextEditor", "UiTextInput", "UiDragDrop", "UiFileExplorer", "UiPointSelector",
			"UiTrackpad", "UiMenuButton");

	record Candidate(Source source, String title, File file, String location, long modified, Summary summary) {
		String key() {
			return file.toPath().toAbsolutePath().normalize().toString();
		}

		String defaultToolName() {
			return summary.windowTitle().isEmpty() ? NeuTools.defaultName(file.getAbsolutePath())
					: summary.windowTitle();
		}

		/** Text searched by the picker's filter box. */
		String haystack() {
			return String.join(" ", title, location, summary.windowTitle(), summary.description(),
					String.join(" ", summary.controls()), String.join(" ", summary.nodeTypes())).toLowerCase(Locale.ROOT);
		}
	}

	private static final int MAX_DEPTH = 8;
	private static final int MAX_FILES = 3000;
	private static final long MAX_SUMMARY_BYTES = 16L * 1024 * 1024;

	private ToolCatalog() {
	}

	/**
	 * Walks every local source, publishing candidates as they are found and then
	 * again once each has been summarized. Runs on the caller's thread.
	 */
	static void scan(List<String> recentPaths, Consumer<List<Candidate>> publish) {
		LinkedHashMap<String, Candidate> found = new LinkedHashMap<>();
		for (String path : recentPaths) {
			File file = new File(path);
			if (isNeuFile(file)) {
				add(found, Source.RECENT, file, prettyParent(file));
			}
		}
		walk(found, Source.TOOLS, NeuFiles.tools());
		walk(found, Source.PROJECTS, NeuFiles.projects());
		walk(found, Source.WORKFLOWS, NeuFiles.workflows());
		publish.accept(List.copyOf(found.values()));

		int index = 0;
		for (Map.Entry<String, Candidate> entry : found.entrySet()) {
			if (Thread.currentThread().isInterrupted()) {
				return;
			}
			Candidate candidate = entry.getValue();
			entry.setValue(new Candidate(candidate.source(), candidate.title(), candidate.file(),
					candidate.location(), candidate.modified(), summarize(candidate.file())));
			if (++index % 25 == 0) {
				publish.accept(List.copyOf(found.values()));
			}
		}
		publish.accept(List.copyOf(found.values()));
	}

	/** A file the user picked by hand, summarized straight away. */
	static Candidate browsed(File file) {
		return new Candidate(Source.BROWSED, NeuTools.defaultName(file.getAbsolutePath()), file, prettyParent(file),
				file.lastModified(), summarize(file));
	}

	private static void walk(Map<String, Candidate> found, Source source, File root) {
		if (root == null || !root.isDirectory()) {
			return;
		}
		Deque<File> pending = new ArrayDeque<>();
		Deque<Integer> depths = new ArrayDeque<>();
		pending.add(root);
		depths.add(0);
		int seen = 0;
		while (!pending.isEmpty() && seen < MAX_FILES && !Thread.currentThread().isInterrupted()) {
			File dir = pending.poll();
			int depth = depths.poll();
			File[] children = dir.listFiles();
			if (children == null) {
				continue;
			}
			Arrays.sort(children);
			for (File child : children) {
				if (child.getName().startsWith(".") || Files.isSymbolicLink(child.toPath())) {
					continue;
				}
				if (child.isDirectory()) {
					if (depth < MAX_DEPTH) {
						pending.add(child);
						depths.add(depth + 1);
					}
				} else if (isNeuFile(child)) {
					seen++;
					add(found, source, child, relativeLocation(root, child, source));
				}
			}
		}
	}

	private static void add(Map<String, Candidate> found, Source source, File file, String location) {
		String key = file.getAbsoluteFile().toPath().normalize().toString();
		if (!found.containsKey(key)) {
			found.put(key, new Candidate(source, NeuTools.defaultName(file.getName()), file.getAbsoluteFile(),
					location, file.lastModified(), Summary.UNREAD));
		}
	}

	static Summary summarize(File file) {
		try {
			if (file.length() > MAX_SUMMARY_BYTES) {
				return Summary.note("", "Too large to preview");
			}
			JSONObject graph = new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8));
			JSONArray nodes = graph.optJSONArray("nodes");
			boolean opensWindow = false;
			String windowTitle = "";
			Set<String> controls = new LinkedHashSet<>();
			LinkedHashMap<String, Integer> typeCounts = new LinkedHashMap<>();
			int inputs = 0;
			int outputs = 0;
			for (int i = 0; nodes != null && i < nodes.length(); i++) {
				JSONObject node = nodes.optJSONObject(i);
				if (node == null) {
					continue;
				}
				String type = simpleType(node.optString("class", ""));
				JSONObject properties = node.optJSONObject("properties");
				if (properties == null) {
					properties = new JSONObject();
				}
				switch (type) {
				case "UiWindow" -> {
					opensWindow = true;
					if (windowTitle.isEmpty()) {
						windowTitle = properties.optString("quick_title", "").trim();
					}
				}
				case "ModuleInput" -> inputs++;
				case "ModuleOutput" -> outputs++;
				default -> {
					if (CONTROL_TYPES.contains(type) && controls.size() < 8) {
						String label = properties.optString("quick_label", "").trim();
						if (label.isEmpty()) {
							label = properties.optString("quick_text", "").trim();
						}
						controls.add(label.isEmpty() ? spaced(type.substring(2)) : label);
					}
				}
				}
				if (!type.isEmpty()) {
					typeCounts.merge(type, 1, Integer::sum);
				}
			}
			List<String> types = new ArrayList<>(typeCounts.keySet());
			types.sort((a, b) -> Integer.compare(typeCounts.get(b), typeCounts.get(a)));
			return new Summary(nodes == null ? 0 : nodes.length(), opensWindow, windowTitle, List.copyOf(controls),
					List.copyOf(types.subList(0, Math.min(6, types.size()))), inputs, outputs,
					graph.optString("description", "").trim(), "");
		} catch (Exception e) {
			return Summary.note("", "Not a readable Neu graph");
		}
	}

	/** "TextEditor" -> "Text editor". */
	private static String spaced(String type) {
		String words = type.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
		return words.isEmpty() ? type : Character.toUpperCase(words.charAt(0)) + words.substring(1);
	}

	private static String simpleType(String className) {
		String name = className.substring(className.lastIndexOf('.') + 1);
		return name.endsWith("Node") && name.length() > 4 ? name.substring(0, name.length() - 4) : name;
	}

	private static boolean isNeuFile(File file) {
		return file.isFile() && file.getName().toLowerCase(Locale.ROOT).endsWith(".neu");
	}

	private static String relativeLocation(File root, File file, Source source) {
		Path parent = root.toPath().relativize(file.getParentFile().toPath());
		String rest = parent.toString().replace(File.separatorChar, '/').replace("/", " / ");
		return rest.isEmpty() ? source.label : source.label + " / " + rest;
	}

	private static String prettyParent(File file) {
		String parent = file.getAbsoluteFile().getParent();
		String home = System.getProperty("user.home");
		return parent != null && home != null && parent.startsWith(home) ? "~" + parent.substring(home.length())
				: String.valueOf(parent);
	}
}
