package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.Video;
import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class Base64DecodeNode extends Node {
    {
        nodeDescription = "Decodes Base64 or a data URL, detects its content, and outputs a text, image, video, JSON, or byte-array value together with the detected type. Repairs missing Base64 padding.";
    }

    public Base64DecodeNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "base64Input", IOState.INPUT, true));
        addAttribute(new Attribute(this, Object.class, "decodedObject", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "detectedType", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String base64Input = getAttributeValueAs("base64Input", String.class);
        
        if (base64Input == null || base64Input.isEmpty()) {
            setError("Base64 input is null or empty");
            return;
        }

        try {
            // Remove data URL prefix if present
            String cleanBase64 = removeDataUrlPrefix(base64Input);
            
            // Add padding if necessary
            cleanBase64 = addBase64Padding(cleanBase64);
            cleanBase64= cleanBase64.trim();
            // Try to decode
            byte[] decodedBytes = Base64.getDecoder().decode(cleanBase64);
            
            // For the input you provided, let's first try as text
            if (isText(decodedBytes)) {
                decodeText(decodedBytes);
                return;
            }
            
            // If not text, continue with other format detection
            detectAndDecode(decodedBytes, cleanBase64);

        } catch (IllegalArgumentException e) {
            setError("Invalid Base64 input: " + e.getMessage());
        } catch (Exception e) {
            setError("Error decoding Base64: " + e.getMessage());
        }
    }

    private String addBase64Padding(String input) {
        // Add padding if necessary
        switch (input.length() % 4) {
            case 2: return input + "==";
            case 3: return input + "=";
            default: return input;
        }
    }

    private boolean isText(byte[] bytes) {
        if (bytes.length == 0) return false;
        
        // Count printable ASCII characters
        int printable = 0;
        for (byte b : bytes) {
            if ((b >= 32 && b <= 126) || // printable ASCII
                b == '\n' || b == '\r' || b == '\t') { // common whitespace
                printable++;
            }
        }
        
        // If more than 90% of characters are printable, consider it text
        return (printable * 100 / bytes.length) > 90;
    }

    private void decodeText(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        setResult(text, "text");
    }

    // ... [rest of the methods remain the same as previous version] ...

    private String removeDataUrlPrefix(String input) {
        if (input.startsWith("data:")) {
            int commaIndex = input.indexOf(",");
            if (commaIndex != -1) {
                return input.substring(commaIndex + 1);
            }
        }
        return input;
    }

    private void detectAndDecode(byte[] decodedBytes, String base64String) {
        try {
            // First few bytes can help identify the file type
            String fileSignature = getFileSignature(decodedBytes);

            // Try to detect and decode based on file signature
            if (isWebP(decodedBytes)) {
                decodeWebP(decodedBytes);
            } else if (isImage(fileSignature)) {
                decodeImage(decodedBytes);
            } else if (isVideo(fileSignature)) {
                decodeVideo(base64String);
            } else if (isJson(decodedBytes)) {
                decodeJson(decodedBytes);
            } else {
                // If can't determine type, return raw bytes
                setResult(decodedBytes, "binary");
            }

        } catch (Exception e) {
            setError("Error detecting content type: " + e.getMessage());
        }
    }

    private String getFileSignature(byte[] bytes) {
        if (bytes.length < 4) return "";
        StringBuilder signature = new StringBuilder();
        for (int i = 0; i < Math.min(4, bytes.length); i++) {
            signature.append(String.format("%02X", bytes[i]));
        }
        return signature.toString();
    }

    private boolean isImage(String signature) {
        return signature.startsWith("FFD8") || // JPEG
               signature.startsWith("89504E47") || // PNG
               signature.startsWith("47494638"); // GIF
    }

    private boolean isVideo(String signature) {
        return signature.startsWith("000000") || // MP4
               signature.startsWith("494433") || // MP4/M4V
               signature.startsWith("1A45DFA3"); // WebM
    }

    private boolean isJson(byte[] bytes) {
        String start = new String(bytes, 0, Math.min(bytes.length, 1), StandardCharsets.UTF_8).trim();
        return start.startsWith("{") || start.startsWith("[");
    }

    private boolean isWebP(byte[] bytes) {
        if (bytes == null || bytes.length < 12) return false;
        return bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
            && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }

    private void decodeImage(byte[] bytes) throws Exception {
        ByteArrayInputStream bis = new ByteArrayInputStream(bytes);
        BufferedImage image = ImageIO.read(bis);
        if (image != null) {
            setResult(image, "image");
        } else {
            throw new Exception("Invalid image data");
        }
    }

    private void decodeWebP(byte[] bytes) throws Exception {
        // Try ImageIO first (works if a WebP ImageIO plugin is present)
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        if (image == null) {
            File tempWebp = File.createTempFile("b64node_", ".webp");
            File tempPng = File.createTempFile("b64node_", ".png");
            try {
                Files.write(tempWebp.toPath(), bytes);

                String ffmpegPath = FFmpegUtil.getFFmpegPath();
                List<String> command = new ArrayList<>();
                command.add(ffmpegPath);
                command.add("-i");
                command.add(tempWebp.getAbsolutePath());
                command.add("-frames:v");
                command.add("1");
                command.add("-y");
                command.add(tempPng.getAbsolutePath());

                ProcessBuilder pb = new ProcessBuilder(command);
                pb.redirectErrorStream(true);
                Process process = pb.start();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    while (reader.readLine() != null) {
                        // drain output
                    }
                }
                if (!process.waitFor(2, TimeUnit.MINUTES)) {
                    process.destroyForcibly();
                    throw new IOException("FFmpeg process timed out while decoding WEBP");
                }
                if (process.exitValue() != 0) {
                    throw new IOException("FFmpeg failed to decode WEBP, exit code: " + process.exitValue());
                }

                image = ImageIO.read(tempPng);
            } finally {
                try { tempWebp.delete(); } catch (Exception ignore) {}
                try { tempPng.delete(); } catch (Exception ignore) {}
            }
        }

        if (image != null) {
            setResult(image, "image");
        } else {
            throw new Exception("Invalid image data");
        }
    }

    private void decodeVideo(String base64String) throws Exception {
        try {
            Video video = Video.loadFromBase64(base64String);
            setResult(video, "video");
        } catch (Exception e) {
            throw new Exception("Invalid video data: " + e.getMessage());
        }
    }

    private void decodeJson(byte[] bytes) throws Exception {
        String jsonStr = new String(bytes, StandardCharsets.UTF_8);
        if (jsonStr.trim().startsWith("[")) {
            setResult(new JSONArray(jsonStr), "json-array");
        } else {
            setResult(new JSONObject(jsonStr), "json-object");
        }
    }

    private void setResult(Object decoded, String type) {
        setAttributeValue("decodedObject", decoded);
        setAttributeValue("detectedType", type);
        setAttributeValue("error", null);
    }

    private void setError(String message) {
        setAttributeValue("decodedObject", null);
        setAttributeValue("detectedType", null);
        setAttributeValue("error", message);
    }
}