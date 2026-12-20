package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
@Deprecated
public class ReadImageNode extends Node {
    {
        nodeDescription = "Validates a local image path and loads a PNG, JPEG, BMP, GIF, or WBMP as a BufferedImage using ImageIO fallbacks, reporting detailed file/format errors.";
    }

    private static final List<String> SUPPORTED_FORMATS = Arrays.asList("png", "jpg", "jpeg", "bmp", "gif", "wbmp");

    public ReadImageNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = (String) getAttribute("filePath").getValue().toString().replace("\"", "");
        if (filePath == null || filePath.isEmpty()) {
            setError("File path is null or empty. Please provide a valid file path.");
            return;
        }

        File file = new File(filePath);
        if (!file.exists()) {
            setError("File does not exist: '" + filePath + "'. Please check that the file path is correct and the file exists.");
            return;
        }
        
        if (!file.isFile()) {
            setError("Path is not a regular file: '" + filePath + "'. The path points to a directory or other non-file entity.");
            return;
        }

        if (!file.canRead()) {
            setError("Cannot read file: '" + filePath + "'. Please check file permissions.");
            return;
        }

        String fileExtension = getFileExtension(file);
        if (!SUPPORTED_FORMATS.contains(fileExtension.toLowerCase())) {
            String detectedExt = fileExtension.isEmpty() ? "no extension" : "." + fileExtension;
            setError("Unsupported file format detected (" + detectedExt + ") for file: '" + filePath + "'. Supported formats are: " + String.join(", ", SUPPORTED_FORMATS));
            return;
        }

        try {
            BufferedImage image = readImageWithFallbacks(file);
            if (image == null) {
                setError("Failed to read image file: '" + filePath + "'. The file may be corrupted, have invalid image data, or contain unsupported color profiles/metadata.");
                return;
            }
            getAttribute("outputImage").setValue(image);
            getAttribute("error").setValue(null);
        } catch (IOException e) {
            setError("I/O error while reading image file: '" + filePath + "'. Details: " + e.getMessage());
        } catch (Exception e) {
            setError("Unexpected error while reading image file: '" + filePath + "'. Details: " + e.getMessage());
        }
    }

    private BufferedImage readImageWithFallbacks(File file) throws IOException {
        // First attempt: Standard ImageIO.read()
        try {
            BufferedImage image = ImageIO.read(file);
            if (image != null) {
                return normalizeImage(image);
            }
        } catch (Exception e) {
            System.err.println("Standard ImageIO.read() failed for " + file.getPath() + ": " + e.getMessage());
        }

        // Second attempt: Using ImageReader with specific format
        try (ImageInputStream iis = ImageIO.createImageInputStream(file)) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (readers.hasNext()) {
                ImageReader reader = readers.next();
                try {
                    reader.setInput(iis);
                    BufferedImage image = reader.read(0);
                    if (image != null) {
                        return normalizeImage(image);
                    }
                } finally {
                    reader.dispose();
                }
            }
        } catch (Exception e) {
            System.err.println("ImageReader approach failed for " + file.getPath() + ": " + e.getMessage());
        }

        // Third attempt: Try to detect and handle specific issues
        try {
            String fileExtension = getFileExtension(file).toLowerCase();
            if ("jpg".equals(fileExtension) || "jpeg".equals(fileExtension)) {
                return readJpegWithColorSpaceFix(file);
            }
        } catch (Exception e) {
            System.err.println("Format-specific reading failed for " + file.getPath() + ": " + e.getMessage());
        }

        return null;
    }

    private BufferedImage readJpegWithColorSpaceFix(File file) throws IOException {
        // Sometimes JPEG images with CMYK color space or unusual color profiles fail
        // This attempts to read and convert to standard RGB
        try (ImageInputStream iis = ImageIO.createImageInputStream(file)) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("JPEG");
            if (readers.hasNext()) {
                ImageReader reader = readers.next();
                try {
                    reader.setInput(iis);
                    BufferedImage image = reader.read(0);
                    if (image != null) {
                        // Force conversion to standard RGB if needed
                        if (image.getType() != BufferedImage.TYPE_INT_RGB && 
                            image.getType() != BufferedImage.TYPE_INT_ARGB) {
                            return convertToStandardFormat(image);
                        }
                        return image;
                    }
                } finally {
                    reader.dispose();
                }
            }
        }
        return null;
    }

    private BufferedImage normalizeImage(BufferedImage image) {
        // Ensure the image is in a standard format that can be processed reliably
        if (image.getType() == BufferedImage.TYPE_CUSTOM || 
            image.getColorModel().getPixelSize() > 32) {
            return convertToStandardFormat(image);
        }
        return image;
    }

    private BufferedImage convertToStandardFormat(BufferedImage originalImage) {
        // Convert to standard RGB format
        int targetType = originalImage.getTransparency() == BufferedImage.OPAQUE ? 
                        BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB;
        
        BufferedImage convertedImage = new BufferedImage(
            originalImage.getWidth(), 
            originalImage.getHeight(), 
            targetType
        );
        
        Graphics2D g2d = convertedImage.createGraphics();
        try {
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2d.drawImage(originalImage, 0, 0, null);
        } finally {
            g2d.dispose();
        }
        
        return convertedImage;
    }

    private void setError(String errorMessage) {
        getAttribute("outputImage").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }

    private String getFileExtension(File file) {
        String name = file.getName();
        int lastIndexOf = name.lastIndexOf(".");
        if (lastIndexOf == -1) {
            return ""; // empty extension
        }
        return name.substring(lastIndexOf + 1);
    }
}