package com.loom;

import static org.jocl.CL.CL_DEVICE_TYPE_GPU;
import static org.jocl.CL.CL_MEM_COPY_HOST_PTR;
import static org.jocl.CL.CL_MEM_READ_ONLY;
import static org.jocl.CL.CL_MEM_READ_WRITE;
import static org.jocl.CL.CL_MEM_WRITE_ONLY;
import static org.jocl.CL.CL_TRUE;
import static org.jocl.CL.clBuildProgram;
import static org.jocl.CL.clCreateBuffer;
import static org.jocl.CL.clCreateCommandQueue;
import static org.jocl.CL.clCreateContext;
import static org.jocl.CL.clCreateKernel;
import static org.jocl.CL.clCreateProgramWithSource;
import static org.jocl.CL.clEnqueueNDRangeKernel;
import static org.jocl.CL.clEnqueueReadBuffer;
import static org.jocl.CL.clGetDeviceIDs;
import static org.jocl.CL.clGetPlatformIDs;
import static org.jocl.CL.clReleaseCommandQueue;
import static org.jocl.CL.clReleaseContext;
import static org.jocl.CL.clReleaseKernel;
import static org.jocl.CL.clReleaseMemObject;
import static org.jocl.CL.clReleaseProgram;
import static org.jocl.CL.clSetKernelArg;
import static org.jocl.CL.setExceptionsEnabled;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.jocl.Pointer;
import org.jocl.Sizeof;
import org.jocl.cl_command_queue;
import org.jocl.cl_context;
import org.jocl.cl_device_id;
import org.jocl.cl_kernel;
import org.jocl.cl_mem;
import org.jocl.cl_platform_id;
import org.jocl.cl_program;

public class DepthMeshRenderer {
    private cl_context context;
    private cl_command_queue commandQueue;
    private cl_kernel meshGenKernel;
    private cl_kernel renderKernel;
    private cl_program program;
    private int width;
    private int height;
    private float[] vertices;
    private int[] indices;
    private float[] colors;

    // -------------------------------------------------------------------------
    // KERNEL SOURCES
    // -------------------------------------------------------------------------
    private static final String MESH_GEN_KERNEL = """
        __kernel void generateMesh(
            __global const uint* colorImage,
            __global const uint* depthImage,
            __global float4* vertices,
            __global float4* colors,
            __global uint* indices,
            const int width,
            const int height,
            const float depthScale
        ) {
            int x = get_global_id(0);
            int y = get_global_id(1);

            if (x >= width - 1 || y >= height - 1) return;

            int idx = y * width + x;

            // Generate vertex positions
            float depth = (depthImage[idx] - 128.0f) / 128.0f * depthScale;
            float4 pos = (float4)(
                (float)x - width/2.0f,
                (float)y - height/2.0f,
                depth,
                1.0f
            );
            vertices[idx] = pos;

            // Decode ARGB -> float4 color
            uint argb = colorImage[idx];
            float4 color = (float4)(
                ((argb >> 16) & 0xFF) / 255.0f,  // Red
                ((argb >> 8) & 0xFF) / 255.0f,   // Green
                (argb & 0xFF) / 255.0f,          // Blue
                1.0f                             // Alpha
            );
            colors[idx] = color;

            // Generate triangles (2 per quad)
            if (x < width - 1 && y < height - 1) {
                int quadIdx = (y * (width - 1) + x) * 6;
                indices[quadIdx]     = idx;
                indices[quadIdx + 1] = idx + 1;
                indices[quadIdx + 2] = idx + width;
                indices[quadIdx + 3] = idx + 1;
                indices[quadIdx + 4] = idx + width + 1;
                indices[quadIdx + 5] = idx + width;
            }
        }
        """;

