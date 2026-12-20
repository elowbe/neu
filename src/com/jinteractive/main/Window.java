package com.jinteractive.main;

import java.awt.BorderLayout;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Taskbar;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.event.WindowFocusListener;
import java.awt.image.BufferStrategy;
import java.util.Arrays;

import javax.swing.ImageIcon;
import javax.swing.JComponent;
import javax.swing.JFrame;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Settings;

public class Window {

	static {
		configureAppearance();
	}

	/** Call before initializing AWT/Swing so macOS uses dark native title bars. */
	public static void configureAppearance() {
		if (System.getProperty("os.name", "").startsWith("Mac")) {
			System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua");
		}
	}

	public JFrame frame;
	public boolean fullscreen = true;
	public JComponent graphicsPanel;
	public static GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
	public static GraphicsDevice[] gd = ge.getScreenDevices();
	private int screen;
	public ImageIcon icon;
	public int width, height;
	public boolean resizable = true, undecorated = false;
	public boolean visible;
	public BufferStrategy bs;
	public WindowAdapter windowAdapter = new WindowAdapter() {
		public void windowOpened(WindowEvent e) {

		}

		public void windowClosing(WindowEvent e) {

			onClose();
			// new Exception().printStackTrace();
		}
	};
	public WindowFocusListener windowFocusListener = new WindowFocusListener() {
		public void windowLostFocus(WindowEvent e) {

		}

		public void windowGainedFocus(WindowEvent e) {

		}
	};

	public Window(String iconPath, String title, int width, int height, boolean undecorated, JComponent g) {
		this.graphicsPanel = g;
		this.width = width;
		this.height = height;
		// An exported app without a custom icon uses the platform default.
		var iconResource = Window.class.getResource("/icon.png");
		if (iconResource != null) {
			this.icon = new ImageIcon(iconResource);
		}
		if (Settings.isMac() && icon != null) {
			try {
				Taskbar.getTaskbar().setIconImage(icon.getImage());
			} catch (Exception e) {
			}
		}
		this.undecorated = undecorated;
		frame = new JFrame(title);
		frame.setSize(width, height);
		//frame.createBufferStrategy(2);
		//bs= frame.getBufferStrategy();
		setFullscreen(false);
		if (g instanceof GraphicsPanel) {
			((GraphicsPanel) g).window = this;
		}
	}

	public void setIcon(String path) {
		this.icon = new ImageIcon(path);
		frame.setIconImage(icon.getImage());

	}

	public Window(String iconPath, String title, int width, int height, JComponent g) {
		this(iconPath, title, width, height, false, g);

	}

	public Window(String iconPath, String title, JComponent g) {
		this(iconPath, title, 1920, 1080, g);
	}

	public Window(String iconPath, String title, boolean undecorated, JComponent g) {
		this(iconPath, title, 1920, 1080, undecorated, g);
	}

	public void maximize() {

		frame.setExtendedState(frame.getExtendedState() | JFrame.MAXIMIZED_BOTH);
	}

	public void setFullscreen(boolean newState) {
		setFullscreen(newState, false);
	}

	public void center() {
		frame.setLocationRelativeTo(null);
	}

