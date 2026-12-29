package com.jinteractive.main;

import java.awt.Color;
import java.awt.Component;
import java.awt.Composite;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.IllegalComponentStateException;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.AffineTransform;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.math.MathContext;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.List;
import java.io.File;

import javax.swing.JPanel;

import org.codehaus.groovy.runtime.StackTraceUtils;

import com.jinteractive.render.vulkan.VulkanPanelRenderer;

import com.jinteractive.gui.Column;
import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.gui.LanguageDefinition;
import com.jinteractive.gui.OptionsDisplay;
import com.jinteractive.gui.ContainerDisplay;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.keyboard.KeyboardDisplay;
import com.jinteractive.gui.nodes.Node;
import com.jinteractive.input.InputSource;
import com.jinteractive.math.Vector2D;
import com.jinteractive.gui.FileDropTarget;

public abstract class GraphicsPanel extends JPanel implements KeyListener, InputModule {
	public ArrayList<Thread> threads = new ArrayList<Thread>();
	private static final long serialVersionUID = 1L;
	@SuppressWarnings("unused")
	private Cursor hand = new Cursor(Cursor.HAND_CURSOR);
	@SuppressWarnings("unused")
	private Cursor def = new Cursor(Cursor.DEFAULT_CURSOR);
	public ArrayList<Camera> cameras = new ArrayList<Camera>() {
		public boolean add(Camera e) {
			if (contains(e))
				return false;
			return super.add(e);
		}

		public void add(int index, Camera element) {
			if (contains(element)) {
				remove(element);
			}
			super.add(index, element);
		};

	};
	public PerformanceMode performanceMode = PerformanceMode.PERFECT;
	public boolean antialiasing = false;
	private boolean DUO;
	public boolean paused = false;
	protected volatile boolean gameRunning = true;
	long lastFpsTime;
	/** Frames drawn per second, at most. The user's maximum frame rate. */
	public float targetFPS = 60;
	/** Logic updates per second when ticks run on their own thread (see {@link #gameloop(boolean)}). */
	public float targetTPS = 60;
	public long frameTime = 0;
	float fps = 60, tps = 60;
	float frames;
	public boolean drawGrid = true;
	private InputController input = new InputController(this);
	private final InputSource gameInput = new InputSource();
	private final DisplaySleep displaySleep = new DisplaySleep(this);

	/** Panel-scoped graph input. A canvas has its own source for focus and playtesting. */
	public InputSource getGameInput() {
		return gameInput;
	}

	public boolean hasInputFocus() {
		return GraphicsEnvironment.isHeadless() || isFocusOwner();
	}
	/** Pointer capture (hidden cursor + relative movement) for displays on this panel. */
	private final PointerLock pointerLock = new PointerLock(this);
	/**
	 * Key handlers that run before every key listener and key binding of this panel; one that returns
	 * true consumes the event (see {@link #addKeyInterceptor}).
	 */
	private final java.util.concurrent.CopyOnWriteArrayList<java.util.function.Predicate<KeyEvent>> keyInterceptors = new java.util.concurrent.CopyOnWriteArrayList<>();
	public boolean needMouse = false;
	public Window window;
	/**
	 * Display list that carries its own position index, so
	 * {@link #indexOfDisplay(Display)} and {@link #containsDisplay(Display)} are
	 * O(1) instead of linear scans.
	 * <p>
	 * The index is owned by the list and maintained under the list's own monitor,
	 * which is what keeps it consistent while the render and update threads both
	 * touch it. Appending — the overwhelmingly common mutation, since containers
	 * re-add their children every frame — updates the index in place; any mutation
	 * that can shift existing positions just marks it dirty for a rebuild on next
	 * query.
	 */
	public static class DisplayList extends ArrayList<Display> {
		private static final long serialVersionUID = 1L;

		private transient java.util.IdentityHashMap<Display, Integer> index;
		private transient boolean indexDirty = true;

		public DisplayList() {
			super();
		}

		public DisplayList(java.util.Collection<? extends Display> c) {
			super(c);
		}

		public DisplayList(int capacity) {
			super(capacity);
		}

		/** Position of {@code display}, or -1. Mirrors {@link #indexOf(Object)}. */
		public synchronized int indexOfFast(Display display) {
			if (display == null) {
				return -1;
			}
			if (indexDirty || index == null) {
				int size = size();
				java.util.IdentityHashMap<Display, Integer> rebuilt = new java.util.IdentityHashMap<Display, Integer>(
						Math.max(16, size * 2));
				for (int i = 0; i < size; i++) {
					Display d = super.get(i);
					if (d != null) {
						// First occurrence wins, matching ArrayList.indexOf.
						rebuilt.putIfAbsent(d, Integer.valueOf(i));
					}
				}
				index = rebuilt;
				indexDirty = false;
			}
			Integer idx = index.get(display);
			return idx == null ? -1 : idx.intValue();
		}

		/**
		 * Remove {@code expected} using {@code index} as a hint. An index handed out
		 * by a previous call can go stale if another thread mutates the list in
		 * between, so the element is verified before removing by position and the
		 * call falls back to a scan otherwise.
		 */
		public synchronized boolean removeAt(int index, Display expected) {
			if (index >= 0 && index < size() && super.get(index) == expected) {
				remove(index);
				return true;
			}
			return remove(expected);
		}

		/** Snapshot of the current contents, taken atomically w.r.t. mutations. */
		public synchronized Display[] snapshot() {
			return toArray(new Display[size()]);
		}

		private void invalidateIndex() {
			indexDirty = true;
		}

		@Override
		public synchronized boolean add(Display e) {
			boolean result = super.add(e);
			// A pure append leaves every existing position valid, so the index can be
			// extended rather than thrown away. Containers append children on every
			// frame; rebuilding there would be quadratic.
			if (!indexDirty && index != null && e != null) {
				index.putIfAbsent(e, Integer.valueOf(size() - 1));
			}
			return result;
		}

		@Override
		public synchronized void add(int index, Display e) {
			invalidateIndex();
			super.add(index, e);
		}

		@Override
		public synchronized Display remove(int index) {
			invalidateIndex();
			return super.remove(index);
		}

		@Override
		public synchronized boolean remove(Object o) {
			invalidateIndex();
			return super.remove(o);
		}

		@Override
		public synchronized Display set(int index, Display e) {
			invalidateIndex();
			return super.set(index, e);
		}

		@Override
		public synchronized void clear() {
			invalidateIndex();
			super.clear();
		}

		@Override
		public synchronized boolean addAll(java.util.Collection<? extends Display> c) {
			invalidateIndex();
			return super.addAll(c);
		}

		@Override
		public synchronized boolean addAll(int index, java.util.Collection<? extends Display> c) {
			invalidateIndex();
			return super.addAll(index, c);
		}

		@Override
		public synchronized boolean removeAll(java.util.Collection<?> c) {
			invalidateIndex();
			return super.removeAll(c);
		}

		@Override
		public synchronized boolean retainAll(java.util.Collection<?> c) {
			invalidateIndex();
			return super.retainAll(c);
		}

