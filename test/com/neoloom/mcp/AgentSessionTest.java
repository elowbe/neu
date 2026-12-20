package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.loom.CliChatUtil;
import com.loom.graph.Graph;

/** Checks that a session's Claude config cannot change until a new session starts. */
public final class AgentSessionTest {

	@Test
	void regression() throws Exception {
		Path work = Files.createDirectory(Path.of(System.getProperty("java.io.tmpdir"), "neu-session-" + System.nanoTime()));
		Path first = Files.createDirectory(work.resolve("first"));
		Path second = Files.createDirectory(work.resolve("second"));

		AgentSession session = new AgentSession();
		check(!session.isLocked(), "a new session starts unlocked");

		check(first.toString().equals(session.begin(first.toString())), "first run binds the requested dir");
		session.end();
		check(session.isLocked(), "the first run locks the session");

		// The same dir spelled differently is still the same dir.
		session.begin(first.resolve("../first").toString() + "/");
		session.end();

		expectLocked(session, second.toString());
		expectLocked(session, null);

		session.reset();
		check(!session.isLocked(), "reset starts a new session");
		check(session.begin(null) == null, "a blank dir binds the CLI default");
		session.end();
		expectLocked(session, first.toString());

		session.reset();
		session.begin(second.toString());
		try {
			session.reset();
			throw new AssertionError("reset must be refused while a run is active");
		} catch (IllegalStateException expected) {
			// A run is in flight.
		}
		session.end();
		session.reset();

		// The CLI child environment.
		check(CliChatUtil.claudeEnvironment(null).isEmpty(), "no dir means no override");
		check(CliChatUtil.claudeEnvironment("  ").isEmpty(), "a blank dir means no override");
		Map<String, String> env = CliChatUtil.claudeEnvironment(first.toString());
		check(first.toString().equals(env.get(CliChatUtil.CLAUDE_CONFIG_DIR_ENV)), "the dir is passed as CLAUDE_CONFIG_DIR");
		try {
			CliChatUtil.claudeEnvironment(work.resolve("missing").toString());
			throw new AssertionError("a missing dir must be rejected");
		} catch (IOException expected) {
			// Reported to the user.
		}

		// Graphs pass the directory to nested modules through the run context.
		Graph parent = new Graph();
		Graph module = new Graph();
		module.runContext.put("stale", "value");
		parent.runContext.put(CliChatUtil.CLAUDE_CONFIG_DIR_CONTEXT, first.toString());
		module.inheritRunContext(parent);
		check(first.toString().equals(module.runContext.get(CliChatUtil.CLAUDE_CONFIG_DIR_CONTEXT)),
				"modules inherit the parent's run context");
		check(!module.runContext.containsKey("stale"), "inheriting replaces the module's old context");

		// Saved profiles round-trip and never include the built-in default.
		List<ClaudeConfigProfile> saved = List.of(ClaudeConfigProfile.DEFAULT,
				new ClaudeConfigProfile("work", "Work", first.toString()));
		List<ClaudeConfigProfile> loaded = ClaudeConfigProfile.fromJson(ClaudeConfigProfile.toJson(saved));
		check(loaded.equals(List.of(saved.get(1))), "profiles round-trip without the default: " + loaded);

		System.out.println("AgentSessionTest passed");
	}

	private static void expectLocked(AgentSession session, String dir) {
		try {
			session.begin(dir);
			session.end();
			throw new AssertionError("switching to " + dir + " mid-session must be refused");
		} catch (AgentSession.ConfigLockedException expected) {
			check(expected.getMessage().contains("Start a new session"), "the error says how to switch");
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
