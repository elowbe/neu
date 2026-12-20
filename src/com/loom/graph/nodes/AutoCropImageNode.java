package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;

@Deprecated
public class AutoCropImageNode extends Node {
    {
        nodeDescription = "Crops an image to the bounding box of pixels whose alpha exceeds the tolerance. Returns an ARGB image and reports an error if no nontransparent content remains.";
    }

    public AutoCropImageNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "tolerance", IOState.INPUT, false)); // Optional: alpha tolerance (0-255)
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = (BufferedImage) getAttribute("inputImage").getValue();
        Integer tolerance = getAttributeValueAs("tolerance", Integer.class);

        // Default tolerance of 0 (completely transparent)
        if (tolerance == null) {
            tolerance = 0;
        }

        if (inputImage == null) {
            setError("Input image is null");
            return;
        }

        if (tolerance < 0 || tolerance > 255) {
            setError("Tolerance must be between 0 and 255");
            return;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            // Find the bounds of non-transparent pixels
            int minX = width;
            int minY = height;
            int maxX = 0;
            int maxY = 0;
            boolean foundContent = false;

            // Scan the entire image to find content bounds
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int pixel = inputImage.getRGB(x, y);
                    int alpha = (pixel >> 24) & 0xff;

                    // Consider pixel as content if alpha is above tolerance
                    if (alpha > tolerance) {
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                        foundContent = true;
                    }
                }
            }

            if (!foundContent) {
                setError("No non-transparent content found in image");
                return;
            }

            // Calculate cropped dimensions
            int croppedWidth = maxX - minX + 1;
            int croppedHeight = maxY - minY + 1;

            // If the image is already cropped (no transparent borders), return a copy
            if (minX == 0 && minY == 0 && croppedWidth == width && croppedHeight == height) {
                BufferedImage copyImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                copyImage.getGraphics().drawImage(inputImage, 0, 0, null);
                getAttribute("outputImage").setValue(copyImage);
                getAttribute("error").setValue(null);
                return;
            }

            // Create the cropped image
            BufferedImage croppedImage = inputImage.getSubimage(minX, minY, croppedWidth, croppedHeight);

            // Create a copy to ensure it's writable and matches the original image type
            BufferedImage outputImage = new BufferedImage(croppedWidth, croppedHeight, BufferedImage.TYPE_INT_ARGB);
            outputImage.getGraphics().drawImage(croppedImage, 0, 0, null);

            getAttribute("outputImage").setValue(outputImage);
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error auto-cropping image: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }
}





