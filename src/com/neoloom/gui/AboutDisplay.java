package com.neoloom.gui;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.List;

import javax.imageio.ImageIO;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.loom.NeuDistribution;
import com.neoloom.update.NeuUpdates;
import com.neoloom.main.Neu;

/**
 * Neu-rendered "About" window, drawn with {@link NeuUI} so it shares the
 * Spotlight look: OLED black shell, hairlines, and an animated entrance.
 */
public final class AboutDisplay extends Display implements KeyListener {
	public static final int WIDTH = 480;
	public static final int HEIGHT = 336;

	private static final int HEADER_HEIGHT = NeuUI.HEADER_HEIGHT;
	private static final int FOOTER_HEIGHT = NeuUI.FOOTER_HEIGHT;
	private static final int PADDING = 24;
	private static final int ICON_SIZE = 76;
	private static final int BUTTON_HEIGHT = 36;
	private static final int ROW_HEIGHT = 28;


	private static BufferedImage icon;
	private static boolean iconLoaded;

	private final Neu owner;
	private final List<String[]> details;
	private final Rectangle closeIconBounds = new Rectangle();
	private final Rectangle copyBounds = new Rectangle();
	private final Rectangle closeBounds = new Rectangle();

	private boolean showing;
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private volatile String statusMessage = "";
	private volatile boolean statusIsError;

	public AboutDisplay(Neu owner) {
		super(owner, owner.getCamera(4), new Box(0, 0, WIDTH, HEIGHT));
		this.owner = owner;
		this.details = List.of(new String[] { "Version", NeuUpdates.versionDetails() },
				new String[] { "System", System.getProperty("os.name", "unknown") + " "
						+ System.getProperty("os.version", "") + "  •  " + System.getProperty("os.arch", "") });
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 2;
		owner.addKeyListener(this);
	}

	private static synchronized BufferedImage icon() {
		if (!iconLoaded) {
			iconLoaded = true;
			try (InputStream input = Neu.class.getResourceAsStream("/icon.png")) {
				icon = input == null ? null : ImageIO.read(input);
			} catch (Exception error) {
				icon = null;
			}
		}
		return icon;
	}

	public void show() {
		showing = true;
		enabled = true;
		motion.open();
		positionAtCenter();
		bringToFront();
		takeFocus();
	}

	/** Plays the close animation; the display is really destroyed once it finishes. */
	public void close() {
		motion.close();
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void paint(Graphics2D graphics) {
		if (showing) {
			positionAtCenter();
		} else {
			bounds.position.x = -1_000_000;
			bounds.position.y = -1_000_000;
		}
		super.paint(graphics);
	}

	private void positionAtCenter() {
		bounds.position.x = -WIDTH / 2f;
		bounds.position.y = -HEIGHT / 2f;
	}

	@Override
	public void draw(Graphics2D graphics) {
		float eased = motion.frame();
		if (motion.finished()) {
			finishClose();
			return;
		}
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			NeuUI.enterWindow(g, this, WIDTH, HEIGHT, eased);
			NeuUI.shell(g, WIDTH, HEIGHT);
			drawTitleBar(g);
			drawIdentity(g);
			drawDetailsCard(g);
			drawFooter(g);
		} finally {
			g.dispose();
		}
	}

	private void drawTitleBar(Graphics2D graphics) {
		NeuUI.header(graphics, WIDTH, HEADER_HEIGHT, "About", null, null, null);
		NeuUI.placeClose(closeIconBounds, WIDTH, HEADER_HEIGHT);
		NeuUI.closeButton(graphics, closeIconBounds, hover("close", closeIconBounds));
	}

