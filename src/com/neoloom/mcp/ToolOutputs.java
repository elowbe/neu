package com.neoloom.mcp;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.Video;
import com.loom.Audio;
import com.neoloom.main.NeuFiles;
import com.neoloom.mcp.McpServer.CallContext;
import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;

/**
 * The values the user's agent tools produced, kept as live objects (images,
 * video, text, lists...) so the agent can work with them afterwards: look at
 * them in full, save them to files, or hand them to another tool as an argument
 * by reference ({@code $r3.image}) without round-tripping through text.
 * <p>
 * Outputs belong to the conversation (the AI panel tab) that made them and stay
 * available across its messages; only the newest {@value #MAX_ENTRIES} are kept.
 */
final class ToolOutputs {

	/** A reference as the agent writes it: {@code $r<run>.<output>}. */
	static final Pattern REFERENCE = Pattern.compile("\\$r(\\d+)\\.([A-Za-z0-9_.-]+)");
	static final int MAX_ENTRIES = 64;
	private static final int DEFAULT_CHARS = 20_000;
	private static final int MAX_CHARS = 200_000;
	/** List items get_tool_output lists before "... N more". */
	private static final int MAX_LISTED_ITEMS = 200;

	record Entry(String ref, String tool, String label, Object value, long created) {
	}

	private static final class Scope {
		int runs;
		final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
	}

	private final Map<Object, Scope> scopes = new WeakHashMap<>();
	/** The conversation a token belongs to; outputs are shared within it. */
	private final Function<String, Object> scopeOf;
	/** Where relative save paths start for a token, or null. */
	private final Function<String, Path> baseFolder;

	ToolOutputs(Function<String, Object> scopeOf, Function<String, Path> baseFolder) {
		this.scopeOf = scopeOf;
		this.baseFolder = baseFolder;
	}

	private Object scopeKey(CallContext context) {
		Object key = context == null || context.token() == null ? null : scopeOf.apply(context.token());
		return key != null ? key : this; // Calls outside a session (tests) share one scope.
	}

	/** Starts a run's outputs and returns its number, the N in {@code $rN.x}. */
	synchronized int beginRun(CallContext context) {
		return scopes.computeIfAbsent(scopeKey(context), key -> new Scope()).runs += 1;
	}

	/** Keeps one output and returns its reference. */
	synchronized String put(CallContext context, int run, String tool, String label, Object value) {
		Scope scope = scopes.computeIfAbsent(scopeKey(context), key -> new Scope());
		String base = "$r" + run + "." + key(label);
		String ref = base;
		for (int n = 2; scope.entries.containsKey(ref); n++) {
			ref = base + "_" + n;
		}
		scope.entries.put(ref, new Entry(ref, tool, label, value, System.currentTimeMillis()));
		while (scope.entries.size() > MAX_ENTRIES) {
			scope.entries.remove(scope.entries.keySet().iterator().next());
		}
		return ref;
	}

	synchronized Entry get(CallContext context, String ref) {
		return getForScope(scopeKey(context), ref);
	}

	synchronized Entry getForScope(Object key, String ref) {
		Scope scope = scopes.get(key);
		return scope == null || ref == null ? null : scope.entries.get(ref.trim());
	}

	synchronized List<Entry> list(CallContext context) {
		Scope scope = scopes.get(scopeKey(context));
		return scope == null ? List.of() : new ArrayList<>(scope.entries.values());
	}

	/** An output label as it appears in a reference. */
	static String key(String label) {
		String key = (label == null ? "" : label.trim()).replaceAll("[^A-Za-z0-9_.-]+", "_").replaceAll("^_+|_+$", "");
		return key.isEmpty() ? "output" : key;
	}

