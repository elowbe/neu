package clovis;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.geom.Area;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;
import com.neoloom.gui.NeuUI;

/**
 * Reusable, modal tutorial surface with a moving Clovis, speech bubble,
 * back/next controls, progress, and a spotlight that can target any UI box on
 * any camera.
 */
public final class GuidedTutorialDisplay extends Display {
	private static final long serialVersionUID = 1L;

	private static final Color SCRIM = new Color(0, 0, 0, 184);
	private static final Color BUBBLE = NeuUI.PANEL;
	private static final Color BUBBLE_BORDER = NeuUI.HAIRLINE;
	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color ACCENT = NeuUI.accent();

	private static final Font COMMAND_FONT = new Font(Font.MONOSPACED, Font.PLAIN, 12);
	private static final int CARD_GAP = 14;
	private static final int SCREEN_MARGIN = 22;
	private static final int TARGET_GAP = 30;
	private static final int BUTTON_HEIGHT = 32;

	/** A mutable box paired with the camera whose world coordinates it uses. */
	public record Target(Camera camera, Box bounds, String label) {
		public Target {
			Objects.requireNonNull(camera, "camera");
			Objects.requireNonNull(bounds, "bounds");
		}

		public static Target display(Display display, String label) {
			return display == null ? null : new Target(display.getCamera(), display.bounds, label);
		}

		public static Target local(Display display, Rectangle area, String label) {
			if (area == null || area.isEmpty()) return null;
			Vector2D origin = display.bounds.position;
			return new Target(display.getCamera(), new Box(origin.x + area.x, origin.y + area.y,
					area.width, area.height), label);
		}
	}

	/** Read once per frame so a background check can update the instructions in place. */
	record Content(String message, String command) {}

	/** One speech beat in a tutorial program. Actions should be idempotent. */
	public static final class Step {
		private final String title;
		private final Supplier<Content> content;
		private final Runnable recheck;
		private final Supplier<Target> targetSupplier;
		private final Float cameraZoom;
		private final Runnable onEnter;

		public Step(String title, String message, Supplier<Target> targetSupplier, Runnable onEnter) {
			this(title, message, targetSupplier, null, onEnter);
		}

		public Step(String title, String message, Supplier<Target> targetSupplier, Float cameraZoom,
				Runnable onEnter) {
			this(title, () -> new Content(message, null), targetSupplier, cameraZoom, onEnter, null);
		}

		Step(String title, Supplier<Content> content, Supplier<Target> targetSupplier, Float cameraZoom,
				Runnable onEnter, Runnable recheck) {
			this.title = Objects.requireNonNullElse(title, "");
			this.content = content;
			this.recheck = recheck;
			this.targetSupplier = targetSupplier;
			this.cameraZoom = cameraZoom;
			this.onEnter = onEnter;
		}

		public String title() {
			return title;
		}

		public String message() {
			return content.get().message();
		}

		private Target target() {
			return targetSupplier == null ? null : targetSupplier.get();
		}

		private void enter(Neu neu) {
			if (cameraZoom != null) {
				neu.requestCameraZoom(cameraZoom);
			}
			if (onEnter != null) {
				onEnter.run();
			}
		}
	}

	private final Neu neu;
	private final String tutorialTitle;
	private final List<Step> steps;
	private final Runnable completionAction;
	private final Runnable cancelAction;
	private final String finishLabel;
	private final Predicate<KeyEvent> keyboard = this::handleKey;
	private final Clovis clovis = new Clovis();
	private final Rectangle previousButton = new Rectangle();
	private final Rectangle nextButton = new Rectangle();
	private final Rectangle closeButton = new Rectangle();
	private final Rectangle copyButton = new Rectangle();
	private final Rectangle recheckButton = new Rectangle();
	private String displayedCommand;
	private String copyFeedback;
	private long copyTime;
	private int bubbleHeight = 244;

	private int stepIndex;
	private float pulse;
	private float bubbleX;
	private float bubbleY;
	private boolean mascotOnLeft = true;
	private boolean closed;
	private boolean pressed;
	private Target target;
	private Rectangle2D.Float screenTarget;

	public GuidedTutorialDisplay(Neu neu, String tutorialTitle, List<Step> steps,
			Runnable completionAction, Runnable cancelAction) {
		this(neu, tutorialTitle, steps, "Run graph", completionAction, cancelAction);
	}

