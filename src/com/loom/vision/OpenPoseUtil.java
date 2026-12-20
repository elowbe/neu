package com.loom.vision;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

import org.bytedeco.javacpp.FloatPointer;
import org.bytedeco.opencv.global.opencv_core;
import org.bytedeco.opencv.global.opencv_dnn;
import org.bytedeco.opencv.global.opencv_imgproc;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_dnn.Net;
import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.localmodels.HeldModel;
import com.loom.localmodels.LocalModelManager;
import com.loom.localmodels.ModelFolders;
import com.loom.vision.PoseDecoder.Peak;

/**
 * Multi-person body pose detection with OpenPose's COCO model, run through OpenCV, and
 * rendering in the style ControlNet's OpenPose models were trained on.
 */
public class OpenPoseUtil {

	/** A body part; x and y are -1 when it wasn't found. */
	public static class Keypoint {
		public final int index;
		public final float x;
		public final float y;
		public final float confidence;

		public Keypoint(int index, float x, float y, float confidence) {
			this.index = index;
			this.x = x;
			this.y = y;
			this.confidence = confidence;
		}

		public boolean found() {
			return x >= 0 && y >= 0;
		}
	}

	public static class PoseResult {
		/** The most prominent person's 18 parts, all missing if nobody was found. */
		public final List<Keypoint> keypoints;
		/** Everyone found, most prominent first. */
		public final List<List<Keypoint>> people;
		public final BufferedImage poseImage;

		public PoseResult(List<List<Keypoint>> people, BufferedImage poseImage) {
			this.people = people;
			this.keypoints = people.isEmpty() ? missingPerson() : people.get(0);
			this.poseImage = poseImage;
		}
	}

	private static final String DEFAULT_MODEL = "COCO";
	private static final int PARTS = PoseDecoder.PARTS;

	/** Part colors, which are also the limb colors in limb order. */
	private static final Color[] COLORS = { new Color(255, 0, 0), new Color(255, 85, 0), new Color(255, 170, 0),
			new Color(255, 255, 0), new Color(170, 255, 0), new Color(85, 255, 0), new Color(0, 255, 0),
			new Color(0, 255, 85), new Color(0, 255, 170), new Color(0, 255, 255), new Color(0, 170, 255),
			new Color(0, 85, 255), new Color(0, 0, 255), new Color(85, 0, 255), new Color(170, 0, 255),
			new Color(255, 0, 255), new Color(255, 0, 170), new Color(255, 0, 85) };
	/** ControlNet draws limbs dimmed to 60% beneath full-strength joints. */
	private static final float LIMB_DIM = 0.6f;
	/** Stick half-width and joint radius at ControlNet's 512-pixel detection size. */
	private static final double STICK = 4;
	private static final double DRAW_SIZE = 512;

	/** Network input height at scale 1, and the factor by which its maps are smaller. */
	private static final int BOX_SIZE = 368;
	private static final int STRIDE = 8;
	private static final int PAD_VALUE = 128;
	/** Larger images are decoded at this size; the maps hold no finer detail. */
	private static final int MAX_WORK_SIDE = 1024;
	/** Keeps a very wide image from becoming an enormous network input. */
	private static final double MAX_ASPECT = 4;
	private static final double[] FAST_SCALES = { 0.5, 1.0 };
	private static final double[] ACCURATE_SCALES = { 0.5, 1.0, 1.5, 2.0 };

	/** A file the model needs, with mirrors tried in order. */
	record ModelFile(String name, long size, String sha256, String... urls) {
	}

