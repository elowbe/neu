package com.neoloom.main;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.loom.NeuDistribution;
import com.loom.graph.Graph;
import com.loom.graph.nodes.WriteFileNode;

/** Exercise the distribution with only its manifest classpath, outside the source tree. */
class PackagedNeuIT {
	@Test
	void exportAndRunGraph(@TempDir Path work) throws Exception {
		Path desktop = Path.of("target", "neu.jar").toAbsolutePath();
		try (JarFile jar = new JarFile(desktop.toFile())) {
			assertNeuNotices(jar);
			assertEquals(Neu.class.getName(), jar.getManifest().getMainAttributes().getValue("Main-Class"));
			for (String entry : new String[] { "benchmarks.json", "version.properties", "icon.png", "OFL.txt",
					"com/loom/graph/nodes/depth_application.spv", "com/loom/systemone/worker.py",
					"com/jinteractive/render/vulkan/shaders/ui.frag.spv", "mcp/canvas/index.txt" }) {
				assertNotNull(jar.getEntry(entry), entry);
			}
			assertTrue(jar.stream().noneMatch(entry -> entry.getName().endsWith(".java")));
		}
		String classpath = desktop + File.pathSeparator + Path.of("target", "test-classes").toAbsolutePath();
		Files.copy(Path.of("examples", "hello.neu"), work.resolve("hello.neu"));
		run(work, "-cp", classpath, Export.class.getName());
		Path root = Path.of(Files.readString(work.resolve("data-root.txt")));
		assertTrue(root.toRealPath().startsWith(work.toRealPath()));
		assertFalse(Files.exists(root.resolve("settings.json")));
		assertFalse(Files.exists(work.resolve("other-distribution")));
		try (JarFile graph = new JarFile(work.resolve("export.jar").toFile())) {
			assertNeuNotices(graph);
			assertEquals(NeuDistribution.NAME, graph.getManifest().getMainAttributes().getValue("Created-By"));
			for (String asset : new String[] { "icon.png", "icon.ico", "trayicon.png", "icon-export.png", "clovis.png" }) {
				assertNull(graph.getEntry(asset), asset);
			}
			for (String library : new String[] { "flatlaf", "groovy", "jsoup" }) {
				assertTrue(graph.stream().anyMatch(entry -> entry.getName().startsWith("META-INF/licenses/" + library + "-")
						&& entry.getName().endsWith("/LICENSE")), library);
			}
			assertNotNull(graph.getEntry("OFL.txt"));
			assertNotNull(graph.getEntry("version.properties"));
			assertNotNull(graph.getEntry("groovy/lang/GroovyShell.class"));
			assertNotNull(graph.getEntry("io/github/classgraph/ClassGraph.class"));
			assertNull(graph.getEntry("com/neoloom/main/Neu.class"));
			assertTrue(graph.stream().noneMatch(entry -> entry.getName().startsWith("com/neoloom/update/")));
			assertNull(graph.getEntry("benchmarks.json"));
		}
		run(work, "-jar", "export.jar");
		// The exported app should use its build's data folder, even when OTHER_APP_HOME points elsewhere.
		assertTrue(Files.isRegularFile(root.resolve("settings.json")));
		assertFalse(Files.exists(work.resolve("other-distribution")));
		String output = Files.readString(work.resolve("child.log"));
		assertTrue(output.contains("Hello from Neu"), output);
		assertTrue(Files.isRegularFile(work.resolve("result.txt")), output);
		assertEquals("Hello from Neu", Files.readString(work.resolve("result.txt")));
	}

	private static void assertNeuNotices(JarFile jar) throws Exception {
		for (String file : new String[] { "LICENSE", "TRADEMARK.md" }) {
			var notice = jar.getJarEntry("META-INF/neu/" + file);
			assertNotNull(notice, file);
			try (var contents = jar.getInputStream(notice)) {
				assertArrayEquals(Files.readAllBytes(Path.of(file)), contents.readAllBytes(), file);
			}
		}
	}

	public static class Export {
		public static void main(String[] args) throws Exception {
			if ("development".equals(Neu.version)) throw new AssertionError("Unfiltered version");
			NeuFiles.init();
			if (!Files.isSameFile(NeuFiles.root().toPath(), AppDirs.defaultRoot().toPath())) {
				throw new AssertionError("The editor followed another distribution's home override");
			}
			Files.writeString(Path.of("data-root.txt"), NeuFiles.root().getAbsolutePath());
			Graph graph = Graph.fromJSON(new JSONObject(Files.readString(Path.of("hello.neu"))));
			var message = graph.findNodes("TextNode").getFirst();
			WriteFileNode write = new WriteFileNode(graph);
			write.properties.put("quick_filePath", Path.of("result.txt").toAbsolutePath().toString());
			write.getAttribute("data").connect(message.getAttribute("output"));
			write.properties.put("quick_append", false);
			GraphRuntimeJarBuilder.build(graph.toJSON().toString(), Path.of("export.jar"));
		}
	}

	private static void run(Path work, String... args) throws Exception {
		String executable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
		Path log = work.resolve("child.log");
		ProcessBuilder command = new ProcessBuilder(executable, "-Djava.awt.headless=true",
				"-Duser.home=" + work);
		var env = command.environment();
		env.put("HOME", work.toString());
		env.put("APPDATA", work.toString());
		env.put("XDG_DATA_HOME", work.toString());
		env.remove(NeuDistribution.NAME.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_") + "_HOME");
		env.put("OTHER_APP_HOME", work.resolve("other-distribution").toString());
		command.command().addAll(java.util.List.of(args));
		Process child = command.directory(work.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
		try {
			assertTrue(child.waitFor(60, TimeUnit.SECONDS), () -> "Timed out running " + command.command());
			assertEquals(0, child.exitValue(), Files.readString(log));
		} finally {
			child.destroyForcibly();
		}
	}
}
