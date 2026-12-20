package com.loom.graph.nodes;

import java.io.File;
import java.io.IOException;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.Equirectangular360Display;
import com.jinteractive.gui.neo.NeoVideoPlayer;

public class UiEquirectangular360Node extends BaseUINode {
    {
        nodeDescription = "Creates an interactive 360-degree viewer for an equirectangular image or video, with drag/scroll yaw, pitch, and field-of-view controls. Supports video looping/muting and publishes camera state and playback events.";
    }

	private static final List<File> temporaryFiles = new ArrayList<>();
	private File currentTempFile;

	static {
		Runtime.getRuntime().addShutdownHook(new Thread(UiEquirectangular360Node::cleanupAllTempFiles));
	}

	public UiEquirectangular360Node(Graph graph) {
		super(graph, false);

		addAttribute(new Attribute(this, BufferedImage.class, "image", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "video", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "yaw", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "pitch", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "fov", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "drag-sensitivity", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "scroll-sensitivity", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "min-fov", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "max-fov", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "invert-y", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "loop", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "muted", IOState.INPUT, false));

		addAttribute(new Attribute(this, Number.class, "current-yaw", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "current-pitch", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "current-fov", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onReplay", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onPlay", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onStop", IOState.OUTPUT, false));

		setAttributeValue("width", 800);
		setAttributeValue("height", 450);
		setAttributeValue("yaw", 0.0);
		setAttributeValue("pitch", 0.0);
		setAttributeValue("fov", 90.0);
		setAttributeValue("drag-sensitivity", 0.18);
		setAttributeValue("scroll-sensitivity", 2.0);
		setAttributeValue("min-fov", 20.0);
		setAttributeValue("max-fov", 120.0);
		setAttributeValue("invert-y", false);
		setAttributeValue("loop", true);
		setAttributeValue("muted", false);
	}

	@Override
	public void execute() {
		NeoVideoPlayer videoPlayer = null;
		try {
			cleanupCurrentTempFile();

			BufferedImage initialImage = getAttributeValueAs("image", BufferedImage.class);
			int width = (int) getNumberOrDefault("width", 800);
			int height = (int) getNumberOrDefault("height", 450);

			double yaw = getNumberOrDefault("yaw", 0.0);
			double pitch = getNumberOrDefault("pitch", 0.0);
			double fov = getNumberOrDefault("fov", 90.0);
			double dragSensitivity = getNumberOrDefault("drag-sensitivity", 0.18);
			double scrollSensitivity = getNumberOrDefault("scroll-sensitivity", 2.0);
			double minFov = getNumberOrDefault("min-fov", 20.0);
			double maxFov = getNumberOrDefault("max-fov", 120.0);
			boolean invertY = Boolean.TRUE.equals(getAttributeValueAs("invert-y", Boolean.class));
			boolean loop = Boolean.TRUE.equals(getAttributeValueAs("loop", Boolean.class));
			boolean muted = Boolean.TRUE.equals(getAttributeValueAs("muted", Boolean.class));
			String videoPath = resolveVideoPath(getAttribute("video").getValue());

			if (videoPath != null && !videoPath.isEmpty()) {
				videoPlayer = new NeoVideoPlayer(getCamera(), videoPath);
				// NeoVideoPlayer auto-adds itself as a display; remove it because we only
				// use it as an offscreen frame source for the 360 projection.
				getGraphicsPanel().removeDisplay(videoPlayer);
				videoPlayer.visible = false;
				videoPlayer.hoverable = false;
				videoPlayer.focusable = false;
				videoPlayer.setLooping(loop);
				videoPlayer.setAudioEnabled(!muted);
				videoPlayer.setOnReplayCallback(() -> pulseOutput("onReplay"));
				videoPlayer.setOnPlayCallback(() -> pulseOutput("onPlay"));
				videoPlayer.setOnStopCallback(() -> pulseOutput("onStop"));
				videoPlayer.play();

				// Prime an initial frame so the 360 display does not start in a null/gray state.
				BufferedImage seededFrame = videoPlayer.getCurrentFrame();
				if (seededFrame == null) {
					videoPlayer.think(1.0f / 60.0f);
					seededFrame = videoPlayer.getCurrentFrame();
				}
				if (seededFrame != null) {
					initialImage = seededFrame;
				}
			}

			Equirectangular360Display display = new Equirectangular360Display(getGraphicsPanel(), width, height,
					initialImage) {
				@Override
				public void think(Float delta) {
					super.think(delta);
					UiEquirectangular360Node.this.setAttributeValue("current-yaw", getYawDeg());
					UiEquirectangular360Node.this.setAttributeValue("current-pitch", getPitchDeg());
					UiEquirectangular360Node.this.setAttributeValue("current-fov", getFovDeg());
				}
			};

			display.setMinFovDeg(minFov);
			display.setMaxFovDeg(maxFov);
			display.setFovDeg(fov);
			display.setYawDeg(yaw);
			display.setPitchDeg(pitch);
			display.setDragSensitivity(dragSensitivity);
			display.setScrollSensitivity(scrollSensitivity);
			display.setInvertY(invertY);

			setAttributeValue("current-yaw", yaw);
			setAttributeValue("current-pitch", pitch);
			setAttributeValue("current-fov", fov);

			getGraph().createdDisplays.add(display);
			setUIOutput(display);
			super.execute();

			BufferedImage lastImage = initialImage;
			double lastYawInput = yaw;
			double lastPitchInput = pitch;
			double lastFovInput = fov;
			long lastTickNanos = System.nanoTime();

			while (getGraph().isRunning && !display.isDestroyed()) {
				long nowNanos = System.nanoTime();
				float deltaSeconds = (float) ((nowNanos - lastTickNanos) / 1_000_000_000.0);
				lastTickNanos = nowNanos;

				BufferedImage nextImage = getAttributeValueAs("image", BufferedImage.class);
				if (videoPlayer != null && !videoPlayer.isDestroyed()) {
					videoPlayer.setLooping(Boolean.TRUE.equals(getAttributeValueAs("loop", Boolean.class)));
					boolean nextMuted = Boolean.TRUE.equals(getAttributeValueAs("muted", Boolean.class));
					videoPlayer.setAudioEnabled(!nextMuted);
					videoPlayer.think(deltaSeconds);
					BufferedImage currentVideoFrame = videoPlayer.getCurrentFrame();
					if (currentVideoFrame != null) {
						nextImage = currentVideoFrame;
					}
				}

				if (nextImage != lastImage) {
					display.setImage(nextImage);
					lastImage = nextImage;
				}

				int nextWidth = (int) getNumberOrDefault("width", 800);
				int nextHeight = (int) getNumberOrDefault("height", 450);
				display.setViewportSize(nextWidth, nextHeight);

				double nextMinFov = getNumberOrDefault("min-fov", 20.0);
				double nextMaxFov = getNumberOrDefault("max-fov", 120.0);
				display.setMinFovDeg(nextMinFov);
				display.setMaxFovDeg(nextMaxFov);
				display.setDragSensitivity(getNumberOrDefault("drag-sensitivity", 0.18));
				display.setScrollSensitivity(getNumberOrDefault("scroll-sensitivity", 2.0));
				display.setInvertY(Boolean.TRUE.equals(getAttributeValueAs("invert-y", Boolean.class)));

				double nextYawInput = getNumberOrDefault("yaw", 0.0);
				double nextPitchInput = getNumberOrDefault("pitch", 0.0);
				double nextFovInput = getNumberOrDefault("fov", 90.0);

				if (Math.abs(nextYawInput - lastYawInput) > 0.000001) {
					display.setYawDeg(nextYawInput);
					lastYawInput = nextYawInput;
				}
				if (Math.abs(nextPitchInput - lastPitchInput) > 0.000001) {
					display.setPitchDeg(nextPitchInput);
					lastPitchInput = nextPitchInput;
				}
				if (Math.abs(nextFovInput - lastFovInput) > 0.000001) {
					display.setFovDeg(nextFovInput);
					lastFovInput = nextFovInput;
				}

				Thread.sleep(16);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			e.printStackTrace();
		} finally {
			if (videoPlayer != null) {
				videoPlayer.destroy();
			}
			cleanupCurrentTempFile();
		}
	}

	private double getNumberOrDefault(String label, double fallback) {
		Number value = getAttributeValueAs(label, Number.class);
		return value != null ? value.doubleValue() : fallback;
	}

	private String resolveVideoPath(Object videoInput) throws IOException {
		if (videoInput instanceof String) {
			String path = (String) videoInput;
			return new File(path).exists() ? path : null;
		}
		if (videoInput instanceof File) {
			File file = (File) videoInput;
			return file.exists() ? file.getAbsolutePath() : null;
		}
		if (videoInput instanceof Video) {
			Video video = (Video) videoInput;
			String sourcePath = video.getSourcePath();
			if (sourcePath != null && new File(sourcePath).exists()) {
				return sourcePath;
			}
			return saveVideoToTempFile(video);
		}
		return null;
	}

	private String saveVideoToTempFile(Video video) throws IOException {
		try {
			currentTempFile = File.createTempFile("ui_360_video_node_", ".mp4");
			currentTempFile.deleteOnExit();
			synchronized (temporaryFiles) {
				temporaryFiles.add(currentTempFile);
			}
			video.saveToFile(currentTempFile.getAbsolutePath());
			return currentTempFile.getAbsolutePath();
		} catch (IOException e) {
			if (currentTempFile != null) {
				currentTempFile.delete();
				currentTempFile = null;
			}
			throw new IOException("Failed to save video to temporary file: " + e.getMessage(), e);
		}
	}

	private void cleanupCurrentTempFile() {
		if (currentTempFile != null && currentTempFile.exists()) {
			try {
				currentTempFile.delete();
				synchronized (temporaryFiles) {
					temporaryFiles.remove(currentTempFile);
				}
			} catch (Exception ignored) {
			}
			currentTempFile = null;
		}
	}

	private static void cleanupAllTempFiles() {
		synchronized (temporaryFiles) {
			for (File tempFile : new ArrayList<>(temporaryFiles)) {
				if (tempFile != null && tempFile.exists()) {
					try {
						tempFile.delete();
					} catch (Exception ignored) {
					}
				}
			}
			temporaryFiles.clear();
		}
	}

	private void pulseOutput(String label) {
		setAttributeValue(label, true);
		new Thread(() -> {
			try {
				Thread.sleep(100);
				setAttributeValue(label, null);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}).start();
	}

	@Override
	public void reset() {
		cleanupCurrentTempFile();
		super.reset();
	}
}
