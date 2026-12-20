package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.json.JSONArray;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.OptionalDisplay;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class UiSetOptions extends Node {
    {
        nodeDescription = "Replaces the options of a Display implementing OptionalDisplay using an array, JSONArray, or List converted to strings.";
    }


    public UiSetOptions(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Display.class, "ui", IOState.INPUT, true));
        addAttribute(new Attribute(this, ArrayList.class, "new-options", IOState.INPUT, true));
        category = "UI";
    }

    public void execute() {
        Display display = getAttribute("ui").getValue() instanceof Display ? (Display) getAttribute("ui").getValue()
                : null;
        if (display instanceof OptionalDisplay) {
            OptionalDisplay disp = (OptionalDisplay) display;
            Object obj = getAttribute("new-options").getValue();
            
            List<String> options = convertToStringList(obj);
            if (options != null) {
                disp.setOptions(options);
            }
        }
    }
    
    private List<String> convertToStringList(Object obj) {
        if (obj == null) {
            return null;
        }
        
        // Handle Object[]
        if (obj instanceof Object[]) {
            return Arrays.stream((Object[]) obj)
                    .map(String::valueOf)
                    .collect(Collectors.toList());
        }
        
        // Handle String[]
        if (obj instanceof String[]) {
            return Arrays.asList((String[]) obj);
        }
        
        // Handle JSONArray
        if (obj instanceof JSONArray) {
            JSONArray jsonArray = (JSONArray) obj;
            List<String> result = new ArrayList<>();
            for (int i = 0; i < jsonArray.length(); i++) {
                result.add(String.valueOf(jsonArray.get(i)));
            }
            return result;
        }
        
        // Handle List<String> and ArrayList
        if (obj instanceof List) {
            List<?> list = (List<?>) obj;
            return list.stream()
                    .map(String::valueOf)
                    .collect(Collectors.toList());
        }
        
        return null;
    }
}