		@Override
		public synchronized boolean removeIf(java.util.function.Predicate<? super Display> filter) {
			invalidateIndex();
			return super.removeIf(filter);
		}

		@Override
		public synchronized void sort(Comparator<? super Display> c) {
			invalidateIndex();
			super.sort(c);
		}

		@Override
		protected synchronized void removeRange(int from, int to) {
			invalidateIndex();
			super.removeRange(from, to);
		}
	}

	private volatile DisplayList displays = new DisplayList();
	private ArrayList<Display> displayQueue = new ArrayList<Display>();
	private volatile boolean displayLock;

	/**
	 * O(1) replacement for {@code getDisplays().indexOf(display)}. The z-order
	 * bookkeeping in {@link Display#tick(float)} runs this for every display every
	 * tick, so a linear scan made the whole tick quadratic.
	 */
	public int indexOfDisplay(Display display) {
		return displays.indexOfFast(display);
	}

	/** O(1) replacement for {@code getDisplays().contains(display)}. */
	public boolean containsDisplay(Display display) {
		return indexOfDisplay(display) >= 0;
	}

	public boolean drawStop, tickStop;
	// private KeyboardDisplay onScreenKeyboard;

	public GraphicsPanel(int targetFPS) {

		LanguageDefinition.init();
		this.targetFPS = targetFPS;
		setFocusable(true);
		gameInput.setFocused(hasInputFocus());
		addFocusListener(new FocusAdapter() {
			@Override public void focusGained(FocusEvent event) {
				gameInput.setFocused(true);
			}

			@Override public void focusLost(FocusEvent event) {
				gameInput.setFocused(false);
				displaySleep.update(false);
				if (Display.getFocused() instanceof CanvasDisplay canvas && canvas.graphicsPanel == GraphicsPanel.this)
					canvas.clearInput();
			}
		});
		addKeyListener(this);
		addKeyListener(new Keyboard());

		cameras.add(new Camera(this, 1f, 1f));
		cameras.add(new Camera(this, 1f, 1f));
		input.addModule(this);
		input.addModule(cameras.get(0));
		// Escape always gives the pointer back, before the app sees the key.
		addKeyInterceptor(e -> {
			if (e.getKeyCode() != KeyEvent.VK_ESCAPE || !pointerLock.isLocked()) {
				return false;
			}
			if (e.getID() == KeyEvent.KEY_PRESSED) {
				pointerLock.release();
			}
			return e.getID() == KeyEvent.KEY_PRESSED;
		});

		addMouseListener(input);
		addMouseMotionListener(input);
		addMouseWheelListener(input);
		setIgnoreRepaint(true);
		setDoubleBuffered(true);

		// GPU renderer: a Vulkan surface behind this panel. Falls back to Java2D
		// when disabled (-Djinteractive.renderer=java2d) or unavailable.
		vulkan = VulkanPanelRenderer.attach(this);

		enableCursor();
		init();
		// onScreenKeyboard = new KeyboardDisplay(this, cameras.get(cameras.size() - 1),
		// new Vector2D());
		// addDisplay(getOnScreenKeyboard());
	}

	public String getScreenDescription() {
		String description = "";
		int count = 1;
		for (int i = 0; i < displays.size(); i++) {
			Display display = displays.get(i);
			String info = "";
			if (display.hidden || display.visible == false)
				continue;
			info += "[" + count + "] " + display.getClass().getName() + ":\n";
			if (display instanceof InputDisplay) {
				InputDisplay input = (InputDisplay) display;

			}

			description += info;
		}
		return description;
	}

	private boolean cursorEnabled;

	public Camera getCamera(int index) {
		return cameras.get(index);
	}

	public Camera getCamera() {
		return getCamera(0);
	}

	public void enableCursor() {

//		if (!cursorEnabled) {
//
//			if (JoystickCursor.getGraphicsPanel() == null) {
//				cursorEnabled = true;
//				JoystickCursor.start();
//				JoystickCursor.setGraphicsPanel(this);
//
//				//addKeyListener(new JoystickCursor());
//
//			}
//		}
	}

	public ArrayList<Display> getDisplaysByTag(String... tags) {
		ArrayList<Display> results = new ArrayList<Display>();
		try {
			for (int i = 0; i < displays.size(); i++) {
				Display d = displays.get(i);
				int count = 0;
				for (String tag : tags) {
					boolean neg = tag.startsWith("!") | tag.startsWith("-");
					if (neg) {
						if (d.getTags().contains(tag.substring(1)) == false) {
							count++;
						}
					} else {
						if (d.getTags().contains(tag)) {
							count++;
						}
					}
				}
				if (count == tags.length) {
					results.add(d);
				}
			}
		} catch (Exception e) {
			// e.printStackTrace();
		}
		return results;
	}

	public static GraphicsEnvironment getGE() {
		return GraphicsEnvironment.getLocalGraphicsEnvironment();

	}

	public static GraphicsDevice[] getScreenDevices() {
		GraphicsEnvironment g = GraphicsEnvironment.getLocalGraphicsEnvironment();
		GraphicsDevice[] devices = g.getScreenDevices();
		return devices;
	}

	public static String[] getScreenNames() {
		GraphicsDevice[] devices = getScreenDevices();
		String[] names = new String[devices.length];

		for (int i = 0; i < devices.length; i++) {
			GraphicsDevice device = devices[i];
			names[i] = "Display " + i + " (" + device.getDisplayMode().getWidth() + "x"
					+ device.getDisplayMode().getHeight() + ")";
		}

		return names;

	}

	public static void extractResFolder() throws URISyntaxException, IOException {
		String jarName = getCurrentJarName();
		System.out.println("jar: " + jarName);
		extractFolder("res", jarName);
	}

	public static String getCurrentJarName() {
		try {
			// First check if we're running from Launch4j exe
			String executablePath = System.getProperty("executable.path");
			if (executablePath != null) {
				// Convert .exe path to corresponding .jar path
				String jarPath = executablePath.substring(0, executablePath.lastIndexOf('.')) + ".jar";
				return new File(jarPath).getName();
			}

			// Check classpath for jar
			String jarPath = System.getProperty("java.class.path");
			if (jarPath != null && jarPath.toLowerCase().endsWith(".jar")) {
				return new File(jarPath).getName();
			}

			// Try to get from main class if above methods fail
			String mainClassName = System.getProperty("sun.java.command");
			if (mainClassName != null) {
				Class<?> mainClass = Class.forName(mainClassName.split(" ")[0]);
				URL location = mainClass.getProtectionDomain().getCodeSource().getLocation();
				if (location != null) {
					String path = location.getPath();
					if (path.toLowerCase().endsWith(".jar")) {
						return new File(java.net.URLDecoder.decode(path, "UTF-8")).getName();
					}
				}
			}

			// Last resort - try to find jar in current directory with same name as exe
			String launcherName = new File(System.getProperty("java.class.path")).getName();
			if (launcherName.toLowerCase().endsWith(".exe")) {
				String possibleJar = launcherName.substring(0, launcherName.lastIndexOf('.')) + ".jar";
				File jarFile = new File(possibleJar);
				if (jarFile.exists()) {
					return jarFile.getName();
				}
			}

			throw new RuntimeException("Unable to determine JAR name");
		} catch (Exception e) {
			throw new RuntimeException("Failed to determine JAR name", e);
		}
	}

