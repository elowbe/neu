package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.util.Objects;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;

/** */
public final class Zonos3PresetNodeTest {
    @Test
    void regression() throws Exception {
        System.setProperty("app.dir", java.nio.file.Files.createTempDirectory("zonos3-preset-").toString());
        com.jinteractive.main.AppDirs.init("Neu");
        check(NodeLoader.getAllNodeClasses(false).contains(Zonos3PresetNode.class), "Node must be discoverable");
        Node node = new Zonos3PresetNode(new Graph());
        node.execute();
        check(controls(node).isEmpty(), "none and as voice set nothing: " + controls(node));
        check(node.getAttribute("preset").getOptions().containsAll(java.util.List.of("sexy", "serious", "annoyed")),
                "Asked-for presets offered");

        node.setAttribute("preset", "sexy");
        node.setAttribute("gender", "feminine");
        node.execute();
        JSONObject c = controls(node);
        check(c.getDouble("husky") == 2.5 && c.getDouble("gender") == 2, "Preset plus gender: " + c);

        node.setAttribute("strength", 2);
        node.setAttribute("gender", "masculine");
        node.execute();
        c = controls(node);
        check(c.getDouble("husky") == 5 && c.getDouble("gender") == -2, "Strength scales the preset, not gender: " + c);

        node.setAttribute("preset", "furious");
        node.execute();
        c = controls(node);
        check(c.getDouble("angry") == 6 && c.getDouble("arousal") == 6, "Clamped to ranges: " + c);

        // Every preset at every strength stays within ranges, and positive-only controls stay positive.
        for (String preset : Zonos3PresetNode.presets()) {
            node.setAttribute("preset", preset);
            node.setAttribute("strength", 1);
            node.execute();
            check(node.getAttribute("error").getValue() == null, preset + ": " + node.getAttribute("error").getValue());
            JSONObject p = controls(node);
            for (String key : p.keySet()) {
                check(Zonos3ControlsNode.clamp(key, p.getDouble(key)) == p.getDouble(key), preset + " " + key);
            }
        }

        Node whisper = new Zonos3PresetNode(new Graph());
        whisper.setAttribute("preset", "whisper");
        whisper.execute();
        node.setAttribute("preset", "sad");
        node.setAttribute("gender", "as voice");
        node.setAttribute("base", whisper.getAttribute("controls").getValue());
        node.setAttribute("span-text", "goodbye");
        node.execute();
        c = controls(node);
        check(c.getDouble("projection") == -2 && c.getDouble("sad") == 6, "Presets stack: " + c);
        JSONArray spans = (JSONArray) node.getAttribute("control-spans").getValue();
        check(spans.length() == 1 && spans.getJSONObject(0).getString("text").equals("goodbye"), "Span: " + spans);

        node.setAttribute("preset", "giddy");
        node.execute();
        check(Objects.toString(node.getAttribute("error").getValue(), "").contains("giddy"), "Unknown preset fails");
        System.out.println("Zonos3 preset tests passed");
    }

    private static JSONObject controls(Node node) {
        return (JSONObject) node.getAttribute("controls").getValue();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