    private static final String RENDER_KERNEL = """
        // Edge function for barycentric coordinates
        float edgeFunction(int2 a, int2 b, int2 c) {
            return (float)((c.x - a.x) * (b.y - a.y) - (c.y - a.y) * (b.x - a.x));
        }

        // Matrix multiplication helper
        float4 matrixMul(const float16 m, float4 v) {
            float4 result;
            result.x = m.s0  * v.x + m.s1  * v.y + m.s2  * v.z + m.s3  * v.w;
            result.y = m.s4  * v.x + m.s5  * v.y + m.s6  * v.z + m.s7  * v.w;
            result.z = m.s8  * v.x + m.s9  * v.y + m.sa  * v.z + m.sb  * v.w;
            result.w = m.sc  * v.x + m.sd  * v.y + m.se  * v.z + m.sf  * v.w;
            return result;
        }

        __kernel void renderMesh(
            __global const float4* vertices,
            __global const float4* colors,
            __global const uint*   indices,
            __global uint*         output,
            const int width,
            const int height,
            const int numIndices,
            const float16 mvpMatrix
        ) {
            int idx = get_global_id(0);
            if (idx >= numIndices / 3) return;

            // Get triangle vertices
            uint i0 = indices[idx*3 + 0];
            uint i1 = indices[idx*3 + 1];
            uint i2 = indices[idx*3 + 2];

            float4 v0 = vertices[i0];
            float4 v1 = vertices[i1];
            float4 v2 = vertices[i2];

            // Transform vertices
            float4 p0 = matrixMul(mvpMatrix, v0);
            float4 p1 = matrixMul(mvpMatrix, v1);
            float4 p2 = matrixMul(mvpMatrix, v2);

            // If w <= 0, the vertex is behind the camera in a typical perspective pipeline
            // We'll do a simple check: if *all* are behind, skip.
            if (p0.w <= 0.0f && p1.w <= 0.0f && p2.w <= 0.0f) {
                return;
            }

            // Perspective divide (typical GL pipeline: clip space -> NDC)
            p0.xyz /= p0.w;
            p1.xyz /= p1.w;
            p2.xyz /= p2.w;

            // Now p0.x, p0.y, p0.z are in [-1..1] if they are inside the frustum

            // Convert to screen space
            int2 s0 = (int2)(
                (p0.x * 0.5f + 0.5f) * (float)width,
                (p0.y * 0.5f + 0.5f) * (float)height
            );
            int2 s1 = (int2)(
                (p1.x * 0.5f + 0.5f) * (float)width,
                (p1.y * 0.5f + 0.5f) * (float)height
            );
            int2 s2 = (int2)(
                (p2.x * 0.5f + 0.5f) * (float)width,
                (p2.y * 0.5f + 0.5f) * (float)height
            );

            // Get vertex colors
            float4 c0 = colors[i0];
            float4 c1 = colors[i1];
            float4 c2 = colors[i2];

            // Calculate bounding box
            int minX = max(0, min(min(s0.x, s1.x), s2.x));
            int maxX = min(width  - 1, max(max(s0.x, s1.x), s2.x));
            int minY = max(0, min(min(s0.y, s1.y), s2.y));
            int maxY = min(height - 1, max(max(s0.y, s1.y), s2.y));

            // Calculate triangle area for barycentric
            float area = edgeFunction(s0, s1, s2);
            if (fabs(area) < 1e-6f) {
                return; // Degenerate triangle
            }

            // Rasterize
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    int2 p = (int2)(x, y);

                    float w0 = edgeFunction(s1, s2, p);
                    float w1 = edgeFunction(s2, s0, p);
                    float w2 = edgeFunction(s0, s1, p);

                    // Check if inside
                    if (w0 >= 0.0f && w1 >= 0.0f && w2 >= 0.0f) {
                        float invArea = 1.0f / area;
                        w0 *= invArea;
                        w1 *= invArea;
                        w2 *= invArea;

                        // Interpolate color
                        float4 color = c0 * w0 + c1 * w1 + c2 * w2;

                        // ARGB output
                        uint outA = 0xFF; 
                        uint outR = (uint)(clamp(color.x, 0.0f, 1.0f) * 255.0f);
                        uint outG = (uint)(clamp(color.y, 0.0f, 1.0f) * 255.0f);
                        uint outB = (uint)(clamp(color.z, 0.0f, 1.0f) * 255.0f);

                        uint outColor = (outA << 24) | (outR << 16) | (outG << 8) | outB;
                        output[y * width + x] = outColor;
                    }
                }
            }
        }
        """;

