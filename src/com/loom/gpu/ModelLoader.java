package com.loom.gpu;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;

import groovy.json.JsonSlurper;

/**
 * Reads 3D model files into CPU-side parts for {@link Model}: glTF 2.0
 * ({@code .gltf} with external or embedded buffers, and binary {@code .glb}),
 * Wavefront {@code .obj} with its {@code .mtl} materials, and {@code .stl}
 * (binary or ASCII). Node transforms are baked in, so every part is in model
 * space; parts that share a material are merged into one draw.
 * <p>
 * Vertices use {@link #LAYOUT}. Texture coordinates follow OpenGL (v = 0 at the
 * bottom of the image), the way {@link Texture#update(BufferedImage)} uploads.
 */
final class ModelLoader {
	/** Vertex layout of every part: locations 0 to 3. */
	static final String LAYOUT = "position:3 normal:3 uv:2 color:4";
	static final int STRIDE = 12;

	private ModelLoader() {
	}

	/** One material's data. Colors are linear, as in glTF. */
	static final class Material {
		String name = "default";
		float[] baseColor = { 1, 1, 1, 1 };
		float[] emissive = { 0, 0, 0 };
		float metallic = 0, roughness = 0.6f;
		BufferedImage baseColorImage;
		/** Linear data maps used by Pbr: tangent-space normals, glTF metallic (B) roughness (G), occlusion (R). */
		BufferedImage normalImage, metallicRoughnessImage, occlusionImage;
		/** sRGB emission map multiplied with emissive. */
		BufferedImage emissiveImage;
		float normalScale = 1, occlusionStrength = 1;
		float clearcoat, clearcoatRoughness, sheenRoughness = 0.5f;
		float[] sheen = { 0, 0, 0 };
		String alphaMode = "OPAQUE";
		float alphaCutoff = 0.5f;
		boolean doubleSided;
	}

	/** Triangles that share a material, in model space. */
	static final class Part {
		final String name;
		final float[] vertices;
		final int[] indices;
		final Material material;

		Part(String name, float[] vertices, int[] indices, Material material) {
			this.name = name;
			this.vertices = vertices;
			this.indices = indices;
			this.material = material;
		}
	}

	/** A whole file: its parts, model-space bounds and anything skipped. */
	static final class Data {
		final List<Part> parts = new ArrayList<>();
		final List<String> warnings = new ArrayList<>();
		final float[] min = { Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY };
		final float[] max = { Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY };

		void add(Part part) {
			if (part.indices.length == 0)
				return;
			parts.add(part);
			for (int i = 0; i < part.vertices.length; i += STRIDE)
				for (int k = 0; k < 3; k++) {
					min[k] = Math.min(min[k], part.vertices[i + k]);
					max[k] = Math.max(max[k], part.vertices[i + k]);
				}
		}
	}

	// ---------------------------------------------------------------- entry points

	/** Loads a file path, file: URI or http(s) URL; the format comes from the extension or content. */
	static Data load(String pathOrUrl) throws IOException {
		URI uri = pathOrUrl.matches("(?i)(https?|file):.*") ? URI.create(pathOrUrl)
				: new File(pathOrUrl).getAbsoluteFile().toURI();
		return load(read(uri), uri);
	}

	/** Loads file bytes; {@code base} resolves the external buffers, textures and .mtl files they name. */
	static Data load(byte[] bytes, URI base) throws IOException {
		String path = base == null ? "" : base.getPath().toLowerCase(Locale.ROOT);
		if (bytes.length >= 4 && bytes[0] == 'g' && bytes[1] == 'l' && bytes[2] == 'T' && bytes[3] == 'F')
			return new Gltf(base).glb(bytes);
		if (path.endsWith(".gltf"))
			return new Gltf(base).json(bytes, null);
		if (path.endsWith(".obj"))
			return obj(bytes, base);
		if (path.endsWith(".stl"))
			return stl(bytes);
		if (path.endsWith(".glb"))
			throw new IOException("Not a GLB file (bad header)");
		String head = new String(bytes, 0, Math.min(bytes.length, 256), StandardCharsets.UTF_8).trim();
		if (head.startsWith("{"))
			return new Gltf(base).json(bytes, null);
		if (head.startsWith("solid") || bytes.length >= 84)
			return stl(bytes);
		throw new IOException("Unknown model format; use .glb, .gltf, .obj or .stl");
	}

	static byte[] read(URI uri) throws IOException {
		if ("file".equalsIgnoreCase(uri.getScheme()))
			return Files.readAllBytes(Path.of(uri));
		try (InputStream in = uri.toURL().openStream()) {
			return in.readAllBytes();
		}
	}

