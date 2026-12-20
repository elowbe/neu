package com.loom.graph.nodes;

import java.awt.Color;

import com.jinteractive.gui.Box;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoProgressBarDisplay;

public class UiProgressBarNode extends BaseUINode {
    {
        nodeDescription = "Creates a labeled progress indicator clamped to zero through one, with dimensions, color, and animation controls; supports updates through the UI value interface.";
    }


    public UiProgressBarNode(Graph graph) {
        super(graph, true);
        
        // Add attributes similar to UiSliderNode but customized for progress bar
        addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "progress", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "show animation", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "color", IOState.INPUT, false));
        
        // Set default values
        getAttribute("width").setValue(250);
        getAttribute("height").setValue(32);
        getAttribute("progress").setValue(0.0);
        getAttribute("show animation").setValue(true);
		getAttribute("color").setValue("#FF3277");
    }

    @Override
    public void execute() {
        // Get attribute values
        Number width = getAttributeValueAs("width", Number.class);
        Number height = getAttributeValueAs("height", Number.class);
        Number progress = getAttributeValueAs("progress", Number.class);
        Boolean showAnimation = getAttributeValueAs("show animation", Boolean.class);
        String colorStr = getAttributeValueAs("color", String.class);
        
        // Create progress bar
        NeoProgressBarDisplay progressBar = new NeoProgressBarDisplay(
            getGraphicsPanel(), 
            getCamera(), 
            new Box(0, 0, width.floatValue(), height.floatValue()),
            0.0f
        );
        
        // Configure progress bar
        progressBar.title = getAttribute("label").getValue().toString();
        
        // Set progress value (clamp between 0 and 1)
        double progressValue = Math.min(1.0, Math.max(0.0, progress.doubleValue()));
        progressBar.setValue(progressValue);
        
        // Set animation state
        progressBar.setShowAnimation(showAnimation != null ? showAnimation : true);
        
        // Set color if provided
        if (colorStr != null && !colorStr.isEmpty()) {
            try {
                // Support both hex strings and java.awt.Color constants
                if (colorStr.startsWith("#")) {
                    progressBar.setProgressColor(Color.decode(colorStr));
                } else {
                    // Try to get color by name using reflection
                    Color color = (Color)Color.class.getField(colorStr.toUpperCase()).get(null);
                    progressBar.setProgressColor(color);
                }
            } catch (Exception e) {
                // If color parsing fails, keep default color
                System.err.println("Invalid color format: " + colorStr);
            }
        }
        
        // Add to graph and set as output
        getGraph().createdDisplays.add(progressBar);
        setUIOutput(progressBar);
        
        super.execute();
    }
}
