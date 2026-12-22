package com.loom.localmodels;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.loom.localmodels.LocalModel.State;

/**
 * Models that run in Neu's own worker processes: everything downloaded from
 * Hugging Face, and which of those a worker is holding right now. There's no
 * server to ask, and a model only loads when its node runs.
 */
final class NeuModelsBackend implements LocalModelBackend {
	static final String ID = "neu";

	private static final long TOOL_TIMEOUT_SECONDS = 3;
	private static final Pattern PHYS_FOOTPRINT = Pattern.compile("(?m)^\\s*phys_footprint:\\s+(\\d+) B");
	private static final long SCAN_TTL_MILLIS = 60_000;

	private final Set<HeldModel> held = ConcurrentHashMap.newKeySet();
	private final Supplier<List<Path>> roots;
	private final Supplier<List<ModelFolders.Folder>> folders;
	private final AtomicBoolean scanning = new AtomicBoolean();
	private volatile Map<String, Long> downloaded;
	private volatile Map<String, String> folderNames = Map.of();
	private volatile Map<String, String> folderDetails = Map.of();
	private volatile long scannedMillis;

	NeuModelsBackend(Supplier<List<Path>> roots, Supplier<List<ModelFolders.Folder>> folders) {
		this.roots = roots;
		this.folders = folders;
	}

	void register(HeldModel model) {
		held.add(model);
	}

	void unregister(HeldModel model) {
		held.remove(model);
	}

	boolean isBusy(String ref) {
		return holders(ref).stream().anyMatch(HeldModel::busy);
	}

	boolean unloadsWhenIdle(String ref) {
		List<HeldModel> holders = holders(ref);
		return !holders.isEmpty() && holders.stream().allMatch(HeldModel::unloadsWhenIdle);
	}

	private List<HeldModel> holders(String ref) {
		String repo = ref.startsWith(ID + ":") ? ref.substring(ID.length() + 1) : ref;
		return held.stream().filter(model -> repo.equals(model.repo())).toList();
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String label() {
		return "Neu";
	}

	@Override
	public String url() {
		return "";
	}

	@Override
	public List<LocalModel> list() {
		Map<String, Long> sizes = downloaded();
		Set<String> repos = new HashSet<>(sizes.keySet());
		Map<String, List<ProcessHandle>> running = new ConcurrentHashMap<>();
		for (HeldModel model : held) {
			if (model.loaded()) {
				List<ProcessHandle> workers = running.computeIfAbsent(model.repo(), repo -> new ArrayList<>());
				if (model.process() != null) {
					workers.add(model.process());
				}
				repos.add(model.repo());
			}
		}
		Map<String, String> names = folderNames;
		List<LocalModel> models = new ArrayList<>();
		for (String repo : repos.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList()) {
			List<ProcessHandle> workers = running.get(repo);
			boolean loaded = workers != null;
			long memory = loaded && !workers.isEmpty() ? residentBytes(workers) : -1;
			String name = names.getOrDefault(repo, repo.substring(repo.indexOf('/') + 1));
			String owner = names.containsKey(repo) ? folderDetails.getOrDefault(repo, "") : repo.substring(0, Math.max(0, repo.indexOf('/')));
			models.add(new LocalModel(ID, repo, name, owner, sizes.getOrDefault(repo, -1L), memory,
					loaded ? State.LOADED : State.NOT_LOADED, -1, null, false, loaded));
		}
		return models;
	}

	/** A model drive may be asleep, so only the first look waits for it. */
	private Map<String, Long> downloaded() {
		Map<String, Long> known = downloaded;
		if (known == null) {
			known = scan();
			downloaded = known;
			scannedMillis = System.currentTimeMillis();
		} else if (System.currentTimeMillis() - scannedMillis > SCAN_TTL_MILLIS && scanning.compareAndSet(false, true)) {
			Thread scan = new Thread(() -> {
				try {
					downloaded = scan();
					scannedMillis = System.currentTimeMillis();
				} finally {
					scanning.set(false);
				}
			}, "local-models-scan");
			scan.setDaemon(true);
			scan.start();
		}
		return known;
	}

	void rescan() {
		downloaded = scan();
		scannedMillis = System.currentTimeMillis();
	}

	private Map<String, Long> scan() {
		Map<String, Long> sizes = new HashMap<>(HuggingFaceCache.scan(roots.get()));
		Map<String, String> names = new HashMap<>();
		Map<String, String> details = new HashMap<>();
		Set<Path> counted = new HashSet<>();
		for (ModelFolders.Folder folder : folders.get()) {
			boolean shared = !counted.add(folder.path());
			long bytes = shared ? 0 : ModelFolders.size(folder.path());
			if (bytes > 0 || shared) {
				details.put(folder.id(), folder.details());
				sizes.put(folder.id(), bytes);
				names.put(folder.id(), folder.name());
			}
		}
		folderNames = names;
		folderDetails = details;
		return sizes;
	}

	@Override
	public void load(String id, int keepMinutes) throws IOException {
		throw new IOException("This model loads when its node runs.");
	}

	@Override
	public void unload(String id) throws IOException {
		for (HeldModel model : holders(id)) {
			if (!model.unload()) {
				throw new IOException(id + " is still working.");
			}
		}
	}

	static long residentBytes(ProcessHandle process) {
		return process == null || !process.isAlive() ? -1 : residentBytes(List.of(process));
	}

	/** Workers run under a bootstrap script, so the model lives in a child process. */
	private static long residentBytes(List<ProcessHandle> processes) {
		String osName = System.getProperty("os.name", "");
		if (osName.startsWith("Windows")) {
			return -1;
		}
		List<String> pids = processes.stream().flatMap(process -> Stream.concat(Stream.of(process), process.descendants()))
				.map(process -> String.valueOf(process.pid())).toList();
		try {
			if (osName.toLowerCase().contains("mac")) {
				List<String> footprint = new ArrayList<>(List.of("footprint", "-f", "bytes", "--noCategories"));
				footprint.addAll(pids);
				long bytes = parseFootprint(run(footprint));
				if (bytes > 0) {
					return bytes;
				}
			}
			long kilobytes = parseRss(run(List.of("ps", "-o", "rss=", "-p", String.join(",", pids))));
			return kilobytes == 0 ? -1 : kilobytes * 1024;
		} catch (IOException | RuntimeException e) {
			return -1;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return -1;
		}
	}

	private static String run(List<String> command) throws IOException, InterruptedException {
		Process tool = new ProcessBuilder(command).redirectErrorStream(true).start();
		tool.onExit().orTimeout(TOOL_TIMEOUT_SECONDS, TimeUnit.SECONDS).exceptionally(timeout -> {
			tool.destroyForcibly();
			return tool;
		});
		String output = new String(tool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		tool.waitFor();
		return output;
	}

	/**
	 * What macOS charges each process. Apple GPU memory sits in Metal buffers that
	 * resident size leaves out, so a model on MPS can read 10x too small in ps.
	 */
	static long parseFootprint(String output) {
		long bytes = 0;
		Matcher matcher = PHYS_FOOTPRINT.matcher(output);
		while (matcher.find()) {
			bytes += Long.parseLong(matcher.group(1));
		}
		return bytes;
	}

	static long parseRss(String output) {
		long kilobytes = 0;
		for (String line : output.split("\\R")) {
			if (!line.isBlank()) {
				kilobytes += Long.parseLong(line.trim());
			}
		}
		return kilobytes;
	}
}
