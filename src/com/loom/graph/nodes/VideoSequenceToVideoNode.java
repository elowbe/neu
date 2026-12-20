package com.loom.graph.nodes;

import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A node that takes a directory of numbered video files (0.mp4, 1.mp4, 2.mp4, ... or 1.mp4, 2.mp4, ...)
 * and stitches them into a single output video using FFmpeg's concat demuxer.
 */
public class VideoSequenceToVideoNode extends Node {
    {
        nodeDescription = "Collects numerically named video files from a directory in numeric order and concatenates them with FFmpeg into one MP4, returning the output path, number of segments, success, and log.";
    }


    public VideoSequenceToVideoNode(Graph graph) {
        super(graph);
        category = "video";

        // Input attributes
        addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputFileName", IOState.INPUT, true));

        // Output attributes
        addAttribute(new Attribute(this, String.class, "videoPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "videoCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "log", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String directoryPath = getAttributeValueAs("directoryPath", String.class);
        String outputFileName = getAttributeValueAs("outputFileName", String.class);

        if (directoryPath == null || directoryPath.trim().isEmpty()) {
            setError("Directory path is required");
            return;
        }
        if (outputFileName == null || outputFileName.trim().isEmpty()) {
            setError("Output file name is required");
            return;
        }

        File directory = new File(directoryPath.trim());
        if (!directory.exists() || !directory.isDirectory()) {
            setError("Directory does not exist or is not a directory: " + directoryPath);
            return;
        }

        // Resolve output path: if outputFileName has no path separator, write into directory
        String outputPath = outputFileName.trim();
        if (!outputPath.contains(File.separator) && !outputPath.contains("/") && !outputPath.contains("\\")) {
            outputPath = new File(directory, outputPath).getAbsolutePath();
        }
        if (!outputPath.toLowerCase().endsWith(".mp4")) {
            outputPath = outputPath + ".mp4";
        }
        File outputFile = new File(outputPath);
        File parentDir = outputFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            if (!parentDir.mkdirs()) {
                setError("Could not create output directory: " + parentDir.getAbsolutePath());
                return;
            }
        }

        // Collect numbered video files
        List<File> videoFiles = collectNumberedVideoFiles(directory);
        if (videoFiles.isEmpty()) {
            setError("No numbered video files found in directory: " + directoryPath);
            return;
        }

        File concatFile = null;
        try {
            // Create concat list file for FFmpeg
            concatFile = File.createTempFile("video_concat", ".txt");
            concatFile.deleteOnExit();

            try (FileWriter writer = new FileWriter(concatFile)) {
                for (File videoFile : videoFiles) {
                    writer.write(String.format("file '%s'%n", videoFile.getAbsolutePath()));
                }
            }

            String ffmpegPath = FFmpegUtil.getFFmpegPath();

            List<String> command = new ArrayList<>();
            command.add(ffmpegPath);
            command.add("-f");
            command.add("concat");
            command.add("-safe");
            command.add("0");
            command.add("-i");
            command.add(concatFile.getAbsolutePath());
            command.add("-c");
            command.add("copy"); // stream copy, assumes compatible codecs/parameters
            command.add("-y");
            command.add(outputFile.getAbsolutePath());

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            StringBuilder log = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    log.append(line).append("\n");
                }
            }

            if (!process.waitFor(30, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                setError("FFmpeg concat timed out. Log: " + log.toString());
                return;
            }

            if (process.exitValue() != 0) {
                setError("FFmpeg concat failed (exit " + process.exitValue() + "). Log: " + log.toString());
                return;
            }

            if (!outputFile.exists() || outputFile.length() == 0) {
                setError("Output file was not created. Log: " + log.toString());
                return;
            }

            getAttribute("videoPath").setValue(outputFile.getAbsolutePath());
            getAttribute("success").setValue(true);
            getAttribute("videoCount").setValue(videoFiles.size());
            getAttribute("log").setValue(log.toString());
            getAttribute("error").setValue(null);

        } catch (IOException e) {
            setError("IO error during video concat: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            setError("Interrupted during video concat: " + e.getMessage());
        } finally {
            if (concatFile != null && concatFile.exists()) {
                // Best-effort cleanup; file is also marked deleteOnExit
                concatFile.delete();
            }
        }
    }

    /**
     * Collects files whose name starts with a numeric prefix (e.g., 0.mp4, 1.mp4, 2.mov),
     * sorted by that numeric value.
     */
    private List<File> collectNumberedVideoFiles(File directory) {
        List<File> files = new ArrayList<>();
        File[] allFiles = directory.listFiles();
        if (allFiles == null) {
            return files;
        }

        for (File f : allFiles) {
            if (!f.isFile()) continue;
            String name = f.getName();
            int dotIndex = name.indexOf('.');
            if (dotIndex <= 0) continue; // no base or no extension
            String base = name.substring(0, dotIndex);
            if (base.isEmpty()) continue;

            boolean allDigits = true;
            for (int i = 0; i < base.length(); i++) {
                if (!Character.isDigit(base.charAt(i))) {
                    allDigits = false;
                    break;
                }
            }
            if (!allDigits) continue;

            files.add(f);
        }

        files.sort(Comparator.comparingInt(f -> parseLeadingNumber(f.getName())));
        return files;
    }

    private int parseLeadingNumber(String name) {
        int dotIndex = name.indexOf('.');
        String base = dotIndex > 0 ? name.substring(0, dotIndex) : name;
        int i = 0;
        while (i < base.length() && Character.isDigit(base.charAt(i))) {
            i++;
        }
        if (i == 0) return -1;
        try {
            return Integer.parseInt(base.substring(0, i));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void setError(String errorMessage) {
        getAttribute("videoPath").setValue(null);
        getAttribute("success").setValue(false);
        getAttribute("videoCount").setValue(0);
        getAttribute("log").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}

