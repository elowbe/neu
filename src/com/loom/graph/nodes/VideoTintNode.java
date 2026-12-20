package com.loom.graph.nodes;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.image.BufferedImage;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

public class VideoTintNode extends Node {
    {
        nodeDescription = "Multiplies each video frame's red, green, and blue channels by independent tint factors, clamps channels, and preserves alpha, audio, and timing.";
    }

    public VideoTintNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "redTint", IOState.INPUT, true));   // 0.0-2.0
        addAttribute(new Attribute(this, Float.class, "greenTint", IOState.INPUT, true)); // 0.0-2.0
        addAttribute(new Attribute(this, Float.class, "blueTint", IOState.INPUT, true));  // 0.0-2.0
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        Float redTint = getAttributeValueAs("redTint", Float.class);
        Float greenTint = getAttributeValueAs("greenTint", Float.class);
        Float blueTint = getAttributeValueAs("blueTint", Float.class);

        if (inputVideo == null || redTint == null || greenTint == null || blueTint == null) {
            setError("Input values cannot be null");
            return;
        }

        try {
            List<BufferedImage> processedFrames = new ArrayList<>();

            for (BufferedImage frame : inputVideo.getFrames()) {
                BufferedImage processedFrame = new BufferedImage(
                    frame.getWidth(), 
                    frame.getHeight(), 
                    BufferedImage.TYPE_INT_ARGB
                );

                for (int x = 0; x < frame.getWidth(); x++) {
                    for (int y = 0; y < frame.getHeight(); y++) {
                        Color color = new Color(frame.getRGB(x, y), true);
                        int red = clamp((int)(color.getRed() * redTint));
                        int green = clamp((int)(color.getGreen() * greenTint));
                        int blue = clamp((int)(color.getBlue() * blueTint));
                        Color newColor = new Color(red, green, blue, color.getAlpha());
                        processedFrame.setRGB(x, y, newColor.getRGB());
                    }
                }
                processedFrames.add(processedFrame);
            }

            Video outputVideo = new Video(
                processedFrames,
                inputVideo.getAudioData(),
                inputVideo.getFrameRate(),
                inputVideo.getAudioFormat(),
                inputVideo.getWidth(),
                inputVideo.getHeight(),
                inputVideo.getDuration()
            );

            setAttributeValue("outputVideo", outputVideo);
            setAttributeValue("error", null);

        } catch (Exception e) {
            setError("Error processing video: " + e.getMessage());
        }
    }

    private int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private void setError(String message) {
        setAttributeValue("outputVideo", null);
        setAttributeValue("error", message);
    }
}