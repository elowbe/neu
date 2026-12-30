package com.neoloom.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.agent.stats.AgentStats;
import com.loom.localmodels.LocalModelManager;
import com.neoloom.main.AgentGuidance;
import com.neoloom.main.OllamaAgentOption;
import com.neoloom.mcp.McpClient.CallResult;
import com.neoloom.mcp.McpClient.ToolInfo;
import com.neoloom.mcp.OllamaClient.ChatResult;
import com.neoloom.mcp.OllamaClient.ModelInfo;
import com.neoloom.mcp.OllamaClient.OllamaException;
import com.neoloom.mcp.ToolCallParser.Call;

/**
 * Runs a local Ollama model as an MCP agent. Ollama has no MCP support of its
 * own, so this class is the MCP client: it lists Neu's tools over MCP, offers
 * them to the model, and forwards each call back over MCP.
 * <p>
 * Local models vary widely, so the loop degrades rather than fails: models
 * without native tool calling get a text protocol, calls written as text are
 * recovered, unsupported {@code think} values are dropped, context is trimmed
 * before it overflows, and repeated failing calls are cut off.
 */
public final class OllamaMcpAgent implements McpAgent {

	static final int MAX_TOOL_RESULT_CHARS = 16_000;
	/** The most images one batch of tool calls shows a vision model. */
	static final int MAX_TOOL_IMAGES = 4;
	/** Marks the message holding tool images; Ollama ignores fields it does not know. */
	private static final String TOOL_IMAGES_KEY = "neu_tool_images";
	static final int DEFAULT_NUM_CTX = 32_768;
	static final int MIN_NUM_CTX = 8_192;
	/** Rough characters-per-token used to keep the transcript inside num_ctx. */
	static final double CHARS_PER_TOKEN = 3.0;
	private static final int MAX_REPEATED_FAILURES = 3;
	private static final int MAX_CONSECUTIVE_FAILURES = 8;
	private static final Duration TOOL_TIMEOUT = Duration.ofMinutes(16);
	/** How often one run steers the model away from oversized replies before giving up. */
	static final int MAX_OVERSIZE_RECOVERIES = 3;
	/** Tool-call arguments longer than this are shortened once they are no longer recent. */
	static final int MAX_OLD_ARGUMENT_CHARS = 1_200;
	/**
	 * Sent when a reply ran out of output tokens or stalled. Small models try to
	 * write a whole long prompt in one tool call, which fills the output window
	 * and the context; building it in tested pieces avoids both.
	 */
	static final String WRITE_IN_PIECES = "Write long text in pieces. In a project, split data, assets and "
			+ "logic into separate files. Use resource_map to find the current part. Use write_resource for each new file, "
			+ "append=true for more of the same file and patch_resource for edits. For inline text, start the node with a "
			+ "short first version (a few lines, or a handful of wildcard options), run_graph and check it with "
			+ "get_terminal_value, then add the rest over several run_magichand calls, each under about 1,500 "
			+ "characters: goto the text input, then append \"...\" to add a section, or patch \"old\" \"new\" to "
			+ "change part of it. Test after each piece. Never resend text the graph already has.";

	private final Supplier<String> ollamaUrl;

	public OllamaMcpAgent(Supplier<String> ollamaUrl) {
		this.ollamaUrl = ollamaUrl;
	}

	/** The conversation of the run in flight, for {@link #dumpTrace}. */
	private List<JSONObject> messages = List.of();

	@Override
	public String run(Request request, Listener listener) throws Exception {
		try {
			return runLoop(request, listener);
		} finally {
			dumpTrace(request.model());
		}
	}

	/**
	 * Writes the whole conversation sent to the model, untruncated, when the
	 * {@code neu.agent.traceDir} system property names a folder. For diagnosing
	 * how a local model works through a task.
	 */
	private void dumpTrace(String model) {
		String dir = System.getProperty("neu.agent.traceDir");
		if (dir == null || dir.isBlank() || messages.isEmpty()) {
			return;
		}
		try {
			Path folder = Path.of(dir);
			Files.createDirectories(folder);
			String name = String.valueOf(model).replaceAll("[^A-Za-z0-9._-]", "_") + "-" + System.currentTimeMillis()
					+ ".json";
			Files.writeString(folder.resolve(name), new JSONArray(messages).toString(1));
		} catch (IOException | RuntimeException e) {
			System.err.println("Could not write the agent trace: " + e.getMessage());
		}
	}

