package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import javax.swing.Icon;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.loom.graph.nodes.TextNode;
import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.neoloom.gui.CommandOption;
import com.neoloom.gui.SpotlightDisplay;

/** Regression checks for canonical module endpoint types. */
public final class ModuleEndpointTypeTest {

    @Test
    void regression() {
        System.setProperty("java.awt.headless", "true");
        Neu.configureNeuFonts();
        check(Settings.getFont().getFontName().contains("Geist Mono")
                        && Neu.font.getFontName().contains("Geist Mono")
                        && Fonts.FONT.getFontName().contains("Geist Mono"),
                "Neu and the shared UI palette must use the bundled Geist Mono face");
        for (CommandOption.ActionCategory category : CommandOption.ActionCategory.values()) {
            Icon icon = SpotlightDisplay.getCategoryIcon(category);
            check(icon != null && rendersInk(icon),
                    "Spotlight must render a JiConFont icon for " + category);
        }
        String[] names = { "Text", "Select", "Number", "True/False", "JSON",
                "Image", "Video", "List", "File", "Any" };
        Class<?>[] types = { String.class, String[].class, Double.class, Boolean.class,
                JSONObject.class, java.awt.image.BufferedImage.class,
                com.jinteractive.media.Video.class, JSONArray.class, File.class, Object.class };
        for (int i = 0; i < names.length; i++) {
            check(NeuNode.stringToClass(names[i]) == types[i], names[i] + " must map to its canonical class");
            check(names[i].equals(NeuNode.classToString(types[i])), types[i] + " must map back to " + names[i]);
        }
        java.awt.Color[] terminalColors = { Colors.brown, Colors.lightbrown, Colors.purple, Colors.yellow,
                Colors.green, Colors.blue, Colors.red, Colors.pink, Colors.lightgray, Colors.darkbrown };
        for (int i = 0; i < names.length; i++)
            check(terminalColors[i].equals(NeuNode.getColor(names[i])),
                    names[i] + " terminals must use the shared Colors palette");
        check(NeuNode.stringToClass("Integer") == Double.class
                        && "Number".equals(NeuNode.classToString(NeuNode.stringToClass("Integer"))),
                "Integer is a script alias and must resolve to the canonical Number type");
        check(NeuNode.stringToClass("unknown") == Object.class, "Unknown types fall back to Any");
        check(NeuNode.normalizeEndpointQuickValue(Double.class, "3.25") instanceof Double,
                "number quick values must normalize to Double");
        check(Boolean.TRUE.equals(NeuNode.normalizeEndpointQuickValue(Boolean.class, "true")),
                "boolean quick values must remain Boolean");
        check(NeuNode.normalizeEndpointQuickValue(JSONObject.class, "{\"ok\":true}") instanceof JSONObject,
                "JSON quick values must remain JSONObject");
        check(NeuNode.normalizeEndpointQuickValue(JSONArray.class, "[1,2]") instanceof JSONArray,
                "list quick values must remain JSONArray");
        check("aGVsbG8=".equals(NeuNode.normalizeEndpointQuickValue(BufferedImage.class, "aGVsbG8=")),
                "image quick values saved as base64 must survive card construction");
        check(NeuNode.normalizeEndpointQuickValue(BufferedImage.class, 42) == null,
                "non-image quick values must still be cleared for image endpoints");

        Graph graph = new Graph();
        ModuleInputNode input = new ModuleInputNode(graph, "amount", String.class);
        Attribute originalValue = input.getAttribute("value");
        input.setType(Double.class);
        check(input.getAttribute("value") == originalValue, "changing type must preserve attribute identity");
        check(input.getAttribute("value").getType() == Double.class
                        && input.getAttribute("output").getType() == Double.class,
                "input value and output terminals must both adopt Double");
        input.getAttribute("value").setValue(Double.valueOf(7.5d));
        input.execute();
        check(input.getAttribute("output").getValue() instanceof Double,
                "testing a Number module input must emit a Double");

        input.setType(Boolean.class);
        input.getAttribute("value").setValue(Boolean.TRUE);
        input.execute();
        check(input.getAttribute("output").getValue() instanceof Boolean,
                "testing a True/False module input must emit a Boolean");

        GraphicsPanel panel = createPanel();
        NeuNode display = new NeuNode(panel, new NodeGraph(), new Vector2D(), input);
        input.complete = true;
        input.executionTime = 1234;
        display.updateTitle();
        check("1s".equals(display.getSubtitle()) && !display.getTitle().contains("[1s]"),
                "execution timing must occupy the subtitle line instead of the title");
        Field quickValue = display.getInput("value");
        check(quickValue != null && quickValue.control.type == OmniType.BOOLEAN,
                "True/False must rebuild its quick value as a checkbox");
        check(quickValue.port.contextAction != null && display.getOutput("output").port.contextAction != null,
                "every Loom-backed terminal must expose the module-endpoint MagicHand shortcut");
        String inputMacro = NeuNode.buildCreateModuleEndpointScript(input.getAttribute("value"), 1234,
                "amount value", Boolean.TRUE);
        check(inputMacro.startsWith("createinput True/False \"amount value\"")
                        && inputMacro.contains("connect @1 1234") && inputMacro.endsWith("set \"true\""),
                "input-terminal macros must preserve type, quoted label, quick value, and target terminal");
        String outputMacro = NeuNode.buildCreateModuleEndpointScript(input.getAttribute("output"), 5678,
                "result", null);
        check(outputMacro.startsWith("createoutput True/False \"result_\"")
                        && outputMacro.endsWith("connect @1 5678"),
                "output-terminal macros must create and wire a matching ModuleOutput");
        Attribute choice = new Attribute(input, String.class, "preset", IOState.INPUT, false, "Warm")
                .setOptions("Neutral", "Warm");
        String selectMacro = NeuNode.buildCreateModuleEndpointScript(choice, 9012, "preset", "Warm");
        check(selectMacro.startsWith("createinput Select \"preset\"")
                        && selectMacro.contains("setoptions @3 \"Neutral\\nWarm\"")
                        && selectMacro.endsWith("set \"Warm\""),
                "choice-terminal macros must copy options and the selected quick value");
        input.setType(Double.class);
        input.properties.put("quick_value", Double.valueOf(2.5d));
        display.construct();
        quickValue = display.getInput("value");
        check(quickValue != null && quickValue.control.type == OmniType.NUMBER
                        && quickValue.control.getValue() instanceof Double,
                "Number must rebuild its quick value as a Double-only number editor");

        input.setType(String[].class);
        display.construct();
        display.setTerminalOptions("value", "Neutral\nWarm");
        Field selectValue = display.getInput("value");
        check(display.getControl("value options") != null
                        && "Neutral\nWarm".equals(display.getControl("value options").getText())
                        && "Neutral\nWarm".equals(input.properties.optString("options"))
                        && selectValue.control.options.length == 2,
                "Select option updates must populate the value-options editor, model, and dropdown together");
        display.construct();
        check(display.getControl("value options") != null
                        && "Neutral\nWarm".equals(display.getControl("value options").getText()),
                "the value-options editor must survive a Select node rebuild");
        display.setTerminalOptions("value", "${/definitely/missing/options-directory}");
        display.construct();
        check(display.getControl("value options") != null
                        && "${/definitely/missing/options-directory}"
                                .equals(display.getControl("value options").getText()),
                "dynamic Select option sources must not make the value-options editor disappear");

        Graph ordinaryGraph = new Graph();
        TextNode ordinaryNode = new TextNode(ordinaryGraph);
        Attribute ordinaryChoice = new Attribute(ordinaryNode, String.class, "tone", IOState.INPUT, false)
                .setOptions("Neutral", "Cool");
        ordinaryNode.addAttribute(ordinaryChoice);
        ordinaryNode.properties.put("quick_tone", "Warm");
        NeuNode ordinaryDisplay = new NeuNode(panel, new NodeGraph(), new Vector2D(), ordinaryNode);
        ordinaryDisplay.think(1.1f);
        JSONObject savedOrdinaryNode = new JSONObject(ordinaryDisplay.getSaveString());
        check("Warm".equals(ordinaryDisplay.getInput("tone").control.getValue())
                        && "Warm".equals(savedOrdinaryNode.getJSONObject("properties").optString("quick_tone")),
                "every option-backed node input must preserve its saved value while its options are stale");
        ordinaryDisplay.getInput("tone").control.setValue("Cool");
        check("Cool".equals(ordinaryNode.properties.optString("quick_tone")),
                "an explicit choice on an ordinary node must replace its saved value");
        Graph restoredOrdinaryGraph = Graph.fromJSON(ordinaryGraph.toJSON());
        check("Cool".equals(restoredOrdinaryGraph.getNodeList().get(0).properties.optString("quick_tone")),
                "ordinary node Select values must survive graph serialization");

        NeuNode autoComfyDisplay = null;
        NeuNode restoredAutoComfyDisplay = null;
        try {
            JSONObject samplerOptions = new JSONObject().put("KSamplerSelect",
                    comfyNodeInfo(new JSONObject().put("sampler_name",
                            new JSONArray().put(new JSONArray().put("euler").put("dpmpp_2m")))));
            java.lang.reflect.Field objectInfoCache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
            objectInfoCache.setAccessible(true);
            objectInfoCache.set(null, samplerOptions);

            JSONObject comfyPrompt = new JSONObject().put("96", new JSONObject()
                    .put("class_type", "KSamplerSelect")
                    .put("inputs", new JSONObject().put("sampler_name", "dpmpp_2m")));
            Graph autoComfyGraph = new Graph();
            AutoComfyUIWorkflowNode autoComfy = new AutoComfyUIWorkflowNode(autoComfyGraph, comfyPrompt);
            String samplerLabel = "96.(KSamplerSelect): sampler_name";
            Attribute sampler = autoComfy.getAttribute(samplerLabel);
            check(sampler != null && sampler.getOptions().equals(java.util.List.of("euler", "dpmpp_2m")),
                    "Auto ComfyUI combo metadata must become node Select options");

            autoComfyDisplay = new NeuNode(panel, new NodeGraph(), new Vector2D(), autoComfy);
            autoComfyDisplay.think(1.1f);
            check("dpmpp_2m".equals(autoComfyDisplay.getInput(samplerLabel).control.getValue())
                            && "dpmpp_2m".equals(autoComfy.properties.optString("quick_" + samplerLabel)),
                    "Auto ComfyUI Selects must save their workflow defaults");

            autoComfyDisplay.setTerminalOptions(samplerLabel, "euler");
            autoComfyDisplay.construct();
            JSONObject savedAutoComfy = new JSONObject(autoComfyDisplay.getSaveString());
            check("dpmpp_2m".equals(autoComfyDisplay.getInput(samplerLabel).control.getValue())
                            && "dpmpp_2m".equals(savedAutoComfy.getJSONObject("properties")
                                    .optString("quick_" + samplerLabel)),
                    "Auto ComfyUI option rebuilds must not reset a saved selection to the first option");

            autoComfyDisplay.getInput(samplerLabel).control.setValue("euler");
            Graph restoredAutoComfyGraph = Graph.fromJSON(autoComfyGraph.toJSON());
            AutoComfyUIWorkflowNode restoredAutoComfy =
                    (AutoComfyUIWorkflowNode) restoredAutoComfyGraph.getNodeList().get(0);
            restoredAutoComfyDisplay = new NeuNode(panel, new NodeGraph(), new Vector2D(), restoredAutoComfy);
            check("euler".equals(restoredAutoComfyDisplay.getInput(samplerLabel).control.getValue())
                            && "euler".equals(restoredAutoComfy.properties.optString("quick_" + samplerLabel)),
                    "explicit Auto ComfyUI Select choices must survive graph serialization");
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Auto ComfyUI Select persistence regression test failed", exception);
        } finally {
            if (restoredAutoComfyDisplay != null) restoredAutoComfyDisplay.destroy();
            if (autoComfyDisplay != null) autoComfyDisplay.destroy();
            LoomComfyUI.clearObjectInfoCache();
        }

        Graph selectDefinition = new Graph();
        ModuleInputNode selectInput = new ModuleInputNode(selectDefinition, "preset", String[].class);
        String unavailableOptions = "${/definitely/missing/module-options-directory}";
        selectInput.getAttribute("value").options = unavailableOptions;
        selectInput.properties.put("options", unavailableOptions);
        selectInput.properties.put("quick_value", "Warm");
        NeuNode selectInputDisplay = new NeuNode(panel, new NodeGraph(), new Vector2D(), selectInput);
        selectInputDisplay.think(2.1f);
        JSONObject savedSelectInput = new JSONObject(selectInputDisplay.getSaveString());
        check("Warm".equals(selectInputDisplay.getInput("value").control.getValue())
                        && "Warm".equals(savedSelectInput.getJSONObject("properties").optString("quick_value")),
                "a Select module input rebuild must not replace its default with a dynamic option source");

        selectInput.getAttribute("value").options = "Neutral\nCool";
        selectInput.properties.put("options", "Neutral\nCool");
        Graph parentGraph = new Graph();
        ModuleNode module = new ModuleNode(parentGraph, selectDefinition.toJSON());
        check("Warm".equals(module.properties.optString("quick_preset")),
                "a ModuleNode must inherit its Select default from the module definition");
        NeuNode moduleDisplay = new NeuNode(panel, new NodeGraph(), new Vector2D(), module);
        moduleDisplay.think(1.1f);
        JSONObject savedModule = new JSONObject(moduleDisplay.getSaveString());
        check("Warm".equals(moduleDisplay.getInput("preset").control.getValue())
                        && "Warm".equals(savedModule.getJSONObject("properties").optString("quick_preset")),
                "opening or saving a ModuleNode must not reset a temporarily unavailable Select default");
        moduleDisplay.getInput("preset").control.setValue("Cool");
        check("Cool".equals(module.properties.optString("quick_preset")),
                "an explicit Select choice must still replace the saved ModuleNode default");
        Graph restoredParent = Graph.fromJSON(parentGraph.toJSON());
        ModuleNode restoredModule = (ModuleNode) restoredParent.getNodeList().get(0);
        check("Cool".equals(restoredModule.properties.optString("quick_preset")),
                "an explicitly selected ModuleNode default must survive graph serialization");

        ModuleOutputNode output = new ModuleOutputNode(graph, "amount", String.class);
        output.setType(Double.class);
        check(output.getAttribute("value").getType() == Double.class,
                "module output terminals must adopt the selected runtime type");

        ordinaryDisplay.destroy();
        selectInputDisplay.destroy();
        moduleDisplay.destroy();
        display.destroy();

        System.out.println("Module endpoint type tests passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static JSONObject comfyNodeInfo(JSONObject required) {
        JSONArray order = new JSONArray();
        for (String name : required.keySet()) order.put(name);
        return new JSONObject()
                .put("input", new JSONObject().put("required", required).put("optional", new JSONObject()))
                .put("input_order", new JSONObject().put("required", order).put("optional", new JSONArray()))
                .put("output", new JSONArray());
    }

    private static boolean rendersInk(Icon icon) {
        BufferedImage image = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try { icon.paintIcon(null, graphics, 0, 0); }
        finally { graphics.dispose(); }
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++)
            if ((image.getRGB(x, y) >>> 24) != 0) return true;
        return false;
    }

    private static GraphicsPanel createPanel() {
        GraphicsPanel panel = new GraphicsPanel(60) {
            private static final long serialVersionUID = 1L;
            @Override public void init() { }
            @Override public void drawGui(Graphics2D graphics) { }
            @Override public void draw(Graphics2D graphics) { }
            @Override public void update(float delta) { }
            @Override public void onMouseDrag(ButtonType button) { }
        };
        panel.setSize(900, 650);
        return panel;
    }
}
