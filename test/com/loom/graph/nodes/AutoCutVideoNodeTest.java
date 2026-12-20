package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONArray;

import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Graph;

/**
 * Lightweight regression test. Requires ffmpeg/ffprobe with libx264.
 * Verifies that restitching the scene files reproduces the source frame count and frames.
 */
public final class AutoCutVideoNodeTest {
	@Tag("external")
	@Test
	void regression() throws Exception {
		checkCutMath();

		Path dir = Files.createTempDirectory("autocut-test");
		// 29.97 fps with B-frames and audio: red 3.3s, blue 2.7s, test pattern 4s (scene changes at frames 99 and 180)
		File src = dir.resolve("src.mp4").toFile();
		run(FFmpegUtil.getFFmpegPath(), "-v", "error", "-y",
				"-f", "lavfi", "-i", "color=red:s=160x120:r=30000/1001:d=3.3,format=yuv420p[a];"
						+ "color=blue:s=160x120:r=30000/1001:d=2.7[b];testsrc2=s=160x120:r=30000/1001:d=4[c];"
						+ "[a][b][c]concat=n=3:v=1:a=0",
				"-f", "lavfi", "-i", "sine=f=440:d=10",
				"-c:v", "libx264", "-c:a", "aac", "-shortest", src.getAbsolutePath());
		int sourceFrames = frameCount(src);
		check(sourceFrames == 299, "source frame count " + sourceFrames);

		// Scene detection only, then with a max length that forces extra splits inside scenes
		File[] scenes = cutAndVerify(src, dir.resolve("plain").toFile(), 0.0, sourceFrames);
		check(scenes.length == 3, "expected 3 scenes, got " + scenes.length);
		check(frameCount(scenes[0]) == 99 && frameCount(scenes[1]) == 81 && frameCount(scenes[2]) == 119,
				"scene sizes must follow the detected cuts");
		check(pixel(src, 98).equals(pixel(scenes[0], 98)) && pixel(src, 99).equals(pixel(scenes[1], 0)),
				"first cut must fall between source frames 98 and 99");

		File[] chunked = cutAndVerify(src, dir.resolve("chunked").toFile(), 1.5, sourceFrames);
		check(chunked.length > 3, "max scene length must split long scenes");

		// One frame per scene: hundreds of cuts must still split exactly
		File[] single = cutAndVerify(src, dir.resolve("single").toFile(), 0.01, sourceFrames);
		check(single.length == sourceFrames, "expected one scene per frame, got " + single.length);

		System.out.println("AutoCutVideoNodeTest passed");
	}

	private static void checkCutMath() {
		// Detected cuts at 0/out-of-range are ignored; cuts closer than min are merged
		check(AutoCutVideoNode.computeCutFrames(Arrays.asList(0, 10, 12, 40, 500), 100, 5, 0).equals(Arrays.asList(10, 40)), "min merge");
		// A short final scene merges back into the previous one
		check(AutoCutVideoNode.computeCutFrames(Arrays.asList(30, 98), 100, 5, 0).equals(Arrays.asList(30)), "short tail");
		// Long scenes are split into chunks no longer than max
		check(AutoCutVideoNode.computeCutFrames(Arrays.asList(30), 100, 1, 25).equals(Arrays.asList(25, 30, 55, 80)), "max split");
		check(AutoCutVideoNode.computeCutFrames(new ArrayList<>(), 100, 30, 0).isEmpty(), "no cuts");
		// Zero minimum still yields strictly increasing cuts
		check(AutoCutVideoNode.computeCutFrames(Arrays.asList(5, 5, 6), 10, 0, 0).equals(Arrays.asList(5, 6)), "distinct cuts");
	}

	private static File[] cutAndVerify(File src, File outDir, double maxSceneSeconds, int sourceFrames) throws Exception {
		AutoCutVideoNode node = new AutoCutVideoNode(new Graph());
		node.getAttribute("video").setValue(src.getAbsolutePath());
		node.getAttribute("outputDir").setValue(outDir);
		node.getAttribute("maxSceneSeconds").setValue(maxSceneSeconds);
		node.execute();
		check(node.getAttribute("error").getValue() == null, "node error: " + node.getAttribute("error").getValue());
		File[] scenes = (File[]) node.getAttribute("scenes").getValue();
		JSONArray meta = new JSONArray((String) node.getAttribute("scenesMetadata").getValue());
		check(meta.length() == scenes.length, "one metadata entry per scene");

		int sum = 0;
		int expectedStart = 0;
		for (int i = 0; i < scenes.length; i++) {
			int frames = frameCount(scenes[i]);
			check(meta.getJSONObject(i).getInt("startFrame") == expectedStart, "scenes must be contiguous");
			check(meta.getJSONObject(i).getInt("frameCount") == frames, "metadata frameCount for scene " + (i + 1));
			expectedStart = meta.getJSONObject(i).getInt("endFrame");
			sum += frames;
		}
		check(sum == sourceFrames, "scene frames " + sum + " != source " + sourceFrames);
		check(expectedStart == sourceFrames, "last scene must end at the final frame");

		// Restitch and compare
		File list = new File(outDir, "list.txt");
		StringBuilder sb = new StringBuilder();
		for (File f : scenes) sb.append("file '").append(f.getAbsolutePath()).append("'\n");
		Files.writeString(list.toPath(), sb.toString());
		File joined = new File(outDir, "joined.mp4");
		run(FFmpegUtil.getFFmpegPath(), "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", list.getAbsolutePath(),
				"-c", "copy", joined.getAbsolutePath());
		check(frameCount(joined) == sourceFrames, "restitched frame count " + frameCount(joined));
		return scenes;
	}

	/** Decoded frame count of the first video stream. */
	private static int frameCount(File f) throws Exception {
		return Integer.parseInt(run(FFmpegUtil.getFFprobePath(), "-v", "error", "-select_streams", "v:0", "-count_frames",
				"-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", f.getAbsolutePath()).trim());
	}

	/** Average colour of frame n as hex RGB, rounded to tolerate re-encoding. */
	private static String pixel(File f, int n) throws Exception {
		byte[] rgb = runBytes(FFmpegUtil.getFFmpegPath(), "-v", "error", "-i", f.getAbsolutePath(),
				"-vf", "select='eq(n," + n + ")',scale=1:1,format=rgb24", "-frames:v", "1", "-f", "rawvideo", "-");
		check(rgb.length == 3, "pixel read failed for frame " + n + " of " + f.getName());
		return (rgb[0] & 0xc0) + "," + (rgb[1] & 0xc0) + "," + (rgb[2] & 0xc0);
	}

	private static String run(String... cmd) throws Exception {
		return new String(runBytes(cmd), StandardCharsets.UTF_8);
	}

	private static byte[] runBytes(String... cmd) throws Exception {
		Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (InputStream in = p.getInputStream()) {
			in.transferTo(out);
		}
		if (p.waitFor() != 0) throw new IOException("command failed: " + String.join(" ", cmd));
		return out.toByteArray();
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
