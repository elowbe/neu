package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.main.Window;
import com.jinteractive.math.Vector2D;
import com.jinteractive.math.Vector3D;

public class DisplayWindow extends GraphicsPanel {
	private static final long serialVersionUID = 1L;
	String title;
	private Display display;
	public float zoom = 1;
	public Vector2D padding = new Vector2D();
	public boolean autosize = false;

	public DisplayWindow(String title, int fps) {
		super(fps);
		this.title = title;
		cameras.get(0).maxZoom = cameras.get(0).minZoom = cameras.get(0).zoomTarget = cameras.get(0).zoom = 1f;
		Settings.setFontToCourierNew();
	}

	public void show(Display display, int screen) {
		show(display, screen, "");
	}

	public void show(Display display, int screen, String iconPath) {
		show(display, screen, iconPath, new Vector2D(100, 200));
	}

	public void show(Display display, int screen, Vector2D padding) {
		show(display, screen, null, padding);
	}

	public void show(Display display, int screen, String iconPath, Vector2D padding) {
		this.setDisplay(display);
		this.padding = padding;
		if (display.graphicsPanel != this && display.graphicsPanel != null) {
			display.graphicsPanel.getDisplays().remove(display);
		}
		display.setCamera(cameras.get(0));
		if (!getDisplays().contains(display)) {
			addDisplay(display);
		}
		cameras.get(0).teleport(display.bounds.getCenter());

		Window w = new Window(iconPath, title, (int) (display.bounds.size.x + padding.x),
				(int) Math.min(
						GraphicsPanel.getScreenDevices()[screen % GraphicsPanel.getScreenDevices().length]
								.getDefaultConfiguration().getBounds().getHeight() * .9f,
						(int) (display.bounds.size.y + padding.y)),
				this);
		w.resizable = false;
		w.undecorated = false;
		w.setFullscreen(false, true);
		w.showOnScreen(screen);

		window = w;
		new Thread(new Runnable() {
			@Override
			public void run() {
				gameloop(true);
			}
		}).start();
		;

	}
	public	Callback onClose;
	@Override
	public void onWindowClose() {
		if(onClose != null) {
			onClose.action();
		}
		super.onWindowClose();
	}
	public void init() {
		Settings.init();
		cameras.get(0).setScrollNotZoom(true);
		cameras.get(0).edgePanSpeed = 0f;

		cameras.add(new Camera(this));
		setBackground(new Color(0, 0, 0, 255));

	}

	public void drawGui(Graphics2D g2d) {
		g2d.setColor(Color.white);
		g2d.setFont(Settings.getFont());

	}

	public void draw(Graphics2D g2d) {
		g2d.setFont(Settings.getFont());

	}

	public void update(float delta) {
		cameras.get(0).damp = 1f;
		cameras.get(0).canZoom = false;
		cameras.get(0).canPan = false;
		cameras.get(0).zoom = cameras.get(0).zoomTarget = zoom;
		if (getDisplay() != null) {

			int width = (int) ((getDisplay().bounds.size.x + padding.x));
			int height = (int) ((getDisplay().bounds.size.y + padding.y));

			if (autosize && window != null
					&& (window.frame.getWidth() != width || window.frame.getHeight() != height)) {
				window.frame.setSize((int) (width * cameras.get(0).zoom), (int) (height * cameras.get(0).zoom));
				
			}
			cameras.get(0).target.x = cameras.get(0).x = getDisplay().bounds.getCenter().x;
			clamp();
		}
		// System.out.println(cameras.get(0));
	}

	public void clamp() {
		cameras.get(0).target.y = Math.min(getDisplay().bounds.getHeight() - getHeight() / 2+5,
				Math.max(getHeight() / 2+10, cameras.get(0).target.y));
	}

	public float getRandVel(float d) {
		return (float) (getNeg() * Math.random() * d);
	}

	public int getNeg() {
		return Math.random() > .5f ? -1 : 1;
	}

	@Override
	public void onMouseDrag(ButtonType button) {
	}

	public Display getDisplay() {
		return display;
	}

	public void setDisplay(Display display) {
		this.display = display;
		if (!getDisplays().contains(display)) {
			addDisplay(display);
		}
	}

	@Override
	public void onScroll(int amount, boolean hor, boolean ctrl) {
		super.onScroll( amount,  hor,  ctrl);
		cameras.get(0).target.y -= amount * 64;
		clamp();
	}

}
