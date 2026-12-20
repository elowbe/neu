package com.loom.graph.nodes;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

import javax.swing.JEditorPane;
import javax.swing.SwingUtilities;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class MarkdownToImageNode extends Node {
	public MarkdownToImageNode(Graph graph) {
		super(graph);
		nodeDescription = "Renders Markdown to a BufferedImage and styled HTML. The image uses alt text for embedded images.";
		addAttribute(new Attribute(this, String.class, "markdown", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "image", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "html", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String body = MarkdownToHtmlNode.render(getAttribute("markdown").getValue().toString());
		String html = "<html><head><style>body { font-family: 'Space Mono Regular'; font-size: 12px; }</style>"
				+ "</head><body>" + body + "</body></html>";
		setAttributeValue("html", html);
		setAttributeValue("image", null);
		FutureTask<BufferedImage> task = new FutureTask<>(() -> paintHtml(html));
		if (SwingUtilities.isEventDispatchThread()) {
			task.run();
		} else {
			SwingUtilities.invokeLater(task);
		}
		try {
			setAttributeValue("image", task.get());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Markdown rendering interrupted", e);
		} catch (ExecutionException e) {
			throw new IllegalArgumentException("Cannot render Markdown", e.getCause());
		}
	}

	private static BufferedImage paintHtml(String html) {
		// Swing would otherwise fetch arbitrary image URLs, including local files.
		var document = Jsoup.parse(html);
		for (Element img : document.select("img")) {
			img.replaceWith(new TextNode(img.attr("alt")));
		}
		JEditorPane pane = new JEditorPane("text/html", document.html());
		pane.setEditable(false);
		Dimension size = pane.getPreferredSize();
		int width = Math.clamp(size.width, 1, 1024);
		pane.setSize(width, Short.MAX_VALUE);
		int height = Math.max(1, pane.getPreferredSize().height);
		if ((long) width * height > 16_777_216) {
			throw new IllegalArgumentException("Rendered Markdown exceeds 16 megapixels");
		}
		pane.setSize(width, height);
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = image.createGraphics();
		try {
			pane.printAll(graphics);
		} finally {
			graphics.dispose();
		}
		return image;
	}
}
