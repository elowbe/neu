package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * AutoCutVideoNode
 *
 * Inputs:
 * - video (Object): accepts Video, File, or String (path)
 * - outputDir (Object): accepts File or String (directory path)
 * - threshold (Double, optional): scene change threshold for FFmpeg select filter (default 0.4)
 * - minSceneSeconds (Double, optional): minimum scene duration; boundaries closer than this are merged (default 1.0)
 * - maxSceneSeconds (Double, optional): maximum scene duration; segments longer than this are split (default 0.0 disabled)
 *
 * Outputs:
 * - scenes (File[]): list of generated scene files in the output directory
 * - scenesMetadata (String): JSON array string containing metadata for each scene
 * - error (String): error message if something fails
 *
 * Cuts are made on frame indices, not timestamps: every source frame lands in exactly one scene file,
 * so concatenating the scenes in order yields the original frame count.
 */
public class AutoCutVideoNode extends Node {
	{
		nodeDescription = "Detects scene changes with FFmpeg and splits a Video or video file into scene files in the output directory, applying minimum and optional maximum scene lengths. Cuts are frame-exact: restitching the scenes reproduces the original frame count. Returns scene files and metadata.";
	}

	public AutoCutVideoNode(Graph graph) {
		super(graph);

		addAttribute(new Attribute(this, Object.class, "video", IOState.INPUT, true));
		addAttribute(new Attribute(this, Object.class, "outputDir", IOState.INPUT, true));
		addAttribute(new Attribute(this, Double.class, "threshold", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "minSceneSeconds", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "maxSceneSeconds", IOState.INPUT, false));

		addAttribute(new Attribute(this, File[].class, "scenes", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "scenesMetadata", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));

		// Long-running task
		this.async = true;
		// Sensible defaults
		setAttributeValue("threshold", 0.4);
		setAttributeValue("minSceneSeconds", 1.0);
		setAttributeValue("maxSceneSeconds", 0.0);
	}