	public static void extractResFolder(String jarName) throws URISyntaxException, IOException {
		extractFolder("res", jarName);
	}

	public static void extractFolder(String folderName, String jarName) throws URISyntaxException, IOException {
		String targetFolderName = folderName.substring(folderName.lastIndexOf("/") + 1);
		if (new File(folderName).exists())
			return;

		// Get absolute path to JAR file
		String jarPath = null;

		// Try Launch4j executable path first
		String executablePath = System.getProperty("executable.path");
		if (executablePath != null) {
			jarPath = executablePath.substring(0, executablePath.lastIndexOf('.')) + ".jar";
		}
		// Then try classpath
		else {
			String classPath = System.getProperty("java.class.path");
			if (classPath != null && classPath.toLowerCase().endsWith(".jar")) {
				jarPath = classPath;
			}
		}

		if (jarPath == null) {
			// Fallback to current directory
			jarPath = "./" + jarName + (jarName.endsWith(".jar") ? "" : ".jar");
		}

		JarFile jar = new JarFile(jarPath);
		Enumeration enumEntries = jar.entries();

		// Rest of your original code remains the same
		while (enumEntries.hasMoreElements()) {
			JarEntry file = (JarEntry) enumEntries.nextElement();
			if (!file.toString().startsWith(folderName + "/"))
				continue;
			String fs = file.toString().substring(file.toString().indexOf(targetFolderName));

			File f = new File("." + File.separator + fs);
			if (file.isDirectory()) {
				f.mkdirs();
			}
		}

		enumEntries = jar.entries();
		while (enumEntries.hasMoreElements()) {
			JarEntry file = (JarEntry) enumEntries.nextElement();
			if (!file.toString().startsWith(folderName + "/"))
				continue;
			String fs = file.toString().substring(file.toString().indexOf(targetFolderName));

			File f = new File("." + File.separator + fs);
			if (file.isDirectory()) {
				continue;
			}
			if (!f.exists()) {
				f.createNewFile();
				try {
					InputStream is = jar.getInputStream(file);
					FileOutputStream fos = new FileOutputStream(f);
					while (is.available() > 0) {
						fos.write(is.read());
					}
					fos.close();
					is.close();
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
		}
		jar.close();
	}

	private boolean changedCursor;
	public boolean insert;

	public void setCustomCursor(Cursor c) {
		if (getCursor() != c && getCursor() == def) {
			setCursor(c);
		}
		changedCursor = true;
	}

	public void resetCursor() {
		setCursor(def);
	}

	public abstract void init();

	private boolean rendering, calculating;

	public void gameloop() {
		gameloop(true);
	}

	public void gameloop(boolean duo) {
		this.DUO = duo;
		MacAppNap.disable();
		com.jinteractive.render.FrameCapture.scheduleFromProperties(this);
		if (duo) {
			Runnable updateLoop = new Runnable() {
				public void run() {
					startUpdateLoop();
				}
			};

			Runnable renderLoop = new Runnable() {
				public void run() {
					startRenderLoop();
				}
			};

			new Thread(updateLoop).start();
			startRenderLoop();
		} else {
			startCombinedLoop();
		}
	}

	/**
	 * Pace a loop to the frame deadline without burning a core on a bare spin.
	 * Sleeps for the bulk of the remaining time, parks for the next slice and only
	 * spins for the final sub-millisecond window, which keeps frame timing within
	 * the same tolerance as the old busy-wait at a fraction of the CPU cost.
	 */
	private static void awaitFrameDeadline(long frameStartTime, long targetGameTime) {
		final long SPIN_WINDOW = 200_000L; // 0.2ms of true spinning
		final long PARK_WINDOW = 2_000_000L; // 2ms of onSpinWait/yield
		while (true) {
			long remaining = targetGameTime - (System.nanoTime() - frameStartTime);
			if (remaining <= 0) {
				return;
			}
			if (remaining > PARK_WINDOW) {
				try {
					long sleepNanos = remaining - PARK_WINDOW;
					Thread.sleep(sleepNanos / 1_000_000L, (int) (sleepNanos % 1_000_000L));
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				}
			} else if (remaining > SPIN_WINDOW) {
				Thread.yield();
			} else {
				Thread.onSpinWait();
			}
		}
	}

	public void startUpdateLoop() {
		long targetGameTime = (long) (1d / (Math.max(1, targetTPS) / 1e9d));

		double gameTimeFactor = 1e-9d;
		long frameStartTime = System.nanoTime();
		double previousTime = frameStartTime;
		double frames = 0;
		long elapsed = System.nanoTime();
		while (gameRunning) {
			targetGameTime = (long) (1d / (Math.max(1, targetTPS) / 1e9d));

			try {
				while ((isShowing() && !isMouseWithinComponent(this) && needMouse))
					;
			} catch (IllegalComponentStateException | NullPointerException e) {
				e.printStackTrace();
			}
			frames++;
			if (System.nanoTime() - elapsed > 1e9d) {
				tps = (float) frames;
				frames = 0;
				elapsed = System.nanoTime();
			}

			double realDeltaTime = System.nanoTime() - previousTime;

			double gameDeltaTime = (float) realDeltaTime * gameTimeFactor;

			calculating = true;
			tick((float) gameDeltaTime);
			calculating = false;

			awaitFrameDeadline(frameStartTime, targetGameTime);

			previousTime = frameStartTime;
			frameStartTime = System.nanoTime();
		}
		tickStop = true;
	}

	/**
	 * Keep the render cadence anchored when a frame misses its slot by a few
	 * milliseconds. Bound the correction to a quarter frame, and start fresh
	 * after a stall. Simulation deltas still use actual elapsed time.
	 */
	static long nextRenderDeadline(long start, long previousDeadline, long period) {
		long late = start - previousDeadline;
		long correction = late > 0 && late < period ? Math.min(late, period / 4) : 0;
		return start + period - correction;
	}

	public void startRenderLoop() {
		long targetGameTime = (long) (1d / (Math.max(1, targetFPS) / 1e9d));

		double gameTimeFactor = 1e-9d;
		long frameStartTime = System.nanoTime();
		long deadline = frameStartTime;
		double previousTime = frameStartTime;
		double frames = 0;
		long elapsed = System.nanoTime();
		while (gameRunning) {
			targetGameTime = (long) (1d / (Math.max(1, targetFPS) / 1e9d));
			try {
				while ((isShowing() && !isMouseWithinComponent(this) && needMouse))
					;
			} catch (IllegalComponentStateException | NullPointerException e) {
				e.printStackTrace();
			}
			frames++;
			if (System.nanoTime() - elapsed > 1e9d) {
				fps = (float) frames;
				frames = 0;
				elapsed = System.nanoTime();
			}

			double realDeltaTime = System.nanoTime() - previousTime;

			double gameDeltaTime = (float) realDeltaTime * gameTimeFactor;

			rendering = true;
			presentFrame();
			rendering = false;

			deadline = nextRenderDeadline(frameStartTime, deadline, targetGameTime);
			awaitFrameDeadline(frameStartTime, deadline - frameStartTime);

			previousTime = frameStartTime;
			frameStartTime = System.nanoTime();
		}
		drawStop = true;
	}

	public void startCombinedLoop() {
		MacAppNap.disable();
		long targetGameTime = (long) (1d / (Math.max(1, targetFPS) / 1e9d));

		double gameTimeFactor = 1e-9d;
		long frameStartTime = System.nanoTime();
		long deadline = frameStartTime;
		double previousTime = frameStartTime;
		double frames = 0;
		long elapsed = System.nanoTime();
		while (gameRunning) {
			targetGameTime = (long) (1d / (Math.max(1, targetFPS) / 1e9d));
			try {
				while ((isShowing() && !isMouseWithinComponent(this) && needMouse))
					;
			} catch (IllegalComponentStateException | NullPointerException e) {
				e.printStackTrace();
			}
			frames++;
			if (System.nanoTime() - elapsed > 1e9d) {
				fps = (float) frames;
				frames = 0;
				elapsed = System.nanoTime();
			}

			double realDeltaTime = System.nanoTime() - previousTime;

			double gameDeltaTime = (float) realDeltaTime * gameTimeFactor;

			rendering = true;
			// repaint();
			tick((float) gameDeltaTime);
			presentFrame();
			try {
				// paintImmediately(0, 0, w > 0 ? w : 1280, h > 0 ? h : 720);
				// repaint();
			} catch (Exception e) {
				e.printStackTrace();
			}
			rendering = false;

			deadline = nextRenderDeadline(frameStartTime, deadline, targetGameTime);
			awaitFrameDeadline(frameStartTime, deadline - frameStartTime);

			previousTime = frameStartTime;
			frameStartTime = System.nanoTime();
		}
		drawStop = true;
	}

	public void simpleLoop() {
		while (gameRunning) {
			calculating = true;
			tick((float) .01f);
			calculating = false;
			int w = getWidth();
			int h = getHeight();
			rendering = true;
			presentFrame();
			rendering = false;

		}
	}

	public void stop() {
		// new Exception().printStackTrace();
		gameRunning = false;
		displaySleep.update(false);

		// System.out.println("threads sent stop signal");
//		while(!tickStop || !drawStop) {
//			
//		}
//		System.out.println("stopped");
	}

	private static final Comparator<Display> ELEVATION_ORDER = new Comparator<Display>() {
		@Override
		public int compare(Display d1, Display d2) {
			// Compare elevations, ascending order (lower first)
			return Integer.compare(d1.elevation, d2.elevation);
		}
	};

	public void sortDisplaysByElevation() {
		try {
			DisplayList current = displays;
			// Snapshot rather than indexing the live list: the other loop thread can
			// shrink it underneath us.
			Display[] snapshot = current.snapshot();
			// Elevations almost never change between frames, so verify the order
			// first and skip the copy + sort entirely in the common case. Sorting
			// unconditionally also invalidated the index on every frame.
			boolean ordered = true;
			for (int i = 1; i < snapshot.length; i++) {
				Display a = snapshot[i - 1];
				Display b = snapshot[i];
				if (a != null && b != null && a.elevation > b.elevation) {
					ordered = false;
					break;
				}
			}
			if (ordered) {
				return;
			}
			DisplayList sortedList = new DisplayList(java.util.Arrays.asList(snapshot));
			// Stable sort, so displays at equal elevation keep their insertion order.
			sortedList.sort(ELEVATION_ORDER);
			displays = sortedList;
		} catch (Exception e) {
			// e.printStackTrace();
		}
	}

	public void paint(Graphics g) {
		super.paint(g);

	}

	public float resolutionScale = 1f;
	public boolean simpleRenderMode = false;

	// ------------------------------------------------------------------
	// Rendering backends
	// ------------------------------------------------------------------

	/** Vulkan presenter for this panel, or null when drawing with Java2D. */
	private volatile VulkanPanelRenderer vulkan;

	/** "vulkan" when frames go through the GPU renderer, otherwise "java2d". */
	public String getRenderBackend() {
		return isVulkanActive() ? "vulkan" : "java2d";
	}

	/** The Vulkan presenter, or null when the panel draws with Java2D. */
	public VulkanPanelRenderer getVulkanRenderer() {
		return vulkan;
	}

	/** True while frames are presented by Vulkan rather than Swing painting. */
	public boolean isVulkanActive() {
		VulkanPanelRenderer v = vulkan;
		return v != null && v.isUsable() && !v.isSurfaceHidden();
	}

	/**
	 * Produces one frame. With Vulkan the scene is recorded on the event thread
	 * and presented from the calling (render loop) thread; otherwise this is a
	 * Swing repaint, exactly as before.
	 */
	public void presentFrame() {
		VulkanPanelRenderer v = vulkan;
		if (v != null) {
			if (!v.isUsable()) {
				disableVulkan();
			} else {
				// A visible glass pane must be able to draw over the panel.
				javax.swing.JRootPane root = getRootPane();
				java.awt.Component glass = root != null ? root.getGlassPane() : null;
				v.setSurfaceHidden(glass != null && glass.isVisible());
				if (!v.isSurfaceHidden()) {
					v.renderFrame(this::renderScene);
					return;
				}
			}
		}
		repaint();
	}

	private void disableVulkan() {
		VulkanPanelRenderer v = vulkan;
		if (v != null) {
			vulkan = null;
			v.dispose();
		}
	}

	@Override
	public void doLayout() {
		super.doLayout();
		VulkanPanelRenderer v = vulkan;
		if (v != null) {
			v.layout();
		}
	}

	/** Pointer capture for displays on this panel. */
	public PointerLock getPointerLock() {
		return pointerLock;
	}

	/**
	 * Adds a key handler that sees every key event before the panel's key listeners and key bindings.
	 * Returning true consumes the event, so nothing else receives it. Used for keys that must win over
	 * app shortcuts, such as Escape releasing a pointer lock or F11 leaving full screen.
	 */
	public void addKeyInterceptor(java.util.function.Predicate<KeyEvent> interceptor) {
		if (interceptor != null) {
			keyInterceptors.addIfAbsent(interceptor);
		}
	}

	public void removeKeyInterceptor(java.util.function.Predicate<KeyEvent> interceptor) {
		keyInterceptors.remove(interceptor);
	}

	@Override
	protected void processKeyEvent(KeyEvent e) {
		if (e.getID() != KeyEvent.KEY_TYPED && PointerLock.isBlankCursor(getCursor())) {
			// macOS shows the arrow again when a key goes down, behind AWT's back. Hide it once AppKit
			// is done with the key; tick() repeats this shortly after in case that lands too early.
			java.awt.EventQueue.invokeLater(this::reassertHiddenCursor);
		}
		for (java.util.function.Predicate<KeyEvent> interceptor : keyInterceptors) {
			try {
				if (interceptor.test(e)) {
					e.consume();
					return;
				}
			} catch (RuntimeException ex) {
				ex.printStackTrace();
			}
		}
		// A focused display that owns the keyboard (a game canvas) gets plain keys to itself, so the
		// host's single-key shortcuts (Delete removing a selection, F-keys) do not fire while typing
		// into it. Shortcuts with Ctrl/Cmd still reach the host as well.
		Display focused = Display.getFocused();
		// Do not feed text typed into editors or chat boxes to a running graph.
		if (e.getID() == KeyEvent.KEY_RELEASED) gameInput.key(e.getKeyCode(), false);
		if (e.getID() == KeyEvent.KEY_PRESSED && (focused == null || !(focused instanceof KeyListener)
				|| focused instanceof CanvasDisplay)) gameInput.key(e.getKeyCode(), true);
		if (focused instanceof KeyListener owner && focused.graphicsPanel == this && focused.ownsKeyboard()
				&& !e.isControlDown() && !e.isMetaDown()) {
			try {
				switch (e.getID()) {
				case KeyEvent.KEY_PRESSED -> owner.keyPressed(e);
				case KeyEvent.KEY_RELEASED -> owner.keyReleased(e);
				case KeyEvent.KEY_TYPED -> owner.keyTyped(e);
				default -> {
				}
				}
			} catch (RuntimeException ex) {
				ex.printStackTrace();
			}
			e.consume();
			return;
		}
		super.processKeyEvent(e);
	}

	/**
	 * Space along the panel's edges taken by the host's own chrome (menus, tab bars, docked panels), in
	 * panel pixels. A maximized in-panel window fills the rest. None by default.
	 */
	public java.awt.Insets getWorkspaceInsets() {
		return new java.awt.Insets(0, 0, 0, 0);
	}

	@Override
	public void setCursor(Cursor cursor) {
		// A captured pointer stays hidden whatever the displays under it ask for. Either transparent
		// instance maps to the current one, so per-frame hover updates don't undo reassertHiddenCursor.
		if ((pointerLock != null && pointerLock.isLocked()) || PointerLock.isBlankCursor(cursor)) {
			cursor = PointerLock.blankCursor();
		}
		super.setCursor(cursor);
		VulkanPanelRenderer v = vulkan;
		if (v != null) {
			v.setCursor(cursor);
		}
	}

	private static final long HIDDEN_CURSOR_REASSERT_NANOS = 150_000_000L;
	private volatile long lastHiddenCursorReassert;

	/**
	 * Pushes the hidden cursor to the OS again if this panel is showing one. The OS can bring the
	 * arrow back on its own (macOS does on key presses) while AWT still believes the transparent
	 * cursor is set, and AWT will not resend the same cursor object, so this swaps in the other
	 * transparent instance.
	 */
	public void reassertHiddenCursor() {
		if (!PointerLock.isBlankCursor(getCursor())) {
			return;
		}
		lastHiddenCursorReassert = System.nanoTime();
		setCursor(PointerLock.nextBlankCursor());
	}

	@Override
	public synchronized void setDropTarget(java.awt.dnd.DropTarget dt) {
		super.setDropTarget(dt);
		VulkanPanelRenderer v = vulkan;
		if (v != null) {
			v.setDropTarget(dt);
		}
	}

	/** Swing paints to the screen through a volatile back buffer; captures paint into images. */
	private static boolean isScreenGraphics(Graphics g) {
		if (!(g instanceof Graphics2D)) {
			return false;
		}
		java.awt.GraphicsConfiguration gc = ((Graphics2D) g).getDeviceConfiguration();
		return gc != null && gc.getDevice().getType() == GraphicsDevice.TYPE_RASTER_SCREEN;
	}

	protected void paintComponent(Graphics g) {
		if (isVulkanActive() && isScreenGraphics(g)) {
			// The Vulkan surface covers the panel; frames come from the render loop.
			return;
		}
		// Java2D path: fallback renderer and off-screen captures (panel.paint(image)).
		super.paintComponent(g);
		renderScene((Graphics2D) g);
	}

	/**
	 * Draws the whole scene (cameras, displays, overlays) into {@code g}. Used by
	 * both backends.
	 */
	protected void renderScene(Graphics2D g) {
		long frameStartTime = System.currentTimeMillis();
		java.awt.Window win = javax.swing.FocusManager.getCurrentManager().getActiveWindow();
		if (win != null) {
			displayScale = Window.getWindowScale(win);
			currentActiveWindow = win;
		}
		if (displayLock == false) {
			displayLock = true;
			for (int i = 0; i < displayQueue.size(); i++) {
				Display queued = displayQueue.get(i);
				if (queued != null && !containsDisplay(queued)) {
					displays.add(queued);
				}
			}
			displayQueue.clear();
			displayLock = false;
		}

		// Graphics2D g2d = (Graphics2D) g;

		FontFallbackGraphics2D g2d = new FontFallbackGraphics2D((Graphics2D) g, "Space Mono Regular", "Sans Serif");

		g2d.setFont(Settings.getFont());

		int w = (int) (getWidth() * resolutionScale);
		int h = (int) (getHeight() * resolutionScale);
		if (antialiasing) {
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		} else {
			g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
		}
		g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		Graphics2D imageGraphics = g2d;
		// BufferedImage imageBuffer = null;
		// if (Settings.isWindows() == false) {
		simpleRenderMode = true;
		// }

		Composite old = imageGraphics.getComposite();
		AffineTransform transform = imageGraphics.getTransform();

		imageGraphics.setComposite(old);
		imageGraphics.translate((getWidth() * resolutionScale / 2), (getHeight() * resolutionScale / 2));
		imageGraphics.setFont(Settings.getFont());

		// imageGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
		// RenderingHints.VALUE_ANTIALIAS_ON);
		// imageGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
		// RenderingHints.VALUE_ANTIALIAS_OFF);
		AffineTransform oldXForm = imageGraphics.getTransform();
		// if (cameras.indexOf(camera) == 0) {
		// g2d.setTransform(transform);
		imageGraphics.setTransform(oldXForm);
		if (antialiasing) {
			imageGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			imageGraphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
					RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

		} else {
			imageGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
			imageGraphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
					RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);

		}
		cameras.get(0).tick(0.1f);
		// Ordering is camera-independent; doing it once per frame rather than once
		// per camera avoids redundant scans and list churn.
		sortDisplaysByElevation();
		// displayOrderConsolidation();
		// Snapshot once: the update thread mutates the display list while this frame
		// renders, so indexing the live list races with removals.
		final Display[] frameDisplays = displays.snapshot();
		drawBefore(imageGraphics);
		imageGraphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
				RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		imageGraphics.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION,
				RenderingHints.VALUE_ALPHA_INTERPOLATION_SPEED);
		for (int c = 0; c < cameras.size(); c++) {

			// imageGraphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
			// RenderingHints.VALUE_ANTIALIAS_OFF);

			Camera camera = cameras.get(c);
			if (!camera.renderImage) {
				continue;
			}

			camera.bind(imageGraphics, getWidth(), getHeight());

			boolean primaryCamera = c == 0;
			if (primaryCamera) {

				draw(imageGraphics);

			}

			for (int i = 0; i < frameDisplays.length; i++) {
				try {
					Display display = frameDisplays[i];

					if (display == null)
						continue;
					if (display.sleeping)
						continue;

					if (display.getCamera() != camera)
						continue;
					if (display.isDestroyed())
						continue;

					// Only pay for the transform reset on displays this camera
					// actually renders.
					imageGraphics.setTransform(oldXForm);
					camera.bind(imageGraphics, getWidth(), getHeight());

					display.graphicsPanel = this;
					display.paint(imageGraphics);
					g2d.setClip(null);
				} catch (Exception e) {
					StackTraceUtils.deepSanitize(e).printStackTrace();
				}
			}

			if (primaryCamera) {
				imageGraphics.setTransform(oldXForm);
				camera.bind(imageGraphics, getWidth(), getHeight());
				drawAfter(imageGraphics);
			}

		}
		g2d.setTransform(transform);

		try {
			drawGui(g2d);
		} catch (Exception e) {
			e.printStackTrace();
		}

		frameTime = System.currentTimeMillis() - frameStartTime;
	}

