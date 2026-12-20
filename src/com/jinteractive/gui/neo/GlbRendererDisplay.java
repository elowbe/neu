package com.jinteractive.gui.neo;

import static org.jocl.CL.*;
import org.jocl.*;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

import javax.imageio.ImageIO;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

import groovy.json.JsonSlurper;

public class GlbRendererDisplay extends Display implements ValuableDisplay, MouseListener, MouseMotionListener {
    private static final long serialVersionUID = 1L;
    
    // OpenCL components
    private cl_context context;
    private cl_command_queue commandQueue;
    private cl_program program;
    private cl_kernel kernel;
    private cl_device_id device;
    
    // Rendering parameters
    private int renderWidth = 800;
    private int renderHeight = 600;
    private BufferedImage renderBuffer;
    
    // Model data
    private List<float[]> vertices = new ArrayList<>();
    private List<float[]> texCoords = new ArrayList<>();
    private List<int[]> faces = new ArrayList<>();
    private List<float[]> faceColors = new ArrayList<>();
    private List<Integer> faceTextureIndices = new ArrayList<>(); // Which texture each face uses
    private List<BufferedImage> textures = new ArrayList<>(); // Loaded textures
    private List<int[]> textureData = new ArrayList<>(); // Texture data as int arrays for OpenCL
    
    // Rotation state
    private float rotationX = 0.0f;
    private float rotationY = 0.0f;
    private float rotationZ = 0.0f;
    
    // Mouse interaction
    private boolean isDragging = false;
    private int lastMouseX, lastMouseY;
    private static final Cursor handCursor = new Cursor(Cursor.HAND_CURSOR);
    
    // Model bounds for centering
    private float[] modelCenter = {0, 0, 0};
    private float baseModelScale = 1.0f;  // Base scale calculated from model bounds
    private float zoomFactor = 1.0f;  // Zoom multiplier
    private static final float MIN_ZOOM = 0.1f;
    private static final float MAX_ZOOM = 10.0f;
    private static final float ZOOM_SENSITIVITY = 0.1f;
    
    // Rendering controls
    private boolean enableShading = true;  // Enable lighting by default
    private boolean enableBackfaceCulling = false;
    private boolean enableTextures = true;
    private float zFightingBias = 0.001f;
    
    // GLB file info
    private String loadedGlbPath = "";
    private byte[] glbData = null;
    
