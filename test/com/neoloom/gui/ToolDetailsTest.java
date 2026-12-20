package com.neoloom.gui;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.jinteractive.media.Video;
import com.loom.Audio;
import com.neoloom.gui.ChatMarkdown.Hit;

/** Headless layout, click routing, original media and fallback checks for tool results. */
public final class ToolDetailsTest {
	private final Graphics2D g = new BufferedImage(520, 2000, BufferedImage.TYPE_INT_RGB).createGraphics();
	private final ChatMarkdown.Theme theme = ChatMarkdown.Theme.current(null);
	private final List<Hit> hits = new ArrayList<>();

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		Path dir = Files.createTempDirectory("neu-tool-details");
		System.setProperty("app.dir", dir.toString());
		AppDirs.init("ToolDetailsTest");
		ToolDetailsTest test = new ToolDetailsTest();
		try {
			test.tree();
			test.largeOutput();
			test.media(dir);
			System.out.println("ToolDetailsTest passed");
		} finally {
			test.g.dispose();
		}
	}

	private int draw(ToolDetails details) {
		hits.clear();
		int height = details.measure(g, theme, 500);
		details.draw(g, 0, 0, -1, -1, hits, null);
		return height;
	}

	private List<Hit> find(String kind) {
		return hits.stream().filter(h -> h.kind.equals(kind)).toList();
	}

	private void tree() {
		String json = new JSONObject().put("items", new JSONArray().put(new JSONObject()
				.put("enabled", true).put("description", "long text ".repeat(600)))).toString();
		ToolDetails.Result data = ToolDetails.Result.capture(json, List.of(), null, null);
		ToolDetails details = new ToolDetails("{\"limit\": 2}\n→ clipped", data, false);
		int closed = draw(details);
		check(find(ChatMarkdown.HIT_COPY).getFirst().payload.equals(json), "copy retains JSON beyond the short trace");
		check(find(ToolDetails.TOGGLE).size() == 3, "separate input, output and array toggles");
		details.click(find(ToolDetails.TOGGLE).get(1));
		int array = draw(details);
		check(array > closed, "array opens");
		details.click(find(ToolDetails.TOGGLE).get(2));
		int object = draw(details);
		check(object > array, "object inside array opens");
		var objectRow = find(ToolDetails.TOGGLE).get(2).bounds;
		hits.clear();
		details.draw(g, 0, 0, objectRow.x + 10, objectRow.y + 4, hits, null);
		String copied = details.copyValue(find(ToolDetails.COPY_VALUE).getFirst());
		check(new JSONObject(copied).getBoolean("enabled"), "hover copy preserves a complete subtree");
		details.click(find(ToolDetails.RAW).getFirst());
		draw(details);
		check(!find(ToolDetails.MORE).isEmpty(), "long raw result paginates");
		details.click(find(ToolDetails.RAW).getFirst());
		check(draw(details) == object, "raw switch preserves expanded branches");
		details.click(find(ToolDetails.TOGGLE).get(1));
		check(draw(details) == closed, "array collapses independently");
		String many = new JSONArray(java.util.Collections.nCopies(120, 9)).toString();
		details = new ToolDetails("→ " + many, null, false);
		int first = draw(details);
		details.click(find(ToolDetails.MORE).getFirst());
		check(draw(details) > first, "later array items can be shown");
		details = new ToolDetails("→ Error: {\"partial\":", null, true);
		draw(details);
		check(find(ToolDetails.RAW).isEmpty() && find(ChatMarkdown.HIT_COPY).size() == 1,
				"malformed results remain readable text");
		String deep = "[".repeat(97) + "0" + "]".repeat(97);
		check(ToolDetails.Result.capture(deep, List.of(), null, null).parsed().equals(deep),
				"deep results fall back to text before recursive parsing");
		String quoted = new JSONObject().put("message", "quote \" and " + "[".repeat(120)).toString();
		check(ToolDetails.Result.capture(quoted, List.of(), null, null).parsed() instanceof JSONObject,
				"brackets inside escaped JSON strings do not count toward nesting");
		String mixed = "{\"ok\":true} extra";
		check(ToolDetails.Result.capture(mixed, List.of(), null, null).parsed().equals(mixed),
				"trailing text is preserved");
	}

	private void largeOutput() throws Exception {
		BufferedImage original = new BufferedImage(80, 120, BufferedImage.TYPE_INT_RGB);
		String text = "Tool finished.\n- generate-image  [$r5.generate-image]:\n  Image 80x120\n"
				+ "A description with \"quotes\" and [brackets]. ".repeat(120);
		String json = "{\"content\":[{\"type\":\"text\",\"text\":" + JSONObject.quote(text)
				+ "},{\"type\":\"image\",\"data\":\"" + "AQID".repeat(100_000)
				+ "\",\"mimeType\":\"image/png\"}],\"isError\":false}";
		ToolDetails.Result data = ToolDetails.Result.capture(json, List.of(), null,
				ref -> ref.equals("$r5.generate-image") ? original : null);
		check(data.text().length() < json.length(), "raw history stays bounded");
		check(data.parsed() instanceof JSONObject obj && !obj.getBoolean("isError")
				&& obj.getJSONArray("content").getJSONObject(0).getString("text").equals(text)
				&& obj.getJSONArray("content").getJSONObject(1).getString("mimeType").equals("image/png")
				&& obj.toString().length() < 8192, "keep text and metadata without retaining the payload in the tree");
		ToolDetails details = new ToolDetails("{\"size\":120}\n→ clipped", data, false);
		int initial = draw(details);
		check(find(ToolDetails.MEDIA).size() == 1
				&& details.click(find(ToolDetails.MEDIA).getFirst()).loadOriginal() == original,
				"structured output keeps the original image preview");
		check(find(ToolDetails.TOGGLE).size() == 3 && find(ToolDetails.MORE).isEmpty(),
				"content and input start collapsed with no raw lines");
		details.click(find(ToolDetails.TOGGLE).get(1));
		int blocks = draw(details);
		check(blocks > initial && find(ToolDetails.TOGGLE).size() == 5, "each content block opens separately");
		details.click(find(ToolDetails.TOGGLE).get(3));
		int expanded = draw(details);
		check(expanded > blocks && find(ToolDetails.MORE).isEmpty(), "image metadata stays compact");
		details.click(find(ToolDetails.RAW).getFirst());
		draw(details);
		check(!find(ToolDetails.MORE).isEmpty(), "raw excerpt remains available on demand");
		details.click(find(ToolDetails.RAW).getFirst());
		check(draw(details) == expanded, "returning to tree preserves open content items");

		String clipped = json.substring(0, json.indexOf("AQID") + 4000) + "\n… (more characters)";
		details = new ToolDetails("→ " + clipped, null, false);
		draw(details);
		check(find(ToolDetails.TOGGLE).size() == 2 && find(ToolDetails.MORE).isEmpty(),
				"an already clipped result stays collapsed");
		details.click(find(ToolDetails.TOGGLE).get(1));
		draw(details);
		check(!find(ToolDetails.MORE).isEmpty() && find(ChatMarkdown.HIT_COPY).getFirst().payload.equals(clipped),
				"clipped text can still be read and copied");
	}

	private void media(Path folder) throws Exception {
		BufferedImage image = new BufferedImage(480, 320, BufferedImage.TYPE_INT_RGB);
		Path file = folder.resolve("my frame.png");
		ImageIO.write(image, "png", file.toFile());
		Audio audio = Audio.fromSamples(new float[8000], 8000);
		Video video = new Video(List.of(image), null, 30, null, 480, 320, 1);
		try {
			ToolDetails.Result data = ToolDetails.Result.capture("- media  [$r3.media]:\n  3 items", List.of(),
					folder, ref -> ref.equals("$r3.media") ? List.of(image, video, audio) : null);
			ToolDetails details = new ToolDetails("→ media", data, false);
			draw(details);
			List<Hit> media = find(ToolDetails.MEDIA);
			check(media.size() == 3, "each returned media item is clickable");
			for (int i = 0; i < media.size(); i++) {
				ToolMedia preview = details.click(media.get(i));
				long end = System.nanoTime() + 5_000_000_000L;
				while (preview.thumbnail == null && System.nanoTime() < end) Thread.sleep(10);
				check(preview.thumbnail != null && preview.thumbnail.getWidth() <= 240, "bounded thumbnail " + i);
				check(preview.loadOriginal() == List.of(image, video, audio).get(i), "opens the original " + i);
			}
			for (String result : List.of("Saved $r2.frame to " + file, "{\"image\":\"my frame.png\"}")) {
				details = new ToolDetails("→ result", ToolDetails.Result.capture(result, List.of(), folder, null), false);
				draw(details);
				ToolMedia preview = details.click(find(ToolDetails.MEDIA).getFirst());
				check(((BufferedImage) preview.loadOriginal()).getWidth() == 480, "file paths with spaces");
			}
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			ImageIO.write(image, "png", bytes);
			String block = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray());
			details = new ToolDetails("→ 1 attachment", ToolDetails.Result.capture("", List.of(block), folder, null), false);
			draw(details);
			check(details.click(find(ToolDetails.MEDIA).getFirst()).loadOriginal() instanceof BufferedImage,
					"inline image with no text");
		} finally {
			video.dispose();
			Files.deleteIfExists(file);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
