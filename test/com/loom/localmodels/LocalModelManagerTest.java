package com.loom.localmodels;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.loom.LoomSettings;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Graph;
import com.loom.graph.nodes.LMStudioChatNode;
import com.loom.graph.nodes.OllamaChatNode;
import com.loom.graph.nodes.OmniChatNode;
import com.loom.graph.nodes.UnloadAllLocalModelsNode;
import com.loom.graph.nodes.UnloadLocalModelNode;
import com.loom.localmodels.LocalModelManager.Fit;
import com.loom.localmodels.LocalModelManager.Inventory;
import com.loom.localmodels.LocalModelManager.Lease;
import com.loom.localmodels.LocalModelManager.ModelStatus;
import com.loom.localmodels.LocalModelManager.UnloadReport;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/** Runs the manager against fake servers that behave like the real ones. */
public final class LocalModelManagerTest {
	private static final long GIB = 1024L * 1024L * 1024L;
	/** 16 GB: 2.4 GB stays reserved, so 13.6 GB is available to models. */
	private static final long TOTAL = 16 * GIB;

	private static final Fleet fleet = new Fleet();
	private static LocalModelManager manager;

	@Test
	void regression() throws Exception {
		main(new String[] {});
	}

	public static void main(String[] args) throws Exception {
		Path appDirectory = Files.createTempDirectory("local-models-test-");
		System.setProperty("app.dir", appDirectory.toString());
		AppDirs.init("Neu");
		fleet.start();
		try {
			listsEveryServer();
			listsFixedLlamaServer();
			servesOptionsWithoutBlocking();
			fittingModelLoads();
			refusesWhatCanNeverFit();
			unloadsIdleModelToMakeRoom();
			neverUnloadsABusyModel();
			waitingCanBeCancelled();
			parallelLoadsCannotShareMemory();
			parallelRequestsShareOneLoad();
			refusalsReachChatNodes();
			otherAppsAreRespected();
			remoteServersAreLeftAlone();
			unreachableServersPassThrough();
			unmanagedPassesEverythingThrough();
			keepAliveIsRespected();
			learnsRealMemoryUse();
			loadButton();
			unloadReports();
			unloadNodes();
			maintenanceFreesIdleModels();
			heldModelsAreManaged();
			downloadedModelsAreListed();
			oneShotRunsMakeRoom();
			onlyMeasuredWorkersAreRefused();
			parallelWorkersDoNotShareMemory();
			selfCachedModelsUnloadWhenIdle();
			System.out.println("LocalModelManagerTest passed");
		} finally {
			fleet.stop();
		}
	}

	private static void listsEveryServer() {
		reset();
		fleet.ollama.install("small:latest", 2 * GIB);
		fleet.ollama.install("mid:latest", 8 * GIB);
		fleet.ollama.installCloud("cloudy:cloud");
		fleet.ollama.markLoaded("mid:latest", (long) (8.5 * GIB));
		fleet.lmStudio.install("qwen", 3 * GIB);
		fleet.lmStudio.markLoaded("qwen");
		fleet.llama.install("router-model");

		Inventory inventory = manager.inventory();
		check(inventory.backends().size() == 4, "Every server appears: " + inventory.backends());
		List<ModelStatus> models = inventory.models();
		check(find(inventory, "ollama:small:latest").model().diskBytes() == 2 * GIB, "Sizes are listed");
		check(find(inventory, "ollama:small:latest").model().state() == LocalModel.State.NOT_LOADED, "Status is listed");
		check(find(inventory, "ollama:mid:latest").model().isLoaded(), "Loaded models are marked");
		check(find(inventory, "ollama:mid:latest").model().memoryBytes() == (long) (8.5 * GIB), "Real memory shows");
		check(find(inventory, "ollama:mid:latest").model().gpuPercent() == 100, "GPU share shows");
		check(find(inventory, "lmstudio:qwen").model().isLoaded(), "LM Studio is listed");
		check(find(inventory, "llamacpp:router-model").model().canLoad(), "Router models can load");
		check(models.stream().noneMatch(status -> status.model().id().contains("cloud")),
				"Cloud models aren't local: " + models);
		check(inventory.loadedBytes() > 8 * GIB, "Loaded memory adds up: " + inventory.loadedBytes());
		check(find(inventory, "ollama:small:latest").fit() != Fit.TOO_LARGE, "Fit is worked out");

		fleet.ollama.down.set(true);
		Inventory unhappy = manager.inventory();
		check(unhappy.backends().get(0).running() && !unhappy.backends().get(0).note().isEmpty(),
				"A server in trouble says why");
		fleet.ollama.down.set(false);

		LoomSettings.updateAndApply(settings -> settings.put(LocalModelManager.SETTING_LMSTUDIO_URL, "http://127.0.0.1:1"));
		check(!manager.inventory().backends().get(1).running(), "A stopped server says so");
	}

	private static void listsFixedLlamaServer() throws Exception {
		reset();
		fleet.llama.fixedModel = "only-model.gguf";
		Inventory inventory = manager.inventory();
		ModelStatus fixed = find(inventory, "llamacpp:only-model.gguf");
		check(fixed.model().isLoaded() && !fixed.model().canUnload() && !fixed.model().canLoad(), "Single-model is fixed");
		check(fixed.model().diskBytes() == GIB, "Its size comes from meta");
		UnloadReport report = manager.unload("llamacpp:only-model.gguf");
		check(report.success() && report.summary().contains("restarted"), "It says why: " + report.summary());
		fleet.llama.fixedModel = null;
	}

