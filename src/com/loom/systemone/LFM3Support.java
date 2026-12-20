package com.loom.systemone;

import com.loom.NeuDistribution;
import com.loom.graph.Attribute;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONObject;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Inputs, prompts, and outputs of the LFM3 generation nodes; jobs run through {@link SystemOneSupport}. */
public final class LFM3Support {
    public static final String TEXT = "LFM3-1.7B", VISION = "LFM3-VL-2B", AUDIO = "LFM3-Audio-2B", OMNI = "LFM3-Omni-2B";
    private static final List<String> MODES = List.of("chat", "transcribe", "speak", "voice-chat", "translate");
    private static final List<String> LANGUAGES = List.of("American English", "British English", "Arabic", "Chinese",
            "Danish", "Dutch", "Finnish", "French", "German", "Greek", "Hebrew", "Italian", "Japanese", "Korean",
            "Polish", "Portuguese", "Spanish", "Swedish", "Turkish");
    private static final String AUTO = "auto";

    private final Node node;
    private final String model;
    private final boolean speech;
    private final SystemOneSupport bridge;

    public LFM3Support(Node node, String model) {
        this.node = node;
        this.model = model;
        speech = model.equals(AUDIO) || model.equals(OMNI);
        bridge = new SystemOneSupport(node, "lfm3");
    }

    public void addAttributes() {
        input(String.class, "prompt", "");
        input(String.class, "system-prompt", "");
        // A LoRA adapter or fully fine-tuned model directory written by lfm3_finetune.py.
        if (model.equals(TEXT)) input(String.class, "adapter", "");
        if (model.equals(VISION) || model.equals(OMNI)) {
            input(BufferedImage.class, "image(s)", null);
            input(String.class, "video", "");
        }
        if (model.equals(OMNI)) input(Boolean.class, "video-audio", false);
        if (speech) {
            input(Object.class, "audio", null);
            options("mode", "chat", MODES);
            List<String> languages = new ArrayList<>(List.of(AUTO));
            languages.addAll(LANGUAGES);
            options("language", AUTO, languages);
            options("target-language", "American English", LANGUAGES);
            options("voice", "female", List.of("female", "male"));
            input(String.class, "output-path", "");
        } else {
            input(Number.class, "temperature", 0.1);
            input(Number.class, "top-k", 50);
            input(Number.class, "repetition-penalty", 1.1);
        }
        if (!model.equals(OMNI)) input(Boolean.class, "thinking", !speech);
        input(Number.class, "max-tokens", 2048);
        options("device", "auto", List.of("auto", "cpu", "cuda", "mps"));
        input(String.class, "python-command", System.getProperty("os.name", "").startsWith("Windows") ? "python" : "python3");
        input(Number.class, "timeout-seconds", 7200);
        // Keeps the model in a persistent worker between runs; unchecking it,
        // deleting the node, or closing Neu unloads the model.
        input(Boolean.class, "keep-loaded", false);
        output("text");
        output("reasoning");
        if (speech) output("audio-path");
        output("status");
    }

