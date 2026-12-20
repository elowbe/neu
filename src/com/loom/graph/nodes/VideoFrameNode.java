package com.loom.graph.nodes;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.ArrayList;

public class VideoFrameNode extends Node {
    {
        nodeDescription = "Copies a zero-based inclusive frame range from a Video into an ArrayList of images. Missing endpoints select the full range, and negative indices count from the end; also outputs extracted count.";
    }

    public VideoFrameNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "video", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "startFrame", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "endFrame", IOState.INPUT, false));
        addAttribute(new Attribute(this, ArrayList.class, "frames", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "frameCount", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video video = getAttributeValueAs("video", Video.class);
        Integer startFrame = getAttributeValueAs("startFrame", Integer.class);
        Integer endFrame = getAttributeValueAs("endFrame", Integer.class);
        
        if (video == null) {
            setError("Input video is null");
            return;
        }

        try {
            List<BufferedImage> videoFrames = video.getFrames();
            int totalFrames = videoFrames.size();
            
            // Handle negative indices and defaults
            int start = (startFrame != null) ? normalizeIndex(startFrame, totalFrames) : 0;
            int end = (endFrame != null) ? normalizeIndex(endFrame, totalFrames) : totalFrames - 1;
            
            // Validate frame range
            if (start >= totalFrames || end >= totalFrames || start > end) {
                setError(String.format("Invalid frame range. Valid range is %d to %d, got %d-%d", 
                    -totalFrames, totalFrames - 1, startFrame, endFrame));
                return;
            }

            // Extract frames
            List<BufferedImage> extractedFrames = new ArrayList<>();
            for (int i = start; i <= end; i++) {
                BufferedImage frame = videoFrames.get(i);
                // Create a copy of each frame to prevent modification of original video
                BufferedImage copy = new BufferedImage(
                    frame.getWidth(), 
                    frame.getHeight(), 
                    frame.getType()
                );
                copy.createGraphics().drawImage(frame, 0, 0, null);
                extractedFrames.add(copy);
            }

            setAttributeValue("frames", extractedFrames);
            setAttributeValue("frameCount", extractedFrames.size());
            setAttributeValue("error", null);

        } catch (Exception e) {
            setError("Error extracting frames: " + e.getMessage());
        }
    }

    private int normalizeIndex(int index, int totalFrames) {
        // Convert negative index to positive
        return index < 0 ? totalFrames + index : index;
    }

    private void setError(String message) {
        setAttributeValue("frames", null);
        setAttributeValue("frameCount", null);
        setAttributeValue("error", message);
    }
}