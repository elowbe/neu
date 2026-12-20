package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.Objects;

import com.loom.Vector3;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class DepthRotationGpuMeshNode extends Node {
    {
        nodeDescription = "Generates OBJ mesh text from color and depth images, with texture coordinates, vertex colors, X/Y rotation, mesh resolution, depth scaling, and optional cylindrical curvature. Despite its name, this node outputs mesh text rather than a GPU-rendered image.";
    }

    
    public DepthRotationGpuMeshNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "color-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "depth-image", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "rotation-x", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "rotation-y", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "mesh-resolution", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "depth-scale", IOState.INPUT, true));
        
        // New cylindrical parameters
        addAttribute(new Attribute(this, Number.class, "cylinder-radius", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "cylinder-angle", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "curve-strength", IOState.INPUT, true));
        
        addAttribute(new Attribute(this, String.class, "obj-output", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        System.out.println("DepthRotationGpuMeshNode.execute() - Starting OBJ generation");
        try {
            BufferedImage colorImage = (BufferedImage) getAttribute("color-image").getValue();
            BufferedImage depthImage = (BufferedImage) getAttribute("depth-image").getValue();
            Number rotXNum = (Number) getAttribute("rotation-x").getValue();
            Number rotYNum = (Number) getAttribute("rotation-y").getValue();
            Number meshResNum = (Number) getAttribute("mesh-resolution").getValue();
            Number depthScaleNum = (Number) getAttribute("depth-scale").getValue();
            
            // New cylindrical parameters
            Number cylinderRadiusNum = (Number) getAttribute("cylinder-radius").getValue();
            Number cylinderAngleNum = (Number) getAttribute("cylinder-angle").getValue();
            Number curveStrengthNum = (Number) getAttribute("curve-strength").getValue();
            
            System.out.println("DepthRotationGpuMeshNode - Input validation:");
            System.out.println("  colorImage: " + (colorImage != null ? colorImage.getWidth() + "x" + colorImage.getHeight() : "null"));
            System.out.println("  depthImage: " + (depthImage != null ? depthImage.getWidth() + "x" + depthImage.getHeight() : "null"));
            System.out.println("  rotX: " + rotXNum);
            System.out.println("  rotY: " + rotYNum);
            System.out.println("  meshResolution: " + meshResNum);
            System.out.println("  depthScale: " + depthScaleNum);
            System.out.println("  cylinderRadius: " + cylinderRadiusNum);
            System.out.println("  cylinderAngle: " + cylinderAngleNum);
            System.out.println("  curveStrength: " + curveStrengthNum);
            
            if (colorImage == null || depthImage == null) {
                System.out.println("DepthRotationGpuMeshNode - ERROR: Missing required images");
                setAttribute("error", "Color and depth images are required");
                return;
            }
            
            if (rotXNum == null || rotYNum == null || meshResNum == null || depthScaleNum == null) {
                System.out.println("DepthRotationGpuMeshNode - ERROR: Missing required numeric parameters");
                setAttribute("error", "All numeric parameters are required");
                return;
            }
            
            double rotX = rotXNum.doubleValue();
            double rotY = rotYNum.doubleValue();
            int meshResolution = Math.max(2, Math.min(2048, meshResNum.intValue())); // Increased limit
            double depthScale = depthScaleNum.doubleValue();
            
            // Cylindrical parameters with defaults
            double cylinderRadius = cylinderRadiusNum != null ? cylinderRadiusNum.doubleValue() : 0.0;
            double cylinderAngle = cylinderAngleNum != null ? Math.toRadians(cylinderAngleNum.doubleValue()) : Math.PI;
            double curveStrength = curveStrengthNum != null ? Math.max(0.0, Math.min(1.0, curveStrengthNum.doubleValue())) : 0.0;
            
            if (colorImage.getWidth() != depthImage.getWidth() || colorImage.getHeight() != depthImage.getHeight()) {
                System.out.println("DepthRotationGpuMeshNode - ERROR: Image dimension mismatch");
                setAttribute("error", "Color and depth images must have the same dimensions");
                return;
            }
            
            System.out.println("DepthRotationGpuMeshNode - Generating cylindrical OBJ mesh...");
            String objString = generateCylindricalObjMesh(colorImage, depthImage, rotX, rotY, 
                meshResolution, depthScale, cylinderRadius, cylinderAngle, curveStrength);
            
            if (objString == null || objString.isEmpty()) {
                System.out.println("DepthRotationGpuMeshNode - ERROR: Failed to generate OBJ");
                setAttribute("error", "Failed to generate OBJ mesh");
                return;
            }
            
            System.out.println("DepthRotationGpuMeshNode - OBJ generated successfully, length: " + objString.length());
            setAttribute("obj-output", objString);
            setAttribute("error", null);
            System.out.println("DepthRotationGpuMeshNode - Execution completed successfully");
            
        } catch (Exception e) {
            System.out.println("DepthRotationGpuMeshNode - EXCEPTION: " + e.getMessage());
            e.printStackTrace();
            setAttribute("error", "OBJ generation failed: " + e.getMessage());
            setAttribute("obj-output", null);
        }
    }
    
    private String generateCylindricalObjMesh(BufferedImage colorImage, BufferedImage depthImage, 
                                             double rotX, double rotY, int meshResolution, double depthScale,
                                             double cylinderRadius, double cylinderAngle, double curveStrength) {
        System.out.println("DepthRotationGpuMeshNode.generateCylindricalObjMesh() - Starting mesh generation");
        
        int width = colorImage.getWidth();
        int height = colorImage.getHeight();
        
        // Calculate actual mesh resolution
        int meshWidth = Math.max(2, Math.min(meshResolution, width));
        int meshHeight = Math.max(2, Math.min(meshResolution, height));
        
        System.out.println("DepthRotationGpuMeshNode - Image: " + width + "x" + height + ", Mesh: " + meshWidth + "x" + meshHeight);
        System.out.println("DepthRotationGpuMeshNode - Rotation: X=" + rotX + ", Y=" + rotY + ", DepthScale=" + depthScale);
        System.out.println("DepthRotationGpuMeshNode - Cylinder: Radius=" + cylinderRadius + ", Angle=" + Math.toDegrees(cylinderAngle) + "°, Strength=" + curveStrength);
        
        StringBuilder obj = new StringBuilder();
        obj.append("# Generated by DepthRotationGpuMeshNode with Cylindrical Wrapping\n");
        obj.append("# Image dimensions: ").append(width).append("x").append(height).append("\n");
        obj.append("# Mesh resolution: ").append(meshWidth).append("x").append(meshHeight).append("\n");
        obj.append("# Rotation: X=").append(rotX).append(", Y=").append(rotY).append("\n");
        obj.append("# Depth scale: ").append(depthScale).append("\n");
        obj.append("# Cylinder: Radius=").append(cylinderRadius).append(", Angle=").append(Math.toDegrees(cylinderAngle)).append("°, Strength=").append(curveStrength).append("\n\n");
        
        // Generate vertices with colors
        System.out.println("DepthRotationGpuMeshNode - Generating cylindrical vertices with colors...");
        for (int y = 0; y < meshHeight; y++) {
            for (int x = 0; x < meshWidth; x++) {
                // Map mesh coordinates to image coordinates
                int imgX = (int) ((double) x / (meshWidth - 1) * (width - 1));
                int imgY = (int) ((double) y / (meshHeight - 1) * (height - 1));
                
                // Sample depth value (use red channel, normalized to 0-1)
                int depthPixel = depthImage.getRGB(imgX, imgY);
                double depth = ((depthPixel >> 16) & 0xFF) / 255.0; // Red channel
                
                // Convert to normalized coordinates (-0.5 to 0.5)
                double normalizedX = (double) x / (meshWidth - 1) - 0.5;
                double normalizedY = (double) y / (meshHeight - 1) - 0.5;
                
                // Calculate 3D position
                Vector3 position = calculateCylindricalPosition(normalizedX, normalizedY, depth, 
                    width, height, depthScale, cylinderRadius, cylinderAngle, curveStrength);
                
                // Apply rotations
                Vector3 rotated = applyRotations(position.x, position.y, position.z, rotX, rotY);
                
                // Write vertex to OBJ
                obj.append(String.format("v %.6f %.6f %.6f\n", rotated.x, rotated.y, rotated.z));
                
                // Sample color from color image and add vertex color
                int colorPixel = colorImage.getRGB(imgX, imgY);
                float r = ((colorPixel >> 16) & 0xFF) / 255.0f;
                float g = ((colorPixel >> 8) & 0xFF) / 255.0f;
                float b = (colorPixel & 0xFF) / 255.0f;
                
                // Add vertex color (vc extension - some OBJ viewers support this)
                obj.append(String.format("vc %.6f %.6f %.6f\n", r, g, b));
            }
        }
        
        // Generate texture coordinates
        System.out.println("DepthRotationGpuMeshNode - Generating texture coordinates...");
        for (int y = 0; y < meshHeight; y++) {
            for (int x = 0; x < meshWidth; x++) {
                double u = (double) x / (meshWidth - 1);
                double v = (double) y / (meshHeight - 1);
                obj.append(String.format("vt %.6f %.6f\n", u, v));
            }
        }
        
        obj.append("\n");
        
        // Generate faces with proper winding order
        System.out.println("DepthRotationGpuMeshNode - Generating faces...");
        int faceCount = 0;
        for (int y = 0; y < meshHeight - 1; y++) {
            for (int x = 0; x < meshWidth - 1; x++) {
                // Vertex indices (1-based for OBJ format)
                int topLeft = y * meshWidth + x + 1;
                int topRight = y * meshWidth + (x + 1) + 1;
                int bottomLeft = (y + 1) * meshWidth + x + 1;
                int bottomRight = (y + 1) * meshWidth + (x + 1) + 1;
                
                // First triangle (counter-clockwise winding)
                obj.append(String.format("f %d/%d %d/%d %d/%d\n", 
                    topLeft, topLeft, 
                    bottomLeft, bottomLeft,
                    topRight, topRight));
                
                // Second triangle (counter-clockwise winding)
                obj.append(String.format("f %d/%d %d/%d %d/%d\n", 
                    topRight, topRight, 
                    bottomLeft, bottomLeft,
                    bottomRight, bottomRight));
                
                faceCount += 2;
            }
        }
        
        System.out.println("DepthRotationGpuMeshNode - Generated " + (meshWidth * meshHeight) + " vertices and " + faceCount + " faces with cylindrical wrapping");
        return obj.toString();
    }
    
    private Vector3 calculateCylindricalPosition(double normalizedX, double normalizedY, double depth,
                                               int width, int height, double depthScale,
                                               double cylinderRadius, double cylinderAngle, double curveStrength) {
        
        // Start with flat position
        double flatX = normalizedX * width;
        double flatY = -normalizedY * height; // Flip Y to fix upside down issue
        double flatZ = (depth - 0.5) * depthScale;
        
        if (curveStrength <= 0.0 || cylinderRadius <= 0.0) {
            // No cylindrical warping, return flat position
            return new Vector3((float)flatX, (float)flatY, (float)flatZ);
        }
        
        // Calculate cylindrical coordinates
        // Map X coordinate to angle around cylinder
        double angleRange = cylinderAngle; // Total angle span (e.g., PI radians = 180 degrees)
        double angle = normalizedX * angleRange; // Angle from center
        
        // Calculate cylindrical position
        double cylindricalRadius = cylinderRadius + flatZ; // Add depth to radius
        double cylindricalX = Math.sin(angle) * cylindricalRadius;
        double cylindricalZ = Math.cos(angle) * cylindricalRadius - cylinderRadius; // Offset so center is at origin
        double cylindricalY = flatY; // Y stays the same
        
        // Blend between flat and cylindrical based on curve strength
        double finalX = flatX * (1.0 - curveStrength) + cylindricalX * curveStrength;
        double finalY = flatY; // Y doesn't change
        double finalZ = flatZ * (1.0 - curveStrength) + cylindricalZ * curveStrength;
        
        return new Vector3((float)finalX, (float)finalY, (float)finalZ);
    }
    
    private Vector3 applyRotations(double x, double y, double z, double rotX, double rotY) {
        // Apply Y rotation first
        double cosY = Math.cos(rotY);
        double sinY = Math.sin(rotY);
        double x1 = cosY * x + sinY * z;
        double z1 = -sinY * x + cosY * z;
        
        // Then apply X rotation
        double cosX = Math.cos(rotX);
        double sinX = Math.sin(rotX);
        double y2 = cosX * y - sinX * z1;
        double z2 = sinX * y + cosX * z1;
        
        return new Vector3((float)x1, (float)y2, (float)z2);
    }
    
    @Override
    public void onGraphReset() {
        // No OpenGL resources to clean up anymore
        System.out.println("DepthRotationGpuMeshNode - Graph reset");
    }
}