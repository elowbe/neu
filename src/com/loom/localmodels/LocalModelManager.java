package com.loom.localmodels;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.json.JSONObject;

import com.loom.LoomSettings;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.nodes.LMStudioChatNode;
import com.loom.llamacpp.LlamaCppUtility;
import com.loom.localmodels.LoadPlanner.Held;
import com.loom.localmodels.LoadPlanner.Outcome;
import com.loom.localmodels.LoadPlanner.Plan;
import com.loom.localmodels.LocalModel.State;

/**
 * The one place that knows what local models exist, what is loaded, and whether
 * another model fits.
 * <p>
 * Every request to a local server takes a {@link Lease} first. That is what makes
 * a model count as in use, and it is where a model that would not fit gets
 * stopped: idle models are unloaded to make room, a request waits briefly for a
 * busy model to finish, and otherwise it fails with a message that says why.
 * <p>
 * The check only ever refuses a load it is sure about. A server that can't be
 * reached, a model of unknown size or a server on another computer all pass
 * straight through, leaving the real request to report anything wrong.
 */
public final class LocalModelManager {
	/** The Select option source listing every local model. */
	public static final String MODEL_OPTION_SOURCE = "@{local-models}";

	public static final String SETTING_MANAGED = "local_models_managed";
	public static final String SETTING_MODE = "local_models_mode";
	public static final String SETTING_LMSTUDIO_URL = "lmstudio_url";
	public static final String SETTING_LLAMACPP_URL = "llamacpp_url";

	/** Parallel graph nodes often just need each other to finish. */
	private static final long BUSY_WAIT_MILLIS = 120_000;
	private static final long BUSY_POLL_MILLIS = 500;
	private static final long GONE_TIMEOUT_MILLIS = 10_000;
	private static final long GONE_POLL_MILLIS = 200;
	/** The operating system takes a moment to show memory a server gave back. */
	private static final long MEMORY_SETTLE_MILLIS = 3_000;
	private static final long MEMORY_POLL_MILLIS = 200;
	private static final long MEMORY_CACHE_MILLIS = 5_000;
	private static final long OPTIONS_TTL_MILLIS = 10_000;
	private static final long MAINTENANCE_SECONDS = 20;
	/** Memory running this low starts freeing idle models, but never one used this recently. */
	private static final long PRESSURE_MIN_IDLE_MILLIS = 60_000;
	private static final int ACTIVITY_LIMIT = 20;
	private static final int MAX_EVICTION_ROUNDS = 3;
	private static final long PEAK_SAMPLE_SECONDS = 2;
	/** Workers aren't reached over the network, but they do use this computer's memory. */
	private static final String WORKER_URL = "http://localhost";

	private static final class Holder {
		static final LocalModelManager INSTANCE = new LocalModelManager(MemoryStatus::sample,
				ModelFootprints.inAppData(), MEMORY_SETTLE_MILLIS, HuggingFaceCache::roots, ModelFolders::known);
	}

	public static LocalModelManager get() {
		return Holder.INSTANCE;
	}

	/** Marks a model as in use until closed. */
	public final class Lease implements AutoCloseable {
		private final String ref;
		private final long pendingBytes;
		private final AtomicBoolean closed = new AtomicBoolean();
		private Supplier<ProcessHandle> worker;
		private volatile long peakBytes;

		private Lease(String ref, long pendingBytes) {
			this.ref = ref;
			this.pendingBytes = pendingBytes;
		}

		@Override
		public void close() {
			if (ref != null && closed.compareAndSet(false, true)) {
				sample();
				measuring.remove(this);
				release(ref, pendingBytes);
				rememberPeak(ref, peakBytes);
			}
		}

		private void sample() {
			if (worker != null) {
				peakBytes = Math.max(peakBytes, NeuModelsBackend.residentBytes(worker.get()));
			}
		}
	}

	/** Whether a model that isn't loaded could be. */
	public enum Fit {
		READY, UNLOADS_OTHERS, WAITS_FOR_BUSY, TOO_LARGE, UNKNOWN
	}

	/**
	 * A model with what Neu knows about it.
	 *
	 * @param requiredBytes memory it needs, or -1 when unknown
	 * @param estimated     requiredBytes is a guess from its size on disk
	 * @param fitNote       what loading it would involve; may be empty
	 */
	public record ModelStatus(LocalModel model, long requiredBytes, boolean estimated, boolean busy, Fit fit,
			String fitNote) {
	}

	/** @param note why there are no models, or what's limited about them; may be empty */
	public record BackendStatus(String id, String label, String url, boolean running, String note,
			List<ModelStatus> models) {
	}

