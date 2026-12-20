package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import org.json.JSONObject;
import org.json.JSONArray;

public class JSONFormatterNode extends Node {
    {
        nodeDescription = "Pretty-prints a JSONObject, JSONArray, or JSON object/array string with the requested indentation width and reports parse errors.";
    }

	public JSONFormatterNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "input", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "indentation", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "formattedJSON", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
		getAttribute("indentation").setValue(4);
	}

	@Override
	public void execute() {
		Object input = getAttribute("input").getValue();
		Integer indentation = (Integer) getAttribute("indentation").getValue();

		if (input == null || indentation == null) {
			getAttribute("formattedJSON").setValue(null);
			getAttribute("error").setValue("Input or indentation is null");
			return;
		}

		try {
			JSONObject jsonObject = null;
			JSONArray jsonArray = null;
			if (input instanceof String) {
				try {
					jsonObject = new JSONObject(input.toString());
				}catch(Exception e) {
					jsonArray = new JSONArray(input.toString());
				}
			} else if (input instanceof JSONObject) {
				jsonObject = (JSONObject) input;
			} else if (input instanceof JSONArray) {
				jsonArray = (JSONArray) input;
			}else {
				throw new IllegalArgumentException("Input must be either String or JSONObject");
			}

			String formatted = "";
			if(jsonObject != null) {
				formatted = jsonObject.toString(indentation);
			}else if(jsonArray != null) {
				formatted = jsonArray.toString(indentation);
			}
			
			getAttribute("formattedJSON").setValue(formatted);
			getAttribute("error").setValue(null);
		} catch (Exception e) {

			getAttribute("formattedJSON").setValue(null);
			getAttribute("error").setValue("Error formatting JSON: " + e.getMessage());
		}
	}
}