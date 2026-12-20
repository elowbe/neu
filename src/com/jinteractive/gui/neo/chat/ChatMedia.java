package com.jinteractive.gui.neo.chat;

import java.awt.AlphaComposite;
import java.awt.Desktop;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;

/**
 * Shared media helpers for the chat display: kind detection, an asynchronous image cache
 * (local files, URLs and data URLs, with animated GIF support), temp-file materialisation
 * for players, and opening links or files with the OS.
 */
public final class ChatMedia {
	public enum Kind {
		IMAGE, VIDEO, AUDIO, FILE, FOLDER
	}

	public static final Set<String> IMAGE_EXTENSIONS = new HashSet<>(
			Arrays.asList("png", "jpg", "jpeg", "gif", "webp", "bmp", "tif", "tiff", "heic", "avif"));
	public static final Set<String> VIDEO_EXTENSIONS = new HashSet<>(Arrays.asList("mp4", "webm", "mov", "mkv",
			"avi", "m4v", "wmv", "flv", "mpeg", "mpg", "3gp", "ts", "m4s"));
	public static final Set<String> AUDIO_EXTENSIONS = new HashSet<>(
			Arrays.asList("mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "aiff", "aif", "wma"));

	private static final int MAX_DISPLAY_DIMENSION = 2048;
	private static final int MAX_CACHE_ENTRIES = 96;
	private static final int MAX_GIF_FRAMES = 400;

	private static final ExecutorService LOADER = Executors.newFixedThreadPool(3, runnable -> {
		Thread thread = new Thread(runnable, "ChatMediaLoader");
		thread.setDaemon(true);
		return thread;
	});

	private static final Map<String, ImageEntry> IMAGES = new LinkedHashMap<String, ImageEntry>(64, 0.75f, true) {
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, ImageEntry> eldest) {
			return size() > MAX_CACHE_ENTRIES;
		}
	};

	private static final Map<String, File> MATERIALIZED = new LinkedHashMap<>();

	private ChatMedia() {
	}

	/** Decoded image (or GIF animation) plus load state. Fields are written once by the loader. */
	public static final class ImageEntry {
		public final String source;
		public volatile BufferedImage image;
		public volatile int naturalWidth;
		public volatile int naturalHeight;
		public volatile boolean loading = true;
		public volatile String error;
		volatile BufferedImage[] frames;
		volatile int[] delays;
		volatile int totalDelay;

		ImageEntry(String source) {
			this.source = source;
		}

		public boolean isReady() {
			return image != null;
		}

		public boolean isAnimated() {
			BufferedImage[] f = frames;
			return f != null && f.length > 1 && totalDelay > 0;
		}

		/** Frame to show at {@code millis} on a looping timeline. */
		public BufferedImage frameAt(long millis) {
			BufferedImage[] f = frames;
			int[] d = delays;
			if (f == null || d == null || f.length <= 1 || totalDelay <= 0) {
				return image;
			}
			long t = Math.floorMod(millis, (long) totalDelay);
			for (int i = 0; i < f.length; i++) {
				t -= d[i];
				if (t < 0) {
					return f[i];
				}
			}
			return f[f.length - 1];
		}
	}

	// ------------------------------------------------------------------ classification

	public static boolean isUrl(String value) {
		if (value == null) {
			return false;
		}
		String lower = value.trim().toLowerCase(Locale.ROOT);
		return lower.startsWith("http://") || lower.startsWith("https://");
	}

	public static boolean isDataUrl(String value) {
		return value != null && value.regionMatches(true, 0, "data:", 0, 5);
	}

	public static boolean isFileUrl(String value) {
		return value != null && value.regionMatches(true, 0, "file:", 0, 5);
	}

	public static String extension(String source) {
		if (source == null) {
			return null;
		}
		if (isDataUrl(source)) {
			String mime = dataUrlMime(source);
			if (mime == null) {
				return null;
			}
			int slash = mime.indexOf('/');
			String subtype = slash >= 0 ? mime.substring(slash + 1) : mime;
			if (subtype.equals("jpeg")) {
				return "jpg";
			}
			if (subtype.equals("mpeg") && mime.startsWith("audio")) {
				return "mp3";
			}
			if (subtype.equals("quicktime")) {
				return "mov";
			}
			if (subtype.startsWith("x-")) {
				subtype = subtype.substring(2);
			}
			return subtype;
		}
		String path = source.trim();
		try {
			if (isUrl(path) || isFileUrl(path)) {
				path = URI.create(path.replace(" ", "%20")).getPath();
			}
		} catch (Exception ignored) {
		}
		if (path == null) {
			return null;
		}
		int query = path.indexOf('?');
		if (query >= 0) {
			path = path.substring(0, query);
		}
		int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
		int dot = path.lastIndexOf('.');
		if (dot <= slash || dot >= path.length() - 1) {
			return null;
		}
		return path.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	public static Kind kindOf(String source) {
		if (source == null) {
			return Kind.FILE;
		}
		if (isDataUrl(source)) {
			String mime = dataUrlMime(source);
			if (mime != null) {
				if (mime.startsWith("image/")) {
					return Kind.IMAGE;
				}
				if (mime.startsWith("video/")) {
					return Kind.VIDEO;
				}
				if (mime.startsWith("audio/")) {
					return Kind.AUDIO;
				}
			}
			return Kind.FILE;
		}
		File local = toLocalFile(source);
		if (local != null && local.isDirectory()) {
			return Kind.FOLDER;
		}
		String ext = extension(source);
		if (ext == null) {
			return Kind.FILE;
		}
		if (IMAGE_EXTENSIONS.contains(ext)) {
			return Kind.IMAGE;
		}
		if (VIDEO_EXTENSIONS.contains(ext)) {
			return Kind.VIDEO;
		}
		if (AUDIO_EXTENSIONS.contains(ext)) {
			return Kind.AUDIO;
		}
		return Kind.FILE;
	}

	public static String mimeOf(String source) {
		if (isDataUrl(source)) {
			return dataUrlMime(source);
		}
		String ext = extension(source);
		if (ext == null) {
			return "application/octet-stream";
		}
		switch (ext) {
		case "jpg":
		case "jpeg":
			return "image/jpeg";
		case "svg":
			return "image/svg+xml";
		case "mov":
			return "video/quicktime";
		case "mp3":
			return "audio/mpeg";
		case "txt":
		case "md":
		case "log":
		case "csv":
			return "text/plain";
		case "json":
			return "application/json";
		case "pdf":
			return "application/pdf";
		default:
			break;
		}
		Kind kind = kindOf(source);
		switch (kind) {
		case IMAGE:
			return "image/" + ext;
		case VIDEO:
			return "video/" + ext;
		case AUDIO:
			return "audio/" + ext;
		default:
			return "application/octet-stream";
		}
	}

	static String dataUrlMime(String dataUrl) {
		int comma = dataUrl.indexOf(',');
		if (comma < 0) {
			return null;
		}
		String header = dataUrl.substring(5, comma);
		int semi = header.indexOf(';');
		String mime = semi >= 0 ? header.substring(0, semi) : header;
		return mime.isEmpty() ? null : mime.toLowerCase(Locale.ROOT);
	}

	static byte[] decodeDataUrl(String dataUrl) {
		int comma = dataUrl.indexOf(',');
		if (comma < 0) {
			throw new IllegalArgumentException("Malformed data URL");
		}
		String header = dataUrl.substring(0, comma);
		String payload = dataUrl.substring(comma + 1);
		if (header.contains(";base64")) {
			return Base64.getMimeDecoder().decode(payload);
		}
		return URLDecoder.decode(payload, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
	}

	/** Local file for a path or file: URL, or {@code null} for anything else. */
	public static File toLocalFile(String source) {
		if (source == null || source.isBlank() || isUrl(source) || isDataUrl(source)) {
			return null;
		}
		try {
			if (isFileUrl(source)) {
				return new File(URI.create(source.replace(" ", "%20")));
			}
			String path = source.trim();
			if (path.startsWith("~/") || path.equals("~")) {
				path = System.getProperty("user.home") + path.substring(1);
			}
			return new File(path);
		} catch (Exception e) {
			return null;
		}
	}

	public static String displayName(String source) {
		if (source == null) {
			return "file";
		}
		if (isDataUrl(source)) {
			String ext = extension(source);
			Kind kind = kindOf(source);
			String base = kind == Kind.IMAGE ? "image" : kind == Kind.VIDEO ? "video" : kind == Kind.AUDIO ? "audio" : "file";
			return ext == null ? base : base + "." + ext;
		}
		String path = source;
		try {
			if (isUrl(source) || isFileUrl(source)) {
				path = URI.create(source.replace(" ", "%20")).getPath();
				path = URLDecoder.decode(path == null ? source : path, StandardCharsets.UTF_8);
			}
		} catch (Exception ignored) {
		}
		String trimmed = path.replaceAll("[/\\\\]+$", "");
		int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
		String name = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
		return name.isEmpty() ? source : name;
	}

	public static String humanSize(long bytes) {
		if (bytes < 0) {
			return "";
		}
		if (bytes < 1024) {
			return bytes + " B";
		}
		String[] units = { "KB", "MB", "GB", "TB" };
		double value = bytes;
		int unit = -1;
		while (value >= 1024 && unit < units.length - 1) {
			value /= 1024;
			unit++;
		}
		return (value >= 100 ? String.format(Locale.ROOT, "%.0f", value) : String.format(Locale.ROOT, "%.1f", value))
				+ " " + units[unit];
	}

	// ------------------------------------------------------------------ image cache

	/** Returns the cache entry for {@code source}, scheduling a load the first time it is seen. */
	public static ImageEntry image(String source) {
		if (source == null || source.isBlank()) {
			return null;
		}
		ImageEntry entry;
		boolean created = false;
		synchronized (IMAGES) {
			entry = IMAGES.get(source);
			if (entry == null) {
				entry = new ImageEntry(source);
				IMAGES.put(source, entry);
				created = true;
			}
		}
		if (created) {
			final ImageEntry target = entry;
			LOADER.submit(() -> load(target));
		}
		return entry;
	}

	/** Cached entry without triggering a load. */
	public static ImageEntry peek(String source) {
		synchronized (IMAGES) {
			return source == null ? null : IMAGES.get(source);
		}
	}

	public static void evict(String source) {
		synchronized (IMAGES) {
			IMAGES.remove(source);
		}
	}

	public static void clearCache() {
		synchronized (IMAGES) {
			IMAGES.clear();
		}
	}

	public static int cacheSize() {
		synchronized (IMAGES) {
			return IMAGES.size();
		}
	}

	private static void load(ImageEntry entry) {
		try {
			byte[] bytes = readBytes(entry.source, 64L * 1024 * 1024);
			String ext = extension(entry.source);
			if ("gif".equals(ext) || isGif(bytes)) {
				if (decodeGif(entry, bytes)) {
					return;
				}
			}
			BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes));
			if (decoded == null) {
				decoded = decodeWithFfmpeg(entry.source);
			}
			if (decoded == null) {
				entry.error = "Unsupported image format";
				return;
			}
			entry.naturalWidth = decoded.getWidth();
			entry.naturalHeight = decoded.getHeight();
			entry.image = fitForDisplay(decoded, MAX_DISPLAY_DIMENSION);
		} catch (Throwable t) {
			entry.error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
		} finally {
			entry.loading = false;
		}
	}

	private static boolean isGif(byte[] bytes) {
		return bytes.length > 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F';
	}

	static byte[] readBytes(String source, long limit) throws IOException {
		if (isDataUrl(source)) {
			return decodeDataUrl(source);
		}
		if (isUrl(source)) {
			URLConnection connection = new URL(source).openConnection();
			connection.setConnectTimeout(10000);
			connection.setReadTimeout(20000);
			connection.setRequestProperty("User-Agent", "Mozilla/5.0 (JInteractive Chat)");
			if (connection instanceof HttpURLConnection) {
				((HttpURLConnection) connection).setInstanceFollowRedirects(true);
			}
			try (InputStream in = connection.getInputStream()) {
				byte[] data = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, limit));
				return data;
			}
		}
		File file = toLocalFile(source);
		if (file == null || !file.isFile()) {
			throw new IOException("File not found");
		}
		if (file.length() > limit) {
			throw new IOException("File too large to preview");
		}
		return Files.readAllBytes(file.toPath());
	}

	private static BufferedImage decodeWithFfmpeg(String source) {
		try {
			File file = materialize(source);
			if (file == null) {
				return null;
			}
			try (org.bytedeco.javacv.FFmpegFrameGrabber grabber = new org.bytedeco.javacv.FFmpegFrameGrabber(file)) {
				grabber.start();
				org.bytedeco.javacv.Frame frame = grabber.grabImage();
				if (frame == null) {
					return null;
				}
				try (org.bytedeco.javacv.Java2DFrameConverter converter = new org.bytedeco.javacv.Java2DFrameConverter()) {
					BufferedImage converted = converter.convert(frame);
					return converted == null ? null : copy(converted);
				}
			}
		} catch (Throwable t) {
			return null;
		}
	}

	private static BufferedImage copy(BufferedImage source) {
		BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = copy.createGraphics();
		g.drawImage(source, 0, 0, null);
		g.dispose();
		return copy;
	}

	private static boolean decodeGif(ImageEntry entry, byte[] bytes) {
		try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
			Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
			if (!readers.hasNext()) {
				return false;
			}
			ImageReader reader = readers.next();
			try {
				reader.setInput(stream, false);
				int count = Math.min(MAX_GIF_FRAMES, reader.getNumImages(true));
				if (count <= 0) {
					return false;
				}
				int width = 0;
				int height = 0;
				IIOMetadata streamMetadata = reader.getStreamMetadata();
				if (streamMetadata != null) {
					IIOMetadataNode root = (IIOMetadataNode) streamMetadata.getAsTree("javax_imageio_gif_stream_1.0");
					IIOMetadataNode descriptor = child(root, "LogicalScreenDescriptor");
					if (descriptor != null) {
						width = parseInt(descriptor.getAttribute("logicalScreenWidth"));
						height = parseInt(descriptor.getAttribute("logicalScreenHeight"));
					}
				}
				BufferedImage first = reader.read(0);
				if (width <= 0 || height <= 0) {
					width = first.getWidth();
					height = first.getHeight();
				}
				float scale = Math.min(1f, (float) Math.min(1024, MAX_DISPLAY_DIMENSION) / Math.max(width, height));
				int outW = Math.max(1, Math.round(width * scale));
				int outH = Math.max(1, Math.round(height * scale));
				BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
				List<BufferedImage> frames = new ArrayList<>();
				List<Integer> delays = new ArrayList<>();
				for (int i = 0; i < count; i++) {
					BufferedImage frame = i == 0 ? first : reader.read(i);
					IIOMetadataNode root = (IIOMetadataNode) reader.getImageMetadata(i)
							.getAsTree("javax_imageio_gif_image_1.0");
					IIOMetadataNode descriptor = child(root, "ImageDescriptor");
					IIOMetadataNode control = child(root, "GraphicControlExtension");
					int left = descriptor != null ? parseInt(descriptor.getAttribute("imageLeftPosition")) : 0;
					int top = descriptor != null ? parseInt(descriptor.getAttribute("imageTopPosition")) : 0;
					int delay = control != null ? parseInt(control.getAttribute("delayTime")) * 10 : 100;
					String disposal = control != null ? control.getAttribute("disposalMethod") : "none";
					BufferedImage previous = "restoreToPrevious".equals(disposal) ? copy(canvas) : null;
					Graphics2D g = canvas.createGraphics();
					g.drawImage(frame, left, top, null);
					g.dispose();
					frames.add(scaled(canvas, outW, outH));
					delays.add(delay <= 10 ? 100 : delay);
					if ("restoreToBackgroundColor".equals(disposal)) {
						Graphics2D clear = canvas.createGraphics();
						clear.setComposite(AlphaComposite.Clear);
						clear.fillRect(left, top, frame.getWidth(), frame.getHeight());
						clear.dispose();
					} else if (previous != null) {
						canvas = previous;
					}
				}
				int[] delayArray = new int[delays.size()];
				int total = 0;
				for (int i = 0; i < delayArray.length; i++) {
					delayArray[i] = delays.get(i);
					total += delayArray[i];
				}
				entry.naturalWidth = width;
				entry.naturalHeight = height;
				entry.frames = frames.toArray(new BufferedImage[0]);
				entry.delays = delayArray;
				entry.totalDelay = total;
				entry.image = frames.get(0);
				return true;
			} finally {
				reader.dispose();
			}
		} catch (Throwable t) {
			return false;
		}
	}

	private static IIOMetadataNode child(IIOMetadataNode root, String name) {
		if (root == null) {
			return null;
		}
		for (int i = 0; i < root.getLength(); i++) {
			if (root.item(i).getNodeName().equalsIgnoreCase(name)) {
				return (IIOMetadataNode) root.item(i);
			}
		}
		return null;
	}

	private static int parseInt(String value) {
		try {
			return Integer.parseInt(value);
		} catch (Exception e) {
			return 0;
		}
	}

	public static BufferedImage fitForDisplay(BufferedImage image, int maxDimension) {
		int w = image.getWidth();
		int h = image.getHeight();
		float scale = Math.min(1f, (float) maxDimension / Math.max(w, h));
		if (scale >= 1f && image.getType() == BufferedImage.TYPE_INT_ARGB) {
			return image;
		}
		return scaled(image, Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
	}

	/** Multi-step bilinear downscale for good quality thumbnails. */
	public static BufferedImage scaled(BufferedImage source, int width, int height) {
		BufferedImage current = source;
		int w = source.getWidth();
		int h = source.getHeight();
		do {
			w = Math.max(width, w / 2);
			h = Math.max(height, h / 2);
			if (w < width || h < height) {
				w = width;
				h = height;
			}
			BufferedImage next = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = next.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			g.drawImage(current, 0, 0, w, h, null);
			g.dispose();
			current = next;
		} while (w != width || h != height);
		return current;
	}

	// ------------------------------------------------------------------ files

	/**
	 * Returns a local file for any source, downloading URLs and decoding data URLs into
	 * temporary files (cached per source).
	 */
	public static File materialize(String source) throws IOException {
		File local = toLocalFile(source);
		if (local != null) {
			return local.exists() ? local : null;
		}
		synchronized (MATERIALIZED) {
			File cached = MATERIALIZED.get(cacheKey(source));
			if (cached != null && cached.isFile()) {
				return cached;
			}
		}
		String ext = extension(source);
		File temp = File.createTempFile("chat_media_", ext == null ? ".bin" : "." + ext, attachmentDirectory());
		temp.deleteOnExit();
		if (isDataUrl(source)) {
			Files.write(temp.toPath(), decodeDataUrl(source));
		} else {
			URLConnection connection = new URL(source).openConnection();
			connection.setConnectTimeout(10000);
			connection.setReadTimeout(60000);
			connection.setRequestProperty("User-Agent", "Mozilla/5.0 (JInteractive Chat)");
			try (InputStream in = connection.getInputStream()) {
				Files.copy(in, temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
			}
		}
		synchronized (MATERIALIZED) {
			MATERIALIZED.put(cacheKey(source), temp);
		}
		return temp;
	}

	private static String cacheKey(String source) {
		if (source.length() < 512) {
			return source;
		}
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest(source.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder("sha:");
			for (int i = 0; i < 12; i++) {
				sb.append(String.format("%02x", hash[i]));
			}
			return sb.toString();
		} catch (Exception e) {
			return Integer.toHexString(source.hashCode()) + ":" + source.length();
		}
	}

	/** Directory for pasted images and decoded attachments. */
	public static File attachmentDirectory() {
		File dir = new File(System.getProperty("java.io.tmpdir"), "jinteractive-chat");
		if (!dir.isDirectory()) {
			dir.mkdirs();
		}
		return dir;
	}

	/** Saves a pasted image as a PNG attachment file. */
	public static File savePastedImage(BufferedImage image) throws IOException {
		File file = File.createTempFile("pasted_", ".png", attachmentDirectory());
		ImageIO.write(image, "png", file);
		return file;
	}

	/** Opens a URL in the browser or a file with its default application (off the UI thread). */
	public static void open(String target) {
		if (target == null || target.isBlank()) {
			return;
		}
		LOADER.submit(() -> {
			try {
				if (!Desktop.isDesktopSupported()) {
					return;
				}
				Desktop desktop = Desktop.getDesktop();
				String trimmed = target.trim();
				if (isUrl(trimmed) || trimmed.regionMatches(true, 0, "mailto:", 0, 7)) {
					desktop.browse(new URI(trimmed.replace(" ", "%20")));
					return;
				}
				File file = isDataUrl(trimmed) ? materialize(trimmed) : toLocalFile(trimmed);
				if (file != null && file.exists()) {
					desktop.open(file);
				} else if (trimmed.contains("://")) {
					desktop.browse(new URI(trimmed.replace(" ", "%20")));
				}
			} catch (Exception e) {
				System.err.println("ChatMedia: could not open " + abbreviate(target) + ": " + e.getMessage());
			}
		});
	}

	/** Shows a file in Finder/Explorer when supported, otherwise opens its folder. */
	public static void reveal(String target) {
		LOADER.submit(() -> {
			try {
				File file = materialize(target);
				if (file == null) {
					return;
				}
				Desktop desktop = Desktop.getDesktop();
				if (desktop.isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
					desktop.browseFileDirectory(file);
				} else if (file.getParentFile() != null) {
					desktop.open(file.getParentFile());
				}
			} catch (Exception e) {
				System.err.println("ChatMedia: could not reveal " + abbreviate(target) + ": " + e.getMessage());
			}
		});
	}

	public static String abbreviate(String value) {
		if (value == null) {
			return "";
		}
		return value.length() > 120 ? value.substring(0, 117) + "..." : value;
	}

	/** Runs work on the shared media pool. */
	public static void runAsync(Runnable runnable) {
		LOADER.submit(runnable);
	}
}
