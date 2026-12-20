package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.json.JSONArray;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Extracts a representative color palette from an image using k-means over RGB
 * values.
 */
public class ImageColorPaletteNode extends Node {
    {
        nodeDescription = "Extracts representative colors from sampled nontransparent image pixels using clustering, orders clusters by population, and returns hexadecimal colors as a JSONArray and comma-separated text.";
    }

    private static final int DEFAULT_COLOR_COUNT = 5;
    private static final int DEFAULT_SAMPLE_RESOLUTION = 4;
    private static final int DEFAULT_MAX_ITERATIONS = 100;
    private static final double CONVERGENCE_EPSILON = 0.5;

    public ImageColorPaletteNode(Graph graph) {
        super(graph);

        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "colorCount", IOState.INPUT, false, DEFAULT_COLOR_COUNT));
        addAttribute(new Attribute(this, Integer.class, "sampleResolution", IOState.INPUT, false,
                DEFAULT_SAMPLE_RESOLUTION));
        addAttribute(new Attribute(this, Integer.class, "maxIterations", IOState.INPUT, false,
                DEFAULT_MAX_ITERATIONS));

        addAttribute(new Attribute(this, JSONArray.class, "hexColors", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "hexList", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        Integer colorCount = getAttributeValueAs("colorCount", Integer.class);
        Integer sampleResolution = getAttributeValueAs("sampleResolution", Integer.class);
        Integer maxIterations = getAttributeValueAs("maxIterations", Integer.class);

        if (inputImage == null) {
            setError("inputImage is required");
            return;
        }

        if (colorCount == null || colorCount <= 0) {
            colorCount = DEFAULT_COLOR_COUNT;
        }
        if (sampleResolution == null || sampleResolution <= 0) {
            sampleResolution = DEFAULT_SAMPLE_RESOLUTION;
        }
        if (maxIterations == null || maxIterations <= 0) {
            maxIterations = DEFAULT_MAX_ITERATIONS;
        }

        try {
            List<RgbColor> pixels = samplePixels(inputImage, sampleResolution);
            if (pixels.isEmpty() && sampleResolution > 1) {
                pixels = samplePixels(inputImage, 1);
            }
            if (pixels.isEmpty()) {
                setError("inputImage does not contain any non-transparent pixels");
                return;
            }

            int k = Math.min(colorCount, pixels.size());
            List<Cluster> clusters = extractPalette(pixels, k, maxIterations);
            clusters.sort(Comparator.comparingInt(Cluster::size).reversed());

            JSONArray hexColors = new JSONArray();
            List<String> hexValues = new ArrayList<>();
            for (Cluster cluster : clusters) {
                String hex = cluster.centroid().toHex();
                hexColors.put(hex);
                hexValues.add(hex);
            }

            setAttributeValue("hexColors", hexColors);
            setAttributeValue("hexList", String.join(",", hexValues));
            setAttributeValue("error", null);
        } catch (Exception e) {
            setError("Error extracting image color palette: " + e.getMessage());
        }
    }

    private List<RgbColor> samplePixels(BufferedImage image, int sampleResolution) {
        List<RgbColor> pixels = new ArrayList<>();
        int width = image.getWidth();
        int height = image.getHeight();

        for (int y = 0; y < height; y += sampleResolution) {
            for (int x = 0; x < width; x += sampleResolution) {
                int argb = image.getRGB(x, y);
                int alpha = (argb >>> 24) & 0xFF;
                if (alpha == 0) {
                    continue;
                }

                pixels.add(new RgbColor((argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF));
            }
        }

        return pixels;
    }

    private List<Cluster> extractPalette(List<RgbColor> pixels, int k, int maxIterations) {
        List<Cluster> clusters = initialClusters(k);

        for (int iteration = 0; iteration < maxIterations; iteration++) {
            for (Cluster cluster : clusters) {
                cluster.clear();
            }

            for (RgbColor pixel : pixels) {
                nearestCluster(pixel, clusters).add(pixel);
            }

            double maxShift = 0.0;
            for (Cluster cluster : clusters) {
                maxShift = Math.max(maxShift, cluster.recenter());
            }

            if (maxShift <= CONVERGENCE_EPSILON) {
                break;
            }
        }

        return clusters;
    }

    private List<Cluster> initialClusters(int k) {
        List<Cluster> clusters = new ArrayList<>();
        for (int i = 0; i < k; i++) {
            float hue = (float) i / (float) k;
            int rgb = Color.HSBtoRGB(hue, 0.5f, 0.5f);
            clusters.add(new Cluster(new RgbColor((rgb >>> 16) & 0xFF, (rgb >>> 8) & 0xFF, rgb & 0xFF)));
        }
        return clusters;
    }

    private Cluster nearestCluster(RgbColor color, List<Cluster> clusters) {
        Cluster nearest = clusters.get(0);
        double nearestDistance = color.perceptualDistance(nearest.centroid());

        for (int i = 1; i < clusters.size(); i++) {
            Cluster cluster = clusters.get(i);
            double distance = color.perceptualDistance(cluster.centroid());
            if (distance < nearestDistance) {
                nearest = cluster;
                nearestDistance = distance;
            }
        }

        return nearest;
    }

    private void setError(String message) {
        setAttributeValue("hexColors", new JSONArray());
        setAttributeValue("hexList", "");
        setAttributeValue("error", message);
    }

    private static final class Cluster {
        private RgbColor centroid;
        private final List<RgbColor> colors = new ArrayList<>();

        Cluster(RgbColor centroid) {
            this.centroid = centroid;
        }

        RgbColor centroid() {
            return centroid;
        }

        int size() {
            return colors.size();
        }

        void add(RgbColor color) {
            colors.add(color);
        }

        void clear() {
            colors.clear();
        }

        double recenter() {
            if (colors.isEmpty()) {
                return 0.0;
            }

            double r = 0.0;
            double g = 0.0;
            double b = 0.0;
            for (RgbColor color : colors) {
                r += color.r();
                g += color.g();
                b += color.b();
            }

            RgbColor next = new RgbColor(r / colors.size(), g / colors.size(), b / colors.size());
            double shift = Math.sqrt(centroid.perceptualDistance(next));
            centroid = next;
            return shift;
        }
    }

    private record RgbColor(double r, double g, double b) {
        double perceptualDistance(RgbColor other) {
            double dr = r - other.r;
            double dg = g - other.g;
            double db = b - other.b;
            double meanR = (r + other.r) / 2.0;
            return (2.0 + meanR / 256.0) * dr * dr
                    + 4.0 * dg * dg
                    + (2.0 + (255.0 - meanR) / 256.0) * db * db;
        }

        String toHex() {
            return String.format("#%02x%02x%02x", clamp(r), clamp(g), clamp(b));
        }

        private static int clamp(double value) {
            return Math.max(0, Math.min(255, (int) Math.round(value)));
        }
    }
}