	private static final ModelFile PROTOTXT = new ModelFile("pose_deploy_linevec.prototxt", 46_372,
			"17051b87f709aa094e09c5da7b78e9016a1f37b2b452ed1f190fe74cce70b1ad",
			"https://raw.githubusercontent.com/CMU-Perceptual-Computing-Lab/openpose/master/models/pose/coco/pose_deploy_linevec.prototxt",
			"https://huggingface.co/gaijingeek/openpose-models/resolve/main/pose/coco/pose_deploy_linevec.prototxt",
			"https://huggingface.co/fszontagh/openpose-pose-estimation/resolve/main/pose/coco/pose_deploy_linevec.prototxt");
	private static final ModelFile CAFFEMODEL = new ModelFile("pose_iter_440000.caffemodel", 209_274_056,
			"b4cf475576abd7b15d5316f1ee65eb492b5c9f5865e70a2e7882ed31fb682549",
			"https://huggingface.co/gaijingeek/openpose-models/resolve/main/pose/coco/pose_iter_440000.caffemodel",
			"https://huggingface.co/fszontagh/openpose-pose-estimation/resolve/main/pose/coco/pose_iter_440000.caffemodel",
			"https://huggingface.co/dylanholmes/openpose-caffemodels/resolve/main/coco.caffemodel");
	private static final List<ModelFile> MODEL_FILES = List.of(PROTOTXT, CAFFEMODEL);

	private static volatile Net cachedNet;

	private static final String MODEL_ID = "openpose/coco";

	/** The cached network as the Settings page and memory manager see it. It runs inside Neu, so it has no process. */
	private static final HeldModel HELD = new HeldModel() {
		@Override public String repo() { return MODEL_ID; }
		@Override public boolean loaded() { return cachedNet != null; }
		@Override public boolean busy() { return LocalModelManager.get().inUse(MODEL_ID); }
		@Override public ProcessHandle process() { return null; }
		@Override public boolean unload() {
			if (busy()) return false;
			release();
			return true;
		}
		// Staying loaded is this class's own optimization, not something anyone asked for.
		@Override public boolean unloadsWhenIdle() { return true; }
	};

	/**
	 * Makes sure the weights are in the model storage folder: moved there from where
	 * older versions kept them, or downloaded and checked.
	 *
	 * @return the folder holding them
	 */
	public static synchronized Path ensureModelsPresent() throws IOException {
		Path dir = ModelFolders.openPoseDirectory();
		ensureModels(dir, ModelFolders.legacyOpenPoseDirectory(), MODEL_FILES);
		return dir;
	}

	static void ensureModels(Path dir, Path legacy, List<ModelFile> files) throws IOException {
		Files.createDirectories(dir);
		for (ModelFile file : files) {
			Path target = dir.resolve(file.name());
			if (isComplete(target, file)) {
				continue;
			}
			Path old = legacy.resolve(file.name());
			if (!old.equals(target) && isComplete(old, file)) {
				moveInto(old, target);
			} else {
				download(file, target);
			}
		}
		removeIfEmpty(legacy);
	}

	public static PoseResult detectPose(BufferedImage inputImage) throws IOException {
		return detectPose(inputImage, false);
	}

	/**
	 * @param accurate also look at the image enlarged, which finds small or distant people
	 *                 and refines joints, at several times the cost
	 */
	public static PoseResult detectPose(BufferedImage inputImage, boolean accurate) throws IOException {
		if (inputImage == null || inputImage.getWidth() < 1 || inputImage.getHeight() < 1) {
			throw new IOException("The image is empty");
		}
		ensureModelsPresent();
		try (LocalModelManager.Lease lease = LocalModelManager.get().acquireWorker(MODEL_ID, () -> null, () -> false)) {
			Net net = loadNet();
			LocalModelManager.get().register(HELD);
			List<List<Keypoint>> people;
			synchronized (net) {
				people = detect(net, inputImage, accurate ? ACCURATE_SCALES : FAST_SCALES);
			}
			return new PoseResult(people, drawPeople(inputImage.getWidth(), inputImage.getHeight(), people));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Stopped", e);
		}
	}

	private static synchronized void release() {
		LocalModelManager.get().unregister(HELD);
		Net net = cachedNet;
		cachedNet = null;
		if (net != null) net.close();
	}

	// ---- Detection ----

