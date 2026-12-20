package com.neoloom.project;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Publicity and project dependencies on throwaway projects. Run main(); it throws on the first failure. */
public final class ProjectDependenciesTest {

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		com.jinteractive.main.AppDirs.init("ProjectDependenciesTest");
		Path temp = Files.createTempDirectory("neu-deps-test");
		try {
			run(temp);
			System.out.println("ProjectDependenciesTest passed");
		} finally {
			try (Stream<Path> files = Files.walk(temp)) {
				for (Path path : files.sorted(Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(path);
				}
			}
		}
	}

	private static void run(Path temp) throws Exception {
		NeuProject widgets = NeuProject.create(temp.resolve("widgets").toFile(), "Widgets Kit");
		NeuProject app = NeuProject.create(temp.resolve("app").toFile(), "App");
		write(widgets.root(), "src/ui/button.neu", "{\"nodes\":[]}");
		write(widgets.root(), "src/ui/slider.neu", "{\"nodes\":[]}");
		write(widgets.root(), "src/internal/helper.neu", "{\"nodes\":[]}");
		write(widgets.root(), "res/logo.png", "png");

		// Private by default
		check(!widgets.isPublic("src/ui/button.neu"), "files start private");
		check(ProjectDependencies.publicFiles(widgets).isEmpty(), "no public files yet");

		// File and folder publicity
		ProjectDependencies.setPublic(widgets, new File(widgets.root(), "src/ui"), true);
		ProjectDependencies.setPublic(widgets, new File(widgets.root(), "res/logo.png"), true);
		check(widgets.isPublic("src/ui/slider.neu"), "a public folder makes its files public");
		check(!widgets.isMarkedPublic("src/ui/slider.neu"), "inherited, not marked");
		check(!widgets.isPublic("src/internal/helper.neu"), "other files stay private");
		check(ProjectDependencies.publicityBlockedReason(widgets, "lib/x.neu") != null, "lib/ stays private");
		check(ProjectDependencies.publicityBlockedReason(widgets, "project.json") != null, "settings stay private");
		NeuProject reread = NeuProject.openReadOnly(widgets.root());
		check(reread.isPublic("src/ui/button.neu"), "publicity is saved in project.json");
		check(ProjectDependencies.publicFiles(widgets)
				.equals(List.of("res/logo.png", "src/ui/button.neu", "src/ui/slider.neu")),
				"public files: " + ProjectDependencies.publicFiles(widgets));

		// Adding copies public files only, src/ dropped
		ProjectDependencies.Dependency dep = ProjectDependencies.add(app, widgets.root());
		check(dep.name().equals("widgets-kit"), "named after the slug: " + dep.name());
		File lib = new File(app.libDir(), "widgets-kit");
		check(new File(lib, "ui/button.neu").isFile(), "button copied");
		check(new File(lib, "res/logo.png").isFile(), "resource copied");
		check(!new File(lib, "internal/helper.neu").exists(), "private file not copied");
		check(!dep.outdated(), "fresh copy is up to date");
		check(NeuProject.openReadOnly(app.root()).dependencies().get("widgets-kit").equals("../widgets"),
				"stored relative: " + app.dependencies());
		check(ProjectRefactor.blockedReason(app, new File(lib, "ui/button.neu")) != null, "copies cannot be renamed");
		check("widgets-kit".equals(ProjectDependencies.dependencyOf(app, new File(lib, "ui/button.neu"))),
				"copy knows its dependency");
		try {
			ProjectDependencies.add(app, widgets.root());
			throw new AssertionError("adding twice should fail");
		} catch (java.io.IOException expected) {
			// ok
		}
		try {
			ProjectDependencies.add(app, app.root());
			throw new AssertionError("depending on itself should fail");
		} catch (java.io.IOException expected) {
			// ok
		}

		// Changes in the dependency show as outdated, sync brings them over
		write(widgets.root(), "src/ui/button.neu", "{\"nodes\":[1]}");
		ProjectDependencies.setPublic(widgets, new File(widgets.root(), "res/logo.png"), false);
		check(ProjectDependencies.entries(app).get(0).outdated(), "edited dependency is outdated");
		ProjectDependencies.sync(app, "widgets-kit");
		check(!ProjectDependencies.entries(app).get(0).outdated(), "synced");
		check(Files.readString(new File(lib, "ui/button.neu").toPath()).contains("[1]"), "new content copied");
		check(!new File(lib, "res/logo.png").exists(), "file made private is removed on sync");

		// Renaming a public folder keeps it public
		ProjectRefactor.rename(widgets, new File(widgets.root(), "src/ui"), "controls");
		check(widgets.isMarkedPublic("src/controls") && !widgets.isMarkedPublic("src/ui"), "publicity follows a rename");

		// Removing deletes the copies
		ProjectDependencies.remove(app, "widgets-kit");
		check(!lib.exists(), "copies removed");
		check(app.dependencies().isEmpty(), "dependency removed");
	}

	private static void write(File root, String rel, String text) throws Exception {
		Path path = root.toPath().resolve(rel);
		Files.createDirectories(path.getParent());
		Files.writeString(path, text, StandardCharsets.UTF_8);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
