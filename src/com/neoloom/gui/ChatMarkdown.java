package com.neoloom.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jinteractive.main.Fonts;
import com.neoloom.main.Neu;

/**
 * Lays out and paints chat text with the markdown agents actually write:
 * headings, lists, quotes, rules, fenced code blocks, inline code, bold,
 * italics, links, and {@code @project} mentions drawn as badges.
 *
 * A {@link Layout} is computed once per message text and width and then painted
 * every frame; clickable parts (links, badges, code copy buttons) are reported as
 * {@link Hit}s in panel coordinates.
 */
final class ChatMarkdown {

	enum Style {
		NORMAL, BOLD, ITALIC, CODE, LINK, MENTION, HEADING, MUTED, CODE_BLOCK
	}

	static final String HIT_LINK = "link";
	static final String HIT_FILE = "file";
	static final String HIT_COPY = "copy";
	static final String HIT_TOGGLE = "toggle";

	static final Color TEXT = new Color(0xF0F6FC);
	static final Color MUTED = new Color(0x7D8590);
	static final Color LINK = new Color(0x58A6FF);
	static final Color LINK_HOVER = new Color(0x79C0FF);
	static final Color CODE_TEXT = new Color(0xFFA657);
	static final Color CODE_BG = new Color(0x161B22);
	static final Color CODE_BORDER = new Color(0x30363D);
	static final Color CODE_BLOCK_TEXT = new Color(0xE6EDF3);

	private static final int LINE_GAP = 2;
	private static final int CODE_PAD = 8;
	private static final int LIST_INDENT = 16;
	private static final int QUOTE_INDENT = 12;
	private static final int CODE_CHIP_PAD = 3;

	private static final Pattern HEADING = Pattern.compile("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$");
	private static final Pattern RULE = Pattern.compile("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$");
	private static final Pattern QUOTE = Pattern.compile("^\\s{0,3}>\\s?(.*)$");
	private static final Pattern BULLET = Pattern.compile("^(\\s*)[-*+]\\s+(.*)$");
	private static final Pattern NUMBERED = Pattern.compile("^(\\s*)(\\d{1,3})[.)]\\s+(.*)$");

	/** Fonts derived from the app font, so the chat keeps Neu's typeface. */
	static final class Theme {
		final Font body;
		final Font bold;
		final Font italic;
		final Font code;
		final Font heading;
		final Font small;
		final Font badge;
		final Font input;
		private final Font source;

		Theme(Font base) {
			source = base;
			body = base.deriveFont(Font.PLAIN, 12f);
			bold = base.deriveFont(Font.BOLD, 12f);
			italic = base.deriveFont(Font.ITALIC, 12f);
			code = base.deriveFont(Font.PLAIN, 11.5f);
			heading = base.deriveFont(Font.BOLD, 13f);
			small = base.deriveFont(Font.PLAIN, 10.5f);
			badge = base.deriveFont(Font.BOLD, 11f);
			input = base.deriveFont(Font.PLAIN, 12.5f);
		}

		/** The theme for the current app font, rebuilt if the font changed. */
		static Theme current(Theme cached) {
			Font base = Fonts.FONT != null ? Fonts.FONT : new Font(Font.MONOSPACED, Font.PLAIN, 16);
			return cached != null && cached.source == base ? cached : new Theme(base);
		}

		Font font(Style style) {
			switch (style) {
			case BOLD:
				return bold;
			case ITALIC:
				return italic;
			case CODE:
			case CODE_BLOCK:
				return code;
			case HEADING:
				return heading;
			case MENTION:
				return badge;
			default:
				return body;
			}
		}

		/** {@code preferred} if the font can draw it, else {@code fallback}. */
		String glyph(String preferred, String fallback) {
			return body.canDisplayUpTo(preferred) == -1 ? preferred : fallback;
		}
	}