	private static List<List<Keypoint>> detect(Net net, BufferedImage image, double[] scales) {
		int width = image.getWidth();
		int height = image.getHeight();
		double work = Math.min(1.0, MAX_WORK_SIDE / (double) Math.max(width, height));
		Mat original = toBgr(image);
		Mat base = original;
		if (work < 1) {
			base = new Mat();
			opencv_imgproc.resize(original, base, new Size(Math.max(1, (int) Math.round(width * work)),
					Math.max(1, (int) Math.round(height * work))), 0, 0, opencv_imgproc.INTER_AREA);
		}
		int workWidth = base.cols();
		int workHeight = base.rows();
		float[][] maps = averageMaps(net, base, scales);
		List<Peak[]> bodies = PoseDecoder.decode(maps, workWidth, workHeight);

		double sx = width / (double) workWidth;
		double sy = height / (double) workHeight;
		List<List<Keypoint>> people = new ArrayList<>();
		for (Peak[] body : bodies) {
			List<Keypoint> person = new ArrayList<>();
			for (int part = 0; part < PARTS; part++) {
				Peak peak = body[part];
				// Peaks are pixel centers, so scale about centers rather than corners.
				person.add(peak == null ? missing(part)
						: new Keypoint(part, (float) ((peak.x() + 0.5) * sx - 0.5), (float) ((peak.y() + 0.5) * sy - 0.5),
								peak.score()));
			}
			people.add(person);
		}
		people.sort(Comparator.comparingDouble(OpenPoseUtil::prominence).reversed());
		return people;
	}

	/**
	 * Runs the network at each scale and averages its heatmaps and affinity fields,
	 * resized back to the image, so peaks and limbs are found at full resolution.
	 */
	private static float[][] averageMaps(Net net, Mat image, double[] scales) {
		int width = image.cols();
		int height = image.rows();
		float[][] maps = new float[PoseDecoder.CHANNELS][width * height];
		float[] channel = new float[width * height];
		Size workSize = new Size(width, height);
		for (double scale : scales) {
			double factor = Math.min(scale * BOX_SIZE / height, scale * BOX_SIZE * MAX_ASPECT / width);
			Mat scaled = new Mat();
			opencv_imgproc.resize(image, scaled, new Size(Math.max(1, (int) Math.round(width * factor)),
					Math.max(1, (int) Math.round(height * factor))), 0, 0, opencv_imgproc.INTER_CUBIC);
			int scaledWidth = scaled.cols();
			int scaledHeight = scaled.rows();
			Mat padded = new Mat();
			Scalar pad = new Scalar(PAD_VALUE, PAD_VALUE, PAD_VALUE, 0);
			opencv_core.copyMakeBorder(scaled, padded, 0, (STRIDE - scaledHeight % STRIDE) % STRIDE, 0,
					(STRIDE - scaledWidth % STRIDE) % STRIDE, opencv_core.BORDER_CONSTANT, pad);
			// The model expects BGR in [-0.5, 0.5): (pixel - 128) / 256.
			Mat blob = opencv_dnn.blobFromImage(padded, 1.0 / 256, new Size(padded.cols(), padded.rows()), pad, false,
					false, opencv_core.CV_32F);
			net.setInput(blob);
			Mat output = net.forward();
			int outHeight = (int) output.size(2);
			int outWidth = (int) output.size(3);
			Size upSize = new Size(outWidth * STRIDE, outHeight * STRIDE);
			Rect valid = new Rect(0, 0, scaledWidth, scaledHeight);
			for (int c = 0; c < PoseDecoder.CHANNELS; c++) {
				Mat map = new Mat(outHeight, outWidth, opencv_core.CV_32F, output.ptr(0, c));
				Mat up = new Mat();
				opencv_imgproc.resize(map, up, upSize, 0, 0, opencv_imgproc.INTER_CUBIC);
				Mat full = new Mat();
				opencv_imgproc.resize(up.apply(valid), full, workSize, 0, 0, opencv_imgproc.INTER_CUBIC);
				new FloatPointer(full.data()).get(channel);
				float[] sum = maps[c];
				for (int i = 0; i < channel.length; i++) {
					sum[i] += channel[i] / scales.length;
				}
			}
		}
		return maps;
	}

