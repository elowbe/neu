package com.jinteractive.gui.neo.chat;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jinteractive.gui.neo.chat.ChatMarkdown.Block;
import com.jinteractive.gui.neo.chat.ChatMarkdown.CodeBlock;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Heading;
import com.jinteractive.gui.neo.chat.ChatMarkdown.ImageBlock;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Inline;
import com.jinteractive.gui.neo.chat.ChatMarkdown.ListBlock;
import com.jinteractive.gui.neo.chat.ChatMarkdown.ListItem;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Paragraph;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Quote;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Rule;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Table;

/**
 * Lays out parsed Markdown into positioned text fragments and decorations, then paints
 * them with plain Graphics2D calls. The layout also keeps a plain-text projection of the
 * document so callers can hit-test characters, select ranges and copy text.
 */
public final class ChatTextLayout {
	/** Supplies font metrics; normally {@code graphics::getFontMetrics}. */
	public interface Metrics {
		FontMetrics of(Font font);
	}

	/** Returns the natural size of an image URL, or {@code null} while it is unknown. */
	public interface ImageSizer {
		Dimension size(String url);
	}

	/** Paints an image region (the layout itself knows nothing about media loading). */
	public interface ImagePainter {
		void paint(Graphics2D graphics, ImageRegion region, float x, float y);
	}

	public static final class Style {
		public Font font;
		public Font mono;
		public Color text = Color.WHITE;
		public Color muted = new Color(0xA8A8A8);
		public Color link = new Color(0xFF5C94);
		public Color inlineCodeText = new Color(0xF2F2F2);
		public Color inlineCodeBackground = new Color(0x1E1E1E);
		public Color codeBackground = new Color(0x0D0D0D);
		public Color codeHeader = new Color(0x171717);
		public Color codeBorder = new Color(0x2A2A2A);
		public Color codeLabel = new Color(0x9A9A9A);
		public Color quoteBar = new Color(0x3A3A3A);
		public Color rule = new Color(0x2E2E2E);
		public Color tableBorder = new Color(0x2E2E2E);
		public Color tableHeader = new Color(0x141414);
		public Color checkbox = new Color(0x6A6A6A);
		public Color checkboxChecked = new Color(0xFF3277);
		public ChatSyntax.Palette syntax = new ChatSyntax.Palette();
		public float lineSpacing = 1.28f;
		public Color badgeBackground = new Color(0x26FF3277, true);
		public Color badgeBorder = new Color(0x6EFF3277, true);
		public Color badgeText = Color.WHITE;
		public Color badgeIcon = new Color(0xFF3277);
		public int maxImageHeight = 320;

		private final Map<Long, Font> fontCache = new HashMap<>();

		Font font(int style, float scale) {
			long key = ((long) style << 32) | Float.floatToIntBits(scale);
			Font cached = fontCache.get(key);
			if (cached != null) {
				return cached;
			}
			boolean code = (style & ChatMarkdown.CODE) != 0;
			Font base = code && mono != null ? mono : font;
			int awtStyle = Font.PLAIN;
			if ((style & ChatMarkdown.BOLD) != 0) {
				awtStyle |= Font.BOLD;
			}
			if ((style & ChatMarkdown.ITALIC) != 0) {
				awtStyle |= Font.ITALIC;
			}
			float size = font.getSize2D() * scale * (code ? 0.92f : 1f);
			Font derived = base.deriveFont(awtStyle, size);
			fontCache.put(key, derived);
			return derived;
		}

		public void invalidateFonts() {
			fontCache.clear();
		}
	}

	public static final class Frag {
		public String text;
		public Font font;
		public FontMetrics metrics;
		public Color color;
		public float x;
		public float baseline;
		public float top;
		public float height;
		public float width;
		public float padX;
		public int style;
		public String link;
		public int plainStart;
		public boolean marker;

		boolean blank() {
			return text.isBlank();
		}
	}

	public static final class Box {
		public static final int FILL = 0;
		public static final int STROKE = 1;
		public static final int LINE = 2;
		public static final int CHECKBOX = 3;
		public static final int LABEL = 4;
		public static final int DISC = 5;
		public static final int RING = 6;
		public static final int SQUARE = 7;

		public int kind;
		public float x;
		public float y;
		public float w;
		public float h;
		public float arc;
		public Color color;
		public boolean checked;
		public String label;
		public Font font;
	}

	public static final class CodeRegion {
		public float x;
		public float y;
		public float w;
		public float h;
		public float headerHeight;
		public String code;
		public String language;
		public boolean closed;
		public float copyX;
		public float copyY;
		public float copyW;
		public float copyH;

		public boolean copyContains(float px, float py) {
			return px >= copyX && px <= copyX + copyW && py >= copyY && py <= copyY + copyH;
		}
	}

	public static final class ImageRegion {
		public String url;
		public String alt;
		public float x;
		public float y;
		public float w;
		public float h;

		public boolean contains(float px, float py) {
			return px >= x && px <= x + w && py >= y && py <= y + h;
		}
	}

	private static final class Line {
		float top;
		float bottom;
		float left;
		float right;
		int firstFrag;
		int fragCount;
		int plainStart;
	}

	/** Per-paint state supplied by the owner. */
	public static final class DrawState {
		public int selectionStart = -1;
		public int selectionEnd = -1;
		public Color selection = new Color(0x66FF3277, true);
		public String hoverLink;
		public float mouseX = Float.NaN;
		public float mouseY = Float.NaN;
		public String copiedCode;
		public float visibleTop = Float.NEGATIVE_INFINITY;
		public float visibleBottom = Float.POSITIVE_INFINITY;
		public ImagePainter imagePainter;
		public Font labelFont;
		public Color copyHover = new Color(0x262626);
	}

