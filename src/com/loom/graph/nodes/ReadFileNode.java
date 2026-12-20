package com.loom.graph.nodes;

import com.jinteractive.media.FFmpegUtil;
import com.loom.Audio;
import com.loom.FileLoader;
import com.loom.LoomSettings;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.sound.sampled.AudioSystem;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class ReadFileNode extends Node {
    {
        nodeDescription = "Loads a local file into an appropriate runtime value based on extension, including images, Audio (WAV, OGG, MP3, MIDI and other FFmpeg formats), Videos, JSON, text, or binary data. Resolves relative paths against Loom's user directory and reports the resolved path.";
    }


	public ReadFileNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "loadedFilePath", IOState.OUTPUT, false));
	}

	public void execute() {
		String filePath = getAttribute("filePath").getValue().toString();
		Path path = resolvePath(filePath);
		File file = path.toFile();
		getAttribute("loadedFilePath").setValue(path.toString());
		String extension = getFileExtension(file);

		try {
			if ("png".equals(extension) || "jpg".equals(extension) || "jpeg".equals(extension) || "webp".equals(extension)) {
				BufferedImage image = loadImage(file, extension);
				getAttribute("output").setValue(image);
			} else if (Audio.isAudioExtension(extension) || isAudioFile(file)) {
				getAttribute("output").setValue(Audio.loadFromFile(file.getAbsolutePath()));
			} else if ("mp4".equals(extension) ||"gif".equals(extension) ||"webm".equals(extension)) {
				Video video = Video.loadFromFile(file.getAbsolutePath());
				getAttribute("output").setValue(video);
			}else {
				getAttribute("output").setValue(FileLoader.loadExternalFile(file.getAbsolutePath()));
			}
		} catch (IOException e) {
			getAttribute("output").setValue("Error reading file: " + e.getMessage());
		}
	}

	static Path resolvePath(String filePath) {
		String normalized = filePath.trim().replace("\"", "").replace("'", "").replace("\\", "/");
		if (normalized.startsWith("file://")) {
			try {
				return Paths.get(URI.create(normalized)).toAbsolutePath().normalize();
			} catch (IllegalArgumentException ignore) {
			}
		}
		Path path = Paths.get(normalized);
		if (!path.isAbsolute()) {
			path = LoomSettings.userDirectoryPath().resolve(path);
		}
		return path.toAbsolutePath().normalize();
	}

	private BufferedImage loadImage(File file, String extension) throws IOException {
		if (!file.exists()) {
			throw new IOException("File not found: " + file.getPath());
		}
		if (!file.isFile()) {
			throw new IOException("Not a file: " + file.getPath());
		}
		if (!file.canRead()) {
			throw new IOException("Cannot read file: " + file.getPath());
		}

		BufferedImage image = readImageWithFallbacks(file, extension);
		if (image != null) {
			return image;
		}
		throw new IOException("Unsupported image format or missing ImageIO plugin: " + extension);
	}

	private BufferedImage readImageWithFallbacks(File file, String extension) {
		try {
			BufferedImage image = ImageIO.read(file);
			if (image != null) {
				return normalizeImage(image);
			}
		} catch (Exception ignore) {
		}

		try (ImageInputStream iis = ImageIO.createImageInputStream(file)) {
			if (iis != null) {
				Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
				if (readers.hasNext()) {
					ImageReader reader = readers.next();
					try {
						reader.setInput(iis, true, true);
						BufferedImage image = reader.read(0);
						if (image != null) {
							return normalizeImage(image);
						}
					} catch (Exception ignore) {
					} finally {
						reader.dispose();
					}
				}
			}
		} catch (Exception ignore) {
		}

		if ("jpg".equals(extension) || "jpeg".equals(extension)) {
			BufferedImage jpeg = readJpegWithColorSpaceFix(file);
			if (jpeg != null) {
				return jpeg;
			}
		}

		if ("webp".equals(extension) || "jpg".equals(extension) || "jpeg".equals(extension) || "png".equals(extension)) {
			try {
				BufferedImage converted = convertWithFFmpegToPng(file);
				if (converted != null) {
					return converted;
				}
			} catch (Exception ignore) {
			}
		}

		return null;
	}

	private BufferedImage readJpegWithColorSpaceFix(File file) {
		try (ImageInputStream iis = ImageIO.createImageInputStream(file)) {
			if (iis == null) {
				return null;
			}
			Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("JPEG");
			if (!readers.hasNext()) {
				return null;
			}
			ImageReader reader = readers.next();
			try {
				reader.setInput(iis, true, true);
				BufferedImage image = reader.read(0);
				if (image == null) {
					return null;
				}
				if (image.getType() != BufferedImage.TYPE_INT_RGB && image.getType() != BufferedImage.TYPE_INT_ARGB) {
					return convertToStandardFormat(image);
				}
				return image;
			} finally {
				reader.dispose();
			}
		} catch (Exception ignore) {
			return null;
		}
	}

	private BufferedImage normalizeImage(BufferedImage image) {
		if (image.getType() == BufferedImage.TYPE_CUSTOM || image.getColorModel().getPixelSize() > 32) {
			return convertToStandardFormat(image);
		}
		return image;
	}

	private BufferedImage convertToStandardFormat(BufferedImage originalImage) {
		int targetType = originalImage.getTransparency() == BufferedImage.OPAQUE
				? BufferedImage.TYPE_INT_RGB
				: BufferedImage.TYPE_INT_ARGB;
		BufferedImage convertedImage = new BufferedImage(
				originalImage.getWidth(),
				originalImage.getHeight(),
				targetType);
		Graphics2D g2d = convertedImage.createGraphics();
		try {
			g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			g2d.drawImage(originalImage, 0, 0, null);
		} finally {
			g2d.dispose();
		}
		return convertedImage;
	}

	private String getFileExtension(File file) {
		String fileName = file.getName().trim();
		if (fileName.lastIndexOf(".") != -1 && fileName.lastIndexOf(".") != 0) {
			return fileName.substring(fileName.lastIndexOf(".") + 1).toLowerCase();
		} else {
			return "";
		}
	}

	private boolean isAudioFile(File file) {
		try {
			return file.isFile() && AudioSystem.getAudioFileFormat(file) != null;
		} catch (Exception e) {
			return false;
		}
	}

	// Converts the first frame of the input image to a PNG via FFmpeg and loads it.
	private BufferedImage convertWithFFmpegToPng(File inputFile) throws IOException {
		File tempPng = File.createTempFile("rfnode_", ".png");
		try {
			String ffmpegPath = FFmpegUtil.getFFmpegPath();
			List<String> command = new ArrayList<>();
			command.add(ffmpegPath);
			command.add("-i");
			command.add(inputFile.getAbsolutePath());
			command.add("-frames:v");
			command.add("1");
			command.add("-y");
			command.add(tempPng.getAbsolutePath());

			ProcessBuilder pb = new ProcessBuilder(command);
			pb.redirectErrorStream(true);
			Process process = pb.start();
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
				while (reader.readLine() != null) {
					// drain output
				}
			}
			try {
				if (!process.waitFor(2, TimeUnit.MINUTES)) {
					process.destroyForcibly();
					throw new IOException("FFmpeg process timed out while decoding image");
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IOException("FFmpeg was interrupted while decoding image", e);
			}
			if (process.exitValue() != 0) {
				throw new IOException("FFmpeg failed to decode image, exit code: " + process.exitValue());
			}
			if (!tempPng.exists() || tempPng.length() == 0) {
				throw new IOException("FFmpeg did not produce a PNG for: " + inputFile.getPath());
			}

			BufferedImage image = ImageIO.read(tempPng);
			if (image == null) {
				throw new IOException("Failed to read FFmpeg PNG output for: " + inputFile.getPath());
			}
			return image;
		} finally {
			try { tempPng.delete(); } catch (Exception ignore) {}
		}
	}
}