	public void setFullscreen(boolean newState, boolean force) {
		// After initial frame creation, use the same AppKit transition handling as UI window nodes.
		if (Settings.isMac() && frame.isVisible()) {
			if (newState != windowMode.isFullscreen() || force) {
				setWindowMode(newState ? WindowMode.BORDERLESS : WindowMode.WINDOWED);
			}
			return;
		}

		int actualScreen = this.screen % gd.length;
		int nextScreen = (this.screen + 1) % gd.length;
		Rectangle screen1 = gd[actualScreen].getDefaultConfiguration().getBounds();
		Rectangle screen2 = gd[nextScreen].getDefaultConfiguration().getBounds();
		JFrame newFrame = new JFrame(frame.getTitle()) {
			public @Override void toFront() {
				int sta = super.getExtendedState() & ~JFrame.ICONIFIED & JFrame.NORMAL;

				super.setExtendedState(sta);
				super.setAlwaysOnTop(true);
				super.toFront();
				super.requestFocus();
				super.setAlwaysOnTop(false);
			}
		};
		if (newState != fullscreen || force) {
			fullscreen = newState;
			if (fullscreen) {
				newFrame.setSize(screen1.width, screen1.height);
				newFrame.setResizable(false);
				newFrame.setUndecorated(true);
				newFrame.setBackground(frame.getBackground());
				newFrame.setOpacity(frame.getOpacity());

//				newFrame.validate();
				// newFrame.setAlwaysOnTop(true);
				//
			} else {
				newFrame.setSize(width, height);
				newFrame.setResizable(resizable);
				newFrame.setUndecorated(undecorated);
				//newFrame.setContentPane(graphicsPanel);
				newFrame.setLocationRelativeTo(null);
				newFrame.setBackground(frame.getBackground());
				newFrame.setOpacity(frame.getOpacity());
				// newFrame.setAlwaysOnTop(false);
			}
			//newFrame.setLayout(new BorderLayout());
			 
			    
			//newFrame.add(graphicsPanel);
			newFrame.setContentPane(graphicsPanel);

			if (icon != null) {
				newFrame.setIconImage(icon.getImage());
			}

			newFrame.setAlwaysOnTop(frame.isAlwaysOnTop());
			newFrame.setFocusTraversalKeysEnabled(frame.getFocusTraversalKeysEnabled());
			newFrame.setDefaultCloseOperation(frame.getDefaultCloseOperation());

			JFrame oldFrame = frame;
			frame = newFrame;

			oldFrame.dispose();

			if (icon != null) {
				frame.setIconImage(icon.getImage());
			}
			// System.out.println("The ICON is: " + icon);
			frame.setIgnoreRepaint(true);
			frame.addWindowListener(windowAdapter);
			frame.addWindowFocusListener(new WindowFocusListener() {
				public void windowLostFocus(WindowEvent e) {
					onFocusLost();
				}

				public void windowGainedFocus(WindowEvent e) {
					onFocusGained();
				}
			});
			frame.addComponentListener(new ComponentAdapter() {
				public void componentShown(ComponentEvent e) {
					visible = true;
				}

				public void componentHidden(ComponentEvent e) {
					visible = false;
				}
			});

			if (!fullscreen) {
				frame.setUndecorated(undecorated);
			}
			frame.addWindowFocusListener(windowFocusListener);
			frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
			frame.setVisible(true);
			frame.createBufferStrategy(2);
			bs= frame.getBufferStrategy();
			// showOnScreen(screen);
			if (fullscreen) {
				// gd[actualScreen].setFullScreenWindow(frame);
			}
		}
		// graphicsPanel.paused = paused;
	}

	public void onFocusLost() {

	}

	public void onFocusGained() {

	}

	public void toggleFullScreen() {
		setFullscreen(!isFrameFullscreen());
	}

	public void onClose() {
		if (graphicsPanel instanceof GraphicsPanel) {
			((GraphicsPanel) graphicsPanel).onWindowClose();
		}
	}

	public void showOnScreen(int screen) {
		this.screen = screen;
		int actualScreen = this.screen % gd.length;
		if (gd.length > 0) {
			int screenX = gd[actualScreen].getDefaultConfiguration().getBounds().x;
			int screenY = gd[actualScreen].getDefaultConfiguration().getBounds().y;
			int screenWidth = gd[actualScreen].getDefaultConfiguration().getBounds().width;
			int screenHeight = gd[actualScreen].getDefaultConfiguration().getBounds().height;
			if (isFrameFullscreen()) {
				frame.setSize(screenWidth, screenHeight);
			}
			frame.setLocation(screenX + (screenWidth - frame.getWidth()) / 2,
					screenY + (screenHeight - frame.getHeight()) / 2);
		} else {
			throw new RuntimeException("No Screens Found");
		}

	}

