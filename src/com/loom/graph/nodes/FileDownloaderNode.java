package com.loom.graph.nodes;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.File;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.jsoup.Jsoup;
import org.jsoup.Connection;
import org.jsoup.Connection.Response;
@Deprecated
public class FileDownloaderNode extends Node {
    {
        nodeDescription = "Downloads a URL to a chosen or default directory using Jsoup, following redirects and resolving a filename from response metadata. Returns the downloaded File or an error.";
    }

    private static final String DEFAULT_DOWNLOAD_DIR = "downloads";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    public FileDownloaderNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "downloadDir", IOState.INPUT, false));
        addAttribute(new Attribute(this, File.class, "downloadedFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String urlStr = (String) getAttribute("url").getValue();
        String customDownloadDir = (String) getAttribute("downloadDir").getValue();
        
        if (urlStr == null) {
            getAttribute("error").setValue("URL is null");
            getAttribute("downloadedFile").setValue(null);
            return;
        }

        try {
            String downloadDirPath = customDownloadDir != null ? customDownloadDir : DEFAULT_DOWNLOAD_DIR;
            File downloadDir = new File(downloadDirPath);
            
            if (!downloadDir.exists() && !downloadDir.mkdirs()) {
                getAttribute("error").setValue("Failed to create download directory: " + downloadDirPath);
                getAttribute("downloadedFile").setValue(null);
                return;
            }

            // First make a HEAD request to check headers
            Connection connection = Jsoup.connect(urlStr)
                .userAgent(USER_AGENT)
                .referrer("http://www.google.com")
                .ignoreContentType(true)
                .maxBodySize(0)
                .timeout(30000)
                .method(Connection.Method.HEAD)
                .followRedirects(true);

            Response headResponse = connection.execute();
            String finalUrl = headResponse.url().toString();

            // Now make the actual GET request using the final URL
            connection = Jsoup.connect(finalUrl)
                .userAgent(USER_AGENT)
                .referrer("http://www.google.com")
                .ignoreContentType(true)
                .maxBodySize(0)
                .timeout(30000)
                .method(Connection.Method.GET)
                .followRedirects(true);

            Response response = connection.execute();

            // Get filename with enhanced detection
            String fileName = getFileName(response, finalUrl);
            File outputFile = new File(downloadDir, fileName);

            // Download the file
            try (FileOutputStream out = new FileOutputStream(outputFile)) {
                out.write(response.bodyAsBytes());
                getAttribute("downloadedFile").setValue(outputFile);
                getAttribute("error").setValue(null);
            }

        } catch (IOException e) {
            getAttribute("error").setValue("Download failed: " + e.getMessage());
            getAttribute("downloadedFile").setValue(null);
        }
    }

    private String getFileName(Response response, String url) {
        try {
            // 1. Try Content-Disposition header with various formats
            String contentDisposition = response.header("Content-Disposition");
            if (contentDisposition != null) {
                // Try filename*=UTF-8'' format
                if (contentDisposition.contains("filename*=UTF-8''")) {
                    String[] parts = contentDisposition.split("filename\\*=UTF-8''");
                    if (parts.length > 1) {
                        String fileName = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
                        if (isValidFileName(fileName)) {
                            return sanitizeFileName(fileName);
                        }
                    }
                }
                // Try regular filename= format
                if (contentDisposition.contains("filename=")) {
                    String[] parts = contentDisposition.split("filename=");
                    if (parts.length > 1) {
                        String fileName = parts[1].replaceAll("[\"']", "").trim();
                        if (isValidFileName(fileName)) {
                            return sanitizeFileName(fileName);
                        }
                    }
                }
            }

            // 2. Try the last segment of the URL path
            String urlPath = response.url().getPath();
            if (urlPath != null && !urlPath.isEmpty()) {
                String urlFileName = urlPath.substring(urlPath.lastIndexOf('/') + 1);
                // Remove URL parameters
                if (urlFileName.contains("?")) {
                    urlFileName = urlFileName.substring(0, urlFileName.indexOf("?"));
                }
                // URL decode the filename
                urlFileName = URLDecoder.decode(urlFileName, StandardCharsets.UTF_8);
                if (isValidFileName(urlFileName)) {
                    return sanitizeFileName(urlFileName);
                }
            }

            // 3. Generate a filename based on timestamp and content type
            String extension = guessExtensionFromContentType(response.contentType());
            return "downloaded_file_" + System.currentTimeMillis() + extension;

        } catch (Exception e) {
            // Fallback to timestamp-based name if anything goes wrong
            return "downloaded_file_" + System.currentTimeMillis();
        }
    }

    private boolean isValidFileName(String fileName) {
        return fileName != null && !fileName.isEmpty() && !fileName.endsWith("/");
    }

    private String sanitizeFileName(String fileName) {
        // Remove any path traversal attempts and invalid characters
        return fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private String guessExtensionFromContentType(String contentType) {
        if (contentType == null) return "";
        
        String lowerContentType = contentType.toLowerCase();
        // Split to handle content types with parameters (e.g., "text/plain; charset=utf-8")
        String mimeType = lowerContentType.split(";")[0].trim();
        
        switch (mimeType) {
            case "application/pdf": return ".pdf";
            case "image/jpeg": return ".jpg";
            case "image/png": return ".png";
            case "image/gif": return ".gif";
            case "application/zip": return ".zip";
            case "text/plain": return ".txt";
            case "application/json": return ".json";
            case "text/html": return ".html";
            case "application/x-msdownload": return ".exe";
            case "application/octet-stream": return guessExtensionFromDisposition();
            case "application/x-zip-compressed": return ".zip";
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet": return ".xlsx";
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document": return ".docx";
            case "application/vnd.ms-excel": return ".xls";
            case "application/msword": return ".doc";
            default: return "";
        }
    }

    private String guessExtensionFromDisposition() {
        return ".bin";  // Default binary extension
    }
}