    // -------------------------------------------------------------------------
    // CONSTRUCTOR AND SETUP
    // -------------------------------------------------------------------------
    public DepthMeshRenderer(int width, int height) {
        this.width = width;
        this.height = height;

        initializeCL();
        createBuffers();
    }

    private void initializeCL() {
        // Enable exceptions
        setExceptionsEnabled(true);

        // Get platform
        cl_platform_id[] platforms = new cl_platform_id[1];
        clGetPlatformIDs(1, platforms, null);

        // Get device
        cl_device_id[] devices = new cl_device_id[1];
        clGetDeviceIDs(platforms[0], CL_DEVICE_TYPE_GPU, 1, devices, null);

        // Create context
        context = clCreateContext(null, 1, devices, null, null, null);

        // Create command queue
        commandQueue = clCreateCommandQueue(context, devices[0], 0, null);

        // Create program
        program = clCreateProgramWithSource(
            context,
            2,
            new String[] { MESH_GEN_KERNEL, RENDER_KERNEL },
            null,
            null
        );

        // Build program
        clBuildProgram(program, 1, devices, null, null, null);

        // Create kernels
        meshGenKernel = clCreateKernel(program,  "generateMesh", null);
        renderKernel  = clCreateKernel(program,  "renderMesh",   null);
    }

    private void createBuffers() {
        int numVertices  = width * height;
        int numTriangles = (width - 1) * (height - 1) * 2;

        vertices = new float[numVertices * 4]; // x, y, z, w
        colors   = new float[numVertices * 4]; // r, g, b, a
        indices  = new int[numTriangles * 3];  // 3 indices per triangle
    }

    // -------------------------------------------------------------------------
    // RENDER PIPELINE
    // -------------------------------------------------------------------------
    public BufferedImage render(BufferedImage colorImage, BufferedImage depthImage, float rotX, float rotY) {
        // Create output image
        BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int[] outputArray = ((DataBufferInt) output.getRaster().getDataBuffer()).getData();

        // Copy color and depth into arrays
        int[] colorData = new int[width * height];
        int[] depthData = new int[width * height];
        colorImage.getRGB(0, 0, width, height, colorData, 0, width);
        depthImage.getRGB(0, 0, width, height, depthData, 0, width);

        // Create OpenCL buffers
        cl_mem colorBuffer = clCreateBuffer(
            context,
            CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
            Sizeof.cl_uint * width * height,
            Pointer.to(colorData),
            null
        );

        cl_mem depthBuffer = clCreateBuffer(
            context,
            CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
            Sizeof.cl_uint * width * height,
            Pointer.to(depthData),
            null
        );

        cl_mem vertexBuffer = clCreateBuffer(
            context,
            CL_MEM_READ_WRITE,
            Sizeof.cl_float4 * (vertices.length),
            null,
            null
        );

        cl_mem colorOutBuffer = clCreateBuffer(
            context,
            CL_MEM_READ_WRITE,
            Sizeof.cl_float4 * (colors.length),
            null,
            null
        );

        cl_mem indexBuffer = clCreateBuffer(
            context,
            CL_MEM_READ_WRITE,
            Sizeof.cl_uint * indices.length,
            null,
            null
        );

        cl_mem outputBuffer = clCreateBuffer(
            context,
            CL_MEM_WRITE_ONLY,
            Sizeof.cl_uint * outputArray.length,
            null,
            null
        );

        try {
            // 1) Generate the mesh
            generateMesh(colorBuffer, depthBuffer, vertexBuffer, colorOutBuffer, indexBuffer);

            // 2) Create an MVP matrix with proper perspective
            float[] mvpMatrix = createMVPMatrix(rotX, rotY);

            // 3) Render that mesh
            renderMesh(vertexBuffer, colorOutBuffer, indexBuffer, outputBuffer, mvpMatrix);

            // 4) Read results back
            clEnqueueReadBuffer(
                commandQueue,
                outputBuffer,
                CL_TRUE,
                0,
                Sizeof.cl_uint * outputArray.length,
                Pointer.to(outputArray),
                0,
                null,
                null
            );

        } finally {
            // Cleanup buffers
            clReleaseMemObject(colorBuffer);
            clReleaseMemObject(depthBuffer);
            clReleaseMemObject(vertexBuffer);
            clReleaseMemObject(colorOutBuffer);
            clReleaseMemObject(indexBuffer);
            clReleaseMemObject(outputBuffer);
        }

        return output;
    }

