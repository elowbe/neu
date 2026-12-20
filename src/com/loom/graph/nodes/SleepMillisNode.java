package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "wait", "sleep", "pause" })
public class SleepMillisNode extends Node {
    {
        nodeDescription = "Sleeps for the requested milliseconds and then sets completed=true; reports interrupted sleeps through error.";
    }

    public SleepMillisNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Long.class, "milliseconds", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "completed", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Integer milliseconds = getAttributeValueAs("milliseconds", Integer.class);
        
        if (milliseconds == null) {
            getAttribute("completed").setValue(false);
            getAttribute("error").setValue("Input milliseconds is null");
            return;
        }

        try {
            Thread.sleep(milliseconds);
            getAttribute("completed").setValue(true);
            getAttribute("error").setValue(null);
        } catch (InterruptedException e) {
            getAttribute("completed").setValue(false);
            getAttribute("error").setValue("Sleep interrupted: " + e.getMessage());
        }
    }
}