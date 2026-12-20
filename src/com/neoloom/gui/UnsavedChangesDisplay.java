package com.neoloom.gui;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Consumer;

import javax.swing.Icon;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * Asks what to do with a tab's unsaved changes before it closes: Save, Don't
 * Save, or Cancel. Drawn on the topmost camera so nothing in the editor can
 * cover it, and answers keyboard shortcuts (Enter saves, Esc cancels, D
 * discards) for as long as it's open.
 */
public final class UnsavedChangesDisplay extends Display implements KeyListener {
	private static final long serialVersionUID = 1L;

	public enum Choice {
		SAVE, DONT_SAVE, CANCEL
	}

	private static final int WIDTH = 480;
	private static final int HEIGHT = 228;
	private static final int PADDING = 24;
	private static final int BUTTON_HEIGHT = 36;
	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color DIM = NeuUI.DIM;
	private static final Color WARNING = NeuUI.WARNING;

	private static final Icon SAVE_ICON;

	static {
		IconFontSwing.register(FontAwesome.getIconFont());
		SAVE_ICON = IconFontSwing.buildIcon(FontAwesome.FLOPPY_O, 18, WARNING);
	}

	private static UnsavedChangesDisplay current;

	private final Neu owner;
	private final String fileName;
	private final String path;
	private final String note;
	private final Consumer<Choice> callback;

	private final Rectangle2D.Float saveBounds = new Rectangle2D.Float();
	private final Rectangle2D.Float cancelBounds = new Rectangle2D.Float();
	private final Rectangle2D.Float discardBounds = new Rectangle2D.Float();
	private float saveHover, cancelHover, discardHover;

	private float progress; // open animation, 0..1
	private boolean closing;
	private Choice pressed;
	private boolean answered;
	private long lastFrameNanos;

	/**
	 * Opens the prompt. {@code callback} runs exactly once with the user's choice.
	 *
	 * @param note optional extra line, e.g. how many more unsaved tabs are queued
	 */
	public static UnsavedChangesDisplay open(Neu owner, String fileName, String path, String note,
			Consumer<Choice> callback) {
		if (current != null && !current.isDestroyed()) {
			// Only ever one: the previous prompt is superseded and counts as cancelled
			current.answer(Choice.CANCEL);
		}
		UnsavedChangesDisplay dialog = new UnsavedChangesDisplay(owner, fileName, path, note, callback);
		current = dialog;
		owner.addDisplay(dialog);
		dialog.bringToFront();
		return dialog;
	}

	private UnsavedChangesDisplay(Neu owner, String fileName, String path, String note,
			Consumer<Choice> callback) {
		super(owner, topCamera(owner), new Box(-WIDTH / 2f, -HEIGHT / 2f, WIDTH, HEIGHT));
		this.owner = owner;
		this.fileName = fileName == null || fileName.isBlank() ? "untitled" : fileName;
		this.path = path;
		this.note = note;
		this.callback = callback;
		focusable = true;
		movable = false;
		elevation = Integer.MAX_VALUE - 1;
		owner.addKeyListener(this);
	}

	private static Camera topCamera(Neu owner) {
		return owner.cameras.get(owner.cameras.size() - 1);
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void paint(Graphics2D g2d) {
		bounds.position.x = -WIDTH / 2f;
		bounds.position.y = -HEIGHT / 2f - 20;
		super.paint(g2d);
	}

	@Override
	public void draw(Graphics2D g2d) {
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.05f, (now - lastFrameNanos) / 1e9f);
		lastFrameNanos = now;
		progress = Math.max(0f, Math.min(1f, progress + (closing ? -dt / 0.1f : dt / 0.16f)));
		if (closing && progress <= 0f) {
			super.destroy();
			return;
		}
		float eased = 1f - (1f - progress) * (1f - progress) * (1f - progress);

		g2d = (Graphics2D) g2d.create();
		try {
			NeuUI.enterWindow(g2d, this, WIDTH, HEIGHT, eased);
			NeuUI.shell(g2d, WIDTH, HEIGHT);
			drawText(g2d);
			drawButtons(g2d, dt);
		} finally {
			g2d.dispose();
		}
	}

	private void drawText(Graphics2D g2d) {
		// Icon tile
		int tile = 42;
		g2d.setColor(TabBarDisplay.withAlpha(WARNING, 0.14f));
		g2d.fill(new RoundRectangle2D.Float(PADDING, PADDING, tile, tile, 24, 24));
		SAVE_ICON.paintIcon(null, g2d, PADDING + (tile - SAVE_ICON.getIconWidth()) / 2,
				PADDING + (tile - SAVE_ICON.getIconHeight()) / 2);

		int textX = PADDING + tile + 16;
		int textWidth = WIDTH - textX - PADDING;

		g2d.setFont(NeuUI.titleFont());
		FontMetrics titleMetrics = g2d.getFontMetrics();
		String title = "Save changes to \"" + fileName + "\"?";
		if (titleMetrics.stringWidth(title) > textWidth) {
			String prefix = "Save changes to \"";
			String suffix = "\"?";
			int room = textWidth - titleMetrics.stringWidth(prefix + suffix);
			title = prefix + TabBarDisplay.fit(titleMetrics, fileName, room) + suffix;
		}
		g2d.setColor(TEXT);
		g2d.drawString(title, textX, PADDING + 17);

		g2d.setFont(NeuUI.bodyFont());
		FontMetrics bodyMetrics = g2d.getFontMetrics();
		g2d.setColor(MUTED);
		g2d.drawString("Your changes will be lost if you close", textX, PADDING + 40);
		g2d.drawString("this tab without saving them.", textX, PADDING + 40 + bodyMetrics.getHeight());

		g2d.setFont(NeuUI.smallFont());
		FontMetrics smallMetrics = g2d.getFontMetrics();
		g2d.setColor(DIM);
		String location = path != null ? leftFit(smallMetrics, path, textWidth) : "Not saved to disk yet";
		g2d.drawString(location, textX, PADDING + 86);
		if (note != null && !note.isBlank()) {
			g2d.setColor(WARNING);
			g2d.drawString(TabBarDisplay.fit(smallMetrics, note, textWidth), textX, PADDING + 104);
		}
	}