	private String runLoop(Request request, Listener listener) throws Exception {
		OllamaClient ollama = new OllamaClient(ollamaUrl);
		String model = OllamaClient.modelName(request.model());
		if (model.isBlank()) {
			throw new IOException("Pick an Ollama model first.");
		}
		String version = ollama.version();
		ModelInfo info = ollama.modelInfo(model);
		if (info.isEmbeddingOnly()) {
			throw new IOException("'" + model + "' is an embedding model and can't chat. Pick a chat model.");
		}

		McpClient mcp = new McpClient(request.endpoint(), request.token());
		List<ToolInfo> tools = mcp.listTools();
		List<String> toolNames = tools.stream().map(ToolInfo::name).toList();

		boolean nativeTools = info.supportsTools();
		boolean retryingGlimmerCall = false;
		Object think = thinkValue(request.reasoningEffort(), info);
		JSONObject options = OllamaAgentOption.load();
		int numCtx = numCtx(info, ollamaUrl.get(), options.optInt("num_ctx"));
		int maxTokens = options.optInt("num_predict");
		options.put("num_ctx", numCtx).put("num_predict", numPredict(numCtx, maxTokens));
		listener.onStatus("Ollama " + version + " · " + model + (nativeTools ? "" : " (text tool protocol)"));

		List<JSONObject> messages = new ArrayList<>();
		this.messages = messages;
		messages.add(new JSONObject().put("role", "system")
				.put("content", systemPrompt(request.systemPrompt(), tools, nativeTools)));
		JSONObject userMessage = new JSONObject().put("role", "user").put("content", request.prompt());
		boolean vision = info.capabilities().contains("vision");
		if (vision) {
			JSONArray images = encodeImages(request.images());
			if (!images.isEmpty()) {
				userMessage.put("images", images);
			}
		}
		messages.add(userMessage);

		Map<String, Integer> failuresBySignature = new HashMap<>();
		int consecutiveFailures = 0;
		int emptyReplies = 0;
		int oversizeRecoveries = 0;
		String lastVisible = "";

		int stepLimit = AgentGuidance.stepLimit();
		for (int step = 0; stepLimit == 0 || step < stepLimit; step++) {
			checkCancelled(request);
			compact(messages, numCtx);

			JSONObject body = new JSONObject().put("model", model).put("messages", new JSONArray(messages))
					.put("options", options);
			if (nativeTools && !tools.isEmpty()) {
				body.put("tools", ollamaTools(tools));
				if (retryingGlimmerCall) {
					// Keep the native-format hint out of later turns, especially a text fallback.
					body.getJSONArray("messages").put(new JSONObject().put("role", "user").put("content",
							"Ollama could not parse your last reply. No tools from that reply ran. "
									+ "Retry just the next tool call using the required ATEM function_calls wrapper."));
				}
			}
			if (think != null) {
				body.put("think", think);
			}

			StreamFilter filter = new StreamFilter(listener);
			ChatResult result;
			try {
				// Text-protocol replies carry raw JSON, so they are shown once parsed.
				result = ollama.chat(body, nativeTools ? filter::accept : null, listener::onThinking, request.cancelled(),
						listener::keepWaiting);
				AgentStats.tokens("ollama:" + model, result.promptTokens(), 0, 0, 0, result.outputTokens());
			} catch (OllamaException e) {
				boolean missingWrapper = e.missingGlimmerWrapper();
				if (nativeTools && missingWrapper && !retryingGlimmerCall) {
					retryingGlimmerCall = true;
					listener.onStatus("Ollama couldn't parse Glimmer's tool call. Retrying with a format reminder.");
					step--;
					continue;
				}
				if (nativeTools && (e.toolsUnsupported() || missingWrapper)) {
					nativeTools = false;
					messages.set(0, new JSONObject().put("role", "system")
							.put("content", systemPrompt(request.systemPrompt(), tools, false)));
					convertToolHistoryToText(messages, toolNames);
					if (missingWrapper) {
						messages.add(new JSONObject().put("role", "user").put("content",
								"No tools from your last reply ran. Retry the next call using the <tool_call> "
										+ "JSON format in the system instructions."));
					}
					listener.onStatus("Native tool calling failed for " + model + ". Switching to the text tool protocol.");
					step--;
					continue;
				}
				if (e.thinkingUnsupported() && think != null) {
					// Levels are gpt-oss only; others take a boolean, some nothing at all.
					think = think instanceof String ? Boolean.TRUE : null;
					step--;
					continue;
				}
				if (isOutOfMemory(e) && numCtx > MIN_NUM_CTX) {
					numCtx = Math.max(MIN_NUM_CTX, numCtx / 2);
					options.put("num_ctx", numCtx).put("num_predict", numPredict(numCtx, maxTokens));
					listener.onStatus("Not enough memory; retrying with a " + numCtx + "-token context.");
					step--;
					continue;
				}
				if (e.stalled() && oversizeRecoveries < MAX_OVERSIZE_RECOVERIES) {
					oversizeRecoveries++;
					listener.onStatus("The model stalled mid-reply; asking it to work in smaller steps.");
					messages.add(new JSONObject().put("role", "user").put("content",
							"Your last reply took too long and was dropped, so none of it was applied. It was "
									+ "probably too long for one reply. " + WRITE_IN_PIECES));
					continue;
				}
				throw e;
			} catch (InterruptedException e) {
				if (request.cancelled().getAsBoolean()) {
					throw new StoppedException();
				}
				throw e;
			}
			retryingGlimmerCall = false;
			filter.finish();

			List<Call> calls = ToolCallParser.fromNative(result.toolCalls(), toolNames);
			String visible;
			if (calls.isEmpty()) {
				ToolCallParser.Extraction extraction = ToolCallParser.fromText(result.content(), toolNames);
				calls = extraction.calls();
				visible = extraction.remainingText();
				if (!nativeTools || !calls.isEmpty()) {
					// Not streamed (text mode) or streamed with the call JSON in it.
					if (!nativeTools && !visible.isBlank()) {
						listener.onText(visible + "\n");
					}
				}
			} else {
				visible = ToolCallParser.stripThinking(result.content());
			}
			if (!visible.isBlank()) {
				lastVisible = visible;
			}

			if (calls.isEmpty() && "length".equals(result.doneReason())
					&& oversizeRecoveries < MAX_OVERSIZE_RECOVERIES) {
				// Cut off mid-reply, most often mid tool call. Keep only a stub of the
				// truncated text: the full attempt would eat the context it ran out of.
				oversizeRecoveries++;
				listener.onStatus("The reply hit the output limit; asking the model to work in smaller steps.");
				messages.add(new JSONObject().put("role", "assistant")
						.put("content", McpAgent.preview(result.content(), 300) + " [cut off by the output limit]"));
				messages.add(new JSONObject().put("role", "user").put("content",
						"Your last reply hit the output limit (" + options.getInt("num_predict")
								+ " tokens) and was cut off, so "
								+ "nothing in it was applied. " + WRITE_IN_PIECES
								+ " If you were answering the user, give a shorter answer."));
				continue;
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
				if ("length".equals(result.doneReason())) {
					listener.onStatus("The reply was cut off by the output limit.");
				}
				return visible;
			}
			emptyReplies = 0;

			JSONObject assistant = new JSONObject().put("role", "assistant").put("content", result.content());
			if (nativeTools && result.toolCalls() != null && !result.toolCalls().isEmpty()) {
				assistant.put("tool_calls", result.toolCalls());
			}
			messages.add(assistant);

			List<String> toolImages = new ArrayList<>();
			for (Call call : calls) {
				checkCancelled(request);
				String resultText;
				boolean isError;
				listener.onToolStart(null, call.name(), call.arguments());
				if (!toolNames.contains(call.name())) {
					resultText = "There is no tool named '" + call.name() + "'. Available tools: "
							+ String.join(", ", toolNames) + ".";
					isError = true;
					listener.onToolResult(call.name(), true, resultText);
				} else {
					List<String> images = List.of();
					try {
						CallResult callResult = mcp.callTool(call.name(), call.arguments(), TOOL_TIMEOUT);
						resultText = callResult.text();
						isError = callResult.isError();
						images = callResult.images();
						toolImages.addAll(callResult.images());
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
				messages.add(toolMessage(call.name(), truncate(resultText), nativeTools));
			}
			if (vision && !toolImages.isEmpty()) {
				addToolImages(messages, toolImages);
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
		compact(messages, numCtx);
		JSONObject body = new JSONObject().put("model", model).put("messages", new JSONArray(messages))
				.put("options", options);
		StreamFilter filter = new StreamFilter(listener);
		ChatResult wrapUp = ollama.chat(body, filter::accept, listener::onThinking, request.cancelled(),
				listener::keepWaiting);
		AgentStats.tokens("ollama:" + model, wrapUp.promptTokens(), 0, 0, 0, wrapUp.outputTokens());
		filter.finish();
		return ToolCallParser.stripThinking(wrapUp.content());
	}

	// ------------------------------------------------------------------
	// Helpers
	// ------------------------------------------------------------------

	private static void checkCancelled(Request request) throws StoppedException {
		if (request.cancelled().getAsBoolean()) {
			throw new StoppedException();
		}
	}

	private static boolean isOutOfMemory(OllamaException e) {
		String message = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
		return message.contains("memory") || message.contains("cudamalloc");
	}

	/** Maps the picker's local effort values onto Ollama's {@code think}. */
	static Object thinkValue(String effort, ModelInfo info) {
		if (!info.supportsThinking()) {
			return null;
		}
		String value = effort == null ? "off" : effort.trim().toLowerCase(java.util.Locale.ROOT);
		return switch (value) {
		case "off", "none", "" -> Boolean.FALSE;
		case "on" -> Boolean.TRUE;
		case "low", "medium", "high" -> value;
		default -> Boolean.TRUE;
		};
	}

	/** Auto uses the local memory profile or the remote default, within the model’s limit. */
	static int numCtx(ModelInfo info, String serverUrl, int preferred) {
		String override = System.getenv("NEU_OLLAMA_NUM_CTX");
		if (override != null) {
			try {
				return Math.max(2048, Integer.parseInt(override.trim()));
			} catch (NumberFormatException ignored) {
				// Use the computed value.
			}
		}
		if (preferred == 0) {
			preferred = LocalModelManager.isLocalUrl(serverUrl) ? LocalModelManager.get().profile().contextTokens()
					: DEFAULT_NUM_CTX;
		}
		return info.contextLength() > 0 ? Math.min(info.contextLength(), preferred) : preferred;
	}

	/**
	 * By default caps one reply at a quarter of the context (at least 4,096 tokens, enough
	 * for thinking plus a normal tool call). Without a cap a model writing a
	 * huge tool call runs until the context is full and then fails; with one it
	 * is cut off early and told to write in pieces.
	 */
	static int numPredict(int numCtx, int maxTokens) {
		String override = System.getenv("NEU_OLLAMA_NUM_PREDICT");
		if (override != null) {
			try {
				return Math.max(512, Integer.parseInt(override.trim()));
			} catch (NumberFormatException ignored) {
				// Use the computed value.
			}
		}
		return Math.min(numCtx, maxTokens > 0 ? maxTokens : Math.max(4096, numCtx / 4));
	}

	static JSONArray ollamaTools(List<ToolInfo> tools) {
		JSONArray array = new JSONArray();
		for (ToolInfo tool : tools) {
			JSONObject parameters = new JSONObject(tool.inputSchema().toString());
			// Some Ollama templates choke on JSON Schema keywords they do not know.
			parameters.remove("additionalProperties");
			parameters.remove("$schema");
			if (!parameters.has("properties")) {
				parameters.put("properties", new JSONObject());
			}
			array.put(new JSONObject().put("type", "function").put("function", new JSONObject()
					.put("name", tool.name()).put("description", tool.description()).put("parameters", parameters)));
		}
		return array;
	}

	static String systemPrompt(String base, List<ToolInfo> tools, boolean nativeTools) {
		if (nativeTools || tools.isEmpty()) {
			return base;
		}
		StringBuilder prompt = new StringBuilder(base == null ? "" : base);
		prompt.append("\n\n# Calling tools\n");
		prompt.append("You call a tool by replying with a JSON object on its own, inside <tool_call> tags:\n");
		prompt.append("<tool_call>{\"name\": \"").append(tools.getFirst().name())
				.append("\", \"arguments\": {}}</tool_call>\n");
		prompt.append("Call one tool per reply and wait for its result, which arrives in the next message. ");
		prompt.append("When the task is done, reply in plain text with no tool call.\n\n");
		prompt.append("Available tools:\n");
		for (ToolInfo tool : tools) {
			prompt.append("- ").append(tool.name()).append(": ").append(tool.description()).append("\n  arguments: ")
					.append(Objects.requireNonNullElse(tool.inputSchema().optJSONObject("properties"), new JSONObject()))
					.append('\n');
		}
		return prompt.toString();
	}

	/** The images as base64 for a vision model's message; unreadable files are skipped. */
	static JSONArray encodeImages(List<Path> images) {
		JSONArray encoded = new JSONArray();
		for (Path image : images) {
			try {
				encoded.put(Base64.getEncoder().encodeToString(Files.readAllBytes(image)));
			} catch (IOException e) {
				// The prompt still names the file, so the model can say it is missing.
			}
		}
		return encoded;
	}

	/**
	 * Shows a vision model the images the last tool calls returned, as a user
	 * message since tool messages can't carry images on every model. Only the
	 * newest images stay attached; older ones would fill the context.
	 */
	static void addToolImages(List<JSONObject> messages, List<String> images) {
		for (JSONObject message : messages) {
			if (message.optBoolean(TOOL_IMAGES_KEY)) {
				message.remove("images");
				message.remove(TOOL_IMAGES_KEY);
				message.put("content", message.optString("content") + " [images removed to save context]");
			}
		}
		List<String> shown = images.subList(Math.max(0, images.size() - MAX_TOOL_IMAGES), images.size());
		messages.add(new JSONObject().put("role", "user")
				.put("content", shown.size() == 1 ? "The image returned by the tool call above."
						: "The " + shown.size() + " images returned by the tool calls above.")
				.put("images", new JSONArray(shown)).put(TOOL_IMAGES_KEY, true));
	}

	/** Keep completed work visible without teaching the model to repeat the native format. */
	private static void convertToolHistoryToText(List<JSONObject> messages, List<String> toolNames) {
		for (int i = 0; i < messages.size(); i++) {
			JSONObject message = messages.get(i);
			if ("tool".equals(message.optString("role"))) {
				messages.set(i, toolMessage(message.getString("tool_name"), message.getString("content"), false));
			} else if (message.has("tool_calls")) {
				StringBuilder text = new StringBuilder(message.optString("content"));
				for (Call call : ToolCallParser.fromNative(message.getJSONArray("tool_calls"), toolNames)) {
					if (!text.isEmpty()) {
						text.append('\n');
					}
					text.append("<tool_call>").append(new JSONObject().put("name", call.name())
							.put("arguments", call.arguments())).append("</tool_call>");
				}
				message.remove("tool_calls");
				message.put("content", text.toString());
			}
		}
	}

	private static JSONObject toolMessage(String tool, String text, boolean nativeTools) {
		if (nativeTools) {
			return new JSONObject().put("role", "tool").put("tool_name", tool).put("content", text);
		}
		return new JSONObject().put("role", "user").put("content", "Result of " + tool + ":\n" + text);
	}

	static String truncate(String text) {
		if (text == null) {
			return "";
		}
		if (text.length() <= MAX_TOOL_RESULT_CHARS) {
			return text;
		}
		int head = MAX_TOOL_RESULT_CHARS * 3 / 4;
		int tail = MAX_TOOL_RESULT_CHARS - head;
		return text.substring(0, head) + "\n... [" + (text.length() - MAX_TOOL_RESULT_CHARS)
				+ " characters omitted] ...\n" + text.substring(text.length() - tail);
	}

	/**
	 * Keeps the transcript inside the context window by blanking the oldest tool
	 * results first. The system prompt, the request and the latest exchanges are
	 * never touched.
	 */
	static void compact(List<JSONObject> messages, int numCtx) {
		long budget = (long) (numCtx * CHARS_PER_TOKEN * 0.8);
		long total = 0;
		for (JSONObject message : messages) {
			total += size(message);
		}
		int protectedTail = 6;
		for (int i = 2; i < messages.size() - protectedTail && total > budget; i++) {
			JSONObject message = messages.get(i);
			boolean toolResult = "tool".equals(message.optString("role"))
					|| message.optString("content").startsWith("Result of ");
			String content = message.optString("content");
			if (!toolResult || content.length() < 400) {
				continue;
			}
			String replacement = (message.optString("role").equals("tool") ? "" : "Result of (earlier call):\n")
					+ "[earlier tool output removed to save context; call the tool again if you need it]";
			total -= content.length() - replacement.length();
			message.put("content", replacement);
		}
		// Then the long text of earlier tool calls (whole prompts, scripts): it is
		// in the graph now, where the model can read it back.
		for (int i = 2; i < messages.size() - protectedTail && total > budget; i++) {
			JSONObject message = messages.get(i);
			if (!"assistant".equals(message.optString("role"))) {
				continue;
			}
			long before = size(message);
			JSONArray toolCalls = message.optJSONArray("tool_calls");
			if (toolCalls != null) {
				for (int c = 0; c < toolCalls.length(); c++) {
					JSONObject function = toolCalls.optJSONObject(c) == null ? null
							: toolCalls.getJSONObject(c).optJSONObject("function");
					if (function != null && function.opt("arguments") instanceof JSONObject arguments) {
						shortenStrings(arguments);
					}
				}
			} else if (message.optString("content").length() > MAX_OLD_ARGUMENT_CHARS * 2) {
				// Text protocol: the call is in the content.
				message.put("content", shortenText(message.optString("content")));
			}
			total -= before - size(message);
		}
		// Still too big: shorten the recent results too, but never the newest one.
		for (int i = Math.max(2, messages.size() - protectedTail); i < messages.size() - 1 && total > budget; i++) {
			JSONObject message = messages.get(i);
			String content = message.optString("content");
			boolean toolResult = "tool".equals(message.optString("role")) || content.startsWith("Result of ");
			if (!toolResult || content.length() <= 2000) {
				continue;
			}
			String shortened = content.substring(0, 1500) + "\n... [shortened to save context]";
			total -= content.length() - shortened.length();
			message.put("content", shortened);
		}
	}

	private static long size(JSONObject message) {
		JSONArray toolCalls = message.optJSONArray("tool_calls");
		return message.optString("content").length() + 200L + (toolCalls == null ? 0 : toolCalls.toString().length());
	}

	private static void shortenStrings(JSONObject arguments) {
		for (String key : arguments.keySet()) {
			if (arguments.opt(key) instanceof String value && value.length() > MAX_OLD_ARGUMENT_CHARS) {
				arguments.put(key, shortenText(value));
			}
		}
	}

	private static String shortenText(String text) {
		int head = MAX_OLD_ARGUMENT_CHARS * 2 / 3;
		int tail = MAX_OLD_ARGUMENT_CHARS / 4;
		return text.substring(0, head) + "\n... [" + (text.length() - head - tail)
				+ " characters already applied; omitted to save context. Read the node's value if you need it] ...\n"
				+ text.substring(text.length() - tail);
	}

	/** Streams visible text, hiding {@code <think>} and {@code <tool_call>} spans. */
	static final class StreamFilter {
		private final Listener listener;
		private final StringBuilder pending = new StringBuilder();
		private String hiddenUntil;

		StreamFilter(Listener listener) {
			this.listener = listener;
		}

		void accept(String delta) {
			pending.append(delta);
			drain(false);
		}

		void finish() {
			drain(true);
		}

		private void drain(boolean end) {
			while (pending.length() > 0) {
				if (hiddenUntil != null) {
					boolean thought = "</think>".equals(hiddenUntil);
					int close = pending.indexOf(hiddenUntil);
					if (close < 0) {
						// Keep enough to detect a split closing tag.
						int keep = end ? 0 : Math.min(pending.length(), hiddenUntil.length());
						if (thought && pending.length() > keep) {
							listener.onThinking(pending.substring(0, pending.length() - keep));
						}
						pending.delete(0, pending.length() - keep);
						return;
					}
					if (thought && close > 0) {
						listener.onThinking(pending.substring(0, close));
					}
					pending.delete(0, close + hiddenUntil.length());
					hiddenUntil = null;
					continue;
				}
				int open = pending.indexOf("<");
				if (open < 0) {
					emit(pending.length());
					return;
				}
				if (open > 0) {
					emit(open);
					continue;
				}
				String head = pending.toString();
				if (head.startsWith("<think>")) {
					pending.delete(0, 7);
					hiddenUntil = "</think>";
				} else if (head.startsWith("<tool_call>")) {
					pending.delete(0, 11);
					hiddenUntil = "</tool_call>";
				} else if (!end && ("<think>".startsWith(head) || "<tool_call>".startsWith(head))) {
					return; // Could still become a tag.
				} else {
					emit(1);
				}
			}
		}

		private void emit(int count) {
			String text = pending.substring(0, count);
			pending.delete(0, count);
			if (!text.isEmpty()) {
				listener.onText(text);
			}
		}
	}
}
