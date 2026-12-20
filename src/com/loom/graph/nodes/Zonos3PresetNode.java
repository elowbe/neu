package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/** Ready-made ZONOS3 controls for moods and speaking tasks, with gender chosen separately. */
public final class Zonos3PresetNode extends Node {
    {
        nodeDescription = "Picks ZONOS3 controls from a list of presets for moods (serious, sexy, annoyed, angry, happy, sad, scared, calm, bored, sarcastic, flirty, menacing and more) and speaking tasks (narrator, news anchor, audiobook, announcer, customer service, teacher, ASMR, phone call and more). gender is a separate dropdown that moves the voice more feminine or masculine, or leaves it as it is. strength scales the preset (1 as designed, 0 off, 2 twice as strong); doses are clamped to each control's range. base adds other controls, such as another preset or a Zonos3 Controls node, so presets stack. Connect controls to a Zonos3 node's controls; with span-text set, control-spans applies the preset to just those words, after any spans connected to spans. Gender, age, pitch and texture need speaker-mode embedding and do not apply in spans.";
    }

    private static final Map<String, JSONObject> PRESETS = new LinkedHashMap<>();

    private static void preset(String name, Object... doses) {
        JSONObject controls = new JSONObject();
        for (int i = 0; i < doses.length; i += 2) {
            controls.put((String) doses[i], ((Number) doses[i + 1]).doubleValue());
        }
        PRESETS.put(name, controls);
    }

    static {
        preset("none");
        // Moods
        preset("serious", "authority", 2, "valence", -1, "chatty", -2, "lively", -2, "range", -1);
        preset("sexy", "husky", 2.5, "soft", 2, "pitch", -0.5, "pace", -1, "projection", -0.5, "arousal", -1,
                "valence", 1);
        preset("flirty", "happy", 2, "valence", 3, "husky", 1.5, "chatty", 2, "lively", 2);
        preset("romantic", "soft", 2.5, "calm", 3, "valence", 2, "pace", -1);
        preset("annoyed", "angry", 2, "valence", -2, "arousal", 1, "range", -0.5);
        preset("angry", "angry", 4, "valence", -3, "arousal", 2, "projection", 1);
        preset("furious", "angry", 6, "valence", -4, "arousal", 4, "projection", 2);
        preset("disgusted", "valence", -4, "angry", 1.5, "pace", -0.5);
        preset("happy", "happy", 4, "valence", 2, "lively", 3);
        preset("excited", "happy", 3, "arousal", 4, "lively", 6, "pace", 1, "projection", 1);
        preset("surprised", "arousal", 4, "range", 2, "lively", 4);
        preset("sarcastic", "valence", -1, "range", 2, "lively", 3, "pace", -0.5);
        preset("sad", "sad", 6, "valence", -3, "arousal", -2, "pace", -1);
        preset("heartbroken", "sad", 8, "valence", -4, "hesitant", 4, "pace", -1, "soft", 1);
        preset("scared", "scared", 12, "arousal", 2, "hesitant", 4);
        preset("nervous", "scared", 6, "hesitant", 6, "pace", 0.5);
        preset("confused", "confused", 3, "hesitant", 3);
        preset("calm", "calm", 4, "arousal", -2, "pace", -0.5);
        preset("bored", "lively", -6, "range", -2, "arousal", -3, "pace", -1);
        preset("tired", "arousal", -4, "pace", -1.5, "soft", 1, "hesitant", 2);
        preset("confident", "authority", 3, "valence", 1, "hesitant", -4, "projection", 0.5);
        preset("friendly", "happy", 2, "valence", 2, "chatty", 2);
        preset("mysterious", "soft", 2, "husky", 2, "pace", -1.5, "projection", -1, "valence", -1);
        preset("menacing", "deep", 3, "raspy", 1.5, "authority", 2, "valence", -3, "pace", -1);
        // Speaking tasks
        preset("conversational", "chatty", 3, "lively", 1);
        preset("narrator", "chatty", -3, "lively", 3, "range", 1, "pace", -0.5, "room", 2);
        preset("audiobook", "chatty", -3, "calm", 2, "hesitant", -4, "room", 2);
        preset("news anchor", "chatty", -4, "authority", 2, "hesitant", -4, "room", 2);
        preset("commanding", "authority", 4, "projection", 1.5, "deep", 1);
        preset("announcer", "projection", 2, "lively", 6, "arousal", 3, "emphasis", 2);
        preset("customer service", "happy", 2, "valence", 2, "chatty", -1, "hesitant", -4);
        preset("teacher", "chatty", -2, "pace", -1, "range", 1, "authority", 1);
        preset("ASMR", "calm", 5, "soft", 3, "projection", -1, "pace", -1);
        preset("whisper", "projection", -2);
        preset("shouting", "projection", 3, "arousal", 3);
        preset("phone call", "room", -2);
        preset("elderly", "age", 2, "pace", -1, "raspy", 1);
        preset("childlike", "age", -2, "pitch", 1.5, "bright", 2, "lively", 2);
    }

