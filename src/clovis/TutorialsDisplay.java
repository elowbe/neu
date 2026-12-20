package clovis;

import java.awt.BasicStroke;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Shape;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.jinteractive.math.Vector2D;
import com.neoloom.main.Neu;
import com.neoloom.gui.NeuUI;

/** Catalog of guided tutorials, grouped by complexity and completion state. */
public final class TutorialsDisplay extends TutorialWindowDisplay {
	private static final long serialVersionUID = 1L;
	private static final int WIDTH = 1000;
	private static final int HEIGHT = 700;
	private static final int SUMMARY_TOP = HEADER_HEIGHT + 8;
	private static final int SUMMARY_HEIGHT = 72;
	private static final int VIEWPORT_TOP = SUMMARY_TOP + SUMMARY_HEIGHT + 52;
	private static final int CARD_HEIGHT = 84;

	private record TutorialHit(Rectangle bounds, TutorialManager.TutorialInfo tutorial) {
	}

	private record TopicHit(Rectangle bounds, TutorialManager.Subcategory topic) {}

	private final TutorialManager manager;
	private volatile List<TopicHit> topicHits = List.of();
	private TutorialManager.Subcategory filter;
	private final Set<String> completedIds;
	private final Rectangle closeButtonBounds = new Rectangle();
	private volatile List<TutorialHit> tutorialHits = List.of();
	private int scrollOffset;
	private int maxScrollOffset;

	TutorialsDisplay(Neu neu, TutorialManager manager) {
		super(neu, WIDTH, HEIGHT, "Tutorials");
		this.manager = manager;
		// Launching any lesson closes this window. Read progress once when it opens.
		completedIds = manager.completedIds();
	}

	@Override
	protected void drawWindowContents(Graphics2D graphics) {
		drawSummary(graphics);
		drawTopics(graphics);
		Rectangle viewport = new Rectangle(PADDING, VIEWPORT_TOP, WIDTH - PADDING * 2,
				HEIGHT - VIEWPORT_TOP - FOOTER_HEIGHT - 12);
		List<TutorialHit> newHits = new ArrayList<>();
		Shape oldClip = graphics.getClip();
		graphics.clip(viewport);
		int y = viewport.y - scrollOffset;
		for (TutorialManager.Complexity complexity : TutorialManager.Complexity.values()) {
			List<TutorialManager.TutorialInfo> tutorials = manager.tutorials().stream()
					.filter(info -> info.complexity() == complexity && (filter == null || filter == info.subcategory())).toList();
			if (tutorials.isEmpty()) continue;
			y = drawComplexityHeader(graphics, complexity, tutorials.size(), viewport.x, y, viewport.width);
			for (TutorialManager.Subcategory subcategory : TutorialManager.Subcategory.values()) {
				List<TutorialManager.TutorialInfo> section = tutorials.stream()
						.filter(info -> info.subcategory() == subcategory).toList();
				if (section.isEmpty()) {
					continue;
				}
				if (filter == null) {
					y = drawSubcategoryHeader(graphics, subcategory, section.size(), viewport.x, y, viewport.width);
				}
				for (TutorialManager.TutorialInfo tutorial : section) {
					Rectangle card = new Rectangle(viewport.x, y, viewport.width, CARD_HEIGHT);
					if (card.intersects(viewport)) {
						drawTutorialCard(graphics, tutorial, card);
						newHits.add(new TutorialHit(card.intersection(viewport), tutorial));
						registerButton(card.intersection(viewport));
					}
					y += CARD_HEIGHT + 2;
				}
				y += 10;
			}
			y += 20;
		}
		graphics.setClip(oldClip);
		tutorialHits = List.copyOf(newHits);
		maxScrollOffset = Math.max(0, y + scrollOffset - viewport.y - viewport.height);
		scrollOffset = Math.max(0, Math.min(maxScrollOffset, scrollOffset));
		drawScrollIndicator(graphics, viewport);

		drawFooterLine(graphics);
		int footerY = HEIGHT - FOOTER_HEIGHT + 11;
		closeButtonBounds.setBounds(WIDTH - PADDING - 92, footerY, 92, 32);
		graphics.setFont(NeuUI.smallFont());
		graphics.setColor(MUTED);
		graphics.drawString("Replay the workspace tour from Help → Take the Clovis Tour.", PADDING, footerY + 20);
		drawButton(graphics, closeButtonBounds, "Close", false, true);
	}

