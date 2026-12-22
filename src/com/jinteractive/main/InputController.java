package com.jinteractive.main;

import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;

import javax.swing.JComponent;

import com.jinteractive.gui.Settings;
import com.jinteractive.math.Vector2D;

public class InputController extends MouseAdapter implements MouseWheelListener {

	public float mousex, mousey, zoomDelta;
	public boolean leftMouseDown, rightMouseDown, middleMouseDown, leftMouseUp, rightMouseUp, middleMouseUp;
	public boolean lmd, rmd, mmd, bmd, fmd;
	public ArrayList<InputModule> inputModules = new ArrayList<InputModule>();
	private GraphicsPanel graphicsPanel;
	private Vector2D mouse = new Vector2D();
	private volatile boolean manualMouseMode = false;
	// Kept strongly reachable for as long as the panel is alive.
	private Object magnificationListener;

	public InputController(GraphicsPanel graphicsPanel) {
		this.graphicsPanel = graphicsPanel;
		installMacMagnificationListener();
	}

	private void installMacMagnificationListener() {
		if (!Settings.isMac()) {
			return;
		}
		try {
			Class<?> gestureListenerClass = Class.forName("com.apple.eawt.event.GestureListener");
			Class<?> magnificationListenerClass = Class.forName("com.apple.eawt.event.MagnificationListener");
			Class<?> magnificationEventClass = Class.forName("com.apple.eawt.event.MagnificationEvent");
			Class<?> gestureUtilitiesClass = Class.forName("com.apple.eawt.event.GestureUtilities");
			Method getMagnification = magnificationEventClass.getMethod("getMagnification");

			Object listener = Proxy.newProxyInstance(magnificationListenerClass.getClassLoader(),
					new Class<?>[] { magnificationListenerClass }, (proxy, method, args) -> {
						if (method.getDeclaringClass() == Object.class) {
							if ("equals".equals(method.getName())) {
								return proxy == args[0];
							}
							if ("hashCode".equals(method.getName())) {
								return System.identityHashCode(proxy);
							}
							return "JInteractive macOS magnification listener";
						}
						if ("magnify".equals(method.getName()) && args != null && args.length == 1) {
							dispatchMagnification(((Number) getMagnification.invoke(args[0])).doubleValue());
						}
						return null;
					});

			gestureUtilitiesClass.getMethod("addGestureListenerTo", JComponent.class, gestureListenerClass)
					.invoke(null, graphicsPanel, listener);
			magnificationListener = listener;
		} catch (ReflectiveOperationException | LinkageError | SecurityException unavailable) {
			// Java 9+ launchers must export java.desktop/com.apple.eawt.event to
			// ALL-UNNAMED. Without it, wheel input remains the safe fallback.
			magnificationListener = null;
		}
	}

	private void dispatchMagnification(double amount) {
		// Native gesture callbacks do not carry a MouseEvent. Keep the last
		// component-local position reported by AWT instead of rebuilding it from
		// global screen coordinates. On macOS, a native fullscreen space can apply
		// safe-area/letterbox transforms that are not reflected consistently by
		// global pointer APIs and Component#getLocationOnScreen.
		for (InputModule input : inputModules) {
			input.onMagnify(amount);
		}
	}

	boolean hasNativeMagnificationListener() {
		return magnificationListener != null;
	}

	public int roundTo(double number, int target) {
		return (int) (target * (Math.round(number / target)));
	}

	public Vector2D getMouseOnScreen() {
		if (!manualMouseMode && !isPointerLocked()) {
			Point local = graphicsPanel.getMousePosition();
			if (local != null) {
				mousex = local.x;
				mousey = local.y;
			}
		}
		mouse.x = mousex;
		mouse.y = mousey;
		return mouse;
	}

	public Vector2D getMouse() {

		return mouse.clone();

	}

	private void updateMousePosition(MouseEvent event) {
		if (manualMouseMode || event == null) {
			return;
		}
		if (isPointerLocked()) {
			// While captured the pointer reports relative movement; the position stays on
			// the capturing display so hover, clicks and the wheel keep going to it.
			PointerLock lock = graphicsPanel.getPointerLock();
			lock.onPointerEvent(event);
			Vector2D anchor = lock.anchor();
			if (anchor != null) {
				setLockedMousePosition(anchor.x, anchor.y);
			}
			return;
		}
		mousex = event.getX();
		mousey = event.getY();
		mouse.set(mousex, mousey);
	}

	private boolean isPointerLocked() {
		PointerLock lock = graphicsPanel == null ? null : graphicsPanel.getPointerLock();
		return lock != null && lock.isLocked();
	}

	/** Sets the reported mouse position while the pointer is captured (see {@link PointerLock}). */
	void setLockedMousePosition(float x, float y) {
		mousex = x;
		mousey = y;
		mouse.set(x, y);
	}

	/** True while a graph automation tool is driving the pointer. */
	public boolean isManualMouseMode() {
		return manualMouseMode;
	}

	public void setManualMouseMode(boolean manualMouseMode) {
		this.manualMouseMode = manualMouseMode;
	}

