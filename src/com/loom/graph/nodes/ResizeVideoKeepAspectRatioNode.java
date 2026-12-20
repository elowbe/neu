package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.nodes.VideoCompositeSupport.Filter;

public class ResizeVideoKeepAspectRatioNode extends Node {
    {
        nodeDescription = "Resizes every Video frame proportionally to fit maximum dimensions (allowing enlargement, without padding), rounds target dimensions up to even values, and preserves audio and frame timing. interpolation is smooth (area averaging when shrinking, bilinear when enlarging; default), bilinear or nearest. Frames are resampled on the GPU (Vulkan) when available and streamed into an FFmpeg-encoded, file-backed Video, so memory use does not grow with video length; an input that already fits exactly passes through unchanged.";
    }

    /** Output this node encoded (not a passed-through input), disposed on reset. */
    private Video lastOutput;

    public ResizeVideoKeepAspectRatioNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "maxWidth", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "maxHeight", IOState.INPUT, true));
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
        Integer maxWidth = getAttributeValueAs("maxWidth", Integer.class);
        Integer maxHeight = getAttributeValueAs("maxHeight", Integer.class);

        if (inputVideo == null || maxWidth == null || maxHeight == null) {
            setError("Input video, max width, and max height are required");
            return;
        }
        if (maxWidth <= 0 || maxHeight <= 0) {
            setError("Max width and height must be positive");
            return;
        }

        try {
            int originalWidth = inputVideo.getWidth();
            int originalHeight = inputVideo.getHeight();

            // The largest proportional size that fits, rounded, then up to even
            // values so the output encodes as widely playable yuv420p.
            double scale = Math.min((double) maxWidth / originalWidth, (double) maxHeight / originalHeight);
            int newWidth = (int) Math.max(1, Math.round(originalWidth * scale));
            int newHeight = (int) Math.max(1, Math.round(originalHeight * scale));
            newWidth += newWidth % 2;
            newHeight += newHeight % 2;

            Filter filter = Filter.parse(getAttributeValueAs("interpolation", String.class), Filter.SMOOTH);
            Video resizedVideo = VideoCompositeSupport.resize(inputVideo, newWidth, newHeight, filter);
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
