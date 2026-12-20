package com.loom.graph.nodes;

import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class FolderImagesToPngConverterNode extends Node {
    {
        nodeDescription = "Batch-converts supported images in a folder to PNG using FFmpeg, optionally recursively, with overwrite, output-folder, and delete-original options. Reports counts of converted/skipped/failed files and a conversion log.";
    }

    private static final List<String> SUPPORTED_INPUT_FORMATS = Arrays.asList(
        "jpg", "jpeg", "gif", "bmp", "tiff", "tif", "webp", "svg", "ico", "psd", "raw"
    );
    
    public FolderImagesToPngConverterNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, String.class, "inputFolderPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputFolderPath", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "overwriteExisting", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "recursive", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "quality", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "deleteOriginals", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, Integer.class, "totalFiles", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "convertedFiles", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "skippedFiles", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "failedFiles", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "outputFolderResult", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "conversionLog", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("overwriteExisting").setValue(false);
        getAttribute("recursive").setValue(false);
        getAttribute("quality").setValue(95);
        getAttribute("deleteOriginals").setValue(false);
    }

    @Override
    public void execute() {
        String inputFolderPath = getAttributeValueAs("inputFolderPath", String.class);
        if (inputFolderPath == null || inputFolderPath.trim().isEmpty()) {
            setError("Input folder path is required");
            return;
        }

        String outputFolderPath = getAttributeValueAs("outputFolderPath", String.class);
        Boolean overwriteExisting = getAttributeValueAs("overwriteExisting", Boolean.class);
        Boolean recursive = getAttributeValueAs("recursive", Boolean.class);
        Integer quality = getAttributeValueAs("quality", Integer.class);
        Boolean deleteOriginals = getAttributeValueAs("deleteOriginals", Boolean.class);

        // Use input folder as output folder if not specified
        if (outputFolderPath == null || outputFolderPath.trim().isEmpty()) {
            outputFolderPath = inputFolderPath;
        }

        File inputFolder = new File(inputFolderPath.trim());
        File outputFolder = new File(outputFolderPath.trim());

        if (!inputFolder.exists() || !inputFolder.isDirectory()) {
            setError("Input folder does not exist or is not a directory: " + inputFolderPath);
            return;
        }

        // Create output folder if it doesn't exist
        if (!outputFolder.exists()) {
            if (!outputFolder.mkdirs()) {
                setError("Failed to create output folder: " + outputFolderPath);
                return;
            }
        }

        try {
            String ffmpegPath = FFmpegUtil.getFFmpegPath();
            
            List<File> imageFiles = findImageFiles(inputFolder, recursive != null ? recursive : false);
            int totalFiles = imageFiles.size();
            int convertedFiles = 0;
            int skippedFiles = 0;
            int failedFiles = 0;
            
            StringBuilder conversionLog = new StringBuilder();
            conversionLog.append("Starting conversion of ").append(totalFiles).append(" image files...\n");

            for (File imageFile : imageFiles) {
                try {
                    String relativePath = getRelativePath(inputFolder, imageFile);
                    File outputFile = new File(outputFolder, changeExtensionToPng(relativePath));
                    
                    // Create parent directories if needed
                    File outputParent = outputFile.getParentFile();
                    if (outputParent != null && !outputParent.exists()) {
                        outputParent.mkdirs();
                    }

                    // Skip if output file exists and overwrite is disabled
                    if (outputFile.exists() && !(overwriteExisting != null && overwriteExisting)) {
                        conversionLog.append("SKIPPED: ").append(imageFile.getName())
                                   .append(" (output exists)\n");
                        skippedFiles++;
                        continue;
                    }

                    // Skip if input and output are the same file and it's already PNG
                    if (imageFile.equals(outputFile) && getFileExtension(imageFile).toLowerCase().equals("png")) {
                        conversionLog.append("SKIPPED: ").append(imageFile.getName())
                                   .append(" (already PNG)\n");
                        skippedFiles++;
                        continue;
                    }

                    boolean success = convertImageToPng(ffmpegPath, imageFile, outputFile, quality != null ? quality : 95);
                    
                    if (success) {
                        conversionLog.append("CONVERTED: ").append(imageFile.getName())
                                   .append(" -> ").append(outputFile.getName()).append("\n");
                        convertedFiles++;
                        
                        // Delete original if requested and conversion was successful
                        if (deleteOriginals != null && deleteOriginals && !imageFile.equals(outputFile)) {
                            if (imageFile.delete()) {
                                conversionLog.append("DELETED: ").append(imageFile.getName()).append("\n");
                            } else {
                                conversionLog.append("WARNING: Failed to delete ").append(imageFile.getName()).append("\n");
                            }
                        }
                    } else {
                        conversionLog.append("FAILED: ").append(imageFile.getName()).append("\n");
                        failedFiles++;
                    }
                    
                } catch (Exception e) {
                    conversionLog.append("ERROR: ").append(imageFile.getName())
                               .append(" - ").append(e.getMessage()).append("\n");
                    failedFiles++;
                }
            }

            conversionLog.append("\nConversion completed!\n")
                        .append("Total files: ").append(totalFiles).append("\n")
                        .append("Converted: ").append(convertedFiles).append("\n")
                        .append("Skipped: ").append(skippedFiles).append("\n")
                        .append("Failed: ").append(failedFiles).append("\n");

            // Set output attributes
            getAttribute("totalFiles").setValue(totalFiles);
            getAttribute("convertedFiles").setValue(convertedFiles);
            getAttribute("skippedFiles").setValue(skippedFiles);
            getAttribute("failedFiles").setValue(failedFiles);
            getAttribute("outputFolderResult").setValue(outputFolder.getAbsolutePath());
            getAttribute("conversionLog").setValue(conversionLog.toString());
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error during conversion process: " + e.getMessage());
        }
    }

    private List<File> findImageFiles(File folder, boolean recursive) {
        List<File> imageFiles = new ArrayList<>();
        File[] files = folder.listFiles();
        
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && isImageFile(file)) {
                    imageFiles.add(file);
                } else if (file.isDirectory() && recursive) {
                    imageFiles.addAll(findImageFiles(file, recursive));
                }
            }
        }
        
        return imageFiles;
    }

    private boolean isImageFile(File file) {
        String extension = getFileExtension(file).toLowerCase();
        return SUPPORTED_INPUT_FORMATS.contains(extension);
    }

    private String getFileExtension(File file) {
        String name = file.getName();
        int lastDot = name.lastIndexOf('.');
        if (lastDot == -1) {
            return "";
        }
        return name.substring(lastDot + 1);
    }

    private String changeExtensionToPng(String filename) {
        int lastDot = filename.lastIndexOf('.');
        if (lastDot == -1) {
            return filename + ".png";
        }
        return filename.substring(0, lastDot) + ".png";
    }

    private String getRelativePath(File baseFolder, File file) {
        return baseFolder.toURI().relativize(file.toURI()).getPath();
    }

    private boolean convertImageToPng(String ffmpegPath, File inputFile, File outputFile, int quality) {
        try {
            List<String> command = new ArrayList<>();
            command.add(ffmpegPath);
            command.add("-i");
            command.add(inputFile.getAbsolutePath());
            
            // PNG compression settings
            command.add("-compression_level");
            command.add("6"); // PNG compression level (0-9, 6 is good balance)
            
            // For quality control on PNG (though PNG is lossless, this affects file size)
            if (quality < 100) {
                command.add("-q:v");
                command.add(String.valueOf(Math.max(1, quality / 10))); // Convert 0-100 to 1-10 scale
            }
            
            // Overwrite output file if it exists
            command.add("-y");
            command.add(outputFile.getAbsolutePath());

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // Monitor process output
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }

            // Wait for process to complete with timeout
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                System.err.println("FFmpeg conversion timed out for: " + inputFile.getName());
                return false;
            }

            // Check if process completed successfully
            if (process.exitValue() != 0) {
                System.err.println("FFmpeg conversion failed for: " + inputFile.getName());
                System.err.println("FFmpeg output: " + output.toString());
                return false;
            }

            return true;

        } catch (IOException | InterruptedException e) {
            System.err.println("Error converting " + inputFile.getName() + ": " + e.getMessage());
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    private void setError(String errorMessage) {
        getAttribute("totalFiles").setValue(0);
        getAttribute("convertedFiles").setValue(0);
        getAttribute("skippedFiles").setValue(0);
        getAttribute("failedFiles").setValue(0);
        getAttribute("outputFolderResult").setValue(null);
        getAttribute("conversionLog").setValue(errorMessage);
        getAttribute("error").setValue(errorMessage);
    }
} 