	public Box getScreenBox() {
		int actualScreen = screen % gd.length;

		int x = frame.getGraphicsConfiguration().getDevice().getDefaultConfiguration().getBounds().x;
		int y = frame.getGraphicsConfiguration().getDevice().getDefaultConfiguration().getBounds().y;
		int width = frame.getGraphicsConfiguration().getDevice().getDisplayMode().getWidth();
		int height = frame.getGraphicsConfiguration().getDevice().getDisplayMode().getHeight();

		return new Box(x, y, width, height);

	}

	public static int getDeviceIndex(GraphicsDevice device) {
		for (int i = 0; i < gd.length; i++) {
			if (device == gd[i])
				return i;
		}
		return -1;
	}

	public static double getWindowScale(java.awt.Window window) {
//		if(Settings.isUnix()) {
//			return 2;
//		}
		GraphicsDevice device = getWindowDevice(window);
		return device.getDisplayMode().getWidth() / (double) device.getDefaultConfiguration().getBounds().width;
	}

	public static GraphicsDevice getWindowDevice(java.awt.Window window) {
		Rectangle bounds = window.getBounds();
		return Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()).stream()

				// pick devices where window located
				.filter(d -> d.getDefaultConfiguration().getBounds().intersects(bounds))

				// sort by biggest intersection square
				.sorted((f, s) -> Long.compare(//
						square(f.getDefaultConfiguration().getBounds().intersection(bounds)),
						square(s.getDefaultConfiguration().getBounds().intersection(bounds))))

				// use one with the biggest part of the window
				.reduce((f, s) -> s) //

