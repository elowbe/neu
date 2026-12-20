package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class LivestreamRecordNode extends Node {
    {
        nodeDescription = "Checks whether a stream URL is live, optionally waits until it becomes live, then records a bounded duration at the chosen quality to the output directory and returns the recording path.";
    }

    private static final int MAX_DURATION_SECONDS = 3600; // 1 hour maximum recording time
    private static final int VERIFY_TIMEOUT_SECONDS = 30; // How long to wait for stream verification
    private Process currentProcess;
    private Long processId;
    private Path tempDir;
    private static final boolean IS_WINDOWS = System.getProperty("os.name").toLowerCase().contains("win");	
    public LivestreamRecordNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "durationSeconds", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputDirectory", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "waitForLive", IOState.INPUT, false)); // Optional: wait for stream to go live
        addAttribute(new Attribute(this, String.class, "quality", IOState.INPUT, false)); // Optional quality selection (e.g. "best", "worst", "1080p", "720p")
        
        // Output attributes
       // addAttribute(new Attribute(this, Video.class, "recordedVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "videoFilePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "isLive", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String url = getAttributeValueAs("url", String.class);
        Integer durationSeconds = getAttributeValueAs("durationSeconds", Integer.class);
        String outputDirectory = getAttributeValueAs("outputDirectory", String.class);
        Boolean waitForLive = getAttributeValueAs("waitForLive", Boolean.class);
        String quality = getAttributeValueAs("quality", String.class);
        
        // Validate inputs
        if (url == null || durationSeconds == null || outputDirectory == null) {
            setError("URL, duration, and output directory are required");
            return;
        }
        
        if (durationSeconds <= 0 || durationSeconds > MAX_DURATION_SECONDS) {
            setError("Duration must be between 1 and " + MAX_DURATION_SECONDS + " seconds");
            return;
        }
        
        File outputDir = new File(outputDirectory);
        if (!outputDir.exists() || !outputDir.isDirectory()) {
            setError("Output directory does not exist: " + outputDirectory);
            return;
        }

        try {
            // Create temporary directory
            tempDir = Files.createTempDirectory("livestream_");
            
            // First verify if the stream is live
            boolean isLive = verifyStreamIsLive(url);
            setAttributeValue("isLive", isLive);
            
            if (!isLive) {
                if (Boolean.TRUE.equals(waitForLive)) {
                    System.out.println("Stream is not live. Waiting for it to start...");
                    while (!isLive && !Thread.currentThread().isInterrupted()) {
                        Thread.sleep(5000);
                        isLive = verifyStreamIsLive(url);
                        setAttributeValue("isLive", isLive);
                    }
                } else {
                    setError("Stream is not currently live");
                    return;
                }
            }

            // Create unique filename
            String uuid = UUID.randomUUID().toString();
            Path tempPath = tempDir.resolve(uuid + ".mp4");
            Path finalPath = new File(outputDir, uuid + ".mp4").toPath();
            
            // Build yt-dlp command for recording
            List<String> command = buildRecordCommand(url, tempPath.toString(), quality);
            
            // Start the recording process
            ProcessBuilder processBuilder = new ProcessBuilder(command);
            processBuilder.redirectErrorStream(true);
            currentProcess = processBuilder.start();
            processId = currentProcess.pid();
            
            // Start output reader thread
            Thread outputReader = new Thread(() -> readProcessOutput(currentProcess));
            outputReader.start();
            
            // Let it record for the specified duration
            Thread.sleep(TimeUnit.SECONDS.toMillis(durationSeconds));
            
            // Stop the recording gracefully
            cleanupProcess();
            
            // Check if the file exists and has content
            if (!Files.exists(tempPath) || Files.size(tempPath) == 0) {
                throw new IOException("Failed to record livestream: Output file is missing or empty");
            }
            
            // Move the file to the final destination
            Files.move(tempPath, finalPath, StandardCopyOption.REPLACE_EXISTING);
            
            // Set the final path as output
            setAttributeValue("videoFilePath", finalPath.toString());
            setAttributeValue("error", null);
            
        } catch (Exception e) {
            setError("Error recording livestream: " + e.getMessage());
            e.printStackTrace();
        } finally {
            cleanupProcess();
            // Clean up temporary directory
            if (tempDir != null) {
                try {
                    Files.walk(tempDir)
                        .sorted((a, b) -> b.compareTo(a)) // Reverse order to delete contents first
                        .forEach(path -> {
                            try {
                                Files.deleteIfExists(path);
                            } catch (IOException e) {
                                e.printStackTrace();
                            }
                        });
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
    }
    
    private boolean verifyStreamIsLive(String url) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add("yt-dlp");
        command.add("--playlist-items");
        command.add("1");
        command.add("--print");
        command.add("%(is_live)s");
        command.add("--no-download");
        command.add("--no-playlist");
        command.add(url);

        ProcessBuilder processBuilder = new ProcessBuilder(command);
        processBuilder.redirectErrorStream(true);
        Process process = processBuilder.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line);
            }
        }

        boolean completed = process.waitFor(VERIFY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!completed) {
            process.destroyForcibly();
            throw new IOException("Stream verification timed out");
        }

        if (process.exitValue() != 0) {
            throw new IOException("Failed to verify stream status: " + output);
        }

        return output.toString().trim().equals("True");
    }
    
    @Override
    public void reset() {
        super.reset();
        cleanupProcess();
    }
    
    private List<String> buildRecordCommand(String url, String outputPath, String quality) {
        List<String> command = new ArrayList<>();
        command.add("yt-dlp");
        command.add("--no-part");              // Don't use .part files
        command.add("--no-playlist");          // Don't download playlists
        command.add("-f");
        
        // Handle quality selection
        if (quality != null && !quality.isEmpty()) {
            // Parse common quality names into yt-dlp format strings
            String formatString = switch(quality.toLowerCase()) {
                case "best" -> "best";
                case "worst" -> "worst";
                case "1080p" -> "bestvideo[height<=1080]+bestaudio/best[height<=1080]";
                case "720p" -> "bestvideo[height<=720]+bestaudio/best[height<=720]";
                case "480p" -> "bestvideo[height<=480]+bestaudio/best[height<=480]";
                case "360p" -> "bestvideo[height<=360]+bestaudio/best[height<=360]";
                default -> quality; // Use as-is if it's a custom format string
            };
            command.add(formatString);
        } else {
            command.add("best"); // Default to best quality
        }
        
        command.add("--no-check-certificates"); // Avoid SSL issues
        command.add("-o");
        command.add(outputPath);
        command.add(url);
        return command;
    }
    
    private void readProcessOutput(Process process) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null && calculating && !complete) {
                System.out.println("yt-dlp: " + line);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
    
    private void cleanupProcess() {
        if (currentProcess != null && currentProcess.isAlive()) {
            try {
                // First try graceful shutdown
                currentProcess.destroy();
                if (currentProcess.waitFor(5, TimeUnit.SECONDS)) {
                    return; // Process terminated gracefully
                }

                // If still alive, force kill the process and its children
                if (processId != null) {
                    //killProcessAndChildren(processId);
                    ProcessHandle processHandle = ProcessHandle.of(processId).orElseThrow();

                    // Terminate the process and its children
                    processHandle.descendants().forEach(ProcessHandle::destroyForcibly);
                    processHandle.destroyForcibly();
                }

                // As a last resort, try destroyForcibly
                currentProcess.destroyForcibly();
                currentProcess.waitFor(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                currentProcess = null;
                processId = null;
            }
        }
    }

    private void killProcessAndChildren(long pid) throws IOException, InterruptedException {
        if (IS_WINDOWS) {
            // Windows - use taskkill to kill process tree
            ProcessBuilder killer = new ProcessBuilder(
                "taskkill", "/F", "/T", "/PID", String.valueOf(pid)
            );
            killer.start().waitFor();
        } else {
            // Unix-like systems - use pkill to kill process group
            ProcessBuilder killer = new ProcessBuilder(
                "pkill", "-TERM", "-P", String.valueOf(pid)
            );
            killer.start().waitFor();
            
            // Also try sending SIGTERM to the process group
            ProcessBuilder groupKiller = new ProcessBuilder(
                "kill", "-TERM", "-" + pid
            );
            groupKiller.start().waitFor();
        }
    }
    
    private void setError(String message) {
        setAttributeValue("recordedVideo", null);
        setAttributeValue("temporaryFilePath", null);
        setAttributeValue("error", message);
    }
}