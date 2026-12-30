package com.neoloom.mcp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.loom.agent.stats.AgentStats;
import com.loom.localmodels.LocalModelManager;
import com.neoloom.main.AgentGuidance;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.OllamaAgentOption;
import com.neoloom.mcp.OllamaClient.ModelInfo;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Runs {@link OllamaMcpAgent} against a scripted fake Ollama and a real MCP
 * server, covering the ways local models and servers misbehave.
 */
public final class OllamaMcpAgentTest {
	private static final String GLIMMER_ERROR =
			"parse Glimmer call to write_resource: missing ATEM function_calls wrapper";


	/** One scripted /api/chat reply: an HTTP status plus NDJSON lines (or an error body). */
	record Reply(int status, List<String> lines) {
		static Reply stream(String... lines) {
			return new Reply(200, List.of(lines));
		}

		static Reply error(int status, String message) {
			return new Reply(status, List.of(new JSONObject().put("error", message).toString()));
		}
	}

	static final class FakeOllama {
		final HttpServer server;
		final Deque<Reply> replies = new ConcurrentLinkedDeque<>();
		final List<JSONObject> chatRequests = new CopyOnWriteArrayList<>();
		volatile JSONArray capabilities = new JSONArray(List.of("completion", "tools"));
		volatile boolean modelMissing;
		volatile long stallMillis;

