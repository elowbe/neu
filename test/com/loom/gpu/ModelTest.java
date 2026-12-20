package com.loom.gpu;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import javax.imageio.ImageIO;

import groovy.lang.GroovyShell;
import groovy.lang.Script;

/**
 * Model loading (glTF, GLB, OBJ + MTL, STL) and the Gpu model helpers,
 *. The rendering checks need a GPU with
 * OpenGL 4.0; pass --no-gpu to run only the loader checks.
 */
public final class ModelTest {
	@Test
	void regression() throws Throwable {
		main(new String[] {"--no-gpu"});
	}

	public static void main(String[] args) throws Throwable {
		Path dir = Files.createTempDirectory("model-test");
		gltfAppliesNodeTransformsAndMaterials(dir);
		glbMatchesGltf(dir);
		objWithMaterialsTexturesAndMissingNormals(dir);
		stlBinaryAndAscii(dir);
		compressedGltfIsExplained(dir);
		if (!java.util.Arrays.asList(args).contains("--no-gpu")) {
			rendersModelsWithMaterialsAndShadow(dir);
			mirroredTransformStillRenders(dir);
			customShaderGetsMaterialUniforms(dir);
		}
		System.out.println("Model tests passed");
	}

	// ---------------------------------------------------------------- loaders

	private static void gltfAppliesNodeTransformsAndMaterials(Path dir) throws Exception {
		Path file = dir.resolve("cube.gltf");
		Files.writeString(file, gltf(cubeBuffer(), "data:application/octet-stream;base64,", new float[] { 1, 0, 0, 1 }));
		ModelLoader.Data data = ModelLoader.load(file.toString());
		check(data.parts.size() == 1, "one part per material");
		ModelLoader.Part part = data.parts.get(0);
		check(part.indices.length == 36, "cube has 12 triangles");
		// Parent translates by (10,0,0), child scales by 2: the cube spans 9..11 in x.
		check(close(data.min[0], 9) && close(data.max[0], 11), "node transforms baked: " + data.min[0] + ".." + data.max[0]);
		check(close(data.min[1], -1) && close(data.max[1], 1), "scale applied to y");
		check(part.material.name.equals("Red") && close(part.material.baseColor[0], 1)
				&& close(part.material.baseColor[1], 0), "material color");
		check(close(part.material.roughness, 0.25f) && close(part.material.metallic, 0), "pbr factors");
		// A +Y face vertex normal stays unit length after the scale.
		boolean unitNormals = true;
		for (int i = 0; i < part.vertices.length; i += ModelLoader.STRIDE) {
			float nx = part.vertices[i + 3], ny = part.vertices[i + 4], nz = part.vertices[i + 5];
			unitNormals &= close(nx * nx + ny * ny + nz * nz, 1);
		}
		check(unitNormals, "normals renormalized");
		// glTF v=0 is the image top; the loader flips it for OpenGL.
		float firstV = part.vertices[7];
		check(close(firstV, 1), "uv v flipped (" + firstV + ")");
		check(part.vertices[8] == 1 && part.vertices[11] == 1, "default vertex color is white");
	}

	private static void glbMatchesGltf(Path dir) throws Exception {
		byte[] bin = cubeBuffer();
		byte[] json = gltf(bin, null, new float[] { 0, 0, 1, 1 }).getBytes(StandardCharsets.UTF_8);
		Path file = dir.resolve("cube.glb");
		Files.write(file, glb(json, bin));
		ModelLoader.Data data = ModelLoader.load(file.toString());
		check(data.parts.size() == 1 && data.parts.get(0).indices.length == 36, "glb geometry");
		check(close(data.min[0], 9) && close(data.max[0], 11), "glb transforms");
		check(close(data.parts.get(0).material.baseColor[2], 1), "glb material");
		// Detected by content even without the extension.
		Path renamed = dir.resolve("cube.bin");
		Files.write(renamed, glb(json, bin));
		check(ModelLoader.load(renamed.toString()).parts.size() == 1, "glb sniffed by magic");
	}

