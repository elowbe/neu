package com.jinteractive.gui.neo.chat;

import org.junit.jupiter.api.Test;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.neo.chat.ChatMarkdown.Block;
import com.jinteractive.gui.neo.chat.ChatMarkdown.CodeBlock;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Heading;
import com.jinteractive.gui.neo.chat.ChatMarkdown.ImageBlock;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Inline;
import com.jinteractive.gui.neo.chat.ChatMarkdown.ListBlock;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Paragraph;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Quote;
import com.jinteractive.gui.neo.chat.ChatMarkdown.Table;

/** Parser, content and composer checks. */
public final class ChatMarkdownTest {
	@Test
	void regression() {
		blocks();
		inlines();
		streamingTolerance();
		messageContent();
		layoutSelection();
		composer();
		System.out.println("ChatMarkdownTest passed");
	}

	private static void blocks() {
		List<Block> blocks = ChatMarkdown.parse("# Title\n\nPara one\nline two\n\n- a\n- b\n  1. nested\n\n> quote\n\n"
				+ "| A | B |\n|---|:-:|\n| 1 | 2 |\n\n```python\nprint('x')\n```\n\n---\n\n![alt](https://x/y.png)");
		check(blocks.get(0) instanceof Heading && ((Heading) blocks.get(0)).level == 1, "heading");
		check(blocks.get(1) instanceof Paragraph, "paragraph");
		Paragraph paragraph = (Paragraph) blocks.get(1);
		check(paragraph.inlines.stream().anyMatch(i -> i.lineBreak), "soft breaks kept as line breaks");
		check(blocks.get(2) instanceof ListBlock, "list");
		ListBlock list = (ListBlock) blocks.get(2);
		check(list.items.size() == 2, "two items, got " + list.items.size());
		check(list.items.get(1).blocks.stream().anyMatch(b -> b instanceof ListBlock), "nested list");
		check(blocks.get(3) instanceof Quote, "quote");
		check(blocks.get(4) instanceof Table, "table");
		Table table = (Table) blocks.get(4);
		check(table.align[1] == Table.CENTER && table.rows.size() == 1, "table alignment and rows");
		check(blocks.get(5) instanceof CodeBlock && ((CodeBlock) blocks.get(5)).language.equals("python"), "code");
		check(((CodeBlock) blocks.get(5)).code.equals("print('x')"), "code body: " + ((CodeBlock) blocks.get(5)).code);
		check(blocks.get(7) instanceof ImageBlock, "image block");

		List<Block> tasks = ChatMarkdown.parse("- [x] done\n- [ ] todo");
		ListBlock taskList = (ListBlock) tasks.get(0);
		check(Boolean.TRUE.equals(taskList.items.get(0).task) && Boolean.FALSE.equals(taskList.items.get(1).task), "tasks");

		List<Block> ordered = ChatMarkdown.parse("3. three\n4. four");
		check(((ListBlock) ordered.get(0)).start == 3, "ordered start");
	}

	private static void inlines() {
		List<Inline> inlines = ChatMarkdown.parseInline("**bold** *it* ~~gone~~ `co*de` [link](https://a.b/c) https://x.y/z. and_snake_case");
		check(has(inlines, "bold", ChatMarkdown.BOLD), "bold");
		check(has(inlines, "it", ChatMarkdown.ITALIC), "italic");
		check(has(inlines, "gone", ChatMarkdown.STRIKE), "strike");
		check(has(inlines, "co*de", ChatMarkdown.CODE), "code span keeps literal *");
		check(inlines.stream().anyMatch(i -> "link".equals(i.text) && "https://a.b/c".equals(i.link)), "link");
		check(inlines.stream().anyMatch(i -> "https://x.y/z".equals(i.link)), "bare url without trailing period");
		check(ChatMarkdown.plainText(inlines).contains("and_snake_case"), "underscores inside words stay literal");
		List<Inline> nested = ChatMarkdown.parseInline("*a **b** c*");
		check(has(nested, "b", ChatMarkdown.BOLD | ChatMarkdown.ITALIC), "nested emphasis");
	}

	private static void streamingTolerance() {
		List<Block> partial = ChatMarkdown.parse("Here:\n\n```js\nconst a = 1;\nconst b");
		CodeBlock code = (CodeBlock) partial.get(1);
		check(!code.closed && code.code.endsWith("const b"), "unclosed fence renders as code");
		List<Inline> half = ChatMarkdown.parseInline("**unfinished bold");
		check(ChatMarkdown.plainText(half).equals("**unfinished bold"), "unclosed emphasis stays literal");
		List<Inline> link = ChatMarkdown.parseInline("see [docs](https://exa");
		check(link.stream().noneMatch(i -> i.link != null && i.text.equals("docs")), "partial link stays literal");
	}

