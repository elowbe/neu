package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.neoloom.main.JarWrapperUtil;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/**
 * Node that converts a JAR file into a native executable with bundled JRE.
 * Uses jpackage to create platform-specific executables:
 * - Windows: .exe in an app folder
 * - macOS: .app bundle
 * - Linux: executable in bin/ folder
 * 
 * Supports custom application icons via the 'icon' input, which accepts:
 * - BufferedImage object (from another node or in-memory)
 * - java.awt.Image object (will be converted to BufferedImage)
 * - String path to an image file (PNG, JPG, or ICO format)
 * 
 * The icon will be automatically converted to the platform-specific format:
 * - Windows: Multi-resolution .ico file (16x16, 32x32, 48x48, 256x256)
 * - macOS: 512x512 .png (converted to .icns by jpackage)  
 * - Linux: 256x256 .png
 * 
 * The output is ready to zip and distribute - it includes a bundled JRE
 * so users don't need Java installed.
 */
public class JarToNativeNode extends Node {

    public JarToNativeNode(Graph graph) {
        super(graph);
        nodeDescription = "Uses jpackage through JarWrapperUtil to turn a JAR into an application for the current operating system with a bundled Java runtime, custom name/main class/icon, and optional Windows console; returns application path and build status.";
        
        // Input: Path to the JAR file (required)
        addAttribute(new Attribute(this, String.class, "jarPath", IOState.INPUT, true));
        
        // Input: Output directory where the native app will be created (optional, defaults to "./builds")
        addAttribute(new Attribute(this, String.class, "outputDir", IOState.INPUT, false));
        
        // Input: Application name (optional, defaults to jar filename without extension)
        addAttribute(new Attribute(this, String.class, "appName", IOState.INPUT, false));
        
        // Input: Main class (optional, will use MANIFEST Main-Class if not provided)
        addAttribute(new Attribute(this, String.class, "mainClass", IOState.INPUT, false));
        
        // Input: Icon (optional, can be a BufferedImage object or a String path to .png/.jpg/.ico image file)
        addAttribute(new Attribute(this, Object.class, "icon", IOState.INPUT, false));
        
        // Input: Windows console toggle (optional, default false). When true, shows stdout/stderr console.
        addAttribute(new Attribute(this, Boolean.class, "winConsole", IOState.INPUT, false));
        
        // Output: Path to the created native executable/app
        addAttribute(new Attribute(this, String.class, "executablePath", IOState.OUTPUT, false));
        
        // Output: Status message (success or error details)
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        
        // This operation can take a while, so run it asynchronously
        async = true;
    }

