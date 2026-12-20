package com.neoloom.gui;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.gui.neo.NeoVideoPlayer;
import com.jinteractive.gui.Settings;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.InputModule;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.Video;
import com.loom.Audio;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;

/**
 * A Neu-rendered alert surface for text, images, and videos.
 * <p>
 * The window chrome and content layout are drawn here rather than composed from
 * the legacy dialog controls. Video decoding is delegated to the existing media
 * renderer, which is positioned inside this display like an embedded view.
 */
public final class AlertDisplay extends Display implements KeyListener {
	private enum ContentType {
		TEXT("Text output"), IMAGE("Image output"), VIDEO("Video output"), AUDIO("Audio output");

		private final String label;

		ContentType(String label) {
			this.label = label;
		}
	}

	public static final int WIDTH = 760;
	public static final int HEIGHT = 760;

	private static final int HEADER_HEIGHT = NeuUI.HEADER_HEIGHT;
	private static final int FOOTER_HEIGHT = NeuUI.FOOTER_HEIGHT;
	private static final int PADDING = 24;
	private static final int CONTENT_TOP = HEADER_HEIGHT + PADDING;
	private static final int CONTENT_BOTTOM = HEIGHT - FOOTER_HEIGHT - 22;
	private static final int CONTENT_PADDING = 20;
	private static final int BUTTON_HEIGHT = 32;

	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;

	private static final javax.swing.Icon ALERT_ICON;

	static {
		jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
		ALERT_ICON = jiconfont.swing.IconFontSwing.buildIcon(jiconfont.icons.font_awesome.FontAwesome.BELL_O, 16,
				NeuUI.accent());
	}

	private final NeuUI.Motion motion = new NeuUI.Motion();

	private static final double MIN_IMAGE_ZOOM = 0.25;
	private static final double MAX_IMAGE_PIXEL_SCALE = 32.0;
	private static final double WHEEL_ZOOM_STEP = 1.15;
	private static final float TRACKPAD_PAN_SPEED = 80f;
	private static final int IMAGE_PAN_MARGIN = 48;
	private static final long DOUBLE_CLICK_NANOS = 350_000_000L;
	private static final long TRACKPAD_GESTURE_TIMEOUT_NANOS = 250_000_000L;
	private static final double PRECISE_SCROLL_EPSILON = .0001d;

	private final Neu owner;
	private final ContentType contentType;
	private final String text;
	private final BufferedImage image;
	private final Video video;
	private final Rectangle closeIconBounds = new Rectangle();
	private final Rectangle contentBounds = new Rectangle();
	private final Rectangle actionBounds = new Rectangle();
	private final Rectangle closeBounds = new Rectangle();
	private final Rectangle playBounds = new Rectangle();
	private final Rectangle waveBounds = new Rectangle();

	private Audio audio;
	/** Peak level per bar, once the sound has been decoded; null until then. */
	private volatile float[] waveform;
	private volatile double audioDuration;
	/** Where playback resumes from, in seconds. */
	private volatile double audioPausedAt;
	private boolean audioStarted;

	private NeoVideoPlayer videoPlayer;
	private NeoFileExplorerDisplay fileExplorer;
	private File temporaryVideoFile;
	private boolean showing;
	private int textScrollOffset;
	private int maximumTextScroll;
	private volatile String statusMessage = "";
	private volatile boolean statusIsError;

	// Image view state. Zoom is relative to the fitted size; pan is the offset of
	// the image center from the content center, in alert-local pixels.
	private volatile double imageZoom = 1.0;
	private volatile double imagePanX;
	private volatile double imagePanY;
	private volatile boolean imageDragging;
	private double dragStartMouseX;
	private double dragStartMouseY;
	private double dragStartPanX;
	private double dragStartPanY;
	private long lastImageClickNanos;
	private long trackpadGestureDeadlineNanos;
	private InputModule imageInput;

	public AlertDisplay(Neu owner, String text) {
		this(owner, ContentType.TEXT, text == null ? "" : text, null, null);
	}

	public AlertDisplay(Neu owner, BufferedImage image) {
		this(owner, ContentType.IMAGE, null, requireImage(image), null);
	}

	public AlertDisplay(Neu owner, Video video) {
		this(owner, ContentType.VIDEO, null, null, requireVideo(video));
		prepareVideoPlayer();
	}

