package com.neoloom.gui;

import org.junit.jupiter.api.Test;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.image.BufferedImage;
import java.util.List;

/** Offline checks for the benchmark window's text wrapping and model filter. */
public final class BenchmarkDisplayWrapTest {

	@Test
	void regression() {
		System.setProperty("java.awt.headless", "true");
		FontMetrics fm = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
				.getFontMetrics(new Font(Font.MONOSPACED, Font.PLAIN, 12));
		int width = fm.stringWidth("0123456789");
		List<String> lines = BenchmarkDisplay.wrap(fm, "one two three four five six\n\nlast", width);
		for (String line : lines) check(fm.stringWidth(line) <= width, "wrapped line too wide: '" + line + "'");
		check(lines.contains("") && lines.get(lines.size() - 1).equals("last"),
				"blank lines and the final paragraph must survive: " + lines);
		List<String> broken = BenchmarkDisplay.wrap(fm, "x".repeat(35), width);
		check(broken.size() == 4 && String.join("", broken).equals("x".repeat(35)),
				"a word longer than the width must be split without losing text: " + broken);

		check(BenchmarkDisplay.isAgentModel("anthropic:claude-opus-5-5"), "Claude models run through Claude Code");
		check(BenchmarkDisplay.isAgentModel("openai:gpt-6.1-sol"), "OpenAI models run through Codex");
		check(BenchmarkDisplay.isAgentModel("openrouter:vendor/model:free"), "OpenRouter models run through the agent");
		check(BenchmarkDisplay.isAgentModel("ollama:qwen3"), "Ollama models run through the Ollama agent");
		check(BenchmarkDisplay.isAgentModel("local:LFM3-1.7B"), "local models run in Neu");
		check(!BenchmarkDisplay.isAgentModel("gemini:pro") && !BenchmarkDisplay.isAgentModel("openai:")
				&& !BenchmarkDisplay.isAgentModel(null), "other providers cannot be benchmarked");
		check(BenchmarkDisplay.seriesDisplayName("anthropic:claude-haiku-4-5 · low · script")
				.equals("Haiku 4.5 · low · script"), "readable series retain effort and legacy markers");
		System.out.println("Benchmark display tests passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