    @Override
    public void execute() {
        try {
            // Get input parameters
            String jarPathStr = getAttribute("jarPath").getValue().toString();
            jarPathStr = jarPathStr.replace("\"", "").replace("'", "").trim();
            
            File jarFile = new File(jarPathStr);
            if (!jarFile.exists()) {
                String error = "JAR file not found: " + jarFile.getAbsolutePath();
                getAttribute("status").setValue(error);
                getAttribute("executablePath").setValue("");
                return;
            }
            
            if (!jarFile.getName().toLowerCase().endsWith(".jar")) {
                String error = "Input file must be a .jar file: " + jarFile.getName();
                getAttribute("status").setValue(error);
                getAttribute("executablePath").setValue("");
                return;
            }
            
            // Get output directory (default to "./builds")
            String outputDirStr = "./builds";
            Object outputDirValue = getAttribute("outputDir").getValue();
            if (outputDirValue != null && !outputDirValue.toString().trim().isEmpty()) {
                outputDirStr = outputDirValue.toString().trim();
            }
            File outputDir = new File(outputDirStr);
            
            // Get app name (default to jar filename without extension)
            String appName = jarFile.getName().replace(".jar", "");
            Object appNameValue = getAttribute("appName").getValue();
            if (appNameValue != null && !appNameValue.toString().trim().isEmpty()) {
                appName = appNameValue.toString().trim();
            }
            
            // Get main class (optional)
            String mainClass = null;
            Object mainClassValue = getAttribute("mainClass").getValue();
            if (mainClassValue != null && !mainClassValue.toString().trim().isEmpty()) {
                mainClass = mainClassValue.toString().trim();
            }
            
            // Get icon (optional - can be BufferedImage, Image, or String path)
            BufferedImage icon = null;
            Object iconValue = getAttribute("icon").getValue();
            
            if (iconValue != null) {
                // Check if it's already a BufferedImage
                if (iconValue instanceof BufferedImage) {
                    icon = (BufferedImage) iconValue;
                    getAttribute("status").setValue("Building native application for " + appName + " with custom icon...");
                }
                // Check if it's a java.awt.Image and convert to BufferedImage
                else if (iconValue instanceof Image) {
                    Image img = (Image) iconValue;
                    icon = convertToBufferedImage(img);
                    getAttribute("status").setValue("Building native application for " + appName + " with custom icon...");
                }
                // Otherwise try to treat it as a file path
                else if (iconValue instanceof String && !iconValue.toString().trim().isEmpty()) {
                    String iconPathStr = iconValue.toString().trim().replace("\"", "").replace("'", "");
                    File iconFile = new File(iconPathStr);
                    
                    if (iconFile.exists()) {
                        try {
                            icon = ImageIO.read(iconFile);
                            if (icon != null) {
                                getAttribute("status").setValue("Building native application for " + appName + " with custom icon...");
                            } else {
                                System.err.println("Warning: ImageIO.read returned null for " + iconPathStr);
                                getAttribute("status").setValue("Building native application for " + appName + " (icon load failed, continuing without icon)...");
                            }
                        } catch (Exception e) {
                            // Log warning but continue without icon
                            System.err.println("Warning: Failed to load icon from " + iconPathStr + ": " + e.getMessage());
                            getAttribute("status").setValue("Building native application for " + appName + " (icon load failed, continuing without icon)...");
                        }
                    } else {
                        System.err.println("Warning: Icon file not found: " + iconFile.getAbsolutePath());
                        getAttribute("status").setValue("Building native application for " + appName + " (icon not found, continuing without icon)...");
                    }
                }
            }
            
            if (icon == null) {
                getAttribute("status").setValue("Building native application for " + appName + "...");
            }
            
            // Get Windows console toggle (optional)
            boolean winConsole = false;
            Object winConsoleVal = getAttribute("winConsole").getValue();
            if (winConsoleVal instanceof Boolean) {
                winConsole = (Boolean) winConsoleVal;
            } else if (winConsoleVal != null && !winConsoleVal.toString().trim().isEmpty()) {
                winConsole = Boolean.parseBoolean(winConsoleVal.toString().trim());
            }

            // Build the native application
            Path executablePath = JarWrapperUtil.wrapJarWithJpackage(
                jarFile,
                outputDir,
                appName,
                mainClass,
                icon,
                winConsole
            );
            
            // Set outputs
            getAttribute("executablePath").setValue(executablePath.toAbsolutePath().toString());
            
            String platform = System.getProperty("os.name").toLowerCase();
            String platformType = platform.contains("win") ? "Windows (.exe)" :
                                 platform.contains("mac") ? "macOS (.app bundle)" :
                                 "Linux (executable)";
            
            String successMessage = String.format(
                "✓ Native application created successfully!\n" +
                "Platform: %s\n" +
                "Executable: %s\n" +
                "App folder: %s\n\n" +
                "Ready to distribute! The entire app folder includes a bundled JRE.\n" +
                "Users don't need Java installed to run it.\n" +
                "Zip the entire '%s' folder to distribute your application.",
                platformType,
                executablePath.toAbsolutePath(),
                executablePath.getParent().toAbsolutePath(),
                appName
            );
            
            getAttribute("status").setValue(successMessage);
            
        } catch (Exception e) {
            // Extract useful error information
            String errorMessage = e.getMessage();
            if (errorMessage == null || errorMessage.isEmpty()) {
                errorMessage = e.getClass().getSimpleName();
            }
            
            // Provide helpful context for common errors
            String helpfulError;
            if (errorMessage.contains("JAVA_HOME")) {
                helpfulError = "❌ JAVA_HOME not set or jpackage not found.\n\n" +
                              "This node requires JDK 14+ with jpackage.\n" +
                              "Please:\n" +
                              "1. Install JDK 14 or later (recommended: JDK 21)\n" +
                              "2. Set JAVA_HOME environment variable to your JDK path\n" +
                              "3. Restart your application\n\n" +
                              "Download JDK: https://adoptium.net/\n\n" +
                              "Original error: " + errorMessage;
            } else if (errorMessage.contains("path exceeding") || errorMessage.contains("32000 characters")) {
                helpfulError = "❌ Windows path length limitation exceeded.\n\n" +
                              "Workarounds:\n" +
                              "1. Move your project to a shorter path (e.g., C:\\dev\\project)\n" +
                              "2. Use a shorter output directory path\n" +
                              "3. Use a shorter app name\n\n" +
                              "Original error: " + errorMessage;
            } else {
                helpfulError = "❌ Build failed: " + errorMessage;
            }
            
            getAttribute("status").setValue(helpfulError);
            getAttribute("executablePath").setValue("");
            
            // Print full stack trace for debugging
            e.printStackTrace();
        }
    }
    
    /**
     * Converts a java.awt.Image to BufferedImage.
     */
    private static BufferedImage convertToBufferedImage(Image image) {
        if (image instanceof BufferedImage) {
            return (BufferedImage) image;
        }
        
        // Create a buffered image with the same dimensions as the source image
        int width = image.getWidth(null);
        int height = image.getHeight(null);
        
        // If dimensions are not available yet, use a default size
        if (width <= 0) width = 256;
        if (height <= 0) height = 256;
        
        BufferedImage bufferedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = bufferedImage.createGraphics();
        g2d.drawImage(image, 0, 0, null);
        g2d.dispose();
        
        return bufferedImage;
    }
}