	public final List<Frag> frags = new ArrayList<>();
	public final List<Box> boxes = new ArrayList<>();
	public final List<CodeRegion> codeRegions = new ArrayList<>();
	public final List<ImageRegion> images = new ArrayList<>();
	private final List<Line> lines = new ArrayList<>();
	private final StringBuilder plain = new StringBuilder();
	private float height;
	private float contentWidth;
	private Color badgeBackground;
	private Color badgeBorder;
	private Color badgeIcon;
	private final int width;

	private ChatTextLayout(int width) {
		this.width = width;
	}

	public float getHeight() {
		return height;
	}

	/** Rightmost painted extent, used to shrink-wrap chat bubbles. */
	public float getContentWidth() {
		return contentWidth;
	}

	public int getWidth() {
		return width;
	}

	public String getPlainText() {
		return plain.toString();
	}

	public int getPlainLength() {
		return plain.length();
	}

	public String substring(int start, int end) {
		int a = Math.max(0, Math.min(start, plain.length()));
		int b = Math.max(a, Math.min(end, plain.length()));
		return plain.substring(a, b);
	}

	// ------------------------------------------------------------------ build

	public static ChatTextLayout layout(List<Block> blocks, int width, Style style, Metrics metrics, ImageSizer sizer) {
		ChatTextLayout layout = new ChatTextLayout(Math.max(40, width));
		layout.badgeBackground = style.badgeBackground;
		layout.badgeBorder = style.badgeBorder;
		layout.badgeIcon = style.badgeIcon;
		Builder builder = new Builder(layout, style, metrics, sizer);
		builder.blocks(blocks, 0, layout.width, style.text, 0);
		while (layout.plain.length() > 0 && layout.plain.charAt(layout.plain.length() - 1) == '\n') {
			layout.plain.setLength(layout.plain.length() - 1);
		}
		layout.height = Math.max(0, builder.y);
		return layout;
	}

	private static final class Piece {
		final String text;
		final Font font;
		final FontMetrics metrics;
		final Color color;
		final int style;
		final String link;
		final boolean space;
		final boolean lineBreak;
		final float padX;

		Piece(String text, Font font, FontMetrics metrics, Color color, int style, String link, boolean space,
				boolean lineBreak, float padX) {
			this.text = text;
			this.font = font;
			this.metrics = metrics;
			this.color = color;
			this.style = style;
			this.link = link;
			this.space = space;
			this.lineBreak = lineBreak;
			this.padX = padX;
		}
	}

	private static final class Builder {
		final ChatTextLayout out;
		final Style style;
		final Metrics metrics;
		final ImageSizer sizer;
		final float baseSize;
		float y;

		Builder(ChatTextLayout out, Style style, Metrics metrics, ImageSizer sizer) {
			this.out = out;
			this.style = style;
			this.metrics = metrics;
			this.sizer = sizer;
			this.baseSize = style.font.getSize2D();
		}

		float blockGap() {
			return Math.round(baseSize * 0.8f);
		}

		void blocks(List<Block> blocks, float x, float w, Color color, int depth) {
			Block previous = null;
			for (Block block : blocks) {
				if (previous != null) {
					y += gapBetween(previous, block, depth);
				}
				block(block, x, w, color, depth);
				previous = block;
			}
		}

		float gapBetween(Block previous, Block next, int depth) {
			if (next instanceof Heading) {
				return blockGap() * (((Heading) next).level <= 2 ? 1.5f : 1.2f);
			}
			if (previous instanceof Heading) {
				return blockGap() * 0.55f;
			}
			if (depth > 0 && (previous instanceof Paragraph && next instanceof ListBlock)) {
				return blockGap() * 0.35f;
			}
			return blockGap();
		}

		void block(Block block, float x, float w, Color color, int depth) {
			if (block instanceof Paragraph) {
				flow(((Paragraph) block).inlines, x, w, 1f, 0, color, Table.LEFT);
				endBlock();
			} else if (block instanceof Heading) {
				Heading heading = (Heading) block;
				float[] scales = { 1.5f, 1.3f, 1.15f, 1.05f, 1f, 0.95f };
				float scale = scales[Math.max(0, Math.min(5, heading.level - 1))];
				flow(heading.inlines, x, w, scale, ChatMarkdown.BOLD, color, Table.LEFT);
				endBlock();
			} else if (block instanceof CodeBlock) {
				code((CodeBlock) block, x, w);
			} else if (block instanceof ListBlock) {
				list((ListBlock) block, x, w, color, depth);
			} else if (block instanceof Quote) {
				float top = y;
				blocks(((Quote) block).blocks, x + 16, w - 16, style.muted, depth + 1);
				Box bar = new Box();
				bar.kind = Box.FILL;
				bar.x = x;
				bar.y = top;
				bar.w = 3;
				bar.h = Math.max(4, y - top);
				bar.arc = 3;
				bar.color = style.quoteBar;
				out.boxes.add(bar);
				endBlock();
			} else if (block instanceof Table) {
				table((Table) block, x, w);
			} else if (block instanceof Rule) {
				y += 4;
				Box line = new Box();
				line.kind = Box.LINE;
				line.x = x;
				line.y = y;
				line.w = w;
				line.color = style.rule;
				out.boxes.add(line);
				y += 5;
				extend(x + w);
			} else if (block instanceof ImageBlock) {
				image((ImageBlock) block, x, w);
			}
		}

		void endBlock() {
			int length = out.plain.length();
			if (length > 0 && out.plain.charAt(length - 1) != '\n') {
				out.plain.append('\n');
			}
			out.plain.append('\n');
		}

