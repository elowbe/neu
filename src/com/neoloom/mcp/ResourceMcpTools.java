package com.neoloom.mcp;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpServer.CallContext;
import com.neoloom.mcp.McpServer.Tool;
import com.neoloom.mcp.McpServer.ToolResult;

/**
 * File and web tools for the agent, so it can look at the user's
 * files and the web while building a graph, plus curl for testing HTTP
 * servers and APIs. Served by Neu's MCP server so the
 * Claude, Codex and Ollama backends all get the same tools.
 * <p>
 * Relative paths resolve against the project root (graphs in a Neu project), the open graph's folder, or the user's home
 * when the graph has not been saved.
 */
public final class ResourceMcpTools {

	private static final int DEFAULT_READ_LINES = 2000;
	private static final int RESOURCE_READ_LINES = 120;
	private static final int MAX_LINE_CHARS = 2000;
	private static final long MAX_READ_BYTES = 10L * 1024 * 1024;
	private static final long MAX_PDF_BYTES = 100L * 1024 * 1024;
	private static final int DEFAULT_VIDEO_FRAMES = 6;
	private static final int MAX_VIDEO_FRAMES = 16;
	private static final int VIDEO_FRAME_SIDE = 768;
	static final Set<String> VIDEO_EXTENSIONS = Set.of("mp4", "m4v", "mov", "mkv", "webm", "avi", "mpg", "mpeg");
	private static final int MAX_LIST_ENTRIES = 500;
	private static final int MAX_SEARCH_MATCHES = 200;
	private static final int DEFAULT_FETCH_CHARS = 20_000;
	private static final int MAX_FETCH_CHARS = 200_000;
	private static final long MAX_FETCH_BYTES = 5L * 1024 * 1024;
	/** Longest side of an image handed to the model; larger ones are scaled down. */
	static final int MAX_IMAGE_SIDE = 1568;
	/** Images larger than this are re-encoded, and ones that cannot be decoded are refused. */
	private static final long MAX_IMAGE_BYTES = 3L * 1024 * 1024;
	private static final long MAX_IMAGE_FILE_BYTES = 50L * 1024 * 1024;
	private static final Map<String, String> IMAGE_TYPES = Map.of("png", "image/png", "jpg", "image/jpeg", "jpeg",
			"image/jpeg", "gif", "image/gif", "webp", "image/webp", "bmp", "image/bmp");
	private static final int DEFAULT_CURL_TIMEOUT_SECONDS = 30;
	private static final int MAX_CURL_TIMEOUT_SECONDS = 300;
	private static final int MAX_CURL_STDERR_CHARS = 20_000;
	/** Long curl options that write local files (a config file can set any of them). */
	private static final Set<String> CURL_FILE_WRITING = Set.of("--output", "--remote-name", "--remote-name-all",
			"--output-dir", "--create-dirs", "--dump-header", "--cookie-jar", "--trace", "--trace-ascii",
			"--libcurl", "--etag-save", "--hsts", "--alt-svc", "--stderr", "--remote-header-name", "--config");
	/** Short curl options that take a value: the rest of a combined flag like -sSHfoo is that value. */
	private static final String CURL_SHORT_WITH_VALUE = "AbcCdDeEFHKmoPQrTuUwxXYyz";
	private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(30);
	private static final String USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
			+ "(KHTML, like Gecko) Chrome/124.0 Safari/537.36";
	/** Folders that are never worth walking into when searching. */
	private static final Set<String> SKIPPED_DIRS = Set.of(".git", "node_modules", ".svn", ".hg", "__pycache__",
			".gradle", ".idea", "target", "build", ".Trash");

	private final Function<String, Path> baseDir;
	private final Predicate<String> fullVideo;
	private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(HTTP_TIMEOUT).build();

	/**
	 * @param baseDir maps a run's bearer token to the folder its relative paths
	 *                resolve against; null or a null result means the user's home
	 */
	public ResourceMcpTools(Function<String, Path> baseDir) {
		this(baseDir, token -> false);
	}

	ResourceMcpTools(Function<String, Path> baseDir, Predicate<String> fullVideo) {
		this.baseDir = baseDir;
		this.fullVideo = fullVideo;
	}

