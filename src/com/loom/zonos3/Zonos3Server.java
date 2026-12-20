package com.loom.zonos3;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import com.loom.NeuDistribution;
import com.loom.ModelStorage;
import com.loom.localmodels.HeldModel;
import com.loom.localmodels.LocalModelManager;

/**
 * The local ZONOS3-Mini speech server, one per Neu and shared by every Zonos3
 * node. {@code zonos3_setup.py} installs Zyphra's runtime on first use, keeps
 * the weights in Neu's model storage, and becomes the server; the nodes then
 * speak its HTTP API. Settings and the memory manager see it as a held model.
 */
public final class Zonos3Server implements HeldModel {
	/** Where the weights come from, and the name the model manager lists them under. */
	public static final String REPO = "Zyphra/ZONOS3-Mini";
	private static final Zonos3Server INSTANCE = new Zonos3Server();
	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();

	private volatile Process process;
	private volatile boolean starting;
	private String url;
	private String backend;
	private String python;
	private Path weights;
	private Set<String> features = Set.of();
	private final StringBuilder tail = new StringBuilder();
	private final AtomicInteger users = new AtomicInteger();
	private volatile Consumer<String> status = text -> {
	};

	static {
		Runtime.getRuntime().addShutdownHook(new Thread(INSTANCE::stop, "zonos3-unload"));
	}

	private Zonos3Server() {
	}

	public static Zonos3Server get() {
		return INSTANCE;
	}

	/** mlx on Apple Silicon, cuda on Linux with an NVIDIA GPU, otherwise null: nothing local can run it. */
	public static String localBackend() {
		String os = System.getProperty("os.name", "").toLowerCase();
		String arch = System.getProperty("os.arch", "").toLowerCase();
		if (os.contains("mac") && (arch.equals("aarch64") || arch.equals("arm64"))) {
			return "mlx";
		}
		if (os.contains("linux")) {
			try {
				Process probe = new ProcessBuilder("nvidia-smi", "-L").redirectErrorStream(true).start();
				probe.getInputStream().readAllBytes();
				if (probe.waitFor(10, TimeUnit.SECONDS) && probe.exitValue() == 0) {
					return "cuda";
				}
			} catch (IOException | InterruptedException noGpu) {
				// No NVIDIA driver.
			}
		}
		return null;
	}

	/**
	 * Marks one run as using the server and returns its address, starting it first
	 * if it is not running, or restarting it when the run needs weights the
	 * running one was started without. Follow with {@link #release}.
	 *
	 * @param needs    extra weights: reference, full-decoder, edit
	 * @param progress setup and loading messages
	 */
	public synchronized String acquire(String backend, String python, Set<String> needs, int timeoutSeconds,
			Consumer<String> progress, BooleanSupplier cancelled) throws IOException, InterruptedException {
		Path storage = ModelStorage.dir("huggingface");
		boolean running = process != null && process.isAlive();
		boolean usable = running && backend.equals(this.backend) && python.equals(this.python)
				&& storage.equals(weights) && features.containsAll(needs);
		if (!usable) {
			if (running && users.get() > 0) {
				throw new IOException("ZONOS3 is busy with another run that needs it as it is; try again when it finishes");
			}
			// Weights already loaded for other nodes stay available after the restart.
			Set<String> all = new TreeSet<>(needs);
			if (running && backend.equals(this.backend)) {
				all.addAll(features);
			}
			stop();
			starting = true; // not to be unloaded for being idle while it downloads and loads
			try {
				start(backend, python, storage, all, timeoutSeconds, progress, cancelled);
			} finally {
				starting = false;
			}
		}
		users.incrementAndGet();
		return url;
	}

	/** Ends a run; a server nobody asked to keep loaded stops when its last run does. */
	public synchronized void release(boolean keepLoaded) {
		if (users.decrementAndGet() <= 0 && !keepLoaded) {
			stop();
		}
	}

