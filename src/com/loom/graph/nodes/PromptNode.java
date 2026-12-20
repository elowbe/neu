package com.loom.graph.nodes;

import javax.swing.JOptionPane;
import javax.swing.JTextField;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class PromptNode extends Node {
    {
        nodeDescription = "Prompts the user for text through a configured callback or a Swing input dialog and returns the entered string, or null when the dialog is cancelled.";
    }

	public static String showPromptDialog(String title, String message) {
        JTextField inputField = new JTextField();
        Object[] content = {
            message,
            inputField
        };
        
        int option = JOptionPane.showConfirmDialog(null, content, title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        
        if (option == JOptionPane.OK_OPTION) {
            return inputField.getText();
        } else {
            return null;
        }
    }

	private static PromptCallback promptCallback = (query)->{
		return showPromptDialog("Prompt", query);
	};

	public PromptNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "query", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "result", IOState.OUTPUT, true));
	}

	@Override
	public void execute() {

		String query = (String) getAttribute("query").getValue().toString();
		if (promptCallback != null) {
			getAttribute("result").setValue(promptCallback.prompt(query));
		} else {
			getAttribute("result").setValue("");
		}

	}

	public static void setPromptCallback(PromptCallback callback) {
		promptCallback = callback;
	}
}