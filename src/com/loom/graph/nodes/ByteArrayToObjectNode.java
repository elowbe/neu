package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;
import com.loom.Audio;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ByteArrayToObjectNode extends Node {
    {
        nodeDescription = "Detects a byte array's file format and converts supported content to JSON, an image, Video, Audio, or UTF-8 text; unknown binary data passes through. Also returns extension, MIME type, and file type metadata.";
    }


	public ByteArrayToObjectNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_TEXT;
		addAttribute(new Attribute(this, byte[].class, "bytes", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "object", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "extension", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "mimeType", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "fileType", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object input = getAttribute("bytes").getValue();
		if (!(input instanceof byte[])) {
			clearMetadata();
			setAttributeValue("object", null);
			setAttributeValue("error", "Input must be a byte array");
			return;
		}

		byte[] bytes = (byte[]) input;
		DetectByteArrayFileTypeNode.FileType fileType = DetectByteArrayFileTypeNode.detect(bytes);
		setMetadata(fileType);

		try {
			setAttributeValue("object", convert(bytes, fileType));
			setAttributeValue("error", null);
		} catch (Exception e) {
			setAttributeValue("object", null);
			setAttributeValue("error", e.getMessage());
		}
	}

	private Object convert(byte[] bytes, DetectByteArrayFileTypeNode.FileType fileType) throws Exception {
		String extension = fileType.extension;
		if ("json".equals(extension)) {
			return parseJson(bytes);
		}
		if ("obj".equals(extension)) {
			return new String(bytes, StandardCharsets.UTF_8);
		}
		if (isImageExtension(extension)) {
			return imageFromBytes(bytes, extension);
		}
		if (isVideoExtension(extension)) {
			return videoFromBytes(bytes, extension);
		}
		if (isAudioExtension(extension)) {
			return Audio.fromBytes(bytes, extension);
		}
		if (looksLikeText(bytes)) {
			return new String(bytes, StandardCharsets.UTF_8);
		}
		return bytes;
	}

	private Object parseJson(byte[] bytes) {
		String text = new String(bytes, StandardCharsets.UTF_8).trim();
		if (text.startsWith("[")) {
			return new JSONArray(text);
		}
		return new JSONObject(text);
	}

	private BufferedImage imageFromBytes(byte[] bytes, String extension) throws IOException {
		BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
		if (image != null) {
			return image;
		}

		File inputFile = writeTempFile(bytes, extension);
		File pngFile = File.createTempFile("byte_array_image_", ".png");
		try {
			convertImageToPng(inputFile, pngFile);
			image = ImageIO.read(pngFile);
			if (image == null) {
				throw new IOException("Unsupported image format: " + extension);
			}
			return image;
		} finally {
			inputFile.delete();
			pngFile.delete();
		}
	}

	private Video videoFromBytes(byte[] bytes, String extension) throws IOException {
		File videoFile = writeTempFile(bytes, extension);
		try {
			return Video.loadFromFile(videoFile.getAbsolutePath());
		} finally {
			videoFile.delete();
		}
	}

	private File writeTempFile(byte[] bytes, String extension) throws IOException {
		String suffix = extension != null && !extension.isBlank() && !"unknown".equals(extension) ? "." + extension : ".bin";
		File file = File.createTempFile("byte_array_object_", suffix);
		try (FileOutputStream fos = new FileOutputStream(file)) {
			fos.write(bytes);
		}
		return file;
	}

	private void convertImageToPng(File inputFile, File pngFile) throws IOException {
		runFfmpeg(List.of(
				FFmpegUtil.getFFmpegPath(),
				"-i", inputFile.getAbsolutePath(),
				"-frames:v", "1",
				"-y", pngFile.getAbsolutePath()), "image conversion");
	}

	private void runFfmpeg(List<String> command, String operation) throws IOException {
		try {
			ProcessBuilder pb = new ProcessBuilder(new ArrayList<>(command));
			pb.redirectErrorStream(true);
			Process process = pb.start();
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
				while (reader.readLine() != null) {
					// Drain FFmpeg output to avoid blocking.
				}
			}
			if (!process.waitFor(2, TimeUnit.MINUTES)) {
				process.destroyForcibly();
				throw new IOException("FFmpeg timed out during " + operation);
			}
			if (process.exitValue() != 0) {
				throw new IOException("FFmpeg failed during " + operation + ", exit code: " + process.exitValue());
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted during " + operation, e);
		}
	}

	private boolean isImageExtension(String extension) {
		return "png".equals(extension) || "jpg".equals(extension) || "jpeg".equals(extension)
				|| "gif".equals(extension) || "webp".equals(extension) || "bmp".equals(extension)
				|| "jp2".equals(extension) || "avif".equals(extension);
	}

	private boolean isVideoExtension(String extension) {
		return "mp4".equals(extension) || "mov".equals(extension) || "3gp".equals(extension)
				|| "3g2".equals(extension) || "webm".equals(extension) || "mkv".equals(extension)
				|| "flv".equals(extension) || "wmv".equals(extension) || "avi".equals(extension)
				|| "m4v".equals(extension) || "mpg".equals(extension) || "mpeg".equals(extension);
	}

	private boolean isAudioExtension(String extension) {
		return Audio.isAudioExtension(extension);
	}

	private boolean looksLikeText(byte[] bytes) {
		if (bytes.length == 0) {
			return true;
		}

		int sampleLength = Math.min(bytes.length, 4096);
		int printable = 0;
		for (int i = 0; i < sampleLength; i++) {
			int value = bytes[i] & 0xFF;
			if (value == 0) {
				return false;
			}
			if (value == '\n' || value == '\r' || value == '\t' || (value >= 0x20 && value < 0x7F) || value >= 0xC2) {
				printable++;
			}
		}
		return printable >= sampleLength * 0.95;
	}

	private void setMetadata(DetectByteArrayFileTypeNode.FileType fileType) {
		setAttributeValue("extension", fileType.extension);
		setAttributeValue("mimeType", fileType.mimeType);
		setAttributeValue("fileType", fileType.label);
	}

	private void clearMetadata() {
		setAttributeValue("extension", null);
		setAttributeValue("mimeType", null);
		setAttributeValue("fileType", null);
	}
}