	/** A clickable region in panel coordinates. */
	static final class Hit {
		final Rectangle bounds;
		final String kind;
		final String payload;
		final Object owner;

		Hit(Rectangle bounds, String kind, String payload, Object owner) {
			this.bounds = bounds;
			this.kind = kind;
			this.payload = payload;
			this.owner = owner;
		}
	}

	static final class Seg {
		String text;
		final Style style;
		final String payload;
		int x;
		int width;

		Seg(String text, Style style, String payload, int x, int width) {
			this.text = text;
			this.style = style;
			this.payload = payload;
			this.x = x;
			this.width = width;
		}
	}

	static final class Line {
		final List<Seg> segs;
		final int y;
		final int height;
		final int ascent;

		Line(List<Seg> segs, int y, int height, int ascent) {
			this.segs = segs;
			this.y = y;
			this.height = height;
			this.ascent = ascent;
		}
	}

	static final class Deco {
		static final int CODE_BG = 0;
		static final int QUOTE_BAR = 1;
		static final int RULE = 2;
		static final int CODE_COPY = 3;
		static final int CODE_LANG = 4;

		final int kind;
		final Rectangle bounds;
		final String payload;

		Deco(int kind, Rectangle bounds, String payload) {
			this.kind = kind;
			this.bounds = bounds;
			this.payload = payload;
		}
	}

	static final class Layout {
		final List<Line> lines = new ArrayList<>();
		final List<Deco> decos = new ArrayList<>();
		int height;
		/** Rightmost painted pixel, for sizing bubbles to their text. */
		int contentWidth;
		/** Characters that can be obfuscated by the streaming animation. */
		int textLength;
	}

	private record Run(String text, Style style, String payload) {
	}

	private ChatMarkdown() {
	}

	// ------------------------------------------------------------------
	// Layout
	// ------------------------------------------------------------------

	/**
	 * Lays out {@code text} as markdown in {@code maxWidth} pixels. Plain text in
	 * {@code base} style; code blocks longer than {@code codeCap} lines are cut
	 * short with a "more lines" toggle unless {@code expanded}.
	 */
	static Layout layout(Graphics2D g, Theme theme, String text, int maxWidth, Style base,
			NeuFileMentions mentions, boolean expanded, int codeCap) {
		Builder b = new Builder(g, theme, Math.max(40, maxWidth), mentions);
		String[] lines = normalize(text).split("\n", -1);
		int i = 0;
		while (i < lines.length) {
			String line = lines[i];
			String trimmed = line.strip();
			if (trimmed.startsWith("```")) {
				String lang = trimmed.substring(3).strip();
				List<String> code = new ArrayList<>();
				i++;
				while (i < lines.length && !lines[i].strip().startsWith("```")) {
					code.add(lines[i]);
					i++;
				}
				i++; // closing fence, or past the end while a reply is still streaming
				b.codeBlock(code, lang, expanded, codeCap);
				continue;
			}
			if (trimmed.isEmpty()) {
				b.blank();
				i++;
				continue;
			}
			Matcher m;
			if ((m = HEADING.matcher(line)).matches()) {
				b.heading(m.group(2));
			} else if (RULE.matcher(line).matches()) {
				b.rule();
			} else if ((m = QUOTE.matcher(line)).matches()) {
				b.quote(m.group(1));
			} else if ((m = BULLET.matcher(line)).matches()) {
				b.listItem(m.group(1).length() / 2, theme.glyph("•", "-"), m.group(2), base);
			} else if ((m = NUMBERED.matcher(line)).matches()) {
				b.listItem(m.group(1).length() / 2, m.group(2) + ".", m.group(3), base);
			} else {
				b.paragraph(line, base);
			}
			i++;
		}
		return b.finish();
	}

	private static String normalize(String text) {
		if (text == null) {
			return "";
		}
		return text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
	}

