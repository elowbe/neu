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
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A node that takes a directory of images with sequential names (0.png, 1.png, ... or 1.png, 2.png, ...)
 * and creates an MP4 video from them using the given output file name and framerate.
 * Supports sequences starting at 0 or 1.
 */
public class ImageSequenceToVideoNode extends Node {
    {
        nodeDescription = "Uses FFmpeg to encode a contiguous numbered PNG sequence starting at 0.png or 1.png into an MP4 at the requested frame rate; returns output path, frame count, log, and success.";
    }


	public ImageSequenceToVideoNode(Graph graph) {
		super(graph);
		category = "video";

		// Input attributes
		addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "outputFileName", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "framerate", IOState.INPUT, false));

		// Output attributes
		addAttribute(new Attribute(this, String.class, "videoPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "frameCount", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "log", IOState.OUTPUT, false));

		getAttribute("framerate").setValue(30.0);
	}

	@Override
	public void execute() {
		String directoryPath = getAttributeValueAs("directoryPath", String.class);
		String outputFileName = getAttributeValueAs("outputFileName", String.class);
		Double framerate = getAttributeValueAs("framerate", Double.class);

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

		double fps = (framerate != null && framerate > 0) ? framerate : 30.0;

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

		// Detect sequence start (0 or 1) and collect contiguous frames
		int startNumber = detectStartNumber(directory);
		List<File> orderedFrames = collectSequentialFrames(directory, startNumber);
		if (orderedFrames.isEmpty()) {
			setError("No sequential images (0.png, 1.png, ... or 1.png, 2.png, ...) found in directory: " + directoryPath);
			return;
		}

		try {
			String ffmpegPath = FFmpegUtil.getFFmpegPath();
			String inputPattern = new File(directory, "%d.png").getAbsolutePath();

			List<String> command = new ArrayList<>();
			command.add(ffmpegPath);
			command.add("-y");
			command.add("-framerate");
			command.add(String.valueOf(fps));
			command.add("-start_number");
			command.add(String.valueOf(startNumber));
			command.add("-i");
			command.add(inputPattern);
			command.add("-c:v");
			command.add("libx264");
			command.add("-pix_fmt");
			command.add("yuv420p");
			command.add("-vf");
			command.add("pad=ceil(iw/2)*2:ceil(ih/2)*2"); // ensure dimensions are even for yuv420p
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
				setError("FFmpeg timed out. Log: " + log.toString());
				return;
			}

			if (process.exitValue() != 0) {
				setError("FFmpeg failed (exit " + process.exitValue() + "). Log: " + log.toString());
				return;
			}

			if (!outputFile.exists() || outputFile.length() == 0) {
				setError("Output file was not created. Log: " + log.toString());
				return;
			}

			getAttribute("videoPath").setValue(outputFile.getAbsolutePath());
			getAttribute("success").setValue(true);
			getAttribute("frameCount").setValue(orderedFrames.size());
			getAttribute("log").setValue(log.toString());
			getAttribute("error").setValue(null);

		} catch (IOException e) {
			setError("IO error: " + e.getMessage());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			setError("Interrupted: " + e.getMessage());
		}
	}

	/**
	 * Detects whether the sequence starts at 0 or 1. Prefers 0 if both exist (use 0-based).
	 */
	private int detectStartNumber(File directory) {
		boolean has0 = new File(directory, "0.png").isFile();
		boolean has1 = new File(directory, "1.png").isFile();
		if (has0) return 0;
		if (has1) return 1;
		return 0; // fallback
	}

	/**
	 * Finds sequential N.png frames (starting at 0 or 1) in directory and returns them in order.
	 */
	private List<File> collectSequentialFrames(File directory, int startNumber) {
		List<File> frames = new ArrayList<>();
		File[] files = directory.listFiles();
		if (files == null) return frames;
		for (File f : files) {
			if (!f.isFile()) continue;
			String name = f.getName();
			if (!name.endsWith(".png")) continue;
			String base = name.substring(0, name.length() - 4);
			if (base.isEmpty()) continue;
			boolean allDigits = true;
			for (int i = 0; i < base.length(); i++) {
				if (!Character.isDigit(base.charAt(i))) {
					allDigits = false;
					break;
				}
			}
			if (allDigits) {
				frames.add(f);
			}
		}
		frames.sort((a, b) -> {
			int na = parseLeadingNumber(a.getName());
			int nb = parseLeadingNumber(b.getName());
			return Integer.compare(na, nb);
		});
		// Build contiguous sequence from startNumber (0 or 1)
		List<File> ordered = new ArrayList<>();
		for (int i = 0; i < frames.size(); i++) {
			File f = frames.get(i);
			int idx = parseLeadingNumber(f.getName());
			if (idx != startNumber + i) break; // gap
			ordered.add(f);
		}
		return ordered;
	}

	private int parseLeadingNumber(String name) {
		String base = name.endsWith(".png") ? name.substring(0, name.length() - 4) : name;
		int i = 0;
		while (i < base.length() && Character.isDigit(base.charAt(i))) i++;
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
		getAttribute("frameCount").setValue(0);
		getAttribute("log").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
