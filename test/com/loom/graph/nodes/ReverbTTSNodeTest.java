package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import com.jinteractive.main.AppDirs;
import com.loom.Audio;
import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.systemone.ReverbTTSSupport;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Offline contract and subprocess bridge tests With -Dreverb.local=true they
 * also speak with the real model, which installs its environment and downloads weights.
 */
public final class ReverbTTSNodeTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        Path root = Files.createTempDirectory("reverb-test-");
        // The live run keeps Neu's real application data: its environment and weights are large.
        boolean live = System.getProperty("reverb.local") != null;
        if (!live) System.setProperty("app.dir", root.toString());
        AppDirs.init("Neu");
        contracts(root);
        if (!System.getProperty("os.name").startsWith("Windows")) jobs(root);
        if (live) live(root);
        System.out.println("Reverb-TTS node tests passed");
    }

    private static void contracts(Path root) throws Exception {
        Node node = new ReverbTTSNode(new Graph());
        check(node.async, "Speech must not block the graph");
        check(NodeLoader.getAllNodeClasses(false).contains(ReverbTTSNode.class), "Node must be discoverable");
        check(node.getAttribute("voice").getOptions().size() == 16, "Every preset voice is offered");
        node.setAttribute("python-command", "/no/such/python");
        node.setAttribute("audio-path", "stale");
        node.execute();
        check(error(node).contains("text"), "Missing text must fail before setup: " + error(node));
        check(node.getAttribute("audio-path").getValue() == null, "Clear stale output");

        node.setAttribute("text", "Hello.");
        expect(node, "language", "klingon", "language");
        expect(node, "speed", 0, "speed");
        expect(node, "steps", 2.5, "whole number");
        expect(node, "variant", "int8a8", "variant");
        expect(node, "output-path", root.resolve("speech.txt").toString(), "audio extension");
        expect(node, "voice", "/no/such/voice.wav", "does not exist");
        Path clip = Files.writeString(root.resolve("clip.wav"), "x");
        expect(node, "voice", clip.toString(), "voice-text");
        node.setAttribute("voice", ReverbTTSSupport.VOICES.get(0));
        node.execute();
        check(error(node).contains("Python worker failed") || error(node).contains("No such file")
                || error(node).contains("Cannot run program"), "Valid input reaches setup: " + error(node));
    }

    /** Sets one bad input, checks the run fails on it before setup, and restores the default. */
    private static void expect(Node node, String name, Object bad, String message) {
        Object previous = node.getAttribute(name).getValue();
        node.setAttribute(name, bad);
        node.execute();
        check(error(node).contains(message), name + " must fail before setup: " + error(node));
        node.setAttribute(name, previous);
    }

    /** A fake Python writes a short WAV and echoes the job, so transport and outputs can be checked. */
    private static void jobs(Path root) throws Exception {
        Path python = root.resolve("fake-python");
        Files.writeString(python, """
            #!/usr/bin/env python3
            import json, pathlib, sys, wave
            job = json.loads(pathlib.Path(sys.argv[3]).read_text())
            with wave.open(job['audio_output'], 'wb') as w:
                w.setnchannels(1); w.setsampwidth(2); w.setframerate(24000); w.writeframes(b'\\0\\0' * 2400)
            pathlib.Path(sys.argv[3]).with_name('job.json').write_text(json.dumps(job))
            pathlib.Path(sys.argv[4]).write_text(json.dumps({'audio_path': job['audio_output'], 'seed': 7,
                'sample_rate': 24000, 'seconds': 0.1}))
            print(json.dumps(job), file=sys.stderr)
            """);
        check(python.toFile().setExecutable(true), "Executable fake worker");

        Node node = new ReverbTTSNode(new Graph());
        node.setAttribute("python-command", python.toString());
        node.setAttribute("text", "It costs $5.");
        node.setAttribute("language", "pl");
        node.setAttribute("speed", 1.25);
        Path out = root.resolve("out/speech.wav");
        node.setAttribute("output-path", out.toString());
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Run failed: " + error(node));
        check(node.getAttribute("audio").getValue() instanceof Audio, "Audio output");
        check(out.toString().equals(node.getAttribute("audio-path").getValue()) && Files.size(out) > 4000, "Speech written to output-path");
        check(Long.valueOf(7).equals(((Number) node.getAttribute("seed-used").getValue()).longValue()), "Seed reported");

        // Cloning sends the clip, its transcript and its language.
        Path clip = root.resolve("clip.wav");
        Files.copy(out, clip, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        node.setAttribute("voice", clip.toString());
        node.setAttribute("voice-text", "The transcript.");
        node.setAttribute("voice-language", "en");
        node.setAttribute("save-voice-path", root.resolve("voices/anna").toString());
        node.setAttribute("output-path", "");
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Clone run failed: " + error(node));
        check(node.getAttribute("audio-path").getValue().toString().contains("reverb"), "Default output in data/reverb");
        String status = node.getAttribute("status").getValue().toString();
        check(status.startsWith("Complete"), "Status: " + status);
    }

    private static void live(Path root) throws Exception {
        Node node = new ReverbTTSNode(new Graph());
        node.setAttribute("text", "Hello! On November 19th, 2026, Neu learned to speak with Reverb.");
        node.setAttribute("seed", 42);
        node.setAttribute("keep-loaded", true);
        Path out = root.resolve("live/preset.wav");
        node.setAttribute("output-path", out.toString());
        long start = System.nanoTime();
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Live run failed: " + error(node));
        System.out.printf("Preset: %s in %.1f s -> %s%n", node.getAttribute("status").getValue(),
                (System.nanoTime() - start) / 1e9, out);

        // Clone the preset's own output, save the voice, then reuse the saved voice in French.
        node.setAttribute("voice", out.toString());
        node.setAttribute("voice-text", "Hello! On November nineteenth, twenty twenty-six, Neu learned to speak with Reverb.");
        node.setAttribute("voice-language", "en");
        Path saved = root.resolve("live/cloned.npz");
        node.setAttribute("save-voice-path", saved.toString());
        node.setAttribute("output-path", root.resolve("live/cloned.mp3").toString());
        start = System.nanoTime();
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Live clone failed: " + error(node));
        check(Files.isRegularFile(saved), "Voice saved");
        System.out.printf("Clone: %s in %.1f s -> %s%n", node.getAttribute("status").getValue(),
                (System.nanoTime() - start) / 1e9, node.getAttribute("audio-path").getValue());

        node.setAttribute("voice", saved.toString());
        node.setAttribute("save-voice-path", "");
        node.setAttribute("language", "fr");
        node.setAttribute("text", "Bonjour, je parle maintenant français.");
        node.setAttribute("output-path", root.resolve("live/french.wav").toString());
        node.execute();
        check(node.getAttribute("error").getValue() == null, "Live saved voice failed: " + error(node));
        System.out.println("Saved voice: " + node.getAttribute("status").getValue() + " -> " + node.getAttribute("audio-path").getValue());
        node.setAttribute("keep-loaded", false);
    }

    private static String error(Node node) {
        return String.valueOf(node.getAttribute("error").getValue());
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
