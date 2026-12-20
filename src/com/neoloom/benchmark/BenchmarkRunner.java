package com.neoloom.benchmark;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.neoloom.gui.AIChatDisplay;
import com.neoloom.main.MagicHand;
import com.neoloom.main.Neu;
import com.neoloom.main.Neu.BenchmarkWorkspace;
import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpAgent;
import com.neoloom.mcp.NeuMcpAgentService;

/**
 * Runs benchmark prompts one after another through Neu's MCP agent, the same
 * agent the AI panel uses, against a disposable editor tab, and enforces a hard
 * per-prompt timeout. Each prompt starts from its initial graph; whatever graph
 * the agent leaves behind is verified in the editor and scored.
 */
public final class BenchmarkRunner implements AutoCloseable {
	public interface Listener {
		default void onRunStarted(int total) { }
		default void onPromptStarted(int index, int total, JSONObject benchmark) { }
		/**
		 * Receives the agent's text, thinking, tool calls and statuses for the
		 * prompt that is starting, live. Null ignores them.
		 */
		default McpAgent.Listener agentListener(JSONObject benchmark) {
			return null;
		}
		default void onPromptFinished(int index, int total, JSONObject result) { }
		default void onRunFinished(JSONObject run) { }
		default void onRunFailed(Throwable error) { }
	}

	/** Results are built by the MCP agent and verified by running the graph in the editor. */
	public static final String VERIFICATION_MODE = "mcp_agent_editor";

	private final ExecutorService coordinator = Executors.newSingleThreadExecutor(r -> daemon(r, "neu-benchmark"));
	private final ExecutorService promptWorkers = Executors.newCachedThreadPool(r -> daemon(r, "neu-benchmark-prompt"));
	private final Neu neu;
	private final AtomicBoolean cancelled = new AtomicBoolean();
	private final AtomicBoolean running = new AtomicBoolean();
	private final AtomicReference<Graph> activeGraph = new AtomicReference<>();
	private final AtomicReference<MagicHand> activeHand = new AtomicReference<>();
	private final AtomicReference<NeuMcpAgentService.Session> activeSession = new AtomicReference<>();
	private volatile Future<?> activePrompt;
	private volatile Future<?> activeRun;

	public BenchmarkRunner(Neu neu) {
		if (neu == null) throw new IllegalArgumentException("Neu is required");
		this.neu = neu;
	}

	public synchronized void start(BenchmarkConfig config, Listener listener) {
		if (!running.compareAndSet(false, true)) throw new IllegalStateException("A benchmark is already running");
		cancelled.set(false);
		try {
			activeRun = coordinator.submit(() -> run(config, listener));
		} catch (RuntimeException error) {
			running.set(false);
			throw error;
		}
	}

	public synchronized boolean isRunning() {
		return running.get();
	}

	public void cancel() {
		cancelled.set(true);
		Future<?> prompt = activePrompt;
		if (prompt != null) prompt.cancel(true);
		NeuMcpAgentService.Session session = activeSession.getAndSet(null);
		if (session != null) session.stop();
		Graph graph = activeGraph.getAndSet(null);
		if (graph != null) graph.stop();
		MagicHand hand = activeHand.getAndSet(null);
		if (hand != null) hand.destroy();
	}