	/** The person's height or width in pixels, whichever is larger. */
	private static double prominence(List<Keypoint> person) {
		double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -1, maxY = -1;
		for (Keypoint kp : person) {
			if (kp.found()) {
				minX = Math.min(minX, kp.x);
				minY = Math.min(minY, kp.y);
				maxX = Math.max(maxX, kp.x);
				maxY = Math.max(maxY, kp.y);
			}
		}
		return maxX < 0 ? 0 : Math.max(maxX - minX, maxY - minY);
	}

	/** Copies any image into a BGR Mat, transparency flattened onto white. */
	private static Mat toBgr(BufferedImage image) {
		BufferedImage bgr = image;
		if (image.getType() != BufferedImage.TYPE_3BYTE_BGR) {
			bgr = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
			Graphics2D g = bgr.createGraphics();
			g.setColor(Color.WHITE);
			g.fillRect(0, 0, image.getWidth(), image.getHeight());
			g.drawImage(image, 0, 0, null);
			g.dispose();
		}
		byte[] pixels = ((DataBufferByte) bgr.getRaster().getDataBuffer()).getData();
		Mat mat = new Mat(image.getHeight(), image.getWidth(), opencv_core.CV_8UC3);
		mat.data().put(pixels);
		return mat;
	}

	// ---- Drawing ----

	/** Draws one person's skeleton; parts with negative coordinates are skipped. */
	public static BufferedImage drawSkeletonOnBlack(int width, int height, List<Keypoint> keypoints) {
		return drawPeople(width, height, List.of(keypoints));
	}

	/**
	 * Draws skeletons as ControlNet's annotator does: limbs as dimmed ellipses, then joints
	 * on top, sized as at its 512-pixel detection resolution so the strokes keep their
	 * proportion at any size.
	 */
	public static BufferedImage drawPeople(int width, int height, List<List<Keypoint>> people) {
		BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(Color.BLACK);
		g.fillRect(0, 0, width, height);
		double size = STICK * Math.max(1, Math.min(width, height) / DRAW_SIZE);

		for (int limb = 0; limb < PoseDecoder.DRAWN_LIMBS; limb++) {
			Color color = COLORS[limb];
			g.setColor(new Color(Math.round(color.getRed() * LIMB_DIM), Math.round(color.getGreen() * LIMB_DIM),
					Math.round(color.getBlue() * LIMB_DIM)));
			for (List<Keypoint> person : people) {
				Keypoint a = find(person, PoseDecoder.LIMBS[limb][0]);
				Keypoint b = find(person, PoseDecoder.LIMBS[limb][1]);
				if (a == null || b == null) {
					continue;
				}
				double length = Math.hypot(b.x - a.x, b.y - a.y);
				AffineTransform transform = new AffineTransform();
				transform.translate((a.x + b.x) / 2.0, (a.y + b.y) / 2.0);
				transform.rotate(Math.atan2(b.y - a.y, b.x - a.x));
				g.fill(transform.createTransformedShape(new Ellipse2D.Double(-length / 2, -size, length, 2 * size)));
			}
		}

		for (List<Keypoint> person : people) {
			for (Keypoint kp : person) {
				if (kp.found() && kp.index >= 0 && kp.index < PARTS) {
					g.setColor(COLORS[kp.index]);
					g.fill(new Ellipse2D.Double(kp.x - size, kp.y - size, 2 * size, 2 * size));
				}
			}
		}
		g.dispose();
		return out;
	}

	private static Keypoint find(List<Keypoint> person, int index) {
		for (Keypoint kp : person) {
			if (kp.index == index) return kp.found() ? kp : null;
		}
		return null;
	}

	// ---- JSON ----

	public static JSONObject toJson(List<Keypoint> keypoints, int width, int height) {
		return toJson(List.of(keypoints), width, height, keypoints);
	}

