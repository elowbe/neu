package com.loom.graph.render;

import static com.loom.graph.render.Model3d.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.lwjgl.system.MemoryUtil;
import com.loom.GLContextManager;
import com.loom.gpu.Shader;

/**
 * Offscreen OpenGL renderer using the same shared contexts and FBO readback as
 * ShaderApplyNode. Construct, render and close on one dedicated worker thread.
 * Meshes, textures, programs, framebuffer attachments and readback storage persist
 * across frames. Only uniforms and the final Swing image change during interaction.
 */
public final class Model3dGpuRenderer implements AutoCloseable {
    private static final int SHADOW_SIZE = 1024;
    private static final Vec VIEW = new Vec(0, .3420201, .9396926);
    private static final String VERTEX_SHADER = """
        layout(location = 0) in vec3 position;
        layout(location = 1) in vec3 normal;
        layout(location = 2) in vec2 texCoord;
        uniform mat4 modelMatrix;
        uniform mat4 projection;
        uniform mat4 lightProjection;
        out vec3 worldPosition;
        out vec3 worldNormal;
        out vec2 uv;
        out vec4 shadowPosition;
        void main() {
            vec4 world = modelMatrix * vec4(position, 1.0);
            worldPosition = world.xyz;
            worldNormal = mat3(modelMatrix) * normal;
            uv = texCoord;
            shadowPosition = lightProjection * world;
            gl_Position = projection * world;
        }
        """;
    private static final String FRAGMENT_SHADER = """
        in vec3 worldPosition;
        in vec3 worldNormal;
        in vec2 uv;
        in vec4 shadowPosition;
        uniform sampler2D colorTexture;
        uniform sampler2D shadowTexture;
        uniform bool hasTexture;
        uniform bool flipV;
        uniform bool lighting;
        uniform bool shadows;
        uniform bool shadowPass;
        uniform bool doubleSided;
        uniform bool unlit;
        uniform int alphaMode;
        uniform float alphaCutoff;
        uniform vec4 baseColor;
        uniform vec3 emissive;
        uniform float metallic;
        uniform float roughness;
        uniform float ambient;
        uniform float intensity;
        uniform vec3 lightDirection;
        layout(location = 0) out vec4 fragment;
        float visibility(vec3 n) {
            vec3 q = shadowPosition.xyz / shadowPosition.w * 0.5 + 0.5;
            if (any(lessThan(q, vec3(0.0))) || any(greaterThan(q, vec3(1.0)))) return 1.0;
            float bias = max(0.0004, 0.0015 * (1.0 - max(dot(n, lightDirection), 0.0)));
            float sum = 0.0;
            vec2 texel = 1.0 / vec2(textureSize(shadowTexture, 0));
            for (int y = -1; y <= 1; ++y)
                for (int x = -1; x <= 1; ++x)
                    sum += q.z - bias <= texture(shadowTexture, q.xy + vec2(x,y) * texel).r ? 1.0 : 0.0;
            return sum / 9.0;
        }
        void main() {
            vec2 coordinate = vec2(uv.x, flipV ? 1.0 - uv.y : uv.y);
            vec4 color = baseColor * (hasTexture ? texture(colorTexture, coordinate) : vec4(1.0));
            if (alphaMode == 1 && color.a < alphaCutoff) discard;
            if (alphaMode != 2) color.a = 1.0;
            if (color.a <= 0.001) discard;
            if (shadowPass) {
                if (color.a < 0.5) discard;
                fragment = vec4(1.0);
                return;
            }
            if (lighting && !unlit) {
                vec3 n = normalize(worldNormal);
                if (doubleSided && !gl_FrontFacing) n = -n;
                float diffuse = max(dot(n, lightDirection), 0.0);
                float visible = shadows ? visibility(n) : 1.0;
                float rough = clamp(roughness, 0.04, 1.0);
                float metal = clamp(metallic, 0.0, 1.0);
                vec3 halfVector = lightDirection + vec3(0.0, 0.3420201, 0.9396926);
                float specular = length(halfVector) < 0.0001 ? 0.0 :
                    pow(max(dot(n, normalize(halfVector)), 0.0), max(2.0, 2.0 / (rough * rough) - 2.0));
                vec3 reflectance = mix(vec3(0.04), color.rgb, metal);
                color.rgb = color.rgb * (ambient + intensity * diffuse * visible * (1.0 - metal))
                          + reflectance * specular * intensity * visible + emissive;
            }
            fragment = color;
        }
        """;

