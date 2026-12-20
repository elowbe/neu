package com.loom.graph.nodes;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoVideoPlayer;

public class UiVideoNode extends BaseUINode {
    {
        nodeDescription = "Creates a video-player UI from a Video, File, or file path, using a temporary encoded file when necessary. Supports looping/muting and publishes replay/play/stop event pulses.";
    }

	private static final List<File> temporaryFiles = new ArrayList<>();
	private File currentTempFile;

	static {
		// Add shutdown hook to clean up all temporary files when the program ends
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			cleanupAllTempFiles();
		}));
	}

	public UiVideoNode(Graph graph) {
		super(graph, false); // false because no need for default-value
		addAttribute(new Attribute(this, Object.class, "video", IOState.INPUT, false)); // Accept Video, File, or String
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "loop", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "muted", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onReplay", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onPlay", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onStop", IOState.OUTPUT, false));
		getAttribute("width").setValue(640);
		getAttribute("height").setValue(360);
		getAttribute("loop").setValue(true);
		getAttribute("muted").setValue(false); // Audio on by default
	}

	@Override
	public void execute() {
		try {
			// Clean up previous temporary file if it exists
			cleanupCurrentTempFile();

			int swidth = getAttribute("width").getValue() instanceof Number
					? ((Number) getAttribute("width").getValue()).intValue()
					: 256;
			int sheight = getAttribute("height").getValue() instanceof Number
					? ((Number) getAttribute("height").getValue()).intValue()
					: 256;
			Object videoInput = getAttribute("video").getValue();
			String videoPath = null;

			// Handle different input types
			if (videoInput instanceof String) {
				// Direct file path
				String pathStr = (String) videoInput;
				if (new File(pathStr).exists()) {
					videoPath = pathStr;
				}
			} else if (videoInput instanceof File) {
				// File object
				File file = (File) videoInput;
				if (file.exists()) {
					videoPath = file.getAbsolutePath();
				}
			} else if (videoInput instanceof Video) {
				// Video object - check if has source path first, then create temp file if
				// needed
				Video myVideo = (Video) videoInput;
				if (myVideo.canStreamOriginal() && myVideo.getSourcePath() != null
						&& new File(myVideo.getSourcePath()).isFile()) {
					videoPath = myVideo.getSourcePath();
				} else {
					// Save video to temporary file
					videoPath = saveVideoToTempFile(myVideo);
				}
			}

			NeoVideoPlayer videoPlayer = new NeoVideoPlayer(getCamera(), videoPath) {
				@Override
				public void destroy() {
					super.destroy();
				}
			};
			
			getGraph().createdDisplays.add(videoPlayer);

			// Set up replay callback
			videoPlayer.setOnReplayCallback(() -> {
				getAttribute("onReplay").setValue(true);
				// Reset the attribute after a short delay to allow for edge triggering
				new Thread(() -> {
					try {
						Thread.sleep(100);
						getAttribute("onReplay").setValue(null);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				}).start();
			});

			// Set up play callback
			videoPlayer.setOnPlayCallback(() -> {
				getAttribute("onPlay").setValue(true);
				// Reset the attribute after a short delay to allow for edge triggering
				new Thread(() -> {
					try {
						Thread.sleep(100);
						getAttribute("onPlay").setValue(null);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				}).start();
			});

			// Set up stop callback
			videoPlayer.setOnStopCallback(() -> {
				getAttribute("onStop").setValue(true);
				// Reset the attribute after a short delay to allow for edge triggering
				new Thread(() -> {
					try {
						Thread.sleep(100);
						getAttribute("onStop").setValue(null);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				}).start();
			});

			videoPlayer.setWidth(swidth);
			videoPlayer.setHeight(sheight);

			// Set looping behavior based on loop input
			Boolean loopValue = getAttribute("loop").getValue() instanceof Boolean
					? (Boolean) getAttribute("loop").getValue()
					: false;
			videoPlayer.setLooping(loopValue);

			// Enable or disable audio (video plays with sound by default)
			Boolean mutedValue = getAttribute("muted").getValue() instanceof Boolean
					? (Boolean) getAttribute("muted").getValue()
					: false;
			videoPlayer.setAudioEnabled(!mutedValue);

			// Auto-start playback when video is loaded
			if (videoPath != null && !videoPath.isEmpty()) {
				videoPlayer.play();
			}

			setUIOutput(videoPlayer);
			super.execute();
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	private String saveVideoToTempFile(Video video) throws IOException {
		try {
			// Create temporary file with .mp4 extension
			currentTempFile = File.createTempFile("ui_video_node_", ".mp4");
			currentTempFile.deleteOnExit(); // Fallback cleanup

			// Add to global tracking list
			synchronized (temporaryFiles) {
				temporaryFiles.add(currentTempFile);
			}

			// Save video to temporary file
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
			} catch (Exception e) {
				// Silently ignore cleanup errors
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
					} catch (Exception e) {
						// Silently ignore cleanup errors
					}
				}
			}
			temporaryFiles.clear();
		}
	}

	@Override
	public void reset() {
		cleanupCurrentTempFile();
		super.reset();
	}

	// Static method to manually trigger cleanup (useful for testing or explicit
	// cleanup)
	public static void cleanupAllTemporaryFiles() {
		cleanupAllTempFiles();
	}
}
