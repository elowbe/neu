package com.loom.graph.nodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.ollama.OllamaUtility;

/**
 * Node that builds retrieval-augmented context for agents using Ollama embeddings.
 *
 * High-level pipeline:
 * 1. Discover files under a directory (with extension and size filters)
 * 2. Chunk files into manageable segments
 * 3. Generate embeddings for the query and chunks via Ollama
 * 4. Rank chunks by semantic similarity, dependency importance and recency
 * 5. Output structured chunks plus a concatenated context string
 */
public class OllamaContextConstructionNode extends Node {
    {
        nodeDescription = "Builds query-relevant context from directory files by chunking content, scoring embeddings/dependencies/recency, and enforcing per-file, chunk-count, and context-length limits; returns selected chunks, combined context, and statistics.";
    }


	private static class FileChunk {
		Path path;
		int index;
		int start;
		int end;
		String content;
		double similarity;
		double dependencyScore;
		double recencyScore;
		double finalScore;
	}

	public OllamaContextConstructionNode(Graph graph) {
		super(graph);

		// Core inputs
		addAttribute(new Attribute(this, String.class, "directory", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "query", IOState.INPUT, true));

		// Embedding / retrieval configuration
		addAttribute(new Attribute(this, String.class, "embeddingModel", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "fileExtensions", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "maxFileSize", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "maxFiles", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "chunkSize", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "chunkOverlap", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "maxChunks", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "maxChunksPerFile", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "maxContextChars", IOState.INPUT, false));

		// Ranking weights
		addAttribute(new Attribute(this, Double.class, "similarityWeight", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "dependencyWeight", IOState.INPUT, false));
		addAttribute(new Attribute(this, Double.class, "recencyWeight", IOState.INPUT, false));

		// Outputs
		addAttribute(new Attribute(this, JSONArray.class, "contextChunks", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "combinedContext", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "stats", IOState.OUTPUT, false));

		// Defaults
		getAttribute("embeddingModel").setValue("nomic-embed-text");
		getAttribute("fileExtensions")
				.setValue(".java,.kt,.ts,.tsx,.js,.jsx,.py,.cs,.go,.cpp,.c,.h,.hpp,.json,.md,.txt");
		getAttribute("maxFileSize").setValue(1024 * 1024); // 1MB
		getAttribute("maxFiles").setValue(200);
		getAttribute("chunkSize").setValue(2000);
		getAttribute("chunkOverlap").setValue(200);
		getAttribute("maxChunks").setValue(40);
		getAttribute("maxChunksPerFile").setValue(10);
		getAttribute("maxContextChars").setValue(16000);
		getAttribute("similarityWeight").setValue(0.6);
		getAttribute("dependencyWeight").setValue(0.2);
		getAttribute("recencyWeight").setValue(0.2);
	}

