package com.neoloom.gui;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.Video;

public class ImageComparisonDisplay extends Display {
	private BufferedImage leftImage;
	private BufferedImage rightImage;
	private Video leftVideo;
	private Video rightVideo;
	private int leftFrameIndex;
	private int rightFrameIndex;
	private int splitPosition;
	private int ww, hh; // scaled width and height
	
	// Video playback state
	private boolean leftPlaying = false;
	private boolean rightPlaying = false;
	private boolean leftLooping = false;
	private boolean rightLooping = false;
	private double leftPlaybackTime = 0.0;
	private double rightPlaybackTime = 0.0;

	/** When true, one side is shown at a time and clicking the image swaps sides (no split bar). */
	private boolean clickToToggle = false;
	private boolean showingRight = false;

	public ImageComparisonDisplay(GraphicsPanel graphicsPanel, BufferedImage left, BufferedImage right) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());

		if (left == null || right == null) {
			throw new IllegalArgumentException("Both images must be non-null");
		}

		this.leftImage = left;
		this.rightImage = right;
		this.leftVideo = null;
		this.rightVideo = null;
		this.leftFrameIndex = 0;
		this.rightFrameIndex = 0;

		initializeDimensions();
	}

	public ImageComparisonDisplay(GraphicsPanel graphicsPanel, Video left, Video right) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());

		if (left == null || right == null) {
			throw new IllegalArgumentException("Both videos must be non-null");
		}

		this.leftVideo = left;
		this.rightVideo = right;
		this.leftImage = null;
		this.rightImage = null;
		this.leftFrameIndex = 0;
		this.rightFrameIndex = 0;
		this.leftPlaying = true; // Auto-play videos by default
		this.rightPlaying = true;
		this.leftLooping = true;
		this.rightLooping = true;
		this.leftPlaybackTime = 0.0;
		this.rightPlaybackTime = 0.0;

		initializeDimensions();
	}

	public ImageComparisonDisplay(GraphicsPanel graphicsPanel, BufferedImage left, Video right) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());

		if (left == null || right == null) {
			throw new IllegalArgumentException("Both left image and right video must be non-null");
		}

		this.leftImage = left;
		this.rightVideo = right;
		this.leftVideo = null;
		this.rightImage = null;
		this.leftFrameIndex = 0;
		this.rightFrameIndex = 0;
		this.leftPlaying = false; // Image doesn't play
		this.rightPlaying = true; // Auto-play video
		this.leftLooping = false;
		this.rightLooping = true;
		this.leftPlaybackTime = 0.0;
		this.rightPlaybackTime = 0.0;

		initializeDimensions();
	}

	public ImageComparisonDisplay(GraphicsPanel graphicsPanel, Video left, BufferedImage right) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box());

		if (left == null || right == null) {
			throw new IllegalArgumentException("Both left video and right image must be non-null");
		}

		this.leftVideo = left;
		this.rightImage = right;
		this.leftImage = null;
		this.rightVideo = null;
		this.leftFrameIndex = 0;
		this.rightFrameIndex = 0;
		this.leftPlaying = true; // Auto-play video
		this.rightPlaying = false; // Image doesn't play
		this.leftLooping = true;
		this.rightLooping = false;
		this.leftPlaybackTime = 0.0;
		this.rightPlaybackTime = 0.0;

		initializeDimensions();
	}

	private void initializeDimensions() {
		BufferedImage leftCurrent = getLeftCurrentFrame();
		BufferedImage rightCurrent = getRightCurrentFrame();

		if (leftCurrent == null || rightCurrent == null) {
			throw new IllegalStateException("Cannot determine dimensions: both sides must have valid content");
		}

		// Determine the dimensions of the larger image
		int largerWidth = Math.max(leftCurrent.getWidth(), rightCurrent.getWidth());
		int largerHeight = Math.max(leftCurrent.getHeight(), rightCurrent.getHeight());

		// Calculate the scaling factor to fit within 1500x1500
		double scaleFactor = 1;
		if (largerWidth > 1500 || largerHeight > 1500) {
			scaleFactor = Math.min(1500.0 / largerWidth, 1500.0 / largerHeight);
		}

		// Calculate the final dimensions
		this.ww = (int) (largerWidth * scaleFactor);
		this.hh = (int) (largerHeight * scaleFactor);

		this.splitPosition = ww / 2;

		// Set the bounds of the display
		bounds.size.x = ww;
		bounds.size.y = hh;
	}

	private BufferedImage getLeftCurrentFrame() {
		if (leftImage != null) {
			return leftImage;
		} else if (leftVideo != null && leftVideo.getFrames() != null && !leftVideo.getFrames().isEmpty()) {
			int frameCount = leftVideo.getFrameCount();
			if (frameCount > 0) {
				leftFrameIndex = Math.max(0, Math.min(leftFrameIndex, frameCount - 1));
				return leftVideo.getFrames().get(leftFrameIndex);
			}
		}
		return null;
	}

	private BufferedImage getRightCurrentFrame() {
		if (rightImage != null) {
			return rightImage;
		} else if (rightVideo != null && rightVideo.getFrames() != null && !rightVideo.getFrames().isEmpty()) {
			int frameCount = rightVideo.getFrameCount();
			if (frameCount > 0) {
				rightFrameIndex = Math.max(0, Math.min(rightFrameIndex, frameCount - 1));
				return rightVideo.getFrames().get(rightFrameIndex);
			}
		}
		return null;
	}

	@Override
	public void draw(Graphics2D g2d) {
		Graphics2D g2dCopy = (Graphics2D) g2d.create();

		// Enable smoother rendering
		g2dCopy.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

		BufferedImage leftCurrent = getLeftCurrentFrame();
		BufferedImage rightCurrent = getRightCurrentFrame();

		if (leftCurrent == null || rightCurrent == null) {
			g2dCopy.dispose();
			return;
		}

		if (clickToToggle) {
			BufferedImage shown = showingRight ? rightCurrent : leftCurrent;
			g2dCopy.drawImage(shown, 0, 0, ww, hh, 0, 0, shown.getWidth(), shown.getHeight(), null);
			g2dCopy.dispose();
			return;
		}

		// Calculate scaling for each image
		double leftScale = (double) ww / leftCurrent.getWidth();
		double rightScale = (double) ww / rightCurrent.getWidth();

		// Draw left image
		g2dCopy.drawImage(leftCurrent, 0, 0, splitPosition, hh, 0, 0, (int) (splitPosition / leftScale),
				leftCurrent.getHeight(), null);

		// Draw right image
		g2dCopy.drawImage(rightCurrent, splitPosition, 0, ww, hh,
				(int) ((splitPosition - ww) / rightScale + rightCurrent.getWidth()), 0, rightCurrent.getWidth(),
				rightCurrent.getHeight(), null);

		// Draw split line
		g2dCopy.setColor(Colors.red);
		g2dCopy.drawLine(splitPosition, 0, splitPosition, hh);

		g2dCopy.dispose();
	}

	@Override
	public void think(Float delta) {
		// Update logic if needed
		if (isHovered()) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
		Vector2D localMouse = getCamera().getWorldMouse();
		if (!clickToToggle && bounds.contains(localMouse)) {
			splitPosition = (int) (localMouse.x - bounds.position.x);
			splitPosition = Math.max(0, Math.min(ww, splitPosition));
		}
		
		// Update video playback
		if (delta != null && delta > 0) {
			updateVideoPlayback(delta);
		}
	}
	
	private void updateVideoPlayback(float delta) {
		// Update left video playback
		if (leftVideo != null && leftPlaying) {
			float frameRate = leftVideo.getFrameRate();
			if (frameRate > 0) {
				leftPlaybackTime += delta;
				double duration = leftVideo.getDuration();
				
				if (duration > 0 && leftPlaybackTime >= duration) {
					if (leftLooping) {
						leftPlaybackTime = leftPlaybackTime % duration;
					} else {
						leftPlaybackTime = duration;
						leftPlaying = false;
					}
				}
				
				// Calculate frame index from playback time
				int frameCount = leftVideo.getFrameCount();
				if (frameCount > 0) {
					leftFrameIndex = (int) Math.floor(leftPlaybackTime * frameRate);
					leftFrameIndex = Math.max(0, Math.min(leftFrameIndex, frameCount - 1));
				}
			}
		}
		
		// Update right video playback
		if (rightVideo != null && rightPlaying) {
			float frameRate = rightVideo.getFrameRate();
			if (frameRate > 0) {
				rightPlaybackTime += delta;
				double duration = rightVideo.getDuration();
				
				if (duration > 0 && rightPlaybackTime >= duration) {
					if (rightLooping) {
						rightPlaybackTime = rightPlaybackTime % duration;
					} else {
						rightPlaybackTime = duration;
						rightPlaying = false;
					}
				}
				
				// Calculate frame index from playback time
				int frameCount = rightVideo.getFrameCount();
				if (frameCount > 0) {
					rightFrameIndex = (int) Math.floor(rightPlaybackTime * frameRate);
					rightFrameIndex = Math.max(0, Math.min(rightFrameIndex, frameCount - 1));
				}
			}
		}
	}

	@Override
	public void onFocus() {
		// Handle focus if needed
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// Handle mouse down for play/pause controls
		if (button == ButtonType.LEFT && bounds.contains(mouse)) {
			if (clickToToggle) {
				showingRight = !showingRight;
				return;
			}
			Vector2D localMouse = getCamera().getWorldMouse();
			boolean isLeftSide = (localMouse.x - bounds.position.x) < splitPosition;
			
			if (isLeftSide && leftVideo != null) {
				// Toggle left video playback
				leftPlaying = !leftPlaying;
			} else if (!isLeftSide && rightVideo != null) {
				// Toggle right video playback
				rightPlaying = !rightPlaying;
			}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// Handle mouse up if needed
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// Handle scrolling to change video frames
		if (bounds.contains(mouse)) {
			Vector2D localMouse = getCamera().getWorldMouse();
			boolean isLeftSide = clickToToggle ? !showingRight
					: (localMouse.x - bounds.position.x) < splitPosition;
			
			if (isLeftSide && leftVideo != null) {
				int frameCount = leftVideo.getFrameCount();
				if (frameCount > 0) {
					leftFrameIndex += amount;
					leftFrameIndex = Math.max(0, Math.min(leftFrameIndex, frameCount - 1));
				}
			} else if (!isLeftSide && rightVideo != null) {
				int frameCount = rightVideo.getFrameCount();
				if (frameCount > 0) {
					rightFrameIndex += amount;
					rightFrameIndex = Math.max(0, Math.min(rightFrameIndex, frameCount - 1));
				}
			}
		}
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	public boolean isClickToToggle() {
		return clickToToggle;
	}

	public void setClickToToggle(boolean clickToToggle) {
		this.clickToToggle = clickToToggle;
		this.showingRight = false;
	}

	public boolean isShowingRight() {
		return showingRight;
	}

	public int getWidth() {
		return ww;
	}

	public int getHeight() {
		return hh;
	}

	// Getters for video information
	public Video getLeftVideo() {
		return leftVideo;
	}

	public Video getRightVideo() {
		return rightVideo;
	}

	public BufferedImage getLeftImage() {
		return leftImage;
	}

	public BufferedImage getRightImage() {
		return rightImage;
	}

	public int getLeftFrameIndex() {
		return leftFrameIndex;
	}

	public int getRightFrameIndex() {
		return rightFrameIndex;
	}

	public void setLeftFrameIndex(int frameIndex) {
		if (leftVideo != null) {
			int frameCount = leftVideo.getFrameCount();
			if (frameCount > 0) {
				this.leftFrameIndex = Math.max(0, Math.min(frameIndex, frameCount - 1));
				// Update playback time to match frame index
				float frameRate = leftVideo.getFrameRate();
				if (frameRate > 0) {
					this.leftPlaybackTime = frameIndex / frameRate;
				}
			}
		}
	}

	public void setRightFrameIndex(int frameIndex) {
		if (rightVideo != null) {
			int frameCount = rightVideo.getFrameCount();
			if (frameCount > 0) {
				this.rightFrameIndex = Math.max(0, Math.min(frameIndex, frameCount - 1));
				// Update playback time to match frame index
				float frameRate = rightVideo.getFrameRate();
				if (frameRate > 0) {
					this.rightPlaybackTime = frameIndex / frameRate;
				}
			}
		}
	}
	
	// Playback control methods
	public void playLeft() {
		if (leftVideo != null) {
			leftPlaying = true;
		}
	}
	
	public void pauseLeft() {
		leftPlaying = false;
	}
	
	public void playRight() {
		if (rightVideo != null) {
			rightPlaying = true;
		}
	}
	
	public void pauseRight() {
		rightPlaying = false;
	}
	
	public void setLeftLooping(boolean looping) {
		this.leftLooping = looping;
	}
	
	public void setRightLooping(boolean looping) {
		this.rightLooping = looping;
	}
	
	public boolean isLeftPlaying() {
		return leftPlaying;
	}
	
	public boolean isRightPlaying() {
		return rightPlaying;
	}
	
	public boolean isLeftLooping() {
		return leftLooping;
	}
	
	public boolean isRightLooping() {
		return rightLooping;
	}
	
	public void seekLeft(double timeInSeconds) {
		if (leftVideo != null) {
			double duration = leftVideo.getDuration();
			leftPlaybackTime = Math.max(0.0, Math.min(timeInSeconds, duration));
			float frameRate = leftVideo.getFrameRate();
			if (frameRate > 0) {
				int frameCount = leftVideo.getFrameCount();
				leftFrameIndex = (int) Math.floor(leftPlaybackTime * frameRate);
				leftFrameIndex = Math.max(0, Math.min(leftFrameIndex, frameCount - 1));
			}
		}
	}
	
	public void seekRight(double timeInSeconds) {
		if (rightVideo != null) {
			double duration = rightVideo.getDuration();
			rightPlaybackTime = Math.max(0.0, Math.min(timeInSeconds, duration));
			float frameRate = rightVideo.getFrameRate();
			if (frameRate > 0) {
				int frameCount = rightVideo.getFrameCount();
				rightFrameIndex = (int) Math.floor(rightPlaybackTime * frameRate);
				rightFrameIndex = Math.max(0, Math.min(rightFrameIndex, frameCount - 1));
			}
		}
	}

}