	GuidedTutorialDisplay(Neu neu, String tutorialTitle, List<Step> steps, String finishLabel,
			Runnable completionAction, Runnable cancelAction) {
		super(neu, neu.getCamera(neu.cameras.size() - 1), new Box());
		if (steps == null || steps.isEmpty()) {
			throw new IllegalArgumentException("A guided tutorial needs at least one step");
		}
		this.neu = neu;
		this.tutorialTitle = Objects.requireNonNullElse(tutorialTitle, "Quick start");
		this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
		this.completionAction = completionAction;
		this.cancelAction = cancelAction;
		this.finishLabel = finishLabel;
		// Settings and the catalog use the same camera just below this overlay.
		elevation = Integer.MAX_VALUE;
		movable = false;
		focusable = true;
		hoverable = true;
		neu.addKeyInterceptor(keyboard);
		syncBounds();
		steps.get(0).enter(neu);
		takeFocus();
	}

	public int getStepIndex() {
		return stepIndex;
	}

	public int getStepCount() {
		return steps.size();
	}

	public void next() {
		if (closed) {
			return;
		}
		if (stepIndex >= steps.size() - 1) {
			finish();
			return;
		}
		copyFeedback = null;
		stepIndex++;
		steps.get(stepIndex).enter(neu);
	}

	public void previous() {
		if (closed || stepIndex == 0) {
			return;
		}
		copyFeedback = null;
		stepIndex--;
		steps.get(stepIndex).enter(neu);
	}

	public void cancel() {
		close(false);
	}

	private void finish() {
		close(true);
	}

	private void close(boolean completed) {
		if (closed) {
			return;
		}
		closed = true;
		destroy();
		Runnable action = completed ? completionAction : cancelAction;
		if (action != null) {
			action.run();
		}
	}

	@Override
	public void destroy() {
		if (isDestroyed()) {
			return;
		}
		neu.removeKeyInterceptor(keyboard);
		super.destroy();
	}