				// fallback to default device
				.orElse(window.getGraphicsConfiguration().getDevice());
	}

	public static long square(Rectangle rec) {
		return Math.abs(rec.width * rec.height);
	}

	public static Box getScreenBox(int screen) {
		int actualScreen = screen % gd.length;

		int x = gd[actualScreen].getDefaultConfiguration().getBounds().x;
		int y = gd[actualScreen].getDefaultConfiguration().getBounds().y;
		int width = gd[actualScreen].getDefaultConfiguration().getBounds().width;
		int height = gd[actualScreen].getDefaultConfiguration().getBounds().height;

		return new Box(x, y, width, height);

	}

	public int getScreen() {
		return screen % gd.length;
	}

	public void destroy() {
		frame.dispose();
	}

	// ------------------------------------------------------------------
	// Window modes (windowed / maximized / borderless / exclusive)
	// ------------------------------------------------------------------

	/** The mode last asked for (applied on the event thread) or reached through the OS window controls. */
	private volatile WindowMode windowMode = WindowMode.WINDOWED;
	/** Bounds the window had the last time it was a normal window, to restore to. */
	private java.awt.Rectangle normalBounds;
	private boolean maximizeEmulated;
	private java.awt.Rectangle fullscreenRestoreBounds;
	private boolean fullscreenRestoreUndecorated, fullscreenRestoreResizable;
	private GraphicsDevice fullscreenDevice;
	/** True while this class changes the frame, so its own changes are not mistaken for the user's. */
	private boolean applyingMode;
	private JFrame trackedFrame;
	private final java.util.List<java.util.function.Consumer<WindowMode>> modeListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

	/** The current window mode (see {@link #setWindowMode}). */
	public WindowMode getWindowMode() {
		JFrame f = frame;
		if (trackedFrame != f && f != null && !windowMode.isFullscreen()
				&& (f.getExtendedState() & JFrame.MAXIMIZED_BOTH) == JFrame.MAXIMIZED_BOTH) {
			// Not watched yet: report what the frame actually is.
			return WindowMode.MAXIMIZED;
		}
		return windowMode;
	}

	/**
	 * Starts following maximize/restore done with the OS window controls, so
	 * {@link #getWindowMode()} and the mode listeners stay accurate before any
	 * {@link #setWindowMode} call.
	 */
	public void watchWindowMode() {
		javax.swing.SwingUtilities.invokeLater(() -> {
			JFrame f = frame;
			if (f != null) {
				trackModeChanges(f);
			}
		});
	}

	/** True while the frame covers the screen, through {@link #setWindowMode} or {@link #setFullscreen}. */
	public boolean isFrameFullscreen() {
		return windowMode.isFullscreen() || (fullscreen && frame != null && frame.isVisible());
	}

	/** Called on the event thread whenever the mode changes, including when the user maximizes or restores. */
	public void addWindowModeListener(java.util.function.Consumer<WindowMode> listener) {
		if (listener != null) {
			modeListeners.add(listener);
		}
	}

	public void removeWindowModeListener(java.util.function.Consumer<WindowMode> listener) {
		modeListeners.remove(listener);
	}

	/**
	 * Puts the frame in {@code mode}. Safe from any thread: the change is made on the event thread, and
	 * {@link #getWindowMode()} reports the new mode at once. Leaving full screen restores the bounds,
	 * decorations and resizability the frame had before it.
	 *
	 * <p>
	 * Full screen covers the screen the window is mostly on. On macOS both full-screen modes use the
	 * native full screen (own Space, menu bar and Dock hidden): {@code setFullScreenWindow} captures the
	 * display there and shows black. Elsewhere {@link WindowMode#EXCLUSIVE} uses
	 * {@link GraphicsDevice#setFullScreenWindow}; {@link WindowMode#BORDERLESS} uses an undecorated
	 * screen-sized window on Windows and the same call on Linux, where it already is a borderless
	 * full-screen window that leaves the display mode alone.
	 */
	public void setWindowMode(WindowMode mode) {
		WindowMode target = mode == null ? WindowMode.WINDOWED : mode;
		windowMode = target;
		if (javax.swing.SwingUtilities.isEventDispatchThread()) {
			applyWindowMode(target);
		} else {
			javax.swing.SwingUtilities.invokeLater(() -> applyWindowMode(target));
		}
	}

	private WindowMode appliedMode = WindowMode.WINDOWED;

	private void applyWindowMode(WindowMode target) {
		if (windowMode != target) {
			// A newer request is queued behind this one.
			return;
		}
		JFrame f = frame;
		if (f == null) {
			return;
		}
		trackModeChanges(f);
		WindowMode current = appliedMode;
		boolean maximizedNow = (f.getExtendedState() & JFrame.MAXIMIZED_BOTH) == JFrame.MAXIMIZED_BOTH;
		if (target == current && (target != WindowMode.MAXIMIZED || maximizedNow || maximizeEmulated)) {
			return;
		}
		if (macFullscreen && current.isFullscreen()) {
			// Native macOS full screen: switching between the two full-screen modes changes nothing,
			// and leaving it is animated, so the windowed/maximized step waits for the animation.
			appliedMode = target;
			if (!target.isFullscreen()) {
				exitMacFullscreen(f, target);
			}
			fireModeChanged(target);
			return;
		}
		applyingMode = true;
		try {
			if (current.isFullscreen()) {
				exitFullscreen(f);
			}
			switch (target) {
			case WINDOWED -> restoreNormal(f);
			case MAXIMIZED -> maximizeFrame(f);
			case BORDERLESS, EXCLUSIVE -> {
				if (!enterFullscreen(f, target)) {
					// The platform refused; stay a normal window rather than half-configured.
					restoreNormal(f);
					target = WindowMode.WINDOWED;
					windowMode = target;
				}
			}
			}
			appliedMode = target;
		} finally {
			applyingMode = false;
		}
		f.toFront();
		if (graphicsPanel != null) {
			graphicsPanel.requestFocusInWindow();
		}
		fireModeChanged(target);
	}

	private void restoreNormal(JFrame f) {
		f.setExtendedState(f.getExtendedState() & ~(JFrame.MAXIMIZED_BOTH | JFrame.ICONIFIED));
		if (maximizeEmulated && normalBounds != null) {
			f.setBounds(normalBounds);
		}
		maximizeEmulated = false;
		if (!f.isVisible()) {
			f.setVisible(true);
		}
	}

	private void maximizeFrame(JFrame f) {
		if ((f.getExtendedState() & JFrame.MAXIMIZED_BOTH) == 0 && !maximizeEmulated) {
			normalBounds = f.getBounds();
		}
		boolean nativeMaximize = f.isResizable() && f.getToolkit().isFrameStateSupported(JFrame.MAXIMIZED_BOTH);
		if (nativeMaximize) {
			maximizeEmulated = false;
			f.setExtendedState((f.getExtendedState() & ~JFrame.ICONIFIED) | JFrame.MAXIMIZED_BOTH);
		} else {
			// Fixed-size frames cannot be maximized natively everywhere: fill the work area instead.
			java.awt.GraphicsConfiguration gc = getWindowDevice(f).getDefaultConfiguration();
			Rectangle area = gc.getBounds();
			java.awt.Insets insets = f.getToolkit().getScreenInsets(gc);
			f.setBounds(area.x + insets.left, area.y + insets.top, area.width - insets.left - insets.right,
					area.height - insets.top - insets.bottom);
			maximizeEmulated = true;
		}
		if (!f.isVisible()) {
			f.setVisible(true);
		}
	}

	private boolean enterFullscreen(JFrame f, WindowMode mode) {
		GraphicsDevice device = getWindowDevice(f);
		if (!macBusy()) {
			// (Re-entering while a native exit is still animating keeps what was saved before it.)
			fullscreenRestoreBounds = ((f.getExtendedState() & JFrame.MAXIMIZED_BOTH) != 0 || maximizeEmulated)
					&& normalBounds != null ? new Rectangle(normalBounds) : f.getBounds();
			fullscreenRestoreUndecorated = f.isUndecorated();
			fullscreenRestoreResizable = f.isResizable();
		}
		if (enterMacFullscreen(f)) {
			return true;
		}
		// macOS without the native route: a screen-sized window (setFullScreenWindow would show black).
		boolean useDeviceFullscreen = !Settings.isMac() && (mode == WindowMode.EXCLUSIVE || !Settings.isWindows());
		try {
			if (!f.isUndecorated()) {
				// Decorations can only change while the frame has no native peer.
				f.dispose();
				f.setUndecorated(true);
			}
			f.setExtendedState(JFrame.NORMAL);
			if (useDeviceFullscreen) {
				// Resizability is left alone: some X11 window managers refuse to make a
				// fixed-size window full screen.
				device.setFullScreenWindow(f);
				fullscreenDevice = device;
			} else {
				// No resize border on the screen-sized window.
				f.setResizable(false);
				f.setBounds(device.getDefaultConfiguration().getBounds());
				f.setVisible(true);
			}
			return true;
		} catch (RuntimeException e) {
			System.err.println("Could not enter " + mode.id() + " full screen: " + e);
			exitFullscreen(f);
			return false;
		}
	}

	private void exitFullscreen(JFrame f) {
		if (macFullscreen) {
			exitMacFullscreen(f, null);
			return;
		}
		try {
			if (fullscreenDevice != null && fullscreenDevice.getFullScreenWindow() == f) {
				fullscreenDevice.setFullScreenWindow(null);
			}
		} catch (RuntimeException e) {
			e.printStackTrace();
		}
		fullscreenDevice = null;
		if (f.isUndecorated() != fullscreenRestoreUndecorated) {
			f.dispose();
			f.setUndecorated(fullscreenRestoreUndecorated);
		}
		f.setResizable(fullscreenRestoreResizable);
		if (fullscreenRestoreBounds != null) {
			f.setBounds(fullscreenRestoreBounds);
		}
		if (!f.isVisible()) {
			f.setVisible(true);
		}
	}

	// ---- native macOS full screen

	/** True while the frame should be in native macOS full screen through this class. */
	private boolean macFullscreen;
	/** What the native window should end up as. */
	private boolean macWant;
	/** What the last toggle sent to AppKit was for, and whether the window has since settled there. */
	private boolean macIssued, macSettled = true;
	private long macIssuedNanos;
	private int macAttempts;
	/** Set while leaving native full screen: the mode to settle in once the animation is over. */
	private WindowMode macAfterExit;
	private javax.swing.Timer macWatch;
	private JFrame macWatchFrame;
	/** A transition counts as finished this long after its toggle (the animation takes under a second). */
	private static final long MAC_MIN_TRANSITION_NANOS = 1_200_000_000L;
	/** A toggle that has not taken effect by then was dropped by AppKit. */
	private static final long MAC_TRANSITION_TIMEOUT_NANOS = 5_000_000_000L;
	private static final int MAC_MAX_ATTEMPTS = 3;

	/** In native full screen, or animating in or out of it: the frame's size is not the user's. */
	private boolean macBusy() {
		return macFullscreen || (macWatch != null && macWatch.isRunning());
	}

	private boolean enterMacFullscreen(JFrame f) {
		if (!MacFullscreen.isAvailable()) {
			return false;
		}
		if (!f.isVisible()) {
			f.setVisible(true);
		}
		if ((f.getExtendedState() & JFrame.ICONIFIED) != 0) {
			f.setExtendedState(f.getExtendedState() & ~JFrame.ICONIFIED);
		}
		if (MacFullscreen.isFullscreen(f) == null) {
			return false;
		}
		// AppKit only lets resizable windows into full screen.
		if (!f.isResizable()) {
			f.setResizable(true);
		}
		macFullscreen = true;
		macAfterExit = null;
		macWant(f, true);
		return true;
	}

	private void exitMacFullscreen(JFrame f, WindowMode after) {
		macFullscreen = false;
		macAfterExit = after;
		macWant(f, false);
	}

	private void macWant(JFrame f, boolean fullscreen) {
		if (macWatchFrame != f) {
			macSettled = true;
		}
		if (macSettled) {
			// Start from what the window is now.
			Boolean actual = MacFullscreen.isFullscreen(f);
			if (actual != null) {
				macIssued = actual;
			}
		}
		macWant = fullscreen;
		macAttempts = 0;
		macWatchFrame = f;
		if (macWatch == null) {
			macWatch = new javax.swing.Timer(200, e -> watchMacFullscreen());
			macWatch.setRepeats(true);
		}
		if (!macWatch.isRunning()) {
			macWatch.start();
		}
		watchMacFullscreen();
	}

	/**
	 * Drives the native window one transition at a time: AppKit drops (or worse, mangles) a toggle sent
	 * while the window is still animating, so a new request waits for the previous one to finish. Also
	 * finishes leaving full screen, and notices when the user leaves it with the green button or
	 * Ctrl+Cmd+F.
	 */
	private void watchMacFullscreen() {
		JFrame f = macWatchFrame;
		Boolean native_ = f == null || frame != f ? null : MacFullscreen.isFullscreen(f);
		if (native_ == null) {
			macWatch.stop();
			macFullscreen = false;
			macAfterExit = null;
			macSettled = true;
			return;
		}
		boolean actual = native_;
		long now = System.nanoTime();
		if (!macSettled) {
			long since = now - macIssuedNanos;
			if (actual == macIssued && since >= MAC_MIN_TRANSITION_NANOS) {
				macSettled = true;
			} else if (since >= MAC_TRANSITION_TIMEOUT_NANOS) {
				// Dropped: go on from what the window is.
				macSettled = true;
				macIssued = actual;
			} else {
				return;
			}
		} else if (actual != macIssued) {
			// Changed outside this class, after the last transition had finished.
			macIssued = actual;
			if (!actual && macWant) {
				userLeftMacFullscreen(f);
				return;
			}
		}
		if (actual != macWant) {
			if (macAttempts >= MAC_MAX_ATTEMPTS) {
				System.err.println("[JInteractive] macOS did not " + (macWant ? "enter" : "leave") + " full screen");
				if (macWant) {
					userLeftMacFullscreen(f);
				} else {
					macWatch.stop();
					macSettled = true;
				}
				return;
			}
			macAttempts++;
			macIssued = macWant;
			macSettled = false;
			macIssuedNanos = now;
			MacFullscreen.request(f, macWant);
			return;
		}
		if (!actual) {
			macWatch.stop();
			finishMacExit(f);
		}
	}

	/** Full screen ended without this class asking; tidy up once the exit animation is over. */
	private void userLeftMacFullscreen(JFrame f) {
		macFullscreen = false;
		macWant = false;
		macAfterExit = WindowMode.WINDOWED;
		macIssued = false;
		macSettled = false;
		macIssuedNanos = System.nanoTime();
		if (appliedMode.isFullscreen()) {
			appliedMode = WindowMode.WINDOWED;
			windowMode = WindowMode.WINDOWED;
			fireModeChanged(WindowMode.WINDOWED);
		}
	}

	private void finishMacExit(JFrame f) {
		WindowMode after = macAfterExit;
		macAfterExit = null;
		applyingMode = true;
		try {
			MacFullscreen.setFullscreenable(f, false);
			f.setResizable(fullscreenRestoreResizable);
			if (after == WindowMode.MAXIMIZED) {
				maximizeFrame(f);
			} else if (after == WindowMode.WINDOWED) {
				restoreNormal(f);
			}
		} finally {
			applyingMode = false;
		}
	}

	private void fireModeChanged(WindowMode mode) {
		for (java.util.function.Consumer<WindowMode> listener : modeListeners) {
			try {
				listener.accept(mode);
			} catch (RuntimeException e) {
				e.printStackTrace();
			}
		}
	}

	/** Follows maximize/restore done with the OS controls, and remembers the normal bounds. */
	private void trackModeChanges(JFrame f) {
		if (trackedFrame == f) {
			return;
		}
		trackedFrame = f;
		boolean maximizedNow = (f.getExtendedState() & JFrame.MAXIMIZED_BOTH) == JFrame.MAXIMIZED_BOTH;
		if (!maximizedNow) {
			normalBounds = f.getBounds();
		} else if (appliedMode == WindowMode.WINDOWED && windowMode == WindowMode.WINDOWED) {
			// Maximized before anyone asked for a mode: start from what the frame is.
			appliedMode = WindowMode.MAXIMIZED;
			windowMode = WindowMode.MAXIMIZED;
		}
		f.addWindowStateListener(e -> {
			if (applyingMode || frame != f || appliedMode.isFullscreen() || macBusy()) {
				return;
			}
			boolean maximized = (e.getNewState() & JFrame.MAXIMIZED_BOTH) == JFrame.MAXIMIZED_BOTH;
			WindowMode next = maximized ? WindowMode.MAXIMIZED
					: (maximizeEmulated ? appliedMode : WindowMode.WINDOWED);
			if (next != appliedMode) {
				appliedMode = next;
				windowMode = next;
				fireModeChanged(next);
			}
		});
		f.addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized(ComponentEvent e) {
				remember();
			}

			@Override
			public void componentMoved(ComponentEvent e) {
				remember();
			}

			private void remember() {
				if (!applyingMode && frame == f && appliedMode == WindowMode.WINDOWED && !macBusy()
						&& (f.getExtendedState() & (JFrame.MAXIMIZED_BOTH | JFrame.ICONIFIED)) == 0) {
					normalBounds = f.getBounds();
				}
			}
		});
	}

	/** True while {@link #setWindowMode} is changing the frame (event thread). */
	public boolean isApplyingWindowMode() {
		return applyingMode;
	}

	public void setUndecorated(boolean b) {
	}

}