	private static void objWithMaterialsTexturesAndMissingNormals(Path dir) throws Exception {
		Path textures = dir.resolve("my textures");
		Files.createDirectories(textures);
		BufferedImage checker = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
		checker.setRGB(0, 0, Color.WHITE.getRGB());
		ImageIO.write(checker, "png", textures.resolve("wood grain.png").toFile());
		Files.writeString(dir.resolve("house.mtl"), """
				newmtl Roof
				Kd 0.8 0.1 0.1
				Ns 250
				newmtl Glass
				Kd 0.2 0.3 0.9
				d 0.4
				newmtl Wood
				Kd 1 1 1
				map_Kd -s 1 1 1 my textures/wood grain.png
				""");
		Files.writeString(dir.resolve("house.obj"), """
				# a quad, a triangle and a textured quad, with no normals
				mtllib house.mtl
				v 0 0 0
				v 1 0 0
				v 1 1 0
				v 0 1 0
				vt 0 0
				vt 1 0
				vt 1 1
				vt 0 1
				usemtl Roof
				f 1/1 2/2 3/3 4/4
				usemtl Glass
				f -4 -3 -2
				usemtl Wood
				f 1/1 2/2 3/3 4/4
				""");
		ModelLoader.Data data = ModelLoader.load(dir.resolve("house.obj").toString());
		check(data.parts.size() == 3, "one part per usemtl: " + data.parts.size());
		check(data.warnings.isEmpty(), "no warnings: " + data.warnings);
		ModelLoader.Part roof = data.parts.get(0);
		check(roof.indices.length == 6, "quad fan-triangulated");
		check(roof.vertices.length == 4 * ModelLoader.STRIDE, "shared corners deduplicated");
		check(close(roof.vertices[5], 1), "computed normal faces +Z");
		check(close(roof.material.baseColor[0], .8f), "Kd read");
		check(close(roof.material.roughness, 1 - (float) Math.sqrt(.25)), "Ns mapped to roughness");
		ModelLoader.Part glass = data.parts.get(1);
		check(glass.material.alphaMode.equals("BLEND") && close(glass.material.baseColor[3], .4f), "d makes it see-through");
		check(glass.indices.length == 3, "negative indices");
		check(data.parts.get(2).material.baseColorImage != null, "map_Kd with options and spaces loads");
		check(close(roof.vertices[ModelLoader.STRIDE * 2 + 7], 1), "obj uv keeps v up");
	}

	private static void stlBinaryAndAscii(Path dir) throws Exception {
		ByteBuffer b = ByteBuffer.allocate(84 + 50).order(ByteOrder.LITTLE_ENDIAN);
		b.position(80);
		b.putInt(1);
		b.putFloat(0).putFloat(0).putFloat(0); // stored normal is ignored
		float[] tri = { 0, 0, 0, 1, 0, 0, 0, 1, 0 };
		for (float f : tri)
			b.putFloat(f);
		b.putShort((short) 0);
		Path binary = dir.resolve("tri.stl");
		Files.write(binary, b.array());
		ModelLoader.Data data = ModelLoader.load(binary.toString());
		check(data.parts.get(0).indices.length == 3, "binary stl");
		check(close(data.parts.get(0).vertices[5], 1), "stl normal from winding");
		Path ascii = dir.resolve("tri-ascii.stl");
		Files.writeString(ascii, """
				solid t
				facet normal 0 0 1
				outer loop
				vertex 0 0 0
				vertex 2 0 0
				vertex 0 2 0
				endloop
				endfacet
				endsolid t
				""");
		data = ModelLoader.load(ascii.toString());
		check(close(data.max[0], 2), "ascii stl");
	}

	private static void compressedGltfIsExplained(Path dir) throws Exception {
		Path file = dir.resolve("draco.gltf");
		Files.writeString(file, """
				{"asset":{"version":"2.0"},"extensionsRequired":["KHR_draco_mesh_compression"]}
				""");
		try {
			ModelLoader.load(file.toString());
			throw new AssertionError("draco should be refused");
		} catch (java.io.IOException e) {
			check(e.getMessage().contains("Compression"), "explains how to re-export: " + e.getMessage());
		}
	}

	// ---------------------------------------------------------------- rendering

	private static void rendersModelsWithMaterialsAndShadow(Path dir) throws Throwable {
		String path = dir.resolve("cube.glb").toString().replace("\\", "/");
		BufferedImage frame = render("""
				void setup(Gpu gpu) { gpu.clearColor = [1, 1, 1] }
				void render(Gpu gpu) {
				    def m = gpu.model('%s')
				    assert m.is(gpu.model('%s'))
				    def t = m.fitOnGround(1)
				    def view = gpu.orbit(m, t, 0, 0.35)
				    gpu.contactShadow(m, view, t)
				    gpu.render(m, view, t)
				}
				""".formatted(path, path), 120, 120);
		ImageIO.write(frame, "png", new File(System.getProperty("model.test.out", dir.toString()), "render.png"));
		int center = frame.getRGB(60, 60);
		check(blue(center) > red(center) + 40, "blue glb cube in the middle: " + Integer.toHexString(center));
		// Below the cube the white background is darkened by the contact shadow.
		int shadow = -1;
		for (int y = 119; y > 60; y--) {
			int p = frame.getRGB(60, y);
			if (red(p) < 245 && Math.abs(red(p) - blue(p)) < 8) {
				shadow = p;
				break;
			}
		}
		check(shadow != -1, "contact shadow under the model");
		BufferedImage preview = render("""
				void render(Gpu gpu) { gpu.preview(gpu.model('%s')) }
				""".formatted(path), 80, 80);
		check(blue(preview.getRGB(40, 40)) > 60, "preview shows the model");
	}

	private static void mirroredTransformStillRenders(Path dir) throws Throwable {
		String path = dir.resolve("cube.glb").toString().replace("\\", "/");
		BufferedImage frame = render("""
				void render(Gpu gpu) {
				    gpu.clear(0, 0, 0)
				    def m = gpu.model('%s')
				    def t = Mat4.scaling(-1, 1, 1) * m.fit(1)
				    gpu.render(m, gpu.orbit(m, t, 0.4, 0.3), t)
				}
				""".formatted(path), 60, 60);
		check(blue(frame.getRGB(30, 30)) > 60, "mirrored model is not culled inside out");
	}

