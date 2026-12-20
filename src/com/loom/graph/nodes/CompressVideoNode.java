package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.CompressedVideo;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class CompressVideoNode extends Node {
    {
        nodeDescription = "Copies a Video's frames into a CompressedVideo using quality from zero to one while preserving dimensions and frame rate; outputs the compressed video object rather than a file.";
    }

    public CompressVideoNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "quality", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, CompressedVideo.class, "compressedVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        
        // Set default quality to 0.5 (medium quality)
        getAttribute("quality").setValue(0.5f);
    }

    @Override
    public void execute() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        Float quality = getAttributeValueAs("quality", Float.class);
        
        // Validate inputs
        if (!validateInputs(inputVideo, quality)) {
            return;
        }

        try {
            // Create a deep copy of input frames
            List<BufferedImage> frameCopies = new ArrayList<>();
            for (BufferedImage frame : inputVideo.getFrames()) {
                BufferedImage copy = new BufferedImage(frame.getWidth(), frame.getHeight(), frame.getType());
                copy.createGraphics().drawImage(frame, 0, 0, null);
                frameCopies.add(copy);
            }
            
            // Create compressed video with the copied frames
            CompressedVideo compressedVideo = new CompressedVideo(
                frameCopies,
                inputVideo.getFrameRate(),
                inputVideo.getWidth(),
                inputVideo.getHeight(),
                quality
            );

            // Output results
            getAttribute("compressedVideo").setValue(compressedVideo);
            getAttribute("error").setValue(null);

            // Log compression results
            System.out.println("Video compression completed:");
            System.out.println("Original video: " + inputVideo.toString());
            System.out.println("Compressed video: " + compressedVideo.toString());

        } catch (Exception e) {
            setError("Failed to compress video: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private boolean validateInputs(Video inputVideo, Float quality) {
        if (inputVideo == null) {
            setError("Input video must be provided");
            return false;
        }

        if (quality == null) {
            setError("Quality must be provided");
            return false;
        }

        if (quality < 0.0f || quality > 1.0f) {
            setError("Quality must be between 0.0 and 1.0");
            return false;
        }

        return true;
    }

    private void setError(String errorMessage) {
        getAttribute("compressedVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }

    @Override
    public String toString() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        Float quality = getAttributeValueAs("quality", Float.class);
        CompressedVideo output = getAttributeValueAs("compressedVideo", CompressedVideo.class);
        
        StringBuilder sb = new StringBuilder("CompressVideoNode{");
        sb.append("quality=").append(quality != null ? String.format("%.2f", quality) : "null");
        
        if (inputVideo != null) {
            sb.append(", input=").append(inputVideo.toString());
        }
        
        if (output != null) {
            sb.append(", output=").append(output.toString());
        }
        
        String error = getAttributeValueAs("error", String.class);
        if (error != null) {
            sb.append(", error='").append(error).append("'");
        }
        
        sb.append("}");
        return sb.toString();
    }
}