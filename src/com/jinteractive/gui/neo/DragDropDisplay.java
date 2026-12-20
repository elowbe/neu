package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.TexturePaint;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;

import javax.imageio.ImageIO;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.FileDropTarget;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.FFmpegUtil;

/**
 * A simple drag-and-drop target that previews dropped content. - Shows a
 * rounded-rect checkered border at the configured width/height - When files are
 * dropped onto it, previews images (incl. WEBP via ffmpeg), generates a
 * thumbnail for videos (first frame via ffmpeg), or shows a short text preview
 * for text files. The display's value is set to the absolute path of the first
 * dropped file.
 */
public class DragDropDisplay extends Display implements ValuableDisplay, FileDropTarget {

	private static final int CORNER_RADIUS = 12;
	private static final int BORDER_THICKNESS = 6;
	private static final int PADDING = 8;
	private static final int TEXT_PREVIEW_MAX_CHARS = 500;

	private Object value;
	private BufferedImage previewImage;
	private String previewText;
	private String title;
	private String lastPreviewSource;

	// Animated preview state (for videos and GIFs)
	private List<BufferedImage> animFrames;
	private int animIndex;
	private float animFps = 8.0f; // low frame rate for lightweight preview
	private float animTimeAccum;

	private TexturePaint checkerPaint;

	public DragDropDisplay(GraphicsPanel panel, Camera camera, int width, int height) {
		super(panel, camera, new Box(0, 0, width, height));
		initChecker();
		this.tooltip = "";
	}