	private static void servesOptionsWithoutBlocking() {
		reset();
		fleet.ollama.install("alpha:latest", GIB);
		fleet.lmStudio.install("beta", GIB);
		manager.inventory();
		String options = manager.modelOptions();
		check(options.contains("ollama:alpha:latest") && options.contains("lmstudio:beta"), "Options list refs: " + options);
		check(options.indexOf("lmstudio") < options.indexOf("ollama"), "Options are sorted: " + options);
	}

	private static void fittingModelLoads() throws Exception {
		reset();
		fleet.ollama.install("small:latest", 2 * GIB);
		JSONObject payload = new JSONObject().put("model", "small");
		try (Lease lease = manager.acquireOllama(fleet.ollama.url(), payload)) {
			check(payload.getString("keep_alive").endsWith("m"), "The profile sets how long it stays");
		}
		check(fleet.ollama.unloads.isEmpty(), "Nothing had to go");
	}

	private static void refusesWhatCanNeverFit() {
		reset();
		fleet.ollama.install("huge:latest", 20 * GIB);
		String message = refused("huge");
		check(message.contains("huge:latest") && message.contains("spare") && message.contains("smaller"),
				"The refusal explains itself: " + message);
		check(fleet.ollama.requests.stream().noneMatch(path -> path.equals("/api/generate")), "Nothing was sent to load");
	}