	public AlertDisplay(Neu owner, Audio audio) {
		this(owner, ContentType.AUDIO, null, null, null);
		if (audio == null) {
			throw new IllegalArgumentException("Alert audio cannot be null");
		}
		this.audio = audio;
		// Decoding can take a moment (MP3 and OGG go through FFmpeg), so it happens off the UI thread.
		Thread loader = new Thread(() -> {
			try {
				audioDuration = audio.getDuration();
				waveform = audio.waveform(160);
				startAudioOnce();
			} catch (IOException error) {
				showStatus("Could not read audio: " + conciseMessage(error), true);
			}
		}, "neu-alert-audio");
		loader.setDaemon(true);
		loader.start();
	}

	private AlertDisplay(Neu owner, ContentType contentType, String text, BufferedImage image, Video video) {
		super(owner, owner.getCamera(4), new Box(0, 0, WIDTH, HEIGHT));
		this.owner = owner;
		this.contentType = contentType;
		this.text = text;
		this.image = image;
		this.video = video;
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 2;
		owner.addKeyListener(this);
		if (contentType == ContentType.IMAGE) {
			installImageInput();
		}
	}

	private static BufferedImage requireImage(BufferedImage image) {
		if (image == null) {
			throw new IllegalArgumentException("Alert image must be non-null");
		}
		return image;
	}

	private static Video requireVideo(Video video) {
		if (video == null) {
			throw new IllegalArgumentException("Alert video must be non-null");
		}
		return video;
	}

	private void prepareVideoPlayer() {
		try {
			String playbackPath = video.getSourcePath();
			if (!video.canStreamOriginal() || playbackPath == null || !new File(playbackPath).isFile()) {
				temporaryVideoFile = File.createTempFile("neu_alert_video_", ".mp4");
				video.saveToFile(temporaryVideoFile.getAbsolutePath());
				playbackPath = temporaryVideoFile.getAbsolutePath();
			}

			videoPlayer = new NeoVideoPlayer(getCamera(), playbackPath);
			videoPlayer.focusable = false;
			videoPlayer.movable = false;
			videoPlayer.visible = false;
			// Keep the shell and renderer at one elevation so a newer alert can cover
			// both parts of an older video alert as one surface.
			videoPlayer.elevation = elevation;
			videoPlayer.setLooping(true);
			videoPlayer.setAudioEnabled(true);
		} catch (IOException error) {
			statusMessage = "Could not prepare video: " + conciseMessage(error);
			statusIsError = true;
			deleteTemporaryVideo();
		}
	}

	public void show() {
		showing = true;
		enabled = true;
		motion.open();
		positionAtCenter();
		bringToFront();
		takeFocus();
		if (audio != null) {
			startAudioOnce();
		}
		if (videoPlayer != null) {
			layoutVideoPlayer();
			videoPlayer.visible = true;
			videoPlayer.enabled = true;
			videoPlayer.bringToFront();
			videoPlayer.play();
		}
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void paint(Graphics2D graphics) {
		if (showing) {
			positionAtCenter();
			layoutVideoPlayer();
		} else {
			bounds.position.x = -1_000_000;
			bounds.position.y = -1_000_000;
			if (videoPlayer != null) {
				videoPlayer.visible = false;
			}
		}
		super.paint(graphics);
	}

	private void positionAtCenter() {
		bounds.position.x = -WIDTH / 2f;
		bounds.position.y = -HEIGHT / 2f;
	}

	private void layoutVideoPlayer() {
		if (videoPlayer == null) {
			return;
		}
		if (fileExplorer != null && !fileExplorer.isDestroyed()) {
			videoPlayer.bounds.position.x = -1_000_000;
			videoPlayer.bounds.position.y = -1_000_000;
			return;
		}
		contentBounds.setBounds(PADDING, CONTENT_TOP, WIDTH - PADDING * 2, CONTENT_BOTTOM - CONTENT_TOP);
		int x = contentBounds.x + 10;
		int y = contentBounds.y + 10;
		int width = contentBounds.width - 20;
		int height = contentBounds.height - 20;
		videoPlayer.bounds.position.x = bounds.position.x + x;
		videoPlayer.bounds.position.y = bounds.position.y + y;
		videoPlayer.setWidth(width);
		videoPlayer.setHeight(height);
	}

	@Override
	public void draw(Graphics2D graphics) {
		float eased = motion.frame();
		if (motion.finished()) {
			finishClose();
			return;
		}
		if (videoPlayer != null) {
			// The player is its own display and can't ride the window transform
			videoPlayer.visible = !motion.isClosing() && motion.progress() > 0.85f;
		}
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			NeuUI.enterWindow(g, this, WIDTH, HEIGHT, eased);
			NeuUI.shell(g, WIDTH, HEIGHT);
			drawTitleBar(g);
			contentBounds.setBounds(PADDING, CONTENT_TOP, WIDTH - PADDING * 2, CONTENT_BOTTOM - CONTENT_TOP);
			drawContentCard(g);
			drawFooter(g);
		} finally {
			g.dispose();
		}
	}