	/**
	 * Replaces references in an argument with the values they name: a string that
	 * is exactly one reference, or such strings inside a list. Anything else is
	 * returned as is.
	 *
	 * @throws IllegalArgumentException for a reference that names no output
	 */
	Object resolve(CallContext context, Object argument) {
		if (argument instanceof String text && REFERENCE.matcher(text.trim()).matches()) {
			Entry entry = get(context, text);
			if (entry == null) {
				throw new IllegalArgumentException("No tool output " + text.trim() + ". " + available(context));
			}
			return entry.value();
		}
		if (argument instanceof JSONArray array) {
			boolean hasReference = false;
			for (Object item : array) {
				hasReference |= item instanceof String text && REFERENCE.matcher(text.trim()).matches();
			}
			if (hasReference) {
				List<Object> items = new ArrayList<>();
				for (Object item : array) {
					items.add(resolve(context, item));
				}
				return items;
			}
		}
		return argument;
	}

	private String available(CallContext context) {
		List<Entry> entries = list(context);
		if (entries.isEmpty()) {
			return "No tool outputs are kept yet.";
		}
		List<String> refs = new ArrayList<>();
		entries.forEach(entry -> refs.add(entry.ref()));
		return "Available: " + String.join(", ", refs) + ".";
	}

	// ------------------------------------------------------------------
	// Tools
	// ------------------------------------------------------------------

	void registerAll(McpServer server) {
		JSONObject ref = NeuMcpTools.prop("string", "An output reference from a tool result, e.g. $r1.image.");
		server.addTool(new Tool("list_tool_outputs", "List tool outputs",
				"Lists the outputs the user's own tools produced in this conversation, newest last, as references "
						+ "($rN.<output>) with what each holds. Pass a reference as any argument of the user's tools "
						+ "to feed that value in directly (images, video, lists and long text included), inspect it "
						+ "with get_tool_output, or write it to a file with save_tool_output.",
				NeuMcpTools.schema(new JSONObject()), NeuMcpTools.readOnly(), this::listOutputs));
		server.addTool(new Tool("get_tool_output", "Get tool output",
				"Returns one output of the user's tools in full: text up to max_chars, JSON, list items, and every "
						+ "image in it (video as a few frames) attached so you can look at them. There is no image "
						+ "limit: a few come through at up to 1024px, many are scaled down or tiled onto numbered "
						+ "contact sheets to fit. For a list, pick items (e.g. \"7\", \"10-19\", \"0,4,9\") to see "
						+ "just those, larger: skim a big batch on the sheets, then look closely at what matters.",
				NeuMcpTools.schema(new JSONObject().put("ref", ref).put("max_chars", NeuMcpTools.prop("integer",
						"Most characters of text to return (default " + DEFAULT_CHARS + ", max " + MAX_CHARS + ")."))
						.put("items", NeuMcpTools.prop("string",
								"For a list output, which items to return by index: \"3\", \"10-19\" or \"0,4,9-12\". "
										+ "Default: all."))
						.put("images", NeuMcpTools.prop("boolean", "Attach images (default true).")), "ref"),
				NeuMcpTools.readOnly(), this::getOutput));
		server.addTool(new Tool("save_tool_output", "Save tool output",
				"Writes an output of the user's tools to a file and returns its absolute path, which you can then "
						+ "use anywhere a path works (read_file, view_image, a graph's file inputs, MagicHand values, "
						+ "or another tool). Images are encoded by the file extension (png, jpg, bmp, gif; png when "
						+ "there is none), video and audio are written as media files, a value naming an existing "
						+ "file is copied, JSON is pretty-printed and other values are written as text. A list of "
						+ "images or files is saved as numbered files (name_1.png, name_2.png...). Relative paths "
						+ "start at the project root for a graph in a Neu project, else the open graph's folder, "
						+ "else Neu's agent-outputs folder. Existing files are kept unless overwrite is true.",
				NeuMcpTools.schema(new JSONObject().put("ref", ref)
						.put("path", NeuMcpTools.prop("string",
								"Where to write it, e.g. res/images/cat.png or an absolute path."))
						.put("overwrite", NeuMcpTools.prop("boolean", "Replace an existing file (default false)."))
						.put("as_text", NeuMcpTools.prop("boolean",
								"Write the value as text even if it names a file (default false).")),
						"ref", "path"),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", false)
						.put("idempotentHint", true).put("openWorldHint", false),
				this::saveOutput));
	}

