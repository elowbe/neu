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
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class ObjRendererDisplay extends Display implements ValuableDisplay, MouseListener, MouseMotionListener {
    private static final long serialVersionUID = 1L;
    
    // OpenCL components
    private cl_context context;
    private cl_command_queue commandQueue;
    private cl_program program;
    private cl_kernel kernel;
    private cl_kernel shadeKernel;
    private cl_device_id device;
    private final Object openClLock = new Object();
    private boolean openClReleased = false;
    
    // Rendering parameters
    private int renderWidth = 800;
    private int renderHeight = 600;
    private volatile BufferedImage renderBuffer;
    private int[] frameColorBuffer;
    private int[] frameDepthBuffer;
    private final ExecutorService renderExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "ObjRendererDisplay-Renderer");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean renderInProgress = new AtomicBoolean(false);
    private volatile boolean renderDirty = true;
    
    // Model data
    private String objString = "";
    private List<float[]> vertices = new ArrayList<>();
    private List<float[]> normals = new ArrayList<>();
    private List<float[]> texCoords = new ArrayList<>();
    private List<int[]> faces = new ArrayList<>();
    private List<float[]> faceColors = new ArrayList<>();
    private Map<String, float[]> materials = new HashMap<>();
    private String currentMaterial = "default";
    private final Object modelLock = new Object();
    private float[] meshVertexData = new float[0];
    private int[] meshFaceData = new int[0];
    private float[] meshFaceColorData = new float[0];
    private int meshVertexCount = 0;
    private int meshTriangleCount = 0;
    
    // Rotation state
    private float rotationX = 0.0f;
    private float rotationY = 0.0f;
    private float rotationZ = 0.0f;
    private final Object rotationLock = new Object();
    private float[] orientationMatrix = identityMatrix();
    
    // Mouse interaction
    private boolean isDragging = false;
    private int lastMouseX, lastMouseY;
    private static final Cursor handCursor = new Cursor(Cursor.HAND_CURSOR);
    
    // Model bounds for centering
    private float[] modelCenter = {0, 0, 0};
    private float modelScale = 1.0f;
    private float zoomFactor = 1.0f;
    private static final float MIN_ZOOM = 0.1f;
    private static final float MAX_ZOOM = 10.0f;
    private static final float ZOOM_SENSITIVITY = 0.1f;
    
    // Shading control
    private boolean enableShading = true;
    
    // Triangle culling control
    private boolean enableBackfaceCulling = true;
    
    // Z-fighting prevention
    private float zFightingBias = 0.001f;
    
    // Auto-rotation control
    private boolean enableAutoRotation = true;
    private float autoRotationSpeed = 1.0f;
    private float autoRotationTime = 0.0f;

    // Completely rewritten OpenCL kernel with better depth handling and no z-fighting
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
            // Apply slight depth compression to reduce z-fighting
            float compressed_z = vertex.z * 0.999f;
            return (float3)(
                vertex.x * scale + width * 0.5f,
                height * 0.5f - vertex.y * scale,  // Flip Y for screen coordinates
                compressed_z  // Slightly compressed depth for better precision
            );
        }
        
        // Calculate triangle area using cross product
        float triangle_area(float2 a, float2 b, float2 c) {
            return 0.5f * fabs((b.x - a.x) * (c.y - a.y) - (c.x - a.x) * (b.y - a.y));
        }
        
        // Compute barycentric coordinates for point p in triangle (a, b, c)
        float3 compute_barycentric(float2 p, float2 a, float2 b, float2 c) {
            // Use more robust barycentric coordinate calculation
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
                return (float3)(-1.0f, -1.0f, -1.0f); // Degenerate triangle
            }
            
            float inv_denom = 1.0f / denom;
            float u = (dot11 * dot02 - dot01 * dot12) * inv_denom;
            float v = (dot00 * dot12 - dot01 * dot02) * inv_denom;
            float w = 1.0f - u - v;
            
            return (float3)(w, u, v); // Return (w, u, v) where w + u + v = 1
        }
        
        __kernel void render_triangles(
            __global const float* vertices,
            __global const int* faces,
            __global const float* face_colors,
            __global const float* rotation_matrix,
            __global int* color_buffer,
            volatile __global int* depth_buffer,
            const int num_triangles,
            const int width,
            const int height,
            const float scale,
            const float center_x,
            const float center_y,
            const float center_z,
            const int enable_shading,
            const int enable_backface_culling,
            const float z_fighting_bias,
            const float depth_min,
            const float depth_range,
            const int num_vertices,
            const int triangle_id_bits,
            const int triangle_id_mask,
            const int depth_levels
        ) {
            int triangle_id = get_global_id(0);
            
            if (triangle_id >= num_triangles) return;
            
            // Get vertex indices for this triangle
            int face_offset = triangle_id * 3;
            int v0_idx = faces[face_offset + 0];
            int v1_idx = faces[face_offset + 1];
            int v2_idx = faces[face_offset + 2];
            
            // Bounds check
            if (v0_idx < 0 || v0_idx >= num_vertices ||
                v1_idx < 0 || v1_idx >= num_vertices ||
                v2_idx < 0 || v2_idx >= num_vertices) {
                return;
            }
            
            // Get vertices and center them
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
            
            // Apply rotation transformation
            v0 = transform_vertex(v0, rotation_matrix);
            v1 = transform_vertex(v1, rotation_matrix);
            v2 = transform_vertex(v2, rotation_matrix);
            
            // Calculate face normal for lighting
            float3 edge1 = v1 - v0;
            float3 edge2 = v2 - v0;
            float3 normal = normalize(cross(edge1, edge2));
            
            // Backface culling check (if enabled) - use view direction dot product
            if (enable_backface_culling) {
                // Camera is looking down negative Z, so backfaces have positive Z normal
                float3 view_dir = (float3)(0.0f, 0.0f, -1.0f);
                if (dot(normal, view_dir) < 0.0f) {
                    return; // Skip back-facing triangles
                }
            }
            
            // Project to screen coordinates
            float3 s0 = project_to_screen(v0, scale, width, height);
            float3 s1 = project_to_screen(v1, scale, width, height);
            float3 s2 = project_to_screen(v2, scale, width, height);
            
            // Skip only truly degenerate triangles before rasterization.
            float area = triangle_area((float2)(s0.x, s0.y), (float2)(s1.x, s1.y), (float2)(s2.x, s2.y));
            if (area < 0.01f) return;
            
            // Calculate bounding box
            int min_x = max(0, (int)floor(min(s0.x, min(s1.x, s2.x))));
            int max_x = min(width - 1, (int)ceil(max(s0.x, max(s1.x, s2.x))));
            int min_y = max(0, (int)floor(min(s0.y, min(s1.y, s2.y))));
            int max_y = min(height - 1, (int)ceil(max(s0.y, max(s1.y, s2.y))));
            if (max_x < min_x || max_y < min_y) return;
            
            // Get face color
            float3 base_color = (float3)(
                face_colors[triangle_id * 3 + 0],
                face_colors[triangle_id * 3 + 1],
                face_colors[triangle_id * 3 + 2]
            );
            
            // Calculate simple flat lighting per polygon for shape contrast.
            float light_intensity = 1.0f;
            if (enable_shading) {
                float3 light_dir = normalize((float3)(-0.35f, 0.65f, -0.68f));
                light_intensity = 0.35f + 0.65f * max(0.0f, dot(normal, light_dir));
            }
            
            float3 final_color = base_color * light_intensity;
            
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
                    
                                         // Check if pixel is inside triangle (with small tolerance for edge cases)
                     float epsilon = -1e-6f;
                     if (barycentric.x >= epsilon && barycentric.y >= epsilon && barycentric.z >= epsilon) {
                        float depth = barycentric.x * s0.z + barycentric.y * s1.z + barycentric.z * s2.z;
                        int pixel_idx = y * width + x;

                        float normalized_depth = clamp((depth - depth_min) / depth_range, 0.0f, 1.0f);
                        int depth_bucket = (int)(normalized_depth * (depth_levels - 1));

                        // Pack depth and triangle id into one atomic value so the winner is stable.
                        int depth_key = (depth_bucket << triangle_id_bits) | (triangle_id & triangle_id_mask);
                        atomic_min(&depth_buffer[pixel_idx], depth_key);
                    }
                }
            }
        }

        __kernel void shade_winners(
            __global const float* vertices,
            __global const int* faces,
            __global const float* face_colors,
            __global const float* rotation_matrix,
            __global const int* depth_buffer,
            __global int* color_buffer,
            const int num_triangles,
            const int width,
            const int height,
            const float center_x,
            const float center_y,
            const float center_z,
            const int enable_shading,
            const int num_vertices,
            const int triangle_id_mask
        ) {
            int pixel_idx = get_global_id(0);
            int num_pixels = width * height;
            if (pixel_idx >= num_pixels) return;

            int depth_key = depth_buffer[pixel_idx];
            if (depth_key == 2147483647) {
                color_buffer[pixel_idx] = 0xFF000000;
                return;
            }

            int triangle_id = depth_key & triangle_id_mask;
            if (triangle_id < 0 || triangle_id >= num_triangles) {
                color_buffer[pixel_idx] = 0xFF000000;
                return;
            }

            int face_offset = triangle_id * 3;
            int v0_idx = faces[face_offset + 0];
            int v1_idx = faces[face_offset + 1];
            int v2_idx = faces[face_offset + 2];

            if (v0_idx < 0 || v0_idx >= num_vertices ||
                v1_idx < 0 || v1_idx >= num_vertices ||
                v2_idx < 0 || v2_idx >= num_vertices) {
                color_buffer[pixel_idx] = 0xFF000000;
                return;
            }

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

            v0 = transform_vertex(v0, rotation_matrix);
            v1 = transform_vertex(v1, rotation_matrix);
            v2 = transform_vertex(v2, rotation_matrix);

            float3 normal = normalize(cross(v1 - v0, v2 - v0));
            float3 base_color = (float3)(
                face_colors[triangle_id * 3 + 0],
                face_colors[triangle_id * 3 + 1],
                face_colors[triangle_id * 3 + 2]
            );

            float light_intensity = 1.0f;
            if (enable_shading) {
                float3 light_dir = normalize((float3)(-0.35f, 0.65f, -0.68f));
                light_intensity = 0.35f + 0.65f * max(0.0f, dot(normal, light_dir));
            }

            float3 final_color = base_color * light_intensity;
            int r = (int)clamp(final_color.x * 255.0f, 0.0f, 255.0f);
            int g = (int)clamp(final_color.y * 255.0f, 0.0f, 255.0f);
            int b = (int)clamp(final_color.z * 255.0f, 0.0f, 255.0f);

            color_buffer[pixel_idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    """;

    public ObjRendererDisplay(GraphicsPanel graphicsPanel, int renderWidth, int renderHeight) {
        super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, renderWidth, renderHeight));
        this.renderWidth = renderWidth;
        this.renderHeight = renderHeight;
        graphicsPanel.addMouseListener(this);
        graphicsPanel.addMouseMotionListener(this);
        
        // Initialize default material
        materials.put("default", new float[]{0.7f, 0.7f, 0.7f});
        
        initializeOpenCL();
        initializeRenderBuffer();
        setDefaultCube();
        requestRender();
    }
    
    private void setDefaultCube() {
        String defaultObj = """
            # Default Cube with vc vertex colors (compatible with DepthRotationGpuMeshNode)
            v -1.0 -1.0  1.0
            vc 1.0 0.0 0.0
            v  1.0 -1.0  1.0
            vc 0.0 1.0 0.0
            v  1.0  1.0  1.0
            vc 0.0 0.0 1.0
            v -1.0  1.0  1.0
            vc 1.0 1.0 0.0
            v -1.0 -1.0 -1.0
            vc 1.0 0.0 1.0
            v  1.0 -1.0 -1.0
            vc 0.0 1.0 1.0
            v  1.0  1.0 -1.0
            vc 0.5 0.5 0.5
            v -1.0  1.0 -1.0
            vc 0.8 0.2 0.6
            
            f 1 2 3
            f 1 3 4
            f 5 8 7
            f 5 7 6
            f 1 5 6
            f 1 6 2
            f 3 7 8
            f 3 8 4
            f 2 6 7
            f 2 7 3
            f 1 4 8
            f 1 8 5
        """;
        setValue(defaultObj);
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
            shadeKernel = clCreateKernel(program, "shade_winners", null);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void initializeRenderBuffer() {
        renderBuffer = new BufferedImage(renderWidth, renderHeight, BufferedImage.TYPE_INT_ARGB);
        frameColorBuffer = new int[renderWidth * renderHeight];
        frameDepthBuffer = new int[renderWidth * renderHeight];
        clearRenderBuffer();
        bounds.size.x = renderWidth;
        bounds.size.y = renderHeight;
    }

    private void parseObjString(String objString) {
        synchronized (modelLock) {
            vertices.clear();
            normals.clear();
            texCoords.clear();
            faces.clear();
            faceColors.clear();
            materials.clear();
            meshVertexData = new float[0];
            meshFaceData = new int[0];
            meshFaceColorData = new float[0];
            meshVertexCount = 0;
            meshTriangleCount = 0;
            
            materials.put("default", new float[]{0.7f, 0.7f, 0.7f});
            currentMaterial = "default";

            try {
                BufferedReader reader = new BufferedReader(new StringReader(objString));
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;

                    String[] parts = line.split("\\s+");

                    try {
                        switch (parts[0]) {
                        case "v":
                            if (parts.length >= 4) {
                                float[] vertex = new float[]{
                                    Float.parseFloat(parts[1]),
                                    Float.parseFloat(parts[2]),
                                    Float.parseFloat(parts[3])
                                };
                                // Check for vertex colors (r g b after x y z)
                                if (parts.length >= 7) {
                                    vertex = new float[]{vertex[0], vertex[1], vertex[2],
                                        Float.parseFloat(parts[4]),
                                        Float.parseFloat(parts[5]),
                                        Float.parseFloat(parts[6])
                                    };
                                }
                                vertices.add(vertex);
                            }
                            break;
                        case "vt":
                            // Texture coordinates are not used by this renderer.
                            break;
                        case "vn":
                            // OBJ normals are not used; flat face normals are computed on the GPU.
                            break;
                        case "usemtl":
                            if (parts.length >= 2) {
                                currentMaterial = parts[1];
                                if (!materials.containsKey(currentMaterial)) {
                                    materials.put(currentMaterial, new float[]{0.7f, 0.7f, 0.7f});
                                }
                            }
                            break;
                        case "newmtl":
                            if (parts.length >= 2) {
                                String matName = parts[1];
                                materials.put(matName, new float[]{0.7f, 0.7f, 0.7f});
                            }
                            break;
                        case "Kd":
                            if (parts.length >= 4 && !materials.isEmpty()) {
                                String lastMaterial = materials.keySet().iterator().next();
                                for (String mat : materials.keySet()) {
                                    lastMaterial = mat;
                                }
                                materials.put(lastMaterial, new float[]{
                                    Float.parseFloat(parts[1]), // r
                                    Float.parseFloat(parts[2]), // g
                                    Float.parseFloat(parts[3])  // b
                                });
                            }
                            break;
                        case "vc": // Vertex color extension (used by DepthRotationGpuMeshNode)
                            if (parts.length >= 4 && !vertices.isEmpty()) {
                                // Get the last vertex and add color information
                                int lastVertexIndex = vertices.size() - 1;
                                float[] lastVertex = vertices.get(lastVertexIndex);

                                // If vertex doesn't have color yet, add it
                                if (lastVertex.length == 3) {
                                    float[] vertexWithColor = new float[]{
                                        lastVertex[0], lastVertex[1], lastVertex[2], // x, y, z
                                        Float.parseFloat(parts[1]), // r
                                        Float.parseFloat(parts[2]), // g
                                        Float.parseFloat(parts[3])  // b
                                    };
                                    vertices.set(lastVertexIndex, vertexWithColor);
                                }
                            }
                            break;
                        case "f":
                            if (parts.length >= 4) {
                                parseFace(parts);
                            }
                            break;
                        }
                    } catch (NumberFormatException e) {
                        // Skip malformed lines
                    }
                }
            } catch (IOException e) {
                e.printStackTrace();
            }

            calculateModelBounds();
            rebuildVertexBuffer();
            trimMeshFaceBuffers();
            releaseParsedModelLists();
        }
        requestRender();
    }

    private void rebuildVertexBuffer() {
        meshVertexCount = vertices.size();
        meshVertexData = new float[meshVertexCount * 3];
        for (int i = 0; i < meshVertexCount; i++) {
            float[] vertex = vertices.get(i);
            meshVertexData[i * 3 + 0] = vertex[0];
            meshVertexData[i * 3 + 1] = vertex[1];
            meshVertexData[i * 3 + 2] = vertex[2];
        }
    }

    private void trimMeshFaceBuffers() {
        int faceLength = meshTriangleCount * 3;
        if (meshFaceData.length != faceLength) {
            int[] trimmedFaces = new int[faceLength];
            System.arraycopy(meshFaceData, 0, trimmedFaces, 0, faceLength);
            meshFaceData = trimmedFaces;
        }

        int colorLength = meshTriangleCount * 3;
        if (meshFaceColorData.length != colorLength) {
            float[] trimmedColors = new float[colorLength];
            System.arraycopy(meshFaceColorData, 0, trimmedColors, 0, colorLength);
            meshFaceColorData = trimmedColors;
        }
    }

    private void releaseParsedModelLists() {
        vertices.clear();
        normals.clear();
        texCoords.clear();
        faces.clear();
        faceColors.clear();
        materials.clear();
    }

    private void parseFace(String[] parts) {
        int[] faceVertices = new int[parts.length - 1];

        // Parse face vertices (handle both "v" and "v/vt/vn" formats)
        for (int i = 1; i < parts.length; i++) {
            String[] indices = parts[i].split("/");
            int vIdx = Integer.parseInt(indices[0]) - 1; // OBJ indices are 1-based
            faceVertices[i - 1] = vIdx;
        }

        // Get current material color
        float[] materialColor = materials.get(currentMaterial);
        if (materialColor == null) {
            materialColor = new float[]{0.7f, 0.7f, 0.7f};
        }

        // Triangulate face (fan triangulation)
        for (int i = 1; i < faceVertices.length - 1; i++) {
            int v0 = faceVertices[0];
            int v1 = faceVertices[i];
            int v2 = faceVertices[i + 1];

            // Validate indices
            if (v0 >= 0 && v0 < vertices.size() &&
                v1 >= 0 && v1 < vertices.size() &&
                v2 >= 0 && v2 < vertices.size()) {

                // Determine face color
                float[] faceColor = materialColor;

                // Check if all vertices have color information
                if (vertices.get(v0).length > 3 && 
                    vertices.get(v1).length > 3 && 
                    vertices.get(v2).length > 3) {
                    // Average vertex colors
                    float[] c0 = vertices.get(v0);
                    float[] c1 = vertices.get(v1);
                    float[] c2 = vertices.get(v2);
                    
                    faceColor = new float[]{
                        (c0[3] + c1[3] + c2[3]) / 3.0f,
                        (c0[4] + c1[4] + c2[4]) / 3.0f,
                        (c0[5] + c1[5] + c2[5]) / 3.0f
                    };
                }

                appendMeshTriangle(v0, v1, v2, faceColor);
            }
        }
    }

    private void appendMeshTriangle(int v0, int v1, int v2, float[] faceColor) {
        ensureMeshTriangleCapacity(meshTriangleCount + 1);

        int faceOffset = meshTriangleCount * 3;
        meshFaceData[faceOffset] = v0;
        meshFaceData[faceOffset + 1] = v1;
        meshFaceData[faceOffset + 2] = v2;

        meshFaceColorData[faceOffset] = faceColor[0];
        meshFaceColorData[faceOffset + 1] = faceColor[1];
        meshFaceColorData[faceOffset + 2] = faceColor[2];
        meshTriangleCount++;
    }

    private void ensureMeshTriangleCapacity(int triangleCapacity) {
        int requiredLength = triangleCapacity * 3;
        if (meshFaceData.length >= requiredLength && meshFaceColorData.length >= requiredLength) {
            return;
        }

        int nextLength = Math.max(requiredLength, Math.max(1024 * 3, meshFaceData.length * 2));
        int[] nextFaces = new int[nextLength];
        System.arraycopy(meshFaceData, 0, nextFaces, 0, meshTriangleCount * 3);
        meshFaceData = nextFaces;

        float[] nextColors = new float[nextLength];
        System.arraycopy(meshFaceColorData, 0, nextColors, 0, meshTriangleCount * 3);
        meshFaceColorData = nextColors;
    }

    private void calculateModelBounds() {
        if (vertices.isEmpty()) {
            modelCenter = new float[]{0, 0, 0};
            modelScale = 100.0f;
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
        
        modelScale = maxSize > 0 ? Math.min(renderWidth, renderHeight) * 0.4f / maxSize : 100.0f;
    }

    private float[] createRotationMatrix() {
        synchronized (rotationLock) {
            return orientationMatrix.clone();
        }
    }

    private static float[] identityMatrix() {
        return new float[]{
            1, 0, 0, 0,
            0, 1, 0, 0,
            0, 0, 1, 0,
            0, 0, 0, 1
        };
    }

    private static float[] createEulerRotationMatrix(float x, float y, float z) {
        float cx = (float) Math.cos(x);
        float sx = (float) Math.sin(x);
        float cy = (float) Math.cos(y);
        float sy = (float) Math.sin(y);
        float cz = (float) Math.cos(z);
        float sz = (float) Math.sin(z);

        // Combined rotation matrix (Z * Y * X)
        return new float[]{
            cy * cz, -cy * sz, sy, 0,
            sx * sy * cz + cx * sz, -sx * sy * sz + cx * cz, -sx * cy, 0,
            -cx * sy * cz + sx * sz, cx * sy * sz + sx * cz, cx * cy, 0,
            0, 0, 0, 1
        };
    }

    private static float[] createScreenRotationMatrix(float deltaX, float deltaY) {
        float cx = (float) Math.cos(deltaY);
        float sx = (float) Math.sin(deltaY);
        float cy = (float) Math.cos(deltaX);
        float sy = (float) Math.sin(deltaX);

        float[] rotateX = new float[]{
            1, 0, 0, 0,
            0, cx, -sx, 0,
            0, sx, cx, 0,
            0, 0, 0, 1
        };
        float[] rotateY = new float[]{
            cy, 0, sy, 0,
            0, 1, 0, 0,
            -sy, 0, cy, 0,
            0, 0, 0, 1
        };
        return multiplyMatrices(rotateY, rotateX);
    }

    private static float[] multiplyMatrices(float[] a, float[] b) {
        float[] result = new float[16];
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                result[row * 4 + col] =
                    a[row * 4] * b[col] +
                    a[row * 4 + 1] * b[4 + col] +
                    a[row * 4 + 2] * b[8 + col] +
                    a[row * 4 + 3] * b[12 + col];
            }
        }
        return result;
    }

    private void applyScreenSpaceRotation(float deltaX, float deltaY) {
        synchronized (rotationLock) {
            float[] screenRotation = createScreenRotationMatrix(deltaX, deltaY);
            orientationMatrix = multiplyMatrices(screenRotation, orientationMatrix);
            rotationY += deltaX;
            rotationX += deltaY;
        }
        requestRender();
    }

    private void requestRender() {
        renderDirty = true;
        if (openClReleased || isDestroyed()) {
            return;
        }
        if (!renderInProgress.compareAndSet(false, true)) {
            return;
        }

        try {
            renderExecutor.execute(() -> {
                try {
                    while (renderDirty && !openClReleased && !isDestroyed()) {
                        renderDirty = false;
                        render();
                    }
                } finally {
                    renderInProgress.set(false);
                    if (renderDirty && !openClReleased && !isDestroyed()) {
                        requestRender();
                    } else if (!openClReleased && !isDestroyed()) {
                        graphicsPanel.repaint();
                    }
                }
            });
        } catch (RuntimeException e) {
            renderInProgress.set(false);
        }
    }

    private void render() {
        synchronized (openClLock) {
            if (openClReleased || kernel == null || shadeKernel == null) {
                clearRenderBuffer();
                return;
            }

        cl_mem vertexBuffer = null;
        cl_mem faceBuffer = null;
        cl_mem faceColorBuffer = null;
        cl_mem rotationBuffer = null;
        cl_mem colorBufferCL = null;
        cl_mem depthBufferCL = null;

        try {
            float[] vertexData;
            int[] faceData;
            float[] faceColorData;
            float[] renderCenter;
            float renderScale;
            int vertexCount;
            int triangleCount;

            synchronized (modelLock) {
                vertexCount = meshVertexCount;
                triangleCount = meshTriangleCount;

                if (vertexCount == 0 || triangleCount == 0) {
                    clearRenderBuffer();
                    return;
                }

                vertexData = meshVertexData;
                faceData = meshFaceData;
                faceColorData = meshFaceColorData;
                renderCenter = modelCenter.clone();
                renderScale = modelScale * zoomFactor;
            }
            
            float[] rotationMatrix = createRotationMatrix();
            float depthMin = Float.MAX_VALUE;
            float depthMax = -Float.MAX_VALUE;
            for (int i = 0; i < vertexCount; i++) {
                float x = vertexData[i * 3 + 0] - renderCenter[0];
                float y = vertexData[i * 3 + 1] - renderCenter[1];
                float z = vertexData[i * 3 + 2] - renderCenter[2];
                float transformedZ = rotationMatrix[8] * x + rotationMatrix[9] * y + rotationMatrix[10] * z + rotationMatrix[11];
                depthMin = Math.min(depthMin, transformedZ);
                depthMax = Math.max(depthMax, transformedZ);
            }
            float depthRange = depthMax - depthMin;
            if (depthRange < 0.000001f) {
                depthRange = 1.0f;
            } else {
                depthMin -= depthRange * 0.001f;
                depthRange *= 1.002f;
            }
            int triangleIdBits = Math.max(1, 32 - Integer.numberOfLeadingZeros(Math.max(1, triangleCount - 1)));
            triangleIdBits = Math.min(triangleIdBits, 24);
            int triangleIdMask = (1 << triangleIdBits) - 1;
            int depthBits = Math.max(1, 31 - triangleIdBits);
            int depthLevels = (1 << depthBits) - 1;
            
            int[] colorBuffer = ensureFrameColorBuffer();
            int[] depthBuffer = ensureFrameDepthBuffer();
            
            // Initialize depth buffer to the farthest possible integer depth key.
            for (int i = 0; i < depthBuffer.length; i++) {
                depthBuffer[i] = Integer.MAX_VALUE;
            }

            // Create OpenCL buffers
            vertexBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_float * vertexData.length, Pointer.to(vertexData), null);
            faceBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * faceData.length, Pointer.to(faceData), null);
            faceColorBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_float * faceColorData.length, Pointer.to(faceColorData), null);
            rotationBuffer = clCreateBuffer(context, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_float * rotationMatrix.length, Pointer.to(rotationMatrix), null);
            colorBufferCL = clCreateBuffer(context, CL_MEM_WRITE_ONLY | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * colorBuffer.length, Pointer.to(colorBuffer), null);
            depthBufferCL = clCreateBuffer(context, CL_MEM_READ_WRITE | CL_MEM_COPY_HOST_PTR,
                    Sizeof.cl_int * depthBuffer.length, Pointer.to(depthBuffer), null);

            // Set kernel arguments
            int argIndex = 0;
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(vertexBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(faceBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(faceColorBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(rotationBuffer));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(colorBufferCL));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_mem, Pointer.to(depthBufferCL));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{triangleCount}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{renderWidth}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{renderHeight}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{renderScale}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{renderCenter[0]}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{renderCenter[1]}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{renderCenter[2]}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{enableShading ? 1 : 0}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{enableBackfaceCulling ? 1 : 0}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{zFightingBias}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{depthMin}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_float, Pointer.to(new float[]{depthRange}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{vertexCount}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{triangleIdBits}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{triangleIdMask}));
            clSetKernelArg(kernel, argIndex++, Sizeof.cl_int, Pointer.to(new int[]{depthLevels}));

            // Execute kernel
            long[] globalWorkSize = new long[]{triangleCount};
            clEnqueueNDRangeKernel(commandQueue, kernel, 1, null, globalWorkSize, null, 0, null, null);

            int shadeArgIndex = 0;
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_mem, Pointer.to(vertexBuffer));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_mem, Pointer.to(faceBuffer));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_mem, Pointer.to(faceColorBuffer));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_mem, Pointer.to(rotationBuffer));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_mem, Pointer.to(depthBufferCL));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_mem, Pointer.to(colorBufferCL));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_int, Pointer.to(new int[]{triangleCount}));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_int, Pointer.to(new int[]{renderWidth}));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_int, Pointer.to(new int[]{renderHeight}));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_float, Pointer.to(new float[]{renderCenter[0]}));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_float, Pointer.to(new float[]{renderCenter[1]}));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_float, Pointer.to(new float[]{renderCenter[2]}));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_int, Pointer.to(new int[]{enableShading ? 1 : 0}));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_int, Pointer.to(new int[]{vertexCount}));
            clSetKernelArg(shadeKernel, shadeArgIndex++, Sizeof.cl_int, Pointer.to(new int[]{triangleIdMask}));

            long[] shadeGlobalWorkSize = new long[]{renderWidth * renderHeight};
            clEnqueueNDRangeKernel(commandQueue, shadeKernel, 1, null, shadeGlobalWorkSize, null, 0, null, null);

            // Read back the color buffer
            clEnqueueReadBuffer(commandQueue, colorBufferCL, CL_TRUE, 0,
                    Sizeof.cl_int * colorBuffer.length, Pointer.to(colorBuffer), 0, null, null);

            // Update the render buffer
            renderBuffer.setRGB(0, 0, renderWidth, renderHeight, colorBuffer, 0, renderWidth);

        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            releaseMemObject(vertexBuffer);
            releaseMemObject(faceBuffer);
            releaseMemObject(faceColorBuffer);
            releaseMemObject(rotationBuffer);
            releaseMemObject(colorBufferCL);
            releaseMemObject(depthBufferCL);
        }
        }
    }

    private void releaseMemObject(cl_mem memObject) {
        if (memObject == null) {
            return;
        }
        try {
            clReleaseMemObject(memObject);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private int[] ensureFrameColorBuffer() {
        int size = renderWidth * renderHeight;
        if (frameColorBuffer == null || frameColorBuffer.length != size) {
            frameColorBuffer = new int[size];
        }
        return frameColorBuffer;
    }

    private int[] ensureFrameDepthBuffer() {
        int size = renderWidth * renderHeight;
        if (frameDepthBuffer == null || frameDepthBuffer.length != size) {
            frameDepthBuffer = new int[size];
        }
        return frameDepthBuffer;
    }

    private void clearRenderBuffer() {
        if (renderBuffer == null) {
            renderBuffer = new BufferedImage(renderWidth, renderHeight, BufferedImage.TYPE_INT_ARGB);
        }
        Graphics2D g2d = renderBuffer.createGraphics();
        g2d.setColor(Color.BLACK);
        g2d.fillRect(0, 0, renderWidth, renderHeight);
        g2d.dispose();
    }

    @Override
    public void draw(Graphics2D g2d) {
        if (renderDirty) {
            requestRender();
        }
        BufferedImage currentFrame = renderBuffer;
		if (currentFrame != null) {
			g2d.drawImage(currentFrame, 0, 0, null);
		}
		g2d.setColor(isFocused() ? NeoTheme.ACCENT : NeoTheme.BORDER);
		g2d.drawRoundRect(0, 0, renderWidth - 1, renderHeight - 1, 12, 12);
        
//        // Draw info
//        g2d.setColor(Color.WHITE);
//        g2d.drawString(String.format("Rotation: X=%.1f° Y=%.1f° Z=%.1f°", 
//            Math.toDegrees(rotationX), Math.toDegrees(rotationY), Math.toDegrees(rotationZ)), 10, 20);
//        g2d.drawString("Drag to rotate", 10, 40);
//        g2d.drawString(String.format("Triangles: %d, Vertices: %d", faces.size(), vertices.size()), 10, 60);
//        g2d.drawString(String.format("Shading: %s (Press 'S' to toggle)", enableShading ? "ON" : "OFF"), 10, 80);
//        g2d.drawString(String.format("Backface Culling: %s (Press 'C' to toggle)", enableBackfaceCulling ? "ON" : "OFF"), 10, 100);
//        g2d.drawString(String.format("Z-Fighting Bias: %.4f (+/- to adjust)", zFightingBias), 10, 120);
//        g2d.drawString(String.format("Auto-Rotate: %s (Press 'A' to toggle)", enableAutoRotation ? "ON" : "OFF"), 10, 140);
//        g2d.drawString("Press 'D' for debug info, 'R' to reset", 10, 160);
        
	}

    @Override
    public void think(Float delta) {
        if (isHovered() && isEnabled()) {
            hoverCursor = handCursor;
        }
        enableAutoRotation = false;
        enableBackfaceCulling = true;
        // Auto-rotation
        if (enableAutoRotation && !isDragging && delta != null) {
            applyScreenSpaceRotation(delta * autoRotationSpeed, delta * autoRotationSpeed * 0.3f);
        }
    }

    @Override
    public void onFocus() {}

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        // AWT callbacks below provide screen-space coordinates for relative dragging.
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        isDragging = false;
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        if (isHovered() && isEnabled()) {
            zoom(-amount);
        }
    }

    @Override
    public void mouseClicked(MouseEvent e) {}

    @Override
    public void mousePressed(MouseEvent e) {
        if (e.getButton() == MouseEvent.BUTTON1 && isHovered() && isEnabled()) {
            isDragging = true;
            lastMouseX = e.getX();
            lastMouseY = e.getY();
        }
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        if (e.getButton() == MouseEvent.BUTTON1) {
            isDragging = false;
        }
    }

    @Override
    public void mouseEntered(MouseEvent e) {}

    @Override
    public void mouseExited(MouseEvent e) {}

    @Override
    public void mouseDragged(MouseEvent e) {
        if (isDragging && (e.getModifiersEx() & MouseEvent.BUTTON1_DOWN_MASK) != 0) {
            int deltaX = e.getX() - lastMouseX;
            int deltaY = e.getY() - lastMouseY;

            applyScreenSpaceRotation(-deltaX * 0.01f, -deltaY * 0.01f);

            lastMouseX = e.getX();
            lastMouseY = e.getY();

            graphicsPanel.repaint();
        }
    }

    @Override
    public void mouseMoved(MouseEvent e) {}

    @Override
    public Object getValue() {
        return objString;
    }

    @Override
    public void setValue(Object value) {
        if (value != null) {
            objString = value.toString();
            parseObjString(objString);
        }
    }

    public void setRotation(float x, float y, float z) {
        synchronized (rotationLock) {
            rotationX = x;
            rotationY = y;
            rotationZ = z;
            orientationMatrix = createEulerRotationMatrix(x, y, z);
        }
        requestRender();
    }

    public float[] getRotation() {
        synchronized (rotationLock) {
            return new float[]{rotationX, rotationY, rotationZ};
        }
    }

    private void zoom(int wheelAmount) {
        float zoomDelta = -wheelAmount * ZOOM_SENSITIVITY;
        zoomFactor = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoomFactor + zoomDelta));
        requestRender();
        graphicsPanel.repaint();
    }
    
    public void setShading(boolean enabled) {
        this.enableShading = enabled;
        requestRender();
    }
    
    public boolean isShading() {
        return enableShading;
    }
    
    public void setBackfaceCulling(boolean enabled) {
        this.enableBackfaceCulling = enabled;
        requestRender();
    }
    
    public boolean isBackfaceCulling() {
        return enableBackfaceCulling;
    }
    
    public void setZFightingBias(float bias) {
        this.zFightingBias = Math.max(0.0001f, Math.min(0.01f, bias));
        requestRender();
    }
    
    public float getZFightingBias() {
        return zFightingBias;
    }

    public void setAutoRotation(boolean enabled) {
        this.enableAutoRotation = enabled;
    }
    
    public boolean isAutoRotation() {
        return enableAutoRotation;
    }
    
    public void setAutoRotationSpeed(float speed) {
        this.autoRotationSpeed = Math.max(0.1f, Math.min(5.0f, speed));
    }
    
    public float getAutoRotationSpeed() {
        return autoRotationSpeed;
    }

    public void handleKeyPress(char key) {
        switch (Character.toLowerCase(key)) {
            case 's':
                setShading(!enableShading);
                break;
            case 'c':
                setBackfaceCulling(!enableBackfaceCulling);
                break;
            case 'a':
                setAutoRotation(!enableAutoRotation);
                break;
            case 'r':
                setRotation(0, 0, 0);
                break;
            case 'd':
                printMeshDebugInfo();
                break;
            case '+':
            case '=':
                setZFightingBias(getZFightingBias() * 1.5f);
                System.out.println("Z-fighting bias increased to: " + getZFightingBias());
                break;
            case '-':
                setZFightingBias(getZFightingBias() / 1.5f);
                System.out.println("Z-fighting bias decreased to: " + getZFightingBias());
                break;
        }
    }
    
    private void printMeshDebugInfo() {
        System.out.println("=== OBJ Mesh Debug Info ===");
        System.out.println("Vertices: " + meshVertexCount);
        System.out.println("Faces: " + meshTriangleCount);
        System.out.println("Face Colors: " + meshTriangleCount);

        if (meshVertexCount > 0) {
            System.out.println("First vertex: [" + meshVertexData[0] + ", " + meshVertexData[1] + ", " + meshVertexData[2] + "]");
        }

        if (meshTriangleCount > 0) {
            System.out.println("First face indices: [" + meshFaceData[0] + ", " + meshFaceData[1] + ", " + meshFaceData[2] + "]");
        }

        System.out.println("Model bounds: center=[" + modelCenter[0] + ", " + modelCenter[1] + ", " + modelCenter[2] + "], scale=" + modelScale);
        System.out.println("Backface culling: " + enableBackfaceCulling);
        System.out.println("Z-fighting bias: " + zFightingBias);
        System.out.println("===========================");
    }

    @Override
    public void destroy() {
        isDragging = false;
        renderDirty = false;
        renderExecutor.shutdownNow();
        graphicsPanel.removeMouseListener(this);
        graphicsPanel.removeMouseMotionListener(this);
        releaseOpenClResources();
        releaseJavaBuffers();
        super.destroy();
    }

    private void releaseJavaBuffers() {
        renderBuffer = null;
        frameColorBuffer = null;
        frameDepthBuffer = null;
        meshVertexData = new float[0];
        meshFaceData = new int[0];
        meshFaceColorData = new float[0];
        meshVertexCount = 0;
        meshTriangleCount = 0;
        synchronized (modelLock) {
            vertices.clear();
            normals.clear();
            texCoords.clear();
            faces.clear();
            faceColors.clear();
            materials.clear();
        }
        objString = "";
    }

    private void releaseOpenClResources() {
        synchronized (openClLock) {
            if (openClReleased) {
                return;
            }
            openClReleased = true;

            try {
                if (commandQueue != null) clFinish(commandQueue);
            } catch (Exception e) {
                e.printStackTrace();
            }

            try {
                if (shadeKernel != null) clReleaseKernel(shadeKernel);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                shadeKernel = null;
            }

            try {
                if (kernel != null) clReleaseKernel(kernel);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                kernel = null;
            }

            try {
                if (program != null) clReleaseProgram(program);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                program = null;
            }

            try {
                if (commandQueue != null) clReleaseCommandQueue(commandQueue);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                commandQueue = null;
            }

            try {
                if (context != null) clReleaseContext(context);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                context = null;
            }
        }
    }

}
