package com.neoloom.gui;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import com.neoloom.main.NeuFiles;

/**
 * The .neu projects the AI chat can reference with {@code @}. A mention is
 * {@code @path} or, when the path has spaces, {@code @"path"}, where the path is
 * relative to the projects folder without {@code .neu} - the same paths
 * {@code createmodule} and {@code describe_module} take.
 *
 * The projects folder is scanned in the background and rescanned at most every
 * few seconds, so lookups from the paint loop never touch the disk.
 */
public final class NeuFileMentions {

	/** One project file. {@code path} is the mention path, {@code name} its last segment. */
	public record Entry(String path, File file, String name, String folder, long modified) {
	}

	/** A resolved mention covering {@code text[start, end)}. */
	public record Mention(int start, int end, Entry entry) {
	}

	private static final long RESCAN_MS = 5000;
	private static final int MAX_FILES = 5000;
	private static final Set<String> SKIPPED_DIRS = Set.of(".git", "node_modules", "__pycache__");
	private static final String TRAILING_PUNCTUATION = ".,;:!?)]}'";

	private static volatile NeuFileMentions shared;

	private final Supplier<File> root;
	private volatile List<Entry> entries = List.of();
	private volatile Map<String, Entry> byPath = Map.of();
	private volatile long scannedAt;
	private volatile boolean scannedOnce;
	private final AtomicBoolean scanning = new AtomicBoolean();
	/** Mentions of files outside the last scan, checked once per scan. */
	private final Map<String, Entry> unindexed = new ConcurrentHashMap<>();
	private static final Entry MISSING = new Entry("", null, "", "", 0);

	public NeuFileMentions(Supplier<File> root) {
		this.root = root;
	}

	/** The index of Neu's projects folder. */
	public static NeuFileMentions shared() {
		NeuFileMentions current = shared;
		if (current == null) {
			synchronized (NeuFileMentions.class) {
				if (shared == null) {
					shared = new NeuFileMentions(NeuFiles::projects);
				}
				current = shared;
			}
		}
		return current;
	}

	// ------------------------------------------------------------------
	// Index
	// ------------------------------------------------------------------

	/** Starts a background rescan unless one ran in the last few seconds. */
	public void refresh() {
		if (System.currentTimeMillis() - scannedAt < RESCAN_MS || !scanning.compareAndSet(false, true)) {
			return;
		}
		Thread thread = new Thread(() -> {
			try {
				scanNow();
			} finally {
				scanning.set(false);
			}
		}, "Neu-File-Mentions");
		thread.setDaemon(true);
		thread.start();
	}

