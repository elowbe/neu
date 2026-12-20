package com.loom.graph.nodes;

import java.nio.charset.StandardCharsets;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class DetectByteArrayFileTypeNode extends Node {
    {
        nodeDescription = "Inspects byte signatures and recognizable text formats to identify file content, returning extension, MIME type, human-readable file type, and a detected flag; unknown data uses application/octet-stream.";
    }


	static final FileType UNKNOWN = new FileType("unknown", "application/octet-stream", "Unknown");

	public DetectByteArrayFileTypeNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_TEXT;
		addAttribute(new Attribute(this, byte[].class, "bytes", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "extension", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "mimeType", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "fileType", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "detected", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object input = getAttribute("bytes").getValue();
		if (!(input instanceof byte[])) {
			setResult(UNKNOWN);
			setAttributeValue("detected", false);
			setAttributeValue("error", "Input must be a byte array");
			return;
		}

		byte[] bytes = (byte[]) input;
		FileType fileType = detect(bytes);
		setResult(fileType);
		setAttributeValue("detected", fileType != UNKNOWN);
		setAttributeValue("error", null);
	}

	private void setResult(FileType fileType) {
		setAttributeValue("extension", fileType.extension);
		setAttributeValue("mimeType", fileType.mimeType);
		setAttributeValue("fileType", fileType.label);
	}

	static FileType detect(byte[] data) {
		if (data == null || data.length == 0) {
			return UNKNOWN;
		}

		if (matches(data, 0, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) {
			return new FileType("png", "image/png", "PNG image");
		}
		if (matches(data, 0, 0xFF, 0xD8, 0xFF)) {
			return new FileType("jpg", "image/jpeg", "JPEG image");
		}
		if (matches(data, 0, 'G', 'I', 'F', '8', '7', 'a') || matches(data, 0, 'G', 'I', 'F', '8', '9', 'a')) {
			return new FileType("gif", "image/gif", "GIF image");
		}
		if (matches(data, 0, 'R', 'I', 'F', 'F') && matches(data, 8, 'W', 'E', 'B', 'P')) {
			return new FileType("webp", "image/webp", "WEBP image");
		}
		if (matches(data, 0, 'B', 'M')) {
			return new FileType("bmp", "image/bmp", "BMP image");
		}
		if (matches(data, 0, 0x00, 0x00, 0x00, 0x0C, 'j', 'P', ' ', ' ', 0x0D, 0x0A, 0x87, 0x0A)) {
			return new FileType("jp2", "image/jp2", "JPEG 2000 image");
		}

		if (matches(data, 0, 'g', 'l', 'T', 'F')) {
			return new FileType("glb", "model/gltf-binary", "GLB model");
		}

		if (matches(data, 0, 'I', 'D', '3') || looksLikeMp3Frame(data)) {
			return new FileType("mp3", "audio/mpeg", "MP3 audio");
		}
		if (matches(data, 0, 'O', 'g', 'g', 'S')) {
			return new FileType("ogg", "audio/ogg", "OGG media");
		}
		if (matches(data, 0, 'R', 'I', 'F', 'F') && matches(data, 8, 'W', 'A', 'V', 'E')) {
			return new FileType("wav", "audio/wav", "WAV audio");
		}
		if (matches(data, 0, 'M', 'T', 'h', 'd')) {
			return new FileType("mid", "audio/midi", "MIDI audio");
		}
		if (matches(data, 0, 'f', 'L', 'a', 'C')) {
			return new FileType("flac", "audio/flac", "FLAC audio");
		}

		FileType isoType = detectIsoBaseMedia(data);
		if (isoType != null) {
			return isoType;
		}

		FileType ebmlType = detectEbml(data);
		if (ebmlType != null) {
			return ebmlType;
		}

		if (matches(data, 0, 'F', 'L', 'V')) {
			return new FileType("flv", "video/x-flv", "FLV video");
		}
		if (matches(data, 0, 0x30, 0x26, 0xB2, 0x75, 0x8E, 0x66, 0xCF, 0x11, 0xA6, 0xD9, 0x00, 0xAA, 0x00, 0x62, 0xCE, 0x6C)) {
			return new FileType("wmv", "video/x-ms-wmv", "Windows Media video");
		}
		if (matches(data, 0, 'R', 'I', 'F', 'F') && matches(data, 8, 'A', 'V', 'I', ' ')) {
			return new FileType("avi", "video/x-msvideo", "AVI video");
		}

		if (matches(data, 0, '%', 'P', 'D', 'F', '-')) {
			return new FileType("pdf", "application/pdf", "PDF document");
		}
		if (matches(data, 0, 'P', 'K', 0x03, 0x04) || matches(data, 0, 'P', 'K', 0x05, 0x06) || matches(data, 0, 'P', 'K', 0x07, 0x08)) {
			return new FileType("zip", "application/zip", "ZIP archive");
		}
		if (matches(data, 0, 0x1F, 0x8B, 0x08)) {
			return new FileType("gz", "application/gzip", "Gzip archive");
		}
		if (matches(data, 0, 0x7F, 'E', 'L', 'F')) {
			return new FileType("elf", "application/x-elf", "ELF binary");
		}
		if (looksLikeJson(data)) {
			return new FileType("json", "application/json", "JSON text");
		}
		if (looksLikeObj(data)) {
			return new FileType("obj", "model/obj", "Wavefront OBJ model");
		}

		return UNKNOWN;
	}

	private static FileType detectIsoBaseMedia(byte[] data) {
		if (data.length < 12 || !matches(data, 4, 'f', 't', 'y', 'p')) {
			return null;
		}

		String brands = asciiWindow(data, 8, Math.min(data.length - 8, 64));
		if (containsAny(brands, "avif", "avis")) {
			return new FileType("avif", "image/avif", "AVIF image");
		}
		if (containsAny(brands, "qt  ")) {
			return new FileType("mov", "video/quicktime", "QuickTime video");
		}
		if (containsAny(brands, "3gp", "3g2")) {
			return new FileType("3gp", "video/3gpp", "3GP video");
		}
		if (containsAny(brands, "M4A", "M4B")) {
			return new FileType("m4a", "audio/mp4", "M4A audio");
		}
		if (containsAny(brands, "isom", "iso2", "mp41", "mp42", "mp4v", "M4V", "MSNV", "dash")) {
			return new FileType("mp4", "video/mp4", "MP4 video");
		}

		return new FileType("mp4", "video/mp4", "ISO base media");
	}

	private static FileType detectEbml(byte[] data) {
		if (!matches(data, 0, 0x1A, 0x45, 0xDF, 0xA3)) {
			return null;
		}

		String header = asciiWindow(data, 0, Math.min(data.length, 4096)).toLowerCase();
		if (header.contains("webm")) {
			return new FileType("webm", "video/webm", "WEBM video");
		}
		if (header.contains("matroska")) {
			return new FileType("mkv", "video/x-matroska", "Matroska video");
		}
		return new FileType("mkv", "video/x-matroska", "EBML media");
	}

	private static boolean looksLikeMp3Frame(byte[] data) {
		if (data.length < 2) return false;
		int first = unsigned(data[0]);
		int second = unsigned(data[1]);
		return first == 0xFF && (second & 0xE0) == 0xE0;
	}

	private static boolean looksLikeJson(byte[] data) {
		int i = 0;
		while (i < data.length && Character.isWhitespace((char) unsigned(data[i]))) {
			i++;
		}
		return i < data.length && (data[i] == '{' || data[i] == '[');
	}

	private static boolean looksLikeObj(byte[] data) {
		if (!looksLikePlainText(data)) {
			return false;
		}

		String text = new String(data, StandardCharsets.UTF_8);
		if (text.startsWith("\uFEFF")) {
			text = text.substring(1);
		}
		String[] lines = text.split("\\R");
		int geometricVertices = 0;
		int vertexLikeDirectives = 0;
		int elementDirectives = 0;
		int otherObjDirectives = 0;

		for (String rawLine : lines) {
			String line = stripObjComment(rawLine).trim();
			if (line.isEmpty()) {
				continue;
			}

			String[] parts = line.split("\\s+");
			String token = parts[0];
			if (isObjVertexLine(token, parts)) {
				vertexLikeDirectives++;
				if ("v".equals(token)) {
					geometricVertices++;
				}
			} else if (isObjElementLine(token, parts)) {
				elementDirectives++;
			} else if (isObjStructuralDirective(token)) {
				otherObjDirectives++;
			}
		}

		if (geometricVertices > 0 && elementDirectives > 0) {
			return true;
		}
		if (geometricVertices >= 3 && otherObjDirectives > 0) {
			return true;
		}
		return geometricVertices >= 3 && vertexLikeDirectives >= 3;
	}

	private static String stripObjComment(String line) {
		int commentIndex = line.indexOf('#');
		if (commentIndex < 0) {
			return line;
		}
		return line.substring(0, commentIndex);
	}

	private static boolean isObjVertexLine(String token, String[] parts) {
		if ("v".equals(token)) {
			return parts.length >= 4 && isFloat(parts[1]) && isFloat(parts[2]) && isFloat(parts[3]);
		}
		if ("vn".equals(token)) {
			return parts.length >= 4 && isFloat(parts[1]) && isFloat(parts[2]) && isFloat(parts[3]);
		}
		if ("vt".equals(token)) {
			return parts.length >= 3 && isFloat(parts[1]) && isFloat(parts[2]);
		}
		if ("vp".equals(token)) {
			return parts.length >= 2 && isFloat(parts[1]);
		}
		return false;
	}

	private static boolean isObjElementLine(String token, String[] parts) {
		if ("f".equals(token)) {
			return isObjFaceLine(parts);
		}
		if ("l".equals(token) || "p".equals(token)) {
			return parts.length >= 3 && allObjReferences(parts, 1);
		}
		return "curv".equals(token) || "curv2".equals(token) || "surf".equals(token);
	}

	private static boolean isObjFaceLine(String[] parts) {
		if (parts.length < 4) {
			return false;
		}
		return allObjReferences(parts, 1);
	}

	private static boolean allObjReferences(String[] parts, int startIndex) {
		for (int i = startIndex; i < parts.length; i++) {
			if (!parts[i].matches("-?\\d+(/-?\\d*){0,2}") && !parts[i].matches("-?\\d*\\.\\d+")) {
				return false;
			}
		}
		return true;
	}

	private static boolean isObjStructuralDirective(String token) {
		return "o".equals(token) || "g".equals(token) || "s".equals(token)
				|| "mtllib".equals(token) || "usemtl".equals(token)
				|| "bevel".equals(token) || "c_interp".equals(token) || "d_interp".equals(token)
				|| "lod".equals(token) || "maplib".equals(token) || "usemap".equals(token)
				|| "shadow_obj".equals(token) || "trace_obj".equals(token)
				|| "ctech".equals(token) || "stech".equals(token)
				|| "deg".equals(token) || "bmat".equals(token) || "step".equals(token)
				|| "parm".equals(token) || "trim".equals(token) || "hole".equals(token)
				|| "scrv".equals(token) || "sp".equals(token) || "end".equals(token)
				|| "con".equals(token);
	}

	private static boolean isFloat(String value) {
		try {
			Double.parseDouble(value);
			return true;
		} catch (NumberFormatException e) {
			return false;
		}
	}

	private static boolean looksLikePlainText(byte[] data) {
		if (data.length == 0) {
			return false;
		}

		int sampleLength = Math.min(data.length, 4096);
		int printable = 0;
		for (int i = 0; i < sampleLength; i++) {
			int value = unsigned(data[i]);
			if (value == 0) {
				return false;
			}
			if (value == '\n' || value == '\r' || value == '\t' || (value >= 0x20 && value < 0x7F) || value >= 0xC2) {
				printable++;
			}
		}
		return printable >= sampleLength * 0.95;
	}

	private static boolean matches(byte[] data, int offset, int... signature) {
		if (offset < 0 || data.length < offset + signature.length) {
			return false;
		}
		for (int i = 0; i < signature.length; i++) {
			if (unsigned(data[offset + i]) != (signature[i] & 0xFF)) {
				return false;
			}
		}
		return true;
	}

	private static String asciiWindow(byte[] data, int offset, int length) {
		if (offset < 0 || offset >= data.length || length <= 0) {
			return "";
		}
		int safeLength = Math.min(length, data.length - offset);
		return new String(data, offset, safeLength, StandardCharsets.ISO_8859_1);
	}

	private static boolean containsAny(String value, String... needles) {
		for (String needle : needles) {
			if (value.contains(needle)) {
				return true;
			}
		}
		return false;
	}

	private static int unsigned(byte value) {
		return value & 0xFF;
	}

	static final class FileType {
		final String extension;
		final String mimeType;
		final String label;

		FileType(String extension, String mimeType, String label) {
			this.extension = extension;
			this.mimeType = mimeType;
			this.label = label;
		}
	}
}
