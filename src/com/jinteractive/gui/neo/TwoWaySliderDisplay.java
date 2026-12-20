package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.awt.RenderingHints;
import java.util.function.Consumer;

import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.gui.borders.LabelBorder;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/**
 * A range slider with independent start and end handles.
 */
public class TwoWaySliderDisplay extends Display implements ValuableDisplay {
	private static final long serialVersionUID = 1L;

	private static final int PADDING = 12;
	private static final int TRACK_HEIGHT = 10;
	private static final int HANDLE_WIDTH = 14;
	private static final int HANDLE_HEIGHT = 28;

	private static final Color BACKGROUND = NeoTheme.BACKGROUND;
	private static final Color TRACK_BACKGROUND = NeoTheme.BORDER;
	private static final Color OUTLINE = NeoTheme.BORDER;
	private static final Color DEFAULT_SELECTION = NeoTheme.ACCENT;
	private static final Color DEFAULT_HANDLE = NeoTheme.TEXT;

	private enum DragTarget {
		NONE, START, END
	}

	public static class RangeValue {
		public final double start;
		public final double end;

		public RangeValue(double start, double end) {
			this.start = start;
			this.end = end;
		}
	}

	private final Rectangle trackBounds = new Rectangle();
	private final Rectangle clickBounds = new Rectangle();
	private final Rectangle startHandleBounds = new Rectangle();
	private final Rectangle endHandleBounds = new Rectangle();

	private String label = "";
	private double min = 0.0;
	private double max = 1.0;
	private double start = 0.25;
	private double end = 0.75;
	private double minGap = 0.0;

	private Color selectionColor = DEFAULT_SELECTION;
	private Color handleColor = DEFAULT_HANDLE;
	private DragTarget dragTarget = DragTarget.NONE;
	private Consumer<RangeValue> rangeChangedListener;

	public TwoWaySliderDisplay(GraphicsPanel panel, Camera camera, Box bounds) {
		super(panel, camera, bounds);
		focusable = true;
		hoverable = true;
	}

	public void setLabel(String label) {
		this.label = label != null ? label : "";
	}

	public void setRangeBounds(double min, double max) {
		if (max < min) {
			double tmp = min;
			min = max;
			max = tmp;
		}
		this.min = min;
		this.max = max;
		setRangeInternal(start, end, false);
	}

	public void setMinimumGap(double minGap) {
		this.minGap = Math.max(0.0, minGap);
		setRangeInternal(start, end, false);
	}

	public void setSelectionColor(Color color) {
		if (color != null) {
			this.selectionColor = color;
		}
	}

	public void setHandleColor(Color color) {
		if (color != null) {
			this.handleColor = color;
		}
	}

	public void setOnRangeChanged(Consumer<RangeValue> listener) {
		this.rangeChangedListener = listener;
	}

	public RangeValue getRange() {
		return new RangeValue(start, end);
	}

	public void setRange(double start, double end) {
		setRangeInternal(start, end, true);
	}

	private void setRangeInternal(double newStart, double newEnd, boolean notify) {
		if (newStart > newEnd) {
			double tmp = newStart;
			newStart = newEnd;
			newEnd = tmp;
		}

		double gap = Math.min(minGap, Math.max(0.0, max - min));
		double clampedStart = clamp(newStart, min, max);
		double clampedEnd = clamp(newEnd, min, max);

		if (clampedEnd - clampedStart < gap) {
			clampedEnd = clamp(clampedStart + gap, min, max);
			clampedStart = clamp(clampedEnd - gap, min, max);
		}

		boolean changed = Math.abs(start - clampedStart) > 0.000001 || Math.abs(end - clampedEnd) > 0.000001;
		start = clampedStart;
		end = clampedEnd;

		if (notify && changed) {
			notifyRangeChanged();
		}
	}

	private void notifyRangeChanged() {
		if (rangeChangedListener != null) {
			rangeChangedListener.accept(getRange());
		}
	}

	private void updateLayout() {
		int width = Math.max(1, (int) bounds.size.x);
		int height = Math.max(1, (int) bounds.size.y);
		int trackY = Math.max(0, (height - TRACK_HEIGHT) / 2);
		int trackX = PADDING + HANDLE_WIDTH / 2;
		int trackW = Math.max(1, width - (PADDING + HANDLE_WIDTH / 2) * 2);

		trackBounds.setBounds(trackX, trackY, trackW, TRACK_HEIGHT);
		clickBounds.setBounds(trackX - HANDLE_WIDTH, trackY - HANDLE_HEIGHT / 2, trackW + HANDLE_WIDTH * 2,
				HANDLE_HEIGHT * 2);

		int startX = valueToX(start);
		int endX = valueToX(end);
		int handleY = trackY + TRACK_HEIGHT / 2 - HANDLE_HEIGHT / 2;
		startHandleBounds.setBounds(startX - HANDLE_WIDTH / 2, handleY, HANDLE_WIDTH, HANDLE_HEIGHT);
		endHandleBounds.setBounds(endX - HANDLE_WIDTH / 2, handleY, HANDLE_WIDTH, HANDLE_HEIGHT);
	}

