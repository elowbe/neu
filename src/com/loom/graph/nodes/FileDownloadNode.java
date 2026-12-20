package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FileDownloadNode extends Node {
    {
        nodeDescription = "Downloads a URL into folderPath, creates the folder as needed, derives a filename from HTTP headers or URL, and reports the saved filename, status, and download progress. Accepts newline-separated request headers.";
    }

    private static final int BUFFER_SIZE = 8192;

    public FileDownloadNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "folderPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "headers", IOState.INPUT, false)); // Optional headers
        addAttribute(new Attribute(this, String.class, "filename", IOState.OUTPUT, false)); // Output the saved filename
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false)); // Download status/error message
        addAttribute(new Attribute(this, Double.class, "progress", IOState.OUTPUT, false)); // 0.0 - 1.0 progress
    }

    @Override
    public void execute() {
        String urlStr = getAttribute("url").getValue().toString();
        String folderPath = getAttribute("folderPath").getValue().toString();
        String headersStr = getAttribute("headers").getValue() != null ? 
                           getAttribute("headers").getValue().toString() : null;

        try {
            // Initialize progress
            getAttribute("progress").setValue(0.0);

            // Create directory if it doesn't exist
            Path directory = Paths.get(folderPath);
            if (!Files.exists(directory)) {
                Files.createDirectories(directory);
            }

            // Setup connection
            URL url = new URL(urlStr);
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            
            // Set headers if provided
            if (headersStr != null && !headersStr.isEmpty()) {
                String[] headerLines = headersStr.split("\n");
                for (String headerLine : headerLines) {
                    String[] headerParts = headerLine.split(":", 2);
                    if (headerParts.length == 2) {
                        connection.setRequestProperty(headerParts[0].trim(), headerParts[1].trim());
                    }
                }
            }

            // Get filename from Content-Disposition header or URL
            String filename = getFilename(connection, url);
            Path filePath = directory.resolve(filename);

            // Download the file
            try (InputStream in = connection.getInputStream();
                 FileOutputStream out = new FileOutputStream(filePath.toFile())) {
                
                byte[] buffer = new byte[BUFFER_SIZE];
                int bytesRead;
                long totalBytes = 0;
                long fileSize = connection.getContentLengthLong();

                while ((bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                    totalBytes += bytesRead;

                    if (fileSize > 0) {
                        double progress = (double) totalBytes / (double) fileSize;
                        getAttribute("progress").setValue(Math.min(1.0, progress));
                    }
                }

                // Set output attributes
                getAttribute("progress").setValue(1.0);
                getAttribute("filename").setValue(filename);
                getAttribute("status").setValue(String.format(
                    "Download complete: %d bytes saved to %s",
                    totalBytes,
                    filePath
                ));
            }

        } catch (IOException e) {
            getAttribute("status").setValue("Error: " + e.getMessage());
            getAttribute("filename").setValue(null);
            getAttribute("progress").setValue(0.0);
        }
    }

    private String getFilename(HttpURLConnection connection, URL url) {
        // Try to get filename from Content-Disposition header
        String contentDisposition = connection.getHeaderField("Content-Disposition");
        if (contentDisposition != null && !contentDisposition.isEmpty()) {
            // Prefer RFC 5987 filename* if present (e.g., filename*=UTF-8''encoded-name)
            Matcher starMatcher = Pattern.compile("filename\\*\\s*=\\s*([^;]+)").matcher(contentDisposition);
            if (starMatcher.find()) {
                String value = starMatcher.group(1).trim();
                if ((value.startsWith("\"") && value.endsWith("\"")) || (value.startsWith("'") && value.endsWith("'"))) {
                    value = value.substring(1, value.length() - 1);
                }
                String decoded = decodeRFC5987Filename(value);
                if (decoded != null && !decoded.isEmpty()) {
                    return decoded;
                }
            }

            // Fallback to plain filename=
            Pattern pattern = Pattern.compile("filename[^;=\\n]*=((['\"]).*?\\2|[^;\\n]*)");
            Matcher matcher = pattern.matcher(contentDisposition);
            if (matcher.find()) {
                String filename = matcher.group(1);
                filename = sanitizeFilename(filename);
                if (!filename.isEmpty()) {
                    return filename;
                }
            }
        }

        // Fall back to URL path
        String urlPath = url.getPath();
        String lastSegment = urlPath.substring(urlPath.lastIndexOf('/') + 1);
        return sanitizeFilename(lastSegment);
    }

    private String sanitizeFilename(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("['\"]", "").trim();
        // Strip superfluous charset prefix like UTF-8''
        if (cleaned.regionMatches(true, 0, "UTF-8''", 0, 7)) {
            cleaned = cleaned.substring(7);
        } else if (cleaned.regionMatches(true, 0, "UTF-8'", 0, 6)) {
            cleaned = cleaned.substring(6);
        }
        return cleaned;
    }

    private String decodeRFC5987Filename(String value) {
        if (value == null || value.isEmpty()) return null;
        int sep = value.indexOf("''");
        String encodedPart = value;
        String charset = "UTF-8";
        if (sep >= 0) {
            // value is like charset''percent-encoded-name (language part is ignored)
            if (sep > 0) {
                String declaredCharset = value.substring(0, sep);
                if (!declaredCharset.isEmpty()) {
                    charset = declaredCharset;
                }
            }
            encodedPart = value.substring(sep + 2);
        }
        try {
            // Preserve plus characters (URLDecoder uses application/x-www-form-urlencoded semantics)
            String safe = encodedPart.replace("+", "%2B");
            String decoded = URLDecoder.decode(safe, charset);
            return sanitizeFilename(decoded);
        } catch (Exception ignored) {
            return sanitizeFilename(encodedPart);
        }
    }
}