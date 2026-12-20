package com.loom.graph.nodes;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Normalizes an Ideogram prompt object and emits JSON with the expected field
 * order.
 */
public class IdeogramPromptOrderNode extends Node {
    {
        nodeDescription = "Normalizes an Ideogram-style structured prompt into high-level description, style, background, and elements, including color palettes and bounding boxes, and produces JSON text with a stable key order.";
    }

    private static final double BBOX_NORMALIZED_MAX = 1000.0;

    public IdeogramPromptOrderNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_JSON;
        addAttribute(new Attribute(this, Object.class, "prompt", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONObject.class, "orderedPrompt", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "orderedJson", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            JSONObject prompt = parsePrompt(getAttribute("prompt").getValue());
            JSONObject normalized = normalizePrompt(prompt);
            setAttribute("orderedPrompt", normalized);
            setAttribute("orderedJson", toOrderedJson(normalized, 2));
            setAttribute("error", null);
        } catch (Exception e) {
            setAttribute("orderedPrompt", null);
            setAttribute("orderedJson", null);
            setAttribute("error", e.getMessage());
        }
    }

    private static JSONObject parsePrompt(Object raw) {
        if (raw instanceof JSONObject) {
            return (JSONObject) raw;
        }
        if (raw instanceof String) {
            String text = ((String) raw).trim();
            if (!text.isEmpty()) {
                return new JSONObject(text);
            }
        }
        throw new JSONException("prompt must be a JSONObject or JSON object string");
    }

    private static JSONObject normalizePrompt(JSONObject input) {
        if (input == null) {
            return emptyTemplate();
        }

        JSONObject styleInput = input.optJSONObject("style_description");
        JSONObject compositionInput = input.optJSONObject("compositional_deconstruction");
        JSONArray elementsInput = compositionInput != null
                ? compositionInput.optJSONArray("elements")
                : input.optJSONArray("elements");

        JSONObject composition = new JSONObject()
                .put("background", compositionInput != null
                        ? compositionInput.optString("background", input.optString("background", ""))
                        : input.optString("background", ""))
                .put("elements", normalizeElements(elementsInput));

        return new JSONObject()
                .put("high_level_description", input.optString("high_level_description", ""))
                .put("style_description", normalizeStyleDescription(styleInput != null ? styleInput : input))
                .put("compositional_deconstruction", composition);
    }

    private static JSONObject normalizeStyleDescription(JSONObject input) {
        JSONObject style = new JSONObject()
                .put("aesthetics", input != null ? input.optString("aesthetics", "") : "")
                .put("lighting", input != null ? input.optString("lighting", "") : "")
                .put("art_style", input != null ? input.optString("art_style", "") : "")
                .put("photo", input != null ? input.optString("photo", "") : "")
                .put("medium", input != null ? input.optString("medium", "") : "");
        Object palette = input != null && input.has("color_palette") ? input.opt("color_palette") : null;
        style.put("color_palette", normalizeColorPalette(palette, 16));
        return style;
    }

    private static JSONArray normalizeElements(JSONArray input) {
        JSONArray elements = new JSONArray();
        if (input == null) {
            return elements;
        }
        for (int i = 0; i < input.length(); i++) {
            JSONObject element = input.optJSONObject(i);
            if (element != null) {
                elements.put(normalizeElement(element));
            }
        }
        return elements;
    }

    private static JSONObject normalizeElement(JSONObject input) {
        if (input == null) {
            return new JSONObject().put("type", "obj").put("desc", "");
        }

        String type = input.optString("type", "obj");
        JSONObject element = new JSONObject().put("type", type);
        if (input.has("bbox")) {
            element.put("bbox", bboxArray(input.optJSONArray("bbox")));
        }
        if ("text".equalsIgnoreCase(type)) {
            element.put("text", input.optString("text", ""));
        }
        element.put("desc", input.optString("desc", ""));
        if (input.has("color_palette")) {
            element.put("color_palette", normalizeColorPalette(input.opt("color_palette"), 5));
        }
        return element;
    }

    private static JSONArray normalizeColorPalette(Object value, int maxColors) {
        JSONArray palette = new JSONArray();
        appendPaletteValues(palette, value, Math.max(0, maxColors));
        return palette;
    }

