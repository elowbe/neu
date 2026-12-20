package com.neoloom.gui;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.event.KeyEvent;
import java.io.File;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.Icon;

import com.jinteractive.math.Vector2D;
import com.neoloom.gui.SettingsDisplay.TextEditor;
import com.neoloom.gui.ToolCatalog.Candidate;
import com.neoloom.gui.ToolCatalog.Source;
import com.neoloom.main.FileBrowser;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuTools;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/** Pick local graphs to add to the Tools menu by name, location or graph contents. */
final class AddToolsOverlay implements SettingsDisplay.SettingsOverlay {
	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color DIM = NeuUI.DIM;
	private static final Color WINDOW_COLOR = new Color(0x26A69A);
	private static final Color GRAPH_COLOR = new Color(0x42A5F5);

	private static final int PAD = 22;
	private static final int ROW_HEIGHT = 58;
	private static final int FOOTER = 66;
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy")
			.withZone(ZoneId.systemDefault());

	private enum Kind {
		WINDOW(FontAwesome.WINDOW_MAXIMIZE, WINDOW_COLOR), GRAPH(FontAwesome.COGS, GRAPH_COLOR);

		final Icon small;
		final Icon large;
		final Color color;

		Kind(FontAwesome icon, Color color) {
			IconFontSwing.register(FontAwesome.getIconFont());
			this.small = IconFontSwing.buildIcon(icon, 17, color);
			this.large = IconFontSwing.buildIcon(icon, 26, color);
			this.color = color;
		}

		static Kind of(Candidate candidate) {
			return candidate.summary().opensWindow() ? WINDOW : GRAPH;
		}
	}

	private record RowHit(Rectangle bounds, Rectangle checkbox, Candidate candidate) {
	}

	private record ChipHit(Rectangle bounds, Source source) {
	}

	private final List<String> recentPaths;
	private final Predicate<File> alreadyAdded;
	private final Consumer<List<NeuTools.Tool>> onAdd;

	private final TextEditor search = new TextEditor("", "Search by name, folder, window title or control...");
	private final Map<String, TextEditor> nameEditors = new HashMap<>();
	private final LinkedHashSet<String> checked = new LinkedHashSet<>();
	private final List<Candidate> browsed = new ArrayList<>();

	private volatile List<Candidate> scanned = List.of();
	private volatile boolean scanning = true;
	private final Thread scanThread;

	private Source filter;
	private String focusedKey;
	private int scrollOffset;
	private int maxScroll;
	private long lastClickTime;
	private String lastClickKey;

	private List<Candidate> visible = List.of();
	private List<Candidate> visibleSource;
	private String visibleQuery;
	private Source visibleFilter;
	private int visibleBrowsed = -1;

	private final List<RowHit> rowHits = new ArrayList<>();
	private final List<ChipHit> chipHits = new ArrayList<>();
	private Rectangle listBounds = new Rectangle();
	private Rectangle browseBounds = new Rectangle();
	private Rectangle cancelBounds = new Rectangle();
	private Rectangle addBounds = new Rectangle();
	private Rectangle addOneBounds = new Rectangle();
	private Rectangle revealBounds = new Rectangle();

	AddToolsOverlay(List<String> recentPaths, Predicate<File> alreadyAdded,
			Consumer<List<NeuTools.Tool>> onAdd) {
		this.recentPaths = List.copyOf(recentPaths);
		this.alreadyAdded = alreadyAdded;
		this.onAdd = onAdd;
		search.onChange(() -> scrollOffset = 0);
		scanThread = new Thread(() -> {
			try {
				ToolCatalog.scan(this.recentPaths, found -> scanned = found);
			} finally {
				scanning = false;
			}
		}, "tool-picker-scan");
		scanThread.setDaemon(true);
		scanThread.start();
	}

	@Override
	public void onOpen(SettingsDisplay host) {
		host.focusEditor(search);
	}

	@Override
	public void onClose() {
		scanThread.interrupt();
	}

	// ---------------------------------------------------------------- model

	private boolean isAdded(Candidate candidate) {
		return alreadyAdded.test(candidate.file());
	}

	private List<Candidate> allCandidates() {
		List<Candidate> all = new ArrayList<>(browsed);
		Set<String> keys = new LinkedHashSet<>();
		for (Candidate candidate : browsed) {
			keys.add(candidate.key());
		}
		for (Candidate candidate : scanned) {
			if (keys.add(candidate.key())) {
				all.add(candidate);
			}
		}
		return all;
	}

