package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import org.json.JSONArray;
import java.util.Random;

public class JSONArrayScrambleNode extends Node {
    {
        nodeDescription = "Makes a shallow copy of a JSONArray and randomly shuffles its elements using Fisher-Yates, leaving the source order unchanged.";
    }

    public JSONArrayScrambleNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONArray.class, "inputArray", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONArray.class, "scrambledArray", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        JSONArray input = (JSONArray) getAttribute("inputArray").getValue();
        
        if (input == null) {
            getAttribute("scrambledArray").setValue(null);
            getAttribute("error").setValue("Input array is null");
            return;
        }

        try {
            // Create a copy of the input array
            JSONArray scrambled = new JSONArray();
            for (int i = 0; i < input.length(); i++) {
                scrambled.put(input.get(i));
            }

            // Fisher-Yates shuffle algorithm
            Random random = new Random();
            for (int i = scrambled.length() - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                
                // Swap elements
                Object temp = scrambled.get(i);
                scrambled.put(i, scrambled.get(j));
                scrambled.put(j, temp);
            }

            getAttribute("scrambledArray").setValue(scrambled);
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("scrambledArray").setValue(null);
            getAttribute("error").setValue("Error scrambling array: " + e.getMessage());
        }
    }
}