package com.loom;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.Env;

/**
 * Talks to Anthropic and OpenAI through the locally installed Claude Code CLI
 * ({@code claude}) and Codex CLI ({@code codex}) instead of their HTTP APIs.
 * <p>
 * Both CLIs carry their own logged-in session, so nothing here reads or sends an
 * API key. Any {@code ANTHROPIC_API_KEY} / {@code OPENAI_API_KEY} that happens to
 * be in the environment is stripped from the child process so the CLI is forced
 * onto the interactive login rather than silently falling back to billing a key.
 */
public class CliChatUtil {

	public enum Provider {
		CLAUDE, CODEX
	}

	/** Preferred image editor, independent of the Codex conversation model. */
	public static final String DEFAULT_IMAGE_EDIT_MODEL = "gpt-image-2.5-sunburst";
	public static final List<String> IMAGE_EDIT_MODEL_OPTIONS = List.of(DEFAULT_IMAGE_EDIT_MODEL,
			"gpt-image-2.5-flare", "auto");

	/** Environment variable Claude Code reads its config, login and history from. */
	public static final String CLAUDE_CONFIG_DIR_ENV = "CLAUDE_CONFIG_DIR";
	/**
	 * {@link com.loom.graph.Graph#runContext} key holding the CLAUDE_CONFIG_DIR a
	 * host application wants Claude nodes in that graph to use.
	 */
	public static final String CLAUDE_CONFIG_DIR_CONTEXT = "claude.configDir";

	/** Seconds a single CLI turn may run before it is killed. */
	private static final long DEFAULT_TIMEOUT_SECONDS = 900;

	private static final Map<String, String> EXECUTABLE_CACHE = new ConcurrentHashMap<>();

	private CliChatUtil() {
	}

	// ------------------------------------------------------------------
	// Public entry point
	// ------------------------------------------------------------------

	/**
	 * Runs one chat turn through the provider's CLI.
	 *
	 * @param provider        which CLI to drive
	 * @param model           model name; blank falls back to the CLI default
	 * @param system          system prompt, may be null
	 * @param chatlog         prior conversation as {role, content} objects, may be
	 *                        null
	 * @param message         the user message for this turn
	 * @param reasoningEffort provider-supported effort or a legacy alias, may be
	 *                        null
	 * @param onDelta         receives incremental text as it arrives, may be null
	 * @return the assistant's final message
	 */
	public static String send(Provider provider, String model, String system, JSONArray chatlog, String message,
			String reasoningEffort, Consumer<String> onDelta) throws Exception {
		return send(provider, model, system, chatlog, message, reasoningEffort, null, onDelta);
	}

	/**
	 * Same as {@link #send(Provider, String, String, JSONArray, String, String, Consumer)}
	 * but runs Claude Code against {@code claudeConfigDir} (its CLAUDE_CONFIG_DIR).
	 * Blank keeps the CLI's own default. Ignored for Codex.
	 */
	public static String send(Provider provider, String model, String system, JSONArray chatlog, String message,
			String reasoningEffort, String claudeConfigDir, Consumer<String> onDelta) throws Exception {
		String prompt = buildPrompt(chatlog, message);
		if (provider == Provider.CLAUDE) {
			return sendViaClaude(model, system, prompt, reasoningEffort, claudeEnvironment(claudeConfigDir), onDelta);
		}
		return sendViaCodex(model, system, prompt, reasoningEffort, onDelta);
	}

	/**
	 * Child environment entries that point Claude Code at {@code configDir}. Empty
	 * when the directory is blank, so the CLI falls back to its usual location.
	 *
	 * @throws IOException if a directory was given but does not exist
	 */
	public static Map<String, String> claudeEnvironment(String configDir) throws IOException {
		if (configDir == null || configDir.isBlank()) {
			return Map.of();
		}
		File directory = new File(configDir.trim()).getAbsoluteFile();
		if (!directory.isDirectory()) {
			throw new IOException("Claude config directory does not exist: " + directory
					+ ". Run `CLAUDE_CONFIG_DIR=\"" + directory + "\" claude` once to create it and log in.");
		}
		return Map.of(CLAUDE_CONFIG_DIR_ENV, directory.getPath());
	}

	/** Result of a Codex-backed image-edit turn. */
	public static final class ImageEditResult {
		private final BufferedImage image;
		private final String message;

		private ImageEditResult(BufferedImage image, String message) {
			this.image = image;
			this.message = message;
		}

		public BufferedImage getImage() {
			return image;
		}

		public String getMessage() {
			return message;
		}
	}

	/** Result of a Codex-backed image-generation turn. */
	public static final class ImageGenerationResult {
		private final BufferedImage image;
		private final String message;

