package com.loom.systemone;

import com.loom.ModelStorage;
import com.loom.graph.Attribute;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Inputs and dataset staging of the LFM3 fine-tuning node; training runs lfm3_finetune.py through {@link SystemOneSupport}. */
public final class LFM3FineTuneSupport {
    private final Node node;
    private final SystemOneSupport bridge;

    public LFM3FineTuneSupport(Node node) {
        this.node = node;
        bridge = new SystemOneSupport(node, "lfm3");
    }

    public void addAttributes() {
        // A JSONL or JSON file, JSONL or JSON array text, or a list of row objects.
        input(Object.class, "dataset", null);
        input(Object.class, "eval-dataset", null);
        options("method", "lora", List.of("lora", "full"));
        input(String.class, "output-directory", "");
        input(Number.class, "epochs", 1);
        // 0 picks the method's default: 2e-4 for LoRA, 1e-5 for full.
        input(Number.class, "learning-rate", 0);
        input(Number.class, "batch-size", 1);
        input(Number.class, "grad-accum", 8);
        input(Number.class, "max-length", 2048);
        input(Number.class, "lora-rank", 16);
        input(Number.class, "lora-alpha", 32);
        input(Boolean.class, "merge", false);
        options("device", "auto", List.of("auto", "cpu", "cuda", "mps"));
        input(String.class, "python-command", System.getProperty("os.name", "").startsWith("Windows") ? "python" : "python3");
        input(Number.class, "timeout-seconds", 86400);
        output(String.class, "adapter");
        output(JSONObject.class, "result");
        output(String.class, "status");
    }

    private void input(Class<?> type, String name, Object value) {
        node.addAttribute(new Attribute(node, type, name, IOState.INPUT, false, value));
    }
    private void options(String name, String value, List<String> values) {
        node.addAttribute(new Attribute(node, String.class, name, IOState.INPUT, false, value).setOptions(values));
    }
    private void output(Class<?> type, String name) {
        node.addAttribute(new Attribute(node, type, name, IOState.OUTPUT, false));
    }
    private Object value(String name) { return node.getAttribute(name).getValue(); }
    private String string(String name) { return Objects.toString(value(name), "").trim(); }

    private double number(String name, double min, double max) {
        double n = Double.parseDouble(string(name));
        if (!Double.isFinite(n) || n < min || n > max)
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        return n;
    }

    private int integer(String name, int min, int max) {
        double n = number(name, min, max);
        if (n != Math.rint(n)) throw new IllegalArgumentException(name + " must be an integer");
        return (int) n;
    }

    public synchronized void execute() {
        bridge.begin();
        node.setAttribute("error", null);
        node.setAttribute("adapter", null);
        node.setAttribute("result", null);
        Path staging = null;
        try {
            // Validate everything before creating environments or downloading weights.
            List<JSONObject> train = rows("dataset", value("dataset"));
            if (train.isEmpty()) throw new IllegalArgumentException("Connect a dataset");
            List<JSONObject> eval = rows("eval-dataset", value("eval-dataset"));
            String method = string("method");
            if (!List.of("lora", "full").contains(method)) throw new IllegalArgumentException("method must be lora or full");
            String device = string("device");
            if (!List.of("auto", "cpu", "cuda", "mps").contains(device)) throw new IllegalArgumentException("Unsupported device: " + device);
            if (string("python-command").isEmpty()) throw new IllegalArgumentException("python-command is required");
            double rate = number("learning-rate", 0, 1);
            JSONObject job = new JSONObject().put("backend", "lfm3").put("task", "finetune").put("model", LFM3Support.TEXT)
                    .put("device", device).put("method", method)
                    .put("epochs", number("epochs", 0.01, 1000))
                    .put("batch_size", integer("batch-size", 1, 1024))
                    .put("grad_accum", integer("grad-accum", 1, 1024))
                    .put("max_length", integer("max-length", 16, 262144))
                    .put("rank", integer("lora-rank", 1, 1024))
                    .put("alpha", integer("lora-alpha", 1, 4096))
                    .put("merge", Boolean.parseBoolean(string("merge")));
            if (rate > 0) job.put("learning_rate", rate);
            int timeout = integer("timeout-seconds", 1, 604800);
            Path output = outputDirectory(method);
            job.put("output", output.toString());

            staging = Files.createTempDirectory("neu-lfm3-finetune-");
            job.put("data", writeRows(staging.resolve("train.jsonl"), train).toString());
            if (!eval.isEmpty()) job.put("eval", writeRows(staging.resolve("eval.jsonl"), eval).toString());
            node.setAttribute("status", "Preparing LFM3 fine-tuning; first run downloads dependencies and the model");
            JSONObject response = bridge.submit(job, staging, timeout);
            node.setAttribute("result", response);
            node.setAttribute("adapter", response.getString("adapter"));
            node.setAttribute("status", "Complete: " + response.optInt("steps") + " steps, loss "
                    + String.format("%.4g", response.optDouble("train_loss")));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            node.setAttribute("error", "LFM3 fine-tuning cancelled");
            node.setAttribute("status", "Cancelled");
        } catch (Exception e) {
            node.setAttribute("error", "LFM3 fine-tuning: " + e.getMessage());
            node.setAttribute("status", "Failed");
        } finally {
            if (staging != null) delete(staging);
        }
    }

