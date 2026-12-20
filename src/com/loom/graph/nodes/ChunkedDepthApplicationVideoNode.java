package com.loom.graph.nodes;

import com.jinteractive.main.FileTrees;

import com.jinteractive.main.AppDirs;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;

import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;
import com.loom.VideoEditor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
@Deprecated
public class ChunkedDepthApplicationVideoNode extends Node {
    {
        nodeDescription = "Processes color and depth video files in chunks to apply depth-based X/Y pixel displacement, optionally resizes frames, and concatenates the chunks into an output video file while reporting progress.";
    }

    private static final int CHUNK_SIZE = 30; // Process 10 seconds at 30fps
    private static final int MAX_WIDTH = 1920; // Maximum width for resizing
    private static final int MAX_HEIGHT = 1080; // Maximum height for resizing
    private static final double TARGET_ASPECT_RATIO = 4.0 / 3.0;
    private double currentProgress = 0.0;
    
    public ChunkedDepthApplicationVideoNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "colorVideoPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "depthVideoPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "tiltX", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "tiltY", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "shouldResize", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "progress", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "finalOutputPath", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            String colorPath = getAttributeValueAs("colorVideoPath", String.class);
            String depthPath = getAttributeValueAs("depthVideoPath", String.class);
            String outputPath = getAttributeValueAs("outputPath", String.class);
            Double tiltX = getAttributeValueAs("tiltX", Number.class).doubleValue();
            Double tiltY = getAttributeValueAs("tiltY", Number.class).doubleValue();
            Boolean shouldResize = getAttributeValueAs("shouldResize", Boolean.class);

            validateInputs(colorPath, depthPath);
            
            // Create data directory if it doesn't exist
            File dataDir = AppDirs.dir("data");
            if (!dataDir.exists()) {
                dataDir.mkdirs();
            }

            // Generate output path if not provided
            if (outputPath == null || outputPath.trim().isEmpty()) {
                outputPath = "data/" + UUID.randomUUID().toString() + ".mp4";
            }

            // Get video information using FFprobe
            VideoInfo colorInfo = getVideoInfo(colorPath);
            VideoInfo depthInfo = getVideoInfo(depthPath);

            int totalFrames = Math.min(colorInfo.totalFrames, depthInfo.totalFrames);
            float frameRate = colorInfo.frameRate;

            // Process video in chunks
            File tempDir = createTempDirectory("depth_chunks");
            List<String> chunkFiles = new ArrayList<>();