		private ImageGenerationResult(BufferedImage image, String message) {
			this.image = image;
			this.message = message;
		}

		public BufferedImage getImage() {
			return image;
		}

		public String getMessage() {
			return message;
		}
	}

	/**
	 * Generates an image with Codex's built-in ImageGen tool. The locally logged-in
	 * Codex session supplies authentication, exactly as it does for
	 * {@link #send(Provider, String, String, JSONArray, String, String, Consumer)}.
	 * No OpenAI API key is read or accepted.
	 *
	 * @param model           Codex orchestration model; blank uses the usual default
	 * @param prompt          requested image
	 * @param reasoningEffort Codex reasoning effort, may be null
	 * @param onDelta         receives Codex status text, may be null
	 */
	public static ImageGenerationResult generateImageViaCodex(String model, String prompt, String reasoningEffort,
			Consumer<String> onDelta) throws Exception {
		if (prompt == null || prompt.isBlank()) {
			throw new IllegalArgumentException("An image prompt is required.");
		}

		String executable = resolveExecutable("codex", "CODEX_CLI_PATH");
		Path taskDirectory = Files.createTempDirectory("neu-codex-image-generation-");
		Path outputPath = taskDirectory.resolve("output.png");
		Path lastMessage = taskDirectory.resolve("last-message.txt");

		try {
			List<String> command = new ArrayList<>();
			command.add(executable);
			command.add("exec");
			command.add("--json");
			command.add("--skip-git-repo-check");
			command.add("--ephemeral");
			command.add("--color");
			command.add("never");
			command.add("--sandbox");
			command.add("workspace-write");
			command.add("--enable");
			command.add("image_generation");
			command.add("--model");
			command.add(normalizeCodexModel(model));
			String normalizedEffort = normalizeCodexReasoningEffort(reasoningEffort);
			if (normalizedEffort != null) {
				command.add("-c");
				command.add("model_reasoning_effort=\"" + normalizedEffort + "\"");
			}
			command.add("--output-last-message");
			command.add(lastMessage.toAbsolutePath().toString());
			command.add("-");

			CliResult result = run(command, buildImageGenerationPrompt(prompt), onDelta, CliChatUtil::parseCodexLine,
					taskDirectory.toFile());

			String finalText = Files.isRegularFile(lastMessage)
					? Files.readString(lastMessage, StandardCharsets.UTF_8).trim()
					: result.text;
			if (result.exitCode != 0) {
				throw new IOException("codex CLI exited with " + result.exitCode + ": " + firstLine(result.stderr));
			}
			if (!Files.isRegularFile(outputPath)) {
				throw new IOException("Codex finished without saving output.png"
						+ (finalText.isBlank() ? "." : ": " + firstLine(finalText)));
			}

			BufferedImage generatedImage = ImageIO.read(outputPath.toFile());
			if (generatedImage == null) {
				throw new IOException("Codex created output.png, but it is not a readable image.");
			}
			return new ImageGenerationResult(generatedImage, finalText);
		} finally {
			deleteTreeQuietly(taskDirectory);
		}
	}

	private static String buildImageGenerationPrompt(String prompt) {
		return """
				Use the installed imagegen skill and the built-in image_gen tool to generate a new image.
				Generate a bitmap from the request; do not merely describe the image.
				Do not use an OpenAI API key or the fallback image API script.
				After image_gen finishes, copy the selected generated image into the current working directory as output.png.
				You may overwrite output.png. Verify that output.png exists and is a readable image before finishing.
				Do not create or change any other project files.
				When the file has been verified, make the final response exactly: Image generation complete.

				Image request:
				""" + prompt;
	}

	/**
	 * Edits an image with Codex's built-in ImageGen tool. The locally logged-in
	 * Codex session supplies authentication, exactly as it does for
	 * {@link #send(Provider, String, String, JSONArray, String, String, Consumer)}.
	 * No OpenAI API key is read or accepted.
	 *
	 * @param model           Codex orchestration model; blank uses the usual default
	 * @param prompt          requested image edit
	 * @param inputImage      image to edit
	 * @param reasoningEffort Codex reasoning effort, may be null
	 * @param onDelta         receives Codex status text, may be null
	 */
	public static ImageEditResult editImageViaCodex(String model, String prompt, BufferedImage inputImage,
			String reasoningEffort, Consumer<String> onDelta) throws Exception {
		// Preserve automatic model selection for existing callers of this overload.
		return editImageViaCodex(model, "auto", prompt, inputImage, reasoningEffort, onDelta);
	}

