package com.loom.graph.nodes;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;

import com.loom.NeuDistribution;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/** Records 16-bit PCM from a microphone to a WAV file; defaults suit the speech models. */
public final class MicrophoneRecordNode extends Node {
    {
        nodeDescription = "Records from the default or a selected microphone for a set number of seconds to a 16-bit WAV file, then returns it as an Audio object with its path, recorded duration, and status. Resetting the graph cancels a recording in progress.";
    }

    private static final String DEFAULT_MICROPHONE = "default";
    private static final int MAX_DURATION_SECONDS = 3600;

    private volatile boolean cancelled;

    public MicrophoneRecordNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Number.class, "duration-seconds", IOState.INPUT, false, 5));
        addAttribute(new Attribute(this, String.class, "microphone", IOState.INPUT, false, DEFAULT_MICROPHONE)
                .setOptions(microphoneNames()));
        addAttribute(new Attribute(this, Number.class, "sample-rate", IOState.INPUT, false, 16000)
                .setOptions(16000, 24000, 44100, 48000));
        addAttribute(new Attribute(this, Number.class, "channels", IOState.INPUT, false, 1).setOptions(1, 2));
        addAttribute(new Attribute(this, String.class, "output-path", IOState.INPUT, false, ""));
        addAttribute(new Attribute(this, com.loom.Audio.class, "audio", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "audio-path", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Number.class, "recorded-seconds", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        async = true;
    }

    private static List<String> microphoneNames() {
        List<String> names = new ArrayList<>(List.of(DEFAULT_MICROPHONE));
        Line.Info capture = new Line.Info(TargetDataLine.class);
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            if (AudioSystem.getMixer(info).isLineSupported(capture)) names.add(info.getName());
        }
        return names;
    }

    @Override
    public synchronized void execute() {
        cancelled = false;
        setAttribute("error", null);
        setAttribute("audio", null);
        setAttribute("audio-path", null);
        setAttribute("recorded-seconds", null);
        Path output = null, raw = null;
        try {
            double seconds = number("duration-seconds", 0.1, MAX_DURATION_SECONDS);
            int rate = (int) number("sample-rate", 8000, 192000);
            int channels = (int) number("channels", 1, 2);
            AudioFormat format = new AudioFormat(rate, 16, channels, true, false);
            output = outputPath();
            raw = Files.createTempFile(output.getParent(), "microphone-", ".pcm");
            try (TargetDataLine line = openLine(format, Objects.toString(getAttribute("microphone").getValue(), DEFAULT_MICROPHONE))) {
                long bytes = (long) (seconds * rate) * format.getFrameSize();
                setAttribute("status", "Recording");
                Capture capture;
                try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(raw))) {
                    capture = capture(line, bytes, out, () -> cancelled);
                }
                if (cancelled) {
                    setAttribute("status", "Cancelled");
                    return;
                }
                if (capture.peak() == 0) {
                    throw new IOException("Microphone returned only silence. Check the input level and, on macOS, allow "
                            + "microphone access in System Settings > Privacy & Security > Microphone");
                }
                writeWav(raw, format, capture.bytes(), output);
                setAttribute("audio", com.loom.Audio.loadFromFile(output.toString()));
                setAttribute("audio-path", output.toString());
                setAttribute("recorded-seconds", capture.bytes() / (double) (rate * format.getFrameSize()));
                setAttribute("status", "Complete");
            }
        } catch (Exception e) {
            setAttribute("error", "Microphone: " + e.getMessage());
            setAttribute("status", "Failed");
        } finally {
            if (raw != null) {
                try { Files.deleteIfExists(raw); } catch (IOException ignored) { }
            }
        }
    }

    private double number(String name, double min, double max) {
        double n = Double.parseDouble(Objects.toString(getAttribute(name).getValue(), ""));
        if (!Double.isFinite(n) || n < min || n > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
        return n;
    }

    private Path outputPath() throws IOException {
        String configured = Objects.toString(getAttribute("output-path").getValue(), "").trim();
        Path path;
        if (configured.isEmpty()) {

            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
            path = NeuDistribution.dataDirectory("data/recordings").resolve("microphone-" + stamp + ".wav");
        } else {
            path = Path.of(configured);
        }
        path = path.toAbsolutePath();
        Files.createDirectories(path.getParent());
        return path;
    }

    private static TargetDataLine openLine(AudioFormat format, String microphone) throws LineUnavailableException {
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
        TargetDataLine line = null;
        if (microphone.isEmpty() || microphone.equals(DEFAULT_MICROPHONE)) {
            line = (TargetDataLine) AudioSystem.getLine(info);
        } else {
            for (Mixer.Info mixer : AudioSystem.getMixerInfo()) {
                if (mixer.getName().equals(microphone)) line = (TargetDataLine) AudioSystem.getMixer(mixer).getLine(info);
            }
            if (line == null) throw new LineUnavailableException("Microphone not found: " + microphone);
        }
        line.open(format);
        return line;
    }

    /** Bytes written and the largest absolute sample seen. */
    record Capture(long bytes, int peak) { }

    /** Streams 16-bit little-endian PCM to {@code out} until {@code bytes} are read or {@code stop} is true. */
    static Capture capture(TargetDataLine line, long bytes, OutputStream out, BooleanSupplier stop) throws IOException {
        int frame = line.getFormat().getFrameSize();
        // About a tenth of a second, so cancellation is prompt.
        int chunk = Math.max(frame, (int) (line.getFormat().getSampleRate() / 10) * frame);
        byte[] buffer = new byte[chunk];
        long written = 0;
        int peak = 0;
        line.start();
        try {
            while (written < bytes && !stop.getAsBoolean()) {
                int read = line.read(buffer, 0, (int) Math.min(chunk, bytes - written));
                if (read <= 0) break;
                out.write(buffer, 0, read);
                written += read;
                for (int i = 0; i + 1 < read; i += 2) {
                    peak = Math.max(peak, Math.abs((short) ((buffer[i + 1] << 8) | (buffer[i] & 0xff))));
                }
            }
        } finally {
            line.stop();
        }
        return new Capture(written, peak);
    }

    static void writeWav(Path raw, AudioFormat format, long bytes, Path output) throws IOException {
        try (var in = new BufferedInputStream(Files.newInputStream(raw));
                var audio = new AudioInputStream(in, format, bytes / format.getFrameSize())) {
            AudioSystem.write(audio, AudioFileFormat.Type.WAVE, output.toFile());
        }
    }

    @Override
    public void onGraphReset() {
        cancelled = true;
        super.onGraphReset();
    }
}
