package com.neoloom.mcp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;

import com.neoloom.mcp.McpClient.CallResult;
import com.sun.net.httpserver.HttpServer;

/** Drives the file and web tools over HTTP against a temp folder and a local web server. */
public final class ResourceMcpToolsTest {

	@Tag("external")
	@Test
	void regression() throws Exception {
		main(new String[] {});
	}

	public static void main(String[] args) throws Exception {
		Path dir = Files.createTempDirectory("neu-resource-tools-");
		Files.writeString(dir.resolve("notes.txt"), "alpha\nbeta needle\ngamma\n");
		Files.createDirectories(dir.resolve("sub/.git"));
		Files.writeString(dir.resolve("sub/data.json"), "{\"needle\": 1}");
		Files.writeString(dir.resolve("sub/.git/config"), "needle");
		Files.write(dir.resolve("blob.bin"), new byte[] { 1, 0, 2, 0 });
		ImageIO.write(new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), "png", dir.resolve("snip.png").toFile());
		ImageIO.write(new BufferedImage(4000, 1000, BufferedImage.TYPE_INT_RGB), "png",
				dir.resolve("wide.png").toFile());
		try (org.apache.pdfbox.pdmodel.PDDocument pdf = new org.apache.pdfbox.pdmodel.PDDocument()) {
			org.apache.pdfbox.pdmodel.PDPage page = new org.apache.pdfbox.pdmodel.PDPage();
			pdf.addPage(page);
			try (org.apache.pdfbox.pdmodel.PDPageContentStream text = new org.apache.pdfbox.pdmodel.PDPageContentStream(
					pdf, page)) {
				text.beginText();
				text.setFont(org.apache.pdfbox.pdmodel.font.PDType1Font.HELVETICA, 12);
				text.newLineAtOffset(72, 700);
				text.showText("Quarterly report needle");
				text.endText();
			}
			pdf.save(dir.resolve("report.pdf").toFile());
		}
		// A short test clip, when ffmpeg is around to make one.
		boolean video = false;
		try {
			Process ffmpeg = new ProcessBuilder(com.jinteractive.media.FFmpegUtil.getFFmpegPath(), "-v", "error",
					"-f", "lavfi", "-i", "testsrc=duration=2:size=320x240:rate=10", "-y",
					dir.resolve("clip.mp4").toString()).redirectErrorStream(true).start();
			ffmpeg.getInputStream().readAllBytes();
			video = ffmpeg.waitFor() == 0 && Files.size(dir.resolve("clip.mp4")) > 0;
		} catch (Exception e) {
			System.out.println("skipping the video check: " + e.getMessage());
		}

