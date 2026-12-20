package com.loom.comfyui;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** Lightweight direct-ComfyUI integration tests. */
public final class LoomComfyUIDirectApiTest {
    @Test
    void regression() throws Exception {
        submitsPollsDownloadsAndUploadsMedia();
        returnsPromptValidationErrors();
        returnsExecutionErrors();
        autoNodePreservesDefaultsAndEdits();
        standardNodePreservesSchemaOrder();
        System.out.println("LoomComfyUI direct API tests passed");
    }

    private static void standardNodePreservesSchemaOrder() throws Exception {
        // Nested schemas do not carry input_order. Preserve server declaration
        // order rather than JSONObject's hash order when mapping widget values.
        String info = """
                {"SaveDynamic":{"input":{"required":{"format":["COMFY_DYNAMICCOMBO_V3",{
                  "options":[{"key":"png","inputs":{"required":{
                    "z":["STRING",{}],"a":["STRING",{}]}}}]}]}}}}
                """;
        HttpServer server = server();
        server.createContext("/object_info", exchange -> sendBytes(exchange, 200,
                "application/json", info.getBytes(StandardCharsets.UTF_8)));
        server.start();
        try {
            com.loom.graph.nodes.ComfyuiWorkflowNode node = new com.loom.graph.nodes.ComfyuiWorkflowNode(
                    new com.loom.graph.Graph());
            java.lang.reflect.Method parse = node.getClass().getDeclaredMethod("parseWorkflow",
                    String.class, String.class, Object.class);
            parse.setAccessible(true);
            String workflow = """
                    {"nodes":[{"id":1,"type":"SaveDynamic","widgets_values":["png","first","second"]}]}
                    """;
            JSONObject result = (JSONObject) parse.invoke(node, workflow, url(server), new JSONObject());
            JSONObject inputs = result.getJSONObject("1").getJSONObject("inputs");
            check("first".equals(inputs.getString("format.z"))
                    && "second".equals(inputs.getString("format.a")),
                    "The standard workflow node must preserve nested schema order too");
        } finally {
            server.stop(0);
        }
    }

    private static void autoNodePreservesDefaultsAndEdits() throws Exception {
        AtomicReference<JSONObject> submitted = new AtomicReference<>();
        HttpServer server = server();
        server.createContext("/object_info", exchange -> sendJson(exchange, 200, new JSONObject()));
        server.createContext("/prompt", exchange -> {
            submitted.set(new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .getJSONObject("prompt"));
            sendJson(exchange, 200, new JSONObject().put("prompt_id", "defaults-test"));
        });
        server.createContext("/history/defaults-test", exchange -> sendJson(exchange, 200,
                new JSONObject().put("defaults-test", new JSONObject().put("outputs", new JSONObject())
                        .put("status", new JSONObject().put("completed", true).put("status_str", "success")))));
        server.start();
        String previous = LoomComfyUI.COMFY_URL;
        try {
            LoomComfyUI.COMFY_URL = url(server);
            LoomComfyUI.clearObjectInfoCache();
            JSONObject prompt = new JSONObject()
                    .put("1", new JSONObject().put("class_type", "LoadImage")
                            .put("inputs", new JSONObject().put("image", "already-uploaded.png")))
                    .put("2", new JSONObject().put("class_type", "KSampler")
                            .put("inputs", new JSONObject().put("steps", 25).put("denoise", 0.75)));
            com.loom.graph.nodes.AutoComfyUIWorkflowNode node = new com.loom.graph.nodes.AutoComfyUIWorkflowNode(
                    new com.loom.graph.Graph(), prompt);
            node.reset();
            node.setInputs();
            node.setAttribute("1.(LoadImage): image", null);
            node.setAttribute("edits", "{\"set\":{\"2\":{\"steps\":12,\"denoise\":0.5}}}");
            node.execute();
            check(node.getAttribute("error").getValue() == null, "Auto node execution failed");
            check("already-uploaded.png".equals(submitted.get().getJSONObject("1")
                    .getJSONObject("inputs").getString("image")), "Empty image control must preserve server filename");
            JSONObject inputs = submitted.get().getJSONObject("2").getJSONObject("inputs");
            check(inputs.getInt("steps") == 12 && inputs.getDouble("denoise") == 0.5,
                    "Unchanged defaults must not overwrite programmatic edits");
            node.setAttribute("2.(KSampler): steps", 40);
            node.execute();
            check(submitted.get().getJSONObject("2").getJSONObject("inputs").getInt("steps") == 40,
                    "Explicit terminal values must override the saved default");
        } finally {
            LoomComfyUI.COMFY_URL = previous;
            LoomComfyUI.clearObjectInfoCache();
            server.stop(0);
        }
    }

