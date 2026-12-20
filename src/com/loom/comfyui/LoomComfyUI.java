package com.loom.comfyui;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.Video;
import com.loom.comfyui.CurlUtil.Response;

/** Client for a standard local or remote ComfyUI server API. */
public final class LoomComfyUI {
    public static final String DEFAULT_COMFY_URL = "http://localhost:8188";
    public static String COMFY_URL = DEFAULT_COMFY_URL;

    private static final long POLL_INTERVAL_MILLIS = 500;
    private static final String UPLOAD_SUBFOLDER = "loom";
    private static volatile JSONObject cachedObjectInfo;

    private LoomComfyUI() {
    }

    public static final class OutputResult {
        public final ArrayList<Object> outputs = new ArrayList<>();
        public final ArrayList<BufferedImage> images = new ArrayList<>();
        public final ArrayList<Video> videos = new ArrayList<>();
        public final ArrayList<File> files = new ArrayList<>();
        public final ArrayList<File> models = new ArrayList<>();
        public JSONObject error;
    }

    /** Executes an API-format prompt and returns all downloaded outputs. */
    public static ArrayList<Object> sendRequest(JSONObject requestObj, long timeoutSeconds) {
        return sendRequestResult(requestObj, timeoutSeconds).outputs;
    }

    public static OutputResult sendRequestResult(JSONObject requestObj, long timeoutSeconds) {
        return sendRequestResult(requestObj, null, timeoutSeconds);
    }

    /**
     * Executes a prompt while preserving the editable workflow in ComfyUI's
     * native {@code extra_data.extra_pnginfo.workflow} metadata field.
     */
    public static OutputResult sendRequestResult(JSONObject requestObj, JSONObject workflowMetadata,
            long timeoutSeconds) {
        if (requestObj == null) {
            return errorResult("invalid_prompt", "ComfyUI prompt cannot be null", null);
        }

        try {
            JSONObject prompt = new JSONObject(requestObj.toString());
            try {
                processBase64Media(prompt);
            } catch (Exception e) {
                return errorResult("media_upload_failed", "Failed to upload input media to ComfyUI",
                        String.valueOf(e.getMessage()));
            }

            String clientId = UUID.randomUUID().toString();
            JSONObject promptRequest = new JSONObject()
                    .put("prompt", prompt)
                    .put("client_id", clientId);
            if (workflowMetadata != null) {
                promptRequest.put("extra_data", new JSONObject()
                        .put("extra_pnginfo", new JSONObject()
                                .put("workflow", new JSONObject(workflowMetadata.toString()))));
            }

            Response response = CurlUtil.post(baseUrl() + "/prompt", null, promptRequest);
            if (response.getStatusCode() < 200 || response.getStatusCode() >= 300 || !response.isJsonObject()) {
                return promptError(response, "ComfyUI rejected the prompt");
            }

            JSONObject responseObj = response.getJsonObject();
            if (responseObj.has("error")) {
                return promptError(response, "ComfyUI rejected the prompt");
            }
            String promptId = responseObj.optString("prompt_id", "");
            if (promptId.isBlank()) {
                return errorResult("missing_prompt_id", "ComfyUI did not return a prompt_id", response.getRawBody());
            }

            JSONObject historyEntry = waitForHistory(promptId, timeoutSeconds);
            if (historyEntry == null) {
                return errorResult("prompt_timeout", "ComfyUI prompt timed out",
                        "No history result was available after " + timeoutSeconds + " seconds");
            }

            JSONObject executionError = getExecutionError(historyEntry);
            if (executionError != null) {
                return errorResult(executionError);
            }

            JSONObject outputs = historyEntry.optJSONObject("outputs");
            return convertJsonToOutputResult(new JSONObject().put("outputs",
                    outputs == null ? new JSONObject() : outputs));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return errorResult("prompt_interrupted", "Interrupted while waiting for ComfyUI", null);
        } catch (java.net.ConnectException e) {
            return errorResult("connection_failed", "Failed to connect to ComfyUI at " + baseUrl(),
                    String.valueOf(e.getMessage()));
        } catch (Exception e) {
            return errorResult("comfyui_request_failed", "ComfyUI request failed", String.valueOf(e.getMessage()));
        }
    }