    private void generateMesh(
        cl_mem colorBuffer,
        cl_mem depthBuffer,
        cl_mem vertexBuffer,
        cl_mem colorOutBuffer,
        cl_mem indexBuffer
    ) {
        // Set kernel arguments
        clSetKernelArg(meshGenKernel, 0, Sizeof.cl_mem,   Pointer.to(colorBuffer));
        clSetKernelArg(meshGenKernel, 1, Sizeof.cl_mem,   Pointer.to(depthBuffer));
        clSetKernelArg(meshGenKernel, 2, Sizeof.cl_mem,   Pointer.to(vertexBuffer));
        clSetKernelArg(meshGenKernel, 3, Sizeof.cl_mem,   Pointer.to(colorOutBuffer));
        clSetKernelArg(meshGenKernel, 4, Sizeof.cl_mem,   Pointer.to(indexBuffer));
        clSetKernelArg(meshGenKernel, 5, Sizeof.cl_int,   Pointer.to(new int[]{ width  }));
        clSetKernelArg(meshGenKernel, 6, Sizeof.cl_int,   Pointer.to(new int[]{ height }));
        // Adjust the depth scale as you see fit. Original code used 200.f
        clSetKernelArg(meshGenKernel, 7, Sizeof.cl_float, Pointer.to(new float[]{ 200.0f }));

        // Execute kernel
        long[] globalWorkSize = new long[]{ width, height };
        clEnqueueNDRangeKernel(commandQueue, meshGenKernel, 2, null, globalWorkSize, null, 0, null, null);
    }

    private void renderMesh(
        cl_mem vertexBuffer,
        cl_mem colorBuffer,
        cl_mem indexBuffer,
        cl_mem outputBuffer,
        float[] mvpMatrix
    ) {
        // Set kernel arguments
        clSetKernelArg(renderKernel, 0, Sizeof.cl_mem,    Pointer.to(vertexBuffer));
        clSetKernelArg(renderKernel, 1, Sizeof.cl_mem,    Pointer.to(colorBuffer));
        clSetKernelArg(renderKernel, 2, Sizeof.cl_mem,    Pointer.to(indexBuffer));
        clSetKernelArg(renderKernel, 3, Sizeof.cl_mem,    Pointer.to(outputBuffer));
        clSetKernelArg(renderKernel, 4, Sizeof.cl_int,    Pointer.to(new int[]{ width  }));
        clSetKernelArg(renderKernel, 5, Sizeof.cl_int,    Pointer.to(new int[]{ height }));
        clSetKernelArg(renderKernel, 6, Sizeof.cl_int,    Pointer.to(new int[]{ indices.length }));
        clSetKernelArg(renderKernel, 7, Sizeof.cl_float16,Pointer.to(mvpMatrix));

        // Execute kernel
        // We launch one thread per triangle (numIndices/3 triangles).
        long[] globalWorkSize = new long[]{ (width - 1L) * (height - 1L) * 2L };
        clEnqueueNDRangeKernel(commandQueue, renderKernel, 1, null, globalWorkSize, null, 0, null, null);
    }

