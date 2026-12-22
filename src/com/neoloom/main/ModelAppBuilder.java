package com.neoloom.main;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.CliChatUtil;
import com.loom.modelmodules.ModelPackage;
import com.loom.modelmodules.ModelRelease;
import com.loom.modelmodules.ModelReview;
import com.loom.modelmodules.ModelRuntime;
import com.loom.modelmodules.ModelTrust;
import com.neoloom.main.NativeBuildService.BuildTarget;
import com.neoloom.main.NativeBuildService.HostPlatform;

/** Operates on serialized graph definitions only. No graph or adapter is executed during a build. */
final class ModelAppBuilder {
	private final JarOutputStream jar;
	private final Consumer<String> status;
	private final Map<String, ModelPackage> modules = new LinkedHashMap<>();
	private final JSONObject assets = new JSONObject();

	ModelAppBuilder(JarOutputStream jar, Consumer<String> status) {
		this.jar = jar;
		this.status = status;
	}

	void write(String graph, ModelBuildOptions options, Set<BuildTarget> targets, ModelTrust.Reviewer reviewer)
			throws IOException {
		try {
			collect(new JSONObject(graph), 0);
			if (modules.isEmpty()) return;
			if (options.dependencies()) {
				for (BuildTarget target : targets) {
					String platform = target == BuildTarget.CONTAINER ? "LINUX" : target.name();
					if (target != BuildTarget.JAR && !platform.equals(HostPlatform.current().name()))
						throw new IOException("Bundle Python on the target platform (" + platform + ") or disable Bundle dependencies.");
				}
			}
			if (options.review()) for (ModelPackage pack : modules.values()) {
				status.accept("Reviewing " + pack.id + " for export");
				ModelReview.reviewBuild(pack, reviewer, options.developerApproved());
			}
			JSONObject manifest = new JSONObject().put("graph", ModelPackage.hash(graph))
					.put("worker", ModelRelease.workerHash()).put("modules", new JSONArray(modules.keySet()))
					.put("approved", options.developerApproved()).put("weights", options.weights()).put("assets", assets);
			Path python = options.dependencies() ? bundlePython(manifest) : null;
			if (options.weights()) for (ModelPackage pack : modules.values()) {
				JSONObject variants = pack.json().getJSONObject("variants");
				for (String variant : variants.keySet()) {
					JSONArray files = variants.getJSONArray(variant);
					Path folder = null;
					for (Object value : files) {
						JSONObject file = (JSONObject) value;
						String hash = file.getString("sha256");
						if (file.has("inline") || assets.has("weights/" + hash)) continue;
						if (folder == null) folder = ModelRuntime.buildWeights(pack, variant,
								python == null ? null : python.toString(), status);
						status.accept("Bundling " + file.getString("path"));
						asset("weights/" + hash, folder.resolve(file.getString("path")), hash);
					}
				}
			}
			seal(manifest.toString());
		} catch (Exception failure) {
			if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
			throw new IOException("Model export failed: " + failure.getMessage(), failure);
		}
	}

	private void collect(JSONObject graph, int depth) {
		ModelPackage.require(depth < 128, "Module nesting too deep");
		for (Object value : graph.optJSONArray("nodes", new JSONArray())) {
			JSONObject node = (JSONObject) value;
			JSONObject props = node.optJSONObject("properties", new JSONObject());
			if ("com.loom.graph.nodes.ModelTaskNode".equals(node.optString("class"))) {
				ModelPackage pack = new ModelPackage(props.getJSONObject(ModelPackage.KEY));
				ModelPackage.require(pack.digest.equals(props.getString("digest")), "Regenerate changed module " + pack.id);
				modules.putIfAbsent(pack.digest, pack);
			}
			Object nested = props.opt("graph");
			if (nested instanceof JSONObject obj) collect(obj, depth + 1);
			else if (nested instanceof String text && text.stripLeading().startsWith("{"))
				collect(new JSONObject(text), depth + 1);
		}
	}

	private void asset(String name, Path path, String expected) throws Exception {
		jar.putNextEntry(new JarEntry(ModelRelease.ROOT + name));
		try (var stream = new DigestInputStream(Files.newInputStream(path), MessageDigest.getInstance("SHA-256"))) {
			stream.transferTo(jar);
			String hash = HexFormat.of().formatHex(stream.getMessageDigest().digest());
			if (expected != null && !expected.equals(hash)) throw new IOException("Changed asset " + path);
			assets.put(name, hash);
		}
		jar.closeEntry();
	}