    /** The chosen directory, which must be empty, or a new one under the model storage location. */
    private Path outputDirectory(String method) throws IOException {
        if (string("output-directory").isEmpty()) {
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            return ModelStorage.dir("lfm3", "fine-tunes").resolve(method + "-" + stamp);
        }
        Path path = Path.of(string("output-directory").replace("\"", "")).toAbsolutePath();
        if (Files.isRegularFile(path)) throw new IllegalArgumentException("output-directory is a file: " + path);
        if (Files.isDirectory(path)) {
            try (var entries = Files.list(path)) {
                if (entries.findAny().isPresent()) throw new IllegalArgumentException("output-directory is not empty: " + path);
            }
        }
        return path;
    }

    /**
     * Training rows from a file, JSONL or JSON array text, or a list. Every row needs the same one of
     * messages, prompt with completion, or text; null or blank means no rows.
     */
    static List<JSONObject> rows(String name, Object raw) throws IOException {
        List<Object> items = new ArrayList<>();
        if (raw == null || raw == JSONObject.NULL || raw.toString().isBlank()) return List.of();
        if (raw instanceof JSONArray array) {
            array.forEach(items::add);
        } else if (raw instanceof Iterable<?> many) {
            many.forEach(items::add);
        } else if (raw instanceof JSONObject || raw instanceof Map<?, ?>) {
            items.add(raw);
        } else {
            String text = raw.toString().trim();
            Path file = text.contains("\n") || text.startsWith("{") || text.startsWith("[") ? null : Path.of(text.replace("\"", ""));
            if (file != null) {
                if (!Files.isRegularFile(file)) throw new IllegalArgumentException(name + " file does not exist: " + file.toAbsolutePath());
                text = Files.readString(file, StandardCharsets.UTF_8).trim();
            }
            if (text.startsWith("[")) {
                new JSONArray(text).forEach(items::add);
            } else {
                for (String line : text.split("\\R")) if (!line.isBlank()) items.add(line);
            }
        }
        List<JSONObject> rows = new ArrayList<>();
        String kind = null;
        for (Object item : items) {
            int index = rows.size() + 1;
            JSONObject row;
            try {
                row = item instanceof JSONObject j ? j : item instanceof Map<?, ?> m ? new JSONObject(m)
                        : new JSONObject(new JSONTokener(item.toString()));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(name + " row " + index + " is not a JSON object");
            }
            String rowKind = row.has("messages") ? "messages" : row.has("prompt") && row.has("completion") ? "prompt/completion"
                    : row.has("text") ? "text" : null;
            if (rowKind == null)
                throw new IllegalArgumentException(name + " row " + index + " needs messages, prompt and completion, or text");
            if (kind != null && !kind.equals(rowKind))
                throw new IllegalArgumentException(name + " row " + index + " has " + rowKind + " but earlier rows have " + kind);
            kind = rowKind;
            rows.add(row);
        }
        return rows;
    }

    private static Path writeRows(Path path, List<JSONObject> rows) throws IOException {
        StringBuilder text = new StringBuilder();
        for (JSONObject row : rows) text.append(row).append('\n');
        return Files.writeString(path, text, StandardCharsets.UTF_8);
    }

    private static void delete(Path dir) {
        try (var paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
        } catch (IOException ignored) {}
    }

    public void cancel() { bridge.cancel(); }
}