	// Consolidate display order so that container displays and all their descendants
	// are contiguous in the z-order. This prevents unrelated displays from
	// rendering in between grouped nodes.
	public void displayOrderConsolidation() {
		ArrayList<Display> current;
		synchronized (displays) {
			current = new ArrayList<Display>(displays);
		}
		DisplayList ordered = new DisplayList(current.size());
		HashSet<Display> visited = new HashSet<Display>();
		// Membership was tested with ArrayList.contains inside a recursion, making
		// consolidation quadratic. A set makes each test O(1).
		HashSet<Display> present = new HashSet<Display>(current);

		for (int i = 0; i < current.size(); i++) {
			Display d = current.get(i);
			if (d == null || visited.contains(d)) {
				continue;
			}
			Display root = findRootContainer(d, present);
			collectGroupPreorder(root, current, present, ordered, visited);
		}

		displays = ordered;
	}

	// Find the highest ancestor that is a container and still present in the list
	private Display findRootContainer(Display node, HashSet<Display> present) {
		Display current = node;
		try {
			while (current != null && current.getTether() != null
					&& (current.getTether() instanceof ContainerDisplay)
					&& present.contains(current.getTether())) {
				current = current.getTether();
			}
		} catch (Throwable t) {
			// Fallback to given node on any unexpected issue
		}
		return current == null ? node : current;
	}

