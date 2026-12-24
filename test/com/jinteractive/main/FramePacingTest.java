package com.jinteractive.main;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FramePacingTest {
	@Test
	void aBriefOverrunDoesNotShiftEveryFollowingFrame() {
		long start = 1_000_000_000L, period = 16_666_666L;
		long first = GraphicsPanel.nextRenderDeadline(start, start, period);
		assertEquals(start + period, first);
		long second = GraphicsPanel.nextRenderDeadline(first + 1_000_000L, first, period);
		assertEquals(start + period * 2, second);
		assertEquals(start + period * 3, GraphicsPanel.nextRenderDeadline(second, second, period));
	}

	@Test
	void boundsRecoveryAndStartsFreshAfterAStall() {
		long period = 16_000_000L;
		assertEquals(26_000_000L, GraphicsPanel.nextRenderDeadline(14_000_000L, 0, period));
		assertEquals(116_000_000L, GraphicsPanel.nextRenderDeadline(100_000_000L, 0, period));
	}
}