	/**
	 * Requests an image editor separately from the Codex orchestration model.
	 * Currently the subscription-backed image_gen tool exposes prompt and image
	 * inputs only, with no image-model selector. Named selections therefore fail
	 * before launching Codex; they must never be passed as its conversation model
	 * or treated as a model-selection instruction inside an image prompt.
	 *
	 * @param imageModel preferred GPT Image model; blank prefers Sunburst, while
	 *                   {@code auto} explicitly accepts Codex's available model
	 */
	public static ImageEditResult editImageViaCodex(String model, String imageModel, String prompt,
			BufferedImage inputImage, String reasoningEffort, Consumer<String> onDelta) throws Exception {
		return editImageViaCodex(model, imageModel, prompt, inputImage == null ? List.of() : List.of(inputImage),
				reasoningEffort, onDelta);
	}

	/**
	 * Edits the first image in {@code inputImages}; any further images are
	 * attached as references (style, subjects, or content to combine into the
	 * edit). Null entries are ignored.
	 *
	 * @param inputImages edit target followed by optional reference images
	 */
	public static ImageEditResult editImageViaCodex(String model, String imageModel, String prompt,
			List<BufferedImage> inputImages, String reasoningEffort, Consumer<String> onDelta) throws Exception {
		List<BufferedImage> images = new ArrayList<>();
		if (inputImages != null) {
			for (BufferedImage image : inputImages) {
				if (image != null) {
					images.add(image);
				}
			}
		}
		if (images.isEmpty()) {
			throw new IllegalArgumentException("An input image is required.");
		}
		if (prompt == null || prompt.isBlank()) {
			throw new IllegalArgumentException("An edit prompt is required.");
		}
		String requestedImageModel = normalizeCodexImageModel(imageModel);
		if (!"auto".equals(requestedImageModel)) {
			throw new UnsupportedOperationException("Cannot select " + requestedImageModel
					+ ": this Codex subscription integration's image_gen tool has no image-model selector. "
					+ "Set imageModel to auto to use Codex's available image model without guaranteeing GPT Image 2.5.");
		}

		String executable = resolveExecutable("codex", "CODEX_CLI_PATH");
		Path taskDirectory = Files.createTempDirectory("neu-codex-image-edit-");
		Path outputPath = taskDirectory.resolve("output.png");
		Path lastMessage = taskDirectory.resolve("last-message.txt");

		try {
			List<Path> inputPaths = new ArrayList<>();
			for (int i = 0; i < images.size(); i++) {
				Path inputPath = taskDirectory.resolve(i == 0 ? "input.png" : "reference-" + i + ".png");
				if (!ImageIO.write(images.get(i), "png", inputPath.toFile())) {
					throw new IOException("No PNG encoder is available for input image " + (i + 1) + ".");
				}
				inputPaths.add(inputPath);
			}

			List<String> command = new ArrayList<>();
			command.add(executable);
			command.add("exec");
			command.add("--json");
			command.add("--skip-git-repo-check");
			command.add("--ephemeral");
			command.add("--color");
			command.add("never");
			command.add("--sandbox");
			command.add("workspace-write");
			command.add("--enable");
			command.add("image_generation");
			command.add("--model");
			command.add(normalizeCodexModel(model));
			String normalizedEffort = normalizeCodexReasoningEffort(reasoningEffort);
			if (normalizedEffort != null) {
				command.add("-c");
				command.add("model_reasoning_effort=\"" + normalizedEffort + "\"");
			}
			for (Path inputPath : inputPaths) {
				command.add("--image");
				command.add(inputPath.toAbsolutePath().toString());
			}
			command.add("--output-last-message");
			command.add(lastMessage.toAbsolutePath().toString());
			command.add("-");

			CliResult result = run(command, buildImageEditPrompt(prompt, images.size()), onDelta, CliChatUtil::parseCodexLine,
					taskDirectory.toFile());

			String finalText = Files.isRegularFile(lastMessage)
					? Files.readString(lastMessage, StandardCharsets.UTF_8).trim()
					: result.text;
			if (result.exitCode != 0) {
				throw new IOException("codex CLI exited with " + result.exitCode + ": " + firstLine(result.stderr));
			}
			if (!Files.isRegularFile(outputPath)) {
				throw new IOException("Codex finished without saving output.png"
						+ (finalText.isBlank() ? "." : ": " + firstLine(finalText)));
			}

			BufferedImage editedImage = ImageIO.read(outputPath.toFile());
			if (editedImage == null) {
				throw new IOException("Codex created output.png, but it is not a readable image.");
			}
			return new ImageEditResult(editedImage, finalText);
		} finally {
			deleteTreeQuietly(taskDirectory);
		}
	}

