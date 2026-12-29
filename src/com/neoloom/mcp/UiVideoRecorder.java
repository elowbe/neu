package com.neoloom.mcp;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

import com.jinteractive.media.FFmpegUtil;
import com.loom.agent.AgentMedia;
import com.neoloom.mcp.McpServer.ToolResult;

/** Streams a bounded UI recording to disk, keeping only a few previews for the model. */
record UiVideoRecorder(int seconds, int fps, Runnable check, Callable<BufferedImage> capture) {
	static final int MAX_SECONDS = 10;
	static final int MAX_FPS = 24;
	private static final int MAX_SIDE = 1280;

	record Clip(String description, List<ToolResult.Image> previews) {
	}

	UiVideoRecorder {
		if (seconds < 1 || seconds > MAX_SECONDS || fps < 2 || fps > MAX_FPS) {
			throw new IllegalArgumentException("duration_seconds must be 1–" + MAX_SECONDS
					+ " and fps must be 2–" + MAX_FPS + ".");
		}
	}

	Clip record() throws Exception {
		check.run();
		String ffmpeg;
		try {
			ffmpeg = FFmpegUtil.getFFmpegPath();
		} catch (LinkageError | RuntimeException e) {
			throw new IOException("Recording requires FFmpeg with libx264 and ffprobe on PATH.", e);
		}
		BufferedImage first = capture.call();
		double scale = Math.min(1, (double) MAX_SIDE / Math.max(first.getWidth(), first.getHeight()));
		int width = Math.max(1, (int) Math.round(first.getWidth() * scale));
		int height = Math.max(1, (int) Math.round(first.getHeight() * scale));
		BufferedImage frame = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
		Path file = Files.createTempFile(AgentMedia.directory(), "ui-", ".mp4");
		Process encoder = null;
		boolean complete = false;
		try {
			encoder = new ProcessBuilder(ffmpeg, "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr24",
					"-video_size", width + "x" + height, "-framerate", Integer.toString(fps), "-i", "pipe:0",
					"-vf", "pad=ceil(iw/2)*2:ceil(ih/2)*2", "-c:v", "libx264", "-preset", "veryfast",
					"-pix_fmt", "yuv420p", file.toString()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
			// Bound even a blocked pipe write if the encoder stops consuming input.
			ProcessHandle handle = encoder.toHandle();
			encoder.onExit().orTimeout(seconds + 10, TimeUnit.SECONDS).whenComplete((process, failure) -> {
				if (failure != null) handle.destroyForcibly();
			});
			Clip clip;
			try (OutputStream pipe = encoder.getOutputStream()) {
				clip = writeFrames(pipe, frame, first, file);
			}
			if (encoder.waitFor() != 0 || Files.size(file) == 0) {
				throw new IOException("FFmpeg failed to encode the clip. Check that libx264 is available.");
			}
			check.run();
			complete = true;
			return clip;
		} finally {
			if (!complete) {
				if (encoder != null && encoder.isAlive()) encoder.destroyForcibly().waitFor(2, TimeUnit.SECONDS);
				Files.deleteIfExists(file);
			}
		}
	}

	private Clip writeFrames(OutputStream pipe, BufferedImage frame, BufferedImage first, Path file) throws Exception {
		List<ToolResult.Image> previews = new ArrayList<>();
		StringBuilder times = new StringBuilder();
		int count = seconds * fps;
		byte[] pixels = ((DataBufferByte) frame.getRaster().getDataBuffer()).getData();
		int samples = Math.min(count, 4);
		long start = System.nanoTime();
		for (int i = 0; i < count; i++) {
			long due = start + i * 1_000_000_000L / fps;
			while (System.nanoTime() < due) {
				check.run();
				TimeUnit.NANOSECONDS.sleep(Math.min(due - System.nanoTime(), 40_000_000L));
			}
			check.run();
			// Repeat the last frame for missed slots instead of stretching a slow render.
			if (i == 0 || System.nanoTime() - due < 1_000_000_000L / fps) {
				draw(frame, i == 0 ? first : capture.call());
			}
			pipe.write(pixels);
			if (i == previews.size() * (count - 1) / (samples - 1)) {
				previews.add(NeuMcpTools.ValueRenderer.encode(frame, 640));
				times.append(String.format(Locale.ROOT, " %.2fs", (double) i / fps));
			}
		}
		return new Clip("Recorded " + seconds + "s at " + fps + " fps (silent MP4).\n" + file
				+ "\nPreview frames at" + times, previews);
	}

	private static void draw(BufferedImage frame, BufferedImage image) {
		Graphics2D g = frame.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(image, 0, 0, frame.getWidth(), frame.getHeight(), null);
		} finally {
			g.dispose();
		}
	}
}
