package com.loom.graph.nodes;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class NotificationSoundNode extends Node {
	{
		nodeDescription = "Plays a short notification sound synthesized in code (no audio files). Choose one of five sounds from the dropdown: Chime, Ding, Success, Alert, or Pop. Volume ranges from 0.0 to 1.0. Enable waitUntilFinished to hold downstream nodes until playback ends.";
		category = "System";
	}

	public static final String CHIME = "Chime";
	public static final String DING = "Ding";
	public static final String SUCCESS = "Success";
	public static final String ALERT = "Alert";
	public static final String POP = "Pop";
	public static final String[] SOUNDS = { CHIME, DING, SUCCESS, ALERT, POP };

	static final float SAMPLE_RATE = 44100f;

	public NotificationSoundNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "trigger", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "sound", IOState.INPUT, true, CHIME).setOptions((Object[]) SOUNDS));
		addAttribute(new Attribute(this, Double.class, "volume", IOState.INPUT, false, 0.8));
		addAttribute(new Attribute(this, Boolean.class, "waitUntilFinished", IOState.INPUT, false, false));
		addAttribute(new Attribute(this, Boolean.class, "played", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String sound = getAttributeValueAs("sound", String.class);
		Double volumeValue = getAttributeValueAs("volume", Double.class);
		Boolean waitValue = getAttributeValueAs("waitUntilFinished", Boolean.class);
		double volume = volumeValue == null ? 0.8 : Math.max(0.0, Math.min(1.0, volumeValue));
		boolean wait = waitValue != null && waitValue;

		byte[] pcm = generate(sound, volume);
		setAttribute("error", "");
		if (wait) {
			try {
				play(pcm);
				setAttribute("played", true);
			} catch (Exception e) {
				setAttribute("played", false);
				setAttribute("error", e.getMessage() == null ? e.toString() : e.getMessage());
			}
		} else {
			Thread player = new Thread(() -> {
				try {
					play(pcm);
				} catch (Exception e) {
					System.err.println("NotificationSoundNode playback failed: " + e);
				}
			}, "NotificationSound");
			player.setDaemon(true);
			player.start();
			setAttribute("played", true);
		}
	}

	private static void play(byte[] pcm) throws Exception {
		AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
		try (SourceDataLine line = AudioSystem.getSourceDataLine(format)) {
			line.open(format);
			line.start();
			line.write(pcm, 0, pcm.length);
			line.drain();
		}
	}

	/** Synthesizes the named sound as 16-bit signed little-endian mono PCM. */
	static byte[] generate(String sound, double volume) {
		String name = sound == null ? CHIME : sound.trim();
		float[] samples;
		if (DING.equalsIgnoreCase(name)) {
			samples = bell(1318.5, 0.0, 0.9, 5.0);
		} else if (SUCCESS.equalsIgnoreCase(name)) {
			samples = mix(0.75,
					bell(523.25, 0.00, 0.35, 9.0),
					bell(659.25, 0.09, 0.35, 9.0),
					bell(783.99, 0.18, 0.55, 6.0),
					bell(1046.5, 0.27, 0.65, 5.0));
		} else if (ALERT.equalsIgnoreCase(name)) {
			samples = mix(0.85,
					beep(880, 0.00, 0.12),
					beep(880, 0.18, 0.12));
		} else if (POP.equalsIgnoreCase(name)) {
			samples = pop();
		} else {
			samples = mix(0.8,
					bell(987.77, 0.00, 0.7, 5.5),
					bell(1318.5, 0.14, 0.9, 4.5));
		}
		return toPcm(samples, volume);
	}

	/** Sine partials with exponential decay, giving a soft bell timbre. */
	private static float[] bell(double freq, double start, double length, double decay) {
		int offset = (int) (start * SAMPLE_RATE);
		int n = (int) (length * SAMPLE_RATE);
		float[] out = new float[offset + n];
		double[] partials = { 1.0, 2.0, 3.01 };
		double[] weights = { 1.0, 0.35, 0.12 };
		for (int i = 0; i < n; i++) {
			double t = i / SAMPLE_RATE;
			double env = Math.exp(-decay * t) * attack(t, 0.004);
			double v = 0;
			for (int p = 0; p < partials.length; p++) {
				v += weights[p] * Math.sin(2 * Math.PI * freq * partials[p] * t) * Math.exp(-decay * p * t);
			}
			out[offset + i] = (float) (v * env / 1.47);
		}
		return out;
	}

	/** Short soft-square beep (odd harmonics) with quick attack and release. */
	private static float[] beep(double freq, double start, double length) {
		int offset = (int) (start * SAMPLE_RATE);
		int n = (int) (length * SAMPLE_RATE);
		float[] out = new float[offset + n];
		for (int i = 0; i < n; i++) {
			double t = i / SAMPLE_RATE;
			double env = attack(t, 0.005) * attack(length - t, 0.02);
			double v = Math.sin(2 * Math.PI * freq * t)
					+ Math.sin(2 * Math.PI * freq * 3 * t) / 3
					+ Math.sin(2 * Math.PI * freq * 5 * t) / 5;
			out[offset + i] = (float) (v * env / 1.53);
		}
		return out;
	}

	/** Quick downward pitch sweep, like a bubble pop. */
	private static float[] pop() {
		double length = 0.12;
		int n = (int) (length * SAMPLE_RATE);
		float[] out = new float[n];
		double phase = 0;
		for (int i = 0; i < n; i++) {
			double t = i / SAMPLE_RATE;
			double freq = 300 + 900 * Math.exp(-t * 40);
			phase += 2 * Math.PI * freq / SAMPLE_RATE;
			double env = attack(t, 0.002) * Math.exp(-t * 30);
			out[i] = (float) (Math.sin(phase) * env);
		}
		return out;
	}

	private static double attack(double t, double time) {
		return t <= 0 ? 0 : Math.min(1.0, t / time);
	}

	private static float[] mix(double gain, float[]... layers) {
		int length = 0;
		for (float[] layer : layers) {
			length = Math.max(length, layer.length);
		}
		float[] out = new float[length];
		for (float[] layer : layers) {
			for (int i = 0; i < layer.length; i++) {
				out[i] += layer[i] * gain;
			}
		}
		return out;
	}

	private static byte[] toPcm(float[] samples, double volume) {
		int tail = (int) (0.02 * SAMPLE_RATE); // brief silence so the line drains cleanly
		byte[] out = new byte[(samples.length + tail) * 2];
		for (int i = 0; i < samples.length; i++) {
			double v = Math.max(-1.0, Math.min(1.0, samples[i] * volume));
			short s = (short) Math.round(v * Short.MAX_VALUE);
			out[i * 2] = (byte) s;
			out[i * 2 + 1] = (byte) (s >> 8);
		}
		return out;
	}
}
