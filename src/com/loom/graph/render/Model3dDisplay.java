package com.loom.graph.render;

import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.loom.GLContextManager;
import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * GPU rendering and context cleanup stay on one worker; Swing only draws
 * completed images.
 */
public final class Model3dDisplay extends Display implements ValuableDisplay, GraphicsPanel.ZoomTarget {
	private static final long serialVersionUID = 1L;
	private Model3d model;
	private final Model3dRenderer.Settings initial;
	private final ExecutorService worker;
	private final MouseAdapter mouse;
	private volatile BufferedImage frame;
	private volatile String error = "", backend = "";
	private volatile boolean closed;
	private Model3dGpuRenderer renderer; // Worker thread only.
	private double x, y, z, zoom, panX, panY;
	private boolean dirty, renderQueued, dragging, panning, resetRenderer;
	private Object pendingValue;
	private long valueRevision;
	private float mouseX, mouseY;

	public Model3dDisplay(GraphicsPanel panel, Model3d model, Model3dRenderer.Settings settings) {
		super(panel, panel.getCamera(1), new Box(0, 0, settings.width(), settings.height()));
		this.model = model;
		initial = settings;
		frame = createPlaceholder(settings);
		x = settings.rotationX();
		y = settings.rotationY();
		z = settings.rotationZ();
		zoom = settings.zoom();
		movable = false;
		worker = Executors.newSingleThreadExecutor(r -> {
			Thread thread = new Thread(r, "Ui3dModel-OpenGL");
			thread.setDaemon(true);
			return thread;
		});
		mouse = new MouseAdapter() {
			@Override
			public void mousePressed(MouseEvent e) {
				synchronized (Model3dDisplay.this) {
					if (e.getButton() != MouseEvent.BUTTON1)
						return;
					dragging = false;
					if (!isHovered())
						return;
					Vector2D point = getCamera().screenToWorld(new Vector2D(e.getX(), e.getY()));
					dragging = blocksCameraPanAt(point);
					if (!dragging)
						return;
					panning = e.isShiftDown();
					if (e.getClickCount() == 2) {
						panX = panY = 0;
						x = initial.rotationX();
						y = initial.rotationY();
						zoom = initial.zoom();
						requestRender();
					}
					mouseX = point.x;
					mouseY = point.y;
				}
			}

			@Override
			public void mouseReleased(MouseEvent e) {
				if (e.getButton() == MouseEvent.BUTTON1)
					onMouseUp(null, ButtonType.LEFT);
			}

			@Override
			public void mouseDragged(MouseEvent e) {
				synchronized (Model3dDisplay.this) {
					if (!dragging)
						return;
					if (closed || !isEnabled() || !isEffectivelyVisible()
							|| (e.getModifiersEx() & MouseEvent.BUTTON1_DOWN_MASK) == 0) {
						dragging = false;
						return;
					}
					Vector2D point = getCamera().screenToWorld(new Vector2D(e.getX(), e.getY()));
					double dx = point.x - mouseX, dy = point.y - mouseY;
					mouseX = point.x;
					mouseY = point.y;
					if (panning) {
						// Screen-space offset in clip coordinates, independent of focal length.
						panX += 2 * dx / bounds.size.x;
						panY -= 2 * dy / bounds.size.y;
					} else {
						double speed = Math.PI / Math.min(bounds.size.x, bounds.size.y);
						y += dx * Math.copySign(speed, Math.cos(Model3dCamera.ELEVATION + x));
						if (dy != 0)
							x = Model3dCamera.dragPitch(x, dy * speed);
					}
					requestRender();
				}
			}
		};
		panel.addMouseListener(mouse);
		panel.addMouseMotionListener(mouse);
		requestRender();
	}

	private synchronized void requestRender() {
		if (closed || !error.isEmpty())
			return;
		dirty = true;
		if (!renderQueued) {
			renderQueued = true;
			worker.execute(this::render);
		}
	}

	private void render() {
		// Coalesce input received during a frame. No unbounded event queue and no
		// polling or fixed frame delay when the user is dragging/scrolling.
		while (true) {
			Model3dRenderer.Settings settings;
			Model3d renderModel;
			Object valueToLoad;
			long renderRevision;
			double offsetX, offsetY;
			boolean recreateRenderer;
			synchronized (this) {
				if (!dirty || closed) {
					renderQueued = false;
					return;
				}
				dirty = false;
				renderModel = model;
				valueToLoad = pendingValue;
				pendingValue = null;
				renderRevision = valueRevision;
				offsetX = panX;
				offsetY = panY;
				recreateRenderer = resetRenderer;
				resetRenderer = false;
				settings = new Model3dRenderer.Settings(initial.width(), initial.height(), x, y, z, zoom,
						initial.lighting(), initial.textures(), initial.shadows(), initial.ground(), initial.culling(),
						initial.ambient(), initial.intensity(), initial.light(), initial.background());
			}
			try {
				if (recreateRenderer)
					releaseRenderer();
				if (valueToLoad != null) {
					try {
						renderModel = loadModel(valueToLoad);
					} catch (IOException | IllegalArgumentException e) {
						synchronized (this) {
							if (closed || renderRevision != valueRevision)
								continue;
							model = null;
							error = "Model loading failed: " + e.getMessage();
							renderQueued = false;
							graphicsPanel.repaint();
						}
						return;
					}
					synchronized (this) {
						if (closed || renderRevision != valueRevision)
							continue;
						model = renderModel;
					}
				}
				if (renderModel == null) {
					graphicsPanel.repaint();
					continue;
				}
				if (renderer == null)
					renderer = new Model3dGpuRenderer(renderModel);
				BufferedImage next = renderer.render(settings, offsetX, offsetY);
				synchronized (this) {
					if (!closed && renderRevision == valueRevision) {
						frame = next;
						backend = renderer.backend();
						graphicsPanel.repaint();
					}
				}
			} catch (RuntimeException | LinkageError e) {
				releaseRenderer();
				synchronized (this) {
					if (closed || renderRevision != valueRevision)
						continue;
					error = "GPU rendering failed: " + e.getMessage();
					renderQueued = false;
				}
				return;
			}
		}
	}

