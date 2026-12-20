package com.loom.graph.nodes;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoBase64Node extends Node {
    {
        nodeDescription = "Base64-encodes a Video's serialized video bytes or the exact bytes of a filePath, preferring the Video input, and returns the string without a data-URL prefix.";
    }

	public VideoBase64Node(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Video.class, "video", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
		this.category = "VIDEO";
	}

    @Override
    public void execute() {
    	Video inputVideo = null;
    	Object v = getAttribute("video").getValue();
    	if (v instanceof Video) {
    		inputVideo = (Video) v;
    	}
    	String filePath = getAttributeValueAs("filePath", String.class);

    	if (inputVideo == null && (filePath == null || filePath.trim().isEmpty())) {
    		setError("Provide either a Video object or a non-empty filePath");
    		return;
    	}

    	try {
    		String base64;
    		if (inputVideo != null) {
    			base64 = inputVideo.toBase64();
    		} else {
    			Path path = Paths.get(filePath);
    			File file = path.toFile();
    			if (!file.exists() || !file.isFile()) {
    				setError("Video file not found: " + filePath);
    				return;
    			}
    			byte[] bytes = Files.readAllBytes(path);
    			base64 = Base64.getEncoder().encodeToString(bytes);
    		}
    		setAttributeValue("output", base64);
    		setAttributeValue("error", null);
    	} catch (IOException e) {
    		setAttributeValue("output", null);
    		setAttributeValue("error", "Failed to encode video: " + e.getMessage());
    	}
    }

    private void setError(String message) {
    	setAttributeValue("output", null);
    	setAttributeValue("error", message);
    }
}