	private static void customShaderGetsMaterialUniforms(Path dir) throws Throwable {
		String path = dir.resolve("cube.glb").toString().replace("\\", "/");
		BufferedImage frame = render("""
				@groovy.transform.Field Shader flat
				void setup(Gpu gpu) {
				    flat = gpu.shader('''
				        layout(location=0) in vec3 position;
				        uniform mat4 mvp;
				        void main(){ gl_Position = mvp * vec4(position, 1); }
				    ''', '''
				        uniform vec4 baseColor;
				        out vec4 color;
				        void main(){ color = baseColor; }
				    ''')
				}
				void render(Gpu gpu) {
				    gpu.clear(0, 0, 0)
				    def m = gpu.model('%s')
				    m.parts[0].setBaseColor(0, 1, 0)
				    def t = m.fit(1)
				    flat.set('mvp', gpu.perspective(45, .05, 100) * gpu.orbit(m, t, 0, 0) * t)
				    gpu.draw(flat, m)
				}
				""".formatted(path), 60, 60);
		int center = frame.getRGB(30, 30);
		check(green(center) > 245 && red(center) < 10, "draw(shader, model) set baseColor: " + Integer.toHexString(center));
	}

	private static BufferedImage render(String source, int width, int height) throws Throwable {
		Script script = new GroovyShell().parse("import com.loom.gpu.*;\n" + source);
		script.run();
		boolean setup = !script.getMetaClass().respondsTo(script, "setup", new Object[] { Gpu.class }).isEmpty();
		CanvasGpuRenderer renderer = new CanvasGpuRenderer(
				setup ? g -> script.invokeMethod("setup", new Object[] { g }) : null,
				g -> script.invokeMethod("render", new Object[] { g }), warning -> {
					throw new AssertionError(warning);
				});
		try {
			BufferedImage frame = null;
			for (int i = 0; i < 3; i++)
				frame = renderer.frame(width, height, 0, 0, false, 10_000);
			check(frame != null, "frame rendered");
			return frame;
		} finally {
			renderer.close();
		}
	}

	// ---------------------------------------------------------------- fixtures

	/** Built-in cube: positions, normals, uvs (stride 32 bytes) then ushort indices. */
	private static byte[] cubeBuffer() {
		float[][] g = Geometry.cube();
		ByteBuffer b = ByteBuffer.allocate(g[0].length * 4 + g[1].length * 2 + 2).order(ByteOrder.LITTLE_ENDIAN);
		for (float f : g[0])
			b.putFloat(f);
		for (float i : g[1])
			b.putShort((short) i);
		return b.array();
	}

	private static String gltf(byte[] bin, String dataUriPrefix, float[] color) {
		int vertexBytes = 24 * 32;
		String uri = dataUriPrefix == null ? "" : ",\"uri\":\"" + dataUriPrefix + Base64.getEncoder().encodeToString(bin) + "\"";
		return """
				{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],
				 "nodes":[{"translation":[10,0,0],"children":[1]},{"mesh":0,"scale":[2,2,2]}],
				 "meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"TEXCOORD_0":2},"indices":3,"material":0}]}],
				 "materials":[{"name":"Red","pbrMetallicRoughness":{"baseColorFactor":[%s,%s,%s,%s],"metallicFactor":0,"roughnessFactor":0.25}}],
				 "buffers":[{"byteLength":%d%s}],
				 "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":%d,"byteStride":32},
				                {"buffer":0,"byteOffset":%d,"byteLength":72}],
				 "accessors":[
				   {"bufferView":0,"byteOffset":0,"componentType":5126,"count":24,"type":"VEC3"},
				   {"bufferView":0,"byteOffset":12,"componentType":5126,"count":24,"type":"VEC3"},
				   {"bufferView":0,"byteOffset":24,"componentType":5126,"count":24,"type":"VEC2"},
				   {"bufferView":1,"componentType":5123,"count":36,"type":"SCALAR"}]}
				""".formatted(color[0], color[1], color[2], color[3], bin.length, uri, vertexBytes, vertexBytes);
	}

	private static byte[] glb(byte[] json, byte[] bin) {
		int jsonLength = (json.length + 3) & ~3, binLength = (bin.length + 3) & ~3;
		ByteBuffer b = ByteBuffer.allocate(12 + 8 + jsonLength + 8 + binLength).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt(0x46546C67).putInt(2).putInt(b.capacity());
		b.putInt(jsonLength).putInt(0x4E4F534A).put(json);
		while (b.position() < 20 + jsonLength)
			b.put((byte) ' ');
		b.putInt(binLength).putInt(0x004E4942).put(bin);
		return b.array();
	}

	private static boolean close(float a, float b) {
		return Math.abs(a - b) < 1e-4;
	}

	private static int red(int argb) {
		return (argb >> 16) & 255;
	}

	private static int green(int argb) {
		return (argb >> 8) & 255;
	}

	private static int blue(int argb) {
		return argb & 255;
	}

	private static void check(boolean condition, String message) {
		if (!condition)
			throw new AssertionError(message);
	}
}
