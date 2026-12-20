package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Renders a list of hex colors as a horizontal palette swatch image.
 */
public class ImageColorPaletteToImageNode extends Node {
    {
        nodeDescription = "Renders hexadecimal palette colors as a horizontal strip of swatches with configurable swatch width and height; accepts palette data, hexColors, or hexList.";
    }

    private static final int DEFAULT_SWATCH_WIDTH = 128;
    private static final int DEFAULT_HEIGHT = 128;

    public ImageColorPaletteToImageNode(Graph graph) {
        super(graph);

        addAttribute(new Attribute(this, Object.class, "palette", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "hexColors", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "hexList", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "swatchWidth", IOState.INPUT, false, DEFAULT_SWATCH_WIDTH));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, false, DEFAULT_HEIGHT));

        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Integer swatchWidth = getAttributeValueAs("swatchWidth", Integer.class);
        Integer height = getAttributeValueAs("height", Integer.class);

        if (swatchWidth == null || swatchWidth <= 0) {
            swatchWidth = DEFAULT_SWATCH_WIDTH;
        }
        if (height == null || height <= 0) {
            height = DEFAULT_HEIGHT;
        }

        try {
            List<String> hexValues = readHexValues();
            if (hexValues.isEmpty()) {
                setError("palette, hexColors, or hexList must contain at least one hex color");
                return;
            }

            BufferedImage image = new BufferedImage(swatchWidth * hexValues.size(), height, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2d = image.createGraphics();
            try {
                for (int i = 0; i < hexValues.size(); i++) {
                    g2d.setColor(Color.decode(hexValues.get(i)));
                    g2d.fillRect(i * swatchWidth, 0, swatchWidth, height);
                }
            } finally {
                g2d.dispose();
            }

            setAttributeValue("outputImage", image);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error creating color palette image: " + e.getMessage());
        }
    }

    private List<String> readHexValues() {
        JSONArray hexColors = getAttributeValueAs("hexColors", JSONArray.class);
        if (hexColors != null && hexColors.length() > 0) {
            return parseJsonArray(hexColors);
        }

        String hexList = getAttributeValueAs("hexList", String.class);
        if (hexList != null && !hexList.isBlank()) {
            return parseString(hexList);
        }

        Object palette = getAttribute("palette").getValue();
        if (palette instanceof JSONArray) {
            return parseJsonArray((JSONArray) palette);
        }
        if (palette instanceof String) {
            return parseString((String) palette);
        }

        return new ArrayList<>();
    }

    private List<String> parseJsonArray(JSONArray values) {
        List<String> colors = new ArrayList<>();
        for (int i = 0; i < values.length(); i++) {
            addHex(colors, values.optString(i, null));
        }
        return colors;
    }

    private List<String> parseString(String value) {
        String trimmed = value.trim();
        if (trimmed.startsWith("[")) {
            try {
                return parseJsonArray(new JSONArray(trimmed));
            } catch (Exception ignored) {
                // Fall through to delimiter parsing for loosely formatted input.
            }
        }

        List<String> colors = new ArrayList<>();
        for (String token : trimmed.split("[,\\s]+")) {
            addHex(colors, token);
        }
        return colors;
    }

    private void addHex(List<String> colors, String value) {
        if (value == null) {
            return;
        }

        String hex = value.trim().replace("\"", "");
        if (hex.isEmpty()) {
            return;
        }
        if (!hex.startsWith("#")) {
            hex = "#" + hex;
        }

        hex = hex.toLowerCase(Locale.ROOT);
        if (!hex.matches("^#[0-9a-f]{6}$")) {
            throw new IllegalArgumentException("Invalid hex color: " + value);
        }

        colors.add(hex);
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}
