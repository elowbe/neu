package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class YtDlpNode extends Node {
    {
        nodeDescription = "Downloads media from a supported URL with yt-dlp, using optional format selection, smallest-size preference, cookies, output template, or audio extraction. Publishes downloaded path, percentage progress, speed, ETA, and size.";
    }

	private static final int TIMEOUT_MINUTES = 30;
	protected static final Pattern PROGRESS_PATTERN = Pattern.compile(
			"\\[download\\]\\s+(\\d+\\.?\\d*)%\\s+of\\s+[~]?\\s*(\\d+\\.?\\d*)MiB\\s+at\\s+(\\d+\\.?\\d*)MiB/s\\s+ETA\\s+(\\d+:\\d+)");

	public YtDlpNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "format", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "smallest-size", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "cookies", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "outputTemplate", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "extractAudio", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "audioFormat", IOState.INPUT, false));

		// Output attributes
		addAttribute(new Attribute(this, String.class, "downloadedFile", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Double.class, "progress", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "downloadSpeed", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "eta", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "totalSize", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String url = getAttributeValueAs("url", String.class);
		String outputPath = getAttributeValueAs("outputPath", String.class);
		String format = getAttributeValueAs("format", String.class);
		Boolean small = getAttributeValueAs("smallest-size", Boolean.class);
		String cookies = getAttributeValueAs("cookies", String.class);
		String outputTemplate = getAttributeValueAs("outputTemplate", String.class);
		Boolean extractAudio = getAttributeValueAs("extractAudio", Boolean.class);
		String audioFormat = getAttributeValueAs("audioFormat", String.class);

		if (url == null || outputPath == null) {
			setError("URL and output path are required");
			return;
		}

		try {
			List<String> command = buildCommand(url, outputPath, format, small, cookies, outputTemplate, extractAudio,
					audioFormat);
			ProcessBuilder processBuilder = new ProcessBuilder(command);
			YtDlpUtil.setupEnvironment(processBuilder);
			processBuilder.redirectErrorStream(true);

			Process process = processBuilder.start();

			// Read output
			BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
			StringBuilder output = new StringBuilder();
			String line;

			while ((line = reader.readLine()) != null) {
				System.out.println(line);
				output.append(line).append("\n");

				// Parse progress information
				
				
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

			// Wait for the process to complete with timeout
			boolean completed = process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES);

			if (!completed) {
				process.destroy();
				setError("Process timed out after " + TIMEOUT_MINUTES + " minutes");
				return;
			}

			if (process.exitValue() != 0) {
				setError("yt-dlp process failed: " + output.toString());
				return;
			}

			// Parse the output to find the downloaded file path
			String downloadedFile = parseOutputForFilePath(output.toString());
			if (downloadedFile != null) {
				setAttributeValue("downloadedFile", downloadedFile);
				setAttributeValue("error", null);
				// Set final progress
				setAttributeValue("progress", 100.0);
				setAttributeValue("eta", "0s");
			} else {
				setError("Could not determine downloaded file path from output");
			}

		} catch (Exception e) {
			e.printStackTrace();
			setError("Error executing yt-dlp: " + e.getMessage());
		}
	}

	private List<String> buildCommand(String url, String outputPath, String format, Boolean small, String cookies,
			String outputTemplate, Boolean extractAudio, String audioFormat) {
		List<String> command = new ArrayList<>();
		command.add(YtDlpUtil.resolveExecutable());

// Add format and quality if specified
//		if (quality != null && !quality.isEmpty()) {
//// Convert quality (e.g., "720p") to yt-dlp format specification
//			String qualitySpec = "bestvideo[height<=" + quality.replace("p", "") + "]+bestaudio/best[height<="
//					+ quality.replace("p", "") + "]";
//			command.add("-f");
//			command.add(qualitySpec);
		if (format != null && !format.isEmpty()) {
			command.add("-f");
			command.add(format);
		}

		if (Boolean.TRUE.equals(small)) {
			command.add("-S");
			command.add("+size,+br,+res,+fps");
		}

		addCookiesArgument(command, cookies);
// Generate UUID for filename
		String uuid = UUID.randomUUID().toString();
		String extension = Boolean.TRUE.equals(extractAudio) ? (audioFormat != null ? audioFormat : "mp3") : "mp4";

// Add output template, using UUID instead of video title
		if (outputTemplate != null && !outputTemplate.isEmpty()) {
			command.add("-o");
			command.add(outputTemplate);
		} else {
			command.add("-o");
			command.add(outputPath + "/" + uuid + "." + extension);
		}

// Add audio extraction options if specified
		if (Boolean.TRUE.equals(extractAudio)) {
			command.add("-x");
			if (audioFormat != null && !audioFormat.isEmpty()) {
				command.add("--audio-format");
				command.add(audioFormat);
			}
		}

// Add URL
		command.add(url);

		return command;
	}

	private void addCookiesArgument(List<String> command, String cookies) {
		if (cookies == null || cookies.trim().isEmpty()) {
			return;
		}

		String trimmedCookies = cookies.trim();
		if (trimmedCookies.regionMatches(true, 0, "browser:", 0, "browser:".length())) {
			String browserSpec = trimmedCookies.substring("browser:".length()).trim();
			if (browserSpec.isEmpty()) {
				throw new IllegalArgumentException("cookies input with browser: must include a browser name");
			}
			command.add("--cookies-from-browser");
			command.add(browserSpec);
			return;
		}

		command.add("--cookies");
		command.add(trimmedCookies);
	}

	protected String parseOutputForFilePath(String output) {
// yt-dlp typically outputs "[download] Destination: <filepath>" when starting download
// and "[Merger] Merged into <filepath>" when merging formats
		String[] lines = output.split("\n");
// Parse from last line to first to get the final/most recent filepath
		for (int i = lines.length - 1; i >= 0; i--) {
			String line = lines[i];
			if (line.contains("[Merger] Merging formats into")) {
				System.out.println("found merge: " + i + " : " + line);
				return line.substring(
						line.indexOf("[Merger] Merging formats into") + "[Merger] Merging formats into".length()).trim()
						.replace("\"", "");
			}
			if (line.contains("[download] Destination:")) {
				System.out.println("found download: " + i + " : " + line);
				return line.substring(line.indexOf("[download] Destination:") + 23).trim();
			}
			if (line.contains("[download]") && line.contains("has already been downloaded")) {
				System.out.println("found download: " + i + " : " + line);
				return line.substring(line.indexOf("[download]") + "[download]".length(),
						line.indexOf("has already been downloaded")).trim();
			}
		}
		return null;
	}

	protected void setError(String message) {
		setAttributeValue("downloadedFile", null);
		setAttributeValue("error", message);
		// Reset progress attributes on error
		setAttributeValue("progress", null);
		setAttributeValue("downloadSpeed", null);
		setAttributeValue("eta", null);
		setAttributeValue("totalSize", null);
	}
}