	// Ephemeral key for internal integrity. Publisher identity belongs to the outer signed application.
	private void seal(String payload) throws Exception {
		var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
		var signer = Signature.getInstance("Ed25519");
		signer.initSign(pair.getPrivate());
		signer.update(payload.getBytes(StandardCharsets.UTF_8));
		var encoder = Base64.getEncoder();
		JSONObject envelope = new JSONObject().put("payload", payload)
				.put("key", encoder.encodeToString(pair.getPublic().getEncoded()))
				.put("signature", encoder.encodeToString(signer.sign()));
		jar.putNextEntry(new JarEntry(ModelRelease.ROOT + "release.json"));
		jar.write(envelope.toString().getBytes(StandardCharsets.UTF_8));
		jar.closeEntry();
	}

	private Path bundlePython(JSONObject manifest) throws Exception {
		Set<String> versions = new LinkedHashSet<>();
		Set<String> locks = new LinkedHashSet<>();
		for (ModelPackage pack : modules.values()) for (JSONObject profile : pack.profiles("auto").values()) {
			if (profile.has("python")) versions.add(profile.getString("python"));
			JSONArray requirements = profile.optJSONArray("requirements");
			if (requirements != null && !requirements.isEmpty()) locks.add(String.join("\n",
					requirements.toList().stream().map(Object::toString).toList()));
		}
		String version = versions.isEmpty() ? "3.12" : versions.iterator().next();
		if (versions.size() > 1 || !version.matches("3\\.[0-9]{1,2}"))
			throw new IOException("Select one Python 3 minor version for all matching profiles: " + versions);
		status.accept("Bundling Python " + version + " for " + ModelRelease.platform());
		String uv;
		try { uv = CliChatUtil.resolveExecutable("uv", "UV_CLI_PATH"); }
		catch (IOException missing) { throw new IOException("Install uv or set UV_CLI_PATH to bundle Python.", missing); }
		Path temp = Files.createTempDirectory("neu-python-build-");
		try {
			String[] find = {uv, "python", "find", "--no-config", "--offline", "--managed-python", version};
			Path python;
			try { python = Path.of(run(temp, find)).toRealPath(); }
			catch (IOException missing) {
				if (Boolean.getBoolean("neu.model.offline")) throw missing;
				run(temp, uv, "python", "install", "--no-config", version);
				python = Path.of(run(temp, find)).toRealPath();
			}
			boolean windows = HostPlatform.current() == HostPlatform.WINDOWS;
			Path base = windows ? python.getParent() : python.getParent().getParent();
			String executable = base.relativize(python).toString().replace('\\','/');
			manifest.put("python", "python/" + executable).put("platform", ModelRelease.platform());
			// Only ship the managed interpreter, shared libraries and standard library.
			try (var walk = Files.walk(base)) {
				for (Path path : walk.filter(Files::isRegularFile).toList()) {
					String name = base.relativize(path).toString().replace('\\','/');
					if (!name.equals(executable) && !name.startsWith("lib/") && !name.startsWith("Lib/")
							&& !name.startsWith("DLLs/") && !name.matches("[^/]+\\.dll") && !name.startsWith("LICENSE")) continue;
					if (name.contains("/site-packages/") || name.contains("/__pycache__/") || name.endsWith(".pyc")
							|| name.contains("/pkgconfig/") || name.endsWith(".a")) continue;
					if (!path.toRealPath().startsWith(base)) throw new IOException("External Python file " + name);
					asset("python/" + name, path, null);
				}
			}
			if (!locks.isEmpty()) {
				status.accept("Downloading pinned dependency wheels");
				Path wheels = Files.createDirectory(temp.resolve("wheels"));
				if (Boolean.getBoolean("neu.model.offline"))
					throw new IOException("Bundling pinned wheels requires an online build.");
				for (String lock : locks) {
					Files.writeString(temp.resolve("requirements.txt"), lock);
					run(temp, python.toString(), "-I", "-m", "pip", "--isolated", "--disable-pip-version-check",
							"download", "--require-hashes", "--only-binary=:all:", "-r", "requirements.txt", "-d", "wheels");
				}
				try (var files = Files.list(wheels)) {
					for (Path file : files.toList()) asset("wheels/" + file.getFileName(), file, null);
				}
			}
			return python;
		} finally {
			try (var paths = Files.walk(temp)) {
				for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
			}
		}
	}

	private static String run(Path dir, String... command) throws Exception {
		Path errors = dir.resolve("errors.txt");
		Process process = new ProcessBuilder(command).directory(dir.toFile()).redirectError(errors.toFile()).start();
		try {
			String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
			if (process.waitFor() != 0) throw new IOException("Python packaging failed. " + Files.readString(errors).strip());
			return result;
		} finally { process.destroy(); }
	}
}
