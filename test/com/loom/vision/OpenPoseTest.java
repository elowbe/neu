package com.loom.vision;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;

import com.loom.vision.OpenPoseUtil.Keypoint;
import com.loom.vision.OpenPoseUtil.ModelFile;
import com.loom.vision.OpenPoseUtil.PoseResult;
import com.loom.vision.PoseDecoder.Peak;
import com.sun.net.httpserver.HttpServer;

/** Needs no model weights or network. */
public final class OpenPoseTest {
	private static final int W = 240;
	private static final int H = 200;

	/** A standing figure's parts, offset by its x. */
	private static final int[][] BODY = { { 0, 30 }, { 0, 50 }, { -15, 50 }, { -20, 80 }, { -22, 110 }, { 15, 50 },
			{ 20, 80 }, { 22, 110 }, { -10, 110 }, { -11, 145 }, { -12, 180 }, { 10, 110 }, { 11, 145 }, { 12, 180 },
			{ -5, 25 }, { 5, 25 }, { -10, 28 }, { 10, 28 } };

	@Test
	void regression() throws Exception {
		peopleStayApart();
		emptyMapsFindNobody();
		jsonRoundTrips();
		drawingMatchesControlNet();
		weightsMoveFromTheOldFolder();
		downloadsAreChecked();
		System.out.println("OpenPoseTest passed");
	}

	/** Two people side by side, plus a stray hand nowhere near either, decode as two whole bodies. */
	private static void peopleStayApart() {
		float[][] maps = new float[PoseDecoder.CHANNELS][W * H];
		int[] centers = { 70, 170 };
		for (int center : centers) {
			for (int part = 0; part < PoseDecoder.PARTS; part++) {
				blob(maps[part], center + BODY[part][0], BODY[part][1]);
			}
			for (int[] limb : PoseDecoder.LIMBS) {
				field(maps, limb, center);
			}
		}
		blob(maps[4], 120, 190);

		List<Peak[]> people = PoseDecoder.decode(maps, W, H);
		check(people.size() == 2, "Two people: " + people.size());
		for (Peak[] person : people) {
			int center = Math.abs(person[1].x() - centers[0]) < 5 ? centers[0] : centers[1];
			for (int part = 0; part < PoseDecoder.PARTS; part++) {
				Peak peak = person[part];
				check(peak != null, "Part " + part + " found");
				check(peak.x() == center + BODY[part][0] && peak.y() == BODY[part][1],
						"Part " + part + " belongs to the person at " + center + ": " + peak);
			}
		}
	}

