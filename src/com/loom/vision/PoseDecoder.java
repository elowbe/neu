package com.loom.vision;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Turns the COCO body model's maps into people, as in Cao et al., "Realtime Multi-Person
 * 2D Pose Estimation using Part Affinity Fields". Each part's heatmap gives candidate
 * points; the affinity field between two parts scores every pairing of their candidates,
 * and the best pairings are chained into skeletons. Without this step, parts from
 * different people, or stray detections, end up joined into one body.
 *
 * <p>Parameters and quirks follow the reference implementation used to make ControlNet's
 * training data, so its skeletons match what OpenPose ControlNets expect.
 */
final class PoseDecoder {
	static final int PARTS = 18;
	/** Heatmaps for the parts plus background, then two affinity channels per limb. */
	static final int HEATMAPS = PARTS + 1;
	static final int CHANNELS = HEATMAPS + 38;

	/**
	 * Limbs as pairs of parts. The first 17 are drawn; the last two, ear to shoulder,
	 * only help group a head with its body.
	 */
	static final int[][] LIMBS = { { 1, 2 }, { 1, 5 }, { 2, 3 }, { 3, 4 }, { 5, 6 }, { 6, 7 }, { 1, 8 }, { 8, 9 },
			{ 9, 10 }, { 1, 11 }, { 11, 12 }, { 12, 13 }, { 1, 0 }, { 0, 14 }, { 14, 16 }, { 0, 15 }, { 15, 17 },
			{ 2, 16 }, { 5, 17 } };
	static final int DRAWN_LIMBS = 17;

	/** Each limb's affinity channels (x, then y), counted from the first affinity channel. */
	private static final int[][] AFFINITY = { { 12, 13 }, { 20, 21 }, { 14, 15 }, { 16, 17 }, { 22, 23 }, { 24, 25 },
			{ 0, 1 }, { 2, 3 }, { 4, 5 }, { 6, 7 }, { 8, 9 }, { 10, 11 }, { 28, 29 }, { 30, 31 }, { 34, 35 },
			{ 32, 33 }, { 36, 37 }, { 18, 19 }, { 26, 27 } };

	private static final double SIGMA = 3;
	private static final float PEAK_THRESHOLD = 0.1f;
	private static final float AFFINITY_THRESHOLD = 0.05f;
	private static final int SAMPLES = 10;
	private static final int MIN_PARTS = 4;
	private static final double MIN_MEAN_SCORE = 0.4;

	/** A candidate location for a part, in map pixels. */
	record Peak(int part, int x, int y, float score, int id) {
	}

	private record Connection(int a, int b, double score) {
	}

	private static final class Person {
		final int[] parts = new int[PARTS];
		double score;
		int count;

		Person() {
			java.util.Arrays.fill(parts, -1);
		}
	}

	private PoseDecoder() {
	}

	/**
	 * @param maps {@link #CHANNELS} maps of {@code width * height} values, row-major
	 * @return one array of {@link #PARTS} peaks per person, null where a part wasn't found
	 */
	static List<Peak[]> decode(float[][] maps, int width, int height) {
		List<Peak> candidates = new ArrayList<>();
		List<List<Peak>> peaks = findPeaks(maps, width, height, candidates);
		List<List<Connection>> connections = new ArrayList<>();
		for (int k = 0; k < LIMBS.length; k++) {
			connections.add(connect(k, peaks, maps, width, height));
		}
		List<Person> people = assemble(connections, candidates);

		List<Peak[]> result = new ArrayList<>();
		for (Person person : people) {
			if (person.count < MIN_PARTS || person.score / person.count < MIN_MEAN_SCORE) {
				continue;
			}
			Peak[] body = new Peak[PARTS];
			for (int part = 0; part < PARTS; part++) {
				body[part] = person.parts[part] < 0 ? null : candidates.get(person.parts[part]);
			}
			result.add(body);
		}
		return result;
	}

	/** Local maxima of each smoothed heatmap, scored by the unsmoothed one. */
	static List<List<Peak>> findPeaks(float[][] maps, int width, int height, List<Peak> candidates) {
		float[][] smoothed = new float[PARTS][];
		IntStream.range(0, PARTS).parallel().forEach(part -> smoothed[part] = gaussian(maps[part], width, height));
		List<List<Peak>> peaks = new ArrayList<>();
		for (int part = 0; part < PARTS; part++) {
			float[] map = smoothed[part];
			List<Peak> found = new ArrayList<>();
			for (int y = 0; y < height; y++) {
				for (int x = 0; x < width; x++) {
					int i = y * width + x;
					float v = map[i];
					if (v > PEAK_THRESHOLD && v >= (x > 0 ? map[i - 1] : 0) && v >= (x < width - 1 ? map[i + 1] : 0)
							&& v >= (y > 0 ? map[i - width] : 0) && v >= (y < height - 1 ? map[i + width] : 0)) {
						Peak peak = new Peak(part, x, y, maps[part][i], candidates.size());
						candidates.add(peak);
						found.add(peak);
					}
				}
			}
			peaks.add(found);
		}
		return peaks;
	}

