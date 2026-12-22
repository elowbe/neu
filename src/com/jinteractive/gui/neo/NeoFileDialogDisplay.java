package com.jinteractive.gui.neo;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.Icon;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * A purpose-built modal window around a {@link NeoFileExplorerDisplay}: a title
 * bar with an icon, title, subtitle and close button over a dimmed backdrop,
 * with the explorer filling the body edge to edge. Sizes itself to the window,
 * animates open and closed, and blocks clicks to whatever is behind it.
 * <p>
 * Use {@link #explorer()} to configure the browser and set its callback; call
 * {@link #show()} / {@link #hide()} to open and close it.
 */
public class NeoFileDialogDisplay extends Display implements KeyListener {
	private static final long serialVersionUID = 1L;

	private static final int HEADER_H = NeoWindowChrome.HEADER;
	private static final int MAX_W = 1080;
	private static final int MAX_H = 740;
	private static final int MARGIN = 40;
	private static final int RADIUS = NeoWindowChrome.ARC / 2;

	private static final Color PANEL = Color.black;
	private static final Color HAIRLINE = NeoWindowChrome.HAIRLINE;
	static {
		IconFontSwing.register(FontAwesome.getIconFont());
	}

	private final NeoFileExplorerDisplay explorer;
	private Predicate<KeyEvent> keys;
	private final String title;
	private String subtitle;
	private final FontAwesome glyph;

	private boolean showing;
	private float progress; // 0 hidden .. 1 open
	private long lastFrameNanos;
	private final Rectangle2D.Float panel = new Rectangle2D.Float();
	private final Rectangle2D.Float closeRect = new Rectangle2D.Float();
	private boolean closeHovered;
	private boolean pressedClose;

	/** Runs when the user closes the window with its close button or Escape. */
	public Runnable onDismiss;
	/** Destroy the window (and its explorer) instead of just hiding it when closed. */
	public boolean destroyOnClose;

	public NeoFileDialogDisplay(GraphicsPanel panel, Camera camera, String title, String subtitle, File dir,
			String action) {
		this(panel, camera, title, subtitle, dir, action, null, false);
	}

	public NeoFileDialogDisplay(GraphicsPanel panel, Camera camera, String title, String subtitle, File dir,
			String action, List<String> extensions, boolean directoriesOnly) {
		super(panel, camera, new Box(-1_000_000, -1_000_000, 1, 1));
		this.title = title == null ? "" : title;
		this.subtitle = subtitle;
		this.glyph = glyphFor(action, directoriesOnly);
		explorer = new NeoFileExplorerDisplay(panel, this.title, dir, action, extensions, directoriesOnly);
		explorer.setCamera(camera);
		explorer.setEmbedded(true);
		explorer.revealAlpha = 0f;
		explorer.enabled = false;
		// The window sits just under its explorer, both above ordinary UI
		elevation = Integer.MAX_VALUE - 8;
		explorer.elevation = Integer.MAX_VALUE - 7;
		movable = false;
		focusable = false;
		panel.addDisplay(this);
		panel.addDisplay(explorer);
		panel.addKeyListener(this);
		parkOffscreen();
	}

	private static FontAwesome glyphFor(String action, boolean directoriesOnly) {
		String a = action == null ? "" : action.toLowerCase();
		if (directoriesOnly)
			return FontAwesome.FOLDER_OPEN;
		if (a.contains("save"))
			return FontAwesome.FLOPPY_O;
		if (a.contains("import"))
			return FontAwesome.DOWNLOAD;
		return FontAwesome.FOLDER_OPEN;
	}

	public NeoFileExplorerDisplay explorer() {
		return explorer;
	}

	public void setSubtitle(String subtitle) {
		this.subtitle = subtitle;
	}

	public boolean isShowing() {
		return showing;
	}

	/** Open a temporary picker, keeping graph shortcuts behind it and restoring focus on dismissal. */
	public void showOnce(boolean multiple, Consumer<List<File>> result, Runnable cancel) {
		Display previous = getFocused();
		elevation = Integer.MAX_VALUE - 1;
		explorer.elevation = Integer.MAX_VALUE;
		keys = event -> {
			if (!showing || isDestroyed()) return false;
			Display focused = getFocused();
			if (focused != null && focused != explorer
					&& (focused instanceof NeoFileExplorerDisplay || focused.elevation >= explorer.elevation))
				return false;
			if (!explorer.isFocused()) explorer.takeFocus();
			switch (event.getID()) {
			case KeyEvent.KEY_PRESSED -> explorer.keyPressed(event);
			case KeyEvent.KEY_TYPED -> explorer.keyTyped(event);
			case KeyEvent.KEY_RELEASED -> explorer.keyReleased(event);
			}
			return true;
		};
		Runnable finish = () -> {
			destroy();
			if (previous != null && !previous.isDestroyed() && previous.isEnabled())
				previous.takeFocus();
		};
		onDismiss = () -> {
			finish.run();
			if (cancel != null) cancel.run();
		};
		explorer.callback = option -> {
			if (!explorer.selectionConfirmed) {
				dismiss();
				return;
			}
			List<File> files = multiple ? explorer.getSelectedFiles() : List.of(explorer.getSelectedFile());
			finish.run();
			result.accept(files);
		};
		graphicsPanel.addKeyInterceptor(keys);
		show();
	}

	public void show() {
		// Ride the topmost camera so nothing in the app can draw over the window
		// (and hover goes to it first). Cameras can be added after construction.
		Camera top = graphicsPanel.cameras.get(graphicsPanel.cameras.size() - 1);
		if (getCamera() != top) {
			setCamera(top);
			explorer.setCamera(top);
		}
		showing = true;
		explorer.enabled = true;
		layout(1f);
		bringToFront();
		explorer.bringToFront();
		explorer.takeFocus();
	}

	public void hide() {
		if (!showing)
			return;
		showing = false;
		// Input stops right away; the fade-out keeps drawing until it's done
		explorer.enabled = false;
		if (Display.getFocused() == explorer) {
			Display.setFocused(null);
		}
	}

	/** Closes the window as the user's own "never mind". */
	public void dismiss() {
		boolean wasShowing = showing;
		hide();
		if (destroyOnClose) {
			destroy();
		}
		if (wasShowing && onDismiss != null) {
			onDismiss.run();
		}
	}

	@Override
	public void destroy() {
		showing = false;
		if (keys != null) graphicsPanel.removeKeyInterceptor(keys);
		graphicsPanel.removeKeyListener(this);
		if (!explorer.isDestroyed()) {
			explorer.destroy();
		}
		super.destroy();
	}

	private void parkOffscreen() {
		bounds.position.set(-1_000_000, -1_000_000);
		bounds.size.set(1, 1);
		explorer.bounds.position.set(-1_000_000, -1_000_000);
	}

	/** Sizes the window to the screen; the window's own bounds cover the screen so it's modal. */
	private void layout(float eased) {
		int screenW = Math.max(1, graphicsPanel.getWidth());
		int screenH = Math.max(1, graphicsPanel.getHeight());
		Vector2D topLeft = getCamera().screenToWorld(new Vector2D(0, 0)).clone();
		Vector2D bottomRight = getCamera().screenToWorld(new Vector2D(screenW, screenH)).clone();
		float viewW = bottomRight.x - topLeft.x;
		float viewH = bottomRight.y - topLeft.y;
		bounds.position.set(topLeft.x, topLeft.y);
		bounds.size.set(viewW, viewH);

		float w = Math.max(420, Math.min(MAX_W, viewW - MARGIN * 2));
		float h = Math.max(360, Math.min(MAX_H, viewH - MARGIN * 2));
		float lift = 14f * (1f - eased);
		panel.setRect((viewW - w) / 2f, (viewH - h) / 2f + lift, w, h);

		explorer.setSize(Math.round(w), Math.round(h - HEADER_H));
		explorer.bounds.position.set(bounds.position.x + panel.x, bounds.position.y + panel.y + HEADER_H);
		explorer.revealAlpha = eased;
	}

	@Override
	public boolean onScreen() {
		return showing || progress > 0f;
	}

	@Override
	public void draw(Graphics2D g2d) {
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;
		progress = Math.max(0f, Math.min(1f, progress + (showing ? dt / 0.18f : -dt / 0.12f)));
		if (!showing && progress <= 0f) {
			lastFrameNanos = 0;
			parkOffscreen();
			return;
		}
		float eased = 1f - (1f - progress) * (1f - progress) * (1f - progress);
		layout(eased);

		Object saveAntialias = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
		Object saveTextAntialias = g2d.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
		java.awt.Stroke saveStroke = g2d.getStroke();
		Composite saveComposite = g2d.getComposite();
		Font saveFont = g2d.getFont();
		try {
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

			// Backdrop
			g2d.setColor(new Color(0, 0, 0, Math.round(150 * eased)));
			g2d.fill(new Rectangle2D.Float(-2, -2, bounds.size.x + 4, bounds.size.y + 4));

			g2d.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, eased));

			// Soft layered shadow
			for (int i = 9; i >= 1; i--) {
				float spread = i * 3.5f;
				g2d.setColor(new Color(0, 0, 0, 14));
				g2d.fill(new RoundRectangle2D.Float(panel.x - spread, panel.y - spread + i * 2, panel.width + spread * 2,
						panel.height + spread * 2, RADIUS * 2 + spread * 2, RADIUS * 2 + spread * 2));
			}
			RoundRectangle2D.Float shape = new RoundRectangle2D.Float(panel.x, panel.y, panel.width, panel.height,
					RADIUS * 2, RADIUS * 2);
			g2d.setColor(PANEL);
			g2d.fill(shape);

			drawHeader(g2d);

			g2d.setColor(HAIRLINE);
			g2d.setStroke(new BasicStroke(1f));
			g2d.draw(new RoundRectangle2D.Float(panel.x + 0.5f, panel.y + 0.5f, panel.width - 1, panel.height - 1,
					RADIUS * 2, RADIUS * 2));
		} finally {
			g2d.setStroke(saveStroke);
			g2d.setComposite(saveComposite);
			g2d.setFont(saveFont);
			if (saveAntialias != null)
				g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, saveAntialias);
			if (saveTextAntialias != null)
				g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, saveTextAntialias);
		}
	}

	private void drawHeader(Graphics2D g2d) {
		Color accent = NeoFileExplorerDisplay.ACCENT;
		Font base = Fonts.FONT_MEDIUM != null ? Fonts.FONT_MEDIUM : g2d.getFont();
		Icon icon = IconFontSwing.buildIcon(glyph, 13, accent);
		Graphics2D header = (Graphics2D) g2d.create();
		try {
			header.translate(panel.x, panel.y);
			NeoWindowChrome.header(header, Math.round(panel.width), HEADER_H, 58, title, subtitle, icon, accent, base);
		} finally {
			header.dispose();
		}
		int size = NeoWindowChrome.BUTTON;
		closeRect.setRect(panel.x + panel.width - 18 - size, panel.y + (HEADER_H - size) / 2f, size, size);
		NeoWindowChrome.control(g2d, closeRect, closeHovered ? 1f : 0f, true);
	}

	private Vector2D local() {
		Vector2D mouse = getCamera().getWorldMouse();
		return new Vector2D(mouse.x - bounds.position.x, mouse.y - bounds.position.y);
	}

	@Override
	public void think(Float delta) {
		if (!showing) {
			closeHovered = false;
			return;
		}
		Vector2D p = local();
		closeHovered = isHovered() && closeRect.contains(p.x, p.y);
		hoverCursor = closeHovered ? graphicsPanel.getHand() : graphicsPanel.getDef();
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!showing || button != ButtonType.LEFT || !isHovered())
			return;
		Vector2D p = local();
		pressedClose = closeRect.contains(p.x, p.y);
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (!showing || button != ButtonType.LEFT)
			return;
		Vector2D p = local();
		if (pressedClose && isHovered() && closeRect.contains(p.x, p.y)) {
			dismiss();
		}
		pressedClose = false;
	}

	@Override
	public void keyPressed(KeyEvent e) {
		// The explorer handles Escape itself while it has focus; this catches the
		// case where focus wandered off so the window can always be closed.
		if (showing && e.getKeyCode() == KeyEvent.VK_ESCAPE && !explorer.isFocused()) {
			e.consume();
			dismiss();
		}
	}

	@Override
	public void keyTyped(KeyEvent e) {
	}

	@Override
	public void keyReleased(KeyEvent e) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}
}