	private void drawSummary(Graphics2D graphics) {
		Rectangle summary = new Rectangle(PADDING, SUMMARY_TOP, WIDTH - PADDING * 2, SUMMARY_HEIGHT);
		NeuUI.divider(graphics, 0, summary.y + summary.height, WIDTH);
		Rectangle portrait = new Rectangle(summary.x + 12, summary.y + 10, 52, 52);
		drawImage(graphics, Clovis.loadImage(), portrait);
		graphics.setFont(Neu.font_small_bold.deriveFont(14f));
		graphics.setColor(TEXT);
		graphics.drawString("Learn Neu with Clovis", summary.x + 80, summary.y + 30);
		graphics.setFont(NeuUI.smallFont());
		graphics.setColor(MUTED);
		graphics.drawString("Start with Hello World or pick a topic to follow it across skill levels.",
				summary.x + 80, summary.y + 52);

		int complete = completedIds.size();
		int total = manager.tutorials().size();
		String progress = complete + " of " + total + " completed";
		graphics.setFont(Neu.font_small_bold);
		FontMetrics metrics = graphics.getFontMetrics();
		int progressX = summary.x + summary.width - metrics.stringWidth(progress) - 22;
		graphics.setColor(complete == total && total > 0 ? SUCCESS : ACCENT);
		graphics.drawString(progress, progressX, summary.y + 30);
		int barWidth = 180;
		int barX = summary.x + summary.width - barWidth - 22;
		int barY = summary.y + 43;
		NeuUI.progress(graphics, new Rectangle(barX, barY, barWidth, 5),
				total == 0 ? 0f : (float) complete / total, complete == total ? SUCCESS : ACCENT);
	}

	private int drawComplexityHeader(Graphics2D graphics, TutorialManager.Complexity complexity, int count,
			int x, int y, int width) {
		graphics.setFont(NeuUI.labelFont());
		graphics.setColor(ACCENT);
		graphics.drawString(complexity.label().toUpperCase(), x + 4, y + 16);
		graphics.setFont(NeuUI.smallFont());
		graphics.setColor(MUTED);
		String countLabel = count == 1 ? "1 tutorial" : count + " tutorials";
		graphics.drawString(complexity.description() + "  •  " + countLabel, x + 4, y + 37);
		graphics.setColor(BORDER);
		graphics.drawLine(x, y + 49, x + width, y + 49);
		return y + 62;
	}

	private int drawSubcategoryHeader(Graphics2D graphics, TutorialManager.Subcategory subcategory, int count,
			int x, int y, int width) {
		graphics.setColor(BORDER);
		graphics.fillRoundRect(x + 4, y + 5, 4, 34, 4, 4);
		graphics.setFont(Neu.font_bold.deriveFont(14f));
		graphics.setColor(TEXT);
		graphics.drawString(subcategory.label(), x + 18, y + 20);
		graphics.setFont(Neu.font_small.deriveFont(11f));
		graphics.setColor(DIM);
		graphics.drawString(subcategory.description(), x + 18, y + 38);
		String countLabel = count == 1 ? "1 tutorial" : count + " tutorials";
		FontMetrics metrics = graphics.getFontMetrics();
		graphics.drawString(countLabel, x + width - metrics.stringWidth(countLabel) - 8, y + 27);
		return y + 50;
	}

