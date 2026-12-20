package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra imports needed for proper function
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ListMergeNode extends Node {
    {
        nodeDescription = "Concatenates donorList followed by patientList into a new JSONArray, ArrayList, or object array; both inputs must use a compatible supported container type.";
    }

    public ListMergeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Object.class, "donorList", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "patientList", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "mergedList", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Object donorObj = getAttribute("donorList").getValue();
        Object patientObj = getAttribute("patientList").getValue();
        
        if (donorObj == null || patientObj == null) {
            getAttribute("error").setValue("Input lists cannot be null");
            getAttribute("mergedList").setValue(null);
            return;
        }

        try {
            // Handle JSONArray
            if (donorObj instanceof JSONArray && patientObj instanceof JSONArray) {
                JSONArray donor = (JSONArray) donorObj;
                JSONArray patient = (JSONArray) patientObj;
                JSONArray result = new JSONArray(donor.toString()); // Clone donor array
                for (int i = 0; i < patient.length(); i++) {
                    result.put(patient.get(i));
                }
                getAttribute("mergedList").setValue(result);
            }
            // Handle ArrayList
            else if (donorObj instanceof ArrayList && patientObj instanceof ArrayList) {
                ArrayList<?> donor = (ArrayList<?>) donorObj;
                ArrayList<?> patient = (ArrayList<?>) patientObj;
                ArrayList<Object> result = new ArrayList<>(donor);
                result.addAll(patient);
                getAttribute("mergedList").setValue(result);
            }
            // Handle Array
            else if (donorObj.getClass().isArray() && patientObj.getClass().isArray()) {
                Object[] donor = (Object[]) donorObj;
                Object[] patient = (Object[]) patientObj;
                Object[] result = Arrays.copyOf(donor, donor.length + patient.length);
                System.arraycopy(patient, 0, result, donor.length, patient.length);
                getAttribute("mergedList").setValue(result);
            }
            else {
                getAttribute("error").setValue("Incompatible list types");
                getAttribute("mergedList").setValue(null);
                return;
            }
            
            getAttribute("error").setValue(null);
        } catch (Exception e) {
            getAttribute("error").setValue("Error merging lists: " + e.getMessage());
            getAttribute("mergedList").setValue(null);
        }
    }
}