    // -------------------------------------------------------------------------
    // CREATE MVP MATRIX (FIXED WITH A REAL PERSPECTIVE PROJECTION)
    // -------------------------------------------------------------------------
    private float[] createMVPMatrix(float rotX, float rotY) {
        // 1) Build a perspective projection
        //
        // A simple perspective matrix in a right-handed system with:
        //   fovy = 45 degrees
        //   aspect = width / height
        //   zNear = 0.1
        //   zFar  = 1000
        //
        float aspect = (float) width / (float) height;
        float fovy   = (float) Math.toRadians(45.0);
        float zNear  = 0.1f;
        float zFar   = 1000f;

        float f = 1.0f / (float) Math.tan(fovy / 2.0);
        // The standard OpenGL perspective projection matrix (row-major for clarity):
        float[] perspective = new float[16];
        for (int i = 0; i < 16; i++) {
            perspective[i] = 0f;
        }
        perspective[0]  = f / aspect;
        perspective[5]  = f;
        perspective[10] = (zFar + zNear) / (zNear - zFar);
        perspective[11] = -1f;
        perspective[14] = (2f * zFar * zNear) / (zNear - zFar);
        // perspective[15] = 0f (already zero)

        // 2) Build a model transform with rotations & translation
        float cosX = (float) Math.cos(rotX);
        float sinX = (float) Math.sin(rotX);
        float cosY = (float) Math.cos(rotY);
        float sinY = (float) Math.sin(rotY);

        // Rotation around X
        float[] xRot = identityMatrix();
        xRot[5] =  cosX;
        xRot[6] = -sinX;
        xRot[9] =  sinX;
        xRot[10] = cosX;

        // Rotation around Y
        float[] yRot = identityMatrix();
        yRot[0] =  cosY;
        yRot[2] =  sinY;
        yRot[8] = -sinY;
        yRot[10] = cosY;

        // Combine rotations: rotMatrix = xRot * yRot
        float[] rotMatrix = multiply4x4(xRot, yRot);

        // Translation so mesh is in front of camera (negative z in a right-handed system)
        float[] translation = identityMatrix();
        translation[12] = 0.0f;
        translation[13] = 0.0f;
        translation[14] = -2.0f; // Move the mesh "2 units into the screen"

        // model = translation * rotMatrix
        float[] model = multiply4x4(translation, rotMatrix);

        // 3) final MVP = perspective * model
        float[] mvp = multiply4x4(perspective, model);

        return mvp;
    }

