package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoLoopNode extends Node {
    {
        nodeDescription = "Uses VideoEditor.loop to repeat the input Video the requested integer number of loops and returns the combined Video.";
    }

    public VideoLoopNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "loops", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video inputVideo = (Video) getAttribute("inputVideo").getValue();
        Number loops = (Number) getAttribute("loops").getValue();

        if (inputVideo == null || loops == null) {
            setError("Input video or loops count is null");
            return;
        }

        try {
            Video result = VideoEditor.loop(inputVideo, loops.intValue());
            getAttribute("outputVideo").setValue(result);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            setError("Error creating video loop: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}