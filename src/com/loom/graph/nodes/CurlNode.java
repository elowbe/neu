package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.Video;
import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class CurlNode extends Node {
    {
        nodeDescription = "Performs an HTTP request using the chosen method, headers, and body, with optional JSON-to-multipart conversion. HTTPS certificates are always verified. Returns HTTP status, raw bytes, and a decoded text/JSON/image/video response when recognized.";
    }

	// Supported image formats
	private static final List<String> IMAGE_CONTENT_TYPES = Arrays.asList(
		"image/jpeg", "image/jpg", "image/png", "image/gif", 
		"image/bmp", "image/webp", "image/tiff"
	);
	
	// Supported video formats
	private static final List<String> VIDEO_CONTENT_TYPES = Arrays.asList(
		"video/mp4", "video/avi", "video/mkv", "video/mov", 
		"video/wmv", "video/flv", "video/webm", "video/m4v", 
		"video/mpg", "video/mpeg", "video/3gp", "video/quicktime"
	);

	public CurlNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "method", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "data", IOState.INPUT, false)); // Optional data for POST/PUT
		addAttribute(new Attribute(this, String.class, "headers", IOState.INPUT, false)); // Optional headers as
																						// multiline string
		addAttribute(new Attribute(this, Boolean.class, "allowInsecureCerts", IOState.INPUT, false)); // Legacy graph port
		addAttribute(new Attribute(this, Integer.class, "statusCode", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, false)); // Can be String, BufferedImage, or Video
		addAttribute(new Attribute(this, byte[].class, "bytes", IOState.OUTPUT, false)); // Raw response body bytes
	}

	public void execute() {
		getAttribute("bytes").setValue(null);
		String urlStr = getAttribute("url").getValue().toString();
		String method = getAttribute("method").getValue().toString();
		String data = getAttribute("data").getValue() != null ? getAttribute("data").getValue().toString() : null;
		String headersStr = getAttribute("headers").getValue() != null ? getAttribute("headers").getValue().toString()
				: null;
		HttpURLConnection connection = null;
		try {
			URL url = new URL(urlStr);
			List<String[]> headers = parseHeaders(headersStr);
			byte[] payloadBytes = data != null ? data.getBytes(StandardCharsets.UTF_8) : null;

			// Auto-convert JSON payload to multipart/form-data when requested via headers.
			MultipartPayload multipart = maybeConvertJsonToMultipart(headers, data);
			if (multipart != null) {
				payloadBytes = multipart.bytes;
				upsertHeader(headers, "Content-Type", "multipart/form-data; boundary=" + multipart.boundary);
			}

			connection = openConnectionFollowingRedirects(url, method, headers, payloadBytes);

			int responseCode = connection.getResponseCode();
			getAttribute("statusCode").setValue(responseCode);
			String contentType = connection.getContentType();
			
			// Use appropriate stream based on response code
			InputStream inputStream;
			if (responseCode >= 200 && responseCode < 300) {
				inputStream = connection.getInputStream();
			} else {
				inputStream = connection.getErrorStream();
			}
			
			if (inputStream != null) {
				byte[] responseBytes = readResponseBytes(inputStream);
				getAttribute("bytes").setValue(responseBytes);

				// Check content type and handle accordingly
				if (contentType != null && isImageContentType(contentType)) {
					handleImageResponse(new ByteArrayInputStream(responseBytes), responseCode, contentType);
				} else if (contentType != null && isVideoContentType(contentType)) {
					handleVideoResponse(new ByteArrayInputStream(responseBytes), responseCode, contentType);
				} else {
					handleTextResponse(new ByteArrayInputStream(responseBytes), responseCode);
				}
			} else {
				getAttribute("bytes").setValue(null);
				getAttribute("output").setValue("HTTP code: " + responseCode + " (no response body)");
			}
			
		} catch (IOException e) {
			getAttribute("statusCode").setValue(null);
			getAttribute("bytes").setValue(null);
			getAttribute("output").setValue("Error: " + e.getMessage());
		} finally {
			if (connection != null) connection.disconnect();
		}
	}

	private byte[] readResponseBytes(InputStream inputStream) throws IOException {
		try (InputStream in = inputStream; ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
			byte[] buffer = new byte[8192];
			int bytesRead;
			while ((bytesRead = in.read(buffer)) != -1) {
				baos.write(buffer, 0, bytesRead);
			}
			return baos.toByteArray();
		}
	}

	private static final class MultipartPayload {
		final byte[] bytes;
		final String boundary;

		MultipartPayload(byte[] bytes, String boundary) {
			this.bytes = bytes;
			this.boundary = boundary;
		}
	}

	private static MultipartPayload maybeConvertJsonToMultipart(List<String[]> headers, String data) {
		if (data == null) return null;
		String contentType = getHeaderValue(headers, "Content-Type");
		if (contentType == null) return null;
		String ct = contentType.trim().toLowerCase();
		if (!ct.startsWith("multipart/form-data")) return null;

		JSONObject obj = tryParseJsonObject(data);
		if (obj == null) return null;

		String boundary = "----LoomBoundary" + UUID.randomUUID().toString().replace("-", "");
		byte[] bytes = buildMultipartFormData(obj, boundary);
		return new MultipartPayload(bytes, boundary);
	}

	private static JSONObject tryParseJsonObject(String maybeJson) {
		if (maybeJson == null) return null;
		String s = maybeJson.trim();
		if (s.isEmpty()) return null;
		try {
			// Only convert objects (not arrays) as requested.
			if (!s.startsWith("{")) return null;
			return new JSONObject(s);
		} catch (Exception e) {
			return null;
		}
	}

	private static byte[] buildMultipartFormData(JSONObject obj, String boundary) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		final byte[] crlf = "\r\n".getBytes(StandardCharsets.UTF_8);

		for (String key : obj.keySet()) {
			Object value = obj.opt(key);
			if (value instanceof JSONArray) {
				JSONArray arr = (JSONArray) value;
				for (int i = 0; i < arr.length(); i++) {
					writeMultipartPart(out, boundary, key, arr.opt(i));
				}
			} else {
				writeMultipartPart(out, boundary, key, value);
			}
		}

		// closing boundary
		out.write(("--" + boundary + "--").getBytes(StandardCharsets.UTF_8), 0, ("--" + boundary + "--").getBytes(StandardCharsets.UTF_8).length);
		out.write(crlf, 0, crlf.length);
		return out.toByteArray();
	}

	private static void writeMultipartPart(ByteArrayOutputStream out, String boundary, String name, Object rawValue) {
		// If the value is a string that points to an existing file, send it as a file part.
		if (rawValue instanceof String) {
			Path filePath = tryGetExistingFilePath((String) rawValue);
			if (filePath != null) {
				writeMultipartFile(out, boundary, name, filePath);
				return;
			}
		}

		writeMultipartField(out, boundary, name, stringifyMultipartValue(rawValue));
	}

	private static Path tryGetExistingFilePath(String maybePath) {
		if (maybePath == null) return null;
		String s = maybePath.trim();
		if (s.isEmpty()) return null;
		try {
			Path p = Paths.get(s);
			if (Files.exists(p) && Files.isRegularFile(p)) return p;
		} catch (Exception ignore) {}
		return null;
	}

	private static String stringifyMultipartValue(Object value) {
		if (value == null || value == JSONObject.NULL) return "";
		if (value instanceof JSONObject || value instanceof JSONArray) return value.toString();
		return String.valueOf(value);
	}

	private static void writeMultipartFile(ByteArrayOutputStream out, String boundary, String name, Path filePath) {
		try {
			String filename = filePath.getFileName() != null ? filePath.getFileName().toString() : "file";
			String contentType = null;
			try {
				contentType = Files.probeContentType(filePath);
			} catch (Exception ignore) {}
			if (contentType == null || contentType.isBlank()) {
				contentType = "application/octet-stream";
			}
			byte[] fileBytes = Files.readAllBytes(filePath);

			out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
			out.write(("Content-Disposition: form-data; name=\"" + escapeQuotes(name) + "\"; filename=\"" + escapeQuotes(filename) + "\"\r\n").getBytes(StandardCharsets.UTF_8));
			out.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
			out.write(fileBytes);
			out.write("\r\n".getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	private static void writeMultipartField(ByteArrayOutputStream out, String boundary, String name, String value) {
		try {
			out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
			out.write(("Content-Disposition: form-data; name=\"" + escapeQuotes(name) + "\"\r\n").getBytes(StandardCharsets.UTF_8));
			out.write(("Content-Type: text/plain; charset=utf-8\r\n\r\n").getBytes(StandardCharsets.UTF_8));
			out.write((value != null ? value : "").getBytes(StandardCharsets.UTF_8));
			out.write("\r\n".getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			// ByteArrayOutputStream shouldn't throw, but wrap defensively.
			throw new RuntimeException(e);
		}
	}

	private static String escapeQuotes(String s) {
		if (s == null) return "";
		return s.replace("\"", "\\\"");
	}

	private static String getHeaderValue(List<String[]> headers, String key) {
		if (headers == null || key == null) return null;
		for (String[] h : headers) {
			if (h != null && h.length == 2 && h[0] != null && h[0].trim().equalsIgnoreCase(key)) {
				return h[1];
			}
		}
		return null;
	}

	private static void upsertHeader(List<String[]> headers, String key, String value) {
		if (headers == null || key == null) return;
		for (String[] h : headers) {
			if (h != null && h.length == 2 && h[0] != null && h[0].trim().equalsIgnoreCase(key)) {
				h[0] = key;
				h[1] = value;
				return;
			}
		}
		headers.add(new String[] { key, value });
	}

	private static List<String[]> parseHeaders(String headersStr) {
		List<String[]> headers = new ArrayList<>();
		if (headersStr == null || headersStr.isEmpty()) return headers;
		String[] headerLines = headersStr.split("\n");
		for (String headerLine : headerLines) {
			String[] headerParts = headerLine.split(":", 2);
			if (headerParts.length == 2) {
				String key = headerParts[0].trim();
				String value = headerParts[1].trim();
				if (!key.isEmpty()) {
					headers.add(new String[] { key, value });
				}
			}
		}
		return headers;
	}

	private static HttpURLConnection openConnectionFollowingRedirects(URL url, String method,
			List<String[]> headers, byte[] payload) throws IOException {
		for (int redirects = 0; redirects <= 10; redirects++) {
			if (!(url.getProtocol().equals("http") || url.getProtocol().equals("https"))) {
				throw new IOException("Only HTTP and HTTPS are supported");
			}
			HttpURLConnection connection = (HttpURLConnection) url.openConnection();
			boolean follow = true;
			try {
				connection.setInstanceFollowRedirects(false);
				connection.setConnectTimeout(15_000);
				connection.setReadTimeout(120_000);
				for (String[] header : headers) connection.setRequestProperty(header[0], header[1]);
				connection.setRequestMethod(method);
				boolean hasBody = payload != null && payload.length > 0 && !method.equalsIgnoreCase("GET")
						&& !method.equalsIgnoreCase("HEAD");
				if (hasBody) {
					connection.setDoOutput(true);
					try (OutputStream stream = connection.getOutputStream()) {
						stream.write(payload);
					}
				}
				int status = connection.getResponseCode();
				String location = connection.getHeaderField("Location");
				if (location == null || location.isBlank() || !(status == 301 || status == 302 || status == 303
						|| status == 307 || status == 308)) {
					follow = false;
					return connection;
				}
				URL next = new URL(url, location);
				if (url.getProtocol().equals("https") && !next.getProtocol().equals("https")) {
					throw new IOException("Refusing HTTPS downgrade");
				}
				if (status == 303 && !method.equalsIgnoreCase("HEAD")) {
					method = "GET";
					payload = null;
				}
				if (!sameOrigin(url, next)) {
					if (!method.equalsIgnoreCase("GET") && !method.equalsIgnoreCase("HEAD")) {
						throw new IOException("Refusing to resend this request to another origin");
					}
					// Custom headers may contain application-specific secrets.
					headers = List.of();
				}
				url = next;
			} finally {
				if (follow) connection.disconnect();
			}
		}
		throw new IOException("Too many redirects");
	}

	private static boolean sameOrigin(URL first, URL second) {
		return first.getProtocol().equalsIgnoreCase(second.getProtocol())
				&& first.getHost().equalsIgnoreCase(second.getHost())
				&& (first.getPort() < 0 ? first.getDefaultPort() : first.getPort())
					== (second.getPort() < 0 ? second.getDefaultPort() : second.getPort());
	}

	private boolean isImageContentType(String contentType) {
		String lowerContentType = contentType.toLowerCase();
		return IMAGE_CONTENT_TYPES.stream().anyMatch(lowerContentType::startsWith);
	}
	
	private boolean isVideoContentType(String contentType) {
		String lowerContentType = contentType.toLowerCase();
		return VIDEO_CONTENT_TYPES.stream().anyMatch(lowerContentType::startsWith);
	}
	
	private void handleImageResponse(InputStream inputStream, int responseCode, String contentType) throws IOException {
		try {
			// Buffer bytes so we can retry with FFmpeg if ImageIO can't decode (e.g., WEBP)
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			byte[] buf = new byte[8192];
			int r;
			while ((r = inputStream.read(buf)) != -1) {
				baos.write(buf, 0, r);
			}
			byte[] bytes = baos.toByteArray();

			BufferedImage image = null;
			try {
				image = ImageIO.read(new ByteArrayInputStream(bytes));
			} catch (Exception ignore) {}

			boolean isWebP = (contentType != null && contentType.toLowerCase().startsWith("image/webp")) || looksLikeWebP(bytes);
			if (image == null && isWebP) {
				File tempWebp = File.createTempFile("curl_img_", ".webp");
				File tempPng = File.createTempFile("curl_img_", ".png");
				try (FileOutputStream fos = new FileOutputStream(tempWebp)) {
					fos.write(bytes);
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
						throw new IOException("FFmpeg process timed out while decoding WEBP");
					}
					if (process.exitValue() != 0) {
						throw new IOException("FFmpeg failed to decode WEBP, exit code: " + process.exitValue());
					}

					image = ImageIO.read(tempPng);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IOException("Interrupted while decoding WEBP", e);
				} finally {
					try { tempWebp.delete(); } catch (Exception ignore) {}
					try { tempPng.delete(); } catch (Exception ignore) {}
				}
			}

			if (image != null) {
				getAttribute("output").setValue(image);
			} else {
				getAttribute("output").setValue("Error: Failed to parse image data (HTTP code: " + responseCode + ")");
			}
		} catch (IOException e) {
			getAttribute("output").setValue("Error reading image: " + e.getMessage() + " (HTTP code: " + responseCode + ")");
		} finally {
			inputStream.close();
		}
	}
	
	private void handleVideoResponse(InputStream inputStream, int responseCode, String contentType) throws IOException {
		try {
			// Read video data into byte array
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			int bytesRead;
			while ((bytesRead = inputStream.read(buffer)) != -1) {
				baos.write(buffer, 0, bytesRead);
			}
			
			// Create temporary file for video processing
			File tempFile = File.createTempFile("curl_video", videoExtensionFromContentType(contentType));
			tempFile.deleteOnExit();
			
			try (FileOutputStream fos = new FileOutputStream(tempFile)) {
				fos.write(baos.toByteArray());
			}
			
			// Load video using the Video class
			Video video = Video.loadFromFile(tempFile.getAbsolutePath());
			getAttribute("output").setValue(video);
			
		} catch (Exception e) {
			getAttribute("output").setValue("Error reading video: " + e.getMessage() + " (HTTP code: " + responseCode + ")");
		} finally {
			inputStream.close();
		}
	}

	private String videoExtensionFromContentType(String contentType) {
		if (contentType == null) return ".mp4";

		String lowerContentType = contentType.toLowerCase().split(";", 2)[0].trim();
		switch (lowerContentType) {
			case "video/mp4":
				return ".mp4";
			case "video/webm":
				return ".webm";
			case "video/quicktime":
			case "video/mov":
				return ".mov";
			case "video/x-msvideo":
			case "video/avi":
				return ".avi";
			case "video/x-matroska":
			case "video/mkv":
				return ".mkv";
			case "video/x-ms-wmv":
			case "video/wmv":
				return ".wmv";
			case "video/x-flv":
			case "video/flv":
				return ".flv";
			case "video/m4v":
			case "video/x-m4v":
				return ".m4v";
			case "video/mpeg":
			case "video/mpg":
				return ".mpeg";
			case "video/3gpp":
			case "video/3gp":
				return ".3gp";
			case "video/3gpp2":
				return ".3g2";
			default:
				return ".mp4";
		}
	}
	
	private void handleTextResponse(InputStream inputStream, int responseCode) throws IOException {
		StringBuilder response = new StringBuilder();
		
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
			String line;
			while ((line = reader.readLine()) != null) {
				response.append(line).append("\n");
			}
		}
		
		
		getAttribute("output").setValue(response.toString());
	}

	private boolean looksLikeWebP(byte[] data) {
		if (data == null || data.length < 12) return false;
		return data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
			&& data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
	}
}