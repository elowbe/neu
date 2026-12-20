package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.ArrayList;
import java.util.List;

public class DepthRotationNode extends Node {
    {
        nodeDescription = "Projects depth-map-displaced image pixels after X/Y rotation in radians to simulate viewing a flat image from another angle, returning an ARGB image.";
    }

    public DepthRotationNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "color-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "depth-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "rotation-x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "rotation-y", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "output-image", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage colorImage = (BufferedImage) getAttribute("color-image").getValue();
        BufferedImage depthImage = (BufferedImage) getAttribute("depth-image").getValue();
        Double rotX = ((Number) getAttribute("rotation-x").getValue()).doubleValue();
        Double rotY = ((Number) getAttribute("rotation-y").getValue()).doubleValue();
        BufferedImage img = generateRotatedImage(colorImage, depthImage, rotX, rotY);
        setAttribute("output-image", img);
    }

    public static BufferedImage generateRotatedImage(BufferedImage colorImage, BufferedImage depthMap, double rotX, double rotY) {
        int width = colorImage.getWidth();
        int height = colorImage.getHeight();
        int numThreads = Runtime.getRuntime().availableProcessors() * 2; // Adjust based on image size
        
        // Create transformation matrices
        double[][] rotationMatrixX = {
            {1, 0, 0},
            {0, Math.cos(rotX), -Math.sin(rotX)},
            {0, Math.sin(rotX), Math.cos(rotX)}
        };

        double[][] rotationMatrixY = {
            {Math.cos(rotY), 0, Math.sin(rotY)},
            {0, 1, 0},
            {-Math.sin(rotY), 0, Math.cos(rotY)}
        };

        BufferedImage transformedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        
        // Center of rotation
        int centerX = width / 2;
        int centerY = height / 2;
        float depthScale = 500.0f * (width / 1024.0f);

        // Determine processing order based on rotation
        boolean bottomToTop = rotX > 0;
        boolean leftToRight = rotY >= 0;
        
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch latch = new CountDownLatch(height);
            List<Runnable> tasks = new ArrayList<>();

            // Create tasks maintaining correct processing order
            for (int y = bottomToTop ? 0 : height - 1; 
                 bottomToTop ? y < height : y >= 0; 
                 y += bottomToTop ? 1 : -1) {
                
                final int currentY = y;
                tasks.add(() -> {
                    try {
                        processRow(currentY, width, height, leftToRight, centerX, centerY, depthScale,
                                 colorImage, depthMap, transformedImage,
                                 rotationMatrixX, rotationMatrixY);
                    } finally {
                        latch.countDown();
                    }
                });
            }

            // Submit all tasks while maintaining order
            for (Runnable task : tasks) {
                executor.submit(task);
            }

            // Wait for all tasks to complete
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Image processing interrupted", e);
        }

        fillMissingPixels(transformedImage);
       
        return transformedImage;
    }

    private static void processRow(int y, int width, int height ,boolean leftToRight,
                                 int centerX, int centerY, float depthScale,
                                 BufferedImage colorImage, BufferedImage depthMap,
                                 BufferedImage transformedImage,
                                 double[][] rotationMatrixX, double[][] rotationMatrixY) {
        for (int x = leftToRight ? 0 : width - 1;
             leftToRight ? x < width : x >= 0;
             x += leftToRight ? 1 : -1) {
            
            // Convert to centered coordinates
            double[] point = {
                x - centerX,
                y - centerY,
                (new Color(depthMap.getRGB(x, y)).getRed() - 128f) / 128f * depthScale
            };

            // Apply rotations
            point = matrixMultiply(rotationMatrixY, point);
            point = matrixMultiply(rotationMatrixX, point);

            // Convert back to screen coordinates
            int newX = (int) (point[0] + centerX);
            int newY = (int) (point[1] + centerY);

            // Check bounds and set pixel
            if (newX >= 0 && newX < width && newY >= 0 && newY < height) {
                synchronized (transformedImage) {
                    transformedImage.setRGB(newX, newY, colorImage.getRGB(x, y));
                }
            }
        }
    }

    // Rest of the helper methods remain the same
    private static double[] matrixMultiply(double[][] matrix, double[] vector) {
        double[] result = new double[3];
        for (int i = 0; i < 3; i++) {
            result[i] = 0;
            for (int j = 0; j < 3; j++) {
                result[i] += matrix[i][j] * vector[j];
            }
        }
        return result;
    }

    private static void fillMissingPixels(BufferedImage img) {
		int width = img.getWidth();
		int height = img.getHeight();

		for (int y = 1; y < height - 1; y++) {
			for (int x = 1; x < width - 1; x++) {
				if (new Color(img.getRGB(x, y), true).getAlpha() < 255) {
					int[] neighbors = getNeighborColors(img, x, y);
					if (neighbors != null) {
						img.setRGB(x, y, averageColor(neighbors));
					}
				}
			}
		}
	}

    private static int[] getNeighborColors(BufferedImage img, int x, int y) {
        int[] neighbors = new int[8];
        int count = 0;

        neighbors[count++] = img.getRGB(x - 1, y);
        neighbors[count++] = img.getRGB(x + 1, y);
        neighbors[count++] = img.getRGB(x, y - 1);
        neighbors[count++] = img.getRGB(x, y + 1);
        neighbors[count++] = img.getRGB(x - 1, y - 1);
        neighbors[count++] = img.getRGB(x + 1, y - 1);
        neighbors[count++] = img.getRGB(x - 1, y + 1);
        neighbors[count++] = img.getRGB(x + 1, y + 1);

        return count > 0 ? neighbors : null;
    }

    private static int averageColor(int[] colors) {
        int r = 0, g = 0, b = 0, scount = 0;

        for (int color : colors) {
            Color c = new Color(color, true);
            if (c.getAlpha() == 255) {
                scount++;
            }
        }

        if (scount <= 3) {
            return new Color(0, 0, 0, 255).getRGB();
        }

        for (int color : colors) {
            Color c = new Color(color, true);
            if (c.getAlpha() < 255)
                continue;

            r += c.getRed();
            g += c.getGreen();
            b += c.getBlue();
        }

        return new Color(r / scount, g / scount, b / scount, 255).getRGB();
    }
}