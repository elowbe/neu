package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class DepthApplicationVideoNode extends Node {
    {
        nodeDescription = "Applies the Depth Application image node's depth-based displacement to corresponding color/depth video frames, rasterizing on the GPU through Vulkan (or in parallel on the CPU when Vulkan is unavailable), and returns a new Video with the color video's audio and timing. Frames are streamed into a lossless, file-backed Video, so memory use does not grow with video length. Requires matching frame counts.";
    }

	Video lastVideo, lastDepth, lastOutput;
	public DepthApplicationVideoNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Video.class, "color-video", IOState.INPUT, true));
		addAttribute(new Attribute(this, Video.class, "depth-video", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "tilt-x", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "tilt-y", IOState.INPUT, true));
		addAttribute(new Attribute(this, Video.class, "output-video", IOState.OUTPUT, false));
	}
	@Override
	public void onGraphReset() {
		super.onGraphReset();
		if(lastVideo != null) {
			lastVideo.dispose();
		}
		if(lastDepth != null) {
			lastDepth.dispose();
		}
		if(lastOutput != null) {
			// The output owns its temp file; disposing deletes it once no clone remains.
			lastOutput.dispose();
		}
		setAttribute("output-video", null);
	}

	@Override
	public void execute() {
		try {
			Video colorVideo = (Video) getAttribute("color-video").getValue();
			Video depthVideo = (Video) getAttribute("depth-video").getValue();
			lastVideo = colorVideo;
			lastDepth = depthVideo;
			double tiltX = ((Number) getAttribute("tilt-x").getValue()).doubleValue();
			double tiltY = ((Number) getAttribute("tilt-y").getValue()).doubleValue();

			validateInputs(colorVideo, depthVideo);

			Video outputVideo = processFrames(colorVideo, depthVideo, tiltX, tiltY);
			lastOutput = outputVideo;
			setAttribute("output-video", outputVideo);
			setAttribute("error", null);

		} catch (OutOfMemoryError e) {
			// Working memory is checked up front; this only happens if something
			// else exhausted the heap meanwhile. Report it rather than kill the thread.
			setError("Not enough memory to process video: " + e.getMessage());
		} catch (Exception e) {
			setError("Error processing video: " + e.getMessage());
		}
	}

	private void validateInputs(Video colorVideo, Video depthVideo) {
		if (colorVideo == null || depthVideo == null) {
			throw new IllegalArgumentException("Both color and depth videos must be provided");
		}

		if (colorVideo.getFrameCount() != depthVideo.getFrameCount()) {
			throw new IllegalArgumentException(
					"Color and depth videos must have the same number of frames: depth frames: "
							+ depthVideo.getFrameCount() + ", color frames: " + colorVideo.getFrameCount());
		}
		if (colorVideo.getFrameCount() == 0) {
			throw new IllegalArgumentException("Videos have no frames");
		}
	}

	/**
	 * Streams frames: both inputs are decoded in order (one decoder each, never
	 * per-frame seeks), a bounded window of frames renders in parallel (GPU
	 * rasterization when available), and results are encoded in source order.
	 * Output pixels match the image node either way, and the lossless encoding
	 * keeps them exact.
	 */
	private Video processFrames(Video colorVideo, Video depthVideo, double tiltX, double tiltY) throws Exception {
		int width = colorVideo.getWidth(), height = colorVideo.getHeight();
		int frameCount = colorVideo.getFrameCount();
		long perFrame = workingBytes(width, height, depthVideo.getWidth(), depthVideo.getHeight());
		VideoStreaming.requireHeap(perFrame + VideoStreaming.Encoder.heapBytes(width, height),
				"a " + width + "x" + height + " depth frame");
		int window = (int) Math.max(1, Math.min(Runtime.getRuntime().availableProcessors(),
				VideoStreaming.freeHeap(0) / 2 / perFrame));

		DepthApplicationVulkan gpu = DepthApplicationVulkan.shared();
		ArrayDeque<CompletableFuture<int[]>> inFlight = new ArrayDeque<>();
		try (VideoStreaming.Encoder encoder = new VideoStreaming.Encoder(width, height, colorVideo.getFrameRate(),
				colorVideo, VideoStreaming.Profile.LOSSLESS);
				VideoStreaming.FrameCursor colors = new VideoStreaming.FrameCursor(colorVideo);
				VideoStreaming.FrameCursor depths = new VideoStreaming.FrameCursor(depthVideo)) {
			for (int i = 0; i < frameCount; i++) {
				BufferedImage color = colors.frameAt(i);
				BufferedImage depth = depths.frameAt(i);
				inFlight.add(CompletableFuture.supplyAsync(
						() -> DepthApplicationSupport.applyPixels(color, depth, tiltX, tiltY, gpu)));
				if (inFlight.size() >= window) {
					encoder.writeRgb(result(inFlight.poll()));
				}
			}
			while (!inFlight.isEmpty()) {
				encoder.writeRgb(result(inFlight.poll()));
			}
			return encoder.finish();
		} finally {
			inFlight.forEach(f -> f.cancel(false));
			if (gpu != null) {
				gpu.trim();
			}
		}
	}

	/** A rendered frame, rethrowing a rendering failure as itself. */
	private static int[] result(CompletableFuture<int[]> frame) {
		try {
			return frame.join();
		} catch (CompletionException e) {
			if (e.getCause() instanceof RuntimeException cause) {
				throw cause;
			}
			if (e.getCause() instanceof Error cause) {
				throw cause;
			}
			throw e;
		}
	}

	/**
	 * Heap one in-flight frame needs: decoded color and depth frames, the mesh
	 * (vertex x/y, depth, color), raster output, CPU z-buffer and result.
	 */
	private static long workingBytes(int width, int height, int depthWidth, int depthHeight) {
		long colorPixels = (long) width * height, depthPixels = (long) depthWidth * depthHeight;
		return colorPixels * (3 + 4 * 7) + depthPixels * (3 + 4);
	}

	private void setError(String errorMessage) {
		getAttribute("output-video").setValue(null);
		getAttribute("error").setValue(errorMessage);
	}
}
