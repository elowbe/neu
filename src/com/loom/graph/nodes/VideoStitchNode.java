package com.loom.graph.nodes;

import java.util.Arrays;

import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoStitchNode extends Node {
    {
        nodeDescription = "Concatenates video1 followed by video2 through VideoEditor.stitch; requires identical frame dimensions and returns one combined Video.";
    }

    public VideoStitchNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "video1", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "video2", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video video1 =  getAttributeValueAs("video1", Video.class);
        Video video2 = getAttributeValueAs("video2", Video.class);
        
        if (video1 == null || video2 == null) {
            setError("Both input videos must be provided");
            return;
        }

        if (video1.getWidth() != video2.getWidth() || video1.getHeight() != video2.getHeight()) {
            setError(String.format(
                "Video dimensions must match. Video 1: %dx%d, Video 2: %dx%d",
                video1.getWidth(), video1.getHeight(),
                video2.getWidth(), video2.getHeight()
            ));
            return;
        }

        try {
            Video result = VideoEditor.stitch(Arrays.asList(video1, video2));
            getAttribute("outputVideo").setValue(result);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error stitching videos: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}