	public void setManualMousePosition(float x, float y) {
		this.mousex = x;
		this.mousey = y;
		this.mouse.set(x, y);
	}

	public void mouseWheelMoved(MouseWheelEvent e) {
		updateMousePosition(e);
		boolean controlButton = e.isControlDown();
		if (Settings.isMac()) {
			controlButton = e.isMetaDown();
		}
		for (InputModule input : inputModules) {
			input.onScroll(-e.getWheelRotation(), -e.getPreciseWheelRotation(), e.isShiftDown(), controlButton);
		}
	}

// TODO: fix this
	public void mouseDragged(MouseEvent e) {
		updateMousePosition(e);
		for (InputModule input : inputModules) {
			if (e.getButton() == MouseEvent.BUTTON1) {
				input.onMouseDrag(ButtonType.LEFT);
			}
			if (e.getButton() == MouseEvent.BUTTON2) {
				input.onMouseDrag(ButtonType.MIDDLE);
			}
			if (e.getButton() == MouseEvent.BUTTON3) {
				input.onMouseDrag(ButtonType.RIGHT);
			}
			if (e.getButton() == 4) {
				input.onMouseDrag(ButtonType.BACK);
			}
			if (e.getButton() == 5) {
				input.onMouseDrag(ButtonType.FORWARD);
			}
		}
	}

	public void mouseMoved(MouseEvent e) {
		updateMousePosition(e);
	}

	public void mouseClicked(MouseEvent e) {
		updateMousePosition(e);
	}

	public void mouseEntered(MouseEvent e) {
		updateMousePosition(e);

	}

	public void mouseExited(MouseEvent e) {
		updateMousePosition(e);
	}

