package com.loom.graph.nodes;

import java.util.Locale;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.nodes.VideoCompositeSupport.Layout;
import com.loom.graph.nodes.VideoCompositeSupport.Track;

public class VideoSideStitchNode extends Node {
    {
        nodeDescription = "Joins corresponding frames of two Videos at the higher frame rate, either side by side (scaled to a common height, leftVideo on the left) or stacked top-bottom (scaled to a common width, leftVideo on top), chosen by arrangement; auto picks side by side for a landscape or square leftVideo and top-bottom for a portrait one. arrangementUsed reports the result as SBS or TB. Repeats frames/loops the shorter input to fill the longer sequence and uses available source audio. Frames are composited on the GPU (Vulkan) when available and streamed into an FFmpeg-encoded, file-backed Video, so memory use does not grow with video length.";
    }

    static final String SIDE_BY_SIDE = "side-by-side";
    static final String TOP_BOTTOM = "top-bottom";
    static final String AUTO = "auto";

    private Video lastOutput;

    public VideoSideStitchNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "leftVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "rightVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "arrangement", IOState.INPUT, false, SIDE_BY_SIDE)
                .setOptions(SIDE_BY_SIDE, TOP_BOTTOM, AUTO));
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        // "SBS" or "TB": the arrangement actually used, which matters when auto chose it.
        addAttribute(new Attribute(this, String.class, "arrangementUsed", IOState.OUTPUT, false));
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
        setAttributeValue("arrangementUsed", null);
    }

    @Override
    public void execute() {
        Video leftVideo = getAttributeValueAs("leftVideo", Video.class);
        Video rightVideo = getAttributeValueAs("rightVideo", Video.class);

        if (leftVideo == null || rightVideo == null) {
            setError("Both input videos are required");
            return;
        }
        if (leftVideo.getFrameCount() == 0 || rightVideo.getFrameCount() == 0) {
            setError("Both input videos must have frames");
            return;
        }

        String arrangement = getAttributeValueAs("arrangement", String.class);
        if (arrangement == null || arrangement.isBlank()) {
            arrangement = SIDE_BY_SIDE;
        }
        arrangement = arrangement.trim().toLowerCase(Locale.ROOT);
        boolean stacked;
        switch (arrangement) {
        case SIDE_BY_SIDE -> stacked = false;
        case TOP_BOTTOM -> stacked = true;
        // Landscape (or square) frames sit side by side; portrait ones stack.
        case AUTO -> stacked = leftVideo.getHeight() > leftVideo.getWidth();
        default -> {
            setError("arrangement must be " + SIDE_BY_SIDE + ", " + TOP_BOTTOM + " or " + AUTO + ", not "
                    + arrangement);
            return;
        }
        }

        try {
            Video outputVideo = stitch(leftVideo, rightVideo, stacked);
            lastOutput = outputVideo;
            setAttributeValue("outputVideo", outputVideo);
            setAttributeValue("arrangementUsed", stacked ? "TB" : "SBS");
            setAttributeValue("error", null);
        } catch (OutOfMemoryError e) {
            // Working memory is checked up front; this only happens if something
            // else exhausted the heap meanwhile. Report it rather than kill the thread.
            setError("Not enough memory to stitch videos: " + e.getMessage());
        } catch (Exception e) {
            setError("Error stitching videos: " + e.getMessage());
        }
    }

    private Video stitch(Video leftVideo, Video rightVideo, boolean stacked) throws Exception {
        // Determine target frame rate (use the higher of the two)
        float targetFps = Math.max(leftVideo.getFrameRate(), rightVideo.getFrameRate());

        // Repeat frames of the slower video, then loop the shorter sequence.
        int leftMultiplier = calculateFrameMultiplier(leftVideo.getFrameRate(), targetFps);
        int rightMultiplier = calculateFrameMultiplier(rightVideo.getFrameRate(), targetFps);
        int leftFrameCount = leftVideo.getFrameCount(), rightFrameCount = rightVideo.getFrameCount();
        long targetFrameCount = Math.max((long) leftFrameCount * leftMultiplier,
                (long) rightFrameCount * rightMultiplier);
        if (targetFrameCount > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Stitched video would have too many frames");
        }

        // leftVideo goes on the left, or on top when stacked.
        Layout layout = stacked
                ? Layout.stacked(leftVideo.getWidth(), leftVideo.getHeight(), rightVideo.getWidth(),
                        rightVideo.getHeight())
                : Layout.sideBySide(leftVideo.getWidth(), leftVideo.getHeight(), rightVideo.getWidth(),
                        rightVideo.getHeight());
        // Audio from the left video, else the right.
        Video audioSource = leftVideo.getAudioFormat() != null ? leftVideo : rightVideo;
        return VideoCompositeSupport.render(layout, targetFps, (int) targetFrameCount,
                new Track(leftVideo, i -> (i / leftMultiplier) % leftFrameCount),
                new Track(rightVideo, i -> (i / rightMultiplier) % rightFrameCount), audioSource);
    }

    private int calculateFrameMultiplier(float sourceFps, float targetFps) {
        if (sourceFps >= targetFps) {
            return 1;
        }
        return Math.round(targetFps / sourceFps);
    }

    private void setError(String message) {
        setAttributeValue("outputVideo", null);
        setAttributeValue("arrangementUsed", null);
        setAttributeValue("error", message);
    }
}
