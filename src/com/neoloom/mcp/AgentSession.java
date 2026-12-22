package com.neoloom.mcp;

import java.io.File;
import java.util.Objects;

/**
 * One chat session with the AI agent, from the first message until the user
 * starts a new session.
 * <p>
 * The Claude Code config directory (CLAUDE_CONFIG_DIR) is bound on the first run
 * and cannot change until {@link #reset()}: a session's history, login and usage
 * belong to one Claude account, so switching mid-conversation would silently
 * continue it under another. {@link #begin(String)} enforces that binding on every run.
 */
public final class AgentSession {

	/** Thrown when a run asks for a different config dir than the session is bound to. */
	public static final class ConfigLockedException extends IllegalStateException {
		private static final long serialVersionUID = 1L;

		ConfigLockedException(String bound, String requested) {
			super("This session is using the Claude config " + describe(bound) + ". Start a new session to switch to "
					+ describe(requested) + ".");
		}
	}

	private boolean started;
	/** Normalized path, or "" for the CLI's default config. */
	private String claudeConfigDir = "";
	private int activeRuns;

	/**
	 * Marks the start of a run. The first run binds the session to
	 * {@code claudeConfigDir}; later runs must ask for the same one.
	 *
	 * @param claudeConfigDir requested CLAUDE_CONFIG_DIR, blank for the default
	 * @return the bound directory, or null for the default
	 * @throws ConfigLockedException if the session is bound to another directory
	 */
	public synchronized String begin(String claudeConfigDir) {
		bind(claudeConfigDir);
		activeRuns++;
		return boundClaudeConfigDir();
	}

	/** Restore a conversation's account without bringing an old run back to life. */
	public synchronized void bind(String claudeConfigDir) {
		String requested = normalizeConfigDir(claudeConfigDir);
		if (started && !Objects.equals(this.claudeConfigDir, requested)) {
			throw new ConfigLockedException(this.claudeConfigDir, requested);
		}
		started = true;
		this.claudeConfigDir = requested;
	}

	/** Marks the end of a run started with {@link #begin(String)}. */
	public synchronized void end() {
		activeRuns = Math.max(0, activeRuns - 1);
	}

	/**
	 * Starts a new session, releasing the config binding.
	 *
	 * @throws IllegalStateException while a run is still in progress
	 */
	public synchronized void reset() {
		if (activeRuns > 0) {
			throw new IllegalStateException("Stop the running agent before starting a new session.");
		}
		started = false;
		claudeConfigDir = "";
	}

	/** True once a run has bound the session's config. */
	public synchronized boolean isLocked() {
		return started;
	}

	/** The bound directory, or null for the CLI's default (or when nothing is bound yet). */
	public synchronized String boundClaudeConfigDir() {
		return claudeConfigDir.isEmpty() ? null : claudeConfigDir;
	}

	/** Absolute, normalized form of {@code path}; "" for blank (the CLI default). */
	public static String normalizeConfigDir(String path) {
		if (path == null || path.isBlank()) {
			return "";
		}
		return new File(path.trim()).getAbsoluteFile().toPath().normalize().toString();
	}

	private static String describe(String path) {
		return path == null || path.isEmpty() ? "(default)" : "\"" + path + "\"";
	}
}
