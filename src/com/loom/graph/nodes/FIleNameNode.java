package com.loom.graph.nodes;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class FIleNameNode extends BaseMacroNode {
    {
        nodeDescription = "Returns the final filename component of a supplied path using java.io.File.getName; the path need not exist.";
    }

    public FIleNameNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "fileName", IOState.OUTPUT, true));

    }

    @Override
    public void execute() {
       File f = new File(getAttribute("filePath").getValue().toString());
       setAttribute("fileName", f.getName());
    }

}