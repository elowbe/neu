package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import javax.imageio.ImageIO;

public class ImageHashNode extends Node {
    {
        nodeDescription = "Hashes the image's PNG encoding with SHA-256, Base64-encodes the digest, truncates it to 25 characters, and substitutes filename-safe alphanumeric characters. This is a compact content identifier, not a perceptual hash.";
    }

    public ImageHashNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "hash", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);

        if (inputImage == null) {
            setError("Input image is required");
            return;
        }

        try {
            // Convert BufferedImage to PNG byte array for consistent hashing
            byte[] imageBytes = imageToPngBytes(inputImage);

            // Compute SHA-256 hash
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(imageBytes);

            // Encode hash to Base64
            String base64Hash = Base64.getEncoder().encodeToString(hashBytes);

            // Take first 25 characters and ensure alphanumeric only
            String finalHash = sanitizeHash(base64Hash.substring(0, Math.min(25, base64Hash.length())));

            setAttributeValue("hash", finalHash);
            setAttributeValue("error", null);
        } catch (NoSuchAlgorithmException e) {
            setError("SHA-256 algorithm not available: " + e.getMessage());
        } catch (IOException e) {
            setError("Error processing image: " + e.getMessage());
        } catch (Exception e) {
            setError("Unexpected error: " + e.getMessage());
        }
    }

    private byte[] imageToPngBytes(BufferedImage image) throws IOException {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        ImageIO.write(image, "PNG", outputStream);
        return outputStream.toByteArray();
    }

    private String sanitizeHash(String hash) {
        // Replace any non-alphanumeric characters with safe alternatives
        StringBuilder sanitized = new StringBuilder();
        for (char c : hash.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sanitized.append(c);
            } else {
                // Replace + with A, / with B, = with C (to maintain uniqueness)
                switch (c) {
                    case '+':
                        sanitized.append('A');
                        break;
                    case '/':
                        sanitized.append('B');
                        break;
                    case '=':
                        sanitized.append('C');
                        break;
                    default:
                        sanitized.append('X'); // fallback for any other non-alphanumeric
                        break;
                }
            }
        }
        return sanitized.toString();
    }

    private void setError(String message) {
        setAttributeValue("hash", null);
        setAttributeValue("error", message);
    }
}
