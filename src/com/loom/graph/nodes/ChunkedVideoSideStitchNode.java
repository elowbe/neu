package com.loom.graph.nodes;

import com.jinteractive.main.FileTrees;

import com.jinteractive.main.AppDirs;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
@Deprecated
public class ChunkedVideoSideStitchNode extends Node {
    {
        nodeDescription = "Legacy file-based side-by-side video stitcher that processes frame chunks, stops at the shorter video's frame count, concatenates the chunks, and returns the output path with progress.";
    }

    private static final int CHUNK_SIZE = 300; // Process 10 seconds at 30fps
    
    public ChunkedVideoSideStitchNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "leftVideoPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "rightVideoPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "progress", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "finalOutputPath", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            String leftPath = getAttributeValueAs("leftVideoPath", String.class);
            String rightPath = getAttributeValueAs("rightVideoPath", String.class);
            String outputPath = getAttributeValueAs("outputPath", String.class);

            validateInputs(leftPath, rightPath);
            
            // Create output path if not provided
            if (outputPath == null || outputPath.trim().isEmpty()) {
                outputPath = "data/" + UUID.randomUUID().toString() + ".mp4";
                AppDirs.dir("data");
            }

            // Get video information
            VideoInfo leftInfo = getVideoInfo(leftPath);
            VideoInfo rightInfo = getVideoInfo(rightPath);

            int totalFrames = Math.min(leftInfo.totalFrames, rightInfo.totalFrames);
            float frameRate = Math.max(leftInfo.frameRate, rightInfo.frameRate);

            // Process video in chunks
            File tempDir = createTempDirectory("stitch_chunks");
            List<String> chunkFiles = new ArrayList<>();

