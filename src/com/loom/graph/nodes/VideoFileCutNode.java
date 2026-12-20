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
 * Cuts a video file directly using FFmpeg without loading it into a Video object.
 * This is more efficient for large video files.
 */
public class VideoFileCutNode extends Node {
    {
        nodeDescription = "Extracts startTime through endTime seconds from a video file using FFmpeg stream copying, writes a chosen or temporary output path, and returns it. Cuts may follow codec keyframe constraints.";
    }

    public VideoFileCutNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, String.class, "inputFilePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "startTime", IOState.INPUT, true)); // in seconds
        addAttribute(new Attribute(this, Number.class, "endTime", IOState.INPUT, true)); // in seconds
        addAttribute(new Attribute(this, String.class, "outputFilePath", IOState.INPUT, false)); // optional, auto-generated if null
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "resultFilePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String inputFilePath = getAttributeValueAs("inputFilePath", String.class);
        Number startTime = getAttributeValueAs("startTime", Number.class);
        Number endTime = getAttributeValueAs("endTime", Number.class);
        String outputFilePath = getAttributeValueAs("outputFilePath", String.class);

        // Validate inputs
        if (inputFilePath == null || inputFilePath.trim().isEmpty()) {
            setError("Input file path must be provided");
            return;
        }
        if (startTime == null || startTime.doubleValue() < 0) {
            setError("Start time must be non-negative");
            return;
        }
        if (endTime == null || endTime.doubleValue() <= startTime.doubleValue()) {
            setError("End time must be greater than start time");
            return;
        }

        // Clean up file path
        inputFilePath = inputFilePath.replace("\"", "").replace("'", "").replace("\\", "/");
        
        File inputFile = new File(inputFilePath);
        if (!inputFile.exists()) {
            setError("Input video file does not exist: " + inputFilePath);
            return;
        }

        try {
            String ffmpegPath = FFmpegUtil.getFFmpegPath();
            
            // Generate output file path if not provided
            if (outputFilePath == null || outputFilePath.trim().isEmpty()) {
                String extension = getFileExtension(inputFile);
                File tempFile = File.createTempFile("video_cut_", "." + extension);
                outputFilePath = tempFile.getAbsolutePath();
            } else {
                outputFilePath = outputFilePath.replace("\"", "").replace("'", "").replace("\\", "/");
            }

            double duration = endTime.doubleValue() - startTime.doubleValue();

            // Build FFmpeg command for cutting video
            // Using -ss before -i for faster seeking, and -c copy for fast stream copy (no re-encoding)
            List<String> command = new ArrayList<>();
            command.add(ffmpegPath);
            command.add("-ss");
            command.add(String.format("%.3f", startTime.doubleValue()));
            command.add("-t");
            command.add(String.format("%.3f", duration));
            command.add("-i");
            command.add(inputFilePath);
            command.add("-c");
            command.add("copy"); // Stream copy, no re-encoding
            command.add("-avoid_negative_ts");
            command.add("make_zero"); // Avoid timestamp issues
            command.add("-y"); // Overwrite output file if exists
            command.add(outputFilePath);

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // Monitor FFmpeg output
            StringBuilder outputLog = new StringBuilder();
            Thread monitor = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        outputLog.append(line).append("\n");
                        // Optional: log progress
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                }
            });
            monitor.start();

            // Wait for process to complete
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                setError("FFmpeg process timed out while cutting video");
                return;
            }

            monitor.join(1000);

            // Check if process succeeded
            if (process.exitValue() != 0) {
                setError("FFmpeg failed to cut video. Exit code: " + process.exitValue() + "\n" + outputLog.toString());
                return;
            }

            // Verify output file exists
            File outputFile = new File(outputFilePath);
            if (!outputFile.exists() || outputFile.length() == 0) {
                setError("Output file was not created or is empty");
                return;
            }

            // Set success output
            getAttribute("resultFilePath").setValue(outputFilePath);
            getAttribute("error").setValue(null);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            setError("Video cutting was interrupted: " + e.getMessage());
        } catch (Exception e) {
            setError("Error cutting video file: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("resultFilePath").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }

    private String getFileExtension(File file) {
        String fileName = file.getName().trim();
        if (fileName.lastIndexOf(".") != -1 && fileName.lastIndexOf(".") != 0) {
            return fileName.substring(fileName.lastIndexOf(".") + 1).toLowerCase();
        } else {
            return "mp4"; // default extension
        }
    }
}

