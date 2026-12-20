package com.loom.graph.nodes;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.loom.graph.Graph;

class NodeSafetyTest {
	@Test
	void cloneNeverDeletesAnExistingDirectory(@TempDir Path work) throws IOException {
		Path file = Files.writeString(work.resolve("note.txt"), "keep");
		GithubUrlCloneNode node = new GithubUrlCloneNode(new Graph());
		node.getAttribute("targetDirectory").setValue(work.toString());
		node.getAttribute("forceOverwrite").setValue(true);
		node.getAttribute("githubUrl").setValue("https://github.com/example/demo.project.git");
		node.execute();
		assertEquals("demo.project", node.getAttribute("repositoryName").getValue());
		assertEquals(false, node.getAttribute("success").getValue());
		assertTrue(node.getAttribute("message").getValue().toString().contains("empty directory"));
		node.getAttribute("githubUrl").setValue("https://private-value@example.invalid/https://github.com/a/b");
		node.execute();
		assertNull(node.getAttribute("repositoryName").getValue());
		assertFalse(node.getAttribute("message").getValue().toString().contains("private-value"));
		assertEquals("keep", Files.readString(file));
	}

	@Test
	void markdownEscapesRawHtmlAndRendersAnImageInHeadlessMode() {
		String markdown = "# Example\n\n<script>alert(1)</script>\n\n[unsafe](javascript:bad)\n\n![logo](file:///missing.png)";
		MarkdownToImageNode node = new MarkdownToImageNode(new Graph());
		node.getAttribute("markdown").setValue(markdown);
		node.execute();
		String html = node.getAttribute("html").getValue().toString();
		assertTrue(html.contains("<h1>Example</h1>"));
		assertFalse(html.contains("<script>"));
		assertFalse(html.contains("javascript:bad"));
		BufferedImage image = assertInstanceOf(BufferedImage.class, node.getAttribute("image").getValue());
		assertTrue(image.getHeight() > 1 && image.getWidth() > 1);
	}
}
