package com.loom.modelmodules;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

import org.json.JSONObject;
import com.loom.NeuDistribution;

/** One process, one in-flight command. No shell or inherited Python search paths. */
final class WorkerProcess implements AutoCloseable {
	final Process child;
	private final BufferedWriter writer;
	private final BlockingQueue<String> messages = new ArrayBlockingQueue<>(64);
	private final Path dir;
	private volatile String diagnostic = "";

	WorkerProcess(String python, boolean prepare, boolean gated) throws IOException {
		this(python,prepare,gated,false);
	}

	WorkerProcess(String python, boolean prepare, boolean gated, boolean stdlibOnly) throws IOException {
		dir = Files.createTempDirectory(NeuDistribution.dataDirectory("model-runtime"), "worker-");
		try {
			Path script = dir.resolve("worker.py");
			try (InputStream source = WorkerProcess.class.getResourceAsStream("worker.py")) {
				Files.copy(Objects.requireNonNull(source, "Missing worker.py"), script);
			}
			ProcessBuilder builder = new ProcessBuilder(python, "-I", "-B", "-u").directory(dir.toFile());
			if (stdlibOnly) builder.command().add("-S");
			builder.command().add(script.toString());
			Set<String> allowed = Set.of("PATH","SYSTEMROOT","WINDIR","TEMP","TMP","TMPDIR","HOME","USERPROFILE",
					"LOCALAPPDATA","APPDATA","LANG","LC_ALL","SSL_CERT_FILE","CUDA_VISIBLE_DEVICES");
			Map<String,String> env = builder.environment();
			env.keySet().removeIf(key -> !allowed.contains(key.toUpperCase(Locale.ROOT)));
			if (prepare && gated && System.getenv("HF_TOKEN") != null) env.put("HF_TOKEN",System.getenv("HF_TOKEN"));
			if (!prepare) {
				env.put("HF_HUB_OFFLINE","1");
				env.put("TRANSFORMERS_OFFLINE","1");
			}
			child = builder.start();
		} catch (Exception ex) {
			remove(dir);
			throw ex;
		}
		writer = child.outputWriter(StandardCharsets.UTF_8);
		Thread.ofVirtual().start(() -> drain(child.errorReader(StandardCharsets.UTF_8),false));
		Thread.ofVirtual().start(() -> drain(child.inputReader(StandardCharsets.UTF_8),true));
	}

	private void drain(BufferedReader reader, boolean protocol) {
		try (reader) {
			String line;
			while ((line = reader.readLine()) != null) {
				if (protocol) {
					if (line.length() > 4_194_304) {
						diagnostic = "Model response exceeds 4 MiB";
						child.destroyForcibly();
						return;
					}
					if (!messages.offer(line, 10, TimeUnit.SECONDS)) {
						child.destroyForcibly();
						return;
					}
				} else if (!line.isBlank()) diagnostic = line.substring(0, Math.min(512,line.length()));
			}
		} catch (IOException ignored) {
			// Closing the process also closes its pipes.
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		} finally {
			if (protocol) messages.offer("");
		}
	}

	JSONObject call(JSONObject request, BooleanSupplier cancelled, Consumer<String> status) throws Exception {
		writer.write(request.toString());
		writer.newLine();
		writer.flush();
		long deadline = System.nanoTime() + TimeUnit.HOURS.toNanos(3);
		while (!cancelled.getAsBoolean()) {
			if (System.nanoTime() > deadline) throw new IOException("Model worker timed out");
			String line = messages.poll(100,TimeUnit.MILLISECONDS);
			if (line == null) continue;
			if (line.isEmpty()) throw new IOException("Model worker exited. " + diagnostic);
			JSONObject msg = new JSONObject(line);
			if (msg.has("error")) throw new IOException(msg.getString("error"));
			if (!msg.has("progress")) return msg;
			status.accept(msg.getString("progress"));
		}
		throw new InterruptedException("Model run cancelled");
	}

	@Override public void close() {
		List<ProcessHandle> tree = child.descendants().toList();
		try {
			writer.close();
			child.waitFor(500,TimeUnit.MILLISECONDS);
		} catch (IOException ignored) {
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} finally {
			tree.forEach(p -> { if (p.isAlive()) p.destroyForcibly(); });
			if (child.isAlive()) child.destroyForcibly();
			remove(dir);
		}
	}

	static void remove(Path dir) {
		try (var paths = Files.walk(dir)) {
			for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
		} catch (IOException ignored) {
			// Windows may still have an open file during process teardown.
		}
	}
}