	static String normalizeCodexImageModel(String imageModel) {
		String value = imageModel == null || imageModel.isBlank() ? DEFAULT_IMAGE_EDIT_MODEL
				: imageModel.trim().toLowerCase(Locale.ROOT);
		value = switch (value) {
		case "sunburst", "gpt-image-2.5" -> DEFAULT_IMAGE_EDIT_MODEL;
		case "flare" -> "gpt-image-2.5-flare";
		default -> value;
		};
		if (!IMAGE_EDIT_MODEL_OPTIONS.contains(value)) {
			throw new IllegalArgumentException("Unknown imageModel '" + imageModel + "'. Choose "
					+ String.join(", ", IMAGE_EDIT_MODEL_OPTIONS) + ". Use model for the Codex conversation model.");
		}
		return value;
	}

	private static String buildImageEditPrompt(String prompt, int imageCount) {
		String target = imageCount <= 1
				? """
						Use the installed imagegen skill and the built-in image_gen tool to edit the attached image.
						Treat the attached image as the edit target. Generate an edited bitmap; do not merely describe the edit.
						"""
				: """
						Use the installed imagegen skill and the built-in image_gen tool to edit the first attached image.
						%d images are attached. The first (input.png) is the edit target; the remaining %d are reference
						images (reference-1.png, reference-2.png, ...) to draw on as the edit request directs.
						Pass the edit target and all reference images to image_gen. Generate an edited bitmap; do not merely describe the edit.
						""".formatted(imageCount, imageCount - 1);
		return target + """
				Do not use an OpenAI API key or the fallback image API script.
				After image_gen finishes, copy the selected generated image into the current working directory as output.png.
				You may overwrite output.png. Verify that output.png exists and is a readable image before finishing.
				Do not create or change any other project files.
				When the file has been verified, make the final response exactly: Image edit complete.

				Edit request:
				""" + prompt;
	}

	/** Values accepted by current Codex inference, with legacy UI aliases mapped. */
	public static String normalizeCodexReasoningEffort(String effort) {
		if (effort == null || effort.isBlank()) {
			return null;
		}
		String value = effort.toLowerCase(Locale.ROOT).trim();
		if (List.of("none", "low", "medium", "high", "xhigh", "max").contains(value)) {
			return value;
		}
		if ("off".equals(value)) {
			return "none";
		}
		if ("minimal".equals(value)) {
			return "low";
		}
		return "medium";
	}

	/** Values accepted by Claude Code's {@code --effort} option. */
	public static String normalizeClaudeReasoningEffort(String effort) {
		if (effort == null || effort.isBlank()) {
			return null;
		}
		String value = effort.toLowerCase(Locale.ROOT).trim();
		if (List.of("low", "medium", "high", "xhigh", "max").contains(value)) {
			return value;
		}
		if ("on".equals(value)) {
			return "medium";
		}
		return "low";
	}

	/**
	 * Maps historical Anthropic model ids onto the family aliases the Claude Code
	 * CLI understands, so graphs saved against retired model names keep working.
	 */
	public static String normalizeClaudeModel(String model) {
		if (model == null || model.isBlank()) {
			return "sonnet";
		}
		String lower = model.toLowerCase(Locale.ROOT).trim();
		if (lower.startsWith("anthropic:")) {
			lower = lower.substring("anthropic:".length());
		}
		// Keep explicit 5.6 selections pinned even when the CLI's family aliases change.
		if (lower.equals("claude-opus-5-6") || lower.equals("claude-sonnet-5-6")) {
			return lower;
		}
		if (lower.contains("fable")) {
			return "fable";
		}
		if (lower.contains("opus")) {
			return "opus";
		}
		if (lower.contains("haiku")) {
			return "haiku";
		}
		if (lower.contains("sonnet")) {
			return "sonnet";
		}
		return lower;
	}

	/**
	 * Maps historical OpenAI model ids onto slugs the Codex CLI still serves.
	 */
	public static String normalizeCodexModel(String model) {
		if (model == null || model.isBlank()) {
			return "gpt-5.6-sol";
		}
		String lower = model.toLowerCase(Locale.ROOT).trim();
		if (lower.startsWith("openai:")) {
			lower = lower.substring("openai:".length());
		}
		// Preserve current Codex slugs before applying historical-model fallbacks.
		if (lower.startsWith("gpt-6-") || lower.startsWith("gpt-6.") || lower.startsWith("gpt-5.4")
				|| lower.startsWith("gpt-5.5") || lower.startsWith("gpt-5.6")) {
			return lower;
		}
		if (lower.contains("nano")) {
			return "gpt-5.6-luna";
		}
		if (lower.contains("mini")) {
			return "gpt-5.6-terra";
		}
		return "gpt-5.6-sol";
	}

	// ------------------------------------------------------------------
	// Claude Code CLI
	// ------------------------------------------------------------------

