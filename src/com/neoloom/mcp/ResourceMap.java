package com.neoloom.mcp;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.neoloom.mcp.McpServer.ToolResult;

/** A bounded, source-free view of one area of a project. Never evaluates scripts. */
final class ResourceMap {
	private static final int PAGE = 32;
	private static final long MAX_SOURCE = 256 * 1024;
	private static final Pattern LOAD = Pattern.compile(
			"\\bRes\\.(?:json|text|script|file|bytes)\\s*\\(\\s*(['\"])(res/[^'\"$\\r\\n]+)\\1\\s*[,)]");
	private static final Pattern METHOD = Pattern.compile(
			"(?m)^[ \\t]*(?:def|[\\w.<>]+)[ \\t]+(\\w+\\([^()\\r\\n]*\\))\\s*\\{");
	private static final Pattern INLINE_SHADER = Pattern.compile("\\bgpu\\.shader\\s*\\(\\s*['\"]");

	private ResourceMap() {
	}

	static ToolResult inspect(Path root, JSONObject args) throws IOException {
		if (root == null || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
			return ToolResult.error("No project resource directory.");
		}
		String path = args.optString("path", "res").replaceFirst("/+$", "");
		Path start = path.equals("res") ? root : ResourceMcpTools.resourceTarget(root, path, false);
		if (!Files.exists(start, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(start)) {
			return ToolResult.error("No such project file or directory: " + path);
		}
		int offset = Math.max(1, args.optInt("offset", 1));
		List<Path> files;
		try (Stream<Path> walk = Files.walk(start)) {
			files = walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
					.filter(p -> !p.getFileName().toString().startsWith("."))
					.sorted().skip(offset - 1L).limit(PAGE + 1).toList();
		}
		StringBuilder out = new StringBuilder("Resource map (literal Res calls only, dynamic paths need runtime checks)\n");
		int shown = 0;
		for (Path file : files) {
			if (shown == PAGE || out.length() > 8000) {
				out.append("Continue with offset ").append(offset + shown).append(".\n");
				break;
			}
			out.append("res/").append(root.relativize(file).toString().replace(File.separatorChar, '/'));
			try {
				out.append(" (").append(Files.size(file)).append(" bytes)").append(summary(root, file));
			} catch (IOException e) {
				out.append(" [unreadable]");
			}
			out.append('\n');
			shown++;
		}
		if (files.isEmpty()) out.append("No files here.");
		return ToolResult.ok(out.toString().stripTrailing());
	}

	private static String summary(Path root, Path file) throws IOException {
		String name = file.getFileName().toString();
		if (Files.size(file) > MAX_SOURCE) return " [size only]";
		if (name.endsWith(".json")) {
			String source = Files.readString(file).stripLeading();
			try {
				if (source.startsWith("[")) return " array length " + new JSONArray(source).length();
				return " keys " + NeuMcpTools.truncate(new JSONObject(source).keySet().stream().sorted().toList().toString(), 160);
			} catch (JSONException e) {
				return " [invalid JSON]";
			}
		}
		if (!name.endsWith(".groovy")) return "";
		String source = Files.readString(file);
		StringBuilder out = new StringBuilder();
		List<String> methods = METHOD.matcher(source).results().limit(12).map(m -> m.group(1)).toList();
		if (!methods.isEmpty()) out.append(" methods ").append(NeuMcpTools.truncate(String.join(", ", methods), 220));
		Matcher match = LOAD.matcher(source);
		Set<String> links = new LinkedHashSet<>();
		while (match.find()) {
			String dep = match.group(2);
			if (!links.add(dep)) continue;
			if (links.size() > 16) {
				out.append("\n  ... more references");
				break;
			}
			boolean found;
			try {
				found = Files.isRegularFile(ResourceMcpTools.resourceTarget(root, dep, false), LinkOption.NOFOLLOW_LINKS);
			} catch (IOException | IllegalArgumentException e) {
				found = false;
			}
			out.append(found ? "\n  -> " : "\n  MISSING ").append(NeuMcpTools.truncate(dep, 160));
		}
		return out.toString();
	}

	/** Keep feedback short and actionable on both writes and patches. */
	static String advice(Path file) {
		if (!file.toString().endsWith(".groovy")) return "";
		try {
			if (Files.size(file) <= MAX_SOURCE) {
				String text = Files.readString(file);
				if (INLINE_SHADER.matcher(text).find()) {
					return " Move embedded shader stages to shaders/*.vert and *.frag and load with Res.text in setup.";
				}
				if (text.length() < 4000 || LOAD.matcher(text).find()) return "";
			}
			return " Check the file's responsibilities. Split model data, levels, shaders and reusable behavior "
					+ "into separate resources. Use resource_map to check the links.";
		} catch (IOException ignored) {
			return "";
		}
	}
}
