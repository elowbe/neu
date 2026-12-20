package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.Video;
import com.loom.Constants;
import com.loom.comfyui.ComfyWorkflowProcessor;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * An independent ComfyUI workflow node that directly communicates with a ComfyUI instance.
 * Supports API prompts plus normal editable v0.4/v1 workflow JSON, including
 * nested subgraphs, promoted widgets, native mute/bypass modes, WebSocket
 * progress monitoring, and all output file types (images, videos, audio, etc.).
 * 
 * This node talks directly to the configured ComfyUI server.
 */
public class ComfyuiWorkflowNode extends Node {
    {
        nodeDescription = "Loads a ComfyUI workflow from JSON or a file, applies input overrides and edit/bypass/disable settings, submits it to the chosen ComfyUI server, and returns images, videos, files, prepared prompt, raw results, and progress.";
    }


    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    // Progress tracking
    private volatile double progress = 0.0;
    private volatile String status = "idle";
    private volatile String currentNode = "";
    private volatile int currentStep = 0;
    private volatile int totalSteps = 0;
    private JSONObject sourceWorkflowMetadata;

    public ComfyuiWorkflowNode(Graph graph) {
        super(graph);
        category = Constants.CATAGORY_COMFYUI;

        // Input attributes
        addAttribute(new Attribute(this, String.class, "workflow", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "comfyUrl", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "installPath", IOState.INPUT, false));
        addAttribute(new Attribute(this, Long.class, "timeoutSeconds", IOState.INPUT, false));
        
        // Dynamic workflow input overrides - allows connecting values to replace workflow inputs
        addAttribute(new Attribute(this, String.class, "inputOverrides", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "edits", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "bypassNodes", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "disableNodes", IOState.INPUT, false));

        // Output attributes
        addAttribute(new Attribute(this, ArrayList.class, "outputs", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, ArrayList.class, "images", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, BufferedImage.class, "image0", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, ArrayList.class, "videos", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Video.class, "video0", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, ArrayList.class, "files", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, File.class, "file0", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "rawOutputJson", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "preparedPrompt", IOState.OUTPUT, false));
        
        // Progress outputs
        addAttribute(new Attribute(this, Double.class, "progress", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "promptId", IOState.OUTPUT, false));

        // Set defaults
        setAttribute("comfyUrl", "http://localhost:8188");
        setAttribute("timeoutSeconds", 3600L); // 1 hour default timeout
    }

