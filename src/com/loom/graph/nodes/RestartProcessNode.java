package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Node that restarts the current running application/process.
 *
 * Strategy:
 * 1) If running from a JAR, re-launch using `java -jar <jar>` with current JVM and app args
 * 2) Otherwise, try to re-exec the exact current command via ProcessHandle (Java 9+)
 * 3) Fallback: reconstruct command using classpath and main from `sun.java.command`
 *
 * Inputs:
 * - delayMs (optional): milliseconds to wait before restart (default 0)
 *
 * Outputs:
 * - status: human-readable status
 */
public class RestartProcessNode extends Node {
    {
        nodeDescription = "After an optional millisecond delay, launches a replacement Java/application process with recovered arguments and exits the current process; reports restart failures in status.";
    }


	public RestartProcessNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Long.class, "delayMs", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
		// Running restart on the node thread is fine; it will exit the process.
		async = true;
	}

	@Override
	public void execute() {
		try {
			long delay = 0L;
			Object d = getAttribute("delayMs").getValue();
			if (d instanceof Number) delay = ((Number) d).longValue();
			else if (d != null) {
				try { delay = Long.parseLong(d.toString().trim()); } catch (NumberFormatException ignored) {}
			}

			if (delay > 0) {
				getAttribute("status").setValue("Waiting " + delay + " ms before restart...");
				Thread.sleep(delay);
			}

			getAttribute("status").setValue("Restarting application...");
			restartProcess();
			// If restart succeeded, the current process will exit below.
		} catch (Throwable t) {
			getAttribute("status").setValue("❌ Restart failed: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
			t.printStackTrace();
		}
	}

	private static void restartProcess() {
		try {
			Path codeSource = getCodeSourcePath();
			if (codeSource != null && codeSource.toString().toLowerCase().endsWith(".jar")) {
				startNewJavaForJar(codeSource, currentJvmArgs(), currentAppArgs());
				System.exit(0);
				return;
			}

			if (reexecCurrentCommandViaProcessHandle()) {
				System.exit(0);
				return;
			}

			String classpath = System.getProperty("java.class.path", "");
			CmdInfo info = extractMainOrJarFromSunJavaCommand();
			List<String> cmd = new ArrayList<>();
			cmd.add(javaBinary());
			cmd.addAll(currentJvmArgs());
			cmd.add("-cp");
			cmd.add(classpath);
			if (info.mainOrJar != null && !info.mainOrJar.isEmpty()) {
				cmd.add(info.mainOrJar);
			}
			cmd.addAll(currentAppArgs());
			new ProcessBuilder(cmd).inheritIO().start();
			System.exit(0);
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	// ---------- helpers ----------

	private static Path getCodeSourcePath() {
		try {
			return Paths.get(RestartProcessNode.class.getProtectionDomain()
							.getCodeSource()
							.getLocation()
							.toURI())
					.toAbsolutePath();
		} catch (URISyntaxException e) {
			return null;
		}
	}

	private static List<String> currentJvmArgs() {
		RuntimeMXBean mx = ManagementFactory.getRuntimeMXBean();
		List<String> raw = new ArrayList<>(mx.getInputArguments());
		// Optionally drop agent args that may block re-exec
		raw.removeIf(s -> s.startsWith("-agentlib:") || s.startsWith("-javaagent:"));
		return raw;
	}

	private static List<String> currentAppArgs() {
		return extractMainOrJarFromSunJavaCommand().args;
	}

	private static class CmdInfo {
		final String mainOrJar;
		final List<String> args;
		CmdInfo(String mainOrJar, List<String> args) { this.mainOrJar = mainOrJar; this.args = args; }
	}

	/** Parses the original "sun.java.command" to recover main/jar and args (handles quotes). */
	private static CmdInfo extractMainOrJarFromSunJavaCommand() {
		String cmd = System.getProperty("sun.java.command", "").trim();
		if (cmd.isEmpty()) return new CmdInfo("", List.of());
		List<String> tokens = splitArgs(cmd);
		if (tokens.isEmpty()) return new CmdInfo("", List.of());
		String mainOrJar = tokens.get(0);
		List<String> args = tokens.subList(1, tokens.size());
		return new CmdInfo(mainOrJar, new ArrayList<>(args));
	}

	/** Portable java binary (javaw on Windows to avoid console). */
	private static String javaBinary() {
		String home = System.getProperty("java.home");
		boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
		String exe = windows ? "javaw.exe" : "java";
		Path bin = Paths.get(home, "bin", exe);
		if (!bin.toFile().exists()) {
			return windows ? "javaw.exe" : "java";
		}
		return bin.toString();
	}

	private static void startNewJavaForJar(Path jar, List<String> jvmArgs, List<String> appArgs) throws Exception {
		List<String> cmd = new ArrayList<>();
		cmd.add(javaBinary());
		cmd.addAll(jvmArgs);
		cmd.add("-jar");
		cmd.add(jar.toString());
		cmd.addAll(appArgs);
		new ProcessBuilder(cmd).inheritIO().start();
	}

	/** Try to re-exec the exact current command via ProcessHandle (Java 9+). */
	private static boolean reexecCurrentCommandViaProcessHandle() {
		try {
			ProcessHandle.Info info = ProcessHandle.current().info();
			Optional<String> command = info.command();
			Optional<String[]> args = info.arguments();
			if (command.isPresent()) {
				List<String> cmd = new ArrayList<>();
				cmd.add(command.get());
				args.ifPresent(a -> cmd.addAll(Arrays.asList(a)));
				new ProcessBuilder(cmd).inheritIO().start();
				return true;
			}
		} catch (Exception ignored) {}
		return false;
	}

	/** Minimal shell-like splitter supporting quoted args and backslash-escapes. */
	private static List<String> splitArgs(String line) {
		List<String> out = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		boolean inQuotes = false;
		char quoteChar = 0;
		boolean escape = false;
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (escape) {
				cur.append(c);
				escape = false;
			} else if (c == '\\') {
				escape = true;
			} else if (inQuotes) {
				if (c == quoteChar) {
					inQuotes = false;
				} else {
					cur.append(c);
				}
			} else if (c == '"' || c == '\'') {
				inQuotes = true;
				quoteChar = c;
			} else if (Character.isWhitespace(c)) {
				if (cur.length() > 0) {
					out.add(cur.toString());
					cur.setLength(0);
				}
			} else {
				cur.append(c);
			}
		}
		if (cur.length() > 0) out.add(cur.toString());
		return out;
	}
}


