package com.loom.graph.nodes;

import java.io.File;
import java.io.IOException;

import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class CopyAudioNode extends Node {
    {
        nodeDescription = "Uses FFmpeg to copy audio from a source video file onto a target video's picture track and writes a separate output file; returns its path and success status.";
    }

    public CopyAudioNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "sourceVideoPath", IOState.INPUT, true));  // Video with desired audio
        addAttribute(new Attribute(this, String.class, "targetVideoPath", IOState.INPUT, true));  // Video to receive audio
        addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, true));       // Where to save result
        
        // Output attributes
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));       // Operation success status
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));          // Error message if failed
        addAttribute(new Attribute(this, String.class, "outputFilePath", IOState.OUTPUT, false)); // Path to generated file
    }

    @Override
    public void execute() {
        // Get input values
        String sourceVideoPath = getAttributeValueAs("sourceVideoPath", String.class);
        String targetVideoPath = getAttributeValueAs("targetVideoPath", String.class);
        String outputPath = getAttributeValueAs("outputPath", String.class);

        // Validate inputs
        if (!validateInputs(sourceVideoPath, targetVideoPath, outputPath)) {
            return;
        }

        try {
            // Attempt to copy audio between videos
            FFmpegUtil.copyAudioBetweenVideos(sourceVideoPath, targetVideoPath, outputPath);

            // If we get here, the operation succeeded
            getAttribute("success").setValue(true);
            getAttribute("error").setValue(null);
            getAttribute("outputFilePath").setValue(outputPath);

        } catch (IOException e) {
            // Handle failure
            setError("Failed to copy audio: " + e.getMessage());
        }
    }

    private boolean validateInputs(String sourceVideoPath, String targetVideoPath, String outputPath) {
        // Check if paths are provided
        if (sourceVideoPath == null || sourceVideoPath.trim().isEmpty()) {
            setError("Source video path must be provided");
            return false;
        }
        if (targetVideoPath == null || targetVideoPath.trim().isEmpty()) {
            setError("Target video path must be provided");
            return false;
        }
        if (outputPath == null || outputPath.trim().isEmpty()) {
            setError("Output path must be provided");
            return false;
        }

        // Check if input files exist
        if (!new File(sourceVideoPath).exists()) {
            setError("Source video file does not exist: " + sourceVideoPath);
            return false;
        }
        if (!new File(targetVideoPath).exists()) {
            setError("Target video file does not exist: " + targetVideoPath);
            return false;
        }

        // Check if output directory exists and is writable
        File outputFile = new File(outputPath);
        File outputDir = outputFile.getParentFile();
        if (outputDir != null && !outputDir.exists()) {
            setError("Output directory does not exist: " + outputDir.getAbsolutePath());
            return false;
        }
        if (outputDir != null && !outputDir.canWrite()) {
            setError("Cannot write to output directory: " + outputDir.getAbsolutePath());
            return false;
        }

        return true;
    }

    private void setError(String errorMessage) {
        getAttribute("success").setValue(false);
        getAttribute("error").setValue(errorMessage);
        getAttribute("outputFilePath").setValue(null);
    }
}