package com.loom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Offline checks for explicit image selection and the subscription fallback. */
public final class CliChatUtilImageModelTest {
	@Tag("external")
	@Test
	void regression() throws Exception {
		String sunburst = "gpt-image-2.5-sunburst";
		String flare = "gpt-image-2.5-flare";
		check(sunburst.equals(CliChatUtil.normalizeCodexImageModel(null)), "null must prefer Sunburst");
		check(sunburst.equals(CliChatUtil.normalizeCodexImageModel("  ")), "blank must prefer Sunburst");
		check(sunburst.equals(CliChatUtil.normalizeCodexImageModel("gpt-image-2.5")),
				"the family shorthand must resolve to Sunburst");
		check(sunburst.equals(CliChatUtil.normalizeCodexImageModel(" SUNBURST ")), "Sunburst alias");
		check(flare.equals(CliChatUtil.normalizeCodexImageModel("Flare")), "Flare alias");
		check("auto".equals(CliChatUtil.normalizeCodexImageModel(" AUTO ")), "automatic selection alias");
		try {
			CliChatUtil.normalizeCodexImageModel("gpt-5.6-sol");
			throw new AssertionError("a conversation model must not be accepted as an image model");
		} catch (IllegalArgumentException expected) {
			check(expected.getMessage().contains("conversation model"), "explain which input to use");
		}

		Path root = Files.createTempDirectory("codex-image-model-test-");
		String previousOverride = System.getProperty("CODEX_CLI_PATH");
		try {
			Path calls = root.resolve("calls.txt");
			Path stdin = root.resolve("stdin.txt");
			Path cwd = root.resolve("cwd.txt");
			Path executable = root.resolve("codex");
			Files.writeString(executable, """
					#!/bin/sh
					set -eu
					printf '%%s\\n' "$@" >> %s
					cat > %s
					pwd > %s
					test -z "${OPENAI_API_KEY:-}"
					cp input.png output.png
					printf '%%s\\n' '{"type":"item.completed","item":{"type":"agent_message","text":"Image edit complete."}}'
					""".formatted(quote(calls), quote(stdin), quote(cwd)));
			check(executable.toFile().setExecutable(true), "fake Codex must be executable");
			System.setProperty("CODEX_CLI_PATH", executable.toString());
			BufferedImage input = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
			input.setRGB(0, 0, 0xff3478ab);
			for (String imageModel : new String[] { null, "", sunburst, flare, "sunburst", "flare" }) {
				try {
					CliChatUtil.editImageViaCodex("gpt-5.6-sol", imageModel, "Change the background.", input, "medium", null);
					throw new AssertionError("explicit image selection must not silently fall back");
				} catch (UnsupportedOperationException expected) {
					check(expected.getMessage().contains(CliChatUtil.normalizeCodexImageModel(imageModel)),
							"error must name the requested model");
				}
			}
			check(!Files.exists(calls), "unsupported selections must fail before launching Codex");

			StringBuilder status = new StringBuilder();
			var automatic = CliChatUtil.editImageViaCodex("gpt-5.6-sol", "auto", "Change the background.", input,
					"medium", status::append);
			check(automatic.getImage().getRGB(0, 0) == input.getRGB(0, 0), "automatic output must be decoded");
			check(status.toString().contains("Image edit complete."), "CLI status must still stream");
			List<String> arguments = Files.readAllLines(calls);
			check(arguments.get(arguments.indexOf("--model") + 1).equals("gpt-5.6-sol"),
					"the CLI model must remain the conversation model");
			check(arguments.contains("image_generation") && arguments.contains("--image"),
					"automatic mode must enable image generation and attach the input");
			check(arguments.stream().noneMatch(value -> value.startsWith("gpt-image-")),
					"image model IDs must not be passed as conversation models or invented CLI flags");
			check(!Files.readString(stdin).contains("gpt-image-"),
					"automatic mode must not pretend a prompt can choose the image model");
			check(!Files.exists(Path.of(Files.readString(cwd).trim())), "edit workspace must be cleaned up");

			var legacy = CliChatUtil.editImageViaCodex("gpt-5.6-sol", "Change the background.", input, "medium", null);
			check(legacy.getImage().getRGB(0, 0) == input.getRGB(0, 0),
					"existing utility callers must retain automatic selection");
			Files.delete(calls);
			BufferedImage reference = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
			var multiple = CliChatUtil.editImageViaCodex("gpt-5.6-sol", "auto", "Combine these.",
					java.util.Arrays.asList(input, null, reference, reference), "medium", null);
			check(multiple.getImage().getRGB(0, 0) == input.getRGB(0, 0), "the first image must be the edit target");
			List<String> multiArguments = Files.readAllLines(calls);
			check(multiArguments.stream().filter("--image"::equals).count() == 3,
					"every non-null image must be attached");
			check(Files.readString(stdin).contains("3 images are attached"),
					"the prompt must identify the edit target and references");
			System.out.println("CliChatUtilImageModelTest passed");
		} finally {
			if (previousOverride == null) System.clearProperty("CODEX_CLI_PATH");
			else System.setProperty("CODEX_CLI_PATH", previousOverride);
			try (var paths = Files.walk(root)) {
				for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
			}
		}
	}

	private static String quote(Path path) {
		return "'" + path.toString().replace("'", "'\\''") + "'";
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