    private record Batch(int first, int count, Material material, Vec center) {}
    private final Thread owner = Thread.currentThread();
    private final List<Batch> batches = new ArrayList<>();
    private final Map<Material, Integer> textures = new IdentityHashMap<>();
    private final Map<String, Integer> uniforms = new java.util.HashMap<>();
    private final float[] positions;
    private final Material ground = new Material();
    private final String backend;
    private int vao, vbo, program, framebuffer, colorTexture, depthBuffer;
    private int shadowFramebuffer, shadowTexture, whiteTexture;
    private int width, height, groundFirst;
    private ByteBuffer readback;
    private IntBuffer readbackInts;
    private boolean closed;
    private double lastX = Double.NaN, lastY, lastZ, bottom;

    public Model3dGpuRenderer(Model3d model) {
        GLContextManager.ensureContext();
        backend = "OpenGL " + glGetString(GL_VERSION) + " / " + glGetString(GL_RENDERER);
        positions = new float[Math.multiplyExact(model.triangles.size(), 9)];
        ground.r = .35; ground.g = .37; ground.b = .4;
        ground.roughness = 1; ground.doubleSided = true;
        try {
            program = Shader.link(VERTEX_SHADER, FRAGMENT_SHADER);
            whiteTexture = createTexture(1, 1, GL_RGBA8, GL_RGBA, GL_UNSIGNED_BYTE);
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, new int[]{-1});
            uploadModel(model);
            shadowTexture = createTexture(SHADOW_SIZE, SHADOW_SIZE, GL_DEPTH_COMPONENT24, GL_DEPTH_COMPONENT, GL_FLOAT);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
            glTexParameterfv(GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, new float[]{1, 1, 1, 1});
            shadowFramebuffer = glGenFramebuffers();
            glBindFramebuffer(GL_FRAMEBUFFER, shadowFramebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, shadowTexture, 0);
            glDrawBuffer(GL_NONE);
            glReadBuffer(GL_NONE);
            checkFramebuffer();
        } catch (RuntimeException | LinkageError e) {
            close();
            throw e;
        }
    }

    public String backend() { return backend; }

    private void uploadModel(Model3d model) {
        Map<Material, List<Triangle>> groups = new LinkedHashMap<>();
        int positionIndex = 0;
        for (Triangle triangle : model.triangles) {
            groups.computeIfAbsent(triangle.material(), key -> new ArrayList<>()).add(triangle);
            for (Vertex vertex : List.of(triangle.a(), triangle.b(), triangle.c())) {
                positions[positionIndex++] = (float) vertex.position().x();
                positions[positionIndex++] = (float) vertex.position().y();
                positions[positionIndex++] = (float) vertex.position().z();
            }
        }
        int count = Math.addExact(Math.multiplyExact(model.triangles.size(), 3), 6);
        FloatBuffer data = MemoryUtil.memAllocFloat(Math.multiplyExact(count, 8));
        try {
            for (var group : groups.entrySet()) {
                int first = data.position() / 8;
                Vec center = new Vec(0, 0, 0);
                for (Triangle triangle : group.getValue()) {
                    for (Vertex vertex : List.of(triangle.a(), triangle.b(), triangle.c())) {
                        putVertex(data, vertex);
                        center = center.add(vertex.position());
                    }
                }
                int vertices = data.position() / 8 - first;
                batches.add(new Batch(first, vertices, group.getKey(), center.mul(1.0 / vertices)));
                if (group.getKey().texture != null) textures.put(group.getKey(), uploadTexture(group.getKey()));
            }
            groundFirst = data.position() / 8;
            for (float[] point : new float[][]{{-2,-2},{-2,2},{2,2},{-2,-2},{2,2},{2,-2}})
                putVertex(data, new Vertex(new Vec(point[0], 0, point[1]), new Vec(0,1,0), 0, 0));
            data.flip();
            vao = glGenVertexArrays();
            vbo = glGenBuffers();
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, vbo);
            glBufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
            for (int i = 0; i < 3; i++) {
                glEnableVertexAttribArray(i);
                glVertexAttribPointer(i, i == 2 ? 2 : 3, GL_FLOAT, false, 8 * Float.BYTES, (long)(i * 3) * Float.BYTES);
            }
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static void putVertex(FloatBuffer buffer, Vertex vertex) {
        Vec p = vertex.position(), n = vertex.normal();
        buffer.put((float)p.x()).put((float)p.y()).put((float)p.z());
        buffer.put((float)n.x()).put((float)n.y()).put((float)n.z());
        buffer.put((float)vertex.u()).put((float)vertex.v());
    }

    private static int uploadTexture(Material material) {
        BufferedImage image = material.texture;
        ByteBuffer pixels = MemoryUtil.memAlloc(Math.multiplyExact(Math.multiplyExact(image.getWidth(), image.getHeight()), 4));
        int texture = 0;
        try {
            int[] row = new int[image.getWidth()];
            for (int y = 0; y < image.getHeight(); y++) {
                image.getRGB(0, y, image.getWidth(), 1, row, 0, image.getWidth());
                for (int pixel : row) pixels.put((byte)(pixel >> 16)).put((byte)(pixel >> 8)).put((byte)pixel).put((byte)(pixel >> 24));
            }
            pixels.flip();
            texture = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, texture);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, image.getWidth(), image.getHeight(), 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, material.wrapS);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, material.wrapT);
            glGenerateMipmap(GL_TEXTURE_2D);
            return texture;
        } catch (RuntimeException | LinkageError e) {
            if (texture != 0) glDeleteTextures(texture);
            throw e;
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    public BufferedImage render(Model3dRenderer.Settings settings) {
        checkOwner();
        if (closed) throw new IllegalStateException("Renderer is closed");
        resize(settings.width(), settings.height());
        float[] rotation = rotation(settings.rotationX(), settings.rotationY(), settings.rotationZ());
        Vec light = settings.light().unit();
        Vec right = (Math.abs(light.y()) > .95 ? new Vec(1,0,0) : new Vec(0,1,0)).cross(light).unit();
        Vec up = light.cross(right);
        float[] lightProjection = projection(right, up, light, 1.0/3, 1.0/3, 1.0/6);
        double scale = Math.min(width, height) * .34 * settings.zoom();
        float[] cameraProjection = projection(new Vec(1,0,0), new Vec(0,VIEW.z(),-VIEW.y()), VIEW,
                scale * 2 / width, scale * 2 / height, 1.0/6);
        glBindVertexArray(vao);
        glUseProgram(program);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LESS);
        glDepthMask(true);
        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        glFrontFace(GL_CCW);
        glCullFace(GL_BACK);
        matrix("modelMatrix", rotation);
        matrix("lightProjection", lightProjection);
        integer("colorTexture", 0);
        integer("shadowTexture", 1);
        integer("lighting", settings.lighting() ? 1 : 0);
        integer("shadows", settings.shadows() ? 1 : 0);
        scalar("ambient", settings.ambient());
        scalar("intensity", settings.intensity());
        vector("lightDirection", light);

        if (settings.shadows()) {
            glBindFramebuffer(GL_FRAMEBUFFER, shadowFramebuffer);
            glViewport(0, 0, SHADOW_SIZE, SHADOW_SIZE);
            glClearDepth(1);
            glClear(GL_DEPTH_BUFFER_BIT);
            integer("shadowPass", 1);
            matrix("projection", lightProjection);
            // Never sample the texture currently attached to the shadow FBO.
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, whiteTexture);
            glEnable(GL_POLYGON_OFFSET_FILL);
            glPolygonOffset(1.5f, 2.0f);
            for (Batch batch : batches) draw(batch, settings, true);
            glDisable(GL_POLYGON_OFFSET_FILL);
        }

        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
        glViewport(0, 0, width, height);
        int background = settings.background();
        glClearColor(((background >> 16) & 255)/255f, ((background >> 8) & 255)/255f, (background & 255)/255f, 1);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        integer("shadowPass", 0);
        matrix("projection", cameraProjection);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, shadowTexture);
        for (Batch batch : batches) if (!batch.material.alphaMode.equals("BLEND")) draw(batch, settings, false);
        if (settings.ground()) {
            float[] groundMatrix = identity();
            groundMatrix[13] = (float)groundHeight(settings, rotation);
            matrix("modelMatrix", groundMatrix);
            draw(new Batch(groundFirst, 6, ground, new Vec(0,0,0)), settings, false);
            matrix("modelMatrix", rotation);
        }
        // Material batches keep draw-call count small; intersecting transparent
        // surfaces have the usual approximate back-to-front blending limitation.
        List<Batch> transparent = batches.stream().filter(b -> b.material.alphaMode.equals("BLEND"))
                .sorted(Comparator.comparingDouble(b -> transform(rotation, b.center).dot(VIEW))).toList();
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDepthMask(false);
        for (Batch batch : transparent) draw(batch, settings, false);
        glDepthMask(true);
        glDisable(GL_BLEND);
        glDisable(GL_CULL_FACE);
        glDisable(GL_DEPTH_TEST);

        // BGRA packed ints plus row copies avoid BufferedImage.setRGB per pixel.
        // Publish a fresh image so Swing never reads a frame being overwritten.
        readback.clear();
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
        glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, readback);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = ((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < height; y++) readbackInts.get(y * width, pixels, (height - 1 - y) * width, width);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glBindVertexArray(0);
        glUseProgram(0);
        return image;
    }

    private void draw(Batch batch, Model3dRenderer.Settings settings, boolean shadowPass) {
        Material m = batch.material;
        if (!shadowPass && settings.culling() && !m.doubleSided) glEnable(GL_CULL_FACE);
        else glDisable(GL_CULL_FACE);
        glUniform4f(uniform("baseColor"), (float)m.r, (float)m.g, (float)m.b, (float)m.alpha);
        scalar("metallic", m.metallic);
        scalar("roughness", m.roughness);
        vector("emissive", m.emissive);
        integer("doubleSided", m.doubleSided ? 1 : 0);
        integer("unlit", m.unlit ? 1 : 0);
        integer("alphaMode", m.alphaMode.equals("MASK") ? 1 : m.alphaMode.equals("BLEND") ? 2 : 0);
        scalar("alphaCutoff", m.alphaCutoff);
        integer("flipV", m.flipV ? 1 : 0);
        int texture = settings.textures() ? textures.getOrDefault(m, 0) : 0;
        integer("hasTexture", texture != 0 ? 1 : 0);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, texture != 0 ? texture : whiteTexture);
        glDrawArrays(GL_TRIANGLES, batch.first, batch.count);
    }

    private double groundHeight(Model3dRenderer.Settings s, float[] rotation) {
        if (lastX != s.rotationX() || lastY != s.rotationY() || lastZ != s.rotationZ()) {
            bottom = Double.POSITIVE_INFINITY;
            // Only the ground contact height needs a CPU reduction, no per-frame
            // vertex objects, transformed meshes, triangle sorting or rasterization.
            for (int i = 0; i < positions.length; i += 3)
                bottom = Math.min(bottom, rotation[1]*positions[i] + rotation[5]*positions[i+1] + rotation[9]*positions[i+2]);
            lastX = s.rotationX(); lastY = s.rotationY(); lastZ = s.rotationZ();
        }
        return bottom - .035;
    }

    private void resize(int newWidth, int newHeight) {
        if (width == newWidth && height == newHeight) return;
        if (newWidth < 1 || newHeight < 1) throw new IllegalArgumentException("Invalid viewport dimensions");
        deleteTarget();
        width = newWidth; height = newHeight;
        colorTexture = createTexture(width, height, GL_RGBA8, GL_RGBA, GL_UNSIGNED_BYTE);
        depthBuffer = glGenRenderbuffers();
        glBindRenderbuffer(GL_RENDERBUFFER, depthBuffer);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, width, height);
        framebuffer = glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, colorTexture, 0);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depthBuffer);
        glDrawBuffer(GL_COLOR_ATTACHMENT0);
        glReadBuffer(GL_COLOR_ATTACHMENT0);
        checkFramebuffer();
        readback = MemoryUtil.memAlloc(Math.multiplyExact(Math.multiplyExact(width, height), 4));
        readbackInts = readback.asIntBuffer();
    }

    private static int createTexture(int width, int height, int internal, int format, int type) {
        int texture = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexImage2D(GL_TEXTURE_2D, 0, internal, width, height, 0, format, type, (ByteBuffer)null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        return texture;
    }

    private static void checkFramebuffer() {
        int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("3D framebuffer incomplete: 0x" + Integer.toHexString(status));
    }

    private int uniform(String name) { return uniforms.computeIfAbsent(name, key -> glGetUniformLocation(program, key)); }
    private void integer(String name, int value) { glUniform1i(uniform(name), value); }
    private void scalar(String name, double value) { glUniform1f(uniform(name), (float)value); }
    private void vector(String name, Vec value) { glUniform3f(uniform(name), (float)value.x(), (float)value.y(), (float)value.z()); }
    private void matrix(String name, float[] value) { glUniformMatrix4fv(uniform(name), false, value); }

    private static float[] identity() { return new float[]{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1}; }
    private static float[] rotation(double x, double y, double z) {
        double cx = Math.cos(x), sx = Math.sin(x), cy = Math.cos(y), sy = Math.sin(y), cz = Math.cos(z), sz = Math.sin(z);
        return new float[]{(float)(cz*cy),(float)(sz*cy),(float)-sy,0,
                (float)(cz*sy*sx-sz*cx),(float)(sz*sy*sx+cz*cx),(float)(cy*sx),0,
                (float)(cz*sy*cx+sz*sx),(float)(sz*sy*cx-cz*sx),(float)(cy*cx),0,0,0,0,1};
    }
    private static Vec transform(float[] m, Vec p) {
        return new Vec(m[0]*p.x()+m[4]*p.y()+m[8]*p.z(),m[1]*p.x()+m[5]*p.y()+m[9]*p.z(),m[2]*p.x()+m[6]*p.y()+m[10]*p.z());
    }
    private static float[] projection(Vec right, Vec up, Vec forward, double sx, double sy, double sz) {
        return new float[]{(float)(right.x()*sx),(float)(up.x()*sy),(float)(-forward.x()*sz),0,
                (float)(right.y()*sx),(float)(up.y()*sy),(float)(-forward.y()*sz),0,
                (float)(right.z()*sx),(float)(up.z()*sy),(float)(-forward.z()*sz),0,0,0,0,1};
    }
    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("OpenGL renderer must stay on its owning thread");
    }
    private void deleteTarget() {
        if (framebuffer != 0) glDeleteFramebuffers(framebuffer);
        if (colorTexture != 0) glDeleteTextures(colorTexture);
        if (depthBuffer != 0) glDeleteRenderbuffers(depthBuffer);
        if (readback != null) MemoryUtil.memFree(readback);
        framebuffer = colorTexture = depthBuffer = 0;
        readback = null; readbackInts = null;
        width = height = 0;
    }
    @Override public void close() {
        checkOwner();
        if (closed) return;
        closed = true;
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glBindVertexArray(0);
        glUseProgram(0);
        deleteTarget();
        if (shadowFramebuffer != 0) glDeleteFramebuffers(shadowFramebuffer);
        if (shadowTexture != 0) glDeleteTextures(shadowTexture);
        if (whiteTexture != 0) glDeleteTextures(whiteTexture);
        if (vbo != 0) glDeleteBuffers(vbo);
        if (vao != 0) glDeleteVertexArrays(vao);
        if (program != 0) glDeleteProgram(program);
        for (int texture : textures.values()) glDeleteTextures(texture);
        textures.clear();
    }
}