	/** Resolves a reference relative to base; plain paths (OBJ, MTL) are percent-encoded first. */
	static URI resolve(URI base, String reference, boolean alreadyEncoded) throws IOException {
		String ref = reference.replace('\\', '/');
		try {
			URI target = alreadyEncoded ? new URI(ref) : null;
			if (target != null && target.isAbsolute())
				return target;
			if (target == null) {
				File file = new File(ref);
				if (file.isAbsolute())
					return file.toURI();
				StringBuilder encoded = new StringBuilder();
				for (String segment : ref.split("/", -1)) {
					if (encoded.length() > 0 || ref.startsWith("/"))
						encoded.append('/');
					encoded.append(URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
				}
				target = new URI(encoded.toString());
			}
			if (base == null)
				throw new IOException("Cannot resolve '" + reference + "' without a base location");
			return base.resolve(target);
		} catch (URISyntaxException e) {
			if (alreadyEncoded)
				return resolve(base, reference, false);
			throw new IOException("Bad reference '" + reference + "': " + e.getMessage(), e);
		}
	}

	static BufferedImage image(byte[] bytes, String what, Data data) {
		try {
			BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
			if (image == null)
				data.warnings.add(what + ": unsupported image format (use PNG or JPEG)");
			return image;
		} catch (IOException | RuntimeException e) {
			data.warnings.add(what + ": " + e.getMessage());
			return null;
		}
	}

	// ---------------------------------------------------------------- glTF 2.0

	private static final class Gltf {
		private final URI base;
		private Map<?, ?> json;
		private ByteBuffer glbBin;
		private final Map<Integer, ByteBuffer> buffers = new HashMap<>();
		private final Map<Integer, BufferedImage> images = new HashMap<>();
		private final Map<Integer, Material> materials = new HashMap<>();
		private final Data data = new Data();
		/** material index (-1 = default) → merged geometry */
		private final Map<Integer, Builder> builders = new LinkedHashMap<>();

		Gltf(URI base) {
			this.base = base;
		}

		Data glb(byte[] bytes) throws IOException {
			ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
			if (bytes.length < 20 || b.getInt(0) != 0x46546C67)
				throw new IOException("Not a GLB file");
			if (b.getInt(4) != 2)
				throw new IOException("GLB version " + b.getInt(4) + " is not supported (need glTF 2.0)");
			int length = Math.min(b.getInt(8), bytes.length);
			byte[] jsonChunk = null;
			for (int offset = 12; offset + 8 <= length;) {
				int chunkLength = b.getInt(offset), type = b.getInt(offset + 4);
				int start = offset + 8;
				if (chunkLength < 0 || start + chunkLength > length)
					throw new IOException("GLB chunk runs past the end of the file");
				if (type == 0x4E4F534A && jsonChunk == null)
					jsonChunk = Arrays.copyOfRange(bytes, start, start + chunkLength);
				else if (type == 0x004E4942 && glbBin == null)
					glbBin = ByteBuffer.wrap(bytes, start, chunkLength).slice().order(ByteOrder.LITTLE_ENDIAN);
				offset = start + ((chunkLength + 3) & ~3);
			}
			if (jsonChunk == null)
				throw new IOException("GLB file has no JSON chunk");
			return json(jsonChunk, glbBin);
		}

		Data json(byte[] bytes, ByteBuffer bin) throws IOException {
			glbBin = bin;
			Object parsed = new JsonSlurper().parseText(new String(bytes, StandardCharsets.UTF_8));
			if (!(parsed instanceof Map))
				throw new IOException("glTF JSON is not an object");
			json = (Map<?, ?>) parsed;
			Map<?, ?> asset = map(json.get("asset"));
			String version = asset == null ? "" : String.valueOf(asset.get("version"));
			if (!version.startsWith("2"))
				throw new IOException("glTF version '" + version + "' is not supported (need 2.0)");
			for (Object ext : list(json.get("extensionsRequired"))) {
				String name = String.valueOf(ext);
				if (name.equals("KHR_draco_mesh_compression") || name.equals("EXT_meshopt_compression"))
					throw new IOException("This glTF uses " + name
							+ "; export it again without mesh compression (in Blender untick Compression)");
				if (!name.equals("KHR_materials_emissive_strength") && !name.equals("KHR_texture_transform")
						&& !name.equals("KHR_mesh_quantization") && !name.equals("KHR_materials_clearcoat")
						&& !name.equals("KHR_materials_sheen"))
					data.warnings.add("Required extension " + name + " is not supported; the model may look wrong");
			}

			List<?> nodes = list(json.get("nodes"));
			List<Object> roots = new ArrayList<>();
			List<?> scenes = list(json.get("scenes"));
			if (!scenes.isEmpty()) {
				int scene = integer(json.get("scene"), 0);
				Map<?, ?> s = map(scenes.get(Math.min(Math.max(scene, 0), scenes.size() - 1)));
				roots.addAll(list(s == null ? null : s.get("nodes")));
			} else if (!nodes.isEmpty()) {
				boolean[] child = new boolean[nodes.size()];
				for (Object n : nodes)
					for (Object c : list(map(n).get("children")))
						child[integer(c, 0)] = true;
				for (int i = 0; i < nodes.size(); i++)
					if (!child[i])
						roots.add(i);
			} else {
				List<?> meshes = list(json.get("meshes"));
				for (int i = 0; i < meshes.size(); i++)
					mesh(i, Mat4.identity());
			}
			for (Object root : roots)
				node(integer(root, 0), Mat4.identity(), 0);
			for (Map.Entry<Integer, Builder> entry : builders.entrySet()) {
				Material material = material(entry.getKey());
				data.add(entry.getValue().build(material.name, material));
			}
			if (data.parts.isEmpty())
				throw new IOException("The glTF file has no triangle meshes");
			return data;
		}

		private void node(int index, Mat4 parent, int depth) throws IOException {
			List<?> nodes = list(json.get("nodes"));
			if (index < 0 || index >= nodes.size() || depth > 256)
				return;
			Map<?, ?> node = map(nodes.get(index));
			Mat4 world = parent.mul(local(node));
			if (node.get("mesh") != null)
				mesh(integer(node.get("mesh"), 0), world);
			for (Object child : list(node.get("children")))
				node(integer(child, 0), world, depth + 1);
		}

		private static Mat4 local(Map<?, ?> node) {
			List<?> matrix = list(node.get("matrix"));
			if (matrix.size() == 16) {
				float[] m = new float[16];
				for (int i = 0; i < 16; i++)
					m[i] = number(matrix.get(i), 0);
				return Mat4.of(m);
			}
			float[] t = floats(node.get("translation"), 0, 0, 0);
			float[] r = floats(node.get("rotation"), 0, 0, 0, 1);
			float[] s = floats(node.get("scale"), 1, 1, 1);
			float x = r[0], y = r[1], z = r[2], w = r[3];
			float[] rot = { 1 - 2 * (y * y + z * z), 2 * (x * y + z * w), 2 * (x * z - y * w), 0, //
					2 * (x * y - z * w), 1 - 2 * (x * x + z * z), 2 * (y * z + x * w), 0, //
					2 * (x * z + y * w), 2 * (y * z - x * w), 1 - 2 * (x * x + y * y), 0, //
					0, 0, 0, 1 };
			return Mat4.translation(t[0], t[1], t[2]).mul(Mat4.of(rot)).mul(Mat4.scaling(s[0], s[1], s[2]));
		}

		private void mesh(int index, Mat4 world) throws IOException {
			List<?> meshes = list(json.get("meshes"));
			if (index < 0 || index >= meshes.size())
				return;
			Map<?, ?> mesh = map(meshes.get(index));
			Mat4 normalMatrix = world.inverse().transpose();
			float[] w = world.m;
			float det = w[0] * (w[5] * w[10] - w[9] * w[6]) - w[4] * (w[1] * w[10] - w[9] * w[2])
					+ w[8] * (w[1] * w[6] - w[5] * w[2]);
			for (Object p : list(mesh.get("primitives"))) {
				Map<?, ?> primitive = map(p);
				Map<?, ?> ext = map(primitive.get("extensions"));
				if (ext != null && ext.get("KHR_draco_mesh_compression") != null)
					throw new IOException("This glTF uses Draco mesh compression; export it again without "
							+ "compression (in Blender untick Compression)");
				int mode = integer(primitive.get("mode"), 4);
				if (mode < 4) {
					data.warnings.add("Skipped a point or line primitive in mesh " + index);
					continue;
				}
				Map<?, ?> attributes = map(primitive.get("attributes"));
				if (attributes == null || attributes.get("POSITION") == null)
					continue;
				float[] positions = accessorFloats(integer(attributes.get("POSITION"), 0));
				int count = positions.length / 3;
				float[] normals = attributes.get("NORMAL") == null ? null
						: accessorFloats(integer(attributes.get("NORMAL"), 0));
				int materialIndex = integer(primitive.get("material"), -1);
				Material material = material(materialIndex);
				int uvSet = uvSets.getOrDefault(materialIndex, 0);
				Object uvAccessor = attributes.get("TEXCOORD_" + uvSet);
				float[] uvs = uvAccessor == null ? null : accessorFloats(integer(uvAccessor, 0));
				Object colorAccessor = attributes.get("COLOR_0");
				float[] colors = colorAccessor == null ? null : accessorFloats(integer(colorAccessor, 0));
				int colorComponents = colors == null ? 0 : Math.max(1, colors.length / Math.max(1, count));

				int[] indices = primitive.get("indices") == null ? sequence(count)
						: accessorInts(integer(primitive.get("indices"), 0));
				indices = triangles(indices, mode);
				if (det < 0)
					for (int i = 0; i + 2 < indices.length; i += 3) {
						int swap = indices[i + 1];
						indices[i + 1] = indices[i + 2];
						indices[i + 2] = swap;
					}
				for (int i : indices)
					if (i < 0 || i >= count)
						throw new IOException("Mesh " + index + " has an index out of range");
				if (normals == null)
					normals = smoothNormals(positions, indices);

				Builder builder = builders.computeIfAbsent(materialIndex, k -> new Builder());
				int first = builder.vertexCount();
				for (int v = 0; v < count; v++) {
					float[] pos = world.transform(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2]);
					float[] nrm = normalMatrix.transform(normals[v * 3], normals[v * 3 + 1], normals[v * 3 + 2], 0);
					float length = (float) Math.sqrt(nrm[0] * nrm[0] + nrm[1] * nrm[1] + nrm[2] * nrm[2]);
					if (length > 0)
						for (int k = 0; k < 3; k++)
							nrm[k] /= length;
					float u = uvs == null ? 0 : uvs[v * 2], vv = uvs == null ? 0 : 1 - uvs[v * 2 + 1];
					float r = 1, g = 1, b = 1, a = 1;
					if (colors != null) {
						int c = v * colorComponents;
						r = colors[c];
						g = colorComponents > 1 ? colors[c + 1] : r;
						b = colorComponents > 2 ? colors[c + 2] : r;
						a = colorComponents > 3 ? colors[c + 3] : 1;
					}
					builder.vertex(pos[0], pos[1], pos[2], nrm[0], nrm[1], nrm[2], u, vv, r, g, b, a);
				}
				for (int i : indices)
					builder.index(first + i);
			}
		}

		private final Map<Integer, Integer> uvSets = new HashMap<>();

		private Material material(int index) throws IOException {
			Material cached = materials.get(index);
			if (cached != null)
				return cached;
			Material material = new Material();
			List<?> all = list(json.get("materials"));
			if (index >= 0 && index < all.size()) {
				Map<?, ?> m = map(all.get(index));
				material.name = m.get("name") == null ? "material" + index : String.valueOf(m.get("name"));
				Map<?, ?> pbr = map(m.get("pbrMetallicRoughness"));
				material.metallic = 1;
				material.roughness = 1;
				if (pbr != null) {
					material.baseColor = floats(pbr.get("baseColorFactor"), 1, 1, 1, 1);
					material.metallic = number(pbr.get("metallicFactor"), 1);
					material.roughness = number(pbr.get("roughnessFactor"), 1);
					Map<?, ?> texture = map(pbr.get("baseColorTexture"));
					if (texture != null) {
						material.baseColorImage = textureImage(integer(texture.get("index"), -1));
						uvSets.put(index, integer(texture.get("texCoord"), 0));
					}
					Map<?, ?> mr = map(pbr.get("metallicRoughnessTexture"));
					if (mr != null)
						material.metallicRoughnessImage = textureImage(integer(mr.get("index"), -1));
				}
				Map<?, ?> normal = map(m.get("normalTexture"));
				if (normal != null) {
					material.normalImage = textureImage(integer(normal.get("index"), -1));
					material.normalScale = number(normal.get("scale"), 1);
				}
				Map<?, ?> occlusion = map(m.get("occlusionTexture"));
				if (occlusion != null) {
					material.occlusionImage = textureImage(integer(occlusion.get("index"), -1));
					material.occlusionStrength = number(occlusion.get("strength"), 1);
				}
				Map<?, ?> emissiveTexture = map(m.get("emissiveTexture"));
				if (emissiveTexture != null)
					material.emissiveImage = textureImage(integer(emissiveTexture.get("index"), -1));
				material.emissive = floats(m.get("emissiveFactor"), 0, 0, 0);
				Map<?, ?> ext = map(m.get("extensions"));
				Map<?, ?> strength = ext == null ? null : map(ext.get("KHR_materials_emissive_strength"));
				if (strength != null) {
					float s = number(strength.get("emissiveStrength"), 1);
					for (int k = 0; k < 3; k++)
						material.emissive[k] *= s;
				}
				Map<?, ?> coat = ext == null ? null : map(ext.get("KHR_materials_clearcoat"));
				if (coat != null) {
					material.clearcoat = number(coat.get("clearcoatFactor"), 0);
					material.clearcoatRoughness = number(coat.get("clearcoatRoughnessFactor"), 0);
				}
				Map<?, ?> sheen = ext == null ? null : map(ext.get("KHR_materials_sheen"));
				if (sheen != null) {
					material.sheen = floats(sheen.get("sheenColorFactor"), 0, 0, 0);
					material.sheenRoughness = number(sheen.get("sheenRoughnessFactor"), 0);
				}
				material.alphaMode = m.get("alphaMode") == null ? "OPAQUE"
						: String.valueOf(m.get("alphaMode")).toUpperCase(Locale.ROOT);
				material.alphaCutoff = number(m.get("alphaCutoff"), 0.5f);
				material.doubleSided = Boolean.TRUE.equals(m.get("doubleSided"));
			} else {
				material.doubleSided = true;
			}
			materials.put(index, material);
			return material;
		}

		private BufferedImage textureImage(int textureIndex) throws IOException {
			List<?> textures = list(json.get("textures"));
			if (textureIndex < 0 || textureIndex >= textures.size())
				return null;
			Map<?, ?> texture = map(textures.get(textureIndex));
			Object source = texture.get("source");
			if (source == null) {
				data.warnings.add("Texture " + textureIndex + " uses an unsupported image extension (use PNG or JPEG)");
				return null;
			}
			int imageIndex = integer(source, -1);
			if (images.containsKey(imageIndex))
				return images.get(imageIndex);
			List<?> all = list(json.get("images"));
			BufferedImage image = null;
			if (imageIndex >= 0 && imageIndex < all.size()) {
				Map<?, ?> info = map(all.get(imageIndex));
				String what = "Image " + (info.get("name") != null ? info.get("name") : imageIndex);
				try {
					byte[] bytes;
					if (info.get("bufferView") != null) {
						ByteBuffer view = bufferView(integer(info.get("bufferView"), 0));
						bytes = new byte[view.remaining()];
						view.get(bytes);
					} else {
						bytes = uriBytes(String.valueOf(info.get("uri")));
					}
					image = image(bytes, what, data);
				} catch (IOException e) {
					data.warnings.add(what + ": " + e.getMessage());
				}
			}
			images.put(imageIndex, image);
			return image;
		}

		private byte[] uriBytes(String uri) throws IOException {
			if (uri.startsWith("data:")) {
				int comma = uri.indexOf(',');
				if (comma < 0 || !uri.substring(0, comma).endsWith(";base64"))
					throw new IOException("Only base64 data URIs are supported");
				return Base64.getDecoder().decode(uri.substring(comma + 1));
			}
			return read(resolve(base, uri, true));
		}

		private ByteBuffer buffer(int index) throws IOException {
			ByteBuffer cached = buffers.get(index);
			if (cached != null)
				return cached.duplicate().order(ByteOrder.LITTLE_ENDIAN);
			List<?> all = list(json.get("buffers"));
			if (index < 0 || index >= all.size())
				throw new IOException("Missing buffer " + index);
			Map<?, ?> info = map(all.get(index));
			ByteBuffer buffer;
			if (info.get("uri") == null) {
				if (glbBin == null)
					throw new IOException("Buffer " + index + " has no uri and there is no GLB binary chunk");
				buffer = glbBin;
			} else {
				buffer = ByteBuffer.wrap(uriBytes(String.valueOf(info.get("uri"))));
			}
			buffer = buffer.slice().order(ByteOrder.LITTLE_ENDIAN);
			buffers.put(index, buffer);
			return buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN);
		}

