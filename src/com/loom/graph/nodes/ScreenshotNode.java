package com.loom.graph.nodes;

import java.awt.AWTException;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ScreenshotNode extends Node {
    {
        nodeDescription = "Captures a selected display using java.awt.Robot. Zero width and height capture the full screen; otherwise x/y/width/height select a screen-relative rectangle clipped to its bounds.";
    }


	public ScreenshotNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Integer.class, "screenIndex", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "x", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "y", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "output", IOState.OUTPUT, false));

		getAttribute("screenIndex").setValue(0);
		getAttribute("x").setValue(0);
		getAttribute("y").setValue(0);
		getAttribute("width").setValue(0);
		getAttribute("height").setValue(0);
	}

	@Override
	public void execute() {
		try {
			Integer screenIndex = (Integer) getAttribute("screenIndex").getValue();
			Integer x = (Integer) getAttribute("x").getValue();
			Integer y = (Integer) getAttribute("y").getValue();
			Integer width = (Integer) getAttribute("width").getValue();
			Integer height = (Integer) getAttribute("height").getValue();

			if (screenIndex == null) screenIndex = 0;
			if (x == null) x = 0;
			if (y == null) y = 0;
			if (width == null) width = 0;
			if (height == null) height = 0;

			GraphicsDevice[] devices = GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
			if (devices == null || devices.length == 0) {
				getAttribute("output").setValue("Error: No screens detected");
				return;
			}
			if (screenIndex < 0 || screenIndex >= devices.length) {
				getAttribute("output").setValue("Error: Invalid screenIndex " + screenIndex + " (available: 0.." + (devices.length - 1) + ")");
				return;
			}

			GraphicsDevice device = devices[screenIndex];
			Rectangle bounds = device.getDefaultConfiguration().getBounds();

			Rectangle captureRect;
			if (width == 0 && height == 0) {
				captureRect = new Rectangle(bounds);
			} else {
				captureRect = new Rectangle(bounds.x + x, bounds.y + y, Math.max(0, width), Math.max(0, height));
				captureRect = captureRect.intersection(bounds);
				if (captureRect.isEmpty() || captureRect.width <= 0 || captureRect.height <= 0) {
					getAttribute("output").setValue("Error: Capture rectangle out of bounds");
					return;
				}
			}

			Robot robot = new Robot(device);
			BufferedImage image = robot.createScreenCapture(captureRect);
			getAttribute("output").setValue(image);
		} catch (AWTException e) {
			getAttribute("output").setValue("Error: " + e.getMessage());
		} catch (Throwable t) {
			getAttribute("output").setValue("Error: " + t.getMessage());
		}
	}

	@Override
	public void onGraphReset() {
		// No cleanup needed
	}
}