	@Override
	public void draw(Graphics2D graphics) {
		syncBounds();

		Object oldAntialiasing = graphics.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object oldTextAntialiasing = graphics.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
		Stroke oldStroke = graphics.getStroke();
		Font oldFont = graphics.getFont();
		graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
				RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

		Step step = steps.get(stepIndex);
		Content content = step.content.get();
		// Read after the highlighted panel has laid out its controls for this frame.
		target = currentTarget();
		screenTarget = toScreen(target);
		int innerWidth = bubbleWidth() - 44;
		List<String> lines = wrap(content.message(), graphics.getFontMetrics(NeuUI.bodyFont()), innerWidth);
		List<String> code = content.command() == null ? List.of()
				: wrap(content.command(), graphics.getFontMetrics(COMMAND_FONT), innerWidth - 90);
		int commandHeight = code.isEmpty() ? 0 : Math.max(44, code.size() * 17 + 18);
		bubbleHeight = Math.max(218, 170 + lines.size() * 20 + commandHeight);
		updateTargetAndLayout();
		drawSpotlight(graphics);
		drawSpeechBubble(graphics, step, lines, code, commandHeight);
		displayedCommand = content.command();
		clovis.draw(graphics);

		graphics.setStroke(oldStroke);
		graphics.setFont(oldFont);
		if (oldAntialiasing != null) {
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, oldAntialiasing);
		}
		if (oldTextAntialiasing != null) {
			graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, oldTextAntialiasing);
		}
	}

	private void drawSpotlight(Graphics2D graphics) {
		Area dimmed = new Area(new Rectangle2D.Float(0, 0, neu.getWidth(), neu.getHeight()));
		if (screenTarget != null) {
			float padding = 10;
			RoundRectangle2D.Float hole = new RoundRectangle2D.Float(screenTarget.x - padding,
					screenTarget.y - padding, screenTarget.width + padding * 2,
					screenTarget.height + padding * 2, 20, 20);
			dimmed.subtract(new Area(hole));
		}
		graphics.setColor(SCRIM);
		graphics.fill(dimmed);

		if (screenTarget == null) {
			return;
		}
		float glow = (float) ((Math.sin(pulse) + 1d) * 2.5d);
		graphics.setStroke(new BasicStroke(3f));
		graphics.setColor(NeuUI.withAlpha(ACCENT, 0.9f));
		graphics.draw(new RoundRectangle2D.Float(screenTarget.x - 10 - glow, screenTarget.y - 10 - glow,
				screenTarget.width + 20 + glow * 2, screenTarget.height + 20 + glow * 2, 22, 22));
		graphics.setStroke(new BasicStroke(1f));
		graphics.setColor(new Color(255, 255, 255, 125));
		graphics.draw(new RoundRectangle2D.Float(screenTarget.x - 5, screenTarget.y - 5,
				screenTarget.width + 10, screenTarget.height + 10, 16, 16));
	}

	private void drawSpeechBubble(Graphics2D graphics, Step step, List<String> lines,
			List<String> code, int commandHeight) {
		int bubbleWidth = bubbleWidth();
		int x = Math.round(bubbleX);
		int y = Math.round(bubbleY);
		int avatarY = Math.round(clovis.getY());

		graphics.setColor(BUBBLE);
		graphics.fillRoundRect(x, y, bubbleWidth, bubbleHeight, NeuUI.WINDOW_ARC, NeuUI.WINDOW_ARC);
		graphics.setColor(BUBBLE_BORDER);
		graphics.setStroke(new BasicStroke(1.5f));
		graphics.drawRoundRect(x, y, bubbleWidth, bubbleHeight, NeuUI.WINDOW_ARC, NeuUI.WINDOW_ARC);

		int tailCenterY = Math.max(y + 54, Math.min(y + bubbleHeight - 52, avatarY + Clovis.SIZE / 2));
		Polygon tail = new Polygon();
		if (mascotOnLeft) {
			tail.addPoint(x + 1, tailCenterY - 12);
			tail.addPoint(x - 17, tailCenterY);
			tail.addPoint(x + 1, tailCenterY + 12);
		} else {
			tail.addPoint(x + bubbleWidth - 1, tailCenterY - 12);
			tail.addPoint(x + bubbleWidth + 17, tailCenterY);
			tail.addPoint(x + bubbleWidth - 1, tailCenterY + 12);
		}
		graphics.setColor(BUBBLE);
		graphics.fillPolygon(tail);
		graphics.setColor(BUBBLE_BORDER);
		graphics.drawPolyline(tail.xpoints, tail.ypoints, tail.npoints);

		int padding = 22;
		graphics.setFont(Neu.font_small_bold.deriveFont(12f));
		graphics.setColor(ACCENT);
		String kicker = (stepIndex + 1) + " / " + steps.size() + "    " + tutorialTitle;
		graphics.drawString(NeuUI.fit(graphics.getFontMetrics(), kicker, bubbleWidth - padding - 48), x + padding, y + 28);

		graphics.setFont(Neu.font_bold.deriveFont(19f));
		graphics.setColor(TEXT);
		graphics.drawString(NeuUI.fit(graphics.getFontMetrics(), step.title(), bubbleWidth - padding * 2), x + padding, y + 58);

		graphics.setFont(NeuUI.bodyFont());
		graphics.setColor(MUTED);
		int lineY = y + 84;
		for (String line : lines) {
			graphics.drawString(line, x + padding, lineY);
			lineY += 20;
		}
		copyButton.setBounds(0, 0, 0, 0);
		if (!code.isEmpty()) {
			graphics.setColor(NeuUI.HOVER);
			graphics.fillRoundRect(x + padding, lineY - 4, bubbleWidth - padding * 2, commandHeight - 4, 14, 14);
			graphics.setFont(COMMAND_FONT);
			graphics.setColor(TEXT);
			for (int i = 0; i < code.size(); i++) {
				graphics.drawString(code.get(i), x + padding + 10, lineY + 17 + 17 * i);
			}
			copyButton.setBounds(x + bubbleWidth - padding - 72, lineY + (commandHeight - 38) / 2, 66, 28);
			drawButton(graphics, copyButton, System.nanoTime() - copyTime < 1_500_000_000L && copyFeedback != null
					? copyFeedback : "Copy", true, false);
		}

		int buttonY = y + bubbleHeight - BUTTON_HEIGHT - 16;
		if (screenTarget != null && target.label() != null && !target.label().isBlank()) {
			graphics.setFont(NeuUI.labelFont());
			graphics.setColor(new Color(211, 213, 221));
			graphics.drawString(NeuUI.fit(graphics.getFontMetrics(), target.label(),
					bubbleWidth - padding * 2), x + padding, buttonY - 16);
		}

		int previousWidth = 84;
		int nextWidth = stepIndex == steps.size() - 1 ? 128 : 86;
		previousButton.setBounds(x + padding, buttonY, previousWidth, BUTTON_HEIGHT);
		nextButton.setBounds(x + bubbleWidth - padding - nextWidth, buttonY, nextWidth, BUTTON_HEIGHT);
		closeButton.setBounds(x + bubbleWidth - 39, y + 13, 26, 26);

		drawButton(graphics, previousButton, "Back", stepIndex > 0, false);
		drawButton(graphics, nextButton,
				stepIndex == steps.size() - 1 ? finishLabel : "Next", true, true);

		NeuUI.closeButton(graphics, closeButton, isMouseInside(closeButton) ? 1f : 0f);

		int center = previousButton.x + previousButton.width;
		int gap = nextButton.x - center;
		recheckButton.setBounds(0, 0, 0, 0);
		if (step.recheck != null) {
			recheckButton.setBounds(center + (gap - 104) / 2, buttonY, 104, BUTTON_HEIGHT);
			drawButton(graphics, recheckButton, "Check again", true, false);
		} else if (gap > 50) {
			NeuUI.progress(graphics, new Rectangle(center + 18, buttonY + 14, gap - 36, 4),
					(stepIndex + 1f) / steps.size(), ACCENT);
		}
	}

	private void drawButton(Graphics2D graphics, Rectangle button, String label, boolean enabled,
			boolean primary) {
		boolean hovered = enabled && isMouseInside(button);
		NeuUI.button(graphics, button, label, null,
				primary ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.SECONDARY, hovered ? 1f : 0f, enabled);
	}

	static List<String> wrap(String text, FontMetrics metrics, int width) {
		if (text == null || text.isBlank()) {
			return List.of("");
		}
		List<String> result = new ArrayList<>();
		for (String paragraph : text.split("\\R", -1)) {
			StringBuilder line = new StringBuilder();
			for (String word : paragraph.trim().split("\\s+")) {
				String candidate = line.length() == 0 ? word : line + " " + word;
				if (line.length() > 0 && metrics.stringWidth(candidate) > width) {
					result.add(line.toString());
					line.setLength(0);
				}
				while (word.length() > 1 && metrics.stringWidth(word) > width) {
					int end = 1;
					while (end < word.length() && metrics.stringWidth(word.substring(0, end + 1)) <= width) end++;
					result.add(word.substring(0, end));
					word = word.substring(end);
				}
				line.append(line.length() == 0 ? word : " " + word);
			}
			result.add(line.toString());
		}
		return result;
	}

	@Override
	public void think(Float delta) {
		syncBounds();
		float frameDelta = delta == null ? 0f : delta;
		pulse += frameDelta * 4.2f;
		if (pulse > Math.PI * 2) {
			pulse -= (float) (Math.PI * 2);
		}
		clovis.tick(frameDelta);
		if (isMouseInside(previousButton) || isMouseInside(nextButton) || isMouseInside(closeButton)
				|| isMouseInside(copyButton) || isMouseInside(recheckButton)) {
			neu.setCustomCursor(neu.getHand());
		}
	}

	private void syncBounds() {
		bounds.set(-neu.getWidth() / 2f, -neu.getHeight() / 2f, neu.getWidth(), neu.getHeight());
	}

	private void updateTargetAndLayout() {
		int width = neu.getWidth();
		int height = neu.getHeight();
		int bubbleWidth = bubbleWidth();
		int totalWidth = bubbleWidth + CARD_GAP + Clovis.SIZE;
		float cardX;
		float cardY;

		if (screenTarget == null) {
			cardX = (width - totalWidth) / 2f;
			cardY = Math.max(72, (height - bubbleHeight) * .58f);
			mascotOnLeft = true;
		} else {
			float right = screenTarget.x + screenTarget.width + TARGET_GAP;
			float left = screenTarget.x - totalWidth - TARGET_GAP;
			cardY = (float) screenTarget.getCenterY() - bubbleHeight / 2f;
			if (right + totalWidth <= width - SCREEN_MARGIN) {
				cardX = right;
				mascotOnLeft = true;
			} else if (left >= SCREEN_MARGIN) {
				cardX = left;
				mascotOnLeft = false;
			} else {
				cardX = (float) Math.max(SCREEN_MARGIN, Math.min(width - totalWidth - SCREEN_MARGIN,
						screenTarget.getCenterX() - totalWidth / 2f));
				mascotOnLeft = true;
				float below = screenTarget.y + screenTarget.height + 26;
				float above = screenTarget.y - bubbleHeight - 26;
				boolean roomBelow = below + bubbleHeight <= height - SCREEN_MARGIN;
				cardY = roomBelow || screenTarget.getCenterY() < height / 2f ? below : above;
			}
		}

		cardX = Math.max(SCREEN_MARGIN, Math.min(width - totalWidth - SCREEN_MARGIN, cardX));
		cardY = Math.max(SCREEN_MARGIN, Math.min(height - bubbleHeight - SCREEN_MARGIN, cardY));
		bubbleX = mascotOnLeft ? cardX + Clovis.SIZE + CARD_GAP : cardX;
		bubbleY = cardY;
		float avatarX = mascotOnLeft ? cardX : cardX + bubbleWidth + CARD_GAP;
		float avatarY = cardY + (bubbleHeight - Clovis.SIZE) / 2f;
		clovis.moveTo(avatarX, avatarY);
	}

	private int bubbleWidth() {
		int available = neu.getWidth() - Clovis.SIZE - CARD_GAP - SCREEN_MARGIN * 2;
		// Prefer a narrower bubble alongside a tall editor over covering part of its code.
		if (screenTarget != null) {
			float space = Math.max(screenTarget.x, neu.getWidth() - screenTarget.x - screenTarget.width);
			int beside = (int) space - Clovis.SIZE - CARD_GAP - SCREEN_MARGIN - TARGET_GAP;
			if (beside >= 364) available = Math.min(available, beside);
		}
		return Math.max(364, Math.min(490, available));
	}

	private Target currentTarget() {
		try {
			return steps.get(stepIndex).target();
		} catch (RuntimeException ignored) {
			return null;
		}
	}

	private Rectangle2D.Float toScreen(Target target) {
		if (target == null || target.bounds().isEmpty()) {
			return null;
		}
		Vector2D position = target.camera().worldToScreen(target.bounds().position.clone());
		float zoom = target.camera().zoom;
		return new Rectangle2D.Float(position.x, position.y,
				Math.max(1, target.bounds().size.x * zoom), Math.max(1, target.bounds().size.y * zoom));
	}

	private boolean isMouseInside(Rectangle rectangle) {
		Vector2D mouse = getCamera().getWorldMouse();
		int x = Math.round(mouse.x - bounds.position.x);
		int y = Math.round(mouse.y - bounds.position.y);
		return rectangle.contains(x, y);
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		// A catalog click opens the overlay on mouse down. Ignore its matching release.
		if (button != ButtonType.LEFT || !pressed) return;
		pressed = false;
		if (!isHovered()) return;
		if (isMouseInside(closeButton)) {
			cancel();
		} else if (isMouseInside(copyButton) && displayedCommand != null) {
			try {
				Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(displayedCommand), null);
				copyFeedback = "Copied";
			} catch (IllegalStateException | SecurityException unavailable) {
				copyFeedback = "Retry";
			}
			copyTime = System.nanoTime();
		} else if (isMouseInside(recheckButton) && steps.get(stepIndex).recheck != null) {
			steps.get(stepIndex).recheck.run();
		} else if (stepIndex > 0 && isMouseInside(previousButton)) {
			previous();
		} else if (isMouseInside(nextButton)) {
			next();
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) pressed = true;
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	/** Keep graph shortcuts and Settings save/cancel handlers behind this modal surface. */
	private boolean handleKey(KeyEvent event) {
		if (closed) return false;
		if (event.getID() == KeyEvent.KEY_PRESSED) {
			switch (event.getKeyCode()) {
			case KeyEvent.VK_ESCAPE -> cancel();
			case KeyEvent.VK_LEFT -> previous();
			case KeyEvent.VK_RIGHT, KeyEvent.VK_ENTER -> next();
			}
		}
		return true;
	}
}