		/** The view's bytes, positioned at its start, limited to its length. */
		private ByteBuffer bufferView(int index) throws IOException {
			List<?> views = list(json.get("bufferViews"));
			if (index < 0 || index >= views.size())
				throw new IOException("Missing bufferView " + index);
			Map<?, ?> view = map(views.get(index));
			ByteBuffer buffer = buffer(integer(view.get("buffer"), 0));
			int offset = integer(view.get("byteOffset"), 0), length = integer(view.get("byteLength"), 0);
			if (offset < 0 || length < 0 || offset + length > buffer.capacity())
				throw new IOException("bufferView " + index + " runs past the end of its buffer");
			buffer.position(offset).limit(offset + length);
			return buffer.slice().order(ByteOrder.LITTLE_ENDIAN);
		}

		private float[] accessorFloats(int index) throws IOException {
			Map<?, ?> accessor = accessor(index);
			int count = integer(accessor.get("count"), 0), components = components(accessor);
			int type = integer(accessor.get("componentType"), 5126);
			boolean normalized = Boolean.TRUE.equals(accessor.get("normalized"));
			float[] out = new float[count * components];
			if (accessor.get("bufferView") == null)
				return out;
			Reader reader = reader(accessor, index);
			for (int i = 0; i < count; i++)
				for (int c = 0; c < components; c++) {
					int at = reader.at(i, c);
					float value = switch (type) {
					case 5126 -> reader.buffer.getFloat(at);
					case 5120 -> normalized ? Math.max(reader.buffer.get(at) / 127f, -1) : reader.buffer.get(at);
					case 5121 -> normalized ? (reader.buffer.get(at) & 0xFF) / 255f : reader.buffer.get(at) & 0xFF;
					case 5122 -> normalized ? Math.max(reader.buffer.getShort(at) / 32767f, -1)
							: reader.buffer.getShort(at);
					case 5123 -> normalized ? (reader.buffer.getShort(at) & 0xFFFF) / 65535f
							: reader.buffer.getShort(at) & 0xFFFF;
					case 5125 -> reader.buffer.getInt(at) & 0xFFFFFFFFL;
					default -> throw new IOException("Accessor " + index + " has unknown componentType " + type);
					};
					out[i * components + c] = value;
				}
			if (accessor.get("sparse") != null)
				data.warnings.add("Sparse accessor " + index + " was read without its sparse values");
			return out;
		}

