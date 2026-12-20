package com.loom.graph.nodes;

import com.loom.WildcardStringProcessor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ShortTextNode extends Node {
    {
        nodeDescription = "Compact variant of TextNode that can also keep its text in the text property; prefer TextNode for text and wildcard prompts. Emits the connected input, or the stored text property when input is null, unchanged on output and wildcard-expanded on processed-output. Wildcard syntax for processed-output: [a|b|c] is replaced by one randomly chosen option each run; add integer weights with option:weight, e.g. [cat:3|dog:1] picks cat 3x as often; brackets nest, e.g. [a [red|blue] car|a bike]; options are trimmed, so keep spaces outside the brackets; an empty option makes a word optional, e.g. a [red|] car. Any '[' starts a wildcard and ':' inside an option is read as a weight separator, so for text with literal brackets or colons (JSON, code, times) use output, which is never processed.";
    }


	public ShortTextNode(Graph graph) {
		super(graph);
		properties.put("text", "");
		
		addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "processed-output", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, false));
	}

	public void execute() {
		if (getAttribute("input").getValue() != null) {
			getAttribute("output").setValue(getAttribute("input").getValue().toString());
		}else{
			getAttribute("output").setValue(properties.getString("text"));
		}
		if (getAttribute("input").getValue() != null) {
			getAttribute("processed-output").setValue(WildcardStringProcessor.processString(getAttribute("input").getValue().toString()));
		}else{
			getAttribute("processed-output").setValue(WildcardStringProcessor.processString(properties.getString("text")));
		}
	}
}
