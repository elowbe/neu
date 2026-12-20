package com.loom.agent;

/** A model backend. One instance runs one turn; {@link #cancel()} may be called from any thread. */
public interface AgentProvider {

	/**
	 * Answers {@code request.userMessage()}, streaming through {@code events} and calling
	 * tools as the model asks.
	 *
	 * @return the final answer when the backend reports one separately from the stream,
	 *         otherwise null
	 */
	String run(AgentRequest request, AgentEvents events) throws Exception;

	void cancel();

	/** Thrown when a run ends because it was cancelled. */
	final class CancelledException extends Exception {
		private static final long serialVersionUID = 1L;

		public CancelledException() {
			super("Stopped");
		}
	}
}
