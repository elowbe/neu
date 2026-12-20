package com.loom.comfyui;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;

import org.json.JSONArray;
import org.json.JSONObject;

/** Small HTTP helper used by the local ComfyUI server client. */
public final class CurlUtil {

    private CurlUtil() {
    }

    public static final class Response {
        private final int statusCode;
        private final byte[] bodyBytes;
        private String rawBody;
        private final JSONObject jsonObject;
        private final JSONArray jsonArray;

        public Response(int statusCode, String rawBody) {
            this(statusCode, rawBody == null ? new byte[0] : rawBody.getBytes(StandardCharsets.UTF_8));
            this.rawBody = rawBody == null ? "" : rawBody;
        }

        public Response(int statusCode, byte[] bodyBytes) {
            this.statusCode = statusCode;
            this.bodyBytes = bodyBytes == null ? new byte[0] : bodyBytes;

            JSONObject parsedObject = null;
            JSONArray parsedArray = null;
            int first = firstNonWhitespace(this.bodyBytes);
            if (first == '{' || first == '[') {
                String text = getRawBody();
                try {
                    if (first == '{') {
                        parsedObject = new JSONObject(text);
                    } else {
                        parsedArray = new JSONArray(text);
                    }
                } catch (Exception ignored) {
                    // A malformed or truncated response should remain inspectable as raw text.
                }
            }
            this.jsonObject = parsedObject;
            this.jsonArray = parsedArray;
        }

        public int getStatusCode() {
            return statusCode;
        }

        public String getRawBody() {
            if (rawBody == null) {
                rawBody = new String(bodyBytes, StandardCharsets.UTF_8);
            }
            return rawBody;
        }

        /** Returns the response bytes without attempting a text conversion. */
        public byte[] getBodyBytes() {
            return bodyBytes;
        }

        public JSONObject getJsonObject() {
            return jsonObject;
        }

        public JSONArray getJsonArray() {
            return jsonArray;
        }

        public boolean isJsonObject() {
            return jsonObject != null;
        }

        public boolean isJsonArray() {
            return jsonArray != null;
        }

        private static int firstNonWhitespace(byte[] bytes) {
            for (byte value : bytes) {
                int unsigned = value & 0xff;
                if (!Character.isWhitespace(unsigned)) {
                    return unsigned;
                }
            }
            return -1;
        }
    }

    public static Response get(String url, Map<String, String> headers) throws Exception {
        return sendRequest(url, "GET", headers, null);
    }

    public static Response post(String url, Map<String, String> headers, JSONObject body) throws Exception {
        return sendRequest(url, "POST", headers, body == null ? null : body.toString());
    }

    public static Response put(String url, Map<String, String> headers, JSONObject body) throws Exception {
        return sendRequest(url, "PUT", headers, body == null ? null : body.toString());
    }

    public static Response delete(String url, Map<String, String> headers) throws Exception {
        return sendRequest(url, "DELETE", headers, null);
    }

    /** Streams a potentially large response directly to disk. */
    public static Response downloadToFile(String url, Map<String, String> headers, Path destination)
            throws Exception {
        HttpURLConnection connection = open(url, "GET", headers);
        connection.setReadTimeout(300_000);
        try {
            int responseCode = connection.getResponseCode();
            InputStream stream = responseCode >= 400 ? connection.getErrorStream() : connection.getInputStream();
            if (responseCode >= 200 && responseCode < 300) {
                if (stream == null) {
                    Files.write(destination, new byte[0]);
                } else {
                    try (InputStream input = stream) {
                        Files.copy(input, destination, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                return new Response(responseCode, new byte[0]);
            }
            byte[] errorBytes = stream == null ? new byte[0] : stream.readAllBytes();
            if (stream != null) {
                stream.close();
            }
            return new Response(responseCode, errorBytes);
        } finally {
            connection.disconnect();
        }
    }

    /** Posts one file and optional text fields as multipart/form-data. */
    public static Response postMultipart(String url, Map<String, String> headers, Map<String, String> fields,
            String fileField, String fileName, String fileContentType, byte[] fileBytes) throws Exception {
        String boundary = "----LoomComfyUI" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream();

        if (fields != null) {
            for (Map.Entry<String, String> field : fields.entrySet()) {
                body.write(("--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"" + partToken(field.getKey()) + "\"\r\n\r\n"
                        + field.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
        }

        body.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + partToken(fileField) + "\"; filename=\""
                + partToken(fileName) + "\"\r\n"
                + "Content-Type: " + fileContentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(fileBytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpURLConnection connection = open(url, "POST", headers);
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(body.size());
        try (OutputStream output = connection.getOutputStream()) {
            body.writeTo(output);
        }
        return readResponse(connection);
    }

    private static Response sendRequest(String url, String method, Map<String, String> headers, String body)
            throws Exception {
        HttpURLConnection connection = open(url, method, headers);
        if (("POST".equals(method) || "PUT".equals(method)) && body != null) {
            if (connection.getRequestProperty("Content-Type") == null) {
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            }
            byte[] input = body.getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(input.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(input);
            }
        }
        return readResponse(connection);
    }

    private static HttpURLConnection open(String url, String method, Map<String, String> headers) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(60_000);
        connection.setRequestProperty("User-Agent", "Loom-Runtime/ComfyUI");
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                connection.setRequestProperty(entry.getKey(), entry.getValue());
            }
        }
        return connection;
    }

    private static Response readResponse(HttpURLConnection connection) throws Exception {
        try {
            int responseCode = connection.getResponseCode();
            InputStream stream = responseCode >= 400 ? connection.getErrorStream() : connection.getInputStream();
            byte[] bytes = stream == null ? new byte[0] : stream.readAllBytes();
            if (stream != null) {
                stream.close();
            }
            return new Response(responseCode, bytes);
        } finally {
            connection.disconnect();
        }
    }

    private static String partToken(String value) {
        return value == null ? "" : value.replace("\r", "_").replace("\n", "_").replace("\"", "_");
    }
}
