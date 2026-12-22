package com.neoloom.runtime;

import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.FileDropTarget;
import com.jinteractive.gui.Settings;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Console;
import com.loom.modelmodules.ModelRelease;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.main.Window;
import com.jinteractive.math.Vector2D;
import com.loom.LoomSettings;
import com.loom.NeuDistribution;
import com.loom.ProjectResources;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.UiCameraNode;
import com.loom.graph.nodes.UiWindowNode;
import com.loom.gui.AppWindowDisplay;
import com.loom.gui.ModalInput;

/**
 * Entry point of applications built from a graph. Runs the {@code app.neu}
 * graph bundled beside it and, when the graph has a UI window, presents that
 * window as the application's only frame.
 *
 * <p>
 * This class is copied into every built application by
 * {@code GraphRuntimeJarBuilder}, so it must depend only on Loom-Runtime,
 * JInteractive, and their bundled libraries — never on Neu's editor classes.
 */
public class GraphAppLauncher extends GraphicsPanel {

	private static final long serialVersionUID = 1L;
	/** Classpath resource holding the graph to run. */
	public static final String GRAPH_RESOURCE = "app.neu";

	float zoomLevel = 1f;

	public static void main(String[] args) {
		// Use the exporting distribution's settings and relocated data folder.
		AppDirs.init(NeuDistribution.NAME);
		// Containers and servers have no display: skip the desktop look and run the graph as a job.
		if (!GraphicsEnvironment.isHeadless()) {
			if (Settings.isMac()) {
				FlatMacDarkLaf.setup();
			} else {
				FlatDarkLaf.setup();
			}
		}
		LoomSettings.applyBeforeGraphRun();
		prepareResources();
		start();
	}