	/** Trims from the left so the file name end of a long path stays visible. */
	private static String leftFit(FontMetrics metrics, String text, int maxWidth) {
		if (metrics.stringWidth(text) <= maxWidth)
			return text;
		String ellipsis = "...";
		int start = 0;
		while (start < text.length() && metrics.stringWidth(ellipsis + text.substring(start)) > maxWidth)
			start++;
		return ellipsis + text.substring(start);
	}

	private void drawButtons(Graphics2D g2d, float dt) {
		int footerTop = HEIGHT - BUTTON_HEIGHT - PADDING - 14;
		NeuUI.divider(g2d, 0, footerTop, WIDTH);

		int buttonY = HEIGHT - BUTTON_HEIGHT - PADDING + 4;
		saveBounds.setRect(WIDTH - PADDING - 104, buttonY, 104, BUTTON_HEIGHT);
		cancelBounds.setRect(saveBounds.x - 10 - 92, buttonY, 92, BUTTON_HEIGHT);
		discardBounds.setRect(PADDING, buttonY, 116, BUTTON_HEIGHT);

		Vector2D local = localMouse();
		boolean interactive = !closing && progress > 0.5f;
		saveHover = damp(saveHover, interactive && saveBounds.contains(local.x, local.y) ? 1 : 0, dt);
		cancelHover = damp(cancelHover, interactive && cancelBounds.contains(local.x, local.y) ? 1 : 0, dt);
		discardHover = damp(discardHover, interactive && discardBounds.contains(local.x, local.y) ? 1 : 0, dt);

		NeuUI.button(g2d, saveBounds, "Save", NeuUI.ButtonStyle.PRIMARY, saveHover);
		NeuUI.button(g2d, cancelBounds, "Cancel", NeuUI.ButtonStyle.GHOST, cancelHover);
		NeuUI.button(g2d, discardBounds, "Don't Save", NeuUI.ButtonStyle.DANGER, discardHover);

		// Shortcut hint along the bottom
		g2d.setFont(NeuUI.smallFont());
		FontMetrics metrics = g2d.getFontMetrics();
		String hint = "Enter save  ·  Esc cancel  ·  D don't save";
		g2d.setColor(DIM);
		g2d.drawString(hint, (WIDTH - metrics.stringWidth(hint)) / 2f, HEIGHT - 9);
	}

	private static float damp(float current, float target, float dt) {
		return current + (target - current) * (1f - (float) Math.exp(-22f * dt));
	}

	private Vector2D localMouse() {
		Vector2D mouse = getCamera().getWorldMouse();
		// Undo the draw offset the paint() override applies
		return new Vector2D(mouse.x - bounds.position.x, mouse.y - bounds.position.y);
	}

	@Override
	public void think(Float delta) {
		if (closing)
			return;
		Vector2D local = localMouse();
		if (saveBounds.contains(local.x, local.y) || cancelBounds.contains(local.x, local.y)
				|| discardBounds.contains(local.x, local.y)) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (closing || button != ButtonType.LEFT)
			return;
		pressed = buttonAt(localMouse());
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (closing || button != ButtonType.LEFT)
			return;
		Choice released = buttonAt(localMouse());
		if (released != null && released == pressed) {
			answer(released);
		}
		pressed = null;
	}

	private Choice buttonAt(Vector2D local) {
		if (progress < 0.5f)
			return null;
		if (saveBounds.contains(local.x, local.y))
			return Choice.SAVE;
		if (cancelBounds.contains(local.x, local.y))
			return Choice.CANCEL;
		if (discardBounds.contains(local.x, local.y))
			return Choice.DONT_SAVE;
		return null;
	}

	@Override
	public void keyPressed(KeyEvent event) {
		if (closing || current != this)
			return;
		boolean command = event.isControlDown() || event.isMetaDown();
		if (command) {
			// Cmd/Ctrl+D is the platform "Don't Save"; other shortcuts pass through
			if (event.getKeyCode() == KeyEvent.VK_D) {
				event.consume();
				answer(Choice.DONT_SAVE);
			}
			return;
		}
		switch (event.getKeyCode()) {
		case KeyEvent.VK_ENTER, KeyEvent.VK_S -> {
			event.consume();
			answer(Choice.SAVE);
		}
		case KeyEvent.VK_ESCAPE, KeyEvent.VK_C -> {
			event.consume();
			answer(Choice.CANCEL);
		}
		case KeyEvent.VK_D, KeyEvent.VK_N -> {
			event.consume();
			answer(Choice.DONT_SAVE);
		}
		default -> {
		}
		}
	}

	@Override
	public void keyTyped(KeyEvent event) {
	}

	@Override
	public void keyReleased(KeyEvent event) {
	}

	/** Records the choice once, then fades out. */
	private void answer(Choice choice) {
		if (answered)
			return;
		answered = true;
		closing = true;
		owner.removeKeyListener(this);
		if (current == this)
			current = null;
		if (callback != null) {
			callback.accept(choice);
		}
	}

	@Override
	public void destroy() {
		// Closing any other way counts as Cancel, so the caller is never left waiting
		answer(Choice.CANCEL);
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void onFocus() {
	}
}
