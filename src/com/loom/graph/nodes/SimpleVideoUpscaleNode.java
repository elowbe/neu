package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class SimpleVideoUpscaleNode extends Node {
    {
        nodeDescription = "Resizes video frames by a scale factor or a target width/height while preserving aspect ratio where appropriate, using conventional image resampling and retaining audio/timing.";
    }

    public SimpleVideoUpscaleNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "scaleMode", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "scaleFactor", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        
        getAttribute("scaleMode").setValue("scale");
    }

    @Override
    public void execute() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        String mode = getAttributeValueAs("scaleMode", String.class);
        Double factor = getAttributeValueAs("scaleFactor", Double.class);

        if (inputVideo == null || mode == null || factor == null) {
            setError("Input video, scale mode, and scale factor are required");
            return;
        }

        if (factor <= 0) {
            setError("Scale factor must be positive");
            return;
        }

        try {
            // Calculate target dimensions based on mode while preserving aspect ratio
            int sourceWidth = inputVideo.getWidth();
            int sourceHeight = inputVideo.getHeight();
            int targetWidth;
            int targetHeight;

            switch (mode.toLowerCase()) {
                case "width":
                    // Scale based on target width
                    targetWidth = (int) Math.round(factor);
                    targetHeight = (int) Math.round((double) targetWidth * sourceHeight / sourceWidth);
                    break;

                case "height":
                    // Scale based on target height
                    targetHeight = (int) Math.round(factor);
                    targetWidth = (int) Math.round((double) targetHeight * sourceWidth / sourceHeight);
                    break;

                case "scale":
                    // Direct scaling factor
                    targetWidth = (int) Math.round(sourceWidth * factor);
                    targetHeight = (int) Math.round(sourceHeight * factor);
                    break;

                default:
                    setError("Invalid scale mode. Use 'width', 'height', or 'scale'");
                    return;
            }

            // Get source frames
            List<BufferedImage> inputFrames = inputVideo.getFrames();
            List<BufferedImage> outputFrames = new ArrayList<>();

            // Process each frame
            for (BufferedImage inputFrame : inputFrames) {
                // Create new frame at target size
                BufferedImage outputFrame = new BufferedImage(
                    targetWidth,
                    targetHeight,
                    BufferedImage.TYPE_INT_ARGB
                );

                // Get graphics context and set to nearest neighbor interpolation
                Graphics2D g2d = outputFrame.createGraphics();
                g2d.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                );

                // Draw scaled image
                g2d.drawImage(
                    inputFrame,
                    0, 0, targetWidth, targetHeight,
                    0, 0, inputFrame.getWidth(), inputFrame.getHeight(),
                    null
                );

                g2d.dispose();
                outputFrames.add(outputFrame);
            }

            // Create output video with same timing but new dimensions
            Video outputVideo = new Video(
                outputFrames,
                inputVideo.getAudioData(),
                inputVideo.getFrameRate(),
                inputVideo.getAudioFormat(),
                targetWidth,
                targetHeight,
                inputVideo.getDuration()
            );

            setAttributeValue("outputVideo", outputVideo);
            setAttributeValue("error", null);

        } catch (Exception e) {
            setError("Error upscaling video: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputVideo", null);
        setAttributeValue("error", message);
    }
}