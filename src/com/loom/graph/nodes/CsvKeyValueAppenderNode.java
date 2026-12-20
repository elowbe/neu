package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra imports needed for proper function
import java.io.File;
import java.io.FileWriter;
import java.io.BufferedWriter;
import java.io.IOException;
import java.util.Map;

public class CsvKeyValueAppenderNode extends Node {
    {
        nodeDescription = "Appends a key,value row to a CSV file, writing a header when creating a new file. Wraps comma-containing values in quotes and reports write success.";
    }

    public CsvKeyValueAppenderNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "value", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = (String) getAttribute("filePath").getValue();
        String key = (String) getAttribute("key").getValue();
        String value = (String) getAttribute("value").getValue();
        
        if (filePath == null || key == null || value == null) {
            getAttribute("success").setValue(false);
            getAttribute("error").setValue("Input values cannot be null");
            return;
        }

        File file = new File(filePath);
        boolean isNewFile = !file.exists();

        try (BufferedWriter writer = new BufferedWriter(new FileWriter(file, true))) {
            // If new file, write header
            if (isNewFile) {
                writer.write("key,value");
                writer.newLine();
            }

            // Escape commas in key and value if they exist
            String escapedKey = key.contains(",") ? "\"" + key + "\"" : key;
            String escapedValue = value.contains(",") ? "\"" + value + "\"" : value;
            
            // Write the new row
            writer.write(escapedKey + "," + escapedValue);
            writer.newLine();
            
            getAttribute("success").setValue(true);
            getAttribute("error").setValue(null);

        } catch (IOException e) {
            getAttribute("success").setValue(false);
            getAttribute("error").setValue("Error writing to file: " + e.getMessage());
        }
    }
}