	private void drawTitleBar(Graphics2D graphics) {
		NeuUI.header(graphics, WIDTH, HEADER_HEIGHT, "Alert", contentDescription(), ALERT_ICON, NeuUI.accent());
		NeuUI.placeClose(closeIconBounds, WIDTH, HEADER_HEIGHT);
		NeuUI.closeButton(graphics, closeIconBounds, hover("close", closeIconBounds));
	}

	private float hover(String key, Rectangle bounds) {
		return motion.hover(key, motion.interactive() && bounds.contains(localMouse()));
	}

	private String contentDescription() {
		return switch (contentType) {
		case TEXT -> contentType.label;
		case IMAGE -> contentType.label + "  •  " + image.getWidth() + " × " + image.getHeight() + "  •  "
				+ Math.round(fittedImageScale() * imageZoom * 100) + "%";
		case VIDEO -> contentType.label + "  •  " + video.getWidth() + " × " + video.getHeight() + "  •  "
				+ formatDuration(video.getDuration());
		case AUDIO -> contentType.label + "  •  " + audio.getExtension().toUpperCase(Locale.ROOT)
				+ (waveform == null ? "" : "  •  " + formatDuration(audioDuration));
		};
	}

	private void drawContentCard(Graphics2D graphics) {
		NeuUI.card(graphics, contentBounds);

		switch (contentType) {
		case TEXT -> drawTextContent(graphics);
		case IMAGE -> drawImageContent(graphics);
		case VIDEO -> drawVideoPlaceholder(graphics);
		case AUDIO -> drawAudioContent(graphics);
		}
	}

	/** The waveform with the played part lit, a play button and the time. Clicking the waveform seeks. */
	private void drawAudioContent(Graphics2D graphics) {
		float[] peaks = waveform;
		if (peaks == null) {
			if (!statusIsError) {
				NeuUI.spinner(graphics, (float) contentBounds.getCenterX(), contentBounds.y + contentBounds.height / 2f - 30,
						9);
			}
			graphics.setFont(NeuUI.bodyFont());
			graphics.setColor(statusIsError ? NeuUI.DANGER : MUTED);
			String message = statusIsError ? statusMessage : "Preparing audio…";
			FontMetrics metrics = graphics.getFontMetrics();
			graphics.drawString(message, contentBounds.x + (contentBounds.width - metrics.stringWidth(message)) / 2,
					contentBounds.y + contentBounds.height / 2);
			return;
		}
		int waveHeight = 220;
		waveBounds.setBounds(contentBounds.x + CONTENT_PADDING * 2, (int) contentBounds.getCenterY() - waveHeight / 2 - 30,
				contentBounds.width - CONTENT_PADDING * 4, waveHeight);
		double position = audioPosition();
		double played = audioDuration <= 0 ? 0 : Math.min(1, position / audioDuration);
		float barWidth = waveBounds.width / (float) peaks.length;
		for (int i = 0; i < peaks.length; i++) {
			int height = Math.max(3, Math.round(peaks[i] * waveBounds.height));
			graphics.setColor((i + 0.5) / peaks.length <= played ? NeuUI.accent() : NeuUI.DIM);
			graphics.fillRoundRect(Math.round(waveBounds.x + i * barWidth), (int) waveBounds.getCenterY() - height / 2,
					Math.max(2, Math.round(barWidth) - 2), height, 3, 3);
		}
		playBounds.setBounds((int) contentBounds.getCenterX() - 55, waveBounds.y + waveBounds.height + 28, 110,
				BUTTON_HEIGHT);
		drawButton(graphics, playBounds, audio.isPlaying() ? "Pause" : "Play", true, true);
		graphics.setFont(NeuUI.smallFont());
		graphics.setColor(MUTED);
		String time = formatDuration(position) + " / " + formatDuration(audioDuration)
				+ (audio.isMidi() ? "  •  MIDI" : "");
		FontMetrics metrics = graphics.getFontMetrics();
		graphics.drawString(time, (int) contentBounds.getCenterX() - metrics.stringWidth(time) / 2,
				playBounds.y + playBounds.height + 26);
	}

	/** Starts playback when the alert is both shown and decoded, whichever comes last. */
	private synchronized void startAudioOnce() {
		if (audioStarted || !showing || waveform == null || motion.isClosing()) {
			return;
		}
		audioStarted = true;
		try {
			audio.play();
		} catch (IOException error) {
			showStatus("Could not play audio: " + conciseMessage(error), true);
		}
	}

