package com.neoloom.gui.gif;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

import javax.swing.Icon;
import com.neoloom.gui.NeuFileChooser;
import javax.swing.SwingUtilities;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.NeuUI;
import com.neoloom.main.FileBrowser;
import com.neoloom.main.Neu;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * Where a finished recording becomes a GIF: a live preview, a filmstrip to
 * trim both ends, output settings (size, frame rate, quality, dithering,
 * speed, looping, pointer) with a size estimate that keeps up as they change,
 * and saving - to {@code data/gifs} unless the user picks somewhere else.
 * Modal, in the same chrome as {@code AboutDisplay}.
 */
public final class GifEditorDisplay extends Display implements KeyListener {
	private static final int MAX_WIDTH = 1200;
	private static final int MAX_HEIGHT = 820;
	private static final int MARGIN = 32;
	private static final int HEADER = NeuUI.HEADER_HEIGHT;
	private static final int FOOTER = 72;
	private static final int TIMELINE = 136;
	private static final int PAD = 20;
	private static final int TRACK_HEIGHT = 52;
	private static final int HANDLE_WIDTH = 12;
	private static final long MIN_CLIP_MS = 100;
	private static final long ESTIMATE_DELAY_MS = 350;
	private static final long DISCARD_CONFIRM_MS = 3000;
	/** Encoded estimates up to this size are kept so saving the same settings is instant. */
	private static final int KEEP_ENCODED_LIMIT = 96 << 20;
	/** The default size keeps GIFs at most this wide; the slider still goes to full size. */
	private static final int DEFAULT_MAX_WIDTH = 1200;

	private static final Color SCRIM = new Color(0, 0, 0, 150);
	private static final Color BACKGROUND = Color.BLACK;
	private static final Color PANEL = com.neoloom.gui.NeuUI.SURFACE;
	private static final Color PANEL_HOVER = new Color(255, 255, 255, 22);
	private static final Color STAGE = new Color(0x0B0B0D);
	private static final Color BORDER = com.neoloom.gui.NeuUI.HAIRLINE;
	private static final Color TEXT = com.neoloom.gui.NeuUI.TEXT;
	private static final Color MUTED = com.neoloom.gui.NeuUI.MUTED;
	private static final Color DIM = com.neoloom.gui.NeuUI.DIM;
	private static final Color OUTSIDE_TRIM = new Color(0, 0, 0, 185);
	private static final Color ACCENT = Neu.neuColor;

	private static final int[] FPS_OPTIONS = { 5, 10, 15, 20 };
	private static final double[] SPEED_OPTIONS = { 0.5, 1, 1.5, 2 };
	private static final String[] SPEED_LABELS = { "0.5×", "1×", "1.5×", "2×" };
	private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss");

	private static final Icon PLAY_ICON;
	private static final Icon PAUSE_ICON;
	private static final Icon PLAY_LARGE;
	private static final Icon PAUSE_LARGE;
	private static final Icon RECORD_ICON;

	static {
		IconFontSwing.register(FontAwesome.getIconFont());
		PLAY_ICON = IconFontSwing.buildIcon(FontAwesome.PLAY, 13, TEXT);
		RECORD_ICON = IconFontSwing.buildIcon(FontAwesome.VIDEO_CAMERA, 15, NeuUI.accent());
		PAUSE_ICON = IconFontSwing.buildIcon(FontAwesome.PAUSE, 13, TEXT);
		PLAY_LARGE = IconFontSwing.buildIcon(FontAwesome.PLAY, 26, TEXT);
		PAUSE_LARGE = IconFontSwing.buildIcon(FontAwesome.PAUSE, 26, TEXT);
	}

	private static GifEditorDisplay current;

	/** True while an editor is on screen. Swing thread. */
	static boolean isOpen() {
		return current != null && !current.isDestroyed();
	}

	/** Opens the editor on a finished recording; {@code notice} is shown in the status line if not null. */
	static void open(GraphicsPanel owner, GifRecording recording, String notice) {
		if (isOpen()) {
			current.close();
		}
		// Resolved first: the display joins the scene as soon as it is constructed, so
		// nothing after that point should be able to fail.
		File folder = GifRecorder.defaultFolder();
		current = new GifEditorDisplay(owner, recording, folder, notice);
		current.show();
	}

	private enum Drag {
		NONE, PLAYHEAD, START, END, SIZE, QUALITY
	}

	private record Hit(Rectangle area, Runnable action, int cursor) {
	}

	private record PreviewKey(int sample, int width, int height, boolean cursor, boolean clicks) {
	}

	private record StillKey(PreviewKey frame, int colors, GifEncoder.Dither dither) {
	}

	private record Shown<K>(K key, BufferedImage image) {
	}

	private final GraphicsPanel owner;
	private final GifRecording recording;
	private final ExecutorService previewWorker = worker("gif-preview");
	private final ExecutorService thumbnailWorker = worker("gif-thumbnails");
	private final ExecutorService encodeWorker = worker("gif-encode");

	// The GIF being made. Changed from the update and Swing threads, read while drawing.
	private volatile long startMs;
	private volatile long endMs;
	private volatile double sizeFactor;
	private volatile int fps = 15;
	private volatile int quality = 90;
	private volatile GifEncoder.Dither dither = GifEncoder.Dither.NONE;
	private volatile double speed = 1;
	private volatile boolean loop = true;
	private volatile boolean showCursor = true;
	private volatile boolean showClicks = true;
	private volatile File folder;
	private volatile String fileName = defaultFileName();
	/** The user picked this exact file, so writing over it is intended. */
	private volatile boolean pathChosen;

	private volatile boolean showing;
	private volatile boolean playing = true;
	private volatile double playheadMs;
	private long lastDrawNanos;

	private volatile Drag drag = Drag.NONE;
	private volatile List<Hit> hits = List.of();
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private List<Hit> nextHits = new ArrayList<>();
	private volatile Rectangle trackArea = new Rectangle();
	private volatile Rectangle sizeTrack = new Rectangle();
	private volatile Rectangle qualityTrack = new Rectangle();
	private volatile long discardArmedUntil;

	private final AtomicReference<Runnable> nextPreviewJob = new AtomicReference<>();
	private volatile PreviewKey requestedPreview;
	private volatile StillKey requestedStill;
	private volatile Shown<PreviewKey> preview;
	private volatile Shown<StillKey> still;
	private GifRecording.Composer previewComposer; // preview worker only
	private PreviewKey previewComposerKey; // preview worker only
	private volatile BufferedImage[] thumbnails = new BufferedImage[0];
	private volatile String thumbnailsKey = "";

