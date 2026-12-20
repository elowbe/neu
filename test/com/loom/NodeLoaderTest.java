package com.loom;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.loom.graph.Graph;
import com.loom.graph.nodes.WriteFileNode;

class NodeLoaderTest {
	private static boolean initialized;

	static class UnrelatedType {
		static { initialized = true; }
	}

	@Test
	void resolvingANonNodeCannotTriggerItsInitializer() throws Exception {
		assertNull(NodeLoader.findNodeClass(UnrelatedType.class.getName()));
		assertFalse(initialized);
		assertEquals(WriteFileNode.class, NodeLoader.findNodeClass("legacy.package.WriteFileNode"));
	}

	@Test
	void changingCustomNodesDoesNotRequireRestartingTheEditor(@TempDir Path work) throws Exception {
		String previous = System.setProperty("app.dir", work.toString());
		try {
			AppDirs.init("Neu");
			Path file = AppDirs.dir("custom_nodes").toPath().resolve("LocalExample.groovy");
			assertNull(NodeLoader.findNodeClass("LocalExample"));
			Files.writeString(file, """
					import com.loom.graph.*
					class LocalExample extends Node {
					    LocalExample(Graph graph) { super(graph) }
					    void execute() {}
					}
					""");
			assertEquals("LocalExample", NodeLoader.createNewNode("LocalExample", new Graph()).getClass().getName());
			Files.delete(file);
			assertNull(NodeLoader.findNodeClass("LocalExample"));
		} finally {
			if (previous == null) System.clearProperty("app.dir");
			else System.setProperty("app.dir", previous);
		}
	}
}