    @Override
    public void execute() {
        String workflowInput = getAttributeValueAs("workflow", String.class);
        String comfyUrl = getAttributeValueAs("comfyUrl", String.class);
        String installPath = getAttributeValueAs("installPath", String.class);
        Long timeoutSeconds = getAttributeValueAs("timeoutSeconds", Long.class);
        String inputOverrides = getAttributeValueAs("inputOverrides", String.class);
        Object edits = getAttribute("edits").getValue();
        Object bypassNodes = getAttribute("bypassNodes").getValue();
        Object disableNodes = getAttribute("disableNodes").getValue();

        if (workflowInput == null || workflowInput.trim().isEmpty()) {
            setAttribute("error", "Workflow is required");
            return;
        }

        if (comfyUrl == null || comfyUrl.trim().isEmpty()) {
            comfyUrl = "http://localhost:8188";
        }

        // Normalize URL - remove trailing slash
        comfyUrl = comfyUrl.replaceAll("/+$", "");

        if (timeoutSeconds == null || timeoutSeconds <= 0) {
            timeoutSeconds = 3600L;
        }

        try {
            // Parse and prepare the workflow
            JSONObject workflow = parseWorkflow(workflowInput, comfyUrl,
                    ComfyWorkflowProcessor.mergeNodeModeEdits(edits, bypassNodes, disableNodes));
            
            // Apply input overrides if provided
            if (inputOverrides != null && !inputOverrides.trim().isEmpty()) {
                workflow = applyInputOverrides(workflow, inputOverrides);
            }

            // Update install path references if provided
            if (installPath != null && !installPath.trim().isEmpty()) {
                workflow = updateInstallPaths(workflow, installPath);
            }

            setAttribute("preparedPrompt", new JSONObject(workflow.toString()));

            // Execute the workflow
            executeWorkflow(comfyUrl, workflow, timeoutSeconds);

        } catch (Exception e) {
            setAttribute("error", "Execution failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * Parses the workflow input, handling both API and non-API formats.
     */
    private JSONObject parseWorkflow(String workflowInput, String comfyUrl, Object edits) throws Exception {
        JSONObject parsed;
        
        // Check if it's a file path
        if (workflowInput.trim().endsWith(".json") && new File(workflowInput.trim()).exists()) {
            String content = new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get(workflowInput.trim())), StandardCharsets.UTF_8);
            parsed = new JSONObject(content);
        } else {
            // Assume it's JSON content
            parsed = new JSONObject(workflowInput);
        }
        sourceWorkflowMetadata = new JSONObject(parsed.toString());

        JSONObject objectInfo = null;
        if (ComfyWorkflowProcessor.isUiWorkflow(parsed) || (edits != null && !"{}".equals(edits.toString()))) {
            HttpRequest infoRequest = HttpRequest.newBuilder()
                    .uri(URI.create(comfyUrl + "/object_info"))
                    .GET()
                    .build();
            HttpResponse<String> infoResponse = HTTP_CLIENT.send(infoRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (infoResponse.statusCode() >= 400) {
                throw new IOException("ComfyUI /object_info failed (HTTP " + infoResponse.statusCode() + "): "
                        + infoResponse.body());
            }
            objectInfo = ComfyWorkflowProcessor.parseObjectInfo(infoResponse.body());
        }
        return ComfyWorkflowProcessor.prepare(parsed, objectInfo, edits);
    }

    /**
     * Applies input overrides to the workflow.
     * Format: "nodeId.inputName=value;nodeId.inputName=value"
     */
    private JSONObject applyInputOverrides(JSONObject workflow, String overrides) {
        String[] parts = overrides.split(";");
        for (String part : parts) {
            String[] kv = part.split("=", 2);
            if (kv.length == 2) {
                String[] path = kv[0].split("\\.", 2);
                if (path.length == 2) {
                    String nodeId = path[0].trim();
                    String inputName = path[1].trim();
                    String value = kv[1].trim();

                    if (workflow.has(nodeId)) {
                        JSONObject node = workflow.getJSONObject(nodeId);
                        if (node.has("inputs")) {
                            JSONObject inputs = node.getJSONObject("inputs");
                            // Try to preserve type
                            try {
                                inputs.put(inputName, Integer.parseInt(value));
                            } catch (NumberFormatException e1) {
                                try {
                                    inputs.put(inputName, Double.parseDouble(value));
                                } catch (NumberFormatException e2) {
                                    if (value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false")) {
                                        inputs.put(inputName, Boolean.parseBoolean(value));
                                    } else {
                                        inputs.put(inputName, value);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return workflow;
    }

    /**
     * Updates file paths in the workflow to use the local install path.
     */
    private JSONObject updateInstallPaths(JSONObject workflow, String installPath) {
        // Normalize install path
        installPath = installPath.replace("\\", "/");
        if (!installPath.endsWith("/")) {
            installPath += "/";
        }

        // Iterate through all nodes and update paths
        for (String nodeId : workflow.keySet()) {
            JSONObject node = workflow.getJSONObject(nodeId);
            if (node.has("inputs")) {
                JSONObject inputs = node.getJSONObject("inputs");
                for (String inputName : inputs.keySet()) {
                    Object value = inputs.get(inputName);
                    if (value instanceof String) {
                        String strValue = (String) value;
                        // Update relative paths to absolute paths
                        if (strValue.startsWith("./") || strValue.startsWith("../")) {
                            inputs.put(inputName, installPath + strValue);
                        }
                    }
                }
            }
        }
        return workflow;
    }

    /**
     * Executes the workflow on the ComfyUI server and monitors progress via WebSocket.
     */
    private void executeWorkflow(String comfyUrl, JSONObject workflow, long timeoutSeconds) throws Exception {
        String clientId = UUID.randomUUID().toString();
        
        // Reset progress
        progress = 0.0;
        status = "queuing";
        setAttribute("progress", progress);
        setAttribute("status", status);

        // Prepare the prompt request
        JSONObject promptRequest = new JSONObject();
        promptRequest.put("prompt", workflow);
        promptRequest.put("client_id", clientId);
        if (sourceWorkflowMetadata != null) {
            promptRequest.put("extra_data", new JSONObject().put("extra_pnginfo",
                    new JSONObject().put("workflow", sourceWorkflowMetadata)));
        }

        // Submit the prompt
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(comfyUrl + "/prompt"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(promptRequest.toString(), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        
        if (response.statusCode() != 200) {
            setAttribute("error", "Failed to submit prompt: " + response.body());
            return;
        }

        JSONObject responseJson = new JSONObject(response.body());
        
        if (responseJson.has("error")) {
            setAttribute("error", buildErrorString(responseJson));
            return;
        }

        String promptId = responseJson.getString("prompt_id");
        setAttribute("promptId", promptId);
        status = "submitted";
        setAttribute("status", status);

        // Connect via WebSocket for progress monitoring
        CountDownLatch completionLatch = new CountDownLatch(1);
        AtomicBoolean hasError = new AtomicBoolean(false);
        AtomicReference<String> errorMessage = new AtomicReference<>("");
        AtomicBoolean executionComplete = new AtomicBoolean(false);

        String wsUrl = comfyUrl.replaceFirst("^http", "ws") + "/ws?clientId=" + clientId;
        
        CompletableFuture<WebSocket> wsFuture = HTTP_CLIENT.newWebSocketBuilder()
                .buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
                    private StringBuilder messageBuffer = new StringBuilder();

                    @Override
                    public void onOpen(WebSocket webSocket) {
                        status = "connected";
                        setAttribute("status", status);
                        webSocket.request(1);
                    }

                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        messageBuffer.append(data);
                        
                        if (last) {
                            String message = messageBuffer.toString();
                            messageBuffer.setLength(0);
                            
                            try {
                                handleWebSocketMessage(message, promptId, executionComplete, hasError, errorMessage, completionLatch);
                            } catch (Exception e) {
                                e.printStackTrace();
                            }
                        }
                        
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onBinary(WebSocket webSocket, java.nio.ByteBuffer data, boolean last) {
                        // ComfyUI may send binary preview images - we can ignore these for now
                        webSocket.request(1);
                        return null;
                    }

                    @Override
                    public void onError(WebSocket webSocket, Throwable error) {
                        hasError.set(true);
                        errorMessage.set("WebSocket error: " + error.getMessage());
                        completionLatch.countDown();
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                        if (!executionComplete.get()) {
                            // Unexpected close
                            completionLatch.countDown();
                        }
                        return null;
                    }
                });

        WebSocket webSocket = null;
        try {
            webSocket = wsFuture.get(30, TimeUnit.SECONDS);
            
            // Wait for completion or timeout
            boolean completed = completionLatch.await(timeoutSeconds, TimeUnit.SECONDS);
            
            if (!completed) {
                setAttribute("error", "Execution timed out after " + timeoutSeconds + " seconds");
                return;
            }

            if (hasError.get()) {
                setAttribute("error", errorMessage.get());
                return;
            }

            // Fetch the results from history
            fetchAndProcessResults(comfyUrl, promptId);

        } finally {
            if (webSocket != null) {
                webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done");
            }
        }
    }

    /**
     * Handles WebSocket messages from ComfyUI.
     */
    private void handleWebSocketMessage(String message, String promptId, AtomicBoolean executionComplete,
            AtomicBoolean hasError, AtomicReference<String> errorMessage, CountDownLatch completionLatch) {
        
        try {
            JSONObject msg = new JSONObject(message);
            String type = msg.optString("type", "");
            JSONObject data = msg.optJSONObject("data");

            switch (type) {
                case "status":
                    if (data != null && data.has("status")) {
                        JSONObject statusObj = data.getJSONObject("status");
                        if (statusObj.has("exec_info")) {
                            int queueRemaining = statusObj.getJSONObject("exec_info").optInt("queue_remaining", 0);
                            status = queueRemaining > 0 ? "queued (" + queueRemaining + " remaining)" : "processing";
                            setAttribute("status", status);
                        }
                    }
                    break;

                case "execution_start":
                    if (data != null) {
                        String msgPromptId = data.optString("prompt_id", "");
                        if (msgPromptId.equals(promptId)) {
                            status = "executing";
                            setAttribute("status", status);
                        }
                    }
                    break;

                case "execution_cached":
                    // Some nodes were cached
                    break;

                case "executing":
                    if (data != null) {
                        String msgPromptId = data.optString("prompt_id", "");
                        if (msgPromptId.equals(promptId)) {
                            String node = data.optString("node", null);
                            if (node == null) {
                                // Execution complete
                                executionComplete.set(true);
                                status = "complete";
                                progress = 1.0;
                                setAttribute("status", status);
                                setAttribute("progress", progress);
                                completionLatch.countDown();
                            } else {
                                currentNode = node;
                                status = "executing node: " + node;
                                setAttribute("status", status);
                            }
                        }
                    }
                    break;

                case "progress":
                    if (data != null) {
                        currentStep = data.optInt("value", 0);
                        totalSteps = data.optInt("max", 100);
                        progress = totalSteps > 0 ? (double) currentStep / totalSteps : 0.0;
                        setAttribute("progress", progress);
                        status = "step " + currentStep + "/" + totalSteps;
                        setAttribute("status", status);
                    }
                    break;

                case "executed":
                    if (data != null) {
                        String msgPromptId = data.optString("prompt_id", "");
                        if (msgPromptId.equals(promptId)) {
                            // Node execution complete, but workflow might not be done
                        }
                    }
                    break;

                case "execution_error":
                    if (data != null) {
                        hasError.set(true);
                        errorMessage.set(buildExecutionErrorString(data));
                        completionLatch.countDown();
                    }
                    break;

                case "execution_interrupted":
                    hasError.set(true);
                    errorMessage.set("Execution was interrupted");
                    completionLatch.countDown();
                    break;
            }
        } catch (Exception e) {
            // Ignore malformed messages
        }
    }

    /**
     * Fetches results from ComfyUI history and processes outputs.
     */
    private void fetchAndProcessResults(String comfyUrl, String promptId) throws Exception {
        // Poll history until we get results
        JSONObject outputs = null;
        int maxRetries = 30;
        int retries = 0;
        
        while (retries < maxRetries) {
            HttpRequest historyRequest = HttpRequest.newBuilder()
                    .uri(URI.create(comfyUrl + "/history/" + promptId))
                    .GET()
                    .build();

            HttpResponse<String> historyResponse = HTTP_CLIENT.send(historyRequest, HttpResponse.BodyHandlers.ofString());
            
            if (historyResponse.statusCode() == 200) {
                JSONObject history = new JSONObject(historyResponse.body());
                if (history.has(promptId)) {
                    JSONObject promptHistory = history.getJSONObject(promptId);
                    if (promptHistory.has("outputs")) {
                        outputs = promptHistory.getJSONObject("outputs");
                        break;
                    }
                }
            }
            
            Thread.sleep(500);
            retries++;
        }

        if (outputs == null) {
            setAttribute("error", "Failed to retrieve outputs from history");
            return;
        }

        setAttribute("rawOutputJson", outputs.toString(2));
        processOutputs(comfyUrl, outputs);
    }

    /**
     * Processes all outputs from the ComfyUI response.
     */
    private void processOutputs(String comfyUrl, JSONObject outputs) {
        ArrayList<Object> allOutputs = new ArrayList<>();
        ArrayList<BufferedImage> images = new ArrayList<>();
        ArrayList<Video> videos = new ArrayList<>();
        ArrayList<File> files = new ArrayList<>();

        for (String nodeId : outputs.keySet()) {
            JSONObject nodeOutput = outputs.getJSONObject(nodeId);

            // Process images
            if (nodeOutput.has("images")) {
                JSONArray imagesArray = nodeOutput.getJSONArray("images");
                for (int i = 0; i < imagesArray.length(); i++) {
                    JSONObject imageInfo = imagesArray.getJSONObject(i);
                    try {
                        BufferedImage image = downloadImage(comfyUrl, imageInfo);
                        if (image != null) {
                            images.add(image);
                            allOutputs.add(image);
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }

            // Process GIFs/videos from VHS nodes
            if (nodeOutput.has("gifs")) {
                JSONArray gifsArray = nodeOutput.getJSONArray("gifs");
                for (int i = 0; i < gifsArray.length(); i++) {
                    JSONObject gifInfo = gifsArray.getJSONObject(i);
                    try {
                        File videoFile = downloadFile(comfyUrl, gifInfo);
                        if (videoFile != null) {
                            files.add(videoFile);
                            allOutputs.add(videoFile);
                            try {
                                Video video = Video.loadFromFile(videoFile.getAbsolutePath());
                                videos.add(video);
                            } catch (Exception e) {
                                // Not a video file, just keep as file
                            }
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }

            // Process MP4s
            if (nodeOutput.has("mp4s")) {
                JSONArray mp4sArray = nodeOutput.getJSONArray("mp4s");
                for (int i = 0; i < mp4sArray.length(); i++) {
                    JSONObject mp4Info = mp4sArray.getJSONObject(i);
                    try {
                        File videoFile = downloadFile(comfyUrl, mp4Info);
                        if (videoFile != null) {
                            files.add(videoFile);
                            allOutputs.add(videoFile);
                            try {
                                Video video = Video.loadFromFile(videoFile.getAbsolutePath());
                                videos.add(video);
                            } catch (Exception e) {
                                // Not a video file, just keep as file
                            }
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }

            // Process audio files
            if (nodeOutput.has("audio")) {
                JSONArray audioArray = nodeOutput.getJSONArray("audio");
                for (int i = 0; i < audioArray.length(); i++) {
                    JSONObject audioInfo = audioArray.getJSONObject(i);
                    try {
                        File audioFile = downloadFile(comfyUrl, audioInfo);
                        if (audioFile != null) {
                            files.add(audioFile);
                            allOutputs.add(audioFile);
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }

            // Process generic files
            if (nodeOutput.has("files")) {
                JSONArray filesArray = nodeOutput.getJSONArray("files");
                for (int i = 0; i < filesArray.length(); i++) {
                    JSONObject fileInfo = filesArray.getJSONObject(i);
                    try {
                        File file = downloadFile(comfyUrl, fileInfo);
                        if (file != null) {
                            files.add(file);
                            allOutputs.add(file);
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }

            // Check for fullpath references (direct file paths on server)
            processFullPaths(nodeOutput, files, videos, images, allOutputs);
        }

        // Set output attributes
        setAttribute("outputs", allOutputs);
        setAttribute("images", images);
        if (!images.isEmpty()) {
            setAttribute("image0", images.get(0));
        }
        setAttribute("videos", videos);
        if (!videos.isEmpty()) {
            setAttribute("video0", videos.get(0));
        }
        setAttribute("files", files);
        if (!files.isEmpty()) {
            setAttribute("file0", files.get(0));
        }
    }

    /**
     * Processes outputs that have fullpath references.
     */
    private void processFullPaths(JSONObject nodeOutput, ArrayList<File> files, 
            ArrayList<Video> videos, ArrayList<BufferedImage> images, ArrayList<Object> allOutputs) {
        
        // Check all arrays for fullpath
        String[] arrayKeys = {"images", "gifs", "mp4s", "audio", "files"};
        for (String key : arrayKeys) {
            if (nodeOutput.has(key)) {
                JSONArray array = nodeOutput.getJSONArray(key);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.getJSONObject(i);
                    if (item.has("fullpath")) {
                        String fullPath = item.getString("fullpath");
                        File file = new File(fullPath);
                        if (file.exists() && !files.contains(file)) {
                            files.add(file);
                            allOutputs.add(file);

                            // Try to load as image
                            String ext = getFileExtension(fullPath).toLowerCase();
                            if (isImageExtension(ext)) {
                                try {
                                    BufferedImage img = ImageIO.read(file);
                                    if (img != null) {
                                        images.add(img);
                                    }
                                } catch (Exception e) {
                                    // Not an image
                                }
                            } else if (isVideoExtension(ext)) {
                                try {
                                    Video video = Video.loadFromFile(fullPath);
                                    if (video != null) {
                                        videos.add(video);
                                    }
                                } catch (Exception e) {
                                    // Not a video
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Downloads an image from ComfyUI.
     */
    private BufferedImage downloadImage(String comfyUrl, JSONObject imageInfo) throws Exception {
        // Check for base64 data first
        if (imageInfo.has("data")) {
            String base64Data = imageInfo.getString("data");
            byte[] imageBytes = Base64.getDecoder().decode(base64Data);
            return ImageIO.read(new ByteArrayInputStream(imageBytes));
        }

        // Check for fullpath
        if (imageInfo.has("fullpath")) {
            File file = new File(imageInfo.getString("fullpath"));
            if (file.exists()) {
                return ImageIO.read(file);
            }
        }

        // Download from /view endpoint
        String filename = imageInfo.optString("filename", "");
        String subfolder = imageInfo.optString("subfolder", "");
        String type = imageInfo.optString("type", "output");

        if (filename.isEmpty()) {
            return null;
        }

        String viewUrl = comfyUrl + "/view?filename=" + java.net.URLEncoder.encode(filename, "UTF-8")
                + "&subfolder=" + java.net.URLEncoder.encode(subfolder, "UTF-8")
                + "&type=" + java.net.URLEncoder.encode(type, "UTF-8");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(viewUrl))
                .GET()
                .build();

        HttpResponse<byte[]> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
        
        if (response.statusCode() == 200) {
            return ImageIO.read(new ByteArrayInputStream(response.body()));
        }

        return null;
    }

    /**
     * Downloads a file from ComfyUI.
     */
    private File downloadFile(String comfyUrl, JSONObject fileInfo) throws Exception {
        // Check for base64 data first
        if (fileInfo.has("data")) {
            String base64Data = fileInfo.getString("data");
            byte[] fileBytes = Base64.getDecoder().decode(base64Data);
            
            String filename = fileInfo.optString("filename", "output");
            String ext = getFileExtension(filename);
            if (ext.isEmpty()) {
                ext = fileInfo.optString("format", "bin");
            }
            
            File tempFile = File.createTempFile("comfyui_", "." + ext);
            tempFile.deleteOnExit();
            try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                fos.write(fileBytes);
            }
            return tempFile;
        }

        // Check for fullpath
        if (fileInfo.has("fullpath")) {
            File file = new File(fileInfo.getString("fullpath"));
            if (file.exists()) {
                return file;
            }
        }

        // Download from /view endpoint
        String filename = fileInfo.optString("filename", "");
        String subfolder = fileInfo.optString("subfolder", "");
        String type = fileInfo.optString("type", "output");

        if (filename.isEmpty()) {
            return null;
        }

        String viewUrl = comfyUrl + "/view?filename=" + java.net.URLEncoder.encode(filename, "UTF-8")
                + "&subfolder=" + java.net.URLEncoder.encode(subfolder, "UTF-8")
                + "&type=" + java.net.URLEncoder.encode(type, "UTF-8");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(viewUrl))
                .GET()
                .build();

        HttpResponse<byte[]> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
        
        if (response.statusCode() == 200) {
            String ext = getFileExtension(filename);
            File tempFile = File.createTempFile("comfyui_", "." + ext);
            tempFile.deleteOnExit();
            try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                fos.write(response.body());
            }
            return tempFile;
        }

        return null;
    }

    /**
     * Builds an error string from ComfyUI error response.
     */
    private String buildErrorString(JSONObject errorObj) {
        StringBuilder errorBuilder = new StringBuilder();

        if (errorObj.has("error")) {
            Object error = errorObj.get("error");
            if (error instanceof String) {
                errorBuilder.append(error);
            } else if (error instanceof JSONObject) {
                JSONObject errObj = (JSONObject) error;
                if (errObj.has("message")) {
                    errorBuilder.append(errObj.getString("message"));
                }
            }
        }

        if (errorObj.has("node_errors")) {
            JSONObject nodeErrors = errorObj.getJSONObject("node_errors");
            for (String nodeId : nodeErrors.keySet()) {
                JSONObject nodeError = nodeErrors.getJSONObject(nodeId);
                errorBuilder.append("\nNode ").append(nodeId).append(": ");
                if (nodeError.has("errors")) {
                    JSONArray errors = nodeError.getJSONArray("errors");
                    for (int i = 0; i < errors.length(); i++) {
                        JSONObject err = errors.getJSONObject(i);
                        errorBuilder.append(err.optString("message", "Unknown error"));
                    }
                }
            }
        }

        return errorBuilder.length() > 0 ? errorBuilder.toString() : "Unknown error";
    }

    /**
     * Builds an error string from execution error data.
     */
    private String buildExecutionErrorString(JSONObject data) {
        StringBuilder sb = new StringBuilder("Execution error");
        
        if (data.has("node_id")) {
            sb.append(" in node ").append(data.get("node_id"));
        }
        if (data.has("node_type")) {
            sb.append(" (").append(data.getString("node_type")).append(")");
        }
        if (data.has("exception_message")) {
            sb.append(": ").append(data.getString("exception_message"));
        }
        if (data.has("exception_type")) {
            sb.append(" [").append(data.getString("exception_type")).append("]");
        }
        
        return sb.toString();
    }

    private String getFileExtension(String filename) {
        int lastDot = filename.lastIndexOf('.');
        if (lastDot > 0 && lastDot < filename.length() - 1) {
            return filename.substring(lastDot + 1);
        }
        return "";
    }

    private boolean isImageExtension(String ext) {
        return ext.equals("png") || ext.equals("jpg") || ext.equals("jpeg") 
                || ext.equals("gif") || ext.equals("bmp") || ext.equals("webp");
    }

    private boolean isVideoExtension(String ext) {
        return ext.equals("mp4") || ext.equals("webm") || ext.equals("avi") 
                || ext.equals("mov") || ext.equals("mkv") || ext.equals("gif");
    }
}
