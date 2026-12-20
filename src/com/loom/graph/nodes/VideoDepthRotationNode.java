package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.media.Video;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

public class VideoDepthRotationNode extends Node {
    {
        nodeDescription = "Rotates each color-video frame in depth using its corresponding depth frame and X/Y angles in radians; requires matching dimensions, frame rate, and frame count and preserves color-video audio/timing.";
    }

    public VideoDepthRotationNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "color-video", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "depth-video", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "rotation-x", IOState.INPUT, true)); // in radians
        addAttribute(new Attribute(this, Number.class, "rotation-y", IOState.INPUT, true)); // in radians
        addAttribute(new Attribute(this, Video.class, "output-video", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video colorVideo = (Video) getAttribute("color-video").getValue();
        Video depthVideo = (Video) getAttribute("depth-video").getValue();
        Double rotX = ((Number) getAttribute("rotation-x").getValue()).doubleValue();
        Double rotY = ((Number) getAttribute("rotation-y").getValue()).doubleValue();

        // Validate input videos
        validateVideos(colorVideo, depthVideo);

        // Process each frame
        List<BufferedImage> rotatedFrames = new ArrayList<>();
        List<BufferedImage> colorFrames = colorVideo.getFrames();
        List<BufferedImage> depthFrames = depthVideo.getFrames();

        for (int i = 0; i < colorFrames.size(); i++) {
            BufferedImage rotatedFrame = DepthRotationNode.generateRotatedImage(
                colorFrames.get(i), 
                depthFrames.get(i), 
                rotX, 
                rotY
            );
            rotatedFrames.add(rotatedFrame);
        }

        // Create output video with rotated frames
        Video outputVideo = new Video(
            rotatedFrames,
            colorVideo.getAudioData(),
            colorVideo.getFrameRate(),
            colorVideo.getAudioFormat(),
            colorVideo.getWidth(),
            colorVideo.getHeight(),
            colorVideo.getDuration()
        );

        setAttribute("output-video", outputVideo);
    }

    private void validateVideos(Video colorVideo, Video depthVideo) {
        if (colorVideo.getFrameCount() != depthVideo.getFrameCount()) {
            throw new IllegalArgumentException("Color and depth videos must have the same number of frames");
        }
        if (colorVideo.getWidth() != depthVideo.getWidth() || colorVideo.getHeight() != depthVideo.getHeight()) {
            throw new IllegalArgumentException("Color and depth videos must have the same dimensions");
        }
        if (Math.abs(colorVideo.getFrameRate() - depthVideo.getFrameRate()) > 0.001) {
            throw new IllegalArgumentException("Color and depth videos must have the same frame rate");
        }
    }
}