package com.loom.localmodels;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.json.JSONException;
import org.json.JSONObject;

import com.loom.NeuDistribution;

/**
 * How much memory each model needs. Disk size is only a first guess: the working
 * memory on top depends on the model and its settings. Once a server reports the
 * real figure it is remembered across restarts, so estimates sharpen with use.
 */
final class ModelFootprints {
	private static final long OVERHEAD_BYTES = 256L * 1024L * 1024L;
	private static final double DISK_MULTIPLIER = 1.1;
	/** Rewriting the file is only worth it when the figure really moved. */
	private static final double REMEMBER_CHANGE = 0.05;

	private record Footprint(long diskBytes, long memoryBytes) {
	}

	private final Map<String, Footprint> measured = new ConcurrentHashMap<>();
	private final Path file;

	ModelFootprints(Path file) {
		this.file = file;
		if (file != null) {
			read();
		}
	}

	static ModelFootprints inAppData() {
		return new ModelFootprints(NeuDistribution.dataDirectory("local-models").resolve("footprints.json"));
	}

	static long estimate(long diskBytes) {
		return diskBytes < 0 ? -1 : (long) (diskBytes * DISK_MULTIPLIER) + OVERHEAD_BYTES;
	}

	static long diskSizeFor(long memoryBytes) {
		return Math.max(0, (long) ((memoryBytes - OVERHEAD_BYTES) / DISK_MULTIPLIER));
	}

	/** The memory to plan for, or -1 when nothing is known about the model. */
	long required(LocalModel model) {
		if (model.memoryBytes() > 0) {
			return model.memoryBytes();
		}
		Footprint footprint = measured.get(model.ref());
		// A different size on disk means the model was replaced.
		if (footprint != null && footprint.diskBytes() == model.diskBytes()) {
			return footprint.memoryBytes();
		}
		return estimate(model.diskBytes());
	}

	/** True when {@link #required} is what the server reported, not a guess. */
	boolean isMeasured(LocalModel model) {
		Footprint footprint = measured.get(model.ref());
		return model.memoryBytes() > 0 || (footprint != null && footprint.diskBytes() == model.diskBytes());
	}

	void remember(LocalModel model) {
		if (model.memoryBytes() <= 0 || model.diskBytes() < 0) {
			return;
		}
		Footprint previous = measured.get(model.ref());
		boolean sameModel = previous != null && previous.diskBytes() == model.diskBytes();
		if (sameModel && Math
				.abs(previous.memoryBytes() - model.memoryBytes()) <= previous.memoryBytes() * REMEMBER_CHANGE) {
			return;
		}
		// A worker settles below its peak once loaded, and the peak is what has to fit.
		if (sameModel && NeuModelsBackend.ID.equals(model.backend()) && model.memoryBytes() < previous.memoryBytes()) {
			return;
		}
		measured.put(model.ref(), new Footprint(model.diskBytes(), model.memoryBytes()));
		write();
	}

	private void read() {
		try {
			if (!Files.isRegularFile(file)) {
				return;
			}
			JSONObject json = new JSONObject(Files.readString(file, StandardCharsets.UTF_8));
			for (String ref : json.keySet()) {
				JSONObject entry = json.getJSONObject(ref);
				measured.put(ref, new Footprint(entry.getLong("disk"), entry.getLong("memory")));
			}
		} catch (IOException | JSONException e) {
			// These are only hints; a bad file costs one round of estimates.
			System.err.println("[LocalModels] Ignoring " + file + ": " + e.getMessage());
		}
	}

	private void write() {
		if (file == null) {
			return;
		}
		JSONObject json = new JSONObject();
		measured.forEach((ref, footprint) -> json.put(ref,
				new JSONObject().put("disk", footprint.diskBytes()).put("memory", footprint.memoryBytes())));
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, json.toString(2), StandardCharsets.UTF_8);
		} catch (IOException e) {
			System.err.println("[LocalModels] Could not save " + file + ": " + e.getMessage());
		}
	}
}
