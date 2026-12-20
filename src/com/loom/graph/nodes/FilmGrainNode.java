package com.loom.graph.nodes;
// Standard imports
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
// Extra Imports needed for propper function
import java.awt.image.BufferedImage;
import java.awt.Color;
import java.util.Random;

public class FilmGrainNode extends Node {
    {
        nodeDescription = "Adds the same Gaussian noise offset to each pixel's RGB channels using intensity as the noise scale, clamps channel values, and returns an opaque image.";
    }

    public FilmGrainNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "intensity", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Double intensity = getAttributeValueAs("intensity", Double.class);

        if (inputImage == null || intensity == null) {
            setAttributeValue("outputImage", null);
            return;
        }

        // Create a new image with the same dimensions
        BufferedImage outputImage = new BufferedImage(
            inputImage.getWidth(), 
            inputImage.getHeight(), 
            BufferedImage.TYPE_INT_ARGB
        );

        Random random = new Random();

        // Process each pixel
        for (int x = 0; x < inputImage.getWidth(); x++) {
            for (int y = 0; y < inputImage.getHeight(); y++) {
                Color pixelColor = new Color(inputImage.getRGB(x, y), false);
                
                // Calculate noise value between -intensity and +intensity
                int noise = (int) (random.nextGaussian() * intensity);
                
                // Apply noise to each color channel
                int red = clamp(pixelColor.getRed() + noise);
                int green = clamp(pixelColor.getGreen() + noise);
                int blue = clamp(pixelColor.getBlue() + noise);

                // Create new color with noise
                Color newColor = new Color(red, green, blue, 255);
                outputImage.setRGB(x, y, newColor.getRGB());
            }
        }

        setAttributeValue("outputImage", outputImage);
    }

    private int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }
}