	@Override
	public void execute() {
		Object videoInput = getAttributeValueAs("video", Object.class);
		Object outputDirInput = getAttributeValueAs("outputDir", Object.class);
		Double threshold = getAttributeValueAs("threshold", Double.class);
		Double minSceneSeconds = getAttributeValueAs("minSceneSeconds", Double.class);
		Double maxSceneSeconds = getAttributeValueAs("maxSceneSeconds", Double.class);

		if (threshold == null || threshold <= 0) threshold = 0.4;
		if (minSceneSeconds == null || minSceneSeconds < 0) minSceneSeconds = 1.0;
		if (maxSceneSeconds == null || maxSceneSeconds <= 0) maxSceneSeconds = 0.0; // disabled when <= 0

		String inputPath = null;
		Video inputVideo = null;
		File tempInput = null;

		try {
			// Resolve input video to a file path
			if (videoInput instanceof Video) {
				inputVideo = (Video) videoInput;
				String src = inputVideo.getSourcePath();
				if (src != null && !src.isEmpty()) {
					inputPath = src;
				} else {
					// Persist to a temporary file if in-memory
					tempInput = File.createTempFile("autocut_input", ".mp4");
					tempInput.deleteOnExit();
					inputVideo.saveToFile(tempInput.getAbsolutePath());
					inputPath = tempInput.getAbsolutePath();
				}
			} else if (videoInput instanceof File) {
				inputPath = ((File) videoInput).getAbsolutePath();
			} else if (videoInput instanceof String) {
				inputPath = ((String) videoInput);
			} else {
				fail("Unsupported video input type. Provide Video, File, or String path.");
				return;
			}

			if (inputPath == null || inputPath.trim().isEmpty() || !new File(inputPath).exists()) {
				fail("Input video file does not exist: " + inputPath);
				return;
			}

			// Resolve output directory
			File outputDir = null;
			if (outputDirInput instanceof File) {
				outputDir = (File) outputDirInput;
			} else if (outputDirInput instanceof String) {
				outputDir = new File((String) outputDirInput);
			} else {
				fail("Unsupported outputDir type. Provide File or String path.");
				return;
			}
			if (!outputDir.exists()) {
				outputDir.mkdirs();
			}
			if (!outputDir.isDirectory()) {
				fail("Output path is not a directory: " + outputDir.getAbsolutePath());
				return;
			}

			// Probe duration and frame rate
			double durationSec = probeDurationSeconds(inputPath);
			if (durationSec <= 0) {
				// Try to fallback to Video duration if available
				if (inputVideo != null) durationSec = inputVideo.getDuration();
			}
			if (durationSec <= 0) {
				fail("Unable to determine video duration.");
				return;
			}

			// Get frame rate for converting scene lengths and frame indices to seconds
			double fps = probeFrameRate(inputPath);
			if (fps <= 0) {
				// Try to fallback to Video frame rate if available
				if (inputVideo != null) fps = inputVideo.getFrameRate();
			}
			if (fps <= 0) {
				fps = 30.0; // default fallback
			}

			int totalFrames = probeFrameCount(inputPath);
			if (totalFrames <= 0) totalFrames = (int) Math.round(durationSec * fps);
			if (totalFrames <= 0) {
				fail("Unable to determine video frame count.");
				return;
			}

			// Detect scene changes as frame indices, then enforce min/max scene lengths
			List<Integer> detected = detectSceneCutFrames(inputPath, threshold);
			int minFrames = (int) Math.round(minSceneSeconds * fps);
			int maxFrames = maxSceneSeconds > 0.0 ? Math.max(1, (int) Math.floor(maxSceneSeconds * fps)) : 0;
			List<Integer> cuts = computeCutFrames(detected, totalFrames, minFrames, maxFrames);

			List<File> sceneFiles = runFfmpegSplit(inputPath, cuts, outputDir, durationSec);

			// Scene i covers source frames [bounds[i], bounds[i + 1])
			List<Integer> bounds = new ArrayList<>();
			bounds.add(0);
			bounds.addAll(cuts);
			bounds.add(totalFrames);

			List<File> outputs = new ArrayList<>();
			JSONArray scenesMetadataArray = new JSONArray();
			int writtenFrames = 0;
			for (int i = 0; i < sceneFiles.size(); i++) {
				File outFile = sceneFiles.get(i);
				if (!outFile.exists() || outFile.length() == 0) {
					throw new IOException("FFmpeg did not produce " + outFile.getName());
				}
				outputs.add(outFile);

				int startFrame = bounds.get(i);
				int endFrame = bounds.get(i + 1);
				int frameCount = probeFrameCount(outFile.getAbsolutePath());
				if (frameCount <= 0) frameCount = endFrame - startFrame;
				writtenFrames += frameCount;

				JSONObject sceneMetadata = new JSONObject();
				sceneMetadata.put("sceneIndex", i);
				sceneMetadata.put("sceneNumber", i + 1);
				sceneMetadata.put("fileName", outFile.getName());
				sceneMetadata.put("filePath", outFile.getAbsolutePath());
				sceneMetadata.put("startTimeSeconds", startFrame / fps);
				sceneMetadata.put("endTimeSeconds", endFrame / fps);
				sceneMetadata.put("durationSeconds", (endFrame - startFrame) / fps);
				sceneMetadata.put("startFrame", startFrame);
				sceneMetadata.put("endFrame", endFrame); // exclusive
				sceneMetadata.put("frameCount", frameCount);
				sceneMetadata.put("fps", fps);
				scenesMetadataArray.put(sceneMetadata);
			}

			setAttributeValue("scenes", outputs.toArray(new File[0]));
			setAttributeValue("scenesMetadata", scenesMetadataArray.toString(2)); // Pretty print with indent
			if (writtenFrames != totalFrames) {
				// Keep the scenes, but surface the mismatch rather than reporting success
				setAttributeValue("error", "Scene files contain " + writtenFrames + " frames but the source has " + totalFrames + ".");
			} else {
				setAttributeValue("error", null);
			}

		} catch (Exception ex) {
			fail("Auto cut failed: " + ex.getMessage());
		} finally {
			if (tempInput != null && tempInput.exists()) {
				tempInput.delete();
			}
		}
	}

	/**
	 * Turns detected scene-change frames into the final, strictly increasing list of cut frames in
	 * (0, totalFrames). Each cut is the first frame of a new scene. Scenes shorter than minFrames are
	 * merged into the preceding scene (a short final scene is merged backwards); when maxFrames > 0,
	 * longer scenes are split into chunks of at most maxFrames.
	 */
	static List<Integer> computeCutFrames(List<Integer> detected, int totalFrames, int minFrames, int maxFrames) {
		TreeSet<Integer> sorted = new TreeSet<>();
		for (Integer f : detected) {
			if (f != null && f > 0 && f < totalFrames) sorted.add(f);
		}

		int min = Math.max(1, minFrames);
		List<Integer> merged = new ArrayList<>();
		int sceneStart = 0;
		for (int f : sorted) {
			if (f - sceneStart >= min) {
				merged.add(f);
				sceneStart = f;
			}
		}
		if (!merged.isEmpty() && totalFrames - merged.get(merged.size() - 1) < min) {
			merged.remove(merged.size() - 1);
		}

		if (maxFrames <= 0) return merged;

		List<Integer> cuts = new ArrayList<>();
		int start = 0;
		List<Integer> ends = new ArrayList<>(merged);
		ends.add(totalFrames);
		for (int end : ends) {
			for (int f = start + maxFrames; f < end; f += maxFrames) {
				cuts.add(f);
			}
			if (end < totalFrames) cuts.add(end);
			start = end;
		}
		return cuts;
	}