    // OpenCL kernel with texture support
    private static final String OPENCL_KERNEL = """
        // Transform vertex by rotation matrix
        float3 transform_vertex(float3 vertex, __global const float* matrix) {
            return (float3)(
                matrix[0] * vertex.x + matrix[1] * vertex.y + matrix[2] * vertex.z + matrix[3],
                matrix[4] * vertex.x + matrix[5] * vertex.y + matrix[6] * vertex.z + matrix[7],
                matrix[8] * vertex.x + matrix[9] * vertex.y + matrix[10] * vertex.z + matrix[11]
            );
        }
        
        // Project 3D point to screen coordinates
        float3 project_to_screen(float3 vertex, float scale, int width, int height) {
            float compressed_z = vertex.z * 0.999f;
            return (float3)(
                vertex.x * scale + width * 0.5f,
                height * 0.5f - vertex.y * scale,
                compressed_z
            );
        }
        
        // Bilinear texture sampling
        float3 sample_texture(__global const int* texture, int tex_width, int tex_height, float u, float v) {
            // Handle UV wrapping
            u = fmod(u, 1.0f);
            v = fmod(v, 1.0f);
            if (u < 0.0f) u += 1.0f;
            if (v < 0.0f) v += 1.0f;
            
            // Flip V coordinate (glTF uses bottom-left origin, images use top-left)
            v = 1.0f - v;
            
            // Convert to pixel coordinates
            float x = u * (tex_width - 1);
            float y = v * (tex_height - 1);
            
            int x0 = (int)floor(x);
            int y0 = (int)floor(y);
            int x1 = min(x0 + 1, tex_width - 1);
            int y1 = min(y0 + 1, tex_height - 1);
            
            float fx = x - x0;
            float fy = y - y0;
            
            // Sample four pixels
            int p00 = texture[y0 * tex_width + x0];
            int p10 = texture[y0 * tex_width + x1];
            int p01 = texture[y1 * tex_width + x0];
            int p11 = texture[y1 * tex_width + x1];
            
            // Extract RGB components
            float3 c00 = (float3)(
                ((p00 >> 16) & 0xFF) / 255.0f,
                ((p00 >> 8) & 0xFF) / 255.0f,
                (p00 & 0xFF) / 255.0f
            );
            float3 c10 = (float3)(
                ((p10 >> 16) & 0xFF) / 255.0f,
                ((p10 >> 8) & 0xFF) / 255.0f,
                (p10 & 0xFF) / 255.0f
            );
            float3 c01 = (float3)(
                ((p01 >> 16) & 0xFF) / 255.0f,
                ((p01 >> 8) & 0xFF) / 255.0f,
                (p01 & 0xFF) / 255.0f
            );
            float3 c11 = (float3)(
                ((p11 >> 16) & 0xFF) / 255.0f,
                ((p11 >> 8) & 0xFF) / 255.0f,
                (p11 & 0xFF) / 255.0f
            );
            
            // Bilinear interpolation
            float3 c0 = mix(c00, c10, fx);
            float3 c1 = mix(c01, c11, fx);
            return mix(c0, c1, fy);
        }
        
        // Compute barycentric coordinates
        float3 compute_barycentric(float2 p, float2 a, float2 b, float2 c) {
            float2 v0 = b - a;
            float2 v1 = c - a;
            float2 v2 = p - a;
            
            float dot00 = dot(v0, v0);
            float dot01 = dot(v0, v1);
            float dot02 = dot(v0, v2);
            float dot11 = dot(v1, v1);
            float dot12 = dot(v1, v2);
            
            float denom = dot00 * dot11 - dot01 * dot01;
            if (fabs(denom) < 1e-8f) {
                return (float3)(-1.0f, -1.0f, -1.0f);
            }
            
            float inv_denom = 1.0f / denom;
            float u = (dot11 * dot02 - dot01 * dot12) * inv_denom;
            float v = (dot00 * dot12 - dot01 * dot02) * inv_denom;
            float w = 1.0f - u - v;
            
            return (float3)(w, u, v);
        }
        
        __kernel void render_triangles(
            __global const float* vertices,
            __global const float* tex_coords,
            __global const int* faces,
            __global const float* face_colors,
            __global const int* face_texture_indices,
            __global const int* texture_data,
            __global const int* texture_widths,
            __global const int* texture_heights,
            __global const float* rotation_matrix,
            __global int* color_buffer,
            __global float* depth_buffer,
            const int num_triangles,
            const int width,
            const int height,
            const float scale,
            const float center_x,
            const float center_y,
            const float center_z,
            const int enable_shading,
            const int enable_backface_culling,
            const int enable_textures,
            const float z_fighting_bias,
            const int num_vertices,
            const int num_textures,
            const int num_tex_coords
        ) {
            int triangle_id = get_global_id(0);
            
            if (triangle_id >= num_triangles) return;
            
            // Get vertex indices for this triangle
            int face_offset = triangle_id * 9;
            int v0_idx = faces[face_offset + 0];
            int v1_idx = faces[face_offset + 3];
            int v2_idx = faces[face_offset + 6];
            
            if (v0_idx < 0 || v0_idx >= num_vertices ||
                v1_idx < 0 || v1_idx >= num_vertices ||
                v2_idx < 0 || v2_idx >= num_vertices) {
                return;
            }
            
            // Get vertices
            float3 v0 = (float3)(
                vertices[v0_idx * 3 + 0] - center_x,
                vertices[v0_idx * 3 + 1] - center_y,
                vertices[v0_idx * 3 + 2] - center_z
            );
            float3 v1 = (float3)(
                vertices[v1_idx * 3 + 0] - center_x,
                vertices[v1_idx * 3 + 1] - center_y,
                vertices[v1_idx * 3 + 2] - center_z
            );
            float3 v2 = (float3)(
                vertices[v2_idx * 3 + 0] - center_x,
                vertices[v2_idx * 3 + 1] - center_y,
                vertices[v2_idx * 3 + 2] - center_z
            );
            
            // Apply rotation
            v0 = transform_vertex(v0, rotation_matrix);
            v1 = transform_vertex(v1, rotation_matrix);
            v2 = transform_vertex(v2, rotation_matrix);
            
            // Calculate face normal
            float3 edge1 = v1 - v0;
            float3 edge2 = v2 - v0;
            float3 normal = normalize(cross(edge1, edge2));
            
            // Backface culling
            if (enable_backface_culling) {
                float3 view_dir = (float3)(0.0f, 0.0f, -1.0f);
                if (dot(normal, view_dir) < 0.0f) {
                    return;
                }
            }
            
            // Project to screen
            float3 s0 = project_to_screen(v0, scale, width, height);
            float3 s1 = project_to_screen(v1, scale, width, height);
            float3 s2 = project_to_screen(v2, scale, width, height);
            
            // Get texture coordinates
            int t0_idx = faces[face_offset + 1];
            int t1_idx = faces[face_offset + 4];
            int t2_idx = faces[face_offset + 7];
            
            float2 uv0 = (float2)(0.0f, 0.0f);
            float2 uv1 = (float2)(0.0f, 0.0f);
            float2 uv2 = (float2)(0.0f, 0.0f);
            
            // Check bounds using actual texture coordinate count
            if (t0_idx >= 0 && t0_idx < num_tex_coords) {
                uv0 = (float2)(tex_coords[t0_idx * 2 + 0], tex_coords[t0_idx * 2 + 1]);
            }
            if (t1_idx >= 0 && t1_idx < num_tex_coords) {
                uv1 = (float2)(tex_coords[t1_idx * 2 + 0], tex_coords[t1_idx * 2 + 1]);
            }
            if (t2_idx >= 0 && t2_idx < num_tex_coords) {
                uv2 = (float2)(tex_coords[t2_idx * 2 + 0], tex_coords[t2_idx * 2 + 1]);
            }
            
            // Get texture index for this face
            int texture_idx = face_texture_indices[triangle_id];
            __global const int* current_texture = texture_data; // Initialize to base pointer
            int tex_width = 0;
            int tex_height = 0;
            bool has_valid_texture = false;
            
            if (enable_textures && num_textures > 0 && texture_idx >= 0 && texture_idx < num_textures) {
                // Calculate texture data offset
                int tex_offset = 0;
                for (int i = 0; i < texture_idx; i++) {
                    if (i < num_textures) {
                        tex_offset += texture_widths[i] * texture_heights[i];
                    }
                }
                current_texture = texture_data + tex_offset;
                tex_width = texture_widths[texture_idx];
                tex_height = texture_heights[texture_idx];
                has_valid_texture = (tex_width > 0 && tex_height > 0);
            }
            
            // Calculate bounding box
            int min_x = max(0, (int)floor(min(s0.x, min(s1.x, s2.x))));
            int max_x = min(width - 1, (int)ceil(max(s0.x, max(s1.x, s2.x))));
            int min_y = max(0, (int)floor(min(s0.y, min(s1.y, s2.y))));
            int max_y = min(height - 1, (int)ceil(max(s0.y, max(s1.y, s2.y))));
            
            // Get base color
            float3 base_color = (float3)(
                face_colors[triangle_id * 3 + 0],
                face_colors[triangle_id * 3 + 1],
                face_colors[triangle_id * 3 + 2]
            );
            
            // Calculate lighting with ambient and diffuse components
            float light_intensity = 1.0f;
            if (enable_shading) {
                // Directional light from top-right-front
                float3 light_dir = normalize((float3)(0.5f, 0.8f, 1.0f));
                float diffuse = max(0.0f, dot(normal, light_dir));
                
                // Ambient lighting for better visibility
                float ambient = 0.4f;
                
                // Combine ambient and diffuse
                light_intensity = ambient + (1.0f - ambient) * diffuse;
            }
            
            // Rasterize triangle
            for (int y = min_y; y <= max_y; y++) {
                for (int x = min_x; x <= max_x; x++) {
                    float2 pixel = (float2)(x + 0.5f, y + 0.5f);
                    float3 barycentric = compute_barycentric(
                        pixel,
                        (float2)(s0.x, s0.y),
                        (float2)(s1.x, s1.y),
                        (float2)(s2.x, s2.y)
                    );
                    
                    float epsilon = -1e-6f;
                    if (barycentric.x >= epsilon && barycentric.y >= epsilon && barycentric.z >= epsilon) {
                        // Interpolate depth
                        float depth = barycentric.x * s0.z + barycentric.y * s1.z + barycentric.z * s2.z;
                        depth += triangle_id * 1e-7f;
                        
                        int pixel_idx = y * width + x;
                        
                        float slope_bias = max(fabs(barycentric.x - 0.333f), max(fabs(barycentric.y - 0.333f), fabs(barycentric.z - 0.333f))) * 0.002f;
                        float adaptive_bias = z_fighting_bias + slope_bias;
                        
                        if (depth < depth_buffer[pixel_idx] - adaptive_bias) {
                            depth_buffer[pixel_idx] = depth;
                            
                            // Interpolate UV coordinates
                            float u = barycentric.x * uv0.x + barycentric.y * uv1.x + barycentric.z * uv2.x;
                            float v = barycentric.x * uv0.y + barycentric.y * uv1.y + barycentric.z * uv2.y;
                            
                            // Sample texture or use base color
                            float3 final_color = base_color;
                            if (has_valid_texture && enable_textures && tex_width > 0 && tex_height > 0) {
                                float3 tex_color = sample_texture(current_texture, tex_width, tex_height, u, v);
                                final_color = base_color * tex_color;
                            }
                            
                            final_color = final_color * light_intensity;
                            
                            // Convert to integer
                            int r = (int)clamp(final_color.x * 255.0f, 0.0f, 255.0f);
                            int g = (int)clamp(final_color.y * 255.0f, 0.0f, 255.0f);
                            int b = (int)clamp(final_color.z * 255.0f, 0.0f, 255.0f);
                            
                            color_buffer[pixel_idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
                        }
                    }
                }
            }
        }
    """;