	private void drawIdentity(Graphics2D graphics) {
		int iconX = PADDING;
		int iconY = HEADER_HEIGHT + 24;
		// The identity block settles in just after the window
		float settle = NeuUI.easeOutCubic((motion.sinceOpen() - 0.06f) / 0.3f);
		Graphics2D g = (Graphics2D) graphics.create();
		try {
			g.translate(0, 6f * (1f - settle));
			NeuUI.fade(g, NeuUI.currentAlpha(g) * settle);
			Color accent = NeuUI.accent();
			// Accent glow behind the app icon
			for (int ring = 4; ring >= 1; ring--) {
				float spread = ring * 5f;
				g.setColor(NeuUI.withAlpha(accent, 0.05f));
				g.fill(new RoundRectangle2D.Float(iconX - spread, iconY - spread, ICON_SIZE + spread * 2,
						ICON_SIZE + spread * 2, 36 + spread * 2, 36 + spread * 2));
			}
			BufferedImage image = icon();
			RoundRectangle2D.Float tile = new RoundRectangle2D.Float(iconX, iconY, ICON_SIZE, ICON_SIZE, 36, 36);
			if (image != null) {
				Shape oldClip = g.getClip();
				g.clip(tile);
				g.drawImage(image, iconX, iconY, ICON_SIZE, ICON_SIZE, null);
				g.setClip(oldClip);
			} else {
				g.setColor(NeuUI.SURFACE);
				g.fill(tile);
			}
			g.setColor(NeuUI.HAIRLINE);
			g.draw(new RoundRectangle2D.Float(iconX + 0.5f, iconY + 0.5f, ICON_SIZE - 1, ICON_SIZE - 1, 36, 36));

			int textX = iconX + ICON_SIZE + 22;
			int versionX = NeuUI.pill(g, "v" + NeuUpdates.displayVersion(), WIDTH - PADDING, iconY + 24, accent);
			g.setFont(Neu.font_bold.deriveFont(30f));
			g.setColor(NeuUI.TEXT);
			g.drawString(clipText(g.getFontMetrics(), NeuDistribution.NAME, versionX - textX - 12), textX, iconY + 34);

			g.setFont(NeuUI.bodyFont());
			g.setColor(NeuUI.MUTED);
			g.drawString("MIT-licensed source code", textX, iconY + 60);
		} finally {
			g.dispose();
		}
	}

	private void drawDetailsCard(Graphics2D graphics) {
		int top = HEADER_HEIGHT + 24 + ICON_SIZE + 26;
		int cardHeight = details.size() * ROW_HEIGHT + 12;
		int cardWidth = WIDTH - PADDING * 2;
		NeuUI.card(graphics, new Rectangle(PADDING, top, cardWidth, cardHeight));

		graphics.setFont(NeuUI.smallFont());
		FontMetrics metrics = graphics.getFontMetrics();
		int labelWidth = 72;
		int valueX = PADDING + 16 + labelWidth;
		int maximumValueWidth = PADDING + cardWidth - 16 - valueX;
		for (int index = 0; index < details.size(); index++) {
			String[] row = details.get(index);
			int rowTop = top + 6 + index * ROW_HEIGHT;
			if (index > 0) {
				NeuUI.divider(graphics, PADDING + 14, rowTop, cardWidth - 28);
			}
			float baseline = NeuUI.baseline(metrics, rowTop + ROW_HEIGHT / 2f);
			graphics.setFont(NeuUI.labelFont());
			graphics.setColor(NeuUI.DIM);
			graphics.drawString(row[0].toUpperCase(java.util.Locale.ROOT), PADDING + 16, baseline);
			graphics.setFont(NeuUI.smallFont());
			graphics.setColor(NeuUI.TEXT);
			graphics.drawString(clipText(metrics, row[1].trim(), maximumValueWidth), valueX, baseline);
		}
	}

