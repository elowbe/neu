package com.loom.agent;

/** Runs a tool call to completion. Interrupting the calling thread cancels the wait. */
@FunctionalInterface
public interface AgentToolExecutor {
	AgentToolResult execute(AgentToolCall call) throws Exception;
}