    private static JSONObject waitForHistory(String promptId, long timeoutSeconds) throws Exception {
        long timeoutNanos = timeoutSeconds >= Long.MAX_VALUE / 1_000_000_000L
                ? Long.MAX_VALUE
                : TimeUnit.SECONDS.toNanos(Math.max(0, timeoutSeconds));
        long start = System.nanoTime();

        while (timeoutNanos == Long.MAX_VALUE || System.nanoTime() - start < timeoutNanos) {
            Response response = CurlUtil.get(baseUrl() + "/history/" + encodePathSegment(promptId), null);
            if (response.getStatusCode() >= 400 || !response.isJsonObject()) {
                throw new IOException("ComfyUI /history failed (HTTP " + response.getStatusCode() + "): "
                        + response.getRawBody());
            }
            JSONObject historyEntry = response.getJsonObject().optJSONObject(promptId);
            if (historyEntry != null) {
                return historyEntry;
            }
            Thread.sleep(POLL_INTERVAL_MILLIS);
        }
        return null;
    }

    /** Returns the current ComfyUI node definitions used to compile UI workflows. */
    public static JSONObject getObjectInfo() throws Exception {
        JSONObject cached = cachedObjectInfo;
        if (cached != null) {
            return new JSONObject(cached.toString());
        }
        synchronized (LoomComfyUI.class) {
            if (cachedObjectInfo == null) {
                Response response = CurlUtil.get(baseUrl() + "/object_info", null);
                if (response.getStatusCode() >= 400 || !response.isJsonObject()) {
                    throw new IOException("ComfyUI /object_info failed (HTTP " + response.getStatusCode()
                            + "): " + response.getRawBody());
                }
                cachedObjectInfo = ComfyWorkflowProcessor.parseObjectInfo(response.getRawBody());
            }
            return new JSONObject(cachedObjectInfo.toString());
        }
    }

    /** Clears cached definitions after the URL or ComfyUI custom nodes change. */
    public static void clearObjectInfoCache() {
        cachedObjectInfo = null;
    }

    public static ArrayList<Object> sendRequest(JSONObject requestObj) {
        return sendRequest(requestObj, 60 * 60 * 24);
    }

    /** Converts a response containing a ComfyUI {@code outputs} object. */
    public static ArrayList<Object> convertJsonToBufferedImages(JSONObject jsonResponse) throws IOException {
        return convertJsonToOutputResult(jsonResponse).outputs;
    }

    public static OutputResult convertJsonToOutputResult(JSONObject jsonResponse) throws IOException {
        OutputResult result = new OutputResult();
        if (!jsonResponse.has("outputs")) {
            result.outputs.add(jsonResponse);
            if (jsonResponse.has("comfyui-error")) {
                result.error = jsonResponse.getJSONObject("comfyui-error");
            }
            return result;
        }

        JSONObject outputs = jsonResponse.getJSONObject("outputs");
        for (String key : outputs.keySet()) {
            JSONObject nodeOutput = outputs.optJSONObject(key);
            if (nodeOutput == null) {
                continue;
            }
            if (nodeOutput.has("comfyui-error")) {
                result.outputs.add(nodeOutput);
                result.error = nodeOutput.getJSONObject("comfyui-error");
                continue;
            }
            processOutputArray(nodeOutput, "images", result);
            processOutputArray(nodeOutput, "gifs", result);
            processOutputArray(nodeOutput, "mp4s", result);
            processOutputArray(nodeOutput, "videos", result);
            processOutputArray(nodeOutput, "audio", result);
            processOutputArray(nodeOutput, "files", result);
            for (String name : new String[] { "3d", "models", "meshes", "mesh", "glb", "gltf", "model_file", "result" }) {
                processOutputArray(nodeOutput, name, result);
            }
        }
        return result;
    }

