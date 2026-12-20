package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.util.Objects;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;

/** */
public final class Zonos3ControlsNodeTest {
    @Test
    void regression() throws Exception {
        System.setProperty("app.dir", java.nio.file.Files.createTempDirectory("zonos3-controls-").toString());
        com.jinteractive.main.AppDirs.init("Neu");
        check(NodeLoader.getAllNodeClasses(false).contains(Zonos3ControlsNode.class), "Node must be discoverable");
        Node node = new Zonos3ControlsNode(new Graph());
        node.execute();
        check(controls(node).isEmpty(), "All zero sets nothing: " + controls(node));
        check(((JSONArray) node.getAttribute("control-spans").getValue()).isEmpty(), "No span without span-text");

        node.setAttribute("happy", 3);
        node.setAttribute("pace", "-1");
        node.setAttribute("intonation", 2);
        node.setAttribute("scared", 99);
        node.setAttribute("angry", -2);
        node.setAttribute("accent", "british - England");
        node.setAttribute("accent-strength", 1.5);
        node.execute();
        JSONObject c = controls(node);
        check(c.getDouble("happy") == 3 && c.getDouble("pace") == -1, "Doses pass through: " + c);
        check(c.getDouble("range") == 2, "intonation is the server's range: " + c);
        check(c.getDouble("scared") == 14, "Clamped to its range: " + c);
        check(!c.has("angry"), "A one-sided control clamps a negative dose to 0: " + c);
        check(c.getDouble("british") == 1.5, "Accent by id: " + c);

        node.setAttribute("accent", "mandarin - Mandarin");
        node.setAttribute("accent-strength", 2);
        node.execute();
        check(controls(node).getDouble("mandarin") == 1.5, "Mandarin tops out at 1.5");

        Node first = new Zonos3ControlsNode(new Graph());
        first.setAttribute("projection", -2);
        first.setAttribute("span-text", "between you and me");
        first.execute();
        node.setAttribute("base", new JSONObject().put("calm", 4).put("mood.valence", 1));
        node.setAttribute("spans", first.getAttribute("control-spans").getValue());
        node.setAttribute("span-text", "Hello");
        node.execute();
        JSONArray spans = (JSONArray) node.getAttribute("control-spans").getValue();
        check(spans.length() == 2, "Spans chain: " + spans);
        check(spans.getJSONObject(0).getJSONObject("controls").getDouble("projection") == -2, "First span kept");
        check(controls(node).getDouble("calm") == 4 && controls(node).getDouble("mood.valence") == 1, "Base merges");
        check(((JSONArray) first.getAttribute("control-spans").getValue()).length() == 1, "Inputs not changed");

        node.setAttribute("pace", "fast");
        node.execute();
        check(Objects.toString(node.getAttribute("error").getValue(), "").contains("pace"), "Bad numbers fail");
        System.out.println("Zonos3 controls tests passed");
    }

    private static JSONObject controls(Node node) {
        return (JSONObject) node.getAttribute("controls").getValue();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