		HttpServer web = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		web.createContext("/page", exchange -> {
			byte[] body = ("<html><head><title>Docs</title><script>var x=1;</script></head><body>"
					+ "<h1>Weather API</h1><p>Call <a href='/v1/forecast'>forecast</a> with lat.</p>"
					+ "<ul><li>one</li><li>two</li></ul></body></html>").getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		web.createContext("/echo", exchange -> {
			byte[] body = (exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("X-Test") + " "
					+ new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
					.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "text/plain");
			exchange.sendResponseHeaders(201, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		web.createContext("/missing", exchange -> {
			exchange.sendResponseHeaders(404, -1);
			exchange.close();
		});
		web.start();
		String base = "http://127.0.0.1:" + web.getAddress().getPort();

		McpServer server = new McpServer("neu", "Neu", "test", "instructions");
		String astraToken = server.issueToken();
		new ResourceMcpTools(token -> dir, astraToken::equals).registerAll(server);
		server.start(0);
		McpClient client = new McpClient(server.endpoint(), server.issueToken());
		Duration timeout = Duration.ofSeconds(30);
		try {
			List<String> names = client.listTools().stream().map(McpClient.ToolInfo::name).toList();
			check(names.equals(List.of("read_file", "view_image", "list_directory", "find_files", "search_files",
					"web_fetch", "curl", "web_search")), "tool list " + names);

			CallResult read = client.callTool("read_file", new JSONObject().put("path", "notes.txt"), timeout);
			check(!read.isError() && read.text().contains("2\tbeta needle") && read.text().contains("of 3"),
					"read: " + read.text());

			CallResult paged = client.callTool("read_file",
					new JSONObject().put("path", "notes.txt").put("offset", 2).put("limit", 1), timeout);
			check(paged.text().contains("beta") && !paged.text().contains("gamma") && paged.text().contains("offset 3"),
					"paged: " + paged.text());

			CallResult binary = client.callTool("read_file", new JSONObject().put("path", "blob.bin"), timeout);
			check(binary.isError() && binary.text().contains("binary"), "binary: " + binary.text());

			CallResult pngAsText = client.callTool("read_file", new JSONObject().put("path", "snip.png"), timeout);
			check(pngAsText.isError() && pngAsText.text().contains("view_image"),
					"read_file points images at view_image: " + pngAsText.text());

			// The client keeps images apart from the text, for agents that can show them to a vision model.
			CallResult image = client.callTool("view_image", new JSONObject().put("path", "snip.png"), timeout);
			check(!image.isError() && image.text().contains("40x20") && image.images().size() == 1,
					"view_image: " + image.text());
			CallResult wide = client.callTool("view_image", new JSONObject().put("path", "wide.png"), timeout);
			check(wide.text().contains("shown at " + ResourceMcpTools.MAX_IMAGE_SIDE + "x392"),
					"large images are scaled: " + wide.text());
			Files.write(dir.resolve("wide.webp"), Base64.getDecoder().decode(
					"UklGRiYAAABXRUJQVlA4TBoAAAAv/8cPEAcQ/Y/+BQAU6f9/iuh/6n//+99/AA=="));
			CallResult webp = client.callTool("view_image", new JSONObject().put("path", "wide.webp"), timeout);
			check(!webp.isError() && webp.images().size() == 1 && webp.text().contains("2048x64")
					&& webp.text().contains("shown at 1568x49"), "WebP scaled for the agent: " + webp.text());
			CallResult notImage = client.callTool("view_image", new JSONObject().put("path", "notes.txt"), timeout);
			check(notImage.isError(), "view_image refuses non-images");

			// Attached documents: read_file gives the text of a PDF.
			CallResult pdfText = client.callTool("read_file", new JSONObject().put("path", "report.pdf"), timeout);
			check(!pdfText.isError() && pdfText.text().contains("Quarterly report needle")
					&& pdfText.text().contains("text of the PDF"), "read_file on a PDF: " + pdfText.text());

			// Astra must never fall through to the decoder, even on an explicit frame request.
			Files.write(dir.resolve("original.MP4"), new byte[] { 1 });
			McpClient astra = new McpClient(server.endpoint(), astraToken);
			CallResult blocked = astra.callTool("view_image",
					new JSONObject().put("path", "original.MP4").put("frames", 3), timeout);
			check(blocked.isError() && blocked.images().isEmpty() && blocked.text().contains("get_metadata"),
					"Astra redirects videos to the full upload: " + blocked.text());
			check(NeuMcpAgentService.usesCodexVideo("openai:gpt-6.3-astra")
					&& !NeuMcpAgentService.usesCodexVideo("openai:gpt-6.2-astra")
					&& !NeuMcpAgentService.usesCodexVideo("ollama:gpt-6.3-astra"), "video model selection");
			Path clip = Path.of("a clip.MP4");
			String upload = NeuMcpAgentService.buildPrompt(null, "Describe", List.of(clip, dir.resolve("snip.png")), true);
			check(upload.contains(clip.toAbsolutePath() + " (video)") && upload.contains("video_understanding.get_metadata")
					&& upload.contains("source_ref") && upload.contains("video_understanding.video_view")
					&& !upload.contains("view_image for images and videos"), "full video prompt: " + upload);

			checkToolPreviews();
			CliMcpAgent.CodexParser parser = new CliMcpAgent.CodexParser(new OllamaMcpAgentTest.RecordingListener());
			JSONObject event = new JSONObject("""
					{"type":"item.completed","item":{"type":"mcp_tool_call","server":"codex_apps",
					"tool":"video_understanding.get_metadata","arguments":{"path":"/clips/a.mp4"},
					"result":{"structured_content":{"source_ref":"sediment://file_test"}},"status":"completed"}}
					""");
			parser.accept(event);
			parser.verifyUploads(List.of(Path.of("/clips/a.mp4")));
			event.getJSONObject("item").getJSONObject("arguments").put("path", "/clips/b.mp4");
			event.getJSONObject("item").put("status", "failed");
			parser.accept(event);
			try {
				parser.verifyUploads(List.of(Path.of("/clips/a.mp4"), Path.of("/clips/b.mp4")));
				throw new AssertionError("A failed second upload must be reported");
			} catch (java.io.IOException expected) {
				check(expected.getMessage().contains("/clips/b.mp4"), "missing upload identifies the video");
			}

			// Other sessions can still request frames.
			if (video) {
				CallResult frames = client.callTool("view_image",
						new JSONObject().put("path", "clip.mp4").put("frames", 3), timeout);
				check(!frames.isError() && frames.images().size() == 3 && frames.text().contains("video"),
						"view_image on a video: " + frames.text() + " / " + frames.images().size());
			}

			// What the model actually receives: a text block, then the image.
			JSONArray blocks = McpServer.ToolResult.image("desc", Files.readAllBytes(dir.resolve("snip.png")),
					"image/png").toJSON().getJSONArray("content");
			check(blocks.length() == 2 && blocks.getJSONObject(1).getString("type").equals("image")
					&& blocks.getJSONObject(1).getString("mimeType").equals("image/png"), "image block: " + blocks);
			BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(
					Base64.getDecoder().decode(blocks.getJSONObject(1).getString("data"))));
			check(decoded != null && decoded.getWidth() == 40, "image block decodes");

			// Attachments (snips and dropped files) reach the prompt as paths, in this turn and in history,
			// each marked with its kind so the agent picks view_image or read_file.
			JSONArray chatlog = new JSONArray().put(new JSONObject().put("role", "user").put("content", "")
					.put("images", new JSONArray().put("/snips/old.png")));
			String prompt = NeuMcpAgentService.buildPrompt(chatlog, "What is wrong here?",
					List.of(Path.of("/snips/new.png"), Path.of("/docs/spec.pdf"), Path.of("/clips/demo.mov")));
			check(prompt.contains("(attached file: /snips/old.png)") && prompt.contains("- /snips/new.png (image)")
					&& prompt.contains("- /docs/spec.pdf (PDF)") && prompt.contains("- /clips/demo.mov (video)")
					&& prompt.contains("view_image") && prompt.contains("read_file"), "prompt: " + prompt);
			check(!NeuMcpAgentService.buildPrompt(null, "hi", List.of()).contains("view_image"),
					"no image note without images");

			CallResult missing = client.callTool("read_file", new JSONObject().put("path", "nope.txt"), timeout);
			check(missing.isError(), "missing file is an error");

			CallResult listing = client.callTool("list_directory", new JSONObject(), timeout);
			check(listing.text().contains("sub/") && listing.text().contains("notes.txt"), "list: " + listing.text());

			CallResult found = client.callTool("find_files", new JSONObject().put("pattern", "*.json"), timeout);
			check(found.text().contains("data.json") && !found.text().contains("config"), "find: " + found.text());

			CallResult searched = client.callTool("search_files", new JSONObject().put("regex", "NEEDLE")
					.put("ignore_case", true), timeout);
			check(searched.text().contains("notes.txt:2:") && searched.text().contains("data.json:1:")
					&& !searched.text().contains(".git"), "search: " + searched.text());

			CallResult page = client.callTool("web_fetch", new JSONObject().put("url", base + "/page"), timeout);
			check(!page.isError() && page.text().contains("Title: Docs") && page.text().contains("# Weather API")
					&& page.text().contains("[forecast](" + base + "/v1/forecast)") && page.text().contains("- two")
					&& !page.text().contains("var x"), "fetch: " + page.text());

			CallResult notFound = client.callTool("web_fetch", new JSONObject().put("url", base + "/missing"),
					timeout);
			check(notFound.isError() && notFound.text().contains("404"), "404: " + notFound.text());

			CallResult fileUrl = client.callTool("web_fetch", new JSONObject().put("url", "file:///etc/passwd"),
					timeout);
			check(fileUrl.isError(), "file URLs are refused");

			CallResult curl = client.callTool("curl", new JSONObject().put("args", new JSONArray(List.of("-i", "-X",
					"POST", "-H", "X-Test: hi", "-d", "{\"a\":1}", base + "/echo"))), timeout);
			check(!curl.isError() && curl.text().contains("exit code 0") && curl.text().contains("HTTP/1.1 201")
					&& curl.text().contains("POST hi {\"a\":1}"), "curl: " + curl.text());

			CallResult curlFailed = client.callTool("curl", new JSONObject().put("args",
					new JSONArray(List.of("-f", base + "/missing"))), timeout);
			check(curlFailed.isError() && curlFailed.text().contains("exit code 22"), "curl -f 404: " + curlFailed.text());

			CallResult curlOutput = client.callTool("curl", new JSONObject().put("args",
					new JSONArray(List.of("-sSo", "/tmp/x", base + "/page"))), timeout);
			check(curlOutput.isError() && curlOutput.text().contains("-o"), "curl -o refused: " + curlOutput.text());
			check(ResourceMcpTools.refusedCurlOption(List.of("-D", "-", "-H", "Accept: text/csv", "-dcount=1", "-Fo=@x",
					"http://x")) == null, "values that look like options are allowed");
			check("-D".equals(ResourceMcpTools.refusedCurlOption(List.of("-D", "h.txt", "http://x"))), "-D file");
			check("--cookie-jar".equals(ResourceMcpTools.refusedCurlOption(List.of("--cookie-jar", "c", "http://x"))),
					"--cookie-jar");
			check("--output".equals(ResourceMcpTools.refusedCurlOption(List.of("--output=f", "http://x"))),
					"--output=");

			String ddg = "<div class='result results_links'><a class='result__a' "
					+ "href='//duckduckgo.com/l/?uddg=https%3A%2F%2Fopen-meteo.com%2Fen%2Fdocs&amp;rut=x'>Open-Meteo</a>"
					+ "<a class='result__snippet'>Free weather API</a></div>"
					+ "<div class='result result--ad'><a class='result__a' href='https://ad.example'>Ad</a></div>";
			List<String> results = ResourceMcpTools.parseDuckDuckGo(ddg, 5);
			check(results.size() == 1 && results.get(0).contains("https://open-meteo.com/en/docs")
					&& results.get(0).contains("Free weather API"), "ddg parse: " + results);

			check(ResourceMcpTools.htmlToText(Jsoup.parse("<p>a</p><p>b</p>")).equals("a\nb"), "html to text");

			System.out.println("ResourceMcpToolsTest: all checks passed");
		} finally {
			server.stop();
			web.stop(0);
		}

	}

	private static void checkToolPreviews() {
		var received = new java.util.ArrayList<String>();
		var attachments = new java.util.ArrayList<String>();
		var listener = new OllamaMcpAgentTest.RecordingListener() {
			@Override
			public void onToolResult(String name, boolean error, String text, List<String> media) {
				received.add(text);
				attachments.addAll(media);
			}
		};
		String json = new JSONObject().put("text", "x".repeat(5000)).toString();
		JSONArray blocks = new JSONArray().put(new JSONObject().put("type", "text").put("text", json))
				.put(new JSONObject().put("type", "image").put("mime_type", "image/png").put("data", "AQ=="));
		var codex = new CliMcpAgent.CodexParser(listener);
		codex.accept(new JSONObject().put("type", "item.completed").put("item", new JSONObject()
				.put("type", "mcp_tool_call").put("tool", "render").put("result", new JSONObject().put("content", blocks))));
		codex.accept(new JSONObject().put("type", "item.completed").put("item", new JSONObject()
				.put("type", "command_execution").put("exit_code", 0).put("aggregated_output", json)));
		var claude = new CliMcpAgent.ClaudeParser(listener);
		claude.accept(new JSONObject("""
				{"type":"user","message":{"content":[{"type":"tool_result","content":[
				  {"type":"image","source":{"type":"base64","media_type":"image/jpeg","data":"Ag=="}}]}]}}
				"""));
		check(received.equals(List.of(json, json, "")), "chat receives intact JSON and image-only calls");
		check(attachments.equals(List.of("data:image/png;base64,AQ==", "data:image/jpeg;base64,Ag==")),
				"both CLIs preserve inline tool media");
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
