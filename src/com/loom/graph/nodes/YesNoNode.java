package com.loom.graph.nodes;

import javax.swing.JOptionPane;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class YesNoNode extends Node {
    {
        nodeDescription = "Asks the user a yes/no question through a configured callback or Swing dialog and outputs true only for Yes.";
    }

    public static boolean showYesNoDialog(String title, String message) {
        int option = JOptionPane.showConfirmDialog(null, message, title, JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        return option == JOptionPane.YES_OPTION;
    }

    private static YesNoCallback yesNoCallback = (query) -> {
        return showYesNoDialog("Yes/No Question", query);
    };

    public YesNoNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "question", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "result", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        String question = (String) getAttribute("question").getValue();
        if (yesNoCallback != null) {
            getAttribute("result").setValue(yesNoCallback.askYesNo(question));
        } else {
            getAttribute("result").setValue(false);
        }
    }

    public static void setYesNoCallback(YesNoCallback callback) {
        yesNoCallback = callback;
    }

    @FunctionalInterface
    public interface YesNoCallback {
        boolean askYesNo(String question);
    }
}