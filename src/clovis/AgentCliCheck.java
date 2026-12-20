package clovis;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import com.loom.CliChatUtil;

import clovis.GuidedTutorialDisplay.Content;

/** One optional agent provider. Use the same discovery rules as the agent, even from a desktop launch. */
final class AgentCliCheck {
	enum Tool {
		CLAUDE("Claude Code", "claude", "CLAUDE_CLI_PATH", "Anthropic"),
		CODEX("Codex CLI", "codex", "CODEX_CLI_PATH", "OpenAI");

		final String label, command, override, provider;

		Tool(String label, String command, String override, String provider) {
			this.label = label;
			this.command = command;
			this.override = override;
			this.provider = provider;
		}

		String installCommand(boolean windows) {
			return switch (this) {
			case CLAUDE -> windows ? "irm https://claude.ai/install.ps1 | iex"
					: "curl -fsSL https://claude.ai/install.sh | bash";
			case CODEX -> windows ? "powershell -ExecutionPolicy ByPass -c \"irm https://chatgpt.com/codex/install.ps1 | iex\""
					: "curl -fsSL https://chatgpt.com/codex/install.sh | sh";
			};
		}
	}

	enum Status { CHECKING, FOUND, MISSING, FAILED }

	static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
	private final Tool tool;
	private volatile Status status = Status.CHECKING;
	private Thread worker;

	AgentCliCheck(Tool tool) {
		this.tool = tool;
	}

	synchronized void refresh() {
		if (worker != null && worker.isAlive()) return;
		status = Status.CHECKING;
		worker = Thread.startVirtualThread(() -> {
			try {
				String path = CliChatUtil.resolveExecutable(tool.command, tool.override);
				status = probe(new File(path), 5);
			} catch (IOException missing) {
				status = Status.MISSING;
			} catch (RuntimeException unavailable) {
				status = Status.FAILED;
			}
		});
	}

	synchronized void close() {
		if (worker != null) worker.interrupt();
	}

	static Status probe(File executable, int timeoutSeconds) {
		Process process = null;
		try {
			ProcessBuilder builder = new ProcessBuilder(executable.getAbsolutePath(), "--version");
			// npm launchers may need the Node binary beside the script when started by Finder.
			builder.environment().merge("PATH", executable.getAbsoluteFile().getParent(),
					(path, parent) -> parent + File.pathSeparator + path);
			process = builder.redirectOutput(ProcessBuilder.Redirect.DISCARD)
					.redirectError(ProcessBuilder.Redirect.DISCARD).start();
			process.getOutputStream().close();
			return process.waitFor(timeoutSeconds, TimeUnit.SECONDS) && process.exitValue() == 0
					? Status.FOUND : Status.FAILED;
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return Status.FAILED;
		} catch (IOException broken) {
			return Status.FAILED;
		} finally {
			if (process != null && process.isAlive()) process.destroyForcibly();
		}
	}

	Content content() {
		return instructions(tool, status, WINDOWS);
	}

	static Content instructions(Tool tool, Status status, boolean windows) {
		String terminal = windows ? "PowerShell" : "Terminal";
		String signIn = "Run “" + tool.command + "” in " + terminal + " to sign in, then choose an "
				+ tool.provider + " model in the agent.";
		return switch (status) {
		case CHECKING -> new Content("Checking “" + tool.command + " --version” on this computer. "
				+ "This optional tool runs " + tool.provider + " models. You can continue without it.", null);
		case FOUND -> new Content(tool.label + " passed its version check. " + signIn
				+ " Neu hasn’t checked your login.", null);
		case MISSING -> new Content("Neu couldn’t find " + tool.label + ". To install it, run the command below in "
				+ terminal + ", then reopen your terminal. " + signIn
				+ " Already installed? Set " + tool.override + " to its full path.", tool.installCommand(windows));
		case FAILED -> new Content(tool.label + " didn’t pass its version check. Try “" + tool.command
				+ " --version” in " + terminal + ". Check " + tool.override
				+ " or use this installer to repair it, then check again.", tool.installCommand(windows));
		};
	}
}