	/**
	 * Makes {@code res/<file>} reachable: a container's project copy
	 * ({@code $NEU_PROJECT_ROOT/res}) is used as is; otherwise the resources packed
	 * into this JAR are unpacked once to a cache folder.
	 */
	static void prepareResources() {
		try {
			java.nio.file.Path cache;
			try {
				cache = AppDirs.dir("cache", "app-resources").toPath();
			} catch (RuntimeException e) {
				cache = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "neu-app-resources");
			}
			ProjectResources.extractFromClasspath(GraphAppLauncher.class.getClassLoader(), cache);
		} catch (Exception e) {
			System.err.println("Could not unpack the app's res/ files: " + e.getMessage());
		}
	}

	public static void start() {
		Console.filterLevel = Console.FilterLevel.PRODUCTION;
		String code;
		try (var resource = GraphAppLauncher.class.getResourceAsStream("/" + GRAPH_RESOURCE)) {
			code = new String(resource.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		} catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
		ModelRelease release = ModelRelease.read(code);
		Graph graph = Graph.fromJSON(new JSONObject(code));
		if (release != null) release.bind(graph);

		ArrayList<Node> windowNodes = graph.findNodes("UiWindowNode");
		if (windowNodes.isEmpty()) {
			graph.execute();
			return;
		}
		if (GraphicsEnvironment.isHeadless()) {
			System.err.println("This graph opens a UI window, which needs a display. Running it without the window;"
					+ " build a desktop target to use its interface.");
			graph.execute();
			return;
		}

		UiWindowNode windowNode = (UiWindowNode) windowNodes.get(0);
		windowNode.setChromeVisible(false);

		GraphAppLauncher panel = new GraphAppLauncher() {
			private static final long serialVersionUID = 1L;

			@Override
			public void tick(float delta) {
				super.tick(delta);
				try {
					Column root = (Column) windowNode.getUIOutput();
					if (root.isDestroyed()) {
						stop();
						window.frame.dispose();
					}
					if (root instanceof AppWindowDisplay app && app.isViewportDriven()) {
						// Resizable, maximized, full-screen or canvas-filled: the window display lays
						// itself out over the whole frame and sizes the frame itself.
						root.movable = false;
						root.getCamera().zoom = root.getCamera().zoomTarget = zoomLevel = 1;
						if (window != null) {
							String title = root.getTitle();
							if (title != null && !title.equals(window.frame.getTitle())) {
								window.frame.setTitle(title);
							}
							exitOnClose = true;
						}
						return;
					}
					root.tick(delta);
					int rootWidth = root.bounds.getWidth();
					int rootHeight = root.bounds.getHeight();
					if (root.getBorder() != null) {
						rootWidth = root.getBorder().getBounds().getWidth();
						rootHeight = root.getBorder().getBounds().getHeight();
						root.getBorder().setEnabled(false);
						root.getBorder().isClosable = false;
					}
					root.bounds.position.x = -rootWidth / 2f;
					root.bounds.position.y = -rootHeight / 2f + 10;
					root.movable = false;
					root.getCamera().zoom = root.getCamera().zoomTarget = zoomLevel = 1;
					if (window != null) {
						window.frame.setTitle(root.getTitle());
						int newWidth = Math.max(200, rootWidth + 20);
						int newHeight = Math.max(200, rootHeight + 40);
						if (newWidth != window.frame.getWidth() || newHeight != window.frame.getHeight()) {
							window.frame.setSize(newWidth, newHeight);
						}
						exitOnClose = true;
					}
				} catch (Exception e) {
					// The window's UI output is unavailable until the graph builds it.
				}
			}

			@Override
			public void onWindowClose() {
				Column root = (Column) windowNode.getUIOutput();
				root.destroy();
				super.onWindowClose();
			}
		};
		UiCameraNode.GRAPHICS_PANEL = panel;
		if (release != null) release.onProgress(panel::modelProgress);
		com.loom.modelmodules.ModelReview.install(panel);
		Window window = new Window(null, "app", 1500, 1400, panel);
		window.frame.setResizable(false);
		// The OS window is the graph's window: its modes and resizing apply to the frame.
		windowNode.setFrameHost(window);

		new Thread(graph::execute, "Graph-App-Execute").start();
		panel.startCombinedLoop();
	}

	public GraphAppLauncher() {
		super(60);
	}

	public void init() {
		Settings.setFontToGeist();
		Fonts.setBaseFont(Settings.getFont());
		cameras.get(0).setScrollNotZoom(false);
		cameras.add(new Camera(this));
		cameras.add(new Camera(this));
		installFileDrop();
	}

	/** Routes files dropped on the window to the topmost {@link FileDropTarget} display under the cursor. */
	private void installFileDrop() {
		try {
			setDropTarget(new DropTarget(this, new DropTargetAdapter() {
				private FileDropTarget hovered;

				@Override
				public void dragOver(DropTargetDragEvent event) {
					FileDropTarget next = fileDropTargetAt(event.getLocation().x, event.getLocation().y);
					if (hovered != null && hovered != next) {
						hovered.onFilesDragExit();
					}
					hovered = next;
					if (next != null) {
						next.onFilesDragOver(new ArrayList<>());
					}
				}

				@Override
				public void dragExit(DropTargetEvent event) {
					if (hovered != null) {
						hovered.onFilesDragExit();
						hovered = null;
					}
				}

				@Override
				public void drop(DropTargetDropEvent event) {
					hovered = null;
					try {
						event.acceptDrop(DnDConstants.ACTION_COPY);
						@SuppressWarnings("unchecked")
						List<File> droppedFiles = (List<File>) event.getTransferable()
								.getTransferData(DataFlavor.javaFileListFlavor);
						FileDropTarget target = fileDropTargetAt(event.getLocation().x, event.getLocation().y);
						if (target != null) {
							target.onFilesDropped(droppedFiles);
						}
					} catch (Exception e) {
						e.printStackTrace();
					}
				}
			}));
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	private record ModelProgress(long started, String message) {}
	private final java.util.concurrent.ConcurrentMap<Thread, ModelProgress> preparation = new java.util.concurrent.ConcurrentHashMap<>();

	private void modelProgress(String text) {
		if (text.isBlank()) preparation.remove(Thread.currentThread());
		else preparation.compute(Thread.currentThread(), (key, old) ->
				new ModelProgress(old == null ? System.nanoTime() : old.started(), text));
	}

	public void drawGui(Graphics2D g2d) {
		setBackground(Colors.black);
		antialiasing = true;
		if (!preparation.isEmpty()) {
			ModelProgress task = preparation.values().stream().findFirst().orElse(null);
			if (task == null || System.nanoTime() - task.started() < 350_000_000L) return;
			String text = task.message();
			Graphics2D g = (Graphics2D) g2d.create();
			try {
				g.setFont(new java.awt.Font("SansSerif", java.awt.Font.PLAIN, 14));
				int width = Math.min(getWidth() - 32, g.getFontMetrics().stringWidth(text) + 36);
				int x = (getWidth() - width) / 2, y = getHeight() - 68;
				g.setColor(new java.awt.Color(20, 24, 30, 235));
				g.fillRoundRect(x, y, width, 42, 16, 16);
				g.clipRect(x + 12, y, width - 24, 42);
				g.setColor(java.awt.Color.WHITE);
				g.drawString(text, x + 18, y + 26);
			} finally { g.dispose(); }
		}
	}

	public void draw(Graphics2D g2d) {
	}

	public void update(float delta) {
	}

	private final ModalInput modals = new ModalInput(this, display -> false);

	@Override protected void processKeyEvent(KeyEvent event) {
		if (!modals.consumeRelease(event)) super.processKeyEvent(event);
	}

	@Override public void onMouseDown(ButtonType button) {
		if (!modals.mouseDown(button)) super.onMouseDown(button);
	}

	@Override public void onMouseUp(ButtonType button) {
		if (!modals.mouseUp(button)) super.onMouseUp(button);
	}

	@Override public void onScroll(int amount, boolean horizontal, boolean control) {
		if (!modals.scroll(amount, horizontal)) super.onScroll(amount, horizontal, control);
	}

	@Override
	public void onMouseDrag(ButtonType button) {
	}

	@Override
	public void keyReleased(KeyEvent e) {
		// F11 belongs to the window (its fullscreen-key option); the panel's own toggle would
		// rebuild the frame behind the window's back.
		if (e.getKeyCode() == KeyEvent.VK_F11) {
			return;
		}
		super.keyReleased(e);
	}

	@Override
	public void keyPressed(KeyEvent e) {
		super.keyPressed(e);
		// WASD nudges the background camera only when no control or canvas has the keyboard.
		if (Display.getFocused() == null && !getPointerLock().isLocked()) {
			switch (e.getKeyCode()) {
			case KeyEvent.VK_W -> cameras.get(0).target.y -= 10;
			case KeyEvent.VK_S -> cameras.get(0).target.y += 10;
			case KeyEvent.VK_A -> cameras.get(0).target.x -= 10;
			case KeyEvent.VK_D -> cameras.get(0).target.x += 10;
			default -> {
			}
			}
		}
		if (!e.isControlDown()) {
			return;
		}
		if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
			System.exit(0);
		}
		if (e.getKeyCode() == KeyEvent.VK_MINUS && zoomLevel > .25) {
			zoomLevel -= .25f;
		}
		if ((e.getKeyCode() == KeyEvent.VK_PLUS || e.getKeyCode() == KeyEvent.VK_EQUALS) && zoomLevel < 1) {
			zoomLevel += .25f;
		}
	}
}
