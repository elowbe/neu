package com.loom.graph.nodes;

import org.json.JSONException;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class BBoxJsonToMinMaxNode extends Node {
    {
        nodeDescription = "Converts a JSON bounding box with x, y, width, and height into x_min, y_min, x_max, and y_max coordinates; accepts a JSONObject or JSON object string.";
    }


    public BBoxJsonToMinMaxNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_JSON;
        addAttribute(new Attribute(this, Object.class, "bboxJson", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONObject.class, "bbox", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object bboxRaw = getAttribute("bboxJson").getValue();

        if (bboxRaw == null) {
            setError("bboxJson is required");
            return;
        }

        try {
            JSONObject input = parseObject(bboxRaw);
            Number x = getRequiredNumber(input, "x");
            Number y = getRequiredNumber(input, "y");
            Number width = getRequiredNumber(input, "width");
            Number height = getRequiredNumber(input, "height");

            JSONObject output = new JSONObject()
                    .put("y_min", formatNumber(y.doubleValue()))
                    .put("x_min", formatNumber(x.doubleValue()))
                    .put("y_max", formatNumber(y.doubleValue() + height.doubleValue()))
                    .put("x_max", formatNumber(x.doubleValue() + width.doubleValue()));

            setAttributeValue("bbox", output);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error converting bbox: " + e.getMessage());
        }
    }

    private JSONObject parseObject(Object raw) throws JSONException {
        if (raw instanceof JSONObject) {
            return (JSONObject) raw;
        }
        if (raw instanceof String) {
            String text = ((String) raw).trim();
            if (text.isEmpty()) {
                throw new JSONException("bboxJson cannot be empty");
            }
            return new JSONObject(text);
        }
        throw new JSONException("bboxJson must be a JSONObject or JSON object string, got "
                + raw.getClass().getSimpleName());
    }

    private Number getRequiredNumber(JSONObject object, String key) throws JSONException {
        if (!object.has(key) || object.isNull(key)) {
            throw new JSONException("Missing required number: " + key);
        }

        Object value = object.get(key);
        if (value instanceof Number) {
            return (Number) value;
        }
        if (value instanceof String) {
            String text = ((String) value).trim();
            if (!text.isEmpty()) {
                try {
                    return Double.parseDouble(text);
                } catch (NumberFormatException e) {
                    throw new JSONException(key + " must be numeric");
                }
            }
        }

        throw new JSONException(key + " must be numeric");
    }

    private Number formatNumber(double value) {
        if (value == Math.rint(value) && value <= Long.MAX_VALUE && value >= Long.MIN_VALUE) {
            return Long.valueOf(Math.round(value));
        }
        return Double.valueOf(value);
    }

    private void setError(String message) {
        setAttributeValue("bbox", null);
        setAttributeValue("error", message);
    }
}