	@Override
	public void execute() {
		try {
			if (isGraphStopped()) {
				setAttribute("stats", "Cancelled: graph stopped before start.");
				return;
			}

			String directory = getAttribute("directory").getValue().toString();
			String query = getAttribute("query").getValue().toString();

			if (directory == null || directory.trim().isEmpty() || query == null || query.trim().isEmpty()) {
				setAttribute("contextChunks", new JSONArray());
				setAttribute("combinedContext", "");
				setAttribute("stats", "Missing directory or query input.");
				return;
			}

			String embeddingModel = getAttribute("embeddingModel").getValue().toString();
			String extensionsStr = getAttribute("fileExtensions").getValue().toString();
			int maxFileSize = getAttributeValueAs("maxFileSize", Integer.class);
			int maxFiles = getAttributeValueAs("maxFiles", Integer.class);
			int chunkSize = getAttributeValueAs("chunkSize", Integer.class);
			int chunkOverlap = getAttributeValueAs("chunkOverlap", Integer.class);
			int maxChunks = getAttributeValueAs("maxChunks", Integer.class);
			int maxChunksPerFile = getAttributeValueAs("maxChunksPerFile", Integer.class);
			int maxContextChars = getAttributeValueAs("maxContextChars", Integer.class);

			double similarityWeight = getAttributeValueAs("similarityWeight", Double.class);
			double dependencyWeight = getAttributeValueAs("dependencyWeight", Double.class);
			double recencyWeight = getAttributeValueAs("recencyWeight", Double.class);

			// Normalize weights if they do not sum to 1
			double weightSum = similarityWeight + dependencyWeight + recencyWeight;
			if (weightSum <= 0.0) {
				similarityWeight = 1.0;
				dependencyWeight = 0.0;
				recencyWeight = 0.0;
				weightSum = 1.0;
			}
			similarityWeight /= weightSum;
			dependencyWeight /= weightSum;
			recencyWeight /= weightSum;

			Path dirPath = Paths.get(directory);
			if (!Files.exists(dirPath) || !Files.isDirectory(dirPath)) {
				setAttribute("contextChunks", new JSONArray());
				setAttribute("combinedContext", "");
				setAttribute("stats", "Directory does not exist or is not a directory: " + directory);
				return;
			}

			Set<String> allowedExtensions = new HashSet<>(Arrays.asList(extensionsStr.split(",")));

			// Discover candidate files
			List<Path> files = new ArrayList<>();
			try (Stream<Path> paths = Files.walk(dirPath)) {
				paths.filter(Files::isRegularFile).forEach(path -> {
					if (isGraphStopped()) {
						return;
					}
					try {
						String fileName = path.getFileName().toString().toLowerCase();
						boolean hasAllowedExtension = allowedExtensions.stream()
								.anyMatch(ext -> fileName.endsWith(ext.toLowerCase().trim()));
						if (!hasAllowedExtension) {
							return;
						}
						long size = Files.size(path);
						if (size <= maxFileSize) {
							files.add(path);
						}
					} catch (IOException e) {
						// Ignore unreadable files
					}
				});
			}

			if (files.isEmpty()) {
				setAttribute("contextChunks", new JSONArray());
				setAttribute("combinedContext", "");
				setAttribute("stats", "No files found matching filters in directory: " + directory);
				return;
			}

	

			if (isGraphStopped()) {
				setAttribute("contextChunks", new JSONArray());
				setAttribute("combinedContext", "");
				setAttribute("stats", "Cancelled: graph stopped after file discovery.");
				return;
			}

			// Precompute recency scores
			Map<Path, Long> modifiedTimes = new HashMap<>();
			long minTime = Long.MAX_VALUE;
			long maxTime = Long.MIN_VALUE;
			for (Path path : files) {
				try {
					FileTime ft = Files.getLastModifiedTime(path);
					long t = ft.toMillis();
					modifiedTimes.put(path, t);
					if (t < minTime) {
						minTime = t;
					}
					if (t > maxTime) {
						maxTime = t;
					}
				} catch (IOException e) {
					// If we can't read modification time, treat as oldest
					modifiedTimes.put(path, minTime == Long.MAX_VALUE ? 0L : minTime);
				}
			}
			final long minModTime = (minTime == Long.MAX_VALUE) ? 0L : minTime;
			final long maxModTime = (maxTime == Long.MIN_VALUE) ? minModTime : maxTime;
			final long modRange = Math.max(1L, maxModTime - minModTime);

			// Precompute dependency-like importance per file (heuristic)
			Map<Path, Double> dependencyScores = new HashMap<>();
			for (Path path : files) {
				if (isGraphStopped()) {
					setAttribute("contextChunks", new JSONArray());
					setAttribute("combinedContext", "");
					setAttribute("stats", "Cancelled: graph stopped during dependency scoring.");
					return;
				}
				dependencyScores.put(path, computeDependencyScore(path));
			}

			// Generate query embedding
			JSONArray queryEmbedding = generateEmbedding(query, embeddingModel);
			double[] queryVector = toVector(queryEmbedding);
			if (queryVector == null) {
				setAttribute("contextChunks", new JSONArray());
				setAttribute("combinedContext", "");
				setAttribute("stats", "Failed to generate query embedding with model: " + embeddingModel);
				setAttribute("error", "Failed to generate query embedding with model: " + embeddingModel);
				return;
			}

			List<FileChunk> allChunks = new ArrayList<>();
			int filesProcessed = 0;
			int chunksEmbedded = 0;

			for (Path path : files) {
				if (isGraphStopped()) {
					setAttribute("contextChunks", new JSONArray());
					setAttribute("combinedContext", "");
					setAttribute("stats", "Cancelled: graph stopped during file processing.");
					return;
				}

				String content;
				try {
					content = Files.readString(path);
				} catch (IOException e) {
					continue;
				}
				if (content == null || content.isEmpty()) {
					continue;
				}

				List<FileChunk> chunks = chunkFile(path, content, chunkSize, chunkOverlap, maxChunksPerFile);
				if (chunks.isEmpty()) {
					continue;
				}

				double fileDependencyScore = dependencyScores.getOrDefault(path, 0.0);
				long modTime = modifiedTimes.getOrDefault(path, minModTime);
				double recencyScore = (double) (modTime - minModTime) / (double) modRange;
				if (recencyScore < 0.0) {
					recencyScore = 0.0;
				}
				if (recencyScore > 1.0) {
					recencyScore = 1.0;
				}

				for (FileChunk chunk : chunks) {
					if (isGraphStopped()) {
						setAttribute("contextChunks", new JSONArray());
						setAttribute("combinedContext", "");
						setAttribute("stats", "Cancelled: graph stopped during chunk embedding.");
						return;
					}

					JSONArray chunkEmbedding = generateEmbedding(chunk.content, embeddingModel);
					double[] chunkVector = toVector(chunkEmbedding);
					if (chunkVector == null || chunkVector.length != queryVector.length) {
						continue;
					}

					double similarity = cosineSimilarity(queryVector, chunkVector);
					chunk.similarity = similarity;
					chunk.dependencyScore = fileDependencyScore;
					chunk.recencyScore = recencyScore;

					// Final ranking score
					chunk.finalScore = (similarity * similarityWeight) + (fileDependencyScore * dependencyWeight)
							+ (recencyScore * recencyWeight);

					allChunks.add(chunk);
					chunksEmbedded++;
				}

				filesProcessed++;
			}

			if (allChunks.isEmpty()) {
				setAttribute("contextChunks", new JSONArray());
				setAttribute("combinedContext", "");
				setAttribute("stats",
						"No chunks produced after embedding. Files processed: " + filesProcessed + ", chunks: 0");
				return;
			}

			// Sort chunks by final score descending
			Collections.sort(allChunks, new Comparator<FileChunk>() {
				@Override
				public int compare(FileChunk a, FileChunk b) {
					return Double.compare(b.finalScore, a.finalScore);
				}
			});

			// Build outputs
			JSONArray contextChunks = new JSONArray();
			StringBuilder combined = new StringBuilder();

			int usedChunks = 0;
			int usedChars = 0;

			for (FileChunk chunk : allChunks) {
				if (isGraphStopped()) {
					setAttribute("contextChunks", new JSONArray());
					setAttribute("combinedContext", "");
					setAttribute("stats", "Cancelled: graph stopped while building outputs.");
					return;
				}

				if (usedChunks >= maxChunks || usedChars >= maxContextChars) {
					break;
				}

				JSONObject obj = new JSONObject();
				obj.put("path", chunk.path.toString());
				obj.put("chunkIndex", chunk.index);
				obj.put("start", chunk.start);
				obj.put("end", chunk.end);
				obj.put("similarity", chunk.similarity);
				obj.put("dependencyScore", chunk.dependencyScore);
				obj.put("recencyScore", chunk.recencyScore);
				obj.put("finalScore", chunk.finalScore);
				obj.put("content", chunk.content);
				contextChunks.put(obj);

				String header = "// File: " + chunk.path.toString() + " | chunk " + chunk.index + " | score "
						+ String.format("%.3f", chunk.finalScore) + "\n";
				String block = header + chunk.content + "\n\n";

				if (usedChars + block.length() > maxContextChars) {
					break;
				}

				combined.append(block);
				usedChars += block.length();
				usedChunks++;
			}

			String stats = "Files scanned: " + files.size() + ", files processed: " + filesProcessed + ", chunks embedded: "
					+ chunksEmbedded + ", chunks returned: " + usedChunks;

			setAttribute("contextChunks", contextChunks);
			setAttribute("combinedContext", combined.toString());
			setAttribute("stats", stats);

		} catch (Exception e) {
			setAttribute("contextChunks", new JSONArray());
			setAttribute("combinedContext", "");
			setAttribute("stats", "Error during context construction: " + e.getMessage());
			setAttribute("error", "Error during context construction: " + e.getMessage());
			e.printStackTrace();
		}
	}

