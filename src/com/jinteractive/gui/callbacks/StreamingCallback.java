package com.jinteractive.gui.callbacks;
/**
 * Functional interface for streaming callbacks
 */
@FunctionalInterface
public interface StreamingCallback {
	void onChunk(String chunk);
}
