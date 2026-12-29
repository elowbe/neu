package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.Area;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;

import com.jinteractive.gui.borders.Border;
import com.jinteractive.gui.borders.TitledBorder;
import com.jinteractive.gui.borders.WindowBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Console;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public abstract class Display implements Serializable {
	private static final long serialVersionUID = 1L;
	public static boolean anyCanMove = true;
	private static int idCount = 0;
	private static volatile Display focused;
	private static Display lastFocused, hovered;
	private volatile boolean keepDisplayAwake;
	public Box bounds;
	public GraphicsPanel graphicsPanel;
	private Display tether;
	public Vector2D tetherOffset;
	private Border border = null;
	private Vector2D mouseDiff;
	public boolean moving;
	private boolean mouseHold;
	private float moveTimer;
	public OptionsDisplay shortcuts;
	public boolean enabled = true;
	public boolean sleeping;
	public String tooltip = "";
	public Font font = Fonts.FONT_ITALIC;
	// settings
	public int topPadding, leftPadding;
	public boolean movable = true;
	public boolean visible = true;
	public boolean focusable = true;
	public boolean destroyed = false;
	public boolean boxSelectable = false;
	public boolean drawSelectionBox;
	public boolean hoverable = true;
	final static BasicStroke selectionStroke = new BasicStroke(8);
	public float transparency = 1f;
	public Cursor hoverCursor;
	public Cursor disabledCursor;
	private ArrayList<String> tags = new ArrayList<String>();
	public int elevation;

	public ArrayList<String> getTags() {
		if (getTether() != null) {
			return getTether().getTags();
		}
		return tags;
	}

	public boolean isEnabled() {
		return sleeping == false && (getTether() != null ? (enabled && getTether().isEnabled()) : enabled);
	}

	public boolean isFocused() {

		return focusable && getFocused() == this;
	}

	/** Prevent idle display sleep while this display or one of its children has focus. */
	public void setKeepDisplayAwake(boolean keepDisplayAwake) {
		this.keepDisplayAwake = keepDisplayAwake;
	}

	public boolean isKeepDisplayAwake() {
		return keepDisplayAwake;
	}

	/** The panel separately checks that its OS window is in the foreground. */
	public final boolean requestsDisplayAwake() {
		return keepDisplayAwake && !sleeping && isEffectivelyVisible() && hasDisplayFocus();
	}

	protected boolean hasDisplayFocus() {
		Display current = getFocused();
		for (int depth = 0; current != null && depth < 128; depth++, current = current.getTether()) {
			if (current == this) {
				return true;
			}
		}
		return false;
	}

	public void setEnabled(boolean enabled) {

		this.enabled = enabled;

	}

	public boolean isDestroyed() {
		return destroyed;
	}

	public void setDestroyed(boolean destroyed) {
		this.destroyed = destroyed;
	}

	public boolean clipBounds = false;
	private boolean renderFrame = true;
	private Camera camera;
	public int id = 0;

	public Display() {
		this.id = idCount;
		idCount++;
	}

	public Display(GraphicsPanel panel, Camera camera, Box bounds) {
		this(panel, camera, bounds, true);
	}

	/** A subclass constructed on a graph worker may need to finish initialization before addDisplay. */
	protected Display(GraphicsPanel panel, Camera camera, Box bounds, boolean register) {
		this();
		this.bounds = bounds;
		resizeDisplayImage();
		this.graphicsPanel = panel;
		setCamera(camera);
		if (register)
			panel.addDisplay(this);
	}

	public void resizeDisplayImage() {

		renderFrame = true;
	}

	public boolean snap = false;
	public static float SNAP_PRECISSION = 100;
	public boolean scrollLock = false;

	public float roundTo(float number, float base) {
		return (float) (base * (Math.ceil(number / base)));
	}

	public static Display getFocused() {
		Display current = focused;
		if (current != null && !current.isEffectivelyVisible()) {
			setFocused(null);
		}
		return focused;
	}

	public static void setFocused(Display focusTarget) {
		try {
			if (focusTarget != null && !focusTarget.isEffectivelyVisible()) {
				return;
			}
			if (focusTarget == null || focusTarget != Display.focused && focusTarget.focusable) {
				// Hand focus over before blurring: an onBlur that asks isFocused() would
				// otherwise re-enter getFocused() -> setFocused(null) forever when the
				// focused display has just been destroyed.
				Display previous = Display.focused;
				setLastFocused(previous);
				Display.focused = focusTarget;
				if (previous != null) {
					previous.onBlur();
				}
				if (focusTarget != null) {
					focusTarget.onFocus();
				}
			}
		} catch (Exception e) {
		}
	}

	public static Display getLastFocused() {
		return lastFocused;
	}

	public static void setLastFocused(Display lastFocused) {
		Display.lastFocused = lastFocused;
	}

	public void drawSelectionBox(Graphics2D g2d) {
		g2d.setColor(Colors.red);
		g2d.setStroke(selectionStroke);
		Vector2D padding = new Vector2D(30, 30);
		Vector2D size = getBounds().size.add(padding);
		g2d.drawRoundRect((int) (-(size.x - bounds.size.x) / 2), (int) (-(size.y - bounds.size.y) / 2),
				(int) (size.x), (int) (size.y), Border.CORNER_RADIUS * 3, Border.CORNER_RADIUS * 3);
	}

	public boolean onScreen() {
//		return true;
		if (waitFrames > 0 || !initialDraw) {
			return true;
		}
		// Same culling test as before, done in scalars. The vector form allocated
		// four Vector2D objects per display per frame.
		float viewWidth = graphicsPanel.getWidth() / camera.zoom;
		float viewHeight = graphicsPanel.getHeight() / camera.zoom;
		float checkX = bounds.position.x - camera.x + viewWidth / 2;
		float checkY = bounds.position.y - camera.y + viewHeight / 2;

		return (checkX + bounds.size.x) > 0 && (checkY + bounds.size.y) > 0 && checkX < viewWidth
				&& checkY < viewHeight;
	}

	public void takeFocus() {
		setFocused(this);
		bringToFront();
		
	}
	
	public void bringToFront() {
		if(tether != null) {
			tether.bringToFront();
		}
		graphicsPanel.bringToFront(this);
	}

	private Vector2D scrollVector = new Vector2D();
	protected boolean initialDraw;
	public boolean hidden = false; // visibility for nested displays
	public Rectangle.Double clip = null;

	/**
	 * Clips a child to {@code area} intersected with this display's own clip, so nested containers stay inside
	 * every ancestor's visible region. Reuses the child's rectangle unless it is shared with this display.
	 */
	protected void clipChild(Display child, Box area) {
		Rectangle.Double out = child.clip != null && child.clip != clip ? child.clip : new Rectangle.Double();
		area.getRectangle(out);
		if (clip != null) {
			// An empty intersection leaves a negative size, which clips the child away entirely.
			Rectangle.Double.intersect(out, clip, out);
		}
		child.clip = out;
	}
	public float tooltipTime = .55f;

public int waitFrames = 0;

	// Shared no-op drawing surface used while a display is waiting out frames.
	private static final ThreadLocal<Graphics2D> SCRATCH_GRAPHICS = ThreadLocal.withInitial(() -> {
		BufferedImage img = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
		return img.createGraphics();
	});

	private static Graphics2D getScratchGraphics() {
		Graphics2D scratch = SCRATCH_GRAPHICS.get();
		// Reset so the transform/clip mutations each caller applies don't accumulate
		// across the frames this surface is reused for.
		scratch.setTransform(new java.awt.geom.AffineTransform());
		scratch.setClip(null);
		return scratch;
	}

	public Area getClipArea() {

		// Cheap pre-pass: most displays have no clip at all, and getClipArea is
		// consulted from the static hover lookup many times per tick. Bail out
		// before allocating any Area in that case.
		if (clip == null) {
			boolean anyClip = false;
			for (Display check = tether; check != null; check = check.tether) {
				if (check.clipBounds) {
					anyClip = true;
					break;
				}
			}
			if (!anyClip) {
				return null;
			}
		}

		// Create an Area object
		Area clipArea = null;
		if (clip != null) {
			clipArea = new Area(clip);
		}

		Display check = this;
		while (check.tether != null) {
			Display tethered = check.tether;
			if (tethered.clipBounds) {
				if (clipArea == null) {
					clipArea = new Area(tethered.getBounds().getRectangle());
				} else {
					clipArea.intersect(new Area(tethered.getBounds().getRectangle()));
				}
			}
			check = tethered;
		}

		return clipArea;

	}

	public void paint(Graphics2D g2d) {
		if (getTether() != null) {
			waitFrames = getTether().waitFrames;
		}
		if (waitFrames > 0) {
			waitFrames--;

			// Redirect drawing into a shared 1x1 scratch surface instead of
			// allocating an image plus a Graphics context on every frame.
			g2d = getScratchGraphics();
		}
		if (sleeping)
			return;
		// transparency = (float) (Math.min(1f, Math.max(transparency, 0)));
		// AlphaComposite alcom = AlphaComposite.getInstance(AlphaComposite.SRC_OVER,
		// transparency);
		// Composite old = g2d.getComposite();
		// g2d.setComposite(alcom);
		SNAP_PRECISSION = 12;
		updateTetherPosition();
		boolean effectivelyVisible = isEffectivelyVisible();
		if (effectivelyVisible) {
			if (isMouseHold() && movable && anyCanMove && canMove) {
				camera.canPan = false;
				moveTimer += .01f;
				if (moveTimer > 0f) {
					if (moving == false) {
						moving = true;
						mouseDiff = camera.getWorldMouse().sub(bounds.position);
					}
					bounds.position = camera.getWorldMouse().sub(mouseDiff);
					if (snap && tether == null) {
						bounds.position.x = roundTo(bounds.position.x, (float) (Camera.GRIDSIZE) / SNAP_PRECISSION);
						bounds.position.y = roundTo(bounds.position.y, (float) (Camera.GRIDSIZE) / SNAP_PRECISSION);
					}
				} else {
					moving = false;
				}
			} else {
				moveTimer = 0;
				moving = false;
			}
		}

		if (effectivelyVisible && (onScreen() || initialDraw == false || waitFrames > 0)) {
			if (clipBounds && clip == null) {
				if (getBorder() == null) {
					g2d.clip(bounds.getRectangle());
				} else {
					g2d.clip(getBorder().getBounds().getRectangle());
				}
			}

			// Create an Area object
			Area clipArea = null;
			if (clip != null) {
				clipArea = new Area(clip);
			}

			Display check = this;
			while (check.tether != null) {
				Display tethered = check.tether;
				if (tethered.clipBounds) {
					g2d.clip(tethered.getBounds().getRectangle());
				}
				check = tethered;
			}

//			if(tether != null && tether.clip != null) {
//				g2d.setClip(tether.clip);
//			}
//			if (clip != null) {
//				g2d.setClip(clip);
//			}
//			if(tether != null && tether.tether != null && tether.tether.clip != null) {
//				g2d.setClip(tether.tether.clip);
//			}

			if (clipArea != null) {
				g2d.clip(clipArea);
			}

			if (border != null) {
				border.draw(g2d);
			}

			g2d.translate(bounds.position.getX(), bounds.position.getY());

			draw(g2d);
			if (drawSelectionBox) {
				drawSelectionBox(g2d);
			}
//			if (isHovered()) {
//				g2d.setColor(Color.red);
//				g2d.drawRect(0,0,bounds.getWidth(), bounds.getHeight());
//			}
			g2d.setClip(null);
			// draw tooltip

			g2d.translate(-bounds.position.getX(), -bounds.position.getY());

			// Splitting the tooltip and measuring every line used to happen for every
			// display on every frame, even though the result is only ever used while a
			// tooltip is actually on screen. Both are now paid for only when drawing.
			if (tooltipTimer > tooltipTime && tooltip.length() > 0) {
				String[] tooltipLines = getTooltipLines();
				java.awt.FontMetrics metrics = g2d.getFontMetrics();

				int width = 0;
				for (int i = 0; i < tooltipLines.length; i++) {
					int lineWidth = metrics.stringWidth(tooltipLines[i]);
					if (lineWidth > width) {
						width = lineWidth;
					}
				}

				Vector2D mouse = camera.getWorldMouse();
				int height = metrics.getHeight();
				int descent = metrics.getDescent();

				for (int i = 0; i < tooltipLines.length; i++) {
					String line = tooltipLines[i];

					g2d.setColor(Color.black);
					g2d.fillRect((int) mouse.x + 15, (int) (mouse.y + i * height), width + 5, height + 1);
					g2d.setColor(Color.white);
					g2d.drawString(line, (int) mouse.x + 20, (int) mouse.y + height - descent + i * height);
				}
			}

		}
		initialDraw = true;
		/// g2d.setComposite(old);
	}

	private transient String tooltipLinesSource;
	private transient String[] tooltipLinesCache;

	/** Tooltip text split into lines, recomputed only when the text changes. */
	protected String[] getTooltipLines() {
		if (tooltipLinesCache == null || tooltipLinesSource != tooltip) {
			tooltipLinesSource = tooltip;
			tooltipLinesCache = tooltip.split("\n");
		}
		return tooltipLinesCache;
	}

	public float tooltipTimer;
	protected int aboveTimer = 10;
	public boolean canMove = true;
	public boolean scrollable;
	public int scroll;
	public Vector2D tetherNudge; // use to nudge within rows and columns

	public void updateTetherPosition() {
		if (getTether() != null) {

			if (getTether().getTether() != this) {
				getTether().updateTetherPosition();
			}
			if (Math.random() < .9 && aboveTimer > 0) {
				aboveTimer--;
				graphicsPanel.addDisplay(getTether());
				graphicsPanel.putAbove(this, getTether());
			}
			transparency = getTether().transparency;
			// Accumulate in scalars and allocate the position once, instead of
			// producing a throwaway Vector2D per operation every frame.
			float posX = getTether().bounds.position.x + tetherOffset.x;
			float posY = getTether().bounds.position.y + tetherOffset.y;
			if (tetherNudge != null) {
				posX += tetherNudge.x;
				posY += tetherNudge.y;
			}
			boolean applyScroll = getScrollVector() != null && !scrollLock;
			Vector2D tetherScroll = applyScroll ? getTether().getScrollVector() : null;
			if (tetherScroll != null) {
				posX += tetherScroll.x;
				posY += tetherScroll.y;
			}
			bounds.position = new Vector2D(posX, posY);
			if (applyScroll) {
				if (getBorder() != null) {
					// bounds.position = bounds.position.sub(new Vector2D(getBorder().left,
					// getBorder().right));

				}
			}
			if (getBorder() != null && getBorder().isEnabled()
					&& (getBorder() instanceof TitledBorder && ((TitledBorder) getBorder()).getTitle().length() > 0)) {
				bounds.position.y += MonoDisplay.getFullCellHeight() + 7;
			}
			sleeping = getTether().sleeping;
			setCamera(getTether().getCamera());
			if (getTether().destroyed) {
				destroy();
			}
		}
	}

	public void tick(float delta) {
		if (getTether() != null) {
			sleeping = getTether().sleeping;
			graphicsPanel.putAbove(this, getTether());
		}
		if (sleeping)
			return;
		if (shortcuts != null) {
//			shortcuts.setCamera(getCamera());
			// graphicsPanel.addUIDisplay(shortcuts);
		}
		Vector2D mouse = camera.getWorldMouse();
		boolean inBounds = containsInteractivePoint(mouse)
				|| (getBorder() != null && getBorder().getBounds().contains(mouse));
		if (getBorder() instanceof WindowBorder) {
			boolean hoverClose = ((WindowBorder) getTitleBorder()).closeHover;
			inBounds |= hoverClose;
		}
		think(delta);

		if (isEffectivelyVisible()) {

			if (inBounds && hoverable) {
				Display hov = getHovered();
				if ((hov == null || (getCameraIndex() > hov.getCameraIndex()) || hov.visible == false
						|| hov.hidden == true
						|| (getCameraIndex() == hov.getCameraIndex() && getIndex() > hov.getIndex()))
						&& (clip == null || clip.contains(getCamera().getWorldMouse()))) {
					setHovered(this);
				}
			}
		}
		if (inBounds == false || !isEffectivelyVisible()) {
			if (getHovered() == this) {
				setHovered(null);
			}
		}
		if (isHovered()) {
			tooltipTimer += delta;
		} else {
			tooltipTimer = 0;
		}
		if (getBorder() != null) {
			getBorder().tick(delta);
		}
	}

	public int getIndex() {
		// Backed by the panel's index table; a linear scan here ran once per display
		// per tick from the hover comparison below.
		return graphicsPanel.indexOfDisplay(this);
	}

	public boolean isHovered() {
		return getHovered() == this;
	}

	public void tether(Display parent) {
		this.setTether(parent);
		this.tetherOffset = parent.bounds.position.sub(this.bounds.position);
		setCamera(parent.getCamera());
	}

	public void startMove() {
		Vector2D mousePosition = camera.getWorldMouse();

		if (bounds.contains(mousePosition)) {

		} else {
			// reset timer if m
			moveTimer = 0;
		}
	}

	public void mouseDown(Vector2D mouse, ButtonType button) {

		if (!isEnabled())
			return;
		if (isEffectivelyVisible()) {
			if (getBorder() != null) {
				getBorder().onMouseDown(button);
			}
			if (button == ButtonType.LEFT && (mouseHold
					|| (getBorder() != null && getBorder().getBounds().contains(getCamera().getWorldMouse())))) {
				setMouseHold(true);
			}

			if (this instanceof Column
					&& getBounds().contains(getCamera().getWorldMouse())) {
				Column c = (Column) this;
				for (int i = 0; i < c.children.size(); i++) {
					Display child = c.children.get(i);
					if (child.isHovered()) {
						graphicsPanel.bringToFront(this);
					}
				}

			}

			if (isHovered()) {

				switch (button) {
				case LEFT:
					// focusOnMouse(mouse);

					focusOnMouse(mouse);

					break;
				case MIDDLE:

					break;
				case RIGHT:
					focusOnMouse(mouse);
					break;
				}
			} else if (focused == this) {
				if (button != ButtonType.MIDDLE) {
					if (graphicsPanel.getOnScreenKeyboard() != null) {
						if (!graphicsPanel.getOnScreenKeyboard().bounds
								.contains(graphicsPanel.getOnScreenKeyboard().getCamera().getWorldMouse())
								&& button == ButtonType.LEFT) {
							setFocused(null);
						}
					} else {
						setFocused(null);
					}
				}
			}
			try {
				onMouseDown(mouse, button);
			} catch (Exception e) {
				e.printStackTrace();
			}
		}
	}

	public void mouseUp(Vector2D mouse, ButtonType button) {
		if (!isEnabled())
			return;
		switch (button) {
		case LEFT:
			setMouseHold(false);
			break;

		}

		if (isEffectivelyVisible()) {
			if (getBorder() != null) {
				getBorder().onMouseUp(button);
			}
			switch (button) {
			case LEFT:
				setMouseHold(false);
				break;
			case MIDDLE:

				break;
			}
			if (isHovered()) {

				switch (button) {
				case LEFT:
					break;
				case MIDDLE:

					break;
				case RIGHT:

					if (!moving) {
						rightClickMenuRequest();
					}
					break;
				}
			}
			try {
				onMouseUp(mouse, button);
			} catch (Exception e) {
				e.printStackTrace();
			}
		}

	}

	public void focusOnMouse(Vector2D mouse) {
		if (!isEnabled() || isHovered() == false)
			return;

		Display current = focused;
		if (focusable && (current == null || !current.isEnabled() || !current.isHovered()
				|| !current.isEffectivelyVisible()
				|| (canTakeFocus(current) && isHovered())) && enabled) {

			if (current == null || canTakeFocus(current)) {
				takeFocus();
			}
		}
	}

	private boolean canTakeFocus(Display other) {
		return ((other.graphicsPanel.window != null && other.graphicsPanel.window.frame.isVisible() == false)
				|| !other.isHovered() || getCameraIndex() > other.getCameraIndex())
				|| (getCameraIndex() == other.getCameraIndex() && getIndex() > other.getIndex()
						&& other.bounds.getRectangle().intersects(bounds.getRectangle()));
	}

	/**
	 * @param min minimum value
	 * @param v   value that's bout' be clamp
	 * @param max maximum value
	 * @return
	 */
	public int clamp(int min, int v, int max) {
		return Math.min(max, Math.max(v, min));
	}

	public int getCameraIndex() {
		return graphicsPanel.cameras.indexOf(getCamera());
	}

	public void scroll(Vector2D mouse, int amount) {
		if (isEffectivelyVisible() && enabled) {
			onScroll(mouse, amount);
		}
	}

	public abstract void draw(Graphics2D g2d);

	public abstract void think(Float delta);

	public abstract void onFocus();

	public void onBlur() {
	}

	public abstract void onMouseDown(Vector2D mouse, ButtonType button);

	public abstract void onMouseUp(Vector2D mouse, ButtonType button);

	public abstract void onScroll(Vector2D mouse, int amount);

	@Deprecated
	public void addBorder(Border b) {
		setBorder(b);
	}

	public void setBorder(Border b) {
		border = b;
	}

	@Deprecated
	public Border getBorder(String label) {
		return border;
	}

	public Border getBorder() {
		return getBorder("outline");
	}

	public TitledBorder getTitleBorder() {
		if (border instanceof TitledBorder == false)
			return null;
		return (TitledBorder) getBorder("outline");
	}

	@Deprecated
	public void removeBorder(String string) {
		removeBorder();
	}

	public void removeBorder() {
		border = null;
	}

	public void destroy() {
		if (shortcuts != null) {
			shortcuts.destroy();
		}

		if (getFocused() == this) {
			setFocused(null);
		}
		if (getLastFocused() == this) {
			setLastFocused(null);
		}

		if (isHovered()) {
			setHovered(null);
		}
		if (border != null) {
			border.destroy();
		}

		// graphicsPanel.getDisplays().remove(this);

		Console.log(2, this + " was destroyed");
		destroyed = true;
	}

	public void detach() {
		graphicsPanel.removeDisplay(this);
	}

	public void rightClickMenuRequest() {
		if (shortcuts != null) {
			Console.log(shortcuts);
			graphicsPanel.switchRightClickMenu(shortcuts);
		}
	}

	private void writeObject(ObjectOutputStream oos) throws IOException {
		oos.defaultWriteObject();

	}

	private void readObject(ObjectInputStream ois) throws ClassNotFoundException, IOException {
		ois.defaultReadObject();

	}

	public Camera getCamera() {
		return camera;
	}

	public void setCamera(Camera camera) {
		this.camera = camera;
	}

	public Display getTether() {
		return tether;
	}

	public void setTether(Display tether) {
		this.tether = tether;
	}

	public boolean isMouseHold() {

		return mouseHold;
	}

	public void setMouseHold(boolean mouseHold) {
		this.mouseHold = mouseHold;
	}

	public Box getBounds() {
		if (getBorder() != null) {
			return getBorder().getBounds();
		}
		return bounds;
	}

	/**
	 * Tests the display's complete interactive surface. Subclasses that draw a
	 * small interactive affordance just outside their body can include it here
	 * without inflating their layout bounds or registering another Display.
	 */
	protected boolean containsInteractivePoint(Vector2D point) {
		return point != null && bounds.contains(point);
	}

	/**
	 * Lets a display reserve the mouse wheel at a particular point without making
	 * its entire bounds globally scrollable. Camera checks this before applying a
	 * wheel gesture as zoom or a trackpad gesture as pan.
	 */
	public boolean blocksCameraZoomAt(Vector2D point) {
		return false;
	}

	/**
	 * Lets a display that takes raw mouse input (a game canvas, a drawing surface)
	 * own every gesture that starts over it: no camera pans, edge-pans or zooms
	 * from a press, drag, wheel or pinch that begins at this point. Displays drawn
	 * through a different camera than the one being moved already block it; this
	 * is for displays that share the camera.
	 */
	public boolean blocksCameraPanAt(Vector2D point) {
		return false;
	}

	/**
	 * True for a display that, while focused, takes every plain key (no Ctrl/Cmd)
	 * for itself, the way a game canvas does: the panel's other key listeners and
	 * key bindings do not see those keys. The display must be a
	 * {@link java.awt.event.KeyListener}.
	 */
	public boolean ownsKeyboard() {
		return false;
	}

	public static Display getHovered() {
		try {
			if (hovered != null && ((!hovered.isEffectivelyVisible())
					|| (hovered.graphicsPanel.window != null && hovered.graphicsPanel.window.frame.isVisible() == false)
					|| (hovered != null && hovered.getClipArea() != null
							&& hovered.getClipArea().contains(hovered.getCamera().getWorldMouse()) == false))) {
				hovered = null;
			}
			return hovered;
		} catch (Exception e) {
			return hovered;
		}
	}

	public static void setHovered(Display hovered) {
		Display.hovered = hovered;
	}

	public Vector2D getScrollVector() {
		return scrollVector;
	}

	public void setScrollVector(Vector2D scrollVector) {
		this.scrollVector = scrollVector;
	}

	public void setVisible(boolean b) {
		visible = b;
		hidden = !b;
	}

	/**
	 * Returns whether this display and every display it is tethered beneath are
	 * currently eligible for painting and interaction. The public {@link #visible}
	 * and {@link #hidden} flags remain independent; checking visibility never
	 * mutates either flag.
	 */
	public boolean isEffectivelyVisible() {
		Display current = this;
		int depth = 0;
		while (current != null && depth++ < 128) {
			if (!current.visible || current.hidden || current.destroyed) {
				return false;
			}
			current = current.tether;
		}
		return current == null;
	}
}
