package com.jinteractive.gui.neo.chat;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.io.File;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Locale;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;

import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;

/**
 * Compact audio player for chat messages: decodes any FFmpeg-readable file, shows a
 * waveform with progress, and streams playback to the default audio device.
 */
public final class ChatAudioPlayer {
	private static final int BINS = 96;

	private final File file;
	private volatile double duration;
	private volatile float[] peaks;
	private volatile boolean loaded;
	private volatile String error;
	private volatile boolean playing;
	private volatile double position;
	private volatile boolean disposed;
	private Thread playback;
	private volatile int generation;
	private final Object playbackLock = new Object();

	public ChatAudioPlayer(File file) {
		this.file = file;
	}

	/** Reads duration and waveform peaks; call off the UI thread. */
	public void load() {
		float[] bins = new float[BINS];
		try (FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(file)) {
			grabber.setSampleFormat(avutil.AV_SAMPLE_FMT_S16);
			grabber.start();
			if (grabber.getAudioChannels() <= 0) {
				throw new IllegalStateException("no audio stream");
			}
			duration = Math.max(0.01, grabber.getLengthInTime() / 1_000_000.0);
			Frame frame;
			while (!disposed && (frame = grabber.grabSamples()) != null) {
				if (frame.samples == null || !(frame.samples[0] instanceof ShortBuffer)) {
					continue;
				}
				ShortBuffer samples = (ShortBuffer) frame.samples[0];
				double seconds = frame.timestamp / 1_000_000.0;
				int bin = (int) Math.min(BINS - 1, Math.max(0, seconds / duration * BINS));
				float peak = bins[bin];
				for (int i = samples.position(); i < samples.limit(); i += 4) {
					peak = Math.max(peak, Math.abs(samples.get(i)) / 32768f);
				}
				bins[bin] = peak;
			}
			grabber.stop();
			float max = 0.05f;
			for (float value : bins) {
				max = Math.max(max, value);
			}
			for (int i = 0; i < BINS; i++) {
				bins[i] = Math.max(0.06f, bins[i] / max);
			}
			peaks = bins;
			loaded = true;
		} catch (Throwable t) {
			error = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
		}
	}

	public boolean isLoaded() {
		return loaded;
	}

	public String getError() {
		return error;
	}

	public boolean isPlaying() {
		return playing;
	}

	public double getDuration() {
		return duration;
	}

	public double getPosition() {
		return position;
	}

	public void toggle() {
		if (playing) {
			pause();
		} else {
			play();
		}
	}

	public void play() {
		if (!loaded || disposed) {
			return;
		}
		synchronized (playbackLock) {
			if (playing) {
				return;
			}
			if (position >= duration - 0.05) {
				position = 0;
			}
			playing = true;
			final double start = position;
			final int run = ++generation;
			playback = new Thread(() -> stream(start, run), "ChatAudioPlayback");
			playback.setDaemon(true);
			playback.start();
		}
	}

	public void pause() {
		synchronized (playbackLock) {
			playing = false;
			generation++;
			Thread thread = playback;
			playback = null;
			if (thread != null) {
				thread.interrupt();
			}
		}
	}

	/** Seeks to a fraction of the duration, continuing playback if it was playing. */
	public void seek(double fraction) {
		boolean wasPlaying = playing;
		pause();
		position = Math.max(0, Math.min(1, fraction)) * duration;
		if (wasPlaying) {
			play();
		}
	}

	public void dispose() {
		disposed = true;
		pause();
	}

	private boolean current(int run) {
		return playing && !disposed && run == generation;
	}

	private void stream(double startSeconds, int run) {
		SourceDataLine line = null;
		try (FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(file)) {
			grabber.setSampleFormat(avutil.AV_SAMPLE_FMT_S16);
			grabber.start();
			if (startSeconds > 0) {
				grabber.setTimestamp((long) (startSeconds * 1_000_000));
			}
			int channels = Math.min(2, Math.max(1, grabber.getAudioChannels()));
			AudioFormat format = new AudioFormat(grabber.getSampleRate(), 16, channels, true,
					ByteOrder.nativeOrder() == ByteOrder.BIG_ENDIAN);
			line = AudioSystem.getSourceDataLine(format);
			line.open(format);
			line.start();
			int sourceChannels = Math.max(1, grabber.getAudioChannels());
			byte[] buffer = new byte[0];
			long framesWritten = 0;
			int frameSize = format.getFrameSize();
			Frame frame;
			while (current(run) && !Thread.currentThread().isInterrupted() && (frame = grabber.grabSamples()) != null) {
				if (frame.samples == null || !(frame.samples[0] instanceof ShortBuffer)) {
					continue;
				}
				ShortBuffer samples = (ShortBuffer) frame.samples[0];
				int count = samples.limit() - samples.position();
				int sampleFrames = count / sourceChannels;
				int needed = sampleFrames * channels * 2;
				if (buffer.length < needed) {
					buffer = new byte[needed];
				}
				boolean bigEndian = format.isBigEndian();
				int out = 0;
				for (int f = 0; f < sampleFrames; f++) {
					for (int c = 0; c < channels; c++) {
						short value = samples.get(samples.position() + f * sourceChannels + Math.min(c, sourceChannels - 1));
						if (bigEndian) {
							buffer[out++] = (byte) (value >> 8);
							buffer[out++] = (byte) value;
						} else {
							buffer[out++] = (byte) value;
							buffer[out++] = (byte) (value >> 8);
						}
					}
				}
				line.write(buffer, 0, out);
				framesWritten += sampleFrames;
				long buffered = (line.getBufferSize() - line.available()) / frameSize;
				if (!current(run)) {
					break;
				}
				position = Math.min(duration,
						startSeconds + Math.max(0, framesWritten - buffered) / (double) format.getSampleRate());
			}
			if (current(run)) {
				line.drain();
				if (current(run)) {
					position = 0;
					playing = false;
				}
			}
			grabber.stop();
		} catch (Throwable t) {
			if (current(run)) {
				error = t.getMessage();
				playing = false;
			}
		} finally {
			if (line != null) {
				line.stop();
				line.close();
			}
		}
	}

