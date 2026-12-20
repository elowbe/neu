package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import groovy.json.JsonSlurper;

/**
 * A node that converts GLB (GL Transmission Format Binary) files to OBJ (Wavefront) format.
 * 
 * This node parses GLB files and outputs standard OBJ format with optional MTL material files.
 * Supports vertices, texture coordinates, normals, and face indices.
 * 
 * Mixamo Compatibility: OBJ files don't include textures by default. To upload to Mixamo with
 * textures, use createMixamoZip=true to create a ZIP file containing the OBJ, MTL, and all
 * texture files. Mixamo requires the ZIP format for textured OBJ uploads.
 */
public class GlbToObjNode extends Node {
    {
        nodeDescription = "Converts GLB bytes or a GLB file to OBJ geometry and optional MTL/material textures, optionally flips UVs and writes a Mixamo ZIP. Returns text, output files, and geometry/texture counts.";
    }


    public GlbToObjNode(Graph graph) {
        super(graph);
        category = "3d";

        // Input attributes
        addAttribute(new Attribute(this, String.class, "glbFilePath", IOState.INPUT, false));
        addAttribute(new Attribute(this, byte[].class, "glbData", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "exportMaterials", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "flipUVs", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "createMixamoZip", IOState.INPUT, false));

        // Output attributes
        addAttribute(new Attribute(this, String.class, "objContent", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "mtlContent", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, File.class, "objFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, File.class, "mtlFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, File.class, "zipFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "zipPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "vertexCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "faceCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "textureCount", IOState.OUTPUT, false));

        // Set defaults
        setAttribute("exportMaterials", true);
        setAttribute("flipUVs", true); // GLB uses bottom-left origin, OBJ typically uses top-left
    }

