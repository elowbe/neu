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
import java.util.HashMap;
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
    private static final int[] ATTRIBUTES = {3, 3, 2, 4, 2, 2, 2, 2};
    private static final String VERTEX_SHADER = """
        layout(location = 0) in vec3 position;
        layout(location = 1) in vec3 normal;
        layout(location = 2) in vec2 texCoord;
        layout(location = 3) in vec4 color;
        layout(location = 4) in vec2 surfaceUV;
        layout(location = 5) in vec2 normalUV;
        layout(location = 6) in vec2 emissionUV;
        layout(location = 7) in vec2 occlusionUV;
        out vec4 tint;
        out vec4 surfaceNormalUV;
        out vec4 emissionOcclusionUV;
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
            tint = color;
            surfaceNormalUV = vec4(surfaceUV, normalUV);
            emissionOcclusionUV = vec4(emissionUV, occlusionUV);
            shadowPosition = lightProjection * world;
            gl_Position = projection * world;
        }
        """;
    private static final String FRAGMENT_SHADER = """
        in vec3 worldPosition;
        in vec3 worldNormal;
        in vec2 uv;
        in vec4 shadowPosition;
        in vec4 tint;
        in vec4 surfaceNormalUV;
        in vec4 emissionOcclusionUV;
        uniform vec3 eye;
        uniform sampler2D surfaceTexture;
        uniform sampler2D normalTexture;
        uniform sampler2D emissionTexture;
        uniform sampler2D occlusionTexture;
        uniform float normalScale;
        uniform float occlusionStrength;
        uniform bool hasNormal;
        uniform sampler2D colorTexture;
        uniform sampler2D shadowTexture;
        uniform bool hasTexture;
        uniform bool flipV;
        uniform bool groundPass;
        uniform vec3 background;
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
        vec3 mappedNormal(vec3 n) {
            // Derive a tangent frame even for meshes exported without tangents.
            vec3 dx = dFdx(worldPosition), dy = dFdy(worldPosition);
            vec2 a = dFdx(surfaceNormalUV.zw), b = dFdy(surfaceNormalUV.zw);
            vec3 tx = cross(dy, n), ty = cross(n, dx);
            vec3 t = tx * a.x + ty * b.x, v = tx * a.y + ty * b.y;
            float size = max(dot(t,t), dot(v,v));
            vec3 m = texture(normalTexture, surfaceNormalUV.zw).xyz * 2.0 - 1.0;
            if (size < 1e-24) return n;
            return normalize((t*m.x + v*m.y) * (normalScale * inversesqrt(size)) + n*m.z);
        }
        vec3 displayColor(vec3 linear) {
            linear = max(linear, vec3(0.0));
            return mix(1.055 * pow(linear, vec3(1.0/2.4)) - 0.055, 12.92 * linear,
                       lessThanEqual(linear, vec3(0.0031308)));
        }
        void main() {
            vec2 coordinate = vec2(uv.x, flipV ? 1.0 - uv.y : uv.y);
            vec4 color = baseColor * tint * (hasTexture ? texture(colorTexture, coordinate) : vec4(1.0));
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
                if (hasNormal) n = mappedNormal(n);
                if (doubleSided && !gl_FrontFacing) n = -n;
                vec3 view = normalize(eye - worldPosition);
                float diffuse = max(dot(n, lightDirection), 0.0);
                float visible = shadows ? visibility(n) : 1.0;
                vec2 surface = texture(surfaceTexture, surfaceNormalUV.xy).gb;
                float rough = clamp(roughness * surface.x, 0.06, 1.0);
                float metal = clamp(metallic * surface.y, 0.0, 1.0);
                float ao = mix(1.0, texture(occlusionTexture, emissionOcclusionUV.zw).r, occlusionStrength);
                vec3 halfVector = lightDirection + view;
                float specular = length(halfVector) < 0.0001 ? 0.0 :
                    pow(max(dot(n, normalize(halfVector)), 0.0), max(2.0, 2.0 / (rough * rough) - 2.0));
                vec3 reflectance = mix(vec3(0.04), color.rgb, metal);
                // Broad sky/ground fill keeps metals legible outside the key light.
                vec3 reflection = reflect(-view, n);
                float sky = smoothstep(-0.35, 0.55, reflection.y);
                float fresnel = pow(1.0 - clamp(dot(n, view), 0.0, 1.0), 5.0);
                vec3 indirect = color.rgb * (0.85 + 0.35*n.y) * (1.0-metal)
                              + mix(reflectance, vec3(1.0), fresnel) * mix(0.6, 2.8, sky);
                vec3 direct = color.rgb * (1.0 - metal) + reflectance * specular * (3.0 - 2.0*rough);
                color.rgb = indirect * ambient * ao + direct * intensity * diffuse * visible
                          + emissive * texture(emissionTexture, emissionOcclusionUV.xy).rgb;
            }
            color.rgb = displayColor(color.rgb);
            if (groundPass) {
                float fade = smoothstep(1.0, 2.5, length(worldPosition.xz));
                color.rgb = mix(color.rgb, background, fade);
            }
            fragment = color;
        }
        """;

    private record Batch(int first, int count, Material material, Vec center) {}
    private final Thread owner = Thread.currentThread();
    private final List<Batch> batches = new ArrayList<>();
    private record TextureKey(BufferedImage image, int wrapS, int wrapT, boolean srgb) {}
    private final Map<TextureKey, Integer> textures = new HashMap<>();
    private final Map<String, Integer> uniforms = new java.util.HashMap<>();
    private final int stride;
    private double radius, bottom = Double.POSITIVE_INFINITY;
    private final Model3d model;
    private double roll = Double.NaN;
    private Vec shadowLight;
    private boolean shadowTextures;
    private final Material ground = new Material();
    private final String backend;
    private int vao, vbo, program, framebuffer, colorTexture, depthBuffer;
    private int multisampleFramebuffer, multisampleColor;
    private int shadowFramebuffer, shadowTexture, whiteTexture;
    private int width, height, groundFirst;
    private ByteBuffer readback;
    private IntBuffer readbackInts;
    private boolean closed;

    public Model3dGpuRenderer(Model3d model) {
        this.model = model;
        GLContextManager.ensureContext();
        backend = "OpenGL " + glGetString(GL_VERSION) + " / " + glGetString(GL_RENDERER);
        stride = model.materials.stream().anyMatch(m -> m.normalMap != null || m.metallicRoughnessMap != null
                || m.emissiveMap != null || m.occlusionMap != null) ? 20 : 12;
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
        for (Triangle triangle : model.triangles) {
            groups.computeIfAbsent(triangle.material(), key -> new ArrayList<>()).add(triangle);
            for (Vertex vertex : List.of(triangle.a(), triangle.b(), triangle.c())) {
                Vec p = vertex.position();
                radius = Math.max(radius, p.dot(p));
            }
        }
        if (!(radius > 0)) throw new IllegalArgumentException("Empty or degenerate mesh");
        radius = Math.sqrt(radius);
        int count = Math.addExact(Math.multiplyExact(model.triangles.size(), 3), 6);
        FloatBuffer data = MemoryUtil.memAllocFloat(Math.multiplyExact(count, stride));
        try {
            for (var group : groups.entrySet()) {
                int first = data.position() / stride;
                Vec center = new Vec(0, 0, 0);
                for (Triangle triangle : group.getValue()) {
                    for (Vertex vertex : List.of(triangle.a(), triangle.b(), triangle.c())) {
                        putVertex(data, vertex, group.getKey());
                        center = center.add(vertex.position());
                    }
                }
                int vertices = data.position() / stride - first;
                batches.add(new Batch(first, vertices, group.getKey(), center.mul(1.0 / vertices)));

            }
            groundFirst = data.position() / stride;
            for (float[] point : new float[][]{{-3,-3},{-3,3},{3,3},{-3,-3},{3,3},{3,-3}})
                putVertex(data, new Vertex(new Vec(point[0], 0, point[1]), new Vec(0,1,0), 0, 0), ground);
            data.flip();
            vao = glGenVertexArrays();
            vbo = glGenBuffers();
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, vbo);
            glBufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
            for (int i = 0, offset = 0; offset < stride; i++) {
                glEnableVertexAttribArray(i);
                glVertexAttribPointer(i, ATTRIBUTES[i], GL_FLOAT, false, stride * Float.BYTES, (long)offset * Float.BYTES);
                offset += ATTRIBUTES[i];
            }
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private void putVertex(FloatBuffer buffer, Vertex vertex, Material material) {
        Vec p = vertex.position(), n = vertex.normal();
        buffer.put((float)p.x()).put((float)p.y()).put((float)p.z());
        buffer.put((float)n.x()).put((float)n.y()).put((float)n.z());
        buffer.put((float)material.uv.u(vertex)).put((float)material.uv.v(vertex));
        Vec color = vertex.color();
        buffer.put((float)color.x()).put((float)color.y()).put((float)color.z()).put((float)vertex.alpha());
        if (stride == 20) {
            putUv(buffer, vertex, material.metallicRoughnessMap);
            putUv(buffer, vertex, material.normalMap);
            putUv(buffer, vertex, material.emissiveMap);
            putUv(buffer, vertex, material.occlusionMap);
        }
    }

    private static void putUv(FloatBuffer buffer, Vertex vertex, TextureMap map) {
        if (map == null) buffer.put(0).put(0);
        else buffer.put((float)map.uv().u(vertex)).put((float)map.uv().v(vertex));
    }

    private static int uploadTexture(TextureKey material) {
        BufferedImage image = material.image;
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
            glTexImage2D(GL_TEXTURE_2D, 0, material.srgb ? GL_SRGB8_ALPHA8 : GL_RGBA8, image.getWidth(), image.getHeight(), 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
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
        return render(settings, 0, 0);
    }

    BufferedImage render(Model3dRenderer.Settings settings, double panX, double panY) {
        checkOwner();
        if (closed) throw new IllegalStateException("Renderer is closed");
        resize(settings.width(), settings.height());
        if (roll != settings.rotationZ()) {
            roll = settings.rotationZ();
            shadowLight = null;
            bottom = Double.POSITIVE_INFINITY;
            double c = Math.cos(roll), s = Math.sin(roll);
            for (Triangle t : model.triangles) {
                for (Vertex v : List.of(t.a(), t.b(), t.c()))
                    bottom = Math.min(bottom, s*v.position().x() + c*v.position().y());
            }
        }
        float[] rotation = rotation(roll);
        Model3dCamera camera = Model3dCamera.from(settings);
        Vec light = settings.light().unit();
        Vec right = (Math.abs(light.y()) > .95 ? new Vec(1,0,0) : new Vec(0,1,0)).cross(light).unit();
        Vec up = light.cross(right);
        float[] lightProjection = projection(right, up, light, 1.0/3, 1.0/3, 1.0/6);
        float[] cameraProjection = camera.perspective(settings, radius);
        // Translate after perspective division by adding the offset times clip W.
        for (int col = 0; col < 16; col += 4) {
            cameraProjection[col] += panX * cameraProjection[col + 3];
            cameraProjection[col + 1] += panY * cameraProjection[col + 3];
        }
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
        integer("surfaceTexture", 2);
        integer("normalTexture", 3);
        integer("emissionTexture", 4);
        integer("occlusionTexture", 5);
        vector("eye", camera.view().mul(Model3dCamera.distance(radius)));
        integer("lighting", settings.lighting() ? 1 : 0);
        integer("shadows", settings.shadows() ? 1 : 0);
        scalar("ambient", settings.ambient());
        scalar("intensity", settings.intensity());
        vector("lightDirection", light);

        // Orbit and zoom never move the mesh relative to the light.
        if (settings.shadows() && settings.lighting() && (!light.equals(shadowLight)
                || shadowTextures != settings.textures())) {
            glBindFramebuffer(GL_FRAMEBUFFER, shadowFramebuffer);
            glViewport(0, 0, SHADOW_SIZE, SHADOW_SIZE);
            glClearDepth(1);
            glClear(GL_DEPTH_BUFFER_BIT);
            integer("shadowPass", 1);
            matrix("projection", lightProjection);
            // Never sample the texture currently attached to the shadow FBO.
            for (int unit = 1; unit <= 5; unit++) bind(unit, null, false);
            glEnable(GL_POLYGON_OFFSET_FILL);
            glPolygonOffset(1.5f, 2.0f);
            for (Batch batch : batches) draw(batch, settings, true);
            glDisable(GL_POLYGON_OFFSET_FILL);
            shadowLight = light;
            shadowTextures = settings.textures();
        }

        glBindFramebuffer(GL_FRAMEBUFFER, multisampleFramebuffer != 0 ? multisampleFramebuffer : framebuffer);
        glViewport(0, 0, width, height);
        int background = settings.background();
        float r = ((background >> 16) & 255)/255f, g = ((background >> 8) & 255)/255f, bkg = (background & 255)/255f;
        glClearColor(r, g, bkg, 1);
        glUniform3f(uniform("background"), r, g, bkg);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        integer("shadowPass", 0);
        matrix("projection", cameraProjection);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, shadowTexture);
        for (Batch batch : batches) if (!batch.material.alphaMode.equals("BLEND")) draw(batch, settings, false);
        if (settings.ground() && camera.view().y() >= 0) {
            float[] groundMatrix = identity();
            groundMatrix[13] = (float)(bottom - .005);
            matrix("modelMatrix", groundMatrix);
            integer("groundPass", 1);
            draw(new Batch(groundFirst, 6, ground, new Vec(0,0,0)), settings, false);
            integer("groundPass", 0);
            matrix("modelMatrix", rotation);
        }
        // Material batches keep draw-call count small; intersecting transparent
        // surfaces have the usual approximate back-to-front blending limitation.
        List<Batch> transparent = batches.stream().filter(b -> b.material.alphaMode.equals("BLEND"))
                .sorted(Comparator.comparingDouble(b -> transform(rotation, b.center).dot(camera.view()))).toList();
        glEnable(GL_BLEND);
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
        glDepthMask(false);
        for (Batch batch : transparent) draw(batch, settings, false);
        glDepthMask(true);
        glDisable(GL_BLEND);
        glDisable(GL_CULL_FACE);
        glDisable(GL_DEPTH_TEST);

        if (multisampleFramebuffer != 0) {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
        }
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
        glUniform4f(uniform("baseColor"), linear(m.r,m), linear(m.g,m), linear(m.b,m), (float)m.alpha);
        scalar("metallic", m.metallic);
        scalar("roughness", m.roughness);
        vector("emissive", m.emissive);
        integer("doubleSided", m.doubleSided || !settings.culling() ? 1 : 0);
        integer("unlit", m.unlit ? 1 : 0);
        integer("alphaMode", m.alphaMode.equals("MASK") ? 1 : m.alphaMode.equals("BLEND") ? 2 : 0);
        scalar("alphaCutoff", m.alphaCutoff);
        integer("flipV", m.flipV ? 1 : 0);
        boolean textured = settings.textures();
        integer("hasTexture", textured && m.texture != null ? 1 : 0);
        bind(0, textured ? m.baseMap() : null, true);
        if (!shadowPass) {
            bind(2, textured ? m.metallicRoughnessMap : null, false);
            bind(3, textured ? m.normalMap : null, false);
            bind(4, textured ? m.emissiveMap : null, true);
            bind(5, textured ? m.occlusionMap : null, false);
            integer("hasNormal", textured && m.normalMap != null ? 1 : 0);
            scalar("normalScale", m.normalScale);
            scalar("occlusionStrength", m.occlusionStrength);
        }
        glDrawArrays(GL_TRIANGLES, batch.first, batch.count);
    }

    private static float linear(double c, Material material) {
        if (material.linearColor) return (float)c;
        return (float)(c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4));
    }

    private void bind(int unit, TextureMap map, boolean srgb) {
        glActiveTexture(GL_TEXTURE0 + unit);
        int texture = map == null ? whiteTexture : textures.computeIfAbsent(
                new TextureKey(map.image(), map.wrapS(), map.wrapT(), srgb), Model3dGpuRenderer::uploadTexture);
        glBindTexture(GL_TEXTURE_2D, texture);
    }

    private void resize(int newWidth, int newHeight) {
        if (width == newWidth && height == newHeight) return;
        if (newWidth < 1 || newHeight < 1) throw new IllegalArgumentException("Invalid viewport dimensions");
        deleteTarget();
        width = newWidth; height = newHeight;
        colorTexture = createTexture(width, height, GL_RGBA8, GL_RGBA, GL_UNSIGNED_BYTE);
        framebuffer = glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, colorTexture, 0);
        // Cap multisample storage for large graph-configured viewports.
        int samples = (long)width * height <= 4_194_304 ? Math.min(4, glGetInteger(GL_MAX_SAMPLES)) : 0;
        if (samples > 1) {
            checkFramebuffer();
            multisampleFramebuffer = glGenFramebuffers();
            glBindFramebuffer(GL_FRAMEBUFFER, multisampleFramebuffer);
            multisampleColor = glGenRenderbuffers();
            glBindRenderbuffer(GL_RENDERBUFFER, multisampleColor);
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_RGBA8, width, height);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, multisampleColor);
        }
        depthBuffer = glGenRenderbuffers();
        glBindRenderbuffer(GL_RENDERBUFFER, depthBuffer);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_DEPTH_COMPONENT24, width, height);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depthBuffer);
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
    private static float[] rotation(double z) {
        float c = (float)Math.cos(z), s = (float)Math.sin(z);
        return new float[]{c,s,0,0,-s,c,0,0,0,0,1,0,0,0,0,1};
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
        if (multisampleFramebuffer != 0) glDeleteFramebuffers(multisampleFramebuffer);
        if (multisampleColor != 0) glDeleteRenderbuffers(multisampleColor);
        multisampleFramebuffer = multisampleColor = 0;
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
