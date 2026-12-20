package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Node that downloads models from Huggingface to ComfyUI model directories.
 * Supports both repository-based downloads and direct URLs.
 * Can use API keys for gated models.
 */
public class HuggingfaceDownloadNode extends Node {
    {
        nodeDescription = "Downloads a Hugging Face repository file or a direct URL into a ComfyUI models subdirectory, with optional authentication and output filename. Returns the saved path, size, and status; requires COMFYUI_DIR.";
    }


    public HuggingfaceDownloadNode(Graph graph) {
        super(graph);
        
        // Inputs
        addAttribute(new Attribute(this, String.class, "repoId", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "filename", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "directUrl", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "modelSubdir", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "apiKey", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "outputFilename", IOState.INPUT, false));
        
        // Set default for modelSubdir
        getAttribute("modelSubdir").setValue("checkpoints");
        
        // Outputs
        addAttribute(new Attribute(this, String.class, "filePath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "fileSize", IOState.OUTPUT, false));
        
        // This operation can take a while, so run it asynchronously
        async = true;
    }

    @Override
    public void execute() {
        try {
            // Get input parameters
            Object repoIdObj = getAttribute("repoId").getValue();
            Object filenameObj = getAttribute("filename").getValue();
            Object directUrlObj = getAttribute("directUrl").getValue();
            Object modelSubdirObj = getAttribute("modelSubdir").getValue();
            Object apiKeyObj = getAttribute("apiKey").getValue();
            Object outputFilenameObj = getAttribute("outputFilename").getValue();
            
            String repoId = repoIdObj != null ? repoIdObj.toString().trim() : null;
            String filename = filenameObj != null ? filenameObj.toString().trim() : null;
            String directUrl = directUrlObj != null ? directUrlObj.toString().trim() : null;
            String modelSubdir = modelSubdirObj != null ? modelSubdirObj.toString().trim() : "checkpoints";
            String apiKey = apiKeyObj != null ? apiKeyObj.toString().trim() : null;
            String outputFilename = outputFilenameObj != null ? outputFilenameObj.toString().trim() : null;
            
            // Validate inputs
            boolean hasRepoInfo = !isEmpty(repoId) && !isEmpty(filename);
            boolean hasDirectUrl = !isEmpty(directUrl);
            
            if (!hasRepoInfo && !hasDirectUrl) {
                setError("Must provide either (repoId + filename) OR directUrl");
                return;
            }
            
            if (hasRepoInfo && hasDirectUrl) {
                setError("Provide either (repoId + filename) OR directUrl, not both");
                return;
            }
            
            // Read COMFYUI_DIR from system property (AI Settings) or environment variable
            String comfyuiDir = System.getProperty("COMFYUI_DIR");
            if (isEmpty(comfyuiDir)) {
                comfyuiDir = System.getenv("COMFYUI_DIR");
            }
            if (isEmpty(comfyuiDir)) {
                setError("COMFYUI_DIR is not configured.\n" +
                        "Please set it in AI Settings or as an environment variable.\n" +
                        "Go to: AI Settings → ComfyUI Directory\n" +
                        "Example: C:\\ComfyUI or /home/user/ComfyUI");
                return;
            }
            
            // Construct download URL
            String downloadUrl;
            String defaultFilename;
            
            if (hasRepoInfo) {
                // Format: https://huggingface.co/{repoId}/resolve/main/{filename}
                downloadUrl = String.format("https://huggingface.co/%s/resolve/main/%s", repoId, filename);
                defaultFilename = filename.contains("/") ? filename.substring(filename.lastIndexOf("/") + 1) : filename;
            } else {
                downloadUrl = directUrl;
                // Extract filename from URL
                String urlPath = new URL(downloadUrl).getPath();
                defaultFilename = urlPath.substring(urlPath.lastIndexOf("/") + 1);
                if (defaultFilename.isEmpty()) {
                    defaultFilename = "model.safetensors";
                }
            }
            
            // Determine final filename
            String finalFilename = isEmpty(outputFilename) ? defaultFilename : outputFilename;
            
            // Construct output path
            Path outputDir = Paths.get(comfyuiDir, "models", modelSubdir);
            Files.createDirectories(outputDir);
            
            Path outputPath = outputDir.resolve(finalFilename);
            
            // Update status
            getAttribute("status").setValue("Downloading from Huggingface: " + finalFilename + "...");
            
            // Download file
            long fileSize = downloadFile(downloadUrl, outputPath.toFile(), apiKey);
            
            // Set outputs
            getAttribute("filePath").setValue(outputPath.toAbsolutePath().toString());
            getAttribute("fileSize").setValue(fileSize);
            getAttribute("status").setValue(String.format(
                "✓ Download successful!\n" +
                "File: %s\n" +
                "Size: %s\n" +
                "Location: %s",
                finalFilename,
                formatFileSize(fileSize),
                outputPath.toAbsolutePath()
            ));
            
        } catch (Exception e) {
            setError("Download failed: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    private long downloadFile(String urlStr, File outputFile, String apiKey) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        
        // Set headers
        conn.setRequestProperty("User-Agent", "ComfyUI-Downloader/1.0");
        if (!isEmpty(apiKey)) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        }
        
        // Follow redirects
        conn.setInstanceFollowRedirects(true);
        
        int responseCode = conn.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw new Exception("HTTP " + responseCode + ": " + conn.getResponseMessage());
        }
        
        long fileSize = conn.getContentLengthLong();
        long downloaded = 0;
        
        try (InputStream in = conn.getInputStream();
             FileOutputStream out = new FileOutputStream(outputFile)) {
            
            byte[] buffer = new byte[8192];
            int bytesRead;
            long lastUpdate = System.currentTimeMillis();
            
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
                downloaded += bytesRead;
                
                // Update status every 500ms
                long now = System.currentTimeMillis();
                if (now - lastUpdate > 500) {
                    if (fileSize > 0) {
                        int progress = (int) ((downloaded * 100) / fileSize);
                        getAttribute("status").setValue(String.format(
                            "Downloading: %d%% (%s / %s)",
                            progress,
                            formatFileSize(downloaded),
                            formatFileSize(fileSize)
                        ));
                    } else {
                        getAttribute("status").setValue(String.format(
                            "Downloading: %s",
                            formatFileSize(downloaded)
                        ));
                    }
                    lastUpdate = now;
                }
            }
        }
        
        return outputFile.length();
    }
    
    private void setError(String message) {
        getAttribute("status").setValue("❌ " + message);
        getAttribute("filePath").setValue("");
        getAttribute("fileSize").setValue(0L);
    }
    
    private boolean isEmpty(String str) {
        return str == null || str.trim().isEmpty();
    }
    
    private String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.2f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
        return String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}