		private int[] accessorInts(int index) throws IOException {
			Map<?, ?> accessor = accessor(index);
			int count = integer(accessor.get("count"), 0);
			int type = integer(accessor.get("componentType"), 5125);
			int[] out = new int[count];
			if (accessor.get("bufferView") == null)
				return out;
			Reader reader = reader(accessor, index);
			for (int i = 0; i < count; i++) {
				int at = reader.at(i, 0);
				out[i] = switch (type) {
				case 5121 -> reader.buffer.get(at) & 0xFF;
				case 5123 -> reader.buffer.getShort(at) & 0xFFFF;
				case 5125 -> reader.buffer.getInt(at);
				default -> throw new IOException("Index accessor " + index + " has componentType " + type);
				};
			}
			return out;
		}

		private record Reader(ByteBuffer buffer, int offset, int stride, int componentSize) {
			int at(int element, int component) {
				return offset + element * stride + component * componentSize;
			}
		}

		private Reader reader(Map<?, ?> accessor, int index) throws IOException {
			int viewIndex = integer(accessor.get("bufferView"), 0);
			ByteBuffer view = bufferView(viewIndex);
			Map<?, ?> viewInfo = map(list(json.get("bufferViews")).get(viewIndex));
			int componentSize = switch (integer(accessor.get("componentType"), 5126)) {
			case 5120, 5121 -> 1;
			case 5122, 5123 -> 2;
			default -> 4;
			};
			int components = components(accessor), count = integer(accessor.get("count"), 0);
			int stride = integer(viewInfo.get("byteStride"), components * componentSize);
			int offset = integer(accessor.get("byteOffset"), 0);
			if (count > 0 && offset + (count - 1L) * stride + (long) components * componentSize > view.capacity())
				throw new IOException("Accessor " + index + " runs past the end of its bufferView");
			return new Reader(view, offset, stride, componentSize);
		}

