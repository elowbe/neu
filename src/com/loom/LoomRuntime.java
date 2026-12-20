package com.loom;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;

import org.json.JSONException;
import org.json.JSONObject;

import com.loom.graph.Graph;
import com.loom.graph.nodes.GroovyNode;
import com.loom.graph.nodes.TextNode;

public class LoomRuntime {
	public static void main(String[] args) throws JSONException, IOException {
		
		System.setProperty("polyglot.engine.WarnInterpreterOnly", "false");
		
		if (args.length != 1) {
			System.err.println("Usage: LoomRuntime <graph file>");
			return;
		}
		Graph graph = Graph.fromJSON(new JSONObject(FileLoader.loadExternalFile(args[0])));
		graph.execute();
	}

	public static void startBuild() {
		Graph graph = new Graph();

		
		TextNode text1 = new TextNode(graph);
		GroovyNode script = new GroovyNode(graph);

		
		
		text1.setAttribute("input", "println(\"hello world\"); outputs.put(\"test\", 5);");
		script.getAttribute("script").connect(text1.getAttribute("output"));

		//System.out.println(graph.toJSON().toString(4));

		graph.execute();

		//System.out.println(graph.findAttribute(1, "outputs").getValue().toString());
	}

	public static void startFile() {
		Graph graph = Graph.fromJSON(new JSONObject(readFile("text.loom")));
		//System.out.println(graph.toJSON().toString(4));
		graph.findNode(0).setAttribute("url", "http://localhost");
		graph.findNode(0).setAttribute("method", "GET");
		
		graph.findNode(1).setAttribute("input", "hello world adas dasd");
		

		graph.execute();

		System.out.println(graph.findAttribute(2, "output").getValue().toString());
	}

	public static String readFile(String filePath) {
		try {
			return new String(Files.readAllBytes(Paths.get(filePath)));
		} catch (Exception e) {
			return "";
		}
	}
}
