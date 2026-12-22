package com.loom.gui;

import java.awt.event.KeyEvent;
import java.util.function.Predicate;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.neo.NeoFileDialogDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;

/** Route input to the top dialog before the panel broadcasts it to graph controls. */
public final class ModalInput {
	private final GraphicsPanel panel;
	private final Predicate<Display> hostModal;
	private ButtonType press;
	private boolean escape;

	public ModalInput(GraphicsPanel panel, Predicate<Display> hostModal) {
		this.panel = panel;
		this.hostModal = hostModal;
	}

	private Display target() {
		var displays = panel.getDisplays();
		for (int i = displays.size() - 1; i >= 0; i--) {
			Display display = displays.get(i);
			if (display.isDestroyed()) continue;
			if (display instanceof ModelReviewDisplay || hostModal.test(display)) return display;
			if (display instanceof NeoFileDialogDisplay picker && picker.isShowing())
				return picker.explorer().isHovered() ? picker.explorer() : picker;
		}
		return null;
	}

	// Escape may destroy a dialog on key-down. Its release still belongs to that dialog.
	public boolean consumeRelease(KeyEvent event) {
		if (event.getKeyCode() != KeyEvent.VK_ESCAPE) return false;
		if (event.getID() == KeyEvent.KEY_PRESSED) escape = target() != null;
		if (event.getID() != KeyEvent.KEY_RELEASED || !escape) return false;
		escape = false;
		event.consume();
		return true;
	}

	public boolean scroll(int amount, boolean horizontal) {
		Display modal = target();
		if (modal == null) return false;
		if (!horizontal) modal.scroll(modal.getCamera().getWorldMouse(), amount);
		return true;
	}

	public boolean mouseDown(ButtonType button) {
		Display modal = target();
		if (modal == null) return false;
		press = button;
		modal.mouseDown(modal.getCamera().getWorldMouse(), button);
		return true;
	}

	public boolean mouseUp(ButtonType button) {
		Display modal = target();
		if (modal == null && press != button) return false;
		if (press == button) press = null;
		if (modal != null) modal.mouseUp(modal.getCamera().getWorldMouse(), button);
		return true;
	}
}
