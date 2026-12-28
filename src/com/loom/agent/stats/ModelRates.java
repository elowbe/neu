package com.loom.agent.stats;

import java.util.Locale;

/**
 * Standard USD per million tokens, checked 2026-12-28.
 * https://developers.openai.com/api/docs/pricing?latest-pricing=standard&latest-pricing-expanded=true
 * https://platform.claude.com/docs/en/about-claude/pricing
 * CLI totals span multiple requests. Use base rates, never infer a long prompt from a turn total.
 */
record ModelRates(double input, double read, double output) {
	static ModelRates forModel(String model) {
		String id = model.toLowerCase(Locale.ROOT).replaceFirst("(-[0-9]{8}|-[0-9]{4}-[0-9]{2}-[0-9]{2})$", "");
		if (id.startsWith("local:") || id.startsWith("ollama:")) return new ModelRates(0, 0, 0);
		return switch (id) {
		case "openai:gpt-6.3-astra", "openai:gpt-6.2-astra" -> new ModelRates(8, .4, 40);
		case "openai:gpt-6.2-sol", "openai:gpt-6.1-sol" -> new ModelRates(2, .1, 10);
		case "openai:gpt-6.1-terra" -> new ModelRates(1, .05, 5);
		case "openai:gpt-6-astra" -> new ModelRates(10, 1, 50);
		case "openai:gpt-6-sol" -> new ModelRates(2, .2, 10);
		case "openai:gpt-6-luna" -> new ModelRates(.1, .01, .5);
		case "openai:gpt-5.6-sol", "openai:gpt-5.5" -> new ModelRates(5, .5, 30);
		case "openai:gpt-5.6-terra" -> new ModelRates(2, .2, 12);
		case "openai:gpt-5.6-luna" -> new ModelRates(.2, .02, 1.2);
		case "anthropic:claude-fable-5-2" -> new ModelRates(8, .2, 40);
		case "anthropic:claude-fable-5-1" -> new ModelRates(10, .25, 50);
		case "anthropic:claude-fable-5" -> new ModelRates(10, 1, 50);
		case "anthropic:claude-opus-5-6", "anthropic:claude-opus-5-5" -> new ModelRates(4, .2, 20);
		case "anthropic:claude-opus-5" -> new ModelRates(5, .5, 25);
		case "anthropic:claude-sonnet-5-6", "anthropic:claude-sonnet-5-5" -> new ModelRates(2, .1, 10);
		case "anthropic:claude-sonnet-5" -> new ModelRates(2, .2, 10);
		case "anthropic:claude-haiku-5-5" -> new ModelRates(.1, .01, .5);
		case "anthropic:claude-haiku-4-5" -> new ModelRates(1, .1, 5);
		default -> null;
		};
	}

	// Both catalogs price short cache writes at 1.25x. Anthropic's long writes are 2x.
	double dollars(long totalInput, long cached, long written, long longWrites, long generated) {
		return ((totalInput - cached - written) * input + cached * read
				+ (written - longWrites) * input * 1.25 + longWrites * input * 2 + generated * output) / 1_000_000;
	}
}
