package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class DepthRotationMeshNode extends Node {
    {
        nodeDescription = "Builds a depth-displaced triangle mesh at a triangles-per-pixel density, rotates it around X/Y in radians, and rasterizes the colored mesh into an image; caches generated mesh data.";
    }

    
    // Static cache for mesh vertices
    private static final ConcurrentHashMap<MeshCacheKey, List<MeshVertex>> meshCache = new ConcurrentHashMap<>();
    private static final int MAX_CACHE_SIZE = 50; // Limit cache size to prevent memory issues
    
    public DepthRotationMeshNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "color-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "depth-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "rotation-x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "rotation-y", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "triangles-per-pixel", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "output-image", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage colorImage = (BufferedImage) getAttribute("color-image").getValue();
        BufferedImage depthImage = (BufferedImage) getAttribute("depth-image").getValue();
        Double rotX = ((Number) getAttribute("rotation-x").getValue()).doubleValue();
        Double rotY = ((Number) getAttribute("rotation-y").getValue()).doubleValue();
        Double trianglesPerPixel = ((Number) getAttribute("triangles-per-pixel").getValue()).doubleValue();
        
        BufferedImage img = generateMeshRotatedImage(colorImage, depthImage, rotX, rotY, trianglesPerPixel);
        setAttribute("output-image", img);
    }

    public static BufferedImage generateMeshRotatedImage(BufferedImage colorImage, BufferedImage depthMap, 
                                                        double rotX, double rotY, double trianglesPerPixel) {
        int width = colorImage.getWidth();
        int height = colorImage.getHeight();
        
        // Calculate mesh resolution based on triangles per pixel
        int meshWidth = (int) Math.ceil(width * Math.sqrt(trianglesPerPixel));
        int meshHeight = (int) Math.ceil(height * Math.sqrt(trianglesPerPixel));
        
        // Ensure minimum mesh resolution
        meshWidth = Math.max(meshWidth, 2);
        meshHeight = Math.max(meshHeight, 2);
        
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

        // Generate mesh vertices (with caching)
        List<MeshVertex> vertices = getCachedMeshVertices(colorImage, depthMap, meshWidth, meshHeight);
        
        // Transform vertices
        transformVertices(vertices, rotationMatrixX, rotationMatrixY, width, height);
        
        // Generate triangles
        List<Triangle> triangles = generateTriangles(vertices, meshWidth, meshHeight);
        
        // Render triangulated mesh
        BufferedImage transformedImage = renderTriangulatedMesh(triangles, width, height);
        
        return transformedImage;
    }
    
    private static List<MeshVertex> getCachedMeshVertices(BufferedImage colorImage, BufferedImage depthMap, 
                                                         int meshWidth, int meshHeight) {
        // Create cache key
        MeshCacheKey cacheKey = new MeshCacheKey(depthMap, meshWidth, meshHeight);
        
        // Check cache first
        List<MeshVertex> cachedVertices = meshCache.get(cacheKey);
        if (cachedVertices != null) {
            // Return deep copy of cached vertices to avoid transformation interference
            return deepCopyVertices(cachedVertices);
        }
        
        // Generate new mesh vertices
        List<MeshVertex> vertices = generateMeshVertices(colorImage, depthMap, meshWidth, meshHeight);
        
        // Cache the vertices (store original copy)
        cacheMeshVertices(cacheKey, deepCopyVertices(vertices));
        
        return vertices;
    }
    
    private static void cacheMeshVertices(MeshCacheKey key, List<MeshVertex> vertices) {
        // Implement simple LRU-like behavior by removing oldest entries when cache is full
        if (meshCache.size() >= MAX_CACHE_SIZE) {
            // Remove first entry (simple eviction strategy)
            meshCache.entrySet().iterator().remove();
        }
        meshCache.put(key, vertices);
    }
    
    private static List<MeshVertex> deepCopyVertices(List<MeshVertex> original) {
        List<MeshVertex> copy = new ArrayList<>();
        for (MeshVertex vertex : original) {
            copy.add(new MeshVertex(
                vertex.position.clone(),
                vertex.color,
                vertex.originalX,
                vertex.originalY
            ));
        }
        return copy;
    }
    
    private static List<MeshVertex> generateMeshVertices(BufferedImage colorImage, BufferedImage depthMap, 
                                                        int meshWidth, int meshHeight) {
        List<MeshVertex> vertices = new ArrayList<>();
        int imageWidth = colorImage.getWidth();
        int imageHeight = colorImage.getHeight();
        
        int centerX = imageWidth / 2;
        int centerY = imageHeight / 2;
        float depthScale = 500.0f * (imageWidth / 1024.0f);
        
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch latch = new CountDownLatch(meshHeight);
            List<List<MeshVertex>> rowResults = new ArrayList<>();
            
            // Initialize row results
            for (int i = 0; i < meshHeight; i++) {
                rowResults.add(new ArrayList<>());
            }
            
            // Process each row of vertices
            for (int meshY = 0; meshY < meshHeight; meshY++) {
                final int currentMeshY = meshY;
                executor.submit(() -> {
                    try {
                        List<MeshVertex> rowVertices = new ArrayList<>();
                        
                        for (int meshX = 0; meshX < meshWidth; meshX++) {
                            // Map mesh coordinates to image coordinates
                            int imageX = (int) ((double) meshX / (meshWidth - 1) * (imageWidth - 1));
                            int imageY = (int) ((double) currentMeshY / (meshHeight - 1) * (imageHeight - 1));
                            
                            // Sample color and depth
                            Color color = new Color(colorImage.getRGB(imageX, imageY));
                            float depth = (new Color(depthMap.getRGB(imageX, imageY)).getRed() - 128f) / 128f * depthScale;
                            
                            // Create 3D vertex
                            double[] position = {
                                imageX - centerX,
                                imageY - centerY,
                                depth
                            };
                            
                            MeshVertex vertex = new MeshVertex(position, color, imageX, imageY);
                            rowVertices.add(vertex);
                        }
                        
                        synchronized (rowResults) {
                            rowResults.set(currentMeshY, rowVertices);
                        }
                    } finally {
                        latch.countDown();
                    }
                });
            }
            
            latch.await();
            
            // Flatten results maintaining order
            for (List<MeshVertex> row : rowResults) {
                vertices.addAll(row);
            }
            
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Vertex generation interrupted", e);
        }
        
        return vertices;
    }
    
    private static void transformVertices(List<MeshVertex> vertices, double[][] rotationMatrixX, 
                                        double[][] rotationMatrixY, int width, int height) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch latch = new CountDownLatch(vertices.size());
            
            for (MeshVertex vertex : vertices) {
                executor.submit(() -> {
                    try {
                        // Apply rotations
                        double[] transformed = matrixMultiply(rotationMatrixY, vertex.position);
                        transformed = matrixMultiply(rotationMatrixX, transformed);
                        
                        // Convert back to screen coordinates
                        vertex.transformedPosition = new double[]{
                            transformed[0] + width / 2.0,
                            transformed[1] + height / 2.0,
                            transformed[2]
                        };
                    } finally {
                        latch.countDown();
                    }
                });
            }
            
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Vertex transformation interrupted", e);
        }
    }
    
    private static List<Triangle> generateTriangles(List<MeshVertex> vertices, int meshWidth, int meshHeight) {
        List<Triangle> triangles = new ArrayList<>();
        
        for (int y = 0; y < meshHeight - 1; y++) {
            for (int x = 0; x < meshWidth - 1; x++) {
                int topLeft = y * meshWidth + x;
                int topRight = y * meshWidth + (x + 1);
                int bottomLeft = (y + 1) * meshWidth + x;
                int bottomRight = (y + 1) * meshWidth + (x + 1);
                
                // Create two triangles per quad
                triangles.add(new Triangle(
                    vertices.get(topLeft),
                    vertices.get(bottomLeft),
                    vertices.get(topRight)
                ));
                
                triangles.add(new Triangle(
                    vertices.get(topRight),
                    vertices.get(bottomLeft),
                    vertices.get(bottomRight)
                ));
            }
        }
        
        return triangles;
    }
    
    private static BufferedImage renderTriangulatedMesh(List<Triangle> triangles, int width, int height) {
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = result.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        
        // Create depth buffer for proper triangle rendering order
        float[][] depthBuffer = new float[width][height];
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                depthBuffer[x][y] = Float.NEGATIVE_INFINITY;
            }
        }
        
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch latch = new CountDownLatch(triangles.size());
            
            for (Triangle triangle : triangles) {
                executor.submit(() -> {
                    try {
                        renderTriangle(result, triangle, depthBuffer, width, height);
                    } finally {
                        latch.countDown();
                    }
                });
            }
            
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Triangle rendering interrupted", e);
        }
        
        g2d.dispose();
        return result;
    }
    
    private static void renderTriangle(BufferedImage image, Triangle triangle, float[][] depthBuffer, 
                                     int width, int height) {
        MeshVertex v1 = triangle.v1;
        MeshVertex v2 = triangle.v2;
        MeshVertex v3 = triangle.v3;
        
        // Skip triangles with vertices outside screen bounds
        if (!isVertexVisible(v1, width, height) || 
            !isVertexVisible(v2, width, height) || 
            !isVertexVisible(v3, width, height)) {
            return;
        }
        
        // Calculate bounding box
        int minX = Math.max(0, (int) Math.min(v1.transformedPosition[0], 
                                            Math.min(v2.transformedPosition[0], v3.transformedPosition[0])));
        int maxX = Math.min(width - 1, (int) Math.max(v1.transformedPosition[0], 
                                                    Math.max(v2.transformedPosition[0], v3.transformedPosition[0])));
        int minY = Math.max(0, (int) Math.min(v1.transformedPosition[1], 
                                            Math.min(v2.transformedPosition[1], v3.transformedPosition[1])));
        int maxY = Math.min(height - 1, (int) Math.max(v1.transformedPosition[1], 
                                                     Math.max(v2.transformedPosition[1], v3.transformedPosition[1])));
        
        // Rasterize triangle using barycentric coordinates
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                double[] barycentrics = calculateBarycentric(x, y, v1, v2, v3);
                
                if (barycentrics[0] >= 0 && barycentrics[1] >= 0 && barycentrics[2] >= 0) {
                    // Interpolate depth
                    float depth = (float) (barycentrics[0] * v1.transformedPosition[2] + 
                                         barycentrics[1] * v2.transformedPosition[2] + 
                                         barycentrics[2] * v3.transformedPosition[2]);
                    
                    synchronized (depthBuffer) {
                        if (depth > depthBuffer[x][y]) {
                            depthBuffer[x][y] = depth;
                            
                            // Interpolate color
                            int r = (int) (barycentrics[0] * v1.color.getRed() + 
                                          barycentrics[1] * v2.color.getRed() + 
                                          barycentrics[2] * v3.color.getRed());
                            int g = (int) (barycentrics[0] * v1.color.getGreen() + 
                                          barycentrics[1] * v2.color.getGreen() + 
                                          barycentrics[2] * v3.color.getGreen());
                            int b = (int) (barycentrics[0] * v1.color.getBlue() + 
                                          barycentrics[1] * v2.color.getBlue() + 
                                          barycentrics[2] * v3.color.getBlue());
                            
                            Color interpolatedColor = new Color(
                                Math.max(0, Math.min(255, r)),
                                Math.max(0, Math.min(255, g)),
                                Math.max(0, Math.min(255, b))
                            );
                            
                            image.setRGB(x, y, interpolatedColor.getRGB());
                        }
                    }
                }
            }
        }
    }
    
    private static boolean isVertexVisible(MeshVertex vertex, int width, int height) {
        double x = vertex.transformedPosition[0];
        double y = vertex.transformedPosition[1];
        return x >= -50 && x < width + 50 && y >= -50 && y < height + 50;
    }
    
    private static double[] calculateBarycentric(int x, int y, MeshVertex v1, MeshVertex v2, MeshVertex v3) {
        double x1 = v1.transformedPosition[0];
        double y1 = v1.transformedPosition[1];
        double x2 = v2.transformedPosition[0];
        double y2 = v2.transformedPosition[1];
        double x3 = v3.transformedPosition[0];
        double y3 = v3.transformedPosition[1];
        
        double denominator = (y2 - y3) * (x1 - x3) + (x3 - x2) * (y1 - y3);
        if (Math.abs(denominator) < 1e-10) {
            return new double[]{-1, -1, -1}; // Degenerate triangle
        }
        
        double w1 = ((y2 - y3) * (x - x3) + (x3 - x2) * (y - y3)) / denominator;
        double w2 = ((y3 - y1) * (x - x3) + (x1 - x3) * (y - y3)) / denominator;
        double w3 = 1 - w1 - w2;
        
        return new double[]{w1, w2, w3};
    }
    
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
    
    // Helper classes
    private static class MeshVertex {
        double[] position;
        double[] transformedPosition;
        Color color;
        int originalX, originalY;
        
        MeshVertex(double[] position, Color color, int originalX, int originalY) {
            this.position = position;
            this.color = color;
            this.originalX = originalX;
            this.originalY = originalY;
        }
    }
    
    private static class Triangle {
        MeshVertex v1, v2, v3;
        
        Triangle(MeshVertex v1, MeshVertex v2, MeshVertex v3) {
            this.v1 = v1;
            this.v2 = v2;
            this.v3 = v3;
        }
    }
    
    // Cache key class for mesh vertices
    private static class MeshCacheKey {
        private final int depthImageHash;
        private final int meshWidth;
        private final int meshHeight;
        private final int hashCode;
        
        MeshCacheKey(BufferedImage depthImage, int meshWidth, int meshHeight) {
            this.depthImageHash = calculateImageHash(depthImage);
            this.meshWidth = meshWidth;
            this.meshHeight = meshHeight;
            this.hashCode = Objects.hash(depthImageHash, meshWidth, meshHeight);
        }
        
        private int calculateImageHash(BufferedImage image) {
            int hash = 1;
            int width = image.getWidth();
            int height = image.getHeight();
            
            // Sample key pixels for hash calculation (avoid processing every pixel for performance)
            int step = Math.max(1, Math.min(width, height) / 32); // Sample ~32x32 grid
            
            for (int y = 0; y < height; y += step) {
                for (int x = 0; x < width; x += step) {
                    hash = 31 * hash + image.getRGB(x, y);
                }
            }
            
            // Include image dimensions in hash
            hash = 31 * hash + width;
            hash = 31 * hash + height;
            
            return hash;
        }
        
        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (obj == null || getClass() != obj.getClass()) return false;
            MeshCacheKey that = (MeshCacheKey) obj;
            return depthImageHash == that.depthImageHash &&
                   meshWidth == that.meshWidth &&
                   meshHeight == that.meshHeight;
        }
        
        @Override
        public int hashCode() {
            return hashCode;
        }
    }
} 