	private double audioPosition() {
		if (audio.isPlaying()) {
			audioPausedAt = audio.getPosition();
		} else if (audio.getPosition() > 0 && audio.getPosition() >= audioDuration - 0.05) {
			audioPausedAt = 0; // it played to the end
		}
		return audioPausedAt;
	}

	private void toggleAudio() {
		try {
			if (audio.isPlaying()) {
				audioPausedAt = audio.getPosition();
				audio.stop();
			} else {
				double from = audioPausedAt;
				audio.play();
				audio.seek(from);
			}
		} catch (IOException error) {
			showStatus("Could not play audio: " + conciseMessage(error), true);
		}
	}

	private void seekAudio(double fraction) {
		audioPausedAt = Math.max(0, Math.min(1, fraction)) * audioDuration;
		if (audio.isPlaying()) {
			audio.seek(audioPausedAt);
		}
	}

	private void drawTextContent(Graphics2D graphics) {
		graphics.setFont(Neu.font_small.deriveFont(14f));
		FontMetrics metrics = graphics.getFontMetrics();
		int innerWidth = contentBounds.width - CONTENT_PADDING * 2;
		List<String> lines = wrapText(text, metrics, innerWidth - 12);
		int lineHeight = Math.max(20, metrics.getHeight() + 3);
		int visibleHeight = contentBounds.height - CONTENT_PADDING * 2;
		maximumTextScroll = Math.max(0, lines.size() * lineHeight - visibleHeight);
		textScrollOffset = Math.min(textScrollOffset, maximumTextScroll);

		Shape oldClip = graphics.getClip();
		graphics.clipRect(contentBounds.x + 1, contentBounds.y + 1, contentBounds.width - 2,
				contentBounds.height - 2);
		try {
			graphics.setColor(TEXT);
			int baseline = contentBounds.y + CONTENT_PADDING + metrics.getAscent() - textScrollOffset;
			for (String line : lines) {
				if (baseline >= contentBounds.y - lineHeight
						&& baseline <= contentBounds.y + contentBounds.height + lineHeight) {
					graphics.drawString(line, contentBounds.x + CONTENT_PADDING, baseline);
				}
				baseline += lineHeight;
			}
		} finally {
			graphics.setClip(oldClip);
		}

		if (maximumTextScroll > 0) {
			drawScrollbar(graphics, visibleHeight, lines.size() * lineHeight);
		}
	}

	private void drawScrollbar(Graphics2D graphics, int visibleHeight, int totalHeight) {
		int trackX = contentBounds.x + contentBounds.width - 10;
		int trackY = contentBounds.y + 10;
		int trackHeight = contentBounds.height - 20;
		int thumbHeight = Math.max(36, (int) Math.round(trackHeight * (visibleHeight / (double) totalHeight)));
		int travel = Math.max(0, trackHeight - thumbHeight);
		int thumbY = trackY + (maximumTextScroll == 0 ? 0
				: (int) Math.round(travel * (textScrollOffset / (double) maximumTextScroll)));
		NeuUI.scrollThumb(graphics, trackX, thumbY, thumbHeight);
	}

