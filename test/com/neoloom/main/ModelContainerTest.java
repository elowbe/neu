package com.neoloom.main;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.neoloom.project.NeuProject;

class ModelContainerTest {
	@Test void containerRuntime(@TempDir Path root) throws Exception {
		var project = NeuProject.create(root.resolve("project").toFile(), "Model app");
		var container = project.container();
		Path jar = root.resolve("app.jar");
		try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
			out.putNextEntry(new JarEntry("neu-models/release.json"));
		}
		boolean install = ContainerImageBuilder.needsPython(jar, container);
		assertTrue(install);
		assertTrue(ContainerImageBuilder.dockerfile(project, BuildSettings.defaults(), container, install)
				.contains("python3-venv"));
		try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
			out.putNextEntry(new JarEntry("neu-models/release.json"));
			out.putNextEntry(new JarEntry("neu-models/python/bin/python3"));
		}
		assertFalse(ContainerImageBuilder.needsPython(jar, container));
		assertFalse(ContainerImageBuilder.dockerfile(project, BuildSettings.defaults(), container).contains("python3"));
	}
}
