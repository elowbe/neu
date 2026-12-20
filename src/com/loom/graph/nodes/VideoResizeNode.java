package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoResizeNode extends Node {
    {
        nodeDescription = "Uses VideoEditor.resize to resize a Video to targetWidth while preserving its aspect ratio and returns the resized Video.";
    }

    public VideoResizeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "targetWidth", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video inputVideo = (Video) getAttribute("inputVideo").getValue();
        Number targetWidth = (Number) getAttribute("targetWidth").getValue();

        if (inputVideo == null || targetWidth == null) {
            setError("Input video or target width is null");
            return;
        }

        try {
            Video result = VideoEditor.resize(inputVideo, targetWidth.intValue());
            getAttribute("outputVideo").setValue(result);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error resizing video: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}