	private void drawImageContent(Graphics2D graphics) {
		double scale = fittedImageScale() * imageZoom;
		double drawWidth = Math.max(1, image.getWidth() * scale);
		double drawHeight = Math.max(1, image.getHeight() * scale);
		double drawX = contentBounds.getCenterX() + imagePanX - drawWidth / 2;
		double drawY = contentBounds.getCenterY() + imagePanY - drawHeight / 2;

		Shape oldClip = graphics.getClip();
		Object oldInterpolation = graphics.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
		graphics.clip(new RoundRectangle2D.Float(contentBounds.x + 1, contentBounds.y + 1,
				contentBounds.width - 2, contentBounds.height - 2, NeuUI.CARD_ARC, NeuUI.CARD_ARC));
		try {
			// Show exact pixels at every zoom level.
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
					RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
			graphics.drawImage(image, (int) Math.round(drawX), (int) Math.round(drawY),
					(int) Math.round(drawWidth), (int) Math.round(drawHeight), null);
		} finally {
			if (oldInterpolation != null) {
				graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, oldInterpolation);
			}
			graphics.setClip(oldClip);
		}
	}

	/** Scale that fits the image inside the content card without upscaling. */
	private double fittedImageScale() {
		int availableWidth = WIDTH - PADDING * 2 - CONTENT_PADDING * 2;
		int availableHeight = CONTENT_BOTTOM - CONTENT_TOP - CONTENT_PADDING * 2;
		double scale = Math.min(availableWidth / (double) image.getWidth(),
				availableHeight / (double) image.getHeight());
		return Math.min(1.0, scale);
	}

	private double maximumImageZoom() {
		return Math.max(1.0, MAX_IMAGE_PIXEL_SCALE / fittedImageScale());
	}

	/** Zooms by {@code factor} while keeping the image point under (localX, localY) fixed. */
	private void zoomImageAt(double factor, double localX, double localY) {
		if (!Double.isFinite(factor) || factor <= 0) {
			return;
		}
		double oldZoom = imageZoom;
		double newZoom = Math.max(MIN_IMAGE_ZOOM, Math.min(maximumImageZoom(), oldZoom * factor));
		double ratio = newZoom / oldZoom;
		double anchorX = localX - contentBounds.getCenterX();
		double anchorY = localY - contentBounds.getCenterY();
		imageZoom = newZoom;
		setImagePan(anchorX - (anchorX - imagePanX) * ratio, anchorY - (anchorY - imagePanY) * ratio);
	}

	/** Pans while keeping part of the image inside the content card. */
	private void setImagePan(double panX, double panY) {
		double scale = fittedImageScale() * imageZoom;
		double limitX = Math.max(0, (image.getWidth() * scale + contentBounds.width) / 2 - IMAGE_PAN_MARGIN);
		double limitY = Math.max(0, (image.getHeight() * scale + contentBounds.height) / 2 - IMAGE_PAN_MARGIN);
		imagePanX = Math.max(-limitX, Math.min(limitX, panX));
		imagePanY = Math.max(-limitY, Math.min(limitY, panY));
	}

	private void resetImageView() {
		imageZoom = 1.0;
		imagePanX = 0;
		imagePanY = 0;
	}

	private boolean isMouseOverImage() {
		if (contentType != ContentType.IMAGE || !showing || Display.getHovered() != this
				|| (fileExplorer != null && !fileExplorer.isDestroyed())) {
			return false;
		}
		return contentBounds.contains(localMouse());
	}

	/**
	 * Display#onScroll only reports whole wheel notches, which loses trackpad
	 * scrolling and pinch gestures. Listen to the raw input stream instead.
	 */
	private void installImageInput() {
		imageInput = new InputModule() {
			@Override
			public void onMouseDown(ButtonType button) {
				if (button == ButtonType.MIDDLE && isMouseOverImage()) {
					java.awt.Point mouse = localMouse();
					dragStartMouseX = mouse.x;
					dragStartMouseY = mouse.y;
					dragStartPanX = imagePanX;
					dragStartPanY = imagePanY;
					imageDragging = true;
				}
			}

			@Override
			public void onMouseUp(ButtonType button) {
				if (button == ButtonType.MIDDLE) {
					imageDragging = false;
				}
			}

			@Override
			public void onMouseDrag(ButtonType button) {
			}

			@Override
			public void onScroll(int amount, boolean horizontal, boolean control) {
				onScroll(amount, amount, horizontal, control);
			}

			@Override
			public void onScroll(int amount, double preciseAmount, boolean horizontal, boolean control) {
				boolean trackpad = isTrackpadScroll(amount, preciseAmount, horizontal);
				if (!isMouseOverImage()) {
					return;
				}
				java.awt.Point mouse = localMouse();
				if (trackpad && !control) {
					if (horizontal) {
						setImagePan(imagePanX + preciseAmount * TRACKPAD_PAN_SPEED, imagePanY);
					} else {
						setImagePan(imagePanX, imagePanY + preciseAmount * TRACKPAD_PAN_SPEED);
					}
				} else if (!horizontal) {
					zoomImageAt(Math.pow(WHEEL_ZOOM_STEP, preciseAmount), mouse.x, mouse.y);
				}
			}

			@Override
			public void onMagnify(double amount) {
				if (isMouseOverImage()) {
					java.awt.Point mouse = localMouse();
					zoomImageAt(Math.exp(amount), mouse.x, mouse.y);
				}
			}
		};
		SwingUtilities.invokeLater(() -> {
			if (!isDestroyed()) {
				owner.getInputController().addModule(imageInput);
			}
		});
	}

	/** Mirrors Camera's trackpad detection so the alert pans exactly when the canvas would. */
	private boolean isTrackpadScroll(int amount, double preciseAmount, boolean horizontal) {
		if (Settings.trackpadMode) {
			return true;
		}
		if (!Settings.isMac()) {
			return false;
		}
		long now = System.nanoTime();
		if (horizontal || Math.abs(preciseAmount - amount) > PRECISE_SCROLL_EPSILON) {
			trackpadGestureDeadlineNanos = now + TRACKPAD_GESTURE_TIMEOUT_NANOS;
		}
		return now <= trackpadGestureDeadlineNanos;
	}

	private void drawVideoPlaceholder(Graphics2D graphics) {
		if (videoPlayer != null) {
			return;
		}
		if (!statusIsError) {
			NeuUI.spinner(graphics, (float) contentBounds.getCenterX(), contentBounds.y + contentBounds.height / 2f - 30,
					9);
		}
		graphics.setFont(NeuUI.bodyFont());
		graphics.setColor(statusIsError ? NeuUI.DANGER : MUTED);
		String message = statusMessage.isBlank() ? "Preparing video…" : statusMessage;
		FontMetrics metrics = graphics.getFontMetrics();
		graphics.drawString(message, contentBounds.x + (contentBounds.width - metrics.stringWidth(message)) / 2,
				contentBounds.y + contentBounds.height / 2);
	}

	private void drawFooter(Graphics2D graphics) {
		int top = HEIGHT - FOOTER_HEIGHT;
		NeuUI.divider(graphics, 0, top, WIDTH);

		int buttonY = top + (FOOTER_HEIGHT - BUTTON_HEIGHT) / 2;
		closeBounds.setBounds(WIDTH - PADDING - 92, buttonY, 92, BUTTON_HEIGHT);
		String actionLabel = switch (contentType) {
		case TEXT -> "Copy";
		case IMAGE -> "Save Image";
		case VIDEO -> "Save Video";
		case AUDIO -> "Save Audio";
		};
		int actionWidth = contentType == ContentType.TEXT ? 92 : 120;
		actionBounds.setBounds(closeBounds.x - actionWidth - 10, buttonY, actionWidth, BUTTON_HEIGHT);
		drawButton(graphics, actionBounds, actionLabel, false, contentType != ContentType.VIDEO || video != null);
		drawButton(graphics, closeBounds, "Close", true, true);

		String footerMessage = statusMessage;
		boolean footerIsError = statusIsError;
		if (footerMessage.isBlank() && contentType == ContentType.IMAGE) {
			footerMessage = "Scroll or pinch to zoom  •  Middle-drag or swipe to pan  •  Double-click to reset";
			footerIsError = false;
		}
		if (!footerMessage.isBlank()) {
			graphics.setFont(NeuUI.smallFont());
			graphics.setColor(footerIsError ? NeuUI.DANGER : statusMessage.isBlank() ? NeuUI.DIM : MUTED);
			int maximumWidth = actionBounds.x - PADDING - 16;
			graphics.drawString(clipText(graphics.getFontMetrics(), footerMessage, maximumWidth), PADDING,
					NeuUI.baseline(graphics.getFontMetrics(), top + FOOTER_HEIGHT / 2f));
		}
	}

	private void drawButton(Graphics2D graphics, Rectangle bounds, String label, boolean emphasized,
			boolean enabled) {
		float hover = hover(label, bounds);
		NeuUI.button(graphics, bounds, label, null,
				emphasized ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.SECONDARY, hover, enabled);
	}

	@Override
	public void think(Float delta) {
		if (motion.finished()) {
			finishClose();
			return;
		}
		java.awt.Point mouse = localMouse();
		if (imageDragging) {
			setImagePan(dragStartPanX + mouse.x - dragStartMouseX, dragStartPanY + mouse.y - dragStartMouseY);
		}
		if (imageDragging || isMouseOverImage()) {
			// Keep the canvas behind the alert from panning along with the image.
			owner.getCamera(0).canPan = false;
		}
		if (imageDragging) {
			hoverCursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.MOVE_CURSOR);
			return;
		}
		boolean overAudio = contentType == ContentType.AUDIO && waveform != null
				&& (playBounds.contains(mouse) || waveBounds.contains(mouse));
		if (overAudio || closeIconBounds.contains(mouse) || closeBounds.contains(mouse)
				|| actionBounds.contains(mouse)) {
			hoverCursor = graphicsPanel.getHand();
		} else {
			hoverCursor = graphicsPanel.getDef();
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || !motion.interactive() || (!isHovered() && !isFocused())) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		if (closeIconBounds.contains(local.x, local.y) || closeBounds.contains(local.x, local.y)) {
			close();
			return;
		}
		if (actionBounds.contains(local.x, local.y)) {
			performAction();
			return;
		}
		if (contentType == ContentType.AUDIO && waveform != null) {
			if (playBounds.contains(local.x, local.y)) {
				toggleAudio();
			} else if (waveBounds.contains(local.x, local.y)) {
				seekAudio((local.x - waveBounds.x) / waveBounds.width);
			}
			return;
		}
		if (contentType == ContentType.IMAGE && contentBounds.contains(local.x, local.y)) {
			long now = System.nanoTime();
			if (now - lastImageClickNanos <= DOUBLE_CLICK_NANOS) {
				resetImageView();
				now = 0;
			}
			lastImageClickNanos = now;
		}
	}

	private void performAction() {
		switch (contentType) {
		case TEXT -> copyText();
		case IMAGE -> saveImage();
		case VIDEO -> saveVideo();
		case AUDIO -> saveAudio();
		}
	}

	/** Saves in the sound's own format, or as whatever the chosen name's extension asks for. */
	private void saveAudio() {
		openSaveExplorer("Save Alert Audio", List.of(audio.getExtension(), "wav", "mp3", "ogg"), selectedFile -> {
			File output = selectedFile;
			if (!output.getName().contains(".")) {
				output = new File(output.getPath() + "." + audio.getExtension());
			}
			try {
				audio.saveToFile(output.getAbsolutePath());
				showStatus("Saved " + output.getName(), false);
			} catch (IOException error) {
				showStatus("Could not save audio: " + conciseMessage(error), true);
			}
		});
	}

	private void copyText() {
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
			showStatus("Copied alert text", false);
		} catch (Exception error) {
			showStatus("Could not copy text: " + conciseMessage(error), true);
		}
	}

	private void saveImage() {
		openSaveExplorer("Save Alert Image", List.of("png"), selectedFile -> {
			File output = selectedFile;
			if (!output.getName().toLowerCase(Locale.ROOT).endsWith(".png")) {
				output = new File(output.getPath() + ".png");
			}
			try {
				if (!ImageIO.write(image, "png", output)) {
					throw new IOException("PNG writer is unavailable");
				}
				showStatus("Saved " + output.getName(), false);
			} catch (IOException error) {
				showStatus("Could not save image: " + conciseMessage(error), true);
			}
		});
	}

	private void saveVideo() {
		openSaveExplorer("Save Alert Video", List.of("mp4"), selectedFile -> {
			File output = selectedFile;
			if (!output.getName().contains(".")) {
				output = new File(output.getPath() + ".mp4");
			}
			try {
				video.saveToFile(output.getAbsolutePath());
				showStatus("Saved " + output.getName(), false);
			} catch (IOException error) {
				showStatus("Could not save video: " + conciseMessage(error), true);
			}
		});
	}

	private void openSaveExplorer(String title, List<String> extensions, Consumer<File> saveAction) {
		if (fileExplorer != null && !fileExplorer.isDestroyed()) {
			fileExplorer.takeFocus();
			return;
		}

		NeoFileExplorerDisplay explorer = new NeoFileExplorerDisplay(owner, title, NeuFiles.data(), "save",
				extensions);
		explorer.setCamera(owner.getCamera(4));
		explorer.elevation = Integer.MAX_VALUE - 1;
		explorer.bounds.position.x = -explorer.bounds.size.x / 2f;
		explorer.bounds.position.y = -explorer.bounds.size.y / 2f;
		explorer.callback = action -> {
			File selectedFile = explorer.selectionConfirmed ? explorer.getSelectedFile() : null;
			explorer.destroy();
			if (fileExplorer == explorer) {
				fileExplorer = null;
			}
			if (!isDestroyed()) {
				show();
			}
			if (selectedFile != null) {
				Thread saver = new Thread(() -> saveAction.accept(selectedFile), "neu-alert-file-save");
				saver.setDaemon(true);
				saver.start();
			}
		};
		fileExplorer = explorer;
		if (videoPlayer != null) {
			videoPlayer.pause();
			videoPlayer.enabled = false;
			videoPlayer.visible = false;
		}
		explorer.takeFocus();
	}

	private void showStatus(String message, boolean error) {
		statusMessage = message == null ? "" : message;
		statusIsError = error;
		graphicsPanel.repaint();
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (contentType != ContentType.TEXT || (!isHovered() && !isFocused())) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		if (contentBounds.contains(local.x, local.y)) {
			textScrollOffset = Math.max(0, Math.min(maximumTextScroll, textScrollOffset - amount * 36));
		}
	}

	@Override
	public boolean blocksCameraZoomAt(Vector2D point) {
		return contentType == ContentType.IMAGE;
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void keyPressed(KeyEvent event) {
		if (!isFocused() || motion.isClosing()) {
			return;
		}
		if (event.getKeyCode() == KeyEvent.VK_ESCAPE || event.getKeyCode() == KeyEvent.VK_ENTER) {
			close();
			return;
		}
		boolean command = event.isControlDown() || event.isMetaDown();
		if (contentType == ContentType.TEXT && command && event.getKeyCode() == KeyEvent.VK_C) {
			copyText();
		}
		if (contentType == ContentType.IMAGE && event.getKeyCode() == KeyEvent.VK_0) {
			resetImageView();
		}
	}

	@Override
	public void keyTyped(KeyEvent event) {
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	/** Plays the close animation; the display is really destroyed once it finishes. */
	public void close() {
		motion.close();
		imageDragging = false;
		if (audio != null) {
			audio.stop();
		}
		if (videoPlayer != null) {
			videoPlayer.pause();
			videoPlayer.visible = false;
		}
	}

	@Override
	public void destroy() {
		close();
	}

	private void finishClose() {
		if (destroyed) {
			return;
		}
		showing = false;
		imageDragging = false;
		owner.removeKeyListener(this);
		if (imageInput != null) {
			InputModule input = imageInput;
			SwingUtilities.invokeLater(() -> owner.getInputController().removeModule(input));
		}
		if (fileExplorer != null && !fileExplorer.isDestroyed()) {
			fileExplorer.destroy();
		}
		if (videoPlayer != null && !videoPlayer.isDestroyed()) {
			videoPlayer.destroy();
		}
		deleteTemporaryVideo();
		super.destroy();
	}

	private void deleteTemporaryVideo() {
		if (temporaryVideoFile == null) {
			return;
		}
		if (temporaryVideoFile.exists() && !temporaryVideoFile.delete()) {
			temporaryVideoFile.deleteOnExit();
		}
		temporaryVideoFile = null;
	}

	private java.awt.Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new java.awt.Point((int) mouse.x, (int) mouse.y);
	}

	private static List<String> wrapText(String value, FontMetrics metrics, int maximumWidth) {
		List<String> result = new ArrayList<>();
		String normalized = value == null ? "" : value.replace("\t", "    ");
		String[] paragraphs = normalized.split("\\R", -1);
		for (String paragraph : paragraphs) {
			wrapParagraph(paragraph, metrics, maximumWidth, result);
		}
		if (result.isEmpty()) {
			result.add("");
		}
		return result;
	}

	private static void wrapParagraph(String paragraph, FontMetrics metrics, int maximumWidth, List<String> output) {
		if (paragraph.isEmpty()) {
			output.add("");
			return;
		}
		String remaining = paragraph;
		while (!remaining.isEmpty()) {
			if (metrics.stringWidth(remaining) <= maximumWidth) {
				output.add(remaining);
				return;
			}
			int fit = largestFittingPrefix(remaining, metrics, maximumWidth);
			int breakAt = remaining.lastIndexOf(' ', fit);
			if (breakAt <= 0) {
				breakAt = fit;
			}
			output.add(remaining.substring(0, breakAt));
			remaining = remaining.substring(breakAt);
			while (!remaining.isEmpty() && remaining.charAt(0) == ' ') {
				remaining = remaining.substring(1);
			}
		}
	}

	private static int largestFittingPrefix(String value, FontMetrics metrics, int maximumWidth) {
		int low = 1;
		int high = value.length();
		while (low < high) {
			int middle = (low + high + 1) >>> 1;
			if (metrics.stringWidth(value.substring(0, middle)) <= maximumWidth) {
				low = middle;
			} else {
				high = middle - 1;
			}
		}
		return Math.max(1, low);
	}

	private static String clipText(FontMetrics metrics, String value, int maximumWidth) {
		if (value == null || metrics.stringWidth(value) <= maximumWidth) {
			return value == null ? "" : value;
		}
		String ellipsis = "…";
		int end = value.length();
		while (end > 0 && metrics.stringWidth(value.substring(0, end) + ellipsis) > maximumWidth) {
			end--;
		}
		return value.substring(0, end) + ellipsis;
	}

	private static String formatDuration(double seconds) {
		if (!Double.isFinite(seconds) || seconds < 0) {
			seconds = 0;
		}
		int totalSeconds = (int) Math.round(seconds);
		int hours = totalSeconds / 3600;
		int minutes = totalSeconds % 3600 / 60;
		int remainder = totalSeconds % 60;
		return hours > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, remainder)
				: String.format(Locale.ROOT, "%02d:%02d", minutes, remainder);
	}

	private static String conciseMessage(Throwable error) {
		String message = error.getMessage();
		return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
	}
}
