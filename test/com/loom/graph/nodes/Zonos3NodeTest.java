package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import com.jinteractive.main.AppDirs;
import com.loom.Audio;
import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Offline contract tests With -Dzonos3.url=http://127.0.0.1:PORT they also
 * generate speech on that ZONOS3 server, and with -Dzonos3.local=true on the local backend,
 * which installs the runtime and downloads weights.
 */
public final class Zonos3NodeTest {
    @Test
    void regression() throws Exception {
        Path root = Files.createTempDirectory("zonos3-test-");
        // The local backend keeps Neu's real application data: its environment and weights are large.
        if (System.getProperty("zonos3.local") == null) System.setProperty("app.dir", root.toString());
        AppDirs.init("Neu");
        contracts();
        String url = System.getProperty("zonos3.url");
        if (url != null) live("server", url, root);
        if (System.getProperty("zonos3.local") != null) live("auto", "", root);
        System.out.println("Zonos3 node tests passed");
    }

    private static void contracts() throws Exception {
        Node node = new Zonos3Node(new Graph());
        check(node.async, "Speech must not block the graph");
        check(NodeLoader.getAllNodeClasses(false).contains(Zonos3Node.class), "Node must be discoverable");
        node.setAttribute("audio-path", "stale");
        node.execute();
        check(error(node).contains("text"), "Missing text must fail before setup: " + error(node));
        check(node.getAttribute("audio-path").getValue() == null, "Clear stale output");

        node.setAttribute("text", "Hello.");
        node.setAttribute("language", "klingon");
        node.execute();
        check(error(node).contains("language"), "Unknown language must fail before setup: " + error(node));
        node.setAttribute("language", "en_us");
        node.setAttribute("controls", "not json");
        node.execute();
        check(error(node).contains("controls"), "Bad controls must fail before setup: " + error(node));
        node.setAttribute("controls", null);
        node.setAttribute("control-spans", "[{\"text\": \"absent\", \"controls\": {\"happy\": 2}}]");
        node.execute();
        check(error(node).contains("not in text"), "A span must name words of the text: " + error(node));
        node.setAttribute("control-spans", null);
        node.setAttribute("voice", "/no/such/voice.wav");
        node.execute();
        check(error(node).contains("does not exist"), "Missing voice file must fail before setup: " + error(node));
        node.setAttribute("voice", com.loom.zonos3.Zonos3Support.VOICES.get(3));
        check(node.getAttribute("voice").getOptions().size() == 27, "Every built-in voice is offered");
        node.setAttribute("backend", "server");
        node.setAttribute("server-url", "http://127.0.0.1:9");
        node.execute();
        check(error(node).contains("No ZONOS3 server"), "An absent server must be reported: " + error(node));
    }

    private static void live(String backend, String url, Path root) throws Exception {
        Node node = new Zonos3Node(new Graph());
        node.setAttribute("backend", backend);
        node.setAttribute("server-url", url);
        node.setAttribute("keep-loaded", true);
        node.setAttribute("text", "Neu can speak now. This sentence was generated on this computer.");
        node.setAttribute("seed", 7);
        node.execute();
        check(error(node).isEmpty(), "Generation failed: " + error(node));
        Audio plain = (Audio) node.getAttribute("audio").getValue();
        check(plain.getDuration() > 1 && plain.getSampleRate() == 44100, "Expected 44.1 kHz speech: " + plain);
        check(Files.size(Path.of(node.getAttribute("audio-path").getValue().toString())) > 44100, "WAV written");
        check(((Number) node.getAttribute("seed-used").getValue()).longValue() == 7, "The seed is reported");
        check(((JSONArray) node.getAttribute("voices").getValue()).length() > 5, "Voices are listed");
        check(node.getAttribute("control-names").getValue().toString().contains("happy"), "Controls are listed");
        System.out.println("plain: " + plain);

        // Named controls, a span, a blend of two voices and an encoded output file.
        Path mp3 = root.resolve("styled.mp3");
        node.setAttribute("voice", "Rupert - English, British, male");
        node.setAttribute("blend-voice", "Imogen");
        node.setAttribute("blend", 0.3);
        node.setAttribute("controls", new JSONObject().put("happy", 3).put("pace", -1).put("mood.arousal", 1));
        node.setAttribute("control-spans", "[{\"text\": \"on this computer\", \"controls\": {\"projection\": -2}}]");
        node.setAttribute("laci", true);
        node.setAttribute("output-path", mp3.toString());
        node.execute();
        check(error(node).isEmpty(), "Styled generation failed: " + error(node));
        Audio styled = (Audio) node.getAttribute("audio").getValue();
        check(styled.getExtension().equals("mp3") && styled.getDuration() > 1, "Expected MP3 speech: " + styled);
        System.out.println("styled: " + styled);

        // Clone the voice of the first take, and reject a control that does not exist.
        node.setAttribute("blend-voice", "none");
        node.setAttribute("controls", null);
        node.setAttribute("control-spans", null);
        node.setAttribute("laci", false);
        node.setAttribute("output-path", "");
        node.setAttribute("voice", plain);
        node.setAttribute("text", "This voice was cloned from the first recording.");
        node.execute();
        check(error(node).isEmpty(), "Cloning failed: " + error(node));
        System.out.println("cloned: " + node.getAttribute("audio").getValue());
        node.setAttribute("controls", "{\"sparkle\": 2}");
        node.execute();
        check(error(node).contains("Unknown control"), "Unknown control must be named: " + error(node));
        node.setAttribute("controls", null);
        node.setAttribute("keep-loaded", false);
        node.execute();
        check(error(node).isEmpty(), "Final run failed: " + error(node));
    }

    private static String error(Node node) {
        return Objects.toString(node.getAttribute("error").getValue(), "");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
