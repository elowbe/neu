package com.loom.graph.nodes;

import java.util.Arrays;

import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import groovy.lang.GroovyShell;
@Deprecated
public class GroovyNode extends Node {
    {
        nodeDescription = "Executes Groovy source with self, inputs, and mutable outputs bindings plus Loom/JInteractive imports. Returns the outputs object populated by the script; arbitrary script side effects are possible.";
    }


	public GroovyNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONObject.class, "inputs", IOState.INPUT, false));
		getAttribute("inputs").setValue(new JSONObject());
		properties.put("script", "");
		addAttribute(new Attribute(this, String.class, "script", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "outputs", IOState.OUTPUT, false));
		category = Constants.CATAGORY_GROOVY;
	}

	private void executeCode() {

		try {

			String pre = "";
			pre += "import java.net.*;";
			pre += "import java.awt.*;";
			pre += "import java.awt.image.*;";
			pre += ("import java.net.http.*;");
			pre += ("import java.io.*;");
			pre += ("import java.lang.*;");
			pre += ("import org.json.*;");
			pre += ("import java.lang.ProcessBuilder;");
			pre += ("import javax.crypto.*;");
			pre += ("import java.security.*;");
			pre += ("import javax.crypto.spec.PBEKeySpec;");
			pre += ("import java.nio.charset.StandardCharsets;");
			pre += ("import java.security.spec.KeySpec;");
			pre += ("import com.jinteractive.math.*;");
			pre += ("import com.jinteractive.gui.*;");
			pre += ("import com.jinteractive.gui.Callback;");
			pre += ("import com.jinteractive.gui.borders.*;");
			pre += ("import com.jinteractive.main.*;");
			pre += "import java.lang.*;";
			pre += "import java.util.*;";
			pre += "import java.util.concurrent.*;";
			pre += "import java.util.function.*;";
			pre += "import java.util.stream.*;";
			pre += "import java.util.regex.*;";
			pre += "import java.io.*;";
			pre += "import java.nio.*;";
			pre += "import java.nio.file.*;";
			pre += "import java.nio.channels.*;";
			pre += "import java.net.*;";
			pre += "import java.net.http.*;";
			pre += "import java.time.*;";
			pre += "import java.time.format.*;";
			pre += "import java.time.temporal.*;";
			pre += "import java.text.*;";
			pre += "import java.nio.charset.*;";
			pre += "import java.util.*;";
			pre += "import java.util.Map;";
			pre += "import java.util.Set;";
			pre += "import java.util.Queue;";
			pre += "import java.util.ArrayList;";
			pre += "import java.util.HashMap;";
			pre += "import java.util.HashSet;";
			pre += "import java.util.LinkedList;";
			pre += "import java.awt.*;";
			pre += "import java.awt.event.*;";
			pre += "import javax.swing.*;";
			pre += "import javax.swing.event.*;";
			pre += "import java.sql.*;";
			pre += ("import com.loom.graph.*;");
			pre += ("import com.loom.*;");

			GroovyShell shell = new GroovyShell();

			shell.setProperty("self", this);
			shell.setProperty("myGraph", getGraph());

			try {
				shell.evaluate(pre + "\n");

			} catch (Exception e) {

			}

			// output.setValue(returned);
		} catch (Exception e) {
			getAttribute("outputs").setValue(e.getStackTrace().toString());
			// e.printStackTrace();
		}

	}

	public void execute() {
		try {
			GroovyShell shell = new GroovyShell();
			shell.setProperty("self", this);

			if (getAttribute("inputs").getValue() != null) {
				JSONObject inputJson = (JSONObject) getAttribute("inputs").getValue();
				// Populate the bindings with input JSON keys as variables
				shell.setProperty("inputs", inputJson);
			} else {
				shell.setProperty("inputs", new JSONObject());
			}

			JSONObject returnsObj = new JSONObject();
			shell.setProperty("outputs", returnsObj);
			String script = "";
			if (getAttribute("script").getValue() != null) {
				script = getAttribute("script").getValue().toString();
			} else {
				script = properties.getString("script");
			}
			String pre = "";
			pre += "import java.net.*;";
			pre += "import java.awt.*;";
			pre += ("import java.net.http.*;");
			pre += ("import java.io.*;");
			pre += ("import java.lang.*;");
			pre += ("import org.json.*;");
			pre += ("import com.jinteractive.math.*;");
			pre += ("import com.jinteractive.gui.*;");
			pre += ("import com.jinteractive.gui.Callback;");
			pre += ("import com.jinteractive.gui.borders.*;");
			pre += ("import com.jinteractive.main.*;");
			pre += ("import java.lang.ProcessBuilder;");
			pre += ("import javax.crypto.*;");
			pre += ("import java.security.*;");
			pre += ("import javax.crypto.spec.PBEKeySpec;");
			pre += ("import java.nio.charset.StandardCharsets;");
			pre += ("import java.security.spec.KeySpec;");
			pre += ("import com.loom.graph.*;");
			pre += ("import com.loom.*;");

			script = pre + script;
			shell.evaluate(script);

			// Filter and output variables ending with '_'
			returnsObj = (JSONObject) shell.getProperty("outputs");

			getAttribute("outputs").setValue(returnsObj);
		} catch (Exception e) {
			getAttribute("outputs").setValue(Arrays.toString(e.getStackTrace()) + ": " + e.getMessage());
		}
	}
}
