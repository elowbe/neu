package com.neoloom.project;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Version control for a project folder through the {@code git} command line.
 * Every method blocks, so call from a background thread. Failures surface as
 * {@link GitException} carrying git's own message, which is usually the most
 * helpful thing to show.
 */
public final class GitService {

	/** What happened to a path, collapsed to what the project panel shows. */
	public enum ChangeKind {
		MODIFIED("M"), ADDED("A"), DELETED("D"), RENAMED("R"), UNTRACKED("U"), CONFLICTED("!");

		public final String letter;

		ChangeKind(String letter) {
			this.letter = letter;
		}
	}

	/**
	 * One changed path. A file can have staged and unstaged changes at once;
	 * {@code staged} and {@code unstaged} describe each side (null when clean).
	 */
	public record Change(String path, String originalPath, ChangeKind staged, ChangeKind unstaged) {
		/** The kind to show when only one badge fits: the working tree wins. */
		public ChangeKind kind() {
			if (staged == ChangeKind.CONFLICTED || unstaged == ChangeKind.CONFLICTED) {
				return ChangeKind.CONFLICTED;
			}
			return unstaged != null ? unstaged : staged;
		}

		public boolean isStaged() {
			return staged != null;
		}

		public boolean isFullyStaged() {
			return staged != null && unstaged == null;
		}

		public String fileName() {
			int slash = path.lastIndexOf('/');
			return slash < 0 ? path : path.substring(slash + 1);
		}

		public String folder() {
			int slash = path.lastIndexOf('/');
			return slash < 0 ? "" : path.substring(0, slash);
		}
	}

	/** Branch and change summary from {@code git status}. */
	public record Status(boolean repository, String branch, String upstream, int ahead, int behind, boolean detached,
			boolean hasCommits, List<Change> changes, String operation) {
		public static Status notARepository() {
			return new Status(false, "", "", 0, 0, false, false, List.of(), "");
		}

		public boolean clean() {
			return changes.isEmpty();
		}

		public int stagedCount() {
			int count = 0;
			for (Change change : changes) {
				if (change.isStaged()) {
					count++;
				}
			}
			return count;
		}

		/** Change for a project-relative path, or null. */
		public Change changeFor(String path) {
			for (Change change : changes) {
				if (change.path().equals(path)) {
					return change;
				}
			}
			return null;
		}
	}

	public record Commit(String hash, String shortHash, String author, long epochSeconds, String subject,
			String refs) {
	}

	public record Branch(String name, boolean current, boolean remote, String upstream, String track) {
	}

	public static final class GitException extends IOException {
		private static final long serialVersionUID = 1L;

		public GitException(String message) {
			super(message);
		}
	}

	private record Result(int exitCode, String out, String err) {
		String message() {
			String text = (err.isBlank() ? out : err).strip();
			// Drop git's "hint:" lines, which talk about the command line
			StringBuilder kept = new StringBuilder();
			for (String line : text.split("\\R")) {
				if (!line.startsWith("hint:")) {
					if (kept.length() > 0) {
						kept.append('\n');
					}
					kept.append(line.replaceFirst("^(fatal|error): ", ""));
				}
			}
			return kept.length() == 0 ? "git exited with code " + exitCode : kept.toString();
		}
	}

	private static volatile String gitExecutable;
	private static volatile boolean searched;

	private final File root;

	public GitService(File root) {
		this.root = root;
	}

	// Discovery

	/** Path to git, or null when it is not installed. Cached after the first look. */
	public static String executable() {
		if (searched) {
			return gitExecutable;
		}
		synchronized (GitService.class) {
			if (!searched) {
				gitExecutable = findGit();
				searched = true;
			}
		}
		return gitExecutable;
	}

	public static boolean available() {
		return executable() != null;
	}

