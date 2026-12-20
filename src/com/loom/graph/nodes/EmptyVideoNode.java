package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class EmptyVideoNode extends Node {
    {
        nodeDescription = "Creates a solid-background Video with the requested dimensions, frame rate, duration, and color, using ceil(duration*frameRate) frames and black when no color is supplied.";
    }

    public EmptyVideoNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "frameRate", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "duration", IOState.INPUT, true));
        addAttribute(new Attribute(this, Color.class, "backgroundColor", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Integer width = getAttributeValueAs("width", Integer.class);
        Integer height = getAttributeValueAs("height", Integer.class);
        Float frameRate = getAttributeValueAs("frameRate", Float.class);
        Double duration = getAttributeValueAs("duration", Double.class);
        Color backgroundColor = getAttributeValueAs("backgroundColor", Color.class);

        // Use black as default background color if none specified
        if (backgroundColor == null) {
            backgroundColor = Color.BLACK;
        }

        // Validate inputs
        if (width == null || width <= 0) {
            setError("Width must be positive");
            return;
        }
        if (height == null || height <= 0) {
            setError("Height must be positive");
            return;
        }
        if (frameRate == null || frameRate <= 0) {
            setError("Frame rate must be positive");
            return;
        }
        if (duration == null || duration <= 0) {
            setError("Duration must be positive");
            return;
        }

        try {
            // Calculate total number of frames
            int totalFrames = (int) Math.ceil(duration * frameRate);
            
            // Create a single empty frame
            BufferedImage emptyFrame = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2d = emptyFrame.createGraphics();
            g2d.setColor(backgroundColor);
            g2d.fillRect(0, 0, width, height);
            g2d.dispose();

            // Create list of frames (all empty frames)
            List<BufferedImage> frames = new ArrayList<>(totalFrames);
            for (int i = 0; i < totalFrames; i++) {
                // Create a copy of the empty frame for each frame
                BufferedImage frameCopy = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                frameCopy.createGraphics().drawImage(emptyFrame, 0, 0, null);
                frames.add(frameCopy);
            }

            // Create video (no audio)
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
            setError("Error creating empty video: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}