		void extend(float right) {
			out.contentWidth = Math.max(out.contentWidth, right);
		}

		// -------------------------------------------------------------- inline flow

		void flow(List<Inline> inlines, float x, float w, float scale, int extraStyle, Color color, int align) {
			List<Piece> pieces = new ArrayList<>();
			for (Inline inline : inlines) {
				if (inline.lineBreak) {
					pieces.add(new Piece("\n", null, null, null, 0, null, false, true, 0));
					continue;
				}
				int pieceStyle = inline.style | extraStyle;
				Font font = style.font(pieceStyle, scale);
				FontMetrics fm = metrics.of(font);
				boolean code = (pieceStyle & ChatMarkdown.CODE) != 0;
				Color pieceColor = inline.link != null ? style.link : code ? style.inlineCodeText : color;
				String text = inline.image ? (inline.text.isEmpty() ? "image" : inline.text) : inline.text;
				if ((pieceStyle & ChatMarkdown.BADGE) != 0) {
					Font plainFont = style.font(0, scale);
					pieces.add(new Piece(inline.link, plainFont, metrics.of(plainFont), style.badgeText, ChatMarkdown.BADGE,
							inline.link, false, false, 0));
					continue;
				}
				if (code) {
					pieces.add(new Piece(text, font, fm, pieceColor, pieceStyle, inline.link, false, false, 4));
					continue;
				}
				int start = 0;
				for (int i = 1; i <= text.length(); i++) {
					boolean boundary = i == text.length()
							|| Character.isWhitespace(text.charAt(i)) != Character.isWhitespace(text.charAt(i - 1));
					if (boundary) {
						String part = text.substring(start, i);
						pieces.add(new Piece(part, font, fm, pieceColor, pieceStyle, inline.link, part.isBlank(), false,
								0));
						start = i;
					}
				}
			}
			FontMetrics baseMetrics = metrics.of(style.font(extraStyle, scale));
			LineBuilder line = new LineBuilder(x, w, align, baseMetrics);
			for (Piece piece : pieces) {
				if (piece.lineBreak) {
					line.finish();
					out.plain.append('\n');
					continue;
				}
				if (piece.space) {
					if (line.isEmpty() && line.wrapped) {
						out.plain.append(piece.text);
						continue;
					}
					line.add(piece, piece.text, piece.metrics.stringWidth(piece.text));
					continue;
				}
				if ((piece.style & ChatMarkdown.BADGE) != 0) {
					float badgeWidth = ChatBadge.width(piece.metrics, piece.link);
					if (line.cursor + badgeWidth > w && line.cursor > 0) {
						line.wrap();
					}
					line.add(piece, ChatBadge.label(piece.link), badgeWidth);
					continue;
				}
				float pieceWidth = piece.metrics.stringWidth(piece.text) + piece.padX * 2;
				if (line.cursor + pieceWidth > w && line.cursor > 0) {
					line.wrap();
				}
				if (pieceWidth <= w) {
					line.add(piece, piece.text, pieceWidth);
					continue;
				}
				// Hard-break words wider than the line (long URLs, CJK runs, hashes).
				String remaining = piece.text;
				while (!remaining.isEmpty()) {
					float available = w - line.cursor - piece.padX * 2;
					int count = fitCount(remaining, piece.metrics, available);
					if (count == 0) {
						if (line.cursor > 0) {
							line.wrap();
							continue;
						}
						count = 1;
					}
					String chunk = remaining.substring(0, count);
					line.add(piece, chunk, piece.metrics.stringWidth(chunk) + piece.padX * 2);
					remaining = remaining.substring(count);
					if (!remaining.isEmpty()) {
						line.wrap();
					}
				}
			}
			line.finish();
		}

		int fitCount(String text, FontMetrics fm, float available) {
			int count = 0;
			float used = 0;
			while (count < text.length()) {
				int cp = text.codePointAt(count);
				int chars = Character.charCount(cp);
				float advance = fm.stringWidth(text.substring(count, count + chars));
				if (used + advance > available) {
					break;
				}
				used += advance;
				count += chars;
			}
			return count;
		}

		final class LineBuilder {
			final float x;
			final float w;
			final int align;
			final FontMetrics baseMetrics;
			final List<Frag> current = new ArrayList<>();
			float cursor;
			boolean wrapped;
			int linePlainStart = out.plain.length();

			LineBuilder(float x, float w, int align, FontMetrics baseMetrics) {
				this.x = x;
				this.w = w;
				this.align = align;
				this.baseMetrics = baseMetrics;
			}

			boolean isEmpty() {
				return current.isEmpty();
			}

			void add(Piece piece, String text, float pieceWidth) {
				Frag frag = new Frag();
				frag.text = text;
				frag.font = piece.font;
				frag.metrics = piece.metrics;
				frag.color = piece.color;
				frag.style = piece.style;
				frag.link = piece.link;
				frag.padX = piece.padX;
				frag.x = x + cursor;
				frag.width = pieceWidth;
				frag.plainStart = out.plain.length();
				out.plain.append(text);
				current.add(frag);
				cursor += pieceWidth;
			}

			void wrap() {
				while (!current.isEmpty() && current.get(current.size() - 1).blank()) {
					Frag dropped = current.remove(current.size() - 1);
					cursor -= dropped.width;
				}
				emit();
				wrapped = true;
			}

			void finish() {
				while (!current.isEmpty() && current.get(current.size() - 1).blank()) {
					current.remove(current.size() - 1);
				}
				emit();
				wrapped = false;
			}

