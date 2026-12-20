package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import java.util.UUID;

public class UUIDNode extends Node {
    {
        nodeDescription = "Generates and outputs a new random UUID string on each execution.";
    }

    public UUIDNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "uuid", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        UUID uuid = UUID.randomUUID();
        getAttribute("uuid").setValue(uuid.toString());
    }
}