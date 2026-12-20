package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.loom.gui.LoomUiTheme;
import com.loom.gui.SynchronizedVideoPlayback;
import com.loom.gui.SynchronizedVideoPlayback.FramePair;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import org.json.JSONObject;
import javax.imageio.ImageIO;

public class UiImageComparisonNode extends BaseUINode {
    {
        nodeDescription = "Embeds an interactive image/video comparison viewer in the graph UI, fitting content inside maximum dimensions without upscaling and supporting mixed still/video sources. With click-to-toggle on, clicking the image swaps between left and right instead of using a split bar.";
    }


	public UiImageComparisonNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, Object.class, "left", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "right", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		getAttribute("width").setValue(512);
		getAttribute("height").setValue(512);
		addAttribute(new Attribute(this, Boolean.class, "click-to-toggle", IOState.INPUT, false));
		getAttribute("click-to-toggle").setValue(false);
		category = "UI";
	}

	@Override
	public void execute() {
		try {
			Object leftInput = getAttribute("left").getValue();
			Object rightInput = getAttribute("right").getValue();
			
			// Determine types
			BufferedImage leftImage = null;
			Video leftVideo = null;
			BufferedImage rightImage = null;
			Video rightVideo = null;
			
			if (leftInput instanceof BufferedImage) {
				leftImage = (BufferedImage) leftInput;
			} else if (leftInput instanceof Video) {
				leftVideo = (Video) leftInput;
			}
			
			if (rightInput instanceof BufferedImage) {
				rightImage = (BufferedImage) rightInput;
			} else if (rightInput instanceof Video) {
				rightVideo = (Video) rightInput;
			}

			int maxW = getAttribute("width").getValue() instanceof Number
					? ((Number) getAttribute("width").getValue()).intValue()
					: 512;
			int maxH = getAttribute("height").getValue() instanceof Number
					? ((Number) getAttribute("height").getValue()).intValue()
					: 512;

			int baseW = 1;
			int baseH = 1;
			boolean hasAnyContent = leftImage != null || leftVideo != null || rightImage != null || rightVideo != null;
			if (hasAnyContent) {
				int lw = leftImage != null ? leftImage.getWidth() : leftVideo != null ? leftVideo.getWidth() : 1;
				int rw = rightImage != null ? rightImage.getWidth() : rightVideo != null ? rightVideo.getWidth() : 1;
				int lh = leftImage != null ? leftImage.getHeight() : leftVideo != null ? leftVideo.getHeight() : 1;
				int rh = rightImage != null ? rightImage.getHeight() : rightVideo != null ? rightVideo.getHeight() : 1;
				baseW = Math.max(lw, rw);
				baseH = Math.max(lh, rh);
			}

			final int ww;
			final int hh;
			if (hasAnyContent) {
				double scale = Math.min((double) Math.max(1, maxW) / Math.max(baseW, 1),
						(double) Math.max(1, maxH) / Math.max(baseH, 1));
				if (scale > 1.0)
					scale = 1.0;
				ww = Math.max(1, (int) Math.round(baseW * scale));
				hh = Math.max(1, (int) Math.round(baseH * scale));
			} else {
				ww = Math.max(1, maxW);
				hh = Math.max(1, maxH);
			}

			boolean clickToToggle = Boolean.TRUE.equals(getAttributeValueAs("click-to-toggle", Boolean.class));
			ImageComparisonValDisplay display = new ImageComparisonValDisplay(ww, hh, leftImage, rightImage, leftVideo,
					rightVideo, clickToToggle);

			getGraph().createdDisplays.add(display);
			setUIOutput(display);
			super.execute();
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	private class ImageComparisonValDisplay extends Display implements ValuableDisplay {
		private BufferedImage left;
		private BufferedImage right;
		private SynchronizedVideoPlayback videoPlayback;
		private final int ww;
		private final int hh;
		private int splitPosition;
		private boolean playersDestroyed;
		/** When true, clicking the image swaps sides instead of showing a split bar. */
		private final boolean clickToToggle;
		private boolean showingRight;

		public ImageComparisonValDisplay(int ww, int hh, BufferedImage left, BufferedImage right, Video leftVideo,
				Video rightVideo, boolean clickToToggle) {
			super(UiImageComparisonNode.this.getGraphicsPanel(), UiImageComparisonNode.this.getCamera(),
					new Box(0, 0, ww, hh));
			this.left = left;
			this.right = right;
			this.ww = ww;
			this.hh = hh;
			this.splitPosition = ww / 2;
			this.clickToToggle = clickToToggle;
			if (leftVideo != null || rightVideo != null) {
				this.videoPlayback = new SynchronizedVideoPlayback(graphicsPanel, getCamera(), leftVideo, rightVideo,
						ww, hh);
			}
		}

		@Override
		public void draw(Graphics2D g2d) {
			Graphics2D g2 = (Graphics2D) g2d.create();
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			bounds.size.set(ww, hh);
			g2.setColor(LoomUiTheme.BACKGROUND);
			g2.fillRoundRect(0, 0, ww, hh, 12, 12);

			FramePair videoFrames = videoPlayback == null ? null : videoPlayback.getFrames();
			BufferedImage leftCurrent = left != null ? left : videoFrames == null ? null : videoFrames.getLeft();
			BufferedImage rightCurrent = right != null ? right : videoFrames == null ? null : videoFrames.getRight();

			if (clickToToggle) {
				BufferedImage shown = showingRight ? rightCurrent : leftCurrent;
				if (shown != null) {
					java.awt.Rectangle r = fittedRect(shown);
					g2.drawImage(shown, r.x, r.y, r.x + r.width, r.y + r.height, 0, 0, shown.getWidth(),
							shown.getHeight(), null);
				}
				g2.setColor(isFocused() ? LoomUiTheme.ACCENT : LoomUiTheme.BORDER);
				g2.drawRoundRect(0, 0, ww - 1, hh - 1, 12, 12);
				g2.dispose();
				return;
			}

			java.awt.Shape oldClip = g2.getClip();

			if (leftCurrent != null) {
				double scaleL = Math.min((double) ww / Math.max(1, leftCurrent.getWidth()),
						(double) hh / Math.max(1, leftCurrent.getHeight()));
				int drawLW = Math.max(1, (int) Math.round(leftCurrent.getWidth() * scaleL));
				int drawLH = Math.max(1, (int) Math.round(leftCurrent.getHeight() * scaleL));
				int dx = (ww - drawLW) / 2;
				int dy = (hh - drawLH) / 2;
				g2.setClip(0, 0, splitPosition, hh);
				g2.drawImage(leftCurrent, dx, dy, dx + drawLW, dy + drawLH, 0, 0, leftCurrent.getWidth(), leftCurrent.getHeight(), null);
			}

			if (rightCurrent != null) {
				double scaleR = Math.min((double) ww / Math.max(1, rightCurrent.getWidth()),
						(double) hh / Math.max(1, rightCurrent.getHeight()));
				int drawRW = Math.max(1, (int) Math.round(rightCurrent.getWidth() * scaleR));
				int drawRH = Math.max(1, (int) Math.round(rightCurrent.getHeight() * scaleR));
				int dx = (ww - drawRW) / 2;
				int dy = (hh - drawRH) / 2;
				g2.setClip(splitPosition, 0, ww - splitPosition, hh);
				g2.drawImage(rightCurrent, dx, dy, dx + drawRW, dy + drawRH, 0, 0, rightCurrent.getWidth(), rightCurrent.getHeight(), null);
			}

			g2.setClip(oldClip);
			g2.setColor(LoomUiTheme.ACCENT);
			g2.drawLine(splitPosition, 0, splitPosition, hh);
			g2.setColor(isFocused() ? LoomUiTheme.ACCENT : LoomUiTheme.BORDER);
			g2.drawRoundRect(0, 0, ww - 1, hh - 1, 12, 12);
			g2.dispose();
		}

		/** Where a frame lands once fitted (centered, aspect kept) inside the display. */
		private java.awt.Rectangle fittedRect(BufferedImage frame) {
			double scale = Math.min((double) ww / Math.max(1, frame.getWidth()),
					(double) hh / Math.max(1, frame.getHeight()));
			int w = Math.max(1, (int) Math.round(frame.getWidth() * scale));
			int h = Math.max(1, (int) Math.round(frame.getHeight() * scale));
			return new java.awt.Rectangle((ww - w) / 2, (hh - h) / 2, w, h);
		}

		private BufferedImage shownFrame() {
			if (showingRight ? right != null : left != null) {
				return showingRight ? right : left;
			}
			FramePair frames = videoPlayback == null ? null : videoPlayback.getFrames();
			return frames == null ? null : showingRight ? frames.getRight() : frames.getLeft();
		}

		/** True when the mouse is over the visible image itself, not the letterbox around it. */
		private boolean overShownImage(Vector2D mouse) {
			BufferedImage frame = shownFrame();
			if (frame == null || !bounds.contains(mouse)) {
				return false;
			}
			java.awt.Rectangle r = fittedRect(frame);
			return r.contains(mouse.x - bounds.position.x, mouse.y - bounds.position.y);
		}

		@Override
		public void think(Float delta) {
			Vector2D localMouse = getCamera().getWorldMouse();
			if (clickToToggle) {
				if (overShownImage(localMouse)) {
					graphicsPanel.setCustomCursor(graphicsPanel.getHand());
				}
			} else if (isHovered()) {
				graphicsPanel.setCustomCursor(graphicsPanel.getHand());
			}
			if (!clickToToggle && bounds.contains(localMouse)) {
				int localX = (int) (localMouse.x - bounds.position.x);
				splitPosition = Math.max(0, Math.min(bounds.getWidth(), localX));
			}
			if (delta != null && delta > 0) {
				if (videoPlayback != null) {
					videoPlayback.update(delta);
				}
			}
		}

		@Override
		public void onFocus() {
		}

		@Override
		public void onMouseDown(Vector2D mouse, ButtonType button) {
			if (button != ButtonType.LEFT) {
				return;
			}
			if (clickToToggle) {
				if (overShownImage(mouse)) {
					showingRight = !showingRight;
				}
			} else if (bounds.contains(mouse)) {
				togglePlayback();
			}
		}

		@Override
		public void onMouseUp(Vector2D mouse, ButtonType button) {
		}

		@Override
		public void onScroll(Vector2D mouse, int amount) {
			if (bounds.contains(mouse)) {
				scrubPlayers(amount);
			}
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

		@Override
		public void destroy() {
			if (!playersDestroyed) {
				playersDestroyed = true;
				if (videoPlayback != null) {
					videoPlayback.destroy();
					videoPlayback = null;
				}
			}
			super.destroy();
		}

		@Override
		public Object getValue() {
			JSONObject obj = new JSONObject();
			try {
				if (left != null)
					obj.put("left", com.jinteractive.gui.ImageDisplay.toBase64String(left));
				if (right != null)
					obj.put("right", com.jinteractive.gui.ImageDisplay.toBase64String(right));
			} catch (Exception ignore) {
			}
			return obj;
		}

		@Override
		public void setValue(Object value) {
			try {
				// Handle array-like structures: first element = left, second element = right
				if (value instanceof org.json.JSONArray) {
					org.json.JSONArray arr = (org.json.JSONArray) value;
					if (arr.length() > 0) {
						BufferedImage img = decodeImage(arr.get(0));
						if (img != null)
							this.left = img;
					}
					if (arr.length() > 1) {
						BufferedImage img = decodeImage(arr.get(1));
						if (img != null)
							this.right = img;
					}
					return;
				}
				
				if (value instanceof java.util.List) {
					java.util.List<?> list = (java.util.List<?>) value;
					if (list.size() > 0) {
						BufferedImage img = decodeImage(list.get(0));
						if (img != null)
							this.left = img;
					}
					if (list.size() > 1) {
						BufferedImage img = decodeImage(list.get(1));
						if (img != null)
							this.right = img;
					}
					return;
				}
				
				if (value instanceof Object[]) {
					Object[] arr = (Object[]) value;
					if (arr.length > 0) {
						BufferedImage img = decodeImage(arr[0]);
						if (img != null)
							this.left = img;
					}
					if (arr.length > 1) {
						BufferedImage img = decodeImage(arr[1]);
						if (img != null)
							this.right = img;
					}
					return;
				}
				
				// Handle JSONObject with "left" and "right" keys (existing behavior)
				JSONObject obj = null;
				if (value instanceof JSONObject) {
					obj = (JSONObject) value;
				} else if (value instanceof String) {
					String s = (String) value;
					// Try parsing as JSONArray first
					try {
						if (s.trim().startsWith("[")) {
							org.json.JSONArray arr = new org.json.JSONArray(s);
							setValue(arr); // Recursively handle
							return;
						}
					} catch (Exception ignore) {
					}
					// Try parsing as JSONObject
					try {
						obj = new JSONObject(s);
					} catch (Exception e) {
						obj = null;
					}
				}

				if (obj != null) {
					if (obj.has("left")) {
						BufferedImage img = decodeImage(obj.get("left"));
						if (img != null)
							this.left = img;
					}
					if (obj.has("right")) {
						BufferedImage img = decodeImage(obj.get("right"));
						if (img != null)
							this.right = img;
					}
				}
			} catch (Exception e) {
				e.printStackTrace();
			}
		}

		private BufferedImage decodeImage(Object raw) {
			try {
				if (raw == null)
					return null;
				if (raw instanceof BufferedImage)
					return (BufferedImage) raw;
				if (raw instanceof byte[]) {
					byte[] bytes = (byte[]) raw;
					String maybe = new String(bytes, StandardCharsets.UTF_8);
					return decodeFromString(maybe);
				}
				if (raw instanceof String) {
					return decodeFromString((String) raw);
				}
			} catch (Exception ignore) {
			}
			return null;
		}

		private BufferedImage decodeFromString(String data) {
			try {
				if (data == null || data.trim().isEmpty())
					return null;
				if (com.jinteractive.gui.ImageDisplay.isBase64(data)) {
					return com.jinteractive.gui.ImageDisplay.convertImage(data);
				}
				File f = new File(data);
				if (f.exists() && f.isFile()) {
					return ImageIO.read(f);
				}
			} catch (Exception ignore) {
			}
			return null;
		}
	}
}