	private static final class Builder {
		private final Graphics2D g;
		private final Theme theme;
		private final int maxWidth;
		private final NeuFileMentions mentions;
		private final Layout layout = new Layout();
		private final int bodyHeight;

		private int y;
		private boolean any;
		private int pendingGap;

		// Current line while flowing text
		private List<Seg> segs;
		private int indent;
		private int curX;
		private boolean firstInBlock;
		private Run pendingSpace;
		private int pendingSpaceWidth;

		Builder(Graphics2D g, Theme theme, int maxWidth, NeuFileMentions mentions) {
			this.g = g;
			this.theme = theme;
			this.maxWidth = maxWidth;
			this.mentions = mentions;
			this.bodyHeight = g.getFontMetrics(theme.body).getHeight();
		}

		private FontMetrics fm(Style style) {
			return g.getFontMetrics(theme.font(style));
		}

		private void beginBlock(int marginTop) {
			if (any) {
				y += Math.max(pendingGap, marginTop);
			}
			pendingGap = 0;
			any = true;
		}

		void blank() {
			if (any) {
				pendingGap = Math.max(pendingGap, bodyHeight / 2);
			}
		}

		void paragraph(String text, Style base) {
			beginBlock(0);
			flow(inline(text, base), 0, null);
		}

		void heading(String text) {
			beginBlock(bodyHeight / 2);
			flow(inline(text, Style.HEADING), 0, null);
			pendingGap = 2;
		}

		void quote(String text) {
			beginBlock(0);
			int top = y;
			flow(inline(text, Style.MUTED), QUOTE_INDENT, null);
			layout.decos.add(new Deco(Deco.QUOTE_BAR, new Rectangle(2, top, 2, y - top), null));
		}

		void listItem(int level, String marker, String text, Style base) {
			beginBlock(0);
			int markerX = Math.min(level, 4) * LIST_INDENT;
			FontMetrics mfm = fm(Style.MUTED);
			int markerWidth = mfm.stringWidth(marker + " ");
			Seg markerSeg = new Seg(marker, Style.MUTED, null, markerX, mfm.stringWidth(marker));
			flow(inline(text, base), markerX + markerWidth, markerSeg);
		}

		void rule() {
			beginBlock(4);
			layout.decos.add(new Deco(Deco.RULE, new Rectangle(0, y + bodyHeight / 2, maxWidth, 1), null));
			y += bodyHeight + LINE_GAP;
		}

		void codeBlock(List<String> code, String lang, boolean expanded, int cap) {
			beginBlock(6);
			FontMetrics cfm = fm(Style.CODE_BLOCK);
			FontMetrics sfm = g.getFontMetrics(theme.small);
			int top = y;
			int header = sfm.getHeight() + 4;
			y += header;
			int innerWidth = Math.max(20, maxWidth - CODE_PAD * 2);
			int total = code.size();
			int shown = expanded || total <= cap ? total : cap;
			for (int i = 0; i < shown; i++) {
				String line = code.get(i);
				if (line.isEmpty()) {
					addLine(new ArrayList<>(), cfm.getHeight(), cfm.getAscent());
					continue;
				}
				int start = 0;
				while (start < line.length()) {
					int end = fit(cfm, line, start, innerWidth);
					String part = line.substring(start, end);
					List<Seg> row = new ArrayList<>();
					row.add(new Seg(part, Style.CODE_BLOCK, null, CODE_PAD, cfm.stringWidth(part)));
					addLine(row, cfm.getHeight(), cfm.getAscent());
					layout.textLength += part.length();
					start = end;
				}
			}
			if (total > cap) {
				String label = expanded ? "Show less" : "… " + (total - shown) + " more lines";
				List<Seg> row = new ArrayList<>();
				row.add(new Seg(label, Style.LINK, HIT_TOGGLE, CODE_PAD, fm(Style.LINK).stringWidth(label)));
				addLine(row, cfm.getHeight(), cfm.getAscent());
			}
			int bottom = y - (shown > 0 || total > cap ? LINE_GAP : 0) + CODE_PAD - 2;
			Rectangle box = new Rectangle(0, top, maxWidth, Math.max(header + CODE_PAD, bottom - top));
			layout.decos.add(new Deco(Deco.CODE_BG, box, null));
			String copyLabel = "Copy";
			int copyWidth = sfm.stringWidth(copyLabel);
			layout.decos.add(new Deco(Deco.CODE_COPY,
					new Rectangle(maxWidth - CODE_PAD - copyWidth, top + 2, copyWidth, sfm.getHeight()),
					String.join("\n", code)));
			if (!lang.isEmpty()) {
				layout.decos.add(new Deco(Deco.CODE_LANG,
						new Rectangle(CODE_PAD, top + 2, sfm.stringWidth(lang), sfm.getHeight()), lang));
			}
			y = top + box.height + LINE_GAP;
			pendingGap = 6;
		}

