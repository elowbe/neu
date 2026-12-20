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
public class CodingAgentNode extends Node {
    {
        nodeDescription = "Runs an AI coding workflow over a project directory: discovers and filters code files, sends instructions and relevant context to the selected model, and publishes analysis, progress, processed-file lists, response, and chat history.";
    }

    
    private AtomicBoolean shouldStop = new AtomicBoolean(false);
    private long startTime;
    private long timeoutMs;
    
    // File patterns for code analysis
    private static final Set<String> CODE_EXTENSIONS = Set.of(
        ".java", ".py", ".js", ".ts", ".jsx", ".tsx", ".cpp", ".c", ".h", ".hpp",
        ".cs", ".php", ".rb", ".go", ".rs", ".kt", ".swift", ".scala", ".clj",
        ".sql", ".xml", ".json", ".yaml", ".yml", ".properties", ".gradle",
        ".pom", ".dockerfile", ".md", ".txt", ".neu"
    );
    private static final Set<String> IGNORE_DIRS = Set.of(
        ".git", ".idea", ".vscode", "target", "build", "out", "dist", "node_modules",
        ".gradle", "bin", "obj", "__pycache__", ".next", ".nuxt"
    );
    
    // Pattern for parsing thinking tags
    private static final Pattern THINKING_PATTERN = Pattern.compile("<think>(.*?)</think>(.*)", Pattern.DOTALL);
    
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
        boolean processed;
        boolean skipped;
        String skipReason;
        String fileType;

        FileInfo(Path path, long size) {
            this.path = path;
            this.size = size;
            this.relevanceScore = 0.0;
            this.processed = false;
            this.skipped = false;
            this.skipReason = "";
            this.fileType = determineFileType(path);
        }
        
