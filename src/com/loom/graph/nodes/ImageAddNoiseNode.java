package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.Random;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ImageAddNoiseNode extends Node {
    {
        nodeDescription = "Adds Gaussian, uniform, salt-and-pepper, or Perlin-style noise to an image using intensity from zero to one, with optional deterministic seed and alpha preservation.";
    }

    public enum NoiseType {
        GAUSSIAN,
        UNIFORM,
        SALT_PEPPER,
        PERLIN
    }

    public ImageAddNoiseNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "intensity", IOState.INPUT, false, 0.5));
        addAttribute(new Attribute(this, String.class, "noiseType", IOState.INPUT, false, "GAUSSIAN"));
        addAttribute(new Attribute(this, Boolean.class, "preserveAlpha", IOState.INPUT, false, true));
        addAttribute(new Attribute(this, Long.class, "seed", IOState.INPUT, false, System.currentTimeMillis()));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Double intensity = getAttributeValueAs("intensity", Double.class);
        String noiseTypeStr = getAttributeValueAs("noiseType", String.class);
        Boolean preserveAlpha = getAttributeValueAs("preserveAlpha", Boolean.class);
        Long seed = getAttributeValueAs("seed", Long.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        if (intensity == null) intensity = 0.5;
        if (noiseTypeStr == null) noiseTypeStr = "GAUSSIAN";
        if (preserveAlpha == null) preserveAlpha = true;
        if (seed == null) seed = System.currentTimeMillis();

        // Clamp intensity to reasonable range
        intensity = Math.max(0.0, Math.min(1.0, intensity));

        // Parse noise type
        NoiseType noiseType;
        try {
            noiseType = NoiseType.valueOf(noiseTypeStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            setError("Invalid noise type: " + noiseTypeStr + ". Valid types: GAUSSIAN, UNIFORM, SALT_PEPPER, PERLIN");
            return;
        }

        try {
            Random random = new Random(seed);
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();

            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int rgba = inputImage.getRGB(x, y);

                    // Extract color components
                    int a = (rgba >>> 24) & 0xFF;
                    int r = (rgba >>> 16) & 0xFF;
                    int g = (rgba >>> 8) & 0xFF;
                    int b = rgba & 0xFF;

                    // Apply noise based on type
                    int[] noisyRgb = applyNoise(r, g, b, noiseType, intensity, random, x, y);

                    // Clamp values
                    noisyRgb[0] = clamp(noisyRgb[0]);
                    noisyRgb[1] = clamp(noisyRgb[1]);
                    noisyRgb[2] = clamp(noisyRgb[2]);

                    // Reconstruct pixel
                    int newAlpha = preserveAlpha ? a : 255;
                    int newRgb = (newAlpha << 24) | (noisyRgb[0] << 16) | (noisyRgb[1] << 8) | noisyRgb[2];

                    outputImage.setRGB(x, y, newRgb);
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("error", null);

        } catch (Exception e) {
            setError("Error adding noise to image: " + e.getMessage());
        }
    }

    private int[] applyNoise(int r, int g, int b, NoiseType noiseType, double intensity, Random random, int x, int y) {
        int[] result = new int[3];

        switch (noiseType) {
            case GAUSSIAN:
                // Gaussian noise - similar to film grain
                double stdDev = intensity * 50.0; // Scale intensity to reasonable noise level
                result[0] = (int) (r + random.nextGaussian() * stdDev);
                result[1] = (int) (g + random.nextGaussian() * stdDev);
                result[2] = (int) (b + random.nextGaussian() * stdDev);
                break;

            case UNIFORM:
                // Uniform random noise within range
                int range = (int) (intensity * 100.0);
                int offset = random.nextInt(range * 2 + 1) - range;
                result[0] = r + offset;
                result[1] = g + offset;
                result[2] = b + offset;
                break;

            case SALT_PEPPER:
                // Salt & pepper noise - random black/white pixels
                double prob = intensity * 0.1; // Scale down probability
                if (random.nextDouble() < prob) {
                    // Salt (white) or pepper (black)
                    int value = random.nextBoolean() ? 255 : 0;
                    result[0] = value;
                    result[1] = value;
                    result[2] = value;
                } else {
                    // Keep original
                    result[0] = r;
                    result[1] = g;
                    result[2] = b;
                }
                break;

            case PERLIN:
                // Simple Perlin-like noise using multiple octaves of random
                double noiseX = x * 0.01;
                double noiseY = y * 0.01;
                double perlinValue = 0.0;

                // Simple pseudo-Perlin implementation
                double amplitude = 1.0;
                double frequency = 1.0;
                double maxAmplitude = 0.0;

                for (int octave = 0; octave < 4; octave++) {
                    int x1 = (int) Math.floor(noiseX * frequency);
                    int y1 = (int) Math.floor(noiseY * frequency);
                    int x2 = x1 + 1;
                    int y2 = y1 + 1;

                    double sx = noiseX * frequency - x1;
                    double sy = noiseY * frequency - y1;

                    // Simple interpolation
                    double n1 = random.nextDouble() * 2 - 1;
                    double n2 = random.nextDouble() * 2 - 1;
                    double n3 = random.nextDouble() * 2 - 1;
                    double n4 = random.nextDouble() * 2 - 1;

                    double ix1 = lerp(n1, n2, sx);
                    double ix2 = lerp(n3, n4, sx);
                    double value = lerp(ix1, ix2, sy);

                    perlinValue += value * amplitude;
                    maxAmplitude += amplitude;

                    amplitude *= 0.5;
                    frequency *= 2.0;
                }

                perlinValue /= maxAmplitude;
                double noiseScale = intensity * 50.0;
                int noiseOffset = (int) (perlinValue * noiseScale);

                result[0] = r + noiseOffset;
                result[1] = g + noiseOffset;
                result[2] = b + noiseOffset;
                break;
        }

        return result;
    }

    private double lerp(double a, double b, double t) {
        return a + t * (b - a);
    }

    private int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
    }
}
