package com.loom.localmodels;

import org.junit.jupiter.api.Test;

import java.util.List;

import com.loom.localmodels.LoadPlanner.Held;
import com.loom.localmodels.LoadPlanner.Outcome;
import com.loom.localmodels.LoadPlanner.Plan;
import com.loom.localmodels.PerformanceProfile.Mode;

/** */
public final class LoadPlannerTest {
	private static final long GIB = 1024L * 1024L * 1024L;
	/** 16 GB of RAM: 2.4 GB stays reserved, leaving a 13.6 GB budget. */
	private static final PerformanceProfile PROFILE = PerformanceProfile.forMachine(machine(16, 16), Mode.BALANCED);

	@Test
	void regression() {
		fits();
		unloadsTheLongestIdleFirst();
		dropsUnneededPicks();
		leavesBusyAndPinnedModelsAlone();
		waitsForLoadsInProgress();
		refuses();
		otherAppsCount();
		unknownMemoryFallsBackToTheBudget();
		profilesAdapt();
		memoryParsers();
		System.out.println("LoadPlannerTest passed");
	}

	private static void fits() {
		Plan plan = plan(4, 0, 12, List.of());
		check(plan.outcome() == Outcome.FITS && plan.unload().isEmpty(), "Enough room needs nothing unloaded");
	}

	private static void unloadsTheLongestIdleFirst() {
		Held older = held("older", 4, false, 100);
		Held newer = held("newer", 4, false, 200);
		Held foreign = held("foreign", 4, false, 0);
		Plan plan = plan(5, 0, 4, List.of(newer, foreign, older));
		check(plan.outcome() == Outcome.UNLOAD_FIRST, "Unloading makes room");
		check(plan.unload().equals(List.of(older)), "Longest idle goes first: " + plan.unload());

		Plan second = plan(9, 0, 4, List.of(newer, foreign, older));
		check(second.unload().equals(List.of(older, newer)), "Neu's own models go before foreign ones: " + second.unload());
	}

	private static void dropsUnneededPicks() {
		Held tiny = held("tiny", 1, false, 100);
		Held huge = held("huge", 9, false, 200);
		Plan plan = plan(8, 0, 2, List.of(tiny, huge));
		check(plan.unload().equals(List.of(huge)), "A tiny model stays if the big one was enough: " + plan.unload());
	}

	private static void leavesBusyAndPinnedModelsAlone() {
		Held busy = held("busy", 8, true, 100);
		Held pinned = new Held("pinned", "pinned", 2 * GIB, false, true, 100);
		Plan plan = plan(8, 0, 3, List.of(busy, pinned));
		check(plan.outcome() == Outcome.WAIT_FOR_BUSY, "Busy models are waited for: " + plan.outcome());
		check(plan.unload().isEmpty(), "Nothing busy or pinned is picked");
	}

	private static void waitsForLoadsInProgress() {
		Plan plan = plan(8, 8, 12, List.of());
		check(plan.outcome() == Outcome.WAIT_FOR_BUSY, "A load in progress is waited for: " + plan.outcome());
	}

	private static void refuses() {
		check(plan(20, 0, 12, List.of()).outcome() == Outcome.DOES_NOT_FIT, "Bigger than the whole budget");
		Held idle = held("idle", 1, false, 100);
		check(plan(12, 0, 3, List.of(idle)).outcome() == Outcome.DOES_NOT_FIT, "Unloading wouldn't free enough");
	}

	private static void otherAppsCount() {
		// Nothing of Neu's is loaded, but other apps left only 3 GB.
		Plan plan = plan(4, 0, 3, List.of());
		check(plan.outcome() == Outcome.DOES_NOT_FIT, "Memory held by other apps can't be reclaimed");
		check(plan.roomBytes() == 3 * GIB - PROFILE.reserveBytes(), "The reserve stays free: " + plan.roomBytes());
	}

	private static void unknownMemoryFallsBackToTheBudget() {
		MemoryStatus unknown = new MemoryStatus(16 * GIB, -1, 0, 0, false, "");
		check(LoadPlanner.plan(10 * GIB, 0, unknown, PROFILE, List.of()).outcome() == Outcome.FITS,
				"Unknown free memory doesn't block");
		check(LoadPlanner.plan(20 * GIB, 0, unknown, PROFILE, List.of()).outcome() == Outcome.DOES_NOT_FIT,
				"The budget still applies");
	}

