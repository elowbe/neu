package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.Video;
import com.loom.Audio;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class GetObjectFileExtension extends Node {
    {
        nodeDescription = "Chooses a default serialization extension for a runtime value: .json for JSON, .png for images, .mp4 for Video, the format's own extension for Audio, an empty extension for byte arrays, and .txt otherwise.";
    }

	public GetObjectFileExtension(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "data", IOState.INPUT, true));

		addAttribute(new Attribute(this, String.class, "file-extension", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object data = getAttribute("data").getValue();
		if (data instanceof JSONArray) {
			setAttribute("file-extension", ".json");
		} else if (data instanceof JSONObject) {
			setAttribute("file-extension", ".json");
		} else if (data instanceof BufferedImage) {
			setAttribute("file-extension", ".png");
		} else if (data instanceof Video) {
			setAttribute("file-extension", ".mp4");
		} else if (data instanceof Audio audio) {
			setAttribute("file-extension", "." + audio.getExtension());
		} else if (data instanceof byte[]) {
			setAttribute("file-extension", "");
		} else {
			setAttribute("file-extension", ".txt");
		}

	}

}