			void emit() {
				int ascent = baseMetrics.getAscent();
				int descent = baseMetrics.getDescent();
				float lineWidth = 0;
				for (Frag frag : current) {
					ascent = Math.max(ascent, frag.metrics.getAscent());
					descent = Math.max(descent, frag.metrics.getDescent());
					lineWidth = Math.max(lineWidth, frag.x - x + frag.width);
				}
				float lineHeight = (ascent + descent) * style.lineSpacing;
				float baseline = y + (lineHeight - (ascent + descent)) / 2f + ascent;
				float shift = align == Table.CENTER ? (w - lineWidth) / 2f : align == Table.RIGHT ? w - lineWidth : 0;
				Line line = new Line();
				line.top = y;
				line.bottom = y + lineHeight;
				line.left = x;
				line.right = x + Math.max(lineWidth, 1);
				line.firstFrag = out.frags.size();
				line.fragCount = current.size();
				line.plainStart = current.isEmpty() ? linePlainStart : current.get(0).plainStart;
				for (Frag frag : current) {
					frag.x += shift;
					frag.baseline = baseline;
					frag.top = y;
					frag.height = lineHeight;
					out.frags.add(frag);
					if ((frag.style & ChatMarkdown.CODE) != 0 && !frag.marker) {
						Box background = new Box();
						background.kind = Box.FILL;
						background.x = frag.x;
						background.y = baseline - frag.metrics.getAscent() - 1;
						background.w = frag.width;
						background.h = frag.metrics.getAscent() + frag.metrics.getDescent() + 2;
						background.arc = 6;
						background.color = style.inlineCodeBackground;
						out.boxes.add(background);
					}
					extend(frag.x + frag.width);
				}
				out.lines.add(line);
				y += lineHeight;
				current.clear();
				cursor = 0;
				linePlainStart = out.plain.length();
			}
		}

		// -------------------------------------------------------------- blocks

		void list(ListBlock list, float x, float w, Color color, int depth) {
			FontMetrics fm = metrics.of(style.font(0, 1f));
			float markerWidth;
			if (list.ordered) {
				int last = list.start + Math.max(0, list.items.size() - 1);
				markerWidth = fm.stringWidth(last + ".") + fm.stringWidth(" ") * 1.5f;
			} else {
				markerWidth = fm.stringWidth("•") + fm.stringWidth(" ") * 2f;
			}
			markerWidth = Math.max(markerWidth, baseSize * 1.3f);
			for (int index = 0; index < list.items.size(); index++) {
				ListItem item = list.items.get(index);
				if (index > 0) {
					y += Math.round(baseSize * 0.35f);
				}
				float itemTop = y;
				float contentX = x + markerWidth;
				String markerText = list.ordered ? (list.start + index) + "." : "";
				int markerPlain = out.plain.length();
				out.plain.append(list.ordered ? markerText + " " : "- ");
				if (item.task != null) {
					float size = baseSize * 0.95f;
					Box box = new Box();
					box.kind = Box.CHECKBOX;
					box.checked = item.task;
					box.x = contentX;
					box.w = size;
					box.h = size;
					box.color = item.task ? style.checkboxChecked : style.checkbox;
					out.boxes.add(box);
					out.plain.append(item.task ? "[x] " : "[ ] ");
					contentX += size + fm.stringWidth(" ") * 1.2f;
					box.y = itemTop + (fm.getAscent() + fm.getDescent()) * style.lineSpacing / 2f - size / 2f;
				}
				int fragsBefore = out.frags.size();
				if (item.blocks.isEmpty()) {
					y += (fm.getAscent() + fm.getDescent()) * style.lineSpacing;
				} else {
					Block previous = null;
					for (Block child : item.blocks) {
						if (previous != null) {
							y += child instanceof ListBlock ? Math.round(baseSize * 0.35f) : gapBetween(previous, child, depth + 1);
						}
						if (child instanceof Paragraph) {
							flow(((Paragraph) child).inlines, contentX, x + w - contentX, 1f, 0, color, Table.LEFT);
							out.plain.append('\n');
						} else if (child instanceof ListBlock) {
							list((ListBlock) child, contentX, x + w - contentX, color, depth + 1);
						} else {
							block(child, contentX, x + w - contentX, color, depth + 1);
						}
						previous = child;
					}
				}
				float baseline = itemTop + fm.getAscent() + ((fm.getAscent() + fm.getDescent()) * (style.lineSpacing - 1f)) / 2f;
				if (out.frags.size() > fragsBefore) {
					baseline = out.frags.get(fragsBefore).baseline;
				}
				Frag marker = new Frag();
				marker.text = markerText;
				marker.font = style.font(0, 1f);
				marker.metrics = fm;
				marker.color = list.ordered ? style.muted : color;
				marker.marker = true;
				if (!list.ordered) {
					if (item.task == null) {
						float size = Math.max(4f, baseSize * 0.36f);
						Box bullet = new Box();
						bullet.kind = depth == 0 ? Box.DISC : depth == 1 ? Box.RING : Box.SQUARE;
						bullet.x = x + fm.stringWidth(" ") * 0.5f;
						bullet.y = baseline - fm.getAscent() * 0.36f - size / 2f;
						bullet.w = size;
						bullet.h = size;
						bullet.color = color;
						out.boxes.add(bullet);
					}
					continue;
				}
				float markerTextWidth = fm.stringWidth(markerText);
				marker.x = list.ordered ? x + markerWidth - fm.stringWidth(" ") * 1.1f - markerTextWidth : x + fm.stringWidth(" ") * 0.4f;
				marker.width = markerTextWidth;
				marker.baseline = baseline;
				marker.top = itemTop;
				marker.height = (fm.getAscent() + fm.getDescent()) * style.lineSpacing;
				marker.plainStart = markerPlain;
				out.markers.add(marker);
			}
			if (depth == 0) {
				endBlock();
			}
		}