	// Preorder: parent first, then recursively its children (if container), but only
	// include displays present in the provided 'present' set. 'visited' guards
	// against duplicates.
	private void collectGroupPreorder(Display node, ArrayList<Display> all, HashSet<Display> present,
			ArrayList<Display> ordered, HashSet<Display> visited) {
		if (node == null || visited.contains(node)) {
			return;
		}
		if (!present.contains(node)) {
			return;
		}
		visited.add(node);
		ordered.add(node);
		if (node instanceof ContainerDisplay) {
			ArrayList<Display> children = ((ContainerDisplay) node).getChildren();
			if (children != null) {
				for (int i = 0; i < children.size(); i++) {
					Display child = children.get(i);
					collectGroupPreorder(child, all, present, ordered, visited);
				}
			}
		}
	}

	protected double displayScale = 1;
	java.awt.Window currentActiveWindow;

	double toMegabytes(long bytes) {
		double d = bytes * 0.000001;
		BigDecimal bd = new BigDecimal(d);
		bd = bd.round(new MathContext(3));
		double rounded = bd.doubleValue();
		return rounded;
	}

	float statisticsTimer;
	long totalMemory = getTotalProcessMemory();// Runtime.getRuntime().totalMemory();
	long freeMemory = Runtime.getRuntime().freeMemory();
	long usage = totalMemory - freeMemory;

