package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Ensures a child video has the same number of frames as a parent video.
 * If child has more frames, they are cut off.
 * If child has fewer frames, the last frame is repeated to match the parent.
 */
public class VideoFrameMatchNode extends Node {
    {
        nodeDescription = "Uses FFmpeg to make a child video file match a parent's frame count: copies it when equal, trims when longer, or extends using a still frame when shorter. Returns the result path and operation name.";
    }

    public VideoFrameMatchNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, String.class, "parentVideoPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "childVideoPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputFilePath", IOState.INPUT, false)); // optional
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "resultFilePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "parentFrameCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "childFrameCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "operation", IOState.OUTPUT, false)); // "trimmed", "extended", or "unchanged"
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String parentVideoPath = getAttributeValueAs("parentVideoPath", String.class);
        String childVideoPath = getAttributeValueAs("childVideoPath", String.class);
        String outputFilePath = getAttributeValueAs("outputFilePath", String.class);

        // Validate inputs
        if (parentVideoPath == null || parentVideoPath.trim().isEmpty()) {
            setError("Parent video path must be provided");
            return;
        }
        if (childVideoPath == null || childVideoPath.trim().isEmpty()) {
            setError("Child video path must be provided");
            return;
        }

        // Clean up file paths
        parentVideoPath = cleanPath(parentVideoPath);
        childVideoPath = cleanPath(childVideoPath);
        
        File parentFile = new File(parentVideoPath);
        File childFile = new File(childVideoPath);
        
        if (!parentFile.exists()) {
            setError("Parent video file does not exist: " + parentVideoPath);
            return;
        }
        if (!childFile.exists()) {
            setError("Child video file does not exist: " + childVideoPath);
            return;
        }