	private void drawTopics(Graphics2D g) {
		List<TopicHit> hits = new ArrayList<>();
		FontMetrics metrics = g.getFontMetrics(NeuUI.buttonFont());
		int x = PADDING;
		Point mouse = localMouse();
		var topics = TutorialManager.Subcategory.values();
		for (int i = -1; i < topics.length; i++) {
			var topic = i < 0 ? null : topics[i];
			String label = switch (topic) {
			case null -> "All topics";
			case GETTING_STARTED -> "Basics";
			case TEXT_PROCESSING -> "Text";
			default -> topic.label();
			};
			Rectangle bounds = new Rectangle(x, VIEWPORT_TOP - 43, metrics.stringWidth(label) + 24, 30);
			if (filter == topic) NeuUI.selection(g, bounds, 1f, false);
			NeuUI.button(g, bounds, label, NeuUI.ButtonStyle.GHOST, bounds.contains(mouse) ? 1f : 0f);
			registerButton(bounds);
			hits.add(new TopicHit(bounds, topic));
			x += bounds.width + 5;
		}
		topicHits = List.copyOf(hits);
	}

	private void drawTutorialCard(Graphics2D graphics, TutorialManager.TutorialInfo tutorial, Rectangle card) {
		boolean hovered = card.contains(localMouse());
		NeuUI.hoverFill(graphics, card, hovered ? 1f : 0f);
		NeuUI.divider(graphics, card.x, card.y + card.height, card.width);

		boolean completed = completedIds.contains(tutorial.id());
		int iconX = card.x + 20;
		int iconY = card.y + 29;
		java.awt.Stroke previous = graphics.getStroke();
		graphics.setStroke(new BasicStroke(1.5f));
		graphics.setColor(completed ? SUCCESS : BORDER);
		graphics.drawOval(iconX, iconY, 24, 24);
		if (completed) {
			graphics.drawLine(iconX + 6, iconY + 12, iconX + 11, iconY + 17);
			graphics.drawLine(iconX + 11, iconY + 17, iconX + 19, iconY + 7);
		}

		graphics.setStroke(previous);
		int textX = card.x + 62;
		graphics.setFont(Neu.font_small_bold.deriveFont(14f));
		graphics.setColor(TEXT);
		graphics.drawString(NeuUI.fit(graphics.getFontMetrics(), tutorial.title(), card.width - 230), textX, card.y + 24);
		graphics.setFont(NeuUI.smallFont());
		graphics.setColor(MUTED);
		graphics.drawString(clipText(graphics.getFontMetrics(), tutorial.description(), card.width - 230),
				textX, card.y + 45);
		graphics.setFont(NeuUI.labelFont());
		graphics.setColor(DIM);
		graphics.drawString(tutorial.duration() + "  •  " + tutorial.stepCount() + " steps", textX, card.y + 65);

		Rectangle action = new Rectangle(card.x + card.width - 142, card.y + 26, 118, 32);
		NeuUI.button(graphics, action, completed ? "Replay" : "Start",
				hovered ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.SECONDARY, hovered ? 1f : 0f);
		if (completed) {
			graphics.setFont(Neu.font_small_bold.deriveFont(10f));
			graphics.setColor(SUCCESS);
			graphics.drawString("COMPLETED", action.x + 25, action.y - 5);
		}
	}

	private void drawScrollIndicator(Graphics2D graphics, Rectangle viewport) {
		NeuUI.scrollThumb(graphics, WIDTH - 10, viewport.y, viewport.height,
				viewport.height + maxScrollOffset, scrollOffset);
	}

	@Override
	protected void onWindowMouseDown(java.awt.Point local) {
		if (closeButtonBounds.contains(local)) {
			destroy();
			return;
		}
		for (TopicHit hit : topicHits) {
			if (hit.bounds().contains(local)) {
				filter = hit.topic();
				scrollOffset = 0;
				tutorialHits = List.of();
				return;
			}
		}
		for (TutorialHit hit : tutorialHits) {
			if (hit.bounds().contains(local)) {
				destroy();
				manager.startTutorial(hit.tutorial().id());
				return;
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		Vector2D local = mouse.sub(bounds.position);
		Rectangle viewport = new Rectangle(PADDING, VIEWPORT_TOP, WIDTH - PADDING * 2,
				HEIGHT - VIEWPORT_TOP - FOOTER_HEIGHT - 12);
		if (viewport.contains(local.x, local.y)) {
			scrollOffset = Math.max(0, Math.min(maxScrollOffset, scrollOffset - amount * 36));
		}
	}
}