	public static long getTotalProcessMemory() {
		try {
			String pid = String.valueOf(ProcessHandle.current().pid());
			String os = System.getProperty("os.name").toLowerCase();

			if (os.contains("windows")) {
				// Windows - use tasklist
				Process p = Runtime.getRuntime()
						.exec("wmic process where ParentProcessId=" + pid + " get WorkingSetSize");
				BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()));

				long total = 0;
				String line;
				reader.readLine(); // Skip header
				while ((line = reader.readLine()) != null) {
					if (!line.trim().isEmpty()) {
						total += Long.parseLong(line.trim());
					}
				}

				// Add current process memory
				com.sun.management.OperatingSystemMXBean osBean = (com.sun.management.OperatingSystemMXBean) ManagementFactory
						.getOperatingSystemMXBean();
				total += osBean.getCommittedVirtualMemorySize();

				return total;

			} else {
				// Linux/Unix - use ps
				Process p = Runtime.getRuntime().exec("ps -o rss= -p " + pid + " --ppid " + pid);
				BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()));

				long total = 0;
				String line;
				while ((line = reader.readLine()) != null) {
					total += Long.parseLong(line.trim()) * 1024; // Convert KB to bytes
				}

				return total;
			}
		} catch (Exception e) {
			e.printStackTrace();
			return -1;
		}
	}

	public String getPerfString() {
		if (DUO) {
			return " FPS " + getFPS() + " TPS " + tps + " RAM " + toMegabytes(totalMemory) + "MB";// , " + getWidth() +
																									// "x" +
		} else {
			return " FT " + frameTime + "ms TPS " + getFPS() + " RAM " + toMegabytes(totalMemory) + "MB";// , " +
																											// getWidth()
																											// + "x" +
		}
	}

	public void drawBefore(Graphics2D g2d) {

	}

	public void drawFPS(Graphics2D g2d) {

		String tooltip = getPerfString();
		int width = g2d.getFontMetrics().stringWidth(tooltip);
		int height = g2d.getFontMetrics().getHeight();
		Vector2D pos = new Vector2D(0, getHeight() * displayScale - 25);
		g2d.setColor(Color.black);
		g2d.fillRect((int) pos.x, (int) pos.y, width + 30, height);
		g2d.setColor(Color.white);
		g2d.drawString(tooltip, (int) pos.x, (int) pos.y + height - g2d.getFontMetrics().getDescent());

	}

	public abstract void drawGui(Graphics2D g2d);

	public abstract void draw(Graphics2D g2d);

	public abstract void update(float delta);

	public void tick(float delta) {
		
		statisticsTimer += delta;
		if (statisticsTimer > 1) {
			statisticsTimer = 0;
			totalMemory = Runtime.getRuntime().totalMemory();
			freeMemory = Runtime.getRuntime().freeMemory();
			usage = totalMemory;

		}
		try {
			if (isDisplayable() && getParent().isDisplayable() && getParent().isVisible() && isShowing()) {
				try {
					location = super.getLocationOnScreen();
				} catch (Exception e) {
				}
			}
			if (paused) {
				delta = 0;
			}

			if (Display.getHovered() != null && Display.getHovered().visible == false) {
				Display.setHovered(null);
			}
			pointerLock.validate();
			if (PointerLock.isBlankCursor(getCursor())
					&& System.nanoTime() - lastHiddenCursorReassert > HIDDEN_CURSOR_REASSERT_NANOS) {
				reassertHiddenCursor();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}

		// update stuff here
//
		try {
			update(delta);
		} catch (Exception e) {
			e.printStackTrace();
		}
		boolean keepDisplayAwake = false;
		try {

//			for (int c = cameras.size() - 1; c >= 0; c--) {
//				Camera camera = cameras.get(c);
//
//				try {		
//					for (int i = displays.size() - 1; i >= 0; i--) {
//						Display display = displays.get(i);
//						if (display == null)
//							continue;
//						if (display.getCamera() != camera && !(camera == cameras.get(0) && display.getCamera() == null))
//							continue;
//						display.graphicsPanel = this;
//						display.tick(delta);
//					}
//				} catch (Exception e) {
//					e.printStackTrace();
//				}
//
//			}
			//System.out.println("-------------------------------------------");
			for (int i = displays.size() - 1; i >= 0; i--) {
				try {
					Display display = displays.get(i);
					if (display != null && !display.isDestroyed()) {
						
						display.graphicsPanel = this;
						long time = System.currentTimeMillis();
						display.tick(delta);
						keepDisplayAwake = keepDisplayAwake || display.requestsDisplayAwake();
					} else {
						removeDisplay(display);
					}
				} catch (Exception e) {
					e.printStackTrace();
					// StackTraceUtils.sanitizeRootCause(e).printStackTrace();
				}
			}

		} catch (Exception e) {
			for (int i = displays.size() - 1; i >= 0; i--) {
				Display display = displays.get(i);
				if (display != null) {
					if (display.isDestroyed()) {
						displays.remove(i);
					}
				} else {
					displays.remove(i);
				}

			}
			e.printStackTrace();
			// StackTraceUtils.deepSanitize(e).printStackTrace();
		}
		displaySleep.update(keepDisplayAwake);
		getCamera().tick(delta);
		cameras.get(0).canZoom = true;
		cameras.get(0).canPan = true;
		try {
			if (Display.getHovered() != null) {
				if (Display.getHovered().isEnabled()) {
					if (Display.getHovered().hoverCursor != null) {
						setCursor(Display.getHovered().hoverCursor);
						changedCursor = true;
					}
				} else {
					if (Display.getHovered().disabledCursor != null) {
						setCursor(Display.getHovered().disabledCursor);
						changedCursor = true;
					}
				}
			}

		} catch (Exception e) {
		}
		if (!changedCursor) {
			resetCursor();
		}
		changedCursor = false;

	}

	public void keyPressed(KeyEvent e) {

	}

	public void keyReleased(KeyEvent e) {
		int key = e.getKeyCode();
		switch (key) {
		case KeyEvent.VK_F1:
			// restart program
			// init();
			break;
		case KeyEvent.VK_F2:

			cameras.get(0).goTo(new Vector2D());
			break;
		case KeyEvent.VK_F11:
			// restart program
			window.toggleFullScreen();
			break;
		case KeyEvent.VK_F12:
			// restart program
			window.showOnScreen(window.getScreen() + 1);
			break;
		case KeyEvent.VK_R:
			// toggle debug drawings
			break;
		case KeyEvent.VK_ESCAPE:
			if (rightClickMenu != null) {
				rightClickMenu.destroy();
			}
			break;
		case KeyEvent.VK_INSERT:
			insert = !insert;
			break;
		default:
			break;
		}

	}

	public void keyTyped(KeyEvent e) {

	}

	public void drawAfter(Graphics2D g2d) {

	}

	public static boolean isMouseWithinComponent(Component c) {

		return false;
		/*
		 * try { if (c.isShowing()) { Point mousePos =
		 * MouseInfo.getPointerInfo().getLocation(); Rectangle bounds = c.getBounds();
		 * bounds.setLocation(c.getLocationOnScreen()); return
		 * bounds.contains(mousePos); } } catch (Exception e) {
		 * 
		 * } return false;
		 */
	}

	public InputController getInputController() {
		return input;
	}

	public Display rightClickMenu;

	public void onMouseUp(ButtonType button) {
		if (Display.getHovered() == null) {
			Display.setFocused(null);
		}
		if (button == ButtonType.RIGHT) {
			if (rightClickMenu != null)
				rightClickMenu.visible = false;

		}

		for (int i = displays.size() - 1; i >= 0; i--) {
			try {
				Display display = displays.get(i);
				if (display.onScreen()) {
					display.mouseUp(display.getCamera().getWorldMouse().clone(), button);

				}
			} catch (Exception e) {

				StackTraceUtils.deepSanitize(e).printStackTrace();
				break;
			}
		}

		if (button == ButtonType.RIGHT) {

			if (Display.getFocused() != null) {
				if (Display.getFocused().moving) {
					return;
				}
			}
			if (rightClickMenu != null) {
				rightClickMenu.visible = true;
				rightClickMenu.setMouseHold(false);
				rightClickMenu.setCamera(cameras.get(cameras.size() - 1));
				rightClickMenu.bounds.position = rightClickMenu.getCamera().getWorldMouse().clone();
				rightClickMenu.bounds.position.x = Math.max(-getWidth() / 2 + 50,
						Math.min(getWidth() / 2 - rightClickMenu.bounds.size.x - 50, rightClickMenu.bounds.position.x));
				rightClickMenu.bounds.position.y = Math.max(-getHeight() / 2 + 50, Math
						.min(getHeight() / 2 - rightClickMenu.bounds.size.y - 150, rightClickMenu.bounds.position.y));

				bringToFront(rightClickMenu);
				rightClickMenu = null;
			}

		}

	}

	public void onMouseDown(ButtonType button) {

		switch (button) {
		case LEFT:

			break;
		case MIDDLE:
			break;
		case RIGHT:

			break;
		}
		Display lastFocused = Display.getFocused();
		for (int i = displays.size() - 1; i >= 0; i--) {
			try {
				Display display = displays.get(i);
				if (display.onScreen()) {
					display.mouseDown(display.getCamera().getWorldMouse(), button);
					if (Display.getFocused() != null && Display.getFocused() != lastFocused) {
						Display.getFocused().onFocus();
					}
				}
			} catch (Exception e) {
				StackTraceUtils.deepSanitize(e).printStackTrace();
			}
		}
	}

	/** A hovered viewport can own precise wheel and native pinch gestures exclusively. */
	public interface ZoomTarget {
		void zoomBy(double logarithmicDelta);
	}

	private ZoomTarget hoveredZoomTarget() {
		Display hovered = Display.getHovered();
		return hovered instanceof ZoomTarget target && hovered.graphicsPanel == this && hovered.isEnabled()
				&& hovered.blocksCameraZoomAt(hovered.getCamera().getWorldMouse()) ? target : null;
	}

	@Override
	public void onMagnify(double amount) {
		ZoomTarget target = hoveredZoomTarget();
		if (target != null)
			target.zoomBy(amount);
	}

	@Override
	public void onScroll(int amount, double preciseAmount, boolean horizontal, boolean control) {
		ZoomTarget target = hoveredZoomTarget();
		if (target != null && !isTrackpadPanning()) {
			if (!horizontal)
				target.zoomBy(preciseAmount * .1);
			return;
		}
		onScroll(amount, horizontal, control);
	}

	@Override
	public void onScroll(int amount, boolean horizontal, boolean control) {

		if (displays != null && !horizontal && !isTrackpadPanning()) {
			try {
				for (int i = displays.size() - 1; i >= 0; i--) {
					Display display = displays.get(i);
					if (display.onScreen()) {
						display.scroll(display.getCamera().getWorldMouse(), amount);
					}
				}
			} catch (Exception e) {
				StackTraceUtils.deepSanitize(e).printStackTrace();
			}
		}
	}

	private boolean isTrackpadPanning() {
		for (int i = 0; i < cameras.size(); i++) {
			if (cameras.get(i).isTrackpadPanning()) {
				return true;
			}
		}
		return false;
	}

	public Cursor getDef() {
		return def;
	}

	public void setDef(Cursor def) {
		this.def = def;
	}

	public Cursor getHand() {
		return hand;
	}

	public void setHand(Cursor hand) {
		this.hand = hand;
	}

	public void moveDisplay(Display display, int newIndex) {
		int currentIndex = indexOfDisplay(display);
		// Remove-then-insert at the same index is a no-op; skip the copy-on-write.
		if (currentIndex == newIndex) {
			return;
		}

		DisplayList copy = new DisplayList(java.util.Arrays.asList(displays.snapshot()));

		copy.removeAt(currentIndex, display);
		copy.add(Math.max(0, Math.min(copy.size(), newIndex)), display);

		displays = copy;
	}

	public void bringToFront(Display display) {

		DisplayList copy = new DisplayList(java.util.Arrays.asList(displays.snapshot()));

		// Build ordered list: parent first, then recursively its present descendants
		ArrayList<Display> ordered = new ArrayList<Display>();
		collectPresentHierarchy(display, copy, ordered);

		// If nothing was collected (e.g., display not present), fallback to simple move
		if (ordered.isEmpty()) {
			copy.remove(display);
			copy.add(display);
			displays = copy;
			return;
		}

		// Append ordered group at the end to bring to front while preserving parent-below-children
		for (int i = 0; i < ordered.size(); i++) {
			copy.add(ordered.get(i));
		}

		displays = copy;
	}

	// Helper: recursively remove and order only elements present in current list.
	private void collectPresentHierarchy(Display node, ArrayList<Display> source, ArrayList<Display> ordered) {
		if (node == null) {
			return;
		}
		boolean present = source.remove(node);
		if (present) {
			ordered.add(node);
		}
		if (node instanceof ContainerDisplay) {
			ArrayList<Display> children = ((ContainerDisplay) node).getChildren();
			for (int i = 0; i < children.size(); i++) {
				Display child = children.get(i);
				collectPresentHierarchy(child, source, ordered);
			}
		}
	}

	public void putAbove(Display over, Display under) {

		if (over.isDestroyed()) {
			return;
		}
		int overIndex = indexOfDisplay(over);
		int underIndex = indexOfDisplay(under);
		boolean containsOver = overIndex > -1;
		boolean containsUnder = underIndex > -1;
		if (!containsOver) {
			// addDisplay(over);
			return;
		}

		try {
			if (containsOver && containsUnder) {

				if (overIndex > underIndex)
					return;

				moveDisplay(over, underIndex + 1);
				if (over instanceof Column) {
					Column c = (Column) over;
					for (int i = 0; i < c.children.size(); i++) {
						Display child = c.children.get(i);
						putAbove(child, c);
					}
				} else if (over instanceof Row) {
					Row c = (Row) over;
					for (int i = 0; i < c.children.size(); i++) {
						Display child = c.children.get(i);
						putAbove(child, c);
					}
				}
			}
		} catch (Exception e) {
			if (!containsOver) {
				// displays.add(over);
			}
		}
	}

	public void putBelow(Display under, Display over) {
		if (over.isDestroyed()) {
			return;
		}
		int overIndex = indexOfDisplay(over);
		if (overIndex < 0) {
			addDisplay(over);
			return;
		}
		try {
			int underIndex = indexOfDisplay(under);
			if (underIndex >= 0) {
				if (overIndex > underIndex)
					return;
				displays.removeAt(overIndex, over);
				int target = indexOfDisplay(under);
				if (target >= 0) {
					displays.add(target, over);
				}

			}
		} catch (Exception e) {
			if (!containsDisplay(over)) {
				displays.add(over);
			}
		}
	}

	public void sendToBack(Display display) {
		int index = indexOfDisplay(display);
		if (index >= 0) {
			displays.removeAt(index, display);
			displays.add(0, display);
		}
	}

	public void switchRightClickMenu(OptionsDisplay menu) {
		this.rightClickMenu = menu;
	}

	public boolean exitOnClose = true;

	public void onWindowClose() {
		// System.out.println("closing " + this);
		try {
			destroy();
		} catch (Exception e) {
		}
		if (exitOnClose) {
			System.exit(0);
		}
	}

	public void destroy() {
		stop();
		disableVulkan();
		for (int i = 0; i < displays.size(); i++) {
			try {
				displays.get(i).destroy();
			} catch (Exception e) {
			}
		}

		if (window != null) {
			window.destroy();
		}

	}

	public ArrayList<Display> getDisplays() {
		return displays;
	}

	/**
	 * Topmost visible {@link FileDropTarget} under a point in panel coordinates. Containers
	 * (rows, columns, windows) that wrap a drop target do not block it, so files dropped on a
	 * nested display still reach it. Returns null when no drop target is under the point.
	 */
	public FileDropTarget fileDropTargetAt(int x, int y) {
		Vector2D screen = new Vector2D(x, y);
		ArrayList<Display> list = displays;
		for (int i = list.size() - 1; i >= 0; i--) {
			Display display;
			try {
				display = list.get(i);
			} catch (IndexOutOfBoundsException e) {
				continue;
			}
			if (!(display instanceof FileDropTarget) || display.isDestroyed() || !display.isEffectivelyVisible()
					|| display.getCamera() == null) {
				continue;
			}
			try {
				Vector2D world = display.getCamera().screenToWorld(screen);
				if (display.getBounds() != null && display.getBounds().contains(world)) {
					return (FileDropTarget) display;
				}
			} catch (Exception ignored) {
			}
		}
		return null;
	}

	public void addDisplay(Display display) {
		if (display != null && !containsDisplay(display)) {
			displays.add(display);
		}
	}

	public void removeDisplay(Display display) {
		int index = indexOfDisplay(display);
		if (index >= 0) {
			displays.removeAt(index, display);
		}
	}

	private Point location = null;

	public Point getLocationOnScreen() {
		return location;
	}

	public KeyboardDisplay getOnScreenKeyboard() {
		return null;
	}

	public void setOnScreenKeyboard(KeyboardDisplay keyboard) {
		// onScreenKeyboard = keyboard;

	}

	public float getFPS() {
		return fps;
	}
}