	/**
	 * Both formats: {@code keypoints} lists the most prominent person's parts, and
	 * {@code people} holds everyone in OpenPose's own format, as ControlNet pose editors
	 * read it, with missing parts as zeros.
	 */
	public static JSONObject toJson(PoseResult result, int width, int height) {
		return toJson(result.people, width, height, result.keypoints);
	}

	private static JSONObject toJson(List<List<Keypoint>> people, int width, int height, List<Keypoint> primary) {
		JSONObject obj = new JSONObject();
		obj.put("model", DEFAULT_MODEL);
		obj.put("width", width);
		obj.put("height", height);
		obj.put("canvas_width", width);
		obj.put("canvas_height", height);
		JSONArray pts = new JSONArray();
		for (Keypoint kp : primary) {
			JSONObject p = new JSONObject();
			p.put("index", kp.index);
			p.put("x", kp.x);
			p.put("y", kp.y);
			p.put("confidence", kp.confidence);
			pts.put(p);
		}
		obj.put("keypoints", pts);
		JSONArray list = new JSONArray();
		for (List<Keypoint> person : people) {
			float[] flat = new float[PARTS * 3];
			for (Keypoint kp : person) {
				if (kp.found() && kp.index >= 0 && kp.index < PARTS) {
					flat[kp.index * 3] = kp.x;
					flat[kp.index * 3 + 1] = kp.y;
					flat[kp.index * 3 + 2] = kp.confidence;
				}
			}
			JSONArray values = new JSONArray();
			for (float v : flat) {
				values.put(v);
			}
			list.put(new JSONObject().put("pose_keypoints_2d", values));
		}
		obj.put("people", list);
		return obj;
	}

	/** The most prominent person: {@code keypoints}, or else the first of {@code people}. */
	public static List<Keypoint> fromJson(JSONObject json) {
		JSONArray arr = json.optJSONArray("keypoints");
		if (arr != null) {
			List<Keypoint> list = new ArrayList<>();
			for (int i = 0; i < arr.length(); i++) {
				JSONObject p = arr.getJSONObject(i);
				int index = p.optInt("index", i);
				float x = (float) p.optDouble("x", -1);
				float y = (float) p.optDouble("y", -1);
				float c = (float) p.optDouble("confidence", 0.0);
				list.add(new Keypoint(index, x, y, c));
			}
			return list;
		}
		List<List<Keypoint>> people = peopleFromJson(json);
		return people.isEmpty() ? new ArrayList<>() : people.get(0);
	}

	/** Everyone in {@code people}, or the single person in {@code keypoints}. */
	public static List<List<Keypoint>> peopleFromJson(JSONObject json) {
		JSONArray arr = json.optJSONArray("people");
		if (arr == null) {
			return json.has("keypoints") ? List.of(fromJson(json)) : List.of();
		}
		List<List<Keypoint>> people = new ArrayList<>();
		for (int i = 0; i < arr.length(); i++) {
			JSONObject entry = arr.optJSONObject(i);
			JSONArray flat = entry == null ? null : entry.optJSONArray("pose_keypoints_2d");
			if (flat == null) {
				continue;
			}
			List<Keypoint> person = new ArrayList<>();
			for (int part = 0; part * 3 + 2 < flat.length() && part < PARTS; part++) {
				float x = (float) flat.optDouble(part * 3, 0);
				float y = (float) flat.optDouble(part * 3 + 1, 0);
				float c = (float) flat.optDouble(part * 3 + 2, 0);
				// OpenPose marks a missing part with all zeros.
				person.add(x == 0 && y == 0 && c == 0 ? missing(part) : new Keypoint(part, x, y, c));
			}
			people.add(person);
		}
		return people;
	}

	public static BufferedImage renderFromJson(JSONObject json) {
		int width = json.optInt("width", json.optInt("canvas_width", 512));
		int height = json.optInt("height", json.optInt("canvas_height", 512));
		return drawPeople(width, height, peopleFromJson(json));
	}

	private static Keypoint missing(int part) {
		return new Keypoint(part, -1f, -1f, 0f);
	}