	private final AtomicInteger encodeGeneration = new AtomicInteger();
	private volatile GifRecording.Settings wantedSettings;
	private volatile long wantedSince;
	private volatile GifRecording.Settings estimatedFor;
	private volatile GifRecording.Settings estimatingFor;
	private volatile long estimateBytes = -1;
	private volatile int estimateFrames;
	private volatile double estimateProgress;
	private volatile byte[] estimateData;
	private volatile boolean saving;
	private volatile double saveProgress;
	private volatile File lastSaved;
	private volatile String status = "";
	private volatile boolean statusError;

	private GifEditorDisplay(GraphicsPanel owner, GifRecording recording, File folder, String notice) {
		super(owner, owner.getCamera(4), new Box(0, 0, 1, 1));
		this.owner = owner;
		this.recording = recording;
		this.folder = folder;
		this.endMs = recording.durationMs;
		double natural = Math.min(1 / recording.scale, DEFAULT_MAX_WIDTH / (double) recording.width());
		this.sizeFactor = Math.max(0.1, Math.min(1, Math.floor(natural * 20) / 20));
		if (notice != null) {
			status = notice;
		}
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 3;
		owner.addKeyListener(this);
	}

	private static ExecutorService worker(String name) {
		return Executors.newSingleThreadExecutor(runnable -> {
			Thread thread = new Thread(runnable, name);
			thread.setDaemon(true);
			return thread;
		});
	}

	private void show() {
		motion.open();
		showing = true;
		enabled = true;
		bringToFront();
		takeFocus();
	}

	// ------------------------------------------------------------ settings

	static int colorsFor(int quality) {
		return quality >= 100 ? 256 : (int) Math.round(16 * Math.pow(16, quality / 100.0));
	}

	static int toleranceFor(int quality) {
		return (int) Math.round((100 - quality) * 0.12);
	}

	private int outputWidth() {
		return Math.max(1, (int) Math.round(recording.width() * sizeFactor));
	}

	private int outputHeight() {
		return Math.max(1, (int) Math.round(recording.height() * sizeFactor));
	}

	private GifRecording.Settings settings() {
		return new GifRecording.Settings(startMs, endMs, outputWidth(), outputHeight(), fps, speed, colorsFor(quality),
				dither, toleranceFor(quality), loop, showCursor, showClicks);
	}

	/** Recording milliseconds between output frames. */
	private double frameStepMs() {
		return Math.max(1000.0 / fps, GifEncoder.MIN_DELAY_MS) * speed;
	}

	// ------------------------------------------------------------ drawing

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public boolean blocksCameraZoomAt(Vector2D point) {
		return showing;
	}

	@Override
	public void paint(Graphics2D graphics) {
		if (showing) {
			bounds.position.x = -owner.getWidth() / 2f;
			bounds.position.y = -owner.getHeight() / 2f;
			bounds.size.x = owner.getWidth();
			bounds.size.y = owner.getHeight();
		} else {
			bounds.position.x = -1_000_000;
			bounds.position.y = -1_000_000;
		}
		super.paint(graphics);
	}

	@Override
	public void draw(Graphics2D graphics) {
		float eased = motion.frame();
		if (motion.finished()) {
			SwingUtilities.invokeLater(this::destroy);
			showing = false;
			return;
		}
		Graphics2D g = (Graphics2D) graphics.create();
		NeuUI.hints(g);
		try {
			nextHits = new ArrayList<>();
			Point mouse = localMouse();
			updateDrag(mouse);
			advancePlayback();

			int width = (int) bounds.size.x;
			int height = (int) bounds.size.y;
			g.setColor(NeuUI.withAlpha(SCRIM, eased));
			g.fillRect(0, 0, width, height);

			int cw = Math.max(640, Math.min(MAX_WIDTH, width - MARGIN * 2));
			int ch = Math.max(520, Math.min(MAX_HEIGHT, height - MARGIN * 2));
			Rectangle card = new Rectangle((width - cw) / 2, (height - ch) / 2, cw, ch);
			// Rise and scale into place, the shared window entrance
			g.translate(card.getCenterX(), card.getCenterY() + 10f * (1f - eased));
			float scale = 0.965f + 0.035f * eased;
			g.scale(scale, scale);
			g.translate(-card.getCenterX(), -card.getCenterY());
			NeuUI.fade(g, eased);
			g.translate(card.x, card.y);
			NeuUI.shell(g, card.width, card.height);
			g.translate(-card.x, -card.y);

			drawHeader(g, card, mouse);
			int sidebarWidth = Math.min(300, Math.max(230, cw / 3));
			Rectangle body = new Rectangle(card.x, card.y + HEADER, cw, ch - HEADER - TIMELINE - FOOTER);
			Rectangle stage = new Rectangle(body.x + PAD, body.y + PAD, body.width - PAD * 3 - sidebarWidth,
					body.height - PAD * 2);
			Rectangle sidebar = new Rectangle(stage.x + stage.width + PAD, body.y + PAD, sidebarWidth,
					body.height - PAD * 2);
			drawStage(g, stage, mouse);
			drawSidebar(g, sidebar, mouse);
			drawTimeline(g, new Rectangle(card.x, body.y + body.height, cw, TIMELINE), mouse);
			drawFooter(g, new Rectangle(card.x, card.y + ch - FOOTER, cw, FOOTER), mouse);

			hits = nextHits;
			updateEstimate();
		} finally {
			g.dispose();
		}
	}

	private void drawHeader(Graphics2D g, Rectangle card, Point mouse) {
		g.translate(card.x, card.y);
		NeuUI.header(g, card.width, HEADER, "GIF Recorder",
				recording.width() + " × " + recording.height() + " px  ·  " + formatTime(recording.durationMs) + "  ·  "
						+ recording.frames.size() + " frames captured",
				RECORD_ICON, NeuUI.accent());
		g.translate(-card.x, -card.y);

		Rectangle close = new Rectangle();
		NeuUI.placeClose(close, card.width, HEADER);
		close.translate(card.x, card.y);
		NeuUI.closeButton(g, close, motion.hover("close", motion.interactive() && close.contains(mouse)));
		hit(close, this::requestClose);
	}

