package com.neoloom.main;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.neoloom.main.NativeBuildService.HostPlatform;
import com.neoloom.main.NativeBuildService.ProgressListener;
import com.neoloom.main.NativeBuildService.TargetAvailability;
import com.neoloom.project.ContainerSettings;
import com.neoloom.project.NeuProject;

/**
 * Packages a project as an OCI container image that runs anywhere a container
 * runtime does (a server, Kubernetes, a cloud run service).
 *
 * <p>
 * The build always writes a self-contained build context to
 * {@code bin/container/} — a Dockerfile, the runnable JAR and the project's
 * files — so the image can be rebuilt by CI or on another machine with a plain
 * {@code docker build}. When Docker or Podman is available it also builds the
 * image, and optionally saves it as a {@code .tar} archive that
 * {@code docker load} can import on a machine without registry access.
 */
public final class ContainerImageBuilder {
	/** Folders never copied into the image. */
	private static final Set<String> EXCLUDED = Set.of(".git", NeuProject.BIN_DIR, ".idea", ".vscode", "node_modules",
			".DS_Store", "Thumbs.db");
	private static final String APP_USER = "10001";

	public record Engine(String name, Path executable, String version) {
	}

	public record Result(Path context, String imageReference, Path archive, boolean imageBuilt, String note) {
		public List<Path> artifacts() {
			List<Path> artifacts = new ArrayList<>();
			if (archive != null) {
				artifacts.add(archive);
			}
			artifacts.add(context.resolve("Dockerfile"));
			return artifacts;
		}
	}

	private ContainerImageBuilder() {
	}

	// Engine discovery

	/** The container engine to use, or null when none is installed and running. */
	public static Engine findEngine(ContainerSettings.Engine preference) {
		List<String> order = switch (preference) {
		case DOCKER -> List.of("docker");
		case PODMAN -> List.of("podman");
		default -> List.of("docker", "podman");
		};
		for (String name : order) {
			Path executable = name.equals("docker") ? NativeBuildService.findDockerExecutable()
					: findPodman();
			if (executable == null) {
				continue;
			}
			String version = capture(List.of(executable.toString(), "version", "--format",
					name.equals("docker") ? "{{.Server.Version}}" : "{{.Client.Version}}"), Duration.ofSeconds(12));
			if (version != null && !version.isBlank()) {
				return new Engine(name, executable, version.strip());
			}
		}
		return null;
	}

	private static Path findPodman() {
		Path podman = NativeBuildService.findExecutable(
				HostPlatform.current() == HostPlatform.WINDOWS ? "podman.exe" : "podman");
		if (podman != null) {
			return podman;
		}
		for (String candidate : List.of("/opt/homebrew/bin/podman", "/usr/local/bin/podman",
				"/opt/podman/bin/podman")) {
			Path path = Path.of(candidate);
			if (Files.isExecutable(path)) {
				return path;
			}
		}
		return null;
	}

	/** What the build window shows for the container target. */
	public static TargetAvailability availability(ContainerSettings.Engine preference) {
		Engine engine = findEngine(preference == null ? ContainerSettings.Engine.AUTO : preference);
		if (engine == null) {
			return new TargetAvailability(true,
					"No Docker/Podman running: writes a ready-to-build context to bin/container");
		}
		return new TargetAvailability(true, "Builds an OCI image with " + engine.name() + " " + engine.version());
	}

	// Build

