package com.loom.graph.nodes;

import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class MarkdownToHtmlNode extends Node {
	private static final Parser PARSER = Parser.builder().build();
	private static final HtmlRenderer RENDERER = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build();

	public MarkdownToHtmlNode(Graph graph) {
		super(graph);
		nodeDescription = "Converts Markdown text to HTML, escaping raw HTML and filtering unsafe link targets.";
		addAttribute(new Attribute(this, String.class, "markdown", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "html", IOState.OUTPUT, false));
	}

	static String render(String markdown) {
		return RENDERER.render(PARSER.parse(markdown));
	}

	@Override
	public void execute() {
		setAttributeValue("html", render(getAttribute("markdown").getValue().toString()));
	}
}
