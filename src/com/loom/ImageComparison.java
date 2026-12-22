package com.loom;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.image.BufferedImage;
import java.util.List;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.Timer;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.media.Video;
import com.loom.gui.SynchronizedVideoPlayback;
import com.loom.gui.SynchronizedVideoPlayback.FramePair;

/**
 * Standalone split-view image/video comparison window.
 * <p>
 * Video frames are supplied by
 * {@link com.jinteractive.gui.neo.NeoVideoPlayer}, so file-backed videos are
 * decoded asynchronously instead of being pulled through {@link Video#getFrames()}
 * on the Swing event thread.
 */
public class ImageComparison extends JFrame {

	private static final long serialVersionUID = 1L;
	private static final int MAX_DISPLAY_SIZE = 1500;
	private static final int PLAYBACK_TIMER_DELAY_MS = 16;

	private BufferedImage leftImage;
	private BufferedImage rightImage;
	private Video leftVideo;
	private Video rightVideo;
	private SynchronizedVideoPlayback videoPlayback;
	private GraphicsPanel playbackHost;
	private Timer playbackTimer;
	private long lastPlaybackTickNanos;
	private int splitPosition;
	private JPanel imagePanel;
	public static ImageComparisonCapture callback;

	// Static fields to track the last comparison inputs (for callback access)
	public static Video lastLeftVideo;
	public static Video lastRightVideo;
	public static BufferedImage lastLeftImage;
	public static BufferedImage lastRightImage;
	/**
	 * Set before constructing to show one side at a time: clicking the picture swaps
	 * sides instead of dragging a split bar. Also read by {@link #callback} hosts.
	 */
	public static boolean lastClickToToggle;

	private boolean clickToToggle;
	private boolean showingRight;

	/** Use the host viewer directly so hosted graphs never construct the standalone window. */
	public static void showComparison(BufferedImage left, Video leftClip, BufferedImage right, Video rightClip) {
		ImageComparisonCapture host = callback;
		if (host != null) {
			lastLeftImage = left;
			lastRightImage = right;
			lastLeftVideo = leftClip;
			lastRightVideo = rightClip;
			BufferedImage a = leftClip == null ? left : firstFrame(leftClip);
			BufferedImage b = rightClip == null ? right : firstFrame(rightClip);
			if (a != null && b != null) host.capture(a, b);
		} else if (leftClip != null && rightClip != null) new ImageComparison(leftClip, rightClip);
		else if (leftClip != null) new ImageComparison(leftClip, right);
		else if (rightClip != null) new ImageComparison(left, rightClip);
		else new ImageComparison(left, right);
	}

	public ImageComparison(BufferedImage left, BufferedImage right) throws IllegalArgumentException {
		if (left == null || right == null) {
			throw new IllegalArgumentException("Both images must be non-null");
		}
		lastLeftImage = left;
		lastRightImage = right;
		lastLeftVideo = null;
		lastRightVideo = null;

		if (callback != null) {
			callback.capture(left, right);
			return;
		}

		this.leftImage = left;
		this.rightImage = right;
		initialize();
	}

	public ImageComparison(Video left, Video right) throws IllegalArgumentException {
		if (left == null || right == null) {
			throw new IllegalArgumentException("Both videos must be non-null");
		}
		lastLeftVideo = left;
		lastRightVideo = right;
		lastLeftImage = null;
		lastRightImage = null;

		if (callback != null) {
			captureFirstFrames(left, right);
			return;
		}

		this.leftVideo = left;
		this.rightVideo = right;
		initialize();
	}

	public ImageComparison(BufferedImage left, Video right) throws IllegalArgumentException {
		if (left == null || right == null) {
			throw new IllegalArgumentException("Both left image and right video must be non-null");
		}
		lastLeftImage = left;
		lastRightVideo = right;
		lastLeftVideo = null;
		lastRightImage = null;

		if (callback != null) {
			BufferedImage rightFrame = firstFrame(right);
			if (rightFrame != null) {
				callback.capture(left, rightFrame);
			}
			return;
		}

		this.leftImage = left;
		this.rightVideo = right;
		initialize();
	}

	public ImageComparison(Video left, BufferedImage right) throws IllegalArgumentException {
		if (left == null || right == null) {
			throw new IllegalArgumentException("Both left video and right image must be non-null");
		}
		lastLeftVideo = left;
		lastRightImage = right;
		lastLeftImage = null;
		lastRightVideo = null;

		if (callback != null) {
			BufferedImage leftFrame = firstFrame(left);
			if (leftFrame != null) {
				callback.capture(leftFrame, right);
			}
			return;
		}

		this.leftVideo = left;
		this.rightImage = right;
		initialize();
	}

