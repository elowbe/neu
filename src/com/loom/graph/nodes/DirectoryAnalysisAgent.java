package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.NumberConverter;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.gui.callbacks.StreamingCallback;
import com.loom.localmodels.LocalModelManager;
import com.loom.ollama.OllamaUtility;
@Deprecated
public class DirectoryAnalysisAgent extends Node {
    {
        nodeDescription = "Answers a query about files in a directory using an AI model, optional embedding/keyword/LLM relevance selection, and configurable file limits. Publishes analysis progress, selected files, confidence, final answer, and updated chat history.";
    }


	private AtomicBoolean shouldStop = new AtomicBoolean(false);
	private long startTime;
	private long timeoutMs;

	// Pattern for parsing thinking tags
	private static final Pattern THINKING_PATTERN = Pattern.compile("<think>(.*?)</think>(.*)", Pattern.DOTALL);

	public DirectoryAnalysisAgent(Graph graph) {
		super(graph);

		// Core inputs
		addAttribute(new Attribute(this, String.class, "directory", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "query", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));

		// Chatlog support
		addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));

		// Configuration inputs
		addAttribute(new Attribute(this, Integer.class, "timeoutSeconds", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "temperature", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "maxFilesToProcess", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "fileExtensions", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "maxFileSize", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "showThinking", IOState.INPUT, false));

		// NEW: Relevance filtering parameters
		addAttribute(new Attribute(this, Double.class, "relevanceThreshold", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "enableRelevanceFiltering", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "minRelevantFiles", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "adaptiveThreshold", IOState.INPUT, false));

		// NEW: LLM-based file selection parameters
		addAttribute(new Attribute(this, Boolean.class, "useLLMFileSelection", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "llmWeight", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "embeddingWeight", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "keywordWeight", IOState.INPUT, false));

		// Embedding configuration
		addAttribute(new Attribute(this, Boolean.class, "useEmbeddings", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "embeddingModel", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "maxCharsForEmbedding", IOState.INPUT, false));

		// Streaming outputs
		addAttribute(new Attribute(this, String.class, "currentThought", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "currentAction", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "progressLog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "filesProcessed", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "aiThinking", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "aiResponse", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "currentAnalysis", IOState.OUTPUT, false));

		// NEW: Enhanced outputs
		addAttribute(new Attribute(this, String.class, "filesSkipped", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "relevanceStats", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "relevantFilesSummary", IOState.OUTPUT, false));

		// Final outputs
		addAttribute(new Attribute(this, String.class, "finalAnswer", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "confidenceScore", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "processedFilesList", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "completed", IOState.OUTPUT, false));

		// Set defaults
		getAttribute("timeoutSeconds").setValue(300); // 5 minutes
		getAttribute("temperature").setValue(0.7);
		getAttribute("maxFilesToProcess").setValue(20);
		getAttribute("fileExtensions").setValue(".txt,.md,.java,.py,.js,.json,.xml,.yaml,.yml,.properties,.log");
		getAttribute("maxFileSize").setValue(1024 * 1024); // 1MB
		getAttribute("useEmbeddings").setValue(false);
		getAttribute("embeddingModel").setValue("nomic-embed-text");
		getAttribute("maxCharsForEmbedding").setValue(8000);
		getAttribute("showThinking").setValue(true);
		getAttribute("completed").setValue(false);

		// NEW: Relevance filtering defaults
		getAttribute("relevanceThreshold").setValue(0.3); // Skip files below this score
		getAttribute("enableRelevanceFiltering").setValue(true);
		getAttribute("minRelevantFiles").setValue(3); // Ensure at least this many files are processed
		getAttribute("adaptiveThreshold").setValue(0.1); // Lower threshold if not enough relevant files found

		// NEW: LLM file selection defaults
		getAttribute("useLLMFileSelection").setValue(true); // Enable LLM-based file path analysis
		getAttribute("llmWeight").setValue(0.4); // Weight for LLM path analysis
		getAttribute("embeddingWeight").setValue(0.4); // Weight for embedding similarity
		getAttribute("keywordWeight").setValue(0.2); // Weight for keyword matching
	}

	/**
	 * Container for AI response with thinking content
	 */
	private static class AIResponse {
		String thinking;
		String content;
		String rawResponse;

		AIResponse(String thinking, String content, String rawResponse) {
			this.thinking = thinking;
			this.content = content;
			this.rawResponse = rawResponse;
		}
	}

	/**
	 * Enhanced file information container with relevance tracking
	 */
	private static class FileInfo {
		Path path;
		long size;
		double relevanceScore;
		String content;
		JSONArray embeddings;
		boolean processed;
		boolean skipped;
		String skipReason;
		String extractedInfo; // NEW: Store key information extracted from file
		List<String> keyPoints; // NEW: Store key points from file

		FileInfo(Path path, long size) {
			this.path = path;
			this.size = size;
			this.relevanceScore = 0.0;
			this.processed = false;
			this.skipped = false;
			this.skipReason = "";
			this.embeddings = null;
			this.extractedInfo = "";
			this.keyPoints = new ArrayList<>();
		}
	}

	/**
	 * Enhanced analysis state container with knowledge retention
	 */
	private static class AnalysisState {
		String currentAnswer;
		List<String> keyFindings;
		List<FileInfo> processedFiles;
		List<FileInfo> skippedFiles; // NEW: Track skipped files
		double confidenceScore;
		int iterationCount;
		StringBuilder progressLog;
		JSONArray conversationHistory;
		Map<String, String> knowledgeBase; // NEW: Persistent knowledge from relevant files
		RelevanceStats relevanceStats; // NEW: Track relevance statistics

		AnalysisState() {
			this.currentAnswer = "";
			this.keyFindings = new ArrayList<>();
			this.processedFiles = new ArrayList<>();
			this.skippedFiles = new ArrayList<>();
			this.confidenceScore = 0.0;
			this.iterationCount = 0;
			this.progressLog = new StringBuilder();
			this.conversationHistory = new JSONArray();
			this.knowledgeBase = new HashMap<>();
			this.relevanceStats = new RelevanceStats();
		}
	}

	/**
	 * NEW: Track relevance statistics
	 */
	private static class RelevanceStats {
		int totalFiles;
		int relevantFiles;
		int skippedFiles;
		double avgRelevanceScore;
		double thresholdUsed;
		String filteringStrategy;

		RelevanceStats() {
			this.totalFiles = 0;
			this.relevantFiles = 0;
			this.skippedFiles = 0;
			this.avgRelevanceScore = 0.0;
			this.thresholdUsed = 0.0;
			this.filteringStrategy = "none";
		}

		public String toSummary() {
			return String.format("Total: %d, Relevant: %d, Skipped: %d, Avg Score: %.3f, Threshold: %.3f, Strategy: %s",
					totalFiles, relevantFiles, skippedFiles, avgRelevanceScore, thresholdUsed, filteringStrategy);
		}
	}

	/**
	 * Chat completion result container
	 */
	public static class ChatCompletionResult {
		public String content;
		public JSONObject finalResponse;
	}

	@Override
	public void execute() {
		try {
			// Initialize
			shouldStop.set(false);
			startTime = System.currentTimeMillis();
			timeoutMs = NumberConverter.toInteger((Number) getAttribute("timeoutSeconds").getValue()) * 1000L;

			String directory = getAttribute("directory").getValue().toString();
			String query = getAttribute("query").getValue().toString();
			String model = getAttribute("model").getValue().toString();
			boolean useEmbeddings = (Boolean) getAttribute("useEmbeddings").getValue();
			boolean enableFiltering = (Boolean) getAttribute("enableRelevanceFiltering").getValue();
			boolean useLLMSelection = (Boolean) getAttribute("useLLMFileSelection").getValue();

			// Initialize chatlog
			JSONArray inputChatlog = initializeChatlog();

			updateCurrentAction("Initializing directory analysis...");
			logProgress("=== Enhanced Directory Analysis Agent Started ===");
			logProgress("Directory: " + directory);
			logProgress("Query: " + query);
			logProgress("Model: " + model);
			logProgress("Using embeddings: " + useEmbeddings);
			logProgress("LLM file selection: " + useLLMSelection);
			logProgress("Relevance filtering: " + enableFiltering);
			if (inputChatlog.length() > 0) {
				logProgress("Loaded chatlog with " + inputChatlog.length() + " previous messages");
			}

			// Discover files
			List<FileInfo> discoveredFiles = discoverFiles(directory);
			updateCurrentAction("Discovered " + discoveredFiles.size() + " files");
			logProgress("Discovered " + discoveredFiles.size() + " files for analysis");

			// Score files for relevance
			scoreFileRelevance(discoveredFiles, query, model);

			// Sort by relevance
			discoveredFiles.sort((a, b) -> Double.compare(b.relevanceScore, a.relevanceScore));

			// NEW: Apply relevance filtering
			AnalysisState state = new AnalysisState();
			List<FileInfo> relevantFiles = filterRelevantFiles(discoveredFiles, state);

			logProgress("Filtered to " + relevantFiles.size() + " relevant files for processing");
			logProgress("Skipped " + state.skippedFiles.size() + " irrelevant files");

			// Start analysis with relevant files only
			state.conversationHistory = new JSONArray(); // Start fresh for intermediate analysis
			performIterativeAnalysis(relevantFiles, query, model, state);

			// Create final outputs with enhanced information
			createFinalOutputs(state, inputChatlog, query);

			updateCurrentAction("Analysis completed");
			logProgress("=== Analysis Completed ===");
			logProgress("Final stats: " + state.relevanceStats.toSummary());

		} catch (Exception e) {
			handleError(e);
		}
	}

	/**
	 * NEW: Filter files based on relevance threshold with adaptive strategy
	 */
	private List<FileInfo> filterRelevantFiles(List<FileInfo> allFiles, AnalysisState state) {
		boolean enableFiltering = (Boolean) getAttribute("enableRelevanceFiltering").getValue();
		
		if (!enableFiltering) {
			// If filtering disabled, return limited number of top files
			int maxFiles = NumberConverter.toInteger((Number) getAttribute("maxFilesToProcess").getValue());
			state.relevanceStats.filteringStrategy = "disabled";
			state.relevanceStats.totalFiles = allFiles.size();
			state.relevanceStats.relevantFiles = Math.min(maxFiles, allFiles.size());
			return allFiles.subList(0, Math.min(maxFiles, allFiles.size()));
		}

		double threshold = NumberConverter.toDouble((Number) getAttribute("relevanceThreshold").getValue());
		int minRelevantFiles = NumberConverter.toInteger((Number) getAttribute("minRelevantFiles").getValue());
		double adaptiveThreshold = NumberConverter.toDouble((Number) getAttribute("adaptiveThreshold").getValue());
		int maxFiles = NumberConverter.toInteger((Number) getAttribute("maxFilesToProcess").getValue());

		// Calculate statistics
		state.relevanceStats.totalFiles = allFiles.size();
		if (!allFiles.isEmpty()) {
			state.relevanceStats.avgRelevanceScore = allFiles.stream()
					.mapToDouble(f -> f.relevanceScore)
					.average()
					.orElse(0.0);
		}

		// Apply initial threshold
		List<FileInfo> relevantFiles = new ArrayList<>();
		for (FileInfo file : allFiles) {
			if (file.relevanceScore >= threshold) {
				relevantFiles.add(file);
			} else {
				file.skipped = true;
				file.skipReason = "Below relevance threshold (" + String.format("%.3f", threshold) + ")";
				state.skippedFiles.add(file);
			}
		}

		// Adaptive threshold if not enough relevant files
		double usedThreshold = threshold;
		if (relevantFiles.size() < minRelevantFiles && !allFiles.isEmpty()) {
			usedThreshold = adaptiveThreshold;
			state.relevanceStats.filteringStrategy = "adaptive";
			
			// Clear and reprocess with lower threshold
			relevantFiles.clear();
			state.skippedFiles.clear();
			
			for (FileInfo file : allFiles) {
				file.skipped = false;
				file.skipReason = "";
			}

			for (FileInfo file : allFiles) {
				if (file.relevanceScore >= adaptiveThreshold) {
					relevantFiles.add(file);
				} else {
					file.skipped = true;
					file.skipReason = "Below adaptive threshold (" + String.format("%.3f", adaptiveThreshold) + ")";
					state.skippedFiles.add(file);
				}
			}
			
			logProgress("Applied adaptive threshold " + adaptiveThreshold + " to ensure minimum files");
		} else {
			state.relevanceStats.filteringStrategy = "standard";
		}

		// Limit to max files even among relevant ones
		if (relevantFiles.size() > maxFiles) {
			List<FileInfo> extraFiles = relevantFiles.subList(maxFiles, relevantFiles.size());
			for (FileInfo file : extraFiles) {
				file.skipped = true;
				file.skipReason = "Exceeded max files limit (" + maxFiles + ")";
				state.skippedFiles.add(file);
			}
			relevantFiles = relevantFiles.subList(0, maxFiles);
		}

		// Update statistics
		state.relevanceStats.thresholdUsed = usedThreshold;
		state.relevanceStats.relevantFiles = relevantFiles.size();
		state.relevanceStats.skippedFiles = state.skippedFiles.size();

		// Output current stats
		setAttribute("filesSkipped", String.valueOf(state.skippedFiles.size()));
		setAttribute("relevanceStats", state.relevanceStats.toSummary());

		updateCurrentAction("Filtered to " + relevantFiles.size() + " relevant files (threshold: " + String.format("%.3f", usedThreshold) + ")");
		
		return relevantFiles;
	}

	/**
	 * NEW: Enhanced final output creation with comprehensive summaries
	 */
	private void createFinalOutputs(AnalysisState state, JSONArray inputChatlog, String query) {
		// Create final chatlog
		JSONArray finalChatlog = new JSONArray();
		for (int i = 0; i < inputChatlog.length(); i++) {
			finalChatlog.put(inputChatlog.getJSONObject(i));
		}
		finalChatlog.put(new JSONObject().put("role", "user").put("content", query));
		if (state.currentAnswer != null && !state.currentAnswer.trim().isEmpty()) {
			finalChatlog.put(new JSONObject().put("role", "assistant").put("content", state.currentAnswer));
		}

		// Create relevant files summary
		JSONArray relevantFilesSummary = new JSONArray();
		for (FileInfo file : state.processedFiles) {
			JSONObject fileObj = new JSONObject();
			fileObj.put("path", file.path.toString());
			fileObj.put("relevanceScore", file.relevanceScore);
			fileObj.put("keyPointsCount", file.keyPoints.size());
			if (!file.extractedInfo.isEmpty()) {
				fileObj.put("summary", file.extractedInfo.length() > 200 ? 
					file.extractedInfo.substring(0, 200) + "..." : file.extractedInfo);
			}
			if (!file.keyPoints.isEmpty()) {
				JSONArray keyPointsArray = new JSONArray();
				for (String point : file.keyPoints) {
					keyPointsArray.put(point);
				}
				fileObj.put("keyPoints", keyPointsArray);
			}
			relevantFilesSummary.put(fileObj);
		}

		// Set outputs
		setAttribute("finalAnswer", state.currentAnswer);
		setAttribute("confidenceScore", String.format("%.2f", state.confidenceScore));
		setAttribute("newChatlog", finalChatlog);
		setAttribute("relevantFilesSummary", relevantFilesSummary);
		setAttribute("completed", true);

		// Processed files list
		JSONArray processedList = new JSONArray();
		for (FileInfo file : state.processedFiles) {
			JSONObject fileObj = new JSONObject();
			fileObj.put("path", file.path.toString());
			fileObj.put("relevanceScore", file.relevanceScore);
			fileObj.put("processed", true);
			processedList.put(fileObj);
		}

		// Add skipped files info
		for (FileInfo file : state.skippedFiles) {
			JSONObject fileObj = new JSONObject();
			fileObj.put("path", file.path.toString());
			fileObj.put("relevanceScore", file.relevanceScore);
			fileObj.put("processed", false);
			fileObj.put("skipped", true);
			fileObj.put("skipReason", file.skipReason);
			processedList.put(fileObj);
		}

		setAttribute("processedFilesList", processedList);
	}

	/**
	 * NEW: Improved error handling
	 */
	private void handleError(Exception e) {
		String errorMsg = "Error during analysis: " + e.getMessage();
		setAttribute("finalAnswer", errorMsg);
		setAttribute("completed", true);
		
		JSONArray errorChatlog = initializeChatlog();
		errorChatlog.put(new JSONObject().put("role", "user").put("content", getAttribute("query").getValue().toString()));
		errorChatlog.put(new JSONObject().put("role", "assistant").put("content", errorMsg));
		setAttribute("newChatlog", errorChatlog);
		
		logProgress("Error: " + e.getMessage());
		e.printStackTrace();
	}

	/**
	 * Initialize chatlog from input attribute
	 */
	private JSONArray initializeChatlog() {
		JSONArray chatlog = new JSONArray();
		Object chatlogInput = getAttribute("chatlog").getValue();
		
		if (chatlogInput instanceof JSONArray) {
			chatlog = (JSONArray) chatlogInput;
		} else if (chatlogInput instanceof String && !chatlogInput.toString().trim().isEmpty()) {
			try {
				chatlog = new JSONArray(chatlogInput.toString());
			} catch (Exception e) {
				logProgress("Error parsing chatlog string to JSONArray: " + e.getMessage());
			}
		}
		
		return chatlog;
	}

	/**
	 * Create messages array from chatlog and new content
	 */
	private JSONArray createMessages(JSONArray chatlog, String userMessage, String systemMessage) {
		JSONArray messages = new JSONArray();

		if (systemMessage != null && !systemMessage.isEmpty()) {
			messages.put(new JSONObject().put("role", "system").put("content", systemMessage));
		}

		for (int i = 0; i < chatlog.length(); i++) {
			messages.put(chatlog.getJSONObject(i));
		}

		if (userMessage != null && !userMessage.isEmpty()) {
			messages.put(new JSONObject().put("role", "user").put("content", userMessage));
		}

		return messages;
	}

	/**
	 * Update chatlog with new user and assistant messages
	 */
	private void updateChatlog(JSONArray chatlog, String userMessage, String assistantMessage) {
		if (userMessage != null && !userMessage.isEmpty()) {
			chatlog.put(new JSONObject().put("role", "user").put("content", userMessage));
		}
		if (assistantMessage != null && !assistantMessage.isEmpty()) {
			chatlog.put(new JSONObject().put("role", "assistant").put("content", assistantMessage));
		}
	}

	/**
	 * Parse AI response to extract thinking content and actual response
	 */
	private AIResponse parseAIResponse(String rawResponse) {
		if (rawResponse == null) {
			return new AIResponse("", "", "");
		}

		Matcher matcher = THINKING_PATTERN.matcher(rawResponse.trim());
		if (matcher.matches()) {
			String thinking = matcher.group(1).trim();
			String content = matcher.group(2).trim();
			return new AIResponse(thinking, content, rawResponse);
		} else {
			// No thinking tags found, treat entire response as content
			return new AIResponse("", rawResponse.trim(), rawResponse);
		}
	}

	/**
	 * Stream AI response with real-time updates for thinking models
	 */
	private AIResponse streamAIResponse(String model, JSONArray messages, JSONObject options, String context, JSONArray chatlog) {
		boolean showThinking = (Boolean) getAttribute("showThinking").getValue();
		StringBuilder fullResponse = new StringBuilder();
		StringBuilder currentThinking = new StringBuilder();
		StringBuilder currentContent = new StringBuilder();
		
		// State variables to track parsing across chunks
		final boolean[] inThinkingBlock = {false};
		final boolean[] thinkingComplete = {false};
		StringBuilder chunkBuffer = new StringBuilder();

		try {
			updateCurrentAction("Generating AI response...");

			// Use streaming for real-time feedback
			ChatCompletionResult result = performStreamingChatWithCallback(null, model, messages, options, null, true,
					(chunk) -> {
						fullResponse.append(chunk);
						chunkBuffer.append(chunk);
						
						// Process the buffered content
						String bufferContent = chunkBuffer.toString();
						
						// Handle thinking block start
						if (!inThinkingBlock[0] && !thinkingComplete[0] && bufferContent.contains("<think>")) {
							int thinkStart = bufferContent.indexOf("<think>");
							// Add content before <think> to currentContent
							if (thinkStart > 0) {
								currentContent.append(bufferContent.substring(0, thinkStart));
							}
							inThinkingBlock[0] = true;
							// Keep only content after <think> in buffer
							chunkBuffer.setLength(0);
							chunkBuffer.append(bufferContent.substring(thinkStart + 7));
							bufferContent = chunkBuffer.toString();
						}
						
						// Handle thinking block end
						if (inThinkingBlock[0] && bufferContent.contains("</think>")) {
							int thinkEnd = bufferContent.indexOf("</think>");
							// Add thinking content
							currentThinking.append(bufferContent.substring(0, thinkEnd));
							
							// Update thinking display
							if (showThinking) {
								setAttribute("aiThinking", currentThinking.toString());
								updateCurrentThought("AI is thinking: " + (currentThinking.length() > 100
										? currentThinking.substring(0, 100) + "..."
										: currentThinking.toString()));
							}
							
							// Switch to content mode
							inThinkingBlock[0] = false;
							thinkingComplete[0] = true;
							
							// Add content after </think> to currentContent
							String remainingContent = bufferContent.substring(thinkEnd + 8);
							currentContent.append(remainingContent);
							chunkBuffer.setLength(0);
						} else if (inThinkingBlock[0]) {
							// Still in thinking block, add to thinking content
							currentThinking.append(bufferContent);
							if (showThinking) {
								setAttribute("aiThinking", currentThinking.toString());
							}
							chunkBuffer.setLength(0);
						} else if (thinkingComplete[0]) {
							// Thinking is complete, add everything to content
							currentContent.append(bufferContent);
							chunkBuffer.setLength(0);
						} else {
							// No thinking tags detected yet, add to content
							// But keep some buffer in case <think> tag is split across chunks
							if (bufferContent.length() > 10) {
								String safeContent = bufferContent.substring(0, bufferContent.length() - 10);
								currentContent.append(safeContent);
								chunkBuffer.setLength(0);
								chunkBuffer.append(bufferContent.substring(bufferContent.length() - 10));
							}
						}

						// Update real-time response display
						setAttribute("aiResponse", currentContent.toString());

						// Update context-specific attribute
						if (context != null) {
							setAttribute(context, currentContent.toString());
						}
					});

			// Process any remaining buffer content
			if (chunkBuffer.length() > 0 && !inThinkingBlock[0]) {
				currentContent.append(chunkBuffer.toString());
				setAttribute("aiResponse", currentContent.toString());
				if (context != null) {
					setAttribute(context, currentContent.toString());
				}
			}

			AIResponse response = parseAIResponse(result.content);

			// Update chatlog if provided
			if (chatlog != null && !response.content.isEmpty()) {
				chatlog.put(new JSONObject().put("role", "assistant").put("content", response.content));
			}

			return response;

		} catch (Exception e) {
			logProgress("Error in streaming AI response: " + e.getMessage());
			return new AIResponse("", "Error: " + e.getMessage(), "");
		}
	}

	/**
	 * Performs streaming chat completion with Ollama API and real-time callbacks
	 */
	public static ChatCompletionResult performStreamingChatWithCallback(Object node, String model,
			JSONArray messages, JSONObject options, JSONObject format, boolean keepAlive, StreamingCallback callback)
			throws Exception {

		// Prepare the request payload
		JSONObject payload = new JSONObject();
		payload.put("model", model);
		payload.put("messages", messages);
		payload.put("stream", true);

		if (keepAlive) {
			if (options == null) {
				options = new JSONObject();
			}
			options.put("keep_alive", true);
		}

		if (options != null) {
			payload.put("options", options);
		}

		if (format != null) {
			payload.put("format", format);
		}

		System.out.println("Streaming request payload: " + payload.toString(2));

		try (LocalModelManager.Lease lease = LocalModelManager.get().acquireOllama(OllamaUtility.HOST_URL, payload)) {
			return sendStreamingChat(node, payload, callback);
		}
	}

	private static ChatCompletionResult sendStreamingChat(Object node, JSONObject payload, StreamingCallback callback)
			throws Exception {
		// Make the HTTP request
		System.out.println(OllamaUtility.HOST_URL + "/api/chat");
		URL url = new URL(OllamaUtility.HOST_URL + "/api/chat");
		HttpURLConnection connection = (HttpURLConnection) url.openConnection();
		connection.setRequestMethod("POST");
		connection.setRequestProperty("Content-Type", "application/json");
		connection.setRequestProperty("Accept", "application/json");
		connection.setDoOutput(true);
		connection.setDoInput(true);

		// Set timeouts to keep connection alive
		connection.setConnectTimeout(30000); // 30 seconds
		connection.setReadTimeout(300000); // 5 minutes for streaming

		// Disable automatic redirect handling
		connection.setInstanceFollowRedirects(false);

		// Send the request
		try (OutputStream os = connection.getOutputStream()) {
			byte[] input = payload.toString().getBytes("utf-8");
			os.write(input, 0, input.length);
			os.flush();
		}

		// Check response code first
		int responseCode = connection.getResponseCode();
		if (responseCode != 200) {
			// Try to read error response
			String errorResponse = "";
			try (BufferedReader errorReader = new BufferedReader(
					new InputStreamReader(connection.getErrorStream(), "utf-8"))) {
				String line;
				StringBuilder errorBuilder = new StringBuilder();
				while ((line = errorReader.readLine()) != null) {
					errorBuilder.append(line).append("\n");
				}
				errorResponse = errorBuilder.toString();
			} catch (Exception e) {
				// Ignore error reading error stream
			}
			throw new IOException("HTTP " + responseCode + ": " + connection.getResponseMessage()
					+ (errorResponse.isEmpty() ? "" : "\nError details: " + errorResponse));
		}

		// Read the streaming response
		StringBuilder fullContent = new StringBuilder();
		JSONObject finalResponse = null;

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "utf-8"))) {
			String line;
			while ((line = reader.readLine()) != null) {
				line = line.trim();
				if (line.isEmpty()) {
					continue;
				}

				try {
					JSONObject chunk = new JSONObject(line);

					// Extract content from the message
					if (chunk.has("message")) {
						JSONObject message = chunk.getJSONObject("message");
						if (message.has("content")) {
							String content = message.getString("content");
							fullContent.append(content);

							// Call the callback with the new chunk
							if (callback != null) {
								callback.onChunk(content);
							}
						}
					}

					// Check if this is the final chunk
					if (chunk.optBoolean("done", false)) {
						finalResponse = chunk;
						System.out.println("\nStreaming completed.");
						break;
					}

				} catch (Exception e) {
					System.err.println("Error parsing streaming chunk: " + e.getMessage());
					System.err.println("Problematic line: " + line);
					// Continue reading other chunks
				}
			}
		} finally {
			connection.disconnect();
		}

		// Create result object
		ChatCompletionResult result = new ChatCompletionResult();
		result.content = fullContent.toString();
		result.finalResponse = finalResponse;

		return result;
	}

	private List<FileInfo> discoverFiles(String directoryPath) throws IOException {
		List<FileInfo> files = new ArrayList<>();
		Path dir = Paths.get(directoryPath);

		if (!Files.exists(dir) || !Files.isDirectory(dir)) {
			throw new IOException("Directory does not exist or is not a directory: " + directoryPath);
		}

		String extensionsStr = getAttribute("fileExtensions").getValue().toString();
		Set<String> allowedExtensions = new HashSet<>(Arrays.asList(extensionsStr.split(",")));
		int maxFileSize = NumberConverter.toInteger((Number) getAttribute("maxFileSize").getValue());

		updateCurrentAction("Scanning directory tree...");

		try (Stream<Path> paths = Files.walk(dir)) {
			paths.filter(Files::isRegularFile).forEach(path -> {
				try {
					if (shouldStop() || isTimedOut())
						return;

					String fileName = path.getFileName().toString().toLowerCase();
					boolean hasAllowedExtension = allowedExtensions.stream()
							.anyMatch(ext -> fileName.endsWith(ext.toLowerCase()));

					if (hasAllowedExtension) {
						long size = Files.size(path);
						if (size <= maxFileSize) {
							files.add(new FileInfo(path, size));
						}
					}
				} catch (IOException e) {
					// Skip files that can't be read
				}
			});
		}

		return files;
	}

	private void scoreFileRelevance(List<FileInfo> files, String query, String model) {
		boolean useEmbeddings = (Boolean) getAttribute("useEmbeddings").getValue();
		boolean useLLMSelection = (Boolean) getAttribute("useLLMFileSelection").getValue();

		// LLM-based file path analysis (if enabled)
		Map<String, Double> llmScores = new HashMap<>();
		if (useLLMSelection) {
			llmScores = scoreFilePathsWithLLM(files, query, model);
		} else {
			// Give all files a neutral LLM score if disabled
			for (FileInfo file : files) {
				llmScores.put(file.path.toString(), 0.5);
			}
		}

		if (useEmbeddings) {
			scoreFileRelevanceWithEmbeddings(files, query, llmScores);
		} else {
			scoreFileRelevanceWithKeywords(files, query, llmScores);
		}
	}

	/**
	 * NEW: Use LLM to analyze file paths and score their potential relevance
	 */
	private Map<String, Double> scoreFilePathsWithLLM(List<FileInfo> files, String query, String model) {
		Map<String, Double> scores = new HashMap<>();
		
		if (files.isEmpty()) {
			return scores;
		}

		updateCurrentAction("Analyzing file paths with LLM for relevance...");
		logProgress("Using LLM to analyze " + files.size() + " file paths for relevance to query");

		try {
			// Create structured file list
			String fileListPrompt = buildFileAnalysisPrompt(files, query);

			JSONArray messages = createMessages(new JSONArray(), fileListPrompt, null);

			JSONObject options = new JSONObject();
			options.put("temperature", 0.1); // Low temperature for consistent output
			options.put("num_predict", 4000);
			options.put("num_ctx", 32000);

			// Get LLM response
			updateCurrentThought("Getting LLM analysis of file paths...");
			JSONObject response = OllamaUtility.generateChatCompletion(model, messages, null, options, null, true);
			String result = response.getJSONObject("message").getString("content").trim();
			
			// Parse the LLM response
			scores = parseFileScoresFromLLM(result, files);
			
			logProgress("LLM analyzed " + files.size() + " files, scored " + scores.size() + " files");
			
		} catch (Exception e) {
			logProgress("Error in LLM file path analysis: " + e.getMessage() + ", using default scores");
			// Fallback: give all files a neutral score
			for (FileInfo file : files) {
				scores.put(file.path.toString(), 0.5);
			}
		}

		return scores;
	}

	/**
	 * NEW: Build structured prompt for LLM file path analysis
	 */
	private String buildFileAnalysisPrompt(List<FileInfo> files, String query) {
		StringBuilder prompt = new StringBuilder();
		
		prompt.append("TASK: Analyze the following file paths and score their potential relevance to this query.\n\n");
		prompt.append("QUERY: \"").append(query).append("\"\n\n");
		
		prompt.append("INSTRUCTIONS:\n");
		prompt.append("1. Score each file from 0.0 (completely irrelevant) to 1.0 (highly relevant)\n");
		prompt.append("2. Consider file names, directory structure, and file extensions\n");
		prompt.append("3. Look for keywords, patterns, and context clues in the paths\n");
		prompt.append("4. Output EXACTLY in this format for each file:\n");
		prompt.append("   SCORE: [score] | PATH: [full_path]\n");
		prompt.append("5. Do not include any other text or explanations\n\n");
		
		prompt.append("FILE PATHS TO ANALYZE:\n");
		prompt.append("========================\n");
		
		// Group files by directory for better context
		Map<String, List<FileInfo>> filesByDir = new HashMap<>();
		for (FileInfo file : files) {
			String dir = file.path.getParent() != null ? file.path.getParent().toString() : "/";
			filesByDir.computeIfAbsent(dir, k -> new ArrayList<>()).add(file);
		}
		
		// Present files in a structured way
		int fileCount = 0;
		for (Map.Entry<String, List<FileInfo>> entry : filesByDir.entrySet()) {
			String directory = entry.getKey();
			List<FileInfo> dirFiles = entry.getValue();
			
			prompt.append("\nDirectory: ").append(directory).append("\n");
			for (FileInfo file : dirFiles) {
				fileCount++;
				String fileName = file.path.getFileName().toString();
				long sizeMB = file.size / (1024 * 1024);
				prompt.append("  ").append(fileCount).append(". ").append(fileName);
				prompt.append(" (").append(sizeMB > 0 ? sizeMB + "MB" : (file.size / 1024) + "KB").append(")");
				prompt.append(" -> ").append(file.path.toString()).append("\n");
			}
		}
		
		prompt.append("\nNow score each file based on relevance to the query:\n");
		prompt.append("OUTPUT FORMAT (one line per file):\n");
		prompt.append("SCORE: [0.0-1.0] | PATH: [exact_path_from_above]\n");
		
		return prompt.toString();
	}

	/**
	 * NEW: Parse LLM response to extract file scores
	 */
	private Map<String, Double> parseFileScoresFromLLM(String llmResponse, List<FileInfo> files) {
		Map<String, Double> scores = new HashMap<>();
		
		// Create a map for quick lookup of valid file paths
		Set<String> validPaths = new HashSet<>();
		for (FileInfo file : files) {
			validPaths.add(file.path.toString());
		}
		
		String[] lines = llmResponse.split("\n");
		for (String line : lines) {
			line = line.trim();
			
			// Look for the expected format: SCORE: [number] | PATH: [path]
			if (line.startsWith("SCORE:") && line.contains("| PATH:")) {
				try {
					// Extract score
					int scoreEnd = line.indexOf(" | PATH:");
					String scoreStr = line.substring(6, scoreEnd).trim(); // After "SCORE:"
					double score = Double.parseDouble(scoreStr);
					
					// Clamp score to valid range
					score = Math.max(0.0, Math.min(1.0, score));
					
					// Extract path
					String path = line.substring(line.indexOf("| PATH:") + 7).trim(); // After "| PATH:"
					
					// Verify this is a valid file path
					if (validPaths.contains(path)) {
						scores.put(path, score);
					}
					
				} catch (Exception e) {
					// Skip malformed lines
					logProgress("Skipping malformed score line: " + line);
				}
			}
		}
		
		// For any files not scored, give them a default score
		for (FileInfo file : files) {
			if (!scores.containsKey(file.path.toString())) {
				scores.put(file.path.toString(), 0.3); // Default medium-low score
			}
		}
		
		return scores;
	}

	private void scoreFileRelevanceWithEmbeddings(List<FileInfo> files, String query, Map<String, Double> llmScores) {
		updateCurrentAction("Combining LLM and embedding analysis for relevance scoring...");
		logProgress("Using hybrid LLM + embedding-based relevance scoring for " + files.size() + " files");

		// Get configurable weights
		double llmWeight = NumberConverter.toDouble((Number) getAttribute("llmWeight").getValue());
		double embeddingWeight = NumberConverter.toDouble((Number) getAttribute("embeddingWeight").getValue());
		double keywordWeight = NumberConverter.toDouble((Number) getAttribute("keywordWeight").getValue());

		String embeddingModel = getAttribute("embeddingModel").getValue().toString();
		int maxChars = NumberConverter.toInteger((Number) getAttribute("maxCharsForEmbedding").getValue());

		try {
			// Generate query embedding
			updateCurrentThought("Generating query embedding...");
			JSONArray queryEmbedding = generateEmbedding(query, embeddingModel);
			if (queryEmbedding == null) {
				logProgress("Failed to generate query embedding, using LLM + keyword scoring");
				scoreFileRelevanceWithKeywords(files, query, llmScores);
				return;
			}

			// Score each file with hybrid approach
			for (int i = 0; i < files.size() && !shouldStop() && !isTimedOut(); i++) {
				FileInfo file = files.get(i);

				try {
					updateCurrentAction(
							"Analyzing file " + (i + 1) + "/" + files.size() + ": " + file.path.getFileName());

					// Get LLM score for this file
					double llmScore = llmScores.getOrDefault(file.path.toString(), 0.3);

					// Load file content for embedding
					String content = loadFileContent(file.path);
					if (content == null || content.trim().isEmpty()) {
						// Use only LLM score if no content
						file.relevanceScore = llmScore;
						continue;
					}

					// Truncate content if too long
					if (content.length() > maxChars) {
						content = content.substring(0, maxChars);
					}

					// Generate file embedding
					updateCurrentThought("Generating embedding for " + file.path.getFileName() + "...");
					JSONArray fileEmbedding = generateEmbedding(content, embeddingModel);

					if (fileEmbedding != null) {
						file.embeddings = fileEmbedding;
						// Calculate cosine similarity
						double similarity = calculateCosineSimilarity(queryEmbedding, fileEmbedding);

						// Get base file characteristics score
						double baseScore = getBaseFileScore(file, query);

						// HYBRID SCORING: Use configurable weights
						file.relevanceScore = (llmScore * llmWeight) + (similarity * embeddingWeight) + (baseScore * keywordWeight);

						updateCurrentThought("LLM: " + String.format("%.3f", llmScore) + 
								" | Embedding: " + String.format("%.3f", similarity) + 
								" | Final: " + String.format("%.3f", file.relevanceScore));
					} else {
						// Fallback: combine LLM and base scoring
						double baseScore = getBaseFileScore(file, query);
						double totalWeight = llmWeight + keywordWeight;
						file.relevanceScore = (llmScore * llmWeight / totalWeight) + (baseScore * keywordWeight / totalWeight);
					}

				} catch (Exception e) {
					logProgress("Error processing file " + file.path + ": " + e.getMessage());
					// Fallback to LLM score
					file.relevanceScore = llmScores.getOrDefault(file.path.toString(), 0.3);
				}
			}

		} catch (Exception e) {
			logProgress("Error in hybrid scoring: " + e.getMessage() + ", falling back to LLM + keywords");
			scoreFileRelevanceWithKeywords(files, query, llmScores);
		}
	}

	private void scoreFileRelevanceWithKeywords(List<FileInfo> files, String query, Map<String, Double> llmScores) {
		updateCurrentAction("Combining LLM and keyword analysis for relevance scoring...");
		logProgress("Using hybrid LLM + keyword-based relevance scoring for " + files.size() + " files");

		// Get configurable weights (when no embeddings, redistribute embedding weight to others)
		double llmWeight = NumberConverter.toDouble((Number) getAttribute("llmWeight").getValue());
		double embeddingWeight = NumberConverter.toDouble((Number) getAttribute("embeddingWeight").getValue());
		double keywordWeight = NumberConverter.toDouble((Number) getAttribute("keywordWeight").getValue());
		
		// Redistribute embedding weight to LLM and keyword components
		double adjustedLLMWeight = llmWeight + (embeddingWeight * 0.6);
		double adjustedKeywordWeight = keywordWeight + (embeddingWeight * 0.4);

		for (int i = 0; i < files.size() && !shouldStop() && !isTimedOut(); i++) {
			FileInfo file = files.get(i);

			try {
				// Get LLM score
				double llmScore = llmScores.getOrDefault(file.path.toString(), 0.3);
				
				// Get keyword-based score
				double baseScore = getBaseFileScore(file, query);
				
				// HYBRID SCORING: Use adjusted weights
				file.relevanceScore = (llmScore * adjustedLLMWeight) + (baseScore * adjustedKeywordWeight);
				
				updateCurrentAction("Scored file " + (i + 1) + "/" + files.size() + ": " + file.path.getFileName() + 
						" (LLM: " + String.format("%.3f", llmScore) + ", Final: " + String.format("%.3f", file.relevanceScore) + ")");

			} catch (Exception e) {
				// Fallback to LLM score only
				file.relevanceScore = llmScores.getOrDefault(file.path.toString(), 0.3);
			}
		}
	}

	private double getBaseFileScore(FileInfo file, String query) {
		String pathStr = file.path.toString().toLowerCase();
		String queryLower = query.toLowerCase();

		double score = 0.0;

		// Score based on filename keywords
		String[] queryWords = queryLower.split("\\s+");
		for (String word : queryWords) {
			if (word.length() > 2 && pathStr.contains(word)) {
				score += 1.0;
			}
		}

		// Boost score for certain file types
		if (pathStr.endsWith(".md") || pathStr.endsWith(".txt")) {
			score += 0.5; // Documentation files
		}
		if (pathStr.contains("readme") || pathStr.contains("doc")) {
			score += 1.0; // Documentation
		}
		if (pathStr.contains("config") || pathStr.contains("setting")) {
			score += 0.3; // Configuration files
		}
		if (pathStr.contains("test")) {
			score += 0.2; // Test files might have examples
		}

		return score;
	}

	private JSONArray generateEmbedding(String text, String embeddingModel) {
		try {
			JSONObject options = new JSONObject();
			options.put("truncate", true);

			return OllamaUtility.generateEmbeddings(embeddingModel, text, options);

		} catch (Exception e) {
			logProgress("Failed to generate embedding: " + e.getMessage());
			return null;
		}
	}

	private double calculateCosineSimilarity(JSONArray embedding1, JSONArray embedding2) {
		if (embedding1.length() != embedding2.length()) {
			return 0.0;
		}

		double dotProduct = 0.0;
		double norm1 = 0.0;
		double norm2 = 0.0;

		for (int i = 0; i < embedding1.length(); i++) {
			double v1 = embedding1.getJSONArray(0).getDouble(i);
			double v2 = embedding2.getJSONArray(0).getDouble(i);

			dotProduct += v1 * v2;
			norm1 += v1 * v1;
			norm2 += v2 * v2;
		}

		if (norm1 == 0.0 || norm2 == 0.0) {
			return 0.0;
		}

		return dotProduct / (Math.sqrt(norm1) * Math.sqrt(norm2));
	}

	private void performIterativeAnalysis(List<FileInfo> files, String query, String model, AnalysisState state) {
		logProgress("Starting iterative analysis with " + files.size() + " relevant files");

		for (int i = 0; i < files.size() && !shouldStop() && !isTimedOut(); i++) {
			FileInfo file = files.get(i);

			try {
				state.iterationCount++;
				updateCurrentAction("Processing file " + (i + 1) + ": " + file.path.getFileName());
				logProgress("--- Iteration " + state.iterationCount + " ---");
				logProgress("Processing: " + file.path);

				// Load file content
				file.content = loadFileContent(file.path);
				if (file.content == null || file.content.trim().isEmpty()) {
					continue;
				}

				// NEW: Analyze file content with enhanced extraction
				AIResponse fileAnalysis = analyzeFileContent(file, query, model, state);

				// Update answer with real-time streaming
				AIResponse updatedAnswer = updateAnswer(state.currentAnswer, fileAnalysis.content, query, model, state);
				state.currentAnswer = updatedAnswer.content;

				// Evaluate if answer is good enough
				double confidence = evaluateAnswerQuality(state.currentAnswer, query, model, state);
				state.confidenceScore = confidence;

				file.processed = true;
				state.processedFiles.add(file);

				updateCurrentThought("Confidence: " + String.format("%.2f", confidence) + " | Files processed: "
						+ state.processedFiles.size());

				setAttribute("filesProcessed", String.valueOf(state.processedFiles.size()));

				logProgress("File analysis completed. Confidence: " + String.format("%.2f", confidence));
				logProgress("Extracted " + file.keyPoints.size() + " key points from this file");

				// Check if we have a good enough answer
				if (confidence >= 0.85 && state.currentAnswer.length() > 100) {
					logProgress("High confidence answer achieved. Stopping analysis.");
					break;
				}

				// Brief pause to allow streaming updates
				try {
					Thread.sleep(200);
				} catch (InterruptedException e) {
					break;
				}

			} catch (Exception e) {
				logProgress("Error processing file " + file.path + ": " + e.getMessage());
			}
		}
	}

	private String loadFileContent(Path filePath) throws IOException {
		try {
			return Files.readString(filePath);
		} catch (Exception e) {
			// Try with different encoding
			try {
				return new String(Files.readAllBytes(filePath), "UTF-8");
			} catch (Exception e2) {
				return null;
			}
		}
	}

	/**
	 * NEW: Enhanced file analysis that extracts and stores key information
	 */
	private AIResponse analyzeFileContent(FileInfo file, String query, String model, AnalysisState state) {
		try {
			updateCurrentThought("Analyzing content of " + file.path.getFileName() + "...");
			setAttribute("currentAnalysis", "Analyzing: " + file.path.getFileName());

			String prompt = buildEnhancedAnalysisPrompt(file, query, state);

			JSONArray messages = createMessages(new JSONArray(), prompt, null);

			JSONObject options = new JSONObject();
			options.put("temperature", NumberConverter.toDouble((Number) getAttribute("temperature").getValue()));
			options.put("num_predict", 2000);
			options.put("num_ctx", 32000);

			AIResponse response = streamAIResponse(model, messages, options, "currentAnalysis", null);
			
			// NEW: Extract and store key information from the response
			extractKeyInformation(file, response.content, state);

			return response;

		} catch (Exception e) {
			return new AIResponse("", "Error analyzing file: " + e.getMessage(), "");
		}
	}

	/**
	 * NEW: Extract key information from file analysis and store in knowledge base
	 */
	private void extractKeyInformation(FileInfo file, String analysisResult, AnalysisState state) {
		if (analysisResult == null || analysisResult.trim().isEmpty()) {
			return;
		}

		// Store the analysis result as extracted info
		file.extractedInfo = analysisResult;

		// Extract key points (simple approach - look for bullet points or numbered lists)
		String[] lines = analysisResult.split("\n");
		for (String line : lines) {
			line = line.trim();
			if (line.startsWith("- ") || line.startsWith("* ") || 
				line.matches("^\\d+\\.\\s.*") || line.contains("Key finding:") || line.contains("Important:")) {
				file.keyPoints.add(line);
			}
		}

		// Store in knowledge base with file path as key
		String key = file.path.getFileName().toString();
		state.knowledgeBase.put(key, analysisResult);

		// Add to global key findings if significant
		if (analysisResult.length() > 100) { // Only substantial findings
			state.keyFindings.add("From " + key + ": " + 
				(analysisResult.length() > 200 ? analysisResult.substring(0, 200) + "..." : analysisResult));
		}

		logProgress("Stored key information from " + key + " (" + file.keyPoints.size() + " key points)");
	}

	/**
	 * NEW: Build enhanced analysis prompt with context from previously processed files
	 */
	private String buildEnhancedAnalysisPrompt(FileInfo file, String query, AnalysisState state) {
		StringBuilder prompt = new StringBuilder();

		prompt.append("You are analyzing a file to help answer this query: \"").append(query).append("\"\n\n");

		// Add context from previously processed relevant files
		if (!state.knowledgeBase.isEmpty() && state.processedFiles.size() > 0) {
			prompt.append("CONTEXT from previously analyzed relevant files:\n");
			for (FileInfo processedFile : state.processedFiles) {
				if (!processedFile.keyPoints.isEmpty()) {
					prompt.append("- ").append(processedFile.path.getFileName()).append(": ");
					prompt.append(String.join("; ", processedFile.keyPoints.subList(0, Math.min(3, processedFile.keyPoints.size()))));
					prompt.append("\n");
				}
			}
			prompt.append("\n");
		}

		prompt.append("Current file details:\n");
		prompt.append("File: ").append(file.path.toString()).append("\n");
		prompt.append("File size: ").append(file.size).append(" bytes\n");
		prompt.append("Relevance score: ").append(String.format("%.3f", file.relevanceScore)).append("\n\n");

		if (!state.currentAnswer.isEmpty()) {
			prompt.append("Current working answer:\n").append(state.currentAnswer).append("\n\n");
		}

		prompt.append("File content:\n");
		prompt.append("```\n");
		String content = file.content;
		if (content.length() > 8000) {
			content = content.substring(0, 8000) + "\n... [truncated]";
		}
		prompt.append(content);
		prompt.append("\n```\n\n");

		prompt.append("Instructions:\n");
		prompt.append("1. Extract ONLY information directly relevant to the query\n");
		prompt.append("2. Identify key findings, facts, or insights\n");
		prompt.append("3. Note any relationships to information from other files\n");
		prompt.append("4. Be concise but complete\n");
		prompt.append("5. If this file contains no relevant information, say 'No relevant information found'\n");

		return prompt.toString();
	}

	private AIResponse updateAnswer(String currentAnswer, String newAnalysis, String query, String model, AnalysisState state) {
		try {
			updateCurrentThought("Integrating new findings into answer...");

			String prompt = "Query: \"" + query + "\"\n\n";

			if (!currentAnswer.isEmpty()) {
				prompt += "Current answer:\n" + currentAnswer + "\n\n";
			}

			prompt += "New analysis:\n" + newAnalysis + "\n\n";
			prompt += "Please integrate the new analysis into a comprehensive answer for the query. ";
			prompt += "If the new analysis contradicts or refines the current answer, update accordingly. ";
			prompt += "If the new analysis has nothing to do with the query, do not modify anything.";
			prompt += "Provide a complete, well-structured response.";

			JSONArray messages = createMessages(new JSONArray(), prompt, null);

			JSONObject options = new JSONObject();
			options.put("temperature", 0.3); // Lower temperature for consistency
			options.put("num_predict", 2000);

			return streamAIResponse(model, messages, options, "finalAnswer", null);

		} catch (Exception e) {
			return new AIResponse("", currentAnswer + "\n\n" + newAnalysis, ""); // Fallback
		}
	}

	private double evaluateAnswerQuality(String answer, String query, String model, AnalysisState state) {
		try {
			updateCurrentThought("Evaluating answer quality...");

			String prompt = "Query: \"" + query + "\"\n\n";
			prompt += "Answer: " + answer + "\n\n";
			prompt += "Yes or No, does this answer contain the information needed for the user to believe the query has been completed in full?"
					+ "A Yes answer indicates the answer  completely resolves the query.";

			JSONArray messages = createMessages(new JSONArray(), prompt, null);

			JSONObject options = new JSONObject();
			options.put("temperature", 0.1);
			options.put("num_predict", 3000);

			JSONObject response = OllamaUtility.generateChatCompletion(model, messages, null, options, null, true);
			String result = response.getJSONObject("message").getString("content").trim();
			AIResponse res = parseAIResponse(result);
			result = res.content;

			AIResponse aiResponse = parseAIResponse(result);
			String scoreStr = aiResponse.content.isEmpty() ? result : aiResponse.content;

			try {
				System.out.println("Complete: " + scoreStr);
				return scoreStr.toLowerCase().startsWith("yes") ? 1.0 : 0.0;
			} catch (NumberFormatException e) {
				return 0.5; // Default if parsing fails
			}

		} catch (Exception e) {
			return 0.5; // Default on error
		}
	}

	private void updateCurrentAction(String action) {
		setAttribute("currentAction", action);
	}

	private void updateCurrentThought(String thought) {
		setAttribute("currentThought", thought);
	}

	private void logProgress(String message) {
		String timestamp = String.format("[%d] ", System.currentTimeMillis() - startTime);
		String logEntry = timestamp + message + "\n";

		String currentLog = (String) getAttribute("progressLog").getValue();
		if (currentLog == null)
			currentLog = "";

		setAttribute("progressLog", currentLog + logEntry);
		System.out.println("[PROGRESS] " + message);
	}

	private boolean shouldStop() {
		if (getGraph() != null && getGraph().isRunning == false) {
			shouldStop.set(true);
			logProgress("Graph stopped - terminating analysis");
		}
		return shouldStop.get();
	}

	private boolean isTimedOut() {
		if (System.currentTimeMillis() - startTime > timeoutMs) {
			logProgress("Timeout reached - terminating analysis");
			return true;
		}
		return false;
	}

	/**
	 * Manual stop method for external control
	 */
	public void stop() {
		shouldStop.set(true);
		logProgress("Manual stop requested");
	}
}