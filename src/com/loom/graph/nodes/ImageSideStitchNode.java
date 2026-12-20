package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageSideStitchNode extends Node {
    {
        nodeDescription = "Scales two images proportionally to the greater input height and places the left image beside the right image in a new ARGB canvas.";
    }

    public ImageSideStitchNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "leftImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "rightImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage leftImage = getAttributeValueAs("leftImage", BufferedImage.class);
        BufferedImage rightImage = getAttributeValueAs("rightImage", BufferedImage.class);

        if (leftImage == null || rightImage == null) {
            setError("Both input images are required");
            return;
        }

        try {
            // Calculate target height (use the larger of the two heights)
            int targetHeight = Math.max(leftImage.getHeight(), rightImage.getHeight());
            
            // Calculate new widths while maintaining aspect ratios
            int leftNewWidth = calculateNewWidth(leftImage.getWidth(), leftImage.getHeight(), targetHeight);
            int rightNewWidth = calculateNewWidth(rightImage.getWidth(), rightImage.getHeight(), targetHeight);
            
            // Calculate combined width
            int combinedWidth = leftNewWidth + rightNewWidth;
            
            // Create output image
            BufferedImage combinedImage = new BufferedImage(
                combinedWidth, 
                targetHeight, 
                BufferedImage.TYPE_INT_ARGB
            );
            
            Graphics2D g2d = combinedImage.createGraphics();
            
            // Enable high-quality scaling
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, 
                               RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            
            // Draw left image with scaling
            g2d.drawImage(leftImage, 0, 0, leftNewWidth, targetHeight, null);
            
            // Draw right image with scaling
            g2d.drawImage(rightImage, leftNewWidth, 0, rightNewWidth, targetHeight, null);
            
            g2d.dispose();
            
            setAttributeValue("outputImage", combinedImage);
            setAttributeValue("error", null);
            
        } catch (Exception e) {
            setError("Error stitching images: " + e.getMessage());
        }
    }
    
    private int calculateNewWidth(int originalWidth, int originalHeight, int targetHeight) {
        double aspectRatio = (double) originalWidth / originalHeight;
        return (int) Math.round(targetHeight * aspectRatio);
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}