	/** The preview: the output at its real size when it fits, scaled down when it does not. */
	private void drawStage(Graphics2D g, Rectangle area, Point mouse) {
		g.setColor(STAGE);
		g.fill(NeuUI.round(area, NeuUI.CARD_ARC));
		g.setColor(NeuUI.SURFACE_BORDER);
		g.draw(NeuUI.outline(area, NeuUI.CARD_ARC));

		int ow = outputWidth();
		int oh = outputHeight();
		double fit = Math.min(1, Math.min((area.width - 32) / (double) ow, (area.height - 48) / (double) oh));
		int dw = Math.max(1, (int) Math.round(ow * fit));
		int dh = Math.max(1, (int) Math.round(oh * fit));
		Rectangle frame = new Rectangle(area.x + (area.width - dw) / 2, area.y + 12 + (area.height - 24 - dh) / 2, dw, dh);

		PreviewKey key = new PreviewKey(displayedSample(), ow, oh, showCursor, showCursor && showClicks);
		boolean idle = !playing && drag == Drag.NONE;
		StillKey stillKey = idle ? new StillKey(key, colorsFor(quality), dither) : null;
		requestPreview(key, stillKey);

		Shown<StillKey> quantized = still;
		Shown<PreviewKey> shown = preview;
		boolean exact = stillKey != null && quantized != null && quantized.key().equals(stillKey);
		BufferedImage image = exact ? quantized.image() : shown == null ? null : shown.image();
		if (image != null) {
			Object interpolation = fit < 1 ? RenderingHints.VALUE_INTERPOLATION_BILINEAR
					: RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR;
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
			g.drawImage(image, frame.x, frame.y, frame.width, frame.height, null);
			g.setColor(BORDER);
			g.drawRect(frame.x - 1, frame.y - 1, frame.width + 1, frame.height + 1);
		} else {
			g.setFont(NeuUI.smallFont());
			g.setColor(DIM);
			String loading = "Loading preview…";
			g.drawString(loading, area.x + (area.width - g.getFontMetrics().stringWidth(loading)) / 2,
					area.y + area.height / 2);
		}

		g.setFont(Neu.font_small_bold.deriveFont(11f));
		chip(g, exact ? "OUTPUT PREVIEW" : "PREVIEW", area.x + 12, area.y + 12, exact ? ACCENT : MUTED);
		String size = ow + " × " + oh + (fit < 1 ? "  ·  shown at " + Math.round(fit * 100) + "%" : "");
		g.setFont(Neu.font_small.deriveFont(11f));
		int sizeWidth = g.getFontMetrics().stringWidth(size) + 16;
		chip(g, size, area.x + area.width - 12 - sizeWidth, area.y + 12, MUTED);

		if (area.contains(mouse)) {
			int r = 30;
			int cx = frame.x + frame.width / 2;
			int cy = frame.y + frame.height / 2;
			g.setColor(new Color(0, 0, 0, 150));
			g.fillOval(cx - r, cy - r, r * 2, r * 2);
			Icon icon = playing ? PAUSE_LARGE : PLAY_LARGE;
			icon.paintIcon(null, g, cx - icon.getIconWidth() / 2 + (playing ? 0 : 2), cy - icon.getIconHeight() / 2);
		}
		hit(area, this::togglePlay);
	}

	private void chip(Graphics2D g, String text, int x, int y, Color color) {
		FontMetrics fm = g.getFontMetrics();
		int w = fm.stringWidth(text) + 16;
		int h = fm.getHeight() + 6;
		g.setColor(new Color(0, 0, 0, 190));
		g.fillRoundRect(x, y, w, h, h, h);
		g.setColor(color);
		g.drawString(text, x + 8, y + 3 + fm.getAscent());
	}

	private void drawSidebar(Graphics2D g, Rectangle area, Point mouse) {
		int estimateHeight = 74;
		int togglesHeight = 24;
		int rows = 5;
		int rowHeight = Math.max(46, Math.min(62, (area.height - estimateHeight - togglesHeight - 16) / rows));
		int x = area.x;
		int y = area.y;
		int w = area.width;
		int half = (w - 12) / 2;

		sizeTrack = drawSlider(g, "Size", Math.round(sizeFactor * 100) + "%  ·  " + outputWidth() + " × " + outputHeight(),
				(sizeFactor - 0.1) / 0.9, Drag.SIZE, x, y, w, mouse);
		y += rowHeight;

		int fpsIndex = indexOf(FPS_OPTIONS, fps);
		drawSegmented(g, "Frame rate", fps + " fps", new String[] { "5", "10", "15", "20" }, fpsIndex,
				i -> fps = FPS_OPTIONS[i], x, y, w, mouse);
		y += rowHeight;

		int colors = colorsFor(quality);
		qualityTrack = drawSlider(g, "Quality", quality + "  ·  " + colors + " colors", (quality - 1) / 99.0, Drag.QUALITY,
				x, y, w, mouse);
		y += rowHeight;

		GifEncoder.Dither[] dithers = GifEncoder.Dither.values();
		String[] ditherLabels = Arrays.stream(dithers).map(d -> d.label).toArray(String[]::new);
		drawSegmented(g, "Dithering", null, ditherLabels, dither.ordinal(), i -> dither = dithers[i], x, y, w, mouse);
		y += rowHeight;

		drawSegmented(g, "Speed", null, SPEED_LABELS, indexOf(SPEED_OPTIONS, speed), i -> speed = SPEED_OPTIONS[i], x, y,
				half, mouse);
		drawSegmented(g, "Loop", null, new String[] { "Forever", "Once" }, loop ? 0 : 1, i -> loop = i == 0,
				x + half + 12, y, half, mouse);
		y += rowHeight;

		drawToggle(g, "Show pointer", showCursor, true, () -> showCursor = !showCursor, x, y, half, mouse);
		drawToggle(g, "Show clicks", showClicks, showCursor, () -> showClicks = !showClicks, x + half + 12, y, half,
				mouse);

		drawEstimate(g, new Rectangle(x, area.y + area.height - estimateHeight, w, estimateHeight));
	}

	private void drawLabel(Graphics2D g, String label, String value, int x, int y, int w) {
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		g.setColor(MUTED);
		g.drawString(label, x, y + fm.getAscent());
		if (value != null) {
			g.setColor(TEXT);
			g.drawString(value, x + w - fm.stringWidth(value), y + fm.getAscent());
		}
	}

