package com.loom.comfyui;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import com.loom.graph.Graph;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.sun.net.httpserver.HttpServer;

/**; exercises the real HTTP client against a local server. */
public final class LoomComfyUIModelTest {
    @Test
    void regression() throws Exception {
        byte[] model = "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n".getBytes(StandardCharsets.UTF_8);
        File input = File.createTempFile("loom-model-test", ".obj");
        Files.write(input.toPath(), model);
        AtomicInteger uploads = new AtomicInteger();
        AtomicReference<JSONObject> submitted = new AtomicReference<>();
        AtomicReference<String> query = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/upload/image", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            check(body.contains(".obj\"") && body.contains(new String(model, StandardCharsets.UTF_8)),
                    "upload must preserve extension and exact model bytes");
            uploads.incrementAndGet();
            byte[] response = "{\"name\":\"uploaded.obj\",\"subfolder\":\"loom\",\"type\":\"input\"}".getBytes();
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.createContext("/prompt", exchange -> {
            submitted.set(new JSONObject(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] response = "{\"prompt_id\":\"model-test\"}".getBytes();
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.createContext("/history/model-test", exchange -> {
            byte[] response = new JSONObject().put("model-test", new JSONObject()
                    .put("outputs", new JSONObject().put("2", new JSONObject().put("result",
                            new JSONArray().put("nested/model.obj [temp]").put(new JSONObject()).put(JSONObject.NULL))))
                    .put("status", new JSONObject().put("completed", true).put("status_str", "success")))
                    .toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.createContext("/view", exchange -> {
            query.set(exchange.getRequestURI().getRawQuery());
            exchange.sendResponseHeaders(200, model.length);
            exchange.getResponseBody().write(model);
            exchange.close();
        });
        server.start();
        String oldUrl = LoomComfyUI.COMFY_URL;
        Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
        cache.setAccessible(true);
        Object oldCache = cache.get(null);
        try {
            LoomComfyUI.COMFY_URL = "http://127.0.0.1:" + server.getAddress().getPort();
            cache.set(null, new JSONObject());
            JSONObject prompt = new JSONObject().put("1", new JSONObject().put("class_type", "Load3D")
                    .put("inputs", new JSONObject().put("model_file", "3d/existing.obj")));
            AutoComfyUIWorkflowNode node = new AutoComfyUIWorkflowNode(new Graph(), prompt);
            check(node.getAttribute("1.(Load3D): model_file").getType() == File.class, "model input must be File typed");
            check("3d/existing.obj".equals(node.getAttribute("1.(Load3D): model_file").getValue()), "retain server selection");
            node.setAttributeValue("1.(Load3D): model_file", input);
            node.execute();
            check(uploads.get() == 1, "Auto node must upload model files");
            check("loom/uploaded.obj".equals(submitted.get().getJSONObject("prompt").getJSONObject("1")
                    .getJSONObject("inputs").getString("model_file")), "prompt must contain uploaded server filename");
            File output = (File) node.getAttribute("model-0").getValue();
            check(output != null && Arrays.equals(model, Files.readAllBytes(output.toPath())), "download exact bytes");
            check(output.getAbsolutePath().equals(node.getAttribute("model-0-path").getValue()), "viewer path output");
            check(query.get().contains("type=temp") && query.get().contains("subfolder=nested"), "honor preview folder annotation");
            check(((java.util.List<?>) node.getAttribute("models").getValue()).size() == 1, "model collection");

            prompt.getJSONObject("1").getJSONObject("inputs").put("model_file", input.getAbsolutePath());
            check(LoomComfyUI.sendRequestResult(prompt, 5).models.size() == 1 && uploads.get() == 2, "API local path input");
            prompt.getJSONObject("1").getJSONObject("inputs").put("model_file", "3d/existing.obj");
            LoomComfyUI.sendRequestResult(prompt, 5);
            check(uploads.get() == 2, "server paths must not be uploaded");
            prompt.getJSONObject("1").getJSONObject("inputs").put("model_file", new JSONArray().put("7").put(0));
            LoomComfyUI.sendRequestResult(prompt, 5);
            check(submitted.get().getJSONObject("prompt").getJSONObject("1").getJSONObject("inputs")
                    .get("model_file") instanceof JSONArray, "preserve linked inputs");

            for (String key : new String[] { "3d", "models", "meshes", "mesh", "glb", "files" }) {
                JSONObject descriptor = new JSONObject().put("filename", "mesh.GLB")
                        .put("data", Base64.getEncoder().encodeToString(model));
                LoomComfyUI.OutputResult result = LoomComfyUI.convertJsonToOutputResult(new JSONObject().put("outputs",
                        new JSONObject().put("1", new JSONObject().put(key, new JSONArray().put(descriptor)))));
                check(result.models.size() == 1 && result.files.size() == 1 && result.outputs.size() == 1, "classify " + key);
            }
            check(!LoomComfyUI.isModelFile("model.safetensors"), "checkpoint is not geometry");
            check(!LoomComfyUI.isModelLoaderInput("CheckpointLoaderSimple", "model"), "checkpoint loader is unchanged");
            prompt.getJSONObject("1").getJSONObject("inputs").put("model_file",
                    new JSONObject().put("filename", "broken.glb").put("data", "%%%"));
            check(LoomComfyUI.sendRequestResult(prompt, 5).error != null, "invalid payload must fail explicitly");
            System.out.println("LoomComfyUI 3D model tests passed");
        } finally {
            LoomComfyUI.COMFY_URL = oldUrl;
            cache.set(null, oldCache);
            server.stop(0);
            Files.deleteIfExists(input.toPath());
        }
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
