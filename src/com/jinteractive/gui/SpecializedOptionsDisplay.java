package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Env;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class SpecializedOptionsDisplay extends OptionsDisplay {
	private static final int PADDING = 12;
	private static final int TITLE_H = 24;
	private static final int TOOLBAR_H = 32;
	private static final int ROW_H = 28;
	private static final int MAX_VISIBLE_ROWS = 10;
	private static final int MIN_WIDTH = 320;
	private static final int MAX_WIDTH = 760;
	private static final int CORNER_RADIUS = 10;
	private static final int PREVIEW_MAX_SIZE = 1024;

	private static final Color BG = Colors.black;
	private static final Color SURFACE = Colors.darkgray;
	private static final Color BORDER = Colors.gray;
	private static final Color TEXT = Colors.white;
	private static final Color MUTED = Colors.lightgray;
	private static final Color SELECT = new Color(0x264F78);
	private static final Color HOVER = new Color(0x1F1F1F);
	private static final Cursor TEXT_CURSOR = new Cursor(Cursor.TEXT_CURSOR);

	private Object[] sourceOptions = new Object[0];
	private Object[] rawOptions = new Object[0];
	private List<OptionEntry> visibleEntries = new ArrayList<OptionEntry>();
	private Object selectedValue;
	private String searchText = "";
	private SortKey sortKey = SortKey.DATE;
	private boolean sortAscending = false;
	private String headerTitle = "";
	private int hoveredRowIndex = -1;

	private Rectangle searchBox;
	private Rectangle sortButton;
	private Rectangle contentRect;
	private boolean focusSearch = true;
	private Map<String, BufferedImage> previewCache = new HashMap<String, BufferedImage>();

	/** Lazily resolved; empty string means "not found" (see {@link #getFfmpegPathForPreview()}). */
	private static volatile String resolvedFfmpegPath = null;
	private static final Object FFMPEG_RESOLVE_LOCK = new Object();

	private enum SortKey {
		NAME,
		TYPE,
		DATE
	}

	private static class OptionEntry {
		private final Object option;
		private final int originalIndex;
		private final String displayText;
		private final boolean fileOption;

		private OptionEntry(Object option, int originalIndex) {
			this.option = option;
			this.originalIndex = originalIndex;
			this.displayText = getDisplayText(option);
			this.fileOption = option instanceof File;
		}
	}

	public SpecializedOptionsDisplay(GraphicsPanel panel, Camera camera, Vector2D position, String title,
			Object[] options) {
		super(panel, camera, position, title, 32, 6, new Object[0]);
		headerTitle = title == null ? "" : title;
		canScroll = true;
		scrubbable = true;
		selectable = false;
		editable = false;
		showMouseCursor = false;
		setOptions(options);
	}

	private void ensureState() {
		if (sourceOptions == null) {
			sourceOptions = new Object[0];
		}
		if (rawOptions == null) {
			rawOptions = new Object[0];
		}
		if (visibleEntries == null) {
			visibleEntries = new ArrayList<OptionEntry>();
		}
		if (searchText == null) {
			searchText = "";
		}
		if (sortKey == null) {
			sortKey = SortKey.DATE;
		}
		if (headerTitle == null) {
			headerTitle = "";
		}
		if (previewCache == null) {
			previewCache = new HashMap<String, BufferedImage>();
		}
	}

	@Override
	public void takeFocus() {
		int previousScroll = scroll;
		String previousSearch = searchText;
		super.takeFocus();
		refreshSourceOptions();
		focusSearch = true;
		searchText = previousSearch == null ? "" : previousSearch;
		refreshEntries();
		scroll = Math.max(0, Math.min(previousScroll, getMaxScroll()));
	}

	@Override
	public void onFocus() {
		focusSearch = true;
	}

	@Override
	public void onBlur() {
		focusSearch = false;
	}

	@Override
	public void setTitle(String title) {
		ensureState();
		super.setTitle(title);
		headerTitle = title == null ? "" : title;
	}

	@Override
	public void setOptions(Object[] options) {
		ensureState();
		try {
			rawOptions = options == null ? new Object[0] : options.clone();
			sourceOptions = normalizeOptions(options);
			this.options = sourceOptions.clone();
			if (selectedValue == null && sourceOptions.length > 0) {
				selectedValue = sourceOptions[0];
				if (selectedValue != null) {
					super.setValue(selectedValue);
				} else {
					debug("Initial selected value is null after normalization. rawOptions=" + summarizeOptions(rawOptions)
							+ " sourceOptions=" + summarizeOptions(sourceOptions));
				}
			}
			refreshEntries();
		} catch (Exception e) {
			debug("setOptions failed. title=" + headerTitle + " rawOptions=" + summarizeOptions(options), e);
			throw e;
		}
	}

	private void refreshSourceOptions() {
		ensureState();
		if (rawOptions.length == 0) {
			return;
		}
		try {
			sourceOptions = normalizeOptions(rawOptions);
			this.options = sourceOptions.clone();
		} catch (Exception e) {
			debug("refreshSourceOptions failed. title=" + headerTitle + " rawOptions=" + summarizeOptions(rawOptions), e);
			throw e;
		}
	}

	private Object[] normalizeOptions(Object[] incoming) {
		if (incoming == null) {
			return new Object[0];
		}

		Object[] normalized = incoming.clone();
		if (normalized.length > 0) {
			String text = OptionsDisplay.replaceEnvVars(String.valueOf(normalized[0])).replace("\\", "/");
			try {
				switch (OptionsDisplay.detectStringType(text)) {
				case "URL":
					normalized = OptionsDisplay.get(text).split("\n");
					break;
				default:
					File checkDir = new File(text);
					if (checkDir.exists() && checkDir.isDirectory()) {
						normalized = checkDir.listFiles(file -> file.isFile());
					}
					break;
				}
			} catch (Exception e) {
				e.printStackTrace();
			}
		}
		return sanitizeOptions(normalized == null ? new Object[0] : normalized, "normalizeOptions");
	}

	private void refreshEntries() {
		ensureState();
		try {
			ArrayList<OptionEntry> nextEntries = new ArrayList<OptionEntry>();
			String query = searchText == null ? "" : searchText.toLowerCase(Locale.ROOT);
			for (int i = 0; i < sourceOptions.length; i++) {
				Object option = sourceOptions[i];
				if (option == null) {
					debug("Skipping null option while refreshing entries at index " + i + ". title=" + headerTitle);
					continue;
				}
				OptionEntry entry = new OptionEntry(option, i);
				if (entry != null && (query.isEmpty() || entry.displayText.toLowerCase(Locale.ROOT).contains(query)
						|| String.valueOf(option).toLowerCase(Locale.ROOT).contains(query))) {
					nextEntries.add(entry);
				}
			}
			Collections.sort(nextEntries, buildComparator());
			visibleEntries = nextEntries;
			clampScroll();
			updateLayout();
			clampScroll();
		} catch (Exception e) {
			debug("refreshEntries failed. title=" + headerTitle + " sourceOptions=" + summarizeOptions(sourceOptions), e);
			throw e;
		}
	}

	private Object[] sanitizeOptions(Object[] options, String context) {
		if (options == null || options.length == 0) {
			return new Object[0];
		}

		ArrayList<Object> sanitized = new ArrayList<Object>();
		int nullCount = 0;
		for (Object option : options) {
			if (option == null) {
				nullCount++;
				continue;
			}
			sanitized.add(option);
		}

		if (nullCount > 0) {
			debug(context + " removed " + nullCount + " null option(s). title=" + headerTitle + " options="
					+ summarizeOptions(options));
		}
		return sanitized.toArray(new Object[sanitized.size()]);
	}

	private List<OptionEntry> getVisibleEntriesSnapshot() {
		ensureState();
		return new ArrayList<OptionEntry>(visibleEntries);
	}

	private Comparator<OptionEntry> buildComparator() {
		ensureState();
		return new Comparator<OptionEntry>() {
			@Override
			public int compare(OptionEntry left, OptionEntry right) {
				if (left == right) {
					return 0;
				}
				if (left == null) {
					return 1;
				}
				if (right == null) {
					return -1;
				}
				int result = 0;
				switch (sortKey) {
				case TYPE:
					result = getTypeLabel(left.option).compareToIgnoreCase(getTypeLabel(right.option));
					if (result == 0) {
						result = left.displayText.compareToIgnoreCase(right.displayText);
					}
					break;
				case DATE:
					result = Long.compare(getModifiedTime(left.option), getModifiedTime(right.option));
					if (result == 0) {
						result = left.displayText.compareToIgnoreCase(right.displayText);
					}
					break;
				case NAME:
				default:
					result = left.displayText.compareToIgnoreCase(right.displayText);
					break;
				}
				if (!sortAscending) {
					result = -result;
				}
				if (result == 0) {
					result = Integer.compare(left.originalIndex, right.originalIndex);
				}
				return result;
			}
		};
	}

	private void updateLayout() {
		ensureState();
		int width = MIN_WIDTH;
		for (Object option : sourceOptions) {
			width = Math.max(width, PADDING * 2 + 240 + getDisplayText(option).length() * 8);
		}
		width = Math.min(MAX_WIDTH, width);

		int visibleRows = Math.max(1, Math.min(MAX_VISIBLE_ROWS, Math.max(visibleEntries.size(), 1)));
		int height = PADDING * 3 + TITLE_H + TOOLBAR_H + visibleRows * ROW_H + 6;

		bounds.size.x = width;
		bounds.size.y = height;
		setTables(Math.max(1, width / Math.max(1, getFullCellWidth())),
				Math.max(1, height / Math.max(1, getFullCellHeight())));
		resizeDisplayImage();
	}

	private int getVisibleRows() {
		if (contentRect == null) {
			return Math.max(1, Math.min(MAX_VISIBLE_ROWS, Math.max(visibleEntries.size(), 1)));
		}
		return Math.max(1, contentRect.height / ROW_H);
	}

	private int getMaxScroll() {
		return Math.max(0, visibleEntries.size() - getVisibleRows());
	}

	private void clampScroll() {
		scroll = Math.max(0, Math.min(scroll, getMaxScroll()));
	}

	private void ensureSelectedVisible() {
		int selectedIndex = getFilteredIndexForValue(selectedValue);
		if (selectedIndex < 0) {
			return;
		}
		int visibleRows = getVisibleRows();
		if (selectedIndex < scroll) {
			scroll = selectedIndex;
		} else if (selectedIndex >= scroll + visibleRows) {
			scroll = Math.max(0, selectedIndex - visibleRows + 1);
		}
	}

	@Override
	public Object getValue() {
		ensureState();
		if (selectedValue == null && sourceOptions.length > 0) {
			selectedValue = sourceOptions[0];
		}
		if (selectedValue != null) {
			File file = new File(selectedValue.toString());
			if (file.exists()) {
				return file.getName();
			}
		}
		return selectedValue;
	}

	@Override
	public void setValue(Object value) {
		ensureState();
		if (value == null) {
			selectedValue = null;
			super.setValue("");
			return;
		}

		Object matched = findMatchingOption(value);
		selectedValue = matched != null ? matched : value;
		super.setValue(selectedValue);
		ensureSelectedVisible();
	}

	private Object findMatchingOption(Object value) {
		ensureState();
		String target = String.valueOf(value);
		for (Object option : sourceOptions) {
			if (Objects.equals(option, value)) {
				return option;
			}
			if (String.valueOf(option).equals(target)) {
				return option;
			}
			if (getDisplayText(option).equalsIgnoreCase(target)) {
				return option;
			}
		}
		return null;
	}

	@Override
	public int getSelectedRow() {
		ensureState();
		if (selectedValue == null) {
			return -1;
		}
		for (int i = 0; i < sourceOptions.length; i++) {
			if (Objects.equals(sourceOptions[i], selectedValue)) {
				return i;
			}
			if (String.valueOf(sourceOptions[i]).equals(String.valueOf(selectedValue))) {
				return i;
			}
		}
		return -1;
	}

	private int getFilteredIndexForValue(Object value) {
		ensureState();
		if (value == null) {
			return -1;
		}
		List<OptionEntry> entries = getVisibleEntriesSnapshot();
		for (int i = 0; i < entries.size(); i++) {
			Object option = entries.get(i).option;
			if (Objects.equals(option, value) || String.valueOf(option).equals(String.valueOf(value))) {
				return i;
			}
		}
		return -1;
	}

	@Override
	public void selectRow(int selectedRow) {
		ensureState();
		if (selectedRow >= 0 && selectedRow < sourceOptions.length) {
			setValue(sourceOptions[selectedRow]);
		}
	}

	@Override
	public String getSelectedRowText() {
		ensureState();
		return selectedValue == null ? "" : getDisplayText(selectedValue);
	}

	@Override
	public String getLineText(int row) {
		ensureState();
		if (row < 0 || row >= sourceOptions.length) {
			return "";
		}
		return String.valueOf(sourceOptions[row]);
	}

	@Override
	public void think(Float delta) {
		ensureState();

		updateHoverStateAndCursor();
		updateTooltip();
	}

	private void updateHoverStateAndCursor() {
		hoveredRowIndex = -1;
		if (!isHovered()) {
			hoverCursor = graphicsPanel == null ? null : graphicsPanel.getDef();
			return;
		}

		Vector2D localMouse = getCamera().getWorldMouse().sub(bounds.position);
		if (searchBox != null && searchBox.contains((int) localMouse.x, (int) localMouse.y)) {
			hoverCursor = TEXT_CURSOR;
			return;
		}
		if (sortButton != null && sortButton.contains((int) localMouse.x, (int) localMouse.y)) {
			hoverCursor = graphicsPanel == null ? new Cursor(Cursor.HAND_CURSOR) : graphicsPanel.getHand();
			return;
		}

		int index = getHoveredEntryIndex(localMouse);
		if (index >= 0) {
			hoveredRowIndex = index;
			hoverCursor = graphicsPanel == null ? new Cursor(Cursor.HAND_CURSOR) : graphicsPanel.getHand();
			return;
		}

		hoverCursor = graphicsPanel == null ? null : graphicsPanel.getDef();
	}

	@Override
	public void draw(Graphics2D g2d) {
		hoverable = true;

		ensureState();
		Font previousFont = g2d.getFont();
		Color previousColor = g2d.getColor();
		Stroke previousStroke = g2d.getStroke();

		int width = bounds.getWidth();
		int height = bounds.getHeight();
		String title = headerTitle == null || headerTitle.trim().isEmpty() ? "Options" : headerTitle;

		g2d.setColor(BG);
		g2d.fillRect(0, 0, width, height);

		g2d.setFont(Fonts.FONT_LARGE);
		g2d.setColor(TEXT);
		g2d.drawString(title, PADDING, PADDING + g2d.getFontMetrics().getAscent());

		int toolbarY = PADDING + TITLE_H;
		int sortWidth = 118;
		int searchWidth = width - PADDING * 2 - sortWidth - 8;
		searchBox = new Rectangle(PADDING, toolbarY, Math.max(120, searchWidth), TOOLBAR_H);
		sortButton = new Rectangle(searchBox.x + searchBox.width + 8, toolbarY, sortWidth, TOOLBAR_H);

		drawTextBox(g2d, searchBox, searchText, focusSearch, "Search...");
		drawButton(g2d, sortButton, getSortLabel());

		int contentY = toolbarY + TOOLBAR_H + 8;
		contentRect = new Rectangle(PADDING, contentY, width - PADDING * 2, height - contentY - PADDING);
		drawContent(g2d);
		drawHoveredMediaPreview(g2d);

		g2d.setFont(previousFont);
		g2d.setColor(previousColor);
		g2d.setStroke(previousStroke);
		
	}

	private void drawContent(Graphics2D g2d) {
		ensureState();
		List<OptionEntry> entries = getVisibleEntriesSnapshot();
		g2d.setColor(BG);
		g2d.fillRoundRect(contentRect.x, contentRect.y, contentRect.width, contentRect.height, CORNER_RADIUS,
				CORNER_RADIUS);
		g2d.setColor(BORDER);
		g2d.drawRoundRect(contentRect.x, contentRect.y, contentRect.width, contentRect.height, CORNER_RADIUS,
				CORNER_RADIUS);

		Rectangle clip = new Rectangle(contentRect.x + 2, contentRect.y + 2, contentRect.width - 4, contentRect.height - 4);
		Rectangle oldClip = g2d.getClipBounds();
		g2d.setClip(clip);

		g2d.setFont(Fonts.FONT);
		FontMetrics fm = g2d.getFontMetrics();
		int y = clip.y + 2;
		int rowTop = y;
		int visibleRows = getVisibleRows();

		if (entries.isEmpty()) {
			g2d.setColor(MUTED);
			g2d.drawString("No matching options", clip.x + 12, clip.y + fm.getAscent() + 10);
		} else {
			int selectedIndex = getFilteredIndexForValue(selectedValue);
			for (int i = 0; i < visibleRows; i++) {
				int index = i + scroll;
				if (index >= entries.size()) {
					break;
				}
				OptionEntry entry = entries.get(index);
				drawRow(g2d, fm, clip, rowTop, entry, index == selectedIndex, index == hoveredRowIndex);
				rowTop += ROW_H;
			}
		}

		drawScrollbar(g2d, clip, entries);
		g2d.setClip(oldClip);
	}

	private void drawRow(Graphics2D g2d, FontMetrics fm, Rectangle clip, int rowTop, OptionEntry entry, boolean selected,
			boolean hovered) {
		if (!selected && hovered) {
			g2d.setColor(HOVER);
			g2d.fillRect(clip.x + 2, rowTop, clip.width - 4, ROW_H - 2);
			g2d.setColor(BORDER);
			g2d.drawRect(clip.x + 3, rowTop + 1, clip.width - 6, ROW_H - 4);
		}
		if (selected) {
			g2d.setColor(SELECT);
			g2d.fillRect(clip.x + 2, rowTop, clip.width - 4, ROW_H - 2);
			g2d.setColor(TEXT);
			g2d.drawRect(clip.x + 3, rowTop + 1, clip.width - 6, ROW_H - 4);
		}

		g2d.setColor(entry.fileOption && ((File) entry.option).isDirectory() ? TEXT : MUTED);
		g2d.fillRect(clip.x + 10, rowTop + 10, 8, 8);

		g2d.setColor(TEXT);
		int nameX = clip.x + 28;
		int metaX = clip.x + clip.width - 130;
		g2d.drawString(ellipsize(fm, entry.displayText, metaX - nameX - 8), nameX,
				rowTop + (ROW_H + fm.getAscent()) / 2 - 2);

		g2d.setColor(MUTED);
		String meta = getMetaText(entry.option);
		g2d.drawString(ellipsize(fm, meta, 118), metaX, rowTop + (ROW_H + fm.getAscent()) / 2 - 2);
	}

	private void drawScrollbar(Graphics2D g2d, Rectangle clip, List<OptionEntry> entries) {
		int maxScroll = getMaxScroll();
		if (maxScroll <= 0) {
			return;
		}

		int railY = clip.y + 4;
		int railH = clip.height - 8;
		int barX = clip.x + clip.width - 6;
		int thumbH = Math.max(20, (railH * getVisibleRows()) / Math.max(getVisibleRows(), entries.size()));
		int thumbY = railY + (scroll * (railH - thumbH)) / Math.max(1, maxScroll);

		g2d.setColor(SURFACE);
		g2d.fillRoundRect(barX, railY, 4, railH, 2, 2);
		g2d.setColor(TEXT);
		g2d.fillRoundRect(barX, thumbY, 4, thumbH, 2, 2);
	}

	private void drawTextBox(Graphics2D g2d, Rectangle rect, String text, boolean focused, String hint) {
		g2d.setColor(SURFACE);
		g2d.fillRoundRect(rect.x, rect.y, rect.width, rect.height, CORNER_RADIUS, CORNER_RADIUS);
		g2d.setColor(focused ? TEXT : BORDER);
		g2d.drawRoundRect(rect.x, rect.y, rect.width, rect.height, CORNER_RADIUS, CORNER_RADIUS);
		g2d.setFont(Fonts.FONT);
		FontMetrics fm = g2d.getFontMetrics();
		String shown = (text == null || text.isEmpty()) ? hint : text;
		String suffix = focused ? "_" : "";
		g2d.setColor((text == null || text.isEmpty()) ? MUTED : TEXT);
		int ty = rect.y + (rect.height + fm.getAscent()) / 2 - 2;
		g2d.drawString(ellipsize(fm, shown + suffix, rect.width - 16), rect.x + 8, ty);
	}

	private void drawButton(Graphics2D g2d, Rectangle rect, String label) {
		g2d.setColor(SURFACE);
		g2d.fillRoundRect(rect.x, rect.y, rect.width, rect.height, CORNER_RADIUS, CORNER_RADIUS);
		g2d.setColor(BORDER);
		g2d.setStroke(new BasicStroke(1.5f));
		g2d.drawRoundRect(rect.x, rect.y, rect.width, rect.height, CORNER_RADIUS, CORNER_RADIUS);
		g2d.setFont(Fonts.FONT);
		g2d.setColor(TEXT);
		drawCentered(g2d, label, rect);
	}

	private void drawCentered(Graphics2D g2d, String text, Rectangle rect) {
		FontMetrics fm = g2d.getFontMetrics();
		int tx = rect.x + (rect.width - fm.stringWidth(text)) / 2;
		int ty = rect.y + (rect.height + fm.getAscent()) / 2 - 2;
		g2d.drawString(text, tx, ty);
	}

	private void updateTooltip() {
		ensureState();
		List<OptionEntry> entries = getVisibleEntriesSnapshot();
		if (!isHovered() || contentRect == null) {
			tooltip = "";
			return;
		}

		Vector2D localMouse = getCamera().getWorldMouse().sub(bounds.position);
		if (sortButton != null && sortButton.contains((int) localMouse.x, (int) localMouse.y)) {
			tooltip = "Cycle sort";
			return;
		}
		if (searchBox != null && searchBox.contains((int) localMouse.x, (int) localMouse.y)) {
			tooltip = "Type to filter";
			return;
		}
		int hoveredIndex = getHoveredEntryIndex(localMouse);
		if (hoveredIndex >= 0 && hoveredIndex < entries.size()) {
			Object hoveredOption = entries.get(hoveredIndex).option;
			if (getPreviewFile(hoveredOption) != null) {
				tooltip = "";
			} else {
				tooltip = String.valueOf(hoveredOption);
			}
		} else {
			tooltip = "";
		}
	}

	private void drawHoveredMediaPreview(Graphics2D g2d) {
		File previewFile = getHoveredPreviewFile();
		if (previewFile == null) {
			return;
		}

		BufferedImage preview = loadPreviewImage(previewFile);
		if (preview == null) {
			return;
		}

		int drawWidth = preview.getWidth();
		int drawHeight = preview.getHeight();
		double scale = Math.min(1.0, Math.min(PREVIEW_MAX_SIZE / (double) Math.max(1, drawWidth),
				PREVIEW_MAX_SIZE / (double) Math.max(1, drawHeight)));
		drawWidth = Math.max(1, (int) Math.round(drawWidth * scale));
		drawHeight = Math.max(1, (int) Math.round(drawHeight * scale));

		int x = bounds.getWidth() + 20;
		int y = 0;
		int panelPadding = 10;

		g2d.setColor(BG);
		g2d.fillRoundRect(x, y, drawWidth + panelPadding * 2, drawHeight + panelPadding * 2, CORNER_RADIUS,
				CORNER_RADIUS);
		g2d.setColor(TEXT);
		g2d.drawRoundRect(x, y, drawWidth + panelPadding * 2, drawHeight + panelPadding * 2, CORNER_RADIUS,
				CORNER_RADIUS);
		g2d.drawImage(preview, x + panelPadding, y + panelPadding, drawWidth, drawHeight, null);
	}

	private File getHoveredPreviewFile() {
		ensureState();
		List<OptionEntry> entries = getVisibleEntriesSnapshot();
		if (!isHovered() || entries.isEmpty()) {
			return null;
		}
		Vector2D localMouse = getCamera().getWorldMouse().sub(bounds.position);
		int hoveredIndex = getHoveredEntryIndex(localMouse);
		if (hoveredIndex < 0 || hoveredIndex >= entries.size()) {
			return null;
		}
		return getPreviewFile(entries.get(hoveredIndex).option);
	}

	private File getPreviewFile(Object option) {
		if (!(option instanceof File)) {
			return null;
		}
		File file = (File) option;
		if (!file.exists() || file.isDirectory() || !isPreviewableImage(file)) {
			return null;
		}
		return file;
	}

	private BufferedImage loadPreviewImage(File file) {
		ensureState();
		String path = file.getAbsolutePath();
		if (previewCache.containsKey(path)) {
			return previewCache.get(path);
		}

		// Same strategy as com.loom.graph.nodes.ReadFileNode: ImageIO first, then FFmpeg for WEBP / stubborn JPEG.
		BufferedImage image = null;
		try {
			image = ImageIO.read(file);
		} catch (Exception ignore) {
		}

		String ext = getFileExtension(file);
		if (image == null && ("webp".equals(ext) || "jpg".equals(ext) || "jpeg".equals(ext))) {
			try {
				image = convertWithFFmpegToPng(file);
			} catch (Exception ignore) {
			}
			if (image == null) {
				try {
					image = ImageIO.read(file);
				} catch (Exception ignore) {
				}
			}
		}

		if (image != null) {
			previewCache.put(path, image);
		} else {
			debug("Failed to load preview image for " + path);
			previewCache.put(path, null);
		}
		return image;
	}

	private static String getFileExtension(File file) {
		String fileName = file.getName().trim();
		if (fileName.lastIndexOf('.') != -1 && fileName.lastIndexOf('.') != 0) {
			return fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
		}
		return "";
	}

	/**
	 * Resolves ffmpeg like {@code com.loom.FFmpegUtil} (PATH, common install dirs, FFMPEG_PATH). Returns null if unavailable.
	 */
	private static String getFfmpegPathForPreview() {
		String cur = resolvedFfmpegPath;
		if (cur != null) {
			return cur.isEmpty() ? null : cur;
		}
		synchronized (FFMPEG_RESOLVE_LOCK) {
			if (resolvedFfmpegPath != null) {
				return resolvedFfmpegPath.isEmpty() ? null : resolvedFfmpegPath;
			}
			String found = tryResolveFfmpegPath();
			resolvedFfmpegPath = found == null ? "" : found;
			return found;
		}
	}

	private static String tryResolveFfmpegPath() {
		String[] direct = new String[] { Env.get("FFMPEG_PATH"), System.getProperty("ffmpeg.path") };
		for (String s : direct) {
			if (s != null && !s.trim().isEmpty() && isFfmpegExecutable(s.trim())) {
				return s.trim();
			}
		}

		boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
		String exeName = win ? "ffmpeg.exe" : "ffmpeg";
		String systemPath = Env.get("PATH");
		if (systemPath == null) {
			systemPath = System.getenv("Path");
		}
		if (systemPath != null) {
			for (String dir : systemPath.split(Pattern.quote(File.pathSeparator))) {
				if (dir.isEmpty()) {
					continue;
				}
				String candidate = Paths.get(dir, exeName).toString();
				if (isFfmpegExecutable(candidate)) {
					return candidate;
				}
			}
		}

		for (String name : new String[] { "ffmpeg", "ffmpeg.exe" }) {
			if (isFfmpegExecutable(name)) {
				return name;
			}
		}

		String home = System.getProperty("user.home", "");
		String pf = Env.get("ProgramFiles");
		String pfx86 = Env.get("ProgramFiles(x86)");
		List<String> common = new ArrayList<String>();
		common.add("/usr/bin/ffmpeg");
		common.add("/usr/local/bin/ffmpeg");
		common.add("/opt/homebrew/bin/ffmpeg");
		common.add("/opt/local/bin/ffmpeg");
		common.add("C:\\Program Files\\ffmpeg\\bin\\ffmpeg.exe");
		common.add("C:\\Program Files (x86)\\ffmpeg\\bin\\ffmpeg.exe");
		if (pf != null) {
			common.add(pf + "\\ffmpeg\\bin\\ffmpeg.exe");
		}
		if (pfx86 != null) {
			common.add(pfx86 + "\\ffmpeg\\bin\\ffmpeg.exe");
		}
		if (!home.isEmpty()) {
			common.add(home + "\\scoop\\apps\\ffmpeg\\current\\ffmpeg.exe");
		}
		for (String c : common) {
			if (isFfmpegExecutable(c)) {
				return c;
			}
		}
		return null;
	}

	private static boolean isFfmpegExecutable(String path) {
		if (path == null || path.isEmpty()) {
			return false;
		}
		try {
			ProcessBuilder pb = new ProcessBuilder(path, "-version");
			pb.redirectErrorStream(true);
			Process process = pb.start();
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
				while (reader.readLine() != null) {
				}
			}
			boolean completed = process.waitFor(5, TimeUnit.SECONDS);
			if (!completed) {
				process.destroyForcibly();
				return false;
			}
			return process.exitValue() == 0;
		} catch (Exception e) {
			return false;
		}
	}

	private static BufferedImage convertWithFFmpegToPng(File inputFile) throws IOException {
		String ffmpegPath = getFfmpegPathForPreview();
		if (ffmpegPath == null) {
			throw new IOException("FFmpeg not found");
		}
		File tempPng = File.createTempFile("sod_preview_", ".png");
		try {
			List<String> command = new ArrayList<String>();
			command.add(ffmpegPath);
			command.add("-i");
			command.add(inputFile.getAbsolutePath());
			command.add("-frames:v");
			command.add("1");
			command.add("-y");
			command.add(tempPng.getAbsolutePath());

			ProcessBuilder pb = new ProcessBuilder(command);
			pb.redirectErrorStream(true);
			Process process = pb.start();
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
				while (reader.readLine() != null) {
				}
			}
			try {
				if (!process.waitFor(2, TimeUnit.MINUTES)) {
					process.destroyForcibly();
					throw new IOException("FFmpeg process timed out while decoding image");
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IOException("FFmpeg was interrupted while decoding image", e);
			}
			if (process.exitValue() != 0) {
				throw new IOException("FFmpeg failed to decode image, exit code: " + process.exitValue());
			}
			return ImageIO.read(tempPng);
		} finally {
			try {
				tempPng.delete();
			} catch (Exception ignore) {
			}
		}
	}

	private boolean isPreviewableImage(File file) {
		String name = file.getName().toLowerCase(Locale.ROOT);
		return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".bmp")
				|| name.endsWith(".gif") || name.endsWith(".webp");
	}

	private int getHoveredEntryIndex(Vector2D localMouse) {
		List<OptionEntry> entries = getVisibleEntriesSnapshot();
		if (contentRect == null || !contentRect.contains((int) localMouse.x, (int) localMouse.y)) {
			return -1;
		}
		int relativeY = (int) localMouse.y - contentRect.y;
		int index = scroll + relativeY / ROW_H;
		if (index < 0 || index >= entries.size()) {
			return -1;
		}
		return index;
	}

	@Override
	public void keyPressed(KeyEvent e) {
		ensureState();
		if (getFocused() != this || !visible || hidden) {
			return;
		}

		switch (e.getKeyCode()) {
		case KeyEvent.VK_ESCAPE:
			hidden = true;
			return;
		case KeyEvent.VK_BACK_SPACE:
			if (focusSearch && !searchText.isEmpty()) {
				searchText = searchText.substring(0, searchText.length() - 1);
				scroll = 0;
				refreshEntries();
			}
			return;
		case KeyEvent.VK_UP:
			moveSelection(-1);
			return;
		case KeyEvent.VK_DOWN:
			moveSelection(1);
			return;
		case KeyEvent.VK_ENTER:
			confirmSelectedRow();
			return;
		case KeyEvent.VK_TAB:
			focusSearch = !focusSearch;
			return;
		default:
			break;
		}

		char c = e.getKeyChar();
		if (focusSearch && c >= 32 && c <= 126) {
			searchText += c;
			scroll = 0;
			refreshEntries();
		}
	}

	private void moveSelection(int amount) {
		ensureState();
		List<OptionEntry> entries = getVisibleEntriesSnapshot();
		if (entries.isEmpty()) {
			return;
		}
		int selected = getFilteredIndexForValue(selectedValue);
		if (selected < 0) {
			selected = amount > 0 ? 0 : entries.size() - 1;
		} else {
			selected = Math.max(0, Math.min(entries.size() - 1, selected + amount));
		}
		setValue(entries.get(selected).option);
	}

	private void confirmSelectedRow() {
		ensureState();
		int selectedRow = getSelectedRow();
		if (selectedRow >= 0) {
			onSelect(selectedRow, getLineText(selectedRow).trim());
		}
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		ensureState();
		if (skip) {
			skip = false;
			return;
		}
		if (!isHovered() && hideOnClick) {
			if (getTether() != null) {
				hidden = true;
			} else {
				visible = false;
			}
			return;
		}
		if (button != ButtonType.LEFT || !isHovered()) {
			return;
		}

		Vector2D localMouse = mouse.sub(bounds.position);
		focusSearch = searchBox != null && searchBox.contains((int) localMouse.x, (int) localMouse.y);
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		ensureState();
		List<OptionEntry> entries = getVisibleEntriesSnapshot();
		if (button != ButtonType.LEFT || !visible || hidden || !isEnabled() || !isHovered()) {
			return;
		}

		Vector2D localMouse = mouse.sub(bounds.position);
		if (searchBox != null && searchBox.contains((int) localMouse.x, (int) localMouse.y)) {
			focusSearch = true;
			return;
		}
		if (sortButton != null && sortButton.contains((int) localMouse.x, (int) localMouse.y)) {
			cycleSort();
			return;
		}

		int hoveredIndex = getHoveredEntryIndex(localMouse);
		if (hoveredIndex < 0 || hoveredIndex >= entries.size()) {
			return;
		}

		OptionEntry entry = entries.get(hoveredIndex);
		setValue(entry.option);
		onSelect(entry.originalIndex, String.valueOf(entry.option).trim());
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		ensureState();
		if (!isHovered() || !canScroll || !isEnabled()) {
			return;
		}
		scroll = Math.max(0, Math.min(getMaxScroll(), scroll - amount));
	}

	private void cycleSort() {
		ensureState();
		switch (sortKey) {
		case NAME:
			sortKey = SortKey.TYPE;
			break;
		case TYPE:
			sortKey = SortKey.DATE;
			break;
		case DATE:
		default:
			sortKey = SortKey.NAME;
			break;
		}
		sortAscending = !sortAscending;
		refreshEntries();
	}

	private String getSortLabel() {
		ensureState();
		return sortKey.name() + (sortAscending ? " ↑" : " ↓");
	}

	private String getMetaText(Object option) {
		if (!(option instanceof File)) {
			return getTypeLabel(option);
		}

		File file = (File) option;
		if (file.isDirectory()) {
			return "folder";
		}
		String type = getTypeLabel(option);
		String date = formatDate(file.lastModified());
		return type + "  " + date;
	}

	private static String getDisplayText(Object option) {
		if (option instanceof File) {
			return ((File) option).getName();
		}
		return option == null ? "" : String.valueOf(option).trim();
	}

	private String getTypeLabel(Object option) {
		if (option instanceof File) {
			File file = (File) option;
			if (file.isDirectory()) {
				return "folder";
			}
			String name = file.getName();
			int dot = name.lastIndexOf('.');
			return dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "file";
		}
		return option == null ? "value" : option.getClass().getSimpleName().toLowerCase(Locale.ROOT);
	}

	private long getModifiedTime(Object option) {
		if (option instanceof File) {
			return ((File) option).lastModified();
		}
		return 0L;
	}

	private String formatDate(long timestamp) {
		if (timestamp <= 0) {
			return "";
		}
		return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date(timestamp));
	}

	private String ellipsize(FontMetrics fm, String text, int maxWidth) {
		if (text == null) {
			return "";
		}
		if (fm.stringWidth(text) <= maxWidth) {
			return text;
		}
		String output = text;
		String suffix = "...";
		while (!output.isEmpty() && fm.stringWidth(output + suffix) > maxWidth) {
			output = output.substring(0, output.length() - 1);
		}
		return output + suffix;
	}

	private void debug(String message) {
		System.err.println("[SpecializedOptionsDisplay] " + message);
	}

	private void debug(String message, Throwable throwable) {
		System.err.println("[SpecializedOptionsDisplay] " + message);
		if (throwable != null) {
			throwable.printStackTrace();
		}
	}

	private String summarizeOptions(Object[] options) {
		if (options == null) {
			return "null";
		}
		if (options.length <= 8) {
			return Arrays.toString(options);
		}
		Object[] preview = Arrays.copyOf(options, 8);
		return Arrays.toString(preview) + " ... (" + options.length + " total)";
	}
}
