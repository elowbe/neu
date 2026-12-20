package com.neoloom.gui;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.neo.NeoWindowChrome;

/** Headless check for the compact header shared by Neu, file pickers and graph windows. */
public final class WindowChromeTest {
	@Test
	void regression() {
		for (int width : new int[] { 220, 420, 1000 }) {
			Rectangle close = new Rectangle();
			NeuUI.placeClose(close, width, NeuUI.HEADER_HEIGHT);
			if (close.getCenterY() != NeuUI.HEADER_HEIGHT / 2f || close.width != NeoWindowChrome.BUTTON)
				throw new AssertionError("Close button must be centered in the header");
			checkHeader(width, close.x - 12, "Project name ".repeat(40), null);
			checkHeader(width, close.x - 12, "Save As", "A long folder path ".repeat(40));
			checkHeader(width, close.x - 80, "Graph window ".repeat(40), null);
		}
		System.out.println("Window chrome tests passed");
	}

	private static void checkHeader(int width, int end, String title, String subtitle) {
		int height = NeuUI.HEADER_HEIGHT;
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		try {
			NeuUI.hints(g);
			NeoWindowChrome.header(g, width, height, width - end, title, subtitle, null, Color.PINK, g.getFont());
		} finally {
			g.dispose();
		}
		boolean visible = false;
		for (int y = 0; y < height - 1; y++) {
			for (int x = 0; x < width; x++) {
				if (image.getRGB(x, y) == 0)
					continue;
				if (x >= end)
					throw new AssertionError("Title overlaps window controls at width " + width);
				visible = true;
			}
		}
		if (!visible || image.getRGB(width / 2, height - 1) == 0)
			throw new AssertionError("Missing header text or divider");
	}
}
