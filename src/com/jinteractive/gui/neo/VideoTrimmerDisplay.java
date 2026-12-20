package com.jinteractive.gui.neo;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameGrabber;
import org.bytedeco.javacv.Java2DFrameConverter;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;

/**
 * Interactive video trimming display with timeline handles, playback preview,
 * and start/end frame snapshots.
 */
public class VideoTrimmerDisplay extends Display implements ValuableDisplay {

	private static final long serialVersionUID = 1L;

	private static final int DEFAULT_WIDTH = 720;
	private static final int DEFAULT_HEIGHT = 420;
	private static final int PADDING = 12;
	private static final int TIMELINE_HEIGHT = 64;
	private static final int HANDLE_WIDTH = 12;
	private static final int CONTROL_HEIGHT = 40;
	private static final int CORNER_RADIUS = 12;
	private static final int MIN_BOUNDARY_SECTION = 96;

	private static final Color BG = NeoTheme.BACKGROUND;
	private static final Color TIMELINE_BG = NeoTheme.PANEL;
	private static final Color HANDLE_COLOR = NeoTheme.ACCENT;
	private static final Color SELECTION_COLOR = NeoTheme.SELECTED_PANEL;
	private static final Color OUTLINE = NeoTheme.BORDER;
	private static final Color PLACEHOLDER = NeoTheme.MUTED;
	private static final Color DISABLED_BUTTON_COLOR = NeoTheme.PANEL_HOVER;
	private static final Color DISABLED_TEXT_COLOR = NeoTheme.DIM;

	private enum DragTarget {
		NONE, START, END, PLAYHEAD
	}

	private enum FrameTarget {
		PLAYHEAD, START, END
	}

	private final Rectangle previewArea = new Rectangle();
	private final Rectangle boundaryArea = new Rectangle();
	private final Rectangle timelineArea = new Rectangle();
	private final Rectangle playButtonBounds = new Rectangle();
	private final Rectangle resetButtonBounds = new Rectangle();
	private final Rectangle exportButtonBounds = new Rectangle();
	private final Rectangle startHandleBounds = new Rectangle();
	private final Rectangle endHandleBounds = new Rectangle();
	private final Rectangle playheadBounds = new Rectangle();
	private final Rectangle startFrameBox = new Rectangle();
	private final Rectangle endFrameBox = new Rectangle();

	private final Object grabberLock = new Object();
	private final Map<FrameTarget, Double> pendingFrameRequests = new EnumMap<>(FrameTarget.class);
	private final AtomicBoolean frameWorkerScheduled = new AtomicBoolean(false);