	public void registerAll(McpServer server) {
		server.addTool(new Tool("read_file", "Read file",
				"Reads a text file (or the text of a PDF) from the user's computer and returns it with line numbers. Use offset and "
						+ "limit to page through large files. Relative paths resolve against "
						+ "the open graph's folder, or the project root in a Neu project (so res/logo.png works), or the home "
						+ "folder if the graph is unsaved; '~' is the home folder.",
				schema(new JSONObject().put("path", prop("string", "File path, absolute or relative."))
						.put("offset", prop("integer", "1-based line to start at (default 1)."))
						.put("limit", prop("integer", "Maximum lines to return (default " + RESOURCE_READ_LINES
								+ " for res/ files, otherwise " + DEFAULT_READ_LINES + ").")),
						"path"),
				readOnly(false), this::readFile));

		server.addTool(new Tool("view_image", "View image",
				"Shows you an image file from the user's computer (PNG, JPEG, GIF, WebP or BMP), or frames sampled "
						+ "evenly from a video (MP4, MOV, MKV, WebM, AVI, MPEG). Use it to look at images and videos "
						+ "the user attaches to their message, or at images a graph produced. Large "
						+ "images are scaled down to at most " + MAX_IMAGE_SIDE + " pixels on the longest side.",
				schema(new JSONObject().put("path", prop("string", "Image or video path, absolute or relative."))
						.put("frames", prop("integer", "For a video: how many frames to sample (default "
								+ DEFAULT_VIDEO_FRAMES + ", at most " + MAX_VIDEO_FRAMES + ").")), "path"),
				readOnly(false), this::viewImage));

		server.addTool(new Tool("list_directory", "List directory",
				"Lists the files and folders in a directory, with sizes. Folders end in '/'.",
				schema(new JSONObject().put("path",
						prop("string", "Directory path (default: the project root in a Neu project, else the open graph's folder or the home folder)."))),
				readOnly(false), this::listDirectory));

		server.addTool(new Tool("find_files", "Find files",
				"Finds files whose path matches a glob pattern, e.g. '**/*.png' or '*.json', searching below a "
						+ "directory. Skips .git, node_modules and build folders.",
				schema(new JSONObject().put("pattern", prop("string", "Glob pattern matched against relative paths."))
						.put("path", prop("string", "Directory to search (default: graph folder or home folder)."))
						.put("limit", prop("integer", "Maximum results (default 100).")), "pattern"),
				readOnly(false), this::findFiles));

		server.addTool(new Tool("search_files", "Search file contents",
				"Searches text files below a directory for a regular expression and returns matching lines as "
						+ "'path:line: text'.",
				schema(new JSONObject().put("regex", prop("string", "Java regular expression to search for."))
						.put("path", prop("string", "Directory or file to search (default: graph folder or home)."))
						.put("glob", prop("string", "Only search files matching this glob, e.g. '*.txt'."))
						.put("ignore_case", prop("boolean", "Match case-insensitively (default false)."))
						.put("limit", prop("integer", "Maximum matching lines (default 100).")), "regex"),
				readOnly(false), this::searchFiles));

		server.addTool(new Tool("web_fetch", "Fetch web page",
				"Downloads a URL (http or https) and returns its readable text. HTML is converted to text with "
						+ "links kept as [text](url); JSON and plain text are returned as-is. Use it to read API docs "
						+ "or check what an endpoint returns before building nodes around it.",
				schema(new JSONObject().put("url", prop("string", "The http(s) URL to fetch."))
						.put("max_chars", prop("integer", "Maximum characters to return (default "
								+ DEFAULT_FETCH_CHARS + ", max " + MAX_FETCH_CHARS + ")."))
						.put("offset", prop("integer", "Character offset to start at, for reading long pages in parts.")),
						"url"),
				readOnly(true), this::webFetch));

		server.addTool(new Tool("curl", "Run curl",
				"Runs curl with the given arguments to test an HTTP server or API: any method, headers, body, "
						+ "auth or cookies, e.g. [\"-i\", \"-X\", \"POST\", \"-H\", \"Content-Type: application/json\", "
						+ "\"-d\", \"{\\\"a\\\":1}\", \"http://localhost:8080/api\"]. Use it to check a graph's "
						+ "HttpServer while it runs with run_graph keep_running, or to try a request before building "
						+ "nodes around it. Arguments go straight to curl, with no shell, so do not quote them or use "
						+ "pipes. Add -i to see the status and headers, or -v for the whole exchange. Returns the exit "
						+ "code, stdout and stderr. Options that write local files (-o, -O, -D <file>, -c, --trace, "
						+ "...) are refused. Requests can change data on the server, so only send writes the user's "
						+ "task calls for.",
				schema(new JSONObject()
						.put("args", new JSONObject().put("type", "array").put("items", new JSONObject().put("type", "string"))
								.put("description", "curl's arguments, one per item, without the leading 'curl'."))
						.put("timeout_seconds", prop("integer", "Stop curl after this many seconds (default "
								+ DEFAULT_CURL_TIMEOUT_SECONDS + ", max " + MAX_CURL_TIMEOUT_SECONDS + ")."))
						.put("max_chars", prop("integer", "Longest stdout to return (default " + DEFAULT_FETCH_CHARS
								+ ", max " + MAX_FETCH_CHARS + ").")),
						"args"),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", false).put("idempotentHint", false)
						.put("openWorldHint", true),
				this::curl));

		server.addTool(new Tool("web_search", "Search the web",
				"Searches the web and returns the top results as title, URL and snippet. Follow up with web_fetch "
						+ "to read a result.",
				schema(new JSONObject().put("query", prop("string", "Search query."))
						.put("limit", prop("integer", "Maximum results (default 8, max 20).")), "query"),
				readOnly(true), this::webSearch));
	}

	// ------------------------------------------------------------------
	// Files
	// ------------------------------------------------------------------

	/** The resolver must return null outside a live project session. Never fall back to baseDir. */
	void registerProjectWriter(McpServer server, Function<String, Path> resources, Function<String, NeuGraph> graphs) {
		server.addTool(new Tool("resource_map", "Inspect project resource structure",
				"Compact listing of one project file or subtree, Groovy methods, JSON keys and literal Res.* file "
						+ "references. Reports missing dependencies without loading whole sources into chat or executing code.",
				schema(new JSONObject().put("path", prop("string", "Project file or directory under res/ (default res/)."))
						.put("offset", prop("integer", "1-based first file to show (default 1)."))),
				readOnly(false), (args, context) -> ResourceMap.inspect(resources.apply(context.token()), args),
				context -> resources.apply(context.token()) != null));
		server.addTool(new Tool("write_resource", "Write project resource",
				"Create a project file under res/ including parent folders. Use for scripts, web files and assets. "
						+ "Supply exactly one of content, source, from_terminal, canvas_example or base64. Inspect before replacing. "
						+ "Writes persist independently of graph undo. Use the returned path in graph file inputs.",
				schema(new JSONObject().put("path", prop("string", "Project path such as res/web/index.html."))
						.put("content", prop("string", "Complete UTF-8 file text."))
						.put("canvas_example", prop("string", "Create a .groovy entry with pipelined GPU readback enabled and a sibling folder of model, shader and logic files. Customize with "
								+ "patch_resource. Inspect via magichand_reference or read_file.").put("enum", CanvasExamples.names()))
						.put("from_terminal", schema(new JSONObject()
								.put("node_id", prop("integer", "Open graph node ID from get_graph."))
								.put("terminal", prop("string", "Exact input or output label, e.g. script.")),
								"node_id", "terminal").put("description", "Save full text or a PNG image directly from "
										+ "the graph, without retyping, truncation or resizing. Leaves the graph unchanged."))
						.put("source", prop("string", "Local file to copy byte for byte, e.g. an attached image or video."))
						.put("base64", prop("string", "Raw base64 for generated binary data."))
						.put("append", prop("boolean", "Append content to an existing text file (default false)."))
						.put("overwrite", prop("boolean", "Replace an existing file (default false).")), "path"),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", true).put("openWorldHint", false),
				(args, context) -> writeResource(args, context, resources, graphs),
				context -> resources.apply(context.token()) != null));
		JSONObject edit = schema(new JSONObject()
				.put("find", prop("string", "Exact nonempty text occurring once, including any needed context."))
				.put("replace", prop("string", "Replacement text. Use an empty string to delete the match."))
				.put("before", prop("string", "Text to insert immediately before the match."))
				.put("after", prop("string", "Text to insert immediately after the match.")), "find");
		server.addTool(new Tool("patch_resource", "Patch project resource",
				"Prefer this for changes to existing UTF-8 text files under res/. Read the relevant text first. "
						+ "Supply ordered edits, each with find and exactly one of replace, before or after. "
						+ "Matches are literal, without read_file line numbers. Include newlines for inserted lines. "
						+ "All edits must match uniquely or nothing is saved. Independent of graph undo.",
				schema(new JSONObject().put("path", prop("string", "Project path such as res/web/style.css."))
						.put("edits", prop("array", "Changes applied in sequence to the same file.")
								.put("items", edit).put("minItems", 1).put("maxItems", 100)), "path", "edits"),
				new JSONObject().put("readOnlyHint", false).put("destructiveHint", true).put("openWorldHint", false),
				(args, context) -> patchResource(args, context, resources),
				context -> resources.apply(context.token()) != null));
	}

