package com.neoloom.project;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import com.neoloom.project.GitService.Branch;
import com.neoloom.project.GitService.Commit;
import com.neoloom.project.GitService.Status;

/**
 * The open project plus everything the project panel shows about it, kept
 * fresh on a background thread. The panel only ever reads the latest
 * {@link Snapshot}, so drawing never waits on git or the file system.
 */
public final class ProjectSession {
	private static final int HISTORY_LIMIT = 40;
	private static final int MAX_TREE_NODES = 4000;
	private static final Set<String> HIDDEN = Set.of(".git", ".DS_Store", "Thumbs.db", ".gitkeep");

	/** A file or folder in the project tree. Children are sorted folders-first. */
	public record FileNode(File file, String path, String name, boolean directory, List<FileNode> children) {
	}

	/** Everything the panel draws, taken at one moment. */
	public record Snapshot(boolean gitInstalled, Status status, List<Commit> history, List<Branch> branches,
			int stashes, Map<String, String> remotes, FileNode tree, List<StandardLibrary.Entry> library,
			List<ProjectDependencies.Dependency> dependencies, long takenAtMillis) {
	}

	/** Receives the outcome of user-triggered operations. */
	public interface Feedback {
		void error(String title, String message);

		default void info(String message) {
		}
	}

	@FunctionalInterface
	public interface Operation {
		void run(GitService git) throws Exception;
	}

	private final NeuProject project;
	private final GitService git;
	private final ExecutorService worker;
	private final AtomicBoolean refreshQueued = new AtomicBoolean();
	private volatile Snapshot snapshot;
	private volatile String busyLabel;
	private volatile long lastRefreshStart;
	private volatile boolean closed;
	private Feedback feedback = (title, message) -> System.err.println(title + ": " + message);

	public ProjectSession(NeuProject project) {
		this.project = project;
		this.git = new GitService(project.root());
		this.worker = Executors.newSingleThreadExecutor(runnable -> {
			Thread thread = new Thread(runnable, "neu-project-" + project.slug());
			thread.setDaemon(true);
			return thread;
		});
		snapshot = new Snapshot(GitService.available(), Status.notARepository(), List.of(), List.of(), 0, Map.of(),
				new FileNode(project.root(), "", project.name(), true, List.of()), List.of(), List.of(), 0);
		refresh();
	}

	public void setFeedback(Feedback feedback) {
		if (feedback != null) {
			this.feedback = feedback;
		}
	}

	public NeuProject project() {
		return project;
	}

	public GitService git() {
		return git;
	}

	public Snapshot snapshot() {
		return snapshot;
	}

	/** What a running operation is doing ("Pushing…"), or null when idle. */
	public String busyLabel() {
		return busyLabel;
	}

	public boolean isBusy() {
		return busyLabel != null;
	}

	/** Queues a refresh unless one is already waiting. */
	public void refresh() {
		if (closed || !refreshQueued.compareAndSet(false, true)) {
			return;
		}
		worker.execute(() -> {
			refreshQueued.set(false);
			doRefresh();
		});
	}

	/** Refreshes when the last refresh started more than {@code millis} ago. */
	public void refreshIfOlderThan(long millis) {
		if (System.currentTimeMillis() - lastRefreshStart > millis && !isBusy()) {
			refresh();
		}
	}

	/**
	 * Runs a git operation off the UI thread, then refreshes. Failures go to the
	 * feedback with git's message; {@code onSuccess} runs on the worker thread.
	 */
	public void perform(String label, Operation operation, Runnable onSuccess) {
		if (closed) {
			return;
		}
		worker.execute(() -> {
			busyLabel = label;
			try {
				operation.run(git);
				if (onSuccess != null) {
					onSuccess.run();
				}
			} catch (Exception e) {
				String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
				feedback.error(label.replace("…", ""), message);
			} finally {
				busyLabel = null;
				doRefresh();
			}
		});
	}

	public void perform(String label, Operation operation) {
		perform(label, operation, null);
	}

	/** Runs plain work (file copies, settings) on the same queue as git. */
	public void background(String label, Runnable work) {
		perform(label, ignored -> work.run(), null);
	}

	public void close() {
		closed = true;
		worker.shutdownNow();
	}

	private void doRefresh() {
		if (closed) {
			return;
		}
		lastRefreshStart = System.currentTimeMillis();
		try {
			project.reload();
		} catch (Exception ignored) {
			// A half-written project.json during a checkout; try again next time
		}
		boolean installed = GitService.available();
		Status status = Status.notARepository();
		List<Commit> history = List.of();
		List<Branch> branches = List.of();
		Map<String, String> remotes = Map.of();
		int stashes = 0;
		if (installed) {
			try {
				status = git.status();
				if (status.repository()) {
					history = git.log(HISTORY_LIMIT);
					branches = git.branches();
					remotes = git.remotes();
					stashes = git.stashCount();
				}
			} catch (Exception e) {
				// Keep showing the last good state; a lock file or a mid-rebase state is usually transient
				Snapshot previous = snapshot;
				status = previous.status();
				history = previous.history();
				branches = previous.branches();
				remotes = previous.remotes();
				stashes = previous.stashes();
			}
		}
		int[] budget = { MAX_TREE_NODES };
		FileNode tree = scan(project.root(), "", budget);
		List<StandardLibrary.Entry> library;
		try {
			library = StandardLibrary.entries(project);
		} catch (Exception e) {
			library = List.of();
		}
		List<ProjectDependencies.Dependency> dependencies;
		try {
			dependencies = ProjectDependencies.entries(project);
		} catch (Exception e) {
			dependencies = List.of();
		}
		snapshot = new Snapshot(installed, status, history, branches, stashes, remotes, tree, library,
				dependencies, System.currentTimeMillis());
	}

	private FileNode scan(File dir, String path, int[] budget) {
		File[] children = dir.listFiles();
		List<FileNode> nodes = new ArrayList<>();
		if (children != null) {
			Arrays.sort(children, (a, b) -> {
				if (a.isDirectory() != b.isDirectory()) {
					return a.isDirectory() ? -1 : 1;
				}
				return a.getName().compareToIgnoreCase(b.getName());
			});
			for (File child : children) {
				if (budget[0]-- <= 0) {
					break;
				}
				String name = child.getName();
				if (HIDDEN.contains(name) || name.endsWith(".partial")) {
					continue;
				}
				String childPath = path.isEmpty() ? name : path + "/" + name;
				if (child.isDirectory()) {
					nodes.add(scan(child, childPath, budget));
				} else {
					nodes.add(new FileNode(child, childPath, name, false, List.of()));
				}
			}
		}
		return new FileNode(dir, path, path.isEmpty() ? project.name() : dir.getName(), true, List.copyOf(nodes));
	}

	/** Convenience for callers that want a result back on the worker thread. */
	public void query(Operation operation, Consumer<Exception> onError) {
		worker.execute(() -> {
			try {
				operation.run(git);
			} catch (Exception e) {
				onError.accept(e);
			}
		});
	}
}
