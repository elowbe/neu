package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoReverseNode extends Node {
    {
        nodeDescription = "Reverses video frame order through VideoEditor.reverse and returns a silent Video; source audio is omitted rather than reversed.";
    }

    public VideoReverseNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video inputVideo = (Video) getAttribute("inputVideo").getValue();

        if (inputVideo == null) {
            setError("Input video is null");
            return;
        }

        try {
            Video result = VideoEditor.reverse(inputVideo);
            getAttribute("outputVideo").setValue(result);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error reversing video: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}