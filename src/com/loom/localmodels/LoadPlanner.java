package com.loom.localmodels;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Decides whether a model can load, and what has to go first. No I/O, so every case is testable. */
final class LoadPlanner {
	private LoadPlanner() {
	}

	/**
	 * A loaded model.
	 *
	 * @param busy           a request is using it right now
	 * @param pinned         it can't be unloaded
	 * @param lastUsedMillis when Neu last used it, or 0 if only other software has
	 */
	record Held(String ref, String name, long bytes, boolean busy, boolean pinned, long lastUsedMillis) {
	}

	enum Outcome {
		FITS,
		/** Fits once {@link Plan#unload} are gone. */
		UNLOAD_FIRST,
		/** Fits once a model that is working now finishes. */
		WAIT_FOR_BUSY,
		DOES_NOT_FIT
	}

	/**
	 * @param roomBytes space available without unloading anything, minus the reserve
	 * @param idleBytes what unloading every idle model would add
	 */
	record Plan(Outcome outcome, List<Held> unload, long requiredBytes, long roomBytes, long idleBytes) {
	}

	/**
	 * @param pendingBytes memory promised to models that are loading but don't show as loaded yet
	 */
	static Plan plan(long requiredBytes, long pendingBytes, MemoryStatus memory, PerformanceProfile profile,
			List<Held> held) {
		long loadedBytes = held.stream().mapToLong(Held::bytes).sum();
		long room = profile.budgetBytes() - loadedBytes - pendingBytes;
		if (memory.freeBytes() >= 0) {
			// Other apps can leave less room than the budget, and they can't be asked to leave.
			room = Math.min(room, memory.freeBytes() - pendingBytes - profile.reserveBytes());
		}
		List<Held> idle = new ArrayList<>(
				held.stream().filter(model -> !model.busy() && !model.pinned()).sorted(EVICTION_ORDER).toList());
		long idleBytes = idle.stream().mapToLong(Held::bytes).sum();
		if (room >= requiredBytes) {
			return new Plan(Outcome.FITS, List.of(), requiredBytes, room, idleBytes);
		}

		List<Held> chosen = new ArrayList<>();
		long freed = 0;
		for (Held model : idle) {
			if (room + freed >= requiredBytes) {
				break;
			}
			chosen.add(model);
			freed += model.bytes();
		}
		if (room + freed >= requiredBytes) {
			// A large late pick can make the earlier, smaller picks unnecessary.
			for (Held model : List.copyOf(chosen)) {
				if (room + freed - model.bytes() >= requiredBytes) {
					chosen.remove(model);
					freed -= model.bytes();
				}
			}
			return new Plan(Outcome.UNLOAD_FIRST, List.copyOf(chosen), requiredBytes, room, idleBytes);
		}

		// A model still on its way in holds its promised memory just as a busy one does.
		long busyBytes = pendingBytes + held.stream().filter(Held::busy).mapToLong(Held::bytes).sum();
		Outcome outcome = room + freed + busyBytes >= requiredBytes ? Outcome.WAIT_FOR_BUSY : Outcome.DOES_NOT_FIT;
		return new Plan(outcome, List.of(), requiredBytes, room, idleBytes);
	}

	/** Longest-idle first. Models Neu never used may belong to something running elsewhere, so they go last. */
	private static final Comparator<Held> EVICTION_ORDER = Comparator.<Held, Boolean>comparing(
			model -> model.lastUsedMillis() == 0).thenComparingLong(Held::lastUsedMillis);
}
