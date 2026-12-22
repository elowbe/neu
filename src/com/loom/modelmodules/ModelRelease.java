package com.loom.modelmodules;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Set;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.NeuDistribution;
import com.loom.graph.Graph;

/** Export-only authority. Neither graphs nor project resources can supply a release. */
public final class ModelRelease {
	public static final String ROOT = "neu-models/";
	private final JSONObject assets;
	private final Set<Object> modules;
	private final boolean approved, weights;
	private final String executable;
	private Path runtime;
	private volatile Consumer<String> progress = s -> {};

	private ModelRelease(JSONObject data) {
		assets = data.getJSONObject("assets");
		modules = Set.copyOf(data.getJSONArray("modules").toList());
		approved = data.getBoolean("approved");
		weights = data.getBoolean("weights");
		executable = data.optString("python", "");
		if (!executable.isEmpty() && !platform().equals(data.getString("platform")))
			throw new IllegalStateException("Bundled Python requires " + data.getString("platform"));
	}

	public static String platform() {
		String os = System.getProperty("os.name");
		return (os.startsWith("Mac") ? "macos" : os.startsWith("Win") ? "windows" : "linux")
				+ "-" + System.getProperty("os.arch").replace("aarch64","arm64").replace("amd64","x64").replace("x86_64","x64");
	}

	public static String workerHash() throws IOException {
		try (InputStream in = ModelRelease.class.getResourceAsStream("worker.py")) {
			return ModelPackage.hash(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	public static ModelRelease read(String graph) {
		try (InputStream in = resource("release.json")) {
			if (in == null) return null;
			JSONObject envelope = new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
			var decoder = Base64.getDecoder();
			var key = new X509EncodedKeySpec(decoder.decode(envelope.getString("key")));
			var verifier = Signature.getInstance("Ed25519");
			verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(key));
			String payload = envelope.getString("payload");
			verifier.update(payload.getBytes(StandardCharsets.UTF_8));
			if (!verifier.verify(decoder.decode(envelope.getString("signature"))))
				throw new SecurityException("Invalid model release signature");
			JSONObject data = new JSONObject(payload);
			if (!ModelPackage.hash(graph).equals(data.getString("graph")) || !workerHash().equals(data.getString("worker")))
				throw new SecurityException("Model release integrity check failed");
			return new ModelRelease(data);
		} catch (Exception error) {
			throw new IllegalStateException("Cannot verify packaged models", error);
		}
	}

	private static InputStream resource(String name) {
		return ModelRelease.class.getResourceAsStream("/" + ROOT + name);
	}

	public void bind(Graph graph) { new ModelTrust.Scope("runtime", null, null, this).bind(graph); }
	public void onProgress(Consumer<String> listener) { progress = listener; }
	public void report(String message) { progress.accept(message); }
	boolean contains(ModelPackage pack) { return modules.contains(pack.digest); }
	boolean approved() { return approved; }
	boolean bundled() { return !executable.isEmpty(); }
	boolean weights() { return weights; }

	private void unpack(String name, Path dest) throws Exception {
		String expected = assets.getString(name);
		Files.createDirectories(dest.getParent());
		try (var stream = new DigestInputStream(resource(name), MessageDigest.getInstance("SHA-256"))) {
			Files.copy(stream, dest);
			if (!expected.equals(HexFormat.of().formatHex(stream.getMessageDigest().digest())))
				throw new SecurityException("Corrupt model asset " + name);
		}
	}

	// Use a stable interpreter path so the worker can reuse its pinned environments on later launches.
	synchronized Path python() throws Exception {
		if (runtime != null) return runtime.resolve(executable);
		report("Checking the app’s Python runtime…");
		Path store = NeuDistribution.dataDirectory("model-runtime/releases");
		Path dir = store.resolve(ModelPackage.hash(ModelPackage.canonical(assets)));
		try (FileChannel channel = FileChannel.open(store.resolve("runtime.lock"),
				StandardOpenOption.CREATE, StandardOpenOption.WRITE); var lock = channel.lock()) {
			if (Files.exists(dir)) verifyCache(dir);
			else {
				Path temp = Files.createTempDirectory(store, ".setup-");
				try {
					for (String name : assets.keySet()) {
						if (name.startsWith("weights/")) continue;
						Path dest = temp.resolve(name).normalize();
						if (!dest.startsWith(temp) || name.contains("\\") || name.contains(".."))
							throw new SecurityException("Invalid runtime path");
						unpack(name, dest);
					}
					if (!assets.has(executable) || !executable.startsWith("python/")
							|| !temp.resolve(executable).toFile().setExecutable(true, true))
						throw new IOException("Cannot start bundled Python");
					Files.move(temp, dir, StandardCopyOption.ATOMIC_MOVE);
				} finally { WorkerProcess.remove(temp); }
			}
			runtime = dir;
			return dir.resolve(executable);
		}
	}

	private void verifyCache(Path dir) throws Exception {
		int count = 0;
		try (var walk = Files.walk(dir)) {
			for (Path path : walk.toList()) {
				if (Files.isSymbolicLink(path)) throw new SecurityException("Unexpected link in " + dir);
				if (Files.isDirectory(path)) continue;
				String name = dir.relativize(path).toString().replace('\\','/');
				if (name.contains("/__pycache__/") && name.endsWith(".pyc")) {
					Files.delete(path);
					continue;
				}
				try (var in = new DigestInputStream(Files.newInputStream(path), MessageDigest.getInstance("SHA-256"))) {
					in.transferTo(OutputStream.nullOutputStream());
					if (name.startsWith("weights/") || !HexFormat.of().formatHex(in.getMessageDigest().digest()).equals(assets.optString(name)))
						throw new SecurityException("Changed runtime file " + path);
				}
				count++;
			}
		}
		if (count != assets.keySet().stream().filter(n -> !n.startsWith("weights/")).count())
			throw new SecurityException("Incomplete Python runtime in " + dir);
	}

	Path wheels() { return runtime.resolve("wheels"); }

	/** Called under the same cross-process installation lock as the worker. */
	void stageWeights(Path folder, JSONArray files) throws Exception {
		if (Files.exists(folder)) return; // Worker rechecks every cached file before loading.
		Path temp = Files.createTempDirectory(folder.getParent(), ".unpack-");
		try {
			for (Object value : files) {
				JSONObject item = (JSONObject) value;
				String path = item.getString("path");
				Path dest = temp.resolve(path);
				String hash = item.getString("sha256");
				if (item.has("inline")) {
					byte[] data = Base64.getDecoder().decode(item.getString("inline"));
					if (!hash.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data))))
						throw new SecurityException("Corrupt inline asset " + path);
					Files.createDirectories(dest.getParent());
					Files.write(dest, data);
				} else {
					report("Unpacking " + path);
					unpack("weights/" + hash, dest);
				}
			}
			Files.move(temp, folder, StandardCopyOption.ATOMIC_MOVE);
		} finally { WorkerProcess.remove(temp); }
	}
}