		/** End of the longest prefix of {@code text[start..]} that fits, at least one char. */
		private static int fit(FontMetrics fm, String text, int start, int width) {
			int w = 0;
			int end = start;
			while (end < text.length()) {
				int cw = fm.charWidth(text.charAt(end));
				if (w + cw > width && end > start) {
					break;
				}
				w += cw;
				end++;
			}
			return end;
		}

		// -- Flowing text -----------------------------------------------

		private void flow(List<Run> runs, int indent, Seg marker) {
			this.indent = indent;
			this.segs = new ArrayList<>();
			this.curX = 0;
			this.firstInBlock = true;
			this.pendingSpace = null;
			if (marker != null) {
				segs.add(marker);
			}
			int avail = Math.max(20, maxWidth - indent);
			for (Run run : runs) {
				FontMetrics fm = fm(run.style());
				if (run.style() == Style.MENTION) {
					int width = badgeWidth(fm, run.text());
					word(run, run.text(), Math.min(width, avail), avail, true);
					continue;
				}
				String s = run.text();
				int p = 0;
				while (p < s.length()) {
					int q = p;
					if (s.charAt(p) == ' ') {
						while (q < s.length() && s.charAt(q) == ' ') {
							q++;
						}
						space(run, s.substring(p, q), fm);
					} else {
						while (q < s.length() && s.charAt(q) != ' ') {
							q++;
						}
						String word = s.substring(p, q);
						word(run, word, fm.stringWidth(word), avail, false);
					}
					p = q;
				}
			}
			commitLine();
		}

		private void space(Run run, String spaces, FontMetrics fm) {
			if (curX == 0 && firstInBlock && segs.isEmpty()) {
				// Leading indentation of the first line, e.g. in aligned text.
				place(run, spaces, fm.stringWidth(spaces));
				return;
			}
			if (curX == 0) {
				return;
			}
			pendingSpace = new Run(spaces, run.style(), run.payload());
			pendingSpaceWidth = fm.stringWidth(spaces);
		}

		private void word(Run run, String word, int width, int avail, boolean atomic) {
			int spaceWidth = pendingSpace != null ? pendingSpaceWidth : 0;
			if (curX > 0 && curX + spaceWidth + width > avail) {
				commitLine();
			} else if (pendingSpace != null) {
				place(pendingSpace, pendingSpace.text(), pendingSpaceWidth);
			}
			pendingSpace = null;
			if (!atomic && width > avail - curX) {
				// Longer than a whole line: break it anywhere.
				FontMetrics fm = fm(run.style());
				int start = 0;
				while (start < word.length()) {
					int end = fit(fm, word, start, Math.max(1, avail - curX));
					String part = word.substring(start, end);
					if (curX > 0 && fm.stringWidth(part) > avail - curX) {
						commitLine();
						continue;
					}
					place(run, part, fm.stringWidth(part));
					start = end;
					if (start < word.length()) {
						commitLine();
					}
				}
				return;
			}
			place(run, word, width);
		}