	private static String sendViaClaude(String model, String system, String prompt, String reasoningEffort,
			Map<String, String> extraEnv, Consumer<String> onDelta) throws Exception {
		String executable = resolveExecutable("claude", "CLAUDE_CLI_PATH");
		boolean hasSystem = system != null && !system.isBlank();
		Path systemFile = null;
		try {
			if (hasSystem) {
				// The system prompt routinely carries the whole node catalog, which is
				// far past the Windows command line limit, so hand it over as a file.
				systemFile = Files.createTempFile("neu-system-prompt", ".txt");
				Files.write(systemFile, system.getBytes(StandardCharsets.UTF_8));
			}

			CliResult result = run(claudeCommand(executable, model, reasoningEffort, systemFile, null), prompt, onDelta,
					CliChatUtil::parseClaudeLine, workingDirectory(), extraEnv);

			// --system-prompt-file is not advertised by every CLI build; fall back to the
			// inline flag when this one does not know it.
			if (hasSystem && result.text.isBlank() && result.stderr.contains("--system-prompt-file")) {
				result = run(claudeCommand(executable, model, reasoningEffort, null, system), prompt, onDelta,
						CliChatUtil::parseClaudeLine, workingDirectory(), extraEnv);
			}

			if (result.text.isBlank() && result.exitCode != 0) {
				throw new IOException("claude CLI exited with " + result.exitCode + ": " + firstLine(result.stderr));
			}
			return result.text;
		} finally {
			deleteQuietly(systemFile);
		}
	}

	/**
	 * Builds the claude invocation. Exactly one of {@code systemFile} and
	 * {@code inlineSystem} may be set.
	 */
	private static List<String> claudeCommand(String executable, String model, String reasoningEffort, Path systemFile,
			String inlineSystem) {
		List<String> command = new ArrayList<>();
		command.add(executable);
		command.add("--print");
		command.add("--model");
		command.add(normalizeClaudeModel(model));
		String normalizedEffort = normalizeClaudeReasoningEffort(reasoningEffort);
		if (normalizedEffort != null) {
			command.add("--effort");
			command.add(normalizedEffort);
		}
		command.add("--output-format");
		command.add("stream-json");
		command.add("--include-partial-messages");
		command.add("--verbose");
		command.add("--no-session-persistence");
		command.add("--disable-slash-commands");
		if (systemFile != null) {
			command.add("--system-prompt-file");
			command.add(systemFile.toAbsolutePath().toString());
		} else if (inlineSystem != null) {
			command.add("--system-prompt");
			command.add(inlineSystem);
		}
		// Variadic, so it goes last: an empty list disables every built-in tool and
		// leaves a plain completion.
		command.add("--tools");
		command.add("");
		return command;
	}

	/**
	 * Pulls text out of one line of {@code --output-format stream-json}. Returns the
	 * new text to emit, or null.
	 */
	private static String parseClaudeLine(JSONObject line, StringBuilder accumulated) {
		String type = line.optString("type");
		if ("stream_event".equals(type)) {
			JSONObject event = line.optJSONObject("event");
			if (event != null && "content_block_delta".equals(event.optString("type"))) {
				JSONObject delta = event.optJSONObject("delta");
				// thinking_delta blocks are deliberately dropped.
				if (delta != null && "text_delta".equals(delta.optString("type"))) {
					return delta.optString("text", null);
				}
			}
			return null;
		}
		if ("result".equals(type)) {
			if (line.optBoolean("is_error", false)) {
				throw new IllegalStateException("claude CLI reported an error: " + line.optString("result"));
			}
			// The result field is authoritative; replace whatever the deltas built up.
			String finalText = line.optString("result", null);
			if (finalText != null) {
				accumulated.setLength(0);
				accumulated.append(finalText);
			}
		}
		return null;
	}

	// ------------------------------------------------------------------
	// Codex CLI
	// ------------------------------------------------------------------

	/** Keep chat runs on the selected model without delegating to other agents. */
	public static void addCodexChatOptions(List<String> command, String model, String reasoningEffort) {
		command.addAll(List.of("--disable", "multi_agent", "--disable", "multi_agent_v2",
				"--model", normalizeCodexModel(model)));
		String effort = normalizeCodexReasoningEffort(reasoningEffort);
		if (effort != null) {
			command.add("-c");
			command.add("model_reasoning_effort=\"" + effort + "\"");
		}
	}

