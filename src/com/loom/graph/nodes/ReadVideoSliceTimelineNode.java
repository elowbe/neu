package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ReadVideoSliceTimelineNode extends Node {
    {
        nodeDescription = "Uses FFmpeg to extract the time interval startTime through endTime in seconds from a video file, optionally resizing it and choosing the output format; returns a generated file path.";
    }

    public ReadVideoSliceTimelineNode(Graph graph) {
        super(graph);
        // Input attributes - using time instead of frames
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "startTime", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "endTime", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputFormat", IOState.INPUT, true)); // New attribute for output format
        addAttribute(new Attribute(this, Double.class, "resolutionScale", IOState.INPUT, true)); // New attribute for scaling resolution
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "outputFilePath", IOState.OUTPUT, false)); // Changed to file path output
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = getAttributeValueAs("filePath", String.class);
        Double startTime = getAttributeValueAs("startTime", Double.class);
        Double endTime = getAttributeValueAs("endTime", Double.class);
        String outputFormat = getAttributeValueAs("outputFormat", String.class);
        Double resolutionScale = getAttributeValueAs("resolutionScale", Double.class);

        // Set default output format if not specified
        if (outputFormat == null || outputFormat.trim().isEmpty()) {
            outputFormat = "mp4"; // Default format
        }
        
        // Set default resolution scale if not specified or invalid
        if (resolutionScale == null || resolutionScale <= 0) {
            resolutionScale = 1.0; // Default scale (no change)
        }

        // Validate inputs
        if (filePath == null || filePath.trim().isEmpty()) {
            setError("Input file path must be provided");
            return;
        }
        if (startTime == null || startTime < 0) {
            setError("Start time must be non-negative");
            return;
        }
        if (endTime == null || endTime <= startTime) {
            setError("End time must be greater than start time");
            return;
        }

        File videoFile = new File(filePath);
        if (!videoFile.exists()) {
            setError("Video file does not exist: " + filePath);
            return;
        }

        try {
            String ffmpegPath = FFmpegUtil.getFFmpegPath();
            String ffprobePath = FFmpegUtil.getFFprobePath();

            // Get video info first to validate time range
            ProcessBuilder pbInfo = new ProcessBuilder(
                ffprobePath,
                "-v", "error",
                "-select_streams", "v:0",
                "-show_entries", "stream=r_frame_rate,duration",
                "-of", "default=noprint_wrappers=1",
                filePath
            );
            
            Process processInfo = pbInfo.start();
            if (!processInfo.waitFor(30, TimeUnit.SECONDS)) {
                processInfo.destroyForcibly();
                throw new IOException("FFprobe process timed out");
            }

            // Parse video info
            double videoDuration = 0.0;
            BufferedReader reader = new BufferedReader(new InputStreamReader(processInfo.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("duration=")) {
                    try {
                        videoDuration = Double.parseDouble(line.split("=")[1]);
                    } catch (NumberFormatException e) {
                        // Some containers might not provide duration
                    }
                }
            }

            // Validate time range
            if (startTime >= videoDuration) {
                setError("Start time is beyond video length");
                return;
            }
            if (endTime > videoDuration) {
                endTime = videoDuration;
            }

            // Format times for FFmpeg (HH:MM:SS.mmm)
            String startTimeCode = formatTimeForFFmpeg(startTime);
            String duration = formatTimeForFFmpeg(endTime - startTime);

            // Create output file with unique name
            String outputFileName = "video_slice_" + UUID.randomUUID().toString() + "." + outputFormat;
            File outputDir = new File(System.getProperty("java.io.tmpdir"), "loom_video_slices");
            if (!outputDir.exists()) {
                outputDir.mkdirs();
            }
            File outputFile = new File(outputDir, outputFileName);

            // Extract video segment directly to a file
            List<String> command = new ArrayList<>();
            command.add(ffmpegPath);
            command.add("-ss");
            command.add(startTimeCode);
            command.add("-t");
            command.add(duration);
            command.add("-i");
            command.add(filePath);
            
            // Apply resolution scaling if different from 1.0
            if (Math.abs(resolutionScale - 1.0) > 0.001) {
                // We need to re-encode when scaling, so we can't use copy mode
                command.add("-vf");
                // Ensure dimensions are divisible by 2 using the 'scale' filter with the 'force_divisible_by' option
                command.add("scale=iw*" + resolutionScale + ":ih*" + resolutionScale + ":force_divisible_by=2");

                // Add reasonable encoding settings when scaling
                command.add("-c:v");
                command.add("libx264");
                command.add("-preset");
                command.add("medium");
                command.add("-crf");
                command.add("23");

                // Copy audio stream
                command.add("-c:a");
                command.add("aac");
            } else {
                // No scaling, use stream copy for faster processing
                command.add("-c");
                command.add("copy");
            }
            
            command.add("-avoid_negative_ts");
            command.add("1");
            command.add(outputFile.getAbsolutePath());

            ProcessBuilder pbExtract = new ProcessBuilder(command);
            pbExtract.redirectErrorStream(true);
            Process processExtract = pbExtract.start();

            // Monitor extraction
            StringBuilder output = new StringBuilder();
            Thread extractMonitor = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(processExtract.getInputStream()))) {
                    String l;
                    while ((l = r.readLine()) != null) {
                        output.append(l).append("\n");
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                }
            });
            extractMonitor.start();

            if (!processExtract.waitFor(5, TimeUnit.MINUTES)) {
                processExtract.destroyForcibly();
                throw new IOException("Video extraction process timed out");
            }

            if (processExtract.exitValue() != 0) {
                setError("FFmpeg error: " + output.toString());
                return;
            }

            // Check if the output file was created successfully
            if (outputFile.exists() && outputFile.length() > 0) {
                getAttribute("outputFilePath").setValue(outputFile.getAbsolutePath());
                getAttribute("error").setValue(null);
            } else {
                setError("Failed to create output file or file is empty");
            }

        } catch (Exception e) {
            setError("Error extracting video slice: " + e.getMessage());
        }
    }

    /**
     * Format time in seconds to HH:MM:SS.mmm format for FFmpeg
     * This method is identical to the one in VideoTimelineDisplay for compatibility
     */
    private String formatTimeForFFmpeg(double seconds) {
        int hours = (int) (seconds / 3600);
        int minutes = (int) ((seconds % 3600) / 60);
        double secs = seconds % 60;

        return String.format("%02d:%02d:%06.3f", hours, minutes, secs);
    }

    private void setError(String errorMessage) {
        getAttribute("outputFilePath").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}