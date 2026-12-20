package clovis;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;
import com.neoloom.gui.NeuUI;

/** Shared Neu-window chrome for Clovis onboarding and tutorial discovery. */
abstract class TutorialWindowDisplay extends Display implements KeyListener {
	private static final long serialVersionUID = 1L;

	protected static final int HEADER_HEIGHT = NeuUI.HEADER_HEIGHT;
	protected static final int FOOTER_HEIGHT = NeuUI.FOOTER_HEIGHT;
	protected static final int PADDING = 22;
	protected static final Color BACKGROUND = NeuUI.PANEL;
	protected static final Color BORDER = NeuUI.HAIRLINE;
	protected static final Color TEXT = NeuUI.TEXT;
	protected static final Color MUTED = NeuUI.MUTED;
	protected static final Color DIM = NeuUI.DIM;
	protected static final Color ACCENT = NeuUI.accent();
	protected static final Color SUCCESS = NeuUI.SUCCESS;

	private final NeuUI.Motion motion = new NeuUI.Motion();
	private static final javax.swing.Icon TUTORIAL_ICON;
	static {
		jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
		TUTORIAL_ICON = jiconfont.swing.IconFontSwing.buildIcon(
				jiconfont.icons.font_awesome.FontAwesome.GRADUATION_CAP, 13, ACCENT);
	}


	protected final Neu neu;
	protected final int windowWidth;
	protected final int windowHeight;
	private final String windowTitle;
	private final Rectangle closeBounds = new Rectangle();
	private volatile List<Rectangle> buttonBounds = List.of();
	private List<Rectangle> buildingButtonBounds;
	private boolean showing;

	protected TutorialWindowDisplay(Neu neu, int width, int height, String title) {
		super(neu, neu.getCamera(Math.min(4, neu.cameras.size() - 1)), new Box(0, 0, width, height));
		this.neu = neu;
		windowWidth = width;
		windowHeight = height;
		windowTitle = title == null ? "Tutorials" : title;
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 2;
		neu.addKeyListener(this);
	}

	public final void show() {
		showing = true;
		enabled = true;
		bounds.position.set(-windowWidth / 2f, -windowHeight / 2f);
		bringToFront();
		takeFocus();
	}

	@Override
	public final boolean onScreen() {
		return true;
	}

	@Override
	public final void paint(Graphics2D graphics) {
		if (showing) {
			bounds.position.set(-windowWidth / 2f, -windowHeight / 2f);
		} else {
			bounds.position.set(-1_000_000, -1_000_000);
		}
		super.paint(graphics);
	}

	@Override
	public void destroy() {
		if (isDestroyed()) {
			return;
		}
		showing = false;
		neu.removeKeyListener(this);
		super.destroy();
	}

	@Override
	public final void draw(Graphics2D target) {
		buildingButtonBounds = new ArrayList<>();
		Graphics2D graphics = (Graphics2D) target.create();
		try {
			NeuUI.enterWindow(graphics, this, windowWidth, windowHeight, motion.frame());
			NeuUI.shell(graphics, windowWidth, windowHeight);
			graphics.clip(NeuUI.shellShape(windowWidth, windowHeight));
			NeuUI.header(graphics, windowWidth, HEADER_HEIGHT, windowTitle, null, TUTORIAL_ICON, ACCENT);
			NeuUI.placeClose(closeBounds, windowWidth, HEADER_HEIGHT);
			registerButton(closeBounds);
			NeuUI.closeButton(graphics, closeBounds, motion.hover("close", closeBounds.contains(localMouse())));
			graphics.setStroke(new java.awt.BasicStroke(1f));
			drawWindowContents(graphics);
		} finally {
			graphics.dispose();
			buttonBounds = List.copyOf(buildingButtonBounds);
			buildingButtonBounds = null;
		}
	}

	protected abstract void drawWindowContents(Graphics2D graphics);

	protected abstract void onWindowMouseDown(java.awt.Point local);

	protected void onWindowKeyPressed(KeyEvent event) {
	}

	protected final void drawFooterLine(Graphics2D graphics) {
		NeuUI.divider(graphics, 0, windowHeight - FOOTER_HEIGHT, windowWidth);
	}

