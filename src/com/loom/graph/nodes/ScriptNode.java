package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Arrays;

import org.json.JSONArray;
import org.json.JSONObject;
import org.lwjgl.BufferUtils;

import com.loom.Constants;
import com.loom.GLContextManager;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import groovy.lang.GroovyShell;

public class ScriptNode extends Node {
    {
        nodeDescription = "Executes Groovy source with self, myGraph, parameters, and dynamically named typed inputs bound into the script environment, then publishes outputs and any error. Scripts may perform arbitrary runtime actions.";
    }

	

	public ScriptNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "script", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "outputs", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
		properties.put("script", "");
		category = Constants.CATAGORY_GROOVY;
	}

	@Override
	public void execute() {
		JSONArray parameters = null;
		
		if (parameters == null) {
			parameters = new JSONArray();
		}

		// Process dynamic attributes like ShaderApplyNode
		for (Attribute attr : getAttributes()) {
			String attrName = attr.label;
			if (attrName.startsWith("(") && attrName.contains(")")) {
				// Parse the type and name from the attribute
				String type = attrName.substring(1, attrName.indexOf(")")).trim();
				String name = attrName.substring(attrName.indexOf(")") + 1).trim();
				Object value = attr.getValue();

				if (value != null) {
					// Create a parameter object for the script input
					JSONObject param = new JSONObject();
					param.put("name", name);
					param.put("type", type);
					if (value instanceof Float[]) {
						param.put("value", new JSONArray((Float[])value));
					} else {
						param.put("value", value);
					}
					parameters.put(param);
				}
			}
		}

		try {
			GroovyShell shell = new GroovyShell();
			shell.setProperty("self", this);
			shell.setProperty("myGraph", getGraph());
			shell.setProperty("parameters", parameters);

			// Set up individual parameter variables for easier access
			for (int i = 0; i < parameters.length(); i++) {
				JSONObject param = parameters.getJSONObject(i);
				String name = param.getString("name");
				Object value = param.get("value");
				shell.setProperty(name, value);
			}

			String script = "";
			if (getAttribute("script").getValue() != null) {
				script = getAttribute("script").getValue().toString();
			} else {
				script = properties.getString("script");
			}

			// Add imports like GroovyNode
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

			script = pre + script;
			
			// Execute the script
			shell.evaluate(script);
			
			// Collect outputs - find all variables ending with underscore
			JSONObject outputs = new JSONObject();
			for (Object key : shell.getContext().getVariables().keySet()) {
				String varName = key.toString();
				if (varName.endsWith("_")) {
					// Remove the underscore for the output name
					String outputName = varName.substring(0, varName.length() - 1);
					Object value = shell.getContext().getVariable(varName);
					outputs.put(outputName, value);
				}
			}

			setAttributeValue("outputs", outputs);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setAttributeValue("error", "Script execution failed: " + e.getMessage());
			setAttributeValue("outputs", new JSONObject());
			e.printStackTrace();
		}
	}

	@Override
	public void onGraphReset() {
		// No OpenGL resources to clean up for this node
	}
}