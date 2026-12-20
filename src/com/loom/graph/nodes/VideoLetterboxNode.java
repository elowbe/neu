package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.nodes.VideoCompositeSupport.Layout;
import com.loom.graph.nodes.VideoCompositeSupport.Track;

public class VideoLetterboxNode extends Node {
    {
        nodeDescription = "Adds black side padding to portrait Videos to produce a 4:3 frame while preserving height; landscape and square inputs pass through unchanged. Frames are composited on the GPU (Vulkan) when available and streamed into an FFmpeg-encoded, file-backed Video, so memory use does not grow with video length.";
    }

    private static final double TARGET_ASPECT_RATIO = 4.0 / 3.0;

    /** Output this node encoded (not a passed-through input), disposed on reset. */
    private Video lastOutput;

    public VideoLetterboxNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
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

        if (inputVideo == null) {
            setError("Input video is null");
            return;
        }

        try {
            int width = inputVideo.getWidth(), height = inputVideo.getHeight();
            double currentAspectRatio = (double) width / height;

            // Only portrait videos (aspect ratio < 1) get padded out to 4:3.
            if (currentAspectRatio < 1 && Math.abs(currentAspectRatio - TARGET_ASPECT_RATIO) > 0.01) {
                if (inputVideo.getFrameCount() == 0) {
                    throw new IllegalArgumentException("Input video has no frames");
                }
                // Keep the height; center the video between black side bars.
                int targetWidth = (int) Math.round(height * TARGET_ASPECT_RATIO);
                Layout layout = Layout.centered(width, height, targetWidth, height);
                Video result = VideoCompositeSupport.render(layout, inputVideo.getFrameRate(),
                        inputVideo.getFrameCount(), new Track(inputVideo, i -> i), null, inputVideo);
                lastOutput = result;
                setAttributeValue("outputVideo", result);
            } else {
                // Landscape and square videos pass through unchanged.
                setAttributeValue("outputVideo", inputVideo);
            }
            setAttributeValue("error", null);
        } catch (OutOfMemoryError e) {
            // Working memory is checked up front; this only happens if something
            // else exhausted the heap meanwhile. Report it rather than kill the thread.
            setError("Not enough memory to letterbox video: " + e.getMessage());
        } catch (Exception e) {
            setError("Error adding letterbox: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        setAttributeValue("outputVideo", null);
        setAttributeValue("error", errorMessage);
    }
}
