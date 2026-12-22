package com.loom;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Offline regression checks for CLI model routing. */
public final class CliChatUtilModelTest {
	@Test
	void preservesClaude56Versions() {
		assertEquals("claude-opus-5-6", CliChatUtil.normalizeClaudeModel("anthropic:claude-opus-5-6"));
		assertEquals("claude-sonnet-5-6", CliChatUtil.normalizeClaudeModel("anthropic:claude-sonnet-5-6"));
		assertEquals("opus", CliChatUtil.normalizeClaudeModel("claude-opus-4-1"));
	}

	@Test
	void regression() {
		check("gpt-6.3-astra", "gpt-6.3-astra");
		check(" OPENAI:GPT-6.3-ASTRA ", "gpt-6.3-astra");
		check("openai:gpt-6.2-sol", "gpt-6.2-sol");
		check("gpt-6.1-terra", "gpt-6.1-terra");
		check("gpt-6-luna", "gpt-6-luna");
		List<String> command = new ArrayList<>();
		CliChatUtil.addCodexChatOptions(command, "openai:gpt-6.3-astra", "max");
		if (!command.equals(List.of("--disable", "multi_agent", "--disable", "multi_agent_v2",
				"--model", "gpt-6.3-astra", "-c", "model_reasoning_effort=\"max\""))) {
			throw new AssertionError(command);
		}
		check("gpt-6-astra", "gpt-6-astra");
		check("openai:gpt-6-astra", "gpt-6-astra");
		check(" OPENAI:GPT-6-ASTRA ", "gpt-6-astra");
		check("gpt-5.6-sol", "gpt-5.6-sol");
		check("gpt-4o-mini", "gpt-5.6-terra");
		check(null, "gpt-5.6-sol");
		System.out.println("CliChatUtilModelTest passed");
	}

	private static void check(String input, String expected) {
		String actual = CliChatUtil.normalizeCodexModel(input);
		if (!expected.equals(actual)) {
			throw new AssertionError(input + " routed to " + actual + " instead of " + expected);
		}
	}
}
