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
import com.loom.LoomSettings;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class WriteFileNode extends Node {
    {
        nodeDescription = "Writes runtime data to a path resolved against Loom's user directory: images as PNG, Videos through saveToFile, Audio in the format the path's extension names, JSON as formatted text, and bytes/text with optional append. Returns success and a message.";
    }

	public WriteFileNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "data", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));

		Attribute append = new Attribute(this, Boolean.class, "append", IOState.INPUT, false);
		append.setValue(false);
		addAttribute(append);

		addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "message", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object data = getAttribute("data").getValue();
		if (data instanceof JSONArray) {
			JSONArray arr = (JSONArray) data;
			data = arr.toString(4);
		} else if (data instanceof JSONObject) {
			JSONObject arr = (JSONObject) data;
			data = arr.toString(4);
		}
		String filePath = (String) (getAttribute("filePath").getValue().toString());
		Boolean append = (Boolean) getAttribute("append").getValue();

		try {
			Path path = resolvePath(filePath);
			if (data instanceof BufferedImage) {
				writeImage((BufferedImage) data, path);
			} else if (data instanceof Video) {
				Video video = (Video) data;
				video.saveToFile(path.toString());
			} else if (data instanceof Audio audio) {
				audio.saveToFile(path.toString());
			} else if (data instanceof byte[]) {
				writeBytes((byte[]) data, path, append);
			} else {
				writeString((String) data.toString(), path, append);
			}
			setAttribute("success", true);
			setAttribute("message", "File successfully written: " + path);
		} catch (Exception e) {
			setAttribute("success", false);
			setAttribute("message", "Error writing file: " + e.getMessage());
		}
	}

	static Path resolvePath(String filePath) {
		Path path = Paths.get(filePath);
		if (!path.isAbsolute()) {
			path = LoomSettings.userDirectoryPath().resolve(path);
		}
		return path.toAbsolutePath().normalize();
	}

	private void writeImage(BufferedImage image, Path path) throws IOException {
		ImageIO.write(image, "png", path.toFile());
	}

	private void writeBytes(byte[] data, Path path, boolean append) throws IOException {
		try (OutputStream os = append ? new FileOutputStream(path.toFile(), true) : Files.newOutputStream(path)) {
			os.write(data);
		}
	}

	private void writeString(String content, Path path, boolean append) throws IOException {
		try (BufferedWriter writer = new BufferedWriter(new FileWriter(path.toFile(), append))) {
			writer.write(content);
		}
	}
}