    private static void processOutputArray(JSONObject nodeOutput, String arrayName, OutputResult result)
            throws IOException {
        Object rawOutput = nodeOutput.opt(arrayName);
        JSONArray outputArray = rawOutput instanceof JSONArray array ? array
                : rawOutput == null ? null : new JSONArray().put(rawOutput);
        if (outputArray == null) {
            return;
        }

        for (int i = 0; i < outputArray.length(); i++) {
            JSONObject fileInfo = outputArray.optJSONObject(i);
            if (fileInfo == null && outputArray.opt(i) instanceof String path && isModelFile(path)) {
                fileInfo = modelFileReference(path);
            }
            if (fileInfo == null || ("result".equals(arrayName)
                    && !isModelFile(fileInfo.optString("filename", "")))) {
                continue;
            }
            File file = decodeOutputFile(fileInfo);
            if (file == null) {
                continue;
            }

            result.files.add(file);
            if (isModelFile(file.getName())) {
                result.models.add(file);
                result.outputs.add(file);
            } else if ("images".equals(arrayName) && isNativeVideoPreview(nodeOutput, file)) {
				addVideoOutput(file, result);
			} else if ("images".equals(arrayName)) {
                BufferedImage image = ImageIO.read(file);
                if (image != null) {
                    result.images.add(image);
                    result.outputs.add(image);
                } else {
                    result.outputs.add(file);
                }
			} else if ("gifs".equals(arrayName) || "mp4s".equals(arrayName) || "videos".equals(arrayName)) {
				addVideoOutput(file, result);
            } else {
                result.outputs.add(file);
            }
        }
    }

	private static void addVideoOutput(File file, OutputResult result) {
		try {
			Video video = Video.loadFromFile(file.getAbsolutePath());
			result.videos.add(video);
			result.outputs.add(video);
		} catch (Exception e) {
			result.outputs.add(file);
		}
	}

	/** Native PreviewVideo results are serialized as animated entries in images. */
	private static boolean isNativeVideoPreview(JSONObject nodeOutput, File file) {
		Object animated = nodeOutput.opt("animated");
		boolean isAnimated = animated instanceof Boolean && ((Boolean) animated)
				|| animated instanceof JSONArray && ((JSONArray) animated).optBoolean(0, false);
		if (!isAnimated) {
			return false;
		}
		String name = file.getName();
		int dot = name.lastIndexOf('.');
		String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
		return Set.of("mp4", "mkv", "webm").contains(extension);
	}

    private static File decodeOutputFile(JSONObject fileInfo) throws IOException {
        if (fileInfo.has("fullpath")) {
            File localFile = new File(fileInfo.getString("fullpath"));
            if (localFile.isFile()) {
                return localFile;
            }
        }

        if (fileInfo.has("data")) {
            byte[] fileBytes = Base64.getDecoder().decode(fileInfo.getString("data"));
            return writeTemporaryOutput(fileInfo.optString("filename", "output"), fileBytes);
        }

        String filename = fileInfo.optString("filename", "");
        if (filename.isBlank()) {
            return null;
        }
        String subfolder = fileInfo.optString("subfolder", "");
        String type = fileInfo.optString("type", "output");
        String viewUrl = baseUrl() + "/view?filename=" + encodeQueryValue(filename)
                + "&subfolder=" + encodeQueryValue(subfolder)
                + "&type=" + encodeQueryValue(type);
        File outputFile = createNamedTemporaryOutput(filename);
        try {
            Response response = CurlUtil.downloadToFile(viewUrl, null, outputFile.toPath());
            if (response.getStatusCode() < 200 || response.getStatusCode() >= 300) {
                Files.deleteIfExists(outputFile.toPath());
                throw new IOException("ComfyUI /view failed for " + filename + " (HTTP "
                        + response.getStatusCode() + "): " + response.getRawBody());
            }
            return outputFile;
        } catch (IOException e) {
            Files.deleteIfExists(outputFile.toPath());
            throw e;
        } catch (Exception e) {
            Files.deleteIfExists(outputFile.toPath());
            throw new IOException("Failed to download ComfyUI output " + filename + ": " + e, e);
        }
    }

