package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "wait", "sleep", "pause" })
public class DelayNode extends Node {
    {
        nodeDescription = "Waits for delay milliseconds when positive, then reads inputData and passes it to outputData. Runs asynchronously so the wait does not block the graph scheduler.";
    }

    public DelayNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Integer.class, "delay", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "inputData", IOState.INPUT, false)); // Data to be delayed
        addAttribute(new Attribute(this, Object.class, "outputData", IOState.OUTPUT, false)); // Delayed data
		async = true;
    }

    @Override
    public void execute() {
        Integer delay = (Integer) getAttribute("delay").getValue();
        if (delay != null && delay > 0) {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        
        Object inputData = getAttribute("inputData").getValue();
        getAttribute("outputData").setValue(inputData);
    }
}