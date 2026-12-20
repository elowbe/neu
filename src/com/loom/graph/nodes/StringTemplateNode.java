package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.BaseStringOperationNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

@NodeAliases({ "template", "interpolate", "placeholder" })
public class StringTemplateNode extends BaseStringOperationNode {
    {
        nodeDescription = "Replaces {{key}} placeholders with values from a Map, JSONObject, or JSON object string. Trims placeholder keys and substitutes an empty string for missing variables.";
    }

    public StringTemplateNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "template", IOState.INPUT, true));
        // Accept either Map or JSONObject (or String that parses to JSONObject)
        addAttribute(new Attribute(this, Object.class, "variables", IOState.INPUT, true));
    }

    @Override
    public void execute() {
        String template = (String) getAttribute("template").getValue();
        Object varsObj = getAttribute("variables").getValue();

        Map<String, Object> variablesMap = null;
        JSONObject variablesJson = null;

        if (varsObj instanceof Map) {
            //noinspection unchecked
            variablesMap = (Map<String, Object>) varsObj;
        } else if (varsObj instanceof JSONObject) {
            variablesJson = (JSONObject) varsObj;
        } else if (varsObj != null) {
            // Try parsing from string representation to JSONObject
            try {
                variablesJson = new JSONObject(varsObj.toString());
            } catch (Exception ignored) {
                // Not parseable as JSONObject; leave null
            }
        }

        if (template != null && (variablesMap != null || variablesJson != null)) {
            Pattern pattern = Pattern.compile("\\{\\{(.*?)\\}\\}");
            Matcher matcher = pattern.matcher(template);

            StringBuffer sb = new StringBuffer();
            while (matcher.find()) {
                String key = matcher.group(1).trim();
                Object replacement = null;
                if (variablesMap != null) {
                    replacement = variablesMap.get(key);
                } else if (variablesJson != null && variablesJson.has(key)) {
                    replacement = variablesJson.get(key);
                }
                matcher.appendReplacement(sb, replacement != null ? Matcher.quoteReplacement(String.valueOf(replacement)) : "");
            }
            matcher.appendTail(sb);

            setOutput(sb.toString());
        } else {
            setOutput(null);
        }
    }
}