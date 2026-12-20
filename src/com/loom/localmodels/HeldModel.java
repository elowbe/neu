package com.loom.localmodels;

/** A model Neu keeps in memory itself, in a worker process rather than behind a server. */
public interface HeldModel {
	/** The Hugging Face repo its weights come from, or the id of its model folder. */
	String repo();

	/** True while it is working, when it must not be unloaded. */
	boolean busy();

	/** The worker, whose memory use stands for the model's; null if it has none. */
	ProcessHandle process();

	/** True while the weights are in memory. A model inside Neu's own process overrides this. */
	default boolean loaded() {
		ProcessHandle process = process();
		return process != null && process.isAlive();
	}

	/** @return false if it was busy and stayed loaded */
	boolean unload();

	/**
	 * True if Neu chose to keep this loaded and should also let it go. False if the
	 * person asked for it, as with keep-loaded, so being idle is no reason to unload.
	 */
	default boolean unloadsWhenIdle() {
		return false;
	}
}