	/** Returns the track's hit area. {@code position} is 0..1. */
	private Rectangle drawSlider(Graphics2D g, String label, String value, double position, Drag kind, int x, int y,
			int w, Point mouse) {
		drawLabel(g, label, value, x, y, w);
		int trackY = y + 34;
		int knobX = x + 8 + (int) Math.round(Math.max(0, Math.min(1, position)) * (w - 16));
		Rectangle area = new Rectangle(x, trackY - 12, w, 24);
		boolean active = drag == kind || area.contains(mouse);
		g.setColor(BORDER);
		g.fillRoundRect(x + 8, trackY - 2, w - 16, 4, 4, 4);
		g.setColor(ACCENT);
		g.fillRoundRect(x + 8, trackY - 2, knobX - x - 8, 4, 4, 4);
		int r = active ? 8 : 7;
		g.setColor(TEXT);
		g.fillOval(knobX - r, trackY - r, r * 2, r * 2);
		g.setColor(ACCENT);
		g.setStroke(new BasicStroke(2f));
		g.drawOval(knobX - r, trackY - r, r * 2, r * 2);
		hit(area, () -> drag = kind, Cursor.HAND_CURSOR);
		return area;
	}

	private void drawSegmented(Graphics2D g, String label, String value, String[] options, int selected,
			IntConsumer onSelect, int x, int y, int w, Point mouse) {
		drawLabel(g, label, value, x, y, w);
		Rectangle r = new Rectangle(x, y + 20, w, 30);
		g.setColor(PANEL);
		g.fill(NeuUI.round(r, NeuUI.CONTROL_ARC));
		g.setColor(BORDER);
		g.draw(NeuUI.outline(r, NeuUI.CONTROL_ARC));
		g.setFont(NeuUI.buttonFont());
		FontMetrics fm = g.getFontMetrics();
		// The selected pill slides between segments instead of jumping
		if (selected >= 0 && selected < options.length) {
			float segmentWidth = r.width / (float) options.length;
			float pillX = motion.glide("segment:" + label, r.x + selected * segmentWidth, 26f);
			Rectangle pill = new Rectangle(Math.round(pillX) + 3, r.y + 3, Math.round(segmentWidth) - 6, r.height - 6);
			g.setColor(NeuUI.accent());
			g.fill(NeuUI.round(pill, NeuUI.CONTROL_ARC - 4));
		}
		for (int i = 0; i < options.length; i++) {
			int left = r.x + i * r.width / options.length;
			int right = r.x + (i + 1) * r.width / options.length;
			Rectangle segment = new Rectangle(left, r.y, right - left, r.height);
			float hover = motion.hover("segment:" + label + ":" + i,
					motion.interactive() && i != selected && segment.contains(mouse));
			if (i == selected) {
				g.setColor(NeuUI.readableOn(NeuUI.accent()));
			} else {
				NeuUI.hoverFill(g, new Rectangle(segment.x + 3, segment.y + 3, segment.width - 6, segment.height - 6),
						hover);
				g.setColor(NeuUI.mix(MUTED, TEXT, hover));
			}
			g.drawString(options[i], segment.x + (segment.width - fm.stringWidth(options[i])) / 2,
					NeuUI.baseline(fm, (float) segment.getCenterY()));
			int index = i;
			hit(segment, () -> onSelect.accept(index));
		}
	}

	private void drawToggle(Graphics2D g, String label, boolean on, boolean enabled, Runnable toggle, int x, int y,
			int w, Point mouse) {
		Rectangle row = new Rectangle(x, y, w, 22);
		int box = 16;
		int by = y + (row.height - box) / 2;
		boolean lit = on && enabled;
		box = 18;
		by = y + (row.height - box) / 2;
		NeuUI.checkbox(g, new Rectangle(x, by, box, box), motion.glide("toggle:" + label, lit ? 1f : 0f, 22f),
				motion.hover("toggleHover:" + label, enabled && motion.interactive() && row.contains(mouse)));
		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		g.setColor(enabled ? TEXT : DIM);
		g.drawString(label, x + box + 8, y + (row.height + fm.getAscent() - fm.getDescent()) / 2);
		if (enabled) {
			hit(row, toggle);
		}
	}

	private void drawEstimate(Graphics2D g, Rectangle r) {
		NeuUI.card(g, r);

		GifRecording.Settings now = settings();
		boolean current = now.equals(estimatedFor) && estimateBytes >= 0;
		boolean working = now.equals(estimatingFor);
		g.setFont(NeuUI.smallFont());
		g.setColor(DIM);
		g.drawString(working ? "Estimating size… " + Math.round(estimateProgress * 100) + "%" : "Estimated size",
				r.x + 14, r.y + 22);

		String value = estimateBytes >= 0 ? formatBytes(estimateBytes) : "…";
		g.setFont(Neu.font_bold.deriveFont(22f));
		g.setColor(current ? TEXT : DIM);
		g.drawString(value, r.x + 14, r.y + 52);
		int valueWidth = g.getFontMetrics().stringWidth(value);
		if (current) {
			g.setFont(NeuUI.smallFont());
			g.setColor(MUTED);
			g.drawString(estimateFrames + " frames  ·  " + formatTime(Math.round((endMs - startMs) / speed)),
					r.x + 14 + valueWidth + 12, r.y + 51);
		}
		if (working) {
			int barWidth = (int) Math.round((r.width - 28) * estimateProgress);
			g.setColor(BORDER);
			g.fillRoundRect(r.x + 14, r.y + r.height - 10, r.width - 28, 3, 3, 3);
			g.setColor(ACCENT);
			g.fillRoundRect(r.x + 14, r.y + r.height - 10, barWidth, 3, 3, 3);
		}
	}