	private void initChecker() {	
		int s = 4;
		BufferedImage pattern = new BufferedImage(s * 2, s * 2, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = pattern.createGraphics();
		g.setColor(new Color(20, 20, 20));
		g.fillRect(0, 0, s * 2, s * 2);
		g.setColor(new Color(15, 15, 15));
		g.fillRect(0, 0, s, s);
		g.fillRect(s, s, s, s);
		g.dispose();
		checkerPaint = new TexturePaint(pattern, new Rectangle(0, 0, pattern.getWidth() * 4, pattern.getHeight() * 4));
	}

	@Override
	public Object getValue() {
		return value;
	}

	@Override
	public void setValue(Object value) {
		this.value = value;
		boolean updated = false;
		try {
			if (value == null) {
				this.title = null;
				this.previewImage = null;
				this.previewText = null;
				this.animFrames = null;
				this.animIndex = 0;
				updated = true;
			} else if (value instanceof File) {
				File f = (File) value;
				this.value = f.getAbsolutePath();
				updatePreviewFromFile(f);
				updated = true;
			} else if (value instanceof String) {
				String s = (String) value;
				File f = new File(s);
				if (f.exists() && f.isFile()) {
					this.value = f.getAbsolutePath();
					updatePreviewFromFile(f);
				} else {
					// Treat as label text when not a valid file path
					this.title = s;
					this.previewImage = null;
					this.previewText = null;
					this.animFrames = null;
					this.animIndex = 0;
				}
				updated = true;
			} else if (value instanceof java.nio.file.Path) {
				File f = ((java.nio.file.Path) value).toFile();
				if (f.exists() && f.isFile()) {
					this.value = f.getAbsolutePath();
					updatePreviewFromFile(f);
					updated = true;
				}
			} else if (value instanceof java.net.URI) {
				java.net.URI uri = (java.net.URI) value;
				if ("file".equalsIgnoreCase(uri.getScheme())) {
					File f = new File(uri);
					if (f.exists() && f.isFile()) {
						this.value = f.getAbsolutePath();
						updatePreviewFromFile(f);
						updated = true;
					}
				}
			} else if (value instanceof java.net.URL) {
				java.net.URL url = (java.net.URL) value;
				if ("file".equalsIgnoreCase(url.getProtocol())) {
					File f = new File(url.getPath());
					if (f.exists() && f.isFile()) {
						this.value = f.getAbsolutePath();
						updatePreviewFromFile(f);
						updated = true;
					}
				}
			} else if (value instanceof java.util.List<?>) {
				java.util.List<?> list = (java.util.List<?>) value;
				Object first = list.isEmpty() ? null : list.get(0);
				if (first instanceof File) {
					File f = (File) first;
					if (f.exists() && f.isFile()) {
						this.value = f.getAbsolutePath();
						updatePreviewFromFile(f);
						updated = true;
					}
				} else if (first instanceof String) {
					File f = new File((String) first);
					if (f.exists() && f.isFile()) {
						this.value = f.getAbsolutePath();
						updatePreviewFromFile(f);
						updated = true;
					}
				}
			} else if (value != null && value.getClass().isArray()) {
				int len = java.lang.reflect.Array.getLength(value);
				Object first = len > 0 ? java.lang.reflect.Array.get(value, 0) : null;
				if (first != null) {
					setValue(first);
					updated = true;
				}
			} else if (value instanceof BufferedImage) {
				this.previewImage = (BufferedImage) value;
				this.previewText = null;
				this.title = null;
				this.animFrames = null;
				this.animIndex = 0;
				updated = true;
			}
		} catch (Exception e) {
			this.previewImage = null;
			this.previewText = "Error: " + e.getMessage();
			this.animFrames = null;
			this.animIndex = 0;
			updated = true;
		} finally {
			if (updated) {
				resizeDisplayImage();
			}
		}
	}

	public void setSize(int w, int h) {
		bounds.size.set(w, h);
		resizeDisplayImage();
	}

	@Override
	public boolean onFilesDropped(List<File> files) {
		try {
			if (files == null || files.isEmpty())
				return false;
			File f = files.get(0);
			// if (!isHovered()) return false; // Only accept if hovered

			// If it's an image, create a temporary copy (especially for browser drops)
			String lowerName = f.getName().toLowerCase();
			if (isImageExtension(lowerName) && f.exists() && f.isFile()) {
				File tempCopy = createTemporaryImageCopy(f);
				if (tempCopy != null) {
					setValue(tempCopy.getAbsolutePath());
				} else {
					// Fallback to original if copy fails
					setValue(f.getAbsolutePath());
				}
			} else {
				setValue(f.getAbsolutePath());
			}
			takeFocus();
			return true;
		} catch (Exception e) {
			previewText = "Error: " + e.getMessage();
			return true;
		}
	}

	/**
	 * Creates a temporary file copy of an image file. This is especially useful
	 * for images dropped from web browsers, which may be temporary files that get
	 * deleted. Returns the temporary file, or null if copying fails.
	 */
	private File createTemporaryImageCopy(File sourceFile) {
		try {
			// Determine file extension from original file
			String name = sourceFile.getName();
			String ext = "";
			int lastDot = name.lastIndexOf('.');
			if (lastDot > 0 && lastDot < name.length() - 1) {
				ext = name.substring(lastDot);
			} else {
				// Default to .png if no extension found
				ext = ".png";
			}
			
			// Create temporary file with appropriate extension
			File tempFile = File.createTempFile("dragdrop_img_", ext);
			
			// Copy the file content
			Files.copy(sourceFile.toPath(), tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
			
			// Mark for deletion on exit (optional cleanup, but keep it available during session)
			// tempFile.deleteOnExit();
			
			return tempFile;
		} catch (Exception e) {
			return null;
		}
	}

	private void updatePreviewFromFile(File f) {
		this.title = f.getName();
		this.previewText = null;
		this.previewImage = null;
		this.animFrames = null;
		this.animIndex = 0;

		String lower = f.getName().toLowerCase();
		if (isImageExtension(lower)) {
			previewImage = readImageWithWebpFallback(f);
		} else if (isVideoExtension(lower)) {
			// Try to extract a short, low-res, low-FPS animated preview
			List<BufferedImage> frames = extractAnimatedPreviewFrames(f, 4, 256, 2.0);
			if (frames != null && !frames.isEmpty()) {
				this.animFrames = frames;
				this.animIndex = 0;
				this.previewImage = null;
				this.previewText = null;
			} else {
				// Fallback to single thumbnail
				previewImage = extractVideoThumbnail(f);
				if (previewImage == null) {
					previewText = "Video: " + f.getName();
				}
			}
		} else if (isTextExtension(lower)) {
			previewText = readTextPreview(f, TEXT_PREVIEW_MAX_CHARS);
		} else {
			String txt = readTextPreview(f, 256);
			if (txt != null && !txt.isEmpty()) {
				previewText = txt;
			} else {
				previewText = f.getName();
			}
		}
	}

	private boolean isImageExtension(String lowerName) {
		return lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg")
				|| lowerName.endsWith(".webp") || lowerName.endsWith(".bmp");
	}

	private boolean isVideoExtension(String lowerName) {
		return lowerName.endsWith(".mp4") || lowerName.endsWith(".webm") || lowerName.endsWith(".mov")
				|| lowerName.endsWith(".mkv") || lowerName.endsWith(".gif");
	}
	private List<BufferedImage> extractAnimatedPreviewFrames(File file, int targetFps, int targetWidth, double maxSeconds) {
		try {
			File tmpDir = File.createTempFile("dragdrop_anim_", "");
			if (!tmpDir.delete() || !tmpDir.mkdir()) {
				return null;
			}
			try {
				String ffmpeg = FFmpegUtil.getFFmpegPath();
				List<String> cmd = new ArrayList<String>();
				cmd.add(ffmpeg);
				cmd.add("-i");
				cmd.add(file.getAbsolutePath());
				// Low FPS and low resolution for preview
				cmd.add("-vf");
				cmd.add("fps=" + targetFps + ",scale=" + targetWidth + ":-1:flags=bicubic");
				cmd.add("-t");
				cmd.add(String.valueOf(maxSeconds));
				cmd.add("-y");
				cmd.add(new File(tmpDir, "frame_%05d.png").getAbsolutePath());

				ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
				Process p = pb.start();
				try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
					while (r.readLine() != null) {
					}
				}
				p.waitFor();

				File[] frames = tmpDir.listFiles((dir, name) -> name.startsWith("frame_") && name.endsWith(".png"));
				if (frames == null || frames.length == 0) {
					return null;
				}
				Arrays.sort(frames, Comparator.comparing(File::getName));

				List<BufferedImage> images = new ArrayList<BufferedImage>(frames.length);
				for (File f : frames) {
					try {
						BufferedImage img = ImageIO.read(f);
						if (img != null) images.add(img);
					} catch (Exception ignore) {}
				}
				return images;
			} finally {
				try {
					File[] toDelete = tmpDir.listFiles();
					if (toDelete != null) {
						for (File f : toDelete) try { f.delete(); } catch (Exception ignore) {}
					}
					tmpDir.delete();
				} catch (Exception ignore) {}
			}
		} catch (Exception e) {
			return null;
		}
	}


	private boolean isTextExtension(String lowerName) {
		return lowerName.endsWith(".txt") || lowerName.endsWith(".md") || lowerName.endsWith(".json")
				|| lowerName.endsWith(".csv") || lowerName.endsWith(".log") || lowerName.endsWith(".xml")
				|| lowerName.endsWith(".html") || lowerName.endsWith(".java") || lowerName.endsWith(".groovy")
				|| lowerName.endsWith(".py") || lowerName.endsWith(".ini") || lowerName.endsWith(".cfg")
				|| lowerName.endsWith(".yaml") || lowerName.endsWith(".yml");
	}

	private BufferedImage readImageWithWebpFallback(File file) {
		try {
			BufferedImage img = null;
			try {
				img = ImageIO.read(file);
			} catch (Exception ignore) {
			}
			if (img != null)
				return img;
			if (file.getName().toLowerCase().endsWith(".webp")) {
				File tmp = File.createTempFile("dragdrop_", ".png");
				try {
					String ffmpeg = FFmpegUtil.getFFmpegPath();
					java.util.List<String> cmd = new java.util.ArrayList<String>();
					cmd.add(ffmpeg);
					cmd.add("-i");
					cmd.add(file.getAbsolutePath());
					cmd.add("-frames:v");
					cmd.add("1");
					cmd.add("-y");
					cmd.add(tmp.getAbsolutePath());
					ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
					Process p = pb.start();
					try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
						while (r.readLine() != null) {
						}
					}
					p.waitFor();
					img = ImageIO.read(tmp);
				} finally {
					try {
						tmp.delete();
					} catch (Exception ignore) {
					}
				}
			}
			return img;
		} catch (Exception e) {
			return null;
		}
	}