	private static void captureFirstFrames(Video left, Video right) {
		BufferedImage leftFrame = firstFrame(left);
		BufferedImage rightFrame = firstFrame(right);
		if (leftFrame != null && rightFrame != null) {
			callback.capture(leftFrame, rightFrame);
		}
	}

	private static BufferedImage firstFrame(Video video) {
		List<BufferedImage> frames = video.getFrames();
		return frames != null && !frames.isEmpty() ? frames.get(0) : null;
	}

	private void initialize() {
		setTitle("Image Comparison");
		setResizable(false);
		setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
		clickToToggle = lastClickToToggle;

		int largerWidth = Math.max(contentWidth(leftImage, leftVideo), contentWidth(rightImage, rightVideo));
		int largerHeight = Math.max(contentHeight(leftImage, leftVideo), contentHeight(rightImage, rightVideo));
		if (largerWidth <= 0 || largerHeight <= 0) {
			throw new IllegalStateException("Cannot determine dimensions: both sides must have valid content");
		}

		double scaleFactor = Math.min(1.0,
				Math.min((double) MAX_DISPLAY_SIZE / largerWidth, (double) MAX_DISPLAY_SIZE / largerHeight));
		final int displayWidth = Math.max(1, (int) Math.round(largerWidth * scaleFactor));
		final int displayHeight = Math.max(1, (int) Math.round(largerHeight * scaleFactor));
		splitPosition = displayWidth / 2;

		initializeVideoPlayback(displayWidth, displayHeight);

		imagePanel = new JPanel() {
			private static final long serialVersionUID = 1L;

			@Override
			protected void paintComponent(Graphics graphics) {
				super.paintComponent(graphics);
				Graphics2D g2d = (Graphics2D) graphics.create();
				try {
					FramePair videoFrames = videoPlayback == null ? null : videoPlayback.getFrames();
					BufferedImage leftFrame = leftImage != null ? leftImage
							: videoFrames == null ? null : videoFrames.getLeft();
					BufferedImage rightFrame = rightImage != null ? rightImage
							: videoFrames == null ? null : videoFrames.getRight();
					g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
							RenderingHints.VALUE_INTERPOLATION_BILINEAR);
					if (clickToToggle) {
						drawClippedFrame(g2d, showingRight ? rightFrame : leftFrame, 0, displayWidth, displayWidth,
								displayHeight);
						return;
					}
					drawClippedFrame(g2d, leftFrame, 0, splitPosition, displayWidth, displayHeight);
					drawClippedFrame(g2d, rightFrame, splitPosition, displayWidth, displayWidth,
							displayHeight);

					g2d.setColor(Color.RED);
					g2d.drawLine(splitPosition, 0, splitPosition, displayHeight);
				} finally {
					g2d.dispose();
				}
			}
		};

		imagePanel.addMouseMotionListener(new MouseMotionAdapter() {
			@Override
			public void mouseMoved(MouseEvent event) {
				if (clickToToggle) {
					imagePanel.setCursor(java.awt.Cursor.getPredefinedCursor(
							overShownFrame(event, displayWidth, displayHeight) ? java.awt.Cursor.HAND_CURSOR
									: java.awt.Cursor.DEFAULT_CURSOR));
					return;
				}
				setSplitPosition(event.getX(), displayWidth);
			}

			@Override
			public void mouseDragged(MouseEvent event) {
				if (!clickToToggle) {
					setSplitPosition(event.getX(), displayWidth);
				}
			}
		});

		imagePanel.addMouseListener(new MouseAdapter() {
			@Override
			public void mousePressed(MouseEvent event) {
				if (clickToToggle && event.getButton() == MouseEvent.BUTTON1
						&& overShownFrame(event, displayWidth, displayHeight)) {
					showingRight = !showingRight;
					imagePanel.repaint();
				}
			}

			@Override
			public void mouseClicked(MouseEvent event) {
				if (!clickToToggle && event.getButton() == MouseEvent.BUTTON1 && hasVideoPlayer()) {
					togglePlayback();
				}
			}
		});

		imagePanel.addMouseWheelListener(event -> scrubPlayers(-event.getWheelRotation()));
		imagePanel.setToolTipText(clickToToggle ? "Click the image to switch between left and right; scroll to seek"
				: "Move the pointer to adjust the split; click to play/pause both; scroll to seek both");
		imagePanel.setPreferredSize(new Dimension(displayWidth, displayHeight));
		add(imagePanel);