    // -------------------------------------------------------------------------
    // HELPER: Multiply 4x4 row-major matrices
    // -------------------------------------------------------------------------
    private float[] multiply4x4(float[] A, float[] B) {
        float[] out = new float[16];
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                float sum = 0f;
                for (int k = 0; k < 4; k++) {
                    sum += A[row * 4 + k] * B[k * 4 + col];
                }
                out[row * 4 + col] = sum;
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // HELPER: Identity 4x4
    // -------------------------------------------------------------------------
    private float[] identityMatrix() {
        float[] m = new float[16];
        m[0]  = 1f; m[5]  = 1f; m[10] = 1f; m[15] = 1f;
        return m;
    }

    // -------------------------------------------------------------------------
    // OBJ EXPORT
    // -------------------------------------------------------------------------
    /**
     * Exports the current mesh to a Wavefront OBJ file format string
     *
     * @param colorImage The color image used for vertex colors
     * @param depthImage The depth image used for mesh geometry
     * @return String containing the OBJ file content
     */
    public String exportToObj(BufferedImage colorImage, BufferedImage depthImage) {
        StringBuilder obj = new StringBuilder();
        StringBuilder mtl = new StringBuilder();

        // Generate MTL content
        String mtlName = "mesh_material";
        mtl.append("newmtl ").append(mtlName).append("\n");
        mtl.append("Ka 1.000 1.000 1.000\n"); // Ambient color
        mtl.append("Kd 1.000 1.000 1.000\n"); // Diffuse color
        mtl.append("Ks 0.000 0.000 0.000\n"); // Specular color
        mtl.append("d 1.0\n");                // Opacity
        mtl.append("illum 1\n");             // Illumination model

        // Reference the MTL file
        obj.append("mtllib mesh.mtl\n");
        obj.append("o depth_mesh\n");

        // Generate vertices and vertex colors
        float depthScale = 200.0f * (width / 1024.0f);
        List<float[]> vertexColors = new ArrayList<>();

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                // Generate vertex position from depth
                float depth = (new java.awt.Color(depthImage.getRGB(x, y)).getRed() - 128f) / 128f * depthScale;
                float vx = x - width / 2.0f;
                float vy = y - height / 2.0f;
                float vz = depth;

                obj.append(String.format("v %.6f %.6f %.6f\n", vx, vy, vz));

                // Store vertex color
                java.awt.Color color = new java.awt.Color(colorImage.getRGB(x, y));
                vertexColors.add(new float[] {
                    color.getRed()   / 255f,
                    color.getGreen() / 255f,
                    color.getBlue()  / 255f
                });
            }
        }

        // Add vertex colors (as "vc" tags; not standard OBJ but sometimes used as extension)
        for (float[] c : vertexColors) {
            obj.append(String.format("vc %.6f %.6f %.6f\n", c[0], c[1], c[2]));
        }

        // Use material
        obj.append("usemtl ").append(mtlName).append("\n");

        // Generate faces (triangles)
        // OBJ indices are 1-based
        for (int y = 0; y < height - 1; y++) {
            for (int x = 0; x < width - 1; x++) {
                int v0 = y * width + x + 1;
                int v1 = v0 + 1;
                int v2 = v0 + width;
                int v3 = v1 + width;

                // First triangle
                obj.append(String.format("f %d %d %d\n", v0, v1, v2));
                // Second triangle
                obj.append(String.format("f %d %d %d\n", v1, v3, v2));
            }
        }

        return obj.toString();
    }

    /**
     * Saves the mesh as an OBJ file with its associated MTL file
     *
     * @param colorImage The color image
     * @param depthImage The depth image
     * @param objPath    Path to save the OBJ file
     * @param mtlPath    Path to save the MTL file
     * @throws IOException If there's an error writing the files
     */
    public void saveToObj(
        BufferedImage colorImage,
        BufferedImage depthImage,
        String objPath,
        String mtlPath
    ) throws IOException {
        String objContent = exportToObj(colorImage, depthImage);

        // Write OBJ file
        try (java.io.BufferedWriter writer = new java.io.BufferedWriter(new java.io.FileWriter(objPath))) {
            writer.write(objContent);
        }

        // Write MTL file
        try (java.io.BufferedWriter writer = new java.io.BufferedWriter(new java.io.FileWriter(mtlPath))) {
            writer.write("newmtl mesh_material\n");
            writer.write("Ka 1.000 1.000 1.000\n");
            writer.write("Kd 1.000 1.000 1.000\n");
            writer.write("Ks 0.000 0.000 0.000\n");
            writer.write("d 1.0\n");
            writer.write("illum 1\n");
        }
    }

    // -------------------------------------------------------------------------
    // CLEANUP
    // -------------------------------------------------------------------------
    public void cleanup() {
        clReleaseKernel(meshGenKernel);
        clReleaseKernel(renderKernel);
        clReleaseProgram(program);
        clReleaseCommandQueue(commandQueue);
        clReleaseContext(context);
    }

    // -------------------------------------------------------------------------
    // GETTERS
    // -------------------------------------------------------------------------
    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }
}