    private static File writeTemporaryOutput(String filename, byte[] bytes) throws IOException {
        File file = createNamedTemporaryOutput(filename);
        Files.write(file.toPath(), bytes);
        return file;
    }

    /**
     * Creates a temp file that keeps ComfyUI's own filename (e.g. the Save node's
     * filename_prefix + counter). Each output gets a unique temp directory so equal
     * names from different runs never collide.
     */
    private static File createNamedTemporaryOutput(String filename) throws IOException {
        File dir = Files.createTempDirectory("comfyui_output_").toFile();
        dir.deleteOnExit(); // registered first so it is deleted after the file
        File file = new File(dir, safeOutputName(filename));
        file.deleteOnExit();
        return file;
    }

    private static String safeOutputName(String filename) {
        String name = filename == null ? "" : filename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\x00-\\x1F:*?\"<>|]", "_").trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            name = "output" + extensionSuffix(filename);
        }
        return name;
    }

    private static String extensionSuffix(String filename) {
        int dotIndex = filename == null ? -1 : filename.lastIndexOf('.');
        if (dotIndex >= 0 && dotIndex < filename.length() - 1) {
            String suffix = filename.substring(dotIndex);
            if (suffix.length() <= 16 && suffix.matches("\\.[A-Za-z0-9]+")) {
                return suffix;
            }
        }
        return ".bin";
    }

    /** Geometry assets, deliberately excluding neural-network checkpoints. */
    public static boolean isModelFile(String name) {
        return name != null && name.toLowerCase(java.util.Locale.ROOT)
                .matches(".*\\.(glb|gltf|obj|stl|fbx|ply|usdz|usd|usda|usdc|3mf|dae|splat|spz|ksplat)( \\[(input|output|temp)\\])?$");
    }

    public static boolean isModelLoaderInput(String classType, String inputName) {
        String type = classType == null ? "" : classType.toLowerCase(java.util.Locale.ROOT);
        String name = inputName == null ? "" : inputName.toLowerCase(java.util.Locale.ROOT);
        return (type.contains("load3d") || type.contains("load_3d") || type.contains("loadmesh") || type.contains("load_mesh")
                || type.contains("loadmodel3d") || type.contains("load_model_3d"))
                && java.util.Set.of("model_file", "model_path", "mesh", "mesh_path", "file", "path", "model").contains(name);
    }

    private static JSONObject modelFileReference(String path) {
        String type = "output";
        for (String folder : new String[] { "input", "output", "temp" }) {
            String suffix = " [" + folder + "]";
            if (path.endsWith(suffix)) {
                type = folder;
                path = path.substring(0, path.length() - suffix.length());
                break;
            }
        }
        path = path.replace('\\', '/');
        for (String folder : new String[] { "input", "output", "temp" }) {
            if (path.startsWith(folder + "/")) {
                type = folder;
                path = path.substring(folder.length() + 1);
                break;
            }
        }
        int slash = path.lastIndexOf('/');
        return new JSONObject().put("filename", path.substring(slash + 1))
                .put("subfolder", slash < 0 ? "" : path.substring(0, slash)).put("type", type);
    }

    /** JSON-safe payload for API prompts and Auto node file inputs. */
    public static JSONObject modelFilePayload(File file) throws IOException {
        if (!isModelFile(file.getName())) throw new IOException("Unsupported 3D model extension: " + file.getName());
        return new JSONObject().put("filename", file.getName())
                .put("data", Base64.getEncoder().encodeToString(Files.readAllBytes(file.toPath())));
    }

    private static void replaceModelInput(JSONObject inputs, String name) throws IOException {
        Object value = inputs.opt(name);
        JSONObject payload = value instanceof JSONObject json ? json : null;
        if (value instanceof String path && isModelFile(path) && new File(path).isFile()) {
            payload = modelFilePayload(new File(path));
        }
        if (payload == null || !payload.has("data")) return; // Preserve server filenames and links.
        String filename = payload.optString("filename", "");
        if (!isModelFile(filename)) throw new IOException("Model payload requires a supported filename");
        try {
            byte[] bytes = Base64.getDecoder().decode(payload.getString("data"));
            String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
            inputs.put(name, uploadToInputDirectory(bytes, contentName(bytes, extension), "application/octet-stream"));
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid base64 model input: " + name, e);
        }
    }

    private static void processBase64Media(JSONObject obj) throws IOException {
        for (String key : obj.keySet()) {
            Object value = obj.get(key);
            if (value instanceof JSONObject jsonValue) {
                String classType = jsonValue.optString("class_type", "");
                JSONObject inputs = jsonValue.optJSONObject("inputs");
                if (inputs != null) {
                    for (String name : inputs.keySet()) {
                        if (isModelLoaderInput(classType, name)) replaceModelInput(inputs, name);
                    }
                }
                if (inputs != null && "loadimage".equalsIgnoreCase(classType)) {
                    replaceBase64Input(inputs, "image", true);
                } else if (inputs != null && classType.toLowerCase().contains("loadvideo")) {
                    replaceBase64Input(inputs, "video", false);
                    replaceBase64Input(inputs, "file", false);
                } else {
                    processBase64Media(jsonValue);
                }
            } else if (value instanceof JSONArray array) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject child = array.optJSONObject(i);
                    if (child != null) {
                        processBase64Media(child);
                    }
                }
            }
        }
    }

    private static void replaceBase64Input(JSONObject inputs, String inputName, boolean image) throws IOException {
        Object value = inputs.opt(inputName);
        if (!(value instanceof String input)) {
            return;
        }
        String payload = stripDataUrlPrefix(input).replaceAll("\\s", "");
        if (!looksLikeBase64Payload(payload)) {
            return;
        }

        byte[] bytes;
        String extension;
        String contentType;
        try {
            if (image) {
                BufferedImage decoded = decodeBase64ToImage(payload);
                if (decoded == null) {
                    throw new IOException("Input '" + inputName + "' is not a decodable image");
                }
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                if (!ImageIO.write(decoded, "png", png)) {
                    throw new IOException("No PNG writer is available");
                }
                bytes = png.toByteArray();
                extension = "png";
                contentType = "image/png";
            } else {
                bytes = Base64.getDecoder().decode(payload);
                extension = "mp4";
                contentType = "video/mp4";
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("Input '" + inputName + "' is not valid base64", e);
        }

        inputs.put(inputName, uploadToInputDirectory(bytes, contentName(bytes, extension), contentType));
    }

    private static boolean looksLikeBase64Payload(String value) {
        return value.length() >= 256 && value.matches("[A-Za-z0-9+/=]+");
    }

    private static String stripDataUrlPrefix(String value) {
        if (value.startsWith("data:")) {
            int comma = value.indexOf(',');
            if (comma > 0 && value.substring(0, comma).contains(";base64")) {
                return value.substring(comma + 1);
            }
        }
        return value;
    }

    private static String contentName(byte[] bytes, String extension) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return "loom_" + hex + "." + extension;
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    private static String uploadToInputDirectory(byte[] bytes, String fileName, String contentType)
            throws IOException {
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("type", "input");
            fields.put("subfolder", UPLOAD_SUBFOLDER);
            fields.put("overwrite", "true");
            Response response = CurlUtil.postMultipart(baseUrl() + "/upload/image", null, fields,
                    "image", fileName, contentType, bytes);
            if (response.getStatusCode() < 200 || response.getStatusCode() >= 300 || !response.isJsonObject()) {
                throw new IOException("ComfyUI rejected upload of " + fileName + " (HTTP "
                        + response.getStatusCode() + "): " + response.getRawBody());
            }
            JSONObject uploaded = response.getJsonObject();
            String name = uploaded.getString("name");
            String subfolder = uploaded.optString("subfolder", "");
            String type = uploaded.optString("type", "input");
            String reference = subfolder.isEmpty() ? name : subfolder + "/" + name;
            return "input".equals(type) ? reference : reference + " [" + type + "]";
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Upload of " + fileName + " to ComfyUI failed: " + e, e);
        }
    }

    private static BufferedImage decodeBase64ToImage(String base64Data) throws IOException {
        byte[] imageBytes = Base64.getDecoder().decode(base64Data);
        try (ByteArrayInputStream input = new ByteArrayInputStream(imageBytes)) {
            return ImageIO.read(input);
        }
    }

    private static JSONObject getExecutionError(JSONObject historyEntry) {
        JSONObject status = historyEntry == null ? null : historyEntry.optJSONObject("status");
        if (status == null) {
            return null;
        }
        JSONArray messages = status.optJSONArray("messages");
        for (int i = messages == null ? -1 : messages.length() - 1; i >= 0; i--) {
            JSONArray message = messages.optJSONArray(i);
            if (message == null || !"execution_error".equals(message.optString(0))) {
                continue;
            }
            JSONObject data = message.optJSONObject(1);
            if (data == null) {
                continue;
            }
            JSONObject error = new JSONObject()
                    .put("error_type", data.optString("exception_type", "execution_error"))
                    .put("message", data.optString("exception_message", "ComfyUI execution failed"));
            String nodeId = data.optString("node_id", "");
            String nodeType = data.optString("node_type", "");
            if (!nodeId.isBlank() || !nodeType.isBlank()) {
                error.put("details", "Node " + nodeId + (nodeType.isBlank() ? "" : " (" + nodeType + ")"));
            }
            return error;
        }
        return "error".equalsIgnoreCase(status.optString("status_str"))
                ? new JSONObject().put("error_type", "execution_error")
                        .put("message", "ComfyUI execution failed")
                : null;
    }

    private static OutputResult promptError(Response response, String fallbackMessage) {
        JSONObject body = response.getJsonObject();
        JSONObject upstream = body == null ? null : body.optJSONObject("error");
        JSONObject error = new JSONObject()
                .put("error_type", upstream == null ? "prompt_request_failed"
                        : upstream.optString("type", "prompt_request_failed"))
                .put("message", upstream == null ? fallbackMessage : upstream.optString("message", fallbackMessage));
        if (upstream != null && upstream.has("details") && !upstream.isNull("details")) {
            error.put("details", String.valueOf(upstream.get("details")));
        } else if (body == null || !body.has("error")) {
            error.put("details", "HTTP " + response.getStatusCode() + ": " + response.getRawBody());
        }
        if (body != null && body.has("node_errors")) {
            error.put("node_errors", body.get("node_errors"));
        }
        return errorResult(error);
    }

    private static OutputResult errorResult(String errorType, String message, String details) {
        JSONObject error = new JSONObject().put("error_type", errorType).put("message", message);
        if (details != null && !details.isBlank()) {
            error.put("details", details);
        }
        return errorResult(error);
    }

    private static OutputResult errorResult(JSONObject error) {
        OutputResult result = new OutputResult();
        JSONObject wrapped = new JSONObject().put("comfyui-error", error);
        result.outputs.add(wrapped);
        result.error = error;
        return result;
    }

    private static String baseUrl() {
        String value = COMFY_URL == null || COMFY_URL.isBlank() ? DEFAULT_COMFY_URL : COMFY_URL.trim();
        while (value.endsWith("/") && value.length() > "http://x".length()) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static String encodeQueryValue(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String encodePathSegment(String value) {
        return encodeQueryValue(value).replace("+", "%20");
    }
}