	private void drawTimeline(Graphics2D g, Rectangle area, Point mouse) {
		g.setColor(BORDER);
		g.drawLine(area.x, area.y, area.x + area.width, area.y);
		int left = area.x + PAD;
		int right = area.x + area.width - PAD;

		Rectangle play = new Rectangle(left, area.y + 12, 36, 30);
		float playHover = motion.hover("play", motion.interactive() && play.contains(mouse));
		NeuUI.button(g, play, null, null, NeuUI.ButtonStyle.SECONDARY, playHover, true);
		Icon icon = playing ? PAUSE_ICON : PLAY_ICON;
		icon.paintIcon(null, g, play.x + (play.width - icon.getIconWidth()) / 2 + (playing ? 0 : 1),
				play.y + (play.height - icon.getIconHeight()) / 2);
		hit(play, this::togglePlay);

		g.setFont(Neu.font_small.deriveFont(13f));
		FontMetrics fm = g.getFontMetrics();
		int baseline = play.y + (play.height + fm.getAscent() - fm.getDescent()) / 2;
		String now = formatTime(Math.round(playheadMs));
		g.setColor(TEXT);
		g.drawString(now, play.x + play.width + 14, baseline);
		int nowWidth = fm.stringWidth(now);
		g.setColor(DIM);
		g.drawString(" / " + formatTime(recording.durationMs), play.x + play.width + 14 + nowWidth, baseline);

		g.setFont(NeuUI.smallFont());
		fm = g.getFontMetrics();
		String clip = "GIF length " + formatTime(Math.round((endMs - startMs) / speed));
		g.setColor(MUTED);
		g.drawString(clip, right - fm.stringWidth(clip), baseline);
		String keys = "Space play  ·  I / O trim at playhead  ·  ← → step";
		int keysX = right - fm.stringWidth(clip) - 28 - fm.stringWidth(keys);
		if (keysX > play.x + play.width + 200) {
			g.setColor(DIM);
			g.drawString(keys, keysX, baseline);
		}

		Rectangle track = new Rectangle(left + HANDLE_WIDTH, area.y + 58, right - left - HANDLE_WIDTH * 2, TRACK_HEIGHT);
		trackArea = track;
		g.setColor(PANEL);
		g.fillRoundRect(track.x, track.y, track.width, track.height, 6, 6);
		drawFilmstrip(g, track);

		int inX = xAt(track, startMs);
		int outX = xAt(track, endMs);
		g.setColor(OUTSIDE_TRIM);
		g.fillRect(track.x, track.y, inX - track.x, track.height);
		g.fillRect(outX, track.y, track.x + track.width - outX, track.height);

		g.setColor(ACCENT);
		g.fillRect(inX, track.y - 2, outX - inX, 3);
		g.fillRect(inX, track.y + track.height - 1, outX - inX, 3);
		Rectangle inHandle = new Rectangle(inX - HANDLE_WIDTH, track.y - 2, HANDLE_WIDTH, track.height + 4);
		Rectangle outHandle = new Rectangle(outX, track.y - 2, HANDLE_WIDTH, track.height + 4);
		drawHandle(g, inHandle, drag == Drag.START || inHandle.contains(mouse));
		drawHandle(g, outHandle, drag == Drag.END || outHandle.contains(mouse));

		int px = xAt(track, playheadMs);
		g.setColor(TEXT);
		g.fillRect(px - 1, track.y - 8, 2, track.height + 16);
		g.fillOval(px - 5, track.y - 13, 10, 10);

		g.setFont(Neu.font_small.deriveFont(11f));
		fm = g.getFontMetrics();
		String in = formatTime(startMs);
		String out = formatTime(endMs);
		int labelY = track.y + track.height + 17;
		int inLabelX = Math.max(left, inX - HANDLE_WIDTH);
		int outLabelX = Math.min(right - fm.stringWidth(out), outX + HANDLE_WIDTH - fm.stringWidth(out));
		g.setColor(ACCENT);
		g.drawString(in, inLabelX, labelY);
		if (outLabelX > inLabelX + fm.stringWidth(in) + 8) {
			g.drawString(out, outLabelX, labelY);
		}

		// Handles first: where they overlap the track they win.
		hit(grow(inHandle, 6), () -> beginTrimDrag(Drag.START), Cursor.E_RESIZE_CURSOR);
		hit(grow(outHandle, 6), () -> beginTrimDrag(Drag.END), Cursor.E_RESIZE_CURSOR);
		hit(new Rectangle(track.x, track.y - 14, track.width, track.height + 22), () -> beginTrimDrag(Drag.PLAYHEAD),
				Cursor.HAND_CURSOR);
	}

	private void drawHandle(Graphics2D g, Rectangle r, boolean hot) {
		g.setColor(hot ? ACCENT.brighter() : ACCENT);
		g.fillRoundRect(r.x, r.y, r.width, r.height, 6, 6);
		g.setColor(BACKGROUND);
		int cx = r.x + r.width / 2;
		int cy = r.y + r.height / 2;
		g.fillRect(cx - 2, cy - 7, 1, 14);
		g.fillRect(cx + 1, cy - 7, 1, 14);
	}

	private void drawFilmstrip(Graphics2D g, Rectangle track) {
		double tileWidth = track.height * recording.width() / (double) recording.height();
		int count = Math.max(1, (int) Math.ceil(track.width / Math.max(8, tileWidth)));
		double scale = GifRecorder.displayScale(owner);
		int tileHeightPixels = Math.max(1, (int) Math.round(track.height * scale));
		int tileWidthPixels = Math.max(1, (int) Math.round(tileWidth * scale));
		requestThumbnails(count, tileWidthPixels, tileHeightPixels);

		BufferedImage[] tiles = thumbnails;
		if (tiles.length != count) {
			return;
		}
		Shape clip = g.getClip();
		g.clip(track);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		double step = track.width / (double) count;
		for (int i = 0; i < count; i++) {
			BufferedImage tile = tiles[i];
			if (tile != null) {
				int x = track.x + (int) Math.round(i * step);
				g.drawImage(tile, x, track.y, (int) Math.ceil(Math.max(step, tileWidth)), track.height, null);
			}
		}
		g.setClip(clip);
	}

	private void drawFooter(Graphics2D g, Rectangle area, Point mouse) {
		g.setColor(BORDER);
		g.drawLine(area.x, area.y, area.x + area.width, area.y);
		int right = area.x + area.width - PAD;
		int buttonHeight = 36;
		int buttonY = area.y + (area.height - buttonHeight) / 2;

		Rectangle save = new Rectangle(right - 140, buttonY, 140, buttonHeight);
		Rectangle discard = new Rectangle(save.x - 10 - 110, buttonY, 110, buttonHeight);
		String saveLabel = saving ? "Saving " + Math.round(saveProgress * 100) + "%" : "Save GIF";
		drawButton(g, save, saveLabel, true, mouse);
		boolean armed = System.currentTimeMillis() < discardArmedUntil;
		drawButton(g, discard, lastSaved != null ? "Close" : armed ? "Discard?" : "Discard",
				lastSaved != null ? NeuUI.ButtonStyle.SECONDARY
						: armed ? NeuUI.ButtonStyle.DANGER_FILLED : NeuUI.ButtonStyle.DANGER,
				mouse);
		hit(save, this::save);
		hit(discard, this::requestClose);

		g.setFont(NeuUI.smallFont());
		FontMetrics fm = g.getFontMetrics();
		int x = area.x + PAD;
		int line1 = area.y + 28;
		g.setColor(DIM);
		String label = "Save to  ";
		g.drawString(label, x, line1);
		int labelWidth = fm.stringWidth(label);
		String change = "Change…";
		int changeWidth = fm.stringWidth(change);
		int maxPath = discard.x - 24 - x - labelWidth - changeWidth - 14;
		String path = clipStart(fm, displayPath(new File(folder, fileName)), maxPath);
		g.setColor(TEXT);
		g.drawString(path, x + labelWidth, line1);
		int changeX = x + labelWidth + fm.stringWidth(path) + 14;
		Rectangle changeArea = new Rectangle(changeX - 4, line1 - fm.getAscent() - 4, changeWidth + 8, fm.getHeight() + 8);
		link(g, change, changeX, line1, changeArea.contains(mouse));
		hit(changeArea, this::chooseFile);

		int line2 = area.y + 50;
		String message = status;
		int statusMax = discard.x - 24 - x;
		File saved = lastSaved;
		String reveal = "Show in folder";
		if (saved != null && !statusError) {
			statusMax -= fm.stringWidth(reveal) + 14;
		}
		g.setColor(statusError ? NeuUI.DANGER : MUTED);
		String shownStatus = clipEnd(fm, message.isEmpty() ? "Enter saves  ·  Esc closes" : message, statusMax);
		if (message.isEmpty()) {
			g.setColor(DIM);
		}
		g.drawString(shownStatus, x, line2);
		if (saved != null && !statusError && !message.isEmpty()) {
			int revealX = x + fm.stringWidth(shownStatus) + 14;
			Rectangle revealArea = new Rectangle(revealX - 4, line2 - fm.getAscent() - 4, fm.stringWidth(reveal) + 8,
					fm.getHeight() + 8);
			link(g, reveal, revealX, line2, revealArea.contains(mouse));
			hit(revealArea, () -> FileBrowser.reveal(saved));
		}
	}

