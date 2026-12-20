package com.loom.wanai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.jinteractive.media.Video;
import com.loom.ModelStorage;

/** Compatibility for saved WanAiText2VideoNode graphs using an existing Wan2.1 installation. */
public final class WanAI {
	private static final Map<String, String> MODELS = Map.of(
			"t2v-14B", "Wan-AI/Wan2.1-T2V-14B",
			"t2v-1.3B", "Wan-AI/Wan2.1-T2V-1.3B");

	private WanAI() {}

	public static Video text2video(String modelType, String prompt, String resolution) throws IOException {
		if (modelType == null || !MODELS.containsKey(modelType)) {
			throw new IllegalArgumentException("Expected t2v-14B or t2v-1.3B");
		}
		Path root = Path.of(System.getProperty("user.home"), "WanAI_models");
		Path repo = root.resolve("Wan2.1");
		Path script = repo.resolve("generate.py");
		if (!Files.isRegularFile(script)) throw new IOException("Wan2.1 script missing at " + script);

		Path model = root.resolve(modelType);
		if (!Files.isRegularFile(model.resolve("config.json"))) {
			run(root, "huggingface-cli", "download", MODELS.get(modelType), "--local-dir", model.toString());
		}
		Path output = repo.resolve(UUID.randomUUID() + ".mp4");
		run(repo, "python", script.toString(), "--task", modelType, "--size", resolution,
				"--ckpt_dir", model.toString(), "--prompt", prompt, "--save_file", output.toString(),
				"--sample_steps", "50", "--offload_model", "True", "--t5_cpu", "--sample_shift", "8",
				"--sample_guide_scale", "6");
		if (!Files.isRegularFile(output)) throw new IOException("Wan2.1 produced no output");
		return Video.loadFromFile(output.toString());
	}

	private static void run(Path folder, String... args) throws IOException {
		String conda = System.getenv().getOrDefault("CONDA_EXE", "conda");
		List<String> command = new ArrayList<>(List.of(conda, "run", "-n", "wan_env"));
		command.addAll(List.of(args));
		ProcessBuilder builder = new ProcessBuilder(command).directory(folder.toFile());
		ModelStorage.configure(builder);
		Process process = builder.redirectOutput(ProcessBuilder.Redirect.INHERIT)
				.redirectError(ProcessBuilder.Redirect.INHERIT).start();
		try {
			process.getOutputStream().close();
			if (!process.waitFor(2, TimeUnit.HOURS)) throw new IOException("Wan2.1 timed out");
			if (process.exitValue() != 0) throw new IOException(args[0] + " exited with code " + process.exitValue());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Wan2.1 cancelled", e);
		} finally {
			if (process.isAlive()) {
				process.descendants().forEach(ProcessHandle::destroyForcibly);
				process.destroyForcibly();
			}
		}
	}
}