	private List<FileChunk> chunkFile(Path path, String content, int chunkSize, int chunkOverlap,
			int maxChunksPerFile) {
		List<FileChunk> chunks = new ArrayList<>();
		if (chunkSize <= 0) {
			return chunks;
		}
		int len = content.length();
		int index = 0;
		int chunkIndex = 0;

		while (index < len && chunkIndex < maxChunksPerFile) {
			int end = index + chunkSize;
			if (end >= len) {
				end = len;
			} else {
				// Try to end at a newline boundary if possible
				int newlinePos = content.lastIndexOf('\n', end);
				if (newlinePos > index + (chunkSize / 2)) {
					end = newlinePos;
				}
			}

			String chunkText = content.substring(index, end).trim();
			if (!chunkText.isEmpty()) {
				FileChunk chunk = new FileChunk();
				chunk.path = path;
				chunk.index = chunkIndex;
				chunk.start = index;
				chunk.end = end;
				chunk.content = chunkText;
				chunks.add(chunk);
				chunkIndex++;
			}

			if (end >= len) {
				break;
			}
			index = end - Math.max(0, chunkOverlap);
			if (index < 0) {
				index = 0;
			}
		}

		return chunks;
	}

	private JSONArray generateEmbedding(String text, String embeddingModel) {
		try {
			JSONObject options = new JSONObject();
			options.put("truncate", true);
			// Keep the embedding model warm for faster subsequent calls
			options.put("keep_alive", "30m");
			return OllamaUtility.generateEmbeddings(embeddingModel, text, options);
		} catch (Exception e) {
			System.err.println("Failed to generate embedding: " + e.getMessage());
			return null;
		}
	}

