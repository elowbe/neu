package com.loom.modelmodules;

import static com.loom.modelmodules.ModelPackage.require;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.*;
import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.ModelStorage;
import com.loom.NeuDistribution;
import com.loom.localmodels.HeldModel;
import com.loom.localmodels.LocalModelManager;

/** Shared workers outlive a graph instance only when explicitly retained. */
public final class ModelRuntime {
	private static final Map<String, Slot> slots = new ConcurrentHashMap<>();
	private static final ReentrantLock installing = new ReentrantLock();
	private static int active;
	static {
		Runtime.getRuntime().addShutdownHook(new Thread(() -> slots.values().forEach(Slot::stop), "model-shutdown"));
	}

	private ModelRuntime() {}

	/** Called with the storage monitor held, before switching roots. */
	public static void beforeMove() throws IOException {
		if (active > 0) throw new IOException("Wait for active model modules before moving storage");
		slots.values().forEach(Slot::unload);
		slots.clear();
	}

	private static final class Slot implements HeldModel {
		final String repo;
		final ReentrantLock lock = new ReentrantLock();
		volatile WorkerProcess worker;
		volatile boolean ready;
		String device;
		Slot(String repo) { this.repo = repo; }

		@Override public String repo() { return repo; }
		@Override public boolean busy() { return lock.isLocked(); }
		@Override public ProcessHandle process() {
			WorkerProcess w = worker;
			return w == null ? null : w.child.toHandle();
		}
		@Override public boolean loaded() { return ready && HeldModel.super.loaded(); }
		@Override public boolean unload() {
			if (!lock.tryLock()) return false;
			try { stop(); return true; }
			finally { lock.unlock(); }
		}
		void stop() {
			ready = false;
			WorkerProcess old = worker;
			worker = null;
			if (old != null) {
				LocalModelManager.get().unregister(this);
				old.close();
			}
		}
	}

	private static void waitFor(ReentrantLock lock, BooleanSupplier cancelled) throws InterruptedException {
		while (!cancelled.getAsBoolean()) if (lock.tryLock(100, TimeUnit.MILLISECONDS)) return;
		throw new InterruptedException("Cancelled");
	}