    /** Gender doses; positive is feminine. */
    private static final Map<String, Double> GENDERS = new LinkedHashMap<>();
    static {
        GENDERS.put("as voice", 0.0);
        GENDERS.put("feminine", 2.0);
        GENDERS.put("slightly feminine", 1.0);
        GENDERS.put("slightly masculine", -1.0);
        GENDERS.put("masculine", -2.0);
    }

    public Zonos3PresetNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "preset", IOState.INPUT, false, "none")
                .setOptions(new ArrayList<>(PRESETS.keySet())));
        addAttribute(new Attribute(this, String.class, "gender", IOState.INPUT, false, "as voice")
                .setOptions(new ArrayList<>(GENDERS.keySet())));
        addAttribute(new Attribute(this, Number.class, "strength", IOState.INPUT, false, 1));
        addAttribute(new Attribute(this, Object.class, "base", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "span-text", IOState.INPUT, false, ""));
        addAttribute(new Attribute(this, Object.class, "spans", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "controls", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "control-spans", IOState.OUTPUT, false));
    }

    /** The preset names, as the dropdown offers them. */
    static List<String> presets() {
        return new ArrayList<>(PRESETS.keySet());
    }

    @Override
    public void execute() {
        setAttribute("error", null);
        setAttribute("controls", null);
        setAttribute("control-spans", null);
        try {
            String name = text("preset");
            JSONObject preset = PRESETS.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
            if (preset == null) {
                throw new IllegalArgumentException("Unknown preset \"" + name + "\"");
            }
            String gender = text("gender");
            Double genderDose = GENDERS.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(gender))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
            if (genderDose == null) {
                throw new IllegalArgumentException("Unknown gender \"" + gender + "\"");
            }
            double strength = strength();

            JSONObject controls = base();
            for (String key : preset.keySet()) {
                controls.put(key, controls.optDouble(key, 0) + preset.getDouble(key) * strength);
            }
            if (genderDose != 0) {
                controls.put("gender", controls.optDouble("gender", 0) + genderDose);
            }
            JSONObject clamped = new JSONObject();
            for (String key : controls.keySet()) {
                double dose = Zonos3ControlsNode.clamp(key, controls.getDouble(key));
                if (dose != 0) {
                    clamped.put(key, Math.round(dose * 1000) / 1000.0);
                }
            }
            setAttribute("controls", clamped);

            JSONArray spans = spans();
            String words = Objects.toString(getAttribute("span-text").getValue(), "");
            if (!words.isBlank() && !clamped.isEmpty()) {
                spans.put(new JSONObject().put("text", words).put("controls", clamped));
            }
            setAttribute("control-spans", spans);
        } catch (RuntimeException e) {
            setAttribute("error", e.getMessage());
        }
    }

    private String text(String name) {
        return Objects.toString(getAttribute(name).getValue(), "").trim();
    }

    private double strength() {
        Object raw = getAttribute("strength").getValue();
        if (raw == null || raw.toString().isBlank()) {
            return 1;
        }
        try {
            double value = raw instanceof Number n ? n.doubleValue() : Double.parseDouble(raw.toString().trim());
            if (Double.isNaN(value) || value < 0) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("strength must be a number of 0 or more, not \"" + raw + "\"");
        }
    }

    private JSONObject base() {
        Object raw = getAttribute("base").getValue();
        if (raw == null || raw == JSONObject.NULL || raw.toString().isBlank()) {
            return new JSONObject();
        }
        try {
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
            if (raw instanceof Iterable<?> items && !(raw instanceof JSONArray)) {
                List<Object> list = new ArrayList<>();
                items.forEach(list::add);
                return new JSONArray(new JSONArray(list).toString());
            }
            return new JSONArray(raw.toString());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("spans must be a JSON array of control spans: " + e.getMessage());
        }
    }
}