	private ToolResult listOutputs(JSONObject arguments, CallContext context) {
		List<Entry> entries = list(context);
		if (entries.isEmpty()) {
			return ToolResult.ok("No tool outputs yet. Outputs appear here after you call one of the user's tools.");
		}
		StringBuilder out = new StringBuilder();
		for (Entry entry : entries) {
			out.append(entry.ref()).append("  from ").append(entry.tool()).append(" '").append(entry.label())
					.append("': ").append(describe(entry.value())).append('\n');
		}
		return ToolResult.ok(out.toString().trim());
	}

	private ToolResult getOutput(JSONObject arguments, CallContext context) {
		Entry entry = get(context, arguments.getString("ref"));
		if (entry == null) {
			return ToolResult.error("No tool output " + arguments.getString("ref") + ". " + available(context));
		}
		boolean withImages = arguments.optBoolean("images", true);
		NeuMcpTools.ValueRenderer renderer = new NeuMcpTools.ValueRenderer(
				NeuMcpTools.clamp(arguments.optInt("max_chars", DEFAULT_CHARS), 100, MAX_CHARS), 0);
		renderer.maxItems = MAX_LISTED_ITEMS;
		ImageGallery gallery = new ImageGallery();
		if (withImages) {
			renderer.imageSink = gallery::add;
		}
		StringBuilder out = new StringBuilder(entry.ref()).append(" from ").append(entry.tool()).append(" '")
				.append(entry.label()).append("':\n");
		String selection = arguments.optString("items", "").trim();
		List<?> items = items(entry.value());
		if (!selection.isEmpty()) {
			if (items == null) {
				return ToolResult.error(entry.ref() + " is not a list (" + describe(entry.value())
						+ "); leave out items.");
			}
			List<Integer> indices;
			try {
				indices = parseItems(selection, items.size());
			} catch (IllegalArgumentException bad) {
				return ToolResult.error(bad.getMessage());
			}
			out.append("  Items ").append(selection).append(" of ").append(items.size()).append(":\n");
			for (int index : indices) {
				out.append("  [").append(index).append("]\n");
				renderer.render(items.get(index), out, "    ", 1);
			}
		} else {
			renderer.render(entry.value(), out, "  ", 0);
		}
		if (gallery.size() > 0) {
			out.append(gallery.note(gallery.usesSheets() || gallery.individualSide() < ImageGallery.MAX_SIDE
					? "pass items to see fewer, larger, or save_tool_output for full resolution"
					: "save_tool_output for full resolution")).append('\n');
		}
		return ToolResult.images(out.toString().trim(), gallery.encode(), false);
	}

	/** Indices from "3", "10-19" or "0,4,9-12", in the order given, each in [0, size). */
	static List<Integer> parseItems(String selection, int size) {
		List<Integer> indices = new ArrayList<>();
		java.util.Set<Integer> seen = new java.util.HashSet<>();
		for (String part : selection.split(",")) {
			String range = part.trim();
			if (range.isEmpty()) {
				continue;
			}
			int first, last;
			try {
				int dash = range.indexOf('-', 1);
				first = Integer.parseInt((dash < 0 ? range : range.substring(0, dash)).trim());
				last = dash < 0 ? first : Integer.parseInt(range.substring(dash + 1).trim());
			} catch (NumberFormatException e) {
				throw new IllegalArgumentException("items must look like \"3\", \"10-19\" or \"0,4,9-12\", not \""
						+ selection + "\".");
			}
			if (first < 0 || last < first || last >= size) {
				throw new IllegalArgumentException("items " + range + " is out of range: the list has " + size
						+ " items (0-" + (size - 1) + ").");
			}
			for (int i = first; i <= last; i++) {
				if (seen.add(i)) {
					indices.add(i);
				}
			}
		}
		if (indices.isEmpty()) {
			throw new IllegalArgumentException("items selects nothing.");
		}
		return indices;
	}