	private void run(BenchmarkConfig config, Listener listener) {
		boolean completionDelivered = false;
		BenchmarkWorkspace workspace = null;
		try {
			workspace = neu.openBenchmarkWorkspace();
			BenchmarkWorkspace verificationWorkspace = workspace;
			String effectiveReasoning = AIChatDisplay.normalizeReasoningEffort(config.model(), config.reasoningEffort());
			List<JSONObject> selected = BenchmarkSuite.bundled().select(config.promptCount(), config.shuffle(),
					config.seed());
			listener.onRunStarted(selected.size());
			JSONArray results = new JSONArray();
			for (int i = 0; i < selected.size() && !cancelled.get(); i++) {
				JSONObject benchmark = selected.get(i);
				listener.onPromptStarted(i + 1, selected.size(), benchmark);
				JSONObject result;
				activePrompt = promptWorkers.submit(() -> runPrompt(benchmark, config, verificationWorkspace, listener));
				try {
					result = (JSONObject) activePrompt.get(config.timeoutSeconds(), TimeUnit.SECONDS);
				} catch (TimeoutException error) {
					activePrompt.cancel(true);
					stopActiveWork();
					result = failureResult(benchmark, "timeout", "Exceeded " + config.timeoutSeconds() + " seconds.");
				} catch (CancellationException error) {
					result = failureResult(benchmark, "cancelled", "Cancelled by the user.");
				} catch (Exception error) {
					Throwable cause = error.getCause() == null ? error : error.getCause();
					result = failureResult(benchmark, "error", cause.getClass().getSimpleName() + ": " + cause.getMessage());
				} finally {
					activePrompt = null;
					stopActiveWork();
				}
				results.put(result);
				listener.onPromptFinished(i + 1, selected.size(), result);
				if (config.stopOnFailure() && !BenchmarkScorer.isStrictPass(result)) break;
			}

			double earned = 0;
			double possible = 0;
			int passCount = 0;
			long generatedTokens = 0;
			int tokenCountedPrompts = 0;
			boolean tokenCountEstimated = false;
			for (int i = 0; i < results.length(); i++) {
				JSONObject result = results.getJSONObject(i);
				earned += result.optDouble("score");
				possible += result.optDouble("max_score", 100);
				if (BenchmarkScorer.isStrictPass(result)) passCount++;
				if (hasTokenCount(result)) {
					generatedTokens += result.getLong("generated_tokens");
					tokenCountedPrompts++;
					tokenCountEstimated |= result.optBoolean("generated_tokens_estimated");
				}
			}
			double percent = possible == 0 ? 0 : earned * 100d / possible;
			double passRate = results.isEmpty() ? 0 : passCount * 100d / results.length();
			String status = cancelled.get() ? "cancelled"
					: results.length() < selected.size() ? "stopped_on_failure" : "completed";
			JSONObject run = new JSONObject().put("id", UUID.randomUUID().toString())
					.put("created_at", Instant.now().toString()).put("status", status).put("model", config.model())
					.put("reasoning_effort", effectiveReasoning)
					.put("score", round(percent)).put("pass_rate", round(passRate)).put("pass_count", passCount)
					.put("fail_count", results.length() - passCount)
					.put("passed", "completed".equals(status) && passCount == selected.size())
					.put("scoring_mode", "strict_pass_fail").put("verification_mode", VERIFICATION_MODE)
					.put("agent", "mcp")
					.put("prompt_count", results.length())
					.put("requested_prompt_count", selected.size())
					.put("total_generated_tokens", tokenCountedPrompts == 0 ? JSONObject.NULL : generatedTokens)
					.put("token_counted_prompts", tokenCountedPrompts)
					.put("generated_tokens_estimated", tokenCountEstimated)
					.put("token_count_method", tokenCountedPrompts == 0 ? "unavailable" : GeneratedTokenCounter.METHOD)
					.put("settings", config.toJSON().put("effective_reasoning_effort", effectiveReasoning))
					.put("results", results);
			try {
				JSONObject persistedRun = new JSONObject(run.toString());
				if (!config.saveResponses()) {
					JSONArray persistedResults = persistedRun.getJSONArray("results");
					for (int i = 0; i < persistedResults.length(); i++) {
						JSONObject persisted = persistedResults.getJSONObject(i);
						persisted.remove("response");
						persisted.remove("transcript");
						persisted.remove("final_graph");
					}
				}
				BenchmarkResultsStore.append(persistedRun);
			} catch (RuntimeException persistenceError) {
				run.put("persistence_error", persistenceError.getMessage());
			}
			neu.closeBenchmarkWorkspace(workspace);
			workspace = null;
			running.set(false);
			completionDelivered = true;
			listener.onRunFinished(run);
		} catch (Throwable error) {
			running.set(false);
			if (!completionDelivered) listener.onRunFailed(error);
			else error.printStackTrace();
		} finally {
			if (workspace != null) {
				try {
					neu.closeBenchmarkWorkspace(workspace);
				} catch (Throwable closeError) {
					closeError.printStackTrace();
				}
			}
		}
	}

