package com.loom.graph.nodes;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.image.BufferedImage;
import java.awt.image.RescaleOp;
import java.util.ArrayList;
import java.util.List;

public class VideoBrightnessContrastNode extends Node {
    {
        nodeDescription = "Applies RescaleOp to every video frame using contrast as the multiplier and (1-contrast)+brightness as the offset, preserving source audio and timing.";
    }

    public VideoBrightnessContrastNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "brightness", IOState.INPUT, true)); // 0.0-2.0, 1.0 is normal
        addAttribute(new Attribute(this, Float.class, "contrast", IOState.INPUT, true));   // 0.0-2.0, 1.0 is normal
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        Float brightness = getAttributeValueAs("brightness", Float.class);
        Float contrast = getAttributeValueAs("contrast", Float.class);

        if (inputVideo == null || brightness == null || contrast == null) {
            setError("Input values cannot be null");
            return;
        }

        try {
            List<BufferedImage> processedFrames = new ArrayList<>();
            RescaleOp rescaleOp = new RescaleOp(contrast, (1.0f - contrast) + brightness, null);

            for (BufferedImage frame : inputVideo.getFrames()) {
                BufferedImage processedFrame = new BufferedImage(
                    frame.getWidth(), 
                    frame.getHeight(), 
                    BufferedImage.TYPE_INT_ARGB
                );
                rescaleOp.filter(frame, processedFrame);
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

    private void setError(String message) {
        setAttributeValue("outputVideo", null);
        setAttributeValue("error", message);
    }
}