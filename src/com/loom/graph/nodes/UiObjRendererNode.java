package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.ObjRendererDisplay;

public class UiObjRendererNode extends BaseUINode {
    {
        nodeDescription = "Creates an interactive OBJ-text renderer with configurable dimensions and initial rotation; uses a built-in cube for blank input and publishes current rotation and OBJ text.";
    }


    public UiObjRendererNode(Graph graph) {
        super(graph, false); // false because no default-value needed
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "obj-string", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "rotation-x", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "rotation-y", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "rotation-z", IOState.INPUT, false));
        
        // Output attributes for current state
        addAttribute(new Attribute(this, Number.class, "current-rotation-x", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "current-rotation-y", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "current-rotation-z", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "current-obj", IOState.OUTPUT, false));
        
        // Set default values
        setAttributeValue("width", 800);
        setAttributeValue("height", 600);
        setAttributeValue("rotation-x", 0.0);
        setAttributeValue("rotation-y", 0.0);
        setAttributeValue("rotation-z", 0.0);
        setAttributeValue("obj-string", getDefaultCubeObj());
    }
    
    private String getDefaultCubeObj() {
        return """
            # Default Cube
            v -1.0 -1.0  1.0
            v  1.0 -1.0  1.0
            v  1.0  1.0  1.0
            v -1.0  1.0  1.0
            v -1.0 -1.0 -1.0
            v  1.0 -1.0 -1.0
            v  1.0  1.0 -1.0
            v -1.0  1.0 -1.0
            
            vt 0.0 0.0
            vt 1.0 0.0
            vt 1.0 1.0
            vt 0.0 1.0
            
            vn  0.0  0.0  1.0
            vn  0.0  0.0 -1.0
            vn  0.0  1.0  0.0
            vn  0.0 -1.0  0.0
            vn  1.0  0.0  0.0
            vn -1.0  0.0  0.0
            
            f 1/1/1 2/2/1 3/3/1
            f 1/1/1 3/3/1 4/4/1
            f 5/1/2 8/4/2 7/3/2
            f 5/1/2 7/3/2 6/2/2
            f 1/1/3 5/2/3 6/3/3
            f 1/1/3 6/3/3 2/4/3
            f 3/1/4 7/2/4 8/3/4
            f 3/1/4 8/3/4 4/4/4
            f 2/1/5 6/2/5 7/3/5
            f 2/1/5 7/3/5 3/4/5
            f 1/1/6 4/2/6 8/3/6
            f 1/1/6 8/3/6 5/4/6
            """;
    }

    @Override
    public void execute() {
        try {
            // Get input values
            String objString = getAttributeValueAs("obj-string", String.class);
            if (objString == null || objString.trim().isEmpty()) {
                objString = getDefaultCubeObj();
            }
            
            int width = getAttributeValueAs("width", Integer.class);
            int height = getAttributeValueAs("height", Integer.class);
            
            double rotationX = getAttributeValueAs("rotation-x", Double.class);
            double rotationY = getAttributeValueAs("rotation-y", Double.class);
            double rotationZ = getAttributeValueAs("rotation-z", Double.class);
            
            // Create the 3D renderer display
            ObjRendererDisplay renderer = new ObjRendererDisplay(getGraphicsPanel(), width, height) {
                @Override
                public void think(Float delta) {
                    super.think(delta);
                    
                    // Update output attributes with current state
                    float[] currentRotation = getRotation();
                    UiObjRendererNode.this.setAttributeValue("current-rotation-x", (double)currentRotation[0]);
                    UiObjRendererNode.this.setAttributeValue("current-rotation-y", (double)currentRotation[1]);
                    UiObjRendererNode.this.setAttributeValue("current-rotation-z", (double)currentRotation[2]);
                    UiObjRendererNode.this.setAttributeValue("current-obj", (String)getValue());
                }
                
                @Override
                public void setValue(Object value) {
                    super.setValue(value);
                    // Update the input attribute when the display value changes
                    if (value instanceof String) {
                        UiObjRendererNode.this.setAttributeValue("obj-string", (String)value);
                    }
                }

                @Override
                public void destroy() {
                    UiObjRendererNode.this.setAttributeValue("current-obj", null);
                    super.destroy();
                }
            };
            
            // Configure the renderer
            renderer.bounds.size.x = width;
            renderer.bounds.size.y = height;
            renderer.setValue(objString);
            renderer.setRotation((float)rotationX, (float)rotationY, (float)rotationZ);
            renderer.setShading(true);
            
            // Add to the graph's display system
            getGraph().createdDisplays.add(renderer);
            setUIOutput(renderer);
            
            // Set initial output values
            setAttributeValue("current-rotation-x", rotationX);
            setAttributeValue("current-rotation-y", rotationY);
            setAttributeValue("current-rotation-z", rotationZ);
            setAttributeValue("current-obj", objString);
            
            super.execute();
            
            // Keep the node alive while the renderer exists
            while (getGraph().isRunning && !renderer.isDestroyed()) {
                try {
                    Thread.sleep(16); // ~60 FPS update rate
                } catch (InterruptedException e) {
                    e.printStackTrace();
                    break;
                }
            }
            setAttributeValue("current-obj", null);
            
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    
  
}