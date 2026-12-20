package com.neoloom.gui;

import org.junit.jupiter.api.Test;

/** Each platform's tool output must parse into a 0-1 fraction, or report unavailable. */
public final class SystemUsageSamplerTest {

	@Test
	void regression() {
		expect(0.63f, SystemUsageSampler.parseIoreg(
				"\"PerformanceStatistics\" = {\"Tiler Utilization %\"=62,\"Device Utilization %\"=63,\"Foo\"=0}"));
		expect(0.8f, SystemUsageSampler.parseIoreg("\"Device Utilization %\"=4\n\"Device Utilization %\" = 80"));
		expect(SystemUsageSampler.UNAVAILABLE, SystemUsageSampler.parseIoreg("no accelerators"));

		expect(0.41f, SystemUsageSampler.parseNvidiaSmi("12\n41\n"));
		expect(0.07f, SystemUsageSampler.parseNvidiaSmi("[N/A]\r\n7\r\n"));
		expect(SystemUsageSampler.UNAVAILABLE, SystemUsageSampler.parseNvidiaSmi(""));
		expect(SystemUsageSampler.UNAVAILABLE, SystemUsageSampler.parseNvidiaSmi("[N/A]"));

		String vmStat = """
				Mach Virtual Memory Statistics: (page size of 16384 bytes)
				Pages free:                                    45424.
				Pages active:                                 300000.
				Pages inactive:                               327959.
				Pages wired down:                             200000.
				Pages occupied by compressor:                 100000.
				""";
		long total = 2_000_000L * 16384L;
		expect(0.3f, SystemUsageSampler.parseVmStat(vmStat, total));
		expect(1f, SystemUsageSampler.parseVmStat(vmStat, 16384L));
		expect(SystemUsageSampler.UNAVAILABLE, SystemUsageSampler.parseVmStat(vmStat, 0));
		expect(SystemUsageSampler.UNAVAILABLE, SystemUsageSampler.parseVmStat("Pages active: 1.", total));

		expect(0.75f, SystemUsageSampler.parseMeminfo("MemTotal:  1000 kB\nMemFree: 10 kB\nMemAvailable:  250 kB\n"));
		expect(SystemUsageSampler.UNAVAILABLE, SystemUsageSampler.parseMeminfo("MemTotal:  1000 kB\n"));

		expectText("--", SystemStatusDisplay.formatPercent(SystemUsageSampler.UNAVAILABLE));
		expectText("0%", SystemStatusDisplay.formatPercent(0f));
		expectText("37%", SystemStatusDisplay.formatPercent(0.37f));
		expectText("100%", SystemStatusDisplay.formatPercent(1f));

		expectText("--", SystemStatusDisplay.formatGigabytes(SystemUsageSampler.UNAVAILABLE));
		expectText("0.0GB", SystemStatusDisplay.formatGigabytes(0f));
		expectText("11.2GB", SystemStatusDisplay.formatGigabytes(11.24f));
		expectText("128.0GB", SystemStatusDisplay.formatGigabytes(128f));

		System.out.println("SystemUsageSamplerTest passed");
	}

	private static void expect(float expected, float actual) {
		if (Math.abs(expected - actual) > 0.0001f) {
			throw new AssertionError("expected " + expected + " but got " + actual);
		}
	}

	private static void expectText(String expected, String actual) {
		if (!expected.equals(actual)) {
			throw new AssertionError("expected " + expected + " but got " + actual);
		}
	}
}