	public void mousePressed(MouseEvent e) {
		// if (JoystickCursor.isPolling() == false) {
		updateMousePosition(e);
		// ButtonType predates macOS Command shortcuts and names this modifier CTRL.
		// Preserve that API while accepting the platform shortcut key (and physical
		// Control on macOS for traditional control-click users).
		boolean shortcutDown = e.isControlDown() || (Settings.isMac() && e.isMetaDown());
		if (e.getButton() == MouseEvent.BUTTON1) {
			lmd = true;
		}
		if (e.getButton() == MouseEvent.BUTTON2) {
			mmd = true;
		}
		if (e.getButton() == MouseEvent.BUTTON3) {
			rmd = true;
		}
		if (e.getButton() == 4) {
			bmd = true;
		}
		if (e.getButton() == 5) {
			fmd = true;
		}
		for (int i = 0; i < inputModules.size(); i++) {
			InputModule input = inputModules.get(i);
			if (input == null) {
				inputModules.remove(i);
				i--;
				continue;
			}
			if (e.getButton() == MouseEvent.BUTTON1) {
				if (shortcutDown) {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// CTRL + ALT + SHIFT + LEFT
							input.onMouseDown(ButtonType.ALT_SHIFT_CTRL_LEFT);

						} else {
							// CTRL + ALT + LEFT
							input.onMouseDown(ButtonType.ALT_CTRL_LEFT);
						}
					} else {
						if (e.isShiftDown()) {
							// CTRL + SHIFT + LEFT
							input.onMouseDown(ButtonType.SHIFT_CTRL_LEFT);
						} else {
							// CTRL + LEFT
							input.onMouseDown(ButtonType.CTRL_LEFT);
						}
					}
				} else {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// ALT + SHIFT + LEFT
							input.onMouseDown(ButtonType.ALT_SHIFT_LEFT);
						} else {
							// ALT+LEFT
							input.onMouseDown(ButtonType.ALT_LEFT);
						}
					} else {
						if (e.isShiftDown()) {
							// SHIFT+LEFT
							input.onMouseDown(ButtonType.SHIFT_LEFT);
						} else {
							// LEFT
							input.onMouseDown(ButtonType.LEFT);
						}
					}
				}

			}
			if (e.getButton() == MouseEvent.BUTTON2) {
				if (shortcutDown) {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// CTRL + ALT + SHIFT + MIDDLE
							input.onMouseDown(ButtonType.ALT_SHIFT_CTRL_MIDDLE);

						} else {
							// CTRL + ALT + MIDDLE
							input.onMouseDown(ButtonType.ALT_CTRL_MIDDLE);
						}
					} else {
						if (e.isShiftDown()) {
							// CTRL + SHIFT + MIDDLE
							input.onMouseDown(ButtonType.SHIFT_CTRL_MIDDLE);
						} else {
							// CTRL + MIDDLE
							input.onMouseDown(ButtonType.CTRL_MIDDLE);
						}
					}
				} else {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// ALT + SHIFT + MIDDLE
							input.onMouseDown(ButtonType.ALT_SHIFT_MIDDLE);
						} else {
							// ALT+MIDDLE
							input.onMouseDown(ButtonType.ALT_MIDDLE);
						}
					} else {
						if (e.isShiftDown()) {
							// SHIFT+MIDDLE
							input.onMouseDown(ButtonType.SHIFT_MIDDLE);
						} else {
							// MIDDLE

							input.onMouseDown(ButtonType.MIDDLE);
						}
					}
				}
			}
			if (e.getButton() == MouseEvent.BUTTON3) {
				if (shortcutDown) {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// CTRL + ALT + SHIFT + RIGHT
							input.onMouseDown(ButtonType.ALT_SHIFT_CTRL_RIGHT);

						} else {
							// CTRL + ALT + RIGHT
							input.onMouseDown(ButtonType.ALT_CTRL_RIGHT);
						}
					} else {
						if (e.isShiftDown()) {
							// CTRL + SHIFT + RIGHT
							input.onMouseDown(ButtonType.SHIFT_CTRL_RIGHT);
						} else {
							// CTRL + RIGHT
							input.onMouseDown(ButtonType.CTRL_RIGHT);
						}
					}
				} else {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// ALT + SHIFT + RIGHT
							input.onMouseDown(ButtonType.ALT_SHIFT_RIGHT);
						} else {
							// ALT+RIGHT
							input.onMouseDown(ButtonType.ALT_RIGHT);
						}
					} else {
						if (e.isShiftDown()) {
							// SHIFT+RIGHT
							input.onMouseDown(ButtonType.SHIFT_RIGHT);
						} else {
							// RIGHT
							input.onMouseDown(ButtonType.RIGHT);
						}
					}
				}
			}
			if (e.getButton() == 4) {
				if (shortcutDown) {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// CTRL + ALT + SHIFT + BACK
							input.onMouseDown(ButtonType.ALT_SHIFT_CTRL_BACK);

						} else {
							// CTRL + ALT + BACK
							input.onMouseDown(ButtonType.ALT_CTRL_BACK);
						}
					} else {
						if (e.isShiftDown()) {
							// CTRL + SHIFT + BACK
							input.onMouseDown(ButtonType.SHIFT_CTRL_BACK);
						} else {
							// CTRL + BACK
							input.onMouseDown(ButtonType.CTRL_BACK);
						}
					}
				} else {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// ALT + SHIFT + BACK
							input.onMouseDown(ButtonType.ALT_SHIFT_BACK);
						} else {
							// ALT+BACK
							input.onMouseDown(ButtonType.ALT_BACK);
						}
					} else {
						if (e.isShiftDown()) {
							// SHIFT+BACK
							input.onMouseDown(ButtonType.SHIFT_BACK);
						} else {
							// BACK
							input.onMouseDown(ButtonType.BACK);
						}
					}
				}
			}
			if (e.getButton() == 5) {
				if (shortcutDown) {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// CTRL + ALT + SHIFT + FORWARD
							input.onMouseDown(ButtonType.ALT_SHIFT_CTRL_FORWARD);

						} else {
							// CTRL + ALT + FORWARD
							input.onMouseDown(ButtonType.ALT_CTRL_FORWARD);
						}
					} else {
						if (e.isShiftDown()) {
							// CTRL + SHIFT + FORWARD
							input.onMouseDown(ButtonType.SHIFT_CTRL_FORWARD);
						} else {
							// CTRL + FORWARD
							input.onMouseDown(ButtonType.CTRL_FORWARD);
						}
					}
				} else {
					if (e.isAltDown()) {
						if (e.isShiftDown()) {
							// ALT + SHIFT + FORWARD
							input.onMouseDown(ButtonType.ALT_SHIFT_FORWARD);
						} else {
							// ALT+FORWARD
							input.onMouseDown(ButtonType.ALT_FORWARD);
						}
					} else {
						if (e.isShiftDown()) {
							// SHIFT+FORWARD
							input.onMouseDown(ButtonType.SHIFT_FORWARD);
						} else {
							// FORWARD
							input.onMouseDown(ButtonType.FORWARD);
						}
					}
				}
			}
		}
		// }
	}

	public void mouseReleased(MouseEvent e) {
		// if (JoystickCursor.isPolling() == false) {
		updateMousePosition(e);
		if (e.getButton() == MouseEvent.BUTTON1) {
			lmd = false;
		}
		if (e.getButton() == MouseEvent.BUTTON2) {
			mmd = false;
		}
		if (e.getButton() == MouseEvent.BUTTON3) {
			rmd = false;
		}
		if (e.getButton() == 4) {
			bmd = false;

		}
		if (e.getButton() == 5) {
			fmd = false;

		}
		for (int i = 0; i < inputModules.size(); i++) {
			InputModule input = inputModules.get(i);
			if (e.getButton() == MouseEvent.BUTTON1) {

			
				input.onMouseUp(ButtonType.LEFT);

			}
			if (e.getButton() == MouseEvent.BUTTON2) {

				

				input.onMouseUp(ButtonType.MIDDLE);

			}
			if (e.getButton() == MouseEvent.BUTTON3) {

				
				input.onMouseUp(ButtonType.RIGHT);

			}
			if (e.getButton() == 4) {

				

				input.onMouseUp(ButtonType.BACK);

			}
			if (e.getButton() == 5) {
				input.onMouseUp(ButtonType.FORWARD);

			}
		}
		// }
	}

	public void addModule(InputModule module) {
		inputModules.add(module);
	}

	public void removeModule(InputModule module) {
		inputModules.remove(module);
	}

}