    private void input(Class<?> type, String name, Object value) {
        node.addAttribute(new Attribute(node, type, name, IOState.INPUT, false, value));
    }
    private void options(String name, String value, List<String> values) {
        node.addAttribute(new Attribute(node, String.class, name, IOState.INPUT, false, value).setOptions(values));
    }
    private void output(String name) {
        node.addAttribute(new Attribute(node, String.class, name, IOState.OUTPUT, false));
    }
    private Object value(String name) { return node.hasAttribute(name) ? node.getAttribute(name).getValue() : null; }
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
        for (String name : List.of("text", "reasoning", "audio-path")) node.setAttribute(name, null);
        Path staging = null;
        try {
            // Validate everything before creating environments or downloading weights.
            List<BufferedImage> images = SystemOneSupport.imageList(value("image(s)"));
            staging = Files.createTempDirectory("neu-lfm3-");
            List<Path> stagedImages = new ArrayList<>();
            for (int i = 0; i < images.size(); i++) stagedImages.add(SystemOneSupport.stageImage(images.get(i), staging, i));
            JSONObject job = job(stagedImages);
            int timeout = integer("timeout-seconds", 1, 86400);
            if (string("python-command").isEmpty()) throw new IllegalArgumentException("python-command is required");
            JSONObject response = bridge.submit(job, staging, timeout);
            node.setAttribute("text", response.getString("text"));
            node.setAttribute("reasoning", response.optString("reasoning"));
            if (response.has("audio_path")) node.setAttribute("audio-path", response.getString("audio_path"));
            node.setAttribute("status", Boolean.parseBoolean(string("keep-loaded")) ? "Complete; model kept loaded" : "Complete");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            node.setAttribute("error", model + " processing cancelled");
            node.setAttribute("status", "Cancelled");
        } catch (Exception e) {
            node.setAttribute("error", model + ": " + e.getMessage());
            node.setAttribute("status", "Failed");
        } finally {
            if (staging != null) delete(staging);
        }
    }

    /** Builds the job for the selected mode. */
    private JSONObject job(List<Path> images) throws IOException {
        String mode = speech ? string("mode") : "chat";
        if (!MODES.contains(mode)) throw new IllegalArgumentException("Unknown mode: " + mode);
        String prompt = string("prompt");
        Path audio = SystemOneSupport.localFile("audio", value("audio"));
        Path video = SystemOneSupport.localFile("video", value("video"));
        boolean videoAudio = Boolean.parseBoolean(string("video-audio"));
        if (videoAudio && video == null) throw new IllegalArgumentException("video-audio needs a video file");

        String system = switch (mode) {
            case "transcribe" -> {
                if (audio == null) throw new IllegalArgumentException("transcribe needs an audio file");
                yield string("language").equals(AUTO) ? "Perform ASR." : "Perform ASR in " + englishName("language") + ".";
            }
            case "speak" -> {
                if (prompt.isEmpty()) throw new IllegalArgumentException("speak needs a prompt to read aloud");
                String language = string("language").equals(AUTO) ? "American English" : string("language");
                yield "Perform TTS in " + language + " using a " + string("voice") + " voice.";
            }
            case "voice-chat" -> "Respond with interleaved text and audio.";
            case "translate" -> {
                if (audio == null && prompt.isEmpty()) throw new IllegalArgumentException("translate needs a prompt or audio file");
                if (string("language").equals(AUTO)) throw new IllegalArgumentException("translate needs a source language");
                yield audio != null
                        ? "Translate the following speech from " + englishName("language") + " to " + englishName("target-language") + " in text form."
                        : "Translate the following " + englishName("language") + " text into " + englishName("target-language") + ".";
            }
            default -> videoAudio ? "Answer questions about the video using what you see and hear." : null;
        };
        boolean conversational = mode.equals("chat") || mode.equals("voice-chat");
        if (conversational && prompt.isEmpty() && audio == null && video == null && images.isEmpty())
            throw new IllegalArgumentException("Connect a prompt" + (model.equals(TEXT) ? "" : " or media"));

        JSONObject job = new JSONObject().put("backend", "lfm3").put("model", model).put("device", device())
                .put("max_tokens", integer("max-tokens", 1, 256000));
        if (!string("adapter").isEmpty()) job.put("adapter", adapter());
        if (!string("system-prompt").isEmpty()) system = string("system-prompt");
        if (system != null) job.put("system", system);
        job.put("content", new org.json.JSONArray());
        // Speech tasks take only their own input; other connected media is for conversation.
        if (conversational) {
            for (Path image : images) part(job, "image", image.toString());
            if (video != null) part(job, "video", video.toString());
        }
        if (audio != null && !mode.equals("speak")) part(job, "audio", audio.toString());
        boolean fromAudio = mode.equals("transcribe") || (mode.equals("translate") && audio != null);
        if (!prompt.isEmpty() && !fromAudio) job.append("content", new JSONObject().put("type", "text").put("text", prompt));

        String output = mode.equals("speak") ? "speech" : mode.equals("voice-chat") ? "interleaved" : "text";
        job.put("output", output);
        if (videoAudio) job.put("video_audio", true);
        if (!speech) {
            job.put("temperature", number("temperature", 0, 2)).put("top_k", integer("top-k", 1, 100000))
                    .put("repetition_penalty", number("repetition-penalty", 0.5, 2));
        }
        // LFM3-Audio reasons only in free-form text chat; Omni is a non-reasoning model.
        if (!model.equals(OMNI) && mode.equals("chat")) job.put("thinking", Boolean.parseBoolean(string("thinking")));
        if (!output.equals("text")) job.put("audio_output", speechPath().toString());
        return job;
    }

    private static void part(JSONObject job, String type, String path) {
        job.append("content", new JSONObject().put("type", type).put(type, path));
    }

    /** ASR and translation prompts name the language, not the TTS locale. */
    private String englishName(String attribute) {
        return string(attribute).endsWith(" English") ? "English" : string(attribute);
    }

    private String adapter() {
        Path dir = Path.of(string("adapter")).toAbsolutePath();
        if (!Files.isRegularFile(dir.resolve("adapter_config.json")) && !Files.isRegularFile(dir.resolve("config.json")))
            throw new IllegalArgumentException("adapter must be a LoRA adapter or fine-tuned model directory: " + dir);
        return dir.toString();
    }

    private String device() {
        String device = string("device");
        if (!List.of("auto", "cpu", "cuda", "mps").contains(device)) throw new IllegalArgumentException("Unsupported device: " + device);
        return device;
    }

    private Path speechPath() throws IOException {
        if (!string("output-path").isEmpty()) {
            Path path = Path.of(string("output-path")).toAbsolutePath();
            Files.createDirectories(path.getParent());
            return path;
        }

        return NeuDistribution.dataDirectory("data/lfm3").toAbsolutePath().resolve("speech-" + UUID.randomUUID() + ".wav");
    }

    private static void delete(Path dir) {
        try (var paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
        } catch (IOException ignored) {}
    }

    public void cancel() { bridge.cancel(); }
}
