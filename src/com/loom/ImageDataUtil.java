package com.loom;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferInt;
import java.awt.image.Raster;

public class ImageDataUtil {
    
    /**
     * Converts any BufferedImage to TYPE_INT_ARGB format and returns its pixel data as an int array
     */
    public static int[] getImageDataAsInts(BufferedImage image) {
        // If image is already INT_ARGB, get the data directly
        if (image.getType() == BufferedImage.TYPE_INT_ARGB || 
            image.getType() == BufferedImage.TYPE_INT_RGB) {
            try {
                return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            } catch (ClassCastException e) {
                // Fall through to conversion if cast fails
            }
        }
        
        // Convert image to INT_ARGB
        BufferedImage convertedImage = new BufferedImage(
            image.getWidth(), 
            image.getHeight(), 
            BufferedImage.TYPE_INT_ARGB
        );
        convertedImage.createGraphics().drawImage(image, 0, 0, null);
        
        return ((DataBufferInt) convertedImage.getRaster().getDataBuffer()).getData();
    }
    
    /**
     * Creates a new BufferedImage from int array pixel data
     */
    public static BufferedImage createImageFromInts(int[] pixels, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, width, height, pixels, 0, width);
        return image;
    }
    
    /**
     * Converts byte array pixel data to int array
     * Handles different color spaces (RGB, ARGB, BGR, etc.)
     */
    public static int[] convertByteArrayToInts(byte[] bytes, int width, int height, int numComponents) {
        int[] pixels = new int[width * height];
        
        for (int i = 0; i < height; i++) {
            for (int j = 0; j < width; j++) {
                int index = (i * width + j) * numComponents;
                
                if (numComponents == 3) {  // RGB
                    int r = bytes[index] & 0xFF;
                    int g = bytes[index + 1] & 0xFF;
                    int b = bytes[index + 2] & 0xFF;
                    pixels[i * width + j] = (0xFF << 24) | (r << 16) | (g << 8) | b;
                }
                else if (numComponents == 4) {  // ARGB
                    int a = bytes[index] & 0xFF;
                    int r = bytes[index + 1] & 0xFF;
                    int g = bytes[index + 2] & 0xFF;
                    int b = bytes[index + 3] & 0xFF;
                    pixels[i * width + j] = (a << 24) | (r << 16) | (g << 8) | b;
                }
                else if (numComponents == 1) {  // Grayscale
                    int v = bytes[index] & 0xFF;
                    pixels[i * width + j] = (0xFF << 24) | (v << 16) | (v << 8) | v;
                }
            }
        }
        
        return pixels;
    }
}