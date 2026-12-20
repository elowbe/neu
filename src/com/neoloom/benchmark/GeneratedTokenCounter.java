package com.neoloom.benchmark;

import java.nio.charset.StandardCharsets;

/**
 * Deterministic fallback counter for generators that expose text but no provider
 * usage metadata. The estimate is intentionally tagged at every storage boundary
 * so it cannot be mistaken for a tokenizer's exact count.
 */
public final class GeneratedTokenCounter {
	public static final String METHOD = "utf8_bytes_div_4_v1";

	private GeneratedTokenCounter() { }

	public record Count(long tokens, boolean estimated, String method) { }

	public static Count count(String generatedText) {
		if (generatedText == null || generatedText.isEmpty()) return new Count(0, true, METHOD);
		long bytes = generatedText.getBytes(StandardCharsets.UTF_8).length;
		return new Count(Math.max(1, (bytes + 3) / 4), true, METHOD);
	}
}
