package com.loom.localmodels;

import java.time.Instant;

/**
 * One model on this computer, as its server reported it just now.
 *
 * @param backend     the server's id, such as "ollama"
 * @param id          the name the server knows the model by
 * @param name        the name shown to people
 * @param details     short facts such as "4B · Q4_K_M · embedding"; may be empty
 * @param diskBytes   size on disk, or -1 when unknown
 * @param memoryBytes memory the server reports it using, or -1 when unknown
 * @param gpuPercent  share of that memory on the GPU, or -1 when unknown
 * @param expiresAt   when the server will unload it by itself, or null
 */
public record LocalModel(String backend, String id, String name, String details, long diskBytes, long memoryBytes,
		State state, int gpuPercent, Instant expiresAt, boolean canLoad, boolean canUnload) {

	public enum State {
		NOT_LOADED, LOADING, LOADED
	}

	/** Names this model across servers, and is what the Unload Local Model node stores. */
	public String ref() {
		return backend + ":" + id;
	}

	public boolean isLoaded() {
		return state == State.LOADED;
	}
}
