package com.loom;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import javax.sound.midi.MetaMessage;
import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiMessage;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.Sequencer;
import javax.sound.midi.ShortMessage;
import javax.sound.midi.Track;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;

import com.jinteractive.media.FFmpegUtil;

/**
 * A sound as a graph value, the way an image is a BufferedImage and a clip is a
 * Video. It keeps the file it came from (WAV, OGG, MP3, MIDI and anything else
 * FFmpeg reads) and decodes to 16-bit PCM only when something asks for samples.
 * <p>
 * MIDI plays through Java's sequencer. Its PCM, for waveforms, players that only
 * take samples and conversion to other formats, comes from a small built-in
 * synthesizer, because Java's own cannot render to memory without JVM flags.
 */
public final class Audio {
	/** Extensions loaded as audio; the first of each line is what the others are stored as. */
	private static final List<String> EXTENSIONS = List.of("wav", "wave", "ogg", "oga", "mp3", "mid", "midi", "flac",
			"m4a", "aac", "aif", "aiff", "aifc", "au", "snd");
	private static final float MIDI_RATE = 44100f;

	private final String extension;
	/** The file holding the encoded sound, or null while it only exists as {@link #data}. */
	private File file;
	private byte[] data;
	private final boolean temporary;

	private byte[] pcm;
	private AudioFormat format;

	private Clip clip;
	private Sequencer sequencer;

	private Audio(File file, byte[] data, String extension, boolean temporary) {
		this.file = file;
		this.data = data;
		this.extension = canonical(extension);
		this.temporary = temporary;
	}

	// ---- Loading ---------------------------------------------------------------------------