	@Override
	public void draw(Graphics2D g2d) {
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		updateLayout();

		int width = Math.max(1, (int) bounds.size.x);
		int height = Math.max(1, (int) bounds.size.y);

		LabelBorder.apply(this, label);
		g2d.setColor(BACKGROUND);
		g2d.fillRoundRect(0, 0, width, height, NeoTheme.RADIUS, NeoTheme.RADIUS);
		Stroke oldStroke = g2d.getStroke();
		g2d.setStroke(NeoTheme.BORDER_STROKE);
		g2d.setColor(isHovered() && isEnabled() ? NeoTheme.ACCENT : OUTLINE);
		g2d.drawRoundRect(1, 1, width - 2, height - 2, NeoTheme.RADIUS, NeoTheme.RADIUS);
		g2d.setStroke(oldStroke);
		drawTrack(g2d);
		drawRangeText(g2d);
	}

	private void drawTrack(Graphics2D g2d) {
		g2d.setColor(TRACK_BACKGROUND);
		g2d.fillRoundRect(trackBounds.x, trackBounds.y, trackBounds.width, trackBounds.height, TRACK_HEIGHT,
				TRACK_HEIGHT);

		int startX = valueToX(start);
		int endX = valueToX(end);
		g2d.setColor(selectionColor);
		g2d.fillRoundRect(startX, trackBounds.y, Math.max(1, endX - startX), trackBounds.height, TRACK_HEIGHT,
				TRACK_HEIGHT);

		drawHandle(g2d, startHandleBounds, "S", dragTarget == DragTarget.START);
		drawHandle(g2d, endHandleBounds, "E", dragTarget == DragTarget.END);
	}

	private void drawHandle(Graphics2D g2d, Rectangle rect, String text, boolean active) {
		g2d.setColor(active ? selectionColor.brighter() : handleColor);
		g2d.fillRoundRect(rect.x, rect.y, rect.width, rect.height, 6, 6);
		g2d.setColor(OUTLINE);
		g2d.setStroke(new BasicStroke(active ? 2f : 1f));
		g2d.drawRoundRect(rect.x, rect.y, rect.width, rect.height, 6, 6);

		g2d.setColor(NeoTheme.BACKGROUND);
		drawCenteredText(g2d, text, rect, Fonts.FONT_SMALL);
	}

	private void drawRangeText(Graphics2D g2d) {
		String text = formatValue(start) + " - " + formatValue(end);
		g2d.setFont(Fonts.FONT_SMALL);
		FontMetrics fm = g2d.getFontMetrics();
		g2d.setColor(NeoTheme.MUTED);
		g2d.drawString(text, Math.max(PADDING, (int) bounds.size.x - PADDING - fm.stringWidth(text)),
				Math.max(Fonts.FONT_SMALL.getSize() + 2, (int) bounds.size.y - 6));
	}

	private void drawCenteredText(Graphics2D g2d, String text, Rectangle rect, Font font) {
		Font previous = g2d.getFont();
		g2d.setFont(font);
		FontMetrics fm = g2d.getFontMetrics();
		int x = rect.x + (rect.width - fm.stringWidth(text)) / 2;
		int y = rect.y + (rect.height + fm.getAscent()) / 2 - 2;
		g2d.drawString(text, x, y);
		g2d.setFont(previous);
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (button != ButtonType.LEFT || !isEnabled()) {
			return;
		}
		updateLayout();
		Vector2D local = mouse.sub(bounds.position);
		int mx = (int) local.x;
		int my = (int) local.y;

		if (startHandleBounds.contains(mx, my)) {
			dragTarget = DragTarget.START;
			return;
		}
		if (endHandleBounds.contains(mx, my)) {
			dragTarget = DragTarget.END;
			return;
		}
		if (clickBounds.contains(mx, my)) {
			double value = xToValue(mx);
			dragTarget = Math.abs(value - start) <= Math.abs(value - end) ? DragTarget.START : DragTarget.END;
			updateDraggedValue(value);
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		if (button == ButtonType.LEFT) {
			dragTarget = DragTarget.NONE;
		}
	}

	@Override
	public void think(Float delta) {
		if (dragTarget == DragTarget.NONE || getCamera() == null) {
			return;
		}
		Vector2D local = getCamera().getWorldMouse().sub(bounds.position);
		updateDraggedValue(xToValue(local.x));
	}

	private void updateDraggedValue(double value) {
		if (dragTarget == DragTarget.START) {
			setRangeInternal(value, end, true);
		} else if (dragTarget == DragTarget.END) {
			setRangeInternal(start, value, true);
		}
	}

	private int valueToX(double value) {
		double span = max - min;
		if (span <= 0.0) {
			return trackBounds.x;
		}
		double t = clamp((value - min) / span, 0.0, 1.0);
		return trackBounds.x + (int) Math.round(t * trackBounds.width);
	}

	private double xToValue(double x) {
		double t = clamp((x - trackBounds.x) / (double) Math.max(1, trackBounds.width), 0.0, 1.0);
		return min + t * (max - min);
	}

	private double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

	private String formatValue(double value) {
		if (Math.abs(value - Math.rint(value)) < 0.000001) {
			return Long.toString(Math.round(value));
		}
		return String.format("%.3f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
	}

	@Override
	public Object getValue() {
		JSONObject value = new JSONObject();
		value.put("start", start);
		value.put("end", end);
		return value;
	}

	@Override
	public void setValue(Object value) {
		if (value instanceof RangeValue) {
			RangeValue range = (RangeValue) value;
			setRange(range.start, range.end);
		} else if (value instanceof JSONObject) {
			JSONObject object = (JSONObject) value;
			setRange(object.optDouble("start", start), object.optDouble("end", end));
		}
	}

	@Override
	public void onFocus() {
		// TODO Auto-generated method stub
		
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		// TODO Auto-generated method stub
		
	}
}