	private JSONObject runPrompt(JSONObject benchmark, BenchmarkConfig config, BenchmarkWorkspace workspace,
			Listener listener) throws Exception {
		long started = System.nanoTime();
		NeuGraph neuGraph = workspace.graph();
		try {
			neu.loadBenchmarkWorkspace(workspace, benchmark.getJSONObject("initial_graph"));

			// A fresh session per prompt, so nothing the agent pinned carries over.
			NeuMcpAgentService.Session session = neu.newBenchmarkAgentSession(neuGraph);
			activeSession.set(session);
			BenchmarkTranscript transcript = new BenchmarkTranscript(listener.agentListener(benchmark));
			String response = "";
			String agentFailure = null;
			try {
				String reply = session.run(config.model(),
						AIChatDisplay.normalizeReasoningEffort(config.model(), config.reasoningEffort()),
						neu.benchmarkClaudeConfigDir(), null, BenchmarkPrompts.agentPrompt(benchmark), transcript);
				response = reply == null ? "" : reply;
			} catch (McpAgent.StoppedException stopped) {
				throw new CancellationException();
			} catch (InterruptedException interrupted) {
				throw new CancellationException();
			} catch (Exception error) {
				throwIfCancelled();
				agentFailure = "The agent failed: " + error.getClass().getSimpleName() + ": " + error.getMessage();
			} finally {
				activeSession.compareAndSet(session, null);
				session.stop();
			}
			throwIfCancelled();
			if (agentFailure == null && transcript.toolCalls() == 0) {
				agentFailure = "The agent finished without calling a tool, so it never built anything.";
			}

			// The agent may leave a UI graph running (run_graph keep_running).
			if (neuGraph.graph != null) neuGraph.graph.stop();
			JSONObject finalGraph = neuGraph.graph == null ? new JSONObject() : neuGraph.graph.toJSON();

			activeGraph.set(neuGraph.graph);
			MagicHand hand = new MagicHand(neuGraph, neu.getCamera(), true);
			activeHand.set(hand);
			neuGraph.setNodeQuickInputs();
			JSONObject scored = BenchmarkScorer.scoreAgentRun(benchmark, neuGraph.graph, agentFailure,
					(inputs, outputContract) -> verifyInEditor(neuGraph, hand, inputs, outputContract));
			GeneratedTokenCounter.Count tokenCount = GeneratedTokenCounter.count(transcript.generatedText());
			scored.put("benchmark_id", benchmark.getString("id")).put("name", benchmark.getString("name"))
					.put("domain", benchmark.optString("domain")).put("status", "scored")
					.put("verification_mode", VERIFICATION_MODE)
					.put("duration_ms", elapsedMillis(started)).put("generated_tokens", tokenCount.tokens())
					.put("generated_tokens_estimated", tokenCount.estimated())
					.put("token_count_method", tokenCount.method()).put("token_count_scope", "visible_text")
					.put("tool_calls", transcript.toolCalls()).put("tool_errors", transcript.toolErrors());
			if (agentFailure != null) scored.put("error", agentFailure);
			// Always kept for the live inspector. run() strips them from the saved
			// history when the user turns retention off.
			scored.put("response", response).put("transcript", transcript.entries()).put("final_graph", finalGraph);
			return scored;
		} finally {
			stopActiveWork();
			neu.clearBenchmarkWorkspace(workspace);
		}
	}

