package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.splat.SplatProcessNode;
import com.loom.splat.SplatTools;
import com.jinteractive.media.Video;
import org.bytedeco.javacv.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.Locale;
import javax.imageio.ImageIO;

/** Streams every decoded video frame into a new PNG image directory. */
public class VideoFramesToDirectoryNode extends SplatProcessNode {
    {
        nodeDescription = "Decodes all frames from a Video or video path into sequential PNG files in a new pipeline run directory, honoring timeout/cancellation, and returns the images directory and frame count.";
    }

    public VideoFramesToDirectoryNode(Graph graph) {
        super(graph);
        input("video", Video.class, null);
        input("video-path", String.class, "");
        output("images-directory", String.class);
        output("frame-count", Number.class);
    }
    @Override protected void perform() throws Exception {
        Video video = getAttributeValueAs("video", Video.class);
        if (video != null && video.isDisposed()) throw new IllegalArgumentException("Video has been disposed");
        // A Video may carry lazy trim/resize edits; never bypass them by reopening its source.
        String path = video == null ? text("video-path") : video.canStreamOriginal() ? video.getSourcePath() : "";
        if (video == null && path.isBlank()) throw new IllegalArgumentException("Connect video or provide video-path");
        if (!path.isBlank() && !Files.isRegularFile(Path.of(path))) throw new IllegalArgumentException("Video file does not exist: " + path);
        begin("frames-");
        Path images = Files.createDirectory(runDirectory.resolve("images"));
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(integer("timeout-seconds", 1, 604800));
        int count = 0;
        if (!path.isBlank()) {
            try (FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(path); Java2DFrameConverter converter = new Java2DFrameConverter()) {
                grabber.start();
                Frame frame;
                while ((frame = grabber.grabImage()) != null) {
                    check(deadline);
                    save(images, ++count, converter.convert(frame));
                }
            }
        } else {
            if (video.getFrames() == null) throw new IllegalArgumentException("Video has been disposed");
            var frames = video.getFrames();
            // Indexed access also avoids leaving a Video lazy iterator's FFmpeg process open on cancellation.
            for (int i = 0; i < frames.size(); i++) { check(deadline); save(images, ++count, frames.get(i)); }
        }
        if (count == 0) throw new IllegalArgumentException("Video contains no decodable image frames");
        Files.writeString(log, "Saved " + count + " PNG frames\n");
        setAttributeValue("frame-count", count);
        setAttributeValue("images-directory", images.toString());
    }
    private void check(long deadline) throws Exception {
        SplatTools.checkCancelled(cancelled);
        if (System.nanoTime() > deadline) throw new java.io.IOException("Frame extraction timed out");
    }
    private void save(Path images, int count, BufferedImage frame) throws Exception {
        if (frame == null || !ImageIO.write(frame, "png", images.resolve(String.format(Locale.ROOT, "frame_%08d.png", count)).toFile()))
            throw new java.io.IOException("Unable to encode frame " + count);
        setAttributeValue("status", "Saved frame " + count);
    }
}
