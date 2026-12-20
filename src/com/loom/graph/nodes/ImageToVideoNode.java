package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import javax.sound.sampled.AudioFormat;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageToVideoNode extends Node {
    {
        nodeDescription = "Creates a silent still-image Video lasting the requested duration at frameRate, using ceil(duration*frameRate) copied frames.";
    }

    public ImageToVideoNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "frameRate", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "duration", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Float frameRate = getAttributeValueAs("frameRate", Float.class);
        Double duration = getAttributeValueAs("duration", Double.class);

        // Validate inputs
        if (inputImage == null) {
            setError("Input image must be provided");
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
            // Calculate number of frames needed
            int totalFrames = (int) Math.ceil(duration * frameRate);
            
            // Create list of frames (all the same image)
            List<BufferedImage> frames = new ArrayList<>(totalFrames);
            for (int i = 0; i < totalFrames; i++) {
                // Create a deep copy of the image for each frame
                BufferedImage frameCopy = new BufferedImage(
                    inputImage.getWidth(),
                    inputImage.getHeight(),
                    inputImage.getType()
                );
                frameCopy.createGraphics().drawImage(inputImage, 0, 0, null);
                frames.add(frameCopy);
            }

            // Create video (no audio)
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