        private String determineFileType(Path path) {
            String fileName = path.getFileName().toString().toLowerCase();
            if (fileName.endsWith(".java")) return "java";
            if (fileName.endsWith(".py")) return "python";
            if (fileName.endsWith(".js") || fileName.endsWith(".ts")) return "javascript";
            if (fileName.endsWith(".md") || fileName.endsWith(".txt")) return "documentation";
            if (fileName.endsWith(".xml") || fileName.endsWith(".json") || fileName.endsWith(".yaml")) return "config";
            if (fileName.contains("test")) return "test";
            return "other";
        }
    }
    
    /**
     * Analysis state container
     */
    private static class AnalysisState {
        String currentAnswer;
        List<FileInfo> processedFiles;
        List<FileInfo> skippedFiles;
        double confidenceScore;
        int iterationCount;
        StringBuilder progressLog;
        String operation;

        AnalysisState() {
            this.currentAnswer = "";
            this.processedFiles = new ArrayList<>();
            this.skippedFiles = new ArrayList<>();
            this.confidenceScore = 0.0;
            this.iterationCount = 0;
            this.progressLog = new StringBuilder();
            this.operation = "question";
        }
    }

    public CodingAgentNode(Graph graph) {
        super(graph);
        
        // Core inputs
        addAttribute(new Attribute(this, String.class, "projectPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "instructions", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
        
        // Chatlog support
        addAttribute(new Attribute(this, JSONArray.class, "chatlog", IOState.INPUT, false));
        
        // Configuration inputs
        addAttribute(new Attribute(this, Integer.class, "timeoutSeconds", IOState.INPUT, false));
        addAttribute(new Attribute(this, Double.class, "temperature", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "maxFilesToProcess", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "maxFileSize", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "showThinking", IOState.INPUT, false));
        addAttribute(new Attribute(this, Double.class, "relevanceThreshold", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "enableRelevanceFiltering", IOState.INPUT, false));
        
        // Streaming outputs
        addAttribute(new Attribute(this, String.class, "currentThought", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "currentAction", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "progressLog", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "filesProcessed", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "aiThinking", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "aiResponse", IOState.OUTPUT, false));
        
        // Final outputs
        addAttribute(new Attribute(this, String.class, "result", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "streamingOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "processedFilesList", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "newChatlog", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "completed", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "userMessageInChatlog", IOState.INPUT, false));

        // Set defaults
        getAttribute("model").setValue("deepseek-r1:32b");
        getAttribute("timeoutSeconds").setValue(300);
        getAttribute("temperature").setValue(0.1);
        getAttribute("maxFilesToProcess").setValue(15);
        getAttribute("maxFileSize").setValue(1024 * 1024); // 1MB
        getAttribute("showThinking").setValue(true);
        getAttribute("relevanceThreshold").setValue(0.3);
        getAttribute("enableRelevanceFiltering").setValue(true);
        getAttribute("completed").setValue(false);
        getAttribute("userMessageInChatlog").setValue(true);

    }
    
    @Override
    public void execute() {
        try {
            // Initialize
            shouldStop.set(false);
            startTime = System.currentTimeMillis();
            timeoutMs = NumberConverter.toInteger((Number) getAttribute("timeoutSeconds").getValue()) * 1000L;
            
            // Clear outputs
            setAttribute("error", "");
            setAttribute("result", "");
            setAttribute("streamingOutput", "");
            setAttribute("status", "Starting...");
            
            String projectPath = getAttributeValueAs("projectPath", String.class);
            String instructions = getAttributeValueAs("instructions", String.class);
            String model = getAttributeValueAs("model", String.class);
            
            // Validation
            if (projectPath == null || projectPath.trim().isEmpty()) {
                setAttribute("error", "Project path is required");
                setAttribute("status", "Error");
                return;
            }
            
            if (instructions == null || instructions.trim().isEmpty()) {
                setAttribute("error", "Instructions are required");
                setAttribute("status", "Error");
                return;
            }
            
            updateCurrentAction("Initializing coding analysis...");
            logProgress("=== Enhanced Coding Agent Started ===");
            logProgress("Project: " + projectPath);
            logProgress("Instructions: " + instructions);
            logProgress("Model: " + model);
            
            // Initialize chatlog
            JSONArray inputChatlog = initializeChatlog();
            if (inputChatlog.length() > 0) {
                logProgress("Loaded chatlog with " + inputChatlog.length() + " previous messages");
            }
            
            // Discover files
            List<FileInfo> discoveredFiles = discoverFiles(projectPath);
            updateCurrentAction("Discovered " + discoveredFiles.size() + " code files");
            logProgress("Discovered " + discoveredFiles.size() + " code files for analysis");
            
            // Score files for relevance to the coding task
            scoreFileRelevance(discoveredFiles, instructions, model);
            
            // Sort by relevance
            discoveredFiles.sort((a, b) -> Double.compare(b.relevanceScore, a.relevanceScore));
            
            // Apply relevance filtering
            AnalysisState state = new AnalysisState();
            state.operation = detectOperation(instructions);
            List<FileInfo> relevantFiles = filterRelevantFiles(discoveredFiles, state);
            
            logProgress("Filtered to " + relevantFiles.size() + " relevant files for " + state.operation);
            logProgress("Skipped " + state.skippedFiles.size() + " irrelevant files");
            
            // Perform iterative analysis
            performCodingAnalysis(relevantFiles, instructions, model, state, inputChatlog);
            
            // Create final outputs
            createFinalOutputs(state, inputChatlog, instructions);
            
            updateCurrentAction("Coding analysis completed");
            logProgress("=== Analysis Completed ===");
            setAttribute("status", "Completed successfully");
            
        } catch (Exception e) {
            handleError(e);
        }
    }
    
    /**
     * Discover code files in the project directory
     */
    private List<FileInfo> discoverFiles(String directoryPath) throws IOException {
        List<FileInfo> files = new ArrayList<>();
        Path dir = Paths.get(directoryPath);

        if (!Files.exists(dir) || !Files.isDirectory(dir)) {
            throw new IOException("Directory does not exist or is not a directory: " + directoryPath);
        }

        int maxFileSize = NumberConverter.toInteger((Number) getAttribute("maxFileSize").getValue());
        updateCurrentAction("Scanning project directory...");

        try (Stream<Path> paths = Files.walk(dir)) {
            paths.filter(Files::isRegularFile).forEach(path -> {
                try {
                    if (shouldStop() || isTimedOut()) return;

                    String fileName = path.getFileName().toString().toLowerCase();
                    boolean hasCodeExtension = CODE_EXTENSIONS.stream()
                            .anyMatch(ext -> fileName.endsWith(ext));
                    
                    boolean inIgnoredDir = isInIgnoredDirectory(path, directoryPath);

                    if (hasCodeExtension && !inIgnoredDir) {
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
    
    /**
     * Check if file is in an ignored directory
     */
    private boolean isInIgnoredDirectory(Path path, String projectPath) {
        String relativePath = Paths.get(projectPath).relativize(path).toString();
        return IGNORE_DIRS.stream().anyMatch(ignored -> 
            relativePath.contains(ignored + "/") || relativePath.startsWith(ignored + "/")
        );
    }
    
    /**
     * Score files for relevance using LLM-based analysis
     */
    private void scoreFileRelevance(List<FileInfo> files, String instructions, String model) {
        updateCurrentAction("Analyzing file relevance with LLM...");
        logProgress("Using LLM to analyze " + files.size() + " files for relevance to coding task");

        try {
            Map<String, Double> llmScores = scoreFilePathsWithLLM(files, instructions, model);
            
            for (FileInfo file : files) {
                double llmScore = llmScores.getOrDefault(file.path.toString(), 0.3);
                double baseScore = getCodeFileScore(file, instructions);
                
                // Combine LLM score with code-specific scoring
                file.relevanceScore = (llmScore * 0.7) + (baseScore * 0.3);
            }
            
        } catch (Exception e) {
            logProgress("Error in LLM relevance scoring: " + e.getMessage() + ", using fallback scoring");
            // Fallback to basic scoring
            for (FileInfo file : files) {
                file.relevanceScore = getCodeFileScore(file, instructions);
            }
        }
    }
    
    /**
     * Use LLM to analyze file paths and score their potential relevance to coding task
     */
    private Map<String, Double> scoreFilePathsWithLLM(List<FileInfo> files, String instructions, String model) {
        Map<String, Double> scores = new HashMap<>();
        
        if (files.isEmpty()) {
            return scores;
        }

        try {
            String fileListPrompt = buildCodingFileAnalysisPrompt(files, instructions);
            JSONArray messages = createMessages(new JSONArray(), fileListPrompt, null);

            JSONObject options = new JSONObject();
            options.put("temperature", 0.1);
            options.put("num_predict", 4000);
            options.put("num_ctx", 32000);

            updateCurrentThought("Getting LLM analysis of code files...");
            JSONObject response = OllamaUtility.generateChatCompletion(model, messages, null, options, null, true);
            String result = response.getJSONObject("message").getString("content").trim();
            
            scores = parseFileScoresFromLLM(result, files);
            logProgress("LLM analyzed " + files.size() + " files, scored " + scores.size() + " files");
            
        } catch (Exception e) {
            logProgress("Error in LLM file analysis: " + e.getMessage() + ", using default scores");
            for (FileInfo file : files) {
                scores.put(file.path.toString(), 0.5);
            }
        }

        return scores;
    }
    
    /**
     * Build prompt for LLM-based code file analysis
     */
    private String buildCodingFileAnalysisPrompt(List<FileInfo> files, String instructions) {
        StringBuilder prompt = new StringBuilder();
        
        prompt.append("TASK: Analyze code file paths and score their relevance to this coding task.\n\n");
        prompt.append("CODING TASK: \"").append(instructions).append("\"\n\n");
        
        String operation = detectOperation(instructions);
        prompt.append("DETECTED OPERATION: ").append(operation).append("\n\n");
        
        prompt.append("INSTRUCTIONS:\n");
        prompt.append("1. Score each file from 0.0 (irrelevant) to 1.0 (highly relevant)\n");
        prompt.append("2. Consider file types, names, directory structure for the coding task\n");
        prompt.append("3. For ").append(operation).append(" operations, prioritize relevant file types\n");
        prompt.append("4. Output format: SCORE: [score] | PATH: [full_path]\n\n");
        
        prompt.append("FILE ANALYSIS:\n");
        prompt.append("=============\n");
        
        for (int i = 0; i < files.size(); i++) {
            FileInfo file = files.get(i);
            String fileName = file.path.getFileName().toString();
            prompt.append((i + 1)).append(". ").append(fileName);
            prompt.append(" (").append(file.fileType).append(", ");
            prompt.append(file.size / 1024).append("KB) -> ").append(file.path.toString()).append("\n");
        }
        
        prompt.append("\nScore based on relevance to the ").append(operation).append(" task:\n");
        
        return prompt.toString();
    }
    
    /**
     * Parse LLM response to extract file scores
     */
    private Map<String, Double> parseFileScoresFromLLM(String llmResponse, List<FileInfo> files) {
        Map<String, Double> scores = new HashMap<>();
        
        Set<String> validPaths = new HashSet<>();
        for (FileInfo file : files) {
            validPaths.add(file.path.toString());
        }
        
        String[] lines = llmResponse.split("\n");
        for (String line : lines) {
            line = line.trim();
            
            if (line.startsWith("SCORE:") && line.contains("| PATH:")) {
                try {
                    int scoreEnd = line.indexOf(" | PATH:");
                    String scoreStr = line.substring(6, scoreEnd).trim();
                    double score = Math.max(0.0, Math.min(1.0, Double.parseDouble(scoreStr)));
                    
                    String path = line.substring(line.indexOf("| PATH:") + 7).trim();
                    
                    if (validPaths.contains(path)) {
                        scores.put(path, score);
                    }
                    
                } catch (Exception e) {
                    // Skip malformed lines
                }
            }
        }
        
        // Default score for unscored files
        for (FileInfo file : files) {
            if (!scores.containsKey(file.path.toString())) {
                scores.put(file.path.toString(), 0.3);
            }
        }
        
        return scores;
    }
    
    /**
     * Get base code file score based on file characteristics
     */
    private double getCodeFileScore(FileInfo file, String instructions) {
        String pathStr = file.path.toString().toLowerCase();
        String fileName = file.path.getFileName().toString().toLowerCase();
        String instructionsLower = instructions.toLowerCase();
        double score = 0.0;

        // Score based on file type and operation
        String operation = detectOperation(instructions);
        switch (operation) {
            case "test":
                if (file.fileType.equals("test") || fileName.contains("test")) score += 1.0;
                if (file.fileType.equals("java") && !fileName.contains("test")) score += 0.3;
                break;
            case "generate":
                if (file.fileType.equals("java")) score += 0.8;
                if (file.fileType.equals("config")) score += 0.4;
                break;
            case "refactor":
                if (file.fileType.equals("java")) score += 1.0;
                break;
            case "analyze":
                if (file.fileType.equals("java")) score += 0.8;
                if (file.fileType.equals("documentation")) score += 0.6;
                break;
            case "debug":
                if (file.fileType.equals("java")) score += 1.0;
                if (file.fileType.equals("test")) score += 0.7;
                break;
        }

        // Keyword matching
        String[] instructionWords = instructionsLower.split("\\s+");
        for (String word : instructionWords) {
            if (word.length() > 2 && pathStr.contains(word)) {
                score += 0.5;
            }
        }

        // File type bonuses
        if (fileName.contains("readme") || fileName.contains("doc")) score += 0.3;
        if (fileName.contains("config") || fileName.contains("setting")) score += 0.2;
        if (fileName.contains("main") || fileName.contains("app")) score += 0.4;

        return Math.min(1.0, score);
    }
    
    /**
     * Filter files based on relevance threshold
     */
    private List<FileInfo> filterRelevantFiles(List<FileInfo> allFiles, AnalysisState state) {
        boolean enableFiltering = (Boolean) getAttribute("enableRelevanceFiltering").getValue();
        int maxFiles = NumberConverter.toInteger((Number) getAttribute("maxFilesToProcess").getValue());
        
        if (!enableFiltering) {
            return allFiles.subList(0, Math.min(maxFiles, allFiles.size()));
        }

        double threshold = NumberConverter.toDouble((Number) getAttribute("relevanceThreshold").getValue());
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
        
        // Ensure we don't exceed max files
        if (relevantFiles.size() > maxFiles) {
            List<FileInfo> extraFiles = relevantFiles.subList(maxFiles, relevantFiles.size());
            for (FileInfo file : extraFiles) {
                file.skipped = true;
                file.skipReason = "Exceeded max files limit (" + maxFiles + ")";
                state.skippedFiles.add(file);
            }
            relevantFiles = relevantFiles.subList(0, maxFiles);
        }
        
        updateCurrentAction("Filtered to " + relevantFiles.size() + " relevant files");
        return relevantFiles;
    }
    
    /**
     * Perform iterative coding analysis
     */
    private void performCodingAnalysis(List<FileInfo> files, String instructions, String model, AnalysisState state, JSONArray inputChatlog) {
        logProgress("Starting coding analysis with " + files.size() + " relevant files");

        // Build project context first
        String projectContext = buildProjectContext(files, instructions, state);
        
        // Create comprehensive system prompt
        String systemPrompt = buildSystemPrompt(instructions, projectContext, state.operation);
        
        // Perform main analysis with streaming
        performMainAnalysis(instructions, systemPrompt, model, state, inputChatlog);
        
        // Mark files as processed
        for (FileInfo file : files) {
            file.processed = true;
            state.processedFiles.add(file);
        }
        
        setAttribute("filesProcessed", String.valueOf(state.processedFiles.size()));
    }
    
    /**
     * Build project context from relevant files
     */
    private String buildProjectContext(List<FileInfo> files, String instructions, AnalysisState state) {
        StringBuilder context = new StringBuilder();
        context.append("PROJECT ANALYSIS:\n\n");
        
        updateCurrentAction("Building project context from " + files.size() + " files...");
        
        // Categorize files by type
        Map<String, List<FileInfo>> filesByType = new HashMap<>();
        for (FileInfo file : files) {
            filesByType.computeIfAbsent(file.fileType, k -> new ArrayList<>()).add(file);
        }
        
        context.append("File distribution:\n");
        for (Map.Entry<String, List<FileInfo>> entry : filesByType.entrySet()) {
            context.append("- ").append(entry.getKey()).append(": ").append(entry.getValue().size()).append(" files\n");
        }
        context.append("\n");
        
        // Add file structure
        context.append("PROJECT STRUCTURE:\n");
        for (FileInfo file : files) {
            String relativePath = file.path.toString();
            context.append("- ").append(relativePath).append(" (").append(file.fileType).append(")\n");
        }
        context.append("\n");
        
        // Add sample file contents for most relevant files
        context.append("RELEVANT CODE SAMPLES:\n");
        files.sort((a, b) -> Double.compare(b.relevanceScore, a.relevanceScore));
        
        int samplesAdded = 0;
        for (FileInfo file : files) {
            if (samplesAdded >= 5) break; // Limit samples to avoid token overflow
            
            try {
                String content = loadFileContent(file.path);
                if (content != null && !content.trim().isEmpty()) {
                    if (content.length() > 8000) {
                        content = content.substring(0, 8000) + "\n... [truncated]";
                    }
                    
                    context.append("\nFile: ").append(file.path.toString()).append("\n");
                    context.append("Relevance: ").append(String.format("%.3f", file.relevanceScore)).append("\n");
                    context.append("```").append(getLanguageFromExtension(file.path)).append("\n");
                    context.append(content).append("\n```\n");
                    
                    samplesAdded++;
                }
            } catch (Exception e) {
                context.append("\nFile: ").append(file.path.toString()).append(" (could not read)\n");
            }
        }
        
        return context.toString();
    }
    
    /**
     * Get programming language from file extension
     */
    private String getLanguageFromExtension(Path path) {
        String fileName = path.getFileName().toString().toLowerCase();
        if (fileName.endsWith(".java")) return "java";
        if (fileName.endsWith(".py")) return "python";
        if (fileName.endsWith(".js")) return "javascript";
        if (fileName.endsWith(".ts")) return "typescript";
        if (fileName.endsWith(".cpp") || fileName.endsWith(".c")) return "cpp";
        if (fileName.endsWith(".cs")) return "csharp";
        if (fileName.endsWith(".sql")) return "sql";
        if (fileName.endsWith(".xml")) return "xml";
        if (fileName.endsWith(".json")) return "json";
        if (fileName.endsWith(".yaml") || fileName.endsWith(".yml")) return "yaml";
        return "";
    }
    
    /**
     * Load file content safely
     */
    private String loadFileContent(Path filePath) throws IOException {
        try {
            return Files.readString(filePath);
        } catch (Exception e) {
            try {
                return new String(Files.readAllBytes(filePath), "UTF-8");
            } catch (Exception e2) {
                return null;
            }
        }
    }
    
    /**
     * Perform main analysis with streaming
     */
    private void performMainAnalysis(String instructions, String systemPrompt, String model, AnalysisState state, JSONArray inputChatlog) {
        try {
            updateCurrentAction("Performing coding analysis...");
            
            JSONArray messages = createMessages(inputChatlog, instructions, systemPrompt);
            
            // Initialize the new chatlog with existing messages
            JSONArray newChatlog = new JSONArray(inputChatlog.toString());
            
            // Check if user message should be added to chatlog
            boolean addUserMessage = (Boolean) getAttribute("userMessageInChatlog").getValue();
            if (addUserMessage) {
                // Add user message to chatlog
                newChatlog.put(new JSONObject().put("role", "user").put("content", instructions));
            }
            
            // Add an initial empty assistant message to the chatlog for streaming updates
            JSONObject assistantMessage = new JSONObject().put("role", "assistant").put("content", "");
            newChatlog.put(assistantMessage);
            
            // Update the newChatlog attribute with user message and empty assistant message
            setAttribute("newChatlog", newChatlog);
            
            JSONObject options = new JSONObject();
            Double tempInput = NumberConverter.toDouble((Number) getAttribute("temperature").getValue());
            options.put("temperature", tempInput != null ? tempInput : 0.1);
            options.put("num_predict", 4000);
            options.put("num_ctx", 128000);
            
            AIResponse response = streamAIResponse(model, messages, options, "streamingOutput", newChatlog);
            state.currentAnswer = response.content;
            
        } catch (Exception e) {
            state.currentAnswer = "Error during analysis: " + e.getMessage();
            logProgress("Error in main analysis: " + e.getMessage());
        }
    }
    
    /**
     * Stream AI response with real-time updates
     */
    private AIResponse streamAIResponse(String model, JSONArray messages, JSONObject options, String outputAttribute, JSONArray chatlog) {
        boolean showThinking = (Boolean) getAttribute("showThinking").getValue();
        StringBuilder fullResponse = new StringBuilder();
        StringBuilder currentThinking = new StringBuilder();
        StringBuilder currentContent = new StringBuilder();
        
        final boolean[] inThinkingBlock = {false};
        final boolean[] thinkingComplete = {false};
        StringBuilder chunkBuffer = new StringBuilder();

        // Find the assistant message index in the chatlog to update
        int assistantMessageIndex = -1;
        for (int i = chatlog.length() - 1; i >= 0; i--) {
            JSONObject msg = chatlog.getJSONObject(i);
            if ("assistant".equals(msg.optString("role"))) {
                assistantMessageIndex = i;
                break;
            }
        }

        try {
            updateCurrentAction("Generating AI response...");
            final int assistantMessageIndexFinal = assistantMessageIndex;
            ChatCompletionResult result = performStreamingChatWithCallback(null, model, messages, options, null, true,
                    (chunk) -> {
                        fullResponse.append(chunk);
                        chunkBuffer.append(chunk);
                        
                        String bufferContent = chunkBuffer.toString();
                        
                        // Handle thinking block parsing for display purposes
                        if (!inThinkingBlock[0] && !thinkingComplete[0] && bufferContent.contains("<think>")) {
                            int thinkStart = bufferContent.indexOf("<think>");
                            if (thinkStart > 0) {
                                currentContent.append(bufferContent.substring(0, thinkStart));
                            }
                            inThinkingBlock[0] = true;
                            chunkBuffer.setLength(0);
                            chunkBuffer.append(bufferContent.substring(thinkStart + 7));
                            bufferContent = chunkBuffer.toString();
                        }
                        
                        if (inThinkingBlock[0] && bufferContent.contains("</think>")) {
                            int thinkEnd = bufferContent.indexOf("</think>");
                            currentThinking.append(bufferContent.substring(0, thinkEnd));
                            
                            if (showThinking) {
                                setAttribute("aiThinking", currentThinking.toString().isBlank() == false ? "<think>" +  currentThinking.toString() + "</think>" : "");
                                updateCurrentThought("AI is thinking...");
                            }
                            
                            inThinkingBlock[0] = false;
                            thinkingComplete[0] = true;
                            
                            String remainingContent = bufferContent.substring(thinkEnd + 8);
                            currentContent.append(remainingContent);
                            chunkBuffer.setLength(0);
                        } else if (inThinkingBlock[0]) {
                            currentThinking.append(bufferContent);
                            if (showThinking) {
                                setAttribute("aiThinking",currentThinking.toString().isBlank() == false ? "<think>" +  currentThinking.toString() + "</think>" : "");
                            }
                            chunkBuffer.setLength(0);
                        } else if (thinkingComplete[0] || !bufferContent.contains("<think>")) {
                            currentContent.append(bufferContent);
                            chunkBuffer.setLength(0);
                        }

                        // Update real-time response display
                        setAttribute("aiResponse", currentContent.toString());
                        setAttribute(outputAttribute, currentContent.toString());
                        
                        // Update the assistant message in the chatlog during streaming with the full raw response
                        if (assistantMessageIndexFinal >= 0) {
                            JSONObject assistantMsg = chatlog.getJSONObject(assistantMessageIndexFinal);
                            assistantMsg.put("content", fullResponse.toString()); // Use fullResponse to include thinking tags
                            chatlog.put(assistantMessageIndexFinal, assistantMsg);
                            setAttribute("newChatlog", chatlog);
                        }
                    });

            if (chunkBuffer.length() > 0 && !inThinkingBlock[0]) {
                currentContent.append(chunkBuffer.toString());
                setAttribute("aiResponse", currentContent.toString());
                setAttribute(outputAttribute, currentContent.toString());
                
                // Final update to chatlog
                if (assistantMessageIndex >= 0) {
                    JSONObject assistantMsg = chatlog.getJSONObject(assistantMessageIndex);
                    assistantMsg.put("content", fullResponse.toString());
                    chatlog.put(assistantMessageIndex, assistantMsg);
                    setAttribute("newChatlog", chatlog);
                }
            }

            AIResponse response = parseAIResponse(result.content);

            return response;

        } catch (Exception e) {
            logProgress("Error in streaming AI response: " + e.getMessage());
            return new AIResponse("", "Error: " + e.getMessage(), "");
        }
    }
    
    /**
     * Create final outputs
     */
    private void createFinalOutputs(AnalysisState state, JSONArray inputChatlog, String instructions) {
        // Get the final chatlog from the attribute (it was updated during streaming)
        JSONArray finalChatlog = (JSONArray) getAttribute("newChatlog").getValue();
        if (finalChatlog == null) {
            // Fallback: create chatlog manually
            finalChatlog = new JSONArray();
            for (int i = 0; i < inputChatlog.length(); i++) {
                finalChatlog.put(inputChatlog.getJSONObject(i));
            }
            
            // Check if user message should be added to chatlog
            boolean addUserMessage = (Boolean) getAttribute("userMessageInChatlog").getValue();
            if (addUserMessage) {
                finalChatlog.put(new JSONObject().put("role", "user").put("content", instructions));
            }
            
            if (state.currentAnswer != null && !state.currentAnswer.trim().isEmpty()) {
                finalChatlog.put(new JSONObject().put("role", "assistant").put("content", state.currentAnswer));
            }
        }
        
        setAttribute("result", state.currentAnswer);
        setAttribute("streamingOutput", state.currentAnswer);
        setAttribute("newChatlog", finalChatlog);
        setAttribute("completed", true);
        
        // Create processed files list
        JSONArray processedList = new JSONArray();
        for (FileInfo file : state.processedFiles) {
            JSONObject fileObj = new JSONObject();
            fileObj.put("path", file.path.toString());
            fileObj.put("relevanceScore", file.relevanceScore);
            fileObj.put("fileType", file.fileType);
            fileObj.put("processed", true);
            processedList.put(fileObj);
        }
        
        for (FileInfo file : state.skippedFiles) {
            JSONObject fileObj = new JSONObject();
            fileObj.put("path", file.path.toString());
            fileObj.put("relevanceScore", file.relevanceScore);
            fileObj.put("fileType", file.fileType);
            fileObj.put("processed", false);
            fileObj.put("skipped", true);
            fileObj.put("skipReason", file.skipReason);
            processedList.put(fileObj);
        }
        
        setAttribute("processedFilesList", processedList);
    }
    
    /**
     * Build system prompt based on detected operation
     */
    private String buildSystemPrompt(String instructions, String projectContext, String operation) {
        StringBuilder systemPrompt = new StringBuilder();
        systemPrompt.append("You are a senior software engineer and coding assistant. ");
        
        switch (operation) {
            case "analyze":
                systemPrompt.append("Analyze the provided codebase and provide insights about architecture, design patterns, code quality, and potential improvements.");
                break;
            case "generate":
                systemPrompt.append("Generate clean, well-documented code following best practices. Include proper imports, documentation comments, and follow standard naming conventions.");
                break;
            case "refactor":
                systemPrompt.append("Refactor the provided code to improve readability, performance, and maintainability while preserving functionality.");
                break;
            case "test":
                systemPrompt.append("Generate comprehensive unit tests. Cover normal functionality, edge cases, and error conditions.");
                break;
            case "debug":
                systemPrompt.append("Find and explain potential bugs, issues, and problems in the code. Suggest fixes and improvements.");
                break;
            case "document":
                systemPrompt.append("Generate clear documentation including code comments, README sections, and usage examples.");
                break;
            default:
                systemPrompt.append("Answer questions about the codebase and provide helpful coding assistance based on the project context.");
                break;
        }
        
        systemPrompt.append("\n\nHere is the project context:\n").append(projectContext);
        
        return systemPrompt.toString();
    }
    
    /**
     * Detect operation type from instructions
     */
    private String detectOperation(String instructions) {
        String lower = instructions.toLowerCase();
        
        if (lower.contains("analyze") || lower.contains("review") || lower.contains("examine")) {
            return "analyze";
        } else if (lower.contains("generate") || lower.contains("create") || lower.contains("build") || lower.contains("make")) {
            return "generate";
        } else if (lower.contains("refactor") || lower.contains("improve") || lower.contains("optimize")) {
            return "refactor";
        } else if (lower.contains("test") || lower.contains("junit")) {
            return "test";
        } else if (lower.contains("bug") || lower.contains("debug") || lower.contains("issue") || lower.contains("problem")) {
            return "debug";
        } else if (lower.contains("document") || lower.contains("readme") || lower.contains("javadoc")) {
            return "document";
        } else {
            return "question";
        }
    }

    // Utility methods from DirectoryAnalysisAgent
    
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
    
    private void handleError(Exception e) {
        String errorMsg = "Error during coding analysis: " + e.getMessage();
        setAttribute("error", errorMsg);
        setAttribute("result", errorMsg);
        setAttribute("completed", true);
        setAttribute("status", "Error");
        
        // Create error chatlog
        JSONArray errorChatlog = initializeChatlog();
        
        // Check if user message should be added to chatlog
        boolean addUserMessage = (Boolean) getAttribute("userMessageInChatlog").getValue();
        if (addUserMessage) {
            errorChatlog.put(new JSONObject().put("role", "user").put("content", getAttribute("instructions").getValue().toString()));
        }
        
        errorChatlog.put(new JSONObject().put("role", "assistant").put("content", errorMsg));
        setAttribute("newChatlog", errorChatlog);
        
        logProgress("Error: " + e.getMessage());
        e.printStackTrace();
    }
    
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
            return new AIResponse("", rawResponse.trim(), rawResponse);
        }
    }
    
    public static class ChatCompletionResult {
        public String content;
        public JSONObject finalResponse;
    }
    
    public static ChatCompletionResult performStreamingChatWithCallback(Object node, String model,
            JSONArray messages, JSONObject options, JSONObject format, boolean keepAlive, StreamingCallback callback)
            throws Exception {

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

        try (LocalModelManager.Lease lease = LocalModelManager.get().acquireOllama(OllamaUtility.HOST_URL, payload)) {
            return sendStreamingChat(node, payload, callback);
        }
    }

    private static ChatCompletionResult sendStreamingChat(Object node, JSONObject payload, StreamingCallback callback)
            throws Exception {
        URL url = new URL(OllamaUtility.HOST_URL + "/api/chat");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/json");
        connection.setDoOutput(true);
        connection.setDoInput(true);
        connection.setConnectTimeout(30000);
        connection.setReadTimeout(300000);
        connection.setInstanceFollowRedirects(false);

        try (OutputStream os = connection.getOutputStream()) {
            byte[] input = payload.toString().getBytes("utf-8");
            os.write(input, 0, input.length);
            os.flush();
        }

        int responseCode = connection.getResponseCode();
        if (responseCode != 200) {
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
                // Ignore
            }
            throw new IOException("HTTP " + responseCode + ": " + connection.getResponseMessage()
                    + (errorResponse.isEmpty() ? "" : "\nError: " + errorResponse));
        }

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

                    if (chunk.has("message")) {
                        JSONObject message = chunk.getJSONObject("message");
                        if (message.has("content")) {
                            String content = message.getString("content");
                            fullContent.append(content);

                            if (callback != null) {
                                callback.onChunk(content);
                            }
                        }
                    }

                    if (chunk.optBoolean("done", false)) {
                        finalResponse = chunk;
                        break;
                    }

                } catch (Exception e) {
                    System.err.println("Error parsing streaming chunk: " + e.getMessage());
                }
            }
        } finally {
            connection.disconnect();
        }

        ChatCompletionResult result = new ChatCompletionResult();
        result.content = fullContent.toString();
        result.finalResponse = finalResponse;

        return result;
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
        if (currentLog == null) currentLog = "";

        setAttribute("progressLog", currentLog + logEntry);
        System.out.println("[CODING-PROGRESS] " + message);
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

    public void stop() {
        shouldStop.set(true);
        logProgress("Manual stop requested");
    }
}