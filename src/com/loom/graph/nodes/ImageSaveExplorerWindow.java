package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.gui.neo.NeoTheme;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.main.Window;

/** A native window dedicated to choosing where an image should be saved. */
final class ImageSaveExplorerWindow extends GraphicsPanel {
	private static final long serialVersionUID = 1L;
	private static final int WINDOW_WIDTH = 1120;
	private static final int WINDOW_HEIGHT = 840;

	private final AtomicBoolean closed = new AtomicBoolean(false);
	private final NeoFileExplorerDisplay explorer;
	private Runnable onClosed;

	ImageSaveExplorerWindow(File initialDirectory, String defaultFileName, Consumer<File> saveCallback) {
		super(60);
		exitOnClose = false;

		explorer = new NeoFileExplorerDisplay(this, "Save Image", initialDirectory, "save", List.of("png"));
		explorer.setValue(new File(initialDirectory, defaultFileName));
		explorer.bounds.position.x = explorer.getCamera().x - explorer.bounds.size.x / 2f;
		explorer.bounds.position.y = explorer.getCamera().y - explorer.bounds.size.y / 2f;
		explorer.callback = action -> {
			File selectedFile = explorer.selectionConfirmed ? explorer.getSelectedFile() : null;
			closeWindow();
			if (selectedFile != null) {
				saveCallback.accept(selectedFile);
			}
		};
	}

	@Override
	public void init() {
		Camera explorerCamera = new Camera(this);
		explorerCamera.canPan = false;
		explorerCamera.canZoom = false;
		explorerCamera.zoom = explorerCamera.zoomTarget = 1f;
		cameras.add(explorerCamera);
		antialiasing = true;
		setBackground(NeoTheme.BACKGROUND);
	}

	void setOnClosed(Runnable onClosed) {
		this.onClosed = onClosed;
	}

	void showWindow(int screenIndex) {
		Window nativeWindow = new Window(null, "Save Image", WINDOW_WIDTH, WINDOW_HEIGHT, this);
		nativeWindow.resizable = true;
		nativeWindow.showOnScreen(Math.max(0, screenIndex));

		Thread loop = new Thread(() -> gameloop(false), "loom-image-save-window");
		loop.setDaemon(true);
		loop.start();
		explorer.takeFocus();
	}

	boolean isOpen() {
		return !closed.get() && window != null && window.frame != null && window.frame.isDisplayable();
	}

	void bringWindowToFront() {
		if (!isOpen()) {
			return;
		}
		JFrame frame = window.frame;
		SwingUtilities.invokeLater(() -> {
			frame.setVisible(true);
			frame.toFront();
			frame.requestFocus();
			explorer.takeFocus();
		});
	}

	void closeWindow() {
		if (markClosed()) {
			destroy();
		}
	}

	@Override
	public void onWindowClose() {
		if (markClosed()) {
			super.onWindowClose();
		}
	}

	private boolean markClosed() {
		if (!closed.compareAndSet(false, true)) {
			return false;
		}
		if (onClosed != null) {
			onClosed.run();
		}
		return true;
	}

	static int screenFor(GraphicsPanel owner) {
		if (owner != null && owner.window != null && owner.window.frame != null) {
			int screenIndex = Window.getDeviceIndex(Window.getWindowDevice(owner.window.frame));
			if (screenIndex >= 0) {
				return screenIndex;
			}
		}
		return 0;
	}

	@Override
	public void drawGui(Graphics2D graphics) {
	}

	@Override
	public void draw(Graphics2D graphics) {
	}

	@Override
	public void update(float delta) {
	}

	@Override
	public void onMouseDrag(ButtonType button) {
	}
}
