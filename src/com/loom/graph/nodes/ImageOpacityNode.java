package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;

public class ImageOpacityNode extends Node {
    {
        nodeDescription = "Sets image opacity from zero to one by multiplying existing alpha or replacing it, according to preserveOriginalAlpha; preserves RGB and reports modified pixel count.";
    }

    public ImageOpacityNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "opacity", IOState.INPUT, true)); // 0.0 = fully transparent, 1.0 = fully opaque
        addAttribute(new Attribute(this, Boolean.class, "preserveOriginalAlpha", IOState.INPUT, false, true)); // Whether to multiply by existing alpha or replace it
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "pixelsModified", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Double opacity = getAttributeValueAs("opacity", Double.class);
        Boolean preserveOriginalAlpha = getAttributeValueAs("preserveOriginalAlpha", Boolean.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        if (opacity == null) {
            setError("Opacity value is required");
            return;
        }

        if (opacity < 0.0 || opacity > 1.0) {
            setError("Opacity must be between 0.0 and 1.0");
            return;
        }

        if (preserveOriginalAlpha == null) {
            preserveOriginalAlpha = true;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            // Determine if input image has alpha channel
            boolean hasAlpha = inputImage.getColorModel().hasAlpha();

            // Create output image with alpha channel support
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            int pixelsModified = 0;

            // Convert opacity to alpha value (0-255)
            int targetAlpha = (int) Math.round(opacity * 255.0);

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = inputImage.getRGB(x, y);

                    // Extract color components
                    int a = hasAlpha ? (argb >>> 24) & 0xFF : 255;
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;

                    // Calculate new alpha value
                    int newAlpha;
                    if (preserveOriginalAlpha) {
                        // Multiply existing alpha by opacity factor
                        newAlpha = (int) Math.round((a / 255.0) * targetAlpha);
                    } else {
                        // Replace alpha with target opacity
                        newAlpha = targetAlpha;
                    }

                    // Create new ARGB value
                    int newArgb = (newAlpha << 24) | (r << 16) | (g << 8) | b;
                    outputImage.setRGB(x, y, newArgb);

                    // Count pixels that were modified
                    if (newAlpha != a) {
                        pixelsModified++;
                    }
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("pixelsModified", pixelsModified);
            setAttributeValue("error", null);

        } catch (Exception e) {
            setError("Error adjusting image opacity: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("pixelsModified", 0);
        setAttributeValue("error", message);
    }
}