	/** @param loadedBytes memory held by loaded models on this computer */
	public record Inventory(MemoryStatus memory, PerformanceProfile profile, boolean managed, long loadedBytes,
			List<BackendStatus> backends) {
		public List<ModelStatus> models() {
			return backends.stream().flatMap(backend -> backend.models().stream()).toList();
		}
	}

	/** @param skipped loaded models that can't be unloaded, each with the reason */
	public record UnloadReport(List<String> unloaded, List<String> skipped, List<String> failed) {
		public boolean success() {
			return failed.isEmpty();
		}

		public String summary() {
			List<String> parts = new ArrayList<>();
			if (!unloaded.isEmpty()) {
				parts.add("Unloaded " + String.join(", ", unloaded) + ".");
			}
			if (!skipped.isEmpty()) {
				parts.add(String.join(" ", skipped));
			}
			if (!failed.isEmpty()) {
				parts.add("Could not unload " + String.join(", ", failed) + ".");
			}
			return parts.isEmpty() ? "No local models were loaded." : String.join(" ", parts);
		}
	}

	private record Scan(LocalModelBackend backend, List<LocalModel> models, boolean running, String note) {
	}

	/** @param firm a wait that runs out should refuse, because the model's size is known */
	private record Admission(Lease lease, String busyMessage, boolean firm) {
	}

	private static final class Usage {
		int active;
		long lastUsedMillis;
		long pendingBytes;
	}

	private final Supplier<MemoryStatus> memorySource;
	private final ModelFootprints footprints;
	private final long settleMillis;
	private final NeuModelsBackend held;

	/** One load decision at a time, or two could each take the same free memory. */
	private final ReentrantLock admission = new ReentrantLock();
	private final Object usageLock = new Object();
	private final Map<String, Usage> usage = new HashMap<>();
	private final Deque<String> activity = new ArrayDeque<>();
	private final AtomicBoolean refreshing = new AtomicBoolean();
	private final AtomicBoolean maintenanceStarted = new AtomicBoolean();
	private final AtomicBoolean samplerStarted = new AtomicBoolean();
	private final Set<Lease> measuring = ConcurrentHashMap.newKeySet();
	private static final Map<String, Boolean> LOCAL_HOSTS = new ConcurrentHashMap<>();

	private volatile Inventory latest;
	private volatile long latestMillis;
	private volatile MemoryStatus cachedMemory;
	private volatile long cachedMemoryMillis;

	LocalModelManager(Supplier<MemoryStatus> memorySource, ModelFootprints footprints, long settleMillis,
			Supplier<List<Path>> huggingFaceRoots, Supplier<List<ModelFolders.Folder>> modelFolders) {
		this.memorySource = memorySource;
		this.footprints = footprints;
		this.settleMillis = settleMillis;
		held = new NeuModelsBackend(huggingFaceRoots, modelFolders);
	}

	// ---- Asking to use a model ----

	/** Takes a lease for an Ollama request, filling in the profile's idle time if it sets none. */
	public Lease acquireOllama(String url, JSONObject payload) throws IOException, InterruptedException {
		return acquireOllama(url, payload, () -> false);
	}

	public Lease acquireOllama(String url, JSONObject payload, BooleanSupplier cancelled)
			throws IOException, InterruptedException {
		String model = payload.optString("model", "");
		if (OllamaBackend.isCloudName(model) || !isLocalUrl(url)) {
			return new Lease(null, 0);
		}
		if (managed() && !payload.has("keep_alive")) {
			payload.put("keep_alive", profile().idleMinutes() + "m");
		}
		return acquire(OllamaBackend.ID, url, null, model, cancelled);
	}

	/**
	 * Takes a lease for a run in one of Neu's own workers. Its peak memory is recorded,
	 * so the next run is judged on what the model really used.
	 *
	 * @param repo   the Hugging Face repo holding the weights
	 * @param worker the process once it has started; may return null until then
	 */
	public Lease acquireWorker(String repo, Supplier<ProcessHandle> worker, BooleanSupplier cancelled)
			throws IOException, InterruptedException {
		Lease lease = acquire(NeuModelsBackend.ID, WORKER_URL, null, repo, cancelled);
		lease.worker = worker;
		measuring.add(lease);
		startPeakSampler();
		return lease;
	}