	private void drawFooter(Graphics2D graphics) {
		int top = HEIGHT - FOOTER_HEIGHT;
		NeuUI.divider(graphics, 0, top, WIDTH);

		int buttonY = top + (FOOTER_HEIGHT - BUTTON_HEIGHT) / 2;
		closeBounds.setBounds(WIDTH - PADDING - 92, buttonY, 92, BUTTON_HEIGHT);
		copyBounds.setBounds(closeBounds.x - 110 - 10, buttonY, 110, BUTTON_HEIGHT);
		NeuUI.button(graphics, copyBounds, "Copy Info", NeuUI.ButtonStyle.SECONDARY, hover("copy", copyBounds));
		NeuUI.button(graphics, closeBounds, "Close", NeuUI.ButtonStyle.PRIMARY, hover("closeButton", closeBounds));

		graphics.setFont(NeuUI.smallFont());
		FontMetrics metrics = graphics.getFontMetrics();
		int maximumWidth = copyBounds.x - PADDING - 12;
		String footerText = statusMessage.isBlank() ? copyright() : statusMessage;
		graphics.setColor(statusIsError ? NeuUI.DANGER : statusMessage.isBlank() ? NeuUI.DIM : NeuUI.SUCCESS);
		graphics.drawString(clipText(metrics, footerText, maximumWidth), PADDING,
				NeuUI.baseline(metrics, top + FOOTER_HEIGHT / 2f));
	}

	private static String copyright() {
		return "© 2026 Elowbe Software LLC";
	}

	private float hover(String key, Rectangle bounds) {
		return motion.hover(key, motion.interactive() && bounds.contains(localMouse()));
	}

	@Override
	public void think(Float delta) {
		if (motion.finished()) {
			finishClose();
			return;
		}
		java.awt.Point mouse = localMouse();
		if (closeIconBounds.contains(mouse) || closeBounds.contains(mouse) || copyBounds.contains(mouse)) {
			hoverCursor = graphicsPanel.getHand();
		} else {
			hoverCursor = graphicsPanel.getDef();
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || !motion.interactive() || (!isHovered() && !isFocused())) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		if (closeIconBounds.contains(local.x, local.y) || closeBounds.contains(local.x, local.y)) {
			close();
			return;
		}
		if (copyBounds.contains(local.x, local.y)) {
			copyInfo();
		}
	}

	private void copyInfo() {
		StringBuilder info = new StringBuilder(NeuDistribution.NAME).append(" v").append(NeuUpdates.displayVersion());
		for (String[] row : details) {
			info.append('\n').append(row[0]).append(": ").append(row[1].trim());
		}
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(info.toString()), null);
			showStatus("Copied version info", false);
		} catch (Exception error) {
			String message = error.getMessage();
			showStatus("Could not copy: " + (message == null ? error.getClass().getSimpleName() : message), true);
		}
	}

	private void showStatus(String message, boolean error) {
		statusMessage = message == null ? "" : message;
		statusIsError = error;
		graphicsPanel.repaint();
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void keyPressed(KeyEvent event) {
		if (!isFocused() || motion.isClosing()) {
			return;
		}
		if (event.getKeyCode() == KeyEvent.VK_ESCAPE || event.getKeyCode() == KeyEvent.VK_ENTER) {
			close();
			return;
		}
		boolean command = event.isControlDown() || event.isMetaDown();
		if (command && event.getKeyCode() == KeyEvent.VK_C) {
			copyInfo();
		}
	}

	@Override
	public void keyTyped(KeyEvent event) {
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	@Override
	public void destroy() {
		close();
	}

	private void finishClose() {
		if (destroyed) {
			return;
		}
		showing = false;
		owner.removeKeyListener(this);
		super.destroy();
	}

	private java.awt.Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new java.awt.Point((int) mouse.x, (int) mouse.y);
	}

	private static String clipText(FontMetrics metrics, String value, int maximumWidth) {
		if (value == null || metrics.stringWidth(value) <= maximumWidth) {
			return value == null ? "" : value;
		}
		String ellipsis = "…";
		int end = value.length();
		while (end > 0 && metrics.stringWidth(value.substring(0, end) + ellipsis) > maximumWidth) {
			end--;
		}
		return value.substring(0, end) + ellipsis;
	}
}