	/**
	 * Builds the container for {@code project} around the already-built runnable
	 * {@code jar}.
	 */
	public static Result build(NeuProject project, Path jar, BuildSettings settings, ProgressListener listener)
			throws Exception {
		ContainerSettings container = project.container();
		String problem = container.validate();
		if (problem != null) {
			throw new IllegalArgumentException(problem + " Fix it in Project Settings → Container.");
		}
		boolean installPython = needsPython(jar, container);
		Path bin = project.binDir().toPath().toAbsolutePath().normalize();
		Path context = bin.resolve("container");
		progress(listener, "Preparing container build context", 0.62f);
		deleteTree(context, bin);
		Files.createDirectories(context);
		Files.copy(jar, context.resolve("app.jar"), StandardCopyOption.REPLACE_EXISTING);
		copyProject(project.root().toPath(), context.resolve("project"));
		Files.writeString(context.resolve("Dockerfile"), dockerfile(project, settings, container, installPython),
				StandardCharsets.UTF_8);
		Files.writeString(context.resolve(".dockerignore"), "**/.DS_Store\n**/Thumbs.db\n", StandardCharsets.UTF_8);

		String image = container.resolvedImage(project.slug());
		String tag = container.resolvedTag(settings.appVersion());
		String reference = image + ":" + tag;
		Files.writeString(context.resolve("README.txt"), readme(project, reference), StandardCharsets.UTF_8);

		Engine engine = findEngine(container.engine());
		if (engine == null) {
			progress(listener, "Container context written (no container engine available)", 0.95f);
			return new Result(context, reference, null, false,
					"Docker or Podman was not found or is not running, so the image was not built.\n"
							+ "The build context is ready: run `docker build -t " + reference + " .` in "
							+ context);
		}

		progress(listener, "Building image " + reference + " with " + engine.name(), 0.68f);
		List<String> command = new ArrayList<>(List.of(engine.executable().toString(), "build", "-t", reference));
		if (!tag.equals("latest")) {
			command.add("-t");
			command.add(image + ":latest");
		}
		if (!container.platform().isBlank()) {
			command.add("--platform");
			command.add(container.platform());
		}
		command.add(".");
		run(command, context, listener, 0.68f, 0.9f);

		Path archive = null;
		if (container.saveArchive()) {
			archive = bin.resolve(image.replaceAll("[^A-Za-z0-9._-]", "_") + "-" + tag + ".tar");
			progress(listener, "Saving image archive " + archive.getFileName(), 0.92f);
			Files.deleteIfExists(archive);
			run(List.of(engine.executable().toString(), "save", "-o", archive.toString(), reference), context,
					listener, 0.92f, 0.98f);
		}
		progress(listener, "Container image ready", 1f);
		return new Result(context, reference, archive, true, "");
	}

	static boolean needsPython(Path jar, ContainerSettings container) throws IOException {
		boolean installPython = false;
		try (var archive = new java.util.jar.JarFile(jar.toFile())) {
			if (archive.getEntry("neu-models/release.json") != null) {
				boolean portable = archive.stream().anyMatch(entry -> entry.getName().startsWith("neu-models/python/"));
				installPython = !portable && ContainerSettings.DEFAULT_BASE_IMAGE.equals(container.baseImage());
				String platform = com.loom.modelmodules.ModelRelease.platform().replace("linux-", "linux/").replace("x64", "amd64");
				if (portable && !container.platform().isBlank() && !container.platform().equals(platform))
					throw new IOException("Bundled Python requires the container platform " + platform);
			}
		}
		return installPython;
	}

	static String dockerfile(NeuProject project, BuildSettings settings, ContainerSettings container) {
		return dockerfile(project, settings, container, false);
	}

	static String dockerfile(NeuProject project, BuildSettings settings, ContainerSettings container, boolean installPython) {
		StringBuilder file = new StringBuilder();
		file.append("# Generated by Neu ").append(Neu.version).append(" for project \"")
				.append(oneLine(project.name())).append("\".\n");
		file.append("# Rebuild with: docker build -t ").append(container.resolvedImage(project.slug())).append(':')
				.append(container.resolvedTag(settings.appVersion())).append(" .\n");
		file.append("FROM ").append(container.baseImage()).append("\n\n");
		if (installPython) file.append("RUN apt-get update && apt-get install -y --no-install-recommends python3 python3-venv python3-pip ca-certificates && rm -rf /var/lib/apt/lists/*\n\n");
		file.append("LABEL org.opencontainers.image.title=").append(quote(project.name())).append(" \\\n");
		file.append("      org.opencontainers.image.version=").append(quote(settings.appVersion())).append(" \\\n");
		file.append("      org.opencontainers.image.vendor=").append(quote(settings.vendor())).append(" \\\n");
		file.append("      org.opencontainers.image.description=")
				.append(quote(project.description().isBlank() ? settings.description() : project.description()))
				.append("\n\n");
		file.append("WORKDIR /app\n");
		file.append("ENV HOME=/app/home \\\n");
		file.append("    NEU_PROJECT_ROOT=/app \\\n");
		file.append("    NEU_PROJECT_MAIN=").append(quote(project.main())).append("\n");
		for (Map.Entry<String, String> entry : container.envEntries().entrySet()) {
			file.append("ENV ").append(entry.getKey()).append('=').append(quote(entry.getValue())).append('\n');
		}
		file.append('\n');
		file.append("COPY project/ /app/\n");
		file.append("COPY app.jar /app/app.jar\n");
		// Group 0 with group permissions keeps the image runnable under arbitrary UIDs (OpenShift)
		file.append("RUN mkdir -p /app/home && chown -R ").append(APP_USER).append(":0 /app && chmod -R g=u /app\n");
		file.append("USER ").append(APP_USER).append("\n\n");
		for (String port : container.portList()) {
			file.append("EXPOSE ").append(port).append('\n');
		}
		file.append("ENTRYPOINT [\"java\", \"-Dneu.http.bind=0.0.0.0\"");
		for (String option : splitOptions(settings.javaOptions())) {
			file.append(", ").append(quote(option));
		}
		file.append(", \"-Djava.awt.headless=true\", \"-Duser.home=/app/home\", \"-jar\", \"/app/app.jar\"]\n");
		return file.toString();
	}