		private void place(Run run, String text, int width) {
			Seg last = segs.isEmpty() ? null : segs.get(segs.size() - 1);
			int x = indent + curX;
			if (last != null && last.style == run.style() && run.style() != Style.MENTION
					&& java.util.Objects.equals(last.payload, run.payload()) && last.x + last.width == x) {
				last.text += text;
				last.width += width;
			} else {
				if (run.style() == Style.CODE) {
					// Room for the chip's padding so it never covers neighbouring text.
					x += CODE_CHIP_PAD;
					curX += CODE_CHIP_PAD;
				} else if (last != null && last.style == Style.CODE) {
					x += CODE_CHIP_PAD;
					curX += CODE_CHIP_PAD;
				}
				segs.add(new Seg(text, run.style(), run.payload(), x, width));
			}
			curX += width;
			if (run.style() != Style.MENTION) {
				layout.textLength += text.length();
			}
		}

		private void commitLine() {
			if (segs == null) {
				return;
			}
			int height = bodyHeight;
			int ascent = g.getFontMetrics(theme.body).getAscent();
			for (Seg seg : segs) {
				FontMetrics fm = fm(seg.style);
				height = Math.max(height, fm.getHeight() + (seg.style == Style.MENTION ? 2 : 0));
				ascent = Math.max(ascent, fm.getAscent());
			}
			addLine(segs, height, ascent);
			segs = new ArrayList<>();
			curX = 0;
			firstInBlock = false;
			pendingSpace = null;
		}

		private void addLine(List<Seg> row, int height, int ascent) {
			layout.lines.add(new Line(row, y, height, ascent));
			for (Seg seg : row) {
				layout.contentWidth = Math.max(layout.contentWidth, seg.x + seg.width);
			}
			y += height + LINE_GAP;
		}

		Layout finish() {
			layout.height = Math.max(0, y - LINE_GAP);
			for (Deco deco : layout.decos) {
				if (deco.kind == Deco.CODE_BG || deco.kind == Deco.RULE) {
					layout.contentWidth = Math.max(layout.contentWidth, deco.bounds.x + deco.bounds.width);
				}
			}
			return layout;
		}

		// -- Inline markdown --------------------------------------------

		private List<Run> inline(String s, Style base) {
			List<Run> runs = new ArrayList<>();
			StringBuilder plain = new StringBuilder();
			Style boldStyle = base == Style.HEADING ? Style.HEADING : Style.BOLD;
			int i = 0;
			while (i < s.length()) {
				char c = s.charAt(i);
				if (c == '`') {
					int close = s.indexOf('`', i + 1);
					if (close > i + 1) {
						flush(runs, plain, base);
						runs.add(new Run(s.substring(i + 1, close), Style.CODE, null));
						i = close + 1;
						continue;
					}
				}
				if ((c == '*' || c == '_') && i + 2 < s.length() && s.charAt(i + 1) == c
						&& !Character.isWhitespace(s.charAt(i + 2)) && (c == '*' || boundaryBefore(s, i))) {
					int close = s.indexOf("" + c + c, i + 2);
					if (close > i + 2) {
						flush(runs, plain, base);
						runs.addAll(inline(s.substring(i + 2, close), boldStyle));
						i = close + 2;
						continue;
					}
				}
				if ((c == '*' || c == '_') && boundaryBefore(s, i) && i + 1 < s.length()
						&& !Character.isWhitespace(s.charAt(i + 1)) && s.charAt(i + 1) != c) {
					int close = closingSingle(s, c, i + 1);
					if (close > 0) {
						flush(runs, plain, base);
						runs.add(new Run(s.substring(i + 1, close),
								base == Style.HEADING || base == Style.BOLD ? base : Style.ITALIC, null));
						i = close + 1;
						continue;
					}
				}
				if (c == '[') {
					int mid = s.indexOf("](", i + 1);
					int close = mid < 0 ? -1 : s.indexOf(')', mid + 2);
					if (mid > i + 1 && close > mid + 2 && s.indexOf('\n', i) < 0) {
						flush(runs, plain, base);
						runs.add(new Run(s.substring(i + 1, mid), Style.LINK, s.substring(mid + 2, close).strip()));
						i = close + 1;
						continue;
					}
				}
				if (c == 'h' && boundaryBefore(s, i) && (s.startsWith("http://", i) || s.startsWith("https://", i))) {
					int end = i;
					while (end < s.length() && !Character.isWhitespace(s.charAt(end))) {
						end++;
					}
					while (end > i && ".,;:!?)]}'\"".indexOf(s.charAt(end - 1)) >= 0) {
						end--;
					}
					flush(runs, plain, base);
					String url = s.substring(i, end);
					runs.add(new Run(url, Style.LINK, url));
					i = end;
					continue;
				}
				if (c == '@' && mentions != null) {
					NeuFileMentions.Mention mention = mentions.mentionAt(s, i);
					if (mention != null) {
						flush(runs, plain, base);
						runs.add(new Run(mention.entry().name(), Style.MENTION, mention.entry().path()));
						i = mention.end();
						continue;
					}
				}
				plain.append(c);
				i++;
			}
			flush(runs, plain, base);
			return runs;
		}

