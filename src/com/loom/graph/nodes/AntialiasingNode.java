package com.loom.graph.nodes;

import java.awt.image.BufferedImage;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class AntialiasingNode extends Node {
    {
        nodeDescription = "Detects image edges using Sobel luminance gradients and selectively blends edge pixels with a local average. Outputs the smoothed image, edge visualization, and number of smoothed pixels; alpha preservation is configurable.";
    }


    public AntialiasingNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Double.class, "edgeThreshold", IOState.INPUT, false, 0.22));
        addAttribute(new Attribute(this, Double.class, "blendStrength", IOState.INPUT, false, 0.65));
        addAttribute(new Attribute(this, Integer.class, "kernelSize", IOState.INPUT, false, 3));
        addAttribute(new Attribute(this, Boolean.class, "preserveAlpha", IOState.INPUT, false, true));

        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, BufferedImage.class, "edgesImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "edgesSmoothed", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Double edgeThreshold = getAttributeValueAs("edgeThreshold", Double.class);
        Double blendStrength = getAttributeValueAs("blendStrength", Double.class);
        Integer kernelSize = getAttributeValueAs("kernelSize", Integer.class);
        Boolean preserveAlpha = getAttributeValueAs("preserveAlpha", Boolean.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        if (edgeThreshold == null) {
            edgeThreshold = 0.22;
        }
        if (blendStrength == null) {
            blendStrength = 0.65;
        }
        if (kernelSize == null) {
            kernelSize = 3;
        }
        if (preserveAlpha == null) {
            preserveAlpha = true;
        }

        edgeThreshold = clamp01(edgeThreshold);
        blendStrength = clamp01(blendStrength);
        if (kernelSize < 1) {
            kernelSize = 1;
        }
        if (kernelSize % 2 == 0) {
            kernelSize = kernelSize + 1;
        }

        try {
            int width = inputImage.getWidth();
            int height = inputImage.getHeight();
            BufferedImage outputImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            BufferedImage edgesImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);

            double[][] luminance = new double[height][width];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = inputImage.getRGB(x, y);
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    luminance[y][x] = 0.299 * r + 0.587 * g + 0.114 * b;
                }
            }

            double[][] edgeMagnitude = computeSobelMagnitude(luminance, width, height);
            int edgesSmoothed = 0;

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int original = inputImage.getRGB(x, y);
                    double edge = edgeMagnitude[y][x];
                    int edgePixel = edgeToGrayscalePixel(edge);
                    edgesImage.setRGB(x, y, edgePixel);

                    if (edge <= edgeThreshold) {
                        outputImage.setRGB(x, y, original);
                        continue;
                    }

                    double normalizedEdge = (edge - edgeThreshold) / Math.max(0.000001, (1.0 - edgeThreshold));
                    normalizedEdge = clamp01(normalizedEdge);
                    double localBlend = blendStrength * normalizedEdge;

                    int averaged = averageKernel(inputImage, x, y, kernelSize, preserveAlpha);
                    int blended = blendArgb(original, averaged, localBlend, preserveAlpha);
                    outputImage.setRGB(x, y, blended);
                    edgesSmoothed++;
                }
            }

            setAttributeValue("outputImage", outputImage);
            setAttributeValue("edgesImage", edgesImage);
            setAttributeValue("edgesSmoothed", edgesSmoothed);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error applying edge antialiasing: " + e.getMessage());
        }
    }

    private double[][] computeSobelMagnitude(double[][] luminance, int width, int height) {
        double[][] edgeMagnitude = new double[height][width];
        double maxMagnitude = 0.0;

        for (int y = 1; y < height - 1; y++) {
            for (int x = 1; x < width - 1; x++) {
                double gx = -luminance[y - 1][x - 1] + luminance[y - 1][x + 1]
                        - 2.0 * luminance[y][x - 1] + 2.0 * luminance[y][x + 1]
                        - luminance[y + 1][x - 1] + luminance[y + 1][x + 1];

                double gy = luminance[y - 1][x - 1] + 2.0 * luminance[y - 1][x] + luminance[y - 1][x + 1]
                        - luminance[y + 1][x - 1] - 2.0 * luminance[y + 1][x] - luminance[y + 1][x + 1];

                double magnitude = Math.sqrt(gx * gx + gy * gy);
                edgeMagnitude[y][x] = magnitude;
                if (magnitude > maxMagnitude) {
                    maxMagnitude = magnitude;
                }
            }
        }

        if (maxMagnitude > 0.0) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    edgeMagnitude[y][x] = edgeMagnitude[y][x] / maxMagnitude;
                }
            }
        }

        return edgeMagnitude;
    }

    private int averageKernel(BufferedImage image, int centerX, int centerY, int kernelSize, boolean preserveAlpha) {
        int width = image.getWidth();
        int height = image.getHeight();
        int radius = kernelSize / 2;

        int sumA = 0;
        int sumR = 0;
        int sumG = 0;
        int sumB = 0;
        int count = 0;

        for (int oy = -radius; oy <= radius; oy++) {
            for (int ox = -radius; ox <= radius; ox++) {
                int x = centerX + ox;
                int y = centerY + oy;
                if (x < 0 || x >= width || y < 0 || y >= height) {
                    continue;
                }
                int argb = image.getRGB(x, y);
                sumA += (argb >>> 24) & 0xFF;
                sumR += (argb >>> 16) & 0xFF;
                sumG += (argb >>> 8) & 0xFF;
                sumB += argb & 0xFF;
                count++;
            }
        }

        if (count == 0) {
            return image.getRGB(centerX, centerY);
        }

        int avgA = preserveAlpha ? ((image.getRGB(centerX, centerY) >>> 24) & 0xFF) : (sumA / count);
        int avgR = sumR / count;
        int avgG = sumG / count;
        int avgB = sumB / count;
        return (avgA << 24) | (avgR << 16) | (avgG << 8) | avgB;
    }

    private int blendArgb(int originalArgb, int targetArgb, double t, boolean preserveAlpha) {
        int oa = (originalArgb >>> 24) & 0xFF;
        int or = (originalArgb >>> 16) & 0xFF;
        int og = (originalArgb >>> 8) & 0xFF;
        int ob = originalArgb & 0xFF;

        int ta = (targetArgb >>> 24) & 0xFF;
        int tr = (targetArgb >>> 16) & 0xFF;
        int tg = (targetArgb >>> 8) & 0xFF;
        int tb = targetArgb & 0xFF;

        int a = preserveAlpha ? oa : lerp(oa, ta, t);
        int r = lerp(or, tr, t);
        int g = lerp(og, tg, t);
        int b = lerp(ob, tb, t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private int lerp(int start, int end, double t) {
        return (int) Math.round(start + (end - start) * t);
    }

    private double clamp01(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private int edgeToGrayscalePixel(double edge) {
        int intensity = (int) Math.round(clamp01(edge) * 255.0);
        return (0xFF << 24) | (intensity << 16) | (intensity << 8) | intensity;
    }

    private void setError(String message) {
        setAttributeValue("outputImage", null);
        setAttributeValue("edgesImage", null);
        setAttributeValue("edgesSmoothed", 0);
        setAttributeValue("error", message);
    }
}
