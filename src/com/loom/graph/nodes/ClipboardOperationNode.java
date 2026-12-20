package com.loom.graph.nodes;

import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;

import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class ClipboardOperationNode extends BaseMacroNode {
    {
        nodeDescription = "Copies supplied text to the system clipboard or reads clipboard text for the paste operation, reporting success and a message.";
    }

    public ClipboardOperationNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "operation", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "clipboardContent", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String operation = (String) getAttribute("operation").getValue();
        String text = (String) getAttribute("text").getValue().toString();
        Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();

        if ("copy".equalsIgnoreCase(operation) && text != null) {
            StringSelection selection = new StringSelection(text);
            clipboard.setContents(selection, null);
            setResult(true, "Text copied to clipboard");
        } else if ("paste".equalsIgnoreCase(operation)) {
            try {
                String result = (String) clipboard.getData(DataFlavor.stringFlavor);
                getAttribute("clipboardContent").setValue(result);
                setResult(true, "Text pasted from clipboard");
            } catch (Exception e) {
                setResult(false, "Error pasting from clipboard: " + e.getMessage());
            }
        } else {
            setResult(false, "Invalid operation or missing text for copy operation");
        }
    }
}