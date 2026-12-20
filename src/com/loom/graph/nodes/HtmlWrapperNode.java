package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class HtmlWrapperNode extends Node {
    {
        nodeDescription = "Wraps content in an opening and closing HTML element named by htmlElement and returns the markup; performs no escaping or HTML validation.";
    }

    public HtmlWrapperNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "htmlElement", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "content", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String htmlElement = getAttribute("htmlElement").getValue().toString();
        String content = getAttribute("content").getValue().toString();

        if (htmlElement != null && !htmlElement.isEmpty()) {
            StringBuilder output = new StringBuilder("<");
            output.append(htmlElement);
            output.append(">");
            output.append(content);
            output.append("</");
            output.append(htmlElement);
            output.append(">");

            getAttribute("output").setValue(output.toString());
        } else {
            getAttribute("output").setValue(null);
        }
    }
}