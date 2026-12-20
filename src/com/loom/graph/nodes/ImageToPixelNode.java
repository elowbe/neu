package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.NeuDistribution;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Pixel-art conversion powered by Tezumie's Image-to-Pixel (MIT). On first run it installs
 * everything it needs under the active distribution's data directory: a private Node.js
 * runtime (if no Node 18+ is found) and the {@code image-to-pixel} npm package.
 */
public class ImageToPixelNode extends Node {
	{
		nodeDescription = "Converts an image to pixel art with Image-to-Pixel (resize, palette, dithering, outline). Installs Node.js and the image-to-pixel npm package on first run.";
	}

	private static final String NODE_VERSION = "22.11.0";
	private static final String PACKAGE_SPEC = "image-to-pixel@3";
	private static final int MIN_NODE_MAJOR = 18;

	private static final String RUNNER = """
			import { readFileSync, writeFileSync } from 'node:fs';
			import { createPixelator } from 'image-to-pixel';
			const [inPath, outPath, settingsJson, w, h] = process.argv.slice(2);
			const buf = readFileSync(inPath);
			const source = { width: +w, height: +h, data: new Uint8ClampedArray(buf.buffer, buf.byteOffset, buf.length) };
			const px = await createPixelator({ backend: 'cpu' });
			const result = await px.process(source, JSON.parse(settingsJson));
			writeFileSync(outPath, Buffer.from(result.data.buffer, result.data.byteOffset, result.data.length));
			console.log(JSON.stringify({ width: result.width, height: result.height }));
			px.destroy();
			""";

	private static final Object INSTALL_LOCK = new Object();