	private static void messageContent() {
		ChatMessageContent think = ChatMessageContent.parse(new JSONObject().put("role", "assistant")
				.put("content", "<think>plan it</think>Answer"));
		check(think.text.equals("Answer") && think.reasoning.equals("plan it") && !think.reasoningOpen, "think block");
		ChatMessageContent open = ChatMessageContent.parse(new JSONObject().put("role", "assistant")
				.put("content", "<think>still going"));
		check(open.reasoningOpen && open.text.isEmpty(), "open think block");
		JSONArray parts = new JSONArray()
				.put(new JSONObject().put("type", "text").put("text", "look"))
				.put(new JSONObject().put("type", "image_url").put("image_url",
						new JSONObject().put("url", "data:image/png;base64,iVBORw0KGgo=")));
		ChatMessageContent multimodal = ChatMessageContent.parse(new JSONObject().put("role", "user").put("content", parts));
		check(multimodal.text.equals("look") && multimodal.media.size() == 1 && multimodal.media.get(0).isImage(),
				"openai content parts");
		JSONObject anthropic = new JSONObject().put("role", "user").put("content", new JSONArray()
				.put(new JSONObject().put("type", "image").put("source",
						new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", "AAAA"))));
		check(ChatMessageContent.parse(anthropic).media.get(0).source.startsWith("data:image/jpeg"), "anthropic image");
		JSONObject toolCall = new JSONObject().put("role", "assistant").put("content", JSONObject.NULL).put("tool_calls",
				new JSONArray().put(new JSONObject().put("function", new JSONObject().put("name", "run").put("arguments", "{}"))));
		check(ChatMessageContent.parse(toolCall).toolCalls.size() == 1, "tool calls");
		ChatMessageContent url = ChatMessageContent.parse(new JSONObject().put("role", "assistant")
				.put("content", "https://example.com/cat.png"));
		check(url.mediaOnly && url.media.size() == 1, "media-only url message");
	}

	private static void layoutSelection() {
		Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
		ChatTextLayout.Style style = new ChatTextLayout.Style();
		style.font = new Font(Font.SANS_SERIF, Font.PLAIN, 14);
		style.mono = new Font(Font.MONOSPACED, Font.PLAIN, 14);
		ChatTextLayout.Metrics metrics = g::getFontMetrics;
		String text = "Hello world, this is a fairly long paragraph that will need to wrap across several lines.\n\n```\ncode line\n```";
		ChatTextLayout layout = ChatTextLayout.layout(ChatMarkdown.parse(text), 160, style, metrics, null);
		check(layout.getHeight() > 60, "wrapped layout height");
		check(layout.getPlainText().startsWith("Hello world, this is a fairly long paragraph"), "plain text keeps spaces: "
				+ layout.getPlainText());
		check(layout.getPlainText().contains("code line"), "plain text includes code");
		check(layout.codeRegions.size() == 1, "one code region");
		int offset = layout.offsetAt(0, 1);
		check(offset == 0, "offset at origin is 0, got " + offset);
		int[] word = layout.wordAt(2);
		check(layout.substring(word[0], word[1]).equals("Hello"), "word selection");
		FontMetrics fm = g.getFontMetrics(style.font);
		check(layout.getContentWidth() <= 160 + fm.charWidth('W'), "content fits width");
	}

	private static void composer() {
		Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
		FontMetrics fm = g.getFontMetrics(new Font(Font.MONOSPACED, Font.PLAIN, 14));
		ChatComposer composer = new ChatComposer();
		composer.insert("hello");
		composer.insert(" ");
		composer.insert("world");
		composer.moveHorizontal(-1, true, true);
		check(composer.getSelectedText().equals("world"), "word selection left");
		composer.backspace(false, false);
		check(composer.getText().equals("hello "), "delete selection");
		check(composer.undo() && composer.getText().equals("hello world"), "undo restores");
		composer.setText("aaaa bbbb cccc dddd eeee ffff");
		composer.layout(fm, fm.stringWidth("aaaa bbbb "));
		check(composer.getLines().size() >= 3, "soft wrap lines: " + composer.getLines().size());
		composer.setCaret(0, false);
		check(composer.moveVertical(1, false) && composer.caretLine() == 1, "move down a visual line");

		ChatComposer tokens = new ChatComposer();
		tokens.setTokenMeasurer(path -> 50f);
		tokens.insert("see");
		tokens.insertToken("/tmp/a b.png");
		check(tokens.getTokens().size() == 1 && tokens.getExportText().equals("see /tmp/a b.png "), "token insert: "
				+ tokens.getExportText());
		tokens.moveHorizontal(-1, false, false);
		tokens.moveHorizontal(-1, false, false);
		check(tokens.getCaret() == 4, "caret skips over a token, got " + tokens.getCaret());
		tokens.setCaret(7, false);
		check(tokens.getCaret() == 4 || tokens.getCaret() == tokens.getText().length() - 1, "caret snaps out of a token");
		tokens.setCaret(tokens.getText().length() - 1, false);
		tokens.backspace(false, false);
		check(tokens.getTokens().isEmpty() && tokens.getExportText().equals("see  "), "backspace deletes the whole token: '"
				+ tokens.getExportText() + "'");
		check(tokens.undo() && tokens.getTokens().size() == 1, "undo restores the token");
		check(tokens.removeToken("/tmp/a b.png") && tokens.getTokens().isEmpty(), "remove token");
		tokens.layout(fm, 400);
		tokens.clear();
		tokens.insertToken("/x.png");
		tokens.layout(fm, 400);
		check(Math.abs(tokens.measure(0, tokens.getText().length()) - (50f + fm.charWidth(' '))) < 0.5f, "badge width used");
	}

	private static boolean has(List<Inline> inlines, String text, int style) {
		for (Inline inline : inlines) {
			if (inline.text.equals(text) && (inline.style & style) == style) {
				return true;
			}
		}
		return false;
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
