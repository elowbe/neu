package com.loom.graph.nodes;

import com.jinteractive.gui.neo.HostDialogs;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import com.loom.ImageComparison;
import com.loom.ImageDisplayFrame;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageComparisonDisplayNode extends Node {
    {
        nodeDescription = "Opens an interactive comparison viewer for two images, two videos, or an image/video pair, allowing visual comparison rather than producing a new graph value. With click-to-toggle on, clicking the image swaps between left and right instead of using a split bar.";
    }

	public ImageComparisonDisplayNode(Graph graph) {
		super(graph);

		addAttribute(new Attribute(this, Object.class, "left-image", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "right-image", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "click-to-toggle", IOState.INPUT, false));
		getAttribute("click-to-toggle").setValue(false);

	}

	public void execute() {
		Object leftInput = getAttribute("left-image").getValue();
		Object rightInput = getAttribute("right-image").getValue();
		boolean clickToToggle = Boolean.TRUE.equals(getAttributeValueAs("click-to-toggle", Boolean.class));
		
		if (leftInput == null || rightInput == null) {
			SwingUtilities.invokeLater(() -> {
				HostDialogs.message("Error", "Both inputs must be non-null");
			});
			return;
		}
		
		SwingUtilities.invokeLater(() -> {
			try {
				// Determine types and create appropriate ImageComparison
				BufferedImage leftImage = null;
				Video leftVideo = null;
				BufferedImage rightImage = null;
				Video rightVideo = null;
				
				if (leftInput instanceof BufferedImage) {
					leftImage = (BufferedImage) leftInput;
				} else if (leftInput instanceof Video) {
					leftVideo = (Video) leftInput;
				} else {
					throw new IllegalArgumentException("Left input must be BufferedImage or Video, got: " + leftInput.getClass().getName());
				}
				
				if (rightInput instanceof BufferedImage) {
					rightImage = (BufferedImage) rightInput;
				} else if (rightInput instanceof Video) {
					rightVideo = (Video) rightInput;
				} else {
					throw new IllegalArgumentException("Right input must be BufferedImage or Video, got: " + rightInput.getClass().getName());
				}
				
				// The flag is read synchronously while the viewer is built, then reset so
				// other callers of ImageComparison keep the split-bar default.
				ImageComparison.lastClickToToggle = clickToToggle;
				try {
					if (leftImage != null && rightImage != null) {
						new ImageComparison(leftImage, rightImage);
					} else if (leftVideo != null && rightVideo != null) {
						new ImageComparison(leftVideo, rightVideo);
					} else if (leftImage != null && rightVideo != null) {
						new ImageComparison(leftImage, rightVideo);
					} else if (leftVideo != null && rightImage != null) {
						new ImageComparison(leftVideo, rightImage);
					}
				} finally {
					ImageComparison.lastClickToToggle = false;
				}
				
			} catch (Exception e) {
				HostDialogs.message("Error", e.getMessage());
			}
		});

	}
}