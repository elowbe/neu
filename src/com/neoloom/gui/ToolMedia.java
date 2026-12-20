package com.neoloom.gui;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Consumer;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

import com.jinteractive.gui.neo.chat.ChatMedia;
import com.jinteractive.gui.neo.chat.ChatMedia.Kind;
import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;
import com.loom.Audio;
import com.neoloom.main.Neu;

import jiconfont.icons.font_awesome.FontAwesome;

/** A local tool output. Only visible rows start thumbnail work, never on the paint thread. */
final class ToolMedia {
	final Kind kind;
	final String name;
	private final Object source;
	private boolean requested;
	volatile BufferedImage thumbnail;
	volatile String status = "Loading preview…";

	private ToolMedia(Kind kind, String name, Object source) {
		this.kind = kind;
		this.name = name;
		this.source = source;
	}

	static ToolMedia from(Object value, Path folder) {
		if (value instanceof BufferedImage image)
			return new ToolMedia(Kind.IMAGE, image.getWidth() + " × " + image.getHeight(), image);
		if (value instanceof Video video)
			return new ToolMedia(Kind.VIDEO, video.getWidth() + " × " + video.getHeight(), video);
		if (value instanceof Audio audio)
			return new ToolMedia(Kind.AUDIO, audio.getExtension().toUpperCase(Locale.ROOT), audio);
		if (!(value instanceof String || value instanceof File || value instanceof Path)) return null;
		String text = value.toString().strip();
		if (ChatMedia.isDataUrl(text)) {
			Kind kind = ChatMedia.kindOf(text);
			return kind == Kind.FILE ? null : new ToolMedia(kind, ChatMedia.displayName(text), text);
		}
		if (text.length() > 4096 || text.contains("\n") || ChatMedia.isUrl(text)) return null;
		String ext = ChatMedia.extension(text);
		if (ext == null) return null;
		Kind kind = ChatMedia.IMAGE_EXTENSIONS.contains(ext) ? Kind.IMAGE
				: ChatMedia.VIDEO_EXTENSIONS.contains(ext) ? Kind.VIDEO
				: Audio.isAudioExtension(ext) || ChatMedia.AUDIO_EXTENSIONS.contains(ext) ? Kind.AUDIO : null;
		if (kind == null) return null;
		File file = ChatMedia.toLocalFile(text);
		if (file == null) return null;
		if (!file.isAbsolute() && folder != null) file = new File(folder.toFile(), file.getPath());
		return new ToolMedia(kind, file.getName(), file);
	}

	FontAwesome icon() {
		return switch (kind) {
		case AUDIO -> FontAwesome.MUSIC;
		case VIDEO -> FontAwesome.PLAY;
		default -> FontAwesome.PICTURE_O;
		};
	}

	private Object localSource() throws IOException {
		// Strings here are inline content blocks only. Never fetch URLs from generated text.
		Object local = source instanceof String data ? ChatMedia.materialize(data) : source;
		if (local instanceof File file && !file.isFile()) throw new IOException("File unavailable");
		return local;
	}

	void requestThumbnail() {
		if (requested) return;
		requested = true;
		ChatMedia.runAsync(() -> {
			try {
				Object local = localSource();
				Object input = local;
				if (local instanceof File file && kind == Kind.AUDIO && file.length() <= DynamicPreview.MAX_FILE_BYTES)
					input = Audio.loadFromFile(file.getPath());
				BufferedImage thumb = DynamicPreview.thumbnail(input, 240, 0);
				if (thumb == null && local instanceof File file && file.isFile() && kind != Kind.AUDIO)
					thumb = DynamicPreview.videoFrame(file.toPath(), 0, 240);
				String detail = local instanceof File file ? ChatMedia.humanSize(file.length()) : "";
				if (input instanceof Audio audio) detail = duration(audio.getDuration());
				if (input instanceof Video video) detail = duration(video.getDuration());
				thumbnail = thumb;
				status = thumb == null ? "Open to view" : detail;
			} catch (Exception e) {
				status = source instanceof File file && !file.isFile() ? "File unavailable" : "Preview unavailable";
			}
		});
	}

	private static String duration(double seconds) {
		int s = (int) Math.round(seconds);
		return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
	}

	/** Load the original for zoom/playback, independently of the small row thumbnail. */
	Object loadOriginal() throws IOException {
		Object local = localSource();
		if (!(local instanceof File file)) return local;
		return switch (kind) {
		case AUDIO -> Audio.loadFromFile(file.getPath());
		case VIDEO -> Video.loadFromFile(file.getPath());
		default -> {
			BufferedImage image = ImageIO.read(file);
			yield image == null ? FFmpegUtil.getFirstFrame(file.getAbsolutePath()) : image;
		}
		};
	}

	void open(Neu neu, Consumer<String> feedback) {
		ChatMedia.runAsync(() -> {
			try {
				Object value = loadOriginal();
				SwingUtilities.invokeLater(() -> {
					if (value instanceof BufferedImage image) neu.showSingleImage(image);
					else if (value instanceof Audio audio) neu.showSingleAudio(audio);
					else if (value instanceof Video video) neu.showSingleVideo(video);
					else feedback.accept("Cannot decode " + name);
				});
			} catch (Exception e) {
				feedback.accept("Could not open " + name);
			}
		});
	}
}