		private Map<?, ?> accessor(int index) throws IOException {
			List<?> accessors = list(json.get("accessors"));
			if (index < 0 || index >= accessors.size())
				throw new IOException("Missing accessor " + index);
			return map(accessors.get(index));
		}

		private static int components(Map<?, ?> accessor) {
			return switch (String.valueOf(accessor.get("type"))) {
			case "VEC2" -> 2;
			case "VEC3" -> 3;
			case "VEC4", "MAT2" -> 4;
			case "MAT3" -> 9;
			case "MAT4" -> 16;
			default -> 1;
			};
		}
	}

	/** Expands triangle strips (5) and fans (6) to a triangle list. */
	private static int[] triangles(int[] indices, int mode) {
		if (mode == 4 || indices.length < 3)
			return mode == 4 ? indices : new int[0];
		int[] out = new int[(indices.length - 2) * 3];
		for (int i = 0; i + 2 < indices.length; i++) {
			int a, b, c;
			if (mode == 6) {
				a = indices[0];
				b = indices[i + 1];
				c = indices[i + 2];
			} else if ((i & 1) == 0) {
				a = indices[i];
				b = indices[i + 1];
				c = indices[i + 2];
			} else {
				a = indices[i + 1];
				b = indices[i];
				c = indices[i + 2];
			}
			out[i * 3] = a;
			out[i * 3 + 1] = b;
			out[i * 3 + 2] = c;
		}
		return out;
	}

	private static int[] sequence(int count) {
		int[] out = new int[count];
		for (int i = 0; i < count; i++)
			out[i] = i;
		return out;
	}

	/** Area-weighted vertex normals for xyz positions and a triangle list. */
	static float[] smoothNormals(float[] positions, int[] indices) {
		float[] normals = new float[positions.length];
		for (int i = 0; i + 2 < indices.length; i += 3) {
			float[] n = faceNormal(positions, indices[i], indices[i + 1], indices[i + 2], false);
			for (int k = 0; k < 3; k++)
				for (int j = 0; j < 3; j++)
					normals[indices[i + k] * 3 + j] += n[j];
		}
		normalize(normals);
		return normals;
	}

	private static float[] faceNormal(float[] p, int a, int b, int c, boolean unit) {
		float ux = p[b * 3] - p[a * 3], uy = p[b * 3 + 1] - p[a * 3 + 1], uz = p[b * 3 + 2] - p[a * 3 + 2];
		float vx = p[c * 3] - p[a * 3], vy = p[c * 3 + 1] - p[a * 3 + 1], vz = p[c * 3 + 2] - p[a * 3 + 2];
		float[] n = { uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx };
		if (unit)
			normalize(n);
		return n;
	}

	private static void normalize(float[] xyz) {
		for (int i = 0; i + 2 < xyz.length; i += 3) {
			float length = (float) Math.sqrt(xyz[i] * xyz[i] + xyz[i + 1] * xyz[i + 1] + xyz[i + 2] * xyz[i + 2]);
			if (length > 1e-20f) {
				xyz[i] /= length;
				xyz[i + 1] /= length;
				xyz[i + 2] /= length;
			} else {
				xyz[i] = 0;
				xyz[i + 1] = 1;
				xyz[i + 2] = 0;
			}
		}
	}

	// ---------------------------------------------------------------- OBJ + MTL

	private record ObjKey(int v, int t, int n) {
	}

	private static final class ObjPart {
		final Builder builder = new Builder();
		final Map<ObjKey, Integer> vertices = new HashMap<>();
		/** Per output vertex: its position index, and whether the file gave it a normal. */
		final IntList positionOf = new IntList();
		final List<Boolean> hasNormal = new ArrayList<>();
	}

	static Data obj(byte[] bytes, URI base) throws IOException {
		Data data = new Data();
		FloatList positions = new FloatList(), colors = new FloatList(), uvs = new FloatList(),
				normals = new FloatList();
		Map<String, Material> materials = new LinkedHashMap<>();
		Map<String, ObjPart> parts = new LinkedHashMap<>();
		String current = "default";
		String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\r?\n");
		for (int lineNumber = 0; lineNumber < lines.length; lineNumber++) {
			String line = lines[lineNumber].trim();
			if (line.isEmpty() || line.startsWith("#"))
				continue;
			String[] t = line.split("\\s+");
			switch (t[0]) {
			case "v" -> {
				positions.add(f(t, 1), f(t, 2), f(t, 3));
				if (t.length >= 7) {
					colors.add(f(t, 4), f(t, 5), f(t, 6));
				} else {
					colors.add(1, 1, 1);
				}
			}
			case "vt" -> uvs.add(f(t, 1), t.length > 2 ? f(t, 2) : 0);
			case "vn" -> normals.add(f(t, 1), f(t, 2), f(t, 3));
			case "usemtl" -> current = line.substring(6).trim();
			case "mtllib" -> {
				for (String name : mtlNames(line.substring(6).trim())) {
					try {
						URI mtl = resolve(base, name, false);
						mtl(read(mtl), mtl, materials, data);
					} catch (IOException e) {
						data.warnings.add("Material library " + name + ": " + e.getMessage());
					}
				}
			}
			case "f" -> {
				if (t.length < 4)
					break;
				ObjPart part = parts.computeIfAbsent(current, k -> new ObjPart());
				int[] corners = new int[t.length - 1];
				for (int i = 1; i < t.length; i++)
					corners[i - 1] = objVertex(part, t[i], positions, colors, uvs, normals, lineNumber + 1);
				for (int i = 1; i + 1 < corners.length; i++)
					part.builder.index(corners[0]).index(corners[i]).index(corners[i + 1]);
			}
			default -> {
				// o, g, s, l, p and others carry nothing a renderer needs.
			}
			}
		}
		for (Map.Entry<String, ObjPart> entry : parts.entrySet()) {
			ObjPart part = entry.getValue();
			fillMissingNormals(part, positions);
			Material material = materials.get(entry.getKey());
			if (material == null) {
				material = new Material();
				material.name = entry.getKey();
				material.doubleSided = true;
				if (!entry.getKey().equals("default"))
					data.warnings.add("Material '" + entry.getKey() + "' is not defined in a .mtl file");
			}
			data.add(part.builder.build(entry.getKey(), material));
		}
		if (data.parts.isEmpty())
			throw new IOException("The OBJ file has no faces");
		return data;
	}

	/** Splits an mtllib line into file names; one name may contain spaces. */
	private static List<String> mtlNames(String rest) {
		List<String> tokens = Arrays.asList(rest.split("\\s+"));
		boolean separate = tokens.stream().allMatch(t -> t.toLowerCase(Locale.ROOT).endsWith(".mtl"));
		return separate ? tokens : List.of(rest);
	}

	private static int objVertex(ObjPart part, String token, FloatList positions, FloatList colors, FloatList uvs,
			FloatList normals, int line) throws IOException {
		String[] ids = token.split("/", -1);
		int v = objIndex(ids[0], positions.size() / 3, line);
		int t = ids.length > 1 && !ids[1].isEmpty() ? objIndex(ids[1], uvs.size() / 2, line) : -1;
		int n = ids.length > 2 && !ids[2].isEmpty() ? objIndex(ids[2], normals.size() / 3, line) : -1;
		ObjKey key = new ObjKey(v, t, n);
		Integer existing = part.vertices.get(key);
		if (existing != null)
			return existing;
		int index = part.builder.vertexCount();
		part.builder.vertex(positions.get(v * 3), positions.get(v * 3 + 1), positions.get(v * 3 + 2),
				n < 0 ? 0 : normals.get(n * 3), n < 0 ? 1 : normals.get(n * 3 + 1), n < 0 ? 0 : normals.get(n * 3 + 2),
				t < 0 ? 0 : uvs.get(t * 2), t < 0 ? 0 : uvs.get(t * 2 + 1), colors.get(v * 3), colors.get(v * 3 + 1),
				colors.get(v * 3 + 2), 1);
		part.vertices.put(key, index);
		part.positionOf.add(v);
		part.hasNormal.add(n >= 0);
		return index;
	}

	private static int objIndex(String id, int count, int line) throws IOException {
		int i;
		try {
			i = Integer.parseInt(id);
		} catch (NumberFormatException e) {
			throw new IOException("OBJ line " + line + ": bad index '" + id + "'");
		}
		int index = i < 0 ? count + i : i - 1;
		if (index < 0 || index >= count)
			throw new IOException("OBJ line " + line + ": index " + i + " is out of range");
		return index;
	}

	/** Smooths normals over vertices that share a position, for faces the file gave no normals. */
	private static void fillMissingNormals(ObjPart part, FloatList positions) {
		if (!part.hasNormal.contains(false))
			return;
		float[] sums = new float[positions.size()];
		float[] v = part.builder.vertices.toArray();
		int[] indices = part.builder.indices.toArray();
		for (int i = 0; i + 2 < indices.length; i += 3) {
			float[] p = new float[9];
			for (int k = 0; k < 3; k++)
				System.arraycopy(v, indices[i + k] * STRIDE, p, k * 3, 3);
			float[] n = faceNormal(p, 0, 1, 2, false);
			for (int k = 0; k < 3; k++) {
				int position = part.positionOf.get(indices[i + k]);
				for (int j = 0; j < 3; j++)
					sums[position * 3 + j] += n[j];
			}
		}
		normalize(sums);
		for (int i = 0; i < part.hasNormal.size(); i++)
			if (!part.hasNormal.get(i)) {
				int position = part.positionOf.get(i);
				for (int j = 0; j < 3; j++)
					part.builder.vertices.set(i * STRIDE + 3 + j, sums[position * 3 + j]);
			}
	}

	private static void mtl(byte[] bytes, URI base, Map<String, Material> materials, Data data) {
		Material m = null;
		for (String raw : new String(bytes, StandardCharsets.UTF_8).split("\r?\n")) {
			String line = raw.trim();
			if (line.isEmpty() || line.startsWith("#"))
				continue;
			String[] t = line.split("\\s+");
			String key = t[0];
			if (key.equals("newmtl")) {
				m = new Material();
				m.name = line.substring(6).trim();
				m.roughness = 0.5f;
				materials.put(m.name, m);
				continue;
			}
			if (m == null)
				continue;
			switch (key) {
			case "Kd" -> m.baseColor = new float[] { f(t, 1), f(t, 2), f(t, 3), m.baseColor[3] };
			case "d" -> m.baseColor[3] = f(t, 1);
			case "Tr" -> m.baseColor[3] = 1 - f(t, 1);
			case "Ke" -> m.emissive = new float[] { f(t, 1), f(t, 2), f(t, 3) };
			case "Pr" -> m.roughness = f(t, 1);
			case "Pm" -> m.metallic = f(t, 1);
			// Blender writes Ns = (1 - roughness)^2 * 1000.
			case "Ns" -> m.roughness = 1 - (float) Math.sqrt(Math.max(0, Math.min(1, f(t, 1) / 1000)));
			case "map_Kd" -> {
				String file = mapFile(t);
				try {
					m.baseColorImage = image(read(resolve(base, file, false)), "Texture " + file, data);
				} catch (IOException e) {
					data.warnings.add("Texture " + file + ": " + e.getMessage());
				}
			}
			default -> {
				// Other MTL statements have no equivalent here.
			}
			}
		}
		for (Material material : materials.values()) {
			if (material.baseColor[3] < 0.999f)
				material.alphaMode = "BLEND";
			material.doubleSided = true;
		}
	}

	/** The file of a map_ statement: whatever follows its -options (each takes 1 to 3 values). */
	private static String mapFile(String[] t) {
		int i = 1;
		while (i < t.length - 1 && t[i].startsWith("-")) {
			i++;
			while (i < t.length - 1 && t[i].matches("-?[0-9.]+|on|off"))
				i++;
		}
		return String.join(" ", Arrays.copyOfRange(t, i, t.length));
	}

	private static float f(String[] t, int i) {
		if (i >= t.length)
			return 0;
		try {
			return Float.parseFloat(t[i]);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	// ---------------------------------------------------------------- STL

	static Data stl(byte[] bytes) throws IOException {
		Data data = new Data();
		Builder builder = new Builder();
		boolean binary = bytes.length >= 84;
		if (binary) {
			ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
			long triangles = b.getInt(80) & 0xFFFFFFFFL;
			binary = 84 + triangles * 50 == bytes.length;
			if (binary)
				for (int i = 0; i < triangles; i++) {
					int at = 84 + i * 50;
					float[] p = new float[9];
					for (int k = 0; k < 9; k++)
						p[k] = b.getFloat(at + 12 + k * 4);
					stlTriangle(builder, p);
				}
		}
		if (!binary) {
			String text = new String(bytes, StandardCharsets.US_ASCII);
			if (!text.trim().startsWith("solid"))
				throw new IOException("Not an STL file");
			float[] p = new float[9];
			int corner = 0;
			for (String raw : text.split("\r?\n")) {
				String[] t = raw.trim().split("\\s+");
				if (t[0].equals("vertex") && corner < 3) {
					p[corner * 3] = f(t, 1);
					p[corner * 3 + 1] = f(t, 2);
					p[corner * 3 + 2] = f(t, 3);
					corner++;
				} else if (t[0].equals("endfacet")) {
					if (corner == 3)
						stlTriangle(builder, p.clone());
					corner = 0;
				}
			}
		}
		Material material = new Material();
		material.baseColor = new float[] { 0.62f, 0.64f, 0.68f, 1 };
		material.roughness = 0.45f;
		material.name = "stl";
		data.add(builder.build("stl", material));
		if (data.parts.isEmpty())
			throw new IOException("The STL file has no triangles");
		return data;
	}

	/** STL normals are unreliable, so each facet gets the normal of its winding. */
	private static void stlTriangle(Builder builder, float[] p) {
		float[] n = faceNormal(p, 0, 1, 2, true);
		int first = builder.vertexCount();
		for (int k = 0; k < 3; k++)
			builder.vertex(p[k * 3], p[k * 3 + 1], p[k * 3 + 2], n[0], n[1], n[2], 0, 0, 1, 1, 1, 1);
		builder.index(first).index(first + 1).index(first + 2);
	}

	// ---------------------------------------------------------------- helpers

	static final class Builder {
		final FloatList vertices = new FloatList();
		final IntList indices = new IntList();

		int vertexCount() {
			return vertices.size() / STRIDE;
		}

		void vertex(float... values) {
			vertices.add(values);
		}

		Builder index(int i) {
			indices.add(i);
			return this;
		}

		Part build(String name, Material material) {
			return new Part(name, vertices.toArray(), indices.toArray(), material);
		}
	}

	static final class FloatList {
		private float[] a = new float[256];
		private int n;

		void add(float... values) {
			if (n + values.length > a.length)
				a = Arrays.copyOf(a, Math.max(a.length * 2, n + values.length));
			System.arraycopy(values, 0, a, n, values.length);
			n += values.length;
		}

		float get(int i) {
			return a[i];
		}

		void set(int i, float value) {
			a[i] = value;
		}

		int size() {
			return n;
		}

		float[] toArray() {
			return Arrays.copyOf(a, n);
		}
	}

	static final class IntList {
		private int[] a = new int[256];
		private int n;

		void add(int value) {
			if (n == a.length)
				a = Arrays.copyOf(a, a.length * 2);
			a[n++] = value;
		}

		int get(int i) {
			return a[i];
		}

		int size() {
			return n;
		}

		int[] toArray() {
			return Arrays.copyOf(a, n);
		}
	}

	private static Map<?, ?> map(Object value) {
		return value instanceof Map ? (Map<?, ?>) value : null;
	}

	private static List<?> list(Object value) {
		return value instanceof List ? (List<?>) value : List.of();
	}

	private static int integer(Object value, int fallback) {
		return value instanceof Number ? ((Number) value).intValue() : fallback;
	}

	private static float number(Object value, float fallback) {
		return value instanceof Number ? ((Number) value).floatValue() : fallback;
	}

	private static float[] floats(Object value, float... fallback) {
		List<?> values = list(value);
		if (values.size() != fallback.length)
			return fallback.clone();
		float[] out = new float[values.size()];
		for (int i = 0; i < out.length; i++)
			out[i] = number(values.get(i), fallback[i]);
		return out;
	}
}
