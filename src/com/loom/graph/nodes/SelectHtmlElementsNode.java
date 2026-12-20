package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.jsoup.nodes.Document;
import org.jsoup.select.Elements;

public class SelectHtmlElementsNode extends Node {
    {
        nodeDescription = "Applies a Jsoup CSS selector to a Document and returns the matching Elements collection.";
    }

	public SelectHtmlElementsNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Document.class, "document", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "selector", IOState.INPUT, true));
		addAttribute(new Attribute(this, Elements.class, "elements", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Document doc = (Document) getAttribute("document").getValue();
			String selector = (String) getAttribute("selector").getValue();

			if (doc != null && selector != null) {
				Elements elements = doc.select(selector);
				getAttribute("elements").setValue(elements);
			} else {
				getAttribute("elements").setValue(null);
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}