	private static String sendViaCodex(String model, String system, String prompt, String reasoningEffort,
			Consumer<String> onDelta) throws Exception {
		String executable = resolveExecutable("codex", "CODEX_CLI_PATH");
		Path lastMessage = Files.createTempFile("neu-codex-answer", ".txt");
		try {
			List<String> command = new ArrayList<>();
			command.add(executable);
			command.add("exec");
			command.add("--json");
			command.add("--skip-git-repo-check");
			command.add("--ephemeral");
			command.add("--color");
			command.add("never");
			command.add("--sandbox");
			command.add("read-only");
			addCodexChatOptions(command, model, reasoningEffort);
			command.add("--output-last-message");
			command.add(lastMessage.toAbsolutePath().toString());
			// Read the prompt from stdin rather than argv.
			command.add("-");

			// Codex has no system prompt flag, so it is folded into the prompt.
			String fullPrompt = prompt;
			if (system != null && !system.isBlank()) {
				fullPrompt = system + "\n\n" + prompt;
			}

			CliResult result = run(command, fullPrompt, onDelta, CliChatUtil::parseCodexLine);

			String finalText = Files.readString(lastMessage, StandardCharsets.UTF_8).trim();
			if (finalText.isEmpty()) {
				finalText = result.text;
			}
			if (finalText.isBlank() && result.exitCode != 0) {
				throw new IOException("codex CLI exited with " + result.exitCode + ": " + firstLine(result.stderr));
			}
			return finalText;
		} finally {
			deleteQuietly(lastMessage);
		}
	}

	/**
	 * Pulls text out of one line of {@code codex exec --json}. Codex reports whole
	 * messages rather than token deltas, so this emits only the part of an agent
	 * message that has not been seen yet.
	 */
	private static String parseCodexLine(JSONObject line, StringBuilder accumulated) {
		String type = line.optString("type");
		if ("error".equals(type)) {
			throw new IllegalStateException("codex CLI reported an error: " + line.optString("message"));
		}
		if ("turn.failed".equals(type)) {
			JSONObject error = line.optJSONObject("error");
			throw new IllegalStateException(
					"codex CLI turn failed: " + (error == null ? "unknown reason" : error.optString("message")));
		}
		if (!"item.updated".equals(type) && !"item.completed".equals(type)) {
			return null;
		}
		JSONObject item = line.optJSONObject("item");
		if (item == null) {
			return null;
		}
		String itemType = item.optString("item_type", item.optString("type"));
		if (!"agent_message".equals(itemType)) {
			return null;
		}
		String text = item.optString("text", "");
		if (text.length() <= accumulated.length()) {
			return null;
		}
		return text.substring(accumulated.length());
	}

	// ------------------------------------------------------------------
	// Process plumbing
	// ------------------------------------------------------------------

	private interface LineParser {
		/**
		 * @return new text to append and emit, or null if the line carries none
		 */
		String parse(JSONObject line, StringBuilder accumulated);
	}

	private static class CliResult {
		String text = "";
		String stderr = "";
		int exitCode;
	}

	private static CliResult run(List<String> command, String stdin, Consumer<String> onDelta, LineParser parser)
			throws Exception {
		return run(command, stdin, onDelta, parser, workingDirectory());
	}

	private static CliResult run(List<String> command, String stdin, Consumer<String> onDelta, LineParser parser,
			File processDirectory) throws Exception {
		return run(command, stdin, onDelta, parser, processDirectory, Map.of());
	}

	private static CliResult run(List<String> command, String stdin, Consumer<String> onDelta, LineParser parser,
			File processDirectory, Map<String, String> extraEnv) throws Exception {
		ProcessBuilder builder = loggedInCli(command, extraEnv).directory(processDirectory);
		Process process = builder.start();

		// System prompts routinely run past the pipe buffer, so the write has to happen
		// off-thread or a CLI that answers before draining stdin would deadlock us.
		Thread stdinPump = new Thread(() -> {
			try (Writer writer = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)) {
				writer.write(stdin);
			} catch (IOException ignored) {
				// The process closed its input; the exit code carries the real story.
			}
		}, "cli-chat-stdin");
		stdinPump.setDaemon(true);
		stdinPump.start();

		StringBuilder stderr = new StringBuilder();
		Thread stderrPump = new Thread(() -> drain(process.getErrorStream(), stderr), "cli-chat-stderr");
		stderrPump.setDaemon(true);
		stderrPump.start();

		// The read loop below blocks until the CLI closes stdout, so the deadline has to
		// be enforced from the outside or a silent CLI would hang the graph forever.
		long deadlineSeconds = timeoutSeconds();
		AtomicBoolean timedOut = new AtomicBoolean(false);
		Thread watchdog = new Thread(() -> {
			try {
				if (!process.waitFor(deadlineSeconds, TimeUnit.SECONDS)) {
					timedOut.set(true);
					process.destroyForcibly();
				}
			} catch (InterruptedException ignored) {
				// The turn finished first.
			}
		}, "cli-chat-watchdog");
		watchdog.setDaemon(true);
		watchdog.start();