	/**
	 * Re-encodes the input once and splits it at the given frame indices with the segment muxer.
	 * Keyframes are forced (as IDR) exactly on the cut frames so each split happens on that frame,
	 * and passthrough frame timing stops FFmpeg from dropping or duplicating frames.
	 */
	private List<File> runFfmpegSplit(String inputPath, List<Integer> cuts, File outputDir, double durationSec) throws IOException, InterruptedException {
		String ffmpeg = FFmpegUtil.getFFmpegPath();

		List<String> cmd = new ArrayList<>();
		cmd.add(ffmpeg);
		cmd.add("-i");
		cmd.add(inputPath);
		cmd.add("-map");
		cmd.add("0:v:0");
		cmd.add("-map");
		cmd.add("0:a:0?");
		cmd.add("-fps_mode");
		cmd.add("passthrough");
		cmd.add("-c:v");
		cmd.add("libx264");
		cmd.add("-preset");
		cmd.add("veryfast");
		cmd.add("-crf");
		cmd.add("18");
		cmd.add("-c:a");
		cmd.add("aac");

		List<File> files = new ArrayList<>();
		if (cuts.isEmpty()) {
			File out = new File(outputDir, "scene_0001.mp4");
			files.add(out);
			cmd.add("-movflags");
			cmd.add("+faststart");
			cmd.add("-y");
			cmd.add(out.getAbsolutePath());
		} else {
			StringBuilder segmentFrames = new StringBuilder();
			for (int i = 0; i < cuts.size(); i++) {
				if (i > 0) segmentFrames.append(',');
				segmentFrames.append(cuts.get(i));
			}
			for (int i = 0; i <= cuts.size(); i++) {
				files.add(new File(outputDir, String.format("scene_%04d.mp4", i + 1)));
			}
			cmd.add("-forced-idr");
			cmd.add("1");
			cmd.add("-force_key_frames");
			cmd.add("expr:" + keyframeExpression(cuts, 0, cuts.size()));
			cmd.add("-f");
			cmd.add("segment");
			cmd.add("-segment_frames");
			cmd.add(segmentFrames.toString());
			cmd.add("-segment_start_number");
			cmd.add("1");
			cmd.add("-reset_timestamps");
			cmd.add("1");
			cmd.add("-segment_format");
			cmd.add("mp4");
			cmd.add("-segment_format_options");
			cmd.add("movflags=+faststart");
			cmd.add("-y");
			cmd.add(new File(outputDir, "scene_%04d.mp4").getAbsolutePath());
		}

		ProcessBuilder pb = new ProcessBuilder(cmd);
		pb.redirectErrorStream(true);
		Process p = pb.start();
		Deque<String> tail = new ArrayDeque<>();
		try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
			String line;
			while ((line = r.readLine()) != null) {
				tail.addLast(line);
				if (tail.size() > 5) tail.removeFirst();
			}
		}
		// The whole video is encoded in one pass, so scale the timeout with its length
		long timeoutSec = 600 + (long) Math.ceil(durationSec * 4);
		if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
			p.destroyForcibly();
			throw new IOException("FFmpeg process timed out during cutting");
		}
		if (p.exitValue() != 0) {
			throw new IOException("FFmpeg cut failed with exit code " + p.exitValue() + ": " + String.join(" | ", tail));
		}
		return files;
	}

	/**
	 * Builds "eq(n,a)+eq(n,b)+..." as a balanced tree. FFmpeg rejects a flat chain of a few hundred
	 * terms, but nesting depth here only grows with log2 of the cut count.
	 */
	static String keyframeExpression(List<Integer> cuts, int from, int to) {
		if (to - from == 1) return "eq(n," + cuts.get(from) + ")";
		int mid = (from + to) >>> 1;
		return "(" + keyframeExpression(cuts, from, mid) + "+" + keyframeExpression(cuts, mid, to) + ")";
	}

	/**
	 * Returns the frame indices where a new scene starts. Timestamps are replaced with the frame
	 * number before the select filter, so showinfo's integer pts is the source frame index.
	 */
	private List<Integer> detectSceneCutFrames(String inputPath, double threshold) throws IOException, InterruptedException {
		String ffmpeg = FFmpegUtil.getFFmpegPath();
		List<String> cmd = new ArrayList<>();
		cmd.add(ffmpeg);
		cmd.add("-i");
		cmd.add(inputPath);
		cmd.add("-map");
		cmd.add("0:v:0");
		cmd.add("-filter:v");
		cmd.add("setpts=N,select='gt(scene," + String.format("%.3f", threshold) + ")',showinfo");
		cmd.add("-fps_mode");
		cmd.add("passthrough");
		cmd.add("-f");
		cmd.add("null");
		cmd.add("-");

		ProcessBuilder pb = new ProcessBuilder(cmd);
		pb.redirectErrorStream(true);
		Process p = pb.start();

		List<Integer> frames = new ArrayList<>();
		try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
			String line;
			while ((line = r.readLine()) != null) {
				if (!line.contains("Parsed_showinfo")) continue;
				int idx = line.indexOf(" pts:");
				if (idx < 0) continue;
				int start = idx + " pts:".length();
				while (start < line.length() && line.charAt(start) == ' ') start++;
				int end = start;
				while (end < line.length() && Character.isDigit(line.charAt(end))) end++;
				try { frames.add(Integer.parseInt(line.substring(start, end))); } catch (NumberFormatException ignore) {}
			}
		}

		if (!p.waitFor(5, TimeUnit.MINUTES)) {
			p.destroyForcibly();
			throw new IOException("FFmpeg scene detection timed out");
		}
		if (p.exitValue() != 0) {
			throw new IOException("FFmpeg scene detection failed with exit code: " + p.exitValue());
		}
		return frames;
	}

	/** Counts video packets (one per frame) without decoding. Returns 0 if unknown. */
	private int probeFrameCount(String inputPath) {
		try {
			String ffprobe = FFmpegUtil.getFFprobePath();
			ProcessBuilder pb = new ProcessBuilder(ffprobe, "-v", "error", "-select_streams", "v:0", "-count_packets",
				"-show_entries", "stream=nb_read_packets", "-of", "default=nokey=1:noprint_wrappers=1", inputPath);
			pb.redirectErrorStream(true);
			Process p = pb.start();
			int count = 0;
			try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
				String line = r.readLine();
				if (line != null) {
					try { count = Integer.parseInt(line.trim()); } catch (NumberFormatException ignore) {}
				}
				while (r.readLine() != null) {
					// consume
				}
			}
			if (!p.waitFor(2, TimeUnit.MINUTES)) {
				p.destroyForcibly();
				return 0;
			}
			return count;
		} catch (Exception e) {
			return 0;
		}
	}

	private double probeDurationSeconds(String inputPath) {
		try {
			String ffprobe = FFmpegUtil.getFFprobePath();
			ProcessBuilder pb = new ProcessBuilder(ffprobe, "-v", "error", "-select_streams", "v:0",
				"-show_entries", "stream=duration", "-of", "default=noprint_wrappers=1", inputPath);
			pb.redirectErrorStream(true);
			Process p = pb.start();
			double duration = 0.0;
			try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
				String line;
				while ((line = r.readLine()) != null) {
					String[] parts = line.split("=");
					if (parts.length == 2 && parts[0].trim().equals("duration")) {
						try { duration = Double.parseDouble(parts[1]); } catch (NumberFormatException ignore) {}
					}
				}
			}
			if (!p.waitFor(30, TimeUnit.SECONDS)) {
				p.destroyForcibly();
			}
			if (duration == 0.0) {
				// fallback to format duration
				pb = new ProcessBuilder(ffprobe, "-v", "error", "-show_entries", "format=duration", "-of",
					"default=noprint_wrappers=1", inputPath);
				pb.redirectErrorStream(true);
				p = pb.start();
				try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
					String line;
					while ((line = r.readLine()) != null) {
						String[] parts = line.split("=");
						if (parts.length == 2 && parts[0].trim().equals("duration")) {
							try { duration = Double.parseDouble(parts[1]); } catch (NumberFormatException ignore) {}
						}
					}
				}
				p.waitFor(30, TimeUnit.SECONDS);
			}
			return duration;
		} catch (Exception e) {
			return 0.0;
		}
	}

	private double probeFrameRate(String inputPath) {
		try {
			String ffprobe = FFmpegUtil.getFFprobePath();
			ProcessBuilder pb = new ProcessBuilder(ffprobe, "-v", "error", "-select_streams", "v:0",
				"-show_entries", "stream=avg_frame_rate", "-of", "default=nokey=1:noprint_wrappers=1", inputPath);
			pb.redirectErrorStream(true);
			Process p = pb.start();
			double fps = 0.0;
			try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
				String line = r.readLine();
				if (line != null) {
					line = line.trim();
					if (line.contains("/")) {
						String[] parts = line.split("/");
						if (parts.length == 2) {
							try {
								double num = Double.parseDouble(parts[0]);
								double den = Double.parseDouble(parts[1]);
								if (den != 0) fps = num / den;
							} catch (NumberFormatException ignore) {}
						}
					} else {
						try { fps = Double.parseDouble(line); } catch (NumberFormatException ignore) {}
					}
				}
			}
			p.waitFor(5, TimeUnit.SECONDS);
			return fps;
		} catch (Exception e) {
			return 0.0;
		}
	}

	private void fail(String message) {
		setAttributeValue("error", message);
		setAttributeValue("scenes", null);
		setAttributeValue("scenesMetadata", null);
	}
}
