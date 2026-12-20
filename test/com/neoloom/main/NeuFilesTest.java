package com.neoloom.main;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NeuFilesTest {
	@Test
	void initializationLeavesUnrelatedWorkingAndHomeFilesAlone(@TempDir Path work) throws IOException {
		Path cwd = Files.createDirectory(work.resolve("cwd"));
		Path home = Files.createDirectory(work.resolve("home"));
		Path data = Files.createDirectory(cwd.resolve("data"));
		Path marker = Files.writeString(data.resolve("unrelated.txt"), "keep");
		Path settings = Files.writeString(home.resolve("settings.json"), "personal");
		Path app = work.resolve("new-app");
		var original = System.getProperties();
		try {
			System.setProperties((java.util.Properties) original.clone());
			System.setProperty("app.dir", app.toString());
			System.setProperty("user.dir", cwd.toString());
			System.setProperty("user.home", home.toString());
			NeuFiles.init();
			assertTrue(Files.isSameFile(app, NeuFiles.root().toPath()));
			assertEquals("keep", Files.readString(marker));
			assertEquals("personal", Files.readString(settings));
			assertFalse(Files.exists(app.resolve("settings.json")));
		} finally {
			System.setProperties(original);
		}
	}
}
