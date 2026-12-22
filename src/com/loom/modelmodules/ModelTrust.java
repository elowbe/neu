package com.loom.modelmodules;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.loom.graph.Graph;

/** Host-supplied authority. Never read scope, review settings or grants from a model graph. */
public final class ModelTrust {
	private static final String CONTEXT = "neu.model.review";
	public enum Decision { CANCEL, ONCE, SESSION, PROJECT, AGENT }

	public interface Reviewer {
		String name();
		String identity();
		default boolean localOnly() { return false; }
		/** Null only for a complete, affirmative review. Otherwise give the user the reason. */
		String scan(ModelPackage pack, BooleanSupplier cancelled) throws Exception;
	}

	public record Scope(String id, Path project, Reviewer reviewer, ModelRelease release) {
		public Scope(String id, Path project, Reviewer reviewer) { this(id, project, reviewer, null); }
		public void bind(Graph graph) { graph.runContext.put(CONTEXT, this); }
		public static Scope from(Graph graph) {
			return graph.runContext.get(CONTEXT) instanceof Scope scope ? scope : STANDALONE;
		}
	}

	static final Scope STANDALONE = new Scope("runtime", null, null);

	public static Scope scope(Path project, String graph, Reviewer reviewer) {
		if (project != null) {
			try {
				Path dir = project.toRealPath();
				var attrs = Files.readAttributes(dir, BasicFileAttributes.class);
				if (attrs.isDirectory()) {
					String id = ModelPackage.hash("project\n" + dir + "\n" + attrs.fileKey());
					return new Scope(id, dir, reviewer);
				}
			} catch (IOException unavailable) {
				// Missing or inaccessible projects cannot inherit a persistent grant.
			}
		}
		return new Scope(ModelPackage.hash("graph\n" + graph), null, reviewer);
	}

	// The plan includes the interpreter, device order, variant and local storage override.
	// A code edit alone does not change the set of declared installs and downloads.
	static String boundary(ModelPackage pack, String plan) {
		JSONObject json = pack.json();
		JSONObject sources = new JSONObject(json, "profiles", "variants", "source", "commit");
		return ModelPackage.hash("v1\n" + ModelPackage.canonical(sources) + "\n" + plan);
	}

	private record Module(String scope, String id) {}
	private record Scan(String reviewer, String boundary, String digest, String reason) {}
	private final Map<Module, String> sessions = new HashMap<>();
	private final Map<Module, Scan> scans = new HashMap<>();

	private Path file(Scope scope) {
		return AppDirs.path("model-trust", scope.id() + ".txt").toPath();
	}

	private Set<String> saved(Scope scope) throws IOException {
		if (scope.project() == null || !Files.exists(file(scope))) return new HashSet<>();
		Path path = file(scope);
		if (Files.isSymbolicLink(path.getParent()) || path.getParent().toRealPath().startsWith(scope.project())
				|| Files.isSymbolicLink(path) || Files.size(path) > 1024 * 1024)
			throw new IOException("Invalid trust file");
		return new HashSet<>(Files.readAllLines(path));
	}

	synchronized boolean trusted(Scope scope, ModelPackage pack, String boundary) {
		if (boundary.equals(sessions.get(new Module(scope.id(), pack.id)))) return true;
		try { return saved(scope).contains(boundary); }
		catch (IOException unavailable) { return false; }
	}

	synchronized void grant(Scope scope, ModelPackage pack, String boundary, Decision decision) throws IOException {
		Module module = new Module(scope.id(), pack.id);
		if (decision == Decision.PROJECT) {
			if (scope.project() == null) throw new IOException("Open a saved project to remember trust");
			Path path = file(scope);
			Files.createDirectories(path.getParent());
			if (Files.isSymbolicLink(path.getParent()) || path.getParent().toRealPath().startsWith(scope.project()))
				throw new IOException("Trust must be stored outside the project");
			Set<String> grants = saved(scope);
			grants.add(boundary);
			Path temp = Files.createTempFile(path.getParent(), "trust-", ".tmp");
			try {
				Files.write(temp, grants);
				Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			} finally { Files.deleteIfExists(temp); }
		} else if (decision == Decision.SESSION) {
			sessions.put(module, boundary);
		} else if (decision == Decision.AGENT && scope.reviewer() != null) {
			scans.put(module, new Scan(scope.reviewer().identity(), boundary, null, null));
			return;
		} else return;
		scans.remove(module);
	}

	synchronized boolean automatic(Scope scope, ModelPackage pack, String boundary) {
		Scan scan = scans.get(new Module(scope.id(), pack.id));
		return scan != null && scope.reviewer() != null && scan.reviewer.equals(scope.reviewer().identity())
				&& scan.boundary.equals(boundary);
	}

	String review(Scope scope, ModelPackage pack, BooleanSupplier cancelled) throws Exception {
		Module module = new Module(scope.id(), pack.id);
		Scan current;
		synchronized (this) {
			current = scans.get(module);
			if (current == null) return "Agent review was reset.";
			if (pack.digest.equals(current.digest)) return current.reason;
		}
		String reason = scope.reviewer().scan(pack, cancelled);
		ModelReview.checkActive(cancelled);
		synchronized (this) {
			if (scans.get(module) != current) return "Agent review was reset.";
			scans.put(module, new Scan(current.reviewer, current.boundary, pack.digest, reason));
		}
		return reason;
	}

	synchronized void clearAll() throws IOException {
		sessions.clear();
		scans.clear();
		Path folder = AppDirs.path("model-trust").toPath();
		if (!Files.isDirectory(folder) || Files.isSymbolicLink(folder)) return;
		try (var grants = Files.newDirectoryStream(folder)) {
			for (Path path : grants)
				if (path.getFileName().toString().matches("[a-f0-9]{64}\\.txt") && Files.isRegularFile(path))
					Files.deleteIfExists(path);
		}
	}

	synchronized void clear(Scope scope) throws IOException {
		sessions.keySet().removeIf(key -> key.scope.equals(scope.id()));
		scans.keySet().removeIf(key -> key.scope.equals(scope.id()));
		if (scope.project() != null && !Files.isSymbolicLink(file(scope).getParent())) Files.deleteIfExists(file(scope));
	}
}