	private static void emptyMapsFindNobody() {
		check(PoseDecoder.decode(new float[PoseDecoder.CHANNELS][W * H], W, H).isEmpty(), "Nobody in empty maps");
		PoseResult none = new PoseResult(List.of(), new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB));
		check(none.keypoints.size() == 18 && none.keypoints.stream().noneMatch(Keypoint::found),
				"Nobody means 18 missing parts, as before");
	}

	private static void jsonRoundTrips() {
		List<Keypoint> first = person(60);
		List<Keypoint> second = person(160);
		second.set(4, new Keypoint(4, -1, -1, 0));
		PoseResult result = new PoseResult(List.of(first, second), null);
		JSONObject json = OpenPoseUtil.toJson(result, W, H);
		check(json.getJSONArray("people").length() == 2, "Everyone is saved");
		check(json.getJSONArray("people").getJSONObject(1).getJSONArray("pose_keypoints_2d").length() == 54,
				"OpenPose's flat format");
		check(json.getInt("canvas_width") == W && json.getInt("width") == W, "Both size keys");

		List<List<Keypoint>> back = OpenPoseUtil.peopleFromJson(json);
		check(back.size() == 2 && !back.get(1).get(4).found(), "A missing part stays missing");
		check(back.get(0).get(3).x == first.get(3).x && back.get(0).get(3).y == first.get(3).y, "Parts survive");
		check(OpenPoseUtil.fromJson(json).get(0).x == first.get(0).x, "keypoints is the first person");

		// The old format, a single keypoints list, still renders.
		JSONObject old = OpenPoseUtil.toJson(first, W, H);
		old.remove("people");
		check(OpenPoseUtil.peopleFromJson(old).size() == 1, "Old JSON is one person");
		JSONObject onlyPeople = OpenPoseUtil.toJson(result, W, H);
		onlyPeople.remove("keypoints");
		check(OpenPoseUtil.fromJson(onlyPeople).get(5).x == first.get(5).x, "Without keypoints, people[0] stands in");
	}

	private static void drawingMatchesControlNet() {
		List<Keypoint> person = person(100);
		BufferedImage image = OpenPoseUtil.drawSkeletonOnBlack(W, H, person);
		Keypoint hip = person.get(8);
		Keypoint knee = person.get(9);
		// Limb 7 runs hip to knee: color (0, 255, 85) dimmed to 60%.
		Color limb = new Color(image.getRGB(Math.round((hip.x + knee.x) / 2), Math.round((hip.y + knee.y) / 2)));
		check(limb.getRed() == 0 && limb.getGreen() == 153 && limb.getBlue() == 51, "Dimmed limb: " + limb);
		Color joint = new Color(image.getRGB(Math.round(knee.x), Math.round(knee.y)));
		check(joint.equals(new Color(0, 255, 255)), "Full-strength joint: " + joint);
		check(new Color(image.getRGB(2, 2)).equals(Color.BLACK), "Black background");
	}

	/** Weights an older version left in the working directory move into model storage. */
	private static void weightsMoveFromTheOldFolder() throws IOException {
		Path scratch = Files.createTempDirectory("openpose-test-");
		Path legacy = Files.createDirectories(scratch.resolve("models/openpose/coco"));
		byte[] weights = "weights".getBytes(StandardCharsets.UTF_8);
		Files.write(legacy.resolve("w.bin"), weights);
		Path storage = scratch.resolve("drive/openpose/coco");
		ModelFile file = new ModelFile("w.bin", weights.length, sha256(weights), "http://127.0.0.1:9/never");

		OpenPoseUtil.ensureModels(storage, legacy, List.of(file));
		check(Files.readString(storage.resolve("w.bin")).equals("weights"), "Weights moved into storage");
		check(Files.notExists(scratch.resolve("models")), "The emptied old folders are gone");
		OpenPoseUtil.ensureModels(storage, legacy, List.of(file));
		check(Files.exists(storage.resolve("w.bin")), "Present weights are left alone");
	}

	/** A mirror sending the wrong file is skipped, redirects are followed, and nothing half-made stays. */
	private static void downloadsAreChecked() throws Exception {
		byte[] good = "the real weights".getBytes(StandardCharsets.UTF_8);
		byte[] bad = "some other bytes".getBytes(StandardCharsets.UTF_8);
		AtomicInteger requests = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			requests.incrementAndGet();
			String path = exchange.getRequestURI().getPath();
			if (path.equals("/moved")) {
				exchange.getResponseHeaders().add("Location", "/good");
				exchange.sendResponseHeaders(302, -1);
			} else if (path.equals("/missing")) {
				exchange.sendResponseHeaders(404, -1);
			} else {
				byte[] body = path.equals("/good") ? good : bad;
				exchange.sendResponseHeaders(200, body.length);
				try (OutputStream out = exchange.getResponseBody()) {
					out.write(body);
				}
			}
			exchange.close();
		});
		server.start();
		try {
			String base = "http://127.0.0.1:" + server.getAddress().getPort();
			Path scratch = Files.createTempDirectory("openpose-download-");
			Path storage = scratch.resolve("openpose/coco");
			ModelFile file = new ModelFile("w.bin", good.length, sha256(good), base + "/missing", base + "/bad",
					base + "/moved");
			OpenPoseUtil.ensureModels(storage, scratch.resolve("no-legacy"), List.of(file));
			check(Files.readString(storage.resolve("w.bin")).equals("the real weights"), "The checked file arrived");
			check(requests.get() == 4, "Each mirror tried once, plus the redirect: " + requests.get());
			try (var files = Files.list(storage)) {
				check(files.count() == 1, "No partial downloads left behind");
			}

			ModelFile unavailable = new ModelFile("x.bin", good.length, sha256(good), base + "/bad");
			try {
				OpenPoseUtil.ensureModels(storage, scratch.resolve("no-legacy"), List.of(unavailable));
				check(false, "A wrong file is an error");
			} catch (IOException expected) {
				check(Files.notExists(storage.resolve("x.bin")), "And it isn't kept");
			}
		} finally {
			server.stop(0);
		}
	}

	private static List<Keypoint> person(int center) {
		List<Keypoint> person = new java.util.ArrayList<>();
		for (int part = 0; part < PoseDecoder.PARTS; part++) {
			person.add(new Keypoint(part, center + BODY[part][0], BODY[part][1], 0.9f));
		}
		return person;
	}

	private static void blob(float[] map, int cx, int cy) {
		for (int y = Math.max(0, cy - 8); y <= Math.min(H - 1, cy + 8); y++) {
			for (int x = Math.max(0, cx - 8); x <= Math.min(W - 1, cx + 8); x++) {
				double d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy);
				map[y * W + x] = Math.max(map[y * W + x], (float) Math.exp(-d2 / 8));
			}
		}
	}

	/** A unit vector field along a limb, a few pixels wide, as the network draws it. */
	private static void field(float[][] maps, int[] limb, int center) {
		int k = indexOf(limb);
		float[] fx = maps[PoseDecoder.HEATMAPS + affinity(k)];
		float[] fy = maps[PoseDecoder.HEATMAPS + affinity(k) + 1];
		double ax = center + BODY[limb[0]][0], ay = BODY[limb[0]][1];
		double bx = center + BODY[limb[1]][0], by = BODY[limb[1]][1];
		double length = Math.hypot(bx - ax, by - ay);
		double ux = (bx - ax) / length, uy = (by - ay) / length;
		for (int y = 0; y < H; y++) {
			for (int x = 0; x < W; x++) {
				double along = (x - ax) * ux + (y - ay) * uy;
				double across = Math.abs((x - ax) * uy - (y - ay) * ux);
				if (along >= -1 && along <= length + 1 && across <= 2) {
					fx[y * W + x] = (float) ux;
					fy[y * W + x] = (float) uy;
				}
			}
		}
	}

	private static int indexOf(int[] limb) {
		for (int k = 0; k < PoseDecoder.LIMBS.length; k++) {
			if (PoseDecoder.LIMBS[k] == limb) {
				return k;
			}
		}
		throw new IllegalArgumentException();
	}

	/** The x channel of limb k's field, in the order the model emits them. */
	private static int affinity(int k) {
		int[] channels = { 12, 20, 14, 16, 22, 24, 0, 2, 4, 6, 8, 10, 28, 30, 34, 32, 36, 18, 26 };
		return channels[k];
	}

	private static String sha256(byte[] bytes) throws IOException {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
