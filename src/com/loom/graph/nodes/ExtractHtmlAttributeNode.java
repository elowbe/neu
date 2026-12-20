package com.loom.graph.nodes;

import java.util.List;
import java.util.stream.Collectors;

import org.jsoup.select.Elements;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ExtractHtmlAttributeNode extends Node {
    {
        nodeDescription = "Extracts a named HTML attribute from each supplied Jsoup element and returns the values in document order as a List of strings.";
    }

    public ExtractHtmlAttributeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Elements.class, "elements", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "attributeName", IOState.INPUT, true));
        addAttribute(new Attribute(this, List.class, "attributeList", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Elements elements = (Elements) getAttribute("elements").getValue();
        String attributeName = (String) getAttribute("attributeName").getValue();
        
        if (elements != null && attributeName != null) {
            List<String> attributeList = elements.stream()
                .map(element -> element.attr(attributeName))
                .collect(Collectors.toList());
            getAttribute("attributeList").setValue(attributeList);
        } else {
            getAttribute("attributeList").setValue(null);
        }
    }
}