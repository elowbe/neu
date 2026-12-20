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

public class ChangeVideoFrameRateNode extends Node {
    {
        nodeDescription = "Runs FFmpeg with the requested output frame rate while copying video and audio streams to another file. This does not re-encode frames, so the result depends on the container and stream timestamp support.";
    }

    public ChangeVideoFrameRateNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, String.class, "inputPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Float.class, "frameRate", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String inputPath = getAttributeValueAs("inputPath", String.class);
        String outputPath = getAttributeValueAs("outputPath", String.class);
        Float frameRate = getAttributeValueAs("frameRate", Float.class);

        // Validate inputs
        if (inputPath == null || inputPath.trim().isEmpty()) {
            setError("Input file path must be provided");
            return;
        }
        if (outputPath == null || outputPath.trim().isEmpty()) {
            setError("Output file path must be provided");
            return;
        }
        if (frameRate == null || frameRate <= 0) {
            setError("Frame rate must be positive");
            return;
        }

        File inputFile = new File(inputPath);
        if (!inputFile.exists()) {
            setError("Input video file does not exist: " + inputPath);
            return;
        }

        try {
            String ffmpegPath = FFmpegUtil.getFFmpegPath();
            
            // Build FFmpeg command to change frame rate
            List<String> command = new ArrayList<>();
            command.add(ffmpegPath);
            command.add("-i");
            command.add(inputPath);
            command.add("-r");
            command.add(String.format("%.3f", frameRate));
            command.add("-c:v");
            command.add("copy");  // Stream copy mode (no re-encode)
            command.add("-c:a");
            command.add("copy");  // Copy audio as-is
            command.add("-y");    // Overwrite output file if it exists
            command.add(outputPath);

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // Monitor process output
            Thread outputMonitor = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        // Optional: log progress
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                }
            });
            outputMonitor.start();

            // Wait for process to complete with timeout
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("Frame rate change process timed out");
            }

            // Check if process completed successfully
            if (process.exitValue() != 0) {
                throw new IOException("FFmpeg process failed with exit code: " + process.exitValue());
            }

            // Clear any previous error
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error changing frame rate: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("error").setValue(errorMessage);
    }
}