	private ToolResult saveOutput(JSONObject arguments, CallContext context) throws IOException {
		Entry entry = get(context, arguments.getString("ref"));
		if (entry == null) {
			return ToolResult.error("No tool output " + arguments.getString("ref") + ". " + available(context));
		}
		if (entry.value() == null) {
			return ToolResult.error(entry.ref() + " has no value to save.");
		}
		Path target = resolveTarget(context, arguments.getString("path"));
		boolean overwrite = arguments.optBoolean("overwrite", false);
		List<Path> written = save(entry.value(), target, overwrite, arguments.optBoolean("as_text", false));
		StringBuilder out = new StringBuilder("Saved ").append(entry.ref()).append(" to ");
		if (written.size() == 1) {
			out.append(written.get(0));
		} else {
			out.append(written.size()).append(" files:");
			written.forEach(path -> out.append("\n  ").append(path));
		}
		return ToolResult.ok(out.toString());
	}

	private Path resolveTarget(CallContext context, String path) throws IOException {
		String trimmed = path == null ? "" : path.trim();
		if (trimmed.isEmpty()) {
			throw new IllegalArgumentException("path is empty");
		}
		if (trimmed.startsWith("~/")) {
			trimmed = System.getProperty("user.home") + trimmed.substring(1);
		}
		Path target = Path.of(trimmed);
		if (!target.isAbsolute()) {
			Path base = context == null || context.token() == null ? null : baseFolder.apply(context.token());
			if (base == null) {
				base = NeuFiles.dir("agent-outputs").toPath();
			}
			target = base.resolve(target);
		}
		return target.toAbsolutePath().normalize();
	}

	/** Writes {@code value} to {@code target}; a list of media becomes numbered files. */
	static List<Path> save(Object value, Path target, boolean overwrite, boolean asText) throws IOException {
		if (!asText && isMediaList(value)) {
			List<?> items = items(value);
			String name = target.getFileName().toString();
			int dot = name.lastIndexOf('.');
			String stem = dot > 0 ? name.substring(0, dot) : name;
			String extension = dot > 0 ? name.substring(dot) : "";
			List<Path> paths = new ArrayList<>();
			for (int i = 0; i < items.size(); i++) {
				Path item = target.resolveSibling(stem + "_" + (i + 1) + extension);
				paths.add(saveOne(items.get(i), item, overwrite, false));
			}
			return paths;
		}
		return List.of(saveOne(value, target, overwrite, asText));
	}

	private static Path saveOne(Object value, Path target, boolean overwrite, boolean asText) throws IOException {
		File existing = asText ? null : sourceFile(value);
		if (value instanceof BufferedImage && extension(target).isEmpty()) {
			target = target.resolveSibling(target.getFileName() + ".png");
		} else if (existing != null && extension(target).isEmpty()) {
			String ext = extension(existing.toPath());
			target = target.resolveSibling(target.getFileName() + (ext.isEmpty() ? "" : "." + ext));
		}
		if (Files.isDirectory(target)) {
			throw new IOException(target + " is a folder; give a file path.");
		}
		if (Files.exists(target) && !overwrite) {
			throw new IOException(target + " already exists. Pass overwrite: true to replace it, or pick another path.");
		}
		if (target.getParent() != null) {
			Files.createDirectories(target.getParent());
		}

		if (!asText && value instanceof BufferedImage image) {
			writeImage(image, target);
		} else if (!asText && value instanceof Video video && video.getSourcePath() == null) {
			video.saveToFile(target.toString());
		} else if (!asText && value instanceof Audio audio && audio.getSourcePath() == null) {
			audio.saveToFile(target.toString());
		} else if (existing != null) {
			if (!existing.toPath().toAbsolutePath().normalize().equals(target)) {
				Files.copy(existing.toPath(), target, StandardCopyOption.REPLACE_EXISTING);
			}
		} else if (value instanceof byte[] bytes) {
			Files.write(target, bytes);
		} else {
			Files.writeString(target, text(value), StandardCharsets.UTF_8);
		}
		return target;
	}

