package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;

public class FetchHtmlNode extends Node {
    {
        nodeDescription = "Fetches a URL with Jsoup and returns its parsed HTML Document; reports network or parsing errors.";
    }

    public FetchHtmlNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
        addAttribute(new Attribute(this, Document.class, "document", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String url = (String) getAttribute("url").getValue();
        
        try {
            Document doc = Jsoup.connect(url).get();
            getAttribute("document").setValue(doc);
            getAttribute("error").setValue(null);
        } catch (IOException e) {
            getAttribute("document").setValue(null);
            getAttribute("error").setValue(e.getMessage());
        }
    }
}