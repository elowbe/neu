package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.io.File;
import java.io.IOException;

import javax.sound.sampled.*;
import javax.swing.Timer;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.math.Vector2D;

public class NeoAudioPlayer extends Display implements ValuableDisplay {
	private String audioPath;
	private Clip audioClip;
	private AudioInputStream audioStream;
	private AudioFormat audioFormat;
	private Timer updateTimer;
	private volatile boolean isPlaying = false;
	private volatile boolean isLooping = false;
	private long totalFrames = 0;
	private double duration = 0.0;
	private double sampleRate = 44100.0;
	private FloatControl volumeControl;
	private float currentVolume = 0.8f; // 80% volume by default
	private String errorMessage = null; // Store error messages for display

	// Audio analysis
	private byte[] audioData;
	private double[] frequencyBins;
	private static final int FFT_SIZE = 1024;
	private static final int NUM_FREQUENCY_BANDS = 32;
	private double[] frequencyMagnitudes;
	private double[] smoothedMagnitudes;
	private static final double SMOOTHING_FACTOR = 0.8;

	private static final int CONTROL_HEIGHT = 60;
	private static final int DEFAULT_WIDTH = 400;
	private static final int DEFAULT_HEIGHT = 80;

	// UI Controls
	private Rectangle playPauseButton;
	private Rectangle loopButton;
	private Rectangle timelineSlider;
	private Rectangle volumeSlider;
	private boolean isDraggingTimeline = false;
	private boolean isDraggingVolume = false;
	private boolean maintainStateOnSwap = true;
	private float previousProgress = 0;

	public NeoAudioPlayer(Camera camera, String audioPath) {
		super(camera.graphicsPanel, camera, new Box(0, 0, DEFAULT_WIDTH, DEFAULT_HEIGHT + CONTROL_HEIGHT));

		// Initialize frequency analysis arrays
		frequencyMagnitudes = new double[NUM_FREQUENCY_BANDS];
		smoothedMagnitudes = new double[NUM_FREQUENCY_BANDS];

		if (audioPath != null && !audioPath.isEmpty()) {
			initializeAudio(audioPath);
		} else {
			initializeEmptyPlayer();
		}
	}

	public NeoAudioPlayer(Camera camera) {
		this(camera, null);
	}

	private void initializeEmptyPlayer() {
		this.audioPath = null;
		this.totalFrames = 0;
		this.duration = 0.0;
		this.sampleRate = 44100.0;
		this.errorMessage = null;
		this.audioData = null;
		initializeControlBounds();
		isPlaying = false;
	}

	private void initializeAudio(String path) {
		if (path == null || path.trim().isEmpty()) {
			initializeEmptyPlayer();
			return;
		}

		File audioFile = new File(path);
		if (!audioFile.exists()) {
			this.errorMessage = "File not found: " + audioFile.getName();
			initializeEmptyPlayer();
			return;
		}

		if (!audioFile.canRead()) {
			this.errorMessage = "Cannot read file: " + audioFile.getName();
			initializeEmptyPlayer();
			return;
		}

		// Check file extension
		String fileName = audioFile.getName().toLowerCase();
		if (fileName.endsWith(".mp3")) {
			this.errorMessage = "MP3 files not supported. Please convert to WAV format.";
			initializeEmptyPlayer();
			return;
		}

		try {
			// Clean up existing resources
			dispose();

			this.audioPath = path;
			this.errorMessage = null;

			// Load audio file
			audioStream = AudioSystem.getAudioInputStream(audioFile);
			audioFormat = audioStream.getFormat();

			// Get audio properties
			this.totalFrames = audioStream.getFrameLength();
			this.sampleRate = audioFormat.getSampleRate();
			this.duration = totalFrames / sampleRate;

			// Load audio data for analysis
			loadAudioData(audioFile);

			// Create audio clip
			audioClip = AudioSystem.getClip();
			audioClip.open(audioStream);

			// Get volume control
			try {
				volumeControl = (FloatControl) audioClip.getControl(FloatControl.Type.MASTER_GAIN);
				setVolume(currentVolume);
			} catch (IllegalArgumentException e) {
				// Volume control not available
				volumeControl = null;
			}

			initializeControlBounds();
			initializeUpdateTimer();

			// Auto-loop by default
			setLooping(true);

			if (maintainStateOnSwap) {
				seekTo(previousProgress);
				if (!isPlaying) {
					pause();
				}
			}

		} catch (UnsupportedAudioFileException e) {
			this.errorMessage = "Unsupported audio format. Supported: WAV, AIFF, AU";
			initializeEmptyPlayer();
		} catch (IOException e) {
			this.errorMessage = "Error reading audio file: " + e.getMessage();
			initializeEmptyPlayer();
		} catch (LineUnavailableException e) {
			this.errorMessage = "Audio line unavailable: " + e.getMessage();
			initializeEmptyPlayer();
		}
	}

