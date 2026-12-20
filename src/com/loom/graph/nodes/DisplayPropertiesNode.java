package com.loom.graph.nodes;

import com.jinteractive.gui.Display;
import com.jinteractive.main.Camera;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Node for extracting properties from a Display object.
 * Outputs position (x, y), dimensions (width, height), visibility, tether, and other important Display properties.
 */
public class DisplayPropertiesNode extends Node {
    {
        nodeDescription = "Takes a snapshot of a UI Display's position, size, visibility, interaction/focus state, transparency, elevation, parent tether, camera, tooltip, and other display flags.";
    }


	public DisplayPropertiesNode(Graph graph) {
		super(graph);
		
		// Input
		addAttribute(new Attribute(this, Display.class, "display", IOState.INPUT, false));
		
		// Position outputs
		addAttribute(new Attribute(this, Number.class, "x", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "y", IOState.OUTPUT, false));
		
		// Dimension outputs
		addAttribute(new Attribute(this, Number.class, "width", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.OUTPUT, false));
		
		// State outputs
		addAttribute(new Attribute(this, Boolean.class, "visible", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "enabled", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "destroyed", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "sleeping", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "moving", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "focusable", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "hoverable", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "focused", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "hovered", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "hidden", IOState.OUTPUT, false));
		
		// Visual property outputs
		addAttribute(new Attribute(this, Number.class, "transparency", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "elevation", IOState.OUTPUT, false));
		
		// Relationship outputs
		addAttribute(new Attribute(this, Display.class, "tether", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Camera.class, "camera", IOState.OUTPUT, false));
		
		// Additional useful outputs
		addAttribute(new Attribute(this, String.class, "tooltip", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "movable", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "clipBounds", IOState.OUTPUT, false));
		
		category = "UI";
	}

	@Override
	public void execute() {
		try {
			Display display = getAttribute("display").getValue() instanceof Display 
				? (Display) getAttribute("display").getValue() 
				: null;

			if (display == null) {
				// Clear all outputs if no display is provided
				clearAllOutputs();
				return;
			}

			// Extract position from bounds
			if (display.bounds != null && display.bounds.position != null) {
				getAttribute("x").setValue(display.bounds.position.x);
				getAttribute("y").setValue(display.bounds.position.y);
			} else {
				getAttribute("x").setValue(0);
				getAttribute("y").setValue(0);
			}

			// Extract dimensions from bounds
			if (display.bounds != null && display.bounds.size != null) {
				getAttribute("width").setValue(display.bounds.size.x);
				getAttribute("height").setValue(display.bounds.size.y);
			} else {
				getAttribute("width").setValue(0);
				getAttribute("height").setValue(0);
			}

			// Extract state properties
			getAttribute("visible").setValue(display.visible);
			getAttribute("enabled").setValue(display.isEnabled());
			getAttribute("destroyed").setValue(display.isDestroyed());
			getAttribute("sleeping").setValue(display.sleeping);
			getAttribute("moving").setValue(display.moving);
			getAttribute("focusable").setValue(display.focusable);
			getAttribute("hoverable").setValue(display.hoverable);
			getAttribute("focused").setValue(display.isFocused());
			getAttribute("hovered").setValue(display.isHovered());
			getAttribute("hidden").setValue(display.hidden);

			// Extract visual properties
			getAttribute("transparency").setValue(display.transparency);
			getAttribute("elevation").setValue(display.elevation);

			// Extract relationships
			getAttribute("tether").setValue(display.getTether());
			getAttribute("camera").setValue(display.getCamera());

			// Extract additional properties
			getAttribute("tooltip").setValue(display.tooltip != null ? display.tooltip : "");
			getAttribute("movable").setValue(display.movable);
			getAttribute("clipBounds").setValue(display.clipBounds);

		} catch (Exception e) {
			getAttribute("error").setValue("Error reading display properties: " + e.getMessage());
			e.printStackTrace();
		}
	}

	/**
	 * Helper method to clear all output attributes
	 */
	private void clearAllOutputs() {
		getAttribute("x").setValue(null);
		getAttribute("y").setValue(null);
		getAttribute("width").setValue(null);
		getAttribute("height").setValue(null);
		getAttribute("visible").setValue(null);
		getAttribute("enabled").setValue(null);
		getAttribute("destroyed").setValue(null);
		getAttribute("sleeping").setValue(null);
		getAttribute("moving").setValue(null);
		getAttribute("focusable").setValue(null);
		getAttribute("hoverable").setValue(null);
		getAttribute("focused").setValue(null);
		getAttribute("hovered").setValue(null);
		getAttribute("hidden").setValue(null);
		getAttribute("transparency").setValue(null);
		getAttribute("elevation").setValue(null);
		getAttribute("tether").setValue(null);
		getAttribute("camera").setValue(null);
		getAttribute("tooltip").setValue(null);
		getAttribute("movable").setValue(null);
		getAttribute("clipBounds").setValue(null);
	}
}


