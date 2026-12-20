package com.loom.graph;

import java.awt.Font;
import java.util.ArrayList;

import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.nodes.UiCameraNode;
import com.loom.graph.nodes.UiTextInputNode;

public class BaseUINode extends Node {
    {
        nodeDescription = "Creates and manages a graph-owned UI display with optional parent, camera, and font. Attaches displays to rows/columns, initializes editable values, and publishes value changes while the graph runs; subclasses create the concrete control.";
    }

	private boolean valuable;

	public BaseUINode(Graph graph, boolean valuable) {
		super(graph);
		this.valuable = valuable;
		addAttribute(new Attribute(this, Camera.class, "camera", IOState.INPUT, false));
		addAttribute(new Attribute(this, Font.class, "font", IOState.INPUT, false));
		addAttribute(new Attribute(this, Display.class, "parent", IOState.INPUT, false));
		addAttribute(new Attribute(this, Display.class, "parent_", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Display.class, "ui", IOState.OUTPUT, false));
		if (valuable) {
			addAttribute(new Attribute(this, Object.class, "default-value", IOState.INPUT, false));
			addAttribute(new Attribute(this, Object.class, "value", IOState.OUTPUT, false));

		}
		category = "UI";
	}

	public boolean areDescendantsDone() {
		ArrayList<Node> descendants = getAllDescendants();
		for (Node node : descendants) {
			if (node.complete == false) {
				return false;
			}
		}
		return true;
	}

	public void setUIOutput(Display display) {
		if (getGraph().createdDisplays.contains(display) == false) {
			getGraph().createdDisplays.add(display);
		}
		getAttribute("ui").setValue(display);
	}

	public Display getUIOutput() {
		return getAttribute("ui").getValue() instanceof Display ? (Display) getAttribute("ui").getValue() : null;
	}

	public Camera getCamera() {
		Camera camera = getAttribute("camera").getValue() instanceof Camera ? (Camera) getAttribute("camera").getValue()
				: (UiCameraNode.GRAPHICS_PANEL != null ? UiCameraNode.GRAPHICS_PANEL.getCamera(1) : null);
		Display parent = getAttribute("parent").getValue() instanceof Display
				? (Display) getAttribute("parent").getValue()
				: null;
		if (parent != null) {
			return parent.getCamera();
		} else if (camera != null) {
			return camera;
		} else {
			return null;
		}
	}

	public Font getFont() {
		Font font = getAttribute("font").getValue() instanceof Font ? (Font) getAttribute("font").getValue() : null;
		if (font != null) {
			return font;
		} else if (getParent() != null && getParent().font != null) {
			return getParent().font;
		} else {
			return Fonts.FONT_SMALL;
		}
	}

	public Display getParent() {
		Display parent = getAttribute("parent").getValue() instanceof Display
				? (Display) getAttribute("parent").getValue()
				: null;

		return parent;
	}

	public GraphicsPanel getGraphicsPanel() {
		Camera camera = getCamera();
		if (camera != null) {
			return camera.graphicsPanel;
		}
		return null;
	}

	public void execute() {

		Camera camera = getCamera();
		Display parent = getAttribute("parent").getValue() instanceof Display
				? (Display) getAttribute("parent").getValue()
				: null;
		Display display = (Display) getAttribute("ui").getValue();
		if (getGraph().canCreateUI == false) {
			if (display != null) {
				display.destroy();
			}
			return;
		}
		if (valuable && display instanceof ValuableDisplay) {
			ValuableDisplay vald = (ValuableDisplay) display;
			Object defaultValue = getAttribute("default-value").getValue() != null
					? getAttribute("default-value").getValue()
					: "";
			if (getAttribute("default-value").toString().isEmpty() == false) {
				vald.setValue(defaultValue);
			}
		}

		if (display != null && parent != null) {

			if (parent instanceof Row) {
				Row row = (Row) parent;
				row.add(display);
			} else if (parent instanceof Column) {
				Column col = (Column) parent;
				if (display instanceof Row) {
					col.add(display);
				} else if (display instanceof SpaceDisplay == false) {
					col.add(Row.wrap(display));
				} else {
					col.add(display);
				}
			}
		}
		getAttribute("parent_").setValue(parent);

		if (valuable && display instanceof ValuableDisplay) {
			while (getGraph().isRunning && display.isDestroyed() == false) {
				getAttribute("value").setValue(((ValuableDisplay) display).getValue());

				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					// TODO Auto-generated catch block
					e.printStackTrace();
				}
			}
		}
	}

	/**
	 * Helper method to trigger descendant nodes for a given callback
	 */
	public void triggerDescendants(ArrayList<Node> descendants, String callbackName, Node thisNode) {
		try {
			// Lock all descendants
			for (Node n : descendants) {
				if (n != thisNode) {
					n.locked = true;
				}
			}

			// Reset all descendants
			for (Node n : descendants) {
				if (n != thisNode) {
					n.reset();
				}
			}

			// Call onGraphReset for all descendants
			for (Node n : descendants) {
				if (n != thisNode) {
					n.onGraphReset();
				}
			}

			// Unlock all descendants
			for (Node n : descendants) {
				if (n != thisNode) {
					n.locked = false;
				}
			}

			// Set the callback attribute to trigger execution
			getAttribute(callbackName).setValue(true);

			// Wait for all descendants to complete
			while (areDescendantsDone() == false) {
				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					e.printStackTrace();
				}
			}
		} catch (Exception e) {
			System.err.println("Error triggering descendants for " + callbackName + ": " + e.getMessage());
			e.printStackTrace();
		}
	}
}
