package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class YtDlpLivestreamNode extends YtDlpNode {
    {
        nodeDescription = "Records a livestream with yt-dlp using inherited format/output settings until timeoutSeconds, publishes duration/live/progress information, and moves the resulting recording to the requested output location.";
    }

	private static final Pattern DURATION_PATTERN = Pattern
			.compile("\\[download\\]\\s+(\\d+:?\\d*:?\\d*)\\s+of\\s+[~]?(\\d+:?\\d*:?\\d*)");

	private Process currentProcess;
	private boolean shouldStop = false;
	private Path tempDir;

	public YtDlpLivestreamNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "timeoutSeconds", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "currentDuration", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "isLive", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
	    String url = getAttributeValueAs("url", String.class);
	    String outputPath = getAttributeValueAs("outputPath", String.class);
	    Integer timeoutSeconds = getAttributeValueAs("timeoutSeconds", Integer.class);
	    String outputTemplate = getAttributeValueAs("outputTemplate", String.class);

	    if (url == null || outputPath == null || timeoutSeconds == null) {
	        setError("URL, output path, and timeout seconds are required");
	        return;
	    }

	    try {
	        tempDir = Files.createTempDirectory("ytdlp_temp_");
	        List<String> command = buildLivestreamCommand(url, tempDir.toString(), outputTemplate);
	        ProcessBuilder processBuilder = new ProcessBuilder(command);
	        processBuilder.redirectErrorStream(true);

	        shouldStop = false;
	        currentProcess = processBuilder.start();

	        Thread timeoutThread = new Thread(() -> {
	            try {
	                Thread.sleep(timeoutSeconds * 1000L);
	                shouldStop = true;
	                if (currentProcess != null && currentProcess.isAlive()) {
	                    currentProcess.destroy();
	                }
	            } catch (InterruptedException e) {
	                // Thread was interrupted, ignore
	            }
	        });
	        timeoutThread.start();

	        BufferedReader reader = new BufferedReader(new InputStreamReader(currentProcess.getInputStream()));
	        StringBuilder output = new StringBuilder();
	        String line;

	        while ((line = reader.readLine()) != null && !shouldStop) {
	            System.out.println(line);
	            output.append(line).append("\n");

	            Matcher durationMatcher = DURATION_PATTERN.matcher(line);
	            if (durationMatcher.find()) {
	                String currentDuration = durationMatcher.group(1);
	                setAttributeValue("currentDuration", currentDuration);
	                setAttributeValue("isLive", true);
	            }

	            processProgressUpdate(line);
	        }

	        currentProcess.waitFor(30, TimeUnit.SECONDS);
	        Thread.sleep(2000); // Allow time for file handles to be released

	        if (shouldStop) {
	            setAttributeValue("error", "Recording stopped after " + timeoutSeconds + " seconds");
	        }

	        String tempFilePath = parseOutputForFilePath(output.toString());
	        if (tempFilePath != null) {
	            Path source = Paths.get(tempFilePath);
	            Path destination = Paths.get(outputPath, source.getFileName().toString());

	            int maxRetries = 3;
	            int retryCount = 0;
	            while (retryCount < maxRetries) {
	                try {
	                    Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
	                    break;
	                } catch (IOException e) {
	                    retryCount++;
	                    if (retryCount == maxRetries) {
	                        throw e;
	                    }
	                    Thread.sleep(2000);
	                }
	            }

	            setAttributeValue("downloadedFile", destination.toString());
	            setAttributeValue("error", null);
	            setAttributeValue("progress", 100.0);
	            setAttributeValue("eta", "0s");
	        } else {
	            setError("Could not determine downloaded file path from output");
	        }

	    } catch (Exception e) {
	        e.printStackTrace();
	        setError("Error executing yt-dlp: " + e.getMessage());
	    } finally {
	        cleanup();
	    }
	}

	private void processProgressUpdate(String line) {
		Matcher matcher = PROGRESS_PATTERN.matcher(line);
		if (matcher.find()) {
			double progress = Double.parseDouble(matcher.group(1));
			String totalSize = matcher.group(2);
			String speed = matcher.group(3);
			String eta = matcher.group(4);

			// Update progress attributes
			setAttributeValue("progress", progress);
			setAttributeValue("totalSize", totalSize + "MB");
			setAttributeValue("downloadSpeed", speed);
			setAttributeValue("eta", eta);
		}
	}

	private List<String> buildLivestreamCommand(String url, String tempPath, String outputTemplate) {
		List<String> command = new ArrayList<>();
		command.add("yt-dlp");
		command.add("--no-part");
		command.add("--no-playlist");
		command.add("-f");
		command.add("best");

		String uuid = UUID.randomUUID().toString();

		if (outputTemplate != null && !outputTemplate.isEmpty()) {
			// Modify output template to use temp directory
			command.add("-o");
			command.add(Paths.get(tempPath, outputTemplate).toString());
		} else {
			command.add("-o");
			command.add(Paths.get(tempPath, uuid + ".mp4").toString());
		}

		command.add(url);
		return command;
	}

	private void cleanup() {
		if (currentProcess != null && currentProcess.isAlive()) {
			currentProcess.destroy();
		}
		shouldStop = true;
		setAttributeValue("isLive", false);

		// Clean up temporary directory
		if (tempDir != null) {
			try {
				Files.walk(tempDir).sorted((a, b) -> b.compareTo(a)) // Delete files before directories
						.forEach(path -> {
							try {
								Files.delete(path);
							} catch (IOException e) {
								System.err.println("Failed to delete: " + path);
							}
						});
			} catch (IOException e) {
				System.err.println("Error cleaning up temporary directory: " + e.getMessage());
			}
		}
	}

	public void stop() {
		shouldStop = true;
		cleanup();
	}
}