		startPlaybackTimer();
		pack();
		setLocationRelativeTo(null);
		setVisible(true);
	}

	/** True when the event is over the visible picture itself, not the letterbox around it. */
	private boolean overShownFrame(MouseEvent event, int width, int height) {
		BufferedImage frame;
		if (showingRight ? rightImage != null : leftImage != null) {
			frame = showingRight ? rightImage : leftImage;
		} else {
			FramePair frames = videoPlayback == null ? null : videoPlayback.getFrames();
			frame = frames == null ? null : showingRight ? frames.getRight() : frames.getLeft();
		}
		if (frame == null) {
			return false;
		}
		double scale = Math.min((double) width / Math.max(1, frame.getWidth()),
				(double) height / Math.max(1, frame.getHeight()));
		int drawWidth = Math.max(1, (int) Math.round(frame.getWidth() * scale));
		int drawHeight = Math.max(1, (int) Math.round(frame.getHeight() * scale));
		int x = (width - drawWidth) / 2;
		int y = (height - drawHeight) / 2;
		return event.getX() >= x && event.getX() < x + drawWidth && event.getY() >= y && event.getY() < y + drawHeight;
	}

	private void setSplitPosition(int x, int width) {
		splitPosition = Math.max(0, Math.min(width, x));
		imagePanel.repaint();
	}

	private static int contentWidth(BufferedImage image, Video video) {
		return image != null ? image.getWidth() : video != null ? video.getWidth() : 0;
	}

	private static int contentHeight(BufferedImage image, Video video) {
		return image != null ? image.getHeight() : video != null ? video.getHeight() : 0;
	}

	private void initializeVideoPlayback(int displayWidth, int displayHeight) {
		if (leftVideo == null && rightVideo == null) {
			return;
		}

		playbackHost = createPlaybackHost();
		videoPlayback = new SynchronizedVideoPlayback(playbackHost, playbackHost.getCamera(), leftVideo, rightVideo,
				displayWidth, displayHeight);
	}

	private GraphicsPanel createPlaybackHost() {
		return new GraphicsPanel(60) {
			private static final long serialVersionUID = 1L;

			@Override
			public void init() {
			}

			@Override
			public void drawGui(Graphics2D graphics) {
			}

			@Override
			public void draw(Graphics2D graphics) {
			}

			@Override
			public void update(float delta) {
			}

			@Override
			public void onMouseDrag(ButtonType button) {
			}
		};
	}

	private void startPlaybackTimer() {
		if (!hasVideoPlayer()) {
			return;
		}
		lastPlaybackTickNanos = System.nanoTime();
		playbackTimer = new Timer(PLAYBACK_TIMER_DELAY_MS, event -> {
			long now = System.nanoTime();
			float delta = (float) ((now - lastPlaybackTickNanos) / 1_000_000_000.0);
			lastPlaybackTickNanos = now;
			videoPlayback.update(delta);
			imagePanel.repaint();
		});
		playbackTimer.start();
	}

	private boolean hasVideoPlayer() {
		return videoPlayback != null;
	}

	private void togglePlayback() {
		if (videoPlayback != null) {
			videoPlayback.togglePlaying();
		}
	}

	private void scrubPlayers(int frameDelta) {
		if (videoPlayback != null) {
			videoPlayback.seekByFrames(frameDelta);
		}
	}

	private static void drawClippedFrame(Graphics2D graphics, BufferedImage frame, int clipStart, int clipEnd,
			int width, int height) {
		if (frame == null || clipEnd <= clipStart) {
			return;
		}

		Shape oldClip = graphics.getClip();
		graphics.clipRect(clipStart, 0, clipEnd - clipStart, height);
		double scale = Math.min((double) width / Math.max(1, frame.getWidth()),
				(double) height / Math.max(1, frame.getHeight()));
		int drawWidth = Math.max(1, (int) Math.round(frame.getWidth() * scale));
		int drawHeight = Math.max(1, (int) Math.round(frame.getHeight() * scale));
		int x = (width - drawWidth) / 2;
		int y = (height - drawHeight) / 2;
		graphics.drawImage(frame, x, y, drawWidth, drawHeight, null);
		graphics.setClip(oldClip);
	}

	@Override
	public void dispose() {
		if (playbackTimer != null) {
			playbackTimer.stop();
			playbackTimer = null;
		}
		if (videoPlayback != null) {
			videoPlayback.destroy();
			videoPlayback = null;
		}
		if (playbackHost != null) {
			playbackHost.stop();
			playbackHost = null;
		}
		super.dispose();
	}
}