	private final ExecutorService frameExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "VideoTrimmerFrameWorker");
		t.setDaemon(true);
		return t;
	});
	private final ExecutorService exportExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "VideoTrimmerExportWorker");
		t.setDaemon(true);
		return t;
	});
	private final List<File> managedTempFiles = Collections.synchronizedList(new ArrayList<>());

	private Consumer<TrimResult> trimChangedListener;

	private FFmpegFrameGrabber grabber;
	private Java2DFrameConverter converter = new Java2DFrameConverter();
	private BufferedImage currentFrame;
	private BufferedImage startFrameImage;
	private BufferedImage endFrameImage;

	private String videoPath;
	private double durationSeconds = 0;
	private double frameRate = 30.0;
	private long totalFrames = 0;
	private double startTimeSeconds = 0;
	private double endTimeSeconds = 0;
	private double playheadSeconds = 0;
	private boolean isPlaying = false;
	private float playbackSpeed = 1.0f;
	private volatile Video exportedVideo;
	private volatile boolean isExporting = false;
	private volatile String exportStatusMessage = "Load a video to export";
	private File lastExportedFile;

	private DragTarget dragTarget = DragTarget.NONE;
	private boolean isDragging = false;
	private long lastStartPreviewRequest = 0;
	private long lastEndPreviewRequest = 0;

	private TrimResult currentResult = TrimResult.empty();

	public VideoTrimmerDisplay(GraphicsPanel panel, Camera camera) {
		this(panel, camera, new Box(0, 0, DEFAULT_WIDTH, DEFAULT_HEIGHT));
	}

	public VideoTrimmerDisplay(GraphicsPanel panel, Camera camera, Box bounds) {
		super(panel, camera, bounds);
		focusable = true;
	}

	public void setSize(int width, int height) {
		int clampedW = Math.max(320, width);
		int clampedH = Math.max(220, height);
		this.bounds.size.x = clampedW;
		this.bounds.size.y = clampedH;
	}

	public void setVideoPath(String path) {
		if (path == null || path.trim().isEmpty()) {
			clearVideo();
			return;
		}
		File file = new File(path);
		if (!file.exists() || !file.isFile()) {
			clearVideo();
			return;
		}
		if (Objects.equals(this.videoPath, file.getAbsolutePath())) {
			return;
		}
		this.videoPath = file.getAbsolutePath();
		initializeGrabber();
	}

	public void setTrimRange(double startSeconds, double endSeconds) {
		if (durationSeconds <= 0) {
			return;
		}
		double clampedStart = clamp(startSeconds, 0, durationSeconds);
		double clampedEnd = clamp(endSeconds, clampedStart, durationSeconds);
		if (clampedEnd - clampedStart < getMinGap()) {
			clampedEnd = Math.min(durationSeconds, clampedStart + getMinGap());
		}
		this.startTimeSeconds = clampedStart;
		this.endTimeSeconds = clampedEnd;
		this.playheadSeconds = clampedStart;
		requestFrame(FrameTarget.PLAYHEAD, playheadSeconds);
		requestFrame(FrameTarget.START, startTimeSeconds);
		requestFrame(FrameTarget.END, endTimeSeconds);
		updateTrimResult();
	}

	public void setPlaybackSpeed(float speed) {
		this.playbackSpeed = Math.max(0.1f, Math.min(speed, 4.0f));
	}

	public void setOnTrimChanged(Consumer<TrimResult> listener) {
		this.trimChangedListener = listener;
	}

	private void initializeGrabber() {
		closeGrabber();
		try {
			grabber = new FFmpegFrameGrabber(videoPath);
			grabber.start();

			frameRate = Math.max(0.001, grabber.getFrameRate());
			totalFrames = Math.max(0, grabber.getLengthInFrames());
			double inferredDuration = (frameRate > 0 && totalFrames > 0) ? totalFrames / frameRate : 0;
			double metadataDuration = grabber.getLengthInTime() / 1_000_000.0;
			durationSeconds = Math.max(inferredDuration, metadataDuration);
			if (durationSeconds <= 0 && totalFrames > 0) {
				durationSeconds = totalFrames / frameRate;
			}

			startTimeSeconds = 0;
			endTimeSeconds = durationSeconds;
			playheadSeconds = startTimeSeconds;

			requestFrame(FrameTarget.PLAYHEAD, playheadSeconds);
			requestFrame(FrameTarget.START, startTimeSeconds);
			requestFrame(FrameTarget.END, endTimeSeconds);
			updateTrimResult();
		} catch (FrameGrabber.Exception e) {
			clearVideo();
		}
	}

	private void closeGrabber() {
		synchronized (grabberLock) {
			if (grabber != null) {
				try {
					grabber.stop();
					grabber.release();
				} catch (Exception ignore) {
				}
				grabber = null;
			}
		}
		currentFrame = null;
		startFrameImage = null;
		endFrameImage = null;
	}

	private void clearVideo() {
		videoPath = null;
		durationSeconds = 0;
		frameRate = 30.0;
		totalFrames = 0;
		startTimeSeconds = 0;
		endTimeSeconds = 0;
		playheadSeconds = 0;
		currentFrame = null;
		startFrameImage = null;
		endFrameImage = null;
		lastExportedFile = null;
		exportedVideo = null;
		updateTrimResult();
		closeGrabber();
	}

	private void registerTempFile(File file) {
		if (file == null) {
			return;
		}
		file.deleteOnExit();
		synchronized (managedTempFiles) {
			managedTempFiles.add(file);
		}
	}

	private void cleanupTempFiles() {
		synchronized (managedTempFiles) {
			for (File file : managedTempFiles) {
				if (file != null && file.exists()) {
					try {
						file.delete();
					} catch (Exception ignore) {
					}
				}
			}
			managedTempFiles.clear();
		}
	}

	private void setExportStatus(String message) {
		exportStatusMessage = message != null ? message : "";
	}

	private void markExportDirty() {
		if (exportedVideo != null) {
			exportedVideo.dispose();
			exportedVideo = null;
		}
		if (videoPath == null) {
			setExportStatus("No video loaded");
		} else {
			setExportStatus("Trim changed \u2013 export to update value");
		}
	}

	private boolean canExportNow() {
		return videoPath != null && durationSeconds > 0 && (endTimeSeconds - startTimeSeconds) > getMinGap();
	}

	private void triggerExport() {
		if (isExporting || !canExportNow()) {
			return;
		}
		isExporting = true;
		setExportStatus("Exporting...");
		try {
			exportExecutor.submit(() -> {
				try {
					File trimmedFile = exportTrimToTempFile();
					lastExportedFile = trimmedFile;
					// Load the trimmed video as a Video object
					Video trimmedVideo = Video.loadFromFile(trimmedFile.getAbsolutePath());
					exportedVideo = trimmedVideo;
					setExportStatus("Export ready: " + trimmedFile.getName());
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
					exportedVideo = null;
					setExportStatus("Export interrupted");
				} catch (Exception e) {
					exportedVideo = null;
					setExportStatus("Export failed: " + e.getMessage());
				} finally {
					isExporting = false;
				}
			});
		} catch (RejectedExecutionException rex) {
			isExporting = false;
			setExportStatus("Export unavailable");
		}
	}

	private File exportTrimToTempFile() throws IOException, InterruptedException {
		String ffmpeg = requireFfmpegBinary();
		File tempFile = File.createTempFile("video_trim_", ".mp4");
		tempFile.deleteOnExit();

		List<String> command = new ArrayList<>();
		command.add(ffmpeg);
		command.add("-y");
		command.add("-ss");
		command.add(formatSecondsForCommand(startTimeSeconds));
		command.add("-to");
		command.add(formatSecondsForCommand(endTimeSeconds));
		command.add("-i");
		command.add(videoPath);
		command.add("-c");
		command.add("copy");
		command.add(tempFile.getAbsolutePath());

		ProcessBuilder pb = new ProcessBuilder(command);
		pb.redirectErrorStream(true);
		Process process = pb.start();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
			while (reader.readLine() != null) {
			}
		}

		if (!process.waitFor(5, TimeUnit.MINUTES)) {
			process.destroyForcibly();
			throw new IOException("FFmpeg export timed out");
		}
		if (process.exitValue() != 0) {
			tempFile.delete();
			throw new IOException("FFmpeg export failed (code " + process.exitValue() + ")");
		}

		registerTempFile(tempFile);
		return tempFile;
	}

	private String requireFfmpegBinary() throws IOException {
		if (FFmpegUtil.ffmpegPath == null || FFmpegUtil.ffmpegPath.isEmpty()) {
			throw new IOException("FFmpeg binary not configured");
		}
		return FFmpegUtil.ffmpegPath;
	}

	private String formatSecondsForCommand(double value) {
		return String.format(Locale.US, "%.3f", Math.max(0, value));
	}

	private String ensureVideoOnDisk(Video video) throws IOException {
		if (video == null) {
			return null;
		}
		String existingPath = video.getSourcePath();
		if (existingPath != null && new File(existingPath).exists()) {
			return existingPath;
		}
		File tempFile = File.createTempFile("video_trimmer_input_", ".mp4");
		tempFile.deleteOnExit();
		video.saveToFile(tempFile.getAbsolutePath());
		registerTempFile(tempFile);
		return tempFile.getAbsolutePath();
	}

	private void requestFrame(FrameTarget target, double seconds) {
		synchronized (pendingFrameRequests) {
			if (grabber == null || durationSeconds <= 0) {
				return;
			}
			pendingFrameRequests.put(target, clamp(seconds, 0, durationSeconds));
		}
		scheduleFrameWorker();
	}

	private void scheduleFrameWorker() {
		if (frameWorkerScheduled.compareAndSet(false, true)) {
			frameExecutor.submit(this::processFrameRequests);
		}
	}

	private void processFrameRequests() {
		try {
			while (true) {
				FrameTarget target;
				double seconds;
				synchronized (pendingFrameRequests) {
					if (pendingFrameRequests.isEmpty()) {
						return;
					}
					Map.Entry<FrameTarget, Double> next = pendingFrameRequests.entrySet().iterator().next();
					target = next.getKey();
					seconds = next.getValue();
					pendingFrameRequests.remove(target);
				}
				BufferedImage frame = grabFrameAt(seconds);
				if (frame == null) {
					continue;
				}
				switch (target) {
				case PLAYHEAD:
					currentFrame = frame;
					break;
				case START:
					startFrameImage = frame;
					break;
				case END:
					endFrameImage = frame;
					break;
				default:
					break;
				}
			}
		} finally {
			frameWorkerScheduled.set(false);
			synchronized (pendingFrameRequests) {
				if (!pendingFrameRequests.isEmpty() && frameWorkerScheduled.compareAndSet(false, true)) {
					frameExecutor.submit(this::processFrameRequests);
				}
			}
		}
	}

	private BufferedImage grabFrameAt(double seconds) {
		synchronized (grabberLock) {
			if (grabber == null) {
				return null;
			}
			try {
				long targetMicros = (long) (Math.max(0, seconds) * 1_000_000.0);
				grabber.setTimestamp(targetMicros);
				Frame frame = grabber.grabImage();
				if (frame == null) {
					return null;
				}
				if (converter == null) {
					converter = new Java2DFrameConverter();
				}
				return converter.convert(frame);
			} catch (Exception e) {
				return null;
			}
		}
	}

	private void togglePlayback() {
		if (videoPath == null || durationSeconds <= 0) {
			return;
		}
		isPlaying = !isPlaying;
	}

	public void setPlaying(boolean playing) {
		if (videoPath == null || durationSeconds <= 0) {
			isPlaying = false;
			return;
		}
		isPlaying = playing;
	}

	private void resetTrim() {
		if (durationSeconds <= 0) {
			return;
		}
		startTimeSeconds = 0;
		endTimeSeconds = durationSeconds;
		playheadSeconds = 0;
		requestFrame(FrameTarget.PLAYHEAD, playheadSeconds);
		requestFrame(FrameTarget.START, startTimeSeconds);
		requestFrame(FrameTarget.END, endTimeSeconds);
		updateTrimResult();
	}

	private void updateTrimResult() {
		TrimResult next = new TrimResult(videoPath, startTimeSeconds, endTimeSeconds, durationSeconds, secondsToFrame(startTimeSeconds),
				secondsToFrame(endTimeSeconds), frameRate, totalFrames);
		currentResult = next;
		markExportDirty();
		if (trimChangedListener != null) {
			trimChangedListener.accept(next.copy());
		}
	}

	private long secondsToFrame(double seconds) {
		if (frameRate <= 0) {
			return 0;
		}
		return Math.max(0, Math.round(seconds * frameRate));
	}

	private double frameToSeconds(long frame) {
		if (frameRate <= 0) {
			return 0;
		}
		return frame / frameRate;
	}

	private void updateLayout() {
		int width = (int) bounds.size.x;
		int height = (int) bounds.size.y;

		int previewHeight = Math.max(180, height - TIMELINE_HEIGHT - CONTROL_HEIGHT - MIN_BOUNDARY_SECTION - PADDING * 4);
		previewArea.setBounds(PADDING, PADDING, width - PADDING * 2, previewHeight);

		boundaryArea.setBounds(PADDING, previewArea.y + previewArea.height + PADDING, width - PADDING * 2, MIN_BOUNDARY_SECTION);
		int boundaryWidth = (boundaryArea.width - PADDING) / 2;
		startFrameBox.setBounds(boundaryArea.x, boundaryArea.y, boundaryWidth, boundaryArea.height);
		endFrameBox.setBounds(boundaryArea.x + boundaryWidth + PADDING, boundaryArea.y, boundaryWidth, boundaryArea.height);

		timelineArea.setBounds(PADDING, boundaryArea.y + boundaryArea.height + PADDING, width - PADDING * 2, TIMELINE_HEIGHT);

		int controlsY = timelineArea.y + timelineArea.height + PADDING / 2;
		playButtonBounds.setBounds(PADDING, controlsY, 120, CONTROL_HEIGHT - 8);
		resetButtonBounds.setBounds(playButtonBounds.x + playButtonBounds.width + PADDING, controlsY, 120,
				CONTROL_HEIGHT - 8);
		exportButtonBounds.setBounds(resetButtonBounds.x + resetButtonBounds.width + PADDING, controlsY, 140,
				CONTROL_HEIGHT - 8);
	}

	private void updateHandleBounds() {
		if (durationSeconds <= 0 || timelineArea.width <= 0) {
			startHandleBounds.setBounds(0, 0, 0, 0);
			endHandleBounds.setBounds(0, 0, 0, 0);
			playheadBounds.setBounds(0, 0, 0, 0);
			return;
		}
		int startX = timeToX(startTimeSeconds) - HANDLE_WIDTH / 2;
		int endX = timeToX(endTimeSeconds) - HANDLE_WIDTH / 2;
		int playX = timeToX(playheadSeconds) - 2;

		startHandleBounds.setBounds(startX, timelineArea.y, HANDLE_WIDTH, timelineArea.height);
		endHandleBounds.setBounds(endX, timelineArea.y, HANDLE_WIDTH, timelineArea.height);
		playheadBounds.setBounds(playX, timelineArea.y, 4, timelineArea.height);
	}

	private int timeToX(double seconds) {
		if (durationSeconds <= 0) {
			return timelineArea.x;
		}
		double normalized = clamp(seconds / durationSeconds, 0, 1);
		return timelineArea.x + (int) Math.round(normalized * timelineArea.width);
	}

	private double xToTime(double x) {
		if (durationSeconds <= 0) {
			return 0;
		}
		double normalized = clamp((x - timelineArea.x) / (double) timelineArea.width, 0, 1);
		return normalized * durationSeconds;
	}

	@Override
	public void draw(Graphics2D g2d) {
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g2d.setFont(Fonts.FONT);

		updateLayout();
		updateHandleBounds();

		int width = (int) bounds.size.x;
		int height = (int) bounds.size.y;

		g2d.setColor(BG);
		g2d.fillRoundRect(0, 0, width, height, CORNER_RADIUS, CORNER_RADIUS);
		g2d.setColor(OUTLINE);
		g2d.drawRoundRect(0, 0, width, height, CORNER_RADIUS, CORNER_RADIUS);

		drawPreview(g2d);
		drawBoundaryFrames(g2d);
		drawTimeline(g2d);
		drawControls(g2d);
	}

	private void drawPreview(Graphics2D g2d) {
		g2d.setColor(NeoTheme.BACKGROUND);
		g2d.fillRoundRect(previewArea.x, previewArea.y, previewArea.width, previewArea.height, 10, 10);
		g2d.setColor(OUTLINE);
		g2d.drawRoundRect(previewArea.x, previewArea.y, previewArea.width, previewArea.height, 10, 10);

		if (currentFrame != null) {
			drawImageFit(g2d, currentFrame, previewArea);
		} else {
			g2d.setColor(PLACEHOLDER);
			drawCenteredText(g2d, "Load a video to preview", previewArea, Fonts.FONT_MEDIUM);
		}

		g2d.setFont(Fonts.FONT_MEDIUM);
		g2d.setColor(NeoTheme.TEXT);
		String timeText = formatTime(playheadSeconds) + " / " + formatTime(durationSeconds);
		FontMetrics fm = g2d.getFontMetrics();
		g2d.drawString(timeText, previewArea.x + previewArea.width - fm.stringWidth(timeText) - 12,
				previewArea.y + previewArea.height - 8);
	}

	private void drawBoundaryFrames(Graphics2D g2d) {
		drawFrameBox(g2d, startFrameBox, startFrameImage, "Start", startTimeSeconds, secondsToFrame(startTimeSeconds));
		drawFrameBox(g2d, endFrameBox, endFrameImage, "End", endTimeSeconds, secondsToFrame(endTimeSeconds));
	}

	private void drawFrameBox(Graphics2D g2d, Rectangle box, BufferedImage frame, String title, double seconds,
			long frameIndex) {
		g2d.setColor(TIMELINE_BG);
		g2d.fillRoundRect(box.x, box.y, box.width, box.height, 8, 8);
		g2d.setColor(OUTLINE);
		g2d.drawRoundRect(box.x, box.y, box.width, box.height, 8, 8);

		Rectangle inner = new Rectangle(box.x + 8, box.y + 8, box.width - 16, box.height - 32);
		if (frame != null) {
			drawImageFit(g2d, frame, inner);
		} else {
			g2d.setColor(PLACEHOLDER);
			drawCenteredText(g2d, "Frame " + frameIndex, inner, Fonts.FONT_SMALL);
		}

		g2d.setFont(Fonts.FONT_SMALL);
		g2d.setColor(NeoTheme.TEXT);
		g2d.drawString(title, box.x + 10, box.y + box.height - 12);
		g2d.setColor(NeoTheme.MUTED);
		String info = formatTime(seconds) + " • #" + frameIndex;
		g2d.drawString(info, box.x + 10, box.y + box.height - 24);
	}

	private void drawTimeline(Graphics2D g2d) {
		g2d.setColor(TIMELINE_BG);
		g2d.fillRoundRect(timelineArea.x, timelineArea.y, timelineArea.width, timelineArea.height, 8, 8);
		g2d.setColor(OUTLINE);
		g2d.drawRoundRect(timelineArea.x, timelineArea.y, timelineArea.width, timelineArea.height, 8, 8);

		if (durationSeconds > 0) {
			int startX = timeToX(startTimeSeconds);
			int endX = timeToX(endTimeSeconds);
			g2d.setColor(SELECTION_COLOR);
			g2d.fillRect(startX, timelineArea.y + 6, endX - startX, timelineArea.height - 12);

			drawHandle(g2d, startHandleBounds, "IN");
			drawHandle(g2d, endHandleBounds, "OUT");

			g2d.setColor(HANDLE_COLOR);
			g2d.fillRect(playheadBounds.x, playheadBounds.y + 4, playheadBounds.width,
					playheadBounds.height - 8);
		} else {
			g2d.setColor(PLACEHOLDER);
			drawCenteredText(g2d, "No video loaded", timelineArea, Fonts.FONT);
		}

		g2d.setFont(Fonts.FONT_SMALL);
		g2d.setColor(NeoTheme.MUTED);
		String rangeText = "Trim: " + formatTime(startTimeSeconds) + " → " + formatTime(endTimeSeconds) + " ("
				+ formatTime(endTimeSeconds - startTimeSeconds) + ")";
		g2d.drawString(rangeText, timelineArea.x, timelineArea.y - 4);
	}

	private void drawHandle(Graphics2D g2d, Rectangle bounds, String label) {
		g2d.setColor(HANDLE_COLOR);
		g2d.fillRoundRect(bounds.x, bounds.y + 4, bounds.width, bounds.height - 8, 6, 6);
		g2d.setColor(NeoTheme.BACKGROUND);
		drawCenteredText(g2d, label, bounds, Fonts.FONT_SMALL);
	}

	private void drawControls(Graphics2D g2d) {
		drawButton(g2d, playButtonBounds, isPlaying ? "Pause Preview" : "Play Preview", false);
		drawButton(g2d, resetButtonBounds, "Reset Trim", false);
		boolean exportDisabled = !canExportNow() || isExporting;
		drawButton(g2d, exportButtonBounds, isExporting ? "Exporting..." : "Export Trim", exportDisabled);

		g2d.setFont(Fonts.FONT_SMALL);
		g2d.setColor(NeoTheme.MUTED);
		String status = (videoPath == null) ? "No video source"
				: new File(videoPath).getName() + " • " + totalFrames + " frames @ "
						+ new DecimalFormat("#.##").format(frameRate) + "fps";
		int textY = exportButtonBounds.y + 16;
		g2d.drawString(status, exportButtonBounds.x + exportButtonBounds.width + PADDING, textY);
		g2d.setColor(isExporting ? HANDLE_COLOR : NeoTheme.TEXT);
		g2d.drawString(exportStatusMessage, exportButtonBounds.x + exportButtonBounds.width + PADDING,
				textY + 16);
	}

	private void drawButton(Graphics2D g2d, Rectangle rect, String label, boolean disabled) {
		g2d.setColor(disabled ? DISABLED_BUTTON_COLOR : NeoTheme.PANEL_HOVER);
		g2d.fillRoundRect(rect.x, rect.y, rect.width, rect.height, 8, 8);
		g2d.setColor(NeoTheme.BORDER);
		g2d.drawRoundRect(rect.x, rect.y, rect.width, rect.height, 8, 8);

		g2d.setColor(disabled ? DISABLED_TEXT_COLOR : NeoTheme.TEXT);
		drawCenteredText(g2d, label, rect, Fonts.FONT_SMALL);
	}

	private void drawImageFit(Graphics2D g2d, BufferedImage image, Rectangle target) {
		if (image == null || target.width <= 0 || target.height <= 0) {
			return;
		}
		double srcRatio = image.getWidth() / (double) Math.max(1, image.getHeight());
		double dstRatio = target.width / (double) Math.max(1, target.height);

		int drawW, drawH;
		if (srcRatio > dstRatio) {
			drawW = target.width;
			drawH = (int) (target.width / srcRatio);
		} else {
			drawH = target.height;
			drawW = (int) (target.height * srcRatio);
		}
		int drawX = target.x + (target.width - drawW) / 2;
		int drawY = target.y + (target.height - drawH) / 2;
		g2d.drawImage(image, drawX, drawY, drawW, drawH, null);
	}

	private void drawCenteredText(Graphics2D g2d, String text, Rectangle rect, Font font) {
		Font previous = g2d.getFont();
		g2d.setFont(font);
		FontMetrics fm = g2d.getFontMetrics();
		int x = rect.x + (rect.width - fm.stringWidth(text)) / 2;
		int y = rect.y + (rect.height + fm.getAscent()) / 2 - 2;
		g2d.drawString(text, x, y);
		g2d.setFont(previous);
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || !isEnabled()) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		if (playButtonBounds.contains((int) local.x, (int) local.y)) {
			togglePlayback();
			return;
		}
		if (resetButtonBounds.contains((int) local.x, (int) local.y)) {
			resetTrim();
			return;
		}
		if (exportButtonBounds.contains((int) local.x, (int) local.y)) {
			if (isExporting) {
				setExportStatus("Export already running...");
			} else if (canExportNow()) {
				triggerExport();
			} else {
				setExportStatus("Set a valid trim before exporting");
			}
			return;
		}

		if (timelineArea.contains((int) local.x, (int) local.y)) {
			if (startHandleBounds.contains((int) local.x, (int) local.y)) {
				beginDrag(DragTarget.START);
			} else if (endHandleBounds.contains((int) local.x, (int) local.y)) {
				beginDrag(DragTarget.END);
			} else if (playheadBounds.contains((int) local.x, (int) local.y)) {
				beginDrag(DragTarget.PLAYHEAD);
			} else {
				double clickedTime = clamp(xToTime(local.x), startTimeSeconds, endTimeSeconds);
				playheadSeconds = clickedTime;
				requestFrame(FrameTarget.PLAYHEAD, playheadSeconds);
				beginDrag(DragTarget.PLAYHEAD);
			}
		}
	}

	private void beginDrag(DragTarget target) {
		dragTarget = target;
		isDragging = target != DragTarget.NONE;
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT) {
			return;
		}
		isDragging = false;
		dragTarget = DragTarget.NONE;
	}

	@Override
	public void think(Float delta) {
		if (isDragging && dragTarget != DragTarget.NONE) {
			Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
			handleDrag(mouse);
		}
		if (isPlaying && durationSeconds > 0 && delta != null) {
			double increment = delta.doubleValue() * playbackSpeed;
			if (increment > 0) {
				double next = playheadSeconds + increment;
				if (next > endTimeSeconds) {
					next = startTimeSeconds;
				}
				playheadSeconds = clamp(next, startTimeSeconds, endTimeSeconds);
				requestFrame(FrameTarget.PLAYHEAD, playheadSeconds);
			}
		}
	}

	private void handleDrag(Vector2D local) {
		if (!timelineArea.contains((int) local.x, (int) local.y) && dragTarget != DragTarget.PLAYHEAD) {
			return;
		}
		double time = xToTime(local.x);
		switch (dragTarget) {
		case START:
			updateStartTime(time);
			break;
		case END:
			updateEndTime(time);
			break;
		case PLAYHEAD:
			updatePlayhead(time);
			break;
		default:
			break;
		}
	}

	private void updateStartTime(double newTime) {
		if (durationSeconds <= 0) {
			return;
		}
		double clamped = clamp(newTime, 0, endTimeSeconds - getMinGap());
		if (clamped == startTimeSeconds) {
			return;
		}
		startTimeSeconds = clamped;
		if (playheadSeconds < startTimeSeconds) {
			playheadSeconds = startTimeSeconds;
			requestFrame(FrameTarget.PLAYHEAD, playheadSeconds);
		}
		throttledBoundaryRequest(true);
		updateTrimResult();
	}

	private void updateEndTime(double newTime) {
		if (durationSeconds <= 0) {
			return;
		}
		double clamped = clamp(newTime, startTimeSeconds + getMinGap(), durationSeconds);
		if (clamped == endTimeSeconds) {
			return;
		}
		endTimeSeconds = clamped;
		if (playheadSeconds > endTimeSeconds) {
			playheadSeconds = endTimeSeconds;
			requestFrame(FrameTarget.PLAYHEAD, playheadSeconds);
		}
		throttledBoundaryRequest(false);
		updateTrimResult();
	}

	private void updatePlayhead(double newTime) {
		double clamped = clamp(newTime, startTimeSeconds, endTimeSeconds);
		if (Math.abs(clamped - playheadSeconds) < 0.0001) {
			return;
		}
		playheadSeconds = clamped;
		requestFrame(FrameTarget.PLAYHEAD, playheadSeconds);
	}

	private void throttledBoundaryRequest(boolean start) {
		long now = System.currentTimeMillis();
		long throttle = 120;
		if (start) {
			if (now - lastStartPreviewRequest > throttle) {
				requestFrame(FrameTarget.START, startTimeSeconds);
				lastStartPreviewRequest = now;
			}
		} else {
			if (now - lastEndPreviewRequest > throttle) {
				requestFrame(FrameTarget.END, endTimeSeconds);
				lastEndPreviewRequest = now;
			}
		}
	}

	private double getMinGap() {
		if (frameRate <= 0) {
			return 0.05;
		}
		return Math.max(1.0 / frameRate, 0.01);
	}

	private double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

	private String formatTime(double seconds) {
		if (seconds < 0 || Double.isNaN(seconds)) {
			return "0.00s";
		}
		int mins = (int) Math.floor(seconds / 60.0);
		double secs = seconds - mins * 60.0;
		return String.format("%02d:%05.2f", mins, secs);
	}

	@Override
	public Object getValue() {
		return exportedVideo;
	}

	@Override
	public void setValue(Object value) {
		try {
			if (value instanceof TrimResult) {
				TrimResult result = (TrimResult) value;
				if (result.videoPath != null) {
					setVideoPath(result.videoPath);
				}
				setTrimRange(result.startSeconds, result.endSeconds);
				return;
			}
			if (value instanceof Video) {
				String path = ensureVideoOnDisk((Video) value);
				if (path != null) {
					setVideoPath(path);
				}
				return;
			}
			if (value instanceof File) {
				File file = (File) value;
				if (file.exists()) {
					setVideoPath(file.getAbsolutePath());
				}
				return;
			}
			if (value instanceof String) {
				setVideoPath((String) value);
			}
		} catch (IOException e) {
			setExportStatus("Failed to set value: " + e.getMessage());
		}
	}

	@Override
	public void destroy() {
		frameExecutor.shutdownNow();
		exportExecutor.shutdownNow();
		closeGrabber();
		cleanupTempFiles();
		if (exportedVideo != null) {
			exportedVideo.dispose();
			exportedVideo = null;
		}
		super.destroy();
	}

	public TrimResult getTrimResult() {
		return currentResult.copy();
	}

	public static final class TrimResult {
		public final String videoPath;
		public final double startSeconds;
		public final double endSeconds;
		public final double totalDuration;
		public final long startFrame;
		public final long endFrame;
		public final double frameRate;
		public final long totalFrames;

		private TrimResult(String videoPath, double startSeconds, double endSeconds, double totalDuration, long startFrame,
				long endFrame, double frameRate, long totalFrames) {
			this.videoPath = videoPath;
			this.startSeconds = startSeconds;
			this.endSeconds = endSeconds;
			this.totalDuration = totalDuration;
			this.startFrame = startFrame;
			this.endFrame = endFrame;
			this.frameRate = frameRate;
			this.totalFrames = totalFrames;
		}

		private static TrimResult empty() {
			return new TrimResult(null, 0, 0, 0, 0, 0, 0, 0);
		}

		public TrimResult copy() {
			return new TrimResult(videoPath, startSeconds, endSeconds, totalDuration, startFrame, endFrame, frameRate,
					totalFrames);
		}
	}

	@Override
	public void onFocus() {
		// TODO Auto-generated method stub
		
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub
		
	}
}
