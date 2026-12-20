package com.loom.graph.nodes;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefBeforeDownloadCallback;
import org.cef.callback.CefDownloadItem;
import org.cef.handler.CefDownloadHandlerAdapter;
import org.json.JSONArray;
import org.json.JSONObject;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.*;
import java.util.regex.Pattern;

public class ScrollingMediaDownloadNode extends Node {
    {
        nodeDescription = "Loads a page in an embedded Chromium browser, scrolls it for the configured duration/interval, and collects matching image/video downloads into temporary files, returning discovered media metadata.";
    }

    private CefApp cefApp;
    private CefClient client;
    private CefBrowser browser;
    private ScheduledExecutorService scheduler;
    private Set<String> processedUrls;
    private Path tempDir;
    
    public ScrollingMediaDownloadNode(Graph graph) {
        super(graph);
        this.async = true; // Mark as async since we're doing browser operations
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "scroll_duration", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "media_types", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "scroll_interval", IOState.INPUT, false));
        
        // Output attributes
        addAttribute(new Attribute(this, JSONArray.class, "media_found", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("scroll_interval").setValue(1000); // Default 1 second interval
        processedUrls = new HashSet<>();
        scheduler = Executors.newScheduledThreadPool(1);
        
        try {
            tempDir = Files.createTempDirectory("media_downloads");
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    @Override
    public void execute() {
        String url = getAttributeValueAs("url", String.class);
        Integer duration = getAttributeValueAs("scroll_duration", Integer.class);
        String mediaTypes = getAttributeValueAs("media_types", String.class).toLowerCase();
        Integer scrollInterval = getAttributeValueAs("scroll_interval", Integer.class);
        
        initializeBrowser();
        
        CompletableFuture<JSONArray> future = new CompletableFuture<>();
        JSONArray results = new JSONArray();
        
        // Configure media type patterns
        Set<Pattern> mediaPatterns = new HashSet<>();
        if (mediaTypes.contains("video")) {
            mediaPatterns.add(Pattern.compile("\\.(mp4|webm|mov)$", Pattern.CASE_INSENSITIVE));
        }
        if (mediaTypes.contains("image")) {
            mediaPatterns.add(Pattern.compile("\\.(jpg|jpeg|png|gif)$", Pattern.CASE_INSENSITIVE));
        }
        
        // Set up download handler
        client.addDownloadHandler(new CefDownloadHandlerAdapter() {
            @Override
            public boolean onBeforeDownload(CefBrowser browser, CefDownloadItem downloadItem, 
                                       String suggestedName, CefBeforeDownloadCallback callback) {
                String url = downloadItem.getURL();
                if (isMatchingMediaType(url, mediaPatterns) && !processedUrls.contains(url)) {
                    String downloadPath = tempDir.resolve(suggestedName).toString();
                    callback.Continue(downloadPath, false);
                    processedUrls.add(url);
                    
                    // Process the downloaded file
                    processDownloadedFile(downloadPath, url, results);
                }
				return false;
            }
        });

        // Load the URL
        browser.loadURL(url);
        
        // Set up scrolling schedule
        ScheduledFuture<?> scrollTask = scheduler.scheduleAtFixedRate(() -> {
            browser.executeJavaScript(
                "window.scrollBy(0, window.innerHeight);",
                browser.getURL(), 0
            );
            
            // Extract text content if requested
            if (mediaTypes.contains("text")) {
                browser.executeJavaScript(
                    "Array.from(document.querySelectorAll('p, h1, h2, h3, h4, h5, h6')).map(el => el.textContent)",
                    browser.getURL(), 0
                );
            }
        }, 0, scrollInterval, TimeUnit.MILLISECONDS);
        
        // Set up completion timer
        scheduler.schedule(() -> {
            scrollTask.cancel(false);
            future.complete(results);
            cleanup();
        }, duration, TimeUnit.SECONDS);
        
        try {
            JSONArray mediaFound = future.get(duration + 5, TimeUnit.SECONDS);
            getAttribute("media_found").setValue(mediaFound);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            getAttribute("error").setValue(e.getMessage());
        }
    }
    
    private void initializeBrowser() {
        if (cefApp == null) {
            CefSettings settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            cefApp = CefApp.getInstance(settings);
            client = cefApp.createClient();
        }
        browser = client.createBrowser("", true, false);
    }
    
    private boolean isMatchingMediaType(String url, Set<Pattern> patterns) {
        return patterns.stream().anyMatch(pattern -> pattern.matcher(url).find());
    }
    
    private void processDownloadedFile(String filePath, String url, JSONArray results) {
        File file = new File(filePath);
        JSONObject mediaItem = new JSONObject();
        mediaItem.put("url", url);
        
        try {
            String extension = getFileExtension(filePath).toLowerCase();
            
            if (isImageFile(extension)) {
                BufferedImage image = ImageIO.read(file);
                mediaItem.put("type", "image");
                mediaItem.put("data", image);
            } else if (isVideoFile(extension)) {
                Video video = Video.loadFromFile(filePath);
                mediaItem.put("type", "video");
                mediaItem.put("data", video);
            }
            
            results.put(mediaItem);
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            file.delete();
        }
    }
    
    private String getFileExtension(String filePath) {
        int lastDot = filePath.lastIndexOf('.');
        return lastDot > 0 ? filePath.substring(lastDot + 1) : "";
    }
    
    private boolean isImageFile(String extension) {
        return extension.matches("jpg|jpeg|png|gif");
    }
    
    private boolean isVideoFile(String extension) {
        return extension.matches("mp4|webm|mov|m4s");
    }
    
    private void cleanup() {
        if (browser != null) {
            browser.close(true);
        }
        if (scheduler != null) {
            scheduler.shutdown();
        }
        try {
            Files.walk(tempDir)
                .map(Path::toFile)
                .forEach(File::delete);
            Files.delete(tempDir);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
    
    @Override
    public void onGraphReset() {
        cleanup();
        super.onGraphReset();
    }
}