		void code(CodeBlock block, float x, float w) {
			Font mono = style.font(ChatMarkdown.CODE, 1f);
			FontMetrics fm = metrics.of(mono);
			Font labelFont = style.font(0, 0.82f);
			FontMetrics labelMetrics = metrics.of(labelFont);
			float headerHeight = labelMetrics.getHeight() + 14;
			float pad = 14;
			float top = y;
			float innerWidth = Math.max(20, w - pad * 2);
			float lineHeight = fm.getHeight() * 1.18f;

			Box background = new Box();
			background.kind = Box.FILL;
			background.x = x;
			background.y = top;
			background.w = w;
			background.arc = 14;
			background.color = style.codeBackground;
			out.boxes.add(background);
			Box header = new Box();
			header.kind = Box.FILL;
			header.x = x;
			header.y = top;
			header.w = w;
			header.h = headerHeight;
			header.arc = 14;
			header.color = style.codeHeader;
			out.boxes.add(header);
			Box headerSquare = new Box();
			headerSquare.kind = Box.FILL;
			headerSquare.x = x;
			headerSquare.y = top + headerHeight - 8;
			headerSquare.w = w;
			headerSquare.h = 8;
			headerSquare.color = style.codeHeader;
			out.boxes.add(headerSquare);
			Box label = new Box();
			label.kind = Box.LABEL;
			label.label = block.language == null || block.language.isEmpty() ? "code" : block.language;
			label.font = labelFont;
			label.color = style.codeLabel;
			label.x = x + pad;
			label.y = top + (headerHeight - labelMetrics.getHeight()) / 2f + labelMetrics.getAscent();
			out.boxes.add(label);

			y = top + headerHeight + pad * 0.8f;
			List<List<ChatSyntax.Token>> tokenLines = ChatSyntax.highlight(block.code, block.language, style.syntax);
			int codeStart = out.plain.length();
			for (int lineIndex = 0; lineIndex < tokenLines.size(); lineIndex++) {
				List<ChatSyntax.Token> tokens = tokenLines.get(lineIndex);
				List<Frag> lineFrags = new ArrayList<>();
				float cursor = 0;
				int linePlainStart = out.plain.length();
				for (ChatSyntax.Token token : tokens) {
					String remaining = token.text;
					while (!remaining.isEmpty()) {
						float available = innerWidth - cursor;
						int count = fitCount(remaining, fm, available);
						if (count == 0 && cursor == 0) {
							count = 1;
						}
						if (count > 0) {
							String chunk = remaining.substring(0, count);
							Frag frag = new Frag();
							frag.text = chunk;
							frag.font = mono;
							frag.metrics = fm;
							frag.color = token.color;
							frag.style = ChatMarkdown.CODE;
							frag.x = x + pad + cursor;
							frag.width = fm.stringWidth(chunk);
							frag.plainStart = out.plain.length();
							out.plain.append(chunk);
							lineFrags.add(frag);
							cursor += frag.width;
							remaining = remaining.substring(count);
						}
						if (!remaining.isEmpty()) {
							emitCodeLine(lineFrags, x + pad, cursor, lineHeight, fm, linePlainStart);
							lineFrags = new ArrayList<>();
							linePlainStart = out.plain.length();
							cursor = 0;
						}
					}
				}
				emitCodeLine(lineFrags, x + pad, cursor, lineHeight, fm, linePlainStart);
				if (lineIndex < tokenLines.size() - 1) {
					out.plain.append('\n');
				}
			}
			y += pad * 0.8f;
			background.h = y - top;
			Box border = new Box();
			border.kind = Box.STROKE;
			border.x = x;
			border.y = top;
			border.w = w;
			border.h = background.h;
			border.arc = 14;
			border.color = style.codeBorder;
			out.boxes.add(border);

			CodeRegion region = new CodeRegion();
			region.x = x;
			region.y = top;
			region.w = w;
			region.h = background.h;
			region.headerHeight = headerHeight;
			region.code = block.code;
			region.language = block.language;
			region.closed = block.closed;
			region.copyH = headerHeight - 8;
			region.copyW = labelMetrics.stringWidth("Copied") + 34;
			region.copyX = x + w - region.copyW - 6;
			region.copyY = top + 4;
			out.codeRegions.add(region);
			extend(x + w);
			if (out.plain.length() == codeStart) {
				out.plain.append(' ');
			}
			endBlock();
		}

		void emitCodeLine(List<Frag> lineFrags, float left, float right, float lineHeight, FontMetrics fm, int plainStart) {
			float baseline = y + (lineHeight - fm.getHeight()) / 2f + fm.getAscent();
			Line line = new Line();
			line.top = y;
			line.bottom = y + lineHeight;
			line.left = left;
			line.right = left + Math.max(right, 1);
			line.firstFrag = out.frags.size();
			line.fragCount = lineFrags.size();
			line.plainStart = plainStart;
			for (Frag frag : lineFrags) {
				frag.baseline = baseline;
				frag.top = y;
				frag.height = lineHeight;
				out.frags.add(frag);
			}
			out.lines.add(line);
			y += lineHeight;
		}

