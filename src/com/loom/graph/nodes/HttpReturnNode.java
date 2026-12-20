package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.media.Video;
import com.loom.Audio;

import com.sun.net.httpserver.HttpExchange;

import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.charset.StandardCharsets;
import java.awt.image.BufferedImage;
import java.util.Locale;
import javax.imageio.ImageIO;

public class HttpReturnNode extends Node {
    {
        nodeDescription = "Sends an HTTP response for a request JSON object produced by HttpServerNode, resolving its requestId to the live exchange. Supports status, MIME type, response headers, optional path filtering, and serialized text/JSON/media/file data.";
    }

	private static final int STREAM_BUFFER_SIZE = 64 * 1024;

	public HttpReturnNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, Object.class, "httpExchange", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "data", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "mimeType", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "statusCode", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "path", IOState.INPUT, true));
		// Headers can be a multiline string "Header-Name: value\nOther-Header: value" 
		// or a JSONObject {"Header-Name": "value", "Other-Header": "value"}
		addAttribute(new Attribute(this, Object.class, "headers", IOState.INPUT, false));
		setAttribute("statusCode", 200);
		setAttribute("path", ""); // Empty string means match any path
		// Output attributes
		addAttribute(new Attribute(this, Boolean.class, "responseSent", IOState.OUTPUT, false));
	}

	@Override
	public void reset() {
		// TODO Auto-generated method stub
		super.reset();
		setAttribute("data", null);
	}

	@Override
	public void execute() {
		// Get the inputs
		Object exchangeObj = getAttribute("httpExchange").getValue();
		Object data = getAttribute("data").getValue();
		String mimeType = "text/plain"; // Default MIME type
		int statusCode = 200; // Default status code

		if (getAttribute("mimeType").getValue() instanceof String) {
			mimeType = (String) getAttribute("mimeType").getValue();
		}

		if (getAttribute("statusCode").getValue() instanceof Number) {
			statusCode = ((Number) getAttribute("statusCode").getValue()).intValue();
		}

		// Check if we have a valid JSONObject
		if (!(exchangeObj instanceof org.json.JSONObject)) {
			setError("Invalid exchange object: must be a JSONObject");
			return;
		}

		org.json.JSONObject exchangeJson = (org.json.JSONObject) exchangeObj;

		// Optional path gate: only proceed if provided path matches the request path
		Object currentPath = getAttribute("path").getValue();
		String pathFilter = currentPath instanceof String ? (String) currentPath : null;
		if (pathFilter != null && !pathFilter.isEmpty()) {
			String requestPath = exchangeJson.optString("path", "");
			if (!pathFilter.equals(requestPath)) {

				return; // paths do not match; do nothing
			}
		}

		// Get the requestId and retrieve the actual HttpExchange from global storage
		if (!exchangeJson.has("requestId")) {
			setError("Invalid exchange object: missing requestId");
			return;
		}

		String requestId = exchangeJson.getString("requestId");
		Object storedExchange = getGraph().globalStorage.get("exchange_" + requestId);

		if (!(storedExchange instanceof HttpExchange)) {
			setError("Could not find HttpExchange object for requestId: " + requestId);
			return;
		}

		HttpExchange exchange = (HttpExchange) storedExchange;

		try (ResponseContent response = prepareResponse(data, mimeType)) {
			// In case the mimeType was empty or unsuitable, pick a sensible default based
			// on data
			String finalMime = response.mimeType() != null ? response.mimeType()
					: determineFinalMimeType(data, mimeType);
			// Set the content type header
			exchange.getResponseHeaders().set("Content-Type", finalMime);

			// Set custom headers if provided
			applyCustomHeaders(exchange, getAttribute("headers").getValue());

			// Stream the response with constant memory. Range support is particularly
			// important for browser video playback and seeking.
			sendResponse(exchange, response, statusCode);

			// Set the output attribute to indicate success
			getAttribute("responseSent").setValue(true);

			// Break the loop in the parent RepeatableNode if specified
			// Node node = getAttribute("httpExchange").getConnected().parent;

		} catch (IOException e) {
			setError("Failed to send HTTP response: " + e.getMessage());
		} finally {
			// The server also performs this cleanup. Removing here keeps HttpReturnNode
			// safe when used with older server implementations.
			getGraph().globalStorage.remove("exchange_" + requestId, exchange);
		}
	}

	/**
	 * Returns the path that identifies this return node's route. A {@code null}
	 * result means the path is dynamically connected and is treated as a
	 * deterministic fallback route by {@link HttpServerNode}.
	 */
	public String getConfiguredPath() {
		Attribute path = getAttribute("path");
		if (path.getConnected() != null) {
			return null;
		}
		if (properties.has("quick_path")) {
			Object configured = properties.opt("quick_path");
			return configured == null || configured == org.json.JSONObject.NULL ? "" : String.valueOf(configured);
		}
		Object configured = path.getValue();
		return configured instanceof String ? (String) configured : "";
	}

	private ResponseContent prepareResponse(Object data, String mimeType) throws IOException {
		if (data == null) {
			return new ByteArrayContent(new byte[0]);
		}
		if (data instanceof byte[]) {
			return new ByteArrayContent((byte[]) data);
		}
		if (data instanceof File) {
			File file = (File) data;
			if (!file.exists() || !file.isFile()) {
				throw new IOException("File does not exist or is not a regular file: " + file.getPath());
			}
			return new PathContent(file.toPath(), false);
		}
		if (data instanceof BufferedImage) {
			String format = imageFormatFromMime(mimeType);
			if (format == null) {
				format = "png"; // default
			}
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			boolean wrote = ImageIO.write((BufferedImage) data, format, baos);
			if (!wrote) {
				// fallback to PNG
				baos.reset();
				ImageIO.write((BufferedImage) data, "png", baos);
			}
			return new ByteArrayContent(baos.toByteArray());
		}
		if (data instanceof Video) {
			Video video = (Video) data;
			String requestedMime = normalizeMimeType(mimeType);
			String sourceMime = normalizeMimeType(video.getMimeType());
			boolean acceptsOriginalContainer = isDefaultMimeType(requestedMime)
					|| requestedMime.equals(sourceMime);
			if (video.canStreamOriginal() && acceptsOriginalContainer) {
				return new PathContent(Path.of(video.getSourcePath()), false, sourceMime);
			}

			String ext = videoExtensionFromMime(mimeType);
			Path temp = Files.createTempFile("loom_http_video_", "." + ext);
			boolean saved = false;
			try {
				video.saveToFile(temp.toString());
				saved = true;
				// Describe the bytes we actually encoded, including an MP4 fallback.
				// Requested codec parameters may not match Video's chosen encoder.
				return new PathContent(temp, true, mimeTypeForVideoExtension(ext));
			} finally {
				if (!saved) {
					Files.deleteIfExists(temp);
				}
			}
		}
		if (data instanceof Audio audio) {
			// A path keeps Range requests working, which browsers use to seek.
			return new PathContent(audio.getFile().toPath(), false, audio.getMimeType());
		}
		// Fallback: toString bytes
		String responseBody = convertDataToString(data);
		return new ByteArrayContent(responseBody.getBytes(StandardCharsets.UTF_8));
	}

	private void sendResponse(HttpExchange exchange, ResponseContent response, int requestedStatus) throws IOException {
		long totalLength = response.length();
		int status = requestedStatus;
		ByteRange range = null;
		String rangeHeader = exchange.getRequestHeaders().getFirst("Range");

		if (requestedStatus == 200 && rangeHeader != null && !rangeHeader.isBlank() && totalLength >= 0) {
			try {
				range = parseRange(rangeHeader, totalLength);
				status = 206;
				exchange.getResponseHeaders().set("Content-Range",
						"bytes " + range.start + "-" + range.end + "/" + totalLength);
			} catch (IllegalArgumentException invalidRange) {
				exchange.getResponseHeaders().set("Content-Range", "bytes */" + totalLength);
				exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
				exchange.sendResponseHeaders(416, -1);
				try (OutputStream ignored = exchange.getResponseBody()) {
					// No response body for an unsatisfiable range.
				}
				return;
			}
		}

		if (totalLength >= 0) {
			exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
		}
		long start = range == null ? 0 : range.start;
		long responseLength = range == null ? totalLength : range.length();
		boolean head = "HEAD".equalsIgnoreCase(exchange.getRequestMethod());
		boolean bodyAllowed = status >= 200 && status != 204 && status != 304;

		if (head || !bodyAllowed) {
			if (responseLength >= 0 && bodyAllowed) {
				exchange.getResponseHeaders().set("Content-Length", Long.toString(responseLength));
			}
			exchange.sendResponseHeaders(status, -1);
			try (OutputStream ignored = exchange.getResponseBody()) {
				// HEAD and bodyless statuses intentionally write no bytes.
			}
			return;
		}

		exchange.sendResponseHeaders(status, responseLength);
		try (InputStream input = response.open(start); OutputStream output = exchange.getResponseBody()) {
			copy(input, output, responseLength);
		}
	}

	private static void copy(InputStream input, OutputStream output, long length) throws IOException {
		byte[] buffer = new byte[STREAM_BUFFER_SIZE];
		long remaining = length;
		while (remaining > 0) {
			int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
			if (read < 0) {
				throw new IOException("Response source ended with " + remaining + " bytes remaining");
			}
			output.write(buffer, 0, read);
			remaining -= read;
		}
	}

	private static ByteRange parseRange(String header, long totalLength) {
		if (totalLength <= 0 || !header.regionMatches(true, 0, "bytes=", 0, "bytes=".length())
				|| header.indexOf(',') >= 0) {
			throw new IllegalArgumentException("Unsupported byte range");
		}
		String value = header.substring("bytes=".length()).trim();
		int dash = value.indexOf('-');
		if (dash < 0) {
			throw new IllegalArgumentException("Malformed byte range");
		}
		try {
			if (dash == 0) {
				long suffixLength = Long.parseLong(value.substring(1));
				if (suffixLength <= 0) {
					throw new IllegalArgumentException("Empty suffix range");
				}
				long start = Math.max(0, totalLength - suffixLength);
				return new ByteRange(start, totalLength - 1);
			}

			long start = Long.parseLong(value.substring(0, dash));
			long end = dash == value.length() - 1 ? totalLength - 1
					: Long.parseLong(value.substring(dash + 1));
			if (start < 0 || start >= totalLength || end < start) {
				throw new IllegalArgumentException("Unsatisfiable byte range");
			}
			return new ByteRange(start, Math.min(end, totalLength - 1));
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("Malformed byte range", e);
		}
	}

	private String determineFinalMimeType(Object data, String requestedMime) {
		if (requestedMime != null && !requestedMime.isBlank() && !"text/plain".equalsIgnoreCase(requestedMime)) {
			return requestedMime;
		}
		if (data instanceof File) {
			// Try to detect MIME type from file extension
			String detectedMime = mimeTypeFromFileExtension((File) data);
			return detectedMime != null ? detectedMime : "application/octet-stream";
		}
		if (data instanceof BufferedImage) {
			return "image/png"; // default for images
		}
		return requestedMime != null ? requestedMime : "text/plain";
	}

	private String imageFormatFromMime(String mime) {
		if (mime == null)
			return null;
		String m = mime.toLowerCase();
		if (m.equals("image/png"))
			return "png";
		if (m.equals("image/jpeg") || m.equals("image/jpg"))
			return "jpg";
		if (m.equals("image/gif"))
			return "gif";
		if (m.equals("image/bmp"))
			return "bmp";
		// webp not typically supported by default ImageIO; fallback handled by caller
		if (m.equals("image/webp"))
			return "png";
		return null;
	}

	private String videoExtensionFromMime(String mime) {
		String m = normalizeMimeType(mime);
		if (m.equals("video/mp4"))
			return "mp4";
		if (m.equals("video/webm"))
			return "webm";
		// Allow animated gif via image/gif
		if (m.equals("image/gif"))
			return "gif";
		// Fallback to mp4 (widely supported)
		return "mp4";
	}

	private static String normalizeMimeType(String mime) {
		if (mime == null) {
			return "";
		}
		int parameters = mime.indexOf(';');
		String normalized = parameters >= 0 ? mime.substring(0, parameters) : mime;
		return normalized.trim().toLowerCase(Locale.ROOT);
	}

	private static boolean isDefaultMimeType(String mime) {
		return mime.isEmpty() || "text/plain".equals(mime) || "application/octet-stream".equals(mime);
	}

	private String mimeTypeForVideoExtension(String ext) {
		if (ext == null)
			return "video/mp4";
		switch (ext) {
		case "webm":
			return "video/webm";
		case "gif":
			return "image/gif";
		case "mp4":
		default:
			return "video/mp4";
		}
	}

	private String mimeTypeFromFileExtension(File file) {
		String fileName = file.getName();
		int lastDot = fileName.lastIndexOf('.');
		if (lastDot == -1 || lastDot == fileName.length() - 1) {
			return null; // No extension
		}
		String ext = fileName.substring(lastDot + 1).toLowerCase();
		
		// Common MIME types
		switch (ext) {
		// Images
		case "png":
			return "image/png";
		case "jpg":
		case "jpeg":
			return "image/jpeg";
		case "gif":
			return "image/gif";
		case "bmp":
			return "image/bmp";
		case "webp":
			return "image/webp";
		case "svg":
			return "image/svg+xml";
		case "ico":
			return "image/x-icon";
		
		// Videos
		case "mp4":
			return "video/mp4";
		case "webm":
			return "video/webm";
		case "avi":
			return "video/x-msvideo";
		case "mov":
			return "video/quicktime";
		case "mkv":
			return "video/x-matroska";
		
		// Audio
		case "mp3":
			return "audio/mpeg";
		case "wav":
			return "audio/wav";
		case "ogg":
			return "audio/ogg";
		case "flac":
			return "audio/flac";
		
		// Documents
		case "pdf":
			return "application/pdf";
		case "doc":
			return "application/msword";
		case "docx":
			return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
		case "xls":
			return "application/vnd.ms-excel";
		case "xlsx":
			return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
		case "ppt":
			return "application/vnd.ms-powerpoint";
		case "pptx":
			return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
		
		// Text
		case "txt":
			return "text/plain";
		case "html":
		case "htm":
			return "text/html";
		case "css":
			return "text/css";
		case "js":
			return "text/javascript";
		case "json":
			return "application/json";
		case "xml":
			return "application/xml";
		case "csv":
			return "text/csv";
		
		// Archives
		case "zip":
			return "application/zip";
		case "tar":
			return "application/x-tar";
		case "gz":
			return "application/gzip";
		case "rar":
			return "application/x-rar-compressed";
		case "7z":
			return "application/x-7z-compressed";
		
		// Fonts
		case "ttf":
			return "font/ttf";
		case "otf":
			return "font/otf";
		case "woff":
			return "font/woff";
		case "woff2":
			return "font/woff2";
		
		// 3D Models
		case "glb":
			return "model/gltf-binary";
		case "gltf":
			return "model/gltf+json";
		
		default:
			return null; // Unknown extension
		}
	}

	private String convertDataToString(Object data) {
		if (data == null) {
			return "";
		} else if (data instanceof String) {
			return (String) data;
		} else if (data instanceof byte[]) {
			return new String((byte[]) data, StandardCharsets.UTF_8);
		} else {
			return data.toString();
		}
	}

	/**
	 * Applies custom headers to the HTTP response.
	 * 
	 * Supports two formats:
	 * 1. Multiline string: "Header-Name: value\nOther-Header: value"
	 * 2. JSONObject: {"Header-Name": "value", "Other-Header": "value"}
	 * 
	 * Special handling for Location header with 3xx status codes for redirects.
	 */
	private void applyCustomHeaders(HttpExchange exchange, Object headersObj) {
		if (headersObj == null) {
			return;
		}

		if (headersObj instanceof String) {
			String headersStr = (String) headersObj;
			if (headersStr.isBlank()) {
				return;
			}
			// Parse multiline string format: "Header-Name: value\nOther-Header: value"
			String[] headerLines = headersStr.split("\n");
			for (String headerLine : headerLines) {
				String trimmed = headerLine.trim();
				if (trimmed.isEmpty()) {
					continue;
				}
				int colonIndex = trimmed.indexOf(':');
				if (colonIndex > 0) {
					String key = trimmed.substring(0, colonIndex).trim();
					String value = trimmed.substring(colonIndex + 1).trim();
					if (!key.isEmpty()) {
						exchange.getResponseHeaders().set(key, value);
					}
				}
			}
		} else if (headersObj instanceof org.json.JSONObject) {
			org.json.JSONObject headersJson = (org.json.JSONObject) headersObj;
			for (String key : headersJson.keySet()) {
				Object value = headersJson.get(key);
				if (value instanceof org.json.JSONArray) {
					// Multiple values for same header
					org.json.JSONArray values = (org.json.JSONArray) value;
					for (int i = 0; i < values.length(); i++) {
						if (i == 0) {
							exchange.getResponseHeaders().set(key, values.getString(i));
						} else {
							exchange.getResponseHeaders().add(key, values.getString(i));
						}
					}
				} else {
					exchange.getResponseHeaders().set(key, value.toString());
				}
			}
		} else if (headersObj instanceof java.util.Map) {
			@SuppressWarnings("unchecked")
			java.util.Map<String, Object> headersMap = (java.util.Map<String, Object>) headersObj;
			for (java.util.Map.Entry<String, Object> entry : headersMap.entrySet()) {
				String key = entry.getKey();
				Object value = entry.getValue();
				if (value instanceof java.util.List) {
					@SuppressWarnings("unchecked")
					java.util.List<String> values = (java.util.List<String>) value;
					for (int i = 0; i < values.size(); i++) {
						if (i == 0) {
							exchange.getResponseHeaders().set(key, values.get(i));
						} else {
							exchange.getResponseHeaders().add(key, values.get(i));
						}
					}
				} else {
					exchange.getResponseHeaders().set(key, value.toString());
				}
			}
		}
	}

	private interface ResponseContent extends AutoCloseable {
		// An encoded video's type is selected with its container, not independently
		// from the requested MIME string after encoding.
		default String mimeType() {
			return null;
		}

		long length() throws IOException;

		InputStream open(long offset) throws IOException;

		@Override
		default void close() throws IOException {
		}
	}

	private static final class ByteArrayContent implements ResponseContent {
		private final byte[] bytes;

		private ByteArrayContent(byte[] bytes) {
			this.bytes = bytes;
		}

		@Override
		public long length() {
			return bytes.length;
		}

		@Override
		public InputStream open(long offset) {
			return new ByteArrayInputStream(bytes, Math.toIntExact(offset), bytes.length - Math.toIntExact(offset));
		}
	}

	private static final class PathContent implements ResponseContent {
		private final Path path;
		private final boolean deleteOnClose;
		private final String mimeType;

		private PathContent(Path path, boolean deleteOnClose) {
			this(path, deleteOnClose, null);
		}

		private PathContent(Path path, boolean deleteOnClose, String mimeType) {
			this.path = path;
			this.deleteOnClose = deleteOnClose;
			this.mimeType = mimeType;
		}

		@Override
		public String mimeType() {
			return mimeType;
		}

		@Override
		public long length() throws IOException {
			return Files.size(path);
		}

		@Override
		public InputStream open(long offset) throws IOException {
			FileChannel channel = FileChannel.open(path, StandardOpenOption.READ);
			try {
				channel.position(offset);
				return Channels.newInputStream(channel);
			} catch (RuntimeException | IOException e) {
				channel.close();
				throw e;
			}
		}

		@Override
		public void close() {
			if (deleteOnClose) {
				try {
					Files.deleteIfExists(path);
				} catch (IOException ignored) {
					path.toFile().deleteOnExit();
				}
			}
		}
	}

	private static final class ByteRange {
		private final long start;
		private final long end;

		private ByteRange(long start, long end) {
			this.start = start;
			this.end = end;
		}

		private long length() {
			return end - start + 1;
		}
	}

	private void setError(String errorMessage) {
		getAttribute("responseSent").setValue(false);
		getAttribute("error").setValue(errorMessage);
	}
}
