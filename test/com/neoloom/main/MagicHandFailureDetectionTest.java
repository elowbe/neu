package com.neoloom.main;

import org.junit.jupiter.api.Test;

/** Guards the normal agent loop from benchmark-only command classifications. */
public final class MagicHandFailureDetectionTest {

	@Test
	void regression() {
		check(!MagicHand.isFailureResult("No user-facing value was produced"),
				"ordinary text beginning with 'No' must not stop a normal Magic Hand script");
		check(!MagicHand.isFailureResult("Unknown-looking content supplied by a node"),
				"node output must not be interpreted using benchmark-only rules");
		check(MagicHand.isFailureResult("Error: invalid command"),
				"explicit command errors must still stop a normal script");
		check(MagicHand.isFailureResult("Invalid terminal"),
				"invalid command results must still stop a normal script");
		check(MagicHand.isFailureResult("Usage: set <value>"),
				"usage failures must still stop a normal script");
		System.out.println("MagicHand failure detection test passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
