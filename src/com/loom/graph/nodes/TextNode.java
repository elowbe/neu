package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.WildcardStringProcessor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "string", "text constant", "literal" })
public class TextNode extends Node {
    {
        nodeDescription = "Preferred node for text and wildcard prompts. Holds multi-line text set on input (set the input terminal's value, or connect a string) and emits it unchanged on output and wildcard-expanded on processed-output. Wildcard syntax for processed-output: [a|b|c] is replaced by one randomly chosen option each run; add integer weights with option:weight, e.g. [cat:3|dog:1] picks cat 3x as often; brackets nest, e.g. [a [red|blue] car|a bike]; options are trimmed, so keep spaces outside the brackets; an empty option makes a word optional, e.g. a [red|] car. Any '[' starts a wildcard and ':' inside an option is read as a weight separator, so for text with literal brackets or colons (JSON, code, times) use output, which is never processed.";
    }


	public TextNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "processed-output", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, false));
	}

	public void execute() {
		String input = getAttributeValueAs("input", String.class);
		getAttribute("output").setValue(input);
		getAttribute("processed-output").setValue(WildcardStringProcessor.processString(input));

	}
}
