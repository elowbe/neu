package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.Base64;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.json.JSONObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import com.loom.Audio;
import com.loom.Constants;
import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class StaticDataNode extends Node {
    {
        nodeDescription = "Decodes data stored in node properties or loads a referenced file into a runtime value according to dataType, including text, JSON, images, Videos, Audio (WAV, OGG, MP3, MIDI), and binary content; exposes the loaded file path.";
    }


	public StaticDataNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "data", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "loadedFilePath", IOState.OUTPUT, false));
		properties.put("rawData", "");
		properties.put("filePath", "");
		properties.put("dataType", "text");
		category = Constants.CATAGORY_GROOVY;
	}

	@Override
	public void execute() {
		try {
			String rawData = properties.getString("rawData");
			String dataType = properties.getString("dataType");
			setAttributeValue("loadedFilePath", null);
			if (rawData == null || rawData.isEmpty()) {
				String filePath = properties.optString("filePath", "");
				if (filePath != null && !filePath.isEmpty()) {
					setAttributeValue("loadedFilePath", new File(filePath).getAbsolutePath());
				}
				if (dataType.equals("video")) {
					if (filePath != null && !filePath.isEmpty()) {
						setAttributeValue("data", Video.loadFromFile(filePath));
						return;
					}
				}
				// Audio loads as an Audio object, by type or by extension (parity with ReadFileNode)
				if (filePath != null && !filePath.isEmpty()
						&& (dataType.equals("audio") || Audio.isAudioFile(filePath))) {
					setAttributeValue("data", Audio.loadFromFile(filePath));
					return;
				}
				// If image type and filePath provided, load BufferedImage (parity with ReadFileNode)
				if (dataType.equals("image")) {
					if (filePath != null && !filePath.isEmpty() && isImageExtension(filePath)) {
						File imgFile = new File(filePath);
						BufferedImage image = null;
						try {
							image = ImageIO.read(imgFile);
						} catch (Exception ignore) {}

						// Fallback for WEBP via FFmpeg when ImageIO cannot read
						if (image == null && filePath.toLowerCase().endsWith(".webp")) {
							File tempPng = File.createTempFile("sdnode_", ".png");
							try {
								String ffmpegPath = FFmpegUtil.getFFmpegPath();
								List<String> command = new ArrayList<>();
								command.add(ffmpegPath);
								command.add("-i");
								command.add(imgFile.getAbsolutePath());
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
								if (!process.waitFor(2, TimeUnit.MINUTES)) {
									process.destroyForcibly();
									throw new IOException("FFmpeg process timed out while decoding WEBP");
								}
								if (process.exitValue() != 0) {
									throw new IOException("FFmpeg failed to decode WEBP, exit code: " + process.exitValue());
								}

								image = ImageIO.read(tempPng);
							} finally {
								try { tempPng.delete(); } catch (Exception ignore) {}
							}
						}

						setAttributeValue("data", image);
						return;
					}
				}
				// If text with a PDF filePath, extract text on demand
				if (dataType.equals("text") && filePath != null && !filePath.isEmpty()
						&& filePath.toLowerCase().endsWith(".pdf")) {
					File pdf = new File(filePath);
					if (pdf.exists()) {
						try (PDDocument doc = PDDocument.load(pdf)) {
							PDFTextStripper stripper = new PDFTextStripper();
							String text = stripper.getText(doc);
							setAttributeValue("data", text);
							return;
						}
					}
				}

				setAttributeValue("data", null);
				return;
			}

			Object data = null;

			// Auto-detect image/webp data from base64 or data URLs when type is not explicitly image
			String effectiveType = dataType;
			try {
				if (rawData != null && !rawData.isEmpty() && !"image".equalsIgnoreCase(dataType)) {
					if (isDataUrlImage(rawData) || isBase64OfCommonImage(rawData)) {
						effectiveType = "image";
					}
				}
				if (rawData.trim().toLowerCase().startsWith("data:audio/")) {
					effectiveType = "audio";
				}
			} catch (Exception ignore) {}

			switch (effectiveType) {
			case "text":
				// Decode base64 text
				byte[] textBytes = Base64.getDecoder().decode(rawData);
				data = new String(textBytes);
				break;

			case "image":
				// Decode base64 image; support WEBP with FFmpeg fallback
				String encoded = stripDataUrlPrefix(rawData);
				encoded = normalizeBase64(encoded);
				byte[] imageBytes = Base64.getDecoder().decode(encoded);
				BufferedImage decoded = ImageIO.read(new java.io.ByteArrayInputStream(imageBytes));
				if (decoded == null && looksLikeWebP(imageBytes)) {
					File tempWebp = File.createTempFile("sdnode_", ".webp");
					File tempPng = File.createTempFile("sdnode_", ".png");
					try (FileOutputStream fos = new FileOutputStream(tempWebp)) {
						fos.write(imageBytes);
					}
					try {
						String ffmpegPath = FFmpegUtil.getFFmpegPath();
						List<String> command = new ArrayList<>();
						command.add(ffmpegPath);
						command.add("-i");
						command.add(tempWebp.getAbsolutePath());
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
						if (!process.waitFor(2, TimeUnit.MINUTES)) {
							process.destroyForcibly();
							throw new IOException("FFmpeg process timed out while decoding WEBP bytes");
						}
						if (process.exitValue() != 0) {
							throw new IOException("FFmpeg failed to decode WEBP bytes, exit code: " + process.exitValue());
						}

						decoded = ImageIO.read(tempPng);
					} finally {
						try { tempWebp.delete(); } catch (Exception ignore) {}
						try { tempPng.delete(); } catch (Exception ignore) {}
					}
				}
				data = decoded;
				break;

			case "video":
				// For video, output a Video object (parity with ReadFileNode)
				String filePath = properties.getString("filePath");
				if (filePath != null && !filePath.isEmpty()) {
					setAttributeValue("loadedFilePath", new File(filePath).getAbsolutePath());
					data = Video.loadFromFile(filePath);
				} else {
					data = null;
				}
				break;

			case "audio":
				// Embedded audio (WAV, OGG, MP3 or MIDI) is recognised from its bytes
				data = Audio.fromBase64(rawData);
				break;

			case "json":
				// Decode base64 JSON
				byte[] jsonBytes = Base64.getDecoder().decode(rawData);
				String jsonString = new String(jsonBytes);
				data = new JSONObject(jsonString);
				break;

			case "binary":
				// Return raw base64 data as string
				data = rawData;
				break;

			default:
				// Default to text
				byte[] defaultBytes = Base64.getDecoder().decode(rawData);
				data = new String(defaultBytes);
				break;
			}

			setAttributeValue("data", data);

		} catch (Exception e) {
			setAttributeValue("data", null);
			e.printStackTrace();
		}
	}

	@Override
	public void onGraphReset() {
		// No cleanup needed
	}

	private boolean isImageExtension(String filePath) {
		if (filePath == null) return false;
		String lower = filePath.toLowerCase();
		return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp");
	}

	private boolean looksLikeWebP(byte[] data) {
		if (data == null || data.length < 12) return false;
		// WEBP files start with RIFF....WEBP
		return data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
				&& data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
	}

	private boolean looksLikePng(byte[] data) {
		if (data == null || data.length < 8) return false;
		return (data[0] == (byte)0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47
				&& data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A);
	}

	private boolean looksLikeJpeg(byte[] data) {
		if (data == null || data.length < 3) return false;
		return (data[0] == (byte)0xFF && data[1] == (byte)0xD8 && data[2] == (byte)0xFF);
	}

	private boolean looksLikeGif(byte[] data) {
		if (data == null || data.length < 6) return false;
		return (data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8'
				&& (data[4] == '7' || data[4] == '9') && data[5] == 'a');
	}

	private boolean isDataUrlImage(String s) {
		if (s == null) return false;
		String t = s.trim().toLowerCase();
		return t.startsWith("data:image/");
	}

	private boolean isBase64OfCommonImage(String s) {
		try {
			String encoded = stripDataUrlPrefix(s);
			encoded = normalizeBase64(encoded);
			byte[] bytes = Base64.getDecoder().decode(encoded);
			return looksLikeWebP(bytes) || looksLikePng(bytes) || looksLikeJpeg(bytes) || looksLikeGif(bytes);
		} catch (Exception e) {
			return false;
		}
	}

	private String stripDataUrlPrefix(String s) {
		if (s == null) return null;
		int comma = s.indexOf(',');
		if (s.startsWith("data:") && comma >= 0) {
			return s.substring(comma + 1);
		}
		return s;
	}

	private String normalizeBase64(String s) {
		if (s == null) return null;
		String t = s.replaceAll("\\s", "");
		// Convert URL-safe base64 to standard base64
		t = t.replace('-', '+').replace('_', '/');
		int pad = t.length() % 4;
		if (pad > 0) {
			for (int i = 0; i < 4 - pad; i++) t += "=";
		}
		return t;
	}
}