	private static String findGit() {
		boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
		String exe = windows ? "git.exe" : "git";
		List<String> candidates = new ArrayList<>();
		String path = System.getenv("PATH");
		if (path != null) {
			for (String entry : path.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
				if (!entry.isBlank()) {
					candidates.add(new File(entry, exe).getPath());
				}
			}
		}
		// Apps started from Finder or a shortcut get a minimal PATH
		if (windows) {
			for (String base : new String[] { System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)"),
					System.getenv("LOCALAPPDATA") + "\\Programs" }) {
				if (base != null) {
					candidates.add(base + "\\Git\\cmd\\git.exe");
				}
			}
		} else {
			candidates.addAll(List.of("/opt/homebrew/bin/git", "/usr/local/bin/git", "/usr/bin/git", "/bin/git"));
		}
		for (String candidate : candidates) {
			File file = new File(candidate);
			if (file.isFile() && (windows || file.canExecute())) {
				// /usr/bin/git on a Mac without developer tools is a stub that opens an installer
				if (probe(file.getPath())) {
					return file.getPath();
				}
			}
		}
		return null;
	}

	private static boolean probe(String git) {
		try {
			Process process = new ProcessBuilder(git, "--version").redirectErrorStream(true).start();
			if (!process.waitFor(5, TimeUnit.SECONDS)) {
				process.destroyForcibly();
				return false;
			}
			return process.exitValue() == 0;
		} catch (Exception e) {
			return false;
		}
	}

	public File root() {
		return root;
	}

	// Plumbing

	private Result run(int timeoutSeconds, String... args) throws GitException {
		String git = executable();
		if (git == null) {
			throw new GitException("Git is not installed. Install it from https://git-scm.com to use version control.");
		}
		List<String> command = new ArrayList<>();
		command.add(git);
		// Stable, script-friendly output regardless of the user's config
		command.add("-c");
		command.add("core.quotepath=false");
		command.add("-c");
		command.add("color.ui=false");
		Collections.addAll(command, args);
		ProcessBuilder builder = new ProcessBuilder(command).directory(root);
		Map<String, String> env = builder.environment();
		env.put("GIT_TERMINAL_PROMPT", "0");
		env.put("GIT_OPTIONAL_LOCKS", "0");
		env.put("LC_ALL", "C");
		if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")) {
			String path = env.getOrDefault("PATH", "");
			if (!path.contains("/opt/homebrew/bin")) {
				env.put("PATH", path + File.pathSeparator + "/opt/homebrew/bin" + File.pathSeparator + "/usr/local/bin");
			}
		}
		try {
			Process process = builder.start();
			process.getOutputStream().close();
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			ByteArrayOutputStream err = new ByteArrayOutputStream();
			Thread errPump = pump(process.getErrorStream(), err);
			Thread outPump = pump(process.getInputStream(), out);
			if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
				process.destroyForcibly();
				throw new GitException("git " + args[0] + " timed out after " + timeoutSeconds + " seconds");
			}
			outPump.join(2000);
			errPump.join(2000);
			return new Result(process.exitValue(), out.toString(StandardCharsets.UTF_8),
					err.toString(StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new GitException("Could not run git: " + e.getMessage());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new GitException("Interrupted while running git");
		}
	}

	private static Thread pump(InputStream in, ByteArrayOutputStream sink) {
		Thread thread = new Thread(() -> {
			try (in) {
				in.transferTo(sink);
			} catch (IOException ignored) {
			}
		}, "git-output");
		thread.setDaemon(true);
		thread.start();
		return thread;
	}

	private String require(int timeoutSeconds, String... args) throws GitException {
		Result result = run(timeoutSeconds, args);
		if (result.exitCode() != 0) {
			throw new GitException(result.message());
		}
		return result.out();
	}

	private String require(String... args) throws GitException {
		return require(30, args);
	}

	// Repository

	/** True when the project folder is the top of its own work tree. */
	public boolean isRepository() {
		if (!new File(root, ".git").exists()) {
			return false;
		}
		try {
			Result result = run(10, "rev-parse", "--is-inside-work-tree");
			return result.exitCode() == 0 && result.out().strip().equals("true");
		} catch (GitException e) {
			return false;
		}
	}

	/** {@code git init} on branch main, plus a first commit of the project layout. */
	public void init(boolean initialCommit) throws GitException {
		Result result = run(30, "init", "-b", "main");
		if (result.exitCode() != 0) {
			// git older than 2.28 has no -b
			require("init");
			run(10, "symbolic-ref", "HEAD", "refs/heads/main");
		}
		if (initialCommit) {
			require("add", "-A");
			commit("Create Neu project", false);
		}
	}

	public Status status() throws GitException {
		if (!isRepository()) {
			return Status.notARepository();
		}
		String out = require("status", "--porcelain=v2", "--branch", "--untracked-files=all", "-z");
		String branch = "";
		String upstream = "";
		int ahead = 0, behind = 0;
		boolean detached = false;
		boolean hasCommits = true;
		List<Change> changes = new ArrayList<>();
		String[] records = out.split("\0");
		for (int i = 0; i < records.length; i++) {
			String record = records[i];
			if (record.isEmpty()) {
				continue;
			}
			if (record.startsWith("# branch.oid ")) {
				hasCommits = !record.endsWith("(initial)");
			} else if (record.startsWith("# branch.head ")) {
				branch = record.substring("# branch.head ".length());
				detached = branch.equals("(detached)");
			} else if (record.startsWith("# branch.upstream ")) {
				upstream = record.substring("# branch.upstream ".length());
			} else if (record.startsWith("# branch.ab ")) {
				String[] parts = record.substring("# branch.ab ".length()).split(" ");
				ahead = Math.abs(parseInt(parts[0]));
				behind = parts.length > 1 ? Math.abs(parseInt(parts[1])) : 0;
			} else if (record.startsWith("1 ")) {
				// 1 XY sub mH mI mW hH hI path
				String[] parts = record.split(" ", 9);
				changes.add(change(parts[8], null, parts[1]));
			} else if (record.startsWith("2 ")) {
				// 2 XY sub mH mI mW hH hI Xscore path, then origPath as the next record
				String[] parts = record.split(" ", 10);
				String original = i + 1 < records.length ? records[++i] : null;
				changes.add(change(parts[9], original, parts[1]));
			} else if (record.startsWith("u ")) {
				String[] parts = record.split(" ", 11);
				changes.add(new Change(parts[10], null, ChangeKind.CONFLICTED, ChangeKind.CONFLICTED));
			} else if (record.startsWith("? ")) {
				changes.add(new Change(record.substring(2), null, null, ChangeKind.UNTRACKED));
			}
		}
		changes.sort((a, b) -> a.path().compareToIgnoreCase(b.path()));
		return new Status(true, branch, upstream, ahead, behind, detached, hasCommits, List.copyOf(changes),
				operation());
	}

	private static Change change(String path, String original, String xy) {
		return new Change(path, original, kind(xy.charAt(0)), kind(xy.charAt(1)));
	}

	private static ChangeKind kind(char code) {
		return switch (code) {
		case 'M', 'T' -> ChangeKind.MODIFIED;
		case 'A' -> ChangeKind.ADDED;
		case 'D' -> ChangeKind.DELETED;
		case 'R', 'C' -> ChangeKind.RENAMED;
		case 'U' -> ChangeKind.CONFLICTED;
		default -> null;
		};
	}

	/** A merge or rebase waiting on the user, or "" when none is in progress. */
	private String operation() {
		File git = new File(root, ".git");
		if (new File(git, "MERGE_HEAD").exists()) {
			return "merge";
		}
		if (new File(git, "rebase-merge").exists() || new File(git, "rebase-apply").exists()) {
			return "rebase";
		}
		if (new File(git, "CHERRY_PICK_HEAD").exists()) {
			return "cherry-pick";
		}
		if (new File(git, "REVERT_HEAD").exists()) {
			return "revert";
		}
		return "";
	}

	private static int parseInt(String text) {
		try {
			return Integer.parseInt(text.replace("+", ""));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	// Staging

	public void stage(List<String> paths) throws GitException {
		if (paths.isEmpty()) {
			return;
		}
		List<String> args = new ArrayList<>(List.of("add", "-A", "--"));
		args.addAll(paths);
		require(args.toArray(new String[0]));
	}

	public void stageAll() throws GitException {
		require("add", "-A");
	}

	public void unstage(List<String> paths) throws GitException {
		if (paths.isEmpty()) {
			return;
		}
		List<String> args = new ArrayList<>();
		if (hasHead()) {
			args.addAll(List.of("reset", "-q", "HEAD", "--"));
		} else {
			args.addAll(List.of("rm", "--cached", "-r", "-q", "--"));
		}
		args.addAll(paths);
		require(args.toArray(new String[0]));
	}

	public void unstageAll() throws GitException {
		if (hasHead()) {
			require("reset", "-q");
		} else {
			require("rm", "--cached", "-r", "-q", ".");
		}
	}

	/** Throws away working-tree changes; untracked files are deleted. */
	public void discard(List<Change> changes) throws GitException {
		List<String> tracked = new ArrayList<>();
		for (Change change : changes) {
			if (change.unstaged() == ChangeKind.UNTRACKED || change.staged() == ChangeKind.ADDED) {
				if (change.staged() == ChangeKind.ADDED) {
					run(10, "rm", "--cached", "-q", "--", change.path());
				}
				File file = new File(root, change.path());
				if (!file.delete() && file.exists()) {
					throw new GitException("Could not delete " + change.path());
				}
			} else {
				tracked.add(change.path());
				if (change.originalPath() != null) {
					tracked.add(change.originalPath());
				}
			}
		}
		if (!tracked.isEmpty()) {
			List<String> args = new ArrayList<>();
			if (hasHead()) {
				args.addAll(List.of("checkout", "-q", "HEAD", "--"));
			} else {
				args.addAll(List.of("checkout", "-q", "--"));
			}
			args.addAll(tracked);
			require(args.toArray(new String[0]));
		}
	}

	// Commits

	/**
	 * Commits what is staged. With {@code all}, stages every change first, so a
	 * commit with nothing staged takes everything, as people expect.
	 */
	public void commit(String message, boolean all) throws GitException {
		if (message == null || message.isBlank()) {
			throw new GitException("Write a commit message first.");
		}
		if (all) {
			stageAll();
		}
		ensureIdentity();
		require(60, "commit", "-q", "-m", message.strip());
	}

	/** Rewrites the last commit with the staged changes and a new message. */
	public void amend(String message) throws GitException {
		ensureIdentity();
		if (message == null || message.isBlank()) {
			require(60, "commit", "-q", "--amend", "--no-edit");
		} else {
			require(60, "commit", "-q", "--amend", "-m", message.strip());
		}
	}

	/** Moves the branch back one commit, keeping its changes in the working tree. */
	public void undoLastCommit() throws GitException {
		require("reset", "-q", "--soft", "HEAD~1");
	}

	public void revert(String hash) throws GitException {
		ensureIdentity();
		require(60, "revert", "--no-edit", hash);
	}

	private boolean hasHead() {
		try {
			return run(10, "rev-parse", "--verify", "-q", "HEAD").exitCode() == 0;
		} catch (GitException e) {
			return false;
		}
	}

	/**
	 * A first-time git user has no name or email and every commit fails. Fall
	 * back to a local identity so committing just works; the user can change it
	 * later with git config.
	 */
	private void ensureIdentity() throws GitException {
		Result name = run(10, "config", "user.name");
		Result email = run(10, "config", "user.email");
		if (name.exitCode() != 0 || name.out().isBlank()) {
			String user = System.getProperty("user.name", "Neu User");
			require("config", "user.name", user.isBlank() ? "Neu User" : user);
		}
		if (email.exitCode() != 0 || email.out().isBlank()) {
			String user = System.getProperty("user.name", "neu").replaceAll("[^A-Za-z0-9._-]", "");
			require("config", "user.email", (user.isBlank() ? "neu" : user) + "@localhost");
		}
	}

	public List<Commit> log(int limit) throws GitException {
		if (!hasHead()) {
			return List.of();
		}
		String out = require("log", "-n", String.valueOf(limit), "--date=unix",
				"--pretty=format:%H%x1f%h%x1f%an%x1f%at%x1f%s%x1f%D%x1e");
		List<Commit> commits = new ArrayList<>();
		for (String record : out.split("\u001e")) {
			String trimmed = record.strip();
			if (trimmed.isEmpty()) {
				continue;
			}
			String[] parts = trimmed.split("\u001f", -1);
			if (parts.length < 5) {
				continue;
			}
			long time = 0;
			try {
				time = Long.parseLong(parts[3]);
			} catch (NumberFormatException ignored) {
			}
			commits.add(new Commit(parts[0], parts[1], parts[2], time, parts[4], parts.length > 5 ? parts[5] : ""));
		}
		return commits;
	}

	/** Files a commit touched, as {@code status letter + tab + path} lines. */
	public List<String> filesInCommit(String hash) throws GitException {
		String out = require("show", "--name-status", "--pretty=format:", hash);
		List<String> files = new ArrayList<>();
		for (String line : out.split("\\R")) {
			if (!line.isBlank()) {
				files.add(line.strip());
			}
		}
		return files;
	}

	/** A file's content at HEAD, or null when it is new. */
	public String showAtHead(String path) throws GitException {
		Result result = run(15, "show", "HEAD:" + path);
		return result.exitCode() == 0 ? result.out() : null;
	}

	// Branches

	public List<Branch> branches() throws GitException {
		List<Branch> branches = new ArrayList<>();
		if (!hasHead()) {
			Status status = status();
			if (!status.branch().isBlank()) {
				branches.add(new Branch(status.branch(), true, false, "", ""));
			}
			return branches;
		}
		String out = require("for-each-ref", "--sort=-committerdate",
				"--format=%(HEAD)%1f%(refname)%1f%(refname:short)%1f%(upstream:short)%1f%(upstream:track)",
				"refs/heads", "refs/remotes");
		for (String line : out.split("\\R")) {
			String[] parts = line.split("\u001f", -1);
			if (parts.length < 5) {
				continue;
			}
			boolean remote = parts[1].startsWith("refs/remotes/");
			if (remote && parts[2].endsWith("/HEAD")) {
				continue;
			}
			branches.add(new Branch(parts[2], "*".equals(parts[0].strip()), remote, parts[3], parts[4]));
		}
		return branches;
	}

	public void checkout(String branch) throws GitException {
		require(60, "checkout", "-q", branch);
	}

	/** Checks out a remote branch as a local tracking branch. */
	public void checkoutRemote(String remoteBranch) throws GitException {
		int slash = remoteBranch.indexOf('/');
		String local = slash < 0 ? remoteBranch : remoteBranch.substring(slash + 1);
		require(60, "checkout", "-q", "-b", local, "--track", remoteBranch);
	}

	public void createBranch(String name, boolean switchTo) throws GitException {
		validateBranchName(name);
		if (switchTo) {
			require("checkout", "-q", "-b", name);
		} else {
			require("branch", name);
		}
	}

	public void createBranchAt(String name, String commit) throws GitException {
		validateBranchName(name);
		require("checkout", "-q", "-b", name, commit);
	}

	public void deleteBranch(String name, boolean force) throws GitException {
		require("branch", force ? "-D" : "-d", name);
	}

	public void renameBranch(String from, String to) throws GitException {
		validateBranchName(to);
		require("branch", "-m", from, to);
	}

	/** Merges {@code branch} into the current branch; conflicts are left for the user. */
	public String merge(String branch) throws GitException {
		ensureIdentity();
		Result result = run(120, "merge", "--no-edit", branch);
		if (result.exitCode() != 0) {
			String message = result.message() + "\n" + result.out();
			if (message.contains("CONFLICT")) {
				throw new GitException("Merge has conflicts. Resolve them, then commit — or abort the merge.");
			}
			throw new GitException(result.message());
		}
		return result.out().strip();
	}

	public void abortOperation(String operation) throws GitException {
		switch (operation) {
		case "merge" -> require("merge", "--abort");
		case "rebase" -> require("rebase", "--abort");
		case "cherry-pick" -> require("cherry-pick", "--abort");
		case "revert" -> require("revert", "--abort");
		default -> {
		}
		}
	}

	public void validateBranchName(String name) throws GitException {
		if (name == null || name.isBlank()) {
			throw new GitException("Branch name cannot be empty.");
		}
		Result result = run(10, "check-ref-format", "--branch", name.strip());
		if (result.exitCode() != 0) {
			throw new GitException("'" + name + "' is not a valid branch name.");
		}
	}

	// Stash

	public void stash(String message) throws GitException {
		require("stash", "push", "-u", "-m", message == null || message.isBlank() ? "Neu stash" : message);
	}

	public void stashPop() throws GitException {
		require(60, "stash", "pop");
	}

	public int stashCount() {
		try {
			Result result = run(10, "stash", "list");
			if (result.exitCode() != 0 || result.out().isBlank()) {
				return 0;
			}
			return result.out().strip().split("\\R").length;
		} catch (GitException e) {
			return 0;
		}
	}

	// Remotes

	public Map<String, String> remotes() throws GitException {
		Map<String, String> remotes = new LinkedHashMap<>();
		String out = require("remote", "-v");
		for (String line : out.split("\\R")) {
			String[] parts = line.split("\\s+");
			if (parts.length >= 2 && !remotes.containsKey(parts[0])) {
				remotes.put(parts[0], parts[1]);
			}
		}
		return remotes;
	}

	public void addRemote(String name, String url) throws GitException {
		if (url == null || url.isBlank()) {
			throw new GitException("Enter a remote URL.");
		}
		Map<String, String> existing = remotes();
		if (existing.containsKey(name)) {
			require("remote", "set-url", name, url.strip());
		} else {
			require("remote", "add", name, url.strip());
		}
	}

	public void fetch() throws GitException {
		require(180, "fetch", "--all", "--prune");
	}

	public void pull() throws GitException {
		ensureIdentity();
		require(300, "pull", "--no-rebase", "--no-edit");
	}

	/** Pushes the current branch, setting its upstream the first time. */
	public void push(Status status) throws GitException {
		if (status.upstream().isBlank()) {
			Map<String, String> remotes = remotes();
			if (remotes.isEmpty()) {
				throw new GitException("This project has no remote yet. Add one to push.");
			}
			String remote = remotes.containsKey("origin") ? "origin" : remotes.keySet().iterator().next();
			require(300, "push", "-u", remote, status.branch());
		} else {
			require(300, "push");
		}
	}

	public static String relativeTime(long epochSeconds) {
		long seconds = Math.max(0, System.currentTimeMillis() / 1000 - epochSeconds);
		if (seconds < 60) {
			return "now";
		}
		long minutes = seconds / 60;
		if (minutes < 60) {
			return minutes + "m";
		}
		long hours = minutes / 60;
		if (hours < 24) {
			return hours + "h";
		}
		long days = hours / 24;
		if (days < 30) {
			return days + "d";
		}
		long months = days / 30;
		if (months < 12) {
			return months + "mo";
		}
		return (days / 365) + "y";
	}
}
