package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import com.jinteractive.main.AppDirs;
import com.loom.Audio;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.ShortMessage;
import javax.sound.midi.Track;

/** Audio as a graph value: WAV, OGG, MP3 and MIDI through the file, static data and converter nodes. Requires FFmpeg. */
public final class AudioNodesTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        Path root = Files.createTempDirectory("audio-test-");
        System.setProperty("app.dir", root.toString());
        AppDirs.init("Neu");

        // One second of a 440 Hz tone, then the same sound in each supported format.
        float[] tone = new float[44100];
        for (int i = 0; i < tone.length; i++) tone[i] = (float) (0.5 * Math.sin(2 * Math.PI * 440 * i / 44100.0));
        Audio source = Audio.fromSamples(tone, 44100);
        check(Math.abs(source.getDuration() - 1) < 0.01 && source.getChannels() == 1, "Samples become audio: " + source);
        for (String extension : new String[] { "wav", "ogg", "mp3" }) {
            Path file = root.resolve("tone." + extension);
            source.saveToFile(file.toString());
            Audio loaded = read(file);
            check(loaded.getExtension().equals(extension), "Format is kept: " + loaded);
            check(Math.abs(loaded.getDuration() - 1) < 0.15, "Duration survives " + extension + ": " + loaded);
            check(peak(loaded) > 0.3, "Decoded " + extension + " has signal");
            check(loaded.getMimeType().startsWith("audio/"), "MIME type");
        }

        Path midi = root.resolve("scale.midi");
        Sequence sequence = new Sequence(Sequence.PPQ, 480);
        Track track = sequence.createTrack();
        for (int i = 0; i < 4; i++) {
            track.add(new MidiEvent(new ShortMessage(ShortMessage.NOTE_ON, 0, 60 + 2 * i, 100), 480L * i));
            track.add(new MidiEvent(new ShortMessage(ShortMessage.NOTE_OFF, 0, 60 + 2 * i, 0), 480L * i + 400));
        }
        MidiSystem.write(sequence, 1, midi.toFile());
        Audio notes = read(midi);
        check(notes.isMidi() && notes.getExtension().equals("mid"), "MIDI is audio: " + notes);
        check(notes.getDuration() > 1.5 && notes.getDuration() < 2.5, "MIDI length comes from its sequence: " + notes);
        check(peak(notes) > 0.05, "MIDI renders to samples");
        Path rendered = root.resolve("scale.wav");
        notes.saveToFile(rendered.toString());
        check(read(rendered).getDuration() > 1.5, "MIDI converts to WAV");

        // Static data: a referenced file, embedded bytes, and a data URL.
        Path wav = root.resolve("tone.wav");
        check(staticData("audio", "", wav.toString()) instanceof Audio, "Static data loads audio by path");
        check(staticData("text", "", root.resolve("tone.mp3").toString()) instanceof Audio, "Audio is recognised by extension");
        String embedded = Base64.getEncoder().encodeToString(Files.readAllBytes(root.resolve("tone.ogg")));
        Audio fromBytes = (Audio) staticData("audio", embedded, "");
        check(fromBytes.getExtension().equals("ogg") && fromBytes.getSourcePath() == null, "Embedded audio: " + fromBytes);
        Audio fromUrl = (Audio) staticData("binary", "data:audio/midi;base64,"
                + Base64.getEncoder().encodeToString(Files.readAllBytes(midi)), "");
        check(fromUrl.isMidi(), "Audio data URLs are recognised");

        // Converters and writers.
        Node bytes = new ToByteArrayNode(new Graph());
        bytes.setAttribute("input", read(wav));
        bytes.execute();
        check(((byte[]) bytes.getAttribute("bytes").getValue()).length == Files.size(wav), "Audio serialises to its own bytes");
        Node back = new ByteArrayToObjectNode(new Graph());
        back.setAttribute("bytes", Files.readAllBytes(midi));
        back.execute();
        check(back.getAttribute("object").getValue() instanceof Audio audio && audio.isMidi(), "Bytes become Audio: "
                + back.getAttribute("object").getValue() + " " + back.getAttribute("error").getValue());
        Path written = root.resolve("out/written.mp3");
        Node write = new WriteFileNode(new Graph());
        write.setAttribute("data", read(wav));
        write.setAttribute("filePath", written.toString());
        write.setAttribute("append", false);
        write.execute();
        check(Files.size(written) > 1000 && read(written).getExtension().equals("mp3"), "Write File encodes by extension");

        // Alert hands audio to the host's viewer.
        AtomicReference<Audio> alerted = new AtomicReference<>();
        AlertNode.setAudioCallback(alerted::set);
        Node alert = new AlertNode(new Graph());
        alert.setAttribute("message", fromBytes);
        alert.execute();
        check(alerted.get() == fromBytes, "Alert shows audio");

        // A sound made in memory can still be handed to things that need a file.
        File file = fromBytes.getFile();
        check(file.isFile() && file.getName().endsWith(".ogg") && source.getWavFile().length() > 44100, "Temporary files");
        check(source.waveform(50).length == 50 && source.waveform(50)[10] > 0.4, "Waveform peaks");
        System.out.println("Audio node tests passed");
    }

    private static Audio read(Path file) {
        Node node = new ReadFileNode(new Graph());
        node.setAttribute("filePath", file.toString());
        node.execute();
        Object output = node.getAttribute("output").getValue();
        check(output instanceof Audio, "Read File must load " + file.getFileName() + " as Audio, got " + output);
        return (Audio) output;
    }

    private static Object staticData(String type, String rawData, String filePath) {
        StaticDataNode node = new StaticDataNode(new Graph());
        node.properties.put("dataType", type);
        node.properties.put("rawData", rawData);
        node.properties.put("filePath", filePath);
        node.execute();
        return node.getAttribute("data").getValue();
    }

    private static float peak(Audio audio) throws Exception {
        float peak = 0;
        for (float level : audio.waveform(64)) peak = Math.max(peak, level);
        return peak;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
