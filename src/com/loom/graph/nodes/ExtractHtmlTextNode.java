package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.jsoup.select.Elements;

import java.util.List;
import java.util.stream.Collectors;

public class ExtractHtmlTextNode extends Node {
    {
        nodeDescription = "Extracts the combined visible text of each supplied Jsoup element and returns the strings in document order.";
    }

    public ExtractHtmlTextNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Elements.class, "elements", IOState.INPUT, true));
        addAttribute(new Attribute(this, List.class, "textList", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Elements elements = (Elements) getAttribute("elements").getValue();
        
        if (elements != null) {
            List<String> textList = elements.stream()
                .map(element -> element.text())
                .collect(Collectors.toList());
            getAttribute("textList").setValue(textList);
        } else {
            getAttribute("textList").setValue(null);
        }
    }
}