	/** The filtered, sorted list, rebuilt only when its inputs change. */
	private List<Candidate> visibleCandidates() {
		List<Candidate> source = scanned;
		String query = search.getValue().trim().toLowerCase(Locale.ROOT);
		if (source != visibleSource || !query.equals(visibleQuery) || filter != visibleFilter
				|| browsed.size() != visibleBrowsed) {
			String[] tokens = query.isEmpty() ? new String[0] : query.split("\\s+");
			List<Candidate> result = new ArrayList<>();
			for (Candidate candidate : allCandidates()) {
				if (filter != null && candidate.source() != filter) {
					continue;
				}
				String haystack = candidate.haystack();
				boolean match = true;
				for (String token : tokens) {
					if (!haystack.contains(token)) {
						match = false;
						break;
					}
				}
				if (match) {
					result.add(candidate);
				}
			}
			List<Candidate> order = allCandidates();
			Map<String, Integer> discoveryOrder = new HashMap<>();
			for (int i = 0; i < order.size(); i++) {
				discoveryOrder.put(order.get(i).key(), i);
			}
			Comparator<Candidate> comparator = Comparator.comparing((Candidate c) -> isAdded(c))
					.thenComparing(c -> -titleScore(c, query)).thenComparing(c -> c.source().ordinal())
					.thenComparing(c -> c.source() == Source.RECENT ? discoveryOrder.get(c.key()) : 0)
					.thenComparing(c -> -c.modified())
					.thenComparing(c -> c.title().toLowerCase(Locale.ROOT));
			result.sort(comparator);
			visible = result;
			visibleSource = source;
			visibleQuery = query;
			visibleFilter = filter;
			visibleBrowsed = browsed.size();
			if (focusedKey == null || result.stream().noneMatch(c -> c.key().equals(focusedKey))) {
				focusedKey = result.stream().filter(c -> !isAdded(c)).map(Candidate::key).findFirst()
						.orElse(result.isEmpty() ? null : result.get(0).key());
			}
		}
		return visible;
	}

	private static int titleScore(Candidate candidate, String query) {
		if (query.isEmpty()) {
			return 0;
		}
		String title = candidate.defaultToolName().toLowerCase(Locale.ROOT);
		String file = candidate.title().toLowerCase(Locale.ROOT);
		if (title.startsWith(query) || file.startsWith(query)) {
			return 2;
		}
		return title.contains(query) || file.contains(query) ? 1 : 0;
	}

	private Candidate focused() {
		if (focusedKey == null) {
			return null;
		}
		for (Candidate candidate : visible) {
			if (candidate.key().equals(focusedKey)) {
				return candidate;
			}
		}
		return null;
	}

	private TextEditor nameEditor(Candidate candidate) {
		return nameEditors.computeIfAbsent(candidate.key(),
				key -> new TextEditor(candidate.defaultToolName(), "Name shown in menus and the spotlight"));
	}

	private String toolName(Candidate candidate) {
		TextEditor editor = nameEditors.get(candidate.key());
		String name = editor == null ? "" : editor.getValue().trim();
		return name.isEmpty() ? candidate.defaultToolName() : name;
	}

	private Map<Source, Integer> counts() {
		Map<Source, Integer> counts = new EnumMap<>(Source.class);
		for (Candidate candidate : allCandidates()) {
			counts.merge(candidate.source(), 1, Integer::sum);
		}
		return counts;
	}

	// ---------------------------------------------------------------- drawing

	@Override
	public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
		int left = area.x + PAD;
		int top = area.y + 18;
		g2d.setFont(NeuUI.headingFont());
		g2d.setColor(TEXT);
		g2d.drawString("Add Tools", left, top + 22);
		g2d.setFont(NeuUI.bodyFont());
		g2d.setColor(MUTED);
		g2d.drawString("Pick .neu graphs to run from the Tools menu, or type \"tool:\" in the spotlight.", left,
				top + 46);

		int listWidth = 560;
		int detailX = left + listWidth + 18;
		int detailWidth = area.x + area.width - PAD - detailX;
		int footerTop = area.y + area.height - FOOTER;

		int searchY = top + 64;
		host.drawTextInput(g2d, search, new Rectangle(left, searchY, listWidth, 38), false);

