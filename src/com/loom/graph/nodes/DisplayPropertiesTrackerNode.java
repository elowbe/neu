package com.loom.graph.nodes;

import com.jinteractive.gui.Display;
import com.jinteractive.main.Camera;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.RepeatableNode;

/**
 * Node for continuously tracking and updating Display properties in real-time.
 * Updates at a configurable interval (default 100ms).
 */
public class DisplayPropertiesTrackerNode extends RepeatableNode {
    {
        nodeDescription = "Repeatedly samples a UI Display's geometry, visibility, focus/hover state, and other properties at intervalMs, refreshing downstream graph nodes until stopped.";
    }


	private long intervalMs = 100;

	public DisplayPropertiesTrackerNode(Graph graph) {
		super(graph);
		
		// Input
		addAttribute(new Attribute(this, Display.class, "display", IOState.INPUT, false));
		addAttribute(new Attribute(this, Long.class, "intervalMs", IOState.INPUT, true));
		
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
		
		// Set default interval
		getAttribute("intervalMs").setValue(100L);
		
		category = "UI";
	}

	@Override
	public void execute() {
		try {
			// Update interval from input
			if (getAttribute("intervalMs").getValue() instanceof Number) {
				intervalMs = ((Number) getAttribute("intervalMs").getValue()).longValue();
			}

			Display display = getAttribute("display").getValue() instanceof Display 
				? (Display) getAttribute("display").getValue() 
				: null;

			if (display == null) {
				// Clear all outputs if no display is provided
				clearAllOutputs();
			} else {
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

				// If display is destroyed, stop tracking
				if (display.isDestroyed()) {
					breakLoop = true;
				}
			}

			// Sleep for the specified interval
			Thread.sleep(intervalMs);

			// Call super to update iteration counter
			super.execute();

		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			breakLoop = true;
		} catch (Exception e) {
			getAttribute("error").setValue("Error tracking display properties: " + e.getMessage());
			e.printStackTrace();
			breakLoop = true;
		}
	}

	@Override
	public boolean canRepeat() {
		// Continue repeating unless breakLoop is set or graph is stopped
		Display display = getAttribute("display").getValue() instanceof Display 
			? (Display) getAttribute("display").getValue() 
			: null;
		
		// Stop if no display, display is destroyed, or breakLoop is set
		return !breakLoop && display != null && !display.isDestroyed() && getGraph().isRunning;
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


