package com.loom.modelmodules;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import com.loom.graph.Graph;
import com.loom.graph.nodes.ConsoleNode;
import com.loom.graph.nodes.ModuleNode;
import com.neoloom.main.*;

class ModelExportTest {
	@TempDir Path root;
	private final List<String> reviewed = new ArrayList<>();
	private final ModelTrust.Reviewer reviewer = new ModelTrust.Reviewer() {
		public String name() { return "Test"; }
		public String identity() { return "test"; }
		public String scan(ModelPackage pack, BooleanSupplier stopped) {
			reviewed.add(pack.digest);
			return null;
		}
	};

	private String graph(ModelPackage pack) {
		Graph parent = new Graph();
		ModuleNode node = new ModuleNode(parent, pack.graph("infer"));
		new ConsoleNode(parent).getAttribute("input").connect(node.getAttribute("label"));
		new ModuleNode(parent, pack.graph("prepare"));
		return parent.toJSON().toString();
	}

	private String launch(Path jar, boolean isolated) throws Exception {
		return launch(jar, isolated, true);
	}

	private String launch(Path jar, boolean isolated, boolean offline) throws Exception {
		ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-Djava.awt.headless=true", "-Dapp.dir=" + root.resolve("clean"), "-Dneu.model.offline=" + offline,
				"-jar", jar.toString()).directory(root.toFile()).redirectErrorStream(true);
		if (isolated) builder.environment().put("PATH", root.toString());
		Process child = builder.start();
		try {
			assertTrue(child.waitFor(45, TimeUnit.SECONDS));
			return new String(child.getInputStream().readAllBytes());
		} finally { child.destroyForcibly(); }
	}

	@Test void profile() {
		var options = new ModelBuildOptions(false, false, true, true);
		assertTrue(options.review());
		BuildProfile profile = new BuildProfile("App", "", null, false, null, options);
		JSONObject doc = new JSONObject();
		profile.writeToDocument(doc);
		assertEquals(options, BuildProfile.fromDocument(doc).copy().withSettings(BuildSettings.defaults()).models());
		assertNotEquals(profile.fingerprint(), new BuildProfile("App", "", null, false, null).fingerprint());
		assertEquals(ModelBuildOptions.DEFAULT, BuildProfile.fromJSON(new JSONObject()).models());
	}

	@Test void noInheritedApproval() throws Exception {
		Path jar = Files.writeString(root.resolve("app.jar"), "prior build");
		String graph = graph(new ModelPackage(ModelModules.example()));
		assertThrows(IOException.class, () -> GraphRuntimeJarBuilder.build(graph, jar, null,
				ModelBuildOptions.DEFAULT, Set.of(), null, s -> {}));
		assertEquals("prior build", Files.readString(jar));
	}

	@Tag("external") @Test void release() throws Exception {
		Path jar = root.resolve("app.jar");
		ModelPackage pack = new ModelPackage(ModelModules.example());
		String graph = graph(pack);
		GraphRuntimeJarBuilder.build(graph, jar, null, ModelBuildOptions.DEFAULT, Set.of(), reviewer, s -> {});
		assertEquals(List.of(pack.digest), reviewed);
		String log = launch(jar, false);
		assertTrue(log.contains("positive"), log);
		try (var zip = FileSystems.newFileSystem(jar)) {
			Files.writeString(zip.getPath("/app.neu"), graph + " ");
		}
		log = launch(jar, false);
		assertTrue(log.contains("integrity check failed"), log);
		GraphRuntimeJarBuilder.build(graph, jar, null, new ModelBuildOptions(true,false,false,false),
				Set.of(), reviewer, s -> {});
		log = launch(jar, false);
		assertTrue(log.contains("neu.model.approve="), log);
		assertFalse(log.contains("positive"), log);
	}

	@Tag("external") @Test void firstUse() throws Exception {
		Assumptions.assumeTrue(Boolean.getBoolean("neu.test.liveModel"));
		Path jar = root.resolve("iris.jar");
		ModelPackage iris = ModelPackage.read(Path.of("examples/iris.neu"));
		GraphRuntimeJarBuilder.build(graph(iris), jar, null, ModelBuildOptions.DEFAULT, Set.of(), reviewer, s -> {});
		String cold = launch(jar, false, false);
		assertTrue(cold.contains("setosa"), cold);
		String warm = launch(jar, false, true);
		assertTrue(warm.contains("setosa"), warm);
	}

	@Tag("external") @Test void offline() throws Exception {
		Assumptions.assumeTrue(Boolean.getBoolean("neu.test.portableModel"));
		JSONObject doc = ModelModules.example();
		JSONObject pins = ModelRuntime.resolve(new JSONObject().put("packages", List.of("idna==3.10")), () -> false);
		doc.getJSONObject("profiles").put("cpu", pins.getJSONObject("profile").put("python","3.12"));
		doc.put("adapter", "import idna\n" + doc.getString("adapter"));
		JSONObject file = doc.getJSONObject("variants").getJSONArray("small").getJSONObject(0);
		Path local = Files.createDirectories(root.resolve("source/model"));
		Files.write(local.resolve("weights.json"), Base64.getDecoder().decode(file.remove("inline").toString()));
		file.put("url","https://example.invalid/weights.json");
		ModelPackage pack = new ModelPackage(doc);
		Path jar = root.resolve("app.jar");
		String key = "neu.model.folder.linear.small";
		System.setProperty(key, local.getParent().toString());
		try {
			GraphRuntimeJarBuilder.build(graph(pack), jar, null, new ModelBuildOptions(true,true,true,true),
					Set.of(), reviewer, System.out::println);
		} finally { System.clearProperty(key); }
		Files.delete(local.resolve("weights.json"));
		String log = launch(jar, true);
		assertTrue(log.contains("positive"), log);
		String second = launch(jar, true);
		assertTrue(second.contains("positive"), second);
		if (Boolean.getBoolean("neu.test.nativeModel")) nativeMacLaunch(jar);
		try (var files = Files.walk(root.resolve("clean"))) {
			assertEquals(1, files.filter(filePath -> filePath.getFileName().toString().equals("ready")).count());
		}
	}

	private void nativeMacLaunch(Path jar) throws Exception {
		Path input = Files.createDirectory(root.resolve("input"));
		Files.copy(jar, input.resolve("app.jar"));
		Process packager = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "jpackage").toString(),
				"--type", "app-image", "--dest", root.toString(), "--input", input.toString(), "--main-jar", "app.jar",
				"--name", "NeuModelTest", "--add-modules", "java.se,jdk.httpserver,jdk.management,jdk.unsupported,jdk.crypto.ec",
				"--java-options", "-Djava.awt.headless=true", "--java-options", "-Dneu.model.offline=true",
				"--java-options", "-Dapp.dir=" + root.resolve("native-clean")).inheritIO().start();
		assertEquals(0, packager.waitFor());
		ProcessBuilder command = new ProcessBuilder(root.resolve("NeuModelTest.app/Contents/MacOS/NeuModelTest").toString())
				.directory(root.toFile()).redirectErrorStream(true);
		command.environment().put("PATH", root.toString());
		Process app = command.start();
		try {
			assertTrue(app.waitFor(60, TimeUnit.SECONDS));
			String log = new String(app.getInputStream().readAllBytes());
			assertTrue(log.contains("positive"), log);
		} finally { app.destroyForcibly(); }
	}
}