	/** Rescans synchronously; the background refresh calls this. */
	public void scanNow() {
		List<Entry> found = new ArrayList<>();
		try {
			File dir = root.get();
			if (dir != null && dir.isDirectory()) {
				Path base = dir.toPath().toAbsolutePath().normalize();
				Files.walkFileTree(base, new SimpleFileVisitor<>() {
					@Override
					public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
						String name = String.valueOf(d.getFileName());
						return !d.equals(base) && (SKIPPED_DIRS.contains(name) || name.startsWith("."))
								? FileVisitResult.SKIP_SUBTREE
								: FileVisitResult.CONTINUE;
					}

					@Override
					public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
						if (attrs.isRegularFile() && isNeuFile(file.getFileName().toString())) {
							found.add(entryFor(base, file, attrs.lastModifiedTime().toMillis()));
						}
						return found.size() >= MAX_FILES ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
					}

					@Override
					public FileVisitResult visitFileFailed(Path file, IOException e) {
						return FileVisitResult.CONTINUE;
					}
				});
			}
		} catch (IOException | RuntimeException e) {
			// Keep whatever was found; the next refresh tries again.
		}
		found.sort(Comparator.comparingLong(Entry::modified).reversed());
		Map<String, Entry> index = new LinkedHashMap<>();
		for (Entry entry : found) {
			index.putIfAbsent(entry.path().toLowerCase(Locale.ROOT), entry);
		}
		entries = List.copyOf(found);
		byPath = index;
		unindexed.clear();
		scannedAt = System.currentTimeMillis();
		scannedOnce = true;
	}

	/** True until the first scan has finished. */
	public boolean isIndexing() {
		return !scannedOnce;
	}

	/** Every project, most recently modified first. */
	public List<Entry> entries() {
		refresh();
		return entries;
	}

	private static boolean isNeuFile(String name) {
		return name.toLowerCase(Locale.ROOT).endsWith(".neu");
	}

	private static Entry entryFor(Path base, Path file, long modified) {
		String rel = base.relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
		String path = rel.substring(0, rel.length() - 4);
		int slash = path.lastIndexOf('/');
		String name = slash < 0 ? path : path.substring(slash + 1);
		String folder = slash < 0 ? "" : path.substring(0, slash);
		return new Entry(path, file.toFile(), name, folder, modified);
	}

	/** The project a mention path names, or null. Never blocks on a scan. */
	public Entry resolve(String path) {
		if (path == null) {
			return null;
		}
		String clean = path.strip().replace('\\', '/');
		if (clean.toLowerCase(Locale.ROOT).endsWith(".neu")) {
			clean = clean.substring(0, clean.length() - 4);
		}
		if (clean.isEmpty() || clean.startsWith("/") || clean.contains("..")) {
			return null;
		}
		Entry entry = byPath.get(clean.toLowerCase(Locale.ROOT));
		if (entry != null) {
			return entry;
		}
		// Created since the last scan: check the disk once, then remember the answer.
		String key = clean;
		Entry found = unindexed.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> {
			File dir = root.get();
			if (dir == null) {
				return MISSING;
			}
			File file = new File(dir, key + ".neu");
			if (!file.isFile()) {
				return MISSING;
			}
			return entryFor(dir.toPath().toAbsolutePath().normalize(), file.toPath(), file.lastModified());
		});
		return found == MISSING ? null : found;
	}

	/**
	 * Projects matching {@code query}, best first. Name prefixes beat name
	 * substrings, which beat path substrings, which beat scattered letters; ties
	 * go to the most recently edited. An empty query lists recent projects.
	 */
	public List<Entry> search(String query, int limit) {
		List<Entry> all = entries();
		String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
		if (q.startsWith("\"")) {
			q = q.substring(1);
		}
		if (q.isEmpty()) {
			return all.subList(0, Math.min(limit, all.size()));
		}
		List<Entry> matches = new ArrayList<>();
		Map<Entry, Integer> scores = new LinkedHashMap<>();
		for (Entry entry : all) {
			int score = score(entry, q);
			if (score > 0) {
				scores.put(entry, score);
				matches.add(entry);
			}
		}
		// The list is already newest first and the sort is stable.
		matches.sort((a, b) -> Integer.compare(scores.get(b), scores.get(a)));
		return matches.subList(0, Math.min(limit, matches.size()));
	}

	static int score(Entry entry, String q) {
		String name = entry.name().toLowerCase(Locale.ROOT);
		String path = entry.path().toLowerCase(Locale.ROOT);
		if (name.equals(q) || path.equals(q)) {
			return 2000;
		}
		if (name.startsWith(q)) {
			return 1500 - name.length();
		}
		if (path.startsWith(q)) {
			return 1400 - path.length();
		}
		int index = name.indexOf(q);
		if (index >= 0) {
			return 1000 - index;
		}
		index = path.indexOf(q);
		if (index >= 0) {
			return 800 - index;
		}
		// Letters in order, e.g. "imgedt" for "image-edit".
		int pos = 0;
		int gaps = 0;
		for (int i = 0; i < q.length(); i++) {
			int next = path.indexOf(q.charAt(i), pos);
			if (next < 0) {
				return 0;
			}
			gaps += next - pos;
			pos = next + 1;
		}
		return Math.max(1, 400 - gaps);
	}

	// ------------------------------------------------------------------
	// Mention syntax
	// ------------------------------------------------------------------

	/** The text that mentions {@code path}: quoted when it has whitespace or quotes. */
	public static String token(String path) {
		boolean quote = false;
		for (int i = 0; i < path.length(); i++) {
			char c = path.charAt(i);
			if (Character.isWhitespace(c) || c == '"') {
				quote = true;
				break;
			}
		}
		return quote ? "@\"" + path.replace("\"", "") + "\"" : "@" + path;
	}

	/** True if an {@code @} at {@code index} can start a mention (not an email address). */
	public static boolean canStartMention(CharSequence text, int index) {
		if (index < 0 || index >= text.length() || text.charAt(index) != '@') {
			return false;
		}
		if (index == 0) {
			return true;
		}
		char before = text.charAt(index - 1);
		return Character.isWhitespace(before) || before == '(' || before == '[' || before == '"' || before == '\'';
	}

	/**
	 * The resolved mention starting at {@code index}, or null. Trailing
	 * punctuation is not part of an unquoted mention ("see @foo, then").
	 */
	public Mention mentionAt(CharSequence text, int index) {
		if (!canStartMention(text, index)) {
			return null;
		}
		int start = index + 1;
		if (start < text.length() && text.charAt(start) == '"') {
			int close = indexOf(text, '"', start + 1);
			if (close < 0) {
				return null;
			}
			Entry entry = resolve(text.subSequence(start + 1, close).toString());
			return entry == null ? null : new Mention(index, close + 1, entry);
		}
		int end = start;
		while (end < text.length() && !Character.isWhitespace(text.charAt(end)) && text.charAt(end) != '"'
				&& text.charAt(end) != '@') {
			end++;
		}
		while (end > start) {
			Entry entry = resolve(text.subSequence(start, end).toString());
			if (entry != null) {
				return new Mention(index, end, entry);
			}
			if (TRAILING_PUNCTUATION.indexOf(text.charAt(end - 1)) < 0) {
				return null;
			}
			end--;
		}
		return null;
	}

	/** Every resolved mention in {@code text}, in order. */
	public List<Mention> findMentions(CharSequence text) {
		List<Mention> mentions = new ArrayList<>();
		if (text == null) {
			return mentions;
		}
		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) == '@') {
				Mention mention = mentionAt(text, i);
				if (mention != null) {
					mentions.add(mention);
					i = mention.end() - 1;
				}
			}
		}
		return mentions;
	}

	private static int indexOf(CharSequence text, char c, int from) {
		for (int i = from; i < text.length(); i++) {
			if (text.charAt(i) == c) {
				return i;
			}
			if (text.charAt(i) == '\n') {
				return -1;
			}
		}
		return -1;
	}

	/**
	 * {@code message} followed by where each mentioned project lives, so the agent
	 * can open it with read_file or describe_module. Unchanged when nothing is
	 * mentioned.
	 */
	public String expand(String message) {
		List<Mention> mentions = findMentions(message);
		if (mentions.isEmpty()) {
			return message;
		}
		StringBuilder sb = new StringBuilder(message);
		sb.append("\n\n[Neu projects referenced above with @. Each is a saved graph in the projects folder: "
				+ "inspect one with describe_module \"<path>\" or read_file, and if it has Module Input/Output "
				+ "nodes add it to the graph with createmodule \"<path>\".]");
		Set<String> seen = new java.util.HashSet<>();
		for (Mention mention : mentions) {
			Entry entry = mention.entry();
			if (seen.add(entry.path())) {
				sb.append("\n- ").append(token(entry.path())).append(": path \"").append(entry.path())
						.append("\", file ").append(entry.file().getAbsolutePath());
			}
		}
		return sb.toString();
	}
}
