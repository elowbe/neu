package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.nodes.VideoCompositeSupport.Filter;

public class ResizeVideoNode extends Node {
    {
        nodeDescription = "Resizes a Video's frames to the requested exact width and height, allowing aspect-ratio changes. interpolation is smooth (area averaging when shrinking, bilinear when enlarging; default), bilinear or nearest. Frames are resampled on the GPU (Vulkan) when available and streamed into an FFmpeg-encoded, file-backed Video, so memory use does not grow with video length; an input already at the requested size passes through unchanged.";
    }

    /** Output this node encoded (not a passed-through input), disposed on reset. */
    private Video lastOutput;

    public ResizeVideoNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "interpolation", IOState.INPUT, false, "smooth")
                .setOptions((Object[]) VideoCompositeSupport.FILTER_OPTIONS));
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void onGraphReset() {
        super.onGraphReset();
        // The output owns its temp file; disposing deletes it once no clone remains.
        if (lastOutput != null) {
            lastOutput.dispose();
            lastOutput = null;
        }
        setAttributeValue("outputVideo", null);
    }

    @Override
    public void execute() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        Integer width = getAttributeValueAs("width", Integer.class);
        Integer height = getAttributeValueAs("height", Integer.class);

        if (inputVideo == null || width == null || height == null) {
            setError("Input video, width, or height is null");
            return;
        }

        if (width <= 0 || height <= 0) {
            setError("Width and height must be positive");
            return;
        }

        try {
            Filter filter = Filter.parse(getAttributeValueAs("interpolation", String.class), Filter.SMOOTH);
            Video resizedVideo = VideoCompositeSupport.resize(inputVideo, width, height, filter);
            if (resizedVideo != inputVideo) {
                lastOutput = resizedVideo;
            }
            setAttributeValue("outputVideo", resizedVideo);
            setAttributeValue("error", null);
        } catch (OutOfMemoryError e) {
            // Working memory is checked up front; this only happens if something
            // else exhausted the heap meanwhile. Report it rather than kill the thread.
            setError("Not enough memory to resize video: " + e.getMessage());
        } catch (Exception e) {
            setError("Error resizing video: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        setAttributeValue("outputVideo", null);
        setAttributeValue("error", errorMessage);
    }
}
