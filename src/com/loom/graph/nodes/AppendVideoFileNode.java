package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class AppendVideoFileNode extends Node {
    {
        nodeDescription = "Appends a Video to a target video file using FFmpeg, matching the target dimensions and including audio only when both segments have it. Creates the target if absent and replaces it with the concatenated result.";
    }

    public AppendVideoFileNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, String.class, "targetPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "donorVideo", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "outputPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String targetPath = getAttributeValueAs("targetPath", String.class);
        Video donorVideo = getAttributeValueAs("donorVideo", Video.class);

        // Validate inputs
        if (!validateInputs(targetPath, donorVideo)) {
            return;
        }

        File targetFile = new File(targetPath);
        File tempDonorFile = null;
        File tempOutputFile = null;

        try {
            // If target doesn't exist, just save the donor video
            if (!targetFile.exists()) {
                donorVideo.saveToFile(targetPath);
                getAttribute("outputPath").setValue(targetPath);
                getAttribute("error").setValue(null);
                return;
            }

            // Create temporary files
            tempDonorFile = File.createTempFile("donor_video", ".mp4");
            tempDonorFile.deleteOnExit();
            tempOutputFile = File.createTempFile("output", ".mp4");
            tempOutputFile.deleteOnExit();

            // Save donor video to temporary file
            donorVideo.saveToFile(tempDonorFile.getAbsolutePath());

            // Prepare FFmpeg command
            boolean includeAudio = hasAudioStream(targetFile) && hasAudioStream(tempDonorFile);
            VideoDimensions outputDimensions = getVideoDimensions(targetFile);
            List<String> command = new ArrayList<>();
            command.add(FFmpegUtil.getFFmpegPath());
            command.add("-y"); // Overwrite output file if it exists
            command.add("-i");
            command.add(targetFile.getAbsolutePath());
            command.add("-i");
            command.add(tempDonorFile.getAbsolutePath());
            command.add("-filter_complex");
            command.add(buildConcatFilter(includeAudio, outputDimensions.width, outputDimensions.height));
            command.add("-map");
            command.add("[v]");
            if (includeAudio) {
                command.add("-map");
                command.add("[a]");
            }
            command.add("-c:v");
            command.add("libx264");
            command.add("-pix_fmt");
            command.add("yuv420p");
            if (includeAudio) {
                command.add("-c:a");
                command.add("aac");
            }
            command.add("-movflags");
            command.add("+faststart");
            command.add(tempOutputFile.getAbsolutePath());

            // Execute FFmpeg
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // Monitor the process output
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }

            // Wait for process completion with timeout
            if (!process.waitFor(30, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                setError("FFmpeg process timed out after 30 minutes");
                return;
            }

            // Check process exit code
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                setError("FFmpeg process failed with exit code " + exitCode + "\nOutput: " + output.toString());
                return;
            }

            // Replace the target only after FFmpeg produced a valid new file.
            Files.move(tempOutputFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

            // Return the path of the modified file
            getAttribute("outputPath").setValue(targetPath);
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error appending videos: " + e.getMessage());
        } finally {
            // Cleanup temporary files
            if (tempDonorFile != null) tempDonorFile.delete();
            if (tempOutputFile != null) tempOutputFile.delete();
        }
    }

    private String buildConcatFilter(boolean includeAudio, int width, int height) {
        String normalizeTargetVideo = "[0:v]setpts=PTS-STARTPTS,"
                + buildScalePadFilter(width, height)
                + ",setsar=1[v0];";
        String normalizeDonorVideo = "[1:v]setpts=PTS-STARTPTS,"
                + buildScalePadFilter(width, height)
                + ",setsar=1[v1];";

        if (includeAudio) {
            return normalizeTargetVideo
                    + normalizeDonorVideo
                    + "[0:a]asetpts=PTS-STARTPTS[a0];"
                    + "[1:a]asetpts=PTS-STARTPTS[a1];"
                    + "[v0][a0][v1][a1]concat=n=2:v=1:a=1[v][a]";
        }

        return normalizeTargetVideo
                + normalizeDonorVideo
                + "[v0][v1]concat=n=2:v=1:a=0[v]";
    }

    private String buildScalePadFilter(int width, int height) {
        return String.format(
                "scale=%d:%d:force_original_aspect_ratio=decrease,"
                        + "pad=%d:%d:(ow-iw)/2:(oh-ih)/2",
                width, height, width, height);
    }

    private boolean hasAudioStream(File videoFile) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(FFmpegUtil.getFFprobePath());
        command.add("-v");
        command.add("error");
        command.add("-select_streams");
        command.add("a:0");
        command.add("-show_entries");
        command.add("stream=index");
        command.add("-of");
        command.add("csv=p=0");
        command.add(videoFile.getAbsolutePath());

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        Process process = pb.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
            }
        }

        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("FFprobe audio check timed out for " + videoFile.getAbsolutePath());
        }

        if (process.exitValue() != 0) {
            throw new IOException("FFprobe audio check failed with exit code " + process.exitValue()
                    + "\nOutput: " + output.toString());
        }

        return output.toString().trim().length() > 0;
    }

    private VideoDimensions getVideoDimensions(File videoFile) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(FFmpegUtil.getFFprobePath());
        command.add("-v");
        command.add("error");
        command.add("-select_streams");
        command.add("v:0");
        command.add("-show_entries");
        command.add("stream=width,height");
        command.add("-of");
        command.add("csv=p=0:s=x");
        command.add(videoFile.getAbsolutePath());

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        Process process = pb.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
            }
        }

        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("FFprobe dimension check timed out for " + videoFile.getAbsolutePath());
        }

        if (process.exitValue() != 0) {
            throw new IOException("FFprobe dimension check failed with exit code " + process.exitValue()
                    + "\nOutput: " + output.toString());
        }

        String dimensions = output.toString().trim();
        String[] parts = dimensions.split("x");
        if (parts.length != 2) {
            throw new IOException("Could not read video dimensions from FFprobe output: " + dimensions);
        }

        try {
            int width = Integer.parseInt(parts[0].trim());
            int height = Integer.parseInt(parts[1].trim());
            if (width <= 0 || height <= 0) {
                throw new NumberFormatException("dimensions must be positive");
            }
            return new VideoDimensions(width, height);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid video dimensions from FFprobe output: " + dimensions, e);
        }
    }

    private static class VideoDimensions {
        final int width;
        final int height;

        VideoDimensions(int width, int height) {
            this.width = width;
            this.height = height;
        }
    }

    private boolean validateInputs(String targetPath, Video donorVideo) {
        if (targetPath == null || targetPath.trim().isEmpty()) {
            setError("Target video path must be provided");
            return false;
        }
        if (donorVideo == null) {
            setError("Donor video must be provided");
            return false;
        }

        // Validate target directory exists
        File targetFile = new File(targetPath);
        File targetDir = targetFile.getParentFile();
        if (targetDir != null && !targetDir.exists()) {
            setError("Target directory does not exist: " + targetDir.getAbsolutePath());
            return false;
        }

        return true;
    }

    private void setError(String errorMessage) {
        getAttribute("outputPath").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}