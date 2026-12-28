package com.neoloom.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.main.Env;
import com.loom.agent.stats.AgentStats;
import com.loom.graph.Graph;
import com.loom.graph.nodes.LFM3TextNode;
import com.loom.localmodels.LocalModelManager;
import com.loom.systemone.LFM3Support;
import com.loom.systemone.SystemOneSupport;
import com.neoloom.main.AgentGuidance;
import com.neoloom.mcp.McpClient.CallResult;
import com.neoloom.mcp.McpClient.ToolInfo;
import com.neoloom.mcp.ToolCallParser.Call;

/**
 * Runs Liquid AI's LFM3-1.7B on this computer as an MCP agent, through the same
 * Python worker {@link LFM3TextNode} uses, so it needs no model server. Like
 * {@link OllamaMcpAgent} it is the MCP client: it lists Neu's tools, hands their
 * schemas to LFM3's chat template, and forwards the calls it writes back over MCP.
 * <p>
 * The model stays loaded between steps and turns; Settings' model manager, or
 * closing Neu, unloads it.
 */
public final class LocalMcpAgent implements McpAgent {

	/** The model picker's group for models that run inside Neu. */
	public static final String PROVIDER = "local";
	/** The only local model so far; also its name in the picker. */
	public static final String LFM3_TEXT = LFM3Support.TEXT;

	/** Environment setting naming an adapter directory the agent's LFM3 loads. */
	static final String ADAPTER_SETTING = "NEU_LFM3_AGENT_ADAPTER";
	/** Room for reasoning plus a tool call; a step that runs out retries without reasoning. */
	static final int MAX_TOKENS = 8192;
	/** LFM3's max_position_embeddings. */
	static final int MODEL_CONTEXT = 128_000;
	/** The first run installs Python packages and downloads about 4 GB of weights. */
	static final int TIMEOUT_SECONDS = 7200;
	private static final int MAX_REPEATED_FAILURES = 3;
	private static final int MAX_CONSECUTIVE_FAILURES = 8;
	private static final Duration TOOL_TIMEOUT = Duration.ofMinutes(16);

	private volatile boolean cancelled;

	@Override
	public String run(Request request, Listener listener) throws Exception {
		String model = Objects.toString(request.model(), "").trim();
		model = model.regionMatches(true, 0, PROVIDER + ":", 0, PROVIDER.length() + 1)
				? model.substring(PROVIDER.length() + 1).trim()
				: model;
		if (!LFM3_TEXT.equalsIgnoreCase(model)) {
			throw new IOException("'" + model + "' is not a local model. Pick " + PROVIDER + ":" + LFM3_TEXT + ".");
		}
		McpClient mcp = new McpClient(request.endpoint(), request.token());
		List<ToolInfo> tools = mcp.listTools();
		List<String> toolNames = tools.stream().map(ToolInfo::name).toList();
		Map<String, JSONObject> schemas = new HashMap<>();
		for (ToolInfo tool : tools) {
			schemas.put(tool.name(), tool.inputSchema());
		}
		JSONArray toolSchemas = OllamaMcpAgent.ollamaTools(tools);
		boolean thinking = thinking(request.reasoningEffort());
		int numCtx = Math.min(MODEL_CONTEXT, LocalModelManager.get().profile().contextTokens());
		listener.onStatus(LFM3_TEXT + " on this computer" + (thinking ? " · thinking" : ""));
		if (!request.images().isEmpty()) {
			listener.onStatus(LFM3_TEXT + " reads text only; attached images reach it as file paths.");
		}

		List<JSONObject> messages = new ArrayList<>();
		messages.add(new JSONObject().put("role", "system").put("content", request.systemPrompt()));
		messages.add(new JSONObject().put("role", "user").put("content", request.prompt()));

		Map<String, Integer> failuresBySignature = new HashMap<>();
		int consecutiveFailures = 0;
		int emptyReplies = 0;
		String lastVisible = "";

		int stepLimit = AgentGuidance.stepLimit();
		for (int step = 0; stepLimit == 0 || step < stepLimit; step++) {
			checkCancelled(request);
			OllamaMcpAgent.compact(messages, numCtx);
			JSONObject response;
			try {
				response = generate(request, listener, job(messages, toolSchemas, thinking));
			} catch (IOException e) {
				if (thinking && String.valueOf(e.getMessage()).contains("Reasoning did not finish")) {
					thinking = false;
					listener.onStatus("Reasoning filled the output limit; continuing without reasoning.");
					step--;
					continue;
				}
				throw e;
			}

			ToolCallParser.Extraction extraction = ToolCallParser.fromText(response.optString("text"), toolNames);
			List<Call> calls = extraction.calls();
			String visible = extraction.remainingText();
			if (!visible.isBlank()) {
				listener.onText(visible + "\n");
				lastVisible = visible;
			}

			if (calls.isEmpty()) {
				if (visible.isBlank()) {
					if (++emptyReplies <= 2) {
						messages.add(new JSONObject().put("role", "assistant").put("content", ""));
						messages.add(new JSONObject().put("role", "user").put("content",
								"Your last reply was empty. Either call a tool to continue the task or give your "
										+ "final answer to the user."));
						continue;
					}
					return lastVisible.isBlank() ? "The model stopped without answering." : lastVisible;
				}
				return visible;
			}
			emptyReplies = 0;

			JSONArray toolCalls = new JSONArray();
			for (Call call : calls) {
				toolCalls.put(new JSONObject().put("type", "function")
						.put("function", new JSONObject().put("name", call.name()).put("arguments", call.arguments())));
			}
			JSONObject assistant = new JSONObject().put("role", "assistant").put("content", visible).put("tool_calls", toolCalls);
			// LFM3's template keeps reasoning for the turns after the last user message, as it was trained to.
			if (!response.optString("reasoning").isBlank()) {
				assistant.put("reasoning", response.getString("reasoning"));
			}
			messages.add(assistant);

			for (Call call : calls) {
				checkCancelled(request);
				JSONObject arguments = conform(call.arguments(), schemas.get(call.name()));
				String resultText;
				boolean isError;
				listener.onToolStart(null, call.name(), arguments);
				if (!toolNames.contains(call.name())) {
					resultText = "There is no tool named '" + call.name() + "'. Available tools: "
							+ String.join(", ", toolNames) + ".";
					isError = true;
					listener.onToolResult(call.name(), true, resultText);
				} else {
					List<String> images = List.of();
					try {
						CallResult callResult = mcp.callTool(call.name(), arguments, TOOL_TIMEOUT);
						resultText = callResult.text();
						isError = callResult.isError();
						images = callResult.images();
					} catch (IOException e) {
						checkCancelled(request);
						resultText = "The tool call failed: " + e.getMessage();
						isError = true;
					}
					listener.onToolResult(call.name(), isError, resultText, images);
				}

				if (isError) {
					consecutiveFailures++;
					int repeats = failuresBySignature.merge(call.signature(), 1, Integer::sum);
					if (repeats >= MAX_REPEATED_FAILURES) {
						resultText += "\n\nThis exact call has now failed " + repeats + " times. Do not repeat it. "
								+ "Change your approach, or stop and explain the problem to the user.";
					}
				} else {
					consecutiveFailures = 0;
				}
				messages.add(new JSONObject().put("role", "tool").put("content", OllamaMcpAgent.truncate(resultText)));
			}
			if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
				return "Stopping: the last " + consecutiveFailures + " tool calls all failed. "
						+ (lastVisible.isBlank() ? "" : "\n\n" + lastVisible);
			}
		}

