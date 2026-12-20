package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for proper function
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.HashMap;

public class CsvRowLookupNode extends Node {
    {
        nodeDescription = "Reads a CSV file and returns the first row whose named key column exactly matches searchKey as a header-to-value HashMap. Uses simple comma splitting rather than a quoted-field CSV parser.";
    }

    public CsvRowLookupNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "csvFilePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "keyColumnName", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "searchKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, HashMap.class, "rowData", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String csvFilePath = (String) getAttribute("csvFilePath").getValue();
        String keyColumnName = (String) getAttribute("keyColumnName").getValue();
        String searchKey = (String) getAttribute("searchKey").getValue();
        
        if (csvFilePath == null || keyColumnName == null || searchKey == null) {
            getAttribute("error").setValue("One or more required inputs are null");
            getAttribute("rowData").setValue(null);
            return;
        }

        try (BufferedReader br = new BufferedReader(new FileReader(csvFilePath))) {
            String headerLine = br.readLine();
            if (headerLine == null) {
                getAttribute("error").setValue("CSV file is empty");
                getAttribute("rowData").setValue(null);
                return;
            }

            // Parse headers
            String[] headers = headerLine.split(",");
            int keyColumnIndex = -1;
            for (int i = 0; i < headers.length; i++) {
                if (headers[i].trim().equals(keyColumnName)) {
                    keyColumnIndex = i;
                    break;
                }
            }

            if (keyColumnIndex == -1) {
                getAttribute("error").setValue("Key column not found");
                getAttribute("rowData").setValue(null);
                return;
            }

            // Search for the row
            String line;
            while ((line = br.readLine()) != null) {
                String[] values = line.split(",");
                if (values.length > keyColumnIndex && values[keyColumnIndex].trim().equals(searchKey)) {
                    // Found matching row, create key-value pair map
                    HashMap<String, String> result = new HashMap<>();
                    for (int i = 0; i < headers.length && i < values.length; i++) {
                        result.put(headers[i].trim(), values[i].trim());
                    }
                    getAttribute("rowData").setValue(result);
                    getAttribute("error").setValue(null);
                    return;
                }
            }

            // If we get here, no matching row was found
            getAttribute("error").setValue("No matching row found");
            getAttribute("rowData").setValue(null);

        } catch (IOException e) {
            getAttribute("error").setValue("Error reading CSV file: " + e.getMessage());
            getAttribute("rowData").setValue(null);
        }
    }
}