    public GlbRendererDisplay(GraphicsPanel graphicsPanel, int renderWidth, int renderHeight) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, renderWidth, renderHeight));
        this.renderWidth = renderWidth > 0 ? renderWidth : 800;
        this.renderHeight = renderHeight > 0 ? renderHeight : 600;
        graphicsPanel.addMouseListener(this);
        graphicsPanel.addMouseMotionListener(this);
        
        // Initialize render buffer first (critical for rendering)
        initializeRenderBuffer();
        
        // Initialize OpenCL (can fail, but we can still render a black screen)
        initializeOpenCL();
        
        // Set default model
        setDefaultTexturedCube();
    }
    
    private void setDefaultTexturedCube() {
        // Create a simple checkerboard-textured cube
        vertices.clear();
        texCoords.clear();
        faces.clear();
        faceColors.clear();
        faceTextureIndices.clear();
        textures.clear();
        textureData.clear();
        
        // Create vertices for a cube
        float size = 1.0f;
        vertices.add(new float[]{-size, -size, size});
        vertices.add(new float[]{size, -size, size});
        vertices.add(new float[]{size, size, size});
        vertices.add(new float[]{-size, size, size});
        vertices.add(new float[]{-size, -size, -size});
        vertices.add(new float[]{size, -size, -size});
        vertices.add(new float[]{size, size, -size});
        vertices.add(new float[]{-size, size, -size});
        
        // Create texture coordinates
        texCoords.add(new float[]{0.0f, 0.0f});
        texCoords.add(new float[]{1.0f, 0.0f});
        texCoords.add(new float[]{1.0f, 1.0f});
        texCoords.add(new float[]{0.0f, 1.0f});
        
        // Create a checkerboard texture
        int texSize = 64;
        BufferedImage checkerTexture = new BufferedImage(texSize, texSize, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < texSize; y++) {
            for (int x = 0; x < texSize; x++) {
                boolean isWhite = ((x / 8) + (y / 8)) % 2 == 0;
                int color = isWhite ? 0xFFFFFFFF : 0xFF808080;
                checkerTexture.setRGB(x, y, color);
            }
        }
        textures.add(checkerTexture);
        textureData.add(extractTextureData(checkerTexture));
        
        // Create faces (front, back, top, bottom, right, left)
        int[][] cubeFaces = {
            {0, 1, 2, 0, 1, 2}, {0, 2, 3, 0, 2, 3}, // front
            {5, 4, 7, 0, 1, 2}, {5, 7, 6, 0, 2, 3}, // back
            {0, 4, 5, 0, 1, 2}, {0, 5, 1, 0, 2, 3}, // bottom
            {2, 6, 7, 0, 1, 2}, {2, 7, 3, 0, 2, 3}, // top
            {1, 5, 6, 0, 1, 2}, {1, 6, 2, 0, 2, 3}, // right
            {4, 0, 3, 0, 1, 2}, {4, 3, 7, 0, 1, 2}  // left
        };
        
        for (int[] face : cubeFaces) {
            faces.add(new int[]{face[0], face[3], 0, face[1], face[4], 0, face[2], face[5], 0});
            faceColors.add(new float[]{1.0f, 1.0f, 1.0f});
            faceTextureIndices.add(0); // Use first texture
        }
        
        calculateModelBounds();
    }
    
    private int[] extractTextureData(BufferedImage texture) {
        int width = texture.getWidth();
        int height = texture.getHeight();
        int[] data = new int[width * height];
        texture.getRGB(0, 0, width, height, data, 0, width);
        return data;
    }

    private void initializeOpenCL() {
        try {
            setExceptionsEnabled(true);

            cl_platform_id[] platforms = new cl_platform_id[1];
            clGetPlatformIDs(1, platforms, null);
            cl_platform_id platform = platforms[0];

            device = new cl_device_id();
            clGetDeviceIDs(platform, CL_DEVICE_TYPE_GPU, 1, new cl_device_id[]{device}, null);

            context = clCreateContext(null, 1, new cl_device_id[]{device}, null, null, null);
            commandQueue = clCreateCommandQueue(context, device, 0, null);

            program = clCreateProgramWithSource(context, 1, new String[]{OPENCL_KERNEL}, null, null);
            try {
                clBuildProgram(program, 1, new cl_device_id[]{device}, null, null, null);
            } catch (CLException e) {
                long[] logSize = new long[1];
                clGetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, 0, null, logSize);
                byte[] log = new byte[(int)logSize[0]];
                clGetProgramBuildInfo(program, device, CL_PROGRAM_BUILD_LOG, log.length, Pointer.to(log), null);
                System.err.println("OpenCL Compilation failed: " + new String(log));
                throw e;
            }

            kernel = clCreateKernel(program, "render_triangles", null);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void initializeRenderBuffer() {
        try {
            if (renderWidth > 0 && renderHeight > 0) {
                renderBuffer = new BufferedImage(renderWidth, renderHeight, BufferedImage.TYPE_INT_ARGB);
                bounds.size.x = renderWidth;
                bounds.size.y = renderHeight;
            } else {
                // Use default size if invalid
                renderBuffer = new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB);
                bounds.size.x = 800;
                bounds.size.y = 600;
            }
        } catch (Exception e) {
            System.err.println("Error initializing render buffer: " + e.getMessage());
            e.printStackTrace();
            // Try to create a minimal buffer as fallback
            try {
                renderBuffer = new BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB);
                bounds.size.x = 800;
                bounds.size.y = 600;
            } catch (Exception e2) {
                System.err.println("Failed to create fallback render buffer: " + e2.getMessage());
            }
        }
    }
    
    public void loadGlbFile(String filePath) {
        try {
            File file = new File(filePath);
            if (!file.exists()) {
                System.err.println("GLB file not found: " + filePath);
                return;
            }
            
            byte[] data = new byte[(int)file.length()];
            try (FileInputStream fis = new FileInputStream(file)) {
                fis.read(data);
            }
            
            loadedGlbPath = filePath;
            loadGlbData(data);
        } catch (IOException e) {
            System.err.println("Error loading GLB file: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    public void loadGlbData(byte[] data) {
        this.glbData = data;
        
        try {
            // Parse GLB format
            ByteBuffer buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            
            // Read header (12 bytes)
            int magic = buffer.getInt();
            if (magic != 0x46546C67) { // "glTF" in little-endian
                System.err.println("Invalid GLB magic number");
                return;
            }
            
            int version = buffer.getInt();
            int length = buffer.getInt();
            
            // Read JSON chunk
            int jsonChunkLength = buffer.getInt();
            int jsonChunkType = buffer.getInt();
            if (jsonChunkType != 0x4E4F534A) { // "JSON" in little-endian
                System.err.println("Invalid JSON chunk type");
                return;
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
            
            // Clear existing data
            vertices.clear();
            texCoords.clear();
            faces.clear();
            faceColors.clear();
            faceTextureIndices.clear();
            textures.clear();
            textureData.clear();
            
            // Parse buffers
            List<byte[]> buffers = new ArrayList<>();
            if (gltf.containsKey("buffers")) {
                List<Map<String, Object>> bufferList = (List<Map<String, Object>>) gltf.get("buffers");
                for (Map<String, Object> buf : bufferList) {
                    int byteLength = ((Number) buf.get("byteLength")).intValue();
                    if (buf.containsKey("uri")) {
                        // Data URI or external file (simplified - assume embedded)
                        String uri = (String) buf.get("uri");
                        if (uri.startsWith("data:")) {
                            // Parse data URI
                            int commaIndex = uri.indexOf(',');
                            String base64Data = uri.substring(commaIndex + 1);
                            byte[] decoded = java.util.Base64.getDecoder().decode(base64Data);
                            buffers.add(decoded);
                        } else {
                            // External file - would need to load separately
                            buffers.add(new byte[byteLength]);
                        }
                    } else {
                        // Binary chunk data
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
            if (gltf.containsKey("images")) {
                List<Map<String, Object>> images = (List<Map<String, Object>>) gltf.get("images");
                for (int i = 0; i < images.size(); i++) {
                    Map<String, Object> image = images.get(i);
                    BufferedImage img = null;
                    
                    if (image.containsKey("uri")) {
                        String uri = (String) image.get("uri");
                        if (uri.startsWith("data:")) {
                            int commaIndex = uri.indexOf(',');
                            String mimeType = uri.substring(5, commaIndex);
                            String base64Data = uri.substring(commaIndex + 1);
                            byte[] imageData = java.util.Base64.getDecoder().decode(base64Data);
                            img = ImageIO.read(new ByteArrayInputStream(imageData));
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
                            }
                        }
                    }
                    
                    if (img != null) {
                        imageMap.put(i, img);
                    }
                }
            }
            
            // Parse textures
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
            
            // Parse materials
            Map<Integer, Integer> materialToTextureMap = new HashMap<>();
            if (gltf.containsKey("materials")) {
                List<Map<String, Object>> materials = (List<Map<String, Object>>) gltf.get("materials");
                for (int i = 0; i < materials.size(); i++) {
                    Map<String, Object> material = materials.get(i);
                    if (material.containsKey("pbrMetallicRoughness")) {
                        Map<String, Object> pbr = (Map<String, Object>) material.get("pbrMetallicRoughness");
                        if (pbr.containsKey("baseColorTexture")) {
                            Map<String, Object> baseColorTex = (Map<String, Object>) pbr.get("baseColorTexture");
                            int textureIndex = ((Number) baseColorTex.get("index")).intValue();
                            materialToTextureMap.put(i, textureIndex);
                        }
                    }
                }
            }
            
            // Parse meshes
            if (gltf.containsKey("meshes")) {
                List<Map<String, Object>> meshes = (List<Map<String, Object>>) gltf.get("meshes");
                for (Map<String, Object> mesh : meshes) {
                    if (mesh.containsKey("primitives")) {
                        List<Map<String, Object>> primitives = (List<Map<String, Object>>) mesh.get("primitives");
                        for (Map<String, Object> primitive : primitives) {
                            parsePrimitive(primitive, accessors, bufferViews, buffers, 
                                         materialToTextureMap, textureToImageMap, imageMap);
                        }
                    }
                }
            }
            
            // Convert images to texture data
            for (BufferedImage img : imageMap.values()) {
                textures.add(img);
                textureData.add(extractTextureData(img));
            }
            
            calculateModelBounds();
            
        } catch (Exception e) {
            System.err.println("Error parsing GLB data: " + e.getMessage());
            e.printStackTrace();
            setDefaultTexturedCube();
        }
    }
    
    private void parsePrimitive(Map<String, Object> primitive, List<Map<String, Object>> accessors,
                               List<Map<String, Object>> bufferViews, List<byte[]> buffers,
                               Map<Integer, Integer> materialToTextureMap,
                               Map<Integer, Integer> textureToImageMap,
                               Map<Integer, BufferedImage> imageMap) {
        // Get material
        int materialIndex = primitive.containsKey("material") ? 
            ((Number) primitive.get("material")).intValue() : -1;
        int textureIndex = -1;
        if (materialIndex >= 0 && materialToTextureMap.containsKey(materialIndex)) {
            int texIdx = materialToTextureMap.get(materialIndex);
            if (textureToImageMap.containsKey(texIdx)) {
                int imgIdx = textureToImageMap.get(texIdx);
                // Find texture index in our textures list
                int texListIdx = 0;
                for (Integer imgKey : imageMap.keySet()) {
                    if (imgKey == imgIdx) {
                        textureIndex = texListIdx;
                        break;
                    }
                    texListIdx++;
                }
            }
        }
        
        // Get attributes
        Map<String, Object> attributes = (Map<String, Object>) primitive.get("attributes");
        int positionAccessor = -1;
        int texCoordAccessor = -1;
        
        if (attributes.containsKey("POSITION")) {
            positionAccessor = ((Number) attributes.get("POSITION")).intValue();
        }
        if (attributes.containsKey("TEXCOORD_0")) {
            texCoordAccessor = ((Number) attributes.get("TEXCOORD_0")).intValue();
        }
        
        // Read position data
        List<float[]> positions = new ArrayList<>();
        if (positionAccessor >= 0 && positionAccessor < accessors.size()) {
            positions = readAccessorData(accessors.get(positionAccessor), bufferViews, buffers, 3);
        }
        
        // Read texture coordinate data
        List<float[]> texCoordsList = new ArrayList<>();
        if (texCoordAccessor >= 0 && texCoordAccessor < accessors.size()) {
            texCoordsList = readAccessorData(accessors.get(texCoordAccessor), bufferViews, buffers, 2);
        }
        
        // Get indices
        int indicesAccessor = -1;
        if (primitive.containsKey("indices")) {
            indicesAccessor = ((Number) primitive.get("indices")).intValue();
        }
        
        List<Integer> indices = new ArrayList<>();
        if (indicesAccessor >= 0 && indicesAccessor < accessors.size()) {
            Map<String, Object> indicesAccessorObj = accessors.get(indicesAccessor);
            List<Integer> indexList = readIndexData(indicesAccessorObj, bufferViews, buffers);
            indices.addAll(indexList);
        } else {
            // No indices - create sequential indices
            for (int i = 0; i < positions.size(); i++) {
                indices.add(i);
            }
        }
        
        // Add vertices and texture coordinates
        int vertexOffset = vertices.size();
        int texCoordOffset = texCoords.size();
        
        vertices.addAll(positions);
        if (!texCoordsList.isEmpty()) {
            texCoords.addAll(texCoordsList);
        } else {
            // Add default texture coordinates
            for (int i = 0; i < positions.size(); i++) {
                texCoords.add(new float[]{0.0f, 0.0f});
            }
        }
        
        // Create faces
        // In glTF, the same index is used for both position and texcoord lookups
        for (int i = 0; i < indices.size(); i += 3) {
            if (i + 2 < indices.size()) {
                int idx0 = indices.get(i);
                int idx1 = indices.get(i + 1);
                int idx2 = indices.get(i + 2);
                
                int i0 = vertexOffset + idx0;
                int i1 = vertexOffset + idx1;
                int i2 = vertexOffset + idx2;
                
                // Use the same indices for texture coordinates (glTF convention)
                // Check bounds against texCoordsList size, not loop counter
                int t0 = texCoordOffset + (idx0 < texCoordsList.size() ? idx0 : 0);
                int t1 = texCoordOffset + (idx1 < texCoordsList.size() ? idx1 : 0);
                int t2 = texCoordOffset + (idx2 < texCoordsList.size() ? idx2 : 0);
                
                faces.add(new int[]{i0, t0, 0, i1, t1, 0, i2, t2, 0});
                faceColors.add(new float[]{1.0f, 1.0f, 1.0f});
                faceTextureIndices.add(textureIndex);
            }
        }
    }
    
    private List<float[]> readAccessorData(Map<String, Object> accessor, 
                                          List<Map<String, Object>> bufferViews,
                                          List<byte[]> buffers, int components) {
        List<float[]> result = new ArrayList<>();
        
        int bufferViewIndex = ((Number) accessor.get("bufferView")).intValue();
        int count = ((Number) accessor.get("count")).intValue();
        String type = (String) accessor.get("type");
        int byteOffset = accessor.containsKey("byteOffset") ? 
            ((Number) accessor.get("byteOffset")).intValue() : 0;
        
        if (bufferViewIndex >= 0 && bufferViewIndex < bufferViews.size()) {
            Map<String, Object> bufferView = bufferViews.get(bufferViewIndex);
            int bufferIndex = ((Number) bufferView.get("buffer")).intValue();
            int bufferViewByteOffset = bufferView.containsKey("byteOffset") ? 
                ((Number) bufferView.get("byteOffset")).intValue() : 0;
            int bufferViewByteLength = ((Number) bufferView.get("byteLength")).intValue();
            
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
    
    private List<Integer> readIndexData(Map<String, Object> accessor,
                                       List<Map<String, Object>> bufferViews,
                                       List<byte[]> buffers) {
        List<Integer> result = new ArrayList<>();
        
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

    private void calculateModelBounds() {
        if (vertices.isEmpty()) {
            modelCenter = new float[]{0, 0, 0};
            baseModelScale = 100.0f;
            return;
        }
        
        float minX = Float.MAX_VALUE, maxX = Float.MIN_VALUE;
        float minY = Float.MAX_VALUE, maxY = Float.MIN_VALUE;
        float minZ = Float.MAX_VALUE, maxZ = Float.MIN_VALUE;
        
        for (float[] vertex : vertices) {
            minX = Math.min(minX, vertex[0]);
            maxX = Math.max(maxX, vertex[0]);
            minY = Math.min(minY, vertex[1]);
            maxY = Math.max(maxY, vertex[1]);
            minZ = Math.min(minZ, vertex[2]);
            maxZ = Math.max(maxZ, vertex[2]);
        }
        
        modelCenter[0] = (minX + maxX) / 2;
        modelCenter[1] = (minY + maxY) / 2;
        modelCenter[2] = (minZ + maxZ) / 2;
        
        float sizeX = maxX - minX;
        float sizeY = maxY - minY;
        float sizeZ = maxZ - minZ;
        float maxSize = Math.max(sizeX, Math.max(sizeY, sizeZ));
        
        baseModelScale = maxSize > 0 ? Math.min(renderWidth, renderHeight) * 0.4f / maxSize : 100.0f;
    }

    private float[] createRotationMatrix() {
        float cx = (float) Math.cos(rotationX);
        float sx = (float) Math.sin(rotationX);
        float cy = (float) Math.cos(rotationY);
        float sy = (float) Math.sin(rotationY);
        float cz = (float) Math.cos(rotationZ);
        float sz = (float) Math.sin(rotationZ);
        
        return new float[]{
            cy * cz, -cy * sz, sy, 0,
            sx * sy * cz + cx * sz, -sx * sy * sz + cx * cz, -sx * cy, 0,
            -cx * sy * cz + sx * sz, cx * sy * sz + sx * cz, cx * cy, 0,
            0, 0, 0, 1
        };
    }

    private synchronized void render() {
        // Ensure render buffer is initialized
        if (renderBuffer == null) {
            initializeRenderBuffer();
        }
        
        if (renderBuffer == null) {
            return; // Still null after initialization attempt, skip rendering
        }
        
        if (vertices.isEmpty() || faces.isEmpty() || kernel == null || context == null || commandQueue == null) {
            Graphics2D g2d = renderBuffer.createGraphics();
            g2d.setColor(Color.BLACK);
            g2d.fillRect(0, 0, renderWidth, renderHeight);
            g2d.dispose();
            return;
        }

        try {
            // Prepare vertex data
            float[] vertexData = new float[vertices.size() * 3];
            for (int i = 0; i < vertices.size(); i++) {
                vertexData[i * 3 + 0] = vertices.get(i)[0];
                vertexData[i * 3 + 1] = vertices.get(i)[1];
                vertexData[i * 3 + 2] = vertices.get(i)[2];
            }
            
            // Prepare texture coordinate data
            float[] texCoordData = new float[texCoords.size() * 2];
            for (int i = 0; i < texCoords.size(); i++) {
                texCoordData[i * 2 + 0] = texCoords.get(i)[0];
                texCoordData[i * 2 + 1] = texCoords.get(i)[1];
            }
            
            // Prepare face data
            int[] faceData = new int[faces.size() * 9];
            for (int i = 0; i < faces.size(); i++) {
                System.arraycopy(faces.get(i), 0, faceData, i * 9, 9);
            }
            
            // Prepare face colors
            float[] faceColorData = new float[faceColors.size() * 3];
            for (int i = 0; i < faceColors.size(); i++) {
                faceColorData[i * 3 + 0] = faceColors.get(i)[0];
                faceColorData[i * 3 + 1] = faceColors.get(i)[1];
                faceColorData[i * 3 + 2] = faceColors.get(i)[2];
            }
            
            // Prepare face texture indices
            int[] faceTextureIndexData = new int[faceTextureIndices.size()];
            for (int i = 0; i < faceTextureIndices.size(); i++) {
                faceTextureIndexData[i] = faceTextureIndices.get(i);
            }
            
            // Prepare texture data
            List<int[]> allTextureData = new ArrayList<>();
            List<Integer> textureWidths = new ArrayList<>();
            List<Integer> textureHeights = new ArrayList<>();
            
            for (int i = 0; i < textures.size(); i++) {
                BufferedImage tex = textures.get(i);
                if (i < textureData.size()) {
                    int[] texData = textureData.get(i);
                    allTextureData.add(texData);
                    textureWidths.add(tex.getWidth());
                    textureHeights.add(tex.getHeight());
                }
            }
            
            // Flatten texture data - ensure we have at least one pixel
            int totalTexPixels = 0;
            for (int[] texData : allTextureData) {
                if (texData != null && texData.length > 0) {
                    totalTexPixels += texData.length;
                }
            }
            
            // Always create at least a minimal buffer to avoid null pointer issues
            if (totalTexPixels == 0) {
                totalTexPixels = 1;
            }
            
            int[] flattenedTextureData = new int[totalTexPixels];
            int offset = 0;
            for (int[] texData : allTextureData) {
                if (texData != null && texData.length > 0) {
                    System.arraycopy(texData, 0, flattenedTextureData, offset, texData.length);
                    offset += texData.length;
                }
            }
            
            // Ensure arrays are never empty (at least 1 element for OpenCL safety)
            int numTextures = Math.max(1, textures.size());
            int[] textureWidthArray = new int[numTextures];
            int[] textureHeightArray = new int[numTextures];
            for (int i = 0; i < textureWidths.size() && i < numTextures; i++) {
                textureWidthArray[i] = textureWidths.get(i);
                textureHeightArray[i] = textureHeights.get(i);
            }
            // Fill remaining with defaults if needed (shouldn't happen, but safety)
            for (int i = textureWidths.size(); i < numTextures; i++) {
                textureWidthArray[i] = 1;
                textureHeightArray[i] = 1;
            }
            
            float[] rotationMatrix = createRotationMatrix();
            
            // Initialize buffers
            int[] colorBuffer = new int[renderWidth * renderHeight];
            float[] depthBuffer = new float[renderWidth * renderHeight];
            
            for (int i = 0; i < depthBuffer.length; i++) {
                depthBuffer[i] = 1000.0f;
            }
            
            for (int i = 0; i < colorBuffer.length; i++) {
                colorBuffer[i] = 0xFF000000;
            }

            // Create OpenCL buffers
            cl_mem vertexBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_float * vertexData.length, Pointer.to(vertexData), null);
            cl_mem texCoordBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_float * texCoordData.length, Pointer.to(texCoordData), null);
            cl_mem faceBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * faceData.length, Pointer.to(faceData), null);
            cl_mem faceColorBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_float * faceColorData.length, Pointer.to(faceColorData), null);
            cl_mem faceTextureIndexBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * faceTextureIndexData.length, Pointer.to(faceTextureIndexData), null);
            // Always create texture buffers (never null) - use at least 1 element
            cl_mem textureDataBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * flattenedTextureData.length, Pointer.to(flattenedTextureData), null);
            cl_mem textureWidthBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * textureWidthArray.length, Pointer.to(textureWidthArray), null);
            cl_mem textureHeightBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * textureHeightArray.length, Pointer.to(textureHeightArray), null);
            
            cl_mem rotationBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_float * rotationMatrix.length, Pointer.to(rotationMatrix), null);
            cl_mem colorBufferCL = clCreateBuffer(context, CL_MEM_WRITE_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * colorBuffer.length, Pointer.to(colorBuffer), null);
            cl_mem depthBufferCL = clCreateBuffer(context, CL_MEM_READ_WRITE | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_float * depthBuffer.length, Pointer.to(depthBuffer), null);

            // Set kernel arguments
            int argIndex = 0;
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(vertexBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(texCoordBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(faceBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(faceColorBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(faceTextureIndexBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(textureDataBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(textureWidthBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(textureHeightBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(rotationBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(colorBufferCL));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(depthBufferCL));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{faces.size()}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{renderWidth}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{renderHeight}));
            // Apply zoom to base model scale
            float modelScale = baseModelScale * zoomFactor;
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{modelScale}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{modelCenter[0]}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{modelCenter[1]}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{modelCenter[2]}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{enableShading ? 1 : 0}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{enableBackfaceCulling ? 1 : 0}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{enableTextures ? 1 : 0}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{zFightingBias}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{vertices.size()}));
            // Pass actual texture count (kernel will check if > 0)
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{textures.size()}));
            // Pass texture coordinate count for bounds checking
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{texCoords.size()}));

            // Execute kernel
            long[] globalWorkSize = new long[]{faces.size()};
            clEnqueueNDRangeKernel(commandQueue, kernel, 1, null, globalWorkSize, null, 0, null, null);

            // Read back the color buffer
            clEnqueueReadBuffer(commandQueue, colorBufferCL, CL_TRUE, 0,
                    Sizeof.cl_int * colorBuffer.length, Pointer.to(colorBuffer), 0, null, null);

            // Update the render buffer
            renderBuffer.setRGB(0, 0, renderWidth, renderHeight, colorBuffer, 0, renderWidth);

            // Cleanup
            clReleaseMemObject(vertexBuffer);
            clReleaseMemObject(texCoordBuffer);
            clReleaseMemObject(faceBuffer);
            clReleaseMemObject(faceColorBuffer);
            clReleaseMemObject(faceTextureIndexBuffer);
            clReleaseMemObject(textureDataBuffer);
            clReleaseMemObject(textureWidthBuffer);
            clReleaseMemObject(textureHeightBuffer);
            clReleaseMemObject(rotationBuffer);
            clReleaseMemObject(colorBufferCL);
            clReleaseMemObject(depthBufferCL);

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void draw(Graphics2D g2d) {
        render();
		if (renderBuffer != null) {
			g2d.drawImage(renderBuffer, 0, 0, null);
		}
		g2d.setColor(isFocused() ? NeoTheme.ACCENT : NeoTheme.BORDER);
		g2d.drawRoundRect(0, 0, renderWidth - 1, renderHeight - 1, 12, 12);
    }

    @Override
    public void think(Float delta) {
        if (isHovered() && isEnabled()) {
            hoverCursor = handCursor;
        }
    }

    @Override
    public void onFocus() {}

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (isHovered() && button == ButtonType.LEFT && isEnabled()) {
            isDragging = true;
            lastMouseX = (int) mouse.x;
            lastMouseY = (int) mouse.y;
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        isDragging = false;
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        if (isHovered() && isEnabled()) {
            // Adjust zoom based on scroll amount (negative amount = zoom in, positive = zoom out)
            float zoomDelta = -amount * ZOOM_SENSITIVITY;
            zoomFactor = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoomFactor + zoomDelta));
            
            graphicsPanel.repaint();
        }
    }

    @Override
    public void mouseClicked(MouseEvent e) {}

    @Override
    public void mousePressed(MouseEvent e) {}

    @Override
    public void mouseReleased(MouseEvent e) {}

    @Override
    public void mouseEntered(MouseEvent e) {}

    @Override
    public void mouseExited(MouseEvent e) {}

    @Override
    public void mouseDragged(MouseEvent e) {
        if (isDragging) {
            int deltaX = e.getX() - lastMouseX;
            int deltaY = e.getY() - lastMouseY;
            
            rotationY -= deltaX * 0.01f;
            rotationX -= deltaY * 0.01f;
            
            lastMouseX = e.getX();
            lastMouseY = e.getY();
            
            graphicsPanel.repaint();
        }
    }

    @Override
    public void mouseMoved(MouseEvent e) {}

    @Override
    public Object getValue() {
        return loadedGlbPath;
    }

    @Override
    public void setValue(Object value) {
        if (value instanceof String) {
            loadGlbFile((String) value);
        } else if (value instanceof byte[]) {
            loadGlbData((byte[]) value);
        }
    }

    public void setRotation(float x, float y, float z) {
        rotationX = x;
        rotationY = y;
        rotationZ = z;
    }

    public float[] getRotation() {
        return new float[]{rotationX, rotationY, rotationZ};
    }
    
    public void setShading(boolean enabled) {
        this.enableShading = enabled;
    }
    
    public boolean isShading() {
        return enableShading;
    }
    
    public void setBackfaceCulling(boolean enabled) {
        this.enableBackfaceCulling = enabled;
    }
    
    public boolean isBackfaceCulling() {
        return enableBackfaceCulling;
    }
    
    public void setTexturesEnabled(boolean enabled) {
        this.enableTextures = enabled;
    }
    
    public boolean isTexturesEnabled() {
        return enableTextures;
    }
    
    public void setZFightingBias(float bias) {
        this.zFightingBias = Math.max(0.0001f, Math.min(0.01f, bias));
    }
    
    public float getZFightingBias() {
        return zFightingBias;
    }
    
    public int getTriangleCount() {
        return faces.size();
    }
    
    public int getVertexCount() {
        return vertices.size();
    }
    
    public int getTextureCount() {
        return textures.size();
    }
    
    public String getLoadedGlbPath() {
        return loadedGlbPath;
    }

    @Override
    public synchronized void destroy() {
        graphicsPanel.removeMouseListener(this);
        graphicsPanel.removeMouseMotionListener(this);
        if (kernel != null) clReleaseKernel(kernel);
        if (program != null) clReleaseProgram(program);
        if (commandQueue != null) clReleaseCommandQueue(commandQueue);
        if (context != null) clReleaseContext(context);
        kernel = null;
        program = null;
        commandQueue = null;
        context = null;
        super.destroy();
    }
}