	private JSONObject verifyInEditor(NeuGraph editorGraph, MagicHand hand, JSONObject inputs,
			JSONArray outputContract) {
		throwIfCancelled();
		for (String name : inputs.keySet()) {
			ModuleInputNode input = findInput(editorGraph.graph, name);
			if (input == null) throw new IllegalStateException("Missing module input '" + name + "'");
			int terminalId = hand.getTerminalId(input.getID(), "value");
			if (terminalId < 0) throw new IllegalStateException("Could not find the editor terminal for input '" + name + "'");
			Object moved = hand.executeCommand("goto " + terminalId);
			if (isMagicHandError(moved)) throw new IllegalStateException(String.valueOf(moved));
			Object changed = hand.executeCommand("set " + magicHandLiteral(inputs.get(name)));
			if (!(changed instanceof String message) || !message.startsWith("Value set on current target to:")) {
				throw new IllegalStateException("Magic Hand could not set input '" + name + "': " + changed);
			}
		}
		throwIfCancelled();
		activeGraph.set(editorGraph.graph);
		editorGraph.executeSynchronously();
		throwIfCancelled();
		JSONObject outputs = new JSONObject();
		for (int i = 0; i < outputContract.length(); i++) {
			String name = outputContract.getJSONObject(i).getString("name");
			ModuleOutputNode output = findOutput(editorGraph.graph, name);
			if (output == null) throw new IllegalStateException("Missing module output '" + name + "'");
			outputs.put(name, JSONObject.wrap(output.getAttribute("value").getValue()));
		}
		return outputs;
	}

	private void throwIfCancelled() {
		if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new CancellationException();
	}

	private static ModuleInputNode findInput(Graph graph, String name) {
		for (Node node : graph.getNodeList()) {
			if (node instanceof ModuleInputNode input && input.label.equals(name)) return input;
		}
		return null;
	}

	private static ModuleOutputNode findOutput(Graph graph, String name) {
		for (Node node : graph.getNodeList()) {
			if (node instanceof ModuleOutputNode output && output.label.equals(name)) return output;
		}
		return null;
	}

	private static boolean isMagicHandError(Object value) {
		if (!(value instanceof String text)) return false;
		String normalized = text.trim().toLowerCase();
		return normalized.startsWith("error") || normalized.startsWith("invalid")
				|| normalized.startsWith("usage:") || normalized.contains("not found")
				|| normalized.startsWith("no current target");
	}

	private static String magicHandLiteral(Object value) {
		if (value instanceof Number || value instanceof Boolean) return String.valueOf(value);
		String text = value == null || value == JSONObject.NULL ? "" : String.valueOf(value);
		return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
				.replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t") + "\"";
	}

	private void stopActiveWork() {
		NeuMcpAgentService.Session session = activeSession.getAndSet(null);
		if (session != null) session.stop();
		Graph graph = activeGraph.getAndSet(null);
		if (graph != null) graph.stop();
		MagicHand hand = activeHand.getAndSet(null);
		if (hand != null) hand.destroy();
	}

	private static JSONObject failureResult(JSONObject benchmark, String status, String message) {
		return new JSONObject().put("benchmark_id", benchmark.getString("id")).put("name", benchmark.getString("name"))
				.put("domain", benchmark.optString("domain")).put("status", status).put("score", 0)
				.put("max_score", 100).put("passed", false).put("generated_tokens", JSONObject.NULL)
				.put("generated_tokens_estimated", false).put("token_count_method", "unavailable")
				.put("error", message);
	}

	private static boolean hasTokenCount(JSONObject result) {
		return result.has("generated_tokens") && !result.isNull("generated_tokens")
				&& result.opt("generated_tokens") instanceof Number;
	}

	private static Thread daemon(Runnable runnable, String name) {
		Thread thread = new Thread(runnable, name);
		thread.setDaemon(true);
		return thread;
	}

	private static long elapsedMillis(long started) {
		return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
	}

	private static double round(double value) {
		return Math.round(value * 1000d) / 1000d;
	}

	@Override
	public void close() {
		cancel();
		running.set(false);
		Future<?> run = activeRun;
		if (run != null) run.cancel(true);
		coordinator.shutdownNow();
		promptWorkers.shutdownNow();
	}
}
