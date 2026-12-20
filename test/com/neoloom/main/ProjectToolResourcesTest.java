package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicReference;

import com.loom.ProjectResources;
import com.neoloom.runtime.Res;
import com.neoloom.project.NeuProject;

/**
 * Standalone regression test: a tool saved inside a project must resolve
 * {@code res/} against that project even when another project (or none) is
 * open in the editor. Mirrors what {@link Neu#runTool} does.
 */
public final class ProjectToolResourcesTest {
	@Test
	void regression() throws Exception {
		Path temp = Files.createTempDirectory("neu-project-tool-test");
		try {
			NeuProject toolProject = NeuProject.create(temp.resolve("tool-project").toFile(), "Tool");
			NeuProject openProject = NeuProject.create(temp.resolve("open-project").toFile(), "Open");
			File toolFile = new File(toolProject.srcDir(), "tools/resize.neu");
			Files.createDirectories(toolFile.getParentFile().toPath());
			Files.writeString(toolFile.toPath(), "{\"nodes\":[]}");
			Path expected = toolProject.resDir().toPath().resolve("logo.png").toAbsolutePath().normalize();
			Files.writeString(toolProject.resDir().toPath().resolve("hello.txt"), "from the tool's project");

			// No project open: res/ would not resolve at all without the tool's scope.
			ProjectResources.setRoot(null);
			check(ProjectResources.resolvePath("res/logo.png") == null, "Expected no res/ without a project");
			check(expected.equals(resolveLikeRunTool(toolFile)), "Closed project: res/ did not resolve to the tool's project");

			// A different project open: the tool still uses its own.
			ProjectResources.setRoot(openProject.resDir().toPath());
			check(expected.equals(resolveLikeRunTool(toolFile)), "Other project open: res/ resolved to the wrong project");
			check(ProjectResources.resolvePath("res/logo.png").startsWith(openProject.resDir().toPath().toAbsolutePath()),
					"The editor's own res/ changed after the tool ran");

			// Canvas scripts call Res from the render loop, a thread the run did not start.
			ProjectResources.setRoot(null);
			check("from the tool's project".equals(readOnRenderThread(toolFile)),
					"A canvas callback could not read the tool's res/ while its project is closed");

			// A loose tool outside any project keeps the old behaviour.
			File loose = temp.resolve("loose.neu").toFile();
			Files.writeString(loose.toPath(), "{\"nodes\":[]}");
			check(NeuProject.findProjectRoot(loose) == null, "Loose file reported as in a project");
		} finally {
			ProjectResources.setRoot(null);
			try (var paths = Files.walk(temp)) {
				for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(path);
				}
			}
		}
		System.out.println("PASS");
	}

	/** Same scoping as runTool, resolved on a thread the "graph" starts, as nodes run. */
	private static Path resolveLikeRunTool(File toolFile) throws Exception {
		File root = NeuProject.findProjectRoot(toolFile);
		Path resources = new File(root, NeuProject.RES_DIR).toPath();
		AtomicReference<Path> seen = new AtomicReference<>();
		Thread runner = new Thread(() -> ProjectResources.runWithRoot(resources, () -> {
			Thread node = new Thread(() -> seen.set(ProjectResources.resolvePath("res/logo.png")));
			node.start();
			try {
				node.join();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}));
		runner.start();
		runner.join();
		return seen.get();
	}

	/** Captures the run's res/ like UiCanvasNode, then reads it from an unrelated, already-running thread. */
	private static String readOnRenderThread(File toolFile) throws Exception {
		Path resources = new File(NeuProject.findProjectRoot(toolFile), NeuProject.RES_DIR).toPath();
		java.util.concurrent.ExecutorService renderLoop = java.util.concurrent.Executors.newSingleThreadExecutor();
		try {
			renderLoop.submit(() -> { }).get(); // the loop thread exists before the tool runs
			AtomicReference<Path> captured = new AtomicReference<>();
			ProjectResources.runWithRoot(resources, () -> captured.set(ProjectResources.scopedRoot()));
			try {
				renderLoop.submit(() -> Res.text("res/hello.txt")).get();
				throw new AssertionError("Render thread saw res/ without the captured folder");
			} catch (java.util.concurrent.ExecutionException expected) {
				// Without carrying the folder over, this is the failure users saw.
			}
			AtomicReference<String> text = new AtomicReference<>();
			renderLoop.submit(() -> ProjectResources.runWithRoot(captured.get(), () -> {
				try {
					text.set(Res.text("res/hello.txt"));
				} catch (java.io.IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
			})).get();
			return text.get();
		} finally {
			renderLoop.shutdownNow();
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