	public ImageToPixelNode(Graph graph) {
		super(graph);
		category = "Image";
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, false, 128));
		addAttribute(new Attribute(this, String.class, "paletteId", IOState.INPUT, false, "pico-8"));
		addAttribute(new Attribute(this, String.class, "customColors", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "extractColors", IOState.INPUT, false, 0));
		addAttribute(new Attribute(this, String.class, "ditherMethod", IOState.INPUT, false, "none"));
		addAttribute(new Attribute(this, Double.class, "ditherStrength", IOState.INPUT, false, 0.8));
		addAttribute(new Attribute(this, String.class, "settingsJson", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "outputScale", IOState.INPUT, false, 1));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
		async = true;
	}

	@Override
	public void execute() {
		setAttribute("error", null);
		BufferedImage input = getAttributeValueAs("inputImage", BufferedImage.class);
		if (input == null) {
			fail("Input image is required");
			return;
		}
		Path workDir = null;
		try {
			Path toolDir = ensureInstalled();
			String node = findNode(toolDir);

			JSONObject settings = buildSettings();
			int w = input.getWidth();
			int h = input.getHeight();
			workDir = Files.createTempDirectory("image-to-pixel");
			Path in = workDir.resolve("in.rgba");
			Path out = workDir.resolve("out.rgba");
			Files.write(in, toRgba(input, w, h));

			String stdout = run(toolDir, List.of(node, "run.mjs", in.toString(), out.toString(), settings.toString(),
					String.valueOf(w), String.valueOf(h)), 10, TimeUnit.MINUTES);
			JSONObject info = new JSONObject(lastLine(stdout));
			BufferedImage result = fromRgba(Files.readAllBytes(out), info.getInt("width"), info.getInt("height"));

			int scale = Math.max(1, orDefault(getAttributeValueAs("outputScale", Integer.class), 1));
			setAttribute("outputImage", scale > 1 ? upscale(result, scale) : result);
		} catch (Exception e) {
			fail(e.getMessage() == null ? e.toString() : e.getMessage());
		} finally {
			deleteQuietly(workDir);
		}
	}

	private JSONObject buildSettings() {
		String override = getAttributeValueAs("settingsJson", String.class);
		if (override != null && !override.isBlank()) {
			return new JSONObject(override);
		}
		JSONObject settings = new JSONObject();
		settings.put("size", new JSONObject().put("width", Math.max(1, orDefault(getAttributeValueAs("width", Integer.class), 128))));

		JSONObject palette = new JSONObject();
		String custom = getAttributeValueAs("customColors", String.class);
		int extract = orDefault(getAttributeValueAs("extractColors", Integer.class), 0);
		String paletteId = getAttributeValueAs("paletteId", String.class);
		if (custom != null && !custom.isBlank()) {
			JSONArray colors = new JSONArray();
			for (String c : custom.split("[,\\s]+")) {
				if (!c.isBlank()) {
					colors.put(c.startsWith("#") ? c : "#" + c);
				}
			}
			palette.put("source", "custom").put("colors", colors);
		} else if (extract > 0) {
			palette.put("source", "extract").put("count", extract);
		} else if (paletteId == null || paletteId.isBlank() || paletteId.equalsIgnoreCase("none")) {
			palette.put("source", "none");
		} else {
			palette.put("source", "builtin").put("id", paletteId.trim());
		}
		settings.put("palette", palette);

		String method = getAttributeValueAs("ditherMethod", String.class);
		Double strength = getAttributeValueAs("ditherStrength", Double.class);
		settings.put("dither", new JSONObject().put("method", method == null || method.isBlank() ? "none" : method.trim())
				.put("strength", strength == null ? 0.8 : strength));
		return settings;
	}

	// ---- installation -------------------------------------------------------------------------

	static Path toolRoot() {
		return NeuDistribution.dataDirectory("image-to-pixel");
	}

	private Path ensureInstalled() throws Exception {
		synchronized (INSTALL_LOCK) {
			Path root = toolRoot();
			Files.createDirectories(root);
			String node = findNode(root);
			if (node == null) {
				installNode(root);
				node = findNode(root);
				if (node == null) {
					throw new IOException("Node.js installation failed");
				}
			}
			Path npmPackage = root.resolve("node_modules").resolve("image-to-pixel").resolve("package.json");
			if (!Files.isRegularFile(npmPackage)) {
				Files.writeString(root.resolve("package.json"), "{\"name\":\"neu-image-to-pixel\",\"private\":true,\"type\":\"module\"}");
				List<String> cmd = new ArrayList<>(npmCommand(root, node));
				cmd.addAll(List.of("install", "--no-audit", "--no-fund", PACKAGE_SPEC));
				run(root, cmd, 10, TimeUnit.MINUTES);
			}
			Files.writeString(root.resolve("run.mjs"), RUNNER);
			return root;
		}
	}

	private static Path privateNodeHome(Path root) {
		return root.resolve("node");
	}

	private static Path privateNodeBinary(Path root) {
		return isWindows() ? privateNodeHome(root).resolve("node.exe") : privateNodeHome(root).resolve("bin").resolve("node");
	}

	/** Returns a usable Node 18+ executable, preferring the private install, or null. */
	private static String findNode(Path root) {
		List<String> candidates = new ArrayList<>();
		Path priv = privateNodeBinary(root);
		if (Files.isRegularFile(priv)) {
			candidates.add(priv.toString());
		}
		candidates.add("node");
		if (!isWindows()) {
			candidates.add("/opt/homebrew/bin/node");
			candidates.add("/usr/local/bin/node");
			Path nvm = Path.of(System.getProperty("user.home", "."), ".nvm", "versions", "node");
			File[] versions = nvm.toFile().listFiles(File::isDirectory);
			if (versions != null) {
				for (File v : versions) {
					candidates.add(v.toPath().resolve("bin").resolve("node").toString());
				}
			}
		}
		for (String c : candidates) {
			try {
				Process p = new ProcessBuilder(c, "--version").redirectErrorStream(true).start();
				if (!p.waitFor(10, TimeUnit.SECONDS)) {
					p.destroyForcibly();
					continue;
				}
				String v = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
				if (p.exitValue() == 0 && v.startsWith("v")
						&& Integer.parseInt(v.substring(1).split("\\.")[0]) >= MIN_NODE_MAJOR) {
					return c;
				}
			} catch (Exception ignored) {
			}
		}
		return null;
	}

	/** npm ships next to node; invoke its JS entry through node so no shell/PATH setup is needed. */
	private static List<String> npmCommand(Path root, String node) throws IOException {
		Path nodeBin = Path.of(node);
		if (nodeBin.getParent() != null) {
			Path base = nodeBin.getParent();
			Path[] cliCandidates = {
					base.resolve("node_modules/npm/bin/npm-cli.js"),
					base.resolve("../lib/node_modules/npm/bin/npm-cli.js").normalize() };
			for (Path cli : cliCandidates) {
				if (Files.isRegularFile(cli)) {
					return List.of(node, cli.toString());
				}
			}
		}
		return List.of(isWindows() ? "npm.cmd" : "npm");
	}

	private static void installNode(Path root) throws Exception {
		String os = System.getProperty("os.name", "").toLowerCase();
		String arch = System.getProperty("os.arch", "").toLowerCase();
		String cpu = arch.contains("aarch64") || arch.contains("arm64") ? "arm64" : "x64";
		String platform;
		String ext;
		if (os.contains("win")) {
			platform = "win";
			ext = "zip";
		} else if (os.contains("mac")) {
			platform = "darwin";
			ext = "tar.gz";
		} else {
			platform = "linux";
			ext = "tar.gz";
		}
		String base = "node-v" + NODE_VERSION + "-" + platform + "-" + cpu;
		String url = "https://nodejs.org/dist/v" + NODE_VERSION + "/" + base + "." + ext;

		Path archive = root.resolve("node-download." + ext);
		try (InputStream in = URI.create(url).toURL().openStream()) {
			Files.copy(in, archive, StandardCopyOption.REPLACE_EXISTING);
		}
		Path staging = root.resolve("node-staging");
		deleteQuietly(staging);
		Files.createDirectories(staging);
		if (ext.equals("zip")) {
			unzip(archive, staging);
		} else {
			run(root, List.of("tar", "-xzf", archive.toString(), "-C", staging.toString()), 5, TimeUnit.MINUTES);
		}
		deleteQuietly(privateNodeHome(root));
		Files.move(staging.resolve(base), privateNodeHome(root), StandardCopyOption.REPLACE_EXISTING);
		Files.deleteIfExists(archive);
		deleteQuietly(staging);
		File bin = privateNodeBinary(root).toFile();
		if (!bin.canExecute()) {
			bin.setExecutable(true);
		}
	}

	private static void unzip(Path zip, Path dest) throws IOException {
		Path destRoot = dest.toAbsolutePath().normalize();
		try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zip))) {
			ZipEntry entry;
			while ((entry = zin.getNextEntry()) != null) {
				Path target = destRoot.resolve(entry.getName()).normalize();
				if (!target.startsWith(destRoot)) {
					throw new IOException("Blocked unsafe zip entry: " + entry.getName());
				}
				if (entry.isDirectory()) {
					Files.createDirectories(target);
				} else {
					Files.createDirectories(target.getParent());
					Files.copy(zin, target, StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
	}

	// ---- helpers ------------------------------------------------------------------------------

	private static String run(Path dir, List<String> cmd, long timeout, TimeUnit unit) throws Exception {
		ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true);
		// A private Node install must be first on PATH so npm's child scripts find it.
		Path privBin = privateNodeBinary(dir).getParent();
		pb.environment().merge("PATH", privBin.toString(), (old, add) -> add + File.pathSeparator + old);
		Process p = pb.start();
		Path log = Files.createTempFile("image-to-pixel", ".log");
		try {
			Thread pump = new Thread(() -> {
				try (InputStream in = p.getInputStream()) {
					Files.copy(in, log, StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ignored) {
				}
			});
			pump.start();
			if (!p.waitFor(timeout, unit)) {
				p.destroyForcibly();
				throw new IOException("Timed out running: " + String.join(" ", cmd));
			}
			pump.join(5000);
			String output = Files.readString(log, StandardCharsets.UTF_8);
			if (p.exitValue() != 0) {
				throw new IOException("Command failed (" + p.exitValue() + "): " + output.trim());
			}
			return output;
		} finally {
			Files.deleteIfExists(log);
		}
	}

	private static String lastLine(String text) {
		String[] lines = text.trim().split("\\R");
		return lines[lines.length - 1];
	}

	private static byte[] toRgba(BufferedImage img, int w, int h) {
		int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
		ByteBuffer buf = ByteBuffer.allocate(w * h * 4);
		for (int p : argb) {
			buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
		}
		return buf.array();
	}

	private static BufferedImage fromRgba(byte[] data, int w, int h) throws IOException {
		if (data.length < w * h * 4) {
			throw new IOException("Unexpected output size from Image-to-Pixel");
		}
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		int[] argb = new int[w * h];
		for (int i = 0; i < argb.length; i++) {
			int o = i * 4;
			argb[i] = (data[o + 3] & 0xFF) << 24 | (data[o] & 0xFF) << 16 | (data[o + 1] & 0xFF) << 8 | (data[o + 2] & 0xFF);
		}
		img.setRGB(0, 0, w, h, argb, 0, w);
		return img;
	}

	/** Nearest-neighbour integer upscale to keep pixels crisp. */
	private static BufferedImage upscale(BufferedImage src, int k) {
		BufferedImage dst = new BufferedImage(src.getWidth() * k, src.getHeight() * k, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < dst.getHeight(); y++) {
			for (int x = 0; x < dst.getWidth(); x++) {
				dst.setRGB(x, y, src.getRGB(x / k, y / k));
			}
		}
		return dst;
	}

	private static int orDefault(Integer value, int fallback) {
		return value == null ? fallback : value;
	}

	private static void deleteQuietly(Path path) {
		if (path == null || !Files.exists(path)) {
			return;
		}
		try (var walk = Files.walk(path)) {
			walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
		} catch (IOException ignored) {
		}
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}

	private void fail(String message) {
		setAttribute("outputImage", null);
		setAttribute("error", message);
	}
}
