package com.loom.localmodels;

import java.util.Locale;

/**
 * How Neu runs local models on this particular computer, worked out from its
 * memory so there is nothing to tune.
 *
 * @param tier         a plain name for what this computer can do
 * @param reserveBytes memory left free for the system and other apps
 * @param budgetBytes  the most that loaded models may use at once
 * @param idleMinutes  how long an unused model stays loaded
 * @param contextTokens the conversation length Neu asks for unless told otherwise
 */
public record PerformanceProfile(Mode mode, String tier, long reserveBytes, long budgetBytes, int idleMinutes,
		int contextTokens) {
	private static final long GIB = 1024L * 1024L * 1024L;
	private static final int MIN_CONTEXT_TOKENS = 8_192;

	/** How to trade memory for speed. Every mode still scales to the computer. */
	public enum Mode {
		CAUTIOUS("Cautious", "Keeps more memory free for your other apps", 0.25, 3 * GIB, 12 * GIB),
		BALANCED("Balanced", "Keeps models ready without crowding your other apps", 0.15, 2 * GIB, 8 * GIB),
		FAST("Fast", "Leaves less memory free and keeps models loaded longer", 0.10, 3 * GIB / 2, 4 * GIB);

		public final String label;
		public final String description;
		final double reserveShare;
		final long reserveFloor;
		final long reserveCeiling;

		Mode(String label, String description, double reserveShare, long reserveFloor, long reserveCeiling) {
			this.label = label;
			this.description = description;
			this.reserveShare = reserveShare;
			this.reserveFloor = reserveFloor;
			this.reserveCeiling = reserveCeiling;
		}

		public static Mode parse(String value) {
			for (Mode mode : values()) {
				if (mode.name().equalsIgnoreCase(value)) {
					return mode;
				}
			}
			return BALANCED;
		}

		public String setting() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	public static PerformanceProfile forMachine(MemoryStatus memory, Mode mode) {
		long ram = memory.ramTotalBytes();
		long reserve = (long) (ram * mode.reserveShare);
		reserve = Math.max(mode.reserveFloor, Math.min(mode.reserveCeiling, reserve));
		// A small machine still has to be able to run something.
		reserve = Math.min(reserve, ram / 2);
		long budget = ram - reserve + memory.gpuTotalBytes();

		String tier;
		int idle;
		int context;
		if (budget < 7 * GIB) {
			tier = "Light";
			idle = 2;
			context = 8_192;
		} else if (budget < 14 * GIB) {
			tier = "Standard";
			idle = 5;
			context = 16_384;
		} else if (budget < 32 * GIB) {
			tier = "Strong";
			idle = 15;
			context = 32_768;
		} else {
			tier = "Workstation";
			idle = 30;
			context = 32_768;
		}
		if (mode == Mode.CAUTIOUS) {
			idle = Math.max(1, idle / 2);
			context = Math.max(MIN_CONTEXT_TOKENS, context / 2);
		} else if (mode == Mode.FAST) {
			idle *= 2;
		}
		return new PerformanceProfile(mode, tier, reserve, budget, idle, context);
	}

	/** The biggest download that fits with nothing else loaded. */
	public long largestModelBytes() {
		return ModelFootprints.diskSizeFor(budgetBytes);
	}
}
