package com.neoloom.gui;

import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;

import com.neoloom.mcp.AgentTodos;

/** Pinned above the composer. Only the rows scroll when space is tight. */
final class AgentChecklist {
	private static final int HEADER = 42;
	private static final int ROW = 24;
	private static final int GAP = 6;
	private static final int PAD = 12;

	final AgentTodos todos = new AgentTodos();
	final Rectangle bounds = new Rectangle();
	private AgentTodos.Snapshot progress;
	private boolean expanded;
	private int firstRow;
	private int visibleRows;

	/** Reserve one row even when folded so opening it never moves the input. */
	int minimumSpace() {
		return todos.snapshot() == null ? 0 : GAP + HEADER + ROW + GAP;
	}

	void toggle() {
		expanded = !expanded;
		firstRow = 0;
	}

	void scroll(int amount) {
		if (visibleRows > 0) {
			firstRow = Math.clamp(firstRow - amount, 0, progress.items().size() - visibleRows);
		}
	}

	void layout(Rectangle composer, int top) {
		AgentTodos.Snapshot next = todos.snapshot();
		int bottom = composer.y - GAP;
		int available = bottom - top;
		if (next == null || available < HEADER) {
			bounds.setBounds(0, 0, 0, 0);
			return;
		}
		int count = next.items().size();
		int rows = expanded ? Math.min(count, Math.max(0, (available - HEADER - GAP) / ROW)) : 0;
		if (rows > 0 && (progress != next || rows != visibleRows)) {
			// Keep the current task in view as work advances, without overriding manual scrolling.
			int current = Math.min(next.completed(), count - 1);
			firstRow = Math.clamp(firstRow, Math.max(0, current - rows + 1), Math.min(current, count - rows));
		}
		progress = next;
		visibleRows = rows;
		int height = HEADER + (rows > 0 ? rows * ROW + GAP : 0);
		bounds.setBounds(composer.x, bottom - height, composer.width, height);
	}

	void draw(Graphics2D g, ChatMarkdown.Theme theme, boolean running, int mx, int my) {
		if (bounds.isEmpty()) return;
		boolean hover = bounds.contains(mx, my);
		g.setColor(hover ? NeuUI.HOVER : NeuUI.SURFACE);
		g.fillRoundRect(bounds.x, bounds.y, bounds.width, bounds.height, 14, 14);

		int x = bounds.x + PAD;
		int right = bounds.x + bounds.width - PAD;
		int cy = bounds.y + 16;
		Color color = progress.done() ? NeuUI.SUCCESS : running ? NeuUI.INFO : NeuUI.MUTED;
		AIChatDisplay.drawDisclosure(g, x + 6, cy, expanded, hover ? NeuUI.TEXT : NeuUI.MUTED);
		g.setFont(theme.bold);
		FontMetrics fm = g.getFontMetrics();
		String percent = Math.round(progress.fraction() * 100) + "%";
		int percentX = right - fm.stringWidth(percent);
		g.setColor(color);
		g.drawString(percent, percentX, NeuUI.baseline(fm, cy));
		g.setColor(NeuUI.TEXT);
		g.drawString(ChatMarkdown.ellipsize(fm, summary(running), percentX - x - 32), x + 20, NeuUI.baseline(fm, cy));
		NeuUI.progress(g, new Rectangle(x, bounds.y + 30, right - x, 4), progress.fraction(), color);

		for (int row = 0; row < visibleRows; row++) {
			int index = firstRow + row;
			int y = bounds.y + HEADER + row * ROW + ROW / 2;
			boolean done = index < progress.completed();
			boolean current = running && index == progress.completed();
			g.setColor(done ? NeuUI.SUCCESS : current ? NeuUI.INFO : NeuUI.GHOST);
			g.drawOval(x, y - 7, 14, 14);
			if (done) AIChatDisplay.drawCheck(g, x + 7, y, NeuUI.SUCCESS);
			if (current) g.fillOval(x + 4, y - 3, 6, 6);
			g.setFont(current ? theme.bold : theme.body);
			g.setColor(current ? NeuUI.TEXT : NeuUI.MUTED);
			fm = g.getFontMetrics();
			String label = ChatMarkdown.ellipsize(fm, progress.items().get(index), right - x - 28);
			g.drawString(label, x + 24, NeuUI.baseline(fm, y));
		}
		int count = progress.items().size();
		if (visibleRows > 0 && visibleRows < count) {
			int track = visibleRows * ROW;
			int thumb = Math.max(8, visibleRows * track / count);
			int offset = firstRow * (track - thumb) / (count - visibleRows);
			g.setColor(NeuUI.DIM);
			g.fillRoundRect(right + 4, bounds.y + HEADER + offset, 3, thumb, 3, 3);
		}
	}

	String summary(boolean running) {
		if (progress.done()) return "All tasks complete";
		if (running && visibleRows == 0) return progress.items().get(progress.completed());
		return progress.completed() + " of " + progress.items().size() + " tasks complete";
	}
}