        try {
            String ffmpegPath = FFmpegUtil.getFFmpegPath();
            String ffprobePath = FFmpegUtil.getFFprobePath();
            
            // Get frame count and frame rate for parent video
            VideoInfo parentInfo = getVideoInfo(ffprobePath, parentVideoPath);
            if (parentInfo == null) {
                setError("Failed to get parent video information");
                return;
            }
            
            // Get frame count and frame rate for child video
            VideoInfo childInfo = getVideoInfo(ffprobePath, childVideoPath);
            if (childInfo == null) {
                setError("Failed to get child video information");
                return;
            }

            // Generate output file path if not provided
            if (outputFilePath == null || outputFilePath.trim().isEmpty()) {
                String extension = getFileExtension(childFile);
                File tempFile = File.createTempFile("video_matched_", "." + extension);
                outputFilePath = tempFile.getAbsolutePath();
            } else {
                outputFilePath = cleanPath(outputFilePath);
            }

            // Set output frame counts
            getAttribute("parentFrameCount").setValue(parentInfo.frameCount);
            getAttribute("childFrameCount").setValue(childInfo.frameCount);

            String operation;
            boolean success;

            if (childInfo.frameCount == parentInfo.frameCount) {
                // No change needed, just copy the file
                operation = "unchanged";
                success = copyVideoFile(ffmpegPath, childVideoPath, outputFilePath);
            } else if (childInfo.frameCount > parentInfo.frameCount) {
                // Trim child video to match parent frame count
                operation = "trimmed";
                success = trimVideo(ffmpegPath, childVideoPath, outputFilePath, parentInfo.frameCount);
            } else {
                // Extend child video by repeating last frame
                operation = "extended";
                int framesToAdd = parentInfo.frameCount - childInfo.frameCount;
                success = extendVideo(ffmpegPath, childVideoPath, outputFilePath, childInfo.frameRate, framesToAdd);
            }

            if (success) {
                getAttribute("resultFilePath").setValue(outputFilePath);
                getAttribute("operation").setValue(operation);
                getAttribute("error").setValue(null);
            } else {
                setError("Failed to process video");
            }

        } catch (Exception e) {
            setError("Error matching video frames: " + e.getMessage());
        }
    }

    private VideoInfo getVideoInfo(String ffprobePath, String videoPath) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(
            ffprobePath,
            "-v", "error",
            "-count_packets",
            "-select_streams", "v:0",
            "-show_entries", "stream=nb_read_packets,r_frame_rate",
            "-of", "default=noprint_wrappers=1",
            videoPath
        );
        
        Process process = pb.start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return null;
        }

        float frameRate = 30.0f; // default
        int frameCount = 0;
        
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("r_frame_rate=")) {
                    String[] parts = line.split("=")[1].split("/");
                    frameRate = Float.parseFloat(parts[0]) / Float.parseFloat(parts[1]);
                } else if (line.startsWith("nb_read_packets=")) {
                    try {
                        frameCount = Integer.parseInt(line.split("=")[1]);
                    } catch (NumberFormatException e) {
                        return null;
                    }
                }
            }
        }

        if (frameCount == 0) {
            return null;
        }

        return new VideoInfo(frameCount, frameRate);
    }

    private boolean copyVideoFile(String ffmpegPath, String inputPath, String outputPath) {
        try {
            List<String> command = new ArrayList<>();
            command.add(ffmpegPath);
            command.add("-i");
            command.add(inputPath);
            command.add("-c");
            command.add("copy");
            command.add("-y");
            command.add(outputPath);

            return executeFFmpegCommand(command);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean trimVideo(String ffmpegPath, String inputPath, String outputPath, int targetFrames) {
        try {
            List<String> command = new ArrayList<>();
            command.add(ffmpegPath);
            command.add("-i");
            command.add(inputPath);
            command.add("-frames:v");
            command.add(String.valueOf(targetFrames));
            command.add("-c:v");
            command.add("libx264"); // Need to re-encode when trimming by frame count
            command.add("-c:a");
            command.add("copy"); // Copy audio as-is
            command.add("-y");
            command.add(outputPath);

            return executeFFmpegCommand(command);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean extendVideo(String ffmpegPath, String inputPath, String outputPath, float frameRate, int framesToAdd) {
        File lastFrameFile = null;
        File extendedFramesVideo = null;
        File concatListFile = null;
        
        try {
            // Extract the last frame
            lastFrameFile = File.createTempFile("last_frame_", ".png");
            List<String> extractCommand = new ArrayList<>();
            extractCommand.add(ffmpegPath);
            extractCommand.add("-sseof");
            extractCommand.add("-1"); // Seek to 1 second before end
            extractCommand.add("-i");
            extractCommand.add(inputPath);
            extractCommand.add("-update");
            extractCommand.add("1");
            extractCommand.add("-frames:v");
            extractCommand.add("1");
            extractCommand.add("-y");
            extractCommand.add(lastFrameFile.getAbsolutePath());

            if (!executeFFmpegCommand(extractCommand)) {
                return false;
            }

            // Create a video from the last frame for the required number of frames
            extendedFramesVideo = File.createTempFile("extended_frames_", ".mp4");
            double duration = framesToAdd / frameRate;
            
            List<String> createCommand = new ArrayList<>();
            createCommand.add(ffmpegPath);
            createCommand.add("-loop");
            createCommand.add("1");
            createCommand.add("-i");
            createCommand.add(lastFrameFile.getAbsolutePath());
            createCommand.add("-t");
            createCommand.add(String.format("%.3f", duration));
            createCommand.add("-r");
            createCommand.add(String.valueOf(frameRate));
            createCommand.add("-c:v");
            createCommand.add("libx264");
            createCommand.add("-pix_fmt");
            createCommand.add("yuv420p");
            createCommand.add("-y");
            createCommand.add(extendedFramesVideo.getAbsolutePath());

            if (!executeFFmpegCommand(createCommand)) {
                return false;
            }

            // Create concat list file
            concatListFile = File.createTempFile("concat_", ".txt");
            java.io.PrintWriter writer = new java.io.PrintWriter(concatListFile);
            writer.println("file '" + inputPath.replace("\\", "/").replace("'", "\\'") + "'");
            writer.println("file '" + extendedFramesVideo.getAbsolutePath().replace("\\", "/").replace("'", "\\'") + "'");
            writer.close();

            // Concatenate original video with extended frames video
            List<String> concatCommand = new ArrayList<>();
            concatCommand.add(ffmpegPath);
            concatCommand.add("-f");
            concatCommand.add("concat");
            concatCommand.add("-safe");
            concatCommand.add("0");
            concatCommand.add("-i");
            concatCommand.add(concatListFile.getAbsolutePath());
            concatCommand.add("-c");
            concatCommand.add("copy");
            concatCommand.add("-y");
            concatCommand.add(outputPath);

            return executeFFmpegCommand(concatCommand);

        } catch (Exception e) {
            e.printStackTrace();
            return false;
        } finally {
            // Cleanup temp files
            if (lastFrameFile != null) lastFrameFile.delete();
            if (extendedFramesVideo != null) extendedFramesVideo.delete();
            if (concatListFile != null) concatListFile.delete();
        }
    }

    private boolean executeFFmpegCommand(List<String> command) {
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // Monitor output
            Thread monitor = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        // Optional: log output
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                }
            });
            monitor.start();

            if (!process.waitFor(10, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                return false;
            }

            monitor.join(1000);
            return process.exitValue() == 0;

        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    private void setError(String errorMessage) {
        getAttribute("resultFilePath").setValue(null);
        getAttribute("parentFrameCount").setValue(null);
        getAttribute("childFrameCount").setValue(null);
        getAttribute("operation").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }

    private String cleanPath(String path) {
        return path.replace("\"", "").replace("'", "").replace("\\", "/");
    }

    private String getFileExtension(File file) {
        String fileName = file.getName().trim();
        if (fileName.lastIndexOf(".") != -1 && fileName.lastIndexOf(".") != 0) {
            return fileName.substring(fileName.lastIndexOf(".") + 1).toLowerCase();
        } else {
            return "mp4";
        }
    }

    private static class VideoInfo {
        final int frameCount;
        final float frameRate;

        VideoInfo(int frameCount, float frameRate) {
            this.frameCount = frameCount;
            this.frameRate = frameRate;
        }
    }
}

