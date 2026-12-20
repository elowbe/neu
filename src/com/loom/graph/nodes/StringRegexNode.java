package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "regex", "regular expression", "pattern match" })
public class StringRegexNode extends BaseStringOperationNode {
    {
        nodeDescription = "Performs Java regex match, find, findall, or replace on input. Returns a Boolean, array of matched strings, or replaced text according to operation.";
    }

    public StringRegexNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "regex", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "operation", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "replacement", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String input = (String) getAttribute("input").getValue();
        String regex = (String) getAttribute("regex").getValue();
        String operation = (String) getAttribute("operation").getValue();
        String replacement = (String) getAttribute("replacement").getValue();

        if (input != null && regex != null && operation != null) {
            Pattern pattern = Pattern.compile(regex);
            Matcher matcher = pattern.matcher(input);

            switch (operation.toLowerCase()) {
                case "match":
                    setOutput(matcher.matches());
                    break;
                case "find":
                    setOutput(matcher.find());
                    break;
                case "findall":
                    List<String> matches = new ArrayList<>();
                    while (matcher.find()) {
                        matches.add(matcher.group());
                    }
                    getAttribute("output").setValue(matches.toArray(new String[0]));
                    break;
                case "replace":
                    if (replacement != null) {
                        setOutput(matcher.replaceAll(replacement));
                    } else {
                        setOutput(null);
                    }
                    break;
                default:
                    setOutput(null);
            }
        } else {
            setOutput(null);
        }
    }
}