	private void start(String backend, String python, Path storage, Set<String> needs, int timeoutSeconds,
			Consumer<String> progress, BooleanSupplier cancelled) throws IOException, InterruptedException {
		Path root = NeuDistribution.dataDirectory("models/zonos3").toAbsolutePath();
		Path script = Files.createTempDirectory("neu-zonos3-").resolve("zonos3_setup.py");
		try (var in = Zonos3Server.class.getResourceAsStream("zonos3_setup.py")) {
			if (in == null) {
				throw new IOException("Missing packaged resource zonos3_setup.py");
			}
			Files.copy(in, script);
		}
		int port;
		try (ServerSocket free = new ServerSocket(0)) {
			port = free.getLocalPort();
		}
		ProcessBuilder builder = new ProcessBuilder(List.of(python, script.toString(), root.toString(), backend,
				Integer.toString(port), String.join(",", needs))).redirectErrorStream(true);
		builder.environment().put("PYTHONUNBUFFERED", "1");
		builder.environment().put("NEU_HF_HOME", storage.toString());
		status = progress;
		progress.accept("Preparing ZONOS3-Mini; the first run downloads its runtime and weights");
		synchronized (tail) {
			tail.setLength(0);
		}
		Process child = builder.start();
		child.getOutputStream().close();
		process = child;
		this.backend = backend;
		this.python = python;
		this.weights = storage;
		this.features = Set.copyOf(needs);
		this.url = "http://127.0.0.1:" + port;
		readOutput(child);
		LocalModelManager.get().register(this);

		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
		try {
			while (!healthy(url)) {
				if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
					throw new InterruptedException();
				}
				if (!child.isAlive()) {
					synchronized (tail) {
						throw new IOException("ZONOS3 could not start: " + tail.toString().trim());
					}
				}
				if (System.nanoTime() > deadline) {
					throw new IOException("ZONOS3 was not ready after " + timeoutSeconds
							+ " seconds; increase timeout-seconds for first-run downloads");
				}
				Thread.sleep(500);
			}
		} catch (IOException | InterruptedException | RuntimeException e) {
			stop();
			throw e;
		} finally {
			try {
				Files.deleteIfExists(script);
				Files.deleteIfExists(script.getParent());
			} catch (IOException ignored) {
				// A stray temporary file is harmless.
			}
		}
	}

	private void readOutput(Process child) {
		Thread reader = new Thread(() -> {
			try (var lines = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = lines.readLine()) != null) {
					if (line.startsWith("NEU_PROGRESS ")) {
						status.accept(line.substring(13));
						continue;
					}
					synchronized (tail) {
						tail.append(line).append('\n');
						if (tail.length() > 6000) {
							tail.delete(0, tail.length() - 6000);
						}
					}
				}
			} catch (IOException ignored) {
				// The server stopped.
			}
		}, "zonos3-output");
		reader.setDaemon(true);
		reader.start();
	}

	static boolean healthy(String url) throws InterruptedException {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/v2/health")).timeout(Duration.ofSeconds(5))
					.GET().build();
			return HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
		} catch (IOException notYet) {
			return false;
		}
	}

	/** Stops the server, releasing the model's memory. Safe to call at any time. */
	public synchronized void stop() {
		Process child = process;
		process = null;
		if (child == null) {
			return;
		}
		LocalModelManager.get().unregister(this);
		try {
			child.descendants().forEach(ProcessHandle::destroyForcibly);
		} catch (RuntimeException ignored) {
			// Sandboxed hosts may deny process enumeration. Still stop our child.
		} finally {
			child.destroyForcibly();
		}
	}

	/** The server's recent output, for explaining a failed request. */
	String recentOutput() {
		synchronized (tail) {
			return tail.toString().trim();
		}
	}

	// ---- As the model manager sees it ------------------------------------------------------

	@Override
	public String repo() {
		return REPO;
	}

	@Override
	public boolean busy() {
		return users.get() > 0 || starting;
	}

	@Override
	public ProcessHandle process() {
		Process child = process;
		return child == null ? null : child.toHandle();
	}

	@Override
	public boolean unload() {
		if (busy()) {
			return false;
		}
		stop();
		return true;
	}
}
