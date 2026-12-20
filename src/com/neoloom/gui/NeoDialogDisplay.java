package com.neoloom.gui;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.Set;

import com.jinteractive.gui.Callback;
import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.gui.borders.WindowBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.callbacks.DialogCallback;
import com.neoloom.main.Neu;

/**
 * General purpose modal dialog: a title row, scrollable content and a row of
 * option buttons, in the shared {@link NeuUI} chrome. The children are separate
 * tethered displays, so the entrance moves the whole dialog rather than scaling
 * it: it rises into place while the shell and backdrop fade in.
 */
public class NeoDialogDisplay extends Column implements KeyListener {
	private static final int HEADER_HEIGHT = NeuUI.HEADER_HEIGHT;
	private static final int SIDE_PADDING = 18;
	private static final int BOTTOM_PADDING = 14;
	/** Option labels that read as the dialog's main action and get the accent fill. */
	private static final Set<String> PRIMARY_OPTIONS = Set.of("OK", "Ok", "Select", "Save", "Confirm", "Yes",
			"Open", "Create", "Done");

	public DialogCallback callback;
	Row headerRow, optionsRow, footerRow;
	public Column contentColumn;
	String title;
	public boolean destroyOnClose = false;

	public boolean exitOnEscape = true;
	/** Runs when the user dismisses the dialog with its close button or Escape. */
	public Runnable onDismiss;

	private final NeuUI.Motion motion = new NeuUI.Motion();
	private final Rectangle closeBounds = new Rectangle();
	private boolean dismissing;

	/** Closes the dialog as the user's own "never mind", once the close animation plays out. */
	private void dismiss() {
		if (!showing || dismissing) {
			return;
		}
		dismissing = true;
		motion.close();
	}

	private void finishDismiss() {
		dismissing = false;
		boolean wasShowing = showing;
		if (destroyOnClose) {
			destroy();
		} else {
			hide();
		}
		if (wasShowing && onDismiss != null) {
			onDismiss.run();
		}
	}

	public NeoDialogDisplay(GraphicsPanel panel, String title, String... options) {
		super(panel, panel.cameras.get(2));
		panel.addKeyListener(this);
		font = Neu.font_small;
		WindowBorder border = new WindowBorder("outline", title, this, Colors.black, true, 1, 5, 5);
		border.closeCallback = new Callback() {

			@Override
			public void action() {
				dismiss();
			}

		};
		border.font = Neu.font_bold;
		setBorder(border);
		// Room for the title row, which is drawn inside the dialog's own bounds
		add(SpaceDisplay.create(this, 1, HEADER_HEIGHT));
		optionsRow = new Row(panel, getCamera());
		this.title = title;
		headerRow = new Row(panel, getCamera());
		footerRow = new Row(panel, getCamera());
		for (int i = 0; i < options.length; i++) {
			NeoButtonDisplay optionBtn = new NeoButtonDisplay(panel, options[i]);
			optionBtn.primary = PRIMARY_OPTIONS.contains(options[i]);
			optionBtn.callback = () -> {
				if (callback != null) {
					callback.act(optionBtn.label);
				}
			};
			optionsRow.add(optionBtn);
		}
		optionsRow.spacing = 8;
		elevation = -1;
		contentColumn = new Column(panel, getCamera());
		contentColumn.scrollable = true;

		contentColumn.minimumHeight = 50;

		add(headerRow);
		add(contentColumn);
		add(footerRow);
		add(optionsRow);
		hide();
		spacing = 10;
		movable = false;
		add(SpaceDisplay.create(this, 1, 10));
	}

	@Override
	public void destroy() {
		graphicsPanel.removeKeyListener(this);
		super.destroy();
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	boolean showing;

	public void hide() {
		showing = false;
		dismissing = false;
		bounds.position.x = -1000000;
		bounds.position.y = -1000000;
	}

	public void show() {
		if (!showing || dismissing) {
			motion.open();
		}
		dismissing = false;
		bounds.position.x = -bounds.size.x / 2;
		bounds.position.y = -bounds.size.y / 2;
		showing = true;
	}

	@Override
	public void paint(Graphics2D g2d) {
		if (showing) {
			motion.frame();
			if (dismissing && motion.finished()) {
				finishDismiss();
			}
		}
		if (showing) {
			// Children follow their tether, so moving the dialog carries them along
			bounds.position.x = -bounds.size.x / 2;
			bounds.position.y = -bounds.size.y / 2 + 12f * (1f - motion.eased());
		} else {
			bounds.position.x = -1000000;
			bounds.position.y = -1000000;
		}
		super.paint(g2d);
	}

	public void draw(Graphics2D g2d) {
		for (Display child : children) {
			child.font = font;
		}
		setCamera(graphicsPanel.cameras.get(3));
		elevation = 0;
		clipBounds = false;
		optionsRow.clipBounds = true;
		contentColumn.clipBounds = true;
		getBorder().setEnabled(false);

		float eased = motion.eased();
		Graphics2D g = (Graphics2D) g2d.create();
		try {
			NeuUI.hints(g);
			NeuUI.scrim(g, this, eased);
			NeuUI.fade(g, NeuUI.currentAlpha(g) * eased);

			float left = -SIDE_PADDING;
			float width = bounds.size.x + SIDE_PADDING * 2;
			float height = bounds.size.y + BOTTOM_PADDING;
			g.translate(left, 0);
			NeuUI.shell(g, width, height);

			NeuUI.header(g, width, HEADER_HEIGHT, title, null, null, null);
			NeuUI.placeClose(closeBounds, width, HEADER_HEIGHT);
			Vector2D mouse = localMouse();
			NeuUI.closeButton(g, closeBounds,
					motion.hover("close", motion.interactive() && closeBounds.contains(mouse.x, mouse.y)));
		} finally {
			g.dispose();
		}
		super.draw(g2d);
	}

	/** Mouse position in the shell's space (the shell starts SIDE_PADDING left of the bounds). */
	private Vector2D localMouse() {
		Vector2D mouse = getCamera().getWorldMouse();
		return new Vector2D(mouse.x - bounds.position.x + SIDE_PADDING, mouse.y - bounds.position.y);
	}

	@Override
	public void think(Float delta) {
		super.think(delta);
		Vector2D mouse = localMouse();
		if (showing && closeBounds.contains(mouse.x, mouse.y)) {
			graphicsPanel.setCustomCursor(graphicsPanel.getHand());
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		super.onMouseUp(mouse, button);
		Vector2D local = localMouse();
		if (button == ButtonType.LEFT && motion.interactive() && closeBounds.contains(local.x, local.y)) {
			dismiss();
		}
	}

	public void addContentChild(Display child) {
		contentColumn.add(child);
		child.font = font;
	}

	public void addHeaderChild(Display child) {
		headerRow.add(child);
		child.font = font;
	}

	public void addFooterChild(Display child) {
		footerRow.add(child);
		child.font = font;
	}

	@Override
	public void keyTyped(KeyEvent e) {
	}

	@Override
	public void keyPressed(KeyEvent e) {
	}

	@Override
	public void keyReleased(KeyEvent e) {
		if (e.getKeyCode() == KeyEvent.VK_ESCAPE && exitOnEscape) {
			dismiss();
		}
	}
}