	private static List<Keypoint> missingPerson() {
		List<Keypoint> person = new ArrayList<>();
		for (int part = 0; part < PARTS; part++) {
			person.add(missing(part));
		}
		return person;
	}

	// ---- Model files ----

	private static synchronized Net loadNet() throws IOException {
		if (cachedNet != null) return cachedNet;
		Path dir = ensureModelsPresent();
		try {
			cachedNet = opencv_dnn.readNetFromCaffe(dir.resolve(PROTOTXT.name()).toString(),
					dir.resolve(CAFFEMODEL.name()).toString());
			return cachedNet;
		} catch (RuntimeException e) {
			throw new IOException("Failed to load the OpenPose model: " + e.getMessage(), e);
		}
	}

	/** Checked by size only; the full hash is checked once, when the file arrives. */
	private static boolean isComplete(Path path, ModelFile file) {
		try {
			return Files.isRegularFile(path) && Files.size(path) == file.size();
		} catch (IOException e) {
			return false;
		}
	}

	/** Copies first, so a file is never half in both places, even across drives. */
	private static void moveInto(Path source, Path target) throws IOException {
		Path part = target.resolveSibling(target.getFileName() + ".part");
		System.out.println("[OpenPose] Moving " + source + " to " + target);
		Files.copy(source, part, StandardCopyOption.REPLACE_EXISTING);
		Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		Files.deleteIfExists(source);
	}

	/** Removes the old folder once it's empty, and its parents up to the old "models" folder. */
	private static void removeIfEmpty(Path legacy) {
		Path dir = legacy;
		for (int i = 0; i < 3 && dir != null && Files.isDirectory(dir); i++, dir = dir.getParent()) {
			try {
				Files.delete(dir);
			} catch (DirectoryNotEmptyException e) {
				return;
			} catch (IOException e) {
				System.err.println("[OpenPose] Could not remove " + dir + ": " + e.getMessage());
				return;
			}
		}
	}

	private static void download(ModelFile file, Path target) throws IOException {
		Path part = target.resolveSibling(target.getFileName() + ".part");
		IOException last = null;
		for (String url : file.urls()) {
			try {
				System.out.println("[OpenPose] Downloading " + file.name() + " from " + url);
				String hash = fetch(url, part);
				if (!hash.equals(file.sha256())) {
					throw new IOException(url + " sent a different file (SHA-256 " + hash + ")");
				}
				Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
				return;
			} catch (IOException e) {
				System.err.println("[OpenPose] " + e.getMessage());
				last = e;
			} finally {
				Files.deleteIfExists(part);
			}
		}
		throw new IOException("Could not download " + file.name() + " into " + target.getParent()
				+ (last == null ? "" : ": " + last.getMessage()), last);
	}

	/** Downloads to {@code dest}, following redirects across hosts, and returns its SHA-256. */
	private static String fetch(String url, Path dest) throws IOException {
		HttpURLConnection conn = null;
		String location = url;
		for (int redirects = 0;; redirects++) {
			conn = (HttpURLConnection) URI.create(location).toURL().openConnection();
			conn.setConnectTimeout(15_000);
			conn.setReadTimeout(60_000);
			conn.setInstanceFollowRedirects(false);
			int code = conn.getResponseCode();
			if (code / 100 != 3) {
				if (code != 200) {
					conn.disconnect();
					throw new IOException(url + " answered HTTP " + code);
				}
				break;
			}
			String next = conn.getHeaderField("Location");
			conn.disconnect();
			if (next == null || redirects >= 10) {
				throw new IOException(url + " redirected nowhere");
			}
			location = URI.create(location).resolve(next).toString();
		}
		MessageDigest digest;
		try {
			digest = MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
		try (InputStream in = new DigestInputStream(conn.getInputStream(), digest);
				OutputStream out = Files.newOutputStream(dest)) {
			in.transferTo(out);
		} finally {
			conn.disconnect();
		}
		return HexFormat.of().formatHex(digest.digest());
	}
}