	private static String readme(NeuProject project, String reference) {
		return String.join("\n", "Container build context for the Neu project \"" + project.name() + "\".", "",
				"Build:   docker build -t " + reference + " .", "Run:     docker run --rm " + reference,
				"Archive: docker save -o image.tar " + reference + "   (load elsewhere with: docker load -i image.tar)",
				"", "The image runs src graphs headless; graphs with UI windows need a desktop build instead.",
				"The project's res/ folder is at /app/res; graphs reach its files as res/<file>.",
				"Mount a volume there (-v ./res:/app/res) to swap resources without rebuilding.", "");
	}

	private static List<String> splitOptions(String options) {
		List<String> list = new ArrayList<>();
		if (options == null) {
			return list;
		}
		for (String part : options.trim().split("\\s+")) {
			if (!part.isBlank()) {
				list.add(part);
			}
		}
		return list;
	}

	private static String quote(String value) {
		String text = oneLine(value == null ? "" : value);
		return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
	}

	private static String oneLine(String value) {
		return value.replaceAll("[\\r\\n]+", " ").strip();
	}

	private static void copyProject(Path source, Path target) throws IOException {
		Files.walkFileTree(source, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
				if (!dir.equals(source) && EXCLUDED.contains(dir.getFileName().toString())) {
					return FileVisitResult.SKIP_SUBTREE;
				}
				Files.createDirectories(target.resolve(source.relativize(dir).toString()));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
				String name = file.getFileName().toString();
				if (!EXCLUDED.contains(name) && attrs.isRegularFile()) {
					Files.copy(file, target.resolve(source.relativize(file).toString()),
							StandardCopyOption.REPLACE_EXISTING);
				}
				return FileVisitResult.CONTINUE;
			}
		});
	}

	private static void deleteTree(Path path, Path expectedParent) throws IOException {
		Path normalized = path.toAbsolutePath().normalize();
		if (!normalized.startsWith(expectedParent) || normalized.equals(expectedParent)) {
			throw new IOException("Refusing to clean an unsafe build path: " + normalized);
		}
		if (!Files.exists(normalized)) {
			return;
		}
		try (Stream<Path> walk = Files.walk(normalized)) {
			for (Path entry : walk.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(entry);
			}
		}
	}

	private static void run(List<String> command, Path directory, ProgressListener listener, float from, float to)
			throws IOException, InterruptedException {
		ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile());
		NativeBuildService.configureProcessEnvironment(builder, command);
		builder.environment().put("DOCKER_CLI_HINTS", "false");
		builder.redirectErrorStream(true);
		Process process = builder.start();
		process.getOutputStream().close();
		StringBuilder output = new StringBuilder();
		int lines = 0;
		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				output.append(line).append('\n');
				lines++;
				// Creep toward the end of this step; image builds don't report real progress
				float progress = from + (to - from) * (1f - (float) Math.exp(-lines / 40f));
				progress(listener, line, progress);
			}
		}
		int exit = process.waitFor();
		if (exit != 0) {
			String text = output.toString();
			if (text.length() > 8000) {
				text = "…\n" + text.substring(text.length() - 8000);
			}
			throw new IOException(new File(command.get(0)).getName() + " " + command.get(1)
					+ " failed (exit " + exit + "):\n\n" + text);
		}
	}

	private static String capture(List<String> command, Duration timeout) {
		try {
			ProcessBuilder builder = new ProcessBuilder(command);
			NativeBuildService.configureProcessEnvironment(builder, command);
			builder.redirectErrorStream(false);
			builder.redirectError(ProcessBuilder.Redirect.DISCARD);
			Process process = builder.start();
			process.getOutputStream().close();
			byte[] out = process.getInputStream().readAllBytes();
			if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
				process.destroyForcibly();
				return null;
			}
			return process.exitValue() == 0 ? new String(out, StandardCharsets.UTF_8) : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static void progress(ProgressListener listener, String message, float value) {
		if (listener != null) {
			listener.update(message, value);
		}
	}
}
