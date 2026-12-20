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
import org.json.JSONObject;

/** Offline contract and real subprocess bridge tests */
public final class SystemOneNodesTest {
    private static final JSONObject QUESTIONS = new JSONObject("""
        {"urgent":{"type":"noul","instructions":"Is this urgent?"}}
        """);
    @Tag("external")
    @Test
    void regression() throws Exception {
        Path root = Files.createTempDirectory("system-one-test-");
        System.setProperty("app.dir", root.toString());
        AppDirs.init("Neu");
        for (Node node : List.of(new LayaNode(new Graph()), new CLMNode(new Graph()), new D1Node(new Graph()),
                new LFM3D1Node(new Graph()), new LFM3D1OmniNode(new Graph()))) {
            node.setAttribute("answers", new JSONObject().put("stale", true));
            node.execute();
            check(error(node).contains("state"), "Missing state must fail before setup");
            check(node.getAttribute("answers").getValue() == null, "Clear stale output");
            node.setAttribute("state", "Please help");
            node.execute();
            check(error(node).contains("questions"), "Missing questions must fail before setup");
            node.setAttribute("questions", "{\"q\":{\"type\":\"generate\"}}");
            node.execute();
            check(error(node).contains("type"), "Reject unknown types");
            node.setAttribute("questions", QUESTIONS);
            node.setAttribute("timeout-seconds", Double.NaN);
            node.execute();
            check(error(node).contains("timeout-seconds"), "Reject non-finite timeout");
        }
        var classes = NodeLoader.getAllNodeClasses(false);
        check(classes.contains(LayaNode.class) && classes.contains(CLMNode.class) && classes.contains(D1Node.class)
                && classes.contains(LFM3D1Node.class) && classes.contains(LFM3D1OmniNode.class), "Nodes must be discoverable");
        if (!System.getProperty("os.name").startsWith("Windows")) bridge(root);
        System.out.println("System One node tests passed");
    }
    private static void bridge(Path root) throws Exception {
        Path python = root.resolve("fake-python");
        Files.writeString(python, """
            #!/usr/bin/env python3
            import json, pathlib, sys, time
            job = json.loads(pathlib.Path(sys.argv[3]).read_text())
            if job['state'] == 'slow':
                time.sleep(30)
            if job['state'] == 'fail':
                print('simulated download failure', file=sys.stderr)
                sys.exit(2)
            assert job['questions']['urgent']['type'] == 'noul'
            pathlib.Path(sys.argv[4]).write_text(json.dumps({'answers': {'urgent': {'noul': 0.9}}}))
            """);
        check(python.toFile().setExecutable(true), "Executable fake worker");
        Node node = new CLMNode(new Graph());
        node.setAttribute("python-command", python.toString());
        node.setAttribute("questions", QUESTIONS.toString());
        node.setAttribute("state", "hello");
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Bridge success: " + error(node));
        check(((JSONObject) node.getAttribute("answers").getValue()).getJSONObject("urgent").getDouble("noul") == .9, "Decode answers");
        node.setAttribute("state", "fail");
        node.execute();
        check(error(node).contains("simulated download failure"), "Expose subprocess errors");
        check(node.getAttribute("answers").getValue() == null, "Failed rerun clears answers");
        node.setAttribute("state", "slow");
        node.setAttribute("timeout-seconds", 1);
        node.execute();
        check(error(node).contains("Timed out"), "Bound subprocess runtime");
        node.setAttribute("timeout-seconds", 60);
        Thread execution = new Thread(node::execute);
        execution.start();
        Thread.sleep(400);
        node.onGraphReset();
        execution.join(5000);
        check(!execution.isAlive(), "Reset must cancel worker");
        check(node.getAttribute("answers").getValue() == null, "Cancelled run has no answers");
        keepLoaded(root);
        images(root);
    }
    private static void images(Path root) throws Exception {
        Path python = root.resolve("fake-image-python");
        Files.writeString(python, """
            #!/usr/bin/env python3
            import json, pathlib, sys
            job = json.loads(pathlib.Path(sys.argv[3]).read_text())
            assert job['backend'] == 'd1' and job['model'] == 'd1-3B' and job['state'] is None
            sizes = [pathlib.Path(p).stat().st_size for p in job['images']]
            pathlib.Path(sys.argv[4]).write_text(json.dumps({'answers': {'images': len(sizes), 'bytes': min(sizes)}}))
            """);
        check(python.toFile().setExecutable(true), "Executable fake image worker");
        Node node = new D1Node(new Graph());
        node.setAttribute("python-command", python.toString());
        node.setAttribute("questions", QUESTIONS.toString());
        var image = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        node.setAttribute("image(s)", new java.util.ArrayList<>(List.of(image, image)));
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Image-only state: " + error(node));
        JSONObject answers = (JSONObject) node.getAttribute("answers").getValue();
        check(answers.getInt("images") == 2 && answers.getInt("bytes") > 0, "Images reach the worker as files");
        node.setAttribute("image(s)", "not an image");
        node.execute();
        check(error(node).contains("image(s)"), "Reject non-image inputs");
    }
    private static void keepLoaded(Path root) throws Exception {
        Path python = root.resolve("fake-serve-python");
        Files.writeString(python, """
            #!/usr/bin/env python3
            import json, os, pathlib, sys
            assert sys.argv[2] == '--serve' and sys.argv[4] == 'laya'
            for line in sys.stdin:
                req = json.loads(line)
                job = json.loads(pathlib.Path(req['request']).read_text())
                if job['state'] == 'fail':
                    print('NEU_FAILED ' + json.dumps('ValueError: bad state'), flush=True)
                    continue
                pathlib.Path(req['output']).write_text(json.dumps({'answers': {'pid': os.getpid()}}))
                print('NEU_DONE', flush=True)
            """);
        check(python.toFile().setExecutable(true), "Executable fake server");
        Node node = new LayaNode(new Graph());
        node.setAttribute("python-command", python.toString());
        node.setAttribute("questions", QUESTIONS.toString());
        node.setAttribute("state", "hello");
        node.setAttribute("keep-loaded", true);
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Kept-loaded success: " + error(node));
        long pid = pid(node);
        node.onGraphReset();
        node.setAttribute("keep-loaded", true);
        node.execute();
        check(pid(node) == pid, "Idle reset keeps the worker; second run reuses it");
        node.setAttribute("state", "fail");
        node.execute();
        check(error(node).contains("bad state"), "Expose worker job errors");
        check(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "Job failure keeps model loaded");
        node.setAttribute("keep-loaded", false);
        check(waitDead(pid), "Unchecking keep-loaded unloads the model");
        node.setAttribute("state", "hello");
        node.setAttribute("keep-loaded", true);
        node.execute();
        long second = pid(node);
        check(second != pid, "Rechecking reloads");
        node.getGraph().removeNode(node.getID());
        check(waitDead(second), "Deleting the node unloads the model");
    }
    private static long pid(Node node) {
        return ((JSONObject) node.getAttribute("answers").getValue()).getLong("pid");
    }
    private static boolean waitDead(long pid) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            if (!ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) return true;
            Thread.sleep(100);
        }
        return false;
    }
    private static String error(Node node) { return String.valueOf(node.getAttribute("error").getValue()); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
