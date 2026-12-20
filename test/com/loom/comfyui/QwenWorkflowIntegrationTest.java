package com.loom.comfyui;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.json.JSONArray;
import org.json.JSONObject;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;

/** Runs offline by default. --live URL IMAGE1 IMAGE2 OUTPUT_DIR runs the real workflow. */
public final class QwenWorkflowIntegrationTest {
    @Test
    void regression() throws Exception {
        main(new String[] {});
    }

    public static void main(String[] args) throws Exception {
        Path fixtures = Path.of("test/resources/comfyui");
        JSONObject workflow = new JSONObject(Files.readString(fixtures.resolve("qwen-image-edit.json")));
        JSONObject info = ComfyWorkflowProcessor.parseObjectInfo(
                Files.readString(fixtures.resolve("qwen-object-info.json")));
        JSONObject prompt = ComfyWorkflowProcessor.toApiPrompt(workflow, info);
        assertQwenPrompt(prompt);
        JSONObject modeEdits = ComfyWorkflowProcessor.mergeNodeModeEdits(null,
                new String[] {"459:469"}, new java.util.ArrayList<>(java.util.List.of("459:456")));
        JSONObject edited = ComfyWorkflowProcessor.prepare(workflow, info, modeEdits);
        check(!edited.has("459:469") && !edited.has("459:456"),
                "Collection selectors must target nodes inside the supplied Qwen subgraph");
        check("459:451".equals(inputs(edited, "459:458").getJSONArray("model").getString(0)),
                "Bypassing QwenImage21Cache must connect KSampler directly to UNETLoader");
        check(!inputs(edited, "459:468").has("on_true"),
                "Disabling the unused latent branch must remove its connection");
        JSONObject dynamicWorkflow = new JSONObject().put("nodes", new JSONArray().put(new JSONObject()
                .put("id", 1).put("type", "SaveImageAdvanced").put("widgets_values", new JSONArray()
                        .put("test").put("avif").put("auto").put("HDR PQ").put(18)
                        .put("animated").put(12.5).put(0))));
        JSONObject animated = inputs(ComfyWorkflowProcessor.toApiPrompt(dynamicWorkflow, info), "1");
        check(animated.getDouble("format.save_mode.fps") == 12.5
                && animated.getInt("format.save_mode.loop_count") == 0,
                "Nested dynamic combos must preserve declaration order and dotted paths");
        dynamicWorkflow.getJSONArray("nodes").getJSONObject(0)
                .put("widgets_values", new JSONArray().put("test").put("png"));
        check("8-bit".equals(inputs(ComfyWorkflowProcessor.toApiPrompt(dynamicWorkflow, info), "1")
                .getString("format.bit_depth")), "Missing dynamic children must use schema defaults");
        check(workflow.similar(new JSONObject(Files.readString(fixtures.resolve("qwen-image-edit.json")))),
                "Conversion must not mutate the workflow");

        Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
        cache.setAccessible(true);
        cache.set(null, info);
        Graph graph = new Graph();
        AutoComfyUIWorkflowNode node = new AutoComfyUIWorkflowNode(graph, workflow);
        check(!node.properties.has("workflowConversionWarning"), "Import must succeed");
        for (String name : new String[] {"prompt", "negative_prompt", "resolution"})
            check(node.getAttribute("459:474.(TextEncodeQwenImage21): " + name) != null,
                    "Missing promoted terminal " + name);
        check(node.getAttribute("461.(SaveImageAdvanced): format.bit_depth").hasOptions(),
                "Nested combo terminals must retain their choices");
        check(node.getAttribute("459:458.(KSampler): seed").getType() == Long.class,
                "The seed must retain its full integer precision");
        node.reset();
        node.setInputs();
        check(node.isReady() && node.isValid(), "Workflow defaults must survive reset without Neu");
        AutoComfyUIWorkflowNode restored = (AutoComfyUIWorkflowNode)
                Graph.fromJSON(graph.toJSON()).getNodeList().get(0);
        restored.reset();
        restored.setInputs();
        check(restored.isReady(), "Defaults must survive graph serialization");
        check(restored.getAttribute("461.(SaveImageAdvanced): format.input_color_space") != null,
                "Dynamic terminals must survive graph serialization");
        // Saved definitions also allow terminal discovery when the server is offline.
        cache.set(null, new JSONObject());
        String previousUrl = LoomComfyUI.COMFY_URL;
        LoomComfyUI.COMFY_URL = "http://127.0.0.1:1";
        LoomComfyUI.clearObjectInfoCache();
        AutoComfyUIWorkflowNode offline = (AutoComfyUIWorkflowNode)
                Graph.fromJSON(graph.toJSON()).getNodeList().get(0);
        check(offline.getAttribute("459:474.(TextEncodeQwenImage21): prompt") != null,
                "Saved schema must preserve terminals while offline");
        LoomComfyUI.COMFY_URL = previousUrl;
        cache.set(null, info);

        if (args.length > 0 && "--live".equals(args[0])) {
            if (args.length != 5) throw new IllegalArgumentException("--live URL IMAGE1 IMAGE2 OUTPUT_DIR");
            LoomComfyUI.COMFY_URL = args[1];
            LoomComfyUI.clearObjectInfoCache();
            node = new AutoComfyUIWorkflowNode(new Graph(), workflow);
            node.reset();
            node.setInputs();
            node.setAttribute("470.(LoadImage): image", ImageIO.read(new File(args[2])));
            node.setAttribute("475.(LoadImage): image", ImageIO.read(new File(args[3])));
            check(node.isReady(), "Attached images and saved defaults must be ready to execute");
            node.execute();
            JSONObject prepared = (JSONObject) node.getAttribute("preparedPrompt").getValue();
            Path output = Path.of(args[4]);
            Files.createDirectories(output);
            if (prepared != null) Files.writeString(output.resolve("prepared-prompt.json"), prepared.toString(2));
            check(node.getAttribute("error").getValue() == null,
                    "Live execution failed: " + node.getAttribute("error").getValue());
            BufferedImage image = (BufferedImage) node.getAttribute("image-0").getValue();
            check(image != null, "The real server must return an image");
            ImageIO.write(image, "png", output.resolve("qwen-edit-result.png").toFile());
            System.out.println("Live Qwen edit passed: " + image.getWidth() + "x" + image.getHeight()
                    + " -> " + output.resolve("qwen-edit-result.png"));
        }
        LoomComfyUI.clearObjectInfoCache();
        System.out.println("Qwen workflow conversion, terminals, reset and serialization passed");
    }