            try {
                for (int startFrame = 0; startFrame < totalFrames; startFrame += CHUNK_SIZE) {
                    updateProgress((double) startFrame / totalFrames);
                    
                    int frameCount = Math.min(CHUNK_SIZE, totalFrames - startFrame);
                    String chunkPath = processChunk(leftPath, rightPath, startFrame, frameCount, 
                                                  frameRate, tempDir);
                    if (chunkPath != null) {
                        chunkFiles.add(chunkPath);
                    }
                }

                // Concatenate chunks
                concatenateChunks(chunkFiles, outputPath);
                
                updateProgress(1.0);
                setAttributeValue("finalOutputPath", outputPath);
                setAttributeValue("error", null);

            } finally {
                // Cleanup
                for (String chunkPath : chunkFiles) {
                    new File(chunkPath).delete();
                }
                FileTrees.cleanTemporary(tempDir);
            }

        } catch (Exception e) {
            setError("Error processing video: " + e.getMessage());
        }
    }

    private String processChunk(String leftPath, String rightPath, int startFrame, int frameCount,
                              float frameRate, File tempDir) throws Exception {
        // Extract chunks from both videos
        List<BufferedImage> leftFrames = extractVideoChunk(leftPath, startFrame, frameCount, frameRate);
        List<BufferedImage> rightFrames = extractVideoChunk(rightPath, startFrame, frameCount, frameRate);

        if (leftFrames == null || rightFrames == null || leftFrames.isEmpty() || rightFrames.isEmpty()) {
            return null;
        }

        // Calculate dimensions
        int targetHeight = Math.max(leftFrames.get(0).getHeight(), rightFrames.get(0).getHeight());
        int leftNewWidth = calculateNewWidth(leftFrames.get(0).getWidth(), leftFrames.get(0).getHeight(), targetHeight);
        int rightNewWidth = calculateNewWidth(rightFrames.get(0).getWidth(), rightFrames.get(0).getHeight(), targetHeight);
        int combinedWidth = leftNewWidth + rightNewWidth;

        // Process frames
        List<BufferedImage> stitchedFrames = new ArrayList<>();
        for (int i = 0; i < Math.min(leftFrames.size(), rightFrames.size()); i++) {
            BufferedImage combinedFrame = new BufferedImage(combinedWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2d = combinedFrame.createGraphics();
            
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            
            g2d.drawImage(leftFrames.get(i), 0, 0, leftNewWidth, targetHeight, null);
            g2d.drawImage(rightFrames.get(i), leftNewWidth, 0, rightNewWidth, targetHeight, null);
            
            g2d.dispose();
            stitchedFrames.add(combinedFrame);
        }

        // Save chunk
        String chunkPath = new File(tempDir, "chunk_" + startFrame + ".mp4").getAbsolutePath();
        saveFramesToVideo(stitchedFrames, chunkPath, frameRate);
        return chunkPath;
    }

    private List<BufferedImage> extractVideoChunk(String videoPath, int startFrame, int frameCount, float frameRate) 
            throws IOException {
        File framesDir = createTempDirectory("frames");
        try {
            double startTime = startFrame / frameRate;
            double duration = frameCount / frameRate;

            List<String> command = new ArrayList<>();
            command.add(FFmpegUtil.getFFmpegPath());
            command.add("-ss");
            command.add(String.format("%.3f", startTime));
            command.add("-t");
            command.add(String.format("%.3f", duration));
            command.add("-i");
            command.add(videoPath);
            command.add("-vf");
            command.add("fps=" + frameRate);
            command.add("-frame_pts");
            command.add("1");
            command.add(framesDir.getPath() + "/frame_%d.png");

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("Frame extraction timed out");
            }

            return loadFramesFromDirectory(framesDir);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Frame extraction interrupted", e);
        } finally {
            FileTrees.cleanTemporary(framesDir);
        }
    }

    private void saveFramesToVideo(List<BufferedImage> frames, String outputPath, float frameRate) 
            throws IOException {
        if (frames.isEmpty()) return;

        File framesDir = createTempDirectory("output_frames");
        try {
            // Save frames as PNG files
            for (int i = 0; i < frames.size(); i++) {
                javax.imageio.ImageIO.write(frames.get(i), "png", 
                    new File(framesDir, String.format("frame_%04d.png", i)));
            }

            // Combine frames into video using FFmpeg
            List<String> command = new ArrayList<>();
            command.add(FFmpegUtil.getFFmpegPath());
            command.add("-framerate");
            command.add(String.format("%.3f", frameRate));
            command.add("-i");
            command.add(framesDir.getPath() + "/frame_%04d.png");
            command.add("-c:v");
            command.add("libx264");
            command.add("-pix_fmt");
            command.add("yuv420p");
            command.add("-y");
            command.add(outputPath);

            ProcessBuilder pb = new ProcessBuilder(command);
            Process process = pb.start();

            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("Video encoding timed out");
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Video encoding interrupted", e);
        } finally {
            FileTrees.cleanTemporary(framesDir);
        }
    }

    // Helper methods (VideoInfo, validateInputs, etc.) copied from ChunkedDepthApplicationVideoNode...
    
    private static class VideoInfo {
        final int totalFrames;
        final float frameRate;

        VideoInfo(int totalFrames, float frameRate) {
            this.totalFrames = totalFrames;
            this.frameRate = frameRate;
        }
    }

    private VideoInfo getVideoInfo(String videoPath) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(
            FFmpegUtil.getFFprobePath(),
            "-v", "error",
            "-count_packets",
            "-select_streams", "v:0",
            "-show_entries", "stream=nb_read_packets,r_frame_rate",
            "-of", "default=noprint_wrappers=1",
            videoPath
        );

        Process process = pb.start();
        int totalFrames = -1;
        float frameRate = 30.0f;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("r_frame_rate=")) {
                    String[] parts = line.split("=")[1].split("/");
                    frameRate = Float.parseFloat(parts[0]) / Float.parseFloat(parts[1]);
                } else if (line.startsWith("nb_read_packets=")) {
                    totalFrames = Integer.parseInt(line.split("=")[1]);
                }
            }

            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("FFprobe process timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("FFprobe process interrupted", e);
        }

        if (totalFrames == -1) {
            throw new IOException("Could not determine frame count");
        }

        return new VideoInfo(totalFrames, frameRate);
    }

    private void validateInputs(String leftPath, String rightPath) throws IOException {
        if (leftPath == null || leftPath.trim().isEmpty()) {
            throw new IllegalArgumentException("Left video path must be provided");
        }
        if (rightPath == null || rightPath.trim().isEmpty()) {
            throw new IllegalArgumentException("Right video path must be provided");
        }

        File leftFile = new File(leftPath);
        File rightFile = new File(rightPath);

        if (!leftFile.exists()) {
            throw new IOException("Left video file does not exist: " + leftPath);
        }
        if (!rightFile.exists()) {
            throw new IOException("Right video file does not exist: " + rightPath);
        }
    }

    private int calculateNewWidth(int originalWidth, int originalHeight, int targetHeight) {
        double aspectRatio = (double) originalWidth / originalHeight;
        return (int) Math.round(targetHeight * aspectRatio);
    }

    private void updateProgress(double progress) {
        getAttribute("progress").setValue(progress);
    }

    private void setError(String errorMessage) {
        setAttributeValue("finalOutputPath", null);
        setAttributeValue("error", errorMessage);
        setAttributeValue("progress", 0.0);
    }

    private static File createTempDirectory(String prefix) throws IOException {
        File temp = File.createTempFile(prefix, "");
        if (!temp.delete() || !temp.mkdir()) {
            throw new IOException("Failed to create temp directory");
        }
        return temp;
    }


    private List<BufferedImage> loadFramesFromDirectory(File directory) throws IOException {
        File[] frameFiles = directory.listFiles((dir, name) -> name.startsWith("frame_"));
        if (frameFiles == null) {
            throw new IOException("No frames found in directory");
        }

        Arrays.sort(frameFiles, (a, b) -> {
            int numA = Integer.parseInt(a.getName().replaceAll("\\D+", ""));
            int numB = Integer.parseInt(b.getName().replaceAll("\\D+", ""));
            return numA - numB;
        });

        List<BufferedImage> frames = new ArrayList<>();
        for (File frameFile : frameFiles) {
            BufferedImage frame = javax.imageio.ImageIO.read(frameFile);
            if (frame != null) {
                frames.add(frame);
            }
        }

        return frames;
    }

    private void concatenateChunks(List<String> chunkFiles, String outputPath) throws IOException {
        if (chunkFiles.isEmpty()) {
            throw new IOException("No chunks to concatenate");
        }

        File concatFile = File.createTempFile("concat", ".txt");
        try {
            java.io.PrintWriter writer = new java.io.PrintWriter(concatFile);
            for (String chunkPath : chunkFiles) {
                writer.println("file '" + chunkPath + "'");
            }
            writer.close();

            List<String> command = new ArrayList<>();
            command.add(FFmpegUtil.getFFmpegPath());
            command.add("-f");
            command.add("concat");
            command.add("-safe");
            command.add("0");
            command.add("-i");
            command.add(concatFile.getAbsolutePath());
            command.add("-c");
            command.add("copy");
            command.add("-y");
            command.add(outputPath);

            ProcessBuilder pb = new ProcessBuilder(command);
            Process process = pb.start();

            if (!process.waitFor(30, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("Concatenation process timed out");
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Concatenation interrupted", e);
        } finally {
            concatFile.delete();
        }
    }
}