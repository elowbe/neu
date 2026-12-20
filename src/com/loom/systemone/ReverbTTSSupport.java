package com.loom.systemone;

import com.loom.NeuDistribution;
import com.loom.Audio;
import com.loom.graph.Attribute;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Inputs and outputs of the Reverb-TTS node: Software Mansion's voice-cloning text-to-speech
 * (software-mansion/Reverb-TTS), run by reverb.py through {@link SystemOneSupport}'s Python worker.
 */
public final class ReverbTTSSupport {
    /** The release's preset voices, files voices/&lt;name&gt;.json in the repository. */
    public static final List<String> VOICES = List.of("en_female_narrator", "en_female_whisper", "en_male_angry",
            "en_male_narrator_1", "en_male_narrator_2", "de_female_standard", "de_male_standard",
            "es_male_standard_1", "es_male_standard_2", "fr_female_standard", "fr_male_standard",
            "it_male_expressive", "it_male_standard", "pl_male_standard", "pt_female_standard", "pt_male_standard");
    public static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pl", "pt");
    private static final List<String> VARIANTS = List.of("int8", "int4", "fp16", "fp32");
    private static final String SAME = "same as language";

    private final Node node;
    private final SystemOneSupport bridge;

    public ReverbTTSSupport(Node node) {
        this.node = node;
        bridge = new SystemOneSupport(node, "reverb");
    }

    public void addAttributes() {
        node.addAttribute(new Attribute(node, String.class, "text", IOState.INPUT, true));
        options("language", "en", LANGUAGES);
        // A preset from the dropdown, or a voice to clone: an Audio value or a path to a 3-10 s clip of one
        // speaker, or a voice saved by save-voice-path (.npz).
        node.addAttribute(new Attribute(node, Object.class, "voice", IOState.INPUT, false, VOICES.get(3))
                .setOptions(VOICES));
        // The exact transcript of a clip connected to voice; cloning needs it.
        input(String.class, "voice-text", "");
        List<String> voiceLanguages = new ArrayList<>(List.of(SAME));
        voiceLanguages.addAll(LANGUAGES);
        options("voice-language", SAME, voiceLanguages);
        // Writes the voice as .npz, so later runs can clone it without the clip or its transcript.
        input(String.class, "save-voice-path", "");
        input(Number.class, "seed", -1);
        // A factor on the estimated length: above 1 speaks faster.
        input(Number.class, "speed", 1.0);
        // Seconds of speech in place of the estimate; 0 estimates it from the text and the voice.
        input(Number.class, "duration", 0);
        // speech: the voice's pace while speaking; recording: the clip's whole length, pauses included.
        options("pace", "speech", List.of("speech", "recording"));
        input(Number.class, "steps", 8);
        // Reads numbers, dates, money and symbols out as words first.
        input(Boolean.class, "normalize-text", true);
        input(Boolean.class, "trim-silence", true);
        input(Boolean.class, "play", false);
        input(String.class, "output-path", "");
        // Download size only: every variant runs at the device's own precision.
        options("variant", "int8", VARIANTS);
        options("device", "auto", List.of("auto", "cpu", "cuda", "mps"));
        input(String.class, "python-command", System.getProperty("os.name", "").startsWith("Windows") ? "python" : "python3");
        input(Number.class, "timeout-seconds", 7200);
        // Keeps the model in a persistent worker between runs; unchecking it, deleting the node,
        // Settings, or closing Neu unloads it.
        input(Boolean.class, "keep-loaded", false);
        node.addAttribute(new Attribute(node, Audio.class, "audio", IOState.OUTPUT, false));
        node.addAttribute(new Attribute(node, String.class, "audio-path", IOState.OUTPUT, false));
        node.addAttribute(new Attribute(node, Number.class, "seed-used", IOState.OUTPUT, false));
        node.addAttribute(new Attribute(node, JSONArray.class, "voices", IOState.OUTPUT, false));
        node.addAttribute(new Attribute(node, String.class, "status", IOState.OUTPUT, false));
    }

    private void input(Class<?> type, String name, Object value) {
        node.addAttribute(new Attribute(node, type, name, IOState.INPUT, false, value));
    }
    private void options(String name, String value, List<String> values) {
        node.addAttribute(new Attribute(node, String.class, name, IOState.INPUT, false, value).setOptions(values));
    }
    private Object value(String name) { return node.getAttribute(name).getValue(); }
    private String string(String name) { return Objects.toString(value(name), "").trim(); }