	private static void unloadsIdleModelToMakeRoom() throws Exception {
		reset();
		fleet.ollama.install("first:latest", 7 * GIB);
		fleet.ollama.install("second:latest", 7 * GIB);
		fleet.ollama.install("third:latest", GIB);
		loadThroughManager("first");
		Thread.sleep(5);
		loadThroughManager("third");
		Thread.sleep(5);

		check(find(manager.inventory(), "ollama:second:latest").fit() == Fit.UNLOADS_OTHERS, "The page warns first");
		check(find(manager.inventory(), "ollama:second:latest").fitNote().contains("first:latest"), "And names the model");

		try (Lease lease = manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "second"))) {
			check(fleet.ollama.unloads.equals(List.of("first:latest")), "The idle model went: " + fleet.ollama.unloads);
			check(fleet.ollama.isLoaded("third:latest"), "The model that didn't need to go stayed");
		}
		check(manager.activity().get(0).contains("to make room for second:latest"), "It's reported: " + manager.activity());
	}

	private static void neverUnloadsABusyModel() throws Exception {
		reset();
		fleet.ollama.install("busy:latest", 8 * GIB);
		fleet.ollama.install("next:latest", 8 * GIB);
		Lease busy = manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "busy"));
		fleet.ollama.markLoaded("busy:latest", 9 * GIB);

		CountDownLatch admitted = new CountDownLatch(1);
		AtomicReference<Exception> failure = new AtomicReference<>();
		Thread waiter = new Thread(() -> {
			try (Lease lease = manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "next"))) {
				admitted.countDown();
			} catch (Exception e) {
				failure.set(e);
			}
		});
		waiter.start();
		check(!admitted.await(1200, TimeUnit.MILLISECONDS), "It waits while the other model works");
		check(fleet.ollama.isLoaded("busy:latest") && fleet.ollama.unloads.isEmpty(), "The busy model is untouched");

		busy.close();
		check(admitted.await(5, TimeUnit.SECONDS), "It proceeds once the model is idle: " + failure.get());
		waiter.join();
		check(fleet.ollama.unloads.equals(List.of("busy:latest")), "The now-idle model made room");
	}

	private static void waitingCanBeCancelled() throws Exception {
		reset();
		fleet.ollama.install("busy:latest", 8 * GIB);
		fleet.ollama.install("next:latest", 8 * GIB);
		try (Lease busy = manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "busy"))) {
			fleet.ollama.markLoaded("busy:latest", 9 * GIB);
			try {
				manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "next"), () -> true).close();
				throw new AssertionError("A cancelled request must not be admitted");
			} catch (InterruptedException expected) {
				check("Stopped".equals(expected.getMessage()), "Stopped: " + expected.getMessage());
			}
		}
	}

	/** Two graph nodes starting together must not both pass while nothing shows as loaded yet. */
	private static void parallelLoadsCannotShareMemory() throws Exception {
		reset();
		fleet.ollama.install("left:latest", 8 * GIB);
		fleet.ollama.install("right:latest", 8 * GIB);
		Lease first = manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "left"));
		CountDownLatch admitted = new CountDownLatch(1);
		Thread second = new Thread(() -> {
			try (Lease lease = manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "right"))) {
				admitted.countDown();
			} catch (Exception e) {
				e.printStackTrace();
			}
		});
		second.start();
		check(!admitted.await(1200, TimeUnit.MILLISECONDS), "The second load waits for the first");
		first.close();
		check(admitted.await(5, TimeUnit.SECONDS), "Then it goes ahead");
		second.join();
	}

	/** Two nodes on one model must not wait on each other for memory only one load uses. */
	private static void parallelRequestsShareOneLoad() throws Exception {
		reset();
		fleet.ollama.install("shared:latest", 9 * GIB);
		try (Lease first = manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "shared"));
				Lease second = manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "shared"))) {
			check(fleet.ollama.unloads.isEmpty(), "Both are admitted straight away");
		}
	}

	/** A refused load has to reach the person, and nothing may reach the server. */
	private static void refusalsReachChatNodes() {
		reset();
		long impossible = 64L * 1024L * GIB;
		fleet.ollama.install("colossal:latest", impossible);
		fleet.lmStudio.install("colossal", impossible);
		Graph graph = new Graph();

		OllamaChatNode ollama = new OllamaChatNode(graph);
		ollama.setAttribute("model", "colossal");
		ollama.setAttribute("message", "hello");
		ollama.setAttribute("system", "");
		ollama.setAttribute("seed", -1);
		for (boolean stream : List.of(false, true)) {
			ollama.setAttribute("stream", stream);
			ollama.setAttribute("error", null);
			ollama.execute();
			String reported = String.valueOf(ollama.getAttribute("error").getValue());
			check(reported.contains("Not loading colossal:latest"), "Ollama Chat reports it: " + reported);
		}
		check(!fleet.ollama.requests.contains("/api/chat"), "Ollama was never asked to load it");

		OmniChatNode omni = new OmniChatNode(graph);
		omni.setAttribute("model", "colossal");
		omni.setAttribute("message", "hello");
		omni.execute();
		String error = String.valueOf(omni.getAttribute("error").getValue());
		check(error.contains("Not loading colossal:latest"), "Omni Chat reports it: " + error);

		LMStudioChatNode lmStudio = new LMStudioChatNode(graph);
		lmStudio.setAttribute("serverUrl", fleet.lmStudio.url());
		lmStudio.setAttribute("model", "colossal");
		lmStudio.setAttribute("message", "hello");
		lmStudio.execute();
		error = String.valueOf(lmStudio.getAttribute("error").getValue());
		check(error.contains("Not loading colossal"), "LM Studio Chat reports it: " + error);
		check(!fleet.lmStudio.requests.contains("/v1/chat/completions"), "LM Studio was never asked to load it");
	}

	private static void otherAppsAreRespected() {
		reset();
		fleet.ollama.install("mid:latest", 6 * GIB);
		fleet.otherAppsBytes = 10 * GIB;
		String message = refused("mid");
		check(message.contains("Close some apps"), "It says what to do: " + message);
		fleet.otherAppsBytes = 0;
	}

	private static void remoteServersAreLeftAlone() throws Exception {
		reset();
		check(LocalModelManager.isLocalUrl("http://localhost:11434"), "localhost is local");
		check(LocalModelManager.isLocalUrl("127.0.0.1:11434"), "A bare address is local");
		check(!LocalModelManager.isLocalUrl("http://gpu-box.invalid:11434"), "Another computer isn't");
		check(!LocalModelManager.isLocalUrl(""), "Blank isn't");

		JSONObject payload = new JSONObject().put("model", "huge");
		try (Lease lease = manager.acquireOllama("http://gpu-box.invalid:11434", payload)) {
			check(!payload.has("keep_alive"), "A remote server's settings are left alone");
		}
		JSONObject cloud = new JSONObject().put("model", "glm-5.2:cloud");
		try (Lease lease = manager.acquireOllama(fleet.ollama.url(), cloud)) {
			check(!cloud.has("keep_alive") && fleet.ollama.requests.isEmpty(), "Cloud models skip the check");
		}
	}

	private static void unreachableServersPassThrough() throws Exception {
		reset();
		fleet.ollama.down.set(true);
		manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "anything")).close();
		fleet.ollama.down.set(false);
		manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "not-installed")).close();
		fleet.llama.install("sized-unknown");
		manager.acquire("llamacpp", fleet.llama.url(), null, "sized-unknown", () -> false).close();
	}

	private static void unmanagedPassesEverythingThrough() throws Exception {
		reset();
		fleet.ollama.install("huge:latest", 20 * GIB);
		LoomSettings.updateAndApply(settings -> settings.put(LocalModelManager.SETTING_MANAGED, false));
		JSONObject payload = new JSONObject().put("model", "huge");
		manager.acquireOllama(fleet.ollama.url(), payload).close();
		check(!payload.has("keep_alive"), "Unmanaged, Neu leaves the request alone");
		LoomSettings.updateAndApply(settings -> settings.put(LocalModelManager.SETTING_MANAGED, true));
	}

	private static void keepAliveIsRespected() throws Exception {
		reset();
		fleet.ollama.install("small:latest", GIB);
		JSONObject payload = new JSONObject().put("model", "small").put("keep_alive", 0);
		manager.acquireOllama(fleet.ollama.url(), payload).close();
		check(payload.getInt("keep_alive") == 0, "A node's own keep_alive wins");
	}

	private static void learnsRealMemoryUse() throws Exception {
		reset();
		fleet.ollama.install("hungry:latest", 4 * GIB);
		long before = find(manager.inventory(), "ollama:hungry:latest").requiredBytes();
		check(find(manager.inventory(), "ollama:hungry:latest").estimated(), "First it's an estimate");

		fleet.ollama.markLoaded("hungry:latest", 11 * GIB);
		manager.inventory();
		fleet.ollama.unload("hungry:latest");
		ModelStatus learned = find(manager.inventory(), "ollama:hungry:latest");
		check(learned.requiredBytes() == 11 * GIB && before < 11 * GIB, "It remembers: " + learned);
		check(!learned.estimated(), "And stops calling it an estimate");

		fleet.ollama.install("hungry:latest", 5 * GIB);
		check(find(manager.inventory(), "ollama:hungry:latest").estimated(), "A replaced model starts over");

		Path file = Files.createTempDirectory("footprints-").resolve("footprints.json");
		ModelFootprints saved = new ModelFootprints(file);
		LocalModel loaded = new LocalModel("ollama", "m", "m", "", 100, 500, LocalModel.State.LOADED, 100, null, true, true);
		saved.remember(loaded);
		LocalModel later = new LocalModel("ollama", "m", "m", "", 100, -1, LocalModel.State.NOT_LOADED, -1, null, true, false);
		check(new ModelFootprints(file).required(later) == 500, "Measurements survive a restart");
		Files.writeString(file, "not json");
		check(new ModelFootprints(file).required(later) == ModelFootprints.estimate(100), "A bad file is only a miss");
	}

	private static void loadButton() throws Exception {
		reset();
		fleet.ollama.install("chat:latest", GIB);
		fleet.ollama.install("embedder:latest", GIB);
		fleet.ollama.embeddingOnly.add("embedder:latest");
		fleet.ollama.install("huge:latest", 20 * GIB);
		fleet.lmStudio.install("studio", GIB);
		fleet.llama.install("router", -1);

		manager.load("ollama:chat:latest");
		check(fleet.ollama.isLoaded("chat:latest"), "Ollama loads");
		manager.load("ollama:embedder:latest");
		check(fleet.ollama.isLoaded("embedder:latest"), "Embedding models load through embed");
		manager.load("lmstudio:studio");
		check(fleet.lmStudio.isLoaded("studio"), "LM Studio loads");
		manager.load("llamacpp:router");
		check(fleet.llama.isLoaded("router"), "llama-server loads");

		try {
			manager.load("ollama:huge:latest");
			throw new AssertionError("The button follows the same rule");
		} catch (LocalModelMemoryException expected) {
			check(!fleet.ollama.isLoaded("huge:latest"), "It wasn't loaded");
		}
		try {
			manager.load("ollama:missing");
			throw new AssertionError("Missing models fail");
		} catch (IOException expected) {
			check(expected.getMessage().contains("not installed"), expected.getMessage());
		}
	}

	private static void unloadReports() throws Exception {
		reset();
		fleet.ollama.install("one:latest", GIB);
		fleet.ollama.install("two:latest", GIB);
		fleet.lmStudio.install("studio", GIB);
		fleet.llama.install("router", -1);
		fleet.ollama.markLoaded("one:latest", GIB);
		fleet.ollama.markLoaded("two:latest", GIB);
		fleet.lmStudio.markLoaded("studio");
		fleet.lmStudio.markLoaded("studio");
		fleet.llama.markLoaded("router");

		UnloadReport single = manager.unload("ollama:one:latest");
		check(single.unloaded().equals(List.of("one:latest")) && fleet.ollama.isLoaded("two:latest"), "Unloads one model");
		check(manager.unload("two").unloaded().equals(List.of("two:latest")), "A bare name works");
		check(manager.unload("ollama:one").skipped().get(0).contains("was not loaded"), "Unloading twice is fine");
		check(!manager.unload("ollama:missing").success(), "A missing model fails");

		LoomComfyUI.COMFY_URL = fleet.comfy.url();
		UnloadReport all = manager.unloadAll();
		check(all.success() && all.unloaded().size() == 3, "Everything goes: " + all);
		check(all.unloaded().contains("ComfyUI models") && fleet.comfy.requests.contains("/free"), "ComfyUI too: " + all);
		check(!fleet.lmStudio.isLoaded("studio"), "Every LM Studio instance goes");
		check(!fleet.llama.isLoaded("router"), "Router models go");
		LoomComfyUI.COMFY_URL = "http://127.0.0.1:1";
		check(manager.unloadAll().summary().equals("No local models were loaded."), "Nothing left: " + manager.unloadAll());
	}

	private static void unloadNodes() {
		reset();
		// The nodes use the shared manager; what they share with it is the settings.
		Graph graph = new Graph();
		fleet.ollama.install("one:latest", GIB);
		fleet.ollama.install("two:latest", GIB);
		fleet.ollama.markLoaded("one:latest", GIB);
		fleet.ollama.markLoaded("two:latest", GIB);

		UnloadLocalModelNode node = new UnloadLocalModelNode(graph);
		check(LocalModelManager.MODEL_OPTION_SOURCE.equals(node.getAttribute("model").getOptionSource()), "It's a picker");
		node.setAttribute("model", "ollama:one:latest");
		node.execute();
		check(Boolean.TRUE.equals(node.getAttribute("success").getValue()), "Node succeeds");
		check(fleet.ollama.unloads.contains("one:latest") && fleet.ollama.isLoaded("two:latest"), "Only that model went");
		check(node.getAttribute("done").getValue() != null, "It signals done");

		UnloadLocalModelNode empty = new UnloadLocalModelNode(graph);
		empty.execute();
		check(empty.getAttribute("error").getValue() != null, "A blank picker reports an error");

		UnloadAllLocalModelsNode all = new UnloadAllLocalModelsNode(graph);
		all.execute();
		check(Boolean.TRUE.equals(all.getAttribute("success").getValue()), "Unload all succeeds");
		check(!fleet.ollama.isLoaded("two:latest"), "Everything went");
	}

	private static void maintenanceFreesIdleModels() throws Exception {
		reset();
		fleet.lmStudio.install("studio", GIB);
		fleet.ollama.install("chat:latest", GIB);
		fleet.lmStudio.markLoaded("studio");
		fleet.lmStudio.install("foreign", GIB);
		fleet.lmStudio.markLoaded("foreign");
		manager.acquire("lmstudio", fleet.lmStudio.url(), null, "studio", () -> false).close();

		manager.maintain();
		check(fleet.lmStudio.isLoaded("studio"), "A recently used model stays");

		long later = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(2);
		manager.maintain(later);
		check(!fleet.lmStudio.isLoaded("studio"), "An idle model goes");
		check(fleet.lmStudio.isLoaded("foreign"), "Something Neu never used stays");
		check(manager.activity().get(0).contains("idle minutes"), "It's reported: " + manager.activity());

		// Ollama times models out itself, so only low memory touches them.
		fleet.ollama.markLoaded("chat:latest", GIB);
		manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", "chat")).close();
		manager.maintain(later);
		check(fleet.ollama.isLoaded("chat:latest"), "Ollama's idle timing is its own");
		fleet.otherAppsBytes = 15 * GIB;
		manager.maintain(later);
		check(!fleet.ollama.isLoaded("chat:latest"), "Low memory frees idle models");
		fleet.otherAppsBytes = 0;
	}

	private static void heldModelsAreManaged() throws Exception {
		reset();
		AtomicBoolean busy = new AtomicBoolean(true);
		AtomicBoolean unloaded = new AtomicBoolean();
		fleet.addRepo("LiquidAI/LFM3-1.7B", 2_000_000);
		HeldModel worker = new HeldModel() {
			@Override public String repo() { return "LiquidAI/LFM3-1.7B"; }
			@Override public boolean busy() { return busy.get(); }
			@Override public ProcessHandle process() { return ProcessHandle.current(); }
			@Override public boolean unload() {
				if (busy.get()) return false;
				unloaded.set(true);
				manager.unregister(this);
				return true;
			}
		};
		manager.register(worker);
		ModelStatus listed = find(manager.inventory(), "neu:LiquidAI/LFM3-1.7B");
		check(listed.model().isLoaded() && listed.busy(), "Workers are listed and busy");
		check(listed.model().name().equals("LFM3-1.7B") && listed.model().details().equals("LiquidAI"), "Named plainly");
		check(listed.model().memoryBytes() > 0, "Worker memory is read from the process");

		UnloadReport refused = manager.unload("neu:LiquidAI/LFM3-1.7B");
		check(!refused.success() && !unloaded.get(), "A working model keeps running");
		busy.set(false);
		check(manager.unload("neu:LiquidAI/LFM3-1.7B").success() && unloaded.get(), "An idle one unloads");
		ModelStatus after = find(manager.inventory(), "neu:LiquidAI/LFM3-1.7B");
		check(!after.model().isLoaded() && after.fitNote().contains("when its node runs"), "It stays listed: " + after);
	}

	/** Everything downloaded shows up, whether or not it ever ran. */
	private static void downloadedModelsAreListed() throws Exception {
		reset();
		fleet.addRepo("facebook/sam3", 3_000_000);
		fleet.addRepo("prs-eth/marigold-depth-v1-1", 4_000_000);
		fleet.addRepo("tiny/configs-only", 1_000);
		Path folder = Files.createDirectories(fleet.hub.getParent().resolve("openpose"));
		Files.write(folder.resolve("pose.caffemodel"), new byte[5_000_000]);
		fleet.folders.add(new ModelFolders.Folder("openpose/coco", "OpenPose", folder));
		fleet.folders.add(new ModelFolders.Folder("missing/folder", "Missing", folder.resolve("nope")));
		manager = new LocalModelManager(fleet::memory, new ModelFootprints(null), 0, () -> List.of(fleet.hub.getParent()),
				() -> fleet.folders);

		Inventory inventory = manager.inventory();
		ModelStatus sam = find(inventory, "neu:facebook/sam3");
		check(sam.model().diskBytes() == 3_000_000 && sam.model().name().equals("sam3"), "SAM 3 is found: " + sam);
		check(!sam.model().canLoad() && !sam.model().canUnload(), "It has no buttons until it's loaded");
		check(find(inventory, "neu:prs-eth/marigold-depth-v1-1").model().diskBytes() == 4_000_000, "Marigold is found");
		ModelStatus pose = find(inventory, "neu:openpose/coco");
		check(pose.model().name().equals("OpenPose") && pose.model().diskBytes() == 5_000_000, "Folders count: " + pose);
		check(inventory.models().stream().noneMatch(m -> m.model().id().equals("tiny/configs-only")), "Configs aren't models");
		check(inventory.models().stream().noneMatch(m -> m.model().id().equals("missing/folder")), "Absent folders aren't");
		check(HuggingFaceCache.repoId("models--LiquidAI--LFM3-1.7B").equals("LiquidAI/LFM3-1.7B"), "Repo names decode");
		check(HuggingFaceCache.scan(List.of(Path.of("/no/such/cache"))).isEmpty(), "An unplugged drive is just empty");
		check(manager.modelOptions().contains("neu:facebook/sam3"), "They can be picked in the unload node");
	}

	/** A one-shot run loads and exits, so nothing but its lease shows it was there. */
	private static void oneShotRunsMakeRoom() throws Exception {
		reset();
		long weights = 7 * GIB;
		fleet.addRepo("LiquidAI/LFM3-VL-2B", weights);
		fleet.ollama.install("idle:latest", 8 * GIB);
		manager.load("ollama:idle");
		Thread.sleep(5);

		try (Lease run = manager.acquireWorker("LiquidAI/LFM3-VL-2B", () -> null, () -> false)) {
			check(fleet.ollama.unloads.equals(List.of("idle:latest")), "An idle model made room for the run");
			check(find(manager.inventory(), "neu:LiquidAI/LFM3-VL-2B").busy(), "The run shows as busy");
			check(find(manager.inventory(), "neu:LiquidAI/LFM3-VL-2B").fitNote().equals("Running"), "And says so");

			fleet.ollama.install("next:latest", 8 * GIB);
			check(find(manager.inventory(), "ollama:next:latest").fit() == Fit.WAITS_FOR_BUSY,
					"A chat model has to wait for the run: " + find(manager.inventory(), "ollama:next:latest"));
		}
		check(!find(manager.inventory(), "neu:LiquidAI/LFM3-VL-2B").busy(), "The run ended");
	}

	/** Neither disk size nor peak is a real requirement for these, so only the impossible is refused. */
	private static void onlyMeasuredWorkersAreRefused() throws Exception {
		reset();
		fleet.addRepo("big/model", 40 * GIB);
		fleet.addRepo("greedy/model", 3 * GIB);
		manager.acquireWorker("big/model", () -> null, () -> false).close();
		check(manager.activity().get(0).contains("may not fit"), "It says so: " + manager.activity());

		// The worker stands in for one that was measured at more than this computer can spare.
		ProcessHandle self = ProcessHandle.current();
		long before = NeuModelsBackend.residentBytes(self);
		check(before > 0, "A process can be measured: " + before);
		LocalModel measured = new LocalModel("neu", "big/model", "model", "", 40 * GIB, 20 * GIB, LocalModel.State.LOADED,
				-1, null, false, true);
		fleet.footprints.remember(measured);
		try {
			manager.acquireWorker("big/model", () -> null, () -> false).close();
			throw new AssertionError("A measured model past the whole budget is refused");
		} catch (LocalModelMemoryException expected) {
			check(expected.getMessage().contains("Not loading model"), expected.getMessage());
		}

		// As SAM 3 did: a peak above what's free now, but within what models can ever have.
		fleet.footprints.remember(new LocalModel("neu", "greedy/model", "model", "", 3 * GIB, 12 * GIB,
				LocalModel.State.LOADED, -1, null, false, true));
		fleet.otherAppsBytes = 9 * GIB;
		manager.acquireWorker("greedy/model", () -> null, () -> false).close();
		check(manager.activity().get(0).contains("Running model"), "It ran despite its peak: " + manager.activity());
		fleet.otherAppsBytes = 0;

		// A first run downloads its weights, so the model only exists once the run is over.
		try (Lease run = manager.acquireWorker("peak/model", ProcessHandle::current, () -> false)) {
			fleet.addRepo("peak/model", 2 * GIB);
		}
		check(!find(manager.inventory(), "neu:peak/model").estimated(), "The first run's peak isn't lost");
	}

	/** Two runs of one model are two processes, so unlike a server they don't share a load. */
	private static void parallelWorkersDoNotShareMemory() throws Exception {
		reset();
		fleet.addRepo("big/model", 9 * GIB);
		fleet.footprints.remember(new LocalModel("neu", "big/model", "model", "", 9 * GIB, 10 * GIB,
				LocalModel.State.LOADED, -1, null, false, true));
		Lease first = manager.acquireWorker("big/model", () -> null, () -> false);
		CountDownLatch admitted = new CountDownLatch(1);
		Thread second = new Thread(() -> {
			try (Lease lease = manager.acquireWorker("big/model", () -> null, () -> false)) {
				admitted.countDown();
			} catch (Exception e) {
				e.printStackTrace();
			}
		});
		second.start();
		check(!admitted.await(1200, TimeUnit.MILLISECONDS), "The second run waits for the first");
		first.close();
		check(admitted.await(5, TimeUnit.SECONDS), "Then it goes ahead");
		second.join();
	}

	/** SAM 3 and OpenPose stay loaded by their own choice, so idleness applies; keep-loaded is a request. */
	private static void selfCachedModelsUnloadWhenIdle() throws Exception {
		reset();
		AtomicBoolean poseLoaded = new AtomicBoolean(true);
		AtomicBoolean kept = new AtomicBoolean(true);
		fleet.addRepo("openpose/coco", 200_000_000);
		fleet.addRepo("LiquidAI/d1-3B", 2 * GIB);
		HeldModel inProcess = new HeldModel() {
			@Override public String repo() { return "openpose/coco"; }
			@Override public boolean loaded() { return poseLoaded.get(); }
			// As OpenPose and SAM 3 do: a model cached by a static field has only its leases to go on.
			@Override public boolean busy() { return manager.inUse(repo()); }
			@Override public ProcessHandle process() { return null; }
			@Override public boolean unload() {
				poseLoaded.set(false);
				return true;
			}
			@Override public boolean unloadsWhenIdle() { return true; }
		};
		HeldModel keepLoaded = new HeldModel() {
			@Override public String repo() { return "LiquidAI/d1-3B"; }
			@Override public boolean busy() { return false; }
			@Override public ProcessHandle process() { return kept.get() ? ProcessHandle.current() : null; }
			@Override public boolean unload() {
				kept.set(false);
				return true;
			}
		};
		manager.register(inProcess);
		manager.register(keepLoaded);
		check(find(manager.inventory(), "neu:openpose/coco").model().isLoaded(), "No process, still loaded");
		check(find(manager.inventory(), "neu:openpose/coco").model().memoryBytes() == -1, "It can't be measured");
		try (Lease run = manager.acquireWorker("openpose/coco", () -> null, () -> false)) {
			check(find(manager.inventory(), "neu:openpose/coco").busy(), "A lease makes it busy");
			manager.maintain(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(2));
			check(poseLoaded.get(), "It can't idle out mid-run");
		}

		manager.maintain();
		check(poseLoaded.get(), "A recently used model stays");
		long later = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(2);
		manager.maintain(later);
		check(!poseLoaded.get(), "An idle self-cached model goes");
		check(kept.get(), "keep-loaded means kept");

		fleet.otherAppsBytes = 15 * GIB;
		manager.maintain(later);
		check(!kept.get(), "Except when memory runs out");
		fleet.otherAppsBytes = 0;
	}

	// ---- Helpers ----

	private static void reset() {
		fleet.reset();
		fleet.footprints = new ModelFootprints(null);
		manager = new LocalModelManager(fleet::memory, fleet.footprints, 0, () -> List.of(fleet.hub.getParent()),
				() -> fleet.folders);
		LoomSettings.updateAndApply(settings -> settings.put("llm_server_url", fleet.ollama.url())
				.put(LocalModelManager.SETTING_LMSTUDIO_URL, fleet.lmStudio.url())
				.put(LocalModelManager.SETTING_LLAMACPP_URL, fleet.llama.url()));
	}

	private static void loadThroughManager(String model) throws Exception {
		manager.load("ollama:" + model);
	}

	private static String refused(String model) {
		try {
			manager.acquireOllama(fleet.ollama.url(), new JSONObject().put("model", model)).close();
		} catch (LocalModelMemoryException e) {
			return e.getMessage();
		} catch (Exception e) {
			throw new AssertionError(e);
		}
		throw new AssertionError(model + " should have been refused");
	}

	private static ModelStatus find(Inventory inventory, String ref) {
		for (ModelStatus status : inventory.models()) {
			if (status.model().ref().equals(ref)) {
				return status;
			}
		}
		throw new AssertionError(ref + " is not listed in " + inventory.models());
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	/** Every fake server, sharing one computer's memory the way real ones do. */
	private static final class Fleet {
		final FakeOllama ollama = new FakeOllama();
		final FakeLMStudio lmStudio = new FakeLMStudio();
		final FakeLlama llama = new FakeLlama();
		final FakeServer comfy = new FakeServer();
		final List<ModelFolders.Folder> folders = new CopyOnWriteArrayList<>();
		ModelFootprints footprints;
		Path hub;
		volatile long otherAppsBytes;

		/** Sparse, so tens of gigabytes of pretend weights take no space. */
		void addRepo(String repo, long bytes) throws IOException {
			Path blobs = Files.createDirectories(hub.resolve("models--" + repo.replace("/", "--")).resolve("blobs"));
			try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(blobs.resolve("weights").toFile(), "rw")) {
				file.setLength(bytes);
			}
		}

		void start() throws IOException {
			ollama.start();
			lmStudio.start();
			llama.start();
			comfy.route("/free", exchange -> comfy.reply(exchange, 200, ""));
			comfy.start();
		}

		void stop() {
			ollama.server.stop(0);
			lmStudio.server.stop(0);
			llama.server.stop(0);
			comfy.server.stop(0);
		}

		void reset() {
			ollama.reset();
			lmStudio.reset();
			llama.reset();
			comfy.requests.clear();
			otherAppsBytes = 0;
			folders.clear();
			try {
				hub = Files.createTempDirectory("hf-cache-").resolve("hub");
				Files.createDirectories(hub);
			} catch (IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		}

		MemoryStatus memory() {
			long used = otherAppsBytes + ollama.loadedBytes() + lmStudio.loadedBytes();
			return new MemoryStatus(TOTAL, Math.max(0, TOTAL - used), 0, 0, true, "");
		}
	}

	private static class FakeServer {
		HttpServer server;
		final List<String> requests = new CopyOnWriteArrayList<>();
		final AtomicBoolean down = new AtomicBoolean();
		private final Map<String, HttpHandler> routes = new ConcurrentHashMap<>();

		void route(String path, HttpHandler handler) {
			routes.put(path, handler);
		}

		void start() throws IOException {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(task -> {
				Thread thread = new Thread(task);
				thread.setDaemon(true);
				return thread;
			}));
			server.createContext("/", exchange -> {
				requests.add(exchange.getRequestURI().getPath());
				HttpHandler handler = routes.get(exchange.getRequestURI().getPath());
				if (down.get() || handler == null) {
					reply(exchange, down.get() ? 503 : 404, "{\"error\":\"not here\"}");
				} else {
					handler.handle(exchange);
				}
			});
			server.start();
		}

		String url() {
			return "http://127.0.0.1:" + server.getAddress().getPort();
		}

		void reply(HttpExchange exchange, int status, String body) throws IOException {
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
			if (bytes.length > 0) {
				exchange.getResponseBody().write(bytes);
			}
			exchange.close();
		}

		void reply(HttpExchange exchange, JSONObject body) throws IOException {
			reply(exchange, 200, body.toString());
		}

		JSONObject body(HttpExchange exchange) throws IOException {
			return new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	private static final class FakeOllama extends FakeServer {
		final Map<String, Long> installed = new ConcurrentHashMap<>();
		final List<String> cloud = new CopyOnWriteArrayList<>();
		final Map<String, Long> loaded = new ConcurrentHashMap<>();
		final List<String> embeddingOnly = new CopyOnWriteArrayList<>();
		final List<String> unloads = new CopyOnWriteArrayList<>();

		@Override
		void start() throws IOException {
			route("/api/tags", exchange -> {
				JSONArray models = new JSONArray();
				installed.forEach((name, size) -> models.put(new JSONObject().put("name", name).put("model", name)
						.put("size", size).put("details", new JSONObject().put("parameter_size", "4B"))
						.put("capabilities", new JSONArray().put("completion"))));
				cloud.forEach(name -> models.put(new JSONObject().put("name", name).put("model", name).put("size", 312)
						.put("remote_host", "https://ollama.com")));
				reply(exchange, new JSONObject().put("models", models));
			});
			route("/api/ps", exchange -> {
				JSONArray models = new JSONArray();
				loaded.forEach((name, size) -> models.put(new JSONObject().put("name", name).put("model", name)
						.put("size", size).put("size_vram", size).put("expires_at", "2030-01-01T00:00:00Z")));
				reply(exchange, new JSONObject().put("models", models));
			});
			route("/api/generate", exchange -> {
				JSONObject body = body(exchange);
				String model = canonical(body.getString("model"));
				if (body.has("keep_alive") && body.get("keep_alive").equals(0)) {
					unloads.add(model);
					unload(model);
					reply(exchange, new JSONObject().put("done_reason", "unload"));
				} else if (embeddingOnly.contains(model)) {
					reply(exchange, 400, "{\"error\":\"\\\"" + model + "\\\" does not support generate\"}");
				} else {
					markLoaded(model, installed.get(model) + GIB / 4);
					reply(exchange, new JSONObject().put("done", true));
				}
			});
			route("/api/embed", exchange -> {
				String model = canonical(body(exchange).getString("model"));
				markLoaded(model, installed.get(model) + GIB / 4);
				reply(exchange, new JSONObject().put("embeddings", new JSONArray()));
			});
			super.start();
		}

		private static String canonical(String model) {
			return model.contains(":") ? model : model + ":latest";
		}

		void reset() {
			installed.clear();
			cloud.clear();
			loaded.clear();
			embeddingOnly.clear();
			unloads.clear();
			requests.clear();
			down.set(false);
		}

		void install(String name, long size) {
			installed.put(name, size);
		}

		void installCloud(String name) {
			cloud.add(name);
		}

		void markLoaded(String name, long size) {
			loaded.put(name, size);
		}

		void unload(String name) {
			loaded.remove(name);
		}

		boolean isLoaded(String name) {
			return loaded.containsKey(name);
		}

		long loadedBytes() {
			return loaded.values().stream().mapToLong(Long::longValue).sum();
		}
	}

	private static final class FakeLMStudio extends FakeServer {
		final Map<String, Long> installed = new ConcurrentHashMap<>();
		final Map<String, List<String>> instances = new ConcurrentHashMap<>();

		@Override
		void start() throws IOException {
			route("/api/v1/models", exchange -> {
				JSONArray models = new JSONArray();
				installed.forEach((key, size) -> {
					JSONArray loaded = new JSONArray();
					for (String instance : instances.getOrDefault(key, List.of())) {
						loaded.put(new JSONObject().put("id", instance));
					}
					models.put(new JSONObject().put("type", "llm").put("key", key).put("display_name", key)
							.put("size_bytes", size).put("loaded_instances", loaded));
				});
				reply(exchange, new JSONObject().put("models", models));
			});
			route("/api/v1/models/load", exchange -> {
				markLoaded(body(exchange).getString("model"));
				reply(exchange, new JSONObject().put("status", "loaded"));
			});
			route("/api/v1/models/unload", exchange -> {
				String instance = body(exchange).getString("instance_id");
				instances.values().forEach(list -> list.remove(instance));
				reply(exchange, new JSONObject().put("instance_id", instance));
			});
			super.start();
		}

		void reset() {
			installed.clear();
			instances.clear();
			requests.clear();
		}

		void install(String key, long size) {
			installed.put(key, size);
		}

		void markLoaded(String key) {
			List<String> list = instances.computeIfAbsent(key, ignored -> new ArrayList<>());
			list.add(key + (list.isEmpty() ? "" : ":" + (list.size() + 1)));
		}

		boolean isLoaded(String key) {
			return !instances.getOrDefault(key, List.of()).isEmpty();
		}

		long loadedBytes() {
			long total = 0;
			for (Map.Entry<String, List<String>> entry : instances.entrySet()) {
				total += entry.getValue().size() * installed.getOrDefault(entry.getKey(), 0L);
			}
			return total;
		}
	}

	private static final class FakeLlama extends FakeServer {
		final Map<String, String> models = new ConcurrentHashMap<>();
		volatile String fixedModel;

		@Override
		void start() throws IOException {
			route("/props", exchange -> reply(exchange, fixedModel != null
					? new JSONObject().put("model_path", fixedModel).put("is_sleeping", false)
					: new JSONObject().put("role", "router")));
			route("/models", exchange -> {
				JSONArray data = new JSONArray();
				models.forEach((id, status) -> data.put(new JSONObject().put("id", id)
						.put("status", new JSONObject().put("value", status).put("args", new JSONArray()))));
				reply(exchange, new JSONObject().put("data", data));
			});
			route("/v1/models", exchange -> reply(exchange, new JSONObject().put("data",
					new JSONArray().put(new JSONObject().put("id", fixedModel).put("meta",
							new JSONObject().put("size", GIB))))));
			route("/models/load", exchange -> {
				String id = body(exchange).getString("model");
				models.put(id, "loading");
				reply(exchange, new JSONObject().put("success", true));
				Thread.ofPlatform().daemon().start(() -> {
					try {
						Thread.sleep(300);
					} catch (InterruptedException ignored) {
						return;
					}
					models.put(id, "loaded");
				});
			});
			route("/models/unload", exchange -> {
				models.put(body(exchange).getString("model"), "unloaded");
				reply(exchange, new JSONObject().put("success", true));
			});
			super.start();
		}

		void reset() {
			models.clear();
			fixedModel = null;
			requests.clear();
		}

		void install(String id) {
			models.put(id, "unloaded");
		}

		void install(String id, long ignoredSize) {
			install(id);
		}

		void markLoaded(String id) {
			models.put(id, "loaded");
		}

		boolean isLoaded(String id) {
			return "loaded".equals(models.get(id));
		}
	}
}
