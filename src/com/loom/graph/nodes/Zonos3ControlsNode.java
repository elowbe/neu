package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/** Builds the controls and control-spans JSON of a Zonos3 node from one input per control. */
public final class Zonos3ControlsNode extends Node {
    {
        nodeDescription = "Sets ZONOS3 voice and delivery controls without writing JSON; connect controls to a Zonos3 node's controls. Each input is a dose and 0 leaves that control alone. Voice: gender, age, pitch, intonation (-3..3). Texture: deep, bright, husky, raspy, soft, authority (0..6), room (-4..6). Delivery: projection (-3 whispers..4 loud), pace (-3..3), chatty (-5..5), hesitant (-8..20), lively (-16..16), emphasis (0..6). Mood: valence, arousal (-6..6), angry, happy (0..6), sad, calm (0..8), scared (0..14), confused (0..4). accent picks one with accent-strength (0..2). Doses outside a range are clamped to it. base merges in other controls, such as another Zonos3 Controls node. With span-text set, control-spans applies these controls to just those words, appended to the spans connected to spans, so several nodes chain into a Zonos3 node's control-spans. Voice, texture and accent controls need speaker-mode embedding.";
    }

    /** The studio's controls as the node's inputs: input name, the server's id, dose range. */
    private record Control(String input, String id, double min, double max) {
    }

    private static final List<Control> CONTROLS = List.of(
            new Control("gender", "gender", -3, 3), new Control("age", "age", -3, 3),
            new Control("pitch", "pitch", -3, 3), new Control("intonation", "range", -3, 3),
            new Control("deep", "deep", 0, 6), new Control("bright", "bright", 0, 6),
            new Control("husky", "husky", 0, 6), new Control("raspy", "raspy", 0, 6),
            new Control("soft", "soft", 0, 6), new Control("authority", "authority", 0, 6),
            new Control("room", "room", -4, 6), new Control("projection", "projection", -3, 4),
            new Control("pace", "pace", -3, 3), new Control("chatty", "chatty", -5, 5),
            new Control("hesitant", "hesitant", -8, 20), new Control("lively", "lively", -16, 16),
            new Control("emphasis", "emphasis", 0, 6), new Control("valence", "valence", -6, 6),
            new Control("arousal", "arousal", -6, 6), new Control("angry", "angry", 0, 6),
            new Control("happy", "happy", 0, 6), new Control("sad", "sad", 0, 8),
            new Control("calm", "calm", 0, 8), new Control("scared", "scared", 0, 14),
            new Control("confused", "confused", 0, 4));

    /** A dose of the control with this server id, clamped to its range; raw and accent keys pass through. */
    static double clamp(String id, double dose) {
        for (Control control : CONTROLS) {
            if (control.id().equals(id)) {
                return Math.max(control.min(), Math.min(control.max(), dose));
            }
        }
        return id.equals("mandarin") ? Math.max(0, Math.min(1.5, dose))
                : ACCENTS.stream().map(Zonos3ControlsNode::accentId).anyMatch(id::equals) ? Math.max(0, Math.min(2, dose))
                : dose;
    }

    private static final String NO_ACCENT = "none";
    /** Accent ids before the dash, as the server names them; Mandarin goes to 1.5, the rest to 2. */
    static final List<String> ACCENTS = List.of(NO_ACCENT, "american - North America", "british - England",
            "scottish - Scotland", "irish - Ireland", "welsh - Wales", "australian - Australia", "indian - India",
            "hin - Hindi", "spa - Spanish", "fra - French", "por - Portuguese", "deu - German", "vie - Vietnamese",
            "pol - Polish", "mandarin - Mandarin");

    public Zonos3ControlsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "base", IOState.INPUT, false));
        for (Control control : CONTROLS) {
            addAttribute(new Attribute(this, Number.class, control.input(), IOState.INPUT, false, 0));
        }
        addAttribute(new Attribute(this, String.class, "accent", IOState.INPUT, false, NO_ACCENT).setOptions(ACCENTS));
        addAttribute(new Attribute(this, Number.class, "accent-strength", IOState.INPUT, false, 1));
        addAttribute(new Attribute(this, String.class, "span-text", IOState.INPUT, false, ""));
        addAttribute(new Attribute(this, Object.class, "spans", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "controls", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "control-spans", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        setAttribute("error", null);
        setAttribute("controls", null);
        setAttribute("control-spans", null);
        try {
            JSONObject controls = base();
            for (Control control : CONTROLS) {
                double dose = number(control.input(), control.min(), control.max());
                if (dose != 0) {
                    controls.put(control.id(), dose);
                }
            }
            String accent = Objects.toString(getAttribute("accent").getValue(), "").trim();
            int dash = accent.indexOf(" - ");
            accent = (dash < 0 ? accent : accent.substring(0, dash)).trim().toLowerCase();
            if (!accent.isEmpty() && !accent.equals(NO_ACCENT)) {
                if (ACCENTS.stream().map(Zonos3ControlsNode::accentId).noneMatch(accent::equals)) {
                    throw new IllegalArgumentException("Unknown accent \"" + accent + "\"");
                }
                double strength = number("accent-strength", 0, accent.equals("mandarin") ? 1.5 : 2);
                if (strength != 0) {
                    controls.put(accent, strength);
                }
            }
            setAttribute("controls", controls);

            JSONArray spans = spans();
            String words = Objects.toString(getAttribute("span-text").getValue(), "");
            if (!words.isBlank() && !controls.isEmpty()) {
                spans.put(new JSONObject().put("text", words).put("controls", controls));
            }
            setAttribute("control-spans", spans);
        } catch (RuntimeException e) {
            setAttribute("error", e.getMessage());
        }
    }

    private static String accentId(String option) {
        int dash = option.indexOf(" - ");
        return dash < 0 ? option : option.substring(0, dash);
    }

    private double number(String name, double min, double max) {
        Object raw = getAttribute(name).getValue();
        if (raw == null || raw.toString().isBlank()) {
            return 0;
        }
        double value;
        try {
            value = raw instanceof Number n ? n.doubleValue() : Double.parseDouble(raw.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " must be a number, not \"" + raw + "\"");
        }
        if (Double.isNaN(value)) {
            throw new IllegalArgumentException(name + " must be a number");
        }
        return Math.max(min, Math.min(max, value));
    }

    private JSONObject base() {
        Object raw = getAttribute("base").getValue();
        if (raw == null || raw == JSONObject.NULL || raw.toString().isBlank()) {
            return new JSONObject();
        }
        try {
            // A copy, so a connected node's output is not changed.
            return new JSONObject((raw instanceof Map<?, ?> map ? new JSONObject(map) : new JSONObject(raw.toString()))
                    .toString());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("base must be a JSON object of controls: " + e.getMessage());
        }
    }

    private JSONArray spans() {
        Object raw = getAttribute("spans").getValue();
        if (raw == null || raw == JSONObject.NULL || raw.toString().isBlank()) {
            return new JSONArray();
        }
        try {
            // A copy, so a connected node's output is not changed.
            return raw instanceof Iterable<?> items && !(raw instanceof JSONArray)
                    ? new JSONArray(new JSONArray(toList(items)).toString())
                    : new JSONArray(raw.toString());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("spans must be a JSON array of control spans: " + e.getMessage());
        }
    }

    private static List<Object> toList(Iterable<?> items) {
        List<Object> list = new ArrayList<>();
        items.forEach(list::add);
        return list;
    }
}
