package com.jinteractive.main;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

public class ResourceLoader {
    /**
     * Loads a font file from internal resources
     * @param path Path to font file from resources root (e.g. "/fonts/myfont.ttf")
     * @return The loaded Font object
     * @throws IOException If font file cannot be read
     * @throws FontFormatException If font file is invalid
     */
    public static Font loadInternalFont(String path) throws IOException, FontFormatException {
        try (InputStream fontStream = ResourceLoader.class.getResourceAsStream(path)) {
            if (fontStream == null) {
                throw new IOException("Font resource not found: " + path);
            }
            Font font = Font.createFont(Font.TRUETYPE_FONT, fontStream);
            GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(font);
            return font;
        }
    }

    /**
     * Loads an image file from internal resources
     * @param path Path to image file from resources root (e.g. "/icons/myicon.png")
     * @return The loaded BufferedImage
     * @throws IOException If image file cannot be read
     */
    public static BufferedImage loadInternalImage(String path) throws IOException {
        try (InputStream imageStream = ResourceLoader.class.getResourceAsStream(path)) {
            if (imageStream == null) {
                throw new IOException("Image resource not found: " + path);
            }
            return ImageIO.read(imageStream);
        }
    }

    /**
     * Loads a text file from internal resources
     * @param path Path to text file from resources root (e.g. "/text/config.txt")
     * @return The contents of the text file as a String
     * @throws IOException If text file cannot be read
     */
    public static String loadInternalText(String path) throws IOException {
        try (InputStream textStream = ResourceLoader.class.getResourceAsStream(path);
             BufferedReader reader = new BufferedReader(new InputStreamReader(textStream, StandardCharsets.UTF_8))) {
            if (textStream == null) {
                throw new IOException("Text resource not found: " + path);
            }
            
            StringBuilder content = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line).append("\n");
            }
            return content.toString();
        }
    }
}