	private void loadAudioData(File audioFile) throws UnsupportedAudioFileException, IOException {
		AudioInputStream stream = AudioSystem.getAudioInputStream(audioFile);
		AudioFormat format = stream.getFormat();
		
		// Convert to mono 16-bit if necessary
		AudioFormat targetFormat = new AudioFormat(
			AudioFormat.Encoding.PCM_SIGNED,
			format.getSampleRate(),
			16,
			1, // mono
			2, // frame size
			format.getSampleRate(),
			false // little endian
		);
		
		AudioInputStream convertedStream = AudioSystem.getAudioInputStream(targetFormat, stream);
		
		// Read all audio data
		int frameSize = convertedStream.getFormat().getFrameSize();
		long frameLength = convertedStream.getFrameLength();
		
		if (frameLength != AudioSystem.NOT_SPECIFIED) {
			audioData = new byte[(int) (frameLength * frameSize)];
			convertedStream.read(audioData);
		} else {
			// Read in chunks if length is not specified
			byte[] buffer = new byte[4096];
			java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
			int bytesRead;
			while ((bytesRead = convertedStream.read(buffer)) != -1) {
				baos.write(buffer, 0, bytesRead);
			}
			audioData = baos.toByteArray();
		}
		
		convertedStream.close();
		stream.close();
	}

	// FFT Implementation
	private void fft(double[] real, double[] imag) {
		int n = real.length;
		
		// Bit-reversal permutation
		int j = 0;
		for (int i = 1; i < n; i++) {
			int bit = n >> 1;
			while (j >= bit) {
				j -= bit;
				bit >>= 1;
			}
			j += bit;
			if (i < j) {
				double tempReal = real[i];
				double tempImag = imag[i];
				real[i] = real[j];
				imag[i] = imag[j];
				real[j] = tempReal;
				imag[j] = tempImag;
			}
		}
		
		// FFT computation
		for (int len = 2; len <= n; len <<= 1) {
			double angle = -2 * Math.PI / len;
			double wReal = Math.cos(angle);
			double wImag = Math.sin(angle);
			
			for (int i = 0; i < n; i += len) {
				double uReal = 1;
				double uImag = 0;
				
				for (j = 0; j < len / 2; j++) {
					double evenReal = real[i + j];
					double evenImag = imag[i + j];
					double oddReal = real[i + j + len / 2];
					double oddImag = imag[i + j + len / 2];
					
					double prodReal = oddReal * uReal - oddImag * uImag;
					double prodImag = oddReal * uImag + oddImag * uReal;
					
					real[i + j] = evenReal + prodReal;
					imag[i + j] = evenImag + prodImag;
					real[i + j + len / 2] = evenReal - prodReal;
					imag[i + j + len / 2] = evenImag - prodImag;
					
					double tempReal = uReal * wReal - uImag * wImag;
					uImag = uReal * wImag + uImag * wReal;
					uReal = tempReal;
				}
			}
		}
	}

