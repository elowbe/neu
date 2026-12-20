package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;

import com.loom.Constants;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import groovy.lang.GroovyShell;
import groovy.lang.MetaMethod;
import groovy.lang.Script;

public class VideoPixelShaderNode extends Node {
    {
        nodeDescription = "Runs a Groovy shade callback for every pixel of every Video frame, providing an optional mask frame, coordinates, colors, JSON inputs, frameIndex, and video metadata. Expects Integer/Color results and preserves source audio/timing.";
    }

    
    public VideoPixelShaderNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "output-video", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Video.class, "input-video", IOState.INPUT, false));
        addAttribute(new Attribute(this, Video.class, "input-mask", IOState.INPUT, false));
        
        addAttribute(new Attribute(this, String.class, "shader", IOState.INPUT, true));
        addAttribute(new Attribute(this, JSONObject.class, "inputs", IOState.INPUT, false));
        
        getAttribute("shader").setValue(
            "def shade(image, mask, pixelX, pixelY, pixelColor, maskColor, inputs, frameIndex){\n    //put code here\n    return Colors.black;\n}");
        
        category = Constants.CATAGORY_GROOVY;
    }
    
    private void executeCode() {
        Video inputVideo = getAttributeValueAs("input-video", Video.class);
        Video maskVideo = getAttributeValueAs("input-mask", Video.class);
        JSONObject inputs = getAttributeValueAs("inputs", JSONObject.class);
        if(inputs == null) {
            inputs = new JSONObject();
        }
        
        // Add video metadata to inputs
        inputs.put("sourceFps", inputVideo.getFrameRate());
        inputs.put("sourceFrameCount", inputVideo.getFrameCount());
        inputs.put("sourceDuration", inputVideo.getDuration());
        
        if (maskVideo != null) {
            inputs.put("maskFps", maskVideo.getFrameRate());
            inputs.put("maskFrameCount", maskVideo.getFrameCount());
            inputs.put("maskDuration", maskVideo.getDuration());
        }
        
        String shader = getAttributeValueAs("shader", String.class);
        
        // Get input frames
        List<BufferedImage> inputFrames = inputVideo.getFrames();
        List<BufferedImage> maskFrames = maskVideo != null ? maskVideo.getFrames() : null;
        List<BufferedImage> outputFrames = new ArrayList<>();
        
        // Prepare imports
        StringBuilder pre = new StringBuilder();
        pre.append("import org.json.*;\n")
           .append("import java.awt.image.*;\n")
           .append("import java.lang.*;\n")
           .append("import java.awt.*;\n")
           .append("import com.loom.graph.*;\n")
           .append("import com.loom.*;\n")
           .append("import com.jinteractive.main.Colors;\n");
        
        try {
            // Create shell once
            GroovyShell shell = new GroovyShell();
            
            // Compile script once
            Script script = shell.parse(pre.toString() + "\n" + shader);
            
            // Get the shader method from the script
            MetaMethod shadeMethod = script.getMetaClass().getMetaMethod("shade",
                new Object[] { BufferedImage.class, BufferedImage.class, Integer.class, Integer.class,
                    Integer.class, Integer.class, JSONObject.class, Integer.class });
            
            if (shadeMethod == null) {
                throw new RuntimeException("Shader must define a 'shade' method with appropriate parameters including frameIndex");
            }
            
            // Process each frame
            for (int frameIndex = 0; frameIndex < inputFrames.size(); frameIndex++) {
                BufferedImage inputFrame = inputFrames.get(frameIndex);
                BufferedImage maskFrame = maskFrames != null && frameIndex < maskFrames.size() ? 
                    maskFrames.get(frameIndex) : null;
                    
                BufferedImage outputFrame = new BufferedImage(
                    inputFrame.getWidth(), 
                    inputFrame.getHeight(), 
                    inputFrame.getType()
                );
                
                // Process each pixel in the frame
                for (int x = 0; x < inputFrame.getWidth(); x++) {
                    for (int y = 0; y < inputFrame.getHeight(); y++) {
                        Object result = script.invokeMethod("shade", new Object[] {
                            inputFrame,
                            maskFrame,
                            x,
                            y,
                            inputFrame.getRGB(x, y),
                            maskFrame != null ? maskFrame.getRGB(x, y) : 0,
                            inputs,
                            frameIndex
                        });
                        
                        if (result instanceof Integer) {
                            outputFrame.setRGB(x, y, (Integer) result);
                        } else if (result instanceof Color) {
                            outputFrame.setRGB(x, y, ((Color) result).getRGB());
                        } else {
                            throw new RuntimeException("Shader must return either Integer or Color");
                        }
                    }
                }
                
                outputFrames.add(outputFrame);
            }
            
            // Create output video with processed frames
            Video outputVideo = new Video(
                outputFrames,
                inputVideo.getAudioData(),
                inputVideo.getFrameRate(),
                inputVideo.getAudioFormat(),
                inputVideo.getWidth(),
                inputVideo.getHeight(),
                inputVideo.getDuration()
            );
            
            setAttributeValue("output-video", outputVideo);
            
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    
    @Override
    public void execute() {
        executeCode();
    }
}