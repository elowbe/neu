package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import com.jinteractive.main.AppDirs;
import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.json.JSONObject;

/** Offline contract and real subprocess bridge tests */
public final class LFM3NodesTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        Path root = Files.createTempDirectory("lfm3-test-");
        System.setProperty("app.dir", root.toString());
        AppDirs.init("Neu");
        contracts();
        validation(root);
        if (!System.getProperty("os.name").startsWith("Windows")) jobs(root);
        System.out.println("LFM3 node tests passed");
    }

    private static void contracts() throws Exception {
        for (Node node : List.of(new LFM3TextNode(new Graph()), new LFM3VisionNode(new Graph()),
                new LFM3AudioNode(new Graph()), new LFM3OmniNode(new Graph()))) {
            check(node.async, "Inference must not block the graph");
            node.setAttribute("text", "stale");
            node.execute();
            check(error(node).contains("prompt"), "Missing input must fail before setup");
            check(node.getAttribute("text").getValue() == null, "Clear stale output");
        }
        check(new LFM3TextNode(new Graph()).getAttribute("audio") == null, "Text takes no audio");
        check(new LFM3TextNode(new Graph()).getAttribute("audio-path") == null, "Text makes no speech");
        check(new LFM3VisionNode(new Graph()).getAttribute("image(s)") != null, "Vision takes images");
        check(new LFM3AudioNode(new Graph()).getAttribute("image(s)") == null, "Audio takes no images");
        check(new LFM3OmniNode(new Graph()).getAttribute("thinking") == null, "Omni is a non-reasoning model");
        check(new LFM3D1Node(new Graph()).getAttribute("audio") == null, "d1-2B takes no audio");
        check(new LFM3D1Node(new Graph()).getAttribute("model") == null, "The model is fixed by the node");
        check(new LFM3D1OmniNode(new Graph()).getAttribute("audio") != null, "d1-Omni-2B takes audio");
        var classes = NodeLoader.getAllNodeClasses(false);
        check(classes.containsAll(List.of(LFM3TextNode.class, LFM3VisionNode.class, LFM3AudioNode.class, LFM3OmniNode.class,
                MicrophoneRecordNode.class)), "Nodes must be discoverable");
    }

    private static void validation(Path root) throws Exception {
        Node audio = new LFM3AudioNode(new Graph());
        audio.setAttribute("mode", "transcribe");
        audio.execute();
        check(error(audio).contains("transcribe needs"), "Transcribe needs audio");
        audio.setAttribute("audio", root.resolve("missing.wav").toString());
        audio.execute();
        check(error(audio).contains("does not exist"), "Reject missing audio");
        audio.setAttribute("audio", null);
        audio.setAttribute("mode", "speak");
        audio.execute();
        check(error(audio).contains("speak needs"), "Speak needs a prompt");
        audio.setAttribute("mode", "translate");
        audio.setAttribute("prompt", "hola");
        audio.execute();
        check(error(audio).contains("source language"), "Translate needs a source language");
        Node text = new LFM3TextNode(new Graph());
        text.setAttribute("prompt", "hi");
        text.setAttribute("temperature", Double.NaN);
        text.execute();
        check(error(text).contains("temperature"), "Reject non-finite temperature");
        text.setAttribute("temperature", .1);
        text.setAttribute("adapter", root.toString());
        text.execute();
        check(error(text).contains("adapter must be"), "Reject a directory without an adapter or model");
        check(new LFM3VisionNode(new Graph()).getAttribute("adapter") == null, "Only the text node takes adapters");
        Node omni = new LFM3OmniNode(new Graph());
        omni.setAttribute("prompt", "hi");
        omni.setAttribute("video-audio", true);
        omni.execute();
        check(error(omni).contains("video-audio"), "Soundtrack needs a video");
    }

    /** A fake Python echoes the job so each mode's prompt and content can be checked. */
    private static void jobs(Path root) throws Exception {
        Path python = root.resolve("fake-python");
        Files.writeString(python, """
            #!/usr/bin/env python3
            import json, pathlib, sys
            job = json.loads(pathlib.Path(sys.argv[3]).read_text())
            response = {'text': json.dumps(job), 'reasoning': 'because'}
            if 'audio_output' in job:
                response['audio_path'] = job['audio_output']
            pathlib.Path(sys.argv[4]).write_text(json.dumps(response))
            """);
        check(python.toFile().setExecutable(true), "Executable fake worker");
        Path wav = Files.writeString(root.resolve("clip.wav"), "x");

        Node text = new LFM3TextNode(new Graph());
        text.setAttribute("python-command", python.toString());
        text.setAttribute("prompt", "hi");
        JSONObject job = run(text);
        check(job.getString("model").equals("LFM3-1.7B") && job.getBoolean("thinking"), "Text job");
        check(job.getDouble("temperature") == .1 && job.getInt("top_k") == 50, "Model card sampling defaults");
        check(!job.has("system"), "No system prompt unless asked");
        check(text.getAttribute("reasoning").getValue().equals("because"), "Decode reasoning");
        check(!job.has("adapter"), "No adapter unless asked");
        Path adapter = Files.createDirectories(root.resolve("lora"));
        Files.writeString(adapter.resolve("adapter_config.json"), "{}");
        text.setAttribute("adapter", adapter.toString());
        check(run(text).getString("adapter").equals(adapter.toAbsolutePath().toString()), "Pass the adapter directory");

        Node vision = new LFM3VisionNode(new Graph());
        vision.setAttribute("python-command", python.toString());
        vision.setAttribute("prompt", "what?");
        vision.setAttribute("image(s)", List.of(new BufferedImage(2, 2, 1), new BufferedImage(2, 2, 1)));
        job = run(vision);
        check(job.getJSONArray("content").length() == 3, "Images and prompt");
        check(job.getJSONArray("content").getJSONObject(1).getString("type").equals("image")
                && job.getJSONArray("content").getJSONObject(2).getString("text").equals("what?"), "Images precede the prompt");

        Node audio = new LFM3AudioNode(new Graph());
        audio.setAttribute("python-command", python.toString());
        audio.setAttribute("mode", "transcribe");
        audio.setAttribute("audio", wav.toString());
        audio.setAttribute("prompt", "ignored");
        job = run(audio);
        check(job.getString("system").equals("Perform ASR."), "Automatic language");
        check(job.getJSONArray("content").length() == 1 && !job.has("thinking"), "Transcribe reads only the audio");
        audio.setAttribute("language", "British English");
        check(run(audio).getString("system").equals("Perform ASR in English."), "ASR names the language");
        audio.setAttribute("mode", "translate");
        audio.setAttribute("language", "German");
        check(run(audio).getString("system").equals("Translate the following speech from German to English in text form."), "Speech translation");
        audio.setAttribute("audio", null);
        audio.setAttribute("prompt", "Hallo");
        check(run(audio).getString("system").equals("Translate the following German text into English."), "Text translation");
        audio.setAttribute("mode", "speak");
        audio.setAttribute("voice", "male");
        Path speech = root.resolve("speech/out.wav");
        audio.setAttribute("output-path", speech.toString());
        job = run(audio);
        check(job.getString("system").equals("Perform TTS in German using a male voice."), "Speech prompt");
        check(job.getString("output").equals("speech"), "Speech output");
        check(audio.getAttribute("audio-path").getValue().equals(speech.toString()), "Return speech path");
        audio.setAttribute("system-prompt", "custom");
        check(run(audio).getString("system").equals("custom"), "System prompt overrides the mode");

        Node omni = new LFM3OmniNode(new Graph());
        omni.setAttribute("python-command", python.toString());
        omni.setAttribute("mode", "voice-chat");
        omni.setAttribute("audio", wav.toString());
        omni.setAttribute("video", wav.toString());
        omni.setAttribute("video-audio", true);
        omni.setAttribute("image(s)", new BufferedImage(2, 2, 1));
        job = run(omni);
        check(job.getString("output").equals("interleaved") && job.getBoolean("video_audio"), "Voice chat job");
        check(job.getJSONArray("content").length() == 3 && !job.has("thinking"), "Omni mixes media");
        check(omni.getAttribute("audio-path").getValue().toString().contains("data/lfm3"), "Default speech directory");
    }

    private static JSONObject run(Node node) {
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Run failed: " + error(node));
        return new JSONObject(node.getAttribute("text").getValue().toString());
    }

    private static String error(Node node) {
        return String.valueOf(node.getAttribute("error").getValue());
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