    @Override
    public void execute() {
        try {
            // Get input values
            String glbFilePath = getAttributeValueAs("glbFilePath", String.class);
            byte[] glbData = getAttributeValueAs("glbData", byte[].class);
            String outputPath = getAttributeValueAs("outputPath", String.class);
            Boolean exportMaterials = getAttributeValueAs("exportMaterials", Boolean.class);
            Boolean flipUVs = getAttributeValueAs("flipUVs", Boolean.class);
            Boolean createMixamoZip = getAttributeValueAs("createMixamoZip", Boolean.class);

            if (exportMaterials == null) exportMaterials = true;
            if (flipUVs == null) flipUVs = true;
            if (createMixamoZip == null) createMixamoZip = false;

            // Load GLB data if path is provided
            if ((glbData == null || glbData.length == 0) && glbFilePath != null && !glbFilePath.trim().isEmpty()) {
                File glbFile = new File(glbFilePath);
                if (!glbFile.exists()) {
                    setAttribute("error", "GLB file not found: " + glbFilePath);
                    return;
                }
                glbData = new byte[(int) glbFile.length()];
                try (FileInputStream fis = new FileInputStream(glbFile)) {
                    fis.read(glbData);
                }
            }

            if (glbData == null || glbData.length == 0) {
                setAttribute("error", "No GLB data provided. Supply either glbFilePath or glbData.");
                return;
            }

            // Parse GLB and convert to OBJ
            ConversionResult result = convertGlbToObj(glbData, flipUVs, exportMaterials);

            if (result == null) {
                setAttribute("error", "Failed to parse GLB file");
                return;
            }

            // Set output attributes
            setAttribute("objContent", result.objContent);
            setAttribute("mtlContent", result.mtlContent);
            setAttribute("vertexCount", result.vertexCount);
            setAttribute("faceCount", result.faceCount);
            setAttribute("textureCount", result.textures != null ? result.textures.size() : 0);

            // Save to files if output path is provided
            if (outputPath != null && !outputPath.trim().isEmpty()) {
                // Ensure output path ends with .obj
                if (!outputPath.toLowerCase().endsWith(".obj")) {
                    outputPath = outputPath + ".obj";
                }

                File objFile = new File(outputPath);
                objFile.getParentFile().mkdirs();

                // Write OBJ file (update MTL reference with actual filename)
                String objContent = result.objContent;
                String mtlFilename = null;
                if (exportMaterials && result.mtlContent != null && !result.mtlContent.isEmpty()) {
                    mtlFilename = new File(outputPath).getName().replaceAll("(?i)\\.obj$", ".mtl");
                    objContent = objContent.replace("mtllib output.mtl", "mtllib " + mtlFilename);
                }
                
                try (PrintWriter writer = new PrintWriter(new OutputStreamWriter(
                        new FileOutputStream(objFile), StandardCharsets.UTF_8))) {
                    writer.print(objContent);
                }
                setAttribute("objFile", objFile);

                // Write MTL file if materials exist
                File mtlFile = null;
                if (exportMaterials && result.mtlContent != null && !result.mtlContent.isEmpty()) {
                    String mtlPath = outputPath.substring(0, outputPath.length() - 4) + ".mtl";
                    mtlFile = new File(mtlPath);
                    try (PrintWriter writer = new PrintWriter(new OutputStreamWriter(
                            new FileOutputStream(mtlFile), StandardCharsets.UTF_8))) {
                        writer.print(result.mtlContent);
                    }
                    setAttribute("mtlFile", mtlFile);
                }

                // Create Mixamo-compatible ZIP if requested
                if (createMixamoZip && result.textures != null && !result.textures.isEmpty()) {
                    String zipPath = outputPath.substring(0, outputPath.length() - 4) + ".zip";
                    File zipFile = createMixamoZip(objFile, 
                        exportMaterials && result.mtlContent != null && !result.mtlContent.isEmpty() ? 
                            new File(outputPath.substring(0, outputPath.length() - 4) + ".mtl") : null,
                        result.textures, zipPath);
                    if (zipFile != null) {
                        setAttribute("zipFile", zipFile);
                        setAttribute("zipPath", zipFile.getAbsolutePath());
                    }
                }
            }

        } catch (Exception e) {
            setAttribute("error", "Conversion failed: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static class ConversionResult {
        String objContent;
        String mtlContent;
        int vertexCount;
        int faceCount;
        List<TextureInfo> textures;
    }

    private static class TextureInfo {
        BufferedImage image;
        String filename;
        String mimeType;
    }

    private static class Material {
        String name;
        float[] baseColor = {1.0f, 1.0f, 1.0f, 1.0f};
        float metallic = 0.0f;
        float roughness = 1.0f;
        String diffuseTexture; // Filename of diffuse texture
    }

    @SuppressWarnings("unchecked")
    private ConversionResult convertGlbToObj(byte[] data, boolean flipUVs, boolean exportMaterials) {
        try {
            // Parse GLB format
            ByteBuffer buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);

            // Read header (12 bytes)
            int magic = buffer.getInt();
            if (magic != 0x46546C67) { // "glTF" in little-endian
                System.err.println("Invalid GLB magic number");
                return null;
            }

            int version = buffer.getInt();
            int length = buffer.getInt();

            // Read JSON chunk
            int jsonChunkLength = buffer.getInt();
            int jsonChunkType = buffer.getInt();
            if (jsonChunkType != 0x4E4F534A) { // "JSON" in little-endian
                System.err.println("Invalid JSON chunk type");
                return null;
            }

            byte[] jsonBytes = new byte[jsonChunkLength];
            buffer.get(jsonBytes);
            String jsonString = new String(jsonBytes, StandardCharsets.UTF_8);

            // Read binary chunk (if present)
            byte[] binaryData = null;
            if (buffer.remaining() >= 8) {
                int binChunkLength = buffer.getInt();
                int binChunkType = buffer.getInt();
                if (binChunkType == 0x004E4942) { // "BIN\0" in little-endian
                    binaryData = new byte[binChunkLength];
                    buffer.get(binaryData);
                }
            }

            // Parse JSON
            JsonSlurper jsonSlurper = new JsonSlurper();
            Map<String, Object> gltf = (Map<String, Object>) jsonSlurper.parseText(jsonString);

            // Parse buffers
            List<byte[]> buffers = new ArrayList<>();
            if (gltf.containsKey("buffers")) {
                List<Map<String, Object>> bufferList = (List<Map<String, Object>>) gltf.get("buffers");
                for (Map<String, Object> buf : bufferList) {
                    int byteLength = ((Number) buf.get("byteLength")).intValue();
                    if (buf.containsKey("uri")) {
                        String uri = (String) buf.get("uri");
                        if (uri.startsWith("data:")) {
                            int commaIndex = uri.indexOf(',');
                            String base64Data = uri.substring(commaIndex + 1);
                            byte[] decoded = java.util.Base64.getDecoder().decode(base64Data);
                            buffers.add(decoded);
                        } else {
                            buffers.add(new byte[byteLength]);
                        }
                    } else {
                        if (binaryData != null && byteLength <= binaryData.length) {
                            byte[] bufData = new byte[byteLength];
                            System.arraycopy(binaryData, 0, bufData, 0, byteLength);
                            buffers.add(bufData);
                        } else {
                            buffers.add(new byte[byteLength]);
                        }
                    }
                }
            }

            // Parse buffer views
            List<Map<String, Object>> bufferViews = new ArrayList<>();
            if (gltf.containsKey("bufferViews")) {
                bufferViews = (List<Map<String, Object>>) gltf.get("bufferViews");
            }

            // Parse accessors
            List<Map<String, Object>> accessors = new ArrayList<>();
            if (gltf.containsKey("accessors")) {
                accessors = (List<Map<String, Object>>) gltf.get("accessors");
            }

            // Parse images and textures
            Map<Integer, BufferedImage> imageMap = new HashMap<>();
            List<TextureInfo> allTextures = new ArrayList<>();
            if (gltf.containsKey("images")) {
                List<Map<String, Object>> images = (List<Map<String, Object>>) gltf.get("images");
                for (int i = 0; i < images.size(); i++) {
                    Map<String, Object> image = images.get(i);
                    BufferedImage img = null;
                    String mimeType = "image/png";
                    String filename = "texture_" + i + ".png";
                    
                    if (image.containsKey("uri")) {
                        String uri = (String) image.get("uri");
                        if (uri.startsWith("data:")) {
                            int commaIndex = uri.indexOf(',');
                            mimeType = uri.substring(5, commaIndex);
                            String base64Data = uri.substring(commaIndex + 1);
                            byte[] imageData = java.util.Base64.getDecoder().decode(base64Data);
                            img = ImageIO.read(new ByteArrayInputStream(imageData));
                            
                            // Determine filename from mime type
                            if (mimeType.contains("jpeg") || mimeType.contains("jpg")) {
                                filename = "texture_" + i + ".jpg";
                            } else if (mimeType.contains("png")) {
                                filename = "texture_" + i + ".png";
                            }
                        } else {
                            // External file reference
                            filename = uri.substring(uri.lastIndexOf('/') + 1);
                            if (filename.isEmpty()) {
                                filename = "texture_" + i + ".png";
                            }
                        }
                    } else if (image.containsKey("bufferView")) {
                        int bufferViewIndex = ((Number) image.get("bufferView")).intValue();
                        if (bufferViewIndex < bufferViews.size()) {
                            Map<String, Object> bufferView = bufferViews.get(bufferViewIndex);
                            int bufferIndex = ((Number) bufferView.get("buffer")).intValue();
                            int byteOffset = bufferView.containsKey("byteOffset") ? 
                                ((Number) bufferView.get("byteOffset")).intValue() : 0;
                            int byteLength = ((Number) bufferView.get("byteLength")).intValue();
                            
                            if (bufferIndex < buffers.size()) {
                                byte[] imageData = new byte[byteLength];
                                System.arraycopy(buffers.get(bufferIndex), byteOffset, imageData, 0, byteLength);
                                img = ImageIO.read(new ByteArrayInputStream(imageData));
                                
                                // Try to determine format from image data
                                if (imageData.length > 4) {
                                    // Check for PNG signature
                                    if (imageData[0] == (byte)0x89 && imageData[1] == 0x50 && 
                                        imageData[2] == 0x4E && imageData[3] == 0x47) {
                                        filename = "texture_" + i + ".png";
                                        mimeType = "image/png";
                                    } else if (imageData[0] == (byte)0xFF && imageData[1] == (byte)0xD8) {
                                        // JPEG signature
                                        filename = "texture_" + i + ".jpg";
                                        mimeType = "image/jpeg";
                                    }
                                }
                            }
                        }
                    }
                    
                    if (img != null) {
                        imageMap.put(i, img);
                        TextureInfo texInfo = new TextureInfo();
                        texInfo.image = img;
                        texInfo.filename = filename;
                        texInfo.mimeType = mimeType;
                        allTextures.add(texInfo);
                    }
                }
            }
            
            // Parse textures (map texture indices to image indices)
            Map<Integer, Integer> textureToImageMap = new HashMap<>();
            if (gltf.containsKey("textures")) {
                List<Map<String, Object>> textureList = (List<Map<String, Object>>) gltf.get("textures");
                for (int i = 0; i < textureList.size(); i++) {
                    Map<String, Object> texture = textureList.get(i);
                    if (texture.containsKey("source")) {
                        int imageIndex = ((Number) texture.get("source")).intValue();
                        textureToImageMap.put(i, imageIndex);
                    }
                }
            }
            
            // Parse materials (with texture references)
            List<Material> materials = new ArrayList<>();
            Map<Integer, Integer> materialToTextureMap = new HashMap<>();
            if (gltf.containsKey("materials")) {
                List<Map<String, Object>> materialList = (List<Map<String, Object>>) gltf.get("materials");
                for (int i = 0; i < materialList.size(); i++) {
                    Map<String, Object> mat = materialList.get(i);
                    Material material = new Material();
                    material.name = mat.containsKey("name") ? (String) mat.get("name") : "material_" + i;
                    
                    if (mat.containsKey("pbrMetallicRoughness")) {
                        Map<String, Object> pbr = (Map<String, Object>) mat.get("pbrMetallicRoughness");
                        if (pbr.containsKey("baseColorFactor")) {
                            List<Number> color = (List<Number>) pbr.get("baseColorFactor");
                            for (int j = 0; j < Math.min(4, color.size()); j++) {
                                material.baseColor[j] = color.get(j).floatValue();
                            }
                        }
                        if (pbr.containsKey("metallicFactor")) {
                            material.metallic = ((Number) pbr.get("metallicFactor")).floatValue();
                        }
                        if (pbr.containsKey("roughnessFactor")) {
                            material.roughness = ((Number) pbr.get("roughnessFactor")).floatValue();
                        }
                        // Get base color texture
                        if (pbr.containsKey("baseColorTexture")) {
                            Map<String, Object> baseColorTex = (Map<String, Object>) pbr.get("baseColorTexture");
                            int textureIndex = ((Number) baseColorTex.get("index")).intValue();
                            materialToTextureMap.put(i, textureIndex);
                        }
                    }
                    materials.add(material);
                }
            }

            // Data storage for OBJ
            List<float[]> allVertices = new ArrayList<>();
            List<float[]> allTexCoords = new ArrayList<>();
            List<float[]> allNormals = new ArrayList<>();
            List<int[]> allFaces = new ArrayList<>(); // Each face: {v1, vt1, vn1, v2, vt2, vn2, v3, vt3, vn3, materialIndex}
            
            // Keep track of offsets as we process each mesh
            int vertexOffset = 0;
            int texCoordOffset = 0;
            int normalOffset = 0;

            // Parse meshes
            if (gltf.containsKey("meshes")) {
                List<Map<String, Object>> meshes = (List<Map<String, Object>>) gltf.get("meshes");
                for (Map<String, Object> mesh : meshes) {
                    if (mesh.containsKey("primitives")) {
                        List<Map<String, Object>> primitives = (List<Map<String, Object>>) mesh.get("primitives");
                        for (Map<String, Object> primitive : primitives) {
                            // Get material index
                            int materialIndex = primitive.containsKey("material") ? 
                                ((Number) primitive.get("material")).intValue() : -1;

                            // Get attributes
                            Map<String, Object> attributes = (Map<String, Object>) primitive.get("attributes");
                            
                            // Read positions
                            List<float[]> positions = new ArrayList<>();
                            if (attributes.containsKey("POSITION")) {
                                int posAccessor = ((Number) attributes.get("POSITION")).intValue();
                                positions = readAccessorData(accessors.get(posAccessor), bufferViews, buffers, 3);
                            }

                            // Read texture coordinates
                            List<float[]> texCoordsList = new ArrayList<>();
                            if (attributes.containsKey("TEXCOORD_0")) {
                                int texAccessor = ((Number) attributes.get("TEXCOORD_0")).intValue();
                                texCoordsList = readAccessorData(accessors.get(texAccessor), bufferViews, buffers, 2);
                                
                                // Flip UV V coordinate if requested (GLB uses bottom-left origin)
                                if (flipUVs) {
                                    for (float[] uv : texCoordsList) {
                                        uv[1] = 1.0f - uv[1];
                                    }
                                }
                            }

                            // Read normals
                            List<float[]> normalsList = new ArrayList<>();
                            if (attributes.containsKey("NORMAL")) {
                                int normalAccessor = ((Number) attributes.get("NORMAL")).intValue();
                                normalsList = readAccessorData(accessors.get(normalAccessor), bufferViews, buffers, 3);
                            }

                            // Read indices
                            List<Integer> indices = new ArrayList<>();
                            if (primitive.containsKey("indices")) {
                                int indicesAccessor = ((Number) primitive.get("indices")).intValue();
                                indices = readIndexData(accessors.get(indicesAccessor), bufferViews, buffers);
                            } else {
                                // No indices - create sequential indices
                                for (int i = 0; i < positions.size(); i++) {
                                    indices.add(i);
                                }
                            }

                            // Store current offsets before adding new data
                            int currentVertexOffset = allVertices.size();
                            int currentTexCoordOffset = allTexCoords.size();
                            int currentNormalOffset = allNormals.size();

                            // Add vertices
                            allVertices.addAll(positions);

                            // Add texture coordinates (or defaults)
                            if (!texCoordsList.isEmpty()) {
                                allTexCoords.addAll(texCoordsList);
                            } else {
                                for (int i = 0; i < positions.size(); i++) {
                                    allTexCoords.add(new float[]{0.0f, 0.0f});
                                }
                            }

                            // Add normals (or defaults)
                            if (!normalsList.isEmpty()) {
                                allNormals.addAll(normalsList);
                            } else {
                                for (int i = 0; i < positions.size(); i++) {
                                    allNormals.add(new float[]{0.0f, 1.0f, 0.0f});
                                }
                            }

                            // Create faces (triangles)
                            for (int i = 0; i < indices.size(); i += 3) {
                                if (i + 2 < indices.size()) {
                                    int idx0 = indices.get(i);
                                    int idx1 = indices.get(i + 1);
                                    int idx2 = indices.get(i + 2);

                                    // OBJ uses 1-based indexing
                                    int v0 = currentVertexOffset + idx0 + 1;
                                    int v1 = currentVertexOffset + idx1 + 1;
                                    int v2 = currentVertexOffset + idx2 + 1;

                                    int vt0 = currentTexCoordOffset + idx0 + 1;
                                    int vt1 = currentTexCoordOffset + idx1 + 1;
                                    int vt2 = currentTexCoordOffset + idx2 + 1;

                                    int vn0 = currentNormalOffset + idx0 + 1;
                                    int vn1 = currentNormalOffset + idx1 + 1;
                                    int vn2 = currentNormalOffset + idx2 + 1;

                                    allFaces.add(new int[]{v0, vt0, vn0, v1, vt1, vn1, v2, vt2, vn2, materialIndex});
                                }
                            }
                        }
                    }
                }
            }

            // Generate OBJ content
            StringBuilder objBuilder = new StringBuilder();
            objBuilder.append("# Converted from GLB by GlbToObjNode\n");
            objBuilder.append("# Vertices: ").append(allVertices.size()).append("\n");
            objBuilder.append("# Faces: ").append(allFaces.size()).append("\n\n");

            // Reference MTL file if materials exist (will be updated with actual filename when saving)
            if (exportMaterials && !materials.isEmpty()) {
                objBuilder.append("mtllib output.mtl\n\n");
            }

            // Write vertices
            for (float[] v : allVertices) {
                objBuilder.append(String.format("v %.6f %.6f %.6f\n", v[0], v[1], v[2]));
            }
            objBuilder.append("\n");

            // Write texture coordinates
            for (float[] vt : allTexCoords) {
                objBuilder.append(String.format("vt %.6f %.6f\n", vt[0], vt[1]));
            }
            objBuilder.append("\n");

            // Write normals
            for (float[] vn : allNormals) {
                objBuilder.append(String.format("vn %.6f %.6f %.6f\n", vn[0], vn[1], vn[2]));
            }
            objBuilder.append("\n");

            // Group faces by material and write them
            Map<Integer, List<int[]>> facesByMaterial = new HashMap<>();
            for (int[] face : allFaces) {
                int matIdx = face[9];
                facesByMaterial.computeIfAbsent(matIdx, k -> new ArrayList<>()).add(face);
            }

            // Write faces grouped by material
            for (Map.Entry<Integer, List<int[]>> entry : facesByMaterial.entrySet()) {
                int matIdx = entry.getKey();
                List<int[]> facesForMaterial = entry.getValue();

                if (exportMaterials && matIdx >= 0 && matIdx < materials.size()) {
                    objBuilder.append("usemtl ").append(materials.get(matIdx).name).append("\n");
                } else if (exportMaterials && !materials.isEmpty()) {
                    objBuilder.append("usemtl default\n");
                }

                for (int[] face : facesForMaterial) {
                    objBuilder.append(String.format("f %d/%d/%d %d/%d/%d %d/%d/%d\n",
                            face[0], face[1], face[2],
                            face[3], face[4], face[5],
                            face[6], face[7], face[8]));
                }
                objBuilder.append("\n");
            }

            // Map textures to materials
            for (int i = 0; i < materials.size(); i++) {
                if (materialToTextureMap.containsKey(i)) {
                    int textureIdx = materialToTextureMap.get(i);
                    if (textureToImageMap.containsKey(textureIdx)) {
                        int imageIdx = textureToImageMap.get(textureIdx);
                        if (imageIdx < allTextures.size()) {
                            materials.get(i).diffuseTexture = allTextures.get(imageIdx).filename;
                        }
                    }
                }
            }

            // Generate MTL content
            StringBuilder mtlBuilder = new StringBuilder();
            if (exportMaterials) {
                mtlBuilder.append("# Material Library converted from GLB\n\n");

                if (materials.isEmpty()) {
                    // Add a default material
                    mtlBuilder.append("newmtl default\n");
                    mtlBuilder.append("Ka 0.2 0.2 0.2\n");
                    mtlBuilder.append("Kd 0.8 0.8 0.8\n");
                    mtlBuilder.append("Ks 0.0 0.0 0.0\n");
                    mtlBuilder.append("Ns 0.0\n");
                    mtlBuilder.append("d 1.0\n\n");
                } else {
                    for (Material mat : materials) {
                        mtlBuilder.append("newmtl ").append(mat.name).append("\n");
                        // Ambient (use darker version of diffuse)
                        mtlBuilder.append(String.format("Ka %.4f %.4f %.4f\n",
                                mat.baseColor[0] * 0.2f, mat.baseColor[1] * 0.2f, mat.baseColor[2] * 0.2f));
                        // Diffuse
                        mtlBuilder.append(String.format("Kd %.4f %.4f %.4f\n",
                                mat.baseColor[0], mat.baseColor[1], mat.baseColor[2]));
                        // Specular (based on metallic)
                        float spec = mat.metallic * 0.5f;
                        mtlBuilder.append(String.format("Ks %.4f %.4f %.4f\n", spec, spec, spec));
                        // Shininess (inverse of roughness)
                        float ns = (1.0f - mat.roughness) * 100.0f;
                        mtlBuilder.append(String.format("Ns %.1f\n", ns));
                        // Transparency
                        mtlBuilder.append(String.format("d %.4f\n", mat.baseColor[3]));
                        // Diffuse texture map
                        if (mat.diffuseTexture != null && !mat.diffuseTexture.isEmpty()) {
                            mtlBuilder.append("map_Kd ").append(mat.diffuseTexture).append("\n");
                        }
                        mtlBuilder.append("\n");
                    }
                }
            }

            // Create result
            ConversionResult result = new ConversionResult();
            result.objContent = objBuilder.toString();
            result.mtlContent = mtlBuilder.toString();
            result.vertexCount = allVertices.size();
            result.faceCount = allFaces.size();
            result.textures = allTextures;

            return result;

        } catch (Exception e) {
            System.err.println("Error converting GLB to OBJ: " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private List<float[]> readAccessorData(Map<String, Object> accessor,
                                           List<Map<String, Object>> bufferViews,
                                           List<byte[]> buffers, int components) {
        List<float[]> result = new ArrayList<>();

        if (!accessor.containsKey("bufferView")) {
            return result;
        }

        int bufferViewIndex = ((Number) accessor.get("bufferView")).intValue();
        int count = ((Number) accessor.get("count")).intValue();
        int byteOffset = accessor.containsKey("byteOffset") ?
                ((Number) accessor.get("byteOffset")).intValue() : 0;

        if (bufferViewIndex >= 0 && bufferViewIndex < bufferViews.size()) {
            Map<String, Object> bufferView = bufferViews.get(bufferViewIndex);
            int bufferIndex = ((Number) bufferView.get("buffer")).intValue();
            int bufferViewByteOffset = bufferView.containsKey("byteOffset") ?
                    ((Number) bufferView.get("byteOffset")).intValue() : 0;

            if (bufferIndex < buffers.size()) {
                byte[] bufferData = buffers.get(bufferIndex);
                ByteBuffer bb = ByteBuffer.wrap(bufferData)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .position(bufferViewByteOffset + byteOffset);

                for (int i = 0; i < count; i++) {
                    float[] values = new float[components];
                    for (int j = 0; j < components; j++) {
                        values[j] = bb.getFloat();
                    }
                    result.add(values);
                }
            }
        }

        return result;
    }

    @SuppressWarnings("unchecked")
    private List<Integer> readIndexData(Map<String, Object> accessor,
                                        List<Map<String, Object>> bufferViews,
                                        List<byte[]> buffers) {
        List<Integer> result = new ArrayList<>();

        if (!accessor.containsKey("bufferView")) {
            return result;
        }

        int bufferViewIndex = ((Number) accessor.get("bufferView")).intValue();
        int count = ((Number) accessor.get("count")).intValue();
        int componentType = ((Number) accessor.get("componentType")).intValue();
        int byteOffset = accessor.containsKey("byteOffset") ?
                ((Number) accessor.get("byteOffset")).intValue() : 0;

        if (bufferViewIndex >= 0 && bufferViewIndex < bufferViews.size()) {
            Map<String, Object> bufferView = bufferViews.get(bufferViewIndex);
            int bufferIndex = ((Number) bufferView.get("buffer")).intValue();
            int bufferViewByteOffset = bufferView.containsKey("byteOffset") ?
                    ((Number) bufferView.get("byteOffset")).intValue() : 0;

            if (bufferIndex < buffers.size()) {
                byte[] bufferData = buffers.get(bufferIndex);
                ByteBuffer bb = ByteBuffer.wrap(bufferData)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .position(bufferViewByteOffset + byteOffset);

                for (int i = 0; i < count; i++) {
                    int index = 0;
                    if (componentType == 5121) { // UNSIGNED_BYTE
                        index = bb.get() & 0xFF;
                    } else if (componentType == 5123) { // UNSIGNED_SHORT
                        index = bb.getShort() & 0xFFFF;
                    } else if (componentType == 5125) { // UNSIGNED_INT
                        index = bb.getInt();
                    }
                    result.add(index);
                }
            }
        }

        return result;
    }

    /**
     * Creates a Mixamo-compatible ZIP file containing OBJ, MTL, and all texture files.
     */
    private File createMixamoZip(File objFile, File mtlFile, List<TextureInfo> textures, String zipPath) {
        try {
            File zipFile = new File(zipPath);
            zipFile.getParentFile().mkdirs();

            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
                // Read OBJ content and ensure MTL reference is correct
                String objContent;
                try (java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(new FileInputStream(objFile), StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("mtllib ") && mtlFile != null) {
                            // Update MTL reference to use just the filename (not path)
                            line = "mtllib " + mtlFile.getName();
                        }
                        sb.append(line).append("\n");
                    }
                    objContent = sb.toString();
                }

                // Add OBJ file with updated content
                ZipEntry objEntry = new ZipEntry(objFile.getName());
                zos.putNextEntry(objEntry);
                zos.write(objContent.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();

                // Add MTL file if it exists
                if (mtlFile != null && mtlFile.exists()) {
                    addFileToZip(zos, mtlFile, mtlFile.getName());
                }

                // Add all texture files
                for (TextureInfo texInfo : textures) {
                    if (texInfo.image != null) {
                        // Create temporary file for the texture
                        String extension = texInfo.filename.substring(texInfo.filename.lastIndexOf('.'));
                        File tempTexFile = File.createTempFile("texture_", extension);
                        tempTexFile.deleteOnExit();

                        // Determine image format
                        String format = "png";
                        if (extension.equalsIgnoreCase(".jpg") || extension.equalsIgnoreCase(".jpeg")) {
                            format = "jpg";
                        }

                        // Write image to temporary file
                        ImageIO.write(texInfo.image, format, tempTexFile);

                        // Add to ZIP
                        addFileToZip(zos, tempTexFile, texInfo.filename);
                    }
                }
            }

            return zipFile;
        } catch (Exception e) {
            System.err.println("Error creating Mixamo ZIP: " + e.getMessage());
            e.printStackTrace();
            setAttribute("error", "Failed to create ZIP: " + e.getMessage());
            return null;
        }
    }

    /**
     * Helper method to add a file to a ZIP archive.
     */
    private void addFileToZip(ZipOutputStream zos, File file, String entryName) throws IOException {
        ZipEntry entry = new ZipEntry(entryName);
        zos.putNextEntry(entry);

        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = fis.read(buffer)) > 0) {
                zos.write(buffer, 0, length);
            }
        }

        zos.closeEntry();
    }
}