		void table(Table table, float x, float w) {
			int columns = table.header.size();
			if (columns == 0) {
				return;
			}
			float cellPadX = 10;
			float cellPadY = 6;
			float[] natural = new float[columns];
			for (int c = 0; c < columns; c++) {
				natural[c] = measure(table.header.get(c), ChatMarkdown.BOLD);
				for (List<List<Inline>> row : table.rows) {
					natural[c] = Math.max(natural[c], measure(row.get(c), 0));
				}
				natural[c] += cellPadX * 2;
			}
			float total = 0;
			for (float value : natural) {
				total += value;
			}
			float[] widths = new float[columns];
			if (total <= w) {
				System.arraycopy(natural, 0, widths, 0, columns);
			} else {
				float minimum = Math.min(90, w / columns);
				float flexible = 0;
				for (int c = 0; c < columns; c++) {
					widths[c] = Math.min(natural[c], minimum);
					flexible += Math.max(0, natural[c] - widths[c]);
				}
				float remaining = w;
				for (float value : widths) {
					remaining -= value;
				}
				for (int c = 0; c < columns && flexible > 0; c++) {
					widths[c] += Math.max(0, remaining) * Math.max(0, natural[c] - widths[c]) / flexible;
				}
			}
			float tableWidth = 0;
			for (float value : widths) {
				tableWidth += value;
			}
			float top = y;
			Box background = new Box();
			background.kind = Box.FILL;
			background.x = x;
			background.y = top;
			background.w = tableWidth;
			background.arc = 10;
			background.color = style.tableHeader;
			out.boxes.add(background);
			int backgroundIndex = out.boxes.size() - 1;

			List<Float> rowBottoms = new ArrayList<>();
			for (int r = -1; r < table.rows.size(); r++) {
				List<List<Inline>> row = r < 0 ? table.header : table.rows.get(r);
				float rowTop = y;
				float rowBottom = rowTop;
				float cellX = x;
				for (int c = 0; c < columns; c++) {
					y = rowTop + cellPadY;
					flow(row.get(c), cellX + cellPadX, Math.max(10, widths[c] - cellPadX * 2), 1f,
							r < 0 ? ChatMarkdown.BOLD : 0, style.text, table.align[c]);
					rowBottom = Math.max(rowBottom, y + cellPadY);
					cellX += widths[c];
					out.plain.append(c < columns - 1 ? '\t' : '\n');
				}
				y = rowBottom;
				rowBottoms.add(rowBottom);
			}
			background.h = rowBottoms.get(0) - top;
			Box headerSquare = new Box();
			headerSquare.kind = Box.FILL;
			headerSquare.x = x;
			headerSquare.y = top + background.h / 2f;
			headerSquare.w = tableWidth;
			headerSquare.h = background.h / 2f;
			headerSquare.color = style.tableHeader;
			out.boxes.add(backgroundIndex + 1, headerSquare);
			for (int r = 0; r < rowBottoms.size() - 1; r++) {
				Box line = new Box();
				line.kind = Box.LINE;
				line.x = x;
				line.y = rowBottoms.get(r);
				line.w = tableWidth;
				line.color = style.tableBorder;
				out.boxes.add(line);
			}
			float columnX = x;
			for (int c = 0; c < columns - 1; c++) {
				columnX += widths[c];
				Box line = new Box();
				line.kind = Box.LINE;
				line.x = columnX;
				line.y = top;
				line.w = 0;
				line.h = y - top;
				line.color = style.tableBorder;
				out.boxes.add(line);
			}
			Box border = new Box();
			border.kind = Box.STROKE;
			border.x = x;
			border.y = top;
			border.w = tableWidth;
			border.h = y - top;
			border.arc = 10;
			border.color = style.tableBorder;
			out.boxes.add(border);
			extend(x + tableWidth);
			endBlock();
		}

		float measure(List<Inline> inlines, int extraStyle) {
			float width = 0;
			float lineWidth = 0;
			for (Inline inline : inlines) {
				if (inline.lineBreak) {
					width = Math.max(width, lineWidth);
					lineWidth = 0;
					continue;
				}
				FontMetrics fm = metrics.of(style.font(inline.style | extraStyle, 1f));
				lineWidth += fm.stringWidth(inline.text) + ((inline.style & ChatMarkdown.CODE) != 0 ? 8 : 0);
			}
			return Math.max(width, lineWidth);
		}

		void image(ImageBlock block, float x, float w) {
			Dimension natural = sizer != null ? sizer.size(block.url) : null;
			float maxHeight = style.maxImageHeight;
			float drawW;
			float drawH;
			if (natural != null && natural.width > 0 && natural.height > 0) {
				float scale = Math.min(1f, Math.min(w / natural.width, maxHeight / natural.height));
				drawW = Math.max(24, natural.width * scale);
				drawH = Math.max(24, natural.height * scale);
			} else {
				drawW = Math.min(w, 320);
				drawH = Math.min(maxHeight, drawW * 0.62f);
			}
			ImageRegion region = new ImageRegion();
			region.url = block.url;
			region.alt = block.alt;
			region.x = x;
			region.y = y;
			region.w = drawW;
			region.h = drawH;
			out.images.add(region);
			y += drawH;
			extend(x + drawW);
			endBlock();
		}
	}

	private final List<Frag> markers = new ArrayList<>();

	// ------------------------------------------------------------------ paint