	/** Paints the player into the given bounds. Returns nothing; hit-test with the helpers below. */
	public void draw(Graphics2D g, float x, float y, float w, float h, String name, Font font, Color background,
			Color border, Color accent, Color muted, Color text, float mouseX, float mouseY, float time) {
		int arc = Math.round(h * 0.3f);
		g.setColor(background);
		g.fillRoundRect(Math.round(x), Math.round(y), Math.round(w), Math.round(h), arc, arc);
		g.setColor(border);
		g.drawRoundRect(Math.round(x), Math.round(y), Math.round(w) - 1, Math.round(h) - 1, arc, arc);
		float button = buttonSize(h);
		float bx = x + h * 0.2f;
		float by = y + (h - button) / 2f;
		boolean hoverButton = mouseX >= bx && mouseX <= bx + button && mouseY >= by && mouseY <= by + button;
		g.setColor(hoverButton ? accent.brighter() : accent);
		g.fill(new Ellipse2D.Float(bx, by, button, button));
		float icon = button * 0.5f;
		if (!loaded && error == null) {
			ChatIcons.spinner(g, bx + button / 2f, by + button / 2f, button * 0.25f, time, Color.WHITE);
		} else {
			ChatIcons.draw(g, playing ? ChatIcons.PAUSE : ChatIcons.PLAY, bx + (button - icon) / 2f + (playing ? 0 : 1),
					by + (button - icon) / 2f, icon, Color.WHITE);
		}
		g.setFont(font);
		FontMetrics fm = g.getFontMetrics();
		float waveX = waveLeft(x, h);
		float waveW = waveWidth(x, w, h, fm);
		String label = name;
		if (error != null) {
			label = name + " · can't play: " + error;
		}
		g.setColor(error != null ? muted : text);
		g.drawString(ellipsize(label, fm, waveW + fm.stringWidth("00:00 / 00:00")), waveX, y + h * 0.18f + fm.getAscent());
		float barsTop = y + h * 0.5f;
		float barsH = h * 0.36f;
		float[] values = peaks;
		double progress = duration > 0 ? position / duration : 0;
		int bars = Math.max(8, (int) (waveW / 4f));
		for (int i = 0; i < bars; i++) {
			float value = values == null ? 0.15f : values[Math.min(BINS - 1, i * BINS / bars)];
			float barH = Math.max(2f, value * barsH);
			float barX = waveX + i * (waveW / bars);
			boolean played = (i + 0.5f) / bars <= progress;
			g.setColor(played ? accent : muted.darker());
			g.fillRoundRect(Math.round(barX), Math.round(barsTop + (barsH - barH) / 2f), 2, Math.round(barH), 2, 2);
		}
		String clock = format(position) + " / " + format(duration);
		g.setColor(muted);
		g.drawString(clock, x + w - h * 0.2f - fm.stringWidth(clock), barsTop + barsH / 2f - fm.getHeight() / 2f + fm.getAscent());
	}

	private static float buttonSize(float h) {
		return h * 0.56f;
	}

	private static float waveLeft(float x, float h) {
		return x + h * 0.2f + buttonSize(h) + h * 0.22f;
	}

	private static float waveWidth(float x, float w, float h, FontMetrics fm) {
		return Math.max(20, x + w - h * 0.2f - fm.stringWidth("00:00 / 00:00") - h * 0.2f - waveLeft(x, h));
	}

	/** Handles a click at (px, py) inside the player bounds. */
	public void click(float px, float py, float x, float y, float w, float h, FontMetrics fm) {
		float button = buttonSize(h);
		float bx = x + h * 0.2f;
		float by = y + (h - button) / 2f;
		if (px >= bx && px <= bx + button && py >= by && py <= by + button) {
			toggle();
			return;
		}
		float waveX = waveLeft(x, h);
		float waveW = waveWidth(x, w, h, fm);
		if (px >= waveX && px <= waveX + waveW && loaded) {
			seek((px - waveX) / waveW);
			if (!playing) {
				play();
			}
		}
	}

	private static String format(double seconds) {
		int total = (int) Math.max(0, Math.round(seconds));
		return String.format(Locale.ROOT, "%d:%02d", total / 60, total % 60);
	}

	private static String ellipsize(String text, FontMetrics fm, float width) {
		if (fm.stringWidth(text) <= width) {
			return text;
		}
		int end = text.length();
		while (end > 0 && fm.stringWidth(text.substring(0, end) + "…") > width) {
			end--;
		}
		return text.substring(0, end) + "…";
	}
}