            try {
                for (int startFrame = 0; startFrame < totalFrames; startFrame += CHUNK_SIZE) {
                    updateProgress((double) startFrame / totalFrames);
                    
                    int frameCount = Math.min(CHUNK_SIZE, totalFrames - startFrame);
                    String chunkPath = processChunk(colorPath, depthPath, startFrame, frameCount, 
                                                  frameRate, shouldResize, tiltX, tiltY, tempDir);
                    if (chunkPath != null) {
                        chunkFiles.add(chunkPath);
                    }
                }

                // Concatenate all chunks
                concatenateChunks(chunkFiles, outputPath);
                
                updateProgress(1.0);
                getAttribute("finalOutputPath").setValue(outputPath);
                getAttribute("error").setValue(null);

            } finally {
                // Cleanup temporary files
                for (String chunkPath : chunkFiles) {
                    new File(chunkPath).delete();
                }
                FileTrees.cleanTemporary(tempDir);
            }

        } catch (Exception e) {
            setError("Error processing video: " + e.getMessage());
        }
    }

    private String processChunk(String colorPath, String depthPath, int startFrame, int frameCount,
                              float frameRate, boolean shouldResize, double tiltX, double tiltY, 
                              File tempDir) throws Exception {
        // Extract chunk of frames from both videos
        Video colorChunk = extractVideoChunk(colorPath, startFrame, frameCount, frameRate);
        Video depthChunk = extractVideoChunk(depthPath, startFrame, frameCount, frameRate);

        if (colorChunk == null || depthChunk == null) {
            return null;
        }

        // Resize if needed
        if (shouldResize && (colorChunk.getWidth() > MAX_WIDTH || colorChunk.getHeight() > MAX_HEIGHT)) {
            colorChunk = resizeVideo(colorChunk);
            depthChunk = resizeVideo(depthChunk);
        }

        // Apply letterbox if needed
        double aspectRatio = (double) colorChunk.getWidth() / colorChunk.getHeight();
        if (aspectRatio < 1 && Math.abs(aspectRatio - TARGET_ASPECT_RATIO) > 0.01) {
            int targetWidth = (int) Math.round(colorChunk.getHeight() * TARGET_ASPECT_RATIO);
            colorChunk = VideoEditor.addLetterbox(colorChunk, targetWidth, colorChunk.getHeight());
            depthChunk = VideoEditor.addLetterbox(depthChunk, targetWidth, depthChunk.getHeight());
        }

        // Scale depth map to match color video size if needed
        if (depthChunk.getWidth() != colorChunk.getWidth() || depthChunk.getHeight() != colorChunk.getHeight()) {
            depthChunk = resizeToMatch(depthChunk, colorChunk.getWidth(), colorChunk.getHeight());
        }

        // Process frames with depth effect
        List<BufferedImage> processedFrames = processFramesParallel(colorChunk, depthChunk, tiltX, tiltY);

        // Save processed chunk
        String chunkPath = new File(tempDir, "chunk_" + startFrame + ".mp4").getAbsolutePath();
        Video processedChunk = new Video(processedFrames, null, frameRate, null,
                                       processedFrames.get(0).getWidth(),
                                       processedFrames.get(0).getHeight(),
                                       frameCount / frameRate);
        processedChunk.saveToFile(chunkPath);

        return chunkPath;
    }

    private Video extractVideoChunk(String videoPath, int startFrame, int frameCount, float frameRate) 
            throws IOException {
        File framesDir = createTempDirectory("frames");
        try {
            double startTime = startFrame / frameRate;
            double duration = frameCount / frameRate;

            // Extract frames using FFmpeg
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
            Process process = pb.start();
            
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("Frame extraction timed out");
            }

            // Load extracted frames
            List<BufferedImage> frames = loadFramesFromDirectory(framesDir);
            
            return new Video(frames, null, frameRate, null,
                           frames.get(0).getWidth(), frames.get(0).getHeight(),
                           duration);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Frame extraction interrupted", e);
        } finally {
            FileTrees.cleanTemporary(framesDir);
        }
    }

    private List<BufferedImage> processFramesParallel(Video colorVideo, Video depthVideo, 
                                                     double tiltX, double tiltY) {
        List<BufferedImage> colorFrames = colorVideo.getFrames();
        List<BufferedImage> depthFrames = depthVideo.getFrames();

        return IntStream.range(0, colorFrames.size()).parallel()
                .mapToObj(i -> processFrame(colorFrames.get(i), depthFrames.get(i), tiltX, tiltY))
                .collect(java.util.stream.Collectors.toList());
    }

    private BufferedImage processFrame(BufferedImage colorFrame, BufferedImage depthFrame,
                                     double tiltX, double tiltY) {
        int width = colorFrame.getWidth();
        int height = colorFrame.getHeight();
        float hor_intensity = 10;
        float vert_intensity = 10;

        BufferedImage transformedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

        // Create arrays for pixel coordinates with optimized traversal order
        int[][] coordinates = new int[width * height][2];
        int index = 0;
        
        if (tiltX < 0) {
            if (tiltY > 0) {
                for (int y = height - 1; y >= 0; y--) {
                    for (int x = 0; x < width; x++) {
                        coordinates[index][0] = x;
                        coordinates[index][1] = y;
                        index++;
                    }
                }
            } else {
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        coordinates[index][0] = x;
                        coordinates[index][1] = y;
                        index++;
                    }
                }
            }
        } else {
            if (tiltY > 0) {
                for (int y = height - 1; y >= 0; y--) {
                    for (int x = width - 1; x >= 0; x--) {
                        coordinates[index][0] = x;
                        coordinates[index][1] = y;
                        index++;
                    }
                }
            } else {
                for (int y = 0; y < height; y++) {
                    for (int x = width - 1; x >= 0; x--) {
                        coordinates[index][0] = x;
                        coordinates[index][1] = y;
                        index++;
                    }
                }
            }
        }

        Arrays.stream(coordinates).parallel().forEach(coord -> {
            transformPixel(transformedImage, colorFrame, depthFrame, tiltX, tiltY,
                         coord[0], coord[1], width, height, hor_intensity, vert_intensity);
        });

        fillMissingPixels(transformedImage);
        return transformedImage;
    }

    private synchronized void transformPixel(BufferedImage transformedImage, BufferedImage colorImage,
            BufferedImage depthMap, double tiltX, double tiltY, int x, int y, int width, int height,
            float hor_intensity, float vert_intensity) {
        try {
            float depth = (new Color(depthMap.getRGB(x, y)).getRed() - 128f) / 128f;
            int offsetX = (int) (tiltX * hor_intensity * depth);
            int offsetY = (int) (tiltY * vert_intensity * depth);

            int newX = Math.min(width - 1, Math.max(0, x + offsetX));
            int newY = Math.min(height - 1, Math.max(0, y + offsetY));

            transformedImage.setRGB(newX, newY, colorImage.getRGB(x, y));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void fillMissingPixels(BufferedImage img) {
        int width = img.getWidth();
        int height = img.getHeight();

        for (int y = 1; y < height - 1; y++) {
            for (int x = 1; x < width - 1; x++) {
                if (new Color(img.getRGB(x, y), true).getAlpha() < 255) {
                    int[] neighbors = getNeighborColors(img, x, y);
                    if (neighbors != null) {
                        img.setRGB(x, y, averageColor(neighbors));
                    }
                }
            }
        }
    }

    private Video resizeVideo(Video video) {
        int originalWidth = video.getWidth();
        int originalHeight = video.getHeight();

        double widthScale = (double) MAX_WIDTH / originalWidth;
        double heightScale = (double) MAX_HEIGHT / originalHeight;
        double scale = Math.min(widthScale, heightScale);

        int newWidth = (int) (originalWidth * scale);
        int newHeight = (int) (originalHeight * scale);

        List<BufferedImage> resizedFrames = video.getFrames().stream()
            .map(frame -> resizeImage(frame, newWidth, newHeight))
            .collect(java.util.stream.Collectors.toList());

        return new Video(resizedFrames, null, video.getFrameRate(), null,
                        newWidth, newHeight, video.getDuration());
    }

    private BufferedImage resizeImage(BufferedImage image, int targetWidth, int targetHeight) {
        BufferedImage resized = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = resized.createGraphics();
        g2d.drawImage(image.getScaledInstance(targetWidth, targetHeight, 
                     java.awt.Image.SCALE_SMOOTH), 0, 0, null);
        g2d.dispose();
        return resized;
    }

    // Helper methods from existing nodes...
    private int[] getNeighborColors(BufferedImage img, int x, int y) {
        int[] neighbors = new int[8];
        int count = 0;

        neighbors[count++] = img.getRGB(x - 1, y);
        neighbors[count++] = img.getRGB(x + 1, y);
        neighbors[count++] = img.getRGB(x, y - 1);
        neighbors[count++] = img.getRGB(x, y + 1);
        neighbors[count++] = img.getRGB(x - 1, y - 1);
        neighbors[count++] = img.getRGB(x + 1, y - 1);
        neighbors[count++] = img.getRGB(x - 1, y + 1);
        neighbors[count++] = img.getRGB(x + 1, y + 1);

        return count > 0 ? neighbors : null;
    }

    private int averageColor(int[] colors) {
        int r = 0, g = 0, b = 0, scount = 0;

        for (int color : colors) {
            Color c = new Color(color, true);
            if (c.getAlpha() == 255) {
                scount++;
            }
        }

        if (scount <= 3) {
            return new Color(0, 0, 0, 255).getRGB();
        }

        for (int color : colors) {
            Color c = new Color(color, true);
            if (c.getAlpha() < 255)
                continue;

            r += c.getRed();
            g += c.getGreen();
            b += c.getBlue();
        }

        return new Color(r / scount, g / scount, b / scount, 255).getRGB();
    }

    private Video resizeToMatch(Video video, int targetWidth, int targetHeight) {
        List<BufferedImage> resizedFrames = video.getFrames().stream()
            .map(frame -> resizeImage(frame, targetWidth, targetHeight))
            .collect(java.util.stream.Collectors.toList());

        return new Video(resizedFrames, null, video.getFrameRate(), null,
                        targetWidth, targetHeight, video.getDuration());
    }

    private void concatenateChunks(List<String> chunkFiles, String outputPath) throws IOException {
        if (chunkFiles.isEmpty()) {
            throw new IOException("No chunks to concatenate");
        }

        // Create a temporary file listing all chunks
        File concatFile = File.createTempFile("concat", ".txt");
        try {
            // Write the list of files
            java.io.PrintWriter writer = new java.io.PrintWriter(concatFile);
            for (String chunkPath : chunkFiles) {
                writer.println("file '" + chunkPath + "'");
            }
            writer.close();

            // Concatenate using FFmpeg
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

    private void validateInputs(String colorPath, String depthPath) throws IOException {
        if (colorPath == null || colorPath.trim().isEmpty()) {
            throw new IllegalArgumentException("Color video path must be provided");
        }
        if (depthPath == null || depthPath.trim().isEmpty()) {
            throw new IllegalArgumentException("Depth video path must be provided");
        }

        File colorFile = new File(colorPath);
        File depthFile = new File(depthPath);

        if (!colorFile.exists()) {
            throw new IOException("Color video file does not exist: " + colorPath);
        }
        if (!depthFile.exists()) {
            throw new IOException("Depth video file does not exist: " + depthPath);
        }
    }

    private void updateProgress(double progress) {
        this.currentProgress = progress;
        getAttribute("progress").setValue(progress);
    }

    private void setError(String errorMessage) {
        getAttribute("finalOutputPath").setValue(null);
        getAttribute("error").setValue(errorMessage);
        getAttribute("progress").setValue(0.0);
    }

    private static File createTempDirectory(String prefix) throws IOException {
        File temp = File.createTempFile(prefix, "");
        if (!temp.delete() || !temp.mkdir()) {
            throw new IOException("Failed to create temp directory");
        }
        return temp;
    }

}