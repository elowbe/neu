package com.loom.graph.nodes;

import java.io.File;
import java.io.IOException;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * ChangeVideoSpeedNode
 *
 * Multiplies playback speed of a video by a given factor, adjusting both video and audio.
 * Uses FFmpeg setpts (video) and atempo (audio) filters. Audio speed factors outside [0.5, 2.0]
 * are achieved by chaining multiple atempo filters.
 *
 * Inputs:
 * - inputVideo (Object): accepts Video, File, or String path; File/String will be loaded into a Video first
 * - speedMultiplier (Double): speed factor (> 0). E.g., 2.0 = 2x faster, 0.5 = 2x slower
 *
 * Outputs:
 * - outputVideo (Video): processed sped-up video
 * - error (String): error message if something fails
 */
public class ChangeVideoSpeedNode extends Node {
    {
        nodeDescription = "Changes video speed by dropping or duplicating frames at the original frame rate, adjusts audio when present, and optionally overlays the speed multiplier. Accepts a Video, File, or path and returns a Video.";
    }

	public ChangeVideoSpeedNode(Graph graph) {
		super(graph);
 
		// Inputs
		addAttribute(new Attribute(this, Object.class, "inputVideo", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "speedMultiplier", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "addSpeedIcon", IOState.INPUT, false));

		// Outputs
		addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
 
		// Long-running task
 		this.async = true;
 	}

 	@Override
 	public void execute() {
		Object inputObj = getAttributeValueAs("inputVideo", Object.class);
		Double speed = getAttributeValueAs("speedMultiplier", Double.class);
		Boolean addIcon = getAttributeValueAs("addSpeedIcon", Boolean.class);

		// Validate inputs
		if (inputObj == null) {
			setError("Input video must be provided (Video, File, or String path)");
			return;
		}
		if (speed == null || speed <= 0.0) {
			setError("speedMultiplier must be > 0");
			return;
		}

		Video workingVideo = null;
		boolean disposeWorkingVideo = false;

		try {
			// Resolve to Video
			if (inputObj instanceof Video) {
				workingVideo = (Video) inputObj;
			} else if (inputObj instanceof File) {
				workingVideo = Video.loadFromFile(((File) inputObj).getAbsolutePath());
				disposeWorkingVideo = true;
			} else if (inputObj instanceof String) {
				workingVideo = Video.loadFromFile((String) inputObj);
				disposeWorkingVideo = true;
			} else {
				setError("Unsupported input type. Provide Video, File, or String path");
				return;
			}


			// Build new frames by time-scaling
			List<java.awt.image.BufferedImage> srcFrames = workingVideo.getFrames();
			int srcCount = srcFrames != null ? srcFrames.size() : 0;
			if (srcCount == 0) {
				setError("Input video has no frames");
				return;
			}

			int dstCount = (int) Math.max(1, Math.round(srcCount / speed));
			List<java.awt.image.BufferedImage> dstFrames = new ArrayList<>(dstCount);
			String iconLabel = ">>x" + trimTrailingZeros(speed);
			for (int k = 0; k < dstCount; k++) {
				int srcIndex = (int) Math.floor(Math.min(srcCount - 1, k * speed));
				java.awt.image.BufferedImage src = srcFrames.get(srcIndex);
				if (Boolean.TRUE.equals(addIcon)) {
					dstFrames.add(drawSpeedIcon(src, iconLabel));
				} else {
					dstFrames.add(src);
				}
			}

			byte[] srcAudio = workingVideo.getAudioData();
			byte[] dstAudio = null;
			javax.sound.sampled.AudioFormat audioFormat = workingVideo.getAudioFormat();
			if (srcAudio != null && audioFormat != null && audioFormat.getFrameSize() > 0) {
				dstAudio = resamplePcmNearest(srcAudio, audioFormat.getFrameSize(), speed);
			}

			float frameRate = workingVideo.getFrameRate();
			double newDuration = dstFrames.size() / (double) frameRate;
			Video result = new Video(dstFrames, dstAudio, frameRate, audioFormat, workingVideo.getWidth(), workingVideo.getHeight(), newDuration);
			getAttribute("outputVideo").setValue(result);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Error changing video speed: " + e.getMessage());
		} finally {
			if (disposeWorkingVideo && workingVideo != null) {
				try { workingVideo.dispose(); } catch (Exception ignore) {}
			}
		}
 	}

	private byte[] resamplePcmNearest(byte[] source, int frameSizeBytes, double speed) {
		int srcFrames = source.length / frameSizeBytes;
		int dstFrames = Math.max(1, (int) Math.round(srcFrames / speed));
		byte[] out = new byte[dstFrames * frameSizeBytes];
		for (int i = 0; i < dstFrames; i++) {
			int srcIndex = (int) Math.floor(Math.min(srcFrames - 1, i * speed));
			int srcPos = srcIndex * frameSizeBytes;
			int dstPos = i * frameSizeBytes;
			System.arraycopy(source, srcPos, out, dstPos, frameSizeBytes);
		}
		return out;
	}

	private String trimTrailingZeros(double value) {
		String s = String.format("%.3f", value);
		// Remove trailing zeros and optional decimal point
		s = s.indexOf('.') >= 0 ? s.replaceAll("\\.?0+$", "") : s;
		return s;
	}

	private java.awt.image.BufferedImage drawSpeedIcon(java.awt.image.BufferedImage src, String label) {
		java.awt.image.BufferedImage copy = new java.awt.image.BufferedImage(src.getWidth(), src.getHeight(), src.getType());
		Graphics2D g = copy.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.drawImage(src, 0, 0, null);
		Font font = new Font("SansSerif", Font.BOLD, 24);
		g.setFont(font);
		FontMetrics fm = g.getFontMetrics();
		int padding = 10;
		int textW = fm.stringWidth(label);
		int textH = fm.getAscent();
		int boxW = textW + padding * 2;
		int boxH = textH + padding * 2;
		int x = 10;
		int y = src.getHeight() - boxH - 10;
		g.setComposite(AlphaComposite.SrcOver.derive(0.5f));
		g.setColor(Color.BLACK);
		g.fillRect(x, y, boxW, boxH);
		g.setComposite(AlphaComposite.SrcOver);
		g.setColor(Color.WHITE);
		g.drawString(label, x + padding, y + padding + textH - fm.getDescent());
		g.dispose();
		return copy;
	}

  private void setError(String errorMessage) {
		// Clear output and set error
		if (getAttribute("outputVideo") != null) {
			getAttribute("outputVideo").setValue(null);
		}
		getAttribute("error").setValue(errorMessage);
	}
}


