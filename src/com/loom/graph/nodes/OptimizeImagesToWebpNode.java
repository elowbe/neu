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

/**
 * Optimizes images in a directory for website loading by converting them to WebP format.
 * WebP typically provides 25–35% smaller file sizes than JPEG/PNG at comparable quality.
 * Supports optional recursion into subfolders.
 */
public class OptimizeImagesToWebpNode extends Node {
    {
        nodeDescription = "Batch-converts images in a directory to WebP using FFmpeg at the requested quality, optionally recursively, overwriting outputs, or deleting replaced originals; returns conversion counts and a log.";
    }


	private static final List<String> SUPPORTED_INPUT_FORMATS = Arrays.asList(
		"jpg", "jpeg", "png", "gif", "bmp", "tiff", "tif", "webp"
	);

	private static final String WEBP_EXT = ".webp";

	public OptimizeImagesToWebpNode(Graph graph) {
		super(graph);
		// Input attributes
		addAttribute(new Attribute(this, String.class, "directoryPath", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "includeSubfolders", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "quality", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "overwriteExisting", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "replaceOriginals", IOState.INPUT, false));

		// Output attributes
		addAttribute(new Attribute(this, Integer.class, "totalFiles", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "convertedFiles", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "skippedFiles", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "failedFiles", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "log", IOState.OUTPUT, false));

		// Defaults: good for web (small file size, acceptable quality)
		getAttribute("includeSubfolders").setValue(false);
		getAttribute("quality").setValue(85);
		getAttribute("overwriteExisting").setValue(false);
		getAttribute("replaceOriginals").setValue(false);
	}

	@Override
	public void execute() {
		String directoryPath = getAttributeValueAs("directoryPath", String.class);
		if (directoryPath == null || directoryPath.trim().isEmpty()) {
			setError("Directory path is required");
			return;
		}

		Boolean includeSubfolders = getAttributeValueAs("includeSubfolders", Boolean.class);
		Integer quality = getAttributeValueAs("quality", Integer.class);
		Boolean overwriteExisting = getAttributeValueAs("overwriteExisting", Boolean.class);
		Boolean replaceOriginals = getAttributeValueAs("replaceOriginals", Boolean.class);

		File directory = new File(directoryPath.trim());
		if (!directory.exists() || !directory.isDirectory()) {
			setError("Directory does not exist or is not a directory: " + directoryPath);
			return;
		}

		try {
			String ffmpegPath = FFmpegUtil.getFFmpegPath();
			List<File> imageFiles = findImageFiles(directory, includeSubfolders != null && includeSubfolders);
			int totalFiles = imageFiles.size();
			int convertedFiles = 0;
			int skippedFiles = 0;
			int failedFiles = 0;
			StringBuilder log = new StringBuilder();
			log.append("Optimizing ").append(totalFiles).append(" image(s) to WebP...\n");

			for (File imageFile : imageFiles) {
				try {
					String ext = getFileExtension(imageFile).toLowerCase();
					// Skip if already WebP and we're not overwriting
					if ("webp".equals(ext)) {
						log.append("SKIP (already WebP): ").append(imageFile.getName()).append("\n");
						skippedFiles++;
						continue;
					}

					File webpFile = new File(imageFile.getParent(), replaceExtension(imageFile.getName(), WEBP_EXT));
					if (webpFile.exists() && !(overwriteExisting != null && overwriteExisting)) {
						log.append("SKIP (exists): ").append(webpFile.getName()).append("\n");
						skippedFiles++;
						continue;
					}

					int q = (quality != null && quality >= 0 && quality <= 100) ? quality : 85;
					boolean success = convertToWebp(ffmpegPath, imageFile, webpFile, q);

					if (success) {
						log.append("OK: ").append(imageFile.getName()).append(" -> ").append(webpFile.getName()).append("\n");
						convertedFiles++;
						if (replaceOriginals != null && replaceOriginals && !imageFile.equals(webpFile)) {
							if (imageFile.delete()) {
								log.append("  (original removed)\n");
							} else {
								log.append("  (could not remove original)\n");
							}
						}
					} else {
						log.append("FAIL: ").append(imageFile.getName()).append("\n");
						failedFiles++;
					}
				} catch (Exception e) {
					log.append("ERROR: ").append(imageFile.getName()).append(" - ").append(e.getMessage()).append("\n");
					failedFiles++;
				}
			}

			log.append("\nDone. Total: ").append(totalFiles)
				.append(", Converted: ").append(convertedFiles)
				.append(", Skipped: ").append(skippedFiles)
				.append(", Failed: ").append(failedFiles).append("\n");

			getAttribute("totalFiles").setValue(totalFiles);
			getAttribute("convertedFiles").setValue(convertedFiles);
			getAttribute("skippedFiles").setValue(skippedFiles);
			getAttribute("failedFiles").setValue(failedFiles);
			getAttribute("log").setValue(log.toString());
			getAttribute("error").setValue(null);

		} catch (Exception e) {
			setError("Optimization failed: " + e.getMessage());
		}
	}

	private List<File> findImageFiles(File folder, boolean recursive) {
		List<File> result = new ArrayList<>();
		File[] files = folder.listFiles();
		if (files == null) return result;
		for (File f : files) {
			if (f.isFile() && isImageFile(f)) {
				result.add(f);
			} else if (f.isDirectory() && recursive) {
				result.addAll(findImageFiles(f, true));
			}
		}
		return result;
	}

	private boolean isImageFile(File file) {
		return SUPPORTED_INPUT_FORMATS.contains(getFileExtension(file).toLowerCase());
	}

	private String getFileExtension(File file) {
		String name = file.getName();
		int i = name.lastIndexOf('.');
		return i == -1 ? "" : name.substring(i + 1);
	}

	private String replaceExtension(String filename, String newExt) {
		int i = filename.lastIndexOf('.');
		String base = i == -1 ? filename : filename.substring(0, i);
		return base + (newExt.startsWith(".") ? newExt : "." + newExt);
	}

	private boolean convertToWebp(String ffmpegPath, File inputFile, File outputFile, int quality) {
		try {
			List<String> command = new ArrayList<>();
			command.add(ffmpegPath);
			command.add("-i");
			command.add(inputFile.getAbsolutePath());
			// libwebp quality 0–100; good default for web is 80–85
			command.add("-quality");
			command.add(String.valueOf(quality));
			command.add("-y");
			command.add(outputFile.getAbsolutePath());

			ProcessBuilder pb = new ProcessBuilder(command);
			pb.redirectErrorStream(true);
			Process process = pb.start();

			StringBuilder out = new StringBuilder();
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
				String line;
				while ((line = reader.readLine()) != null) {
					out.append(line).append("\n");
				}
			}

			if (!process.waitFor(60, TimeUnit.SECONDS)) {
				process.destroyForcibly();
				return false;
			}
			if (process.exitValue() != 0) {
				return false;
			}
			return outputFile.exists() && outputFile.length() > 0;

		} catch (IOException | InterruptedException e) {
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
		getAttribute("log").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