	public static boolean isAudioExtension(String extension) {
		return extension != null && EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT));
	}

	public static boolean isAudioFile(String path) {
		return isAudioExtension(extensionOf(path));
	}

	public static Audio loadFromFile(String path) throws IOException {
		File file = new File(path);
		if (!file.isFile()) {
			throw new IOException("Audio file not found: " + path);
		}
		String extension = extensionOf(path);
		if (!isAudioExtension(extension)) {
			String detected = detectExtension(readHead(file));
			if (detected == null) {
				throw new IOException("Not an audio file: " + path);
			}
			extension = detected;
		}
		return new Audio(file.getAbsoluteFile(), null, extension, false);
	}

	/** A file the caller no longer needs: it is deleted when Neu exits. */
	public static Audio loadFromTemporaryFile(String path) throws IOException {
		Audio audio = loadFromFile(path);
		audio.file.deleteOnExit();
		return new Audio(audio.file, null, audio.extension, true);
	}

	/** @param extension the format, or null to recognise it from the bytes */
	public static Audio fromBytes(byte[] bytes, String extension) throws IOException {
		String detected = detectExtension(bytes);
		String kind = detected != null ? detected : isAudioExtension(extension) ? extension : null;
		if (kind == null) {
			throw new IOException("Unrecognised audio data");
		}
		return new Audio(null, bytes, kind, true);
	}

	/** Plain or URL-safe base64, or a data: URL. */
	public static Audio fromBase64(String encoded) throws IOException {
		String text = encoded.trim();
		String extension = null;
		if (text.startsWith("data:")) {
			int comma = text.indexOf(',');
			String mime = text.substring(5, Math.max(5, text.indexOf(';')));
			extension = extensionForMimeType(mime);
			text = text.substring(comma + 1);
		}
		text = text.replaceAll("\\s", "").replace('-', '+').replace('_', '/');
		return fromBytes(Base64.getDecoder().decode(text), extension);
	}

	/** 16-bit signed little-endian samples, interleaved by channel. */
	public static Audio fromPcm(byte[] pcm16, float sampleRate, int channels) {
		AudioFormat format = new AudioFormat(sampleRate, 16, channels, true, false);
		Audio audio = new Audio(null, wav(pcm16, format), "wav", true);
		audio.pcm = pcm16;
		audio.format = format;
		return audio;
	}

	/** Mono samples in -1..1. */
	public static Audio fromSamples(float[] samples, float sampleRate) {
		byte[] pcm16 = new byte[samples.length * 2];
		for (int i = 0; i < samples.length; i++) {
			float sample = Float.isNaN(samples[i]) ? 0 : Math.max(-1f, Math.min(1f, samples[i]));
			int value = Math.round(sample * 32767f);
			pcm16[2 * i] = (byte) value;
			pcm16[2 * i + 1] = (byte) (value >> 8);
		}
		return fromPcm(pcm16, sampleRate, 1);
	}

	/** The audio format a file starts with, or null. */
	public static String detectExtension(byte[] head) {
		if (head == null || head.length < 12) {
			return null;
		}
		if (starts(head, 0, "RIFF") && starts(head, 8, "WAVE")) return "wav";
		if (starts(head, 0, "OggS")) return "ogg";
		if (starts(head, 0, "MThd")) return "mid";
		if (starts(head, 0, "fLaC")) return "flac";
		if (starts(head, 0, "FORM") && (starts(head, 8, "AIFF") || starts(head, 8, "AIFC"))) return "aiff";
		if (starts(head, 0, ".snd")) return "au";
		if (starts(head, 4, "ftypM4A")) return "m4a";
		if (starts(head, 0, "ID3") || ((head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0 && (head[1] & 0x06) != 0)) {
			return "mp3";
		}
		return null;
	}

	// ---- The encoded sound -----------------------------------------------------------------

	/** wav, ogg, mp3, mid, flac, m4a, aac, aiff or au. */
	public String getExtension() {
		return extension;
	}

	public boolean isMidi() {
		return extension.equals("mid");
	}

	public String getMimeType() {
		return switch (extension) {
		case "wav" -> "audio/wav";
		case "ogg" -> "audio/ogg";
		case "mp3" -> "audio/mpeg";
		case "mid" -> "audio/midi";
		case "flac" -> "audio/flac";
		case "m4a" -> "audio/mp4";
		case "aac" -> "audio/aac";
		case "aiff" -> "audio/aiff";
		default -> "audio/basic";
		};
	}

	/** The file this was loaded from, or null for sound made in memory. */
	public String getSourcePath() {
		return temporary || file == null ? null : file.getAbsolutePath();
	}

	/** The sound in its own format. */
	public synchronized byte[] getBytes() throws IOException {
		return data != null ? data : Files.readAllBytes(file.toPath());
	}

	public String toBase64() throws IOException {
		return Base64.getEncoder().encodeToString(getBytes());
	}

	/** The sound as a file in its own format, written to a temporary file if it only existed in memory. */
	public synchronized File getFile() throws IOException {
		if (file == null) {
			file = File.createTempFile("neu_audio_", "." + extension);
			file.deleteOnExit();
			Files.write(file.toPath(), data);
		}
		return file;
	}

	/** The sound as a WAV file, for players and models that read nothing else. */
	public File getWavFile() throws IOException {
		if (extension.equals("wav")) {
			return getFile();
		}
		File wav = File.createTempFile("neu_audio_", ".wav");
		wav.deleteOnExit();
		Files.write(wav.toPath(), toWavBytes());
		return wav;
	}

	/**
	 * Writes the sound in the format the path's extension names. MIDI can become
	 * samples, but samples cannot become MIDI.
	 */
	public void saveToFile(String path) throws IOException {
		String target = canonical(extensionOf(path));
		File output = new File(path).getAbsoluteFile();
		if (output.getParentFile() != null) {
			Files.createDirectories(output.getParentFile().toPath());
		}
		if (target.equals(extension)) {
			Files.write(output.toPath(), getBytes());
		} else if (target.equals("wav")) {
			Files.write(output.toPath(), toWavBytes());
		} else if (target.equals("mid")) {
			throw new IOException("Recorded audio cannot be saved as MIDI");
		} else {
			File wav = getWavFile();
			try {
				ffmpeg(List.of("-i", wav.getAbsolutePath(), "-vn", "-y", output.getAbsolutePath()), "encode " + target);
			} finally {
				if (!extension.equals("wav")) {
					wav.delete();
				}
			}
		}
	}

	// ---- Samples ---------------------------------------------------------------------------

	/** 16-bit signed little-endian samples, interleaved by channel. */
	public synchronized byte[] getPcm() throws IOException {
		if (pcm == null) {
			decode();
		}
		return pcm;
	}

	public synchronized AudioFormat getAudioFormat() throws IOException {
		if (format == null) {
			decode();
		}
		return format;
	}

	public float getSampleRate() throws IOException {
		return getAudioFormat().getSampleRate();
	}

	public int getChannels() throws IOException {
		return getAudioFormat().getChannels();
	}

	/** Seconds. MIDI answers from its sequence, without rendering it. */
	public double getDuration() throws IOException {
		if (isMidi() && pcm == null) {
			return sequence().getMicrosecondLength() / 1e6;
		}
		return getPcm().length / (double) getAudioFormat().getFrameSize() / getSampleRate();
	}

	public byte[] toWavBytes() throws IOException {
		return extension.equals("wav") && formatIsPcm16() ? getBytes() : wav(getPcm(), getAudioFormat());
	}

	/** Peak level 0..1 in each of {@code buckets} equal stretches, for drawing a waveform. */
	public float[] waveform(int buckets) throws IOException {
		byte[] samples = getPcm();
		int frameSize = getAudioFormat().getFrameSize();
		int frames = samples.length / frameSize;
		float[] peaks = new float[Math.max(1, buckets)];
		if (frames == 0) {
			return peaks;
		}
		// Long recordings are sampled, not scanned: a drawing does not need every frame.
		int step = Math.max(1, frames / (peaks.length * 512));
		for (int frame = 0; frame < frames; frame += step) {
			int offset = frame * frameSize;
			int value = Math.abs((short) ((samples[offset] & 0xFF) | (samples[offset + 1] << 8)));
			int bucket = (int) ((long) frame * peaks.length / frames);
			peaks[bucket] = Math.max(peaks[bucket], value / 32768f);
		}
		return peaks;
	}

	private boolean formatIsPcm16() throws IOException {
		try (AudioInputStream stream = AudioSystem.getAudioInputStream(new ByteArrayInputStream(getBytes()))) {
			AudioFormat source = stream.getFormat();
			return source.getEncoding() == AudioFormat.Encoding.PCM_SIGNED && source.getSampleSizeInBits() == 16
					&& !source.isBigEndian();
		} catch (Exception e) {
			return false;
		}
	}

	private void decode() throws IOException {
		if (isMidi()) {
			format = new AudioFormat(MIDI_RATE, 16, 2, true, false);
			pcm = MidiRenderer.render(sequence(), MIDI_RATE);
			return;
		}
		byte[] wav = null;
		if (extension.equals("wav") || extension.equals("aiff") || extension.equals("au")) {
			try {
				readPcm(getBytes());
				return;
			} catch (Exception unsupported) {
				// Compressed or float WAV: FFmpeg reads what Java Sound does not.
			}
		}
		File input = getFile();
		File output = File.createTempFile("neu_audio_", ".wav");
		try {
			ffmpeg(List.of("-i", input.getAbsolutePath(), "-vn", "-acodec", "pcm_s16le", "-y",
					output.getAbsolutePath()), "decode " + extension);
			wav = Files.readAllBytes(output.toPath());
		} finally {
			output.delete();
		}
		try {
			readPcm(wav);
		} catch (Exception e) {
			throw new IOException("Could not read decoded audio: " + e.getMessage(), e);
		}
	}

	private void readPcm(byte[] encoded) throws Exception {
		try (AudioInputStream source = AudioSystem.getAudioInputStream(new ByteArrayInputStream(encoded))) {
			AudioFormat from = source.getFormat();
			AudioFormat target = new AudioFormat(from.getSampleRate(), 16, from.getChannels(), true, false);
			try (AudioInputStream converted = AudioSystem.getAudioInputStream(target, source)) {
				pcm = converted.readAllBytes();
				format = target;
			}
		}
	}

	private Sequence sequence() throws IOException {
		try {
			return MidiSystem.getSequence(new ByteArrayInputStream(getBytes()));
		} catch (Exception e) {
			throw new IOException("Could not read MIDI: " + e.getMessage(), e);
		}
	}

	// ---- Playback --------------------------------------------------------------------------

	/** A new Clip holding the samples, not started. The caller closes it. */
	public Clip openClip() throws IOException {
		try {
			Clip opened = AudioSystem.getClip();
			byte[] samples = getPcm();
			opened.open(getAudioFormat(), samples, 0, samples.length);
			return opened;
		} catch (IOException e) {
			throw e;
		} catch (Exception e) {
			throw new IOException("Could not open audio output: " + e.getMessage(), e);
		}
	}

	/** Plays from the start, replacing any playback of this sound already running. */
	public synchronized void play() throws IOException {
		stop();
		try {
			if (isMidi()) {
				sequencer = MidiSystem.getSequencer();
				sequencer.open();
				sequencer.setSequence(sequence());
				sequencer.start();
			} else {
				clip = openClip();
				clip.start();
			}
		} catch (IOException e) {
			throw e;
		} catch (Exception e) {
			stop();
			throw new IOException("Could not play audio: " + e.getMessage(), e);
		}
	}

	public synchronized void stop() {
		if (clip != null) {
			clip.stop();
			clip.close();
			clip = null;
		}
		if (sequencer != null) {
			sequencer.stop();
			sequencer.close();
			sequencer = null;
		}
	}

	public synchronized boolean isPlaying() {
		return (clip != null && clip.isRunning()) || (sequencer != null && sequencer.isRunning());
	}

	/** Seconds into the current playback; 0 when stopped. */
	public synchronized double getPosition() {
		if (clip != null) {
			return clip.getMicrosecondPosition() / 1e6;
		}
		return sequencer != null ? sequencer.getMicrosecondPosition() / 1e6 : 0;
	}

	public synchronized void seek(double seconds) {
		long micros = Math.max(0, (long) (seconds * 1e6));
		if (clip != null) {
			clip.setMicrosecondPosition(micros);
		}
		if (sequencer != null) {
			sequencer.setMicrosecondPosition(micros);
		}
	}

	@Override
	public String toString() {
		StringBuilder text = new StringBuilder("Audio{format=").append(extension);
		try {
			text.append(", duration=").append(String.format(Locale.ROOT, "%.2f", getDuration())).append('s');
			if (!isMidi()) {
				text.append(", sampleRate=").append((int) getSampleRate()).append(", channels=").append(getChannels());
			}
		} catch (IOException unreadable) {
			text.append(", unreadable=").append(unreadable.getMessage());
		}
		String source = getSourcePath();
		return text.append(source == null ? ", storage=in-memory" : ", source='" + source + "'").append('}').toString();
	}

	// ---- Helpers ---------------------------------------------------------------------------

	private static String canonical(String extension) {
		String lower = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
		return switch (lower) {
		case "wave" -> "wav";
		case "oga" -> "ogg";
		case "midi" -> "mid";
		case "aif", "aifc" -> "aiff";
		case "snd" -> "au";
		default -> lower;
		};
	}

	private static String extensionForMimeType(String mime) {
		return switch (mime.toLowerCase(Locale.ROOT)) {
		case "audio/wav", "audio/x-wav", "audio/wave" -> "wav";
		case "audio/ogg", "audio/vorbis", "audio/opus" -> "ogg";
		case "audio/mpeg", "audio/mp3" -> "mp3";
		case "audio/midi", "audio/mid", "audio/x-midi" -> "mid";
		case "audio/flac" -> "flac";
		case "audio/mp4", "audio/x-m4a" -> "m4a";
		case "audio/aac" -> "aac";
		default -> null;
		};
	}

	private static String extensionOf(String path) {
		String name = new File(path).getName();
		int dot = name.lastIndexOf('.');
		return dot <= 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	private static byte[] readHead(File file) throws IOException {
		try (var input = Files.newInputStream(file.toPath())) {
			return input.readNBytes(16);
		}
	}

	private static boolean starts(byte[] bytes, int offset, String ascii) {
		if (bytes.length < offset + ascii.length()) {
			return false;
		}
		for (int i = 0; i < ascii.length(); i++) {
			if (bytes[offset + i] != (byte) ascii.charAt(i)) {
				return false;
			}
		}
		return true;
	}

	private static byte[] wav(byte[] pcm16, AudioFormat format) {
		ByteArrayOutputStream out = new ByteArrayOutputStream(pcm16.length + 44);
		long frames = pcm16.length / format.getFrameSize();
		try (AudioInputStream stream = new AudioInputStream(new ByteArrayInputStream(pcm16), format, frames)) {
			AudioSystem.write(stream, AudioFileFormat.Type.WAVE, out);
		} catch (IOException e) {
			throw new IllegalStateException(e); // in-memory streams do not fail
		}
		return out.toByteArray();
	}

	private static void ffmpeg(List<String> arguments, String operation) throws IOException {
		List<String> command = new ArrayList<>();
		command.add(FFmpegUtil.getFFmpegPath());
		command.add("-hide_banner");
		command.addAll(arguments);
		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
		StringBuilder tail = new StringBuilder();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
			String line;
			while ((line = reader.readLine()) != null) {
				tail.append(line).append('\n');
				if (tail.length() > 2000) {
					tail.delete(0, tail.length() - 2000);
				}
			}
		}
		try {
			if (!process.waitFor(10, TimeUnit.MINUTES)) {
				process.destroyForcibly();
				throw new IOException("FFmpeg timed out trying to " + operation);
			}
		} catch (InterruptedException e) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted trying to " + operation, e);
		}
		if (process.exitValue() != 0) {
			throw new IOException("FFmpeg could not " + operation + ": " + tail.toString().trim());
		}
	}

	/** Turns MIDI notes into plucked tones. It stands in for an instrument, it does not imitate one. */
	private static final class MidiRenderer {
		private record Note(double start, double end, int pitch, int velocity, boolean drum) {
		}

		static byte[] render(Sequence sequence, float rate) {
			List<Note> notes = notes(sequence);
			double length = notes.stream().mapToDouble(Note::end).max().orElse(0) + 1.0;
			float[] mix = new float[(int) (length * rate)];
			java.util.Random noise = new java.util.Random(1);
			for (Note note : notes) {
				int from = (int) (note.start() * rate);
				// The tone rings on briefly after the key is released.
				int to = Math.min(mix.length, (int) ((note.end() + 0.3) * rate));
				double gain = note.velocity() / 127.0 * 0.2;
				double frequency = 440.0 * Math.pow(2, (note.pitch() - 69) / 12.0);
				double held = note.end() - note.start();
				for (int i = from; i < to; i++) {
					double t = (i - from) / (double) rate;
					double envelope = Math.min(1, t * 200) * Math.exp(-t * (note.drum() ? 30 : 2.5))
							* (t > held ? Math.exp(-(t - held) * 12) : 1);
					double phase = 2 * Math.PI * frequency * t;
					double tone = note.drum() ? noise.nextDouble() * 2 - 1
							: Math.sin(phase) + 0.4 * Math.sin(2 * phase) + 0.15 * Math.sin(3 * phase);
					mix[i] += (float) (gain * envelope * tone);
				}
			}
			byte[] pcm = new byte[mix.length * 4];
			for (int i = 0; i < mix.length; i++) {
				int value = (int) (Math.tanh(mix[i]) * 32767); // dense chords saturate instead of wrapping
				pcm[4 * i] = pcm[4 * i + 2] = (byte) value;
				pcm[4 * i + 1] = pcm[4 * i + 3] = (byte) (value >> 8);
			}
			return pcm;
		}

		/** Every note with its start and end in seconds, following the tempo changes. */
		private static List<Note> notes(Sequence sequence) {
			List<MidiEvent> events = new ArrayList<>();
			for (Track track : sequence.getTracks()) {
				for (int i = 0; i < track.size(); i++) {
					events.add(track.get(i));
				}
			}
			events.sort(java.util.Comparator.comparingLong(MidiEvent::getTick));
			boolean smpte = sequence.getDivisionType() != Sequence.PPQ;
			double secondsPerTick = smpte ? 1.0 / (sequence.getDivisionType() * sequence.getResolution())
					: 0.5 / sequence.getResolution();
			double time = 0;
			long tick = 0;
			double[][] started = new double[16][128];
			int[][] velocity = new int[16][128];
			List<Note> notes = new ArrayList<>();
			for (MidiEvent event : events) {
				time += (event.getTick() - tick) * secondsPerTick;
				tick = event.getTick();
				MidiMessage message = event.getMessage();
				if (message instanceof MetaMessage meta && meta.getType() == 0x51 && !smpte) {
					byte[] tempo = meta.getData();
					int microsPerBeat = ((tempo[0] & 0xFF) << 16) | ((tempo[1] & 0xFF) << 8) | (tempo[2] & 0xFF);
					secondsPerTick = microsPerBeat / 1e6 / sequence.getResolution();
				} else if (message instanceof ShortMessage note) {
					int channel = note.getChannel(), pitch = note.getData1();
					boolean on = note.getCommand() == ShortMessage.NOTE_ON && note.getData2() > 0;
					boolean off = note.getCommand() == ShortMessage.NOTE_OFF
							|| (note.getCommand() == ShortMessage.NOTE_ON && note.getData2() == 0);
					if ((on || off) && velocity[channel][pitch] > 0) {
						notes.add(new Note(started[channel][pitch], time, pitch, velocity[channel][pitch], channel == 9));
						velocity[channel][pitch] = 0;
					}
					if (on) {
						started[channel][pitch] = time;
						velocity[channel][pitch] = note.getData2();
					}
				}
			}
			return notes;
		}
	}
}