		StringBuilder accumulated = new StringBuilder();
		Exception parseFailure = null;
		try (BufferedReader reader = new BufferedReader(
				new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				String trimmed = line.trim();
				if (trimmed.isEmpty() || trimmed.charAt(0) != '{') {
					continue;
				}
				JSONObject parsed;
				try {
					parsed = new JSONObject(trimmed);
				} catch (Exception ignored) {
					continue;
				}
				try {
					String delta = parser.parse(parsed, accumulated);
					if (delta != null && !delta.isEmpty()) {
						accumulated.append(delta);
						if (onDelta != null) {
							onDelta.accept(delta);
						}
					}
				} catch (RuntimeException e) {
					// Keep draining so the process can exit cleanly, then rethrow.
					parseFailure = e;
				}
			}
		}

		CliResult result = new CliResult();
		process.waitFor();
		watchdog.interrupt();
		if (timedOut.get()) {
			throw new IOException(command.get(0) + " timed out after " + deadlineSeconds + "s");
		}
		stderrPump.join(2000);
		result.exitCode = process.exitValue();
		result.text = accumulated.toString();
		result.stderr = stderr.toString();

		if (parseFailure != null && result.text.isBlank()) {
			throw parseFailure;
		}
		return result;
	}

	private static void drain(InputStream stream, StringBuilder into) {
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				into.append(line).append('\n');
			}
		} catch (IOException ignored) {
			// The process died; whatever was captured is enough for the error message.
		}
	}

	private static long timeoutSeconds() {
		String configured = Env.get("CLI_CHAT_TIMEOUT_SECONDS");
		if (configured != null && !configured.isBlank()) {
			try {
				return Long.parseLong(configured.trim());
			} catch (NumberFormatException ignored) {
				// Fall through to the default.
			}
		}
		return DEFAULT_TIMEOUT_SECONDS;
	}

	/**
	 * Runs the CLI from a scratch directory so it does not pick up project
	 * instructions (CLAUDE.md / AGENTS.md) from whatever the app's cwd happens to
	 * be.
	 */
	private static File workingDirectory() {
		try {
			Path scratch = Path.of(System.getProperty("java.io.tmpdir"), "neu-cli-chat");
			Files.createDirectories(scratch);
			return scratch.toFile();
		} catch (IOException e) {
			return new File(System.getProperty("user.dir"));
		}
	}

	// ------------------------------------------------------------------
	// Executable lookup
	// ------------------------------------------------------------------

	/**
	 * Finds a CLI on disk. The app is usually launched from a desktop shortcut,
	 * where PATH is far smaller than in a shell, so the usual install locations are
	 * searched explicitly.
	 */
	public static String resolveExecutable(String name, String envOverrideKey) throws IOException {
		String override = envOverrideKey == null ? null : Env.get(envOverrideKey);
		if (override != null && !override.isBlank() && new File(override).isFile()) {
			return override;
		}

		String cached = EXECUTABLE_CACHE.get(name);
		if (cached != null && new File(cached).isFile()) {
			return cached;
		}

		boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
		List<String> fileNames = windows ? Arrays.asList(name + ".cmd", name + ".exe", name + ".bat", name)
				: Arrays.asList(name);

		List<File> candidates = new ArrayList<>();
		for (File directory : searchPath()) {
			for (String fileName : fileNames) {
				File candidate = new File(directory, fileName);
				if (candidate.isFile() && (windows || candidate.canExecute())) {
					if (!candidates.contains(candidate)) candidates.add(candidate);
				}
			}
		}

		if (!candidates.isEmpty()) {
			File selected = "codex".equals(name) ? newestCodex(candidates) : candidates.get(0);
			String resolved = selected.getAbsolutePath();
			EXECUTABLE_CACHE.put(name, resolved);
			return resolved;
		}

		if (envOverrideKey == null) throw new IOException("Executable not found. Try its full path.");
		throw new IOException("Could not find the '" + name + "' CLI. Install it and make sure it is logged in, "
				+ "or set " + envOverrideKey + " to its full path.");
	}

	/** Desktop apps may find an old standalone Codex before a newer npm install. */
	static File newestCodex(List<File> candidates) {
		File selected = candidates.get(0);
		int[] newest = { -1, -1, -1 };
		for (File candidate : candidates) {
			Process probe = null;
			try {
				probe = cliProcessBuilder(List.of(candidate.getAbsolutePath(), "--version"))
						.redirectError(ProcessBuilder.Redirect.DISCARD).start();
				probe.getOutputStream().close();
				if (!probe.waitFor(2, TimeUnit.SECONDS) || probe.exitValue() != 0) continue;
				String output = new String(probe.getInputStream().readNBytes(4096), StandardCharsets.UTF_8);
				java.util.regex.Matcher match = java.util.regex.Pattern
						.compile("codex-cli\\s+(\\d+)\\.(\\d+)\\.(\\d+)").matcher(output);
				if (!match.find()) continue;
				int[] version = { Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
						Integer.parseInt(match.group(3)) };
				if (Arrays.compare(version, newest) > 0) {
					selected = candidate;
					newest = version;
				}
			} catch (IOException | NumberFormatException ignored) {
				// A broken installation must not hide another working installation.
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				break;
			} finally {
				if (probe != null) probe.destroyForcibly();
			}
		}
		return selected;
	}

	/** Use the installed CLI's own login and executable search path for chat and account queries. */
	public static ProcessBuilder loggedInCli(List<String> command, Map<String, String> extraEnv) {
		ProcessBuilder builder = cliProcessBuilder(command);
		// Force the CLI onto its logged-in session instead of an inherited key.
		Map<String, String> environment = builder.environment();
		environment.remove("ANTHROPIC_API_KEY");
		environment.remove("ANTHROPIC_AUTH_TOKEN");
		environment.remove("CLAUDE_API_KEY");
		environment.remove("OPENAI_API_KEY");
		environment.putAll(extraEnv);
		return builder;
	}

	private static ProcessBuilder cliProcessBuilder(List<String> command) {
		ProcessBuilder builder = new ProcessBuilder(command);
		// npm launchers use /usr/bin/env node. Include their sibling Node binary even
		// when Neu was launched by Finder/Eclipse with a minimal PATH.
		File parent = new File(command.get(0)).getAbsoluteFile().getParentFile();
		String inherited = builder.environment().getOrDefault("PATH", "");
		builder.environment().put("PATH", parent.getAbsolutePath() + File.pathSeparator + inherited);
		return builder;
	}

	private static List<File> searchPath() {
		List<File> directories = new ArrayList<>();
		String path = System.getenv("PATH");
		if (path != null) {
			for (String entry : path.split(File.pathSeparator)) {
				if (!entry.isBlank()) {
					directories.add(new File(entry));
				}
			}
		}

		String home = System.getProperty("user.home");
		for (String extra : new String[] { ".local/bin", "bin", ".claude/local", ".bun/bin", ".npm-global/bin",
				".yarn/bin", "AppData/Roaming/npm" }) {
			directories.add(new File(home, extra));
		}
		directories.add(new File("/opt/homebrew/bin"));
		directories.add(new File("/usr/local/bin"));
		directories.add(new File("/usr/bin"));

		// nvm keeps each Node version in its own bin directory, none of which is on a
		// desktop-launched process's PATH.
		File nvmVersions = new File(home, ".nvm/versions/node");
		File[] nodeVersions = nvmVersions.listFiles(File::isDirectory);
		if (nodeVersions != null) {
			// Newest version first.
			Arrays.sort(nodeVersions, (a, b) -> b.getName().compareTo(a.getName()));
			for (File version : nodeVersions) {
				directories.add(new File(version, "bin"));
			}
		}
		return directories;
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	private static String buildPrompt(JSONArray chatlog, String message) {
		String turn = message == null ? "" : message;
		if (chatlog == null || chatlog.length() == 0) {
			return turn;
		}
		StringBuilder builder = new StringBuilder();
		builder.append("=== Conversation so far ===\n");
		for (int i = 0; i < chatlog.length(); i++) {
			JSONObject entry = chatlog.optJSONObject(i);
			if (entry == null) {
				continue;
			}
			String content = entry.optString("content", "");
			if (content.isBlank()) {
				continue;
			}
			builder.append('[').append(entry.optString("role", "user")).append("]\n");
			builder.append(content).append("\n\n");
		}
		builder.append("=== End of conversation ===\n\n");
		builder.append(turn);
		return builder.toString();
	}

	private static String firstLine(String text) {
		if (text == null || text.isBlank()) {
			return "no output";
		}
		String trimmed = text.trim();
		int newline = trimmed.indexOf('\n');
		return newline < 0 ? trimmed : trimmed.substring(0, newline);
	}

	private static void deleteQuietly(Path path) {
		if (path == null) {
			return;
		}
		try {
			Files.deleteIfExists(path);
		} catch (IOException ignored) {
			// Temp file cleanup is best effort.
		}
	}

	private static void deleteTreeQuietly(Path root) {
		if (root == null || !Files.exists(root)) {
			return;
		}
		try (var paths = Files.walk(root)) {
			paths.sorted((left, right) -> Integer.compare(right.getNameCount(), left.getNameCount()))
					.forEach(CliChatUtil::deleteQuietly);
		} catch (IOException ignored) {
			// Temp directory cleanup is best effort.
		}
	}
}
