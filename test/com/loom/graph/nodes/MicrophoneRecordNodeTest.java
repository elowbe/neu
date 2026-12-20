package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import com.jinteractive.main.AppDirs;
import com.loom.graph.Graph;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.TargetDataLine;

/** Capture and WAV tests against a stub line, so no microphone is needed */
public final class MicrophoneRecordNodeTest {
    private static final AudioFormat FORMAT = new AudioFormat(16000, 16, 1, true, false);

    @Test
    void regression() throws Exception {
        main(new String[] {});
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("microphone-test-");
        System.setProperty("app.dir", root.toString());
        AppDirs.init("Neu");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        var capture = MicrophoneRecordNode.capture(line((byte) 0x34, (byte) 0x12), 32000, out, () -> false);
        check(capture.bytes() == 32000 && out.size() == 32000, "Capture the requested length");
        check(capture.peak() == 0x1234, "Find the peak sample");

        var silent = MicrophoneRecordNode.capture(line((byte) 0, (byte) 0), 3200, new ByteArrayOutputStream(), () -> false);
        check(silent.peak() == 0, "Report silence, which is how macOS presents denied access");
        var negative = MicrophoneRecordNode.capture(line((byte) 0x00, (byte) 0x80), 2, new ByteArrayOutputStream(), () -> false);
        check(negative.peak() == 32768, "Samples are signed");

        AtomicInteger polls = new AtomicInteger();
        var stopped = MicrophoneRecordNode.capture(line((byte) 1, (byte) 0), 32000, new ByteArrayOutputStream(),
                () -> polls.incrementAndGet() > 2);
        check(stopped.bytes() == 6400, "Stop within a chunk of cancellation");

        Path raw = Files.write(root.resolve("raw.pcm"), out.toByteArray());
        Path wav = root.resolve("out.wav");
        MicrophoneRecordNode.writeWav(raw, FORMAT, 32000, wav);
        try (var audio = AudioSystem.getAudioInputStream(wav.toFile())) {
            check(audio.getFormat().getSampleRate() == 16000 && audio.getFormat().getChannels() == 1, "WAV format");
            check(audio.getFrameLength() == 16000, "WAV length");
        }

        var node = new MicrophoneRecordNode(new Graph());
        node.setAttribute("audio-path", "stale");
        node.setAttribute("duration-seconds", 0);
        node.execute();
        check(String.valueOf(node.getAttribute("error").getValue()).contains("duration-seconds"), "Reject zero duration");
        check(node.getAttribute("audio-path").getValue() == null, "Clear stale output");
        node.setAttribute("duration-seconds", 1);
        node.setAttribute("microphone", "No Such Microphone");
        node.execute();
        check(String.valueOf(node.getAttribute("error").getValue()).contains("No Such Microphone"), "Unknown microphone");
        System.out.println("Microphone node tests passed");
    }

    /** A stub line delivering the same two-byte sample forever. */
    private static TargetDataLine line(byte low, byte high) {
        return (TargetDataLine) Proxy.newProxyInstance(TargetDataLine.class.getClassLoader(),
                new Class<?>[] { TargetDataLine.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "getFormat" -> FORMAT;
                    case "read" -> {
                        byte[] buffer = (byte[]) args[0];
                        int length = (int) args[2];
                        for (int i = 0; i < length; i += 2) {
                            buffer[i] = low;
                            buffer[i + 1] = high;
                        }
                        yield length;
                    }
                    default -> null;
                });
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