	private static void profilesAdapt() {
		PerformanceProfile small = PerformanceProfile.forMachine(machine(8, 8), Mode.BALANCED);
		check(small.tier().equals("Light") && small.contextTokens() == 8_192, "8 GB is light: " + small);
		check(small.reserveBytes() == 2 * GIB, "A small machine keeps a floor: " + small);

		PerformanceProfile mid = PerformanceProfile.forMachine(machine(18, 18), Mode.BALANCED);
		check(mid.tier().equals("Strong") && mid.contextTokens() == 32_768, "18 GB is strong: " + mid);

		PerformanceProfile big = PerformanceProfile.forMachine(machine(256, 256), Mode.BALANCED);
		check(big.tier().equals("Workstation") && big.reserveBytes() == 8 * GIB, "A big machine caps its reserve: " + big);

		PerformanceProfile tiny = PerformanceProfile.forMachine(machine(4, 4), Mode.CAUTIOUS);
		check(tiny.reserveBytes() == 2 * GIB, "The reserve never takes more than half: " + tiny);

		MemoryStatus gpu = new MemoryStatus(32 * GIB, 28 * GIB, 24 * GIB, 23 * GIB, false, "RTX");
		PerformanceProfile dedicated = PerformanceProfile.forMachine(gpu, Mode.BALANCED);
		check(dedicated.budgetBytes() > 32 * GIB, "GPU memory adds to the budget: " + dedicated);
		check(gpu.freeBytes() == 51 * GIB, "Free counts both kinds of memory");

		PerformanceProfile cautious = PerformanceProfile.forMachine(machine(32, 32), Mode.CAUTIOUS);
		PerformanceProfile balanced = PerformanceProfile.forMachine(machine(32, 32), Mode.BALANCED);
		PerformanceProfile fast = PerformanceProfile.forMachine(machine(32, 32), Mode.FAST);
		check(cautious.reserveBytes() > balanced.reserveBytes() && balanced.reserveBytes() > fast.reserveBytes(),
				"Modes trade memory");
		check(cautious.idleMinutes() < balanced.idleMinutes() && balanced.idleMinutes() < fast.idleMinutes(),
				"Modes trade idle time");
		check(Mode.parse("nonsense") == Mode.BALANCED && Mode.parse("FAST") == Mode.FAST, "Bad settings stay balanced");
	}

	private static void memoryParsers() {
		String vmStat = """
				Mach Virtual Memory Statistics: (page size of 16384 bytes)
				Pages free:                                   193214.
				Pages wired down:                             287376.
				Pages purgeable:                                4544.
				Anonymous pages:                              370310.
				Pages occupied by compressor:                 104519.
				""";
		long total = 18 * GIB;
		long used = (370310L - 4544L + 287376L + 104519L) * 16384L;
		check(MemoryStatus.parseVmStat(vmStat, total) == total - used, "vm_stat");
		check(MemoryStatus.parseVmStat("nothing useful", total) == -1, "vm_stat can fail");
		check(MemoryStatus.parseMeminfo("MemTotal: 10 kB\nMemAvailable:    2048 kB\n") == 2048 * 1024, "meminfo");
		check(MemoryStatus.parseMeminfo("MemTotal: 10 kB\n") == -1, "meminfo can fail");

		// As printed by footprint -f bytes --noCategories for two processes.
		String footprint = """
				python [84150]: 64-bit    Footprint: 2365211632 B (16384 bytes per page)
				Auxiliary data:
				    phys_footprint: 2365211632 B
				    phys_footprint_peak: 9999999999 B
				zsh [1]: 64-bit    Footprint: 1048576 B (16384 bytes per page)
				    phys_footprint: 1048576 B
				Summary Footprint: 2366260208 B
				""";
		check(NeuModelsBackend.parseFootprint(footprint) == 2365211632L + 1048576L, "footprint adds processes, not peaks");
		check(NeuModelsBackend.parseFootprint("footprint: command failed") == 0, "footprint can fail");
		check(NeuModelsBackend.parseRss("  1024\n  2048\n") == 3072, "ps adds processes");

		MemoryStatus.Gpu gpu = MemoryStatus.parseNvidiaSmi("24576, 20000, NVIDIA RTX 4090\n12288, 1000, NVIDIA RTX 4070\n");
		check(gpu.total() == (24576L + 12288L) * 1024 * 1024 && gpu.free() == 21000L * 1024 * 1024, "nvidia-smi adds cards");
		check(gpu.name().equals("NVIDIA RTX 4090"), "nvidia-smi names the first card");
		check(MemoryStatus.parseNvidiaSmi("[N/A], [N/A], Card\n").total() == 0, "Cards that can't report are skipped");
	}

	private static Plan plan(long requiredGib, long pendingGib, long freeGib, List<Held> held) {
		return LoadPlanner.plan(requiredGib * GIB, pendingGib * GIB, machine(16, freeGib), PROFILE, held);
	}

	private static MemoryStatus machine(long totalGib, long freeGib) {
		return new MemoryStatus(totalGib * GIB, freeGib * GIB, 0, 0, true, "");
	}

	private static Held held(String name, long gib, boolean busy, long lastUsed) {
		return new Held(name, name, gib * GIB, busy, false, lastUsed);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
