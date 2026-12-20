package com.jinteractive.math;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MathEngineTest {
	@Test
	void decodesNumbersUsedInScripts() {
		assertEquals(5, MathEngine.decode("0b101"));
		assertEquals(5, MathEngine.decode("0B101"));
		assertEquals(-42, MathEngine.decode("-0x2A"));
		assertEquals(8, MathEngine.decode("010"));
		assertEquals(0, MathEngine.decode("0b"));
		assertEquals(0, MathEngine.decode("0b12"));
	}

	@Test
	void delayPreservesInterruption() {
		Thread.currentThread().interrupt();
		try {
			MathEngine.milli(1);
			assertTrue(Thread.currentThread().isInterrupted());
		} finally {
			Thread.interrupted();
		}
	}
}