		private static void flush(List<Run> runs, StringBuilder plain, Style base) {
			if (plain.length() > 0) {
				runs.add(new Run(plain.toString(), base, null));
				plain.setLength(0);
			}
		}

		private static boolean boundaryBefore(String s, int i) {
			return i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1));
		}

		private static int closingSingle(String s, char c, int from) {
			for (int j = from + 1; j < s.length(); j++) {
				if (s.charAt(j) == c && !Character.isWhitespace(s.charAt(j - 1))
						&& (j + 1 == s.length() || !Character.isLetterOrDigit(s.charAt(j + 1)))
						&& (j + 1 == s.length() || s.charAt(j + 1) != c)) {
					return j;
				}
			}
			return -1;
		}
	}

	static int badgeWidth(FontMetrics fm, String label) {
		return 6 + 8 + 5 + fm.stringWidth(label) + 7;
	}

	// ------------------------------------------------------------------
	// Painting
	// ------------------------------------------------------------------

	/**
	 * Paints {@code layout} with its top-left at ({@code ox}, {@code oy}).
	 *
	 * @param baseColor   color of plain text
	 * @param obfuscate   trailing characters drawn as scrambled glyphs (the
	 *                    streaming "decrypt" effect), 0 for none
	 * @param mouseX      mouse position in panel coordinates, for hover states
	 * @param hits        receives the clickable regions; may be null
	 * @param owner       recorded on each hit
	 */
	static void draw(Graphics2D g, Theme theme, Layout layout, int ox, int oy, Color baseColor, int obfuscate,
			long now, int mouseX, int mouseY, List<Hit> hits, Object owner) {
		Rectangle clip = g.getClipBounds();
		for (Deco deco : layout.decos) {
			Rectangle r = new Rectangle(deco.bounds);
			r.translate(ox, oy);
			switch (deco.kind) {
			case Deco.CODE_BG:
				g.setColor(CODE_BG);
				g.fillRoundRect(r.x, r.y, r.width, r.height, 10, 10);
				g.setColor(CODE_BORDER);
				g.drawRoundRect(r.x, r.y, r.width, r.height, 10, 10);
				break;
			case Deco.QUOTE_BAR:
				g.setColor(CODE_BORDER);
				g.fillRect(r.x, r.y, r.width, r.height);
				break;
			case Deco.RULE:
				g.setColor(CODE_BORDER);
				g.fillRect(r.x, r.y, r.width, 1);
				break;
			case Deco.CODE_LANG:
				g.setFont(theme.small);
				g.setColor(MUTED);
				g.drawString(deco.payload, r.x, r.y + g.getFontMetrics().getAscent());
				break;
			case Deco.CODE_COPY:
				boolean hover = r.contains(mouseX, mouseY);
				g.setFont(theme.small);
				g.setColor(hover ? TEXT : MUTED);
				g.drawString("Copy", r.x, r.y + g.getFontMetrics().getAscent());
				if (hits != null) {
					Rectangle hit = new Rectangle(r);
					hit.grow(4, 2);
					hits.add(new Hit(hit, HIT_COPY, deco.payload, owner));
				}
				break;
			default:
				break;
			}
		}

		Map<Seg, Integer> scrambled = obfuscate > 0 ? scrambledTail(layout, obfuscate) : Map.of();
		for (Line line : layout.lines) {
			int top = oy + line.y;
			if (clip != null && (top > clip.y + clip.height || top + line.height < clip.y)) {
				continue;
			}
			int baseline = top + line.ascent;
			drawInlineCodeBackgrounds(g, line, ox, top);
			for (Seg seg : line.segs) {
				int x = ox + seg.x;
				switch (seg.style) {
				case MENTION:
					drawBadge(g, theme, seg.text, x, top, line.height, seg.width,
							new Rectangle(x, top, seg.width, line.height).contains(mouseX, mouseY));
					if (hits != null) {
						hits.add(new Hit(new Rectangle(x, top, seg.width, line.height), HIT_FILE, seg.payload, owner));
					}
					continue;
				case LINK: {
					Rectangle r = new Rectangle(x, top, seg.width, line.height);
					boolean hover = r.contains(mouseX, mouseY);
					g.setFont(theme.font(seg.style));
					g.setColor(hover ? LINK_HOVER : LINK);
					g.drawString(seg.text, x, baseline);
					if (hover) {
						g.fillRect(x, baseline + 2, seg.width, 1);
					}
					if (hits != null) {
						hits.add(new Hit(r, HIT_TOGGLE.equals(seg.payload) ? HIT_TOGGLE : HIT_LINK, seg.payload,
								owner));
					}
					continue;
				}
				default:
					break;
				}
				g.setFont(theme.font(seg.style));
				g.setColor(colorFor(seg.style, baseColor));
				Integer tail = scrambled.get(seg);
				if (tail == null || tail <= 0) {
					g.drawString(seg.text, x, baseline);
				} else {
					int keep = Math.max(0, seg.text.length() - tail);
					String visible = seg.text.substring(0, keep);
					g.drawString(visible, x, baseline);
					g.setColor(MUTED);
					g.drawString(scramble(seg.text.length() - keep, now, keep + seg.x),
							x + g.getFontMetrics().stringWidth(visible), baseline);
				}
			}
		}
	}

	private static Color colorFor(Style style, Color base) {
		switch (style) {
		case CODE:
			return CODE_TEXT;
		case CODE_BLOCK:
			return CODE_BLOCK_TEXT;
		case MUTED:
			return MUTED;
		case BOLD:
		case HEADING:
			return Color.WHITE;
		default:
			return base;
		}
	}

	private static void drawInlineCodeBackgrounds(Graphics2D g, Line line, int ox, int top) {
		Seg first = null;
		Seg last = null;
		for (Seg seg : line.segs) {
			if (seg.style == Style.CODE) {
				if (first == null) {
					first = seg;
				}
				last = seg;
				continue;
			}
			if (first != null) {
				fillCode(g, first, last, ox, top, line.height);
				first = null;
			}
		}
		if (first != null) {
			fillCode(g, first, last, ox, top, line.height);
		}
	}

	private static void fillCode(Graphics2D g, Seg first, Seg last, int ox, int top, int height) {
		int x = ox + first.x - 3;
		int w = last.x + last.width - first.x + 6;
		g.setColor(CODE_BG);
		g.fillRoundRect(x, top + 1, w, height - 2, 6, 6);
		g.setColor(CODE_BORDER);
		g.drawRoundRect(x, top + 1, w, height - 2, 6, 6);
	}

	/** Paints a project badge: tinted pill, document glyph, name. */
	static void drawBadge(Graphics2D g, Theme theme, String label, int x, int top, int lineHeight, int width,
			boolean hover) {
		FontMetrics fm = g.getFontMetrics(theme.badge);
		int h = fm.getHeight() + 2;
		int y = top + (lineHeight - h) / 2;
		Color accent = Neu.neuColor;
		g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), hover ? 80 : 45));
		g.fillRoundRect(x, y, width, h, 8, 8);
		g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), hover ? 230 : 150));
		g.drawRoundRect(x, y, width, h, 8, 8);
		drawDocIcon(g, x + 6, y + (h - 10) / 2, new Color(0xFFB3C9));
		g.setFont(theme.badge);
		g.setColor(TEXT);
		g.drawString(ChatMarkdown.ellipsize(fm, label, width - 26), x + 6 + 8 + 5, y + (h + fm.getAscent()) / 2 - 2);
	}

	/** An 8x10 page with a folded corner. */
	static void drawDocIcon(Graphics2D g, int x, int y, Color color) {
		Stroke old = g.getStroke();
		g.setStroke(new BasicStroke(1.2f));
		g.setColor(color);
		int[] xs = { x, x + 5, x + 8, x + 8, x };
		int[] ys = { y, y, y + 3, y + 10, y + 10 };
		g.drawPolygon(xs, ys, 5);
		g.drawLine(x + 5, y, x + 5, y + 3);
		g.drawLine(x + 5, y + 3, x + 8, y + 3);
		g.setStroke(old);
	}

	private static final char[] SCRAMBLE = { '░', '▒', '▓', '#', '@', '$', '%', '&', '*', '<', '>', '/', '\\', '|',
			'+', '=', ':', ';', '~' };

	private static String scramble(int length, long now, int seed) {
		long tick = now / 60L;
		StringBuilder sb = new StringBuilder(length);
		for (int i = 0; i < length; i++) {
			int idx = (int) Math.floorMod(tick + i + seed * 31L, (long) SCRAMBLE.length);
			sb.append(SCRAMBLE[idx]);
		}
		return sb.toString();
	}

	/** How many trailing characters of each segment the streaming effect covers. */
	private static Map<Seg, Integer> scrambledTail(Layout layout, int count) {
		Map<Seg, Integer> tails = new IdentityHashMap<>();
		int remaining = count;
		for (int li = layout.lines.size() - 1; li >= 0 && remaining > 0; li--) {
			List<Seg> segs = layout.lines.get(li).segs;
			for (int si = segs.size() - 1; si >= 0 && remaining > 0; si--) {
				Seg seg = segs.get(si);
				if (seg.style == Style.MENTION || seg.style == Style.LINK) {
					continue;
				}
				int take = Math.min(remaining, seg.text.length());
				tails.put(seg, take);
				remaining -= take;
			}
		}
		return tails;
	}

	/** Clips {@code text} with an ellipsis to fit {@code maxWidth}. */
	static String ellipsize(FontMetrics fm, String text, int maxWidth) {
		if (text == null) {
			return "";
		}
		if (fm.stringWidth(text) <= maxWidth) {
			return text;
		}
		String ellipsis = "…";
		if (fm.stringWidth(ellipsis) > maxWidth) {
			return "";
		}
		int low = 0;
		int high = text.length();
		int best = 0;
		while (low <= high) {
			int mid = (low + high) >>> 1;
			if (fm.stringWidth(text.substring(0, mid) + ellipsis) <= maxWidth) {
				best = mid;
				low = mid + 1;
			} else {
				high = mid - 1;
			}
		}
		return text.substring(0, best) + ellipsis;
	}
}