	private void link(Graphics2D g, String text, int x, int baseline, boolean hovered) {
		g.setColor(hovered ? ACCENT.brighter() : ACCENT);
		g.drawString(text, x, baseline);
		if (hovered) {
			g.fillRect(x, baseline + 2, g.getFontMetrics().stringWidth(text), 1);
		}
	}

	private void drawButton(Graphics2D g, Rectangle r, String label, boolean emphasized, Point mouse) {
		drawButton(g, r, label, emphasized ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.SECONDARY, mouse);
	}

	private void drawButton(Graphics2D g, Rectangle r, String label, NeuUI.ButtonStyle style, Point mouse) {
		NeuUI.button(g, r, label, style, motion.hover(NeuUI.key(label, r), motion.interactive() && r.contains(mouse)));
	}

	private void hit(Rectangle area, Runnable action) {
		hit(area, action, Cursor.HAND_CURSOR);
	}

	private void hit(Rectangle area, Runnable action, int cursor) {
		nextHits.add(new Hit(new Rectangle(area), action, cursor));
	}

	private static Rectangle grow(Rectangle r, int by) {
		Rectangle grown = new Rectangle(r);
		grown.grow(by, 0);
		return grown;
	}

	// ------------------------------------------------------------ playback and timeline

	private int xAt(Rectangle track, double timeMs) {
		return track.x + (int) Math.round(track.width * Math.max(0, Math.min(1, timeMs / recording.durationMs)));
	}

	private double timeAt(int x) {
		Rectangle track = trackArea;
		if (track.width <= 0) {
			return 0;
		}
		return Math.max(0, Math.min(1, (x - track.x) / (double) track.width)) * recording.durationMs;
	}

	private void advancePlayback() {
		long now = System.nanoTime();
		double elapsed = lastDrawNanos == 0 ? 0 : Math.min(100, (now - lastDrawNanos) / 1e6);
		lastDrawNanos = now;
		if (!playing || drag != Drag.NONE) {
			return;
		}
		double position = playheadMs;
		if (position < startMs || position >= endMs) {
			position = startMs;
		} else {
			position += elapsed * speed;
			if (position >= endMs) {
				position = startMs;
			}
		}
		playheadMs = position;
	}

	/** The sample on screen at the playhead, stepped at the output frame rate so choppiness shows. */
	private int displayedSample() {
		double position = Math.max(0, Math.min(recording.durationMs, playheadMs));
		if (position >= startMs && position < endMs) {
			double step = frameStepMs();
			position = startMs + Math.floor((position - startMs) / step) * step;
		}
		return recording.sampleAt(position);
	}

	private void togglePlay() {
		if (!playing && (playheadMs < startMs || playheadMs >= endMs - 1)) {
			playheadMs = startMs;
		}
		playing = !playing;
	}

	private void beginTrimDrag(Drag kind) {
		playing = false;
		drag = kind;
	}

	private void updateDrag(Point mouse) {
		Drag current = drag;
		if (current == Drag.NONE) {
			return;
		}
		if (!owner.getInputController().lmd) {
			drag = Drag.NONE; // the button went up somewhere we never heard about
			return;
		}
		switch (current) {
		case PLAYHEAD -> playheadMs = timeAt(mouse.x);
		case START -> {
			long value = Math.max(0, Math.min(endMs - MIN_CLIP_MS, Math.round(timeAt(mouse.x))));
			startMs = value;
			playheadMs = value;
		}
		case END -> {
			long value = Math.max(startMs + MIN_CLIP_MS, Math.min(recording.durationMs, Math.round(timeAt(mouse.x))));
			endMs = value;
			playheadMs = Math.max(startMs, value - 1);
		}
		case SIZE -> {
			Rectangle r = sizeTrack;
			double v = Math.max(0, Math.min(1, (mouse.x - r.x - 8) / (double) Math.max(1, r.width - 16)));
			sizeFactor = Math.max(0.1, Math.min(1, Math.round((0.1 + 0.9 * v) * 20) / 20.0));
		}
		case QUALITY -> {
			Rectangle r = qualityTrack;
			double v = Math.max(0, Math.min(1, (mouse.x - r.x - 8) / (double) Math.max(1, r.width - 16)));
			quality = 1 + (int) Math.round(v * 99);
		}
		default -> {
		}
		}
	}

	private void step(int direction, boolean bigStep) {
		playing = false;
		double step = bigStep ? 1000 : frameStepMs();
		double position = playheadMs;
		if (position >= startMs && position < endMs && !bigStep) {
			position = startMs + Math.floor((position - startMs) / step) * step;
		}
		playheadMs = Math.max(0, Math.min(recording.durationMs - 1, position + direction * step));
	}

	private void trimStartHere() {
		startMs = Math.max(0, Math.min(endMs - MIN_CLIP_MS, Math.round(playheadMs)));
	}

	private void trimEndHere() {
		endMs = Math.max(startMs + MIN_CLIP_MS, Math.min(recording.durationMs, Math.round(playheadMs)));
	}