    private static void submitsPollsDownloadsAndUploadsMedia() throws Exception {
        byte[] png = testPng();
		byte[] mp4 = testMp4();
        AtomicReference<JSONObject> submitted = new AtomicReference<>();
        AtomicReference<Throwable> handlerFailure = new AtomicReference<>();
        AtomicReference<Map<String, String>> viewQuery = new AtomicReference<>();
		AtomicInteger uploadCount = new AtomicInteger();

        HttpServer server = server();
        server.createContext("/upload/image", exchange -> {
            try {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
                check(body.contains("name=\"subfolder\"\r\n\r\nloom"), "upload must target the loom subfolder");
                check(body.contains("filename=\"loom_"), "upload must use a stable content-derived name");
				boolean videoUpload = body.contains("Content-Type: video/mp4");
				uploadCount.incrementAndGet();
                sendJson(exchange, 200,
						new JSONObject().put("name", videoUpload ? "uploaded.mp4" : "uploaded.png")
								.put("subfolder", "loom").put("type", "input"));
            } catch (Throwable failure) {
                handlerFailure.set(failure);
                sendJson(exchange, 500, new JSONObject().put("error", String.valueOf(failure)));
            }
        });
        server.createContext("/prompt", exchange -> {
            submitted.set(new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            sendJson(exchange, 200, new JSONObject().put("prompt_id", "direct-test").put("number", 1));
        });
        server.createContext("/history/direct-test", exchange -> sendJson(exchange, 200,
                new JSONObject().put("direct-test", new JSONObject()
						.put("outputs", new JSONObject()
								.put("9", new JSONObject().put("images", new JSONArray()
										.put(new JSONObject().put("filename", "result image.png")
												.put("subfolder", "nested folder").put("type", "output"))))
								.put("10", new JSONObject().put("images", new JSONArray()
										.put(new JSONObject().put("filename", "ComfyUI_00001_.mp4")
												.put("subfolder", "video").put("type", "output")))
										.put("animated", new JSONArray().put(true))))
                        .put("status", new JSONObject().put("status_str", "success").put("completed", true)
                                .put("messages", new JSONArray())))));
        server.createContext("/view", exchange -> {
			Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
			if (query.get("filename").endsWith(".mp4")) {
				sendBytes(exchange, 200, "video/mp4", mp4);
			} else {
				viewQuery.set(query);
				sendBytes(exchange, 200, "image/png", png);
			}
        });
        server.start();

        String previousUrl = LoomComfyUI.COMFY_URL;
        try {
            LoomComfyUI.COMFY_URL = url(server);
            String base64 = Base64.getEncoder().encodeToString(png);
            check(base64.length() >= 256, "test image must exercise base64 media detection");
			byte[] encodedVideo = new byte[384];
			for (int i = 0; i < encodedVideo.length; i++) {
				encodedVideo[i] = (byte) (i * 31 + 7);
			}
			String videoBase64 = Base64.getEncoder().encodeToString(encodedVideo);
            JSONObject prompt = new JSONObject().put("1", new JSONObject().put("class_type", "LoadImage")
					.put("inputs", new JSONObject().put("image", base64)))
					.put("2", new JSONObject().put("class_type", "LoadVideo")
							.put("inputs", new JSONObject().put("file", videoBase64)
									.put("video-preview", "")));
            JSONObject workflow = new JSONObject().put("nodes", new JSONArray().put(new JSONObject().put("id", 1)));

            LoomComfyUI.OutputResult result = LoomComfyUI.sendRequestResult(prompt, workflow, 5);

            if (handlerFailure.get() != null) {
                throw new AssertionError("fake server handler failed", handlerFailure.get());
            }
            check(result.error == null, "successful prompt must not return an error: " + result.error);
			check(result.images.size() == 1 && result.videos.size() == 1 && result.files.size() == 2,
					"native image/video outputs must be downloaded and decoded while retaining both files");
			check(result.videos.get(0).getWidth() == 16 && result.videos.get(0).getHeight() == 16,
					"native SaveVideo's animated image preview must populate the Video output");
			check(result.files.stream().anyMatch(file -> file.getName().endsWith(".mp4")),
					"native SaveVideo must remain available through the File output");
			check(uploadCount.get() == 2, "image and native video inputs must both be uploaded");
            check(base64.equals(prompt.getJSONObject("1").getJSONObject("inputs").getString("image")),
                    "media preparation must not mutate the caller's prompt");
			check(videoBase64.equals(prompt.getJSONObject("2").getJSONObject("inputs").getString("file")),
					"native video preparation must not mutate the caller's prompt");

            JSONObject request = submitted.get();
            check(request != null && !request.optString("client_id").isBlank(), "submission must include client_id");
            check("loom/uploaded.png".equals(request.getJSONObject("prompt").getJSONObject("1")
                    .getJSONObject("inputs").getString("image")), "prompt must reference the uploaded input");
			check("loom/uploaded.mp4".equals(request.getJSONObject("prompt").getJSONObject("2")
					.getJSONObject("inputs").getString("file")),
					"native LoadVideo.file must reference the uploaded Video payload");
            check(request.getJSONObject("extra_data").getJSONObject("extra_pnginfo")
                    .getJSONObject("workflow").similar(workflow), "workflow metadata must use ComfyUI extra_data");

            Map<String, String> query = viewQuery.get();
            check("result image.png".equals(query.get("filename")), "filename query must be encoded");
            check("nested folder".equals(query.get("subfolder")), "subfolder query must be encoded");
            check("output".equals(query.get("type")), "output type must be sent to /view");
        } finally {
            LoomComfyUI.COMFY_URL = previousUrl;
            server.stop(0);
        }
    }

    private static void returnsPromptValidationErrors() throws Exception {
        HttpServer server = server();
        server.createContext("/prompt", exchange -> sendJson(exchange, 400, new JSONObject()
                .put("error", new JSONObject().put("type", "prompt_outputs_failed_validation")
                        .put("message", "Prompt validation failed"))
                .put("node_errors", new JSONObject().put("3", new JSONObject().put("errors", new JSONArray())))));
        server.start();

        String previousUrl = LoomComfyUI.COMFY_URL;
        try {
            LoomComfyUI.COMFY_URL = url(server);
            LoomComfyUI.OutputResult result = LoomComfyUI.sendRequestResult(new JSONObject(), 2);
            check(result.error != null, "validation failure must be returned");
            check("prompt_outputs_failed_validation".equals(result.error.optString("error_type")),
                    "validation error type must be preserved");
            check(result.error.has("node_errors"), "node validation details must be preserved");
        } finally {
            LoomComfyUI.COMFY_URL = previousUrl;
            server.stop(0);
        }
    }

    private static void returnsExecutionErrors() throws Exception {
        HttpServer server = server();
        server.createContext("/prompt", exchange ->
                sendJson(exchange, 200, new JSONObject().put("prompt_id", "failed-test")));
        server.createContext("/history/failed-test", exchange -> sendJson(exchange, 200,
                new JSONObject().put("failed-test", new JSONObject()
                        .put("outputs", new JSONObject())
                        .put("status", new JSONObject().put("status_str", "error").put("messages", new JSONArray()
                                .put(new JSONArray().put("execution_error").put(new JSONObject()
                                        .put("exception_type", "ValueError")
                                        .put("exception_message", "bad model")
                                        .put("node_id", "4").put("node_type", "CheckpointLoader"))))))));
        server.start();

        String previousUrl = LoomComfyUI.COMFY_URL;
        try {
            LoomComfyUI.COMFY_URL = url(server);
            LoomComfyUI.OutputResult result = LoomComfyUI.sendRequestResult(new JSONObject(), 2);
            check(result.error != null && "ValueError".equals(result.error.optString("error_type")),
                    "execution error type must be returned");
            check(result.error.optString("details").contains("Node 4"), "failing node must be identified");
        } finally {
            LoomComfyUI.COMFY_URL = previousUrl;
            server.stop(0);
        }
    }

    private static HttpServer server() throws IOException {
        return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static byte[] testPng() throws IOException {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, ((x * 37 + y * 17) << 8) ^ (x * y * 7919));
            }
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }

