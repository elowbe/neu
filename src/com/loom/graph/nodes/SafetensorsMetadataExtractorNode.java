package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

public class SafetensorsMetadataExtractorNode extends Node {
    {
        nodeDescription = "Reads a safetensors file's JSON header without loading tensor data and returns model/embedding metadata plus filename and size information; optionally parses JSON encoded inside metadata strings.";
    }


    public static class SafetensorsException extends Exception {
        public SafetensorsException(String filename, String whatsWrong) {
            super(String.format("%s is not a valid .safetensors file: %s", filename, whatsWrong));
        }
    }

    private static class SafetensorsFile implements AutoCloseable {
        private RandomAccessFile file;
        private byte[] headerBuffer;
        private JSONObject header;
        private String filename;
        private long headerLength;
        private long fileSize;

        public SafetensorsFile(String filename, boolean quiet) throws Exception {
            this.filename = filename;

            // Check file size
            File f = new File(filename);
            fileSize = f.length();
            if (fileSize < 8) {
                throw new SafetensorsException(filename, "length less than 8 bytes");
            }

            // Open file and read header
            file = new RandomAccessFile(filename, "r");

            // Read header length
            byte[] lengthBytes = new byte[8];
            if (file.read(lengthBytes) != 8) {
                throw new SafetensorsException(filename, "couldn't read header length");
            }
            headerLength = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getLong();

            // Validate header size
            if (8 + headerLength > fileSize) {
                throw new SafetensorsException(filename, "header extends past end of file");
            }

            // Read header
            headerBuffer = new byte[(int) headerLength];
            if (file.read(headerBuffer) != headerLength) {
                throw new SafetensorsException(filename,
                        String.format("header size is %d, but couldn't read that many bytes", headerLength));
            }

            if (!quiet) {
                System.out.printf("%s: length=%d, header length=%d%n", filename, fileSize, headerLength);
            }

            // Check for duplicate keys
            checkDuplicateHeaderKeys();

            // Parse header
            header = new JSONObject(new String(headerBuffer, StandardCharsets.UTF_8));
        }

        private void checkDuplicateHeaderKeys() throws Exception {
            String headerStr = new String(headerBuffer, StandardCharsets.UTF_8);
            Set<String> keys = new HashSet<>();
            Set<String> duplicates = new HashSet<>();

            for (String line : headerStr.split("\n")) {
                if (line.contains(":")) {
                    String key = line.split(":")[0].trim().replace("\"", "");
                    if (!keys.add(key)) {
                        duplicates.add(key);
                    }
                }
            }

            if (!duplicates.isEmpty()) {
                throw new SafetensorsException(filename, "duplicate keys in header: " + String.join(", ", duplicates));
            }
        }

        public JSONObject getHeader() {
            return header;
        }

        @Override
        public void close() throws Exception {
            if (file != null) {
                file.close();
                file = null;
            }
        }
    }

    public SafetensorsMetadataExtractorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "inputFile", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "quiet", IOState.INPUT, true));
        addAttribute(new Attribute(this, Boolean.class, "parseNestedJson", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "metadata", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONObject.class, "fullHeader", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String inputFile = (String) getAttribute("inputFile").getValue();
        Boolean quiet = (Boolean) getAttribute("quiet").getValue();
        Boolean parseNestedJson = (Boolean) getAttribute("parseNestedJson").getValue();

        try (SafetensorsFile sf = new SafetensorsFile(inputFile, quiet)) {
            JSONObject header = sf.getHeader();
            JSONObject result = new JSONObject();

            // Store the full header
            getAttribute("fullHeader").setValue(header);

            // Handle different file types
            if (header.has("emp_params")) {
                result.put("fileType", "embedding");
                result.put("emp_params", header.get("emp_params"));
            } else {
                result.put("fileType", "model");
            }

            // Extract metadata
            if (header.has("__metadata__")) {
                JSONObject metadata = header.getJSONObject("__metadata__");
                
                // Parse nested JSON if requested
                if (parseNestedJson) {
                    parseMore(metadata);
                }
                
                result.put("metadata", metadata);
            } else {
                result.put("metadata", new JSONObject());
            }

            // Add file information
            result.put("filename", inputFile);
            result.put("fileSize", sf.fileSize);
            result.put("headerSize", sf.headerLength);

            getAttribute("error").setValue(null);
            getAttribute("metadata").setValue(result);

        } catch (Exception e) {
            getAttribute("error").setValue("Error: " + e.getMessage());
            getAttribute("metadata").setValue(null);
            getAttribute("fullHeader").setValue(null);
        }
    }

    private void parseMore(JSONObject obj) {
        for (String key : obj.keySet()) {
            Object value = obj.get(key);
            if (value instanceof String) {
                try {
                    // Try to parse string as JSON object
                    JSONObject parsed = new JSONObject((String) value);
                    obj.put(key, parsed);
                    parseMore(parsed);
                } catch (Exception e) {
                    try {
                        // Try as JSON array or other JSON types
                        Object parsedValue = new JSONObject(String.format("{\"tmp\": %s}", value)).get("tmp");
                        obj.put(key, parsedValue);
                    } catch (Exception e2) {
                        // Not valid JSON, leave as is
                    }
                }
            } else if (value instanceof JSONObject) {
                parseMore((JSONObject) value);
            }
        }
    }
}