	/** Resolve only exact PyPI wheels and public Hugging Face metadata, never repository commands. */
	public static JSONObject resolve(JSONObject args, BooleanSupplier cancelled) throws Exception {
		ModelReview.policy();
		JSONArray packages = args.optJSONArray("packages", new JSONArray());
		require(packages.length() <= 64, "Too many dependencies");
		for (Object item : packages)
			require(item instanceof String name && name.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]*==[a-zA-Z0-9][a-zA-Z0-9_.+-]*"),
					"Expected name==version");
		JSONObject job = new JSONObject().put("mode","resolve").put("packages",packages);
		if (args.has("repo")) {
			String repo = args.getString("repo"), revision = args.optString("revision","main");
			require(repo.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]*/[a-zA-Z0-9_-][a-zA-Z0-9_.-]*")
					&& revision.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]*"), "Invalid model repository or revision");
			JSONArray paths = args.getJSONArray("paths");
			require(paths.length() > 0 && paths.length() <= 128, "Choose 1 to 128 files");
			for (Object path : paths) require(path instanceof String s && ModelPackage.safePath(s), "Invalid model path");
			job.put("repo",repo).put("revision",revision).put("paths",paths);
		} else require(!packages.isEmpty(), "Supply packages or a model repository");
		try (WorkerProcess worker = new WorkerProcess(python(),true,false)) {
			return worker.call(job,cancelled,s -> {});
		}
	}

	private static String python() {
		return System.getProperty("neu.python", System.getProperty("os.name").startsWith("Win") ? "python" : "python3");
	}

	static String plan(ModelPackage pack, String variant, String device) throws IOException {
		pack.json().getJSONObject("variants").getJSONArray(variant);
		return plan(variant,pack.devices(device),python(),localFolder(pack,variant));
	}

	private static String plan(String variant, List<String> devices, String python, String local) {
		return variant + " • " + devices + " • " + python + " • " + (local == null ? "Model Storage" : local);
	}

	private static String localFolder(ModelPackage pack, String variant) throws IOException {
		String local = System.getProperty("neu.model.folder." + pack.id + "." + variant);
		return local == null ? null : Path.of(local).toRealPath().toString();
	}

	public static Map<String,Object> execute(ModelPackage pack, String operation, Map<String,Object> args,
			BooleanSupplier cancelled, Consumer<String> status) throws Exception {
		return execute(pack, operation, args, cancelled, status, ModelTrust.STANDALONE);
	}

	public static Map<String,Object> execute(ModelPackage pack, String operation, Map<String,Object> args,
			BooleanSupplier cancelled, Consumer<String> status, ModelTrust.Scope scope) throws Exception {
		require(Set.of("prepare","load","infer").contains(operation), "Bad operation");
		JSONObject json = pack.json();
		String variant = (String) args.getOrDefault("variant",pack.defaultVariant());
		JSONArray files = json.getJSONObject("variants").getJSONArray(variant);
		Map<String,JSONObject> profiles = pack.profiles((String) args.getOrDefault("device","auto"));
		List<String> devices = List.copyOf(profiles.keySet());
		String local = localFolder(pack,variant);
		ModelRelease release = scope.release();
		if (release != null && !release.contains(pack)) release = null;
		boolean bundled = release != null && release.bundled() && System.getProperty("neu.python") == null;
		String python = bundled ? "bundled Python" : python();
		String plan = plan(variant,devices,python,local);
		if (operation.equals("infer")) for (var port : pack.inputs) port.check(args.getOrDefault(port.name(),port.fallback()));
		status.accept("Reviewing " + pack.id);
		if (release != null && release.approved() && local == null && System.getProperty("neu.python") == null)
			ModelReview.policy();
		else ModelReview.check(pack, variant, plan, cancelled, scope, status);
		if (cancelled.getAsBoolean()) throw new InterruptedException("Cancelled");
		if (bundled) {
			python = release.python().toString();
			plan = plan(variant, devices, python, local);
		}
		String key = ModelPackage.hash(ModelPackage.canonical(files) + "\n" + local);
		String identity = ModelPackage.hash(pack.digest + "\n" + plan);
		String repo = "model-modules/" + identity;
		String name = pack.id + " " + json.getString("version") + " / " + variant;
		synchronized (ModelStorage.class) { active++; }
		try {
			Slot slot = slots.computeIfAbsent(repo, Slot::new);
			waitFor(slot.lock, cancelled);
			try {
				boolean warm = slot.loaded();
				if (!warm) slot.stop();
				JSONObject setup = null;
				if (!warm || operation.equals("prepare")) {
					Path directory = ModelStorage.dir("model-modules");
					require(!Files.isSymbolicLink(directory),"Model directory cannot be a symbolic link");
					Path folder = directory.resolve(key);
					JSONObject job = new JSONObject().put("mode","prepare").put("folder",folder.toString())
							.put("envs",NeuDistribution.dataDirectory("model-runtime/envs").toString())
							.put("profiles",profiles).put("devices",devices)
							.put("ref",identity).put("offline",Boolean.getBoolean("neu.model.offline")).put("name",name).put("files",files).put("local",local);
					if (bundled) job.put("wheels", release.wheels().toString());
					status.accept("Preparing " + name);
					setup = prepare(python, job, cancelled, status, release);
					if (!warm) slot.device = setup.getString("device");
					LocalModelManager.get().refreshModelFolders();
				}
				Map<String,Object> result = new LinkedHashMap<>();
				result.put("model-ref","neu:" + repo);
				result.put("device-used",slot.device);
				if (operation.equals("prepare")) {
					result.put("model-folder",setup.getString("folder"));
					result.put("downloaded-bytes",setup.getDouble("downloaded"));
					result.put("status","Prepared");
					return result;
				}
				LocalModelManager manager = LocalModelManager.get();
				try (var lease = manager.acquireWorker(repo,slot::process,cancelled)) {
					if (!warm) {
						status.accept("Loading " + name + " on " + slot.device);
						WorkerProcess worker = new WorkerProcess(setup.getString("python"), false, false,
								profiles.get(slot.device).optJSONArray("requirements", new JSONArray()).isEmpty());
						slot.worker = worker;
						JSONObject context = new JSONObject().put("folder",setup.getString("folder"))
								.put("variant",variant).put("device",slot.device).put("precision",
										profiles.get(slot.device).optString("precision","float32"));
						JSONObject response = worker.call(new JSONObject().put("mode","load").put("task",pack.task)
								.put("context",context).put("helpers",json.optJSONObject("helpers")).put("adapter",json.getString("adapter")),cancelled,status);
						require(response.getBoolean("ready"), "Model failed to load");
						slot.ready = true;
						manager.register(slot);
						manager.refreshInBackground();
						worker.child.onExit().thenRunAsync(() -> {
							slot.lock.lock();
							try { if (slot.worker == worker) slot.stop(); }
							finally { slot.lock.unlock(); }
						});
					}
					if (operation.equals("infer")) {
						status.accept("Running " + pack.task + " on " + slot.device);
						result.putAll(infer(slot.worker,pack,args,cancelled,status));
						if (!warm && !Boolean.TRUE.equals(args.get("keep-loaded"))) slot.stop();
					}
					result.put("status",operation.equals("load") ? "Loaded" : "Complete");
					return result;
				} catch (Exception failure) {
					slot.stop();
					throw failure;
				}
			} catch (Exception failure) {
				LocalModelManager.get().modelModuleFailure(name);
				throw failure;
			} finally { slot.lock.unlock(); }
		} finally {
			synchronized (ModelStorage.class) { active--; }
		}
	}

	/** Stage only declared files through the normal downloader. Never import the adapter during export. */
	public static Path buildWeights(ModelPackage pack, String variant, String interpreter, Consumer<String> status)
			throws Exception {
		JSONArray files = pack.json().getJSONObject("variants").getJSONArray(variant);
		String local = localFolder(pack, variant);
		String key = ModelPackage.hash(ModelPackage.canonical(files) + "\n" + local);
		Path folder = ModelStorage.dir("model-modules").resolve(key);
		JSONObject job = new JSONObject().put("mode","prepare").put("folder", folder.toString())
				.put("envs","").put("profiles", new JSONObject().put("cpu", new JSONObject()))
				.put("devices", List.of("cpu")).put("ref",pack.digest).put("name",pack.id)
				.put("offline",Boolean.getBoolean("neu.model.offline")).put("files",files).put("local",local);
		return Path.of(prepare(interpreter == null ? python() : interpreter, job, () -> false, status, null).getString("folder"));
	}

	private static JSONObject prepare(String python, JSONObject job, BooleanSupplier cancelled,
			Consumer<String> status, ModelRelease release) throws Exception {
		waitFor(installing,cancelled);
		try (FileChannel channel = FileChannel.open(NeuDistribution.dataDirectory("model-runtime").resolve("install.lock"),
				StandardOpenOption.CREATE,StandardOpenOption.WRITE)) {
			FileLock lock;
			while ((lock = channel.tryLock()) == null) {
				if (cancelled.getAsBoolean()) throw new InterruptedException("Cancelled");
				Thread.sleep(100);
			}
			boolean gated = false;
			for (Object obj : job.getJSONArray("files")) if (((JSONObject) obj).has("repo")) gated = true;
			try (FileLock held = lock; WorkerProcess process = new WorkerProcess(python,true,gated)) {
				if (release != null && release.weights() && !job.has("local"))
					release.stageWeights(Path.of(job.getString("folder")), job.getJSONArray("files"));
				return process.call(job,cancelled,status);
			}
		} finally { installing.unlock(); }
	}

	private static Map<String,Object> infer(WorkerProcess process, ModelPackage pack, Map<String,Object> args,
			BooleanSupplier cancelled, Consumer<String> status) throws Exception {
		Path dir = Files.createTempDirectory("neu-inference-").toRealPath();
		try {
			JSONObject inputs = new JSONObject();
			for (var port : pack.inputs) {
				Object value = port.check(args.getOrDefault(port.name(),port.fallback()));
				if (value instanceof BufferedImage image) {
					Path file = dir.resolve(port.name() + ".png");
					if (!ImageIO.write(image,"png",file.toFile())) throw new IOException("Cannot stage image");
					value = file.toString();
				} else if (port.spec().optBoolean("integer")) value = ((Number) value).longValue();
				inputs.put(port.name(),value);
			}
			String id = UUID.randomUUID().toString();
			JSONObject response = process.call(new JSONObject().put("id",id).put("inputs",inputs)
					.put("output",dir.toString()),cancelled,status);
			require(id.equals(response.getString("id")), "Mismatched inference response");
			JSONObject outputs = response.getJSONObject("outputs");
			Map<String,Object> result = new LinkedHashMap<>();
			for (var port : pack.outputs) {
				Object value = outputs.get(port.name());
				if (port.type() == BufferedImage.class) {
					Path file = dir.resolve((String) value).toRealPath();
					require(file.startsWith(dir) && Files.isRegularFile(file) && Files.size(file) <= 256L*1024*1024,
							"Invalid model output file");
					value = ImageIO.read(file.toFile());
				}
				result.put(port.name(),port.check(value));
			}
			return result;
		} finally { WorkerProcess.remove(dir); }
	}
}
