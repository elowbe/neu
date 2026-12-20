package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.util.Arrays;

import javax.swing.JTextArea;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@NodeAliases({ "print", "log", "debug output" })
public class ConsoleNode extends Node {
    {
        nodeDescription = "Prints the input to Neu's console text area when configured, otherwise standard output; pretty-prints JSON and object arrays.";
    }

	public static JTextArea logArea;
	public ConsoleNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
	}

	public void execute() {
		prettyPrint(getAttribute("input").getValue());
	}

	public static void println(Object obj) {
		if(logArea != null) {
			logArea.append(obj.toString() + "\n");
		}else {
			System.out.println(obj);
		}
	}
	
	public static void prettyPrint(Object obj) {
		if (obj == null) {
			println("Null");
		} else if (obj instanceof JSONObject) {
			// Pretty-print a JSONObject
			JSONObject json = (JSONObject) obj;
			println(json.toString(4)); // Indentation level 4 for pretty print
		} else if (obj instanceof JSONArray) {
			// Pretty-print a JSONObject
			JSONArray json = (JSONArray) obj;
			println(json.toString(4)); // Indentation level 4 for pretty print
		} else if (obj.getClass().isArray()) {
			// Pretty-print an array
			println(Arrays.deepToString((Object[]) obj));
		} else {
			// Handle other objects
			println(obj.toString());
		}
	}
}