	private void analyzeFrequencies() {
		if (audioData == null || audioData.length == 0) {
			return;
		}
		
		// Get current position in audio data
		double currentTime = getCurrentTime();
		int sampleOffset = (int) (currentTime * sampleRate * 2); // 2 bytes per sample (16-bit)
		
		// Prepare FFT input
		double[] real = new double[FFT_SIZE];
		double[] imag = new double[FFT_SIZE];
		
		// Fill with audio samples around current position
		for (int i = 0; i < FFT_SIZE; i++) {
			int sampleIndex = sampleOffset + i * 2;
			if (sampleIndex + 1 < audioData.length) {
				// Convert bytes to 16-bit sample (little endian)
				short sample = (short) ((audioData[sampleIndex + 1] << 8) | (audioData[sampleIndex] & 0xFF));
				real[i] = sample / 32768.0; // Normalize to [-1, 1]
			} else {
				real[i] = 0;
			}
			imag[i] = 0;
		}
		
		// Apply window function (Hamming window)
		for (int i = 0; i < FFT_SIZE; i++) {
			double window = 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (FFT_SIZE - 1));
			real[i] *= window;
		}
		
		// Perform FFT
		fft(real, imag);
		
		// Calculate magnitudes and map to frequency bands
		double maxFreq = sampleRate / 2; // Nyquist frequency
		double bandWidth = maxFreq / NUM_FREQUENCY_BANDS;
		
