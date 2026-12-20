package com.loom;

import java.awt.GridLayout;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import org.json.JSONArray;

public class ImageGrid extends JFrame {
    private static final int DEFAULT_COLUMNS = 3;
    private static final int MAX_IMAGE_WIDTH = 300;
    private static final int MAX_IMAGE_HEIGHT = 300;
    private JPanel gridPanel;

    public ImageGrid(String title) {
        super(title);
        initialize();
    }

    private void initialize() {
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        gridPanel = new JPanel();
        setAlwaysOnTop(true);
        JScrollPane scrollPane = new JScrollPane(gridPanel);
        add(scrollPane);
    }

    public void displayImages(BufferedImage[] images) {
        if (images == null || images.length == 0) {
            throw new IllegalArgumentException("Images array cannot be null or empty");
        }
        
        setupGrid(images.length);
        
        for (BufferedImage image : images) {
            if (image != null) {
                addImageToGrid(image);
            }
        }
        
        finalizeDisplay();
    }

    public void displayImages(String[] base64Images) throws IOException {
        if (base64Images == null || base64Images.length == 0) {
            throw new IllegalArgumentException("Base64 images array cannot be null or empty");
        }
        
        setupGrid(base64Images.length);
        
        for (String base64Image : base64Images) {
            if (base64Image != null && !base64Image.isEmpty()) {
                BufferedImage image = decodeBase64ToImage(base64Image);
                addImageToGrid(image);
            }
        }
        
        finalizeDisplay();
    }

    public void displayImages(JSONArray jsonArray) throws IOException {
        if (jsonArray == null || jsonArray.length() == 0) {
            throw new IllegalArgumentException("JSONArray cannot be null or empty");
        }
        
        setupGrid(jsonArray.length());
        
        for (int i = 0; i < jsonArray.length(); i++) {
            String base64Image = jsonArray.getString(i);
            if (base64Image != null && !base64Image.isEmpty()) {
                BufferedImage image = decodeBase64ToImage(base64Image);
                addImageToGrid(image);
            }
        }
        
        finalizeDisplay();
    }

    private void setupGrid(int imageCount) {
        int columns = calculateOptimalColumns(imageCount);
        int rows = (int) Math.ceil((double) imageCount / columns);
        gridPanel.setLayout(new GridLayout(rows, columns, 10, 10));
        gridPanel.removeAll();
    }

    private int calculateOptimalColumns(int imageCount) {
        if (imageCount <= DEFAULT_COLUMNS) {
            return imageCount;
        }
        return DEFAULT_COLUMNS;
    }

    private void addImageToGrid(BufferedImage originalImage) {
        Image scaledImage = scaleImagePreservingAspectRatio(originalImage);
        JLabel imageLabel = new JLabel(new ImageIcon(scaledImage));
        imageLabel.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent evt) {
                if (evt.getClickCount() == 2) {
                    new ImageDisplayFrame(originalImage);
                }
            }
        });
        gridPanel.add(imageLabel);
    }

    private Image scaleImagePreservingAspectRatio(BufferedImage originalImage) {
        double aspectRatio = (double) originalImage.getWidth() / originalImage.getHeight();
        int targetWidth = MAX_IMAGE_WIDTH;
        int targetHeight = MAX_IMAGE_HEIGHT;

        if (aspectRatio > 1) {
            targetHeight = (int) (MAX_IMAGE_WIDTH / aspectRatio);
        } else {
            targetWidth = (int) (MAX_IMAGE_HEIGHT * aspectRatio);
        }

        return originalImage.getScaledInstance(targetWidth, targetHeight, Image.SCALE_SMOOTH);
    }

    private BufferedImage decodeBase64ToImage(String base64Image) throws IOException {
        byte[] imageBytes = Base64.getDecoder().decode(base64Image);
        ByteArrayInputStream bis = new ByteArrayInputStream(imageBytes);
        return ImageIO.read(bis);
    }

    private void finalizeDisplay() {
        pack();
        setLocationRelativeTo(null);
        setVisible(true);
    }

    // Example usage
    public static void main(String[] args) {
        // Create sample BufferedImage array
        BufferedImage[] images = new BufferedImage[4];
        // Fill images array with actual images...
        
        ImageGrid grid = new ImageGrid("Image Grid Example");
        grid.displayImages(images);
    }
}