		// Out of steps: ask for a wrap-up without tools.
		checkCancelled(request);
		messages.add(new JSONObject().put("role", "user").put("content",
				"You have reached the step limit. Without calling any more tools, summarize what you changed and "
						+ "what is left to do."));
		OllamaMcpAgent.compact(messages, numCtx);
		String wrapUp = generate(request, listener, job(messages, null, false)).optString("text");
		String summary = ToolCallParser.fromText(wrapUp, toolNames).remainingText();
		listener.onText(summary + "\n");
		return summary;
	}

	@Override
	public void cancel() {
		cancelled = true;
		Worker.INSTANCE.cancel(this);
	}

	/** Independent text-only inference, without the authoring session's history or tools. */
	String review(String instructions, String input, java.util.function.BooleanSupplier stopped) throws Exception {
		var messages = List.of(new JSONObject().put("role", "system").put("content", instructions),
				new JSONObject().put("role", "user").put("content", input));
		return Worker.INSTANCE.generate(this, job(messages, null, false), new Listener() {
			public void onText(String delta) {}
			public void onToolCall(String name, String arguments) {}
			public void onToolResult(String name, boolean error, String result) {}
		}, () -> {
			if (cancelled || stopped.getAsBoolean()) throw new StoppedException();
		}).optString("text");
	}

	private void checkCancelled(Request request) throws StoppedException {
		if (cancelled || request.cancelled().getAsBoolean()) {
			throw new StoppedException();
		}
	}

	private JSONObject generate(Request request, Listener listener, JSONObject job) throws Exception {
		try {
			return Worker.INSTANCE.generate(this, job, listener, () -> checkCancelled(request));
		} catch (InterruptedException e) {
			checkCancelled(request);
			throw e;
		}
	}

	/** One generation step. Sampling follows the model card, as LFM3TextNode's defaults do. */
	static JSONObject job(List<JSONObject> messages, JSONArray tools, boolean thinking) {
		JSONObject job = new JSONObject().put("backend", "lfm3").put("model", LFM3_TEXT).put("device", "auto")
				.put("max_tokens", MAX_TOKENS).put("output", "text").put("thinking", thinking)
				.put("temperature", 0.1).put("top_k", 50).put("repetition_penalty", 1.1)
				.put("messages", new JSONArray(messages));
		if (tools != null && !tools.isEmpty()) {
			job.put("tools", tools);
		}
		// A LoRA adapter or fine-tuned model directory (lfm3_finetune.py, train_lora.py) for the agent.
		String adapter = Env.get(ADAPTER_SETTING);
		if (adapter != null && !adapter.isBlank()) {
			job.put("adapter", adapter.strip());
		}
		return job;
	}

	/** The picker's local levels: "off" turns LFM3's reasoning off, anything else on. */
	static boolean thinking(String effort) {
		String value = effort == null ? "" : effort.trim().toLowerCase(Locale.ROOT);
		return !(value.isEmpty() || value.equals("off") || value.equals("none"));
	}

	/**
	 * XML tool calls carry no types, so a "42" meant as a string reads as a number.
	 * This puts each top-level argument back into the type its schema declares.
	 */
	static JSONObject conform(JSONObject arguments, JSONObject schema) {
		JSONObject properties = schema == null ? null : schema.optJSONObject("properties");
		if (properties == null) {
			return arguments;
		}
		JSONObject conformed = new JSONObject();
		for (String key : arguments.keySet()) {
			Object value = arguments.get(key);
			JSONObject property = properties.optJSONObject(key);
			String type = property == null ? "" : property.optString("type");
			conformed.put(key, switch (type) {
			case "string" -> value instanceof String ? value : value.toString();
			case "integer", "number" -> value instanceof String text ? parseNumber(text, value) : value;
			case "boolean" -> value instanceof String text && (text.trim().equalsIgnoreCase("true")
					|| text.trim().equalsIgnoreCase("false")) ? Boolean.valueOf(text.trim()) : value;
			default -> value;
			});
		}
		return conformed;
	}

	private static Object parseNumber(String text, Object fallback) {
		Object parsed = JSONObject.stringToValue(text.trim());
		return parsed instanceof Number ? parsed : fallback;
	}

	/** The interpreter that sets up and runs the LFM3 worker; LFM3TextNode's default unless changed. */
	static void setPythonCommand(String command) {
		Worker.INSTANCE.node.getAttribute("python-command").setValue(command);
	}

	interface CancelCheck {
		void check() throws StoppedException;
	}

	/**
	 * The one LFM3 worker every chat tab shares, so the model loads once. Steps
	 * from different tabs take turns, and Stop only ends the step of its own run.
	 */
	private static final class Worker {
		static final Worker INSTANCE = new Worker();

		private final LFM3TextNode node = new LFM3TextNode(new Graph());
		private final SystemOneSupport bridge = new SystemOneSupport(node, "lfm3");
		private volatile LocalMcpAgent active;

		private Worker() {
			node.getAttribute("keep-loaded").setValue(Boolean.TRUE);
		}

		synchronized JSONObject generate(LocalMcpAgent owner, JSONObject job, Listener listener, CancelCheck cancelled)
				throws Exception {
			bridge.begin();
			active = owner;
			Path staging = null;
			Thread relay = null;
			try {
				// Stop may have come while another tab's step held the worker.
				cancelled.check();
				staging = Files.createTempDirectory("neu-local-agent-");
				relay = relayStatus(listener);
				JSONObject response = bridge.submit(job, staging, TIMEOUT_SECONDS);
				var usage = response.optJSONObject("usage");
				if (usage != null) AgentStats.tokens(PROVIDER + ":" + LFM3_TEXT, usage.optLong("input_tokens"),
						usage.optLong("cached_tokens"), 0, 0, usage.optLong("output_tokens"));
				return response;
			} finally {
				active = null;
				if (relay != null) {
					relay.interrupt();
				}
				if (staging != null) {
					delete(staging);
				}
			}
		}

		void cancel(LocalMcpAgent owner) {
			if (active == owner) {
				bridge.cancel();
			}
		}

		/** Passes on setup and loading progress; the per-step "Generating" line is noise. */
		private Thread relayStatus(Listener listener) {
			node.setAttribute("status", null);
			Thread relay = new Thread(() -> {
				String last = null;
				while (!Thread.currentThread().isInterrupted()) {
					String status = Objects.toString(node.getAttribute("status").getValue(), "");
					if (!status.isEmpty() && !status.equals(last) && !status.startsWith("Generating")) {
						listener.onStatus(status);
					}
					last = status;
					try {
						Thread.sleep(250);
					} catch (InterruptedException e) {
						return;
					}
				}
			}, "local-agent-status");
			relay.setDaemon(true);
			relay.start();
			return relay;
		}

		private static void delete(Path dir) {
			try (var paths = Files.walk(dir)) {
				paths.sorted(Comparator.reverseOrder()).forEach(p -> {
					try {
						Files.deleteIfExists(p);
					} catch (IOException ignored) {
						// Temporary files; the OS cleans up the rest.
					}
				});
			} catch (IOException ignored) {
				// Already gone.
			}
		}
	}
}