    private double number(String name, double min, double max) {
        double n;
        try { n = Double.parseDouble(string(name)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(name + " must be a number"); }
        if (!Double.isFinite(n) || n < min || n > max)
            throw new IllegalArgumentException(name + " must be between " + fmt(min) + " and " + fmt(max));
        return n;
    }

    private int integer(String name, int min, int max) {
        double n = number(name, min, max);
        if (n != Math.rint(n)) throw new IllegalArgumentException(name + " must be a whole number");
        return (int) n;
    }

    private static String fmt(double n) { return n == Math.rint(n) ? Long.toString((long) n) : Double.toString(n); }

    private String choice(String name, List<String> allowed) {
        String value = string(name);
        if (!allowed.contains(value))
            throw new IllegalArgumentException(name + " must be one of " + String.join(", ", allowed) + ", not " + value);
        return value;
    }

    public synchronized void execute() {
        bridge.begin();
        node.setAttribute("error", null);
        for (String name : List.of("audio", "audio-path", "seed-used")) node.setAttribute(name, null);
        node.setAttribute("voices", new JSONArray(VOICES));
        Path staging = null;
        try {
            // Validate everything before creating the environment or downloading weights.
            String text = string("text");
            if (text.isEmpty()) throw new IllegalArgumentException("Connect text to speak");
            JSONObject job = new JSONObject().put("backend", "reverb").put("text", text)
                    .put("language", choice("language", LANGUAGES))
                    .put("seed", integer("seed", -1, Integer.MAX_VALUE))
                    .put("speed", number("speed", 0.25, 4))
                    .put("duration", number("duration", 0, 600))
                    .put("pace", choice("pace", List.of("speech", "recording")))
                    .put("steps", integer("steps", 1, 64))
                    .put("normalize", Boolean.parseBoolean(string("normalize-text")))
                    .put("trim", Boolean.parseBoolean(string("trim-silence")))
                    .put("variant", choice("variant", VARIANTS))
                    .put("device", choice("device", List.of("auto", "cpu", "cuda", "mps")));
            voice(job);
            if (!string("save-voice-path").isEmpty()) {
                Path save = Path.of(string("save-voice-path").replace("\"", "")).toAbsolutePath();
                if (!save.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".npz"))
                    save = save.resolveSibling(save.getFileName() + ".npz"); // numpy would add it anyway
                Files.createDirectories(save.getParent());
                job.put("save_voice", save.toString());
            }
            Path output = outputPath();
            int timeout = integer("timeout-seconds", 1, 86400);
            if (string("python-command").isEmpty()) throw new IllegalArgumentException("python-command is required");

            staging = Files.createTempDirectory("neu-reverb-");
            job.put("audio_output", staging.resolve("speech.wav").toString());
            JSONObject response = bridge.submit(job, staging, timeout);
            // Saved in the format output-path names; WAV by default.
            Audio.loadFromFile(response.getString("audio_path")).saveToFile(output.toString());
            Audio audio = Audio.loadFromFile(output.toString());
            node.setAttribute("audio", audio);
            node.setAttribute("audio-path", output.toString());
            node.setAttribute("seed-used", response.getLong("seed"));
            if (Boolean.parseBoolean(string("play"))) audio.play();
            node.setAttribute("status", String.format(Locale.ROOT, "Complete: %.1f s of speech%s", response.getDouble("seconds"),
                    Boolean.parseBoolean(string("keep-loaded")) ? "; model kept loaded" : ""));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            node.setAttribute("error", "Reverb-TTS cancelled");
            node.setAttribute("status", "Cancelled");
        } catch (Exception e) {
            node.setAttribute("error", "Reverb-TTS: " + e.getMessage());
            node.setAttribute("status", "Failed");
        } finally {
            if (staging != null) delete(staging);
        }
    }

    /** A preset by name, or a clip (with its transcript) or saved voice file to clone. */
    private void voice(JSONObject job) {
        Object raw = value("voice");
        if (raw == null || raw.toString().isBlank()) throw new IllegalArgumentException("Pick a voice or connect a clip to clone");
        if (!(raw instanceof Audio) && VOICES.contains(raw.toString().trim())) {
            job.put("voice", raw.toString().trim());
            return;
        }
        if (raw instanceof Audio audio && audio.isMidi()) throw new IllegalArgumentException("voice must be a recording of speech, not MIDI");
        Path file = SystemOneSupport.localFile("voice", raw);
        job.put("voice_file", file.toString());
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".npz") || name.endsWith(".json")) return; // already encoded, transcript included
        if (string("voice-text").isEmpty())
            throw new IllegalArgumentException("Cloning a voice needs voice-text: the exact transcript of the clip");
        String language = string("voice-language");
        job.put("voice_text", string("voice-text"))
                .put("voice_language", language.equals(SAME) || language.isEmpty() ? job.getString("language")
                        : choice("voice-language", LANGUAGES));
    }

    private Path outputPath() throws IOException {
        if (!string("output-path").isEmpty()) {
            Path path = Path.of(string("output-path").replace("\"", "")).toAbsolutePath();
            if (!Audio.isAudioFile(path.toString()) || path.toString().toLowerCase(Locale.ROOT).endsWith(".mid"))
                throw new IllegalArgumentException("output-path must end in an audio extension such as .wav, .mp3 or .ogg");
            Files.createDirectories(path.getParent());
            return path;
        }

        return NeuDistribution.dataDirectory("data/reverb").toAbsolutePath().resolve("speech-" + UUID.randomUUID() + ".wav");
    }

    private static void delete(Path dir) {
        try (var paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
        } catch (IOException ignored) {}
    }

    public void cancel() { bridge.cancel(); }
}
