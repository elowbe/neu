package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class SingleFrameVideoNode extends Node {
    {
        nodeDescription = "Copies one image into a silent one-frame Video whose duration is 1/frameRate seconds.";
    }

    public SingleFrameVideoNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "frameRate", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Float frameRate = getAttributeValueAs("frameRate", Float.class);

        // Validate inputs
        if (inputImage == null) {
            setError("Input image must be provided");
            return;
        }
        if (frameRate == null || frameRate <= 0) {
            setError("Frame rate must be positive");
            return;
        }

        try {
            // Create a deep copy of the input image
            BufferedImage frameCopy = new BufferedImage(
                inputImage.getWidth(),
                inputImage.getHeight(),
                inputImage.getType()
            );
            frameCopy.createGraphics().drawImage(inputImage, 0, 0, null);

            // Create single-frame video
            List<BufferedImage> frames = new ArrayList<>(1);
            frames.add(frameCopy);

            // Duration will be 1/frameRate seconds (duration of a single frame)
            double duration = 1.0 / frameRate;

            Video result = new Video(
                frames,
                null,  // no audio data
                frameRate,
                null,  // no audio format
                inputImage.getWidth(),
                inputImage.getHeight(),
                duration
            );

            getAttribute("outputVideo").setValue(result);
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error creating video: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}