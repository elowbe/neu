package com.loom.graph.nodes;

import com.loom.graph.NodeAliases;

import java.util.List;

import org.json.JSONArray;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.RepeatableNode;

@NodeAliases({ "loop", "for each", "iterate", "for loop" })
public class ForEachNode extends RepeatableNode {
    {
        nodeDescription = "Iterates a JSONArray, List, Java array, or Video's frames, exposes the current item, and reruns downstream nodes for each item. The complete flag is true on the final iteration.";
    }

	public ForEachNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONArray.class, "list", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "complete", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "item", IOState.OUTPUT, false));

		async = false;
	}

	@Override
	public void reset() {
		// TODO Auto-generated method stub
		super.reset();
		iterations = 0;
	}

	int iterations;

	@Override
	public void execute() {
	    Object listValue = getAttribute("list").getValue();
	    
	    if (listValue instanceof JSONArray) {
	        JSONArray arr = getAttributeValueAs("list", JSONArray.class);
	        iterations = arr.length();
	        getAttribute("item").setValue(arr.get(iterationIndex));
	    }
	    else if (listValue instanceof List) {
	        List<?> list = getAttributeValueAs("list", List.class);
	        iterations = list.size();
	        getAttribute("item").setValue(list.get(iterationIndex));
	    }
	    else if (listValue instanceof Video) {
	        Video list = getAttributeValueAs("list", Video.class);
	        iterations = list.getFrameCount();
	        getAttribute("item").setValue(list.getFrames().get(iterationIndex));
	    }
	    else if (listValue != null && listValue.getClass().isArray()) {
	        // Handle any array type
	        iterations = java.lang.reflect.Array.getLength(listValue);
	        getAttribute("item").setValue(java.lang.reflect.Array.get(listValue, iterationIndex));
	    }

	    getAttribute("complete").setValue(iterationIndex == iterations - 1);
	    
	    super.execute();
	}

	@Override
	public boolean canRepeat() {
		// TODO Auto-generated method stub
		return getGraph().isRunning && iterationIndex < iterations && isEnabled();
	}

}