	private static void writeImage(BufferedImage image, Path target) throws IOException {
		String format = switch (extension(target)) {
		case "jpg", "jpeg" -> "jpg";
		case "bmp" -> "bmp";
		case "gif" -> "gif";
		case "wbmp" -> "wbmp";
		default -> "png";
		};
		BufferedImage source = image;
		if (!format.equals("png") && image.getColorModel().hasAlpha()) {
			// JPEG and BMP writers refuse alpha; flatten onto white.
			source = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
			java.awt.Graphics2D g = source.createGraphics();
			try {
				g.setColor(java.awt.Color.WHITE);
				g.fillRect(0, 0, image.getWidth(), image.getHeight());
				g.drawImage(image, 0, 0, null);
			} finally {
				g.dispose();
			}
		}
		if (!ImageIO.write(source, format, target.toFile())) {
			throw new IOException("No image writer for ." + format);
		}
	}

	/** The file a value stands for: a File, media loaded from a file, or text that is an existing file's path. */
	private static File sourceFile(Object value) {
		String path = null;
		if (value instanceof File file) {
			path = file.getPath();
		} else if (value instanceof Video video) {
			path = video.getSourcePath();
		} else if (value instanceof Audio audio) {
			path = audio.getSourcePath();
		} else if (value instanceof String text) {
			String trimmed = text.strip();
			if (!trimmed.isEmpty() && trimmed.length() < 1024 && trimmed.indexOf('\n') < 0) {
				path = trimmed.startsWith("file:") ? safeUriPath(trimmed) : trimmed;
			}
		}
		if (path == null) {
			return null;
		}
		File file = new File(path);
		return file.isAbsolute() && file.isFile() ? file : null;
	}

	private static String safeUriPath(String uri) {
		try {
			return Path.of(java.net.URI.create(uri)).toString();
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static boolean isMediaList(Object value) {
		List<?> items = items(value);
		if (items == null || items.isEmpty()) {
			return false;
		}
		for (Object item : items) {
			if (!(item instanceof BufferedImage || item instanceof Video || item instanceof Audio
					|| sourceFile(item) != null)) {
				return false;
			}
		}
		return true;
	}

	private static List<?> items(Object value) {
		if (value instanceof JSONArray array) {
			return array.toList();
		}
		if (value instanceof Collection<?> collection) {
			return new ArrayList<>(collection);
		}
		if (value instanceof Object[] array) {
			return List.of(array);
		}
		return null;
	}

	private static String text(Object value) {
		if (value instanceof JSONObject json) {
			return json.toString(2);
		}
		if (value instanceof JSONArray json) {
			return json.toString(2);
		}
		if (value instanceof Collection<?> || value instanceof Map<?, ?>) {
			try {
				return value instanceof Map<?, ?> map ? new JSONObject(map).toString(2)
						: new JSONArray((Collection<?>) value).toString(2);
			} catch (RuntimeException e) {
				return String.valueOf(value);
			}
		}
		return String.valueOf(value);
	}

	private static String extension(Path path) {
		String name = path.getFileName() == null ? "" : path.getFileName().toString();
		int dot = name.lastIndexOf('.');
		return dot > 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
	}

	/** A short description of a value, for listings. */
	static String describe(Object value) {
		if (value == null) {
			return "no value";
		}
		if (value instanceof BufferedImage image) {
			return "image " + image.getWidth() + "x" + image.getHeight();
		}
		if (value instanceof Video video) {
			return "video " + video.getWidth() + "x" + video.getHeight() + ", " + video.getFrameCount() + " frames";
		}
		if (value instanceof Audio) {
			return "audio";
		}
		File file = sourceFile(value);
		if (file != null) {
			return "file " + file;
		}
		List<?> items = items(value);
		if (items != null) {
			return "list of " + items.size();
		}
		if (value instanceof JSONObject json) {
			return "JSON object with " + json.length() + " keys";
		}
		String text = String.valueOf(value);
		String oneLine = text.replaceAll("\\s+", " ").trim();
		return "text (" + text.length() + " chars): " + (oneLine.length() > 80 ? oneLine.substring(0, 80) + "…"
				: oneLine);
	}

	/** True when {@code text} is a whole reference. */
	static boolean isReference(String text) {
		Matcher matcher = REFERENCE.matcher(text == null ? "" : text.trim());
		return matcher.matches();
	}
}
