package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class JsonArrayToVideoNode extends Node {
    {
        nodeDescription = "Creates a silent Video from a nonempty JSONArray of equal-sized BufferedImages at the requested frame rate, copying frames and computing duration from their count.";
    }

    public JsonArrayToVideoNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, JSONArray.class, "inputArray", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "frameRate", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        JSONArray inputArray = getAttributeValueAs("inputArray", JSONArray.class);
        Float frameRate = getAttributeValueAs("frameRate", Float.class);

        // Validate inputs
        if (inputArray == null || inputArray.length() == 0) {
            setError("Input array must not be empty");
            return;
        }
        if (frameRate == null || frameRate <= 0) {
            setError("Frame rate must be positive");
            return;
        }

        try {
            // Validate and collect frames
            List<BufferedImage> frames = new ArrayList<>(inputArray.length());
            int width = -1;
            int height = -1;
            
            for (int i = 0; i < inputArray.length(); i++) {
                Object item = inputArray.get(i);
                if (!(item instanceof BufferedImage)) {
                    setError("Array element at index " + i + " is not a BufferedImage");
                    return;
                }
                
                BufferedImage frame = (BufferedImage) item;
                
                // Validate first frame dimensions
                if (width == -1 && height == -1) {
                    width = frame.getWidth();
                    height = frame.getHeight();
                }
                // Check that all frames have the same dimensions
                else if (frame.getWidth() != width || frame.getHeight() != height) {
                    setError(String.format(
                        "Frame at index %d has different dimensions (%dx%d) than first frame (%dx%d)",
                        i, frame.getWidth(), frame.getHeight(), width, height
                    ));
                    return;
                }
                
                // Create a deep copy of the frame
                BufferedImage frameCopy = new BufferedImage(width, height, frame.getType());
                frameCopy.createGraphics().drawImage(frame, 0, 0, null);
                frames.add(frameCopy);
            }

            // Calculate duration based on frame count and frame rate
            double duration = frames.size() / (double) frameRate;

            // Create video
            Video result = new Video(
                frames,
                null,  // no audio data
                frameRate,
                null,  // no audio format
                width,
                height,
                duration
            );

            getAttribute("outputVideo").setValue(result);
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error creating video from array: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}