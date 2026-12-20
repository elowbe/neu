package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import org.json.JSONArray;
import org.json.JSONObject;

public class JsonArrayFindByIdNode extends Node {
    {
        nodeDescription = "Returns the first object whose id converted to text equals searchId; a blank searchId selects the first object. Reports a missing match through error.";
    }

	public JsonArrayFindByIdNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONArray.class, "jsonArray", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "searchId", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "matchingObject", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		JSONArray jsonArray = (JSONArray) getAttribute("jsonArray").getValue();
		String searchId = (String) getAttribute("searchId").getValue();

		if (jsonArray == null || searchId == null) {
			getAttribute("matchingObject").setValue("");
			getAttribute("error").setValue("Input array or search ID is null");
			return;
		}

		try {
			if(searchId.toString().isBlank()) {
				JSONObject jsonObject = jsonArray.getJSONObject(0);
				getAttribute("matchingObject").setValue(jsonObject);
				getAttribute("error").setValue("");
				return;
			}else {
				for (int i = 0; i < jsonArray.length(); i++) {
					JSONObject jsonObject = jsonArray.getJSONObject(i);
					if (jsonObject.has("id") && jsonObject.get("id").toString().equals(searchId)) {
						getAttribute("matchingObject").setValue(jsonObject);
						getAttribute("error").setValue("");
						return;
					}
				}
			}

			// If no matching object is found
			getAttribute("matchingObject").setValue("");
			getAttribute("error").setValue("No object found with ID: " + searchId);
		} catch (Exception e) {
			getAttribute("matchingObject").setValue("");
			getAttribute("error").setValue("Error processing JSON: " + e.getMessage());
		}
	}
}