		FakeOllama() throws IOException {
			server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
			server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
			server.createContext("/api/version", exchange -> send(exchange, 200, "{\"version\":\"0.0-test\"}"));
			server.createContext("/api/show", exchange -> {
				exchange.getRequestBody().readAllBytes();
				if (modelMissing) {
					send(exchange, 404, "{\"error\":\"model 'ghost:latest' not found\"}");
					return;
				}
				send(exchange, 200, new JSONObject().put("capabilities", capabilities)
						.put("model_info", new JSONObject().put("test.context_length", 65536)).toString());
			});
			server.createContext("/api/chat", exchange -> {
				chatRequests.add(new JSONObject(
						new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
				Reply reply = replies.poll();
				if (reply == null) {
					reply = Reply.stream(done("(script exhausted)"));
				}
				if (reply.status() != 200) {
					send(exchange, reply.status(), reply.lines().get(0));
					return;
				}
				exchange.getResponseHeaders().set("Content-Type", "application/x-ndjson");
				exchange.sendResponseHeaders(200, 0);
				try (OutputStream out = exchange.getResponseBody()) {
					for (String line : reply.lines()) {
						out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
						out.flush();
						if (stallMillis > 0) {
							Thread.sleep(stallMillis);
						}
					}
				} catch (InterruptedException | IOException e) {
					// Client went away.
				}
			});
			server.start();
		}

		String url() {
			return "http://127.0.0.1:" + server.getAddress().getPort();
		}

		void stop() {
			server.stop(0);
		}

		private static void send(HttpExchange exchange, int status, String body) throws IOException {
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(status, bytes.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(bytes);
			}
		}
	}

	static String chunk(String content) {
		return new JSONObject().put("message", new JSONObject().put("role", "assistant").put("content", content))
				.put("done", false).toString();
	}

	static String toolCallChunk(String name, Object arguments) {
		JSONObject call = new JSONObject().put("function", new JSONObject().put("name", name).put("arguments",
				arguments));
		return new JSONObject().put("message", new JSONObject().put("role", "assistant").put("content", "")
				.put("tool_calls", new JSONArray().put(call))).put("done", false).toString();
	}

	static String done(String content) {
		return new JSONObject().put("message", new JSONObject().put("role", "assistant").put("content", content))
				.put("done", true).put("prompt_eval_count", 20).put("eval_count", 8).put("done_reason", "stop").toString();
	}

	static class RecordingListener implements McpAgent.Listener {
		final StringBuilder text = new StringBuilder();
		final List<String> calls = new ArrayList<>();
		final List<String> results = new ArrayList<>();
		final List<String> statuses = new ArrayList<>();

		@Override
		public synchronized void onText(String delta) {
			text.append(delta);
		}

		@Override
		public synchronized void onToolCall(String tool, String argumentsPreview) {
			calls.add(tool + " " + argumentsPreview);
		}

		@Override
		public synchronized void onToolResult(String tool, boolean isError, String resultPreview) {
			results.add((isError ? "ERR " : "OK ") + tool + " " + resultPreview);
		}

		@Override
		public synchronized void onStatus(String status) {
			statuses.add(status);
		}
	}

	@Test
	void regression() throws Exception {
		main(new String[] {});
	}

	public static void main(String[] args) throws Exception {
		Path root = Files.createTempDirectory("ollama-agent-test-");
		System.setProperty("app.dir", root.toString());
		AppDirs.init("OllamaMcpAgentTest");
		check(Files.isSameFile(NeuFiles.settings().toPath().getParent(), root), "settings must be isolated");
		McpServer mcp = new McpServer("neu", "Neu", "test", null);
		AtomicInteger graphReads = new AtomicInteger();
		mcp.addTool(new McpServer.Tool("get_graph", null, "Returns the graph.",
				new JSONObject().put("type", "object").put("properties", new JSONObject())
						.put("additionalProperties", false),
				null, (arguments, context) -> McpServer.ToolResult.ok("GRAPH#" + graphReads.incrementAndGet())));
		mcp.addTool(new McpServer.Tool("run_magichand", null, "Runs a script.",
				new JSONObject("{\"type\":\"object\",\"properties\":{\"script\":{\"type\":\"string\"}},"
						+ "\"required\":[\"script\"]}"),
				null, (arguments, context) -> McpServer.ToolResult.error("Error: bad script")));
		AtomicInteger writes = new AtomicInteger();
		mcp.addTool(new McpServer.Tool("write_resource", null, "Writes a resource.",
				new JSONObject().put("type", "object"), null,
				(arguments, context) -> McpServer.ToolResult.ok("WRITE#" + writes.incrementAndGet())));
		mcp.start(0);
		FakeOllama ollama = new FakeOllama();
		try {
			nativeToolsWithStringArguments(mcp, ollama);
			glimmerRetriesDroppedReply(mcp, ollama, writes);
			glimmerFallsBackAfterRetry(mcp, ollama, writes);
			glimmerRecoveryIsBounded(mcp, ollama);
			toolsUnsupportedFallsBackToText(mcp, ollama);
			thinkLevelUnsupportedRetries(mcp, ollama);
			transientErrorRetries(mcp, ollama);
			emptyRepliesAreNudged(mcp, ollama);
			cutOffRepliesAreSplitUp(mcp, ollama);
			configurableOptions(mcp, ollama);
			configurableStepLimit(mcp, ollama);
			missingModelExplains(mcp, ollama);
			unreachableServerExplains(mcp);
			parserAndFilterUnits();
			System.out.println("OllamaMcpAgentTest: all checks passed");
		} finally {
			ollama.stop();
			mcp.stop();
		}

	}

	private static String run(McpServer mcp, FakeOllama ollama, String effort, RecordingListener listener,
			AtomicBoolean cancel) throws Exception {
		String token = mcp.issueToken();
		try {
			return new OllamaMcpAgent(ollama::url).run(new McpAgent.Request("ollama:test-model", effort, "SYSTEM",
					"do the thing", mcp.endpoint(), token, cancel::get), listener);
		} finally {
			mcp.revokeToken(token);
		}
	}

	private static void reset(FakeOllama ollama) {
		ollama.replies.clear();
		ollama.chatRequests.clear();
		ollama.capabilities = new JSONArray(List.of("completion", "tools"));
		ollama.modelMissing = false;
		ollama.stallMillis = 0;
	}

	static void nativeToolsWithStringArguments(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		ollama.capabilities = new JSONArray(List.of("completion", "tools", "thinking"));
		// Arguments as a JSON string, and a prefixed name: both seen from real models.
		ollama.replies.add(Reply.stream(chunk("Looking first."), toolCallChunk("functions.get_graph", "{}"),
				done("")));
		ollama.replies.add(Reply.stream(chunk("All <thi"), chunk("nk>secret</think> done"), done(".")));
		RecordingListener listener = new RecordingListener();
		String answer = run(mcp, ollama, "high", listener, new AtomicBoolean());
		var stats = AgentStats.read(1);
		var usage = stats.models().getFirst();
		check(usage.input() == 40 && usage.generated() == 16 && usage.cost() == 0, "Both Ollama steps counted");
		check(stats.tools().isEmpty() && stats.servers().isEmpty(), "Built-in get_graph excluded");
		check(answer.equals("All  done."), "answer: '" + answer + "'");
		check(listener.calls.size() == 1 && listener.calls.get(0).startsWith("get_graph"), "calls " + listener.calls);
		check(!listener.text.toString().contains("secret"), "think hidden: " + listener.text);
		JSONObject second = ollama.chatRequests.get(1);
		check("high".equals(second.optString("think")), "think level passed");
		check(second.getJSONObject("options").getInt("num_ctx") == LocalModelManager.get().profile().contextTokens(),
				"num_ctx follows this computer's profile");
		JSONObject options = second.getJSONObject("options");
		check(options.getDouble("temperature") == 0.2 && options.getInt("top_k") == 40
				&& options.getDouble("top_p") == 0.9 && options.getDouble("repeat_penalty") == 1.05,
				"agent sampling defaults: " + options);
		ModelInfo unlimited = new ModelInfo("m", java.util.Set.of(), 0);
		check(OllamaMcpAgent.numCtx(unlimited, "http://gpu-box.invalid:11434", 0) == OllamaMcpAgent.DEFAULT_NUM_CTX,
				"another computer's memory isn't this profile's business");
		JSONArray messages = second.getJSONArray("messages");
		JSONObject toolMessage = messages.getJSONObject(messages.length() - 1);
		check("tool".equals(toolMessage.getString("role")) && "get_graph".equals(toolMessage.getString("tool_name"))
				&& toolMessage.getString("content").startsWith("GRAPH#"), "tool message " + toolMessage);
		JSONObject tool = second.getJSONArray("tools").getJSONObject(0).getJSONObject("function");
		check(!tool.getJSONObject("parameters").has("additionalProperties"), "schema cleaned for Ollama");
	}

	static void glimmerRetriesDroppedReply(McpServer mcp, FakeOllama ollama, AtomicInteger writes) throws Exception {
		reset(ollama);
		int before = writes.get();
		// Even a complete-looking call in an unfinished stream must stay unapplied.
		ollama.replies.add(Reply.stream(toolCallChunk("write_resource", new JSONObject().put("content", "discard")),
				new JSONObject().put("error", GLIMMER_ERROR).toString()));
		ollama.replies.add(Reply.stream(toolCallChunk("write_resource", new JSONObject().put("content", "ok")), done("")));
		ollama.replies.add(Reply.stream(done("Written.")));
		RecordingListener listener = new RecordingListener();
		String answer = run(mcp, ollama, null, listener, new AtomicBoolean());
		check(answer.equals("Written.") && writes.get() == before + 1, "retry must write exactly once");
		JSONObject retry = ollama.chatRequests.get(1);
		JSONArray messages = retry.getJSONArray("messages");
		check(retry.has("tools") && messages.getJSONObject(messages.length() - 1).getString("content")
				.contains("function_calls"), "native retry with format correction");
		check(!messages.toString().contains("discard"), "failed stream leaked into history");
		check(!ollama.chatRequests.get(2).getJSONArray("messages").toString().contains("ATEM"),
				"the corrective hint should only apply to the retry");
		check(listener.calls.size() == 1 && listener.calls.get(0).contains("ok"), "calls " + listener.calls);
	}

	static void glimmerFallsBackAfterRetry(McpServer mcp, FakeOllama ollama, AtomicInteger writes) throws Exception {
		reset(ollama);
		int before = writes.get();
		ollama.replies.add(Reply.stream(toolCallChunk("get_graph", new JSONObject()), done("")));
		ollama.replies.add(Reply.error(500, GLIMMER_ERROR));
		ollama.replies.add(Reply.error(500, GLIMMER_ERROR));
		ollama.replies.add(Reply.stream(done("<tool_call>{\"name\":\"write_resource\",\"arguments\":{}}</tool_call>")));
		ollama.replies.add(Reply.stream(done("Done.")));
		RecordingListener listener = new RecordingListener();
		String answer = run(mcp, ollama, null, listener, new AtomicBoolean());
		check(answer.equals("Done.") && writes.get() == before + 1, "text retry must write exactly once");
		JSONObject fallback = ollama.chatRequests.get(3);
		check(!fallback.has("tools") && !ollama.chatRequests.get(4).has("tools"), "stay in text mode");
		JSONArray history = fallback.getJSONArray("messages");
		check(!history.toString().contains("ATEM") && !history.getJSONObject(2).has("tool_calls"),
				"native instructions or calls left in text mode");
		check(history.getJSONObject(2).getString("content").contains("<tool_call>")
				&& history.getJSONObject(3).getString("content").contains("Result of get_graph:\nGRAPH#"),
				"prior work preserved in text format");
		check(listener.calls.size() == 2, "earlier calls must not be replayed");
	}

	static void glimmerRecoveryIsBounded(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		for (int i = 0; i < 3; i++) {
			ollama.replies.add(Reply.error(500, GLIMMER_ERROR));
		}
		try {
			run(mcp, ollama, null, new RecordingListener(), new AtomicBoolean());
			throw new AssertionError("persistent parse failure must stop");
		} catch (OllamaClient.OllamaException e) {
			check(ollama.chatRequests.size() == 3 && e.getMessage().contains(GLIMMER_ERROR), "bounded retries");
		}
	}

	static void toolsUnsupportedFallsBackToText(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		ollama.replies.add(Reply.error(400, "registry.ollama.ai/library/test-model does not support tools"));
		ollama.replies.add(Reply.stream(chunk("Checking.\n<tool_call>{\"name\": \"neu.get_graph\", "),
				done("\"arguments\": {}}</tool_call>")));
		ollama.replies.add(Reply.stream(done("Finished.")));
		RecordingListener listener = new RecordingListener();
		String answer = run(mcp, ollama, "off", listener, new AtomicBoolean());
		check(answer.equals("Finished."), "text-mode answer " + answer);
		check(listener.calls.size() == 1, "text-mode call " + listener.calls);
		check(!listener.text.toString().contains("tool_call"), "raw call hidden: " + listener.text);
		check(listener.text.toString().contains("Checking."), "prose kept: " + listener.text);
		JSONObject retry = ollama.chatRequests.get(1);
		check(!retry.has("tools"), "no tools field after fallback");
		check(retry.getJSONArray("messages").getJSONObject(0).getString("content").contains("<tool_call>"),
				"text protocol in system prompt");
		JSONArray last = ollama.chatRequests.get(2).getJSONArray("messages");
		check(last.getJSONObject(last.length() - 1).getString("content").startsWith("Result of get_graph"),
				"text-mode result message");
	}

	static void thinkLevelUnsupportedRetries(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		ollama.capabilities = new JSONArray(List.of("completion", "tools", "thinking"));
		ollama.replies.add(Reply.error(400, "think value \"high\" is not supported for this model"));
		ollama.replies.add(Reply.stream(done("ok")));
		String answer = run(mcp, ollama, "high", new RecordingListener(), new AtomicBoolean());
		check(answer.equals("ok"), "think retry answer");
		check(ollama.chatRequests.get(1).optBoolean("think", false), "retried with think=true");
	}

	static void transientErrorRetries(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		ollama.replies.add(Reply.error(503, "server busy, please try again"));
		ollama.replies.add(Reply.stream(done("recovered")));
		String answer = run(mcp, ollama, null, new RecordingListener(), new AtomicBoolean());
		check(answer.equals("recovered"), "503 retried");
	}

	static void repeatedFailuresAreCutOff(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		for (int i = 0; i < 12; i++) {
			ollama.replies.add(Reply.stream(toolCallChunk("run_magichand", new JSONObject().put("script", "x")),
					done("")));
		}
		RecordingListener listener = new RecordingListener();
		String answer = run(mcp, ollama, null, listener, new AtomicBoolean());
		check(answer.startsWith("Stopping"), "cut off: " + answer);
		check(ollama.chatRequests.size() == 8, "stopped after 8 failures, got " + ollama.chatRequests.size());
		JSONArray messages = ollama.chatRequests.get(3).getJSONArray("messages");
		check(messages.getJSONObject(messages.length() - 1).getString("content").contains("Do not repeat it"),
				"repeat warning added");
	}

	static void emptyRepliesAreNudged(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		ollama.replies.add(Reply.stream(done("")));
		ollama.replies.add(Reply.stream(done("Here you go.")));
		String answer = run(mcp, ollama, null, new RecordingListener(), new AtomicBoolean());
		check(answer.equals("Here you go."), "nudged answer");
		JSONArray messages = ollama.chatRequests.get(1).getJSONArray("messages");
		check(messages.getJSONObject(messages.length() - 1).getString("content").contains("empty"), "nudge sent");
	}

	static void cutOffRepliesAreSplitUp(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		String huge = "<tool_call>{\"name\": \"run_magichand\", \"arguments\": {\"script\": \"set \\\"[" + "a|".repeat(4000);
		ollama.replies.add(Reply.stream(chunk(huge), new JSONObject()
				.put("message", new JSONObject().put("role", "assistant").put("content", "")).put("done", true)
				.put("done_reason", "length").toString()));
		ollama.replies.add(Reply.stream(done("Done in pieces.")));
		RecordingListener listener = new RecordingListener();
		String answer = run(mcp, ollama, null, listener, new AtomicBoolean());
		check(answer.equals("Done in pieces."), "recovered after cut-off: " + answer);
		JSONObject first = ollama.chatRequests.get(0);
		check(first.getJSONObject("options").getInt("num_predict") == OllamaMcpAgent
				.numPredict(first.getJSONObject("options").getInt("num_ctx"), 0), "output capped");
		JSONArray messages = ollama.chatRequests.get(1).getJSONArray("messages");
		JSONObject stub = messages.getJSONObject(messages.length() - 2);
		check(stub.getString("content").length() < 400, "truncated attempt kept as a stub: " + stub);
		check(messages.getJSONObject(messages.length() - 1).getString("content").contains("append"),
				"told to write in pieces");
		check(listener.calls.isEmpty(), "partial call not run: " + listener.calls);
	}

	static void configurableOptions(McpServer mcp, FakeOllama ollama) throws Exception {
		Path settings = NeuFiles.settings().toPath();
		JSONObject options = new JSONObject().put("num_ctx", 131072).put("num_predict", 1536)
				.put("temperature", 0).put("top_p", 0.75).put("top_k", 12).put("repeat_penalty", 1.1);
		JSONObject saved = new JSONObject().put(AgentGuidance.STEP_LIMIT, 1)
				.put(OllamaAgentOption.SETTINGS_KEY, options);
		Files.writeString(settings, saved.toString());
		reset(ollama);
		ollama.replies.add(Reply.error(500, "out of memory"));
		ollama.replies.add(Reply.stream(toolCallChunk("get_graph", new JSONObject()), done("")));
		ollama.replies.add(Reply.stream(done("Summary.")));
		check(run(mcp, ollama, null, new RecordingListener(), new AtomicBoolean()).equals("Summary."),
				"memory retry and step limit summary");
		check(ollama.chatRequests.size() == 3, "expected retry and summary");
		for (int i = 0; i < 3; i++) {
			// The model caps the first request, then the memory retry halves the window.
			JSONObject expected = new JSONObject(options.toString()).put("num_ctx", i == 0 ? 65536 : 32768);
			JSONObject actual = ollama.chatRequests.get(i).getJSONObject("options");
			check(expected.similar(actual), "options for request " + i + ": " + actual);
		}

		reset(ollama);
		options.put("num_ctx", 8192).put("num_predict", 16000).put("top_k", 1.5).put("temperature", "NaN");
		Files.writeString(settings, saved.toString());
		run(mcp, ollama, null, new RecordingListener(), new AtomicBoolean());
		JSONObject next = ollama.chatRequests.getFirst().getJSONObject("options");
		check(next.getInt("num_ctx") == 8192 && next.getInt("num_predict") == 8192, "reply fits new context");
		check(next.getInt("top_k") == 40 && next.getDouble("temperature") == 0.2 && next.getDouble("top_p") == 0.75,
				"only malformed settings fall back: " + next);
		Files.delete(settings);
	}

	static void configurableStepLimit(McpServer mcp, FakeOllama ollama) throws Exception {
		Path settings = NeuFiles.settings().toPath();
		check(AgentGuidance.stepLimit() == 40, "default step limit");
		for (String invalid : List.of("", "-1", "0.5", "4294967296", "off")) {
			Files.writeString(settings, new JSONObject().put(AgentGuidance.STEP_LIMIT, invalid).toString());
			check(AgentGuidance.parseStepLimit(invalid) == null && AgentGuidance.stepLimit() == 40,
					"invalid step limit must fall back to 40: " + invalid);
		}
		for (int limit : List.of(42, 0)) {
			reset(ollama);
			Files.writeString(settings, new JSONObject().put(AgentGuidance.STEP_LIMIT, limit).toString());
			for (int i = 0; i < 42; i++) {
				ollama.replies.add(Reply.stream(toolCallChunk("get_graph", new JSONObject()), done("")));
			}
			ollama.replies.add(Reply.stream(done("Finished.")));
			RecordingListener listener = new RecordingListener();
			String answer = run(mcp, ollama, null, listener, new AtomicBoolean());
			check(listener.calls.size() == 42 && answer.equals("Finished."), "continued past 40 steps");
			JSONObject last = ollama.chatRequests.getLast();
			check(last.has("tools") == (limit == 0), "only unlimited mode keeps tools after 42 steps");
			check(last.getJSONArray("messages").toString().contains("reached the step limit") == (limit == 42),
					"only a finite limit requests a summary");
		}
		// Unlimited runs still honor Stop and the consecutive failure guard.
		repeatedFailuresAreCutOff(mcp, ollama);
		stopInterruptsStream(mcp, ollama);
		Files.delete(settings);
	}

	static void missingModelExplains(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		ollama.modelMissing = true;
		try {
			run(mcp, ollama, null, new RecordingListener(), new AtomicBoolean());
			throw new AssertionError("missing model must fail");
		} catch (OllamaClient.OllamaException e) {
			check(e.getMessage().contains("ollama pull test-model"), "pull hint: " + e.getMessage());
		}
	}

	static void unreachableServerExplains(McpServer mcp) throws Exception {
		String token = mcp.issueToken();
		try {
			new OllamaMcpAgent(() -> "127.0.0.1:1").run(new McpAgent.Request("ollama:test-model", null, "S", "P",
					mcp.endpoint(), token, () -> false), new RecordingListener());
			throw new AssertionError("unreachable must fail");
		} catch (OllamaClient.OllamaException e) {
			check(e.getMessage().contains("Can't reach Ollama at http://127.0.0.1:1"), "reach hint: " + e.getMessage());
		} finally {
			mcp.revokeToken(token);
		}
	}

	static void stopInterruptsStream(McpServer mcp, FakeOllama ollama) throws Exception {
		reset(ollama);
		ollama.stallMillis = 400;
		List<String> lines = new ArrayList<>();
		for (int i = 0; i < 50; i++) {
			lines.add(chunk("word "));
		}
		lines.add(done(""));
		ollama.replies.add(new Reply(200, lines));
		AtomicBoolean cancel = new AtomicBoolean();
		Thread stopper = new Thread(() -> {
			try {
				Thread.sleep(1200);
			} catch (InterruptedException ignored) {
			}
			cancel.set(true);
		});
		stopper.start();
		long start = System.currentTimeMillis();
		try {
			run(mcp, ollama, null, new RecordingListener(), cancel);
			throw new AssertionError("stop must throw");
		} catch (McpAgent.StoppedException e) {
			long elapsed = System.currentTimeMillis() - start;
			check(elapsed < 5000, "stop was prompt: " + elapsed + "ms");
		}
	}

	static void parserAndFilterUnits() {
		List<String> tools = List.of("get_graph", "run_magichand");
		var fenced = ToolCallParser.fromText(
				"Sure:\n```json\n{\"tool\": \"run_magichand\", \"args\": {\"script\": \"create TextNode\"}}\n```",
				tools);
		check(fenced.calls().size() == 1 && fenced.calls().get(0).arguments().getString("script")
				.equals("create TextNode"), "fenced call");
		check(fenced.remainingText().equals("Sure:"), "fence removed: " + fenced.remainingText());

		var bare = ToolCallParser.fromText("I'll call {\"name\":\"GET_GRAPH\",\"arguments\":\"{}\"} now", tools);
		check(bare.calls().size() == 1 && bare.calls().get(0).name().equals("get_graph"), "bare call");

		var prose = ToolCallParser.fromText("The config is {\"name\": \"unrelated\", \"value\": 3}.", tools);
		check(prose.calls().isEmpty(), "ordinary JSON is not a call");

		var nested = ToolCallParser.fromText("{\"tool_calls\":[{\"function\":{\"name\":\"get_graph\","
				+ "\"arguments\":{}}}]}", tools);
		check(nested.calls().size() == 1, "openai-style nesting");

		var braces = ToolCallParser.fromText(
				"{\"name\":\"run_magichand\",\"arguments\":{\"script\":\"set \\\"a}b{\\\"\"}}", tools);
		check(braces.calls().size() == 1 && braces.calls().get(0).arguments().getString("script").contains("a}b{"),
				"braces inside strings");

		StringBuilder shown = new StringBuilder();
		OllamaMcpAgent.StreamFilter filter = new OllamaMcpAgent.StreamFilter(new RecordingListener() {
			@Override
			public synchronized void onText(String delta) {
				shown.append(delta);
			}
		});
		for (String piece : new String[] { "a<", "too", "l_call>{x}</tool", "_call>b <", "th", "ink>hid", "den</th",
				"ink>c <d" }) {
			filter.accept(piece);
		}
		filter.finish();
		check(shown.toString().equals("ab c <d"), "stream filter: '" + shown + "'");

		List<JSONObject> messages = new ArrayList<>();
		messages.add(new JSONObject().put("role", "system").put("content", "s"));
		messages.add(new JSONObject().put("role", "user").put("content", "u"));
		for (int i = 0; i < 20; i++) {
			messages.add(new JSONObject().put("role", "tool").put("content", "x".repeat(5000)));
		}
		OllamaMcpAgent.compact(messages, 8192);
		long total = messages.stream().mapToLong(m -> m.getString("content").length()).sum();
		check(total < 8192 * 3, "compacted to " + total);
		check(messages.get(messages.size() - 1).getString("content").length() == 5000, "latest kept");

		List<JSONObject> writes = new ArrayList<>();
		writes.add(new JSONObject().put("role", "system").put("content", "s"));
		writes.add(new JSONObject().put("role", "user").put("content", "u"));
		for (int i = 0; i < 12; i++) {
			JSONObject call = new JSONObject().put("function", new JSONObject().put("name", "run_magichand")
					.put("arguments", new JSONObject().put("script", "append \"" + "[x|y] ".repeat(1500) + "\"")));
			writes.add(new JSONObject().put("role", "assistant").put("content", "")
					.put("tool_calls", new JSONArray().put(call)));
			writes.add(new JSONObject().put("role", "tool").put("content", "ok"));
		}
		OllamaMcpAgent.compact(writes, 8192);
		String oldScript = writes.get(2).getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function")
				.getJSONObject("arguments").getString("script");
		check(oldScript.length() < 2000 && oldScript.contains("already applied"), "old write shortened");
		String newScript = writes.get(writes.size() - 2).getJSONArray("tool_calls").getJSONObject(0)
				.getJSONObject("function").getJSONObject("arguments").getString("script");
		check(newScript.length() > 9000, "recent write kept");

		List<JSONObject> withImages = new ArrayList<>();
		OllamaMcpAgent.addToolImages(withImages, List.of("a"));
		OllamaMcpAgent.addToolImages(withImages, List.of("b", "c", "d", "e", "f"));
		check(!withImages.get(0).has("images") && withImages.get(0).getString("content").contains("removed"),
				"older tool images are dropped: " + withImages.get(0));
		check(withImages.get(1).getJSONArray("images").length() == OllamaMcpAgent.MAX_TOOL_IMAGES
				&& withImages.get(1).getJSONArray("images").getString(0).equals("c"),
				"newest tool images kept: " + withImages.get(1));

		check(OllamaClient.normalizeBaseUrl("localhost:11434/api/").equals("http://localhost:11434"), "url normalize");
		check(McpClient.encodeHeaderValue("tool").equals("tool")
				&& McpClient.encodeHeaderValue("ünï").startsWith("=?base64?"), "header encoding");
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
