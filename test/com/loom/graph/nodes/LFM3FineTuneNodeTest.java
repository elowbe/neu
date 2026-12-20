package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import com.jinteractive.main.AppDirs;
import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Offline dataset validation and job tests with a fake Python worker */
public final class LFM3FineTuneNodeTest {
    private static final String CHAT = "{\"messages\": [{\"role\": \"user\", \"content\": \"hi\"}, {\"role\": \"assistant\", \"content\": \"hello\"}]}";

    @Tag("external")
    @Test
    void regression() throws Exception {
        Path root = Files.createTempDirectory("lfm3-finetune-test-");
        System.setProperty("app.dir", root.toString());
        AppDirs.init("Neu");
        validation(root);
        if (!System.getProperty("os.name").startsWith("Windows")) jobs(root);
        System.out.println("LFM3 fine-tune node tests passed");
    }

    private static void validation(Path root) throws Exception {
        Node node = new LFM3FineTuneNode(new Graph());
        check(node.async, "Training must not block the graph");
        check(NodeLoader.getAllNodeClasses(false).contains(LFM3FineTuneNode.class), "Node must be discoverable");
        node.setAttribute("adapter", "stale");
        node.execute();
        check(error(node).contains("Connect a dataset"), "Missing dataset must fail before setup");
        check(node.getAttribute("adapter").getValue() == null, "Clear stale output");
        node.setAttribute("dataset", root.resolve("missing.jsonl").toString());
        node.execute();
        check(error(node).contains("does not exist"), "Reject a missing file");
        node.setAttribute("dataset", "{\"question\": \"x\"}");
        node.execute();
        check(error(node).contains("row 1 needs messages"), "Reject rows of no known format");
        node.setAttribute("dataset", CHAT + "\n{\"text\": \"raw\"}");
        node.execute();
        check(error(node).contains("row 2 has text"), "Reject mixed formats");
        node.setAttribute("dataset", CHAT + "\nnot json");
        node.execute();
        check(error(node).contains("row 2 is not a JSON object"), "Reject malformed rows");
        node.setAttribute("dataset", CHAT);
        Path full = Files.createDirectories(root.resolve("full"));
        Files.writeString(full.resolve("x"), "x");
        node.setAttribute("output-directory", full.toString());
        node.execute();
        check(error(node).contains("not empty"), "Never train over an existing result");
        node.setAttribute("output-directory", "");
        node.setAttribute("method", "qlora");
        node.execute();
        check(error(node).contains("method"), "Reject unknown methods");
        node.setAttribute("method", "lora");
        node.setAttribute("learning-rate", -1);
        node.execute();
        check(error(node).contains("learning-rate"), "Reject negative learning rates");
    }

    /** A fake Python echoes the job, then answers as lfm3_finetune.train would. */
    private static void jobs(Path root) throws Exception {
        Path python = root.resolve("fake-python");
        Files.writeString(python, """
            #!/usr/bin/env python3
            import json, pathlib, sys
            job = json.loads(pathlib.Path(sys.argv[3]).read_text())
            rows = [json.loads(line) for line in pathlib.Path(job['data']).read_text().splitlines()]
            print('NEU_PROGRESS Training step 1/1, loss 0.5', flush=True)
            response = {'adapter': job['output'], 'steps': 1, 'train_loss': 0.5, 'job': job, 'rows': rows,
                        'eval': job.get('eval') and pathlib.Path(job['eval']).exists()}
            pathlib.Path(sys.argv[4]).write_text(json.dumps(response))
            """);
        check(python.toFile().setExecutable(true), "Executable fake worker");
        Path output = root.resolve("my-lora");

        Node node = new LFM3FineTuneNode(new Graph());
        node.setAttribute("python-command", python.toString());
        node.setAttribute("output-directory", output.toString());
        node.setAttribute("dataset", List.of(new JSONObject(CHAT), Map.of("messages", new JSONArray(new JSONObject(CHAT).getJSONArray("messages").toString()))));
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Run failed: " + error(node));
        JSONObject result = (JSONObject) node.getAttribute("result").getValue();
        JSONObject job = result.getJSONObject("job");
        check(job.getString("backend").equals("lfm3") && job.getString("task").equals("finetune"), "Route to the LFM3 environment");
        check(job.getString("method").equals("lora") && job.getInt("rank") == 16 && !job.getBoolean("merge"), "LoRA defaults");
        check(!job.has("learning_rate"), "0 leaves the method's learning rate");
        check(result.getJSONArray("rows").length() == 2, "Stage list rows as JSONL");
        check(!result.optBoolean("eval"), "No eval set unless connected");
        check(node.getAttribute("adapter").getValue().equals(output.toString()), "Output the result directory");
        check(node.getAttribute("status").getValue().toString().startsWith("Complete: 1 steps"), "Report the run");

        Path file = Files.writeString(root.resolve("train.json"), "[" + CHAT + "," + CHAT + "," + CHAT + "]");
        node.setAttribute("dataset", file.toString());
        node.setAttribute("eval-dataset", CHAT);
        node.setAttribute("method", "full");
        node.setAttribute("learning-rate", 2e-5);
        node.setAttribute("output-directory", root.resolve("my-model").toString());
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Run failed: " + error(node));
        result = (JSONObject) node.getAttribute("result").getValue();
        check(result.getJSONArray("rows").length() == 3 && result.getBoolean("eval"), "Read a JSON array file and an eval set");
        check(result.getJSONObject("job").getDouble("learning_rate") == 2e-5, "Pass a chosen learning rate");
        check(result.getJSONObject("job").getString("method").equals("full"), "Full training");
    }

    private static String error(Node node) {
        return String.valueOf(node.getAttribute("error").getValue());
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