		int chipsY = searchY + 50;
		drawChips(host, g2d, left, chipsY, listWidth);

		listBounds = new Rectangle(left, chipsY + 40, listWidth, footerTop - 14 - (chipsY + 40));
		drawList(host, g2d, listBounds);

		Rectangle detail = new Rectangle(detailX, searchY, detailWidth, footerTop - 14 - searchY);
		drawDetail(host, g2d, detail);

		drawFooter(host, g2d, area, footerTop);
	}

	private void drawChips(SettingsDisplay host, Graphics2D g2d, int x, int y, int width) {
		chipHits.clear();
		Map<Source, Integer> counts = counts();
		int total = counts.values().stream().mapToInt(Integer::intValue).sum();
		g2d.setFont(NeuUI.smallFont());
		FontMetrics fm = g2d.getFontMetrics();
		int chipX = x;
		chipX = drawChip(host, g2d, fm, chipX, y, "All " + total, null);
		for (Source source : Source.values()) {
			int count = counts.getOrDefault(source, 0);
			if (count > 0) {
				chipX = drawChip(host, g2d, fm, chipX, y, source.label + " " + count, source);
			}
			if (chipX > x + width) {
				break;
			}
		}
	}

	private int drawChip(SettingsDisplay host, Graphics2D g2d, FontMetrics fm, int x, int y, String label,
			Source source) {
		Rectangle rect = new Rectangle(x, y, fm.stringWidth(label) + 22, 28);
		boolean selected = filter == source;
		float hover = host.hover("chip:" + source, rect);
		float lit = host.motion().glide("chipLit:" + source, selected ? 1f : 0f, 20f);
		Color accent = NeuUI.accent();
		g2d.setColor(NeuUI.mix(NeuUI.withAlpha(Color.white, 0.04f + 0.06f * hover), NeuUI.withAlpha(accent, 0.22f), lit));
		g2d.fill(NeuUI.round(rect, rect.height));
		g2d.setColor(NeuUI.mix(NeuUI.HAIRLINE, NeuUI.withAlpha(accent, 0.6f), lit));
		g2d.draw(NeuUI.outline(rect, rect.height));
		g2d.setColor(NeuUI.mix(NeuUI.mix(MUTED, TEXT, hover), Color.white, lit));
		g2d.drawString(label, rect.x + 11, NeuUI.baseline(fm, (float) rect.getCenterY()));
		host.registerButtonCursorBounds(rect);
		chipHits.add(new ChipHit(rect, source));
		return rect.x + rect.width + 8;
	}

	private void drawList(SettingsDisplay host, Graphics2D g2d, Rectangle bounds) {
		List<Candidate> items = visibleCandidates();
		NeuUI.card(g2d, bounds);

		maxScroll = Math.max(0, items.size() * ROW_HEIGHT + 8 - bounds.height);
		scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
		rowHits.clear();

		if (items.isEmpty()) {
			g2d.setFont(Neu.font_small);
			g2d.setColor(MUTED);
			String message;
			if (scanning) {
				message = "Looking for .neu files...";
			} else if (!search.getValue().isBlank()) {
				message = "No graphs match \"" + search.getValue().trim() + "\". Try Browse for a file.";
			} else {
				message = "No .neu files found. Use Browse for a file to pick one anywhere.";
			}
			g2d.drawString(clip(g2d.getFontMetrics(), message, bounds.width - 28), bounds.x + 14, bounds.y + 30);
			return;
		}

		Shape oldClip = g2d.getClip();
		g2d.clipRect(bounds.x + 1, bounds.y + 1, bounds.width - 2, bounds.height - 2);
		java.awt.Point mouse = host.localMouse();
		int y = bounds.y + 4 - scrollOffset;
		for (Candidate candidate : items) {
			if (y + ROW_HEIGHT >= bounds.y && y <= bounds.y + bounds.height) {
				drawRow(host, g2d, candidate, new Rectangle(bounds.x + 4, y, bounds.width - 8, ROW_HEIGHT - 4),
						mouse);
			}
			y += ROW_HEIGHT;
		}
		g2d.setClip(oldClip);

		if (maxScroll > 0) {
			int thumbHeight = Math.max(24, bounds.height * bounds.height / (bounds.height + maxScroll));
			int thumbY = bounds.y + (scrollOffset * (bounds.height - thumbHeight)) / maxScroll;
			NeuUI.scrollThumb(g2d, bounds.x + bounds.width - 7, thumbY + 2, thumbHeight - 4);
		}
	}

	private void drawRow(SettingsDisplay host, Graphics2D g2d, Candidate candidate, Rectangle row,
			java.awt.Point mouse) {
		boolean added = isAdded(candidate);
		boolean isFocused = candidate.key().equals(focusedKey);
		boolean isChecked = checked.contains(candidate.key());
		boolean hovered = row.contains(mouse) && listBounds.contains(mouse);
		float hover = host.motion().hover("row:" + candidate.key(), hovered && host.motion().interactive());
		float focus = host.motion().glide("rowFocus:" + candidate.key(), isFocused ? 1f : 0f, 24f);
		if (focus < 0.99f) {
			NeuUI.hoverFill(g2d, row, hover);
		}
		NeuUI.selection(g2d, row, focus);

		Rectangle checkbox = new Rectangle(row.x + 12, row.y + row.height / 2 - 10, 20, 20);
		if (added) {
			g2d.setColor(DIM);
			g2d.setStroke(new java.awt.BasicStroke(2f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
			drawCheckmark(g2d, checkbox);
		} else {
			float on = host.motion().glide("check:" + candidate.key(), isChecked ? 1f : 0f, 22f);
			NeuUI.checkbox(g2d, checkbox, on, hover);
		}

		Kind kind = Kind.of(candidate);
		NeuUI.iconTile(g2d, kind.small, row.x + 44, row.y + row.height / 2f - 16, 32, added ? DIM : kind.color,
				focus);

		String badge = added ? "ADDED" : candidate.source().label.toUpperCase(java.util.Locale.ROOT);
		int badgeLeft = NeuUI.pill(g2d, badge, row.x + row.width - 12, row.y + 20, added ? DIM : kind.color);
		Rectangle badgeRect = new Rectangle(badgeLeft, row.y + 10, row.x + row.width - 12 - badgeLeft, 20);
		Rectangle iconBox = new Rectangle(row.x + 44, row.y + row.height / 2 - 16, 32, 32);

		int textX = iconBox.x + iconBox.width + 12;
		int textWidth = badgeRect.x - textX - 10;
		g2d.setFont(NeuUI.buttonFont());
		g2d.setColor(added ? DIM : NeuUI.mix(TEXT, Color.white, focus));
		g2d.drawString(clip(g2d.getFontMetrics(), candidate.defaultToolName(), textWidth), textX, row.y + 22);
		g2d.setFont(NeuUI.smallFont());
		g2d.setColor(DIM);
		String subtitle = candidate.location() + "  ·  " + candidate.file().getName();
		g2d.drawString(clip(g2d.getFontMetrics(), subtitle, row.x + row.width - 12 - textX), textX, row.y + 41);

		host.registerButtonCursorBounds(row);
		rowHits.add(new RowHit(row, checkbox, candidate));
	}

	private static void drawCheckmark(Graphics2D g2d, Rectangle box) {
		java.awt.geom.Path2D.Float tick = new java.awt.geom.Path2D.Float();
		tick.moveTo(box.x + box.width * 0.26f, box.y + box.height * 0.52f);
		tick.lineTo(box.x + box.width * 0.43f, box.y + box.height * 0.68f);
		tick.lineTo(box.x + box.width * 0.74f, box.y + box.height * 0.34f);
		g2d.draw(tick);
	}

	private void drawDetail(SettingsDisplay host, Graphics2D g2d, Rectangle card) {
		NeuUI.card(g2d, card);
		addOneBounds = new Rectangle();
		revealBounds = new Rectangle();

		Candidate candidate = focused();
		int x = card.x + 18;
		int width = card.width - 36;
		if (candidate == null) {
			g2d.setFont(Neu.font_small);
			g2d.setColor(MUTED);
			g2d.drawString("Select a graph to see what it does.", x, card.y + 32);
			return;
		}

		Shape oldClip = g2d.getClip();
		g2d.clipRect(card.x + 1, card.y + 1, card.width - 2, card.height - 2);
		Kind kind = Kind.of(candidate);
		ToolCatalog.Summary summary = candidate.summary();
		Rectangle iconBox = new Rectangle(x, card.y + 18, 48, 48);
		NeuUI.iconTile(g2d, kind.large, iconBox.x, iconBox.y, 48, kind.color, 1f);

		int textX = iconBox.x + 60;
		g2d.setFont(NeuUI.titleFont());
		g2d.setColor(TEXT);
		g2d.drawString(clip(g2d.getFontMetrics(), candidate.defaultToolName(), card.x + card.width - 18 - textX),
				textX, iconBox.y + 21);
		g2d.setFont(NeuUI.smallFont());
		g2d.setColor(kind.color);
		String kindLabel = switch (kind) {
		case WINDOW -> "Opens a window";
		case GRAPH -> "Runs in the background";
		};
		g2d.drawString(kindLabel, textX, iconBox.y + 41);

		int y = iconBox.y + 76;
		boolean added = isAdded(candidate);
		sectionLabel(g2d, "TOOL NAME", x, y);
		TextEditor name = nameEditor(candidate);
		if (added) {
			g2d.setFont(Neu.font_small);
			g2d.setColor(MUTED);
			g2d.drawString("Already one of your tools.", x, y + 22);
			y += 40;
		} else {
			host.drawTextInput(g2d, name, new Rectangle(x, y + 8, width, 34), false);
			y += 66;
		}

		sectionLabel(g2d, "WHAT IT DOES", x, y);
		y += 20;
		g2d.setFont(NeuUI.smallFont());
		FontMetrics fm = g2d.getFontMetrics();
		List<String> lines = new ArrayList<>();
		if (summary == ToolCatalog.Summary.UNREAD) {
			lines.add("Reading graph...");
		}
		if (!summary.error().isEmpty()) {
			lines.add(summary.error());
		}
		if (summary.opensWindow()) {
			lines.add(summary.windowTitle().isEmpty() ? "Opens its own window"
					: "Opens the \"" + summary.windowTitle() + "\" window");
		}
		if (!summary.controls().isEmpty()) {
			lines.add("Controls: " + String.join(", ", summary.controls()));
		}
		if (summary.nodeCount() > 0) {
			lines.add(summary.nodeCount() + " nodes: " + String.join(", ", summary.nodeTypes()));
		}
		if (summary.moduleInputs() > 0) {
			lines.add("Has " + summary.moduleInputs() + " module input" + (summary.moduleInputs() == 1 ? "" : "s")
					+ ", which stay empty when it runs as a tool.");
		}
		if (!summary.description().isEmpty()) {
			lines.add(summary.description());
		}
		int textBottom = card.y + card.height - 70;
		g2d.setColor(MUTED);
		for (String line : lines) {
			boolean warning = line.startsWith("Has ") || line.equals(summary.error());
			g2d.setColor(warning ? NeuUI.WARNING : MUTED);
			for (String wrapped : wrap(fm, line, width, 4)) {
				if (y > textBottom - 60) {
					break;
				}
				g2d.drawString(wrapped, x, y);
				y += 17;
			}
			y += 4;
		}

		y = Math.max(y + 10, card.y + card.height - 150);
		sectionLabel(g2d, "LOCATION", x, y);
		y += 20;
		g2d.setFont(NeuUI.smallFont());
		g2d.setColor(MUTED);
		String location = candidate.file().getAbsolutePath();
		for (String wrapped : wrap(fm, location, width, 2)) {
			g2d.drawString(wrapped, x, y);
			y += 17;
		}
		g2d.setColor(DIM);
		g2d.drawString("Modified " + ago(candidate.modified()), x, y);

		int buttonY = card.y + card.height - 52;
		revealBounds = new Rectangle(x, buttonY, 96, 36);
		host.drawButton(g2d, revealBounds, "Reveal", false);
		if (!added) {
			int addWidth = 130;
			addOneBounds = new Rectangle(card.x + card.width - 18 - addWidth, buttonY, addWidth, 36);
			host.drawButton(g2d, addOneBounds, "Add this tool", true);
		}
		g2d.setClip(oldClip);
	}

	private static void sectionLabel(Graphics2D g2d, String label, int x, int y) {
		NeuUI.sectionLabel(g2d, label, x, y);
	}

	private void drawFooter(SettingsDisplay host, Graphics2D g2d, Rectangle area, int top) {
		NeuUI.divider(g2d, area.x, top, area.width);
		int buttonY = top + (FOOTER - 36) / 2;
		browseBounds = new Rectangle(area.x + PAD, buttonY, 184, 36);
		host.drawButton(g2d, browseBounds, "Browse for a file...", false);

		int count = checked.size();
		addBounds = new Rectangle(area.x + area.width - PAD - 150, buttonY, 150, 36);
		cancelBounds = new Rectangle(addBounds.x - 102, buttonY, 92, 36);
		host.drawButton(g2d, cancelBounds, "Cancel", false);
		String addLabel = count == 0 ? "Add tools" : "Add " + count + " tool" + (count == 1 ? "" : "s");
		if (count == 0) {
			NeuUI.button(g2d, addBounds, addLabel, null, NeuUI.ButtonStyle.PRIMARY, 0f, false);
		} else {
			host.drawButton(g2d, addBounds, addLabel, true);
		}

		String status = scanning ? "Scanning... " + scanned.size() + " graphs found"
				: "Click to select, double-click to add. Enter adds, Esc goes back.";
		g2d.setFont(NeuUI.smallFont());
		g2d.setColor(MUTED);
		int statusX = browseBounds.x + browseBounds.width + 16;
		if (scanning) {
			NeuUI.spinner(g2d, statusX + 7, buttonY + 18, 6);
			statusX += 22;
		}
		g2d.drawString(clip(g2d.getFontMetrics(), status, cancelBounds.x - 16 - statusX), statusX,
				NeuUI.baseline(g2d.getFontMetrics(), buttonY + 18));
	}

	// ---------------------------------------------------------------- input

	@Override
	public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
		if (cancelBounds.contains(local.x, local.y)) {
			host.closeOverlay();
			return;
		}
		if (addBounds.contains(local.x, local.y)) {
			addChecked(host);
			return;
		}
		if (browseBounds.contains(local.x, local.y)) {
			host.clearEditorFocus();
			browse(host);
			host.focusEditor(search);
			return;
		}
		if (search.bounds().contains(local.x, local.y)) {
			host.focusEditor(search, (int) local.x);
			return;
		}
		Candidate current = focused();
		if (current != null) {
			TextEditor name = nameEditors.get(current.key());
			if (name != null && name.bounds().contains(local.x, local.y) && !isAdded(current)) {
				host.focusEditor(name, (int) local.x);
				return;
			}
			if (addOneBounds.contains(local.x, local.y)) {
				add(host, List.of(current));
				return;
			}
			if (revealBounds.contains(local.x, local.y)) {
				reveal(current.file());
				return;
			}
		}
		for (ChipHit hit : chipHits) {
			if (hit.bounds().contains(local.x, local.y)) {
				filter = hit.source();
				scrollOffset = 0;
				return;
			}
		}
		if (listBounds.contains(local.x, local.y)) {
			for (RowHit hit : rowHits) {
				if (!hit.bounds().contains(local.x, local.y)) {
					continue;
				}
				Candidate candidate = hit.candidate();
				long now = System.currentTimeMillis();
				boolean doubleClick = candidate.key().equals(lastClickKey) && now - lastClickTime < 400L;
				lastClickKey = candidate.key();
				lastClickTime = now;
				focusedKey = candidate.key();
				if (isAdded(candidate)) {
					return;
				}
				if (doubleClick) {
					add(host, List.of(candidate));
					return;
				}
				toggle(candidate);
				host.focusEditor(search);
				return;
			}
		}
		host.focusEditor(search);
	}

	private void toggle(Candidate candidate) {
		if (!checked.remove(candidate.key())) {
			checked.add(candidate.key());
		}
	}

	@Override
	public void onScroll(SettingsDisplay host, int amount, Rectangle area) {
		if (listBounds.contains(host.localMouse())) {
			scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - amount * 34));
		}
	}

	@Override
	public boolean onKeyPressed(SettingsDisplay host, KeyEvent event) {
		switch (event.getKeyCode()) {
		case KeyEvent.VK_ESCAPE -> host.closeOverlay();
		case KeyEvent.VK_DOWN -> moveFocus(1);
		case KeyEvent.VK_UP -> moveFocus(-1);
		case KeyEvent.VK_ENTER -> {
			if (!checked.isEmpty()) {
				addChecked(host);
			} else if (focused() != null && !isAdded(focused())) {
				add(host, List.of(focused()));
			}
		}
		default -> {
			return false;
		}
		}
		return true;
	}

	private void moveFocus(int step) {
		List<Candidate> items = visible;
		if (items.isEmpty()) {
			return;
		}
		int index = -1;
		for (int i = 0; i < items.size(); i++) {
			if (items.get(i).key().equals(focusedKey)) {
				index = i;
				break;
			}
		}
		index = Math.max(0, Math.min(items.size() - 1, index + step));
		focusedKey = items.get(index).key();
		int rowTop = index * ROW_HEIGHT;
		if (rowTop < scrollOffset) {
			scrollOffset = rowTop;
		} else if (rowTop + ROW_HEIGHT > scrollOffset + listBounds.height - 8) {
			scrollOffset = rowTop + ROW_HEIGHT - listBounds.height + 8;
		}
	}

	// ---------------------------------------------------------------- actions

	private void addChecked(SettingsDisplay host) {
		List<Candidate> picked = new ArrayList<>();
		for (Candidate candidate : allCandidates()) {
			if (checked.contains(candidate.key()) && !isAdded(candidate)) {
				picked.add(candidate);
			}
		}
		if (!picked.isEmpty()) {
			add(host, picked);
		}
	}

	private void add(SettingsDisplay host, List<Candidate> picked) {
		List<NeuTools.Tool> tools = new ArrayList<>();
		for (Candidate candidate : picked) {
			tools.add(NeuTools.create(toolName(candidate), candidate.file().getAbsolutePath()));
		}
		onAdd.accept(tools);
		host.closeOverlay();
	}

	private void browse(SettingsDisplay host) {
		NeuFileChooser.multiple(host.graphicsPanel, "Select .neu Files to Use as Tools", NeuFiles.projects(),
				false, this::addBrowsed, "neu");
	}

	private void addBrowsed(List<File> files) {
		for (File file : files) {
			Candidate candidate = ToolCatalog.browsed(file.getAbsoluteFile());
			browsed.removeIf(existing -> existing.key().equals(candidate.key()));
			browsed.add(0, candidate);
			if (!isAdded(candidate)) {
				checked.add(candidate.key());
			}
			focusedKey = candidate.key();
		}
		filter = null;
		search.setValue("");
		scrollOffset = 0;
	}

	private static void reveal(File file) {
		FileBrowser.reveal(file);
	}

	// ---------------------------------------------------------------- text helpers

	private static String ago(long millis) {
		if (millis <= 0) {
			return "unknown";
		}
		long seconds = Math.max(0, (System.currentTimeMillis() - millis) / 1000);
		if (seconds < 60) {
			return "just now";
		}
		if (seconds < 3600) {
			return seconds / 60 + " min ago";
		}
		if (seconds < 86400) {
			return seconds / 3600 + " h ago";
		}
		if (seconds < 86400 * 14) {
			return seconds / 86400 + " d ago";
		}
		return DATE.format(Instant.ofEpochMilli(millis));
	}

	private static String clip(FontMetrics metrics, String text, int width) {
		if (metrics.stringWidth(text) <= width) {
			return text;
		}
		String suffix = "…";
		int end = text.length();
		while (end > 0 && metrics.stringWidth(text.substring(0, end) + suffix) > width) {
			end--;
		}
		return text.substring(0, end) + suffix;
	}

	/** Wraps on spaces, or anywhere for long paths, up to maxLines. */
	private static List<String> wrap(FontMetrics metrics, String text, int width, int maxLines) {
		List<String> lines = new ArrayList<>();
		String rest = text.replace('\n', ' ').trim();
		while (!rest.isEmpty() && lines.size() < maxLines) {
			if (metrics.stringWidth(rest) <= width) {
				lines.add(rest);
				return lines;
			}
			int end = rest.length();
			while (end > 1 && metrics.stringWidth(rest.substring(0, end)) > width) {
				end--;
			}
			int space = rest.lastIndexOf(' ', end);
			int slash = rest.lastIndexOf(File.separatorChar, end - 1);
			int breakAt = space > end / 2 ? space : slash > end / 2 ? slash + 1 : end;
			if (lines.size() == maxLines - 1) {
				lines.add(clip(metrics, rest, width));
				return lines;
			}
			lines.add(rest.substring(0, breakAt).trim());
			rest = rest.substring(breakAt).trim();
		}
		return lines;
	}
}