	private double[] toVector(JSONArray embedding) {
		if (embedding == null || embedding.length() == 0) {
			return null;
		}

		JSONArray vecArray;
		Object first = embedding.get(0);
		if (first instanceof JSONArray) {
			vecArray = (JSONArray) first;
		} else {
			vecArray = embedding;
		}

		double[] vec = new double[vecArray.length()];
		for (int i = 0; i < vecArray.length(); i++) {
			vec[i] = vecArray.getDouble(i);
		}
		return vec;
	}

	private double cosineSimilarity(double[] a, double[] b) {
		if (a == null || b == null || a.length == 0 || b.length == 0 || a.length != b.length) {
			return 0.0;
		}
		double dot = 0.0;
		double normA = 0.0;
		double normB = 0.0;
		for (int i = 0; i < a.length; i++) {
			double va = a[i];
			double vb = b[i];
			dot += va * vb;
			normA += va * va;
			normB += vb * vb;
		}
		if (normA == 0.0 || normB == 0.0) {
			return 0.0;
		}
		return dot / (Math.sqrt(normA) * Math.sqrt(normB));
	}

	private double computeDependencyScore(Path path) {
		String pathStr = path.toString().toLowerCase();
		String fileName = path.getFileName().toString().toLowerCase();

		double score = 0.0;

		// Central / core directories
		if (pathStr.contains("/core/") || pathStr.contains("\\core\\") || pathStr.contains("/common/")
				|| pathStr.contains("\\common\\") || pathStr.contains("/shared/") || pathStr.contains("\\shared\\")) {
			score += 0.5;
		}

		// Important filenames
		if (fileName.contains("main") || fileName.contains("index") || fileName.contains("app")
				|| fileName.contains("service") || fileName.contains("controller")) {
			score += 0.3;
		}

		// Code vs non-code
		if (fileName.endsWith(".java") || fileName.endsWith(".kt") || fileName.endsWith(".ts")
				|| fileName.endsWith(".tsx") || fileName.endsWith(".js") || fileName.endsWith(".jsx")
				|| fileName.endsWith(".py") || fileName.endsWith(".cs") || fileName.endsWith(".go")
				|| fileName.endsWith(".cpp") || fileName.endsWith(".c") || fileName.endsWith(".h")
				|| fileName.endsWith(".hpp")) {
			score += 0.2;
		}

		// Documentation slightly down-weighted
		if (fileName.endsWith(".md") || fileName.endsWith(".txt")) {
			score += 0.1;
		}

		if (score > 1.0) {
			score = 1.0;
		}
		return score;
	}

	private boolean isGraphStopped() {
		return getGraph() != null && getGraph().isRunning == false;
	}
}