	public synchronized double[] getRotation() {
		return new double[] { x, y, z };
	}

	/** Returns the model currently owned by this display, or {@code null}. */
	@Override
	public synchronized Object getValue() {
		return model;
	}

	/**
	 * Replaces the displayed model from a {@link Model3d}, {@link File},
	 * {@link Path}, or string file path. File loading occurs on the OpenGL worker.
	 * A null or blank path clears the model while preserving the configured size.
	 */
	@Override
	public synchronized void setValue(Object value) {
		if (closed)
			return;
		if (value instanceof String path && path.isBlank())
			value = null;
		if (value != null && !(value instanceof Model3d) && !(value instanceof File) && !(value instanceof Path)
				&& !(value instanceof String))
			throw new IllegalArgumentException("Model3dDisplay value must be a Model3d, File, Path, string path, or null");
		valueRevision++;
		backend = "";
		dragging = false;
		error = "";
		pendingValue = value instanceof Model3d || value == null ? null : value;
		model = value instanceof Model3d ? (Model3d) value : null;
		resetRenderer = true;
		panX = panY = 0;
		frame = createPlaceholder(initial);
		graphicsPanel.repaint();
		requestRender();
	}

	static Model3d loadModel(Object value) throws IOException {
		Path path;
		if (value instanceof File file)
			path = file.toPath();
		else if (value instanceof Path suppliedPath)
			path = suppliedPath;
		else
			path = Path.of((String) value);
		path = path.toAbsolutePath().normalize();
		String name = path.getFileName() == null ? "" : path.getFileName().toString();
		int dot = name.lastIndexOf('.');
		if (dot < 0)
			throw new IllegalArgumentException("Model path must end in .obj, .glb, or .stl: " + path);
		String format = name.substring(dot + 1).toLowerCase(Locale.ROOT);
		if (!format.equals("obj") && !format.equals("glb") && !format.equals("stl"))
			throw new IllegalArgumentException("Unsupported model file extension: ." + format);
		return Model3dLoader.load(Files.readAllBytes(path), format, path.getParent());
	}

	private static BufferedImage createPlaceholder(Model3dRenderer.Settings settings) {
		BufferedImage placeholder = new BufferedImage(settings.width(), settings.height(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D graphics = placeholder.createGraphics();
		try {
			graphics.setColor(new java.awt.Color(settings.background(), true));
			graphics.fillRect(0, 0, settings.width(), settings.height());
		} finally {
			graphics.dispose();
		}
		return placeholder;
	}

	public String getError() {
		return error;
	}

	public String getBackend() {
		return backend;
	}

	public boolean isReady() {
		return !closed && !backend.isEmpty() && error.isEmpty();
	}

	private void releaseRenderer() {
		try {
			if (renderer != null)
				renderer.close();
		} finally {
			renderer = null;
			GLContextManager.cleanupThread();
		}
	}

	@Override
	public void draw(Graphics2D g) {
		BufferedImage current = frame;
		if (current != null)
			g.drawImage(current, 0, 0, Math.round(bounds.size.x), Math.round(bounds.size.y), null);
	}

	@Override
	public void think(Float delta) {
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
	}

	@Override
	public synchronized void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT)
			dragging = false;
	}

	@Override
	public boolean blocksCameraPanAt(Vector2D point) {
		return !closed && isEnabled() && isEffectivelyVisible() && containsInteractivePoint(point);
	}

	@Override
	public boolean blocksCameraZoomAt(Vector2D point) {
		return blocksCameraPanAt(point);
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (isHovered() && blocksCameraZoomAt(mouse))
			zoomBy(amount * .1);
	}

	@Override
	public synchronized void zoomBy(double delta) {
		if (closed || !Double.isFinite(delta))
			return;
		double next = Math.clamp(zoom * Math.exp(delta), .1, 10);
		if (next != zoom) {
			zoom = next;
			requestRender();
		}
	}

	public synchronized double getZoom() {
		return zoom;
	}

	@Override
	public synchronized void destroy() {
		if (closed)
			return;
		closed = true;
		super.destroy();
		// Queue behind any in-flight frame; don't destroy a GL context from Swing.
		worker.execute(this::releaseRenderer);
		worker.shutdown();
		graphicsPanel.removeMouseListener(mouse);
		graphicsPanel.removeMouseMotionListener(mouse);
		frame = null;
	}
}