	private void startPeakSampler() {
		if (!samplerStarted.compareAndSet(false, true)) {
			return;
		}
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "local-models-peak");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(() -> {
			try {
				measuring.forEach(Lease::sample);
			} catch (RuntimeException e) {
				// A throw would silently cancel the schedule.
				System.err.println("[LocalModels] " + e.getMessage());
			}
		}, PEAK_SAMPLE_SECONDS, PEAK_SAMPLE_SECONDS, TimeUnit.SECONDS);
	}

	private void rememberPeak(String ref, long peakBytes) {
		if (peakBytes <= 0) {
			return;
		}
		LocalModel model = find(held.list(), NeuModelsBackend.ID, idOf(ref));
		if (model == null) {
			// A first run downloads its weights after the last scan looked.
			held.rescan();
			model = find(held.list(), NeuModelsBackend.ID, idOf(ref));
		}
		if (model != null) {
			footprints.remember(new LocalModel(model.backend(), model.id(), model.name(), model.details(),
					model.diskBytes(), peakBytes, State.LOADED, -1, null, false, true));
		}
	}

	/**
	 * True while a run holds a lease on this repo. A {@link HeldModel} can answer
	 * {@code busy()} with this, so it must not ask held models in turn.
	 */
	public boolean inUse(String repo) {
		return hasLease(NeuModelsBackend.ID + ":" + repo);
	}

	/**
	 * Waits until {@code model} may load, unloading idle models if that makes room.
	 *
	 * @throws LocalModelMemoryException it won't fit
	 * @throws InterruptedException      stopped while waiting
	 */
	public Lease acquire(String backendId, String url, String apiKey, String model, BooleanSupplier cancelled)
			throws IOException, InterruptedException {
		if (model == null || model.isBlank() || !isLocalUrl(url)) {
			return new Lease(null, 0);
		}
		if (!managed()) {
			return track(refFor(backendId, model), 0);
		}
		LocalModelBackend backend = backendFor(backendId, url, apiKey);
		long deadline = System.currentTimeMillis() + BUSY_WAIT_MILLIS;
		boolean announced = false;
		while (true) {
			Admission admitted;
			admission.lockInterruptibly();
			try {
				admitted = admit(backend, model);
			} finally {
				admission.unlock();
			}
			if (admitted.lease() != null) {
				return admitted.lease();
			}
			if (System.currentTimeMillis() > deadline) {
				if (admitted.firm()) {
					throw new LocalModelMemoryException(admitted.busyMessage());
				}
				return track(refFor(backendId, model), 0);
			}
			if (cancelled.getAsBoolean()) {
				throw new InterruptedException("Stopped");
			}
			if (!announced) {
				record(admitted.busyMessage());
				announced = true;
			}
			synchronized (usageLock) {
				usageLock.wait(BUSY_POLL_MILLIS);
			}
		}
	}

	private Admission admit(LocalModelBackend backend, String model) throws IOException, InterruptedException {
		Set<String> unloadFailed = new HashSet<>();
		for (int round = 0;; round++) {
			List<LocalModel> models;
			try {
				models = backend.list();
			} catch (IOException e) {
				return new Admission(track(refFor(backend.id(), model), 0), null, true);
			}
			LocalModel target = find(models, backend.id(), model);
			long required = target == null ? -1 : footprints.required(target);
			// A model already on its way in is shared by whoever else wants it. Workers
			// are the exception: each run is a process with its own copy.
			boolean worker = NeuModelsBackend.ID.equals(backend.id());
			if (target == null || target.state() != State.NOT_LOADED || required <= 0
					|| (isBusy(target.ref()) && !worker)) {
				String ref = target == null ? refFor(backend.id(), model) : target.ref();
				return new Admission(track(ref, 0), null, true);
			}

			List<Scan> scans = scan(withBackend(configuredBackends(), backend));
			MemoryStatus memory = memorySource.get();
			PerformanceProfile profile = PerformanceProfile.forMachine(memory, mode());
			// A worker's disk size says little, and its peak is what it took, not what it needs:
			// SAM 3 peaked at 12 GB on MPS after starting with 5 GB free. So workers always make
			// room, and are only refused once measured past all the memory models can ever have.
			boolean firm = !worker || (footprints.isMeasured(target) && required > profile.budgetBytes());
			List<Held> loaded = heldModels(scans, unloadFailed);
			Plan plan = LoadPlanner.plan(required, pendingBytes(scans), memory, profile, loaded);
			switch (plan.outcome()) {
			case FITS:
				return new Admission(track(target.ref(), required), null, true);
			case WAIT_FOR_BUSY:
				return new Admission(null, busyMessage(target, plan, loaded), firm);
			case DOES_NOT_FIT:
				if (!firm) {
					record("Running " + target.name() + ", which may not fit in free memory.");
					return new Admission(track(target.ref(), required), null, true);
				}
				throw new LocalModelMemoryException(refusal(target, plan, profile));
			case UNLOAD_FIRST:
			default:
				if (round >= MAX_EVICTION_ROUNDS) {
					if (!firm) {
						return new Admission(track(target.ref(), required), null, true);
					}
					throw new LocalModelMemoryException(refusal(target, plan, profile));
				}
				evict(plan.unload(), target, scans, memory, unloadFailed);
			}
		}
	}

	private void evict(List<Held> victims, LocalModel target, List<Scan> scans, MemoryStatus before,
			Set<String> unloadFailed) throws InterruptedException {
		long freed = 0;
		for (Held victim : victims) {
			try {
				unloadNow(scans, victim.ref());
				freed += victim.bytes();
				record("Unloaded " + victim.name() + " (" + formatBytes(victim.bytes()) + ") to make room for "
						+ target.name() + ".");
			} catch (IOException e) {
				unloadFailed.add(victim.ref());
				record("Could not unload " + victim.name() + ": " + e.getMessage());
			}
		}
		awaitMemoryBack(before, freed);
	}

	private void awaitMemoryBack(MemoryStatus before, long freedBytes) throws InterruptedException {
		if (before.freeBytes() < 0) {
			return;
		}
		long deadline = System.currentTimeMillis() + settleMillis;
		while (System.currentTimeMillis() < deadline
				&& memorySource.get().freeBytes() < before.freeBytes() + freedBytes / 2) {
			Thread.sleep(MEMORY_POLL_MILLIS);
		}
	}

	private static String refusal(LocalModel target, Plan plan, PerformanceProfile profile) {
		String needs = "Not loading " + target.name() + ": it needs about " + formatBytes(plan.requiredBytes());
		if (plan.requiredBytes() > profile.budgetBytes()) {
			return needs + ", and this computer can spare " + formatBytes(profile.budgetBytes())
					+ " for models. Pick a smaller model or a smaller quantization.";
		}
		long reachable = Math.max(0, plan.roomBytes() + plan.idleBytes());
		return needs + ", but only " + formatBytes(reachable) + " can be freed while keeping "
				+ formatBytes(profile.reserveBytes()) + " for your system. Close some apps, or pick a smaller model.";
	}

	private static String busyMessage(LocalModel target, Plan plan, List<Held> loaded) {
		List<String> busy = loaded.stream().filter(Held::busy).map(Held::name).toList();
		return "Not loading " + target.name() + " yet: it needs about " + formatBytes(plan.requiredBytes())
				+ ", which is only free once " + (busy.isEmpty() ? "another model" : String.join(", ", busy))
				+ " finishes working. Try again when it's done.";
	}

	// ---- Acting on models ----

	/** Loads a model now, under the same rules as any other request. */
	public void load(String ref) throws IOException, InterruptedException {
		Scan scan = scanHolding(ref);
		if (scan == null) {
			throw new IOException(ref + " is not installed.");
		}
		LocalModel model = find(scan.models(), scan.backend().id(), idOf(ref));
		if (!model.canLoad()) {
			throw new IOException(model.name() + " can't be loaded from here.");
		}
		try (Lease lease = acquire(scan.backend().id(), scan.backend().url(), null, model.id(), () -> false)) {
			scan.backend().load(model.id(), profile().idleMinutes());
		}
		record("Loaded " + model.name() + ".");
		refreshInBackground();
	}

	/** Unloads one model; a bare name matches on any server. */
	public UnloadReport unload(String ref) throws InterruptedException {
		Scan scan = scanHolding(ref);
		if (scan == null) {
			return new UnloadReport(List.of(), List.of(), List.of(ref));
		}
		LocalModel model = find(scan.models(), scan.backend().id(), idOf(ref));
		if (model.state() == State.NOT_LOADED) {
			return new UnloadReport(List.of(), List.of(model.name() + " was not loaded."), List.of());
		}
		return unload(List.of(new Scan(scan.backend(), List.of(model), true, "")));
	}

	public UnloadReport unloadAll() throws InterruptedException {
		UnloadReport report = unload(scan(configuredBackends()));
		if (!freeComfyUi()) {
			return report;
		}
		List<String> unloaded = new ArrayList<>(report.unloaded());
		unloaded.add("ComfyUI models");
		return new UnloadReport(unloaded, report.skipped(), report.failed());
	}

	/**
	 * ComfyUI won't say which models it holds, only free them all, so it can't be a
	 * row of its own or be asked to make room, but "all" has to include it.
	 */
	private boolean freeComfyUi() throws InterruptedException {
		String url = LoomComfyUI.COMFY_URL == null ? LoomComfyUI.DEFAULT_COMFY_URL : LoomComfyUI.COMFY_URL;
		if (!isLocalUrl(url)) {
			return false;
		}
		try {
			new LocalModelHttp(url, null).post("/free",
					new JSONObject().put("unload_models", true).put("free_memory", true), LocalModelHttp.QUICK);
			return true;
		} catch (LocalModelHttp.Failure e) {
			// It answers with an empty body, which is success rather than bad JSON.
			return e.status / 100 == 2;
		} catch (IOException notRunning) {
			return false;
		}
	}

	private UnloadReport unload(List<Scan> scans) throws InterruptedException {
		List<String> unloaded = new ArrayList<>();
		List<String> skipped = new ArrayList<>();
		List<String> failed = new ArrayList<>();
		for (Scan scan : scans) {
			for (LocalModel model : scan.models()) {
				if (model.state() == State.NOT_LOADED) {
					continue;
				}
				if (!model.canUnload()) {
					skipped.add(model.name() + " stays loaded until its server is restarted.");
					continue;
				}
				try {
					scan.backend().unload(model.id());
					awaitGone(scan.backend(), model.id());
					unloaded.add(model.name());
					record("Unloaded " + model.name() + ".");
				} catch (IOException e) {
					failed.add(model.name());
					record("Could not unload " + model.name() + ": " + e.getMessage());
				}
			}
		}
		refreshInBackground();
		return new UnloadReport(unloaded, skipped, failed);
	}

	private void unloadNow(List<Scan> scans, String ref) throws IOException, InterruptedException {
		for (Scan scan : scans) {
			LocalModel model = find(scan.models(), scan.backend().id(), idOf(ref));
			if (model != null && model.ref().equals(ref)) {
				scan.backend().unload(model.id());
				awaitGone(scan.backend(), model.id());
				return;
			}
		}
		throw new IOException("It is no longer listed.");
	}

	private void awaitGone(LocalModelBackend backend, String id) throws IOException, InterruptedException {
		long deadline = System.currentTimeMillis() + GONE_TIMEOUT_MILLIS;
		while (System.currentTimeMillis() < deadline) {
			LocalModel model = find(backend.list(), backend.id(), id);
			if (model == null || model.state() == State.NOT_LOADED) {
				return;
			}
			Thread.sleep(GONE_POLL_MILLIS);
		}
		throw new IOException("It is still in memory after " + GONE_TIMEOUT_MILLIS / 1000 + " seconds.");
	}

	// ---- Looking at models ----

	/** Asks every server. Blocks, so call it off the UI thread. */
	public Inventory inventory() {
		List<Scan> scans = scan(configuredBackends());
		MemoryStatus memory = memorySource.get();
		PerformanceProfile profile = PerformanceProfile.forMachine(memory, mode());
		boolean managed = managed();
		List<Held> loaded = heldModels(scans, Set.of());
		long pending = pendingBytes(scans);
		List<BackendStatus> backends = new ArrayList<>();
		for (Scan scan : scans) {
			boolean local = countsHere(scan.backend());
			List<ModelStatus> models = new ArrayList<>();
			for (LocalModel model : scan.models()) {
				models.add(status(model, local, managed, pending, memory, profile, loaded));
			}
			backends.add(new BackendStatus(scan.backend().id(), scan.backend().label(), scan.backend().url(),
					scan.running(), scan.note(), List.copyOf(models)));
		}
		Inventory inventory = new Inventory(memory, profile, managed, loaded.stream().mapToLong(Held::bytes).sum(),
				List.copyOf(backends));
		latest = inventory;
		latestMillis = System.currentTimeMillis();
		return inventory;
	}

	/** The last inventory taken, or null. Never blocks. */
	public Inventory latestInventory() {
		return latest;
	}

	public void refreshInBackground() {
		if (!refreshing.compareAndSet(false, true)) {
			return;
		}
		Thread refresh = new Thread(() -> {
			try {
				inventory();
			} catch (RuntimeException e) {
				System.err.println("[LocalModels] " + e.getMessage());
			} finally {
				refreshing.set(false);
			}
		}, "local-models-refresh");
		refresh.setDaemon(true);
		refresh.start();
	}

	/** Names for a Select input, one per line. Never blocks; a slightly stale list refreshes itself. */
	public String modelOptions() {
		if (System.currentTimeMillis() - latestMillis > OPTIONS_TTL_MILLIS) {
			refreshInBackground();
		}
		Inventory inventory = latest;
		return inventory == null ? "" : String.join("\n", refs(inventory));
	}

	/** Every installed model by name. Blocks. */
	public List<String> modelRefs() {
		return refs(inventory());
	}

	private static List<String> refs(Inventory inventory) {
		return inventory.models().stream().map(status -> status.model().ref()).sorted(String.CASE_INSENSITIVE_ORDER)
				.toList();
	}

	private ModelStatus status(LocalModel model, boolean local, boolean managed, long pending, MemoryStatus memory,
			PerformanceProfile profile, List<Held> loaded) {
		long required = footprints.required(model);
		boolean estimated = required > 0 && !footprints.isMeasured(model);
		boolean busy = isBusy(model.ref());
		if (model.state() != State.NOT_LOADED) {
			return new ModelStatus(model, required, estimated, busy, Fit.READY, "");
		}
		if (!local) {
			return new ModelStatus(model, required, estimated, busy, Fit.UNKNOWN, "Runs on another computer");
		}
		if (!model.canLoad()) {
			return new ModelStatus(model, required, estimated, busy, Fit.UNKNOWN,
					busy ? "Running" : "Loads when its node runs");
		}
		if (required <= 0) {
			return new ModelStatus(model, required, estimated, busy, Fit.UNKNOWN, "");
		}
		if (!managed) {
			return new ModelStatus(model, required, estimated, busy, Fit.READY, "");
		}
		Plan plan = LoadPlanner.plan(required, pending, memory, profile, loaded);
		return switch (plan.outcome()) {
		case FITS -> new ModelStatus(model, required, estimated, busy, Fit.READY, "");
		case UNLOAD_FIRST -> new ModelStatus(model, required, estimated, busy, Fit.UNLOADS_OTHERS,
				"Will unload " + String.join(", ", plan.unload().stream().map(Held::name).toList()));
		case WAIT_FOR_BUSY -> new ModelStatus(model, required, estimated, busy, Fit.WAITS_FOR_BUSY,
				"Needs a busy model to finish");
		case DOES_NOT_FIT -> new ModelStatus(model, required, estimated, busy, Fit.TOO_LARGE,
				required > profile.budgetBytes() ? "Too large for this computer" : "Not enough free memory");
		};
	}

	/** Recent automatic actions, newest first. */
	public List<String> activity() {
		synchronized (activity) {
			return List.copyOf(activity);
		}
	}

	private void record(String message) {
		System.out.println("[LocalModels] " + message);
		synchronized (activity) {
			activity.addFirst(message);
			while (activity.size() > ACTIVITY_LIMIT) {
				activity.removeLast();
			}
		}
	}

	// ---- The profile and settings ----

	public PerformanceProfile profile() {
		return PerformanceProfile.forMachine(recentMemory(), mode());
	}

	private MemoryStatus recentMemory() {
		MemoryStatus memory = cachedMemory;
		if (memory == null || System.currentTimeMillis() - cachedMemoryMillis > MEMORY_CACHE_MILLIS) {
			memory = memorySource.get();
			cachedMemory = memory;
			cachedMemoryMillis = System.currentTimeMillis();
		}
		return memory;
	}

	public boolean managed() {
		return settings().optBoolean(SETTING_MANAGED, true);
	}

	public PerformanceProfile.Mode mode() {
		return PerformanceProfile.Mode.parse(settings().optString(SETTING_MODE, ""));
	}

	public static String lmStudioUrl() {
		return configuredUrl(SETTING_LMSTUDIO_URL, LMStudioChatNode.DEFAULT_SERVER_URL);
	}

	public static String llamaServerUrl() {
		return configuredUrl(SETTING_LLAMACPP_URL, LlamaCppUtility.DEFAULT_HOST_URL);
	}

	private static String configuredUrl(String setting, String fallback) {
		String url = settings().optString(setting, "").trim();
		return url.isEmpty() ? fallback : url;
	}

	private static JSONObject settings() {
		return LoomSettings.loadOrCreate();
	}

	/** True for a server on this computer, whose models take this computer's memory. */
	public static boolean isLocalUrl(String url) {
		if (url == null || url.isBlank()) {
			return false;
		}
		String address = url.trim();
		try {
			String host = URI.create(address.contains("://") ? address : "http://" + address).getHost();
			return host != null && LOCAL_HOSTS.computeIfAbsent(host, LocalModelManager::isThisComputer);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static boolean isThisComputer(String host) {
		try {
			InetAddress address = InetAddress.getByName(host);
			return address.isLoopbackAddress() || address.isAnyLocalAddress()
					|| NetworkInterface.getByInetAddress(address) != null;
		} catch (UnknownHostException | SocketException e) {
			return false;
		}
	}

	// ---- Models Neu holds itself ----

	public void modelModuleFailure(String name) {
		record(name + " stopped. See the model node's error output.");
	}

	public void refreshModelFolders() {
		held.rescan();
		refreshInBackground();
	}

	public void register(HeldModel model) {
		held.register(model);
		synchronized (usageLock) {
			usage.computeIfAbsent(NeuModelsBackend.ID + ":" + model.repo(), ref -> new Usage()).lastUsedMillis = System
					.currentTimeMillis();
		}
	}

	public void unregister(HeldModel model) {
		held.unregister(model);
	}

	// ---- Keeping memory tidy between requests ----

	/** Starts the background check that frees idle models. Safe to call more than once. */
	public void startMaintenance() {
		if (!maintenanceStarted.compareAndSet(false, true)) {
			return;
		}
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "local-models-maintenance");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(() -> {
			try {
				maintain();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (RuntimeException e) {
				// A throw would silently cancel the schedule.
				System.err.println("[LocalModels] " + e.getMessage());
			}
		}, MAINTENANCE_SECONDS, MAINTENANCE_SECONDS, TimeUnit.SECONDS);
	}

	/**
	 * Ollama unloads idle models by itself, given the keep_alive set on each request;
	 * LM Studio and llama-server only do if told at launch, so Neu does it for them,
	 * and for workers that stay loaded by Neu's choice rather than the person's.
	 * Models Neu never used are left alone, since something else may want them.
	 */
	void maintain() throws InterruptedException {
		maintain(System.currentTimeMillis());
	}

	void maintain(long now) throws InterruptedException {
		synchronized (usageLock) {
			if (usage.isEmpty()) {
				return;
			}
		}
		if (!managed() || !admission.tryLock()) {
			return;
		}
		try {
			List<Scan> scans = scan(configuredBackends());
			MemoryStatus memory = memorySource.get();
			PerformanceProfile profile = PerformanceProfile.forMachine(memory, mode());
			long idleLimit = TimeUnit.MINUTES.toMillis(profile.idleMinutes());
			List<Held> loaded = new ArrayList<>(heldModels(scans, Set.of()));
			loaded.sort(Comparator.comparingLong(Held::lastUsedMillis));

			boolean pressure = memory.freeBytes() >= 0 && memory.freeBytes() < profile.reserveBytes() / 2;
			for (Held model : loaded) {
				if (model.busy() || model.pinned() || model.lastUsedMillis() == 0) {
					continue;
				}
				long idle = now - model.lastUsedMillis();
				String reason = null;
				if (pressure && idle > PRESSURE_MIN_IDLE_MILLIS) {
					reason = "because memory is low";
				} else if (idle > idleLimit && selfTimed(model)) {
					reason = "after " + profile.idleMinutes() + " idle minutes";
				}
				if (reason == null) {
					continue;
				}
				try {
					unloadNow(scans, model.ref());
					record("Unloaded " + model.name() + " " + reason + ".");
				} catch (IOException e) {
					record("Could not unload " + model.name() + ": " + e.getMessage());
				}
				// One at a time, so the next pass can see what that freed.
				if (pressure) {
					break;
				}
			}
		} finally {
			admission.unlock();
		}
	}

	private boolean selfTimed(Held model) {
		return model.ref().startsWith(LMStudioBackend.ID + ":") || model.ref().startsWith(LlamaServerBackend.ID + ":")
				|| held.unloadsWhenIdle(model.ref());
	}

	// ---- Internals ----

	private List<LocalModelBackend> configuredBackends() {
		return List.of(new OllamaBackend(LoomSettings.applyConfiguredOllamaUrl()),
				new LMStudioBackend(lmStudioUrl(), null), new LlamaServerBackend(llamaServerUrl(), null), held);
	}

	private LocalModelBackend backendFor(String id, String url, String apiKey) throws IOException {
		return switch (id) {
		case OllamaBackend.ID -> new OllamaBackend(url);
		case LMStudioBackend.ID -> new LMStudioBackend(url, apiKey);
		case LlamaServerBackend.ID -> new LlamaServerBackend(url, apiKey);
		case NeuModelsBackend.ID -> held;
		default -> throw new IOException("Unknown local model server: " + id);
		};
	}

	/** A node can point at a server other than the configured one, and that server counts too. */
	private static List<LocalModelBackend> withBackend(List<LocalModelBackend> backends, LocalModelBackend extra) {
		for (LocalModelBackend backend : backends) {
			if (backend.id().equals(extra.id()) && backend.url().equals(extra.url())) {
				return backends;
			}
		}
		List<LocalModelBackend> all = new ArrayList<>(backends);
		all.add(extra);
		return all;
	}

	private List<Scan> scan(Collection<LocalModelBackend> backends) {
		List<Scan> scans = new ArrayList<>();
		for (LocalModelBackend backend : backends) {
			try {
				List<LocalModel> models = backend.list();
				models.forEach(footprints::remember);
				scans.add(new Scan(backend, models, true, ""));
			} catch (LocalModelHttp.Failure e) {
				scans.add(new Scan(backend, List.of(), true, e.getMessage()));
			} catch (IOException e) {
				scans.add(new Scan(backend, List.of(), false, ""));
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				scans.add(new Scan(backend, List.of(), false, ""));
			}
		}
		return scans;
	}

	/** Finds the server holding a model named by a ref, or by a bare name. */
	private Scan scanHolding(String ref) {
		for (Scan scan : scan(configuredBackends())) {
			if (find(scan.models(), scan.backend().id(), idOf(ref)) != null
					&& (!hasBackendPrefix(ref) || ref.startsWith(scan.backend().id() + ":"))) {
				return scan;
			}
		}
		return null;
	}

	private static boolean hasBackendPrefix(String ref) {
		return List.of(OllamaBackend.ID, LMStudioBackend.ID, LlamaServerBackend.ID, NeuModelsBackend.ID).stream()
				.anyMatch(id -> ref.startsWith(id + ":"));
	}

	private static String idOf(String ref) {
		return hasBackendPrefix(ref) ? ref.substring(ref.indexOf(':') + 1) : ref;
	}

	private static LocalModel find(List<LocalModel> models, String backendId, String id) {
		String wanted = canonical(backendId, id);
		for (LocalModel model : models) {
			if (canonical(backendId, model.id()).equals(wanted)) {
				return model;
			}
		}
		return null;
	}

	private static String canonical(String backendId, String model) {
		return OllamaBackend.ID.equals(backendId) ? OllamaBackend.canonicalName(model) : model.trim();
	}

	private static String refFor(String backendId, String model) {
		return backendId + ":" + canonical(backendId, model);
	}

	private boolean countsHere(LocalModelBackend backend) {
		return backend.url().isEmpty() || isLocalUrl(backend.url());
	}

	private List<Held> heldModels(List<Scan> scans, Set<String> unloadFailed) {
		List<Held> loaded = new ArrayList<>();
		for (Scan scan : scans) {
			if (!countsHere(scan.backend())) {
				continue;
			}
			for (LocalModel model : scan.models()) {
				if (model.state() == State.NOT_LOADED) {
					continue;
				}
				String ref = model.ref();
				loaded.add(new Held(ref, model.name(), Math.max(0, footprints.required(model)), isBusy(ref),
						!model.canUnload() || unloadFailed.contains(ref), lastUsed(ref)));
			}
		}
		return loaded;
	}

	/** Memory promised to loads that the servers don't show yet. */
	private long pendingBytes(List<Scan> scans) {
		Set<String> visible = new HashSet<>();
		for (Scan scan : scans) {
			for (LocalModel model : scan.models()) {
				if (model.state() != State.NOT_LOADED) {
					visible.add(model.ref());
				}
			}
		}
		long pending = 0;
		synchronized (usageLock) {
			for (Map.Entry<String, Usage> entry : usage.entrySet()) {
				if (!visible.contains(entry.getKey())) {
					pending += entry.getValue().pendingBytes;
				}
			}
		}
		return pending;
	}

	private boolean isBusy(String ref) {
		return held.isBusy(ref) || hasLease(ref);
	}

	private boolean hasLease(String ref) {
		synchronized (usageLock) {
			Usage entry = usage.get(ref);
			return entry != null && entry.active > 0;
		}
	}

	private long lastUsed(String ref) {
		synchronized (usageLock) {
			Usage entry = usage.get(ref);
			return entry == null ? 0 : entry.lastUsedMillis;
		}
	}

	private Lease track(String ref, long pendingBytes) {
		synchronized (usageLock) {
			Usage entry = usage.computeIfAbsent(ref, key -> new Usage());
			entry.active++;
			entry.lastUsedMillis = System.currentTimeMillis();
			entry.pendingBytes += pendingBytes;
		}
		return new Lease(ref, pendingBytes);
	}

	private void release(String ref, long pendingBytes) {
		synchronized (usageLock) {
			Usage entry = usage.get(ref);
			if (entry != null) {
				entry.active--;
				entry.lastUsedMillis = System.currentTimeMillis();
				entry.pendingBytes -= pendingBytes;
			}
			usageLock.notifyAll();
		}
	}

	private static final DecimalFormat ONE_DECIMAL = new DecimalFormat("0.#", DecimalFormatSymbols.getInstance(Locale.ROOT));

	/** In the same 1024-based units the operating system reports memory in. */
	public static String formatBytes(long bytes) {
		double gigabytes = bytes / (1024.0 * 1024.0 * 1024.0);
		synchronized (ONE_DECIMAL) {
			if (gigabytes >= 1) {
				return ONE_DECIMAL.format(gigabytes) + " GB";
			}
			return Math.round(bytes / (1024.0 * 1024.0)) + " MB";
		}
	}
}
