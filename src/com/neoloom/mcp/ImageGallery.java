package com.neoloom.mcp;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.neoloom.mcp.McpServer.ToolResult;

/**
 * Every image a tool result holds, delivered without a count limit but within a
 * steady pixel budget, so one image comes through sharp and a thousand still
 * fit in a single result:
 * <ul>
 * <li>up to {@value #MAX_INDIVIDUAL} images are attached one by one, each scaled
 * so together they stay near {@value #PIXEL_BUDGET} pixels (1024px for a few,
 * about 500px for sixteen);</li>
 * <li>more than that are tiled onto contact sheets of {@value #SHEET_SIDE}px
 * whose cells are labeled with each image's number, cells shrinking as the count
 * grows (down to {@value #MIN_CELL}px).</li>
 * </ul>
 * Images are numbered #0, #1... in the order they are added, which is how the
 * result text refers to them, so the model can ask for a few of them again at
 * full size.
 */
final class ImageGallery {

	static final long PIXEL_BUDGET = 4_000_000L;
	static final int MAX_SIDE = 1024;
	static final int MIN_INDIVIDUAL_SIDE = 256;
	static final int MAX_INDIVIDUAL = 16;
	static final int SHEET_SIDE = 1024;
	static final int MAX_CELL = 256;
	static final int MIN_CELL = 64;

	private final List<BufferedImage> images = new ArrayList<>();

	/** Adds an image and returns its number. */
	int add(BufferedImage image) {
		images.add(image);
		return images.size() - 1;
	}

	int size() {
		return images.size();
	}

	boolean usesSheets() {
		return images.size() > MAX_INDIVIDUAL;
	}

	/** Side each image is scaled to fit when attached one by one. */
	int individualSide() {
		int n = Math.max(1, images.size());
		return (int) Math.max(MIN_INDIVIDUAL_SIDE, Math.min(MAX_SIDE, Math.sqrt(PIXEL_BUDGET / (double) n)));
	}

	/** Side of one contact-sheet cell. */
	int cellSide() {
		int n = Math.max(1, images.size());
		return (int) Math.max(MIN_CELL, Math.min(MAX_CELL, Math.sqrt(PIXEL_BUDGET / (double) n)));
	}

	int perSheet() {
		int columns = Math.max(1, SHEET_SIDE / cellSide());
		return columns * columns;
	}

	int sheetCount() {
		return usesSheets() ? (images.size() + perSheet() - 1) / perSheet() : 0;
	}

	/** A line for the result text saying how the images are attached; "" when there are none. */
	String note(String fullSizeHint) {
		int n = images.size();
		if (n == 0) {
			return "";
		}
		if (!usesSheets()) {
			int side = individualSide();
			boolean scaled = images.stream().anyMatch(image -> Math.max(image.getWidth(), image.getHeight()) > side);
			return n + (n == 1 ? " image" : " images") + " attached in order (#0" + (n > 1 ? "-#" + (n - 1) : "")
					+ ")" + (scaled ? ", scaled to fit " + side + "px" + (fullSizeHint.isEmpty() ? "" : "; " + fullSizeHint)
							: "")
					+ ".";
		}
		int sheets = sheetCount();
		return n + " images attached as " + sheets + (sheets == 1 ? " contact sheet" : " contact sheets") + " of up to "
				+ perSheet() + " thumbnails (" + cellSide() + "px cells, each labeled with its #number, in order "
				+ "left to right, top to bottom)" + (fullSizeHint.isEmpty() ? "." : "; " + fullSizeHint + ".");
	}

	/** Encodes the images: one by one, or as labeled contact sheets. */
	List<ToolResult.Image> encode() {
		List<ToolResult.Image> encoded = new ArrayList<>();
		try {
			if (!usesSheets()) {
				int side = individualSide();
				for (BufferedImage image : images) {
					encoded.add(NeuMcpTools.ValueRenderer.encode(image, side));
				}
				return encoded;
			}
			int perSheet = perSheet();
			for (int start = 0; start < images.size(); start += perSheet) {
				BufferedImage sheet = sheet(start, Math.min(images.size(), start + perSheet));
				encoded.add(NeuMcpTools.ValueRenderer.encode(sheet, SHEET_SIDE));
			}
		} catch (java.io.IOException | RuntimeException error) {
			System.err.println("Could not encode tool output images: " + error.getMessage());
		}
		return encoded;
	}

	private BufferedImage sheet(int from, int to) {
		int cell = cellSide();
		int columns = Math.max(1, SHEET_SIDE / cell);
		int count = to - from;
		int usedColumns = Math.min(columns, count);
		int rows = (count + columns - 1) / columns;
		BufferedImage sheet = new BufferedImage(usedColumns * cell, rows * cell, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = sheet.createGraphics();
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setColor(new Color(0x1E1E1E));
			g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
			g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(10, cell / 9)));
			FontMetrics metrics = g.getFontMetrics();
			int pad = 2;
			for (int i = from; i < to; i++) {
				int x = ((i - from) % columns) * cell;
				int y = ((i - from) / columns) * cell;
				BufferedImage image = images.get(i);
				double scale = Math.min((cell - 2.0 * pad) / image.getWidth(), (cell - 2.0 * pad) / image.getHeight());
				int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
				int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
				g.drawImage(image, x + (cell - w) / 2, y + (cell - h) / 2, w, h, null);
				g.setColor(new Color(0x3A3A3A));
				g.drawRect(x, y, cell - 1, cell - 1);
				String label = "#" + i;
				int labelW = metrics.stringWidth(label) + 6;
				int labelH = metrics.getAscent() + 4;
				g.setColor(new Color(0, 0, 0, 190));
				g.fillRect(x + 1, y + 1, labelW, labelH);
				g.setColor(Color.WHITE);
				g.drawString(label, x + 4, y + 1 + metrics.getAscent() + 1);
			}
		} finally {
			g.dispose();
		}
		return sheet;
	}
}
