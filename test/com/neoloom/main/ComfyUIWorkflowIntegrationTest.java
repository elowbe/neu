package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import org.json.JSONObject;
import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.comfyui.ComfyWorkflowProcessor;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Graph;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;

/** Headless UI regression using the supplied Qwen workflow and captured server schema. */
public final class ComfyUIWorkflowIntegrationTest {
    @Test
    void regression() throws Exception {
        main(new String[] {});
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Path fixtures = Path.of("test/resources/comfyui");
        JSONObject workflow = new JSONObject(Files.readString(fixtures.resolve("qwen-image-edit.json")));
        JSONObject info = ComfyWorkflowProcessor.parseObjectInfo(
                Files.readString(fixtures.resolve("qwen-object-info.json")));
        Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
        cache.setAccessible(true);
        cache.set(null, info);
        Neu.configureNeuFonts();
        GraphicsPanel panel = new GraphicsPanel(60) {
            @Override public void init() { }
            @Override public void drawGui(Graphics2D g) { }
            @Override public void draw(Graphics2D g) { }
            @Override public void update(float delta) { }
            @Override public void onMouseDrag(ButtonType button) { }
        };
        panel.setSize(1200, 900);
        Graph graph = new Graph();
        AutoComfyUIWorkflowNode node = new AutoComfyUIWorkflowNode(graph, workflow);
        NeuNode display = new NeuNode(panel, new NodeGraph(), new Vector2D(), node);
        NeuNode restoredDisplay = null;
        try {
            String prompt = "459:474.(TextEncodeQwenImage21): prompt";
            String seed = "459:458.(KSampler): seed";
            String bitDepth = "461.(SaveImageAdvanced): format.bit_depth";
            check(display.getInput(prompt).control.getText().startsWith("Keep the character"),
                    "Neu must display the promoted prompt");
            check(display.getInput(bitDepth).control.type == OmniType.SELECT,
                    "Dynamic combo children must display as Selects");
            display.setInputs();
            node.reset();
            node.setInputs();
            check(node.isReady(), "Neu snapshots and graph reset must preserve all workflow defaults");
            check(((Number) node.getAttribute(seed).getValue()).longValue() == 309636262762313L,
                    "The numeric control must preserve the 15-digit seed");
            check("3528bb01-ed9e-4f04-bf0f-5ae7b28d563a.png".equals(
                    node.getAttribute("470.(LoadImage): image").getValue()),
                    "An empty image editor must retain the server-side filename");
            display.getInput(prompt).control.setValue("A saved user edit");
            display.getInput(seed).control.setValue("9007199254740993");
            display.getInput(bitDepth).control.setValue("16-bit");
            display.setInputs();
            node.refreshWorkflowInputs();
            display.construct();
            check("A saved user edit".equals(display.getInput(prompt).control.getText()),
                    "Refreshing terminals must preserve edited values");
            AutoComfyUIWorkflowNode restored = (AutoComfyUIWorkflowNode)
                    Graph.fromJSON(graph.toJSON()).getNodeList().get(0);
            restoredDisplay = new NeuNode(panel, new NodeGraph(), new Vector2D(), restored);
            check("16-bit".equals(restoredDisplay.getInput(bitDepth).control.getValue()),
                    "Dynamic combo edits must survive graph serialization");
            check("9007199254740993".equals(restoredDisplay.getInput(seed).control.getText()),
                    "Integer values above 2^53 must survive editing and serialization exactly");
            if (args.length == 2) {
                String[] imageTerminals = {"470.(LoadImage): image", "475.(LoadImage): image"};
                for (int i = 0; i < 2; i++) {
                    java.awt.image.BufferedImage source = javax.imageio.ImageIO.read(Path.of(args[i]).toFile());
                    display.getInput(imageTerminals[i]).control.setValue(source);
                    display.setInputs();
                    node.reset();
                    node.setInputs();
                    byte[] encoded = java.util.Base64.getDecoder().decode(
                            (String) node.getAttribute(imageTerminals[i]).getValue());
                    java.awt.image.BufferedImage restoredImage = javax.imageio.ImageIO.read(
                            new java.io.ByteArrayInputStream(encoded));
                    check(restoredImage.getWidth() == source.getWidth()
                            && restoredImage.getHeight() == source.getHeight(),
                            "Attached image must propagate through the Neu editor and graph reset");
                }
            }
            check(ComfyWorkflowProcessor.isWorkflowDocument(workflow)
                    && !ComfyWorkflowProcessor.isWorkflowDocument(new JSONObject().put("theme", "dark")),
                    "JSON import must distinguish workflows from generic files");
            for (String name : new String[] {"bypassNodes", "disableNodes"}) {
                check(node.getAttribute(name).getType() == Object.class,
                        "Neu selector terminals must allow collection connections");
                for (Object selectors : new Object[] {new org.json.JSONArray().put("459:469"),
                        new java.util.ArrayList<>(java.util.List.of("459:469")), new String[] {"459:469"},
                        "459:469"}) {
                    display.getInput(name).control.setValue(selectors);
                    display.setInputs();
                    node.reset();
                    node.setInputs();
                    org.json.JSONArray normalized = ComfyWorkflowProcessor.mergeNodeModeEdits(null,
                            node.getAttribute(name).getValue(), null).getJSONArray("bypass");
                    check(normalized.length() == 1 && "459:469".equals(normalized.getString(0)),
                            "Neu must preserve text and collection selector values through reset");
                }
            }
            System.out.println("Neu ComfyUI controls, defaults, precision, refresh and save/reload passed");
        } finally {
            if (restoredDisplay != null) restoredDisplay.destroy();
            display.destroy();
            LoomComfyUI.clearObjectInfoCache();
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
