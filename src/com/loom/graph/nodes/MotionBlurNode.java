package com.loom.graph.nodes;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class MotionBlurNode extends Node {
    {
        nodeDescription = "Blends each video frame with up to blurFrames previous frames at decreasing opacity controlled by blurStrength, returning a new Video with the source audio and timing.";
    }

    public MotionBlurNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "blurFrames", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "blurStrength", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        Integer blurFrames = getAttributeValueAs("blurFrames", Number.class).intValue();
        Float blurStrength = getAttributeValueAs("blurStrength", Number.class).floatValue();

        // Validate inputs
        if (inputVideo == null) {
            setError("Input video must be provided");
            return;
        }
        if (blurFrames == null || blurFrames < 1) {
            setError("Blur frames must be at least 1");
            return;
        }
        if (blurStrength == null || blurStrength <= 0 || blurStrength > 1) {
            setError("Blur strength must be between 0 and 1");
            return;
        }

        try {
            List<BufferedImage> inputFrames = inputVideo.getFrames();
            List<BufferedImage> outputFrames = new ArrayList<>(inputFrames.size());
            
            int width = inputVideo.getWidth();
            int height = inputVideo.getHeight();

            // Process each frame
            for (int i = 0; i < inputFrames.size(); i++) {
                // Create output frame
                BufferedImage blurredFrame = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g2d = blurredFrame.createGraphics();
                
                // Draw the current frame at full opacity
                g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 1.0f));
                g2d.drawImage(inputFrames.get(i), 0, 0, null);
                
                // Blend previous frames with decreasing opacity
                float baseOpacity = blurStrength / blurFrames;
                for (int j = 1; j <= blurFrames && i - j >= 0; j++) {
                    float opacity = baseOpacity * (blurFrames - j + 1);
                    g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity));
                    g2d.drawImage(inputFrames.get(i - j), 0, 0, null);
                }
                
                g2d.dispose();
                outputFrames.add(blurredFrame);
            }

            // Create output video
            Video outputVideo = new Video(
                outputFrames,
                inputVideo.getAudioData(),  // Keep original audio
                inputVideo.getFrameRate(),
                inputVideo.getAudioFormat(),
                width,
                height,
                inputVideo.getDuration()
            );

            getAttribute("outputVideo").setValue(outputVideo);
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error applying motion blur: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}