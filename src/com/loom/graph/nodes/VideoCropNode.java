package com.loom.graph.nodes;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

public class VideoCropNode extends Node {
    {
        nodeDescription = "Crops every video frame to targetWidth/targetHeight at center, top, or bottom alignment and returns a Video retaining the original audio and timing.";
    }

    public VideoCropNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "targetWidth", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "targetHeight", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "cropPosition", IOState.INPUT, false)); // "center", "top", "bottom"
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        Integer targetWidth = getAttributeValueAs("targetWidth", Integer.class);
        Integer targetHeight = getAttributeValueAs("targetHeight", Integer.class);
        String cropPosition = getAttributeValueAs("cropPosition", String.class);

        if (inputVideo == null || targetWidth == null || targetHeight == null) {
            setError("Input values cannot be null");
            return;
        }

        if (cropPosition == null) {
            cropPosition = "center";
        }

        try {
            int sourceWidth = inputVideo.getWidth();
            int sourceHeight = inputVideo.getHeight();

            if (targetWidth > sourceWidth || targetHeight > sourceHeight) {
                setError("Target dimensions cannot be larger than source dimensions");
                return;
            }

            int x = 0;
            int y = 0;

            // Calculate crop position
            switch (cropPosition.toLowerCase()) {
                case "center":
                    x = (sourceWidth - targetWidth) / 2;
                    y = (sourceHeight - targetHeight) / 2;
                    break;
                case "top":
                    x = (sourceWidth - targetWidth) / 2;
                    y = 0;
                    break;
                case "bottom":
                    x = (sourceWidth - targetWidth) / 2;
                    y = sourceHeight - targetHeight;
                    break;
                default:
                    setError("Invalid crop position. Use 'center', 'top', or 'bottom'");
                    return;
            }

            List<BufferedImage> processedFrames = new ArrayList<>();

            for (BufferedImage frame : inputVideo.getFrames()) {
                BufferedImage croppedFrame = frame.getSubimage(x, y, targetWidth, targetHeight);
                processedFrames.add(croppedFrame);
            }

            Video outputVideo = new Video(
                processedFrames,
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
            setError("Error processing video: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputVideo", null);
        setAttributeValue("error", message);
    }
}