    private static void appendPaletteValues(JSONArray palette, Object value, int maxColors) {
        if (value == null || value == JSONObject.NULL || palette.length() >= maxColors) {
            return;
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length() && palette.length() < maxColors; i++) {
                appendPaletteValues(palette, array.opt(i), maxColors);
            }
            return;
        }

        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return;
        }
        if (text.startsWith("[")) {
            try {
                appendPaletteValues(palette, new JSONArray(text), maxColors);
                return;
            } catch (Exception ignored) {
                // Fall through to delimiter parsing for loosely formatted palette strings.
            }
        }

        for (String rawValue : text.split("[,\\n\\s]+")) {
            if (palette.length() >= maxColors) {
                return;
            }
            String hex = normalizeHex(rawValue);
            if (hex != null) {
                palette.put(hex);
            }
        }
    }

    private static String normalizeHex(String value) {
        if (value == null) {
            return null;
        }
        String hex = value.trim().replace("\"", "");
        if (hex.isEmpty()) {
            return null;
        }
        if (!hex.startsWith("#")) {
            hex = "#" + hex;
        }
        hex = hex.toUpperCase();
        return hex.matches("^#[0-9A-F]{6}$") ? hex : null;
    }

    private static JSONArray bboxArray(JSONArray input) {
        double yMin = input != null ? input.optDouble(0, 0) : 0;
        double xMin = input != null ? input.optDouble(1, 0) : 0;
        double yMax = input != null ? input.optDouble(2, 0) : 0;
        double xMax = input != null ? input.optDouble(3, 0) : 0;
        int[] normalized = normalizeBbox(yMin, xMin, yMax, xMax);
        return new JSONArray()
                .put(normalized[0])
                .put(normalized[1])
                .put(normalized[2])
                .put(normalized[3]);
    }

    private static int[] normalizeBbox(double yMin, double xMin, double yMax, double xMax) {
        int normalizedYMin = clampCoordinate(yMin, 0, (int) BBOX_NORMALIZED_MAX);
        int normalizedXMin = clampCoordinate(xMin, 0, (int) BBOX_NORMALIZED_MAX);
        int normalizedYMax = clampCoordinate(yMax, normalizedYMin, (int) BBOX_NORMALIZED_MAX);
        int normalizedXMax = clampCoordinate(xMax, normalizedXMin, (int) BBOX_NORMALIZED_MAX);
        return new int[] { normalizedYMin, normalizedXMin, normalizedYMax, normalizedXMax };
    }

    private static int clampCoordinate(double value, int min, int max) {
        int rounded = (int) Math.round(value);
        return Math.max(min, Math.min(max, rounded));
    }

    private static String toOrderedJson(JSONObject root, int indentFactor) {
        StringBuilder builder = new StringBuilder();
        appendRoot(builder, root, indentFactor, 0);
        return builder.toString();
    }

    private static void appendRoot(StringBuilder builder, JSONObject root, int indentFactor, int level) {
        beginObject(builder);
        appendMember(builder, "high_level_description", root.optString("high_level_description", ""), indentFactor,
                level + 1, false);
        appendMember(builder, "style_description", root.optJSONObject("style_description"), indentFactor, level + 1,
                true);
        appendMember(builder, "compositional_deconstruction", root.optJSONObject("compositional_deconstruction"),
                indentFactor, level + 1, true);
        endObject(builder, indentFactor, level);
    }

    private static void appendStyleDescription(StringBuilder builder, JSONObject style, int indentFactor, int level) {
        JSONObject safeStyle = style != null ? style : normalizeStyleDescription(null);
        boolean useArtStyle = hasText(safeStyle.optString("art_style", ""))
                && !hasText(safeStyle.optString("photo", ""));

        beginObject(builder);
        appendMember(builder, "aesthetics", safeStyle.optString("aesthetics", ""), indentFactor, level + 1, false);
        appendMember(builder, "lighting", safeStyle.optString("lighting", ""), indentFactor, level + 1, true);
        if (useArtStyle) {
            appendMember(builder, "medium", safeStyle.optString("medium", ""), indentFactor, level + 1, true);
            appendMember(builder, "art_style", safeStyle.optString("art_style", ""), indentFactor, level + 1, true);
        } else {
            appendMember(builder, "photo", safeStyle.optString("photo", ""), indentFactor, level + 1, true);
            appendMember(builder, "medium", safeStyle.optString("medium", ""), indentFactor, level + 1, true);
        }
        appendMember(builder, "color_palette", safeStyle.opt("color_palette"), indentFactor, level + 1, true);
        endObject(builder, indentFactor, level);
    }

    private static void appendCompositionalDeconstruction(
            StringBuilder builder,
            JSONObject composition,
            int indentFactor,
            int level) {
        JSONObject safeComposition = composition != null
                ? composition
                : new JSONObject().put("background", "").put("elements", new JSONArray());
        beginObject(builder);
        appendMember(builder, "background", safeComposition.optString("background", ""), indentFactor, level + 1,
                false);
        appendMember(builder, "elements", safeComposition.optJSONArray("elements"), indentFactor, level + 1, true);
        endObject(builder, indentFactor, level);
    }

    private static void appendElement(StringBuilder builder, JSONObject element, int indentFactor, int level) {
        JSONObject safeElement = element != null ? element : new JSONObject().put("type", "obj").put("desc", "");
        String type = safeElement.optString("type", "obj");
        boolean isText = "text".equalsIgnoreCase(type);

        beginObject(builder);
        appendMember(builder, "type", type, indentFactor, level + 1, false);
        if (safeElement.has("bbox")) {
            appendMember(builder, "bbox", bboxArray(safeElement.optJSONArray("bbox")), indentFactor, level + 1, true);
        }
        if (isText) {
            appendMember(builder, "text", safeElement.optString("text", ""), indentFactor, level + 1, true);
        }
        appendMember(builder, "desc", safeElement.optString("desc", ""), indentFactor, level + 1, true);
        if (safeElement.has("color_palette")) {
            appendMember(builder, "color_palette", safeElement.opt("color_palette"), indentFactor, level + 1, true);
        }
        endObject(builder, indentFactor, level);
    }

    private static void appendArray(StringBuilder builder, JSONArray array, int indentFactor, int level) {
        if (array == null || array.isEmpty()) {
            builder.append("[]");
            return;
        }
        builder.append('[');
        for (int i = 0; i < array.length(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            newlineAndIndent(builder, indentFactor, level + 1);
            appendValue(builder, array.opt(i), indentFactor, level + 1);
        }
        newlineAndIndent(builder, indentFactor, level);
        builder.append(']');
    }

    private static void appendMember(
            StringBuilder builder,
            String key,
            Object value,
            int indentFactor,
            int level,
            boolean prependComma) {
        if (prependComma) {
            builder.append(',');
        }
        newlineAndIndent(builder, indentFactor, level);
        builder.append(JSONObject.quote(key)).append(indentFactor > 0 ? ": " : ":");
        appendValue(builder, value, indentFactor, level);
    }

    private static void appendValue(StringBuilder builder, Object value, int indentFactor, int level) {
        if (value == null || value == JSONObject.NULL) {
            builder.append("null");
        } else if (value instanceof String) {
            builder.append(JSONObject.quote((String) value));
        } else if (value instanceof Number || value instanceof Boolean) {
            builder.append(value);
        } else if (value instanceof JSONArray) {
            appendArray(builder, (JSONArray) value, indentFactor, level);
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            if (isCompositionObject(object)) {
                appendCompositionalDeconstruction(builder, object, indentFactor, level);
            } else if (isElementObject(object)) {
                appendElement(builder, object, indentFactor, level);
            } else if (isStyleObject(object)) {
                appendStyleDescription(builder, object, indentFactor, level);
            } else {
                appendElement(builder, object, indentFactor, level);
            }
        } else {
            builder.append(JSONObject.quote(String.valueOf(value)));
        }
    }

    private static boolean isCompositionObject(JSONObject object) {
        return object.has("elements") || object.has("background");
    }

    private static boolean isElementObject(JSONObject object) {
        return object.has("type") || object.has("bbox") || object.has("desc") || object.has("text");
    }

    private static boolean isStyleObject(JSONObject object) {
        return object.has("aesthetics")
                || object.has("lighting")
                || object.has("art_style")
                || object.has("photo")
                || object.has("medium")
                || object.has("color_palette");
    }

    private static void beginObject(StringBuilder builder) {
        builder.append('{');
    }

    private static void endObject(StringBuilder builder, int indentFactor, int level) {
        newlineAndIndent(builder, indentFactor, level);
        builder.append('}');
    }

    private static void newlineAndIndent(StringBuilder builder, int indentFactor, int level) {
        if (indentFactor <= 0) {
            return;
        }
        builder.append('\n');
        builder.append(" ".repeat(indentFactor * level));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static JSONObject emptyTemplate() {
        return new JSONObject()
                .put("high_level_description", "")
                .put("style_description", normalizeStyleDescription(null))
                .put("compositional_deconstruction", new JSONObject()
                        .put("background", "")
                        .put("elements", new JSONArray()));
    }
}
