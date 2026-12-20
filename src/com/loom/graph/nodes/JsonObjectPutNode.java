package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import org.json.JSONArray;
import org.json.JSONObject;

@NodeAliases({ "set key", "set field", "put json" })
public class JsonObjectPutNode extends Node {
    {
        nodeDescription = "Sets a key to value in a JSONObject, parsing JSON text or creating an empty object when necessary, and returns it. Mutates an existing JSONObject input.";
    }

    public JsonObjectPutNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONObject.class, "jsonObject", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "key", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "value", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONObject.class, "updatedJsonObject", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        JSONObject jsonObject =null;

		if (getAttribute("jsonObject").getValue() instanceof JSONObject) {
			jsonObject = (JSONObject) getAttribute("jsonObject").getValue();
		} else if(getAttribute("jsonObject").getValue().toString().isEmpty() == false){
			jsonObject = new JSONObject(getAttribute("jsonObject").getValue().toString());
		}else {
			jsonObject = new JSONObject();
		}
        String key = (String) getAttribute("key").getValue();
        Object value = getAttribute("value").getValue();
        
        jsonObject.put(key, value);
        setAttribute("updatedJsonObject", jsonObject);
    }
}