package com.neoloom.project;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.loom.graph.TempImageUtil;
import com.neoloom.main.GraphRuntimeJarBuilder;
import com.neoloom.main.JarWrapperUtil;

class ProjectPathTest {
	@TempDir Path work;

	@Test
	void entryAndDependencyNamesStayInsideTheProject() throws IOException {
		Path root = Files.createDirectory(work.resolve("demo"));
		Path config = root.resolve(NeuProject.CONFIG_FILE);
		Path outside = work.resolve("outside.neu");
		for (String path : new String[] { "../outside.neu", "..\\outside.neu", outside.toString(), "C:\\outside.neu" }) {
			Files.writeString(config, new JSONObject().put("main", path).toString());
			assertThrows(IOException.class, () -> NeuProject.open(root.toFile()), path);
			assertFalse(Files.exists(outside));
		}
		JSONObject dep = new JSONObject().put("name", "../..").put("path", "../shared");
		Files.writeString(config, new JSONObject().put("dependencies", new JSONArray().put(dep)).toString());
		assertThrows(IOException.class, () -> NeuProject.open(root.toFile()));
	}

	@Test
	void libraryRemovalAndDependencySyncPreserveUnrelatedFiles() throws IOException {
		NeuProject project = NeuProject.create(work.resolve("demo").toFile(), "Demo");
		NeuProject source = NeuProject.create(work.resolve("shared").toFile(), "Shared");
		Path main = project.root().toPath().resolve("src/main.neu");
		assertThrows(IOException.class, () -> StandardLibrary.setEnabled(project, "../src/main.neu", false));
		assertTrue(Files.exists(main));
		ProjectDependencies.setPublic(source, source.root().toPath().resolve("src").toFile(), true);
		var dep = ProjectDependencies.add(project, source.root());
		Path existing = Files.writeString(project.libDir().toPath().resolve(dep.name() + ".partial"), "keep");
		Files.writeString(source.root().toPath().resolve("src/main.neu"), "updated");
		ProjectDependencies.sync(project, dep.name());
		assertEquals("keep", Files.readString(existing));
		assertEquals("updated", Files.readString(dep.libFolder(project).toPath().resolve("main.neu")));
	}

	@Test
	void linksCannotExposePublicFilesOrRedirectCleanup() throws IOException {
		NeuProject project = NeuProject.create(work.resolve("demo").toFile(), "Demo");
		Path outside = Files.createDirectory(work.resolve("private"));
		Path marker = Files.writeString(outside.resolve("note.txt"), "keep");
		Path src = project.root().toPath().resolve("src");
		try {
			Files.createSymbolicLink(src.resolve("link"), outside);
		} catch (IOException | UnsupportedOperationException e) {
			assumeTrue(false, "Symbolic links unavailable on this system");
		}
		ProjectDependencies.setPublic(project, src.toFile(), true);
		assertEquals(java.util.List.of("src/main.neu"), ProjectDependencies.publicFiles(project));
		assertThrows(IllegalArgumentException.class, () -> project.setMain("src/link/entry.neu"));
		Path jar = Files.writeString(work.resolve("graph.jar"), "original");
		assertThrows(IOException.class, () -> GraphRuntimeJarBuilder.build("{\"nodes\":[]}", jar, src));
		assertEquals("original", Files.readString(jar));

		TempImageUtil temps = new TempImageUtil();
		Path dir = temps.createTempDirectory("cleanup-").toPath();
		try {
			Files.createSymbolicLink(dir.resolve("link"), outside);
		} finally {
			temps.clearTempFiles();
		}
		assertFalse(Files.exists(dir));
		assertEquals("keep", Files.readString(marker));
	}

	@Test
	void packagingPreservesPreviousBuildAndUnsanitizedPath() throws IOException {
		Path jar = Files.createFile(work.resolve("app.jar"));
		Path out = Files.createDirectory(work.resolve("out"));
		String bundle = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac") ? "demo.app" : "demo";
		Path existing = Files.writeString(Files.createDirectory(out.resolve(bundle)).resolve("user.txt"), "old build");
		Path outside = Files.writeString(Files.createDirectory(work.resolve(bundle)).resolve("user.txt"), "keep");
		assertThrows(IOException.class, () -> JarWrapperUtil.wrapJarWithJpackage(jar.toFile(), out.toFile(), "../demo", "Main"));
		assertEquals("keep", Files.readString(outside));
		assertEquals("old build", Files.readString(existing));
	}
}