	private BufferedImage extractVideoThumbnail(File file) {
		try {
			File tmp = File.createTempFile("dragdrop_vid_", ".png");
			try {
				String ffmpeg = FFmpegUtil.getFFmpegPath();
				java.util.List<String> cmd = new java.util.ArrayList<String>();
				cmd.add(ffmpeg);
				cmd.add("-i");
				cmd.add(file.getAbsolutePath());
				cmd.add("-frames:v");
				cmd.add("1");
				cmd.add("-y");
				cmd.add(tmp.getAbsolutePath());
				ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
				Process p = pb.start();
				try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
					while (r.readLine() != null) {
					}
				}
				p.waitFor();
				return ImageIO.read(tmp);
			} finally {
				try {
					tmp.delete();
				} catch (Exception ignore) {
				}
			}
		} catch (Exception e) {
			return null;
		}
	}

	private String readTextPreview(File file, int maxChars) {
		return file.getAbsolutePath();
//		try {
//			StringBuilder sb = new StringBuilder();
//			try (BufferedReader br = new BufferedReader(
//					new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
//				String line;
//				int remaining = maxChars;
//				while ((line = br.readLine()) != null && remaining > 0) {
//					if (line.length() + 1 > remaining) {
//						sb.append(line.substring(0, Math.max(0, remaining - 1))).append('\n');
//						break;
//					}
//					sb.append(line).append('\n');
//					remaining -= (line.length() + 1);
//				}
//			}
//			return sb.toString().trim();
//		} catch (Exception e) {
//			return null;
//		}
	}

	@Override
	public void draw(Graphics2D g2d) {
		int w = bounds.getWidth();
		int h = bounds.getHeight();

		// Background
		g2d.setColor(NeoTheme.BACKGROUND);
		g2d.fillRoundRect(0, 0, w, h, CORNER_RADIUS * 2, CORNER_RADIUS * 2);
		if (isHovered()) {
			g2d.setColor(NeoTheme.PANEL_HOVER);
			g2d.fillRoundRect(0, 0, w, h, CORNER_RADIUS * 2, CORNER_RADIUS * 2);
		}
		// Checkered border area as filled ring using Area difference
		java.awt.geom.Area outer = new java.awt.geom.Area(
				new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, CORNER_RADIUS * 2, CORNER_RADIUS * 2));
		java.awt.geom.Area inner = new java.awt.geom.Area(new java.awt.geom.RoundRectangle2D.Float(BORDER_THICKNESS,
				BORDER_THICKNESS, w - BORDER_THICKNESS * 2, h - BORDER_THICKNESS * 2,
				CORNER_RADIUS * 2 - BORDER_THICKNESS, CORNER_RADIUS * 2 - BORDER_THICKNESS));
		outer.subtract(inner);
		g2d.setPaint(isHovered() ? NeoTheme.ACCENT : NeoTheme.BORDER);
		g2d.fill(outer);

		// Hover accent

		// Content area
		int cx = PADDING + BORDER_THICKNESS;
		int cy = PADDING + BORDER_THICKNESS;
		int cw = w - (PADDING + BORDER_THICKNESS) * 2;
		int ch = h - (PADDING + BORDER_THICKNESS) * 2;

		if (animFrames != null && !animFrames.isEmpty()) {
			BufferedImage frame = animFrames.get(Math.max(0, Math.min(animIndex, animFrames.size() - 1)));
			// scale image to fit
			float sx = cw / (float) frame.getWidth();
			float sy = ch / (float) frame.getHeight();
			float s = Math.min(sx, sy);
			int iw = Math.max(1, (int) (frame.getWidth() * s));
			int ih = Math.max(1, (int) (frame.getHeight() * s));
			int ix = cx + (cw - iw) / 2;
			int iy = cy + (ch - ih) / 2;
			g2d.drawImage(frame, ix, iy, iw, ih, null);
		} else if (previewImage != null) {
			// scale image to fit
			float sx = cw / (float) previewImage.getWidth();
			float sy = ch / (float) previewImage.getHeight();
			float s = Math.min(sx, sy);
			int iw = Math.max(1, (int) (previewImage.getWidth() * s));
			int ih = Math.max(1, (int) (previewImage.getHeight() * s));
			int ix = cx + (cw - iw) / 2;
			int iy = cy + (ch - ih) / 2;
			g2d.drawImage(previewImage, ix, iy, iw, ih, null);
		} else if (previewText != null) {
			g2d.setColor(NeoTheme.TEXT);
			// Save current clip
			java.awt.Shape oldClip = g2d.getClip();
			// Set clip to content area to ensure text doesn't overflow
			g2d.setClip(cx, cy, cw, ch);
			drawWrappedString(g2d, previewText, cx + 4, cy + 4, cw - 8, cy + ch);
			// Restore clip
			g2d.setClip(oldClip);
		} else {
			g2d.setColor(NeoTheme.MUTED);
			String t = title != null ? title : "Drop files here";
			g2d.drawString(t, cx + 6, cy + g2d.getFontMetrics().getAscent() + 4);
		}
	}

	private void drawWrappedString(Graphics2D g2d, String text, int x, int y, int maxWidth, int maxY) {
		String[] words = text.split("\\s+");
		StringBuilder line = new StringBuilder();
		int yy = y;
		int lineHeight = g2d.getFontMetrics().getHeight();
		int ascent = g2d.getFontMetrics().getAscent();
		for (int i = 0; i < words.length; i++) {
			String next = (line.length() == 0 ? words[i] : line.toString() + " " + words[i]);
			int w = g2d.getFontMetrics().stringWidth(next);
			if (w > maxWidth && line.length() > 0) {
				// Check if this line would exceed vertical bounds
				if (yy + ascent >= maxY) break;
				g2d.drawString(line.toString(), x, yy + ascent);
				yy += lineHeight;
				line.setLength(0);
				line.append(words[i]);
			} else {
				line.setLength(0);
				line.append(next);
			}
		}
		if (line.length() > 0 && yy + ascent < maxY) {
			g2d.drawString(line.toString(), x, yy + ascent);
		}
	}

	@Override
	public void think(Float delta) {
		try {
			Object v = this.value;
			String source = null;
			if (v instanceof File) {
				source = ((File) v).getAbsolutePath();
			} else if (v instanceof String) {
				source = (String) v;
			}
			if (source != null && (lastPreviewSource == null || !lastPreviewSource.equals(source))) {
				File f = new File(source);
				if (f.exists() && f.isFile()) {
					updatePreviewFromFile(f);
					lastPreviewSource = source;
				} else {
					// Not a file: treat as title text
					this.title = source;
					this.previewImage = null;
					this.previewText = null;
					this.animFrames = null;
					this.animIndex = 0;
					lastPreviewSource = source;
				}
			}

			// Advance animation if available
			if (animFrames != null && !animFrames.isEmpty()) {
				float dt = (delta != null ? delta.floatValue() : 0.016f);
				animTimeAccum += dt;
				float frameDuration = 1.0f / Math.max(1.0f, animFps);
				boolean advanced = false;
				while (animTimeAccum >= frameDuration) {
					animTimeAccum -= frameDuration;
					animIndex = (animIndex + 1) % animFrames.size();
					advanced = true;
				}
				if (advanced && graphicsPanel != null) {
					try { graphicsPanel.repaint(); } catch (Exception ignore) {}
				}
			}
		} catch (Exception ignore) {
		}
	}

	@Override
	public void onFocus() {
		// no-op
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		// no-op
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// no-op
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// no-op
	}
}
