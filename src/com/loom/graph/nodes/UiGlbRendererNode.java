package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.GlbRendererDisplay;

public class UiGlbRendererNode extends BaseUINode {
    {
        nodeDescription = "Creates an interactive GLB model renderer from file path or bytes with rotation, shading, culling, and texture controls; publishes current rotation/path and triangle, vertex, and texture counts.";
    }


    public UiGlbRendererNode(Graph graph) {
        super(graph, false);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "glb-file-path", IOState.INPUT, false));
        addAttribute(new Attribute(this, byte[].class, "glb-data", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "rotation-x", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "rotation-y", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "rotation-z", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "enable-shading", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "enable-backface-culling", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "enable-textures", IOState.INPUT, false));
        addAttribute(new Attribute(this, Number.class, "z-fighting-bias", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, Number.class, "current-rotation-x", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "current-rotation-y", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "current-rotation-z", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "current-glb-path", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "triangle-count", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "vertex-count", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "texture-count", IOState.OUTPUT, false));
        
        // Set default values
        setAttributeValue("width", 800);
        setAttributeValue("height", 600);
        setAttributeValue("rotation-x", 0.0);
        setAttributeValue("rotation-y", 0.0);
        setAttributeValue("rotation-z", 0.0);
        setAttributeValue("enable-shading", true);  // Enable lighting by default
        setAttributeValue("enable-backface-culling", true);
        setAttributeValue("enable-textures", true);
        setAttributeValue("z-fighting-bias", 0.001);
    }

    @Override
    public void execute() {
        try {
            // Get input values
            String glbFilePath = getAttributeValueAs("glb-file-path", String.class);
            byte[] glbData = getAttributeValueAs("glb-data", byte[].class);
            
            int width = getAttributeValueAs("width", Integer.class);
            int height = getAttributeValueAs("height", Integer.class);
            
            double rotationX = getAttributeValueAs("rotation-x", Double.class);
            double rotationY = getAttributeValueAs("rotation-y", Double.class);
            double rotationZ = getAttributeValueAs("rotation-z", Double.class);
            
            Boolean enableShading = getAttributeValueAs("enable-shading", Boolean.class);
            Boolean enableBackfaceCulling = getAttributeValueAs("enable-backface-culling", Boolean.class);
            Boolean enableTextures = getAttributeValueAs("enable-textures", Boolean.class);
            Number zFightingBiasValue = getAttributeValueAs("z-fighting-bias", Number.class);
            
            // Create the GLB renderer display
            GlbRendererDisplay renderer = new GlbRendererDisplay(getGraphicsPanel(), width, height) {
                @Override
                public void think(Float delta) {
                    super.think(delta);
                    
                    // Update output attributes with current state
                    float[] currentRotation = getRotation();
                    UiGlbRendererNode.this.setAttributeValue("current-rotation-x", (double)currentRotation[0]);
                    UiGlbRendererNode.this.setAttributeValue("current-rotation-y", (double)currentRotation[1]);
                    UiGlbRendererNode.this.setAttributeValue("current-rotation-z", (double)currentRotation[2]);
                    UiGlbRendererNode.this.setAttributeValue("current-glb-path", getLoadedGlbPath());
                    UiGlbRendererNode.this.setAttributeValue("triangle-count", getTriangleCount());
                    UiGlbRendererNode.this.setAttributeValue("vertex-count", getVertexCount());
                    UiGlbRendererNode.this.setAttributeValue("texture-count", getTextureCount());
                }
                
                @Override
                public void setValue(Object value) {
                    super.setValue(value);
                    // Update the input attribute when the display value changes
                    if (value instanceof String) {
                        UiGlbRendererNode.this.setAttributeValue("glb-file-path", (String)value);
                    } else if (value instanceof byte[]) {
                        UiGlbRendererNode.this.setAttributeValue("glb-data", (byte[])value);
                    }
                }
            };
            
            // Configure the renderer
            renderer.bounds.size.x = width;
            renderer.bounds.size.y = height;
            renderer.setRotation((float)rotationX, (float)rotationY, (float)rotationZ);
            
            if (enableShading != null) {
                renderer.setShading(enableShading);
            }
            if (enableBackfaceCulling != null) {
                renderer.setBackfaceCulling(enableBackfaceCulling);
            }
            if (enableTextures != null) {
                renderer.setTexturesEnabled(enableTextures);
            }
            if (zFightingBiasValue != null) {
                renderer.setZFightingBias(zFightingBiasValue.floatValue());
            }
            
            // Load GLB data
            if (glbData != null && glbData.length > 0) {
                renderer.loadGlbData(glbData);
            } else if (glbFilePath != null && !glbFilePath.trim().isEmpty()) {
                renderer.loadGlbFile(glbFilePath);
            }
            
            // Add to the graph's display system
            getGraph().createdDisplays.add(renderer);
            setUIOutput(renderer);
            
            // Set initial output values
            setAttributeValue("current-rotation-x", rotationX);
            setAttributeValue("current-rotation-y", rotationY);
            setAttributeValue("current-rotation-z", rotationZ);
            setAttributeValue("current-glb-path", glbFilePath != null ? glbFilePath : "");
            setAttributeValue("triangle-count", renderer.getTriangleCount());
            setAttributeValue("vertex-count", renderer.getVertexCount());
            setAttributeValue("texture-count", renderer.getTextureCount());
            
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
            
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}