	/**
	 * Pairs limb {@code k}'s end candidates by how well the affinity field along the line
	 * between them points from one to the other, best pairs first, each candidate used once.
	 */
	private static List<Connection> connect(int k, List<List<Peak>> peaks, float[][] maps, int width, int height) {
		List<Peak> as = peaks.get(LIMBS[k][0]);
		List<Peak> bs = peaks.get(LIMBS[k][1]);
		List<Connection> connections = new ArrayList<>();
		if (as.isEmpty() || bs.isEmpty()) {
			return connections;
		}
		float[] fieldX = maps[HEATMAPS + AFFINITY[k][0]];
		float[] fieldY = maps[HEATMAPS + AFFINITY[k][1]];
		record Candidate(int i, int j, double score) {
		}
		List<Candidate> candidates = new ArrayList<>();
		for (int i = 0; i < as.size(); i++) {
			Peak a = as.get(i);
			for (int j = 0; j < bs.size(); j++) {
				Peak b = bs.get(j);
				double dx = b.x() - a.x();
				double dy = b.y() - a.y();
				double norm = Math.max(0.001, Math.sqrt(dx * dx + dy * dy));
				double ux = dx / norm;
				double uy = dy / norm;
				double sum = 0;
				int aligned = 0;
				for (int s = 0; s < SAMPLES; s++) {
					double t = s / (double) (SAMPLES - 1);
					int x = clamp((int) Math.round(a.x() + dx * t), width);
					int y = clamp((int) Math.round(a.y() + dy * t), height);
					double along = fieldX[y * width + x] * ux + fieldY[y * width + x] * uy;
					sum += along;
					if (along > AFFINITY_THRESHOLD) {
						aligned++;
					}
				}
				// Limbs longer than half the image height are penalized.
				double score = sum / SAMPLES + Math.min(0.5 * height / norm - 1, 0);
				if (aligned > 0.8 * SAMPLES && score > 0) {
					candidates.add(new Candidate(i, j, score));
				}
			}
		}
		candidates.sort(Comparator.comparingDouble(Candidate::score).reversed());
		boolean[] usedA = new boolean[as.size()];
		boolean[] usedB = new boolean[bs.size()];
		int limit = Math.min(as.size(), bs.size());
		for (Candidate c : candidates) {
			if (usedA[c.i()] || usedB[c.j()]) {
				continue;
			}
			usedA[c.i()] = true;
			usedB[c.j()] = true;
			connections.add(new Connection(as.get(c.i()).id(), bs.get(c.j()).id(), c.score()));
			if (connections.size() >= limit) {
				break;
			}
		}
		return connections;
	}

	/** Chains connections into people, merging two partial people a connection links. */
	private static List<Person> assemble(List<List<Connection>> connections, List<Peak> candidates) {
		List<Person> people = new ArrayList<>();
		for (int k = 0; k < LIMBS.length; k++) {
			int partA = LIMBS[k][0];
			int partB = LIMBS[k][1];
			for (Connection c : connections.get(k)) {
				Person first = null;
				Person second = null;
				for (Person person : people) {
					if (person.parts[partA] == c.a() || person.parts[partB] == c.b()) {
						if (first == null) {
							first = person;
						} else if (second == null) {
							second = person;
						}
					}
				}
				if (first != null && second == null) {
					if (first.parts[partB] != c.b()) {
						first.parts[partB] = c.b();
						first.count++;
						first.score += candidates.get(c.b()).score() + c.score();
					}
				} else if (first != null) {
					if (disjoint(first, second)) {
						for (int part = 0; part < PARTS; part++) {
							if (second.parts[part] >= 0) {
								first.parts[part] = second.parts[part];
							}
						}
						first.count += second.count;
						first.score += second.score + c.score();
						people.remove(second);
					} else {
						first.parts[partB] = c.b();
						first.count++;
						first.score += candidates.get(c.b()).score() + c.score();
					}
				} else if (k < DRAWN_LIMBS) {
					Person person = new Person();
					person.parts[partA] = c.a();
					person.parts[partB] = c.b();
					person.count = 2;
					person.score = candidates.get(c.a()).score() + candidates.get(c.b()).score() + c.score();
					people.add(person);
				}
			}
		}
		return people;
	}

	private static boolean disjoint(Person first, Person second) {
		for (int part = 0; part < PARTS; part++) {
			if (first.parts[part] >= 0 && second.parts[part] >= 0) {
				return false;
			}
		}
		return true;
	}

	private static int clamp(int value, int size) {
		return Math.max(0, Math.min(size - 1, value));
	}

	/** A separable Gaussian blur, mirroring at the edges like SciPy's default. */
	static float[] gaussian(float[] map, int width, int height) {
		int radius = (int) (4 * SIGMA + 0.5);
		double[] kernel = new double[2 * radius + 1];
		double total = 0;
		for (int i = -radius; i <= radius; i++) {
			kernel[i + radius] = Math.exp(-0.5 * i * i / (SIGMA * SIGMA));
			total += kernel[i + radius];
		}
		for (int i = 0; i < kernel.length; i++) {
			kernel[i] /= total;
		}
		float[] rows = new float[map.length];
		for (int y = 0; y < height; y++) {
			int row = y * width;
			for (int x = 0; x < width; x++) {
				double sum = 0;
				for (int i = -radius; i <= radius; i++) {
					sum += kernel[i + radius] * map[row + mirror(x + i, width)];
				}
				rows[row + x] = (float) sum;
			}
		}
		float[] out = new float[map.length];
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				double sum = 0;
				for (int i = -radius; i <= radius; i++) {
					sum += kernel[i + radius] * rows[mirror(y + i, height) * width + x];
				}
				out[y * width + x] = (float) sum;
			}
		}
		return out;
	}

	/** Reflects an index into range, the edge sample included: d c b a | a b c d. */
	private static int mirror(int i, int size) {
		while (i < 0 || i >= size) {
			i = i < 0 ? -i - 1 : 2 * size - i - 1;
		}
		return i;
	}
}