	private static byte[] testMp4() {
		return Base64.getDecoder().decode(
				"AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAAMVbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAACgAAQAAAQAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAAj90cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAACgAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAAABAAAAAABAAAAAQAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAAoAAAAAAABAAAAAAG3bWRpYQAAACBtZGhkAAAAAAAAAAAAAAAAAAAyAAAAAgBVxAAAAAAALWhkbHIAAAAAAAAAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAABYm1pbmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAASJzdGJsAAAAvnN0c2QAAAAAAAAAAQAAAK5hdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAABAAEABIAAAASAAAAAAAAAABFUxhdmM2Mi4yOC4xMDIgbGlieDI2NAAAAAAAAAAAAAAAGP//AAAANGF2Y0MBZAAK/+EAF2dkAAqs2V7ARAAAAwAEAAADAMg8SJZYAQAGaOvjyyLA/fj4AAAAABBwYXNwAAAAAQAAAAEAAAAUYnRydAAAAAAAAi3QAAAAAAAAABhzdHRzAAAAAAAAAAEAAAABAAACAAAAABxzdHNjAAAAAAAAAAEAAAABAAAAAQAAAAEAAAAUc3RzegAAAAAAAALKAAAAAQAAABRzdGNvAAAAAAAAAAEAAANFAAAAYnVkdGEAAABabWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAbWRpcmFwcGwAAAAAAAAAAAAAAAAtaWxzdAAAACWpdG9vAAAAHWRhdGEAAAABAAAAAExhdmY2Mi4xMi4xMDIAAAAIZnJlZQAAAtJtZGF0AAACrgYF//+q3EXpvebZSLeWLNgg2SPu73gyNjQgLSBjb3JlIDE2NSByMzIyMiBiMzU2MDVhIC0gSC4yNjQvTVBFRy00IEFWQyBjb2RlYyAtIENvcHlsZWZ0IDIwMDMtMjAyNSAtIGh0dHA6Ly93d3cudmlkZW9sYW4ub3JnL3gyNjQuaHRtbCAtIG9wdGlvbnM6IGNhYmFjPTEgcmVmPTMgZGVibG9jaz0xOjA6MCBhbmFseXNlPTB4MzoweDExMyBtZT1oZXggc3VibWU9NyBwc3k9MSBwc3lfcmQ9MS4wMDowLjAwIG1peGVkX3JlZj0xIG1lX3JhbmdlPTE2IGNocm9tYV9tZT0xIHRyZWxsaXM9MSA4eDhkY3Q9MSBjcW09MCBkZWFkem9uZT0yMSwxMSBmYXN0X3Bza2lwPTEgY2hyb21hX3FwX29mZnNldD0tMiB0aHJlYWRzPTEgbG9va2FoZWFkX3RocmVhZHM9MSBzbGljZWRfdGhyZWFkcz0wIG5yPTAgZGVjaW1hdGU9MSBpbnRlcmxhY2VkPTAgYmx1cmF5X2NvbXBhdD0wIGNvbnN0cmFpbmVkX2ludHJhPTAgYmZyYW1lcz0zIGJfcHlyYW1pZD0yIGJfYWRhcHQ9MSBiX2JpYXM9MCBkaXJlY3Q9MSB3ZWlnaHRiPTEgb3Blbl9nb3A9MCB3ZWlnaHRwPTIga2V5aW50PTI1MCBrZXlpbnRfbWluPTI1IHNjZW5lY3V0PTQwIGludHJhX3JlZnJlc2g9MCByY19sb29rYWhlYWQ9NDAgcmM9Y3JmIG1idHJlZT0xIGNyZj0yMy4wIHFjb21wPTAuNjAgcXBtaW49MCBxcG1heD02OSBxcHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTE6MS4wMACAAAAAFGWIhAAr//7Y5/Msp/Tau/CsxJmx");
	}

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> values = new HashMap<>();
        for (String pair : rawQuery.split("&")) {
            String[] parts = pair.split("=", 2);
            values.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(parts.length > 1 ? parts[1] : "", StandardCharsets.UTF_8));
        }
        return values;
    }

    private static void sendJson(HttpExchange exchange, int status, JSONObject body) throws IOException {
        sendBytes(exchange, status, "application/json", body.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] body)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