	// ------------------------------------------------------------ background work

	private void requestPreview(PreviewKey key, StillKey stillKey) {
		if (key.equals(requestedPreview) && Objects.equals(stillKey, requestedStill)) {
			return;
		}
		requestedPreview = key;
		requestedStill = stillKey;
		// Only the newest request matters; older ones still queued are skipped.
		if (nextPreviewJob.getAndSet(() -> renderPreview(key, stillKey)) == null) {
			previewWorker.execute(() -> {
				Runnable job;
				while ((job = nextPreviewJob.getAndSet(null)) != null) {
					job.run();
				}
			});
		}
	}

	private void renderPreview(PreviewKey key, StillKey stillKey) {
		try {
			Shown<PreviewKey> shown = preview;
			BufferedImage frame;
			if (shown != null && shown.key().equals(key)) {
				frame = shown.image();
			} else {
				PreviewKey config = new PreviewKey(0, key.width(), key.height(), key.cursor(), key.clicks());
				if (previewComposer == null || !config.equals(previewComposerKey)) {
					previewComposer = new GifRecording.Composer(recording, key.width(), key.height(), key.cursor(),
							key.clicks());
					previewComposerKey = config;
				}
				previewComposer.compose(key.sample());
				frame = copy(previewComposer.image());
				preview = new Shown<>(key, frame);
			}
			Shown<StillKey> quantized = still;
			if (stillKey != null && (quantized == null || !quantized.key().equals(stillKey))) {
				int w = frame.getWidth();
				int h = frame.getHeight();
				int[] pixels = (int[]) frame.getRaster().getDataElements(0, 0, w, h, null);
				int[] reduced = GifEncoder.quantizeStill(pixels, w, h, stillKey.colors(), stillKey.dither());
				BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
				image.getRaster().setDataElements(0, 0, w, h, reduced);
				still = new Shown<>(stillKey, image);
			}
		} catch (RuntimeException e) {
			if (!isDestroyed()) {
				e.printStackTrace();
			}
		}
	}

	private void requestThumbnails(int count, int width, int height) {
		String key = count + ":" + width + "x" + height;
		if (key.equals(thumbnailsKey)) {
			return;
		}
		thumbnailsKey = key;
		thumbnailWorker.execute(() -> {
			if (!key.equals(thumbnailsKey)) {
				return;
			}
			try {
				GifRecording.Composer composer = new GifRecording.Composer(recording, width, height, false, false);
				BufferedImage[] tiles = new BufferedImage[count];
				for (int i = 0; i < count; i++) {
					if (!key.equals(thumbnailsKey) || isDestroyed()) {
						return;
					}
					composer.compose(recording.sampleAt((i + 0.5) * recording.durationMs / count));
					tiles[i] = copy(composer.image());
					thumbnails = tiles.clone();
				}
			} catch (RuntimeException e) {
				if (!isDestroyed()) {
					e.printStackTrace();
				}
			}
		});
	}

	private static BufferedImage copy(BufferedImage source) {
		BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
		copy.getRaster().setDataElements(0, 0, source.getRaster());
		return copy;
	}

	/** Re-encodes in the background a moment after the settings settle, for the size estimate. */
	private void updateEstimate() {
		GifRecording.Settings want = settings();
		long now = System.currentTimeMillis();
		if (!want.equals(wantedSettings)) {
			wantedSettings = want;
			wantedSince = now;
		}
		if (saving || drag != Drag.NONE || want.equals(estimatedFor) || want.equals(estimatingFor)
				|| now - wantedSince < ESTIMATE_DELAY_MS) {
			return;
		}
		int generation = encodeGeneration.incrementAndGet();
		estimatingFor = want;
		estimateProgress = 0;
		encodeWorker.execute(() -> {
			try {
				if (generation != encodeGeneration.get()) {
					return;
				}
				SizingStream out = new SizingStream(KEEP_ENCODED_LIMIT);
				int frames = recording.encode(want, out, p -> estimateProgress = p,
						() -> generation != encodeGeneration.get() || isDestroyed());
				if (frames < 0) {
					return;
				}
				estimateData = out.bytes();
				estimateBytes = out.size();
				estimateFrames = frames;
				estimatedFor = want;
			} catch (IOException | RuntimeException e) {
				if (!isDestroyed()) {
					e.printStackTrace();
					estimateBytes = -1;
					estimatedFor = want; // don't retry the same failing settings in a loop
				}
			} finally {
				if (want.equals(estimatingFor)) {
					estimatingFor = null;
				}
			}
		});
	}

	private synchronized void save() {
		if (saving) {
			return;
		}
		GifRecording.Settings settings = settings();
		File target = new File(folder, fileName);
		if (target.exists() && !pathChosen) {
			target = uniqueVariant(target);
			fileName = target.getName();
		}
		pathChosen = false;
		saving = true;
		saveProgress = 0;
		setStatus("Saving " + target.getName() + "…", false);
		encodeGeneration.incrementAndGet(); // stop any estimate; it picks up again afterwards
		estimatingFor = null;
		byte[] ready = settings.equals(estimatedFor) ? estimateData : null;
		File destination = target;
		encodeWorker.execute(() -> {
			File partial = new File(destination.getParentFile(), destination.getName() + ".part");
			try {
				Files.createDirectories(destination.getParentFile().toPath());
				if (ready != null) {
					Files.write(partial.toPath(), ready);
				} else {
					try (OutputStream out = new BufferedOutputStream(new FileOutputStream(partial), 1 << 16)) {
						recording.encode(settings, out, p -> saveProgress = p, () -> false);
					}
				}
				Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
				lastSaved = destination;
				setStatus("Saved " + destination.getName() + "  ·  " + formatBytes(destination.length()), false);
			} catch (IOException | RuntimeException e) {
				partial.delete();
				String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
				setStatus("Could not save the GIF: " + reason, true);
			} finally {
				saving = false;
			}
		});
	}

	private void chooseFile() {
		NeuFileChooser.save(owner, "Save GIF", new File(folder, fileName), chosen -> {
			if (!chosen.getName().toLowerCase(Locale.ROOT).endsWith(".gif")) {
				chosen = new File(chosen.getParentFile(), chosen.getName() + ".gif");
			}
			folder = chosen.getAbsoluteFile().getParentFile();
			fileName = chosen.getName();
			pathChosen = true;
		}, "gif");
	}

	private void setStatus(String message, boolean error) {
		status = message == null ? "" : message;
		statusError = error;
	}

	// ------------------------------------------------------------ closing