		for (int band = 0; band < NUM_FREQUENCY_BANDS; band++) {
			double bandSum = 0;
			int bandStart = (int) (band * bandWidth * FFT_SIZE / maxFreq);
			int bandEnd = (int) ((band + 1) * bandWidth * FFT_SIZE / maxFreq);
			
			for (int i = bandStart; i < bandEnd && i < FFT_SIZE / 2; i++) {
				double magnitude = Math.sqrt(real[i] * real[i] + imag[i] * imag[i]);
				bandSum += magnitude;
			}
			
			frequencyMagnitudes[band] = bandSum / (bandEnd - bandStart);
			
			// Apply smoothing
			smoothedMagnitudes[band] = smoothedMagnitudes[band] * SMOOTHING_FACTOR + 
									 frequencyMagnitudes[band] * (1 - SMOOTHING_FACTOR);
		}
	}

	private void initializeControlBounds() {
		int y = (int) bounds.size.y - CONTROL_HEIGHT;
		playPauseButton = new Rectangle(10, y + 15, 30, 30);
		loopButton = new Rectangle(50, y + 15, 30, 30);
		timelineSlider = new Rectangle(90, y + 10, (int) bounds.size.x - 180, 20);
		volumeSlider = new Rectangle((int) bounds.size.x - 80, y + 30, 60, 15);
	}

	private void initializeUpdateTimer() {
		if (updateTimer != null) {
			updateTimer.stop();
		}

		updateTimer = new Timer(50, e -> {
			if (!isDestroyed()) {
				// Analyze frequencies for visualization
				if (isPlaying && audioClip != null) {
					analyzeFrequencies();
				}
				graphicsPanel.repaint();

				// Check if playback finished
				if (audioClip != null && !audioClip.isRunning() && isPlaying) {
					if (isLooping) {
						seekTo(0);
						audioClip.start();
					} else {
						pause();
					}
				}
			}
		});
		updateTimer.start();
	}

	public void setAudioPath(String newPath) {
		newPath = newPath.replace("\"", "");
		if (newPath == null || newPath.equals(audioPath)) {
			return;
		}

		boolean wasPlaying = isPlaying;
		previousProgress = 0; // Reset progress for new audio

		initializeAudio(newPath);

		pause();
		if (maintainStateOnSwap && wasPlaying) {
			play();
		}
	}

	public void setAudioClip(Clip clip) {
		if (clip == null) {
			initializeEmptyPlayer();
			return;
		}

		// Clean up any existing resources
		dispose();

		this.audioClip = clip;
		this.audioStream = null;
		this.audioPath = null;
		this.errorMessage = null;
		this.audioFormat = clip.getFormat();
		this.totalFrames = clip.getFrameLength();
		this.sampleRate = audioFormat != null ? audioFormat.getSampleRate() : 44100.0;
		this.duration = (sampleRate > 0 && totalFrames > 0) ? totalFrames / sampleRate : 0.0;
		this.audioData = null; // No analysis data available for arbitrary clips

		// Try to set volume control if available
		try {
			volumeControl = (FloatControl) audioClip.getControl(FloatControl.Type.MASTER_GAIN);
			setVolume(currentVolume);
		} catch (IllegalArgumentException e) {
			volumeControl = null;
		}

		initializeControlBounds();
		initializeUpdateTimer();
		setLooping(isLooping);
	}

	public String getAudioPath() {
		return audioPath;
	}

	public void play() {
		if (audioClip == null) {
			return;
		}

		if (!isPlaying) {
			isPlaying = true;
			audioClip.start();
		}
	}

	public void pause() {
		if (isPlaying && audioClip != null) {
			isPlaying = false;
			audioClip.stop();
		}
	}

	public void stop() {
		pause();
		seekTo(0);
	}

	public void setLooping(boolean loop) {
		this.isLooping = loop;
		if (audioClip != null) {
			audioClip.setLoopPoints(0, -1);
			if (loop) {
				audioClip.loop(Clip.LOOP_CONTINUOUSLY);
			} else {
				audioClip.loop(0);
			}
		}
	}

	public void seekTo(double position) {
		if (audioClip == null || totalFrames == 0) {
			return;
		}

		position = Math.max(0, Math.min(position, 1));
		long targetFrame = (long) (position * totalFrames);
		audioClip.setFramePosition((int) targetFrame);
	}

	public void seekToTime(double timeInSeconds) {
		if (audioClip == null || duration == 0) {
			return;
		}

		double position = timeInSeconds / duration;
		seekTo(position);
	}

	public void setVolume(float volume) {
		this.currentVolume = Math.max(0, Math.min(volume, 1));

		if (volumeControl != null) {
			// Convert linear volume to decibels
			float min = volumeControl.getMinimum();
			float max = volumeControl.getMaximum();
			float gain = min + (max - min) * currentVolume;
			volumeControl.setValue(gain);
		}
	}

	public float getVolume() {
		return currentVolume;
	}

	public double getPosition() {
		if (audioClip == null || totalFrames == 0) {
			return 0;
		}
		return (double) audioClip.getFramePosition() / totalFrames;
	}

	public double getCurrentTime() {
		if (audioClip == null || sampleRate == 0) {
			return 0;
		}
		return audioClip.getFramePosition() / sampleRate;
	}

	public double getDuration() {
		return duration;
	}

	public boolean isPlaying() {
		return isPlaying;
	}

	public boolean isLooping() {
		return isLooping;
	}

	@Override
	public void draw(Graphics2D g2d) {
		movable = false;

		// Draw main background
		g2d.setColor(NeoTheme.BACKGROUND);
		g2d.fillRoundRect(0, 0, (int) bounds.size.x, (int) bounds.size.y, 14, 14);
		g2d.setColor(NeoTheme.BORDER);
		g2d.drawRoundRect(0, 0, (int) bounds.size.x - 1, (int) bounds.size.y - 1, 14, 14);

		if (audioClip == null) {
			// Draw error or no audio loaded message
			g2d.setColor(NeoTheme.TEXT);
			g2d.setFont(new Font("Arial", Font.BOLD, 14));

			String text;
			if (errorMessage != null) {
				text = errorMessage;
				g2d.setColor(NeoTheme.ACCENT);
			} else {
				text = audioPath == null ? "No Audio Loaded" : "Loading Audio...";
			}

			// Handle multi-line text for long error messages
			String[] lines = text.split("\\. ");
			int lineHeight = g2d.getFontMetrics().getHeight();
			int totalHeight = lines.length * lineHeight;
			int startY = ((int) bounds.size.y - totalHeight) / 2 + lineHeight;

			for (int i = 0; i < lines.length; i++) {
				String line = lines[i];
				if (i > 0)
					line = line + "."; // Re-add period except for first line
				int textWidth = g2d.getFontMetrics().stringWidth(line);
//				g2d.drawString(line, ((int) bounds.size.x - textWidth) / 2, startY + i * lineHeight);
			}
			return;
		}

		// Draw audio visualization area
		drawAudioVisualization(g2d);

		// Draw controls
		drawControls(g2d);
	}

	private void drawAudioVisualization(Graphics2D g2d) {
		// Draw background
		g2d.setColor(NeoTheme.PANEL);
		g2d.fillRoundRect(10, 10, (int) bounds.size.x - 20, (int) bounds.size.y - CONTROL_HEIGHT - 20, 10, 10);

		// Draw audio file name
		g2d.setColor(NeoTheme.TEXT);
		g2d.setFont(new Font("Arial", Font.BOLD, 14));
		String fileName = audioPath != null ? new File(audioPath).getName() : "Unknown Audio";
		g2d.drawString(fileName, 20, 35);

		// Draw frequency spectrum equalizer
		if (smoothedMagnitudes != null && audioData != null) {
			drawFrequencySpectrum(g2d);
		} else {
			// Show placeholder when no audio is loaded or analyzed
			g2d.setColor(NeoTheme.DIM);
			g2d.setFont(new Font("Arial", Font.ITALIC, 12));
			String message = isPlaying ? "Analyzing audio..." : "Play audio to see frequency spectrum";
			int textWidth = g2d.getFontMetrics().stringWidth(message);
			int textX = ((int) bounds.size.x - textWidth) / 2;
			int textY = ((int) bounds.size.y - CONTROL_HEIGHT) / 2;
			g2d.drawString(message, textX, textY);
		}
	}

	private void drawFrequencySpectrum(Graphics2D g2d) {
		int spectrumX = 20;
		int spectrumY = 50;
		int spectrumWidth = (int) bounds.size.x - 40;
		int spectrumHeight = (int) bounds.size.y - CONTROL_HEIGHT - 70;
		
		// Calculate bar width with spacing
		double barWidth = (double) spectrumWidth / NUM_FREQUENCY_BANDS;
		double barSpacing = barWidth * 0.1; // 10% spacing between bars
		double actualBarWidth = barWidth - barSpacing;
		
		// Find maximum magnitude for scaling
		double maxMagnitude = 0;
		for (double magnitude : smoothedMagnitudes) {
			maxMagnitude = Math.max(maxMagnitude, magnitude);
		}
		
		// Prevent division by zero
		if (maxMagnitude == 0) {
			maxMagnitude = 1;
		}
		
		// Draw frequency bands (low frequencies on left, high on right)
		for (int i = 0; i < NUM_FREQUENCY_BANDS; i++) {
			double magnitude = smoothedMagnitudes[i];
			
			// Scale magnitude to bar height
			int barHeight = (int) ((magnitude / maxMagnitude) * spectrumHeight);
			
			// Calculate bar position
			int barX = (int) (spectrumX + i * barWidth + barSpacing / 2);
			int barY = spectrumY + spectrumHeight - barHeight;
			
			// Color gradient based on frequency (low = red, mid = yellow, high = green/blue)
			Color barColor = getFrequencyColor(magnitude / maxMagnitude);
			g2d.setColor(barColor);
			
			// Draw the bar
			g2d.fillRect(barX, barY, (int) actualBarWidth, barHeight);
			
			// Draw bar outline
			g2d.setColor(new Color(50, 50, 50));
			g2d.setStroke(new BasicStroke(1));
			g2d.drawRect(barX, barY, (int) actualBarWidth, barHeight);
		}
		
		// Draw frequency labels
		g2d.setColor(NeoTheme.MUTED);
		g2d.setFont(new Font("Arial", Font.PLAIN, 10));
		
		// Label low, mid, and high frequency ranges
		g2d.drawString("Low", spectrumX, spectrumY + spectrumHeight + 15);
		g2d.drawString("Mid", spectrumX + spectrumWidth / 2 - 10, spectrumY + spectrumHeight + 15);
		g2d.drawString("High", spectrumX + spectrumWidth - 25, spectrumY + spectrumHeight + 15);
		
		// Draw frequency scale
		double maxFreq = sampleRate / 2;
		String[] freqLabels = {
			"60Hz", "250Hz", "1kHz", "4kHz", "16kHz"
		};
		double[] freqValues = {60, 250, 1000, 4000, 16000};
		
		for (int i = 0; i < freqLabels.length; i++) {
			if (freqValues[i] <= maxFreq) {
				double freqRatio = freqValues[i] / maxFreq;
				int labelX = (int) (spectrumX + freqRatio * spectrumWidth);
				g2d.drawString(freqLabels[i], labelX - 15, spectrumY - 5);
				
				// Draw tick mark
				g2d.setColor(NeoTheme.BORDER);
				g2d.drawLine(labelX, spectrumY, labelX, spectrumY + 5);
				g2d.setColor(NeoTheme.MUTED);
			}
		}
	}
	
	private Color getFrequencyColor(double intensity) {
		float intensityFactor = (float) Math.max(0.22, Math.min(1.0, intensity));
		int red = (int) (NeoTheme.ACCENT.getRed() * intensityFactor);
		int green = (int) (NeoTheme.ACCENT.getGreen() * intensityFactor);
		int blue = (int) (NeoTheme.ACCENT.getBlue() * intensityFactor);
		
		return new Color(
			Math.min(255, red),
			Math.min(255, green),
			Math.min(255, blue)
		);
	}

	private void drawControls(Graphics2D g2d) {
		if (audioClip == null) {
			return;
		}

		// Draw control panel background
		g2d.setColor(new Color(NeoTheme.PANEL.getRed(), NeoTheme.PANEL.getGreen(), NeoTheme.PANEL.getBlue(), 235));
		g2d.fillRect(0, (int) bounds.size.y - CONTROL_HEIGHT, (int) bounds.size.x, CONTROL_HEIGHT);

		// Draw play/pause button
		g2d.setColor(NeoTheme.TEXT);
		if (isPlaying) {
			// Draw pause icon
			g2d.fillRect(playPauseButton.x + 8, playPauseButton.y + 8, 4, 14);
			g2d.fillRect(playPauseButton.x + 18, playPauseButton.y + 8, 4, 14);
		} else {
			// Draw play triangle
			int[] xPoints = { playPauseButton.x + 10, playPauseButton.x + 10, playPauseButton.x + 24 };
			int[] yPoints = { playPauseButton.y + 8, playPauseButton.y + 22, playPauseButton.y + 15 };
			g2d.fillPolygon(xPoints, yPoints, 3);
		}

		// Draw loop button
		g2d.setColor(isLooping ? NeoTheme.ACCENT : NeoTheme.MUTED);
		g2d.setStroke(new BasicStroke(2));
		g2d.drawArc(loopButton.x + 5, loopButton.y + 5, 20, 20, 45, 270);
		g2d.fillPolygon(new int[] { loopButton.x + 22, loopButton.x + 22, loopButton.x + 27 },
				new int[] { loopButton.y + 5, loopButton.y + 10, loopButton.y + 7 }, 3);

		// Draw timeline slider
		g2d.setColor(NeoTheme.BORDER);
		g2d.fillRect(timelineSlider.x, timelineSlider.y + 5, timelineSlider.width, 10);

		// Draw timeline progress
		double progress = getPosition();
		g2d.setColor(NeoTheme.ACCENT);
		g2d.fillRect(timelineSlider.x, timelineSlider.y + 5, (int) (timelineSlider.width * progress), 10);

		// Draw timeline handle
		int handleX = timelineSlider.x + (int) (timelineSlider.width * progress) - 5;
		g2d.setColor(NeoTheme.TEXT);
		g2d.fillOval(handleX, timelineSlider.y, 10, 20);

		// Draw time display
		double currentTime = getCurrentTime();
		String currentTimeStr = formatTime(currentTime);
		String totalTimeStr = formatTime(duration);
		g2d.setFont(new Font("Arial", Font.PLAIN, 12));
		g2d.drawString(currentTimeStr + " / " + totalTimeStr, timelineSlider.x, timelineSlider.y + 35);

		// Draw volume slider
		g2d.setColor(NeoTheme.BORDER);
		g2d.fillRect(volumeSlider.x, volumeSlider.y + 5, volumeSlider.width, 5);

		// Draw volume level
		g2d.setColor(NeoTheme.ACCENT);
		g2d.fillRect(volumeSlider.x, volumeSlider.y + 5, (int) (volumeSlider.width * currentVolume), 5);

		// Draw volume handle
		int volumeHandleX = volumeSlider.x + (int) (volumeSlider.width * currentVolume) - 3;
		g2d.fillOval(volumeHandleX, volumeSlider.y, 6, 15);

		// Draw volume label
		g2d.setFont(new Font("Arial", Font.PLAIN, 10));
		g2d.drawString("Vol", volumeSlider.x - 25, volumeSlider.y + 10);
	}

	private String formatTime(double seconds) {
		int minutes = (int) (seconds / 60);
		int secs = (int) (seconds % 60);
		return String.format("%02d:%02d", minutes, secs);
	}

	@Override
	public void think(Float delta) {
		movable = false;
		if (audioClip == null) {
			return;
		}

		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);

		// Handle dragging updates
		if (isDraggingTimeline && timelineSlider != null) {
			float position = (mouse.x - timelineSlider.x) / (float) timelineSlider.width;
			seekTo(Math.max(0, Math.min(position, 1)));
		} else if (isDraggingVolume && volumeSlider != null) {
			float volume = (mouse.x - volumeSlider.x) / (float) volumeSlider.width;
			setVolume(Math.max(0, Math.min(volume, 1)));
		}

		// Set cursor for interactive elements
		if ((playPauseButton != null && playPauseButton.contains(mouse.x, mouse.y))
				|| (loopButton != null && loopButton.contains(mouse.x, mouse.y))
				|| (timelineSlider != null && timelineSlider.contains(mouse.x, mouse.y))
				|| (volumeSlider != null && volumeSlider.contains(mouse.x, mouse.y))) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (audioClip == null || button != ButtonType.LEFT) {
			return;
		}
		mouse = mouse.sub(bounds.position);
		if (timelineSlider.contains(mouse.x, mouse.y)) {
			isDraggingTimeline = true;
			float position = (mouse.x - timelineSlider.x) / (float) timelineSlider.width;
			seekTo(Math.max(0, Math.min(position, 1)));
		} else if (volumeSlider.contains(mouse.x, mouse.y)) {
			isDraggingVolume = true;
			float volume = (mouse.x - volumeSlider.x) / (float) volumeSlider.width;
			setVolume(Math.max(0, Math.min(volume, 1)));
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (audioClip == null || button != ButtonType.LEFT) {
			return;
		}
		mouse = mouse.sub(bounds.position);
		isDraggingTimeline = false;
		isDraggingVolume = false;

		if (playPauseButton.contains(mouse.x, mouse.y)) {
			if (isPlaying) {
				pause();
			} else {
				play();
			}
		} else if (loopButton.contains(mouse.x, mouse.y)) {
			setLooping(!isLooping);
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// Volume control with scroll wheel
		if (audioClip != null) {
			float volumeChange = amount > 0 ? 0.05f : -0.05f;
			setVolume(currentVolume + volumeChange);
		}
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void destroy() {
		dispose();
		super.destroy();
	}

	public void dispose() {
		if (updateTimer != null) {
			updateTimer.stop();
			updateTimer = null;
		}

		if (audioClip != null) {
			audioClip.close();
			audioClip = null;
		}

		if (audioStream != null) {
			try {
				audioStream.close();
			} catch (IOException e) {
				e.printStackTrace();
			}
			audioStream = null;
		}

		volumeControl = null;
	}

	@Override
	public Object getValue() {
		return audioPath;
	}

	@Override
	public void setValue(Object value) {
		if (value instanceof String) {
			setAudioPath((String) value);
		} else if (value instanceof File) {
			setAudioPath(((File) value).getAbsolutePath());
		} else if (value instanceof Clip) {
			boolean wasPlaying = isPlaying;
			previousProgress = 0;
			setAudioClip((Clip) value);
			pause();
			if (maintainStateOnSwap && wasPlaying) {
				play();
			}
		} else if (value instanceof AudioInputStream) {
			try {
				Clip clip = AudioSystem.getClip();
				clip.open((AudioInputStream) value);
				boolean wasPlaying = isPlaying;
				previousProgress = 0;
				setAudioClip(clip);
				pause();
				if (maintainStateOnSwap && wasPlaying) {
					play();
				}
			} catch (LineUnavailableException | IOException e) {
				this.errorMessage = "Error opening audio stream: " + e.getMessage();
				initializeEmptyPlayer();
			}
		}
	}

	public void setMaintainStateOnSwap(boolean maintain) {
		this.maintainStateOnSwap = maintain;
	}

	public boolean getMaintainStateOnSwap() {
		return maintainStateOnSwap;
	}

	public String getErrorMessage() {
		return errorMessage;
	}

	public boolean hasError() {
		return errorMessage != null;
	}
}
