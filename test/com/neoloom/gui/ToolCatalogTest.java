package com.neoloom.gui;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.neoloom.main.NeuFiles;

class ToolCatalogTest {
	@Test
	void pickerOnlyListsLocalGraphsEvenWithAnOldDownloadCache(@TempDir Path root) throws Exception {
		String previous = System.setProperty("app.dir", root.toString());
		try {
			NeuFiles.init();
			NeuFiles.createStandardFolders();
			Files.writeString(NeuFiles.file("cache", "community-center", "catalog.json").toPath(), """
					{"items":[{"category":"TOOL","baseName":"Remote","fileName":"Remote.neu",
					"downloadUrl":"https://example.invalid/Remote.neu"}]}
					""");
			Path recent = Files.writeString(root.resolve("recent.neu"), "{\"nodes\":[]}");
			Path project = Files.writeString(NeuFiles.projects().toPath().resolve("project.neu"), "{\"nodes\":[]}");
			Path tool = Files.copy(Path.of("examples", "hello.neu"), NeuFiles.tools().toPath().resolve("hello.neu"));
			Path workflow = Files.writeString(NeuFiles.workflows().toPath().resolve("workflow.neu"), "{\"nodes\":[]}");
			var results = new AtomicReference<List<ToolCatalog.Candidate>>();
			ToolCatalog.scan(List.of(recent.toString(), tool.toString()), results::set);
			List<ToolCatalog.Candidate> found = results.get();
			assertEquals(4, found.size());
			assertEquals(java.util.Set.of(recent, project, tool, workflow), found.stream()
					.map(candidate -> candidate.file().toPath()).collect(Collectors.toSet()));
			var hello = found.stream().filter(item -> item.file().toPath().equals(tool)).findFirst().orElseThrow();
			assertEquals(2, hello.summary().nodeCount());
			assertEquals(ToolCatalog.Source.RECENT, hello.source());
		} finally {
			if (previous == null) System.clearProperty("app.dir");
			else System.setProperty("app.dir", previous);
		}
	}
}