	static Path resourceTarget(Path root, String path, boolean createParents) throws IOException {
		if (!path.startsWith("res/") || path.contains("\\") || path.contains("\n") || path.contains("\r")) {
			throw new IOException("Use a project-relative destination like res/web/index.html.");
		}
		String[] parts = path.substring(4).split("/", -1);
		for (String part : parts) {
			if (part.isBlank() || part.equals(".") || part.equals("..") || part.contains(":")) {
				throw new IOException("Invalid resource path: " + path);
			}
		}
		// Check each component before creating children, including res/ itself.
		Path dir = root;
		for (int i = 0; i < parts.length; i++) {
			if (createParents && Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) {
				Files.createDirectory(dir);
			}
			if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
				throw new IOException("Expected a real resource directory: " + dir);
			}
			if (i < parts.length - 1) {
				dir = dir.resolve(parts[i]);
			}
		}
		return dir.resolve(parts[parts.length - 1]);
	}

	private ToolResult patchResource(JSONObject args, CallContext context, Function<String, Path> resources)
			throws IOException {
		Path root = resources.apply(context.token());
		if (root == null) {
			return ToolResult.error("patch_resource requires an active Neu project.");
		}
		String path = args.getString("path");
		Path target = resourceTarget(root, path, false);
		if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
			return ToolResult.error("Expected an existing regular resource file, not a link: " + path);
		}
		JSONArray edits = args.getJSONArray("edits");
		if (edits.isEmpty() || edits.length() > 100 || Files.size(target) > MAX_READ_BYTES) {
			return ToolResult.error("Provide 1–100 edits to a text file of at most " + humanSize(MAX_READ_BYTES) + ".");
		}
		String original;
		try {
			original = Files.readString(target);
		} catch (MalformedInputException e) {
			return ToolResult.error("Resource is not UTF-8 text: " + path);
		}
		if (original.indexOf(0) >= 0) {
			return ToolResult.error("Cannot patch binary data: " + path);
		}
		String text = original;
		for (int i = 0; i < edits.length(); i++) {
			JSONObject edit = edits.optJSONObject(i);
			String prefix = "Edit " + (i + 1) + ": ";
			if (edit == null || edit.length() != 2 || !(edit.opt("find") instanceof String find) || find.isEmpty()
					|| !(edit.has("replace") || edit.has("before") || edit.has("after"))) {
				return ToolResult.error(prefix + "provide nonempty find and exactly one of replace, before or after.");
			}
			String action = edit.has("replace") ? "replace" : edit.has("before") ? "before" : "after";
			if (!(edit.opt(action) instanceof String value) || value.indexOf(0) >= 0) {
				return ToolResult.error(prefix + action + " must be text.");
			}
			int start = text.indexOf(find);
			if (start < 0) {
				return ToolResult.error(prefix + "no match. Read the current file and retry. Nothing saved.");
			}
			if (text.indexOf(find, start + 1) >= 0) {
				return ToolResult.error(prefix + "multiple matches. Include more surrounding text. Nothing saved.");
			}
			int end = start + find.length();
			if (action.equals("before")) {
				end = start;
			} else if (action.equals("after")) {
				start = end;
			}
			text = text.substring(0, start) + value + text.substring(end);
		}
		if (text.equals(original)) {
			return ToolResult.ok("No changes to " + path + ".");
		}
		Path temp = Files.createTempFile(target.getParent(), ".neu-", ".tmp");
		try {
			Files.writeString(temp, text);
			if (Files.getFileAttributeView(target, PosixFileAttributeView.class) != null) {
				Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target, LinkOption.NOFOLLOW_LINKS));
			}
			if (!root.equals(resources.apply(context.token())) || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
					|| !original.equals(Files.readString(target))) {
				return ToolResult.error("Project or resource changed during patch. Read it again. Nothing saved.");
			}
			Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			return ToolResult.ok("Patched " + path + " (" + edits.length() + (edits.length() == 1 ? " edit)." : " edits).")
					+ ResourceMap.advice(target));
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	private ToolResult writeResource(JSONObject args, CallContext context, Function<String, Path> resources,
			Function<String, NeuGraph> graphs)
			throws IOException {
		Path root = resources.apply(context.token());
		if (root == null) {
			return ToolResult.error("write_resource requires an active Neu project.");
		}
		String path = args.getString("path");
		if (Stream.of("content", "source", "base64", "from_terminal", "canvas_example").filter(args::has).count() != 1) {
			return ToolResult.error("Provide exactly one of content, source, from_terminal, canvas_example or base64.");
		}
		Path source = args.has("source") ? resolve(args.getString("source"), context) : null;
		if (source != null && !Files.isRegularFile(source)) {
			return ToolResult.error("No such source file: " + source);
		}

		Path target = resourceTarget(root, path, true);
		Path dir = target.getParent();
		boolean replace = args.optBoolean("overwrite", false);
		boolean append = args.optBoolean("append", false);
		if (append && (replace || !args.has("content"))) {
			return ToolResult.error("Use append only with content and without overwrite.");
		}
		if (args.has("canvas_example")) {
			return installCanvas(args.getString("canvas_example"), root, path, target, resources, context);
		}
		if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
			if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
				return ToolResult.error("Cannot replace a directory or link: " + path);
			}
			if (!replace && !append) {
				return ToolResult.error(path + " already exists. Inspect it first and use overwrite=true to replace.");
			}
		}

		// Stage beside the target so a failed copy cannot truncate an existing asset.
		Path temp = Files.createTempFile(dir, ".neu-", ".tmp");
		try {
			if (append) {
				if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
					return ToolResult.error("Create the file before appending: " + path);
				}
				Files.copy(target, temp, StandardCopyOption.REPLACE_EXISTING);
				Files.writeString(temp, args.getString("content"), StandardOpenOption.APPEND);
			} else if (source != null) {
				Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
			} else if (args.has("from_terminal")) {
				JSONObject ref = args.getJSONObject("from_terminal");
				NeuGraph graph = graphs.apply(context.token());
				var node = graph == null ? null : graph.graph.findNode(ref.getInt("node_id"));
				var terminal = node == null ? null : node.getAttribute(ref.getString("terminal"));
				Object value = terminal == null ? null : terminal.getValue();
				if (value instanceof String text) {
					Files.writeString(temp, text);
				} else if (value instanceof BufferedImage image && path.toLowerCase(Locale.ROOT).endsWith(".png")) {
					if (!ImageIO.write(image, "png", temp.toFile())) {
						return ToolResult.error("Could not encode the terminal image as PNG.");
					}
				} else {
					return ToolResult.error("Check node_id and terminal with get_terminal_value. Expected text or "
							+ "an image with a .png destination. Run the graph first for outputs.");
				}
			} else if (args.has("base64")) {
				Files.write(temp, Base64.getDecoder().decode(args.getString("base64")));
			} else {
				Files.writeString(temp, args.getString("content"));
			}
			long size = Files.size(temp);
			if (!root.equals(resources.apply(context.token()))) {
				return ToolResult.error("Project session changed. Resource write cancelled.");
			}
			if (replace || append) {
				Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
			} else {
				Files.move(temp, target);
			}
			return ToolResult.ok("Wrote " + path + " (" + size + " bytes)." + ResourceMap.advice(target));
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	/** Stage the whole set before publishing it. Never merge into a user's existing asset folder. */
	private static ToolResult installCanvas(String name, Path root, String path, Path entry,
			Function<String, Path> resources, CallContext context) throws IOException {
		if (!path.endsWith(".groovy") || entry.getFileName().toString().equals(".groovy")) {
			return ToolResult.error("Choose a .groovy entry, e.g. res/canvas/scene.groovy.");
		}
		String folder = path.substring(0, path.length() - ".groovy".length());
		Path assets = resourceTarget(root, folder, false);
		if (Files.exists(assets, LinkOption.NOFOLLOW_LINKS) || Files.exists(entry, LinkOption.NOFOLLOW_LINKS)) {
			return ToolResult.error("Canvas starters need a new entry and asset folder. Inspect " + path + " and "
					+ folder + " with resource_map and patch existing files, or choose a fresh name.");
		}
		Map<String, String> files = CanvasExamples.projectFiles(name, folder);
		Path stage = Files.createTempDirectory(entry.getParent(), ".neu-canvas-");
		try {
			Path parts = Files.createDirectory(stage.resolve("assets"));
			Path script = stage.resolve("main.groovy");
			Files.writeString(script, files.remove("main.groovy"), StandardOpenOption.CREATE_NEW);
			for (var file : files.entrySet()) {
				Path target = parts.resolve(file.getKey()).normalize();
				if (!target.startsWith(parts)) throw new IOException("Invalid bundled resource path");
				Files.createDirectories(target.getParent());
				Files.writeString(target, file.getValue(), StandardOpenOption.CREATE_NEW);
			}
			if (!root.equals(resources.apply(context.token())) || !entry.equals(resourceTarget(root, path, false))) {
				return ToolResult.error("Project session changed. Canvas creation cancelled.");
			}
			// Publish the entry last so it can never refer to a partially installed folder.
			Files.move(parts, assets);
			try {
				Files.move(script, entry);
			} catch (IOException failure) {
				Files.move(assets, parts);
				throw failure;
			}
		} finally {
			try (Stream<Path> walk = Files.walk(stage)) {
				for (Path part : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(part);
			}
		}
		return ToolResult.ok("Created " + path + " and " + folder + "/ containing " + String.join(", ", files.keySet())
				+ ". Wire ReadFile output for the entry to UiCanvas script. Use resource_map and patch_resource "
				+ "to customize one part at a time. Rerun after edits.");
	}

	private ToolResult readFile(JSONObject arguments, CallContext context) throws IOException {
		Path file = resolve(arguments.getString("path"), context);
		if (Files.isDirectory(file)) {
			return ToolResult.error(file + " is a directory; use list_directory.");
		}
		if (!Files.isRegularFile(file)) {
			return ToolResult.error("No such file: " + file);
		}
		long size = Files.size(file);
		boolean pdf = isPdf(file);
		long maxBytes = pdf ? MAX_PDF_BYTES : MAX_READ_BYTES;
		if (size > maxBytes) {
			return ToolResult.error(file + " is " + humanSize(size) + "; read_file handles up to "
					+ humanSize(maxBytes) + (pdf ? " for PDFs." : ". Use search_files to find the relevant lines."));
		}
		String text;
		if (pdf) {
			try {
				text = pdfText(file);
			} catch (IOException | RuntimeException | LinkageError e) {
				return ToolResult.error("Could not read the text of " + file + ": " + e.getMessage());
			}
			if (text.isBlank()) {
				return ToolResult.error(file + " is a PDF with no text layer (probably scanned pages).");
			}
		} else {
			text = readText(file);
		}
		if (text == null) {
			String hint = imageType(file) != null ? " Use view_image to look at it." : "";
			return ToolResult.error(file + " looks like a binary file (" + humanSize(size) + ", "
					+ probeType(file) + "), not text." + hint);
		}
		String[] lines = text.split("\r?\n", -1);
		int total = text.endsWith("\n") ? lines.length - 1 : lines.length;
		int offset = Math.max(1, arguments.optInt("offset", 1));
		int defaultLines = file.startsWith(resolve("res", context)) ? RESOURCE_READ_LINES : DEFAULT_READ_LINES;
		int limit = clamp(arguments.optInt("limit", defaultLines), 1, 20_000);
		if (total == 0) {
			return ToolResult.ok(file + " is empty.");
		}
		if (offset > total) {
			return ToolResult.error(file + " has only " + total + " lines.");
		}
		int end = Math.min(total, offset - 1 + limit);
		StringBuilder out = new StringBuilder();
		out.append(file).append(pdf ? " (text of the PDF, lines " : " (lines ").append(offset).append('-').append(end).append(" of ").append(total)
				.append("):\n");
		int width = String.valueOf(end).length();
		for (int i = offset - 1; i < end; i++) {
			String line = lines[i];
			if (line.length() > MAX_LINE_CHARS) {
				line = line.substring(0, MAX_LINE_CHARS) + "… [line truncated]";
			}
			out.append(String.format(Locale.ROOT, "%" + width + "d\t", i + 1)).append(line).append('\n');
		}
		if (end < total) {
			out.append("... ").append(total - end).append(" more lines; call again with offset ").append(end + 1)
					.append('.');
		}
		return ToolResult.ok(out.toString());
	}

	private ToolResult viewImage(JSONObject arguments, CallContext context) throws IOException {
		Path file = resolve(arguments.getString("path"), context);
		if (!Files.isRegularFile(file)) {
			return ToolResult.error("No such file: " + file);
		}
		if (isVideo(file)) {
			if (fullVideo.test(context.token())) {
				return ToolResult.error("Use Codex Video Understanding get_metadata on the original video " + file
						+ " and pass its source_ref to video_view. Frame sampling is disabled for this model.");
			}
			return viewVideo(file, arguments.optInt("frames", DEFAULT_VIDEO_FRAMES));
		}
		String mimeType = imageType(file);
		if (mimeType == null) {
			return ToolResult.error(file + " is not a PNG, JPEG, GIF, WebP or BMP image, or a video.");
		}
		long size = Files.size(file);
		if (size > MAX_IMAGE_FILE_BYTES) {
			return ToolResult.error(file + " is " + humanSize(size) + "; view_image handles up to "
					+ humanSize(MAX_IMAGE_FILE_BYTES) + ".");
		}
		byte[] raw = Files.readAllBytes(file);
		BufferedImage image = ImageIO.read(new ByteArrayInputStream(raw));
		if (image == null) {
			// ImageIO has no WebP reader; small files go through as they are.
			return raw.length <= MAX_IMAGE_BYTES && !"image/bmp".equals(mimeType)
					? ToolResult.image(file + " (" + humanSize(size) + ")", raw, mimeType)
					: ToolResult.error("Could not decode " + file + ".");
		}
		String description = file + " (" + image.getWidth() + "x" + image.getHeight() + ")";
		int longest = Math.max(image.getWidth(), image.getHeight());
		if (longest <= MAX_IMAGE_SIDE && raw.length <= MAX_IMAGE_BYTES && !"image/bmp".equals(mimeType)) {
			return ToolResult.image(description, raw, mimeType);
		}
		BufferedImage scaled = scaleToFit(image, MAX_IMAGE_SIDE);
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		ImageIO.write(scaled, "png", png);
		if (scaled != image) {
			description += ", shown at " + scaled.getWidth() + "x" + scaled.getHeight();
		}
		return ToolResult.image(description, png.toByteArray(), "image/png");
	}

	/** Frames spread evenly over {@code file}, each labelled with its time, for the model to watch. */
	private ToolResult viewVideo(Path file, int requested) {
		int count = clamp(requested, 1, MAX_VIDEO_FRAMES);
		String path = file.toAbsolutePath().toString();
		double duration;
		try {
			duration = com.jinteractive.media.FFmpegUtil.getVideoDuration(path);
		} catch (IOException | RuntimeException e) {
			return ToolResult.error("Could not read " + file + " as a video: " + e.getMessage());
		}
		List<McpServer.ToolResult.Image> frames = new ArrayList<>();
		StringBuilder text = new StringBuilder();
		text.append(file).append(" (video, ").append(String.format(Locale.ROOT, "%.1f", duration))
				.append(" s). Frames at:");
		for (int i = 0; i < count; i++) {
			// Centred in equal slices, so neither the first black frame nor the very end is picked.
			double at = duration > 0 ? duration * (i + 0.5) / count : 0;
			try {
				BufferedImage frame = com.jinteractive.media.FFmpegUtil.getFrameAtTime(path, at);
				if (frame == null) {
					continue;
				}
				frames.add(McpServer.ToolResult.Image.of(jpeg(scaleToFit(frame, VIDEO_FRAME_SIDE)), "image/jpeg"));
				text.append(String.format(Locale.ROOT, " %.1fs", at));
			} catch (IOException | RuntimeException e) {
				// Skip a frame that will not decode; the others still help.
			}
			if (duration <= 0) {
				break;
			}
		}
		if (frames.isEmpty()) {
			return ToolResult.error("Could not decode any frames of " + file + ".");
		}
		text.append(". Ask for more frames (up to ").append(MAX_VIDEO_FRAMES).append(") to see more of it.");
		return ToolResult.images(text.toString(), frames, false);
	}

	private static byte[] jpeg(BufferedImage image) throws IOException {
		BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D g = rgb.createGraphics();
		g.drawImage(image, 0, 0, null);
		g.dispose();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		if (!ImageIO.write(rgb, "jpg", out)) {
			throw new IOException("no JPEG writer");
		}
		return out.toByteArray();
	}

	/** The text of every page of a PDF, pages separated by form feeds in the stripper's output. */
	private static String pdfText(Path file) throws IOException {
		try (org.apache.pdfbox.pdmodel.PDDocument document = org.apache.pdfbox.pdmodel.PDDocument
				.load(file.toFile())) {
			return new org.apache.pdfbox.text.PDFTextStripper().getText(document);
		}
	}

	static boolean isPdf(Path file) {
		return "pdf".equals(extension(file));
	}

	static boolean isVideo(Path file) {
		return VIDEO_EXTENSIONS.contains(extension(file));
	}

	private static String extension(Path file) {
		String name = file.getFileName() == null ? "" : file.getFileName().toString();
		int dot = name.lastIndexOf('.');
		return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	/** The MIME type for an image file's extension, or null if it is not one view_image reads. */
	static String imageType(Path file) {
		String name = file.getFileName() == null ? "" : file.getFileName().toString();
		int dot = name.lastIndexOf('.');
		return dot < 0 ? null : IMAGE_TYPES.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
	}

	/** {@code image} scaled so its longest side is at most {@code maxSide}, or itself if it already fits. */
	static BufferedImage scaleToFit(BufferedImage image, int maxSide) {
		int longest = Math.max(image.getWidth(), image.getHeight());
		if (longest <= maxSide) {
			return image;
		}
		double factor = maxSide / (double) longest;
		int w = Math.max(1, (int) Math.round(image.getWidth() * factor));
		int h = Math.max(1, (int) Math.round(image.getHeight() * factor));
		BufferedImage scaled = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = scaled.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(image, 0, 0, w, h, null);
		g.dispose();
		return scaled;
	}

	private ToolResult listDirectory(JSONObject arguments, CallContext context) throws IOException {
		Path dir = resolve(arguments.optString("path", ""), context);
		if (!Files.isDirectory(dir)) {
			return ToolResult.error("Not a directory: " + dir);
		}
		List<Path> entries;
		try (Stream<Path> stream = Files.list(dir)) {
			entries = stream.sorted((a, b) -> {
				boolean aDir = Files.isDirectory(a);
				boolean bDir = Files.isDirectory(b);
				if (aDir != bDir) {
					return aDir ? -1 : 1;
				}
				return a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
			}).toList();
		}
		StringBuilder out = new StringBuilder().append(dir).append(" (").append(entries.size())
				.append(entries.size() == 1 ? " entry" : " entries").append("):\n");
		for (int i = 0; i < entries.size() && i < MAX_LIST_ENTRIES; i++) {
			Path entry = entries.get(i);
			out.append("  ").append(entry.getFileName());
			if (Files.isDirectory(entry)) {
				out.append('/');
			} else {
				try {
					out.append("  (").append(humanSize(Files.size(entry))).append(')');
				} catch (IOException ignored) {
					// Unreadable; list it anyway.
				}
			}
			out.append('\n');
		}
		if (entries.size() > MAX_LIST_ENTRIES) {
			out.append("  ... ").append(entries.size() - MAX_LIST_ENTRIES).append(" more");
		}
		return ToolResult.ok(out.toString());
	}

	private ToolResult findFiles(JSONObject arguments, CallContext context) throws IOException {
		Path root = resolve(arguments.optString("path", ""), context);
		if (!Files.isDirectory(root)) {
			return ToolResult.error("Not a directory: " + root);
		}
		PathMatcher matcher = globMatcher(arguments.getString("pattern"));
		int limit = clamp(arguments.optInt("limit", 100), 1, 1000);
		List<String> found = new ArrayList<>();
		walk(root, (file, relative) -> {
			if (matcher.matches(relative) || matcher.matches(file.getFileName())) {
				found.add(file.toString());
			}
			return found.size() < limit;
		});
		if (found.isEmpty()) {
			return ToolResult.ok("No files under " + root + " match '" + arguments.getString("pattern") + "'.");
		}
		return ToolResult.ok(found.size() + (found.size() == limit ? "+" : "") + " file(s):\n"
				+ String.join("\n", found));
	}

	private ToolResult searchFiles(JSONObject arguments, CallContext context) throws IOException {
		Path root = resolve(arguments.optString("path", ""), context);
		Pattern pattern;
		try {
			pattern = Pattern.compile(arguments.getString("regex"),
					arguments.optBoolean("ignore_case", false) ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0);
		} catch (PatternSyntaxException e) {
			return ToolResult.error("Invalid regex: " + e.getDescription());
		}
		String glob = arguments.optString("glob", "").trim();
		PathMatcher matcher = glob.isEmpty() ? null : globMatcher(glob);
		int limit = clamp(arguments.optInt("limit", 100), 1, MAX_SEARCH_MATCHES);
		List<String> matches = new ArrayList<>();
		FileVisitor search = (file, relative) -> {
			if (matcher != null && !matcher.matches(relative) && !matcher.matches(file.getFileName())) {
				return true;
			}
			try {
				if (Files.size(file) > MAX_READ_BYTES) {
					return true;
				}
				String text = readText(file);
				if (text == null) {
					return true;
				}
				String[] lines = text.split("\r?\n");
				for (int i = 0; i < lines.length && matches.size() < limit; i++) {
					if (pattern.matcher(lines[i]).find()) {
						String line = lines[i].strip();
						matches.add(file + ":" + (i + 1) + ": "
								+ (line.length() > 300 ? line.substring(0, 300) + "…" : line));
					}
				}
			} catch (IOException ignored) {
				// Unreadable file; skip it.
			}
			return matches.size() < limit;
		};
		if (Files.isRegularFile(root)) {
			search.visit(root, root.getFileName());
		} else if (Files.isDirectory(root)) {
			walk(root, search);
		} else {
			return ToolResult.error("No such file or directory: " + root);
		}
		if (matches.isEmpty()) {
			return ToolResult.ok("No matches for /" + pattern.pattern() + "/ under " + root + ".");
		}
		return ToolResult.ok(matches.size() + (matches.size() == limit ? "+" : "") + " match(es):\n"
				+ String.join("\n", matches));
	}

	// ------------------------------------------------------------------
	// Web
	// ------------------------------------------------------------------

	private ToolResult webFetch(JSONObject arguments, CallContext context) throws Exception {
		URI uri;
		try {
			uri = URI.create(arguments.getString("url").trim());
		} catch (IllegalArgumentException e) {
			return ToolResult.error("Invalid URL: " + e.getMessage());
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (!scheme.equals("http") && !scheme.equals("https")) {
			return ToolResult.error("Only http and https URLs can be fetched; use read_file for local files.");
		}
		HttpResponse<InputStream> response = http.send(request(uri).build(), HttpResponse.BodyHandlers.ofInputStream());
		byte[] body;
		try (InputStream in = response.body()) {
			body = in.readNBytes((int) MAX_FETCH_BYTES);
		}
		String contentType = response.headers().firstValue("content-type").orElse("").toLowerCase(Locale.ROOT);
		Charset charset = charsetOf(contentType);
		String raw = new String(body, charset);

		String text;
		if (contentType.contains("html") || (contentType.isEmpty() && raw.stripLeading().startsWith("<"))) {
			text = htmlToText(Jsoup.parse(raw, response.uri().toString()));
		} else if (contentType.startsWith("text/") || contentType.contains("json") || contentType.contains("xml")
				|| contentType.contains("javascript") || contentType.contains("yaml") || contentType.isEmpty()) {
			text = raw;
		} else {
			return response.statusCode() >= 400
					? ToolResult.error("HTTP " + response.statusCode() + " (" + contentType + ")")
					: ToolResult.ok("HTTP " + response.statusCode() + ": " + response.uri() + " is " + contentType
							+ " (" + humanSize(body.length) + "), not text.");
		}

		int offset = Math.max(0, arguments.optInt("offset", 0));
		int maxChars = clamp(arguments.optInt("max_chars", DEFAULT_FETCH_CHARS), 100, MAX_FETCH_CHARS);
		StringBuilder out = new StringBuilder();
		out.append("HTTP ").append(response.statusCode()).append(' ').append(response.uri());
		if (!contentType.isEmpty()) {
			out.append(" (").append(contentType).append(')');
		}
		out.append("\n\n");
		if (offset >= text.length()) {
			out.append("[offset ").append(offset).append(" is past the end; the text is ").append(text.length())
					.append(" characters]");
		} else {
			int end = Math.min(text.length(), offset + maxChars);
			out.append(text, offset, end);
			if (end < text.length()) {
				out.append("\n\n... [").append(text.length() - end).append(" more characters; call again with offset ")
						.append(end).append(']');
			}
		}
		return response.statusCode() >= 400 ? ToolResult.error(out.toString()) : ToolResult.ok(out.toString());
	}

	private ToolResult webSearch(JSONObject arguments, CallContext context) throws Exception {
		String query = arguments.getString("query").trim();
		if (query.isEmpty()) {
			return ToolResult.error("The query is empty.");
		}
		int limit = clamp(arguments.optInt("limit", 8), 1, 20);
		URI uri = URI.create("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8));
		HttpResponse<String> response = http.send(request(uri).build(), HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() >= 400) {
			return ToolResult.error("Search failed with HTTP " + response.statusCode() + ".");
		}
		List<String> results = parseDuckDuckGo(response.body(), limit);
		if (results.isEmpty()) {
			return ToolResult.ok("No results for '" + query + "'.");
		}
		StringBuilder out = new StringBuilder("Results for '").append(query).append("':\n\n");
		for (int i = 0; i < results.size(); i++) {
			out.append(i + 1).append(". ").append(results.get(i)).append("\n\n");
		}
		return ToolResult.ok(out.toString().trim());
	}

	static List<String> parseDuckDuckGo(String html, int limit) {
		Document document = Jsoup.parse(html, "https://html.duckduckgo.com/");
		List<String> results = new ArrayList<>();
		for (Element result : document.select("div.result")) {
			if (result.hasClass("result--ad")) {
				continue;
			}
			Element link = result.selectFirst("a.result__a");
			if (link == null) {
				continue;
			}
			String url = unwrapDuckDuckGoLink(link.absUrl("href"));
			Element snippet = result.selectFirst(".result__snippet");
			results.add(link.text() + "\n   " + url + (snippet == null ? "" : "\n   " + snippet.text()));
			if (results.size() >= limit) {
				break;
			}
		}
		return results;
	}

	/** DuckDuckGo wraps result links as /l/?uddg=&lt;target&gt;. */
	static String unwrapDuckDuckGoLink(String href) {
		int index = href.indexOf("uddg=");
		if (index < 0) {
			return href;
		}
		int end = href.indexOf('&', index);
		String encoded = end < 0 ? href.substring(index + 5) : href.substring(index + 5, end);
		return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
	}

	/** Survives Jsoup's whitespace collapsing; becomes a newline afterwards. */
	private static final String BREAK = "\uE000";

	/** Readable text: block elements on their own lines, links as [text](url). */
	static String htmlToText(Document document) {
		String title = document.title();
		document.select("script, style, noscript, svg, iframe, template, head").remove();
		for (Element link : document.select("a[href]")) {
			String href = link.absUrl("href");
			String label = link.text().strip();
			if (!href.isEmpty() && !label.isEmpty() && !href.startsWith("javascript:")) {
				link.text("[" + label + "](" + href + ")");
			}
		}
		for (Element block : document.select("p, div, br, li, tr, h1, h2, h3, h4, h5, h6, pre, section, article, "
				+ "header, footer, blockquote, dt, dd")) {
			if (block.tagName().matches("h[1-6]")) {
				block.prependText("#".repeat(block.tagName().charAt(1) - '0') + " ");
			} else if (block.tagName().equals("li")) {
				block.prependText("- ");
			}
			block.after(BREAK);
		}
		String body = document.body() == null ? document.text() : document.body().text();
		String text = body.replace(BREAK, "\n").replaceAll("[ \\t]+\n", "\n").replaceAll("\n[ \\t]+", "\n")
				.replaceAll("\n{3,}", "\n\n").strip();
		return title.isBlank() ? text : "Title: " + title + "\n\n" + text;
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	Path resolve(String path, CallContext context) {
		String trimmed = path == null ? "" : path.strip();
		Path home = Path.of(System.getProperty("user.home"));
		if (trimmed.equals("~")) {
			return home;
		}
		if (trimmed.startsWith("~/")) {
			return home.resolve(trimmed.substring(2)).normalize();
		}
		Path base = baseDir == null || context == null ? null : baseDir.apply(context.token());
		if (base == null) {
			base = home;
		}
		return trimmed.isEmpty() ? base : base.resolve(trimmed).toAbsolutePath().normalize();
	}

	@FunctionalInterface
	private interface FileVisitor {
		/** @return false to stop walking */
		boolean visit(Path file, Path relative);
	}

	private static void walk(Path root, FileVisitor visitor) throws IOException {
		Files.walkFileTree(root, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
				return !dir.equals(root) && SKIPPED_DIRS.contains(String.valueOf(dir.getFileName()))
						? FileVisitResult.SKIP_SUBTREE
						: FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
				if (!attrs.isRegularFile()) {
					return FileVisitResult.CONTINUE;
				}
				return visitor.visit(file, root.relativize(file)) ? FileVisitResult.CONTINUE
						: FileVisitResult.TERMINATE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) {
				return FileVisitResult.CONTINUE;
			}
		});
	}

	private static PathMatcher globMatcher(String pattern) {
		return FileSystems.getDefault().getPathMatcher("glob:" + pattern.strip());
	}

	/** The file as text, or null if it looks binary. */
	private static String readText(Path file) throws IOException {
		byte[] bytes = Files.readAllBytes(file);
		int probe = Math.min(bytes.length, 8000);
		for (int i = 0; i < probe; i++) {
			if (bytes[i] == 0) {
				return null;
			}
		}
		try {
			return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
		} catch (MalformedInputException e) {
			return new String(bytes, StandardCharsets.ISO_8859_1);
		}
	}

	private static String probeType(Path file) {
		try {
			String type = Files.probeContentType(file);
			return type == null ? "unknown type" : type;
		} catch (IOException e) {
			return "unknown type";
		}
	}

	private ToolResult curl(JSONObject arguments, CallContext context) throws Exception {
		JSONArray args = arguments.getJSONArray("args");
		if (args.isEmpty()) {
			return ToolResult.error("Pass curl's arguments, for example [\"-i\", \"http://localhost:8080/\"].");
		}
		List<String> command = new ArrayList<>(List.of("curl", "-q", "--no-progress-meter"));
		for (int i = 0; i < args.length(); i++) {
			command.add(args.get(i).toString());
		}
		String refused = refusedCurlOption(command.subList(3, command.size()));
		if (refused != null) {
			return ToolResult.error("curl option " + refused + " can write local files and is not allowed; the "
					+ "output comes back to you as text (use -i or -D - for headers).");
		}
		int timeout = clamp(arguments.optInt("timeout_seconds", DEFAULT_CURL_TIMEOUT_SECONDS), 1,
				MAX_CURL_TIMEOUT_SECONDS);
		Path workDir = resolve(".", context);
		ProcessBuilder builder = new ProcessBuilder(command).redirectInput(ProcessBuilder.Redirect.from(
				new File(System.getProperty("os.name").startsWith("Windows") ? "NUL" : "/dev/null")));
		if (Files.isDirectory(workDir)) {
			builder.directory(workDir.toFile());
		}
		Process process;
		try {
			process = builder.start();
		} catch (IOException e) {
			return ToolResult.error("Could not run curl; is it installed and on the PATH? " + e.getMessage());
		}
		CompletableFuture<byte[]> stdout = readAsync(process.getInputStream());
		CompletableFuture<byte[]> stderr = readAsync(process.getErrorStream());
		boolean finished = process.waitFor(timeout, TimeUnit.SECONDS);
		if (!finished) {
			process.destroyForcibly();
			process.waitFor(5, TimeUnit.SECONDS);
		}
		String out = new String(stdout.get(), StandardCharsets.UTF_8);
		String err = new String(stderr.get(), StandardCharsets.UTF_8).strip();
		int maxChars = clamp(arguments.optInt("max_chars", DEFAULT_FETCH_CHARS), 100, MAX_FETCH_CHARS);

		StringBuilder text = new StringBuilder();
		text.append(finished ? "exit code " + process.exitValue() : "curl was stopped after " + timeout + " seconds");
		text.append("\n\n--- stdout ---\n");
		if (out.isEmpty()) {
			text.append("(empty)");
		} else if (out.length() > maxChars) {
			text.append(out, 0, maxChars).append("\n\n... [").append(out.length() - maxChars)
					.append(" more characters; raise max_chars or narrow the request]");
		} else {
			text.append(out);
		}
		if (!err.isEmpty()) {
			text.append("\n\n--- stderr ---\n").append(err.length() > MAX_CURL_STDERR_CHARS
					? err.substring(0, MAX_CURL_STDERR_CHARS) + "\n... [cut]" : err);
		}
		return finished && process.exitValue() == 0 ? ToolResult.ok(text.toString())
				: ToolResult.error(text.toString());
	}

	/** The first argument that would make curl write a local file, or null when there is none. */
	static String refusedCurlOption(List<String> args) {
		for (int i = 0; i < args.size(); i++) {
			String arg = args.get(i);
			if (arg.startsWith("--")) {
				String name = arg.contains("=") ? arg.substring(0, arg.indexOf('=')) : arg;
				if (name.equals("--dump-header") && i + 1 < args.size() && args.get(i + 1).equals("-")) {
					i++;
					continue;
				}
				if (CURL_FILE_WRITING.contains(name)) {
					return name;
				}
			} else if (arg.length() > 1 && arg.charAt(0) == '-') {
				for (int c = 1; c < arg.length(); c++) {
					char flag = arg.charAt(c);
					boolean last = c == arg.length() - 1;
					if (flag == 'D') {
						String value = last ? (i + 1 < args.size() ? args.get(i + 1) : "") : arg.substring(c + 1);
						if (!value.equals("-")) {
							return "-D";
						}
					} else if (flag == 'o' || flag == 'O' || flag == 'c' || flag == 'J' || flag == 'K') {
						return "-" + flag;
					}
					if (CURL_SHORT_WITH_VALUE.indexOf(flag) >= 0) {
						if (last) {
							i++; // The next argument is this option's value.
						}
						break;
					}
				}
			}
		}
		return null;
	}

	private static CompletableFuture<byte[]> readAsync(InputStream in) {
		return CompletableFuture.supplyAsync(() -> {
			try (in) {
				byte[] head = in.readNBytes((int) MAX_FETCH_BYTES);
				in.transferTo(OutputStream.nullOutputStream());
				return head;
			} catch (IOException e) {
				return new byte[0];
			}
		});
	}

	private static HttpRequest.Builder request(URI uri) {
		return HttpRequest.newBuilder(uri).timeout(HTTP_TIMEOUT).header("User-Agent", USER_AGENT)
				.header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
				.header("Accept-Language", "en-US,en;q=0.9").GET();
	}

	private static Charset charsetOf(String contentType) {
		int index = contentType.indexOf("charset=");
		if (index >= 0) {
			String name = contentType.substring(index + 8).split("[;\\s]")[0].replace("\"", "");
			try {
				return Charset.forName(name);
			} catch (RuntimeException ignored) {
				// Fall back to UTF-8.
			}
		}
		return StandardCharsets.UTF_8;
	}

	private static String humanSize(long bytes) {
		if (bytes < 1024) {
			return bytes + " B";
		}
		if (bytes < 1024 * 1024) {
			return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
		}
		return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	private static JSONObject schema(JSONObject properties, String... required) {
		JSONObject schema = new JSONObject().put("type", "object").put("properties", properties);
		if (required.length > 0) {
			schema.put("required", new JSONArray(required));
		}
		return schema.put("additionalProperties", false);
	}

	private static JSONObject prop(String type, String description) {
		return new JSONObject().put("type", type).put("description", description);
	}

	private static JSONObject readOnly(boolean openWorld) {
		return new JSONObject().put("readOnlyHint", true).put("openWorldHint", openWorld);
	}
}
