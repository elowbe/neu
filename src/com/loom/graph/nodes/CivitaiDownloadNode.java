package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.json.JSONObject;

import com.jinteractive.main.Env;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Node that downloads models from Civitai to ComfyUI model directories.
 * Supports both model ID-based downloads and direct URLs.
 * Can use API keys for faster downloads and access to restricted models.
 */
public class CivitaiDownloadNode extends Node {
    {
        nodeDescription = "Downloads a Civitai model or direct download URL into the configured ComfyUI models subdirectory. Supports API authentication and a chosen filename; reports path, size, progress, and whether it was already downloaded.";
    }


    public CivitaiDownloadNode(Graph graph) {
        super(graph);
        
        // Inputs
        addAttribute(new Attribute(this, String.class, "modelId", IOState.INPUT, false));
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
        addAttribute(new Attribute(this, Double.class, "downloadProgress", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "isAlreadyDownloaded", IOState.OUTPUT, false));
        
        // This operation can take a while, so run it asynchronously
        async = true;
    }

    @Override
    public void execute() {
        // Initialize download progress to 0 and isAlreadyDownloaded to false
        getAttribute("downloadProgress").setValue(0.0);
       
        
        try {
            // Get input parameters
            Object modelIdObj = getAttribute("modelId").getValue();
            Object directUrlObj = getAttribute("directUrl").getValue();
            Object modelSubdirObj = getAttribute("modelSubdir").getValue();
            Object apiKeyObj = getAttribute("apiKey").getValue();
            Object outputFilenameObj = getAttribute("outputFilename").getValue();
            
            String modelId = modelIdObj != null ? modelIdObj.toString().trim() : null;
            String directUrl = directUrlObj != null ? directUrlObj.toString().trim() : null;
            String modelSubdir = modelSubdirObj != null ? modelSubdirObj.toString().trim() : "checkpoints";
            String apiKey = apiKeyObj != null ? apiKeyObj.toString().trim() : null;
            String outputFilename = outputFilenameObj != null ? outputFilenameObj.toString().trim() : null;
            
            // Validate inputs
            boolean hasModelId = !isEmpty(modelId);
            boolean hasDirectUrl = !isEmpty(directUrl);
            
            if (!hasModelId && !hasDirectUrl) {
                setError("Must provide either modelId OR directUrl");
                return;
            }
            
            if (hasModelId && hasDirectUrl) {
                setError("Provide either modelId OR directUrl, not both");
                return;
            }
            
            // Read COMFYUI_DIR from system property (AI Settings) or environment variable
            String comfyuiDir = Env.get("COMFYUI_DIR");
            
            if (isEmpty(comfyuiDir)) {
                setError("COMFYUI_DIR is not configured.\n" +
                        "Please set it in AI Settings or as an environment variable.\n" +
                        "Go to: AI Settings → ComfyUI Directory\n" +
                        "Example: C:\\ComfyUI or /home/user/ComfyUI");
                return;
            }
            
            // Construct output directory path
            Path outputDir = Paths.get(comfyuiDir, "models", modelSubdir);
            Files.createDirectories(outputDir);
            
            // Determine final filename early
            String finalFilename = null;
            
            // If outputFilename is provided, use it and check immediately
            if (!isEmpty(outputFilename)) {
                finalFilename = outputFilename;
                Path outputPath = outputDir.resolve(finalFilename);
                
                // Check if file already exists before doing any API calls or downloads
                if (Files.exists(outputPath)) {
                    long fileSize = Files.size(outputPath);
                    getAttribute("filePath").setValue(outputPath.toAbsolutePath().toString());
                    getAttribute("fileSize").setValue(fileSize);
                    getAttribute("downloadProgress").setValue(1.0);
                    getAttribute("isAlreadyDownloaded").setValue(true);
                    getAttribute("status").setValue(String.format(
                        "✓ File already exists (skipped download)\n" +
                        "File: %s\n" +
                        "Size: %s\n" +
                        "Location: %s",
                        finalFilename,
                        formatFileSize(fileSize),
                        outputPath.toAbsolutePath()
                    ));
                    return;
                }else{
                     getAttribute("isAlreadyDownloaded").setValue(false);
                }
            }
            
            // Construct download URL
            String downloadUrl;
            String defaultFilename;
            
            if (hasModelId) {
                // Only fetch model info if we don't have a final filename yet OR if we need the download URL
                // But if outputFilename was provided, we still need the download URL, so we have to fetch
                // However, we can check the file again after getting the filename from API
                
                // Fetch model info from Civitai API
                getAttribute("status").setValue("Fetching model info from Civitai...");
                
                String apiUrl = "https://civitai.com/api/v1/models/" + modelId;
                JSONObject modelInfo = fetchJson(apiUrl, apiKey);
                
                // Get the latest version's download URL
                if (!modelInfo.has("modelVersions") || modelInfo.getJSONArray("modelVersions").isEmpty()) {
                    setError("No model versions found for model ID: " + modelId);
                    return;
                }
                
                JSONObject latestVersion = modelInfo.getJSONArray("modelVersions").getJSONObject(0);
                
                // Get the primary file
                if (!latestVersion.has("files") || latestVersion.getJSONArray("files").isEmpty()) {
                    setError("No files found for model ID: " + modelId);
                    return;
                }
                
                JSONObject primaryFile = latestVersion.getJSONArray("files").getJSONObject(0);
                downloadUrl = primaryFile.getString("downloadUrl");
                defaultFilename = primaryFile.getString("name");
                
                // Add API key to download URL if provided
                if (!isEmpty(apiKey)) {
                    downloadUrl += (downloadUrl.contains("?") ? "&" : "?") + "token=" + apiKey;
                }
                
            } else {
                downloadUrl = directUrl;
                
                // Add API key to URL if provided
                if (!isEmpty(apiKey)) {
                    downloadUrl += (downloadUrl.contains("?") ? "&" : "?") + "token=" + apiKey;
                }
                
                // Extract filename from URL or use default
                String urlPath;
                try {
                    URL url = new URL(downloadUrl);
                    urlPath = url.getPath();
                } catch (Exception e) {
                    urlPath = "";
                }
                
                defaultFilename = urlPath.contains("/") ? 
                    urlPath.substring(urlPath.lastIndexOf("/") + 1) : "model.safetensors";
                
                if (defaultFilename.isEmpty() || defaultFilename.contains("?")) {
                    defaultFilename = "model.safetensors";
                }
            }
            
            // Determine final filename (use provided or default)
            if (finalFilename == null) {
                finalFilename = isEmpty(outputFilename) ? defaultFilename : outputFilename;
            }
            
            // Construct output path
            Path outputPath = outputDir.resolve(finalFilename);
            
            // CRITICAL: Check if file already exists BEFORE starting download
            // This check MUST happen after we have the final filename but BEFORE downloadFile() is called
            if (Files.exists(outputPath)) {
                // File already exists, skip download
                long fileSize = Files.size(outputPath);
                
                // Set outputs
                getAttribute("filePath").setValue(outputPath.toAbsolutePath().toString());
                getAttribute("fileSize").setValue(fileSize);
                getAttribute("downloadProgress").setValue(1.0);
                getAttribute("isAlreadyDownloaded").setValue(true);
                getAttribute("status").setValue(String.format(
                    "✓ File already exists (skipped download)\n" +
                    "File: %s\n" +
                    "Size: %s\n" +
                    "Location: %s",
                    finalFilename,
                    formatFileSize(fileSize),
                    outputPath.toAbsolutePath()
                ));
                return;
            }else{
                     getAttribute("isAlreadyDownloaded").setValue(false);
                }
            
            // FINAL CHECK: Verify file doesn't exist before starting download
            // This is a redundant check to ensure we never download if file exists
            if (Files.exists(outputPath)) {
                long fileSize = Files.size(outputPath);
                getAttribute("filePath").setValue(outputPath.toAbsolutePath().toString());
                getAttribute("fileSize").setValue(fileSize);
                getAttribute("downloadProgress").setValue(1.0);
                getAttribute("isAlreadyDownloaded").setValue(true);
                getAttribute("status").setValue(String.format(
                    "✓ File already exists (skipped download)\n" +
                    "File: %s\n" +
                    "Size: %s\n" +
                    "Location: %s",
                    finalFilename,
                    formatFileSize(fileSize),
                    outputPath.toAbsolutePath()
                ));
                return;
            }else{
                     getAttribute("isAlreadyDownloaded").setValue(false);
                }
            
            // Update status
            getAttribute("status").setValue("Downloading from Civitai: " + finalFilename + "...");
            
            // Download file - only reached if file does NOT exist
            long fileSize = downloadFile(downloadUrl, outputPath.toFile());
            
            // Set outputs
            getAttribute("filePath").setValue(outputPath.toAbsolutePath().toString());
            getAttribute("fileSize").setValue(fileSize);
            getAttribute("downloadProgress").setValue(1.0);
            getAttribute("isAlreadyDownloaded").setValue(true);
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
    
    private JSONObject fetchJson(String urlStr, String apiKey) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        
        conn.setRequestProperty("User-Agent", "ComfyUI-Downloader/1.0");
        conn.setRequestProperty("Content-Type", "application/json");
        
        if (!isEmpty(apiKey)) {
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        }
        
        int responseCode = conn.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw new Exception("API request failed with HTTP " + responseCode + ": " + conn.getResponseMessage());
        }
        
        StringBuilder response = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                response.append(line);
            }
        }
        
        return new JSONObject(response.toString());
    }
    
    private long downloadFile(String urlStr, File outputFile) throws Exception {
        // Final safeguard: throw exception if file already exists
        // This should never happen if checks above work correctly, but serves as backup
        Path outputPath = outputFile.toPath();
        if (Files.exists(outputPath)) {
            throw new Exception("File already exists: " + outputPath.toAbsolutePath() + 
                " - download aborted to prevent overwrite");
        }
        
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        
        // Set headers
        conn.setRequestProperty("User-Agent", "ComfyUI-Downloader/1.0");
        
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
                
                // Update status and progress every 500ms
                long now = System.currentTimeMillis();
                if (now - lastUpdate > 500) {
                    if (fileSize > 0) {
                        double progress = (double) downloaded / fileSize;
                        int progressPercent = (int) (progress * 100);
                        getAttribute("downloadProgress").setValue(progress);
                        getAttribute("status").setValue(String.format(
                            "Downloading: %d%% (%s / %s)",
                            progressPercent,
                            formatFileSize(downloaded),
                            formatFileSize(fileSize)
                        ));
                    } else {
                        // Unknown file size - set progress to 0.5 to indicate in progress
                        getAttribute("downloadProgress").setValue(0.5);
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
        getAttribute("downloadProgress").setValue(0.0);
        getAttribute("isAlreadyDownloaded").setValue(false);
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

