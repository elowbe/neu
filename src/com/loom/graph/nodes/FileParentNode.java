package com.loom.graph.nodes;

import java.io.File;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class FileParentNode extends BaseMacroNode {
    {
        nodeDescription = "Returns a path's parent directory string, or an empty string if it has no parent; does not require the path to exist.";
    }

    public FileParentNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "parent", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        File f = new File(getAttribute("filePath").getValue().toString());
        String directory = f.getParent();
        // If parent is null (for example if filePath is just a filename with no directory),
        // return an empty string rather than null
        setAttribute("parent", directory != null ? directory : "");
    }
}