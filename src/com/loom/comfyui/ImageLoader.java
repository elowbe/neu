package com.loom.comfyui;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;

public class ImageLoader {

    private ImageLoader() {
        // Private constructor to prevent instantiation
    }

    /**
     * Loads an image file into a BufferedImage.
     *
     * @param filePath the path to the image file
     * @return BufferedImage object
     * @throws IOException if an error occurs during reading
     */
    public static BufferedImage loadImage(String filePath) throws IOException {
        File file = new File(filePath);
        return ImageIO.read(file);
    }

    /**
     * Loads a PNG image file into a BufferedImage.
     *
     * @param filePath the path to the PNG image file
     * @return BufferedImage object
     * @throws IOException if an error occurs during reading or if the file is not a valid PNG
     */
    public static BufferedImage loadPNG(String filePath) throws IOException {
        BufferedImage image = loadImage(filePath);
        if (image == null) {
            throw new IOException("Failed to load PNG image: " + filePath);
        }
        return image;
    }

    /**
     * Loads a JPEG image file into a BufferedImage.
     *
     * @param filePath the path to the JPEG image file
     * @return BufferedImage object
     * @throws IOException if an error occurs during reading or if the file is not a valid JPEG
     */
    public static BufferedImage loadJPEG(String filePath) throws IOException {
        BufferedImage image = loadImage(filePath);
        if (image == null) {
            throw new IOException("Failed to load JPEG image: " + filePath);
        }
        return image;
    }

    /**
     * Loads an image from a URL into a BufferedImage.
     *
     * @param url the URL of the image
     * @return BufferedImage object
     * @throws IOException if an error occurs during reading
     */
    public static BufferedImage loadImageFromURL(URL url) throws IOException {
        return ImageIO.read(url);
    }

    /**
     * Loads an image from an InputStream into a BufferedImage.
     *
     * @param inputStream the InputStream containing the image data
     * @return BufferedImage object
     * @throws IOException if an error occurs during reading
     */
    public static BufferedImage loadImageFromStream(InputStream inputStream) throws IOException {
        return ImageIO.read(inputStream);
    }
}