	public void draw(Graphics2D g, float ox, float oy, DrawState state) {
		DrawState s = state != null ? state : new DrawState();
		Stroke oldStroke = g.getStroke();
		for (Box box : boxes) {
			if (box.y + box.h < s.visibleTop || box.y > s.visibleBottom) {
				continue;
			}
			drawBox(g, box, ox, oy);
		}
		for (CodeRegion region : codeRegions) {
			if (region.y + region.h < s.visibleTop || region.y > s.visibleBottom) {
				continue;
			}
			drawCopyButton(g, region, ox, oy, s);
		}
		if (s.selectionStart >= 0 && s.selectionEnd > s.selectionStart) {
			g.setColor(s.selection);
			for (Frag frag : frags) {
				drawSelection(g, frag, ox, oy, s);
			}
			for (Frag frag : markers) {
				drawSelection(g, frag, ox, oy, s);
			}
		}
		for (Frag frag : markers) {
			if (frag.top + frag.height < s.visibleTop || frag.top > s.visibleBottom) {
				continue;
			}
			g.setFont(frag.font);
			g.setColor(frag.color);
			g.drawString(frag.text, ox + frag.x, oy + frag.baseline);
		}
		for (Frag frag : frags) {
			if (frag.top + frag.height < s.visibleTop || frag.top > s.visibleBottom || frag.blank()) {
				continue;
			}
			if ((frag.style & ChatMarkdown.BADGE) != 0) {
				ChatBadge.draw(g, frag.link, ox + frag.x, oy + frag.top, frag.height, frag.metrics, badgeBackground,
						badgeBorder, frag.color, badgeIcon);
				continue;
			}
			g.setFont(frag.font);
			g.setColor(frag.color);
			float textX = ox + frag.x + frag.padX;
			float baseline = oy + frag.baseline;
			g.drawString(frag.text, textX, baseline);
			float textWidth = frag.width - frag.padX * 2;
			if (frag.link != null) {
				boolean hovered = frag.link.equals(s.hoverLink);
				Color underline = hovered ? frag.color
						: new Color(frag.color.getRed(), frag.color.getGreen(), frag.color.getBlue(), 110);
				g.setColor(underline);
				g.fillRect(Math.round(textX), Math.round(baseline + 2), Math.round(textWidth), 1);
			}
			if ((frag.style & ChatMarkdown.STRIKE) != 0) {
				g.setColor(frag.color);
				int strikeY = Math.round(baseline - frag.metrics.getAscent() * 0.32f);
				g.fillRect(Math.round(textX), strikeY, Math.round(textWidth), 1);
			}
		}
		if (s.imagePainter != null) {
			for (ImageRegion region : images) {
				if (region.y + region.h < s.visibleTop || region.y > s.visibleBottom) {
					continue;
				}
				s.imagePainter.paint(g, region, ox + region.x, oy + region.y);
			}
		}
		g.setStroke(oldStroke);
	}

	private void drawSelection(Graphics2D g, Frag frag, float ox, float oy, DrawState s) {
		int start = frag.plainStart;
		int end = start + frag.text.length();
		if (end <= s.selectionStart || start >= s.selectionEnd) {
			return;
		}
		if (frag.top + frag.height < s.visibleTop || frag.top > s.visibleBottom) {
			return;
		}
		int a = Math.max(0, s.selectionStart - start);
		int b = Math.min(frag.text.length(), s.selectionEnd - start);
		float x0 = frag.x + frag.padX + frag.metrics.stringWidth(frag.text.substring(0, a));
		float x1 = frag.x + frag.padX + frag.metrics.stringWidth(frag.text.substring(0, b));
		if (b == frag.text.length()) {
			x1 += frag.padX;
		}
		g.fillRect(Math.round(ox + x0), Math.round(oy + frag.top), Math.max(1, Math.round(x1 - x0)),
				Math.round(frag.height));
	}

	private void drawBox(Graphics2D g, Box box, float ox, float oy) {
		int x = Math.round(ox + box.x);
		int y = Math.round(oy + box.y);
		int w = Math.round(box.w);
		int h = Math.round(box.h);
		g.setColor(box.color);
		switch (box.kind) {
		case Box.FILL:
			if (box.arc > 0) {
				g.fillRoundRect(x, y, w, h, Math.round(box.arc), Math.round(box.arc));
			} else {
				g.fillRect(x, y, w, h);
			}
			break;
		case Box.STROKE:
			g.setStroke(new BasicStroke(1f));
			g.drawRoundRect(x, y, w - 1, h - 1, Math.round(box.arc), Math.round(box.arc));
			break;
		case Box.LINE:
			if (box.h > 0) {
				g.fillRect(x, y, 1, h);
			} else {
				g.fillRect(x, y, w, 1);
			}
			break;
		case Box.CHECKBOX:
			if (box.checked) {
				g.fillRoundRect(x, y, w, h, 6, 6);
				g.setColor(Color.WHITE);
				g.setStroke(new BasicStroke(Math.max(1.6f, w / 9f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.drawPolyline(new int[] { x + Math.round(w * 0.24f), x + Math.round(w * 0.43f), x + Math.round(w * 0.78f) },
						new int[] { y + Math.round(h * 0.52f), y + Math.round(h * 0.72f), y + Math.round(h * 0.3f) }, 3);
			} else {
				g.setStroke(new BasicStroke(1.4f));
				g.drawRoundRect(x, y, w - 1, h - 1, 6, 6);
			}
			break;
		case Box.DISC:
			g.fill(new java.awt.geom.Ellipse2D.Float(ox + box.x, oy + box.y, box.w, box.h));
			break;
		case Box.RING:
			g.setStroke(new BasicStroke(1.2f));
			g.draw(new java.awt.geom.Ellipse2D.Float(ox + box.x + 0.6f, oy + box.y + 0.6f, box.w - 1.2f, box.h - 1.2f));
			break;
		case Box.SQUARE:
			g.fill(new java.awt.geom.Rectangle2D.Float(ox + box.x, oy + box.y, box.w, box.h));
			break;
		case Box.LABEL:
			g.setFont(box.font);
			g.drawString(box.label, ox + box.x, oy + box.y);
			break;
		default:
			break;
		}
	}

	private void drawCopyButton(Graphics2D g, CodeRegion region, float ox, float oy, DrawState s) {
		boolean hovered = region.copyContains(s.mouseX, s.mouseY);
		boolean copied = s.copiedCode != null && s.copiedCode.equals(region.code);
		int x = Math.round(ox + region.copyX);
		int y = Math.round(oy + region.copyY);
		int w = Math.round(region.copyW);
		int h = Math.round(region.copyH);
		if (hovered) {
			g.setColor(s.copyHover);
			g.fillRoundRect(x, y, w, h, 10, 10);
		}
		Font font = s.labelFont != null ? s.labelFont : g.getFont();
		g.setFont(font);
		FontMetrics fm = g.getFontMetrics(font);
		String text = copied ? "Copied" : "Copy";
		Color color = hovered || copied ? Color.WHITE : new Color(0xB0B0B0);
		int iconSize = Math.max(10, fm.getAscent());
		int textWidth = fm.stringWidth(text);
		int contentWidth = iconSize + 6 + textWidth;
		int startX = x + (w - contentWidth) / 2;
		ChatIcons.draw(g, copied ? ChatIcons.CHECK : ChatIcons.COPY, startX, y + (h - iconSize) / 2f, iconSize, color);
		g.setColor(color);
		g.drawString(text, startX + iconSize + 6, y + (h - fm.getHeight()) / 2 + fm.getAscent());
	}

	// ------------------------------------------------------------------ hit testing

	/** Plain-text offset nearest to the point (coordinates relative to the layout origin). */
	public int offsetAt(float x, float y) {
		if (lines.isEmpty()) {
			return 0;
		}
		if (y < lines.get(0).top) {
			return 0;
		}
		Line best = null;
		float bestDistance = Float.MAX_VALUE;
		for (Line line : lines) {
			float dy = y < line.top ? line.top - y : y >= line.bottom ? y - line.bottom + 0.01f : 0;
			float dx = x < line.left ? line.left - x : x > line.right ? x - line.right : 0;
			float distance = dy * 1000f + dx;
			if (distance < bestDistance) {
				bestDistance = distance;
				best = line;
			}
		}
		if (best == null) {
			return plain.length();
		}
		if (y > lines.get(lines.size() - 1).bottom && best == lines.get(lines.size() - 1)) {
			return plain.length();
		}
		if (best.fragCount == 0) {
			return best.plainStart;
		}
		Frag first = frags.get(best.firstFrag);
		if (x <= first.x) {
			return first.plainStart;
		}
		for (int i = best.firstFrag; i < best.firstFrag + best.fragCount; i++) {
			Frag frag = frags.get(i);
			if (x <= frag.x + frag.width) {
				float local = x - frag.x - frag.padX;
				float previous = 0;
				for (int c = 1; c <= frag.text.length(); c++) {
					float advance = frag.metrics.stringWidth(frag.text.substring(0, c));
					if (local < (previous + advance) / 2f) {
						return frag.plainStart + c - 1;
					}
					previous = advance;
				}
				return frag.plainStart + frag.text.length();
			}
		}
		Frag last = frags.get(best.firstFrag + best.fragCount - 1);
		return last.plainStart + last.text.length();
	}

	public String linkAt(float x, float y) {
		for (Frag frag : frags) {
			if (frag.link != null && x >= frag.x && x <= frag.x + frag.width && y >= frag.top && y <= frag.top + frag.height) {
				return frag.link;
			}
		}
		return null;
	}

	public CodeRegion copyButtonAt(float x, float y) {
		for (CodeRegion region : codeRegions) {
			if (region.copyContains(x, y)) {
				return region;
			}
		}
		return null;
	}

	public ImageRegion imageAt(float x, float y) {
		for (ImageRegion region : images) {
			if (region.contains(x, y)) {
				return region;
			}
		}
		return null;
	}

	public boolean isOverText(float x, float y) {
		for (Line line : lines) {
			if (y >= line.top && y < line.bottom && x >= line.left - 4 && x <= line.right + 4) {
				return true;
			}
		}
		return false;
	}

	/** Word boundaries around a plain-text offset. */
	public int[] wordAt(int offset) {
		int length = plain.length();
		if (length == 0) {
			return new int[] { 0, 0 };
		}
		int index = Math.max(0, Math.min(offset, length - 1));
		if (!isWordChar(plain.charAt(index)) && index > 0 && isWordChar(plain.charAt(index - 1))) {
			index--;
		}
		if (!isWordChar(plain.charAt(index))) {
			return new int[] { index, Math.min(length, index + 1) };
		}
		int start = index;
		while (start > 0 && isWordChar(plain.charAt(start - 1))) {
			start--;
		}
		int end = index;
		while (end < length && isWordChar(plain.charAt(end))) {
			end++;
		}
		return new int[] { start, end };
	}

	/** Line (paragraph) boundaries around a plain-text offset. */
	public int[] lineAt(int offset) {
		int length = plain.length();
		int index = Math.max(0, Math.min(offset, length));
		int start = index;
		while (start > 0 && plain.charAt(start - 1) != '\n') {
			start--;
		}
		int end = index;
		while (end < length && plain.charAt(end) != '\n') {
			end++;
		}
		return new int[] { start, end };
	}

	private static boolean isWordChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_' || c == '\'' || c == '-';
	}

	/** Bottom edge of the last text line, used to place a streaming caret. */
	public float[] caretAfterLastText() {
		for (int i = frags.size() - 1; i >= 0; i--) {
			Frag frag = frags.get(i);
			if (!frag.blank()) {
				return new float[] { frag.x + frag.width, frag.baseline, frag.metrics.getAscent() };
			}
		}
		return null;
	}
}