    static void assertQwenPrompt(JSONObject prompt) {
        JSONObject encode = inputs(prompt, "459:474");
        check(encode.getString("prompt").startsWith("Keep the character and pose"), "Promoted prompt lost");
        check(encode.getString("negative_prompt").isEmpty(), "Empty negative prompt is a valid value");
        check(encode.getInt("resolution") == 0, "Resolution must remain zero");
        check(encode.getJSONArray("images.image_1").similar(new JSONArray().put("470").put(0)),
                "First image must propagate into the subgraph");
        check(encode.getJSONArray("images.image_2").similar(new JSONArray().put("475").put(0)),
                "Second image must propagate into the subgraph");
        check(!encode.has("images.image_3"), "Disconnected optional images must be omitted");
        JSONObject sampler = inputs(prompt, "459:458");
        check(sampler.getLong("seed") == 309636262762313L, "Seed mapped incorrectly");
        check(sampler.getInt("steps") == 25 && sampler.getDouble("cfg") == 1, "Sampler values shifted");
        check("euler".equals(sampler.getString("sampler_name"))
                && "simple".equals(sampler.getString("scheduler")), "Sampler choices shifted");
        check(inputs(prompt, "459:456").getJSONArray("width").getString(0).equals("478"),
                "A linked promoted widget must retain its connection");
        check(!inputs(prompt, "459:468").getBoolean("switch"), "False must remain false");
        check(inputs(prompt, "459:451").getString("unet_name").startsWith("qwen_image_2.1_"),
                "Promoted model name lost");
        JSONObject save = inputs(prompt, "461");
        check("8-bit".equals(save.getString("format.bit_depth"))
                && "sRGB".equals(save.getString("format.input_color_space")),
                "Dynamic combo children must retain their positional values and dotted names");
        check(prompt.length() == 14, "Only executable nodes should be submitted: " + prompt.length());
    }

    private static JSONObject inputs(JSONObject prompt, String id) { return prompt.getJSONObject(id).getJSONObject("inputs"); }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
