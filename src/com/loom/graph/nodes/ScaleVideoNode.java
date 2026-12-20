package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.nodes.VideoCompositeSupport.Filter;

public class ScaleVideoNode extends Node {
    {
        nodeDescription = "Scales both Video dimensions by scaleFactor (rounded to whole pixels). interpolation is nearest (default, like Scale Image), bilinear or smooth (area averaging when shrinking). Frames are resampled on the GPU (Vulkan) when available and streamed into an FFmpeg-encoded, file-backed Video, so memory use does not grow with video length; a factor that keeps the size passes the input through unchanged.";
    }

    /** Output this node encoded (not a passed-through input), disposed on reset. */
    private Video lastOutput;

    public ScaleVideoNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "scaleFactor", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "interpolation", IOState.INPUT, false, "nearest")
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
        Double scaleFactor = getAttributeValueAs("scaleFactor", Double.class);
        if (inputVideo == null || scaleFactor == null) {
            setError("One or more required inputs are null");
            return;
        }
        if (!(scaleFactor > 0) || Double.isInfinite(scaleFactor)) {
            setError("Scale factor must be greater than 0");
            return;
        }

        try {
            long width = Math.round(inputVideo.getWidth() * scaleFactor);
            long height = Math.round(inputVideo.getHeight() * scaleFactor);
            if (width < 1 || height < 1) {
                setError("Scale factor " + scaleFactor + " shrinks the " + inputVideo.getWidth() + "x"
                        + inputVideo.getHeight() + " video below one pixel");
                return;
            }
            if (width > Integer.MAX_VALUE || height > Integer.MAX_VALUE) {
                setError("Scale factor " + scaleFactor + " makes the video too large");
                return;
            }
            Filter filter = Filter.parse(getAttributeValueAs("interpolation", String.class), Filter.NEAREST);
            Video scaledVideo = VideoCompositeSupport.resize(inputVideo, (int) width, (int) height, filter);
            if (scaledVideo != inputVideo) {
                lastOutput = scaledVideo;
            }
            setAttributeValue("outputVideo", scaledVideo);
            setAttributeValue("error", null);
        } catch (OutOfMemoryError e) {
            // Working memory is checked up front; this only happens if something
            // else exhausted the heap meanwhile. Report it rather than kill the thread.
            setError("Not enough memory to scale video: " + e.getMessage());
        } catch (Exception e) {
            setError("Error scaling video: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        setAttributeValue("outputVideo", null);
        setAttributeValue("error", errorMessage);
    }
}