	protected final void drawButton(Graphics2D graphics, Rectangle rect, String label, boolean emphasized,
			boolean enabled) {
		if (enabled)
			registerButton(rect);
		NeuUI.button(graphics, rect, label, null, emphasized ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.GHOST,
				motion.hover(NeuUI.key(label, rect), enabled && rect.contains(localMouse())), enabled);
	}

	protected final int drawWrappedText(Graphics2D graphics, String text, int x, int y, int width,
			int lineHeight, int maxLines) {
		List<String> lines = wrap(text, graphics.getFontMetrics(), width);
		int count = Math.min(maxLines, lines.size());
		for (int i = 0; i < count; i++) {
			String line = lines.get(i);
			if (i == maxLines - 1 && lines.size() > maxLines) {
				line = clipText(graphics.getFontMetrics(), line + "…", width);
			}
			graphics.drawString(line, x, y + i * lineHeight);
		}
		return y + count * lineHeight;
	}

	protected final void drawImage(Graphics2D graphics, BufferedImage image, Rectangle area) {
		graphics.setColor(BACKGROUND);
		graphics.fillRoundRect(area.x, area.y, area.width, area.height, 14, 14);
		graphics.setColor(BORDER);
		graphics.drawRoundRect(area.x, area.y, area.width, area.height, 14, 14);
		if (image == null) {
			return;
		}
		double scale = Math.min((area.width - 16d) / image.getWidth(), (area.height - 16d) / image.getHeight());
		int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
		int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
		Object interpolation = graphics.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
		graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		graphics.drawImage(image, area.x + (area.width - width) / 2, area.y + (area.height - height) / 2,
				width, height, null);
		if (interpolation != null) {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
		}
	}

	protected final void registerButton(Rectangle rect) {
		if (buildingButtonBounds != null) {
			buildingButtonBounds.add(new Rectangle(rect));
		}
	}

	protected final java.awt.Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new java.awt.Point(Math.round(mouse.x), Math.round(mouse.y));
	}

	protected final Rectangle contentArea() {
		return new Rectangle(PADDING, HEADER_HEIGHT + PADDING, windowWidth - PADDING * 2,
				windowHeight - HEADER_HEIGHT - FOOTER_HEIGHT - PADDING * 2);
	}

	@Override
	public final void think(Float delta) {
		java.awt.Point mouse = localMouse();
		for (Rectangle button : buttonBounds) {
			if (button.contains(mouse)) {
				hoverCursor = neu.getHand();
				return;
			}
		}
		hoverCursor = neu.getDef();
	}

	@Override
	public final void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		java.awt.Point point = new java.awt.Point(Math.round(local.x), Math.round(local.y));
		if (closeBounds.contains(point)) {
			destroy();
			return;
		}
		onWindowMouseDown(point);
	}

	@Override
	public final void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public final void onFocus() {
	}

	@Override
	public final void keyPressed(KeyEvent event) {
		if (!isFocused()) {
			return;
		}
		if (event.getKeyCode() == KeyEvent.VK_ESCAPE) {
			destroy();
			return;
		}
		onWindowKeyPressed(event);
	}

	@Override
	public final void keyReleased(KeyEvent event) {
	}

	@Override
	public final void keyTyped(KeyEvent event) {
	}

	private static List<String> wrap(String text, FontMetrics metrics, int width) {
		List<String> result = new ArrayList<>();
		if (text == null || text.isBlank()) {
			return List.of("");
		}
		for (String paragraph : text.split("\\R", -1)) {
			StringBuilder line = new StringBuilder();
			for (String word : paragraph.trim().split("\\s+")) {
				String candidate = line.length() == 0 ? word : line + " " + word;
				if (line.length() > 0 && metrics.stringWidth(candidate) > width) {
					result.add(line.toString());
					line.setLength(0);
				}
				line.append(line.length() == 0 ? word : " " + word);
			}
			result.add(line.toString());
		}
		return result;
	}

	protected static String clipText(FontMetrics metrics, String value, int width) {
		if (value == null || metrics.stringWidth(value) <= width) {
			return value == null ? "" : value;
		}
		int end = value.length();
		while (end > 0 && metrics.stringWidth(value.substring(0, end) + "…") > width) {
			end--;
		}
		return value.substring(0, end) + "…";
	}
}