	private void requestClose() {
		long now = System.currentTimeMillis();
		if (lastSaved == null && !saving && now >= discardArmedUntil) {
			discardArmedUntil = now + DISCARD_CONFIRM_MS;
			setStatus("This recording hasn't been saved. Press Esc or Discard again to throw it away.", false);
			return;
		}
		close();
	}

	/** Plays the close animation; draw() destroys the editor once it has finished. */
	private void close() {
		motion.close();
	}

	@Override
	public void destroy() {
		if (destroyed) {
			return;
		}
		showing = false;
		owner.removeKeyListener(this);
		encodeGeneration.incrementAndGet();
		if (current == this) {
			current = null;
		}
		super.destroy();
		// Let any save finish, then free the frames once nothing can read them.
		Thread cleanup = new Thread(() -> {
			previewWorker.shutdownNow();
			thumbnailWorker.shutdownNow();
			try {
				previewWorker.awaitTermination(30, TimeUnit.SECONDS);
				thumbnailWorker.awaitTermination(30, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			encodeWorker.execute(recording::dispose);
			encodeWorker.shutdown();
		}, "gif-editor-cleanup");
		cleanup.setDaemon(true);
		cleanup.start();
	}

	// ------------------------------------------------------------ input

	private Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new Point((int) mouse.x, (int) mouse.y);
	}

	@Override
	public void think(Float delta) {
		if (!showing) {
			return;
		}
		Point mouse = localMouse();
		int cursor = drag == Drag.START || drag == Drag.END ? Cursor.E_RESIZE_CURSOR : Cursor.DEFAULT_CURSOR;
		if (drag == Drag.NONE) {
			for (Hit hit : hits) {
				if (hit.area().contains(mouse)) {
					cursor = hit.cursor();
					break;
				}
			}
		}
		hoverCursor = cursor == Cursor.HAND_CURSOR ? graphicsPanel.getHand()
				: cursor == Cursor.DEFAULT_CURSOR ? graphicsPanel.getDef() : Cursor.getPredefinedCursor(cursor);
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!showing || button != ButtonType.LEFT || !motion.interactive()) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		for (Hit hit : hits) {
			if (hit.area().contains(local.x, local.y)) {
				hit.action().run();
				return;
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			drag = Drag.NONE;
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void keyPressed(KeyEvent event) {
		if (!showing || motion.isClosing()) {
			return;
		}
		boolean command = event.isMetaDown() || event.isControlDown();
		switch (event.getKeyCode()) {
		case KeyEvent.VK_SPACE -> {
			if (!command) {
				togglePlay();
			}
		}
		case KeyEvent.VK_LEFT -> step(-1, event.isShiftDown());
		case KeyEvent.VK_RIGHT -> step(1, event.isShiftDown());
		case KeyEvent.VK_HOME -> playheadMs = startMs;
		case KeyEvent.VK_END -> playheadMs = Math.max(startMs, endMs - 1);
		case KeyEvent.VK_I -> trimStartHere();
		case KeyEvent.VK_O -> trimEndHere();
		case KeyEvent.VK_ENTER -> save();
		case KeyEvent.VK_S -> {
			if (command) {
				save();
			}
		}
		case KeyEvent.VK_ESCAPE -> requestClose();
		default -> {
			return;
		}
		}
		event.consume();
	}

	@Override
	public void keyTyped(KeyEvent event) {
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	// ------------------------------------------------------------ formatting

	/** m:ss.t, e.g. 0:12.4. */
	static String formatTime(long ms) {
		long tenths = Math.max(0, ms) / 100;
		return String.format(Locale.ROOT, "%d:%02d.%d", tenths / 600, tenths / 10 % 60, tenths % 10);
	}

	static String formatBytes(long bytes) {
		if (bytes < 1024) {
			return bytes + " B";
		}
		if (bytes < 1024 * 1024) {
			return Math.round(bytes / 1024.0) + " KB";
		}
		return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
	}

	private static String defaultFileName() {
		return "neu-" + LocalDateTime.now().format(FILE_STAMP) + ".gif";
	}

	private static File uniqueVariant(File file) {
		String name = file.getName();
		String base = name.toLowerCase(Locale.ROOT).endsWith(".gif") ? name.substring(0, name.length() - 4) : name;
		for (int i = 2;; i++) {
			File candidate = new File(file.getParentFile(), base + "-" + i + ".gif");
			if (!candidate.exists()) {
				return candidate;
			}
		}
	}

	private static String displayPath(File file) {
		String path = file.getAbsolutePath();
		String home = System.getProperty("user.home");
		if (home != null && !home.isEmpty() && path.startsWith(home + File.separator)) {
			return "~" + path.substring(home.length());
		}
		return path;
	}

	/** Shortens from the front so the file name stays visible. */
	private static String clipStart(FontMetrics fm, String text, int maxWidth) {
		if (fm.stringWidth(text) <= maxWidth) {
			return text;
		}
		int start = 0;
		while (start < text.length() && fm.stringWidth("…" + text.substring(start)) > maxWidth) {
			start++;
		}
		return "…" + text.substring(start);
	}

	private static String clipEnd(FontMetrics fm, String text, int maxWidth) {
		if (fm.stringWidth(text) <= maxWidth) {
			return text;
		}
		int end = text.length();
		while (end > 0 && fm.stringWidth(text.substring(0, end) + "…") > maxWidth) {
			end--;
		}
		return text.substring(0, end) + "…";
	}

	private static int indexOf(int[] values, int value) {
		for (int i = 0; i < values.length; i++) {
			if (values[i] == value) {
				return i;
			}
		}
		return -1;
	}

	private static int indexOf(double[] values, double value) {
		for (int i = 0; i < values.length; i++) {
			if (values[i] == value) {
				return i;
			}
		}
		return -1;
	}

	/** Counts what is written and keeps it while it stays under a limit. */
	private static final class SizingStream extends OutputStream {
		private final int limit;
		private ByteArrayOutputStream kept = new ByteArrayOutputStream(1 << 20);
		private long size;

		SizingStream(int limit) {
			this.limit = limit;
		}

		@Override
		public void write(int b) {
			size++;
			if (kept != null) {
				kept.write(b);
				trim();
			}
		}

		@Override
		public void write(byte[] b, int off, int len) {
			size += len;
			if (kept != null) {
				kept.write(b, off, len);
				trim();
			}
		}

		private void trim() {
			if (kept.size() > limit) {
				kept = null;
			}
		}

		long size() {
			return size;
		}

		byte[] bytes() {